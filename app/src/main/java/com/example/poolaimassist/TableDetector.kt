package com.example.poolaimassist

import android.graphics.Bitmap
import kotlin.math.max
import kotlin.math.min

data class DetectedTable(
    val left: Float, val top: Float, val right: Float, val bottom: Float,
    val pockets: List<Pt>
)

/** Lightweight live felt-rectangle detector; estimates corner and side-middle pockets. */
class TableDetector {
    fun detect(bitmap: Bitmap): DetectedTable? {
        val w = bitmap.width
        val h = bitmap.height
        if (w < 200 || h < 120) return null
        val step = max(2, min(w, h) / 360)
        val cols = w / step
        val rows = h / step
        val rowHits = IntArray(rows)
        val colHits = IntArray(cols)

        for (r in 0 until rows) for (c in 0 until cols) {
            val color = bitmap.getPixel(c * step, r * step)
            val red = (color shr 16) and 255
            val green = (color shr 8) and 255
            val blue = color and 255
            val felt = green > 65 && blue > 75 &&
                green > red * 1.12f && blue > red * 1.08f &&
                max(green, blue) - min(red, min(green, blue)) > 28
            if (felt) { rowHits[r]++; colHits[c]++ }
        }

        val yr = bestRun(rowHits) { it >= cols * 0.24f } ?: return null
        val xr = bestRun(colHits) { it >= rows * 0.20f } ?: return null
        var left = xr.first * step.toFloat()
        var right = min(w, (xr.second + 1) * step).toFloat()
        var top = yr.first * step.toFloat()
        var bottom = min(h, (yr.second + 1) * step).toFloat()
        val tw = right - left
        val th = bottom - top
        if (tw < w * 0.38f || th < h * 0.30f || tw / th !in 1.35f..2.75f) return null

        left += tw * 0.006f
        right -= tw * 0.006f
        top += th * 0.008f
        bottom -= th * 0.008f
        val midX = (left + right) / 2f
        return DetectedTable(left, top, right, bottom, listOf(
            Pt(left, top), Pt(midX, top), Pt(right, top),
            Pt(right, bottom), Pt(midX, bottom), Pt(left, bottom)
        ))
    }

    private fun bestRun(values: IntArray, accept: (Int) -> Boolean): Pair<Int, Int>? {
        var bestStart = -1; var bestEnd = -1; var start = -1
        for (i in values.indices) {
            if (accept(values[i])) {
                if (start < 0) start = i
            } else if (start >= 0) {
                if (bestStart < 0 || i - start > bestEnd - bestStart + 1) {
                    bestStart = start; bestEnd = i - 1
                }
                start = -1
            }
        }
        if (start >= 0 && (bestStart < 0 || values.size - start > bestEnd - bestStart + 1)) {
            bestStart = start; bestEnd = values.lastIndex
        }
        return if (bestStart >= 0) bestStart to bestEnd else null
    }
}
