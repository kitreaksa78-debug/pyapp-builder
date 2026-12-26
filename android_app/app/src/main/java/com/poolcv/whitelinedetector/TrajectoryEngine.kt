package com.poolcv.whitelinedetector

import kotlin.math.*

/**
 * Full geometric trajectory raycaster with zero power-bar stopping truncation.
 * Outputs:
 *   - White cue line & ghost ball circle & contact point
 *   - White dashed cue deflection tangent line
 *   - Yellow Ball 1 full path (with rail reflections)
 *   - Red Ball 2 combo path (when Ball 1 collides with Ball 2)
 */
object TrajectoryEngine {

    fun traceRayWithBounces(
        start: Pt,
        dir: Pt,
        table: TableBounds,
        radius: Float,
        maxBounces: Int
    ): List<Pt> {
        val minX = table.left + radius
        val maxX = table.right - radius
        val minY = table.top + radius
        val maxY = table.bottom - radius

        val len = hypot(dir.x.toDouble(), dir.y.toDouble()).toFloat()
        if (len < 1e-6f) return listOf(start)

        var x = start.x
        var y = start.y
        var dx = dir.x / len
        var dy = dir.y / len

        val out = ArrayList<Pt>(maxBounces + 2)
        out.add(Pt(x, y))

        for (b in 0..maxBounces) {
            val tx = when {
                dx > 1e-6f -> (maxX - x) / dx
                dx < -1e-6f -> (minX - x) / dx
                else -> Float.POSITIVE_INFINITY
            }
            val ty = when {
                dy > 1e-6f -> (maxY - y) / dy
                dy < -1e-6f -> (minY - y) / dy
                else -> Float.POSITIVE_INFINITY
            }
            val t = min(tx, ty)
            if (!t.isFinite() || t <= 0f) break
            x += dx * t
            y += dy * t
            out.add(Pt(x, y))
            if (tx < ty) dx = -dx else dy = -dy
        }
        return out
    }

    fun rayCircleHit(origin: Pt, dir: Pt, center: Pt, hitRadius: Float): Float? {
        val ocX = origin.x - center.x
        val ocY = origin.y - center.y
        val b = ocX * dir.x + ocY * dir.y
        val c = ocX * ocX + ocY * ocY - hitRadius * hitRadius
        val disc = b * b - c
        if (disc < 0f) return null
        val t = -b - sqrt(disc)
        return if (t > 0.5f) t else null
    }
}
