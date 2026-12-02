package com.example.poolaimassist

import android.graphics.Bitmap
import android.graphics.Color
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.google.android.gms.tasks.Tasks
import java.util.concurrent.TimeUnit
import kotlin.math.max
import kotlin.math.min

/**
 * Live pool-ball detector tuned for the table region.
 * It searches for approximately circular regions that differ from the cyan felt,
 * then classifies solid/stripe family from the colored and white pixels.
 */
class BallDetector {
    private val textRecognizer by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }
    private data class Candidate(val x: Float, val y: Float, val score: Float, val radius: Float)

    fun detectBalls(bitmap: Bitmap, tableBounds: FloatArray? = null): List<Ball> {
        val w = bitmap.width
        val h = bitmap.height
        val bounds = tableBounds?.takeIf { it.size >= 4 }
        val left = (bounds?.get(0) ?: w * 0.10f).toInt().coerceIn(0, w - 1)
        val top = (bounds?.get(1) ?: h * 0.12f).toInt().coerceIn(0, h - 1)
        val right = (bounds?.get(2) ?: w * 0.90f).toInt().coerceIn(left + 1, w)
        val bottom = (bounds?.get(3) ?: h * 0.90f).toInt().coerceIn(top + 1, h)

        val radius = ((bottom - top) * 0.029f).coerceIn(7f, 34f)
        val scanStep = max(4, (radius * 0.52f).toInt())
        val candidates = ArrayList<Candidate>()
        var y = top + radius.toInt()
        while (y < bottom - radius) {
            var x = left + radius.toInt()
            while (x < right - radius) {
                val score = circleContrastScore(bitmap, x, y, radius)
                if (score >= 0.48f) candidates.add(Candidate(x.toFloat(), y.toFloat(), score, radius))
                x += scanStep
            }
            y += scanStep
        }

        // Greedy non-maximum suppression avoids reporting many centers for one ball.
        val accepted = ArrayList<Candidate>()
        for (candidate in candidates.sortedByDescending { it.score }) {
            if (accepted.none {
                    val dx = it.x - candidate.x
                    val dy = it.y - candidate.y
                    dx * dx + dy * dy < (radius * 1.25f) * (radius * 1.25f)
                }) accepted.add(candidate)
        }

        // Keep OCR workload bounded: at most the 16 physical balls on a standard table.
        return accepted.take(16).mapNotNull { c -> classify(bitmap, c) }
    }

    /** OCR reads the printed number from an enlarged center crop of the detected ball. */
    private fun readBallNumber(bitmap: Bitmap, c: Candidate): String? {
        val radius = c.radius
        val half = (radius * 0.58f).toInt().coerceAtLeast(5)
        val left = (c.x.toInt() - half).coerceIn(0, bitmap.width - 1)
        val top = (c.y.toInt() - half).coerceIn(0, bitmap.height - 1)
        val right = (c.x.toInt() + half).coerceIn(left + 1, bitmap.width)
        val bottom = (c.y.toInt() + half).coerceIn(top + 1, bitmap.height)
        val crop = Bitmap.createBitmap(bitmap, left, top, right - left, bottom - top)
        val enlarged = Bitmap.createScaledBitmap(crop, crop.width * 4, crop.height * 4, true)
        if (crop !== bitmap && !crop.isRecycled) crop.recycle()
        val task = try {
            textRecognizer.process(InputImage.fromBitmap(enlarged, 0))
        } catch (_: Exception) {
            if (!enlarged.isRecycled) enlarged.recycle()
            return null
        }
        // Keep the crop alive until ML Kit has actually finished, even if our short
        // wait expires and we fall back to the color-based label for this frame.
        task.addOnCompleteListener { if (!enlarged.isRecycled) enlarged.recycle() }
        return try {
            // Capture worker only; never block the UI thread. OCR timeout is a fallback,
            // not a frame failure.
            val result = Tasks.await(task, 55, TimeUnit.MILLISECONDS)
            val digits = result.text.filter { it.isDigit() }
            val number = digits.toIntOrNull()
            if (number in 1..15) number.toString() else null
        } catch (_: Exception) {
            null
        }
    }

    fun close() {
        runCatching { textRecognizer.close() }
    }

    private fun circleContrastScore(bitmap: Bitmap, cx: Int, cy: Int, radius: Float): Float {
        var hit = 0
        var total = 0
        // Sample concentric interior points, avoiding the outer anti-aliased edge.
        for (gy in -5..5) for (gx in -5..5) {
            val nx = gx / 5f
            val ny = gy / 5f
            if (nx * nx + ny * ny > 0.82f) continue
            val px = (cx + nx * radius * 0.88f).toInt().coerceIn(0, bitmap.width - 1)
            val py = (cy + ny * radius * 0.88f).toInt().coerceIn(0, bitmap.height - 1)
            if (isBallSurface(bitmap.getPixel(px, py))) hit++
            total++
        }
        return if (total == 0) 0f else hit.toFloat() / total
    }

    private fun isBallSurface(color: Int): Boolean {
        val r = Color.red(color)
        val g = Color.green(color)
        val b = Color.blue(color)
        val maxC = max(r, max(g, b))
        val minC = min(r, min(g, b))
        val saturation = if (maxC == 0) 0f else (maxC - minC).toFloat() / maxC
        val value = maxC / 255f
        val hue = hue(r, g, b)
        val vividBallColor = saturation > 0.38f && !(hue in 172f..204f)
        val whiteBallSurface = value > 0.76f && saturation < 0.30f
        val blackEightBall = value < 0.19f
        return vividBallColor || whiteBallSurface || blackEightBall
    }

    private fun classify(bitmap: Bitmap, c: Candidate): Ball? {
        val rPx = c.radius
        var red = 0L; var green = 0L; var blue = 0L
        var colored = 0; var white = 0; var dark = 0
        val hueBins = IntArray(12)
        val x0 = (c.x - rPx).toInt().coerceAtLeast(0)
        val x1 = (c.x + rPx).toInt().coerceAtMost(bitmap.width - 1)
        val y0 = (c.y - rPx).toInt().coerceAtLeast(0)
        val y1 = (c.y + rPx).toInt().coerceAtMost(bitmap.height - 1)
        for (y in y0..y1 step 2) for (x in x0..x1 step 2) {
            val dx = (x - c.x) / rPx
            val dy = (y - c.y) / rPx
            if (dx * dx + dy * dy > 0.78f) continue
            val color = bitmap.getPixel(x, y)
            val rr = Color.red(color); val gg = Color.green(color); val bb = Color.blue(color)
            val maxC = max(rr, max(gg, bb))
            val minC = min(rr, min(gg, bb))
            val sat = if (maxC == 0) 0f else (maxC - minC).toFloat() / maxC
            val value = maxC / 255f
            if (value > 0.78f && sat < 0.30f) white++
            if (value < 0.20f) dark++
            if (sat > 0.38f && !(hue(rr, gg, bb) in 172f..204f)) {
                colored++
                red += rr; green += gg; blue += bb
                val bin = (hue(rr, gg, bb) / 30f).toInt().coerceIn(0, 11)
                hueBins[bin]++
            }
        }
        val total = white + colored + dark
        if (total == 0 || colored + white + dark < 12) return null
        val whiteRatio = white.toFloat() / total
        val isCue = whiteRatio > 0.72f && colored < white * 0.40f
        val isEight = dark.toFloat() / total > 0.68f && colored < 8
        val dominantBin = hueBins.indices.maxByOrNull { hueBins[it] } ?: 0
        val label = when {
            isCue -> "CUE"
            isEight -> "8"
            else -> {
                val colorNumber = when (dominantBin) {
                    0 -> 5 // orange/red boundary; orange is common in 8-ball sets
                    1 -> 5
                    2 -> 1
                    3, 4, 5 -> 6
                    6, 7, 8 -> 2
                    9 -> 4
                    10 -> 7
                    11 -> 3
                    else -> 0
                }
                if (colorNumber == 0) "BALL"
                else if (whiteRatio > 0.22f) (colorNumber + 8).toString()
                else colorNumber.toString()
            }
        }
        val displayColor = if (colored > 0) Color.rgb(
            (red / colored).toInt(), (green / colored).toInt(), (blue / colored).toInt()
        ) else Color.WHITE
        val ocrNumber = if (!isCue) readBallNumber(bitmap, c) else null
        val finalLabel = if (isCue) "CUE" else (ocrNumber ?: label)
        return Ball(Pt(c.x, c.y), rPx, isCue, displayColor, finalLabel)
    }

    private fun hue(r: Int, g: Int, b: Int): Float {
        val rf = r / 255f; val gf = g / 255f; val bf = b / 255f
        val mx = max(rf, max(gf, bf)); val mn = min(rf, min(gf, bf))
        val d = mx - mn
        if (d == 0f) return 0f
        val h = when (mx) {
            rf -> 60f * (((gf - bf) / d) % 6f)
            gf -> 60f * (((bf - rf) / d) + 2f)
            else -> 60f * (((rf - gf) / d) + 4f)
        }
        return if (h < 0f) h + 360f else h
    }
}
