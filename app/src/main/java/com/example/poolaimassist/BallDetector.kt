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
 * Conservative pool-ball detector.
 * A candidate must have a ball-like interior AND a cyan/blue felt ring outside it.
 * OCR is only run after a candidate passes the geometric/color checks.
 */
class BallDetector {
    private val recognizer by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }

    private data class Candidate(
        val x: Float,
        val y: Float,
        val radius: Float,
        val score: Float,
        val interiorRatio: Float,
        val feltRingRatio: Float
    )

    fun detectBalls(bitmap: Bitmap, tableBounds: FloatArray?): List<Ball> {
        // Never scan the whole screen: if table detection failed, report no balls.
        val b = tableBounds?.takeIf { it.size >= 4 } ?: return emptyList()
        if (bitmap.width < 100 || bitmap.height < 100) return emptyList()
        val left = b[0].toInt().coerceIn(0, bitmap.width - 1)
        val top = b[1].toInt().coerceIn(0, bitmap.height - 1)
        val right = b[2].toInt().coerceIn(left + 1, bitmap.width)
        val bottom = b[3].toInt().coerceIn(top + 1, bitmap.height)
        val tableHeight = (bottom - top).toFloat()
        if (tableHeight < 100f) return emptyList()

        // Standard 8-ball diameter is roughly 5–6% of the playing-surface height.
        val radius = (tableHeight * 0.026f).coerceIn(7f, 30f)
        val step = max(3, (radius * 0.48f).toInt())
        val candidates = ArrayList<Candidate>()
        var cy = top + radius.toInt()
        while (cy < bottom - radius) {
            var cx = left + radius.toInt()
            while (cx < right - radius) {
                val candidate = scoreCandidate(bitmap, cx.toFloat(), cy.toFloat(), radius)
                if (candidate != null) candidates.add(candidate)
                cx += step
            }
            cy += step
        }

        // Non-maximum suppression: one marker per physical ball, not many per patch.
        val accepted = ArrayList<Candidate>()
        for (c in candidates.sortedByDescending { it.score }) {
            val overlaps = accepted.any { a ->
                val dx = a.x - c.x
                val dy = a.y - c.y
                dx * dx + dy * dy < (radius * 1.45f) * (radius * 1.45f)
            }
            if (!overlaps) accepted.add(c)
            if (accepted.size >= 16) break
        }

        // OCR is expensive; inspect only the strongest candidates this frame.
        return accepted.mapIndexed { index, c ->
            classify(bitmap, c, allowOcr = index < 8)
        }
    }

    private fun scoreCandidate(bitmap: Bitmap, cx: Float, cy: Float, radius: Float): Candidate? {
        var insideHit = 0
        var insideTotal = 0
        // Sample the interior, excluding the antialiased outer edge and center badge.
        for (gy in -4..4) for (gx in -4..4) {
            val nx = gx / 4f
            val ny = gy / 4f
            val d2 = nx * nx + ny * ny
            if (d2 > 0.64f || d2 < 0.035f) continue
            val x = (cx + nx * radius).toInt().coerceIn(0, bitmap.width - 1)
            val y = (cy + ny * radius).toInt().coerceIn(0, bitmap.height - 1)
            if (isBallSurface(bitmap.getPixel(x, y))) insideHit++
            insideTotal++
        }
        if (insideTotal == 0) return null
        val insideRatio = insideHit.toFloat() / insideTotal
        if (insideRatio < 0.62f) return null

        var feltHit = 0
        var ringTotal = 0
        // A real ball should be surrounded by table felt. This rejects cue sticks,
        // UI text, avatar icons and random colored patches.
        for (i in 0 until 24) {
            val a = (Math.PI * 2.0 * i / 24.0)
            for (rf in floatArrayOf(1.16f, 1.34f)) {
                val x = (cx + kotlin.math.cos(a).toFloat() * radius * rf).toInt()
                    .coerceIn(0, bitmap.width - 1)
                val y = (cy + kotlin.math.sin(a).toFloat() * radius * rf).toInt()
                    .coerceIn(0, bitmap.height - 1)
                if (isTableFelt(bitmap.getPixel(x, y))) feltHit++
                ringTotal++
            }
        }
        val feltRatio = feltHit.toFloat() / ringTotal
        if (feltRatio < 0.42f) return null

        val score = insideRatio * 0.62f + feltRatio * 0.38f
        return Candidate(cx, cy, radius, score, insideRatio, feltRatio)
    }

    private fun isBallSurface(color: Int): Boolean {
        val r = Color.red(color)
        val g = Color.green(color)
        val b = Color.blue(color)
        val maxC = max(r, max(g, b))
        val minC = min(r, min(g, b))
        val sat = if (maxC == 0) 0f else (maxC - minC).toFloat() / maxC
        val value = maxC / 255f
        val hue = hue(r, g, b)
        val colored = sat > 0.34f && !(hue in 165f..218f)
        val white = value > 0.72f && sat < 0.34f
        val black = value < 0.23f
        return colored || white || black
    }

    private fun isTableFelt(color: Int): Boolean {
        val r = Color.red(color)
        val g = Color.green(color)
        val b = Color.blue(color)
        val maxC = max(r, max(g, b))
        val minC = min(r, min(g, b))
        val sat = if (maxC == 0) 0f else (maxC - minC).toFloat() / maxC
        val h = hue(r, g, b)
        return h in 165f..218f && sat > 0.18f && g > 55 && b > 65
    }

    private fun classify(bitmap: Bitmap, c: Candidate, allowOcr: Boolean): Ball {
        var red = 0L
        var green = 0L
        var blue = 0L
        var colored = 0
        var white = 0
        var dark = 0
        val r = c.radius
        for (y in (c.y - r * 0.72f).toInt()..(c.y + r * 0.72f).toInt() step 2) {
            for (x in (c.x - r * 0.72f).toInt()..(c.x + r * 0.72f).toInt() step 2) {
                if (x !in 0 until bitmap.width || y !in 0 until bitmap.height) continue
                val dx = (x - c.x) / r
                val dy = (y - c.y) / r
                if (dx * dx + dy * dy > 0.50f) continue
                val color = bitmap.getPixel(x, y)
                val rr = Color.red(color)
                val gg = Color.green(color)
                val bb = Color.blue(color)
                val maxC = max(rr, max(gg, bb))
                val minC = min(rr, min(gg, bb))
                val sat = if (maxC == 0) 0f else (maxC - minC).toFloat() / maxC
                val value = maxC / 255f
                if (value > 0.72f && sat < 0.34f) white++
                if (value < 0.23f) dark++
                if (sat > 0.34f && !(hue(rr, gg, bb) in 165f..218f)) {
                    colored++
                    red += rr
                    green += gg
                    blue += bb
                }
            }
        }
        val total = (white + colored + dark).coerceAtLeast(1)
        val whiteRatio = white.toFloat() / total
        val darkRatio = dark.toFloat() / total
        val isCue = whiteRatio > 0.78f && colored < white * 0.28f
        val isEight = darkRatio > 0.72f && colored < 10
        val displayColor = if (colored > 0) Color.rgb(
            (red / colored).toInt().coerceIn(0, 255),
            (green / colored).toInt().coerceIn(0, 255),
            (blue / colored).toInt().coerceIn(0, 255)
        ) else Color.WHITE

        val label = when {
            isCue -> "CUE"
            isEight -> "8"
            else -> {
                val ocr = if (allowOcr) readBallNumber(bitmap, c) else null
                ocr ?: if (whiteRatio > 0.30f) "STRIPE?" else "SOLID?"
            }
        }
        return Ball(Pt(c.x, c.y), r, isCue, displayColor, label)
    }

    /** Read only a tight center badge and accept an exact 1–15 token, never any digit substring. */
    private fun readBallNumber(bitmap: Bitmap, c: Candidate): String? {
        val half = (c.radius * 0.36f).toInt().coerceAtLeast(4)
        val left = (c.x.toInt() - half).coerceIn(0, bitmap.width - 1)
        val top = (c.y.toInt() - half).coerceIn(0, bitmap.height - 1)
        val right = (c.x.toInt() + half).coerceIn(left + 1, bitmap.width)
        val bottom = (c.y.toInt() + half).coerceIn(top + 1, bitmap.height)
        val crop = Bitmap.createBitmap(bitmap, left, top, right - left, bottom - top)
        val enlarged = Bitmap.createScaledBitmap(crop, crop.width * 5, crop.height * 5, true)
        crop.recycle()
        val task = try {
            recognizer.process(InputImage.fromBitmap(enlarged, 0))
        } catch (_: Exception) {
            enlarged.recycle()
            return null
        }
        task.addOnCompleteListener { if (!enlarged.isRecycled) enlarged.recycle() }
        return try {
            val result = Tasks.await(task, 45, TimeUnit.MILLISECONDS)
            val tokens = Regex("(?<!\\d)(?:1[0-5]|[1-9])(?!\\d)")
                .findAll(result.text.replace('O', '0').replace('o', '0'))
                .map { it.value }.distinct().toList()
            if (tokens.size == 1) tokens.first() else null
        } catch (_: Exception) {
            null
        }
    }

    private fun hue(r: Int, g: Int, b: Int): Float {
        val rf = r / 255f
        val gf = g / 255f
        val bf = b / 255f
        val mx = max(rf, max(gf, bf))
        val mn = min(rf, min(gf, bf))
        val d = mx - mn
        if (d == 0f) return 0f
        val h = when (mx) {
            rf -> 60f * (((gf - bf) / d) % 6f)
            gf -> 60f * (((bf - rf) / d) + 2f)
            else -> 60f * (((rf - gf) / d) + 4f)
        }
        return if (h < 0f) h + 360f else h
    }

    fun close() {
        runCatching { recognizer.close() }
    }
}
