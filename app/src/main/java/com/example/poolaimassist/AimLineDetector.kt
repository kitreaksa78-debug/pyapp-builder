package com.example.poolaimassist

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

data class DetectedAimLine(
    val cueBall: Ball,
    val direction: Pt,
    val angleDeg: Float,
    val lineEndPoint: Pt?,
    val forwardScore: Float,
    val stickScore: Float,
    val confidence: Float
)

/**
 * Pure computer-vision detector for 8 Ball Pool's live aiming guideline and cue stick axis.
 * Scans the white guideline only: 2-degree coarse radial scan plus 0.15-degree
 * refinement. It does not inspect or classify object balls or the cue-stick shaft.
 */
class AimLineDetector {

    private var lastSmoothedAngleRad: Double? = null
    private var lastCueCenter: Pt? = null
    private var lastGoodLine: DetectedAimLine? = null
    private var lastGoodAtMs: Long = 0L

    fun reset() {
        lastSmoothedAngleRad = null
        lastCueCenter = null
        lastGoodLine = null
        lastGoodAtMs = 0L
    }

    fun detect(
        buffer: PixelBuffer,
        table: DetectedTable?,
        balls: List<Ball>,
        smooth: Boolean = true
    ): DetectedAimLine? {
        if (table == null || !table.isValid || balls.isEmpty()) {
            return null
        }

        // Only the dedicated white-cue detector may provide origins in this mode.
        val cueCandidates = balls.filter { it.type == BallType.CUE }

        val feltLum = ColorMath.luminance(table.feltColorArgb)

        var bestCandidate: DetectedAimLine? = null
        var bestRawAngleRad = 0.0

        for (cue in cueCandidates) {
            val result = evaluateCueCandidate(
                buffer = buffer,
                table = table,
                cue = cue,
                feltLum = feltLum
            ) ?: continue

            if (bestCandidate == null || result.first.confidence > bestCandidate.confidence) {
                bestCandidate = result.first
                bestRawAngleRad = result.second
            }
        }

        if (bestCandidate == null) {
            // Briefly bridge isolated capture/detection misses; expire quickly so an old
            // direction cannot remain visible after the player has changed the aim.
            val previous = lastGoodLine
            val age = android.os.SystemClock.elapsedRealtime() - lastGoodAtMs
            if (previous != null && age in 0L..85L) {
                return previous.copy(confidence = previous.confidence * (1f - age / 100f).coerceAtLeast(0.1f))
            }
            lastSmoothedAngleRad = null
            lastCueCenter = null
            lastGoodLine = null
            return null
        }

        if (!smooth) {
            return bestCandidate
        }

        val prevAngle = lastSmoothedAngleRad
        val prevCue = lastCueCenter
        val finalAngleRad = if (prevAngle != null && prevCue != null &&
            prevCue.distanceTo(bestCandidate.cueBall.center) <= bestCandidate.cueBall.radius * 1.6f
        ) {
            val deltaRad = atan2(sin(bestRawAngleRad - prevAngle), cos(bestRawAngleRad - prevAngle))
            val deltaDeg = abs(deltaRad * 180.0 / PI)
            // Confidence-aware temporal filter: suppress 1-2 degree pixel shimmer,
            // but follow intentional fast aim movement without a long visual lag.
            val confidenceWeight = bestCandidate.confidence.coerceIn(0.35f, 1f)
            val alpha = when {
                deltaDeg >= 12.0 -> 1.0
                deltaDeg >= 4.0 -> 0.72
                deltaDeg >= 1.5 -> 0.48
                else -> 0.24 + 0.12 * confidenceWeight
            }
            prevAngle + deltaRad * alpha
        } else {
            bestRawAngleRad
        }

        lastSmoothedAngleRad = finalAngleRad
        lastCueCenter = bestCandidate.cueBall.center

        val smoothedDir = Pt(cos(finalAngleRad).toFloat(), sin(finalAngleRad).toFloat()).normalized()
        val angleDeg = ((finalAngleRad * 180.0 / PI).toFloat() % 360f + 360f) % 360f
        val filtered = bestCandidate.copy(
            direction = smoothedDir,
            angleDeg = angleDeg
        )
        lastGoodLine = filtered
        lastGoodAtMs = android.os.SystemClock.elapsedRealtime()
        return filtered
    }

    private data class RayScore(
        val combined: Float,
        val forwardScore: Float,
        val stickScore: Float,
        val endPoint: Pt?
    )

    private fun evaluateCueCandidate(
        buffer: PixelBuffer,
        table: DetectedTable,
        cue: Ball,
        feltLum: Float
    ): Pair<DetectedAimLine, Double>? {
        val coarseCount = 120 // 3-degree coarse scan; fine refinement follows the strongest peaks.
        val coarseScores = FloatArray(coarseCount)
        val scratch = FloatArray(3)

        for (deg in 0 until coarseCount) {
            val rad = deg * (3.0 * PI / 180.0)
            val s = scoreRay(
                buffer = buffer,
                table = table,
                cue = cue,
                angleRad = rad,
                feltLum = feltLum,
                hsvScratch = scratch
            )
            coarseScores[deg] = s.combined
        }

        // Top 3 local coarse peaks (well-separated angularly)
        val rankedPeaks = coarseScores.indices
            .sortedByDescending { coarseScores[it] }
        val chosenPeaks = mutableListOf<Int>()
        for (idx in rankedPeaks) {
            if (coarseScores[idx] <= 0.10f) break
            val farEnough = chosenPeaks.none { p ->
                val diff = abs(idx - p).let { min(it, coarseCount - it) }
                diff < 4
            }
            if (farEnough) {
                chosenPeaks.add(idx)
                if (chosenPeaks.size >= 2) break
            }
        }
        if (chosenPeaks.isEmpty()) return null

        var bestAngleRad = chosenPeaks.first() * (3.0 * PI / 180.0)
        var bestRay = RayScore(0f, 0f, 0f, null)

        for (peakDeg in chosenPeaks) {
            var offsetDeg = -3.0
            while (offsetDeg <= 3.0001) {
                val rad = (peakDeg * 3.0 + offsetDeg) * (PI / 180.0)
                val evaluated = scoreRay(
                    buffer = buffer,
                    table = table,
                    cue = cue,
                    angleRad = rad,
                    feltLum = feltLum,
                    hsvScratch = scratch
                )
                if (evaluated.combined > bestRay.combined) {
                    bestRay = evaluated
                    bestAngleRad = rad
                }
                offsetDeg += 0.20
            }
        }

        // Require visible support from the white guideline itself.
        val validDetection = bestRay.forwardScore >= 0.34f && bestRay.combined >= 0.34f
        if (!validDetection) return null

        val dir = Pt(cos(bestAngleRad).toFloat(), sin(bestAngleRad).toFloat()).normalized()
        val angleDeg = ((bestAngleRad * 180.0 / PI).toFloat() % 360f + 360f) % 360f
        val detected = DetectedAimLine(
            cueBall = cue,
            direction = dir,
            angleDeg = angleDeg,
            lineEndPoint = bestRay.endPoint,
            forwardScore = bestRay.forwardScore,
            stickScore = bestRay.stickScore,
            confidence = bestRay.combined.coerceIn(0f, 1f)
        )
        return detected to bestAngleRad
    }

    private fun scoreRay(
        buffer: PixelBuffer,
        table: DetectedTable,
        cue: Ball,
        angleRad: Double,
        feltLum: Float,
        hsvScratch: FloatArray
    ): RayScore {
        val dx = cos(angleRad).toFloat()
        val dy = sin(angleRad).toFloat()
        val px = -dy
        val py = dx

        val r = cue.radius.coerceAtLeast(6f)
        val cx = cue.center.x
        val cy = cue.center.y
        val bounds = table.bounds

        // White-line-only mode: do not scan/classify all object balls.
        // LocalContactDetector separately inspects only the short corridor near this ray.
        val maxForwardDist = rayDistanceToBounds(cx, cy, dx, dy, bounds, margin = 2f)
            .coerceAtMost(max(bounds.width, bounds.height) * 0.90f)

        val startD = r * 1.22f
        if (maxForwardDist <= startD + 6f) {
            return RayScore(0f, 0f, 0f, null)
        }

        val step = max(2.0f, r * 0.15f)
        val coreOff = max(1.2f, min(2.0f, r * 0.11f))
        val flankOff = max(4.5f, r * 0.36f)
        val nearWindowEnd = min(maxForwardDist, startD + r * 3.6f)

        var totalSamples = 0
        var whiteThinHits = 0f
        var nearWindowSamples = 0
        var nearWindowHits = 0f
        var nearOriginHits = 0
        var consecutiveGaps = 0
        var bestRunHits = 0f
        var currentRunHits = 0f
        var lastHitPt: Pt? = null

        var d = startD
        while (d <= maxForwardDist) {
            val sx = cx + dx * d
            val sy = cy + dy * d
            if (sx !in 0f..(buffer.width - 1).toFloat() || sy !in 0f..(buffer.height - 1).toFloat()) {
                break
            }

            // Sample center +/- tiny perpendicular offset to tolerate subpixel/anti-aliased thin lines
            val coreHit = isWhiteAimPixel(buffer.getPixel(sx.roundToInt(), sy.roundToInt()), feltLum, hsvScratch) ||
                isWhiteAimPixel(buffer.getPixel((sx + px * coreOff).roundToInt(), (sy + py * coreOff).roundToInt()), feltLum, hsvScratch) ||
                isWhiteAimPixel(buffer.getPixel((sx - px * coreOff).roundToInt(), (sy - py * coreOff).roundToInt()), feltLum, hsvScratch)

            var flankWhiteCount = 0
            if (isWhiteAimPixel(buffer.getPixel((sx + px * flankOff).roundToInt(), (sy + py * flankOff).roundToInt()), feltLum, hsvScratch)) {
                flankWhiteCount++
            }
            if (isWhiteAimPixel(buffer.getPixel((sx - px * flankOff).roundToInt(), (sy - py * flankOff).roundToInt()), feltLum, hsvScratch)) {
                flankWhiteCount++
            }

            // Reject solid bright white areas (both sides bright white like gloves/watermarks/cards)
            val validThinLineHit = coreHit && flankWhiteCount == 0
            val softThinHit = coreHit && flankWhiteCount == 1

            totalSamples++
            if (d <= nearWindowEnd) nearWindowSamples++

            when {
                validThinLineHit -> {
                    whiteThinHits += 1f
                    currentRunHits += 1f
                    if (d <= nearWindowEnd) {
                        nearWindowHits += 1f
                        nearOriginHits++
                    }
                    consecutiveGaps = 0
                    lastHitPt = Pt(sx, sy)
                }
                softThinHit -> {
                    whiteThinHits += 0.45f
                    currentRunHits += 0.45f
                    if (d <= nearWindowEnd) {
                        nearWindowHits += 0.45f
                    }
                    consecutiveGaps = 0
                }
                else -> {
                    consecutiveGaps++
                    // The game's status text / overlays can temporarily cover the guideline.
                    // Bridge a bounded collinear gap instead of ending the ray at the first occlusion.
                    val maxBridgeSamples = max(8, (r * 8.0f / step).toInt())
                    if (consecutiveGaps > maxBridgeSamples) {
                        if (currentRunHits > bestRunHits) bestRunHits = currentRunHits
                        currentRunHits = 0f
                    }
                }
            }
            d += step
        }
        if (currentRunHits > bestRunHits) bestRunHits = currentRunHits

        // Require at least 2 near-cue white hits so we don't lock onto a distant unrelated white patch
        if (nearOriginHits < 2 || totalSamples < 2) {
            return RayScore(0f, 0f, 0f, null)
        }

        val nearDensity = (nearWindowHits / max(1, nearWindowSamples)).coerceIn(0f, 1f)
        val totalDensity = (whiteThinHits / max(1, totalSamples)).coerceIn(0f, 1f)
        val runDistPx = bestRunHits * step
        val extentFactor = (runDistPx / max(36f, r * 10f)).coerceIn(0f, 1f)

        val forwardScore = (nearDensity * 0.45f + totalDensity * 0.30f + extentFactor * 0.25f)
            .coerceIn(0f, 1f)

        // This mode intentionally scores only the in-game white guideline.
        // Cue-stick colour/shaft detection is not required and can create false locks.
        val stickScore = 0f
        val combined = forwardScore

        return RayScore(
            combined = combined.coerceIn(0f, 1f),
            forwardScore = forwardScore,
            stickScore = stickScore,
            endPoint = lastHitPt
        )
    }

    private fun rayDistanceToBounds(
        ox: Float,
        oy: Float,
        dx: Float,
        dy: Float,
        bounds: RectBounds,
        margin: Float
    ): Float {
        var bestT = Float.MAX_VALUE
        val minX = bounds.left + margin
        val maxX = bounds.right - margin
        val minY = bounds.top + margin
        val maxY = bounds.bottom - margin

        if (abs(dx) > 1e-5f) {
            val tL = (minX - ox) / dx
            if (tL > 0f && tL < bestT) bestT = tL
            val tR = (maxX - ox) / dx
            if (tR > 0f && tR < bestT) bestT = tR
        }
        if (abs(dy) > 1e-5f) {
            val tT = (minY - oy) / dy
            if (tT > 0f && tT < bestT) bestT = tT
            val tB = (maxY - oy) / dy
            if (tB > 0f && tB < bestT) bestT = tB
        }
        return if (bestT < Float.MAX_VALUE) bestT else 0f
    }

    private fun isWhiteAimPixel(argb: Int, feltLum: Float, hsv: FloatArray): Boolean {
        ColorMath.rgbToHsv(argb, hsv)
        val sat = hsv[1]
        val value = hsv[2]
        if (sat <= 0.28f && value >= 0.72f) return true
        val lum = ColorMath.luminance(argb)
        return sat <= 0.32f && lum >= max(0.68f, feltLum + 0.30f)
    }

}
