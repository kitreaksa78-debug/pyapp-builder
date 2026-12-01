package com.example.poolaimassist

import android.graphics.Bitmap
import android.graphics.Color
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Heuristic felt detector + calibrated-pocket fallback bounds.
 */
class TableDetector(
    private val minRegionFraction: Float = 0.035f
) {
    fun boundsFromPockets(pockets: List<Pt>): TableBounds? {
        if (pockets.size < 6) return null
        val minX = pockets.minOf { it.x }
        val maxX = pockets.maxOf { it.x }
        val minY = pockets.minOf { it.y }
        val maxY = pockets.maxOf { it.y }
        if (maxX <= minX || maxY <= minY) return null
        return TableBounds(minX, minY, maxX, maxY)
    }

    fun detect(bitmap: Bitmap, calibratedPockets: List<Pt> = emptyList()): TableBounds? {
        val autoBounds = detectFelt(bitmap)
        if (autoBounds != null) return autoBounds
        return boundsFromPockets(calibratedPockets)
    }

    private fun detectFelt(bitmap: Bitmap): TableBounds? {
        if (bitmap.width < 100 || bitmap.height < 100) return null

        val step = max(3, min(bitmap.width, bitmap.height) / 360)
        val leftLimit = (bitmap.width * 0.03f).toInt()
        val rightLimit = (bitmap.width * 0.97f).toInt()
        val topLimit = (bitmap.height * 0.05f).toInt()
        val bottomLimit = (bitmap.height * 0.95f).toInt()
        val cols = ((rightLimit - leftLimit) + step - 1) / step
        val rows = ((bottomLimit - topLimit) + step - 1) / step
        if (cols < 10 || rows < 10) return null

        val hues = FloatArray(cols * rows)
        val sats = FloatArray(cols * rows)
        val vals = FloatArray(cols * rows)
        val hueBins = IntArray(24)
        val hsv = FloatArray(3)

        for (r in 0 until rows) for (c in 0 until cols) {
            val x = (leftLimit + c * step).coerceAtMost(bitmap.width - 1)
            val y = (topLimit + r * step).coerceAtMost(bitmap.height - 1)
            Color.colorToHSV(bitmap.getPixel(x, y), hsv)
            val i = r * cols + c
            hues[i] = hsv[0]; sats[i] = hsv[1]; vals[i] = hsv[2]
            if (hsv[1] >= 0.24f && hsv[2] in 0.12f..0.94f && hsv[0] in 65f..220f) {
                hueBins[(hsv[0] / 15f).toInt().coerceIn(0, 23)]++
            }
        }

        val bestBin = hueBins.indices.maxByOrNull { hueBins[it] } ?: return null
        if (hueBins[bestBin] < 30) return null
        val targetHue = bestBin * 15f + 7.5f
        val mask = BooleanArray(cols * rows)
        for (i in mask.indices) {
            val delta = abs(hues[i] - targetHue).let { min(it, 360f - it) }
            mask[i] = sats[i] >= 0.22f && vals[i] in 0.10f..0.96f && delta <= 22f
        }

        val seen = BooleanArray(mask.size)
        var bestCount = 0
        var bestMinC = 0; var bestMaxC = 0; var bestMinR = 0; var bestMaxR = 0
        val queue = IntArray(mask.size)
        for (start in mask.indices) {
            if (!mask[start] || seen[start]) continue
            var head = 0; var tail = 0
            queue[tail++] = start; seen[start] = true
            var count = 0
            var minC = start % cols; var maxC = minC
            var minR = start / cols; var maxR = minR
            while (head < tail) {
                val idx = queue[head++]
                val rr = idx / cols; val cc = idx % cols
                count++
                minC = min(minC, cc); maxC = max(maxC, cc)
                minR = min(minR, rr); maxR = max(maxR, rr)
                val neighbors = intArrayOf(
                    if (cc > 0) idx - 1 else -1,
                    if (cc + 1 < cols) idx + 1 else -1,
                    if (rr > 0) idx - cols else -1,
                    if (rr + 1 < rows) idx + cols else -1
                )
                for (n in neighbors) {
                    if (n >= 0 && mask[n] && !seen[n]) {
                        seen[n] = true
                        queue[tail++] = n
                    }
                }
            }
            if (count > bestCount) {
                bestCount = count
                bestMinC = minC; bestMaxC = maxC
                bestMinR = minR; bestMaxR = maxR
            }
        }

        val regionFraction = bestCount.toFloat() / mask.size
        if (regionFraction < minRegionFraction) return null

        val rawLeft = leftLimit + bestMinC * step
        val rawRight = leftLimit + bestMaxC * step
        val rawTop = topLimit + bestMinR * step
        val rawBottom = topLimit + bestMaxR * step
        val width = (rawRight - rawLeft).toFloat()
        val height = (rawBottom - rawTop).toFloat()
        if (width < bitmap.width * 0.28f || height < bitmap.height * 0.10f) return null
        val aspect = width / height
        if (aspect !in 1.15f..3.4f) return null

        val insetX = width * 0.025f
        val insetY = height * 0.035f
        val bounds = TableBounds(
            rawLeft + insetX, rawTop + insetY,
            rawRight - insetX, rawBottom - insetY
        )
        if (bounds.width <= 0f || bounds.height <= 0f) return null
        return bounds
    }
}
