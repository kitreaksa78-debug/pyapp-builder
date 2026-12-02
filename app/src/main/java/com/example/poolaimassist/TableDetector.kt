package com.example.poolaimassist

import android.graphics.Bitmap
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Table bounds and the six visually verified pocket centers in capture-screen pixels. */
data class DetectedTable(
    val left: Float, val top: Float, val right: Float, val bottom: Float,
    val pockets: List<Pt>,
    val pocketConfidence: Float
)

/**
 * Live table + pocket detector.
 * 1) Finds the largest plausible felt rectangle.
 * 2) Searches around the six geometric pocket locations for dark circular openings.
 * 3) Rejects the frame unless all six openings pass a center-vs-rim test.
 * 4) Stabilizes successive detections to reduce marker jitter.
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

        // Keep bounds at the felt edge; pocket centers sit just beyond the felt corners/rails.
        val insetX = tw * 0.006f
        val insetY = th * 0.008f
        left += insetX; right -= insetX; top += insetY; bottom -= insetY
        val midX = (left + right) / 2f

        val expected = listOf(
            Pt(left - tw * 0.014f, top - th * 0.030f),
            Pt(midX, top - th * 0.040f),
            Pt(right + tw * 0.014f, top - th * 0.030f),
            Pt(right + tw * 0.014f, bottom + th * 0.030f),
            Pt(midX, bottom + th * 0.040f),
            Pt(left - tw * 0.014f, bottom + th * 0.030f)
        )
        // Pocket openings are substantially wider than the felt-color edge.
        // Use a larger sampling radius so the outer cushion/rail forms the bright ring.
        val cornerRadius = th * 0.078f
        val sideRadius = th * 0.070f
        val found = expected.mapIndexed { index, point ->
            val radius = if (index == 1 || index == 4) sideRadius else cornerRadius
            findDarkPocket(bitmap, point, radius, tw, th) ?: return null
        }
        val confidence = found.map { it.second }.average().toFloat()
        if (confidence < 0.43f) return null

        val raw = DetectedTable(left, top, right, bottom, found.map { it.first }, confidence)
        val previous = stable
        if (previous != null && previous.pockets.size == 6 && similar(previous, raw, tw, th)) {
            stableFrames++
            val blend = if (stableFrames < 3) 0.35f else 0.18f
            val smoothed = raw.pockets.mapIndexed { i, p ->
                val old = previous.pockets[i]
                Pt(old.x * (1f - blend) + p.x * blend, old.y * (1f - blend) + p.y * blend)
            }
            val result = raw.copy(pockets = smoothed)
            stable = result
            return result
        }
        stableFrames = 1
        stable = raw
        // First valid frame is accepted for display, then refined by subsequent live frames.
        return raw
    }

    /** Returns the best dark circular candidate and confidence in [0,1]. */
    private fun findDarkPocket(bitmap: Bitmap, expected: Pt, radius: Float, tableW: Float, tableH: Float): Pair<Pt, Float>? {
        // Search wide enough to absorb small table-boundary shifts caused by
        // the cue guideline, ball rack, and decorative rail pixels.
        val search = max(8f, max(radius * 0.62f, tableH * 0.040f))
        val stride = max(2, (radius / 10f).toInt())
        var bestPoint: Pt? = null
        var bestScore = 0f
        var dy = -search.toInt()
        while (dy <= search.toInt()) {
            var dx = -search.toInt()
            while (dx <= search.toInt()) {
                val cx = (expected.x + dx).toInt()
                val cy = (expected.y + dy).toInt()
                if (cx > radius && cy > radius && cx < bitmap.width - radius && cy < bitmap.height - radius) {
                    var centerN = 0; var centerDark = 0
                    var ringN = 0; var ringDark = 0; var ringLum = 0
                    var y = -radius.toInt()
                    while (y <= radius.toInt()) {
                        var x = -radius.toInt()
                        while (x <= radius.toInt()) {
                            val d2 = x * x + y * y
                            if (d2 <= (radius * 0.52f).let { (it * it).toInt() }) {
                                val lum = luminance(bitmap.getPixel(cx + x, cy + y))
                                centerN++; if (lum < 72) centerDark++
                            } else if (d2 in (radius * radius * 0.62f).toInt()..(radius * radius * 1.12f).toInt()) {
                                val lum = luminance(bitmap.getPixel(cx + x, cy + y))
                                ringN++; ringLum += lum; if (lum < 72) ringDark++
                            }
                            x += stride
                        }
                        y += stride
                    }
                    if (centerN > 0 && ringN > 0) {
                        val cDark = centerDark.toFloat() / centerN
                        val rDark = ringDark.toFloat() / ringN
                        val rMean = ringLum.toFloat() / ringN
                        // Pocket: mostly dark center, brighter cushion/felt ring, circular neighborhood.
                        val score = (cDark * 0.62f + (1f - rDark) * 0.23f + (rMean / 255f) * 0.15f)
                        // The pocket's dark center is the strongest cue. The rim can
                        // include dark/red cushion pixels, so avoid an overly high
                        // mean-luminance threshold that rejects real pockets.
                        if (cDark >= 0.68f && rMean >= 48f && cDark - rDark >= 0.16f && score > bestScore) {
                            bestScore = score
                            bestPoint = Pt(cx.toFloat(), cy.toFloat())
                        }
                    }
                }
                dx += max(2, (search / 3f).toInt())
            }
            dy += max(2, (search / 3f).toInt())
        }
        val point = bestPoint ?: return null
        return point to bestScore.coerceIn(0f, 1f)
    }

    private fun luminance(color: Int): Int {
        val r = (color shr 16) and 255
        val g = (color shr 8) and 255
        val b = color and 255
        return (r * 0.299f + g * 0.587f + b * 0.114f).toInt()
    }

    private fun similar(a: DetectedTable, b: DetectedTable, w: Float, h: Float): Boolean {
        if (abs(a.left - b.left) > w * 0.04f || abs(a.top - b.top) > h * 0.05f) return false
        return a.pockets.indices.all { i ->
            val dx = a.pockets[i].x - b.pockets[i].x
            val dy = a.pockets[i].y - b.pockets[i].y
            dx * dx + dy * dy < (max(w, h) * 0.06f).let { it * it }
        }
    }

    private fun bestRun(values: IntArray, accept: (Int) -> Boolean): Pair<Int, Int>? {
        // Merge tiny gaps (up to 5 sampled pixels) instead of treating a white
        // guideline/highlight as the end of the table. At 2 px sampling this
        // bridges thin overlays without joining separate distant UI regions.
        val maxGap = 5
        var bestStart = -1
        var bestEnd = -1
        var start = -1
        var lastHit = -1
        for (i in values.indices) {
            if (accept(values[i])) {
                if (start < 0) start = i
                lastHit = i
            } else if (start >= 0 && i - lastHit > maxGap) {
                val end = lastHit
                if (bestStart < 0 || end - start > bestEnd - bestStart) {
                    bestStart = start
                    bestEnd = end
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
