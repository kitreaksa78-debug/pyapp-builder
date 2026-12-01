package com.example.poolaimassist

import android.graphics.Bitmap
import android.graphics.Color
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Estimates the felt/table rectangle from saturated green/blue pixels in a game frame.
 * This is heuristic: unusual table skins, effects, or overlays may require manual calibration.
 */
class TableDetector {
    fun detect(bitmap: Bitmap): TableBounds? {
        val step = max(3, min(bitmap.width, bitmap.height) / 300)
        val leftLimit = (bitmap.width * 0.04f).toInt()
        val rightLimit = (bitmap.width * 0.96f).toInt()
        val topLimit = (bitmap.height * 0.08f).toInt()
        val bottomLimit = (bitmap.height * 0.92f).toInt()
        val bins = IntArray(24)
        val hsv = FloatArray(3)
        for (y in topLimit until bottomLimit step step) {
            for (x in leftLimit until rightLimit step step) {
                Color.colorToHSV(bitmap.getPixel(x, y), hsv)
                if (hsv[1] >= 0.22f && hsv[2] in 0.12f..0.92f && hsv[0] in 65f..220f) {
                    val bin = (hsv[0] / 15f).toInt().coerceIn(0, 23)
                    bins[bin]++
                }
            }
        }
        val bestBin = bins.indices.maxByOrNull { bins[it] } ?: return null
        if (bins[bestBin] < 20) return null
        val targetHue = bestBin * 15f + 7.5f
        var minX = bitmap.width; var minY = bitmap.height; var maxX = 0; var maxY = 0
        var count = 0
        for (y in topLimit until bottomLimit step step) {
            for (x in leftLimit until rightLimit step step) {
                Color.colorToHSV(bitmap.getPixel(x, y), hsv)
                val hueDelta = min(abs(hsv[0] - targetHue), 360f - abs(hsv[0] - targetHue))
                if (hsv[1] >= 0.20f && hsv[2] in 0.10f..0.95f && hueDelta <= 24f) {
                    minX = min(minX, x); maxX = max(maxX, x)
                    minY = min(minY, y); maxY = max(maxY, y)
                    count++
                }
            }
        }
        val width = maxX - minX
        val height = maxY - minY
        if (count < 80 || width < bitmap.width * 0.30f || height < bitmap.height * 0.12f) return null
        val aspect = width.toFloat() / height.toFloat()
        if (aspect !in 1.15f..3.2f) return null
        // A small inset removes much of the decorative rail from the playing surface.
        val insetX = width * 0.025f
        val insetY = height * 0.035f
        return TableBounds(minX + insetX, minY + insetY, maxX - insetX, maxY - insetY)
    }
}
