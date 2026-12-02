package com.example.poolaimassist

import android.graphics.Bitmap
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

data class DetectedTable(
    val left: Float, val top: Float, val right: Float, val bottom: Float,
    val pockets: List<Pt>,
    val pocketConfidence: Float
)

/**
 * Detects the felt/table rectangle, then derives the six standard pocket centers
 * from that rectangle. The previous implementation additionally demanded six
 * dark-circle matches; rail highlights, shadows and cue lines made that test fail
 * even when the table was clearly visible. Geometry is more stable for this game.
 */
class TableDetector {
    private var stable: DetectedTable? = null
    private var stableFrames = 0

    fun detect(bitmap: Bitmap): DetectedTable? {
        val w = bitmap.width
        val h = bitmap.height
        if (w < 200 || h < 120) return null
        val step = max(2, min(w, h) / 420)
        val cols = w / step
        val rows = h / step
        val rowHits = IntArray(rows)
        val colHits = IntArray(cols)

        // Sample the whole frame. Cue guideline is a narrow line and is ignored
        // by the majority-of-row/column threshold below.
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
        val ratio = tw / th
        if (tw < w * 0.38f || th < h * 0.30f || ratio !in 1.35f..2.75f) return null

        // The felt color scan includes a few pixels of rail/pocket boundary.
        // Small inset places the outer four pocket centers close to the table corners.
        val insetX = tw * 0.006f
        val insetY = th * 0.008f
        left += insetX
        right -= insetX
        top += insetY
        bottom -= insetY
        val midX = (left + right) * 0.5f

        // Standard 8-ball table: four corner pockets and two side pockets.
        // On this game's camera view the detected felt boundary closely tracks
        // the pocket centers, so use it directly rather than a fragile black-pixel scan.
        val pockets = listOf(
            Pt(left, top),
            Pt(midX, top - th * 0.010f),
            Pt(right, top),
            Pt(right, bottom),
            Pt(midX, bottom + th * 0.010f),
            Pt(left, bottom)
        )
        val raw = DetectedTable(left, top, right, bottom, pockets, 0.90f)

        val previous = stable
        if (previous != null && similar(previous, raw, tw, th)) {
            stableFrames++
            val blend = if (stableFrames < 3) 0.45f else 0.22f
            val smoothedPockets = raw.pockets.mapIndexed { i, point ->
                val old = previous.pockets[i]
                Pt(old.x * (1f - blend) + point.x * blend,
                    old.y * (1f - blend) + point.y * blend)
            }
            val result = raw.copy(pockets = smoothedPockets)
            stable = result
            return result
        }
        stableFrames = 1
        stable = raw
        return raw
    }

    private fun similar(a: DetectedTable, b: DetectedTable, tableW: Float, tableH: Float): Boolean {
        if (abs(a.left - b.left) > tableW * 0.06f ||
            abs(a.top - b.top) > tableH * 0.07f) return false
        return a.pockets.indices.all { i ->
            val dx = a.pockets[i].x - b.pockets[i].x
            val dy = a.pockets[i].y - b.pockets[i].y
            dx * dx + dy * dy < (max(tableW, tableH) * 0.08f).let { it * it }
        }
    }

    private fun bestRun(values: IntArray, accept: (Int) -> Boolean): Pair<Int, Int>? {
        // Merge small gaps caused by highlights, the aiming line or table graphics.
        val maxGap = 6
        var bestStart = -1
        var bestEnd = -1
        var start = -1
        var lastHit = -1
        for (i in values.indices) {
            if (accept(values[i])) {
                if (start < 0) start = i
                lastHit = i
            } else if (start >= 0 && i - lastHit > maxGap) {
                if (bestStart < 0 || lastHit - start > bestEnd - bestStart) {
                    bestStart = start
                    bestEnd = lastHit
                }
                start = -1
                lastHit = -1
            }
        }
        if (start >= 0 && (bestStart < 0 || lastHit - start > bestEnd - bestStart)) {
            bestStart = start
            bestEnd = lastHit
        }
        return if (bestStart >= 0) bestStart to bestEnd else null
    }
}
