package com.example.poolaimassist

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Circle-First Anchor & Persistent ID Tracker.
 *
 * Instead of running table-wide 2D Hough line detection (which fails on faint/short/dotted
 * guidelines and gets confused by striped balls or inlays), this tracker:
 * 1. Locates and assigns a persistent [cueCircleId] to the White Cue Ball circle.
 * 2. Performs a 1D 360-degree Polar Scan strictly centered on that locked circle, fusing:
 *    - Opposite Cue Stick shaft (works even when guideline is faint/invisible)
 *    - Contrast-relative faint/white forward guideline along the radial ray
 *    - Hollow white Ghost-Ball targeting circle ([ghostCircleId])
 */
class CueCircleTracker {

    private var nextCircleId: Long = 1L
    var lockedCueCircle: TrackedCircle? = null
        private set
    var lockedGhostCircle: TrackedCircle? = null
        private set

    var lastPolarHadCueButNoAim: Boolean = false
        private set

    fun reset() {
        lockedCueCircle = null
        lockedGhostCircle = null
        lastPolarHadCueButNoAim = false
    }

    fun detectAimFromLockedCueCircle(
        buffer: PixelBuffer,
        table: DetectedTable,
        previousOverlayResult: FrameAnalysisResult? = null,
        nowMs: Long = System.currentTimeMillis()
    ): DetectedAimLine? {
        lastPolarHadCueButNoAim = false
        if (!table.isValid) {
            reset()
            return null
        }

        val minDim = min(table.bounds.width, table.bounds.height)
        if (minDim < 50f) return null

        val cueCircle = locateOrTrackCueCircle(buffer, table, minDim, nowMs) ?: run {
            lockedCueCircle = null
            lockedGhostCircle = null
            return null
        }

        val aim = solvePolarAimFromCueCircle(
            buffer = buffer,
            table = table,
            cueCircle = cueCircle,
            previousOverlayResult = previousOverlayResult,
            nowMs = nowMs
        )
        if (aim == null) {
            lastPolarHadCueButNoAim = true
            lockedGhostCircle = null
        }
        return aim
    }

    private fun locateOrTrackCueCircle(
        buffer: PixelBuffer,
        table: DetectedTable,
        minDim: Float,
        nowMs: Long
    ): TrackedCircle? {
        val bounds = table.bounds
        val expectedR = (minDim * 0.0305f).coerceIn(6f, 44f)
        val minR = max(5.0f, minDim * 0.022f)
        val maxR = min(44.0f, minDim * 0.056f)
        val feltHsv = floatArrayOf(table.feltHue, table.feltSaturation, table.feltValue)
        val hsv = FloatArray(3)
        val pocketCenters = TablePocketMapper.pocketsFromTable(table).pockets.map { it.center }
        val pocketExclSq = max(10f, minDim * 0.068f).let { it * it }

        val playableBounds = bounds.inset(
            max(4f, table.cushionInsetPx * 0.55f + minR * 0.55f),
            max(4f, table.cushionInsetPx * 0.55f + minR * 0.55f)
        )

        // 1. O(1) Fast ID Re-Lock around previously tracked Cue Circle
        val prev = lockedCueCircle
        if (prev != null && prev.radius in minR..maxR) {
            val localSearchR = max(6, (prev.radius * 0.45f).roundToInt())
            var bestLocalPt: Pt? = null
            var bestLocalScore = 0.46f
            val stepLocal = max(2, localSearchR / 3)
            for (dy in -localSearchR..localSearchR step stepLocal) {
                for (dx in -localSearchR..localSearchR step stepLocal) {
                    val probe = Pt(prev.center.x + dx, prev.center.y + dy)
                    if (!playableBounds.contains(probe)) continue
                    val sc = scoreCueCircleCandidate(buffer, probe, prev.radius, table.feltColorArgb, feltHsv, hsv)
                    if (sc > bestLocalScore) {
                        bestLocalScore = sc
                        bestLocalPt = probe
                    }
                }
            }
            if (bestLocalPt != null) {
                val refined = refineWhiteDiscCentroid(buffer, bestLocalPt, prev.radius * 0.74f, hsv)
                val finalSc = scoreCueCircleCandidate(buffer, refined, prev.radius, table.feltColorArgb, feltHsv, hsv)
                if (finalSc >= 0.48f) {
                    val moved = refined.distanceTo(prev.center)
                    val stablePt = if (moved <= 0.90f) prev.center else refined
                    val measuredR = if (prev.stationaryFrames < 3 || moved > 1.5f) {
                        measureCueRadiusFromCircle(buffer, stablePt, minR, maxR, prev.radius, table.feltColorArgb, feltHsv, hsv)
                    } else {
                        prev.radius
                    }
                    val locked = prev.copy(
                        center = stablePt,
                        radius = measuredR,
                        confidence = finalSc,
                        stationaryFrames = prev.stationaryFrames + 1,
                        lastSeenMs = nowMs
                    )
                    lockedCueCircle = locked
                    return locked
                }
            }
        }

        // 2. Table-wide Cue Ball Circle scan (only when no cueCircleId is locked or cue ball jumped after shot)
        val scanStep = max(3, (expectedR * 0.32f).roundToInt())
        val x0 = playableBounds.left.roundToInt().coerceIn(3, buffer.width - 4)
        val y0 = playableBounds.top.roundToInt().coerceIn(3, buffer.height - 4)
        val x1 = playableBounds.right.roundToInt().coerceIn(x0 + 4, buffer.width - 3)
        val y1 = playableBounds.bottom.roundToInt().coerceIn(y0 + 4, buffer.height - 3)

        val candidates = ArrayList<Pair<Pt, Float>>(16)
        for (y in y0 until y1 step scanStep) {
            for (x in x0 until x1 step scanStep) {
                val px = buffer.getPixel(x, y)
                ColorMath.rgbToHsv(px, hsv)
                if (hsv[1] > 0.28f || hsv[2] < 0.64f) continue
                val pt = Pt(x.toFloat(), y.toFloat())
                if (pocketCenters.any { p -> (p.x - pt.x) * (p.x - pt.x) + (p.y - pt.y) * (p.y - pt.y) <= pocketExclSq }) {
                    continue
                }
                if (candidates.any { (c, _) -> c.distanceTo(pt) < expectedR * 1.4f }) continue

                val refined = refineWhiteDiscCentroid(buffer, pt, expectedR * 0.72f, hsv)
                if (!playableBounds.contains(refined)) continue
                val sc = scoreCueCircleCandidate(buffer, refined, expectedR, table.feltColorArgb, feltHsv, hsv)
                if (sc >= 0.52f) {
                    candidates.add(refined to sc)
                }
            }
        }

        val winner = candidates.maxByOrNull { it.second } ?: return null
        val center = winner.first
        val measuredR = measureCueRadiusFromCircle(buffer, center, minR, maxR, expectedR, table.feltColorArgb, feltHsv, hsv)
        val reuseId = prev != null && center.distanceTo(prev.center) <= measuredR * 1.25f
        val circleId = if (reuseId) prev!!.circleId else nextCircleId++

        return TrackedCircle(
            circleId = circleId,
            role = CircleRole.CUE_BALL,
            center = center,
            radius = measuredR,
            confidence = winner.second,
            stationaryFrames = if (reuseId) prev!!.stationaryFrames + 1 else 1,
            lastSeenMs = nowMs
        ).also { lockedCueCircle = it }
    }

    private fun solvePolarAimFromCueCircle(
        buffer: PixelBuffer,
        table: DetectedTable,
        cueCircle: TrackedCircle,
        previousOverlayResult: FrameAnalysisResult?,
        nowMs: Long
    ): DetectedAimLine? {
        val origin = cueCircle.center
        val r = cueCircle.radius.coerceAtLeast(6f)
        val feltHsv = floatArrayOf(table.feltHue, table.feltSaturation, table.feltValue)
        val feltLum = ColorMath.luminance(table.feltColorArgb)
        val hsv = FloatArray(3)
        val ignoredSegments = buildIgnoredOverlaySegments(previousOverlayResult)
        val ignoreDistSq = max(7.5f, r * 0.48f).let { it * it }
        val prevOverlayGhost = previousOverlayResult?.shotGuides?.firstOrNull()?.ghostBallCenter

        // Coarse 180-ray Polar Scan (step 2 deg) strictly anchored on cueCircle.center
        data class PolarEval(
            val rad: Double,
            val dir: Pt,
            val stickScore: Float,
            val rayScore: Float,
            val darkFraction: Float,
            val rayEnd: Pt,
            val combinedScore: Float
        )

        fun evalRay(rad: Double): PolarEval {
            val dir = Pt(cos(rad).toFloat(), sin(rad).toFloat()).normalized()
            val stickSc = scoreCueStickBack(
                buffer, table, origin, r, dir, feltHsv, feltLum, hsv
            )
            val rayTrace = scorePolarFaintOrWhiteRay(
                buffer, table, origin, dir, r, feltHsv, feltLum, hsv, ignoredSegments, ignoreDistSq
            )
            val cleanRaySc = rayTrace.score * (1f - rayTrace.darkOutlineFrac * 0.72f)
            val combined = stickSc * 0.46f + cleanRaySc * 0.54f
            return PolarEval(rad, dir, stickSc, cleanRaySc, rayTrace.darkOutlineFrac, rayTrace.endPoint, combined)
        }

        val coarseList = ArrayList<PolarEval>(180)
        for (deg in 0 until 360 step 2) {
            coarseList.add(evalRay(deg * PI / 180.0))
        }
        coarseList.sortByDescending { it.combinedScore }

        val topPeaks = ArrayList<PolarEval>(4)
        for (item in coarseList) {
            if (topPeaks.none { prev ->
                    val d = abs(atan2(sin(item.rad - prev.rad), cos(item.rad - prev.rad)) * 180.0 / PI)
                    d < 10.0
                }
            ) {
                topPeaks.add(item)
                if (topPeaks.size >= 4) break
            }
        }
        if (topPeaks.isEmpty()) return null

        // Fine 0.25-deg refinement + Hollow Ghost Circle probe along top peaks
        var bestEval = topPeaks.first()
        for (peak in topPeaks) {
            var off = -3.5
            while (off <= 3.51) {
                val cand = evalRay(peak.rad + off * PI / 180.0)
                if (cand.combinedScore > bestEval.combinedScore) {
                    bestEval = cand
                }
                off += 0.25
            }
        }

        // 1. Direct Ghost-Ball Circle Lock (O(1) around lockedGhostCircle, else table-wide hollow ring scan)
        val directGhost = locateOrTrackGhostCircle(
            buffer = buffer,
            table = table,
            cueOrigin = origin,
            cueRadius = r,
            feltHsv = feltHsv,
            feltLum = feltLum,
            hsv = hsv,
            prevOverlayGhost = prevOverlayGhost
        )
        // 2. Fallback probe along best polar ray if table-wide scan missed
        val ghostMatch = directGhost ?: findGhostCircleAlongRay(
            buffer = buffer,
            table = table,
            cueOrigin = origin,
            dir = bestEval.dir,
            cueRadius = r,
            feltHsv = feltHsv,
            feltLum = feltLum,
            hsv = hsv,
            prevOverlayGhost = prevOverlayGhost,
            hasStickOrRaySupport = bestEval.stickScore >= 0.22f || bestEval.rayScore >= 0.24f
        )

        var finalDir = bestEval.dir
        var finalEnd = bestEval.rayEnd
        var ghostId = 0L
        var sourceTag = "POLAR_CIRCLE"

        if (ghostMatch != null) {
            val ghostDir = (ghostMatch.center - origin).normalized()
            if (ghostDir.length() > 0.5f) {
                val gDelta = abs(
                    atan2(
                        sin(atan2(ghostDir.y.toDouble(), ghostDir.x.toDouble()) - bestEval.rad),
                        cos(atan2(ghostDir.y.toDouble(), ghostDir.x.toDouble()) - bestEval.rad)
                    ) * 180.0 / PI
                )
                if (directGhost != null || gDelta <= 8.5) {
                    finalDir = ghostDir
                    finalEnd = ghostMatch.center
                    sourceTag = "CIRCLE_TO_RING"
                    val prevG = lockedGhostCircle
                    ghostId = if (prevG != null && prevG.center.distanceTo(ghostMatch.center) <= r * 1.45f) {
                        prevG.circleId
                    } else {
                        nextCircleId++
                    }
                    lockedGhostCircle = TrackedCircle(
                        circleId = ghostId,
                        role = CircleRole.GHOST_RING,
                        center = ghostMatch.center,
                        radius = r * 0.94f,
                        confidence = ghostMatch.score,
                        stationaryFrames = if (prevG != null && prevG.circleId == ghostId) prevG.stationaryFrames + 1 else 1,
                        lastSeenMs = nowMs
                    )
                }
            }
        } else {
            lockedGhostCircle = null
        }

        // Verify at least one authentic aiming cue exists (prevents false positive on idle cue ball)
        val hasGenuineAim = bestEval.stickScore >= 0.28f ||
            bestEval.rayScore >= 0.36f ||
            (ghostId > 0L && (bestEval.stickScore >= 0.16f || bestEval.rayScore >= 0.18f))
        if (!hasGenuineAim) return null

        val angleDeg = ((atan2(finalDir.y.toDouble(), finalDir.x.toDouble()) * 180.0 / PI).toFloat() % 360f + 360f) % 360f
        val lineLen = max(r * 1.5f, origin.distanceTo(finalEnd))
        val ghostBonus = if (ghostId > 0L) 0.14f else 0f
        val conf = (bestEval.rayScore * 0.44f + bestEval.stickScore * 0.36f + cueCircle.confidence * 0.20f + ghostBonus)
            .coerceIn(0f, 1f)

        return DetectedAimLine(
            cueOrigin = origin,
            cueRadius = r,
            direction = finalDir,
            angleDeg = angleDeg,
            lineEndPoint = finalEnd,
            lineLengthPx = lineLen,
            forwardScore = bestEval.rayScore,
            stickScore = bestEval.stickScore,
            confidence = conf,
            cueCircleId = cueCircle.circleId,
            ghostCircleId = ghostId,
            detectionSource = sourceTag,
            ghostCircleCenter = if (ghostId > 0L) lockedGhostCircle?.center else null
        )
    }

    private fun scoreCueCircleCandidate(
        buffer: PixelBuffer,
        center: Pt,
        expectedR: Float,
        feltArgb: Int,
        feltHsv: FloatArray,
        hsv: FloatArray
    ): Float {
        val sampleR = (expectedR * 0.85f).roundToInt().coerceAtLeast(4)
        val innerRSq = (expectedR * 0.72f) * (expectedR * 0.72f)
        val ringMinSq = (expectedR * 0.40f) * (expectedR * 0.40f)
        val outerRSq = (sampleR * sampleR).toFloat()
        val step = max(1, sampleR / 4)

        var innerWhite = 0
        var innerColored = 0
        var innerTotal = 0
        var outerChromaOrDark = 0
        var outerTotal = 0

        for (dy in -sampleR..sampleR step step) {
            val py = (center.y + dy).roundToInt().coerceIn(0, buffer.height - 1)
            for (dx in -sampleR..sampleR step step) {
                val dSq = (dx * dx + dy * dy).toFloat()
                if (dSq > outerRSq) continue
                val px = (center.x + dx).roundToInt().coerceIn(0, buffer.width - 1)
                ColorMath.rgbToHsv(buffer.getPixel(px, py), hsv)
                val s = hsv[1]
                val v = hsv[2]
                if (dSq <= innerRSq) {
                    innerTotal++
                    if (s <= 0.26f && v >= 0.65f) innerWhite++
                    if (s >= 0.34f && v >= 0.20f) innerColored++
                }
                if (dSq >= ringMinSq) {
                    outerTotal++
                    if ((s >= 0.30f && v >= 0.22f) || v <= 0.20f) outerChromaOrDark++
                }
            }
        }
        if (innerTotal < 5 || innerColored > 1) return 0f
        val discScore = (innerWhite.toFloat() / innerTotal) -
            (if (outerTotal > 0) outerChromaOrDark.toFloat() / outerTotal else 0f) * 0.95f
        if (discScore < 0.44f) return 0f

        // 8-Ray Radial Symmetry: confirms round ball shape (rejects white UI boxes, cue stripes, lines)
        var validRays = 0
        var minEdge = Float.MAX_VALUE
        var maxEdge = 0f
        for (i in 0 until 8) {
            val a = 2.0 * PI * i / 8.0
            val rx = cos(a).toFloat()
            val ry = sin(a).toFloat()
            var lastWhiteD = -1f
            var d = expectedR * 0.35f
            while (d <= expectedR * 1.48f) {
                val sx = (center.x + rx * d).roundToInt()
                val sy = (center.y + ry * d).roundToInt()
                if (sx !in 0 until buffer.width || sy !in 0 until buffer.height) break
                val c = buffer.getPixel(sx, sy)
                ColorMath.rgbToHsv(c, hsv)
                if (hsv[1] <= 0.32f && hsv[2] >= 0.56f) {
                    lastWhiteD = d
                } else if (lastWhiteD > 0f) {
                    break
                }
                d += 1.0f
            }
            if (lastWhiteD in (expectedR * 0.64f)..(expectedR * 1.32f)) {
                validRays++
                minEdge = min(minEdge, lastWhiteD)
                maxEdge = max(maxEdge, lastWhiteD)
            }
        }
        if (validRays < 5) return 0f
        val spread = if (maxEdge > minEdge) maxEdge - minEdge else 0f
        val symBonus = (1f - spread / max(4f, expectedR * 0.72f)).coerceIn(0f, 1f)

        // Ensure surrounding outside ring has felt or table background, not solid white wall
        var nonWhiteOutside = 0
        for (i in 0 until 8) {
            val a = 2.0 * PI * i / 8.0
            val sx = (center.x + cos(a).toFloat() * expectedR * 1.35f).roundToInt().coerceIn(0, buffer.width - 1)
            val sy = (center.y + sin(a).toFloat() * expectedR * 1.35f).roundToInt().coerceIn(0, buffer.height - 1)
            val c = buffer.getPixel(sx, sy)
            ColorMath.rgbToHsv(c, hsv)
            if (hsv[1] > 0.25f || hsv[2] < 0.62f || isFeltPixel(c, feltArgb, feltHsv, hsv)) {
                nonWhiteOutside++
            }
        }
        if (nonWhiteOutside < 5) return 0f

        return (discScore * 0.62f + symBonus * 0.38f).coerceIn(0f, 1f)
    }

    private data class PolarRayTrace(
        val score: Float,
        val darkOutlineFrac: Float,
        val endPoint: Pt
    )

    private fun scorePolarFaintOrWhiteRay(
        buffer: PixelBuffer,
        table: DetectedTable,
        origin: Pt,
        dir: Pt,
        r: Float,
        feltHsv: FloatArray,
        feltLum: Float,
        hsv: FloatArray,
        ignoredSegments: List<Pair<Pt, Pt>>,
        ignoreDistSq: Float
    ): PolarRayTrace {
        val step = max(2.2f, r * 0.22f)
        val startD = r * 1.15f
        val maxD = min(max(table.bounds.width, table.bounds.height), r * 18f)
        val px = -dir.y
        val py = dir.x
        val coreOff = 1.4f
        val flankOff = max(4.2f, r * 0.38f)
        val darkOff = max(2.3f, r * 0.16f)

        var totalSteps = 0
        var weightedHits = 0f
        var darkBorderHits = 0
        var missStreak = 0
        var darkObstacleStreak = 0
        var lastHit = origin + dir * startD
        var firstHit: Pt? = null

        var d = startD
        while (d <= maxD) {
            val sx = origin.x + dir.x * d
            val sy = origin.y + dir.y * d
            val pt = Pt(sx, sy)
            if (sx !in 3f..(buffer.width - 4f) || sy !in 3f..(buffer.height - 4f) ||
                !table.bounds.contains(pt, margin = 1f)
            ) {
                break
            }
            if (ignoredSegments.isNotEmpty() && isNearSegmentSq(sx, sy, ignoredSegments, ignoreDistSq)) {
                d += step
                continue
            }

            totalSteps++
            val cPx = buffer.getPixel(sx.roundToInt(), sy.roundToInt())
            val pPx = buffer.getPixel((sx + px * coreOff).roundToInt(), (sy + py * coreOff).roundToInt())
            val nPx = buffer.getPixel((sx - px * coreOff).roundToInt(), (sy - py * coreOff).roundToInt())

            val fl1Px = buffer.getPixel((sx + px * flankOff).roundToInt(), (sy + py * flankOff).roundToInt())
            val fl2Px = buffer.getPixel((sx - px * flankOff).roundToInt(), (sy - py * flankOff).roundToInt())

            val f1Lum = ColorMath.luminance(fl1Px)
            val f2Lum = ColorMath.luminance(fl2Px)
            val f1Felt = isFeltPixel(fl1Px, table.feltColorArgb, feltHsv, hsv)
            val f2Felt = isFeltPixel(fl2Px, table.feltColorArgb, feltHsv, hsv)
            val f1White = isBrightWhite(fl1Px, feltLum, hsv)
            val f2White = isBrightWhite(fl2Px, feltLum, hsv)

            val centerMaxLum = max(
                ColorMath.luminance(cPx),
                max(ColorMath.luminance(pPx), ColorMath.luminance(nPx))
            )
            val brightCore = isBrightWhite(cPx, feltLum, hsv) ||
                isBrightWhite(pPx, feltLum, hsv) ||
                isBrightWhite(nPx, feltLum, hsv)

            // Contrast-relative check catches faint/semi-transparent/blurry guidelines cleanly!
            val flankAvgLum = 0.5f * (f1Lum + f2Lum)
            val faintCore = (f1Felt && f2Felt) &&
                (centerMaxLum - flankAvgLum >= 0.065f) &&
                run {
                    ColorMath.rgbToHsv(cPx, hsv)
                    hsv[1] <= feltHsv[1] - 0.04f || centerMaxLum >= feltLum + 0.075f
                }

            val isThinLineSample = (brightCore && (!f1White || !f2White) && (f1Felt || f2Felt)) || faintCore

            if (isThinLineSample) {
                if (firstHit == null) firstHit = pt
                lastHit = pt
                weightedHits += if (brightCore && f1Felt && f2Felt) 1.0f else if (brightCore) 0.72f else 0.68f
                missStreak = 0
                darkObstacleStreak = 0

                val df1 = buffer.getPixel((sx + px * darkOff).roundToInt(), (sy + py * darkOff).roundToInt())
                val df2 = buffer.getPixel((sx - px * darkOff).roundToInt(), (sy - py * darkOff).roundToInt())
                val d1 = !isFeltPixel(df1, table.feltColorArgb, feltHsv, hsv) &&
                    ColorMath.luminance(df1).let { it <= 0.30f && it < feltLum * 0.70f }
                val d2 = !isFeltPixel(df2, table.feltColorArgb, feltHsv, hsv) &&
                    ColorMath.luminance(df2).let { it <= 0.30f && it < feltLum * 0.70f }
                if (d1 && d2) darkBorderHits++
            } else {
                if (firstHit == null && d > r * 2.4f) break
                val isOpaqueBall = !brightCore && !isFeltPixel(cPx, table.feltColorArgb, feltHsv, hsv) && run {
                    ColorMath.rgbToHsv(cPx, hsv)
                    hsv[1] >= 0.28f || hsv[2] <= 0.46f
                }
                if (isOpaqueBall) {
                    darkObstacleStreak++
                    if (darkObstacleStreak >= 2) break
                } else {
                    darkObstacleStreak = 0
                }
                missStreak++
                if (missStreak * step > r * 1.45f && d > startD + r * 2.0f) break
            }
            d += step
        }

        val span = if (firstHit != null) lastHit.distanceTo(firstHit) else 0f
        val cov = if (totalSteps >= 3) (weightedHits / max(1f, weightedHits + missStreak * 0.85f)).coerceIn(0f, 1f) else 0f
        val lenFactor = (span / max(48f, r * 7.5f)).coerceIn(0f, 1f)
        val rawScore = if (firstHit != null && span >= r * 1.15f) {
            (cov * 0.52f + lenFactor * 0.48f).coerceIn(0f, 1f)
        } else {
            0f
        }
        val darkFrac = if (weightedHits >= 4f) (darkBorderHits / weightedHits).coerceIn(0f, 1f) else 0f
        return PolarRayTrace(rawScore, darkFrac, lastHit)
    }

    private fun scoreCueStickBack(
        buffer: PixelBuffer,
        table: DetectedTable,
        cueOrigin: Pt,
        r: Float,
        forwardDir: Pt,
        feltHsv: FloatArray,
        feltLum: Float,
        hsv: FloatArray
    ): Float {
        val railInset = max(2.5f, table.cushionInsetPx * 0.45f)
        val playableFelt = table.bounds.inset(railInset, railInset)
        val backDx = -forwardDir.x
        val backDy = -forwardDir.y
        val perpX = -forwardDir.y
        val perpY = forwardDir.x
        val step = max(3.5f, r * 0.26f)
        val flank = max(6.5f, r * 0.68f)
        val startD = r * 1.42f
        val nearEndD = startD + r * 6.5f
        val maxD = min(max(buffer.width, buffer.height) * 0.35f, r * 14f)
        val nOff = max(3.2f, r * 0.24f)

        var samples = 0
        var shaftHits = 0f
        var inlayHits = 0f
        var nearSamples = 0
        var nearHits = 0f
        var d = startD
        while (d <= maxD) {
            val sxF = cueOrigin.x + backDx * d
            val syF = cueOrigin.y + backDy * d
            val sx = sxF.roundToInt()
            val sy = syF.roundToInt()
            if (sx !in 2 until (buffer.width - 2) || sy !in 2 until (buffer.height - 2) ||
                !playableFelt.contains(Pt(sxF, syF))
            ) {
                break
            }

            val px = buffer.getPixel(sx, sy)
            val nonFelt = !isFeltPixel(px, table.feltColorArgb, feltHsv, hsv)
            val f1 = isFeltPixel(
                buffer.getPixel((sx + perpX * flank).roundToInt().coerceIn(0, buffer.width - 1), (sy + perpY * flank).roundToInt().coerceIn(0, buffer.height - 1)),
                table.feltColorArgb, feltHsv, hsv
            )
            val f2 = isFeltPixel(
                buffer.getPixel((sx - perpX * flank).roundToInt().coerceIn(0, buffer.width - 1), (sy - perpY * flank).roundToInt().coerceIn(0, buffer.height - 1)),
                table.feltColorArgb, feltHsv, hsv
            )
            val flankScore = when {
                f1 && f2 -> 1.0f
                f1 || f2 -> 0.25f
                else -> 0.0f
            }

            val centerWhite = isBrightWhite(px, feltLum, hsv)
            val n1W = isBrightWhite(buffer.getPixel((sx + perpX * nOff).roundToInt().coerceIn(0, buffer.width - 1), (sy + perpY * nOff).roundToInt().coerceIn(0, buffer.height - 1)), feltLum, hsv)
            val n2W = isBrightWhite(buffer.getPixel((sx - perpX * nOff).roundToInt().coerceIn(0, buffer.width - 1), (sy - perpY * nOff).roundToInt().coerceIn(0, buffer.height - 1)), feltLum, hsv)
            val thinWhiteInlay = centerWhite && (!n1W || !n2W)

            samples++
            if (nonFelt) {
                if (thinWhiteInlay) {
                    inlayHits += flankScore
                    if (d <= nearEndD) nearHits += flankScore
                } else {
                    shaftHits += flankScore
                    if (d <= nearEndD) nearHits += flankScore
                }
            }
            if (d <= nearEndD) nearSamples++
            d += step
        }
        if (samples < 3) return 0f
        val hasShaft = shaftHits >= max(1.5f, samples * 0.16f)
        val total = if (hasShaft) shaftHits + inlayHits else shaftHits
        if (nearSamples >= 4 && (nearHits / nearSamples) < 0.14f) return 0f
        return (total / max(samples, 5)).coerceIn(0f, 1f)
    }

    private data class RingMatch(val center: Pt, val score: Float)

    private fun locateOrTrackGhostCircle(
        buffer: PixelBuffer,
        table: DetectedTable,
        cueOrigin: Pt,
        cueRadius: Float,
        feltHsv: FloatArray,
        feltLum: Float,
        hsv: FloatArray,
        prevOverlayGhost: Pt?
    ): RingMatch? {
        val ringR = (cueRadius * 0.94f).coerceAtLeast(5.5f)
        val innerR = ringR * 0.42f
        val outerR = ringR * 1.28f
        val innerBounds = table.bounds.inset(ringR * 0.65f, ringR * 0.65f)

        fun scoreRing(cx: Float, cy: Float): Float {
            if (!innerBounds.contains(Pt(cx, cy))) return 0f
            if (Pt(cx, cy).distanceTo(cueOrigin) < cueRadius * 2.10f) return 0f
            if (prevOverlayGhost != null && Pt(cx, cy).distanceTo(prevOverlayGhost) <= 4.0f &&
                lockedGhostCircle?.center?.distanceTo(prevOverlayGhost) ?: 99f > 6.0f
            ) {
                return 0f
            }
            var rimHits = 0
            var rimBallPaint = 0
            for (i in 0 until 12) {
                val a = 2.0 * PI * i / 12.0
                val sx = (cx + cos(a).toFloat() * ringR).roundToInt().coerceIn(0, buffer.width - 1)
                val sy = (cy + sin(a).toFloat() * ringR).roundToInt().coerceIn(0, buffer.height - 1)
                val px = buffer.getPixel(sx, sy)
                if (isDimOrBrightWhite(px, feltLum, hsv)) {
                    rimHits++
                } else if (!isFeltPixel(px, table.feltColorArgb, feltHsv, hsv)) {
                    ColorMath.rgbToHsv(px, hsv)
                    if (hsv[1] >= 0.30f || hsv[2] <= 0.28f) rimBallPaint++
                }
            }
            if (rimHits < 7 || rimBallPaint >= 5) return 0f

            var innerWhite = 0
            var innerPaint = 0
            fun checkInner(ix: Int, iy: Int) {
                val px = buffer.getPixel(ix, iy)
                if (isDimOrBrightWhite(px, feltLum, hsv)) {
                    innerWhite++
                } else if (!isFeltPixel(px, table.feltColorArgb, feltHsv, hsv)) {
                    ColorMath.rgbToHsv(px, hsv)
                    if (hsv[1] >= 0.28f || hsv[2] <= 0.26f) innerPaint++
                }
            }
            checkInner(cx.roundToInt().coerceIn(0, buffer.width - 1), cy.roundToInt().coerceIn(0, buffer.height - 1))
            for (i in 0 until 4) {
                val a = i * (PI / 2.0)
                checkInner(
                    (cx + cos(a).toFloat() * innerR).roundToInt().coerceIn(0, buffer.width - 1),
                    (cy + sin(a).toFloat() * innerR).roundToInt().coerceIn(0, buffer.height - 1)
                )
            }
            if (innerWhite >= 2 || innerPaint >= 1) return 0f

            var outerWhite = 0
            for (i in 0 until 8) {
                val a = i * (PI / 4.0)
                val sx = (cx + cos(a).toFloat() * outerR).roundToInt().coerceIn(0, buffer.width - 1)
                val sy = (cy + sin(a).toFloat() * outerR).roundToInt().coerceIn(0, buffer.height - 1)
                val px = buffer.getPixel(sx, sy)
                if (!isFeltPixel(px, table.feltColorArgb, feltHsv, hsv) && isDimOrBrightWhite(px, feltLum, hsv)) {
                    outerWhite++
                }
            }
            if (outerWhite >= 4) return 0f

            return (rimHits / 12f * 0.58f + (1f - (innerWhite + innerPaint) / 5f) * 0.25f + (1f - outerWhite / 8f) * 0.17f)
                .coerceIn(0f, 1f)
        }

        // 1. O(1) Fast local re-lock around previously tracked Ghost-Ball Circle
        val prevG = lockedGhostCircle
        if (prevG != null) {
            val searchR = max(8, (cueRadius * 1.45f).roundToInt())
            val stepL = max(2, searchR / 5)
            var bestLocal: RingMatch? = null
            for (dy in -searchR..searchR step stepL) {
                for (dx in -searchR..searchR step stepL) {
                    val cx = prevG.center.x + dx
                    val cy = prevG.center.y + dy
                    val sc = scoreRing(cx, cy)
                    if (sc >= 0.52f && (bestLocal == null || sc > bestLocal.score)) {
                        bestLocal = RingMatch(Pt(cx, cy), sc)
                    }
                }
            }
            if (bestLocal != null) {
                var refPt = bestLocal.center
                var refSc = bestLocal.score
                for (dy in -2..2) {
                    for (dx in -2..2) {
                        val sc = scoreRing(bestLocal.center.x + dx, bestLocal.center.y + dy)
                        if (sc > refSc) {
                            refSc = sc
                            refPt = Pt(bestLocal.center.x + dx, bestLocal.center.y + dy)
                        }
                    }
                }
                val base = refPt
                val subOffsets = floatArrayOf(-0.7f, -0.35f, 0f, 0.35f, 0.7f)
                for (sy in subOffsets) {
                    for (sx in subOffsets) {
                        val sc = scoreRing(base.x + sx, base.y + sy)
                        if (sc > refSc) {
                            refSc = sc
                            refPt = Pt(base.x + sx, base.y + sy)
                        }
                    }
                }
                return RingMatch(refPt, refSc)
            }
        }

        // 2. Fast table-wide hollow Ghost-Ball scan (8-point rim prefilter + stick/ray alignment required)
        val step = max(3, (cueRadius * 0.30f).roundToInt())
        val x0 = innerBounds.left.roundToInt().coerceIn(2, buffer.width - 3)
        val y0 = innerBounds.top.roundToInt().coerceIn(2, buffer.height - 3)
        val x1 = innerBounds.right.roundToInt().coerceIn(x0 + 4, buffer.width - 2)
        val y1 = innerBounds.bottom.roundToInt().coerceIn(y0 + 4, buffer.height - 2)
        val rInt = ringR.roundToInt().coerceAtLeast(5)
        val rDiag = (ringR * 0.707f).roundToInt().coerceAtLeast(3)
        val pocketCenters = TablePocketMapper.pocketsFromTable(table).pockets.map { it.center }
        val pocketExclSq = max(10f, min(table.bounds.width, table.bounds.height) * 0.055f).let { it * it }

        var bestMatch: RingMatch? = null
        var bestTotalScore = 0f
        for (y in y0 until y1 step step) {
            for (x in x0 until x1 step step) {
                val cPx = buffer.getPixel(x, y)
                if (isDimOrBrightWhite(cPx, feltLum, hsv)) continue
                val rimHitQuick =
                    isDimOrBrightWhite(buffer.getPixel((x + rInt).coerceAtMost(buffer.width - 1), y), feltLum, hsv) ||
                    isDimOrBrightWhite(buffer.getPixel((x - rInt).coerceAtLeast(0), y), feltLum, hsv) ||
                    isDimOrBrightWhite(buffer.getPixel(x, (y + rInt).coerceAtMost(buffer.height - 1)), feltLum, hsv) ||
                    isDimOrBrightWhite(buffer.getPixel(x, (y - rInt).coerceAtLeast(0)), feltLum, hsv) ||
                    isDimOrBrightWhite(buffer.getPixel((x + rDiag).coerceAtMost(buffer.width - 1), (y + rDiag).coerceAtMost(buffer.height - 1)), feltLum, hsv) ||
                    isDimOrBrightWhite(buffer.getPixel((x - rDiag).coerceAtLeast(0), (y - rDiag).coerceAtLeast(0)), feltLum, hsv) ||
                    isDimOrBrightWhite(buffer.getPixel((x + rDiag).coerceAtMost(buffer.width - 1), (y - rDiag).coerceAtLeast(0)), feltLum, hsv) ||
                    isDimOrBrightWhite(buffer.getPixel((x - rDiag).coerceAtLeast(0), (y + rDiag).coerceAtMost(buffer.height - 1)), feltLum, hsv)
                if (!rimHitQuick) continue

                val pt = Pt(x.toFloat(), y.toFloat())
                if (pocketCenters.any { p -> (p.x - pt.x) * (p.x - pt.x) + (p.y - pt.y) * (p.y - pt.y) <= pocketExclSq }) {
                    continue
                }
                val sc = scoreRing(pt.x, pt.y)
                if (sc >= 0.54f) {
                    val distFromCue = pt.distanceTo(cueOrigin)
                    val dirToGhost = (pt - cueOrigin).normalized()
                    if (!isCueToGhostPathClear(buffer, table, cueOrigin, pt, dirToGhost, cueRadius, feltHsv, feltLum, hsv)) continue
                    val stickSc = scoreCueStickBack(buffer, table, cueOrigin, cueRadius, dirToGhost, feltHsv, feltLum, hsv)
                    val raySc = scorePolarFaintOrWhiteRay(
                        buffer, table, cueOrigin, dirToGhost, cueRadius, feltHsv, feltLum, hsv, emptyList(), 0f
                    ).score
                    if (distFromCue < cueRadius * 3.2f && stickSc < 0.25f) continue
                    if (stickSc < 0.16f && raySc < 0.24f) continue
                    val totalSc = sc * 0.35f + stickSc * 0.35f + raySc * 0.30f
                    if (totalSc > bestTotalScore) {
                        bestTotalScore = totalSc
                        bestMatch = RingMatch(pt, sc)
                    }
                }
            }
        }
        val coarse = bestMatch ?: return null
        var refPt = coarse.center
        var refSc = coarse.score
        for (dy in -2..2) {
            for (dx in -2..2) {
                val sc = scoreRing(coarse.center.x + dx, coarse.center.y + dy)
                if (sc > refSc) {
                    refSc = sc
                    refPt = Pt(coarse.center.x + dx, coarse.center.y + dy)
                }
            }
        }
        val base = refPt
        val subOffsets = floatArrayOf(-0.7f, -0.35f, 0f, 0.35f, 0.7f)
        for (sy in subOffsets) {
            for (sx in subOffsets) {
                val sc = scoreRing(base.x + sx, base.y + sy)
                if (sc > refSc) {
                    refSc = sc
                    refPt = Pt(base.x + sx, base.y + sy)
                }
            }
        }
        return RingMatch(refPt, refSc)
    }

    private fun findGhostCircleAlongRay(
        buffer: PixelBuffer,
        table: DetectedTable,
        cueOrigin: Pt,
        dir: Pt,
        cueRadius: Float,
        feltHsv: FloatArray,
        feltLum: Float,
        hsv: FloatArray,
        prevOverlayGhost: Pt?,
        hasStickOrRaySupport: Boolean
    ): RingMatch? {
        val ringR = (cueRadius * 0.94f).coerceAtLeast(5.5f)
        val innerR = ringR * 0.42f
        val outerR = ringR * 1.28f
        val minT = cueRadius * 2.15f
        val maxT = min(max(table.bounds.width, table.bounds.height), hypot(table.bounds.width.toDouble(), table.bounds.height.toDouble()).toFloat())
        val innerBounds = table.bounds.inset(ringR * 0.65f, ringR * 0.65f)

        fun scoreRing(cx: Float, cy: Float): Float {
            if (!innerBounds.contains(Pt(cx, cy))) return 0f
            if (!hasStickOrRaySupport && prevOverlayGhost != null && Pt(cx, cy).distanceTo(prevOverlayGhost) <= 5.0f) {
                return 0f
            }
            var rimHits = 0
            var rimBallPaint = 0
            for (i in 0 until 12) {
                val a = 2.0 * PI * i / 12.0
                val sx = (cx + cos(a).toFloat() * ringR).roundToInt().coerceIn(0, buffer.width - 1)
                val sy = (cy + sin(a).toFloat() * ringR).roundToInt().coerceIn(0, buffer.height - 1)
                val px = buffer.getPixel(sx, sy)
                if (isDimOrBrightWhite(px, feltLum, hsv)) {
                    rimHits++
                } else if (!isFeltPixel(px, table.feltColorArgb, feltHsv, hsv)) {
                    ColorMath.rgbToHsv(px, hsv)
                    if (hsv[1] >= 0.30f || hsv[2] <= 0.28f) rimBallPaint++
                }
            }
            if (rimHits < 7 || rimBallPaint >= 5) return 0f

            var innerWhite = 0
            var innerPaint = 0
            fun checkInner(ix: Int, iy: Int) {
                val px = buffer.getPixel(ix, iy)
                if (isDimOrBrightWhite(px, feltLum, hsv)) {
                    innerWhite++
                } else if (!isFeltPixel(px, table.feltColorArgb, feltHsv, hsv)) {
                    ColorMath.rgbToHsv(px, hsv)
                    if (hsv[1] >= 0.28f || hsv[2] <= 0.26f) innerPaint++
                }
            }
            checkInner(cx.roundToInt().coerceIn(0, buffer.width - 1), cy.roundToInt().coerceIn(0, buffer.height - 1))
            for (i in 0 until 4) {
                val a = i * (PI / 2.0)
                checkInner(
                    (cx + cos(a).toFloat() * innerR).roundToInt().coerceIn(0, buffer.width - 1),
                    (cy + sin(a).toFloat() * innerR).roundToInt().coerceIn(0, buffer.height - 1)
                )
            }
            if (innerWhite >= 2 || innerPaint >= 1) return 0f

            var outerWhite = 0
            for (i in 0 until 8) {
                val a = i * (PI / 4.0)
                val sx = (cx + cos(a).toFloat() * outerR).roundToInt().coerceIn(0, buffer.width - 1)
                val sy = (cy + sin(a).toFloat() * outerR).roundToInt().coerceIn(0, buffer.height - 1)
                val px = buffer.getPixel(sx, sy)
                if (!isFeltPixel(px, table.feltColorArgb, feltHsv, hsv) && isDimOrBrightWhite(px, feltLum, hsv)) {
                    outerWhite++
                }
            }
            if (outerWhite >= 4) return 0f

            return (rimHits / 12f * 0.58f + (1f - (innerWhite + innerPaint) / 5f) * 0.25f + (1f - outerWhite / 8f) * 0.17f)
                .coerceIn(0f, 1f)
        }

        var best: RingMatch? = null
        val step = max(3.5f, cueRadius * 0.30f)
        var t = minT
        while (t <= maxT) {
            val pt = cueOrigin + dir * t
            if (!innerBounds.contains(pt)) break
            val sc = scoreRing(pt.x, pt.y)
            if (sc >= 0.52f && (best == null || sc > best.score)) {
                best = RingMatch(pt, sc)
                if (sc >= 0.78f) break
            }
            t += step
        }

        val coarse = best ?: return null
        var refinedPt = coarse.center
        var refinedSc = coarse.score
        for (dy in -2..2) {
            for (dx in -2..2) {
                val sc = scoreRing(coarse.center.x + dx, coarse.center.y + dy)
                if (sc > refinedSc) {
                    refinedSc = sc
                    refinedPt = Pt(coarse.center.x + dx, coarse.center.y + dy)
                }
            }
        }
        return RingMatch(refinedPt, refinedSc)
    }

    private fun refineWhiteDiscCentroid(buffer: PixelBuffer, approx: Pt, searchR: Float, hsv: FloatArray): Pt {
        val rInt = searchR.roundToInt().coerceAtLeast(4)
        var sx = 0f
        var sy = 0f
        var count = 0
        val step = max(1, rInt / 6)
        for (dy in -rInt..rInt step step) {
            for (dx in -rInt..rInt step step) {
                if (dx * dx + dy * dy > searchR * searchR) continue
                val x = (approx.x + dx).roundToInt().coerceIn(0, buffer.width - 1)
                val y = (approx.y + dy).roundToInt().coerceIn(0, buffer.height - 1)
                ColorMath.rgbToHsv(buffer.getPixel(x, y), hsv)
                if (hsv[1] <= 0.30f && hsv[2] >= 0.58f) {
                    sx += x
                    sy += y
                    count++
                }
            }
        }
        return if (count >= 4) Pt(sx / count, sy / count) else approx
    }

    private fun measureCueRadiusFromCircle(
        buffer: PixelBuffer,
        center: Pt,
        minBound: Float,
        maxBound: Float,
        fallbackR: Float,
        feltArgb: Int,
        feltHsv: FloatArray,
        hsv: FloatArray
    ): Float {
        val scanEnd = maxBound + 4f
        val startD = max(3.0f, minBound * 0.45f)
        val radii = ArrayList<Float>(12)
        for (i in 0 until 12) {
            val angle = 2.0 * PI * i / 12.0
            val rx = cos(angle).toFloat()
            val ry = sin(angle).toFloat()
            var lastBallD = -1f
            var consecFelt = 0
            var d = startD
            while (d <= scanEnd) {
                val sx = (center.x + rx * d).roundToInt()
                val sy = (center.y + ry * d).roundToInt()
                if (sx !in 0 until buffer.width || sy !in 0 until buffer.height) break
                val px = buffer.getPixel(sx, sy)
                if (isFeltPixel(px, feltArgb, feltHsv, hsv)) {
                    consecFelt++
                    if (consecFelt >= 3 && lastBallD in minBound..maxBound) {
                        radii.add(lastBallD)
                        break
                    }
                } else {
                    ColorMath.rgbToHsv(px, hsv)
                    val isCue = (hsv[1] <= 0.32f && hsv[2] >= 0.52f) || (d <= minBound * 0.85f && hsv[2] >= 0.25f)
                    if (isCue) {
                        lastBallD = d
                        consecFelt = 0
                    } else {
                        consecFelt++
                    }
                }
                d += 0.5f
            }
        }
        if (radii.size < 4) return fallbackR
        radii.sort()
        val med = if (radii.size % 2 == 1) radii[radii.size / 2] else (radii[radii.size / 2 - 1] + radii[radii.size / 2]) * 0.5f
        return med.coerceIn(minBound, maxBound)
    }

    private fun isBrightWhite(argb: Int, feltLum: Float, hsv: FloatArray): Boolean {
        ColorMath.rgbToHsv(argb, hsv)
        if (hsv[1] <= 0.30f && hsv[2] >= 0.70f) return true
        return hsv[1] <= 0.40f && hsv[2] >= 0.72f && ColorMath.luminance(argb) >= max(0.64f, feltLum + 0.24f)
    }

    private fun isDimOrBrightWhite(argb: Int, feltLum: Float, hsv: FloatArray): Boolean {
        if (isBrightWhite(argb, feltLum, hsv)) return true
        ColorMath.rgbToHsv(argb, hsv)
        val lum = ColorMath.luminance(argb)
        return (hsv[1] <= 0.36f && hsv[2] >= 0.60f && lum >= max(0.52f, feltLum + 0.14f)) ||
            (hsv[1] <= 0.44f && hsv[2] >= 0.65f && lum >= feltLum + 0.18f)
    }

    private fun isFeltPixel(px: Int, feltArgb: Int, feltHsv: FloatArray, scratch: FloatArray): Boolean {
        ColorMath.rgbToHsv(px, scratch)
        if (scratch[1] < 0.14f || scratch[2] < 0.14f) return false
        val feltLum = max(0.06f, ColorMath.luminance(feltArgb))
        val lumRatio = ColorMath.luminance(px) / feltLum
        return ColorMath.hueDistance(scratch[0], feltHsv[0]) <= 16f &&
            abs(scratch[1] - feltHsv[1]) <= 0.36f &&
            abs(scratch[2] - feltHsv[2]) <= 0.36f &&
            lumRatio in 0.35f..1.75f &&
            ColorMath.rgbDistance(px, feltArgb) <= 135f
    }

    private fun isCueToGhostPathClear(
        buffer: PixelBuffer,
        table: DetectedTable,
        cueOrigin: Pt,
        ghostCenter: Pt,
        dir: Pt,
        r: Float,
        feltHsv: FloatArray,
        feltLum: Float,
        hsv: FloatArray
    ): Boolean {
        val dist = cueOrigin.distanceTo(ghostCenter)
        val startD = r * 1.45f
        val endD = dist - r * 1.35f
        if (endD <= startD) return true
        val step = max(3.0f, r * 0.45f)
        var opaqueHits = 0
        var d = startD
        while (d <= endD) {
            val sx = (cueOrigin.x + dir.x * d).roundToInt().coerceIn(0, buffer.width - 1)
            val sy = (cueOrigin.y + dir.y * d).roundToInt().coerceIn(0, buffer.height - 1)
            val px = buffer.getPixel(sx, sy)
            val isFelt = isFeltPixel(px, table.feltColorArgb, feltHsv, hsv)
            val isWhite = isDimOrBrightWhite(px, feltLum, hsv)
            if (!isFelt && !isWhite) {
                ColorMath.rgbToHsv(px, hsv)
                if (hsv[1] >= 0.30f || hsv[2] <= 0.28f) {
                    opaqueHits++
                    if (opaqueHits >= 2) return false
                }
            } else {
                opaqueHits = 0
            }
            d += step
        }
        return true
    }

    private fun buildIgnoredOverlaySegments(previous: FrameAnalysisResult?): List<Pair<Pt, Pt>> {
        if (previous == null) return emptyList()
        val segments = mutableListOf<Pair<Pt, Pt>>()
        val bankPath = previous.liveAimCushionPath
        for (i in 1 until bankPath.lastIndex) {
            segments.add(bankPath[i] to bankPath[i + 1])
        }
        for (guide in previous.shotGuides) {
            val cueDeflect = guide.cushionBouncePoints
            for (i in 0 until cueDeflect.lastIndex) {
                segments.add(cueDeflect[i] to cueDeflect[i + 1])
            }
        }
        return segments
    }

    private fun isNearSegmentSq(x: Float, y: Float, segments: List<Pair<Pt, Pt>>, threshSq: Float): Boolean {
        for ((a, b) in segments) {
            val abx = b.x - a.x
            val aby = b.y - a.y
            val lenSq = abx * abx + aby * aby
            val distSq = if (lenSq < 1e-4f) {
                (x - a.x) * (x - a.x) + (y - a.y) * (y - a.y)
            } else {
                val t = (((x - a.x) * abx + (y - a.y) * aby) / lenSq).coerceIn(0f, 1f)
                val px = a.x + abx * t
                val py = a.y + aby * t
                (x - px) * (x - px) + (y - py) * (y - py)
            }
            if (distSq <= threshSq) return true
        }
        return false
    }
}