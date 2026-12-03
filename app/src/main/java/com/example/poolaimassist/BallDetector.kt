package com.example.poolaimassist

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

data class OcrCandidateText(
    val text: String,
    val confidence: Float = 0.8f
)

data class OcrValidationResult(
    val number: Int?,
    val label: String,
    val confidence: Float
)

object OcrResultValidator {
    private val digitRegex = Regex("\\b([1-9]|1[0-5])\\b")
    private val anyDigitsRegex = Regex("\\d+")

    /**
     * Validates OCR candidate strings strictly against valid pool ball numbers 1..15.
     * Never invents numbers and never defaults unknown balls to 8.
     */
    fun validate(
        candidates: List<OcrCandidateText>,
        ballType: BallType
    ): OcrValidationResult {
        if (ballType == BallType.CUE) {
            return OcrValidationResult(null, "CUE", 1f)
        }

        val fallbackLabel = when (ballType) {
            BallType.EIGHT -> "8"
            BallType.SOLID -> "SOLID?"
            BallType.STRIPE -> "STRIPE?"
            BallType.UNKNOWN -> "?"
            BallType.CUE -> "CUE"
        }

        if (candidates.isEmpty()) {
            return OcrValidationResult(null, fallbackLabel, 0f)
        }

        val validCounts = mutableMapOf<Int, Float>()
        for (cand in candidates) {
            val cleaned = cand.text.trim()
                .replace("O", "0")
                .replace("I", "1")
                .replace("l", "1")
            // Reject tokens containing out-of-range multi-digit numbers like 16, 88, 0, 100
            val allNumericTokens = anyDigitsRegex.findAll(cleaned).map { it.value }.toList()
            if (allNumericTokens.isEmpty()) continue

            for (token in allNumericTokens) {
                val parsed = token.toIntOrNull() ?: continue
                if (parsed in 1..15) {
                    // Consistency checks with visual ball classification
                    val typePenalty = when (ballType) {
                        BallType.EIGHT -> if (parsed == 8) 1.0f else 0.25f
                        BallType.SOLID -> if (parsed in 1..7) 1.0f else if (parsed in 9..15) 0.45f else 0.25f
                        BallType.STRIPE -> if (parsed in 9..15) 1.0f else if (parsed in 1..7) 0.45f else 0.25f
                        else -> 0.85f
                    }
                    val score = cand.confidence.coerceIn(0.1f, 1f) * typePenalty
                    validCounts[parsed] = max(validCounts[parsed] ?: 0f, score)
                }
            }
        }

        if (validCounts.isEmpty()) {
            return OcrValidationResult(null, fallbackLabel, 0f)
        }

        val sorted = validCounts.entries.sortedByDescending { it.value }
        val top = sorted.first()
        // Reject ambiguous ties between two distinct candidate numbers of similar confidence
        if (sorted.size >= 2 && (top.value - sorted[1].value) < 0.12f && top.value < 0.85f) {
            return OcrValidationResult(null, fallbackLabel, 0f)
        }

        if (top.value < 0.45f) {
            return OcrValidationResult(null, fallbackLabel, 0f)
        }

        return OcrValidationResult(
            number = top.key,
            label = top.key.toString(),
            confidence = top.value
        )
    }
}

class BallOcrRecognizer {

    private val recognizer by lazy {
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }

    private data class TrackedLabel(
        val x: Float,
        val y: Float,
        val number: Int,
        val hits: Int,
        val confidence: Float,
        val updatedAtMs: Long
    )

    private val temporalTracks = mutableListOf<TrackedLabel>()

    fun reset() {
        temporalTracks.clear()
    }

    /**
     * Fast non-blocking lookup that applies previously confirmed OCR ball numbers in 0ms
     * so live 15 FPS aim-line tracking never stalls waiting on ML Kit OCR.
     */
    fun applyCachedLabels(balls: List<Ball>, nowMs: Long = System.currentTimeMillis()): List<Ball> {
        if (balls.isEmpty() || temporalTracks.isEmpty()) return balls
        return balls.map { ball ->
            if (ball.type == BallType.CUE) return@map ball
            val match = temporalTracks.firstOrNull {
                hypot((it.x - ball.center.x).toDouble(), (it.y - ball.center.y).toDouble()) < ball.radius * 0.85f &&
                    (nowMs - it.updatedAtMs) < 5000L &&
                    it.hits >= 1
            }
            if (match != null) {
                ball.copy(
                    number = match.number,
                    label = match.number.toString(),
                    ocrConfidence = match.confidence
                )
            } else {
                ball
            }
        }
    }

    suspend fun recognizeBall(bitmap: Bitmap, ball: Ball, nowMs: Long = System.currentTimeMillis()): Ball {
        if (ball.type == BallType.CUE) {
            return ball.copy(number = null, label = "CUE", ocrConfidence = 1f)
        }

        // Check recent temporal confirmation first to avoid running OCR redundantly
        val existing = temporalTracks.firstOrNull {
            hypot((it.x - ball.center.x).toDouble(), (it.y - ball.center.y).toDouble()) < ball.radius * 0.7f &&
                (nowMs - it.updatedAtMs) < 3500L
        }
        if (existing != null && existing.hits >= 2) {
            return ball.copy(
                number = existing.number,
                label = existing.number.toString(),
                ocrConfidence = existing.confidence
            )
        }

        val crop = createPreprocessedNumberCrop(bitmap, ball) ?: return ball
        return try {
            val candidates = runMlKitOcr(crop)
            val validated = OcrResultValidator.validate(candidates, ball.type)
            if (validated.number != null) {
                val updatedHits = if (existing != null && existing.number == validated.number) {
                    existing.hits + 1
                } else {
                    1
                }
                temporalTracks.removeAll {
                    hypot((it.x - ball.center.x).toDouble(), (it.y - ball.center.y).toDouble()) < ball.radius * 0.8f
                }
                temporalTracks.add(
                    TrackedLabel(
                        x = ball.center.x,
                        y = ball.center.y,
                        number = validated.number,
                        hits = updatedHits,
                        confidence = validated.confidence,
                        updatedAtMs = nowMs
                    )
                )
                // Require either high single-frame confidence or 2+ temporal confirmations
                if (validated.confidence >= 0.72f || updatedHits >= 2) {
                    ball.copy(
                        number = validated.number,
                        label = validated.label,
                        ocrConfidence = validated.confidence
                    )
                } else {
                    ball
                }
            } else {
                ball.copy(number = null, label = validated.label, ocrConfidence = 0f)
            }
        } catch (_: Exception) {
            ball
        } finally {
            crop.recycle()
        }
    }

    private fun createPreprocessedNumberCrop(source: Bitmap, ball: Ball): Bitmap? {
        val r = (ball.radius * 0.58f).toInt().coerceAtLeast(6)
        val cx = ball.center.x.roundToInt()
        val cy = ball.center.y.roundToInt()
        val left = (cx - r).coerceIn(0, source.width - 2)
        val top = (cy - r).coerceIn(0, source.height - 2)
        val right = (cx + r).coerceIn(left + 2, source.width)
        val bottom = (cy + r).coerceIn(top + 2, source.height)
        val cw = right - left
        val ch = bottom - top
        if (cw < 4 || ch < 4) return null

        val rawCrop = Bitmap.createBitmap(source, left, top, cw, ch)
        val targetSize = 96
        val upscaled = Bitmap.createScaledBitmap(rawCrop, targetSize, targetSize, true)
        rawCrop.recycle()

        // Preprocess: grayscale contrast stretch + binary cleanup + white quiet-zone padding
        val pixels = IntArray(targetSize * targetSize)
        upscaled.getPixels(pixels, 0, targetSize, 0, 0, targetSize, targetSize)

        var minLum = 255
        var maxLum = 0
        val lums = IntArray(pixels.size)
        for (i in pixels.indices) {
            val p = pixels[i]
            val l = ((Color.red(p) * 30 + Color.green(p) * 59 + Color.blue(p) * 11) / 100)
            lums[i] = l
            if (l < minLum) minLum = l
            if (l > maxLum) maxLum = l
        }
        val range = max(1, maxLum - minLum)
        for (i in pixels.indices) {
            val norm = ((lums[i] - minLum) * 255) / range
            val out = if (norm < 115) 0 else 255
            pixels[i] = Color.rgb(out, out, out)
        }
        upscaled.setPixels(pixels, 0, targetSize, 0, 0, targetSize, targetSize)

        val paddedSize = 128
        val padded = Bitmap.createBitmap(paddedSize, paddedSize, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(padded)
        canvas.drawColor(Color.WHITE)
        val padOffset = (paddedSize - targetSize) / 2f
        canvas.drawBitmap(upscaled, padOffset, padOffset, Paint(Paint.FILTER_BITMAP_FLAG))
        upscaled.recycle()
        return padded
    }

    private suspend fun runMlKitOcr(bitmap: Bitmap): List<OcrCandidateText> =
        suspendCancellableCoroutine { cont ->
            val input = InputImage.fromBitmap(bitmap, 0)
            recognizer.process(input)
                .addOnSuccessListener { visionText ->
                    val list = mutableListOf<OcrCandidateText>()
                    for (block in visionText.textBlocks) {
                        for (line in block.lines) {
                            for (element in line.elements) {
                                val t = element.text.trim()
                                if (t.isNotEmpty()) {
                                    list.add(OcrCandidateText(t, 0.78f))
                                }
                            }
                        }
                    }
                    if (list.isEmpty() && visionText.text.isNotBlank()) {
                        list.add(OcrCandidateText(visionText.text.trim(), 0.70f))
                    }
                    if (cont.isActive) cont.resume(list)
                }
                .addOnFailureListener {
                    if (cont.isActive) cont.resume(emptyList())
                }
        }
}

class BallDetector {

    fun detect(buffer: PixelBuffer, table: DetectedTable?): List<Ball> {
        if (table == null || !table.isValid) return emptyList()

        val bounds = table.bounds
        val minDim = min(bounds.width, bounds.height)
        if (minDim < 50f) return emptyList()

        // Expected pool ball radius relative to playable table height
        val expectedRadius = (minDim * 0.033f).coerceIn(6f, 48f)
        val minRadius = expectedRadius * 0.56f
        val maxRadius = expectedRadius * 1.65f

        val insetMargin = max(2f, expectedRadius * 0.15f)
        val left = bounds.left.roundToInt().coerceIn(0, buffer.width - 1)
        val top = bounds.top.roundToInt().coerceIn(0, buffer.height - 1)
        val right = bounds.right.roundToInt().coerceIn(left + 1, buffer.width)
        val bottom = bounds.bottom.roundToInt().coerceIn(top + 1, buffer.height)
        val roiW = right - left
        val roiH = bottom - top
        if (roiW < 20 || roiH < 20) return emptyList()

        val feltHsv = floatArrayOf(table.feltHue, table.feltSaturation, table.feltValue)
        val scratch = FloatArray(3)

        // Step 1: Foreground mask inside playable table (excluding perimeter pocket holes/rims)
        val pocketExclR = max(8f, minDim * 0.072f)
        val pocketExclRSq = pocketExclR * pocketExclR
        val pocketAnchors = if (bounds.height <= bounds.width * 1.1f) {
            listOf(
                Pt(bounds.left, bounds.top),
                Pt(bounds.centerX, bounds.top),
                Pt(bounds.right, bounds.top),
                Pt(bounds.right, bounds.bottom),
                Pt(bounds.centerX, bounds.bottom),
                Pt(bounds.left, bounds.bottom)
            )
        } else {
            listOf(
                Pt(bounds.left, bounds.top),
                Pt(bounds.right, bounds.top),
                Pt(bounds.right, bounds.centerY),
                Pt(bounds.right, bounds.bottom),
                Pt(bounds.left, bounds.bottom),
                Pt(bounds.left, bounds.centerY)
            )
        }

        val fgMask = BooleanArray(roiW * roiH)
        for (ry in 0 until roiH) {
            val y = top + ry
            val rowOff = ry * roiW
            for (rx in 0 until roiW) {
                val x = left + rx
                val nearPocket = pocketAnchors.any { a ->
                    val dx = x - a.x
                    val dy = y - a.y
                    dx * dx + dy * dy <= pocketExclRSq
                }
                if (nearPocket) continue
                val px = buffer.getPixel(x, y)
                if (!isTableFelt(px, table.feltColorArgb, feltHsv, scratch)) {
                    fgMask[rowOff + rx] = true
                }
            }
        }

        // Step 2: Thin-line suppression (rejects 1-3px white aiming lines & thin guides)
        val thickMask = BooleanArray(roiW * roiH)
        val checkR = max(2, (expectedRadius * 0.48f).roundToInt())
        for (ry in checkR until (roiH - checkR)) {
            val rowOff = ry * roiW
            for (rx in checkR until (roiW - checkR)) {
                if (!fgMask[rowOff + rx]) continue
                val nUp = fgMask[(ry - checkR) * roiW + rx]
                val nDown = fgMask[(ry + checkR) * roiW + rx]
                val nLeft = fgMask[rowOff + (rx - checkR)]
                val nRight = fgMask[rowOff + (rx + checkR)]
                val neighbors = (if (nUp) 1 else 0) + (if (nDown) 1 else 0) +
                    (if (nLeft) 1 else 0) + (if (nRight) 1 else 0)
                if (neighbors >= 3) {
                    thickMask[rowOff + rx] = true
                }
            }
        }

        // Step 3: Connected components on thick foreground mask
        val visited = BooleanArray(roiW * roiH)
        val queue = IntArray(roiW * roiH)
        val rawCandidates = mutableListOf<Pair<Pt, Float>>()

        val minArea = (PI * minRadius * minRadius * 0.30f).toInt().coerceAtLeast(12)
        val singleMaxArea = (PI * maxRadius * maxRadius * 1.15f).toInt()

        for (ry in 1 until (roiH - 1)) {
            for (rx in 1 until (roiW - 1)) {
                val startIdx = ry * roiW + rx
                if (!thickMask[startIdx] || visited[startIdx]) continue

                var qHead = 0
                var qTail = 0
                queue[qTail++] = startIdx
                visited[startIdx] = true

                var minX = rx
                var maxX = rx
                var minY = ry
                var maxY = ry
                var sumX = 0L
                var sumY = 0L
                val compPixels = ArrayList<Int>(256)

                while (qHead < qTail) {
                    val idx = queue[qHead++]
                    compPixels.add(idx)
                    val cx = idx % roiW
                    val cy = idx / roiW
                    sumX += cx
                    sumY += cy
                    if (cx < minX) minX = cx
                    if (cx > maxX) maxX = cx
                    if (cy < minY) minY = cy
                    if (cy > maxY) maxY = cy

                    val neighbors = intArrayOf(idx - 1, idx + 1, idx - roiW, idx + roiW)
                    for (nIdx in neighbors) {
                        val nx = nIdx % roiW
                        val ny = nIdx / roiW
                        if (nx in 0 until roiW && ny in 0 until roiH &&
                            thickMask[nIdx] && !visited[nIdx]
                        ) {
                            visited[nIdx] = true
                            queue[qTail++] = nIdx
                        }
                    }
                }

                val area = compPixels.size
                if (area < minArea) continue

                val bw = (maxX - minX + 1).toFloat()
                val bh = (maxY - minY + 1).toFloat()
                val aspect = max(bw, bh) / max(1f, min(bw, bh))
                val fill = area / max(1f, bw * bh)

                // Compute PCA elongation ratio so angled cue sticks are rejected reliably
                val meanX = sumX.toFloat() / area
                val meanY = sumY.toFloat() / area
                var varX = 0f
                var varY = 0f
                var covXY = 0f
                for (pIdx in compPixels) {
                    val dx = (pIdx % roiW) - meanX
                    val dy = (pIdx / roiW) - meanY
                    varX += dx * dx
                    varY += dy * dy
                    covXY += dx * dy
                }
                varX /= area
                varY /= area
                covXY /= area
                val trace = varX + varY
                val diff = varX - varY
                val disc = sqrt(max(0f, diff * diff + 4f * covXY * covXY))
                val lambda1 = (trace + disc) * 0.5f
                val lambda2 = max(0.25f, (trace - disc) * 0.5f)
                val pcaElongation = sqrt(lambda1 / lambda2)
                val minorSigma = sqrt(lambda2)

                // Reject elongated cue sticks / aiming bars at any angle
                if (pcaElongation > 3.8f && minorSigma < expectedRadius * 0.75f) continue

                if (area <= singleMaxArea && pcaElongation <= 1.85f && aspect <= 1.75f && fill >= 0.36f) {
                    val centerX = left + meanX
                    val centerY = top + meanY
                    val estRadius = max(minRadius, min(maxRadius, (bw + bh) * 0.25f + checkR * 0.5f))
                    rawCandidates.add(Pt(centerX, centerY) to estRadius)
                } else {
                    // Split clusters (or ball connected to aiming line/stick) by strict circular clearance peaks
                    val splitCenters = splitClusterByDistancePeaks(
                        compPixels = compPixels,
                        fgMask = fgMask,
                        roiW = roiW,
                        roiH = roiH,
                        expectedRadius = expectedRadius
                    )
                    for ((px, py, pr) in splitCenters) {
                        rawCandidates.add(Pt(left + px, top + py) to pr.coerceIn(minRadius, maxRadius))
                    }
                }
            }
        }

        // Step 4: Deduplicate & classify each physical ball strictly inside table bounds
        val deduped = deduplicateCandidates(rawCandidates, minRadius * 1.45f)
        val balls = mutableListOf<Ball>()
        var nextId = 1

        for ((center, radius) in deduped) {
            if (!bounds.contains(center, margin = insetMargin * 0.2f)) continue
            if (!verifyCircularBallSupport(buffer, center, radius, table.feltColorArgb, feltHsv)) continue
            val classified = classifyBall(nextId, buffer, center, radius, table.feltColorArgb, feltHsv)
            if (classified.type == BallType.UNKNOWN && classified.detectionConfidence < 0.62f) continue
            if (classified.detectionConfidence < 0.48f) continue
            balls.add(classified)
            nextId++
        }

        return balls
    }

    private fun splitClusterByDistancePeaks(
        compPixels: List<Int>,
        fgMask: BooleanArray,
        roiW: Int,
        roiH: Int,
        expectedRadius: Float
    ): List<Triple<Float, Float, Float>> {
        // Compute local foreground clearance radius for pixels in the cluster
        val maxSearch = (expectedRadius * 1.4f).roundToInt().coerceAtLeast(4)
        val distScores = IntArray(compPixels.size)

        for (i in compPixels.indices) {
            val idx = compPixels[i]
            val cx = idx % roiW
            val cy = idx / roiW
            var r = 1
            while (r <= maxSearch) {
                if (cx - r < 0 || cx + r >= roiW || cy - r < 0 || cy + r >= roiH) break
                val diag = max(1, (r * 0.707f).roundToInt())
                val hitsBg = !fgMask[cy * roiW + (cx - r)] ||
                    !fgMask[cy * roiW + (cx + r)] ||
                    !fgMask[(cy - r) * roiW + cx] ||
                    !fgMask[(cy + r) * roiW + cx] ||
                    !fgMask[(cy - diag) * roiW + (cx - diag)] ||
                    !fgMask[(cy - diag) * roiW + (cx + diag)] ||
                    !fgMask[(cy + diag) * roiW + (cx - diag)] ||
                    !fgMask[(cy + diag) * roiW + (cx + diag)]
                if (hitsBg) break
                r++
            }
            distScores[i] = r
        }

        // Sort candidate pixels by highest clearance distance descending, pick well-separated peaks
        val minPeakDist = expectedRadius * 1.45f
        val minClearance = max(4, (expectedRadius * 0.74f).roundToInt())
        val indexed = compPixels.indices
            .filter { distScores[it] >= minClearance }
            .sortedByDescending { distScores[it] }

        val peaks = mutableListOf<Triple<Float, Float, Float>>()
        for (i in indexed) {
            val idx = compPixels[i]
            val px = (idx % roiW).toFloat()
            val py = (idx / roiW).toFloat()
            val radius = distScores[i].toFloat()
            val tooClose = peaks.any { (ox, oy, _) ->
                hypot((px - ox).toDouble(), (py - oy).toDouble()) < minPeakDist
            }
            if (!tooClose) {
                peaks.add(Triple(px, py, max(expectedRadius * 0.85f, radius)))
            }
        }
        return peaks
    }

    private fun deduplicateCandidates(
        candidates: List<Pair<Pt, Float>>,
        minDist: Float
    ): List<Pair<Pt, Float>> {
        val result = mutableListOf<Pair<Pt, Float>>()
        for (cand in candidates.sortedByDescending { it.second }) {
            val dup = result.any { it.first.distanceTo(cand.first) < minDist }
            if (!dup) result.add(cand)
        }
        return result
    }

    private fun verifyCircularBallSupport(
        buffer: PixelBuffer,
        center: Pt,
        radius: Float,
        feltArgb: Int,
        feltHsv: FloatArray
    ): Boolean {
        val scratch = FloatArray(3)
        // Dense circular support check inside 0.72 * r so hollow aiming rings & spaced text watermarks fail
        var innerNonFelt = 0
        var innerTotal = 0
        val sampleR = max(2f, radius * 0.72f)
        for (dy in -2..2) {
            for (dx in -2..2) {
                if (dx * dx + dy * dy > 5) continue // 21-point circular disc
                val sx = (center.x + dx * sampleR * 0.45f).roundToInt().coerceIn(0, buffer.width - 1)
                val sy = (center.y + dy * sampleR * 0.45f).roundToInt().coerceIn(0, buffer.height - 1)
                if (!isTableFelt(buffer.getPixel(sx, sy), feltArgb, feltHsv, scratch)) {
                    innerNonFelt++
                }
                innerTotal++
            }
        }
        return innerTotal > 0 && innerNonFelt >= (innerTotal * 0.62f)
    }

    private fun classifyBall(
        id: Int,
        buffer: PixelBuffer,
        center: Pt,
        radius: Float,
        feltArgb: Int,
        feltHsv: FloatArray
    ): Ball {
        val hsv = FloatArray(3)
        val scratch = FloatArray(3)
        val rInt = radius.roundToInt().coerceAtLeast(4)

        var whiteCount = 0
        var blackCount = 0
        var coloredCount = 0
        var totalSamples = 0

        val coloredPixels = mutableListOf<Int>()
        val hueBins = IntArray(36)

        for (dy in -rInt..rInt step max(1, rInt / 6)) {
            for (dx in -rInt..rInt step max(1, rInt / 6)) {
                val dist = hypot(dx.toDouble(), dy.toDouble()).toFloat()
                if (dist > radius * 0.85f) continue
                val sx = (center.x + dx).roundToInt().coerceIn(0, buffer.width - 1)
                val sy = (center.y + dy).roundToInt().coerceIn(0, buffer.height - 1)
                val px = buffer.getPixel(sx, sy)
                if (isTableFelt(px, feltArgb, feltHsv, scratch)) continue

                totalSamples++
                ColorMath.rgbToHsv(px, hsv)
                val hue = hsv[0]
                val sat = hsv[1]
                val value = hsv[2]

                when {
                    value >= 0.72f && sat <= 0.25f -> whiteCount++
                    value <= 0.18f || (value <= 0.28f && sat <= 0.45f) -> blackCount++
                    sat >= 0.28f && value >= 0.18f -> {
                        coloredCount++
                        coloredPixels.add(px)
                        val hb = ((hue / 10f).toInt()).coerceIn(0, 35)
                        hueBins[hb]++
                    }
                }
            }
        }

        val denom = max(1, totalSamples).toFloat()
        val whiteFrac = whiteCount / denom
        val blackFrac = blackCount / denom
        val colorFrac = coloredCount / denom

        val type = when {
            whiteFrac >= 0.68f && colorFrac < 0.14f && blackFrac < 0.14f -> BallType.CUE
            blackFrac >= 0.46f && colorFrac < 0.22f -> BallType.EIGHT
            whiteFrac >= 0.26f && colorFrac >= 0.16f -> BallType.STRIPE
            colorFrac >= 0.28f -> BallType.SOLID
            whiteFrac >= 0.55f -> BallType.CUE
            else -> BallType.UNKNOWN
        }

        val (displayColor, colorName) = when (type) {
            BallType.CUE -> ColorMath.argb(245, 248, 250) to "White"
            BallType.EIGHT -> ColorMath.argb(30, 34, 40) to "Black"
            else -> dominantBallColor(coloredPixels, hueBins)
        }

        val label = when (type) {
            BallType.CUE -> "CUE"
            BallType.EIGHT -> "8"
            BallType.SOLID -> "SOLID?"
            BallType.STRIPE -> "STRIPE?"
            BallType.UNKNOWN -> "?"
        }

        return Ball(
            id = id,
            center = center,
            radius = radius,
            type = type,
            displayColorArgb = displayColor,
            colorName = colorName,
            number = if (type == BallType.EIGHT) 8 else null,
            label = label,
            detectionConfidence = (max(whiteFrac, max(blackFrac, colorFrac)) * 0.8f + 0.2f).coerceIn(0.4f, 0.99f)
        )
    }

    private fun dominantBallColor(coloredPixels: List<Int>, hueBins: IntArray): Pair<Int, String> {
        if (coloredPixels.isEmpty()) {
            return ColorMath.argb(0, 229, 255) to "Unknown"
        }
        val bestBin = hueBins.indices.maxByOrNull { hueBins[it] } ?: 0
        val targetHue = bestBin * 10f + 5f
        val hsv = FloatArray(3)
        var sumR = 0L
        var sumG = 0L
        var sumB = 0L
        var count = 0
        for (px in coloredPixels) {
            ColorMath.rgbToHsv(px, hsv)
            if (ColorMath.hueDistance(hsv[0], targetHue) <= 24f) {
                sumR += ColorMath.red(px)
                sumG += ColorMath.green(px)
                sumB += ColorMath.blue(px)
                count++
            }
        }
        val argb = if (count > 0) {
            ColorMath.argb((sumR / count).toInt(), (sumG / count).toInt(), (sumB / count).toInt())
        } else {
            coloredPixels.first()
        }
        ColorMath.rgbToHsv(argb, hsv)
        val colorName = when {
            hsv[0] < 16f || hsv[0] >= 340f -> if (hsv[2] < 0.45f) "Maroon" else "Red"
            hsv[0] in 16f..38f -> "Orange"
            hsv[0] in 38f..72f -> "Yellow"
            hsv[0] in 72f..165f -> "Green"
            hsv[0] in 165f..255f -> "Blue"
            hsv[0] in 255f..340f -> "Purple"
            else -> "Color"
        }
        return argb to colorName
    }

    private fun isTableFelt(px: Int, feltArgb: Int, feltHsv: FloatArray, scratch: FloatArray): Boolean {
        ColorMath.rgbToHsv(px, scratch)
        if (scratch[1] < 0.14f || scratch[2] < 0.14f) return false
        val feltLum = max(0.06f, ColorMath.luminance(feltArgb))
        val lumRatio = ColorMath.luminance(px) / feltLum
        return ColorMath.hueDistance(scratch[0], feltHsv[0]) <= 15f &&
            abs(scratch[1] - feltHsv[1]) <= 0.36f &&
            abs(scratch[2] - feltHsv[2]) <= 0.36f &&
            lumRatio in 0.35f..1.75f &&
            ColorMath.rgbDistance(px, feltArgb) <= 130f
    }
}
