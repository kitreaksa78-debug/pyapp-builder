package com.poolcv.whitelinedetector

import android.graphics.Bitmap
import android.graphics.Color
import kotlin.math.*

/**
 * Fast table felt bounds detector calibrated to match pool_cv_tester.html.
 * Rejects dark navy backgrounds behind blue tables using HSV value >= 82.
 */
object TableBoundsDetector {

    fun detectTableBounds(bitmap: Bitmap, hueTolDeg: Float = 22f): TableBounds {
        val w = bitmap.width
        val h = bitmap.height
        val scale = min(1f, 480f / max(w, h))
        val sw = max(1, (w * scale).roundToInt())
        val sh = max(1, (h * scale).roundToInt())
        val small = Bitmap.createScaledBitmap(bitmap, sw, sh, true)

        val pixels = IntArray(sw * sh)
        small.getPixels(pixels, 0, sw, 0, 0, sw, sh)
        if (small !== bitmap) small.recycle()

        val hsv = FloatArray(3)
        val hueBins = IntArray(36)
        val hy0 = (sh * 0.24f).toInt()
        val hy1 = (sh * 0.84f).toInt()
        val hx0 = (sw * 0.18f).toInt()
        val hx1 = (sw * 0.82f).toInt()

        for (y in hy0 until hy1 step 2) {
            for (x in hx0 until hx1 step 2) {
                Color.colorToHSV(pixels[y * sw + x], hsv)
                val sat = hsv[1] * 100f
                val v = hsv[2] * 255f
                if (sat >= 25f && v in 85f..240f) {
                    val bin = min(35, (hsv[0] / 10f).toInt())
                    hueBins[bin]++
                }
            }
        }

        var bestBin = 19
        var bestCount = 0
        for (i in 0 until 36) {
            if (hueBins[i] > bestCount) {
                bestCount = hueBins[i]
                bestBin = i
            }
        }
        val feltHue = bestBin * 10f + 5f

        val rowCounts = IntArray(sh)
        val colCounts = IntArray(sw)
        val tol = min(hueTolDeg, 22f)

        for (y in 0 until sh) {
            val rowOff = y * sw
            for (x in 0 until sw) {
                Color.colorToHSV(pixels[rowOff + x], hsv)
                val sat = hsv[1] * 100f
                val v = hsv[2] * 255f
                if (sat >= 24f && v >= 82f && hueDiff(hsv[0], feltHue) <= tol) {
                    rowCounts[y]++
                    colCounts[x]++
                }
            }
        }

        val minRow = max(8, (sw * 0.25f).toInt())
        val minCol = max(8, (sh * 0.22f).toInt())

        var top = 0
        var bottom = sh - 1
        var left = 0
        var right = sw - 1
        while (top < sh - 1 && rowCounts[top] < minRow) top++
        while (bottom > top && rowCounts[bottom] < minRow) bottom--
        while (left < sw - 1 && colCounts[left] < minCol) left++
        while (right > left && colCounts[right] < minCol) right--

        if (right - left < sw * 0.25f || bottom - top < sh * 0.25f) {
            left = (sw * 0.14f).roundToInt()
            right = (sw * 0.86f).roundToInt()
            top = (sh * 0.18f).roundToInt()
            bottom = (sh * 0.88f).roundToInt()
        }

        return TableBounds(
            left = (left / scale).roundToInt(),
            top = (top / scale).roundToInt(),
            right = (right / scale).roundToInt(),
            bottom = (bottom / scale).roundToInt()
        )
    }

    private fun hueDiff(a: Float, b: Float): Float {
        val d = abs(a - b) % 360f
        return if (d > 180f) 360f - d else d
    }
}
