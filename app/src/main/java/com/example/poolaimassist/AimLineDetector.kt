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
import kotlin.math.sqrt

data class DetectedAimLine(
    val cueOrigin: Pt,
    val cueRadius: Float,
    val direction: Pt,
    val angleDeg: Float,
    val lineEndPoint: Pt,
    val lineLengthPx: Float,
    val forwardScore: Float,
    val stickScore: Float,
    val confidence: Float,
    val isRecovered: Boolean = false,
    val recoverySource: String? = null,
    val aimTrackId: Long = 0L
)

/**
 * Stage 1: Direct White Aim Line Detection (zero full-table ball scanning).
 *
 * Uses proven thin-line extraction + Hough Transform accumulator + 2-pass PCA regression
 * with longest-connected-segment extraction to isolate the player's live white aiming line
 * directly inside the calibrated felt bounds, then confirms orientation (Cue Ball origin vs.
 * aiming tip) using local cue-ball disc density & opposite cue-stick shaft alignment.
 */
class AimLineDetector {

    private var lastSmoothedAngleRad: Double? = null
    private var lastCueOrigin: Pt? = null
    internal var lastDetectTrace: String = ""

    fun reset() {
        lastSmoothedAngleRad = null
        lastCueOrigin = null
    }

    fun detect(
        buffer: PixelBuffer,
        table: DetectedTable?,
        smooth: Boolean = true,
        previousOverlayResult: FrameAnalysisResult? = null
    ): DetectedAimLine? {
        if (table == null || !table.isValid) return null
        val bounds = table.bounds
        val minDim = min(bounds.width, bounds.height)
        if (minDim < 50f) return null

        val expectedR = (minDim * 0.0305f).coerceIn(6f, 44f)
        val feltHsv = floatArrayOf(table.feltHue, table.feltSaturation, table.feltValue)
        val feltLum = ColorMath.luminance(table.feltColorArgb)
        val hsvScratch = FloatArray(3)
        val ignoredSegments = buildIgnoredOverlaySegments(previousOverlayResult, expectedR)
        val ignoreDist = max(5.5f, expectedR * 0.34f)

        // 1. Extract thin-white line points inside playable table interior (ignores rails/pockets/bevel edges & solid white blobs)
        val inset = max(3f, max(minDim * 0.020f, table.cushionInsetPx * 0.90f))
        val roiL = (bounds.left + inset).roundToInt().coerceIn(2, buffer.width - 3)
        val roiT = (bounds.top + inset).roundToInt().coerceIn(2, buffer.height - 3)
        val roiR = (bounds.right - inset).roundToInt().coerceIn(roiL + 10, buffer.width - 2)
        val roiB = (bounds.bottom - inset).roundToInt().coerceIn(roiT + 10, buffer.height - 2)

        val step = if (max(buffer.width, buffer.height) >= 1200) 2 else 1
        val flankOff = max(4, (expectedR * 0.36f).roundToInt())

        val thinPoints = ArrayList<Pt>(512)
        for (y in roiT until roiB step step) {
            for (x in roiL until roiR step step) {
                val px = buffer.getPixel(x, y)
                if (!isWhiteAimPixel(px, feltLum, hsvScratch)) continue
                val centerSat = hsvScratch[1]
                val centerVal = hsvScratch[2]

                // Reject wide white regions (cue ball body, white gloves, bright cards) and interior ball stripes
                val pxL = buffer.getPixel((x - flankOff).coerceAtLeast(0), y)
                val pxR = buffer.getPixel((x + flankOff).coerceAtMost(buffer.width - 1), y)
                val pxU = buffer.getPixel(x, (y - flankOff).coerceAtLeast(0))
                val pxD = buffer.getPixel(x, (y + flankOff).coerceAtMost(buffer.height - 1))

                val wLeft = isWhiteAimPixel(pxL, feltLum, hsvScratch)
                val wRight = isWhiteAimPixel(pxR, feltLum, hsvScratch)
                val wUp = isWhiteAimPixel(pxU, feltLum, hsvScratch)
                val wDown = isWhiteAimPixel(pxD, feltLum, hsvScratch)

                val horizThin = !wLeft && !wRight && (
                    isFeltSample(pxL, table.feltColorArgb, feltHsv, hsvScratch) ||
                        isFeltSample(pxR, table.feltColorArgb, feltHsv, hsvScratch) ||
                        isOverlayFlank(pxL, table.feltColorArgb, feltHsv, feltLum, hsvScratch) ||
                        isOverlayFlank(pxR, table.feltColorArgb, feltHsv, feltLum, hsvScratch)
                    )
                val vertThin = !wUp && !wDown && (
                    isFeltSample(pxU, table.feltColorArgb, feltHsv, hsvScratch) ||
                        isFeltSample(pxD, table.feltColorArgb, feltHsv, hsvScratch) ||
                        isOverlayFlank(pxU, table.feltColorArgb, feltHsv, feltLum, hsvScratch) ||
                        isOverlayFlank(pxD, table.feltColorArgb, feltHsv, feltLum, hsvScratch)
                    )
                if (horizThin || vertThin) {
                    val pt = Pt(x.toFloat(), y.toFloat())
                    val isUltraPureWhite = centerSat <= 0.20f && centerVal >= 0.84f
                    if (ignoredSegments.isNotEmpty() &&
                        !isUltraPureWhite &&
                        isNearAnySegment(pt, ignoredSegments, ignoreDist)
                    ) {
                        continue
                    }
                    thinPoints.add(pt)
                }
            }
        }

        if (thinPoints.size < 8) {
            return null
        }

        // 2. Hough Transform accumulator across 180 orientations (1-degree bins)
        val cxMid = bounds.centerX
        val cyMid = bounds.centerY
        val maxRho = hypot(bounds.width.toDouble(), bounds.height.toDouble()).toFloat() * 0.65f
        val rhoBinWidth = max(2.5f, minDim * 0.006f)
        val rhoBinsCount = ((maxRho * 2f) / rhoBinWidth).roundToInt().coerceAtLeast(16)
        val accum = IntArray(180 * rhoBinsCount)

        val cosTable = FloatArray(180) { deg -> cos(deg * PI / 180.0).toFloat() }
        val sinTable = FloatArray(180) { deg -> sin(deg * PI / 180.0).toFloat() }

        for (pt in thinPoints) {
            val relX = pt.x - cxMid
            val relY = pt.y - cyMid
            for (deg in 0 until 180) {
                val rho = relX * cosTable[deg] + relY * sinTable[deg]
                val rIdx = ((rho + maxRho) / rhoBinWidth).roundToInt().coerceIn(0, rhoBinsCount - 1)
                accum[deg * rhoBinsCount + rIdx]++
            }
        }

        // Gather top 12 well-separated Hough candidate lines (supports short close shots & dotted guidelines)
        val minVotes = max(5, (minDim * 0.018f).roundToInt())
        val topBins = accum.indices
            .filter { accum[it] >= minVotes }
            .sortedByDescending { accum[it] }

        data class LinePeak(val deg: Int, val rho: Float, val votes: Int)
        val selectedPeaks = mutableListOf<LinePeak>()
        for (idx in topBins) {
            val deg = idx / rhoBinsCount
            val rIdx = idx % rhoBinsCount
            val rho = rIdx * rhoBinWidth - maxRho
            val distinct = selectedPeaks.none { prev ->
                val dDeg = abs(prev.deg - deg).let { min(it, 180 - it) }
                dDeg < 4 && abs(prev.rho - rho) < max(12f, expectedR * 0.85f)
            }
            if (distinct) {
                selectedPeaks.add(LinePeak(deg, rho, accum[idx]))
                if (selectedPeaks.size >= 18) break
            }
        }

        if (selectedPeaks.isEmpty()) return null

        // 3. Evaluate each candidate line via 2-pass PCA fit, longest connected segment & asymmetric Cue/Line/Stick orientation
        val inlierTol = max(3.0f, minDim * 0.0070f)
        val maxBridgeGap = max(18f, expectedR * 1.45f)
        val minLineLen = max(20f, expectedR * 1.25f)

        var bestLine: DetectedAimLine? = null
        var bestScore = -1f
        var bestRawAngleRad = 0.0

        for (peak in selectedPeaks) {
            val nCos = cosTable[peak.deg]
            val nSin = sinTable[peak.deg]
            val inliers = thinPoints.filter { pt ->
                val d = (pt.x - cxMid) * nCos + (pt.y - cyMid) * nSin - peak.rho
                abs(d) <= inlierTol
            }
            if (inliers.size < 6) continue

            // 2-pass PCA orthogonal regression for sub-degree accuracy
            val pcaLine = fitLinePca(inliers, inlierTol * 0.85f) ?: continue
            val (lineMean, unitTangent) = pcaLine

            // Sort inliers by projection along tangent & find longest contiguous segment
            val projections = inliers.map { pt ->
                val s = (pt - lineMean).dot(unitTangent)
                s to pt
            }.sortedBy { it.first }

            var bestStartIdx = 0
            var bestEndIdx = 0
            var curStartIdx = 0
            for (i in 1 until projections.size) {
                if (projections[i].first - projections[i - 1].first > maxBridgeGap) {
                    if (projections[i - 1].first - projections[curStartIdx].first >
                        projections[bestEndIdx].first - projections[bestStartIdx].first
                    ) {
                        bestStartIdx = curStartIdx
                        bestEndIdx = i - 1
                    }
                    curStartIdx = i
                }
            }
            if (projections.last().first - projections[curStartIdx].first >
                projections[bestEndIdx].first - projections[bestStartIdx].first
            ) {
                bestStartIdx = curStartIdx
                bestEndIdx = projections.lastIndex
            }

            val sStart = projections[bestStartIdx].first
            val sEnd = projections[bestEndIdx].first
            val segA = lineMean + unitTangent * sStart
            val segB = lineMean + unitTangent * sEnd
            val segLen = segA.distanceTo(segB)
            if (segLen < minLineLen) continue

            // Verify true thin-line purity directly along [segA..segB]
            val lineVerify = verifyThinWhiteSegment(
                buffer = buffer,
                table = table,
                p1 = segA,
                p2 = segB,
                dir = unitTangent,
                expectedR = expectedR,
                feltHsv = feltHsv,
                feltLum = feltLum,
                hsvScratch = hsvScratch
            )
            if (lineVerify.coverage < 0.42f) continue

            // Scan the ENTIRE segment (plus 2*R margins) for the pure-white Cue Ball center.
            // This guarantees we find the real Cue Ball even if bright ferrule/reticle pixels
            // extended segA/segB slightly past either ball center.
            val cuePeakAlongAxis = findBestCueOriginAlongAxis(
                buffer = buffer,
                table = table,
                lineMean = lineMean,
                unitTangent = unitTangent,
                sMin = sStart - expectedR * 2.5f,
                sMax = sEnd + expectedR * 2.5f,
                expectedR = expectedR,
                hsvScratch = hsvScratch
            ) ?: continue

            val candFwd = evaluateCueAndDirection(
                buffer = buffer,
                table = table,
                candidateOrigin = cuePeakAlongAxis,
                dir = unitTangent,
                segLenHint = segLen,
                lineCoverageHint = lineVerify.coverage,
                expectedR = expectedR,
                feltHsv = feltHsv,
                feltLum = feltLum,
                hsvScratch = hsvScratch
            )
            val candRev = evaluateCueAndDirection(
                buffer = buffer,
                table = table,
                candidateOrigin = cuePeakAlongAxis,
                dir = Pt(-unitTangent.x, -unitTangent.y),
                segLenHint = segLen,
                lineCoverageHint = lineVerify.coverage,
                expectedR = expectedR,
                feltHsv = feltHsv,
                feltLum = feltLum,
                hsvScratch = hsvScratch
            )

            val chosen = if (candFwd.confidence >= candRev.confidence) candFwd else candRev
            if (chosen.confidence > bestScore) {
                bestScore = chosen.confidence
                bestLine = chosen
                bestRawAngleRad = atan2(chosen.direction.y.toDouble(), chosen.direction.x.toDouble())
            }
        }

        val hasPreviousLock = previousOverlayResult?.isLiveAimActive == true &&
            previousOverlayResult.cueAimLine != null &&
            bestLine != null &&
            bestLine.cueOrigin.distanceTo(previousOverlayResult.cueAimLine.first) <= expectedR * 1.45f
        val acceptThreshold = if (hasPreviousLock) 0.34f else 0.42f

        if (bestLine == null || bestScore < acceptThreshold) {
            return null
        }

        val measuredR = measureCueBallRadius(
            buffer = buffer,
            center = bestLine.cueOrigin,
            aimDir = bestLine.direction,
            minDim = minDim,
            fallbackR = bestLine.cueRadius,
            feltArgb = table.feltColorArgb,
            feltHsv = feltHsv,
            hsvScratch = hsvScratch
        )
        val sizedLine = bestLine.copy(cueRadius = measuredR)

        if (!smooth) {
            return sizedLine
        }

        val prevAngle = lastSmoothedAngleRad
        val prevOrigin = lastCueOrigin
        val finalAngleRad = if (prevAngle != null && prevOrigin != null &&
            prevOrigin.distanceTo(bestLine.cueOrigin) <= expectedR * 2.0f
        ) {
            val deltaRad = atan2(sin(bestRawAngleRad - prevAngle), cos(bestRawAngleRad - prevAngle))
            val deltaDeg = abs(deltaRad * 180.0 / PI)
            val alpha = when {
                deltaDeg >= 2.2 -> 1.0
                deltaDeg >= 1.0 -> 0.65
                deltaDeg >= 0.35 -> 0.28
                else -> 0.12
            }
            prevAngle + deltaRad * alpha
        } else {
            bestRawAngleRad
        }

        lastSmoothedAngleRad = finalAngleRad
        lastCueOrigin = bestLine.cueOrigin

        val finalDir = Pt(cos(finalAngleRad).toFloat(), sin(finalAngleRad).toFloat()).normalized()
        val finalDeg = ((finalAngleRad * 180.0 / PI).toFloat() % 360f + 360f) % 360f
        return sizedLine.copy(direction = finalDir, angleDeg = finalDeg)
    }

    /**
     * ID-locked line-only tracker: once an active track exists at [lockedAim.cueOrigin],
     * watches ONLY radial rays emerging from that cue ball origin without scanning the full table
     * or building a whole-table Hough accumulator. Returns null only if the cue ball moved away
     * (shot taken) or no thin white line remains around [lockedAim.cueOrigin].
     */
    fun detectAroundLockedOrigin(
        buffer: PixelBuffer,
        table: DetectedTable?,
        lockedAim: DetectedAimLine,
        previousOverlayResult: FrameAnalysisResult? = null
    ): DetectedAimLine? {
        if (table == null || !table.isValid) return null
        val bounds = table.bounds
        val minDim = min(bounds.width, bounds.height)
        if (minDim < 50f) return null

        val expectedR = lockedAim.cueRadius.coerceIn(6f, 44f)
        val hsvScratch = FloatArray(3)
        val anchor = lockedAim.cueOrigin
        if (anchor.x !in 4f..(buffer.width - 5f) || anchor.y !in 4f..(buffer.height - 5f) ||
            !bounds.contains(anchor, margin = expectedR * 0.30f)
        ) {
            return null
        }

        var cueCenter = anchor
        var cueScore = scorePureWhiteCueDisc(buffer, anchor, expectedR, hsvScratch)
        for (dy in -3..3) {
            for (dx in -3..3) {
                if (dx == 0 && dy == 0) continue
                val cand = Pt(anchor.x + dx, anchor.y + dy)
                if (!bounds.contains(cand, margin = expectedR * 0.35f)) continue
                val sc = scorePureWhiteCueDisc(buffer, cand, expectedR, hsvScratch)
                if (sc > cueScore) {
                    cueScore = sc
                    cueCenter = cand
                }
            }
        }
        val centroid = refineWhiteDiscCentroid(buffer, cueCenter, expectedR * 0.72f, hsvScratch)
        val centroidScore = scorePureWhiteCueDisc(buffer, centroid, expectedR, hsvScratch)
        if (centroid.distanceTo(cueCenter) <= expectedR * 0.16f && centroidScore > cueScore) {
            cueCenter = centroid
            cueScore = centroidScore
        }
        if (cueScore < 0.34f || cueCenter.distanceTo(anchor) > expectedR * 1.15f) {
            return null
        }

        val feltHsv = floatArrayOf(table.feltHue, table.feltSaturation, table.feltValue)
        val feltLum = ColorMath.luminance(table.feltColorArgb)
        val ignoredSegments = buildIgnoredOverlaySegments(previousOverlayResult, expectedR)
        val ignoreDist = max(5.5f, expectedR * 0.34f)
        val prevRad = atan2(lockedAim.direction.y.toDouble(), lockedAim.direction.x.toDouble())

        data class PolarPeak(val rad: Double, val score: Float)

        fun collectPeaks(localWindowDeg: Double?, stepDeg: Double): List<PolarPeak> {
            val scored = mutableListOf<PolarPeak>()
            if (localWindowDeg != null) {
                var off = -localWindowDeg
                while (off <= localWindowDeg + 0.01) {
                    val rad = prevRad + off * PI / 180.0
                    val s = scorePolarRayFromCue(
                        buffer = buffer,
                        table = table,
                        origin = cueCenter,
                        rad = rad,
                        expectedR = expectedR,
                        feltHsv = feltHsv,
                        feltLum = feltLum,
                        hsvScratch = hsvScratch,
                        ignoredSegments = ignoredSegments,
                        ignoreDist = ignoreDist
                    )
                    if (s >= 2.2f) scored.add(PolarPeak(rad, s))
                    off += stepDeg
                }
            } else {
                var deg = 0.0
                while (deg < 360.0 - 0.01) {
                    val rad = prevRad + deg * PI / 180.0
                    val s = scorePolarRayFromCue(
                        buffer = buffer,
                        table = table,
                        origin = cueCenter,
                        rad = rad,
                        expectedR = expectedR,
                        feltHsv = feltHsv,
                        feltLum = feltLum,
                        hsvScratch = hsvScratch,
                        ignoredSegments = ignoredSegments,
                        ignoreDist = ignoreDist
                    )
                    if (s >= 2.2f) scored.add(PolarPeak(rad, s))
                    deg += stepDeg
                }
            }
            scored.sortByDescending { it.score }
            val distinct = mutableListOf<PolarPeak>()
            for (cand in scored) {
                val sepOk = distinct.none { prev ->
                    val diffDeg = abs(atan2(sin(cand.rad - prev.rad), cos(cand.rad - prev.rad)) * 180.0 / PI)
                    diffDeg < 8.0
                }
                if (sepOk) {
                    distinct.add(cand)
                    if (distinct.size >= 3) break
                }
            }
            return distinct
        }

        fun evaluatePeaks(peaks: List<PolarPeak>): DetectedAimLine? {
            var best: DetectedAimLine? = null
            for (peak in peaks) {
                val dir = Pt(cos(peak.rad).toFloat(), sin(peak.rad).toFloat()).normalized()
                val cand = evaluateCueAndDirection(
                    buffer = buffer,
                    table = table,
                    candidateOrigin = cueCenter,
                    dir = dir,
                    segLenHint = expectedR * 5.0f,
                    lineCoverageHint = 0.72f,
                    expectedR = expectedR,
                    feltHsv = feltHsv,
                    feltLum = feltLum,
                    hsvScratch = hsvScratch,
                    idLockedMode = true
                )
                if (cand.confidence >= 0.34f && (best == null || cand.confidence > best.confidence)) {
                    best = cand
                }
            }
            return best
        }

        // 1. Tight local angular sweep (+/- 34 deg around locked line)
        val localBest = evaluatePeaks(collectPeaks(localWindowDeg = 34.0, stepDeg = 1.5))
        // 2. Full 360-deg cue-origin-anchored polar sweep if user spun cue far away cleanly without scanning table
        val chosen = localBest ?: evaluatePeaks(collectPeaks(localWindowDeg = null, stepDeg = 2.0)) ?: return null

        val measuredR = measureCueBallRadius(
            buffer = buffer,
            center = chosen.cueOrigin,
            aimDir = chosen.direction,
            minDim = minDim,
            fallbackR = expectedR,
            feltArgb = table.feltColorArgb,
            feltHsv = feltHsv,
            hsvScratch = hsvScratch
        )
        return chosen.copy(
            cueRadius = measuredR,
            aimTrackId = lockedAim.aimTrackId
        )
    }

    private fun scorePolarRayFromCue(
        buffer: PixelBuffer,
        table: DetectedTable,
        origin: Pt,
        rad: Double,
        expectedR: Float,
        feltHsv: FloatArray,
        feltLum: Float,
        hsvScratch: FloatArray,
        ignoredSegments: List<Pair<Pt, Pt>>,
        ignoreDist: Float
    ): Float {
        val dx = cos(rad).toFloat()
        val dy = sin(rad).toFloat()
        val px = -dy
        val py = dx
        val startD = expectedR * 1.12f
        val maxD = min(max(table.bounds.width, table.bounds.height), expectedR * 15.5f)
        val step = max(3f, expectedR * 0.24f)
        val coreOff = 1.4f
        val midOff = max(3.2f, expectedR * 0.27f)
        val flankOff = max(4.4f, expectedR * 0.38f)

        var score = 0f
        var seenFirstHit = false
        var missStreak = 0
        var ringBarrierStreak = 0
        var d = startD
        while (d <= maxD) {
            val sx = origin.x + dx * d
            val sy = origin.y + dy * d
            val pt = Pt(sx, sy)
            if (sx !in 2f..(buffer.width - 3f) || sy !in 2f..(buffer.height - 3f) ||
                !table.bounds.contains(pt, margin = 1f)
            ) {
                break
            }
            val centerPx = buffer.getPixel(sx.roundToInt(), sy.roundToInt())
            val cHit = isWhiteAimPixel(centerPx, feltLum, hsvScratch)
            val centerSat = hsvScratch[1]
            val centerVal = hsvScratch[2]
            val pHit = isWhiteAimPixel(buffer.getPixel((sx + px * coreOff).roundToInt(), (sy + py * coreOff).roundToInt()), feltLum, hsvScratch)
            val nHit = isWhiteAimPixel(buffer.getPixel((sx - px * coreOff).roundToInt(), (sy - py * coreOff).roundToInt()), feltLum, hsvScratch)
            if (cHit || pHit || nHit) {
                val isUltraPureWhite = cHit && centerSat <= 0.20f && centerVal >= 0.84f
                if (ignoredSegments.isNotEmpty() && !isUltraPureWhite && isNearAnySegment(pt, ignoredSegments, ignoreDist)) {
                    d += step
                    continue
                }
                val f1Px = buffer.getPixel((sx + px * flankOff).roundToInt().coerceIn(0, buffer.width - 1), (sy + py * flankOff).roundToInt().coerceIn(0, buffer.height - 1))
                val f2Px = buffer.getPixel((sx - px * flankOff).roundToInt().coerceIn(0, buffer.width - 1), (sy - py * flankOff).roundToInt().coerceIn(0, buffer.height - 1))
                val f1W = isWhiteAimPixel(f1Px, feltLum, hsvScratch)
                val f2W = isWhiteAimPixel(f2Px, feltLum, hsvScratch)
                val f1Felt = !f1W && isFeltSample(f1Px, table.feltColorArgb, feltHsv, hsvScratch)
                val f2Felt = !f2W && isFeltSample(f2Px, table.feltColorArgb, feltHsv, hsvScratch)
                val f1Ov = !f1W && !f1Felt && isOverlayFlank(f1Px, table.feltColorArgb, feltHsv, feltLum, hsvScratch)
                val f2Ov = !f2W && !f2Felt && isOverlayFlank(f2Px, table.feltColorArgb, feltHsv, feltLum, hsvScratch)
                val m1W = isWhiteAimPixel(buffer.getPixel((sx + px * midOff).roundToInt().coerceIn(0, buffer.width - 1), (sy + py * midOff).roundToInt().coerceIn(0, buffer.height - 1)), feltLum, hsvScratch)
                val m2W = isWhiteAimPixel(buffer.getPixel((sx - px * midOff).roundToInt().coerceIn(0, buffer.width - 1), (sy - py * midOff).roundToInt().coerceIn(0, buffer.height - 1)), feltLum, hsvScratch)

                if (seenFirstHit && m1W && m2W) {
                    ringBarrierStreak++
                    if (ringBarrierStreak >= 2) break
                } else {
                    ringBarrierStreak = 0
                }

                if ((!f1W || !f2W) && (f1Felt || f2Felt || f1Ov || f2Ov)) {
                    score += when {
                        f1Felt && f2Felt && !m1W && !m2W -> if (cHit) 1.0f else 0.72f
                        ((f1Felt && f2Ov) || (f2Felt && f1Ov)) && !m1W && !m2W -> 0.80f
                        else -> 0.35f
                    }
                    seenFirstHit = true
                    missStreak = 0
                } else {
                    missStreak++
                    if (seenFirstHit && missStreak * step > expectedR * 0.85f) break
                }
            } else {
                val inGloveZone = !seenFirstHit && d <= expectedR * 3.10f
                if (!seenFirstHit && d > expectedR * 3.10f) break
                if (!isFeltSample(centerPx, table.feltColorArgb, feltHsv, hsvScratch) && !inGloveZone) {
                    ColorMath.rgbToHsv(centerPx, hsvScratch)
                    if (hsvScratch[1] >= 0.28f || hsvScratch[2] <= 0.45f) break
                }
                missStreak++
                if (seenFirstHit && missStreak * step > expectedR * 0.85f) break
            }
            d += step
        }
        return score
    }

    private fun fitLinePca(points: List<Pt>, tightTol: Float): Pair<Pt, Pt>? {
        fun compute(pts: List<Pt>): Pair<Pt, Pt>? {
            if (pts.size < 4) return null
            var sx = 0f
            var sy = 0f
            for (p in pts) {
                sx += p.x
                sy += p.y
            }
            val mx = sx / pts.size
            val my = sy / pts.size
            var xx = 0f
            var yy = 0f
            var xy = 0f
            for (p in pts) {
                val dx = p.x - mx
                val dy = p.y - my
                xx += dx * dx
                yy += dy * dy
                xy += dx * dy
            }
            val angle = 0.5 * atan2((2f * xy).toDouble(), (xx - yy).toDouble())
            val dir = Pt(cos(angle).toFloat(), sin(angle).toFloat()).normalized()
            return Pt(mx, my) to dir
        }

        val pass1 = compute(points) ?: return null
        val (m1, d1) = pass1
        val refined = points.filter { p ->
            val rel = p - m1
            val perp = abs(rel.x * (-d1.y) + rel.y * d1.x)
            perp <= tightTol
        }
        return if (refined.size >= 4) compute(refined) ?: pass1 else pass1
    }

    private data class SegmentVerify(val coverage: Float)

    private fun verifyThinWhiteSegment(
        buffer: PixelBuffer,
        table: DetectedTable,
        p1: Pt,
        p2: Pt,
        dir: Pt,
        expectedR: Float,
        feltHsv: FloatArray,
        feltLum: Float,
        hsvScratch: FloatArray
    ): SegmentVerify {
        val len = p1.distanceTo(p2).coerceAtLeast(1f)
        val step = max(2f, expectedR * 0.16f)
        val count = (len / step).roundToInt().coerceIn(8, 220)
        val px = -dir.y
        val py = dir.x
        val coreOff = 1.4f
        val flankOff = max(4.5f, expectedR * 0.38f)

        var hits = 0f
        for (i in 0..count) {
            val t = i.toFloat() / count
            val sx = p1.x + (p2.x - p1.x) * t
            val sy = p1.y + (p2.y - p1.y) * t
            val coreHit =
                isWhiteAimPixel(buffer.getPixel(sx.roundToInt(), sy.roundToInt()), feltLum, hsvScratch) ||
                    isWhiteAimPixel(buffer.getPixel((sx + px * coreOff).roundToInt(), (sy + py * coreOff).roundToInt()), feltLum, hsvScratch) ||
                    isWhiteAimPixel(buffer.getPixel((sx - px * coreOff).roundToInt(), (sy - py * coreOff).roundToInt()), feltLum, hsvScratch)
            if (!coreHit) continue

            val fl1Px = buffer.getPixel((sx + px * flankOff).roundToInt().coerceIn(0, buffer.width - 1), (sy + py * flankOff).roundToInt().coerceIn(0, buffer.height - 1))
            val fl2Px = buffer.getPixel((sx - px * flankOff).roundToInt().coerceIn(0, buffer.width - 1), (sy - py * flankOff).roundToInt().coerceIn(0, buffer.height - 1))
            val f1White = isWhiteAimPixel(fl1Px, feltLum, hsvScratch)
            val f2White = isWhiteAimPixel(fl2Px, feltLum, hsvScratch)
            val f1Felt = !f1White && isFeltSample(fl1Px, table.feltColorArgb, feltHsv, hsvScratch)
            val f2Felt = !f2White && isFeltSample(fl2Px, table.feltColorArgb, feltHsv, hsvScratch)
            val f1Overlay = !f1White && !f1Felt && isOverlayFlank(fl1Px, table.feltColorArgb, feltHsv, feltLum, hsvScratch)
            val f2Overlay = !f2White && !f2Felt && isOverlayFlank(fl2Px, table.feltColorArgb, feltHsv, feltLum, hsvScratch)
            hits += when {
                f1Felt && f2Felt -> 1.0f
                (f1Felt && f2Overlay) || (f2Felt && f1Overlay) -> 0.85f
                f1Overlay && f2Overlay -> 0.60f
                (!f1White && !f2White) && (f1Felt || f2Felt) -> 0.40f
                else -> 0.0f
            }
        }
        return SegmentVerify(coverage = (hits / (count + 1)).coerceIn(0f, 1f))
    }

    /**
     * Scans along the full detected PCA axis [sMin..sMax] to locate the solid white Cue Ball center,
     * strongly penalizing saturated/dark pixels in [0.40R..0.90R] so colored/striped/8-balls are never confused
     * for the white Cue Ball.
     */
    private fun findBestCueOriginAlongAxis(
        buffer: PixelBuffer,
        table: DetectedTable,
        lineMean: Pt,
        unitTangent: Pt,
        sMin: Float,
        sMax: Float,
        expectedR: Float,
        hsvScratch: FloatArray
    ): Pt? {
        val step = max(2f, expectedR * 0.25f)
        val perp = Pt(-unitTangent.y, unitTangent.x)
        val perpOffsets = floatArrayOf(0f, -expectedR * 0.22f, expectedR * 0.22f)
        var bestCenter: Pt? = null
        var bestScore = 0.36f
        var s = sMin
        while (s <= sMax) {
            val baseProbe = lineMean + unitTangent * s
            for (pOff in perpOffsets) {
                val probe = baseProbe + perp * pOff
                if (probe.x in 4f..(buffer.width - 5f) && probe.y in 4f..(buffer.height - 5f) &&
                    table.bounds.contains(probe, margin = expectedR * 0.45f)
                ) {
                    val score = scorePureWhiteCueDisc(buffer, probe, expectedR, hsvScratch)
                    if (score > bestScore) {
                        bestScore = score
                        bestCenter = probe
                    }
                }
            }
            s += step
        }
        val coarse = bestCenter ?: return null
        var peakCenter = coarse
        var peakScore = bestScore
        for (dy in -3..3) {
            for (dx in -3..3) {
                val cand = Pt(coarse.x + dx, coarse.y + dy)
                if (!table.bounds.contains(cand, margin = expectedR * 0.40f)) continue
                val sc = scorePureWhiteCueDisc(buffer, cand, expectedR, hsvScratch)
                if (sc > peakScore) {
                    peakScore = sc
                    peakCenter = cand
                }
            }
        }
        val centroid = refineWhiteDiscCentroid(buffer, peakCenter, expectedR * 0.72f, hsvScratch)
        val centroidScore = scorePureWhiteCueDisc(buffer, centroid, expectedR, hsvScratch)
        return if (centroid.distanceTo(peakCenter) <= expectedR * 0.16f && centroidScore > peakScore) centroid else peakCenter
    }

    private fun scorePureWhiteCueDisc(
        buffer: PixelBuffer,
        center: Pt,
        expectedR: Float,
        hsvScratch: FloatArray
    ): Float {
        val sampleR = (expectedR * 0.82f).roundToInt().coerceAtLeast(4)
        val innerRSq = (expectedR * 0.72f) * (expectedR * 0.72f)
        val coreRSq = (expectedR * 0.48f) * (expectedR * 0.48f)
        val ringMinSq = (expectedR * 0.40f) * (expectedR * 0.40f)
        val outerRSq = sampleR * sampleR.toFloat()
        val step = max(1, sampleR / 4)

        var coreWhite = 0
        var coreTotal = 0
        var innerWhite = 0
        var innerTotal = 0
        var outerChromaticOrDark = 0
        var outerTotal = 0

        for (dy in -sampleR..sampleR step step) {
            val py = (center.y + dy).roundToInt().coerceIn(0, buffer.height - 1)
            for (dx in -sampleR..sampleR step step) {
                val dSq = (dx * dx + dy * dy).toFloat()
                if (dSq > outerRSq) continue
                val px = (center.x + dx).roundToInt().coerceIn(0, buffer.width - 1)
                ColorMath.rgbToHsv(buffer.getPixel(px, py), hsvScratch)
                val s = hsvScratch[1]
                val v = hsvScratch[2]

                if (dSq <= coreRSq) {
                    coreTotal++
                    if (s <= 0.26f && v >= 0.62f) {
                        coreWhite++
                    }
                }
                if (dSq <= innerRSq) {
                    innerTotal++
                    if (s <= 0.26f && v >= 0.62f) {
                        innerWhite++
                    }
                }
                if (dSq >= ringMinSq) {
                    outerTotal++
                    // Saturated colored ball paint OR very dark 8-ball black paint (NOT light-gray glove or felt highlight)
                    if ((s >= 0.30f && v >= 0.22f) || v <= 0.19f) {
                        outerChromaticOrDark++
                    }
                }
            }
        }
        if (innerTotal == 0) return 0f
        val coreWhiteFrac = if (coreTotal > 0) coreWhite.toFloat() / coreTotal else 0f
        if (coreTotal >= 3 && coreWhiteFrac < 0.44f) return 0f
        val whiteFrac = innerWhite.toFloat() / innerTotal
        val penaltyFrac = if (outerTotal > 0) outerChromaticOrDark.toFloat() / outerTotal else 0f
        return (whiteFrac - penaltyFrac * 0.95f).coerceIn(0f, 1f)
    }

    private fun evaluateCueAndDirection(
        buffer: PixelBuffer,
        table: DetectedTable,
        candidateOrigin: Pt,
        dir: Pt,
        segLenHint: Float,
        lineCoverageHint: Float,
        expectedR: Float,
        feltHsv: FloatArray,
        feltLum: Float,
        hsvScratch: FloatArray,
        idLockedMode: Boolean = false
    ): DetectedAimLine {
        // Re-align candidate direction directly from cue ball rim over clean felt so Hough peak
        // quantization or post-impact white stubs/crosshairs never tilt the initial sweep axis.
        val alignedDir = refineCueRayDirectionNearOrigin(
            buffer = buffer,
            table = table,
            origin = candidateOrigin,
            baseDir = dir,
            expectedR = expectedR,
            feltHsv = feltHsv,
            feltLum = feltLum,
            hsvScratch = hsvScratch
        ) ?: dir

        // Measure how long & crisp a THIN WHITE aiming line shoots forward from candidateOrigin along +dir
        val forwardRun = traceForwardThinWhiteLine(
            buffer = buffer,
            table = table,
            origin = candidateOrigin,
            dir = alignedDir,
            expectedR = expectedR,
            feltHsv = feltHsv,
            feltLum = feltLum,
            hsvScratch = hsvScratch
        )

        // Refine direction using multi-point PCA along verified forward thin-white line samples
        // (avoids single-endpoint grid quantization jitter while keeping exact sub-degree alignment)
        val refinedDir = forwardRun.pcaDirection ?: alignedDir
        val backDir = Pt(-refinedDir.x, -refinedDir.y)

        val (stickScore, stickSamples) = measureCueStickScore(
            buffer = buffer,
            table = table,
            cueOrigin = candidateOrigin,
            cueRadius = expectedR,
            backDx = backDir.x,
            backDy = backDir.y,
            perpX = -refinedDir.y,
            perpY = refinedDir.x,
            feltArgb = table.feltColorArgb,
            feltHsv = feltHsv,
            feltLum = feltLum,
            hsvScratch = hsvScratch
        )

        val effectiveLen = forwardRun.spanPx
        val lenNormDenom = max(68f, min(table.bounds.width * 0.26f, expectedR * 10.5f))
        val rawLenFactor = (effectiveLen / lenNormDenom).coerceIn(0f, 1f)
        val effectiveCov = if (forwardRun.totalSteps >= 5) forwardRun.coverage else lineCoverageHint * 0.2f
        val lenFactor = if (effectiveLen >= expectedR * 1.6f && effectiveCov >= 0.55f) {
            max(rawLenFactor, 0.48f)
        } else {
            rawLenFactor
        }
        val rawForwardScore = (effectiveCov * 0.48f + lenFactor * 0.52f).coerceIn(0f, 1f)
        // Strongly downweight dark-bordered overlay lines vs clean felt-flanked 8-Ball-Pool game lines
        val forwardScore = (rawForwardScore * (1f - forwardRun.darkOutlineFraction * 0.68f)).coerceIn(0f, 1f)

        val cueWhiteScore = scorePureWhiteCueDisc(buffer, candidateOrigin, expectedR, hsvScratch)
        val angleDeg = ((atan2(refinedDir.y.toDouble(), refinedDir.x.toDouble()) * 180.0 / PI).toFloat() % 360f + 360f) % 360f
        val minCueWhite = if (idLockedMode) 0.28f else 0.36f
        if (cueWhiteScore < minCueWhite || forwardRun.validSteps < 4 || effectiveLen < expectedR * 0.90f) {
            return DetectedAimLine(
                cueOrigin = candidateOrigin,
                cueRadius = expectedR,
                direction = refinedDir,
                angleDeg = angleDeg,
                lineEndPoint = forwardRun.endPoint,
                lineLengthPx = effectiveLen,
                forwardScore = 0f,
                stickScore = stickScore,
                confidence = 0f
            )
        }

        // Guard: if +refinedDir points straight into the cue stick shaft while behind is open felt, reject reverse orientation
        val (forwardStickScore, _) = measureCueStickScore(
            buffer = buffer,
            table = table,
            cueOrigin = candidateOrigin,
            cueRadius = expectedR,
            backDx = refinedDir.x,
            backDy = refinedDir.y,
            perpX = -refinedDir.y,
            perpY = refinedDir.x,
            feltArgb = table.feltColorArgb,
            feltHsv = feltHsv,
            feltLum = feltLum,
            hsvScratch = hsvScratch
        )
        val reverseStickPenalty = if (forwardStickScore >= 0.30f && forwardStickScore > stickScore + 0.14f) 0.15f else 1.0f

        val strongLockedLine = idLockedMode &&
            forwardRun.validSteps >= 4 &&
            effectiveLen >= expectedR * 1.15f &&
            forwardScore >= 0.42f &&
            reverseStickPenalty > 0.5f

        // Forward thin-white line length/purity + Cue Ball solidity + Opposite Cue Stick shaft
        val effectiveStickForScore = if (strongLockedLine) max(stickScore, 0.55f) else stickScore
        val baseConfidence = (forwardScore * 0.42f + cueWhiteScore * 0.24f + effectiveStickForScore * 0.34f).coerceIn(0f, 1f)
        val stickPenalty = when {
            strongLockedLine -> 1.0f
            stickScore >= 0.30f -> 1.0f
            stickScore >= 0.16f -> 0.78f
            stickSamples >= 4 -> 0.55f // Open felt behind cue ball with zero stick present
            else -> 0.76f // Cue ball pressed tight against cushion/rail
        }
        val confidence = (baseConfidence * stickPenalty * reverseStickPenalty).coerceIn(0f, 1f)

        return DetectedAimLine(
            cueOrigin = candidateOrigin,
            cueRadius = expectedR,
            direction = refinedDir,
            angleDeg = angleDeg,
            lineEndPoint = forwardRun.endPoint,
            lineLengthPx = effectiveLen,
            forwardScore = forwardScore,
            stickScore = stickScore,
            confidence = confidence
        )
    }

    private fun refineCueRayDirectionNearOrigin(
        buffer: PixelBuffer,
        table: DetectedTable,
        origin: Pt,
        baseDir: Pt,
        expectedR: Float,
        feltHsv: FloatArray,
        feltLum: Float,
        hsvScratch: FloatArray
    ): Pt? {
        val baseRad = atan2(baseDir.y.toDouble(), baseDir.x.toDouble())
        val startD = expectedR * 1.12f
        val maxScanD = min(max(table.bounds.width, table.bounds.height), expectedR * 16f)
        val step = max(2.5f, expectedR * 0.22f)
        val flankOff = max(4.2f, expectedR * 0.36f)
        val midOff = max(3.0f, expectedR * 0.26f)
        val coreOff = 1.1f

        var bestDir: Pt? = null
        var bestScore = -1f
        var bestHits = 0
        var offDeg = -3.5
        while (offDeg <= 3.51) {
            val rad = baseRad + offDeg * PI / 180.0
            val dx = cos(rad).toFloat()
            val dy = sin(rad).toFloat()
            val px = -dy
            val py = dx

            var score = 0f
            var cleanHits = 0
            var missStreak = 0
            var seenFirstHit = false
            var d = startD
            while (d <= maxScanD) {
                val sx = origin.x + dx * d
                val sy = origin.y + dy * d
                if (sx !in 2f..(buffer.width - 3f) || sy !in 2f..(buffer.height - 3f) ||
                    !table.bounds.contains(Pt(sx, sy), margin = 1f)
                ) {
                    break
                }
                val centerPx = buffer.getPixel(sx.roundToInt(), sy.roundToInt())
                val cHit = isWhiteAimPixel(centerPx, feltLum, hsvScratch)
                val pHit = isWhiteAimPixel(buffer.getPixel((sx + px * coreOff).roundToInt(), (sy + py * coreOff).roundToInt()), feltLum, hsvScratch)
                val nHit = isWhiteAimPixel(buffer.getPixel((sx - px * coreOff).roundToInt(), (sy - py * coreOff).roundToInt()), feltLum, hsvScratch)
                if (cHit || pHit || nHit) {
                    val f1Px = buffer.getPixel((sx + px * flankOff).roundToInt().coerceIn(0, buffer.width - 1), (sy + py * flankOff).roundToInt().coerceIn(0, buffer.height - 1))
                    val f2Px = buffer.getPixel((sx - px * flankOff).roundToInt().coerceIn(0, buffer.width - 1), (sy - py * flankOff).roundToInt().coerceIn(0, buffer.height - 1))
                    val f1White = isWhiteAimPixel(f1Px, feltLum, hsvScratch)
                    val f2White = isWhiteAimPixel(f2Px, feltLum, hsvScratch)
                    val f1Felt = !f1White && isFeltSample(f1Px, table.feltColorArgb, feltHsv, hsvScratch)
                    val f2Felt = !f2White && isFeltSample(f2Px, table.feltColorArgb, feltHsv, hsvScratch)
                    val f1Ov = !f1White && !f1Felt && isOverlayFlank(f1Px, table.feltColorArgb, feltHsv, feltLum, hsvScratch)
                    val f2Ov = !f2White && !f2Felt && isOverlayFlank(f2Px, table.feltColorArgb, feltHsv, feltLum, hsvScratch)
                    val m1W = isWhiteAimPixel(buffer.getPixel((sx + px * midOff).roundToInt().coerceIn(0, buffer.width - 1), (sy + py * midOff).roundToInt().coerceIn(0, buffer.height - 1)), feltLum, hsvScratch)
                    val m2W = isWhiteAimPixel(buffer.getPixel((sx - px * midOff).roundToInt().coerceIn(0, buffer.width - 1), (sy - py * midOff).roundToInt().coerceIn(0, buffer.height - 1)), feltLum, hsvScratch)

                    if (seenFirstHit && m1W && m2W) break
                    if (f1Felt && f2Felt && !m1W && !m2W) {
                        score += if (cHit) 1.0f else 0.7f
                        cleanHits++
                        seenFirstHit = true
                        missStreak = 0
                    } else if (((f1Felt && f2Ov) || (f2Felt && f1Ov)) && !m1W && !m2W) {
                        score += if (cHit) 0.85f else 0.55f
                        cleanHits++
                        seenFirstHit = true
                        missStreak = 0
                    } else if (!f1White && !f2White && (f1Felt || f2Felt || f1Ov || f2Ov)) {
                        score += 0.35f
                        seenFirstHit = true
                        missStreak = 0
                    } else {
                        break
                    }
                } else {
                    val inGloveZone = !seenFirstHit && d <= expectedR * 3.10f
                    if (!seenFirstHit && d > expectedR * 3.10f) break
                    if (!isFeltSample(centerPx, table.feltColorArgb, feltHsv, hsvScratch) && !inGloveZone) {
                        ColorMath.rgbToHsv(centerPx, hsvScratch)
                        if (hsvScratch[1] >= 0.26f || hsvScratch[2] <= 0.45f) break
                    }
                    missStreak++
                    if (seenFirstHit && missStreak * step > expectedR * 0.75f) break
                }
                d += step
            }

            if (score > bestScore) {
                bestScore = score
                bestDir = Pt(dx, dy)
                bestHits = cleanHits
            }
            offDeg += 0.25
        }
        return if (bestHits >= 3 && bestScore >= 2.5f) bestDir else null
    }

    private data class ForwardWhiteTrace(
        val endPoint: Pt,
        val spanPx: Float,
        val coverage: Float,
        val validSteps: Int,
        val totalSteps: Int,
        val darkOutlineFraction: Float,
        val pcaDirection: Pt?
    )

    private fun traceForwardThinWhiteLine(
        buffer: PixelBuffer,
        table: DetectedTable,
        origin: Pt,
        dir: Pt,
        expectedR: Float,
        feltHsv: FloatArray,
        feltLum: Float,
        hsvScratch: FloatArray
    ): ForwardWhiteTrace {
        val step = max(2f, expectedR * 0.20f)
        val startD = expectedR * 1.12f
        val maxD = min(max(buffer.width, buffer.height).toFloat(), max(table.bounds.width, table.bounds.height))
        val px = -dir.y
        val py = dir.x
        val coreOff = 1.4f
        val fineSearchOff = max(2.2f, expectedR * 0.16f)
        val midOff = max(3.2f, expectedR * 0.27f)
        val wideOff = max(5.8f, expectedR * 0.50f)
        val flankOff = max(4.5f, expectedR * 0.40f)
        val darkFlankOff = max(3.4f, expectedR * 0.22f)

        var d = startD
        var totalSteps = 0
        var validSteps = 0
        var darkOutlineSteps = 0
        var missStreak = 0
        var darkObstacleStreak = 0
        var ringCrossStreak = 0
        var sawRingOrBallBarrier = false
        var lastHitPt = origin + dir * startD
        var firstHitPt: Pt? = null
        val hitSamples = ArrayList<Pt>(64)
        val cleanPcaSamples = ArrayList<Pt>(64)

        while (d <= maxD) {
            val sx = origin.x + dir.x * d
            val sy = origin.y + dir.y * d
            val pt = Pt(sx, sy)
            if (sx !in 2f..(buffer.width - 3f) || sy !in 2f..(buffer.height - 3f) ||
                !table.bounds.contains(pt, margin = 1f)
            ) {
                break
            }

            totalSteps++
            val centerPx = buffer.getPixel(sx.roundToInt(), sy.roundToInt())
            val cHit = isWhiteAimPixel(centerPx, feltLum, hsvScratch)
            val pHit = isWhiteAimPixel(buffer.getPixel((sx + px * coreOff).roundToInt(), (sy + py * coreOff).roundToInt()), feltLum, hsvScratch)
            val nHit = isWhiteAimPixel(buffer.getPixel((sx - px * coreOff).roundToInt(), (sy - py * coreOff).roundToInt()), feltLum, hsvScratch)
            val coreHit = cHit || pHit || nHit

            val fl1Px = buffer.getPixel((sx + px * flankOff).roundToInt().coerceIn(0, buffer.width - 1), (sy + py * flankOff).roundToInt().coerceIn(0, buffer.height - 1))
            val fl2Px = buffer.getPixel((sx - px * flankOff).roundToInt().coerceIn(0, buffer.width - 1), (sy - py * flankOff).roundToInt().coerceIn(0, buffer.height - 1))
            val f1White = isWhiteAimPixel(fl1Px, feltLum, hsvScratch)
            val f2White = isWhiteAimPixel(fl2Px, feltLum, hsvScratch)
            val f1Felt = !f1White && isFeltSample(fl1Px, table.feltColorArgb, feltHsv, hsvScratch)
            val f2Felt = !f2White && isFeltSample(fl2Px, table.feltColorArgb, feltHsv, hsvScratch)
            val f1Ov = !f1White && !f1Felt && isOverlayFlank(fl1Px, table.feltColorArgb, feltHsv, feltLum, hsvScratch)
            val f2Ov = !f2White && !f2Felt && isOverlayFlank(fl2Px, table.feltColorArgb, feltHsv, feltLum, hsvScratch)
            val isThinWhite = coreHit && (!f1White || !f2White) && (f1Felt || f2Felt || f1Ov || f2Ov)

            // Detect ghost circle rim, crosshair arms, deflection stub, or striped-ball white cap
            var isWideWhiteFeature = false
            var hasBallFlankPaint = false
            if (validSteps >= 3 && d >= startD + expectedR * 0.65f) {
                val m1W = isWhiteAimPixel(buffer.getPixel((sx + px * midOff).roundToInt().coerceIn(0, buffer.width - 1), (sy + py * midOff).roundToInt().coerceIn(0, buffer.height - 1)), feltLum, hsvScratch)
                val m2W = isWhiteAimPixel(buffer.getPixel((sx - px * midOff).roundToInt().coerceIn(0, buffer.width - 1), (sy - py * midOff).roundToInt().coerceIn(0, buffer.height - 1)), feltLum, hsvScratch)
                val w1W = isWhiteAimPixel(buffer.getPixel((sx + px * wideOff).roundToInt().coerceIn(0, buffer.width - 1), (sy + py * wideOff).roundToInt().coerceIn(0, buffer.height - 1)), feltLum, hsvScratch)
                val w2W = isWhiteAimPixel(buffer.getPixel((sx - px * wideOff).roundToInt().coerceIn(0, buffer.width - 1), (sy - py * wideOff).roundToInt().coerceIn(0, buffer.height - 1)), feltLum, hsvScratch)
                isWideWhiteFeature = (m1W && m2W) || ((m1W || m2W) && (w1W || w2W))

                if (!f1Felt && !f2Felt && !f1Ov && !f2Ov) {
                    ColorMath.rgbToHsv(fl1Px, hsvScratch)
                    val f1Ball = !f1White && ((hsvScratch[1] >= 0.28f && hsvScratch[2] >= 0.18f) || hsvScratch[2] <= 0.30f)
                    ColorMath.rgbToHsv(fl2Px, hsvScratch)
                    val f2Ball = !f2White && ((hsvScratch[1] >= 0.28f && hsvScratch[2] >= 0.18f) || hsvScratch[2] <= 0.30f)
                    hasBallFlankPaint = f1Ball || f2Ball
                }
            }

            if (isWideWhiteFeature || hasBallFlankPaint) {
                sawRingOrBallBarrier = true
                ringCrossStreak++
                if (ringCrossStreak >= 2) break
            } else {
                ringCrossStreak = 0
            }

            if (isThinWhite && !isWideWhiteFeature) {
                // Measure sub-pixel lateral centroid of white pixels near (sx, sy) for stable PCA fit
                var wSumX = 0f
                var wSumY = 0f
                var wTotal = 0f
                var lat = -fineSearchOff
                while (lat <= fineSearchOff + 0.05f) {
                    val fx = (sx + px * lat).roundToInt().coerceIn(0, buffer.width - 1)
                    val fy = (sy + py * lat).roundToInt().coerceIn(0, buffer.height - 1)
                    val sPx = buffer.getPixel(fx, fy)
                    if (isWhiteAimPixel(sPx, feltLum, hsvScratch)) {
                        val lumW = ColorMath.luminance(sPx)
                        wSumX += fx * lumW
                        wSumY += fy * lumW
                        wTotal += lumW
                    }
                    lat += 1.0f
                }
                val refinedSample = if (wTotal > 0f) Pt(wSumX / wTotal, wSumY / wTotal) else pt
                hitSamples.add(refinedSample)

                val df1Px = buffer.getPixel(
                    (sx + px * darkFlankOff).roundToInt().coerceIn(0, buffer.width - 1),
                    (sy + py * darkFlankOff).roundToInt().coerceIn(0, buffer.height - 1)
                )
                val df2Px = buffer.getPixel(
                    (sx - px * darkFlankOff).roundToInt().coerceIn(0, buffer.width - 1),
                    (sy - py * darkFlankOff).roundToInt().coerceIn(0, buffer.height - 1)
                )
                val df1Dark = !isFeltSample(df1Px, table.feltColorArgb, feltHsv, hsvScratch) &&
                    ColorMath.luminance(df1Px).let { it <= 0.30f && it < feltLum * 0.70f }
                val df2Dark = !isFeltSample(df2Px, table.feltColorArgb, feltHsv, hsvScratch) &&
                    ColorMath.luminance(df2Px).let { it <= 0.30f && it < feltLum * 0.70f }
                if (df1Dark && df2Dark) {
                    darkOutlineSteps++
                }

                // Pure two-sided felt samples free of ghost ring / cross / dark outline clutter
                if (f1Felt && f2Felt && !df1Dark && !df2Dark && !sawRingOrBallBarrier) {
                    cleanPcaSamples.add(refinedSample)
                }

                if (firstHitPt == null) firstHitPt = refinedSample
                lastHitPt = refinedSample
                validSteps++
                missStreak = 0
                darkObstacleStreak = 0
            } else {
                // Real aiming lines leave from cue ball rim (allowing glove cuff up to 3.10R);
                // avoid latching onto distant cue-stick inlays.
                val inGloveZone = firstHitPt == null && d <= expectedR * 3.10f
                if (firstHitPt == null && d > expectedR * 3.10f) {
                    break
                }
                val isOpaqueBallOrWood = !cHit &&
                    !inGloveZone &&
                    !isFeltSample(centerPx, table.feltColorArgb, feltHsv, hsvScratch) &&
                    run {
                        ColorMath.rgbToHsv(centerPx, hsvScratch)
                        hsvScratch[1] >= 0.28f || hsvScratch[2] <= 0.48f
                    }
                if (isOpaqueBallOrWood) {
                    sawRingOrBallBarrier = true
                    darkObstacleStreak++
                    // Stop cleanly on any colored/dark object ball (solid or striped edge) before jumping across stripes
                    val stopStreak = if (d <= expectedR * 3.0f) 3 else 2
                    if (darkObstacleStreak >= stopStreak) break
                } else {
                    darkObstacleStreak = 0
                }
                missStreak++
                val maxAllowedMissPx = if (sawRingOrBallBarrier) expectedR * 0.32f else expectedR * 0.85f
                if (missStreak * step > maxAllowedMissPx && (sawRingOrBallBarrier || d > startD + expectedR * 1.4f)) {
                    break
                }
            }
            d += step
        }

        val span = if (firstHitPt != null) lastHitPt.distanceTo(firstHitPt) else 0f
        val cov = if (totalSteps > 0) (validSteps.toFloat() / max(1, (validSteps + missStreak))).coerceIn(0f, 1f) else 0f
        val darkFrac = if (validSteps >= 6) (darkOutlineSteps.toFloat() / validSteps).coerceIn(0f, 1f) else 0f
        val basePcaSource = if (cleanPcaSamples.size >= 5) cleanPcaSamples else hitSamples
        val pcaSamples = if (basePcaSource.size >= 11 && span > expectedR * 3.5f) {
            val stripTip = (expectedR * 1.15f / step).roundToInt().coerceIn(2, min(5, basePcaSource.size - 7))
            basePcaSource.subList(0, basePcaSource.size - stripTip)
        } else {
            basePcaSource
        }
        val pcaDir = if (pcaSamples.size >= 6 && span >= expectedR * 2.4f) {
            fitLinePca(pcaSamples, max(1.6f, expectedR * 0.10f))?.second?.let { t ->
                if (t.dot(dir) >= 0f) t else Pt(-t.x, -t.y)
            }
        } else {
            refineShortRaySubDegree(
                buffer = buffer,
                table = table,
                origin = origin,
                baseDir = dir,
                expectedR = expectedR,
                maxD = min(maxD, max(startD + expectedR * 2.2f, origin.distanceTo(lastHitPt))),
                feltHsv = feltHsv,
                feltLum = feltLum,
                hsvScratch = hsvScratch
            )
        }
        return ForwardWhiteTrace(
            endPoint = lastHitPt,
            spanPx = span,
            coverage = cov,
            validSteps = validSteps,
            totalSteps = totalSteps,
            darkOutlineFraction = darkFrac,
            pcaDirection = pcaDir
        )
    }

    private fun refineShortRaySubDegree(
        buffer: PixelBuffer,
        table: DetectedTable,
        origin: Pt,
        baseDir: Pt,
        expectedR: Float,
        maxD: Float,
        feltHsv: FloatArray,
        feltLum: Float,
        hsvScratch: FloatArray
    ): Pt? {
        val baseRad = atan2(baseDir.y.toDouble(), baseDir.x.toDouble())
        val startD = expectedR * 1.12f
        if (maxD <= startD + expectedR * 0.5f) return null
        val step = max(2f, expectedR * 0.16f)
        val flankOff = max(4.2f, expectedR * 0.36f)

        var bestDir: Pt? = null
        var bestScore = -1f
        var offDeg = -3.0
        while (offDeg <= 3.01) {
            val rad = baseRad + offDeg * PI / 180.0
            val dx = cos(rad).toFloat()
            val dy = sin(rad).toFloat()
            val px = -dy
            val py = dx
            var lumSum = 0f
            var d = startD
            while (d <= maxD) {
                val fx = origin.x + dx * d
                val fy = origin.y + dy * d
                val sx = fx.roundToInt().coerceIn(0, buffer.width - 1)
                val sy = fy.roundToInt().coerceIn(0, buffer.height - 1)
                if (!table.bounds.contains(Pt(sx.toFloat(), sy.toFloat()), margin = 1f)) break
                val cPx = buffer.getPixel(sx, sy)
                if (isWhiteAimPixel(cPx, feltLum, hsvScratch)) {
                    val f1Px = buffer.getPixel((fx + px * flankOff).roundToInt().coerceIn(0, buffer.width - 1), (fy + py * flankOff).roundToInt().coerceIn(0, buffer.height - 1))
                    val f2Px = buffer.getPixel((fx - px * flankOff).roundToInt().coerceIn(0, buffer.width - 1), (fy - py * flankOff).roundToInt().coerceIn(0, buffer.height - 1))
                    val f1W = isWhiteAimPixel(f1Px, feltLum, hsvScratch)
                    val f2W = isWhiteAimPixel(f2Px, feltLum, hsvScratch)
                    if (f1W && f2W) break
                    val feltMult = if (!f1W && !f2W && isFeltSample(f1Px, table.feltColorArgb, feltHsv, hsvScratch) &&
                        isFeltSample(f2Px, table.feltColorArgb, feltHsv, hsvScratch)
                    ) 1.35f else 0.7f
                    lumSum += (ColorMath.luminance(cPx) - feltLum).coerceAtLeast(0.05f) * feltMult
                } else if (!isFeltSample(cPx, table.feltColorArgb, feltHsv, hsvScratch)) {
                    ColorMath.rgbToHsv(cPx, hsvScratch)
                    if (hsvScratch[1] >= 0.28f || hsvScratch[2] <= 0.45f) break
                }
                d += step
            }
            if (lumSum > bestScore) {
                bestScore = lumSum
                bestDir = Pt(dx, dy)
            }
            offDeg += 0.15
        }
        return if (bestScore > 0f) bestDir else null
    }

    private fun refineWhiteDiscCentroid(
        buffer: PixelBuffer,
        approxCenter: Pt,
        searchR: Float,
        hsvScratch: FloatArray
    ): Pt {
        val rInt = searchR.roundToInt().coerceAtLeast(4)
        var sumX = 0f
        var sumY = 0f
        var count = 0
        val step = max(1, rInt / 6)
        for (dy in -rInt..rInt step step) {
            for (dx in -rInt..rInt step step) {
                if (dx * dx + dy * dy > searchR * searchR) continue
                val sx = (approxCenter.x + dx).roundToInt().coerceIn(0, buffer.width - 1)
                val sy = (approxCenter.y + dy).roundToInt().coerceIn(0, buffer.height - 1)
                val px = buffer.getPixel(sx, sy)
                ColorMath.rgbToHsv(px, hsvScratch)
                if (hsvScratch[1] <= 0.30f && hsvScratch[2] >= 0.58f) {
                    sumX += sx
                    sumY += sy
                    count++
                }
            }
        }
        return if (count >= 4) Pt(sumX / count, sumY / count) else approxCenter
    }

    private fun measureCueBallRadius(
        buffer: PixelBuffer,
        center: Pt,
        aimDir: Pt,
        minDim: Float,
        fallbackR: Float,
        feltArgb: Int,
        feltHsv: FloatArray,
        hsvScratch: FloatArray
    ): Float {
        val minBound = max(5.0f, minDim * 0.022f)
        val maxBound = min(44.0f, minDim * 0.056f)
        val scanEnd = maxBound + 4f
        val startD = max(3.0f, minBound * 0.45f)

        fun castBoundary(rx: Float, ry: Float): Float? {
            var lastBallD = -1f
            var consecFelt = 0
            var d = startD
            while (d <= scanEnd) {
                val sx = (center.x + rx * d).roundToInt()
                val sy = (center.y + ry * d).roundToInt()
                if (sx !in 0 until buffer.width || sy !in 0 until buffer.height) return null
                val px = buffer.getPixel(sx, sy)
                val isFelt = isFeltSample(px, feltArgb, feltHsv, hsvScratch)
                if (isFelt) {
                    consecFelt++
                    if (consecFelt >= 3 && lastBallD in minBound..maxBound) {
                        return lastBallD
                    }
                } else {
                    ColorMath.rgbToHsv(px, hsvScratch)
                    val isCuePixel = (hsvScratch[1] <= 0.32f && hsvScratch[2] >= 0.52f) ||
                        (d <= minBound * 0.85f && hsvScratch[2] >= 0.25f)
                    if (isCuePixel) {
                        lastBallD = d
                        consecFelt = 0
                    } else {
                        consecFelt++
                    }
                }
                d += 0.5f
            }
            return null
        }

        val pairedRadii = ArrayList<Float>(12)
        val allRadii = ArrayList<Float>(12)
        for (i in 0 until 6) {
            val angle = 2.0 * PI * i / 12.0
            val rx = cos(angle).toFloat()
            val ry = sin(angle).toFloat()
            if (abs(rx * aimDir.x + ry * aimDir.y) >= 0.92f) continue

            val dPos = castBoundary(rx, ry)
            val dNeg = castBoundary(-rx, -ry)
            if (dPos != null) allRadii.add(dPos)
            if (dNeg != null) allRadii.add(dNeg)
            if (dPos != null && dNeg != null && abs(dPos - dNeg) <= maxBound * 0.24f) {
                pairedRadii.add(dPos)
                pairedRadii.add(dNeg)
            }
        }

        fun medianOf(list: MutableList<Float>): Float {
            list.sort()
            return if (list.size % 2 == 1) {
                list[list.size / 2]
            } else {
                (list[list.size / 2 - 1] + list[list.size / 2]) * 0.5f
            }
        }

        return when {
            pairedRadii.size >= 4 -> medianOf(pairedRadii).coerceIn(minBound, maxBound)
            allRadii.size >= 4 -> max(medianOf(allRadii), fallbackR * 0.94f).coerceIn(minBound, maxBound)
            else -> fallbackR
        }
    }

    private fun measureCueStickScore(
        buffer: PixelBuffer,
        table: DetectedTable,
        cueOrigin: Pt,
        cueRadius: Float,
        backDx: Float,
        backDy: Float,
        perpX: Float,
        perpY: Float,
        feltArgb: Int,
        feltHsv: FloatArray,
        feltLum: Float,
        hsvScratch: FloatArray
    ): Pair<Float, Int> {
        val r = cueRadius.coerceAtLeast(6f)
        val railInset = max(2.5f, table.cushionInsetPx * 0.45f)
        val playableFeltBounds = table.bounds.inset(railInset, railInset)
        val step = max(3f, r * 0.22f)
        val flank = max(6.5f, r * 0.68f)
        val startD = r * 1.45f
        val nearZoneEndD = startD + r * 6.5f
        val maxD = min(max(buffer.width, buffer.height) * 0.35f, r * 15f)

        var samples = 0
        var shaftHits = 0f
        var inlayWhiteHits = 0f
        var nearSamples = 0
        var nearAllHits = 0f
        var d = startD
        while (d <= maxD) {
            val sxFloat = cueOrigin.x + backDx * d
            val syFloat = cueOrigin.y + backDy * d
            val sx = sxFloat.roundToInt()
            val sy = syFloat.roundToInt()
            if (sx !in 2 until (buffer.width - 2) || sy !in 2 until (buffer.height - 2) ||
                !playableFeltBounds.contains(Pt(sxFloat, syFloat))
            ) {
                break
            }

            val px = buffer.getPixel(sx, sy)
            val centerNonFelt = !isFeltSample(px, feltArgb, feltHsv, hsvScratch)
            val f1x = (sx + perpX * flank).roundToInt().coerceIn(0, buffer.width - 1)
            val f1y = (sy + perpY * flank).roundToInt().coerceIn(0, buffer.height - 1)
            val f2x = (sx - perpX * flank).roundToInt().coerceIn(0, buffer.width - 1)
            val f2y = (sy - perpY * flank).roundToInt().coerceIn(0, buffer.height - 1)

            val side1Felt = isFeltSample(buffer.getPixel(f1x, f1y), feltArgb, feltHsv, hsvScratch)
            val side2Felt = isFeltSample(buffer.getPixel(f2x, f2y), feltArgb, feltHsv, hsvScratch)

            val nOff = max(3.2f, r * 0.24f)
            val centerPureWhite = isWhiteAimPixel(px, feltLum, hsvScratch)
            val n1White = isWhiteAimPixel(buffer.getPixel((sx + perpX * nOff).roundToInt().coerceIn(0, buffer.width - 1), (sy + perpY * nOff).roundToInt().coerceIn(0, buffer.height - 1)), feltLum, hsvScratch)
            val n2White = isWhiteAimPixel(buffer.getPixel((sx - perpX * nOff).roundToInt().coerceIn(0, buffer.width - 1), (sy - perpY * nOff).roundToInt().coerceIn(0, buffer.height - 1)), feltLum, hsvScratch)
            val looksLikeThinAimLine = centerPureWhite && (!n1White || !n2White)

            val flankScore = when {
                side1Felt && side2Felt -> 1.0f
                side1Felt || side2Felt -> 0.25f
                else -> 0.0f
            }

            samples++
            if (centerNonFelt) {
                if (looksLikeThinAimLine) {
                    inlayWhiteHits += flankScore
                    if (d <= nearZoneEndD) nearAllHits += flankScore
                } else {
                    shaftHits += flankScore
                    if (d <= nearZoneEndD) nearAllHits += flankScore
                }
            }
            if (d <= nearZoneEndD) {
                nearSamples++
            }
            d += step
        }
        if (samples < 3) return 0f to samples
        val hasRealStickBody = shaftHits >= max(1.5f, samples * 0.16f)
        val totalHits = if (hasRealStickBody) shaftHits + inlayWhiteHits else shaftHits
        if (nearSamples >= 4 && (nearAllHits / nearSamples) < 0.14f) {
            return 0f to samples
        }
        return (totalHits / max(samples, 5)).coerceIn(0f, 1f) to samples
    }

    fun isWhiteCueDiscPresent(buffer: PixelBuffer, center: Pt, cueRadius: Float): Boolean {
        if (center.x !in 4f..(buffer.width - 5f) || center.y !in 4f..(buffer.height - 5f)) return false
        return scorePureWhiteCueDisc(buffer, center, cueRadius.coerceAtLeast(6f), FloatArray(3)) >= 0.34f
    }

    internal fun measureCueStickScoreForRecovery(
        buffer: PixelBuffer,
        table: DetectedTable,
        cueOrigin: Pt,
        cueRadius: Float,
        dir: Pt,
        feltHsv: FloatArray,
        feltLum: Float,
        hsvScratch: FloatArray
    ): Float {
        val r = cueRadius.coerceAtLeast(6f)
        val railInset = max(2.5f, table.cushionInsetPx * 0.45f)
        val playableFeltBounds = table.bounds.inset(railInset, railInset)
        val backDx = -dir.x
        val backDy = -dir.y
        val perpX = -dir.y
        val perpY = dir.x
        val step = max(4f, r * 0.34f)
        val flank = max(6.5f, r * 0.68f)
        val startD = r * 1.45f
        val nearZoneEndD = startD + r * 6.5f
        val maxD = min(max(buffer.width, buffer.height) * 0.32f, r * 12.5f)
        val nOff = max(3.2f, r * 0.24f)

        var samples = 0
        var shaftHits = 0f
        var inlayWhiteHits = 0f
        var nearSamples = 0
        var nearAllHits = 0f
        var d = startD
        while (d <= maxD) {
            val sxFloat = cueOrigin.x + backDx * d
            val syFloat = cueOrigin.y + backDy * d
            val sx = sxFloat.roundToInt()
            val sy = syFloat.roundToInt()
            if (sx !in 2 until (buffer.width - 2) || sy !in 2 until (buffer.height - 2) ||
                !playableFeltBounds.contains(Pt(sxFloat, syFloat))
            ) {
                break
            }

            val px = buffer.getPixel(sx, sy)
            val centerNonFelt = !isFeltSample(px, table.feltColorArgb, feltHsv, hsvScratch)
            val f1x = (sx + perpX * flank).roundToInt().coerceIn(0, buffer.width - 1)
            val f1y = (sy + perpY * flank).roundToInt().coerceIn(0, buffer.height - 1)
            val f2x = (sx - perpX * flank).roundToInt().coerceIn(0, buffer.width - 1)
            val f2y = (sy - perpY * flank).roundToInt().coerceIn(0, buffer.height - 1)

            val side1Felt = isFeltSample(buffer.getPixel(f1x, f1y), table.feltColorArgb, feltHsv, hsvScratch)
            val side2Felt = isFeltSample(buffer.getPixel(f2x, f2y), table.feltColorArgb, feltHsv, hsvScratch)

            val centerPureWhite = isWhiteAimPixel(px, feltLum, hsvScratch)
            val n1White = isWhiteAimPixel(buffer.getPixel((sx + perpX * nOff).roundToInt().coerceIn(0, buffer.width - 1), (sy + perpY * nOff).roundToInt().coerceIn(0, buffer.height - 1)), feltLum, hsvScratch)
            val n2White = isWhiteAimPixel(buffer.getPixel((sx - perpX * nOff).roundToInt().coerceIn(0, buffer.width - 1), (sy - perpY * nOff).roundToInt().coerceIn(0, buffer.height - 1)), feltLum, hsvScratch)
            val looksLikeThinAimLine = centerPureWhite && (!n1White || !n2White)

            val flankScore = when {
                side1Felt && side2Felt -> 1.0f
                side1Felt || side2Felt -> 0.25f
                else -> 0.0f
            }

            samples++
            if (centerNonFelt) {
                if (looksLikeThinAimLine) {
                    inlayWhiteHits += flankScore
                    if (d <= nearZoneEndD) nearAllHits += flankScore
                } else {
                    shaftHits += flankScore
                    if (d <= nearZoneEndD) nearAllHits += flankScore
                }
            }
            if (d <= nearZoneEndD) {
                nearSamples++
            }
            d += step
        }
        if (samples < 3) return 0f
        val hasRealStickBody = shaftHits >= max(1.5f, samples * 0.16f)
        val totalHits = if (hasRealStickBody) shaftHits + inlayWhiteHits else shaftHits
        if (nearSamples >= 4 && (nearAllHits / nearSamples) < 0.14f) return 0f
        return (totalHits / max(samples, 5)).coerceIn(0f, 1f)
    }

    internal fun scoreForwardDimWhiteRay(
        buffer: PixelBuffer,
        table: DetectedTable,
        cueOrigin: Pt,
        dir: Pt,
        cueRadius: Float,
        feltLum: Float,
        hsvScratch: FloatArray
    ): Pair<Float, Pt> {
        val r = cueRadius.coerceAtLeast(6f)
        val step = max(3f, r * 0.28f)
        val startD = r * 1.15f
        val maxD = min(max(table.bounds.width, table.bounds.height), r * 16f)
        val px = -dir.y
        val py = dir.x
        val coreOff = 1.6f
        val flankOff = max(4.5f, r * 0.42f)

        var totalChecked = 0
        var weightedHits = 0f
        var lastHitPt = cueOrigin + dir * max(r * 2f, 20f)
        var gapRun = 0
        var d = startD
        while (d <= maxD) {
            val sx = cueOrigin.x + dir.x * d
            val sy = cueOrigin.y + dir.y * d
            val pt = Pt(sx, sy)
            if (sx !in 2f..(buffer.width - 3f) || sy !in 2f..(buffer.height - 3f) ||
                !table.bounds.contains(pt, margin = 1f)
            ) {
                break
            }

            totalChecked++
            val cHit = isDimWhiteAimPixel(buffer.getPixel(sx.roundToInt(), sy.roundToInt()), feltLum, hsvScratch)
            val pHit = isDimWhiteAimPixel(buffer.getPixel((sx + px * coreOff).roundToInt(), (sy + py * coreOff).roundToInt()), feltLum, hsvScratch)
            val nHit = isDimWhiteAimPixel(buffer.getPixel((sx - px * coreOff).roundToInt(), (sy - py * coreOff).roundToInt()), feltLum, hsvScratch)
            if (cHit || pHit || nHit) {
                val f1 = isDimWhiteAimPixel(buffer.getPixel((sx + px * flankOff).roundToInt(), (sy + py * flankOff).roundToInt()), feltLum, hsvScratch)
                val f2 = isDimWhiteAimPixel(buffer.getPixel((sx - px * flankOff).roundToInt(), (sy - py * flankOff).roundToInt()), feltLum, hsvScratch)
                if (!f1 || !f2) {
                    weightedHits += if (!f1 && !f2) 1.0f else 0.55f
                    lastHitPt = pt
                    gapRun = 0
                } else {
                    gapRun++
                }
            } else {
                gapRun++
                // Allow wider gaps than strict detector so broken/dotted/occluded lines still recover!
                if (gapRun * step > r * 3.8f && d > r * 4.5f) {
                    break
                }
            }
            d += step
        }
        val cov = if (totalChecked >= 3) (weightedHits / totalChecked).coerceIn(0f, 1f) else 0f
        val spanFactor = ((lastHitPt.distanceTo(cueOrigin) - startD) / max(45f, r * 6.5f)).coerceIn(0f, 1f)
        val score = (cov * 0.55f + spanFactor * 0.45f).coerceIn(0f, 1f)
        return score to lastHitPt
    }

    internal fun isDimWhiteForRecovery(argb: Int, feltLum: Float, hsv: FloatArray): Boolean =
        isDimWhiteAimPixel(argb, feltLum, hsv)

    internal fun isFeltForRecovery(px: Int, feltArgb: Int, feltHsv: FloatArray, scratch: FloatArray): Boolean =
        isFeltSample(px, feltArgb, feltHsv, scratch)

    private fun isDimWhiteAimPixel(argb: Int, feltLum: Float, hsv: FloatArray): Boolean {
        if (isWhiteAimPixel(argb, feltLum, hsv)) return true
        ColorMath.rgbToHsv(argb, hsv)
        val sat = hsv[1]
        val value = hsv[2]
        val lum = ColorMath.luminance(argb)
        return (sat <= 0.36f && value >= 0.60f && lum >= max(0.52f, feltLum + 0.14f)) ||
            (sat <= 0.44f && value >= 0.65f && lum >= feltLum + 0.18f)
    }

    private fun isWhiteAimPixel(argb: Int, feltLum: Float, hsv: FloatArray): Boolean {
        ColorMath.rgbToHsv(argb, hsv)
        val hue = hsv[0]
        val sat = hsv[1]
        val value = hsv[2]
        // Reject warm-yellow/amber (#FFD140) overlay tints blended onto felt/line so they never trigger white-line tracking
        if (sat >= 0.18f && hue in 25f..75f) return false
        if (sat <= 0.30f && value >= 0.70f) return true
        val lum = ColorMath.luminance(argb)
        return sat <= 0.40f && value >= 0.72f && lum >= max(0.64f, feltLum + 0.24f)
    }

    private fun isFeltSample(px: Int, feltArgb: Int, feltHsv: FloatArray, scratch: FloatArray): Boolean {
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

    private fun isOverlayFlank(
        argb: Int,
        feltArgb: Int,
        feltHsv: FloatArray,
        feltLum: Float,
        scratch: FloatArray
    ): Boolean {
        if (isWhiteAimPixel(argb, feltLum, scratch) || isFeltSample(argb, feltArgb, feltHsv, scratch)) {
            return false
        }
        ColorMath.rgbToHsv(argb, scratch)
        return scratch[0] in 22f..220f && scratch[1] >= 0.22f && scratch[2] >= 0.42f
    }

    private fun buildIgnoredOverlaySegments(
        previous: FrameAnalysisResult?,
        expectedR: Float
    ): List<Pair<Pt, Pt>> {
        if (previous == null) return emptyList()
        val segments = mutableListOf<Pair<Pt, Pt>>()
        val bankPath = previous.liveAimCushionPath
        // Skip segment 0 (the primary game aim segment); suppress only secondary bank reflections >= 1
        for (i in 1 until bankPath.lastIndex) {
            segments.add(bankPath[i] to bankPath[i + 1])
        }
        for (guide in previous.shotGuides) {
            val cueDeflect = guide.cushionBouncePoints
            for (i in 0 until cueDeflect.lastIndex) {
                segments.add(cueDeflect[i] to cueDeflect[i + 1])
            }
            val objPath = guide.objectBallBouncePoints
            for (i in 0 until objPath.lastIndex) {
                val a = objPath[i]
                val b = objPath[i + 1]
                if (i == 0) {
                    val ab = b - a
                    if (ab.length() > expectedR * 1.15f) {
                        segments.add((a + ab.normalized() * (expectedR * 0.98f)) to b)
                    } else {
                        segments.add(a to b)
                    }
                } else {
                    segments.add(a to b)
                }
            }
        }
        val autoPlan = previous.autoShotPlan
        if (autoPlan != null) {
            for (i in 1 until autoPlan.cuePath.lastIndex) {
                segments.add(autoPlan.cuePath[i] to autoPlan.cuePath[i + 1])
            }
            for (i in 0 until autoPlan.objectPath.lastIndex) {
                val a = autoPlan.objectPath[i]
                val b = autoPlan.objectPath[i + 1]
                if (i == 0) {
                    val ab = b - a
                    if (ab.length() > expectedR * 1.6f) {
                        segments.add((a + ab.normalized() * (expectedR * 1.45f)) to b)
                    }
                } else {
                    segments.add(a to b)
                }
            }
        }
        return segments
    }

    private fun isNearAnySegment(pt: Pt, segments: List<Pair<Pt, Pt>>, threshold: Float): Boolean {
        val threshSq = threshold * threshold
        for ((a, b) in segments) {
            val abx = b.x - a.x
            val aby = b.y - a.y
            val lenSq = abx * abx + aby * aby
            val distSq = if (lenSq < 1e-4f) {
                (pt.x - a.x) * (pt.x - a.x) + (pt.y - a.y) * (pt.y - a.y)
            } else {
                val t = (((pt.x - a.x) * abx + (pt.y - a.y) * aby) / lenSq).coerceIn(0f, 1f)
                val px = a.x + abx * t
                val py = a.y + aby * t
                (pt.x - px) * (pt.x - px) + (pt.y - py) * (pt.y - py)
            }
            if (distSq <= threshSq) return true
        }
        return false
    }
}
