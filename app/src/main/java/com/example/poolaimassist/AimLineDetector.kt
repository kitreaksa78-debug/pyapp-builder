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
 * Performs a 360-degree coarse radial scan + 0.15-degree fine peak refinement around the cue ball,
 * verifying thin bright guideline pixels forward while confirming cue stick shaft alignment opposite.
 */
class AimLineDetector {

    private var lastSmoothedAngleRad: Double? = null
    private var lastCueCenter: Pt? = null
    private var lastValidDetection: DetectedAimLine? = null
    private var lastValidAtMs: Long = 0L

    // A single missed/noisy frame should not make the overlay blink or jump.
    // Keep the last confirmed line very briefly, then clear it to avoid stale guidance.
    private val shortLossGraceMs = 120L

    fun reset() {
        lastSmoothedAngleRad = null
        lastCueCenter = null
        lastValidDetection = null
        lastValidAtMs = 0L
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

        val cueCandidates = balls.filter { it.type == BallType.CUE }
            .ifEmpty {
                // Fallback: test up to 2 highest-confidence stripe/unknown white-bearing candidates
                balls.sortedByDescending { it.detectionConfidence }.take(2)
            }

        val feltHsv = floatArrayOf(table.feltHue, table.feltSaturation, table.feltValue)
        val feltLum = ColorMath.luminance(table.feltColorArgb)

        var bestCandidate: DetectedAimLine? = null
        var bestRawAngleRad = 0.0

        for (cue in cueCandidates) {
            val objectBalls = balls.filter { it.id != cue.id }
            val result = evaluateCueCandidate(
                buffer = buffer,
                table = table,
                cue = cue,
                objectBalls = objectBalls,
                feltHsv = feltHsv,
                feltLum = feltLum
            ) ?: continue

            if (bestCandidate == null || result.first.confidence > bestCandidate.confidence) {
                bestCandidate = result.first
                bestRawAngleRad = result.second
            }
        }

        if (bestCandidate == null) {
            val now = System.currentTimeMillis()
            val previous = lastValidDetection
            val age = now - lastValidAtMs
            if (previous != null && age in 0..shortLossGraceMs) {
                val keep = (1f - age.toFloat() / shortLossGraceMs.toFloat()).coerceIn(0.15f, 1f)
                return previous.copy(
                    confidence = previous.confidence * keep,
                    forwardScore = previous.forwardScore * keep,
                    stickScore = previous.stickScore * keep
                )
            }
            lastSmoothedAngleRad = null
            lastCueCenter = null
            lastValidDetection = null
            lastValidAtMs = 0L
            return null
        }

        if (!smooth) {
            lastValidDetection = bestCandidate
            lastValidAtMs = System.currentTimeMillis()
            return bestCandidate
        }

        val prevAngle = lastSmoothedAngleRad
        val prevCue = lastCueCenter
        val sameCue = prevAngle != null && prevCue != null &&
            prevCue.distanceTo(bestCandidate.cueBall.center) <= bestCandidate.cueBall.radius * 2.2f
        val finalAngleRad = if (sameCue) {
            val deltaRad = atan2(sin(bestRawAngleRad - prevAngle!!), cos(bestRawAngleRad - prevAngle!!))
            val deltaDeg = abs(deltaRad * 180.0 / PI)
            // Confidence-adaptive circular smoothing: damp small detector shimmer but follow
            // intentional aiming movement quickly. Avoid hard snapping on ordinary 2-4 degree noise.
            val baseAlpha = when {
                deltaDeg < 1.0 -> 0.32
                deltaDeg < 3.5 -> 0.58
                deltaDeg < 8.0 -> 0.78
                else -> 0.92
            }
            val confidenceBoost = (bestCandidate.confidence - 0.5f).coerceIn(0f, 0.35f) * 0.25
            val alpha = (baseAlpha + confidenceBoost).coerceIn(0.25, 0.96)
            prevAngle!! + deltaRad * alpha
        } else {
            bestRawAngleRad
        }

        lastSmoothedAngleRad = finalAngleRad
        lastCueCenter = bestCandidate.cueBall.center

        val smoothedDir = Pt(cos(finalAngleRad).toFloat(), sin(finalAngleRad).toFloat()).normalized()
        val angleDeg = ((finalAngleRad * 180.0 / PI).toFloat() % 360f + 360f) % 360f
        // Keep the detected guideline length, but re-project its endpoint onto the smoothed axis
        // so the rendered line and the reported live angle cannot disagree.
        val endDistance = bestCandidate.lineEndPoint?.distanceTo(bestCandidate.cueBall.center)
        val smoothedEnd = if (endDistance != null && endDistance > 0f) {
            bestCandidate.cueBall.center + smoothedDir * endDistance
        } else bestCandidate.lineEndPoint
        val stable = bestCandidate.copy(
            direction = smoothedDir,
            angleDeg = angleDeg,
            lineEndPoint = smoothedEnd
        )
        lastValidDetection = stable
        lastValidAtMs = System.currentTimeMillis()
        return stable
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
        objectBalls: List<Ball>,
        feltHsv: FloatArray,
        feltLum: Float
    ): Pair<DetectedAimLine, Double>? {
        val coarseCount = 360
        val coarseScores = FloatArray(coarseCount)
        val scratch = FloatArray(3)

        for (deg in 0 until coarseCount) {
            val rad = deg * (PI / 180.0)
            val s = scoreRay(
                buffer = buffer,
                table = table,
                cue = cue,
                objectBalls = objectBalls,
                angleRad = rad,
                feltHsv = feltHsv,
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
                val diff = abs(idx - p).let { min(it, 360 - it) }
                diff < 12
            }
            if (farEnough) {
                chosenPeaks.add(idx)
                if (chosenPeaks.size >= 3) break
            }
        }
        if (chosenPeaks.isEmpty()) return null

        var bestAngleRad = chosenPeaks.first() * (PI / 180.0)
        var bestRay = RayScore(0f, 0f, 0f, null)

        for (peakDeg in chosenPeaks) {
            var offsetDeg = -2.4
            while (offsetDeg <= 2.4001) {
                val rad = (peakDeg + offsetDeg) * (PI / 180.0)
                val evaluated = scoreRay(
                    buffer = buffer,
                    table = table,
                    cue = cue,
                    objectBalls = objectBalls,
                    angleRad = rad,
                    feltHsv = feltHsv,
                    feltLum = feltLum,
                    hsvScratch = scratch
                )
                if (evaluated.combined > bestRay.combined) {
                    bestRay = evaluated
                    bestAngleRad = rad
                }
                offsetDeg += 0.15
            }
        }

        // Minimum threshold: must either have solid forward guideline support or strong combined guideline+stick
        val validDetection = bestRay.combined >= 0.42f &&
            (bestRay.forwardScore >= 0.34f || (bestRay.forwardScore >= 0.22f && bestRay.stickScore >= 0.52f))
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
        objectBalls: List<Ball>,
        angleRad: Double,
        feltHsv: FloatArray,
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

        // 1. Compute forward travel limit along angle before reaching cushion or first object ball center
        var maxForwardDist = rayDistanceToBounds(cx, cy, dx, dy, bounds, margin = 2f)
            .coerceAtMost(max(bounds.width, bounds.height) * 0.90f)

        for (obj in objectBalls) {
            val ox = obj.center.x - cx
            val oy = obj.center.y - cy
            val proj = ox * dx + oy * dy
            if (proj <= r * 1.1f) continue
            val perpSq = ox * ox + oy * oy - proj * proj
            val collR = r + obj.radius
            if (perpSq <= collR * collR) {
                val halfChord = sqrt(max(0f, collR * collR - perpSq))
                val impactT = (proj - halfChord).coerceAtLeast(r * 1.15f)
                // Stop white-line sampling just before entering the target ball's body (+ allow crosshair rim)
                val stopT = impactT + r * 0.15f
                if (stopT < maxForwardDist) {
                    maxForwardDist = stopT
                }
            }
        }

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
                    if (consecutiveGaps >= 4) {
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

        // 2. Measure opposite ray (-dx, -dy) for cue stick confirmation
        val stickScore = measureCueStickScore(
            buffer = buffer,
            cue = cue,
            backDx = -dx,
            backDy = -dy,
            perpX = px,
            perpY = py,
            feltArgb = table.feltColorArgb,
            feltHsv = feltHsv,
            hsvScratch = hsvScratch
        )

        // When a clear long white guideline exists, forward score carries primary weight;
        // cue stick breaks ambiguities when guideline is short or passes faint felt markings.
        val combined = if (runDistPx >= r * 5f && forwardScore >= 0.45f) {
            forwardScore * 0.78f + stickScore * 0.22f
        } else {
            forwardScore * 0.62f + stickScore * 0.38f
        }

        return RayScore(
            combined = combined.coerceIn(0f, 1f),
            forwardScore = forwardScore,
            stickScore = stickScore,
            endPoint = lastHitPt
        )
    }

    private fun measureCueStickScore(
        buffer: PixelBuffer,
        cue: Ball,
        backDx: Float,
        backDy: Float,
        perpX: Float,
        perpY: Float,
        feltArgb: Int,
        feltHsv: FloatArray,
        hsvScratch: FloatArray
    ): Float {
        val r = cue.radius.coerceAtLeast(6f)
        val step = max(3f, r * 0.22f)
        val flank = max(6f, r * 0.55f)
        val startD = r * 1.45f
        val maxD = min(max(buffer.width, buffer.height) * 0.35f, r * 15f)

        var samples = 0
        var stickHits = 0f
        var d = startD
        while (d <= maxD) {
            val sx = (cue.center.x + backDx * d).roundToInt()
            val sy = (cue.center.y + backDy * d).roundToInt()
            if (sx !in 2 until (buffer.width - 2) || sy !in 2 until (buffer.height - 2)) {
                break
            }

            val centerPx = buffer.getPixel(sx, sy)
            val centerNonFelt = !isFeltSample(centerPx, feltArgb, feltHsv, hsvScratch)
            val f1x = (sx + perpX * flank).roundToInt().coerceIn(0, buffer.width - 1)
            val f1y = (sy + perpY * flank).roundToInt().coerceIn(0, buffer.height - 1)
            val f2x = (sx - perpX * flank).roundToInt().coerceIn(0, buffer.width - 1)
            val f2y = (sy - perpY * flank).roundToInt().coerceIn(0, buffer.height - 1)

            val side1Felt = isFeltSample(buffer.getPixel(f1x, f1y), feltArgb, feltHsv, hsvScratch)
            val side2Felt = isFeltSample(buffer.getPixel(f2x, f2y), feltArgb, feltHsv, hsvScratch)

            samples++
            if (centerNonFelt) {
                if (side1Felt && side2Felt) {
                    stickHits += 1.0f
                } else if (side1Felt || side2Felt) {
                    stickHits += 0.55f
                } else {
                    // Over rail/border beyond table cushion: still partial confirmation of continuing shaft
                    stickHits += 0.35f
                }
            }
            d += step
        }

        if (samples < 3) return 0f
        return (stickHits / samples.toFloat()).coerceIn(0f, 1f)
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
}
