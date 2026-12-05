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
        val ignoredSegments = buildIgnoredOverlaySegments(previousOverlayResult)
        val ignoreDist = max(5.5f, expectedR * 0.34f)

        // 1. Extract thin-white line points inside playable table interior (ignores rails/pockets & solid white blobs)
        val inset = max(3f, minDim * 0.020f)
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
                        isFeltSample(pxR, table.feltColorArgb, feltHsv, hsvScratch)
                    )
                val vertThin = !wUp && !wDown && (
                    isFeltSample(pxU, table.feltColorArgb, feltHsv, hsvScratch) ||
                        isFeltSample(pxD, table.feltColorArgb, feltHsv, hsvScratch)
                    )
                if (horizThin || vertThin) {
                    val pt = Pt(x.toFloat(), y.toFloat())
                    if (ignoredSegments.isNotEmpty() && isNearAnySegment(pt, ignoredSegments, ignoreDist)) {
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
                sMin = sStart - expectedR * 2.0f,
                sMax = sEnd + expectedR * 2.0f,
                expectedR = expectedR,
                hsvScratch = hsvScratch
            )

            val candFwd = evaluateCueAndDirection(
                buffer = buffer,
                table = table,
                candidateOrigin = cuePeakAlongAxis ?: (segA - unitTangent * (expectedR * 0.75f)),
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
                candidateOrigin = cuePeakAlongAxis ?: (segB + unitTangent * (expectedR * 0.75f)),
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

            val fl1Px = buffer.getPixel((sx + px * flankOff).roundToInt(), (sy + py * flankOff).roundToInt())
            val fl2Px = buffer.getPixel((sx - px * flankOff).roundToInt(), (sy - py * flankOff).roundToInt())
            val f1White = isWhiteAimPixel(fl1Px, feltLum, hsvScratch)
            val f2White = isWhiteAimPixel(fl2Px, feltLum, hsvScratch)
            val f1Felt = !f1White && isFeltSample(fl1Px, table.feltColorArgb, feltHsv, hsvScratch)
            val f2Felt = !f2White && isFeltSample(fl2Px, table.feltColorArgb, feltHsv, hsvScratch)
            hits += when {
                f1Felt && f2Felt -> 1.0f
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
        var bestCenter: Pt? = null
        var bestScore = 0.32f
        var s = sMin
        while (s <= sMax) {
            val probe = lineMean + unitTangent * s
            if (probe.x in 4f..(buffer.width - 5f) && probe.y in 4f..(buffer.height - 5f) &&
                table.bounds.contains(probe, margin = -expectedR * 0.6f)
            ) {
                val score = scorePureWhiteCueDisc(buffer, probe, expectedR, hsvScratch)
                if (score > bestScore) {
                    bestScore = score
                    bestCenter = probe
                }
            }
            s += step
        }
        return bestCenter?.let { refineWhiteDiscCentroid(buffer, it, expectedR * 0.72f, hsvScratch) }
    }

    private fun scorePureWhiteCueDisc(
        buffer: PixelBuffer,
        center: Pt,
        expectedR: Float,
        hsvScratch: FloatArray
    ): Float {
        val sampleR = (expectedR * 0.82f).roundToInt().coerceAtLeast(4)
        val innerRSq = (expectedR * 0.72f) * (expectedR * 0.72f)
        val ringMinSq = (expectedR * 0.40f) * (expectedR * 0.40f)
        val outerRSq = sampleR * sampleR.toFloat()
        val step = max(1, sampleR / 4)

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

                if (dSq <= innerRSq) {
                    innerTotal++
                    if (s <= 0.24f && v >= 0.68f) {
                        innerWhite++
                    }
                }
                if (dSq >= ringMinSq) {
                    outerTotal++
                    // Saturated colored ball paint OR very dark 8-ball black paint (NOT light-gray glove or felt highlight)
                    if ((s >= 0.30f && v >= 0.22f) || v <= 0.20f) {
                        outerChromaticOrDark++
                    }
                }
            }
        }
        if (innerTotal == 0) return 0f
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
        hsvScratch: FloatArray
    ): DetectedAimLine {
        // Measure how long & crisp a THIN WHITE aiming line shoots forward from candidateOrigin along +dir
        val forwardRun = traceForwardThinWhiteLine(
            buffer = buffer,
            table = table,
            origin = candidateOrigin,
            dir = dir,
            expectedR = expectedR,
            feltHsv = feltHsv,
            feltLum = feltLum,
            hsvScratch = hsvScratch
        )

        // Refine direction using multi-point PCA along verified forward thin-white line samples
        // (avoids single-endpoint grid quantization jitter while keeping exact sub-degree alignment)
        val refinedDir = forwardRun.pcaDirection ?: dir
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
        // Forward thin-white line length/purity + Cue Ball solidity + Opposite Cue Stick shaft
        val baseConfidence = (forwardScore * 0.42f + cueWhiteScore * 0.24f + stickScore * 0.34f).coerceIn(0f, 1f)
        val stickPenalty = when {
            stickScore >= 0.30f -> 1.0f
            stickScore >= 0.16f -> 0.78f
            stickSamples >= 4 -> 0.55f // Open felt behind cue ball with zero stick present
            else -> 0.76f // Cue ball pressed tight against cushion/rail
        }
        val confidence = (baseConfidence * stickPenalty).coerceIn(0f, 1f)
        val angleDeg = ((atan2(refinedDir.y.toDouble(), refinedDir.x.toDouble()) * 180.0 / PI).toFloat() % 360f + 360f) % 360f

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
        val flankOff = max(4.5f, expectedR * 0.40f)
        val darkFlankOff = max(2.3f, expectedR * 0.16f)

        var d = startD
        var totalSteps = 0
        var validSteps = 0
        var darkOutlineSteps = 0
        var missStreak = 0
        var darkObstacleStreak = 0
        var lastHitPt = origin + dir * startD
        var firstHitPt: Pt? = null
        val hitSamples = ArrayList<Pt>(64)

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
            val isThinWhite = coreHit && (!f1White || !f2White) && (f1Felt || f2Felt)

            if (isThinWhite) {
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

                if (firstHitPt == null) firstHitPt = refinedSample
                lastHitPt = refinedSample
                validSteps++
                missStreak = 0
                darkObstacleStreak = 0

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
            } else {
                // Real aiming lines leave directly from the cue ball rim; don't latch onto distant cue-stick inlays
                if (firstHitPt == null && d > expectedR * 2.25f) {
                    break
                }
                val isOpaqueBallOrWood = !cHit &&
                    !isFeltSample(centerPx, table.feltColorArgb, feltHsv, hsvScratch) &&
                    run {
                        ColorMath.rgbToHsv(centerPx, hsvScratch)
                        hsvScratch[1] >= 0.28f || hsvScratch[2] <= 0.48f
                    }
                if (isOpaqueBallOrWood) {
                    darkObstacleStreak++
                    // Stop cleanly on any colored/dark object ball (solid or striped edge) before jumping across stripes
                    val stopStreak = if (d <= expectedR * 3.0f) 3 else 2
                    if (darkObstacleStreak >= stopStreak) break
                } else {
                    darkObstacleStreak = 0
                }
                missStreak++
                // Tighter gap tolerance (~0.85R): prevents bridging patterned cue stick inlays as an aim line
                if (missStreak * step > expectedR * 0.85f && d > startD + expectedR * 1.4f) {
                    break
                }
            }
            d += step
        }

        val span = if (firstHitPt != null) lastHitPt.distanceTo(firstHitPt) else 0f
        val cov = if (totalSteps > 0) (validSteps.toFloat() / max(1, (validSteps + missStreak))).coerceIn(0f, 1f) else 0f
        val darkFrac = if (validSteps >= 6) (darkOutlineSteps.toFloat() / validSteps).coerceIn(0f, 1f) else 0f
        val pcaSamples = if (hitSamples.size >= 11 && span > expectedR * 3.5f) {
            val stripTip = (expectedR * 1.15f / step).roundToInt().coerceIn(2, min(5, hitSamples.size - 7))
            hitSamples.subList(0, hitSamples.size - stripTip)
        } else {
            hitSamples
        }
        val pcaDir = if (pcaSamples.size >= 5 && span >= expectedR * 1.5f) {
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
        feltLum: Float,
        hsvScratch: FloatArray
    ): Pt? {
        val baseRad = atan2(baseDir.y.toDouble(), baseDir.x.toDouble())
        val startD = expectedR * 1.12f
        if (maxD <= startD + expectedR * 0.5f) return null
        val step = max(2f, expectedR * 0.16f)

        var bestDir: Pt? = null
        var bestScore = -1f
        var offDeg = -2.0
        while (offDeg <= 2.01) {
            val rad = baseRad + offDeg * PI / 180.0
            val dx = cos(rad).toFloat()
            val dy = sin(rad).toFloat()
            var lumSum = 0f
            var d = startD
            while (d <= maxD) {
                val sx = (origin.x + dx * d).roundToInt().coerceIn(0, buffer.width - 1)
                val sy = (origin.y + dy * d).roundToInt().coerceIn(0, buffer.height - 1)
                if (!table.bounds.contains(Pt(sx.toFloat(), sy.toFloat()), margin = 1f)) break
                val px = buffer.getPixel(sx, sy)
                if (isWhiteAimPixel(px, feltLum, hsvScratch)) {
                    lumSum += (ColorMath.luminance(px) - feltLum).coerceAtLeast(0.05f)
                }
                d += step
            }
            if (lumSum > bestScore) {
                bestScore = lumSum
                bestDir = Pt(dx, dy)
            }
            offDeg += 0.2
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
        val radii = ArrayList<Float>(12)

        for (i in 0 until 12) {
            val angle = 2.0 * PI * i / 12.0
            val rx = cos(angle).toFloat()
            val ry = sin(angle).toFloat()
            val dotAim = abs(rx * aimDir.x + ry * aimDir.y)
            // Skip forward thin aiming line & opposite cue stick directions
            if (dotAim >= 0.92f) continue

            var lastBallD = -1f
            var consecFelt = 0
            var d = startD
            while (d <= scanEnd) {
                val sx = (center.x + rx * d).roundToInt()
                val sy = (center.y + ry * d).roundToInt()
                if (sx !in 0 until buffer.width || sy !in 0 until buffer.height) break
                val px = buffer.getPixel(sx, sy)
                val isFelt = isFeltSample(px, feltArgb, feltHsv, hsvScratch)
                if (isFelt) {
                    consecFelt++
                    if (consecFelt >= 3 && lastBallD in minBound..maxBound) {
                        radii.add(lastBallD)
                        break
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
        }

        if (radii.size < 4) return fallbackR
        radii.sort()
        val median = if (radii.size % 2 == 1) {
            radii[radii.size / 2]
        } else {
            (radii[radii.size / 2 - 1] + radii[radii.size / 2]) * 0.5f
        }
        return median.coerceIn(minBound, maxBound)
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
        val sat = hsv[1]
        val value = hsv[2]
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

    private fun buildIgnoredOverlaySegments(previous: FrameAnalysisResult?): List<Pair<Pt, Pt>> {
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
