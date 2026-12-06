package com.rebase.poollive

import android.content.Context
import android.graphics.PointF

/**
 * Maps game units to screen pixels. The user taps two opposite corners of the rectangle that the
 * configured ball-centre limits correspond to on screen; swap/flip flags fix the axis orientation.
 */
class Calibration(context: Context) {
    private val prefs = context.getSharedPreferences("calibration", Context.MODE_PRIVATE)

    var left = 0f
    var top = 0f
    var right = 0f
    var bottom = 0f
    var swapAxes = false
    var flipX = false
    var flipY = false

    init { reload() }

    val isSet: Boolean get() = right - left > 50f && bottom - top > 50f

    fun reload() {
        left = prefs.getFloat("left", 0f)
        top = prefs.getFloat("top", 0f)
        right = prefs.getFloat("right", 0f)
        bottom = prefs.getFloat("bottom", 0f)
        swapAxes = prefs.getBoolean("swap", false)
        flipX = prefs.getBoolean("flipX", false)
        flipY = prefs.getBoolean("flipY", false)
    }

    fun setRect(l: Float, t: Float, r: Float, b: Float) {
        left = l; top = t; right = r; bottom = b
    }

    fun save() {
        prefs.edit()
            .putFloat("left", left).putFloat("top", top)
            .putFloat("right", right).putFloat("bottom", bottom)
            .putBoolean("swap", swapAxes).putBoolean("flipX", flipX).putBoolean("flipY", flipY)
            .apply()
    }

    fun toScreen(t: LiveConfigLoader.Table, gx: Double, gy: Double): PointF {
        var u = (gx - t.minX) / (t.maxX - t.minX)
        var v = (gy - t.minY) / (t.maxY - t.minY)
        if (swapAxes) { val tmp = u; u = v; v = tmp }
        if (flipX) u = 1.0 - u
        if (flipY) v = 1.0 - v
        return PointF(left + (u * (right - left)).toFloat(), top + (v * (bottom - top)).toFloat())
    }

    fun radiusPx(t: LiveConfigLoader.Table): Float {
        val gameRangeAlongScreenX = if (swapAxes) t.maxY - t.minY else t.maxX - t.minX
        return (t.ballRadius / gameRangeAlongScreenX * (right - left)).toFloat()
    }
}
