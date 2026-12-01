package com.example.poolaimassist

/** Simple 2D point in screen-pixel space (same coordinate space as the capture and the overlay). */
data class Pt(val x: Float, val y: Float) {
    operator fun minus(o: Pt) = Pt(x - o.x, y - o.y)
    operator fun plus(o: Pt) = Pt(x + o.x, y + o.y)
    operator fun times(s: Float) = Pt(x * s, y * s)
    fun length(): Float = kotlin.math.sqrt(x * x + y * y)
    fun normalized(): Pt {
        val l = length()
        return if (l < 0.0001f) Pt(0f, 0f) else Pt(x / l, y / l)
    }
}

/** A detected ball on the table. */
data class Ball(
    val center: Pt,
    val radiusPx: Float,
    val isCueBall: Boolean
)

/** One suggested shot: cue ball -> ghost-ball aim point -> object ball -> pocket. */
data class ShotGuide(
    val objectBall: Ball,
    val pocket: Pt,
    val ghostBallCenter: Pt,
    val cutAngleDeg: Float
)

/** Detected playing-surface bounds in captured-screen pixel coordinates. */
data class TableBounds(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top
    fun contains(p: Pt): Boolean = p.x in left..right && p.y in top..bottom
    fun estimatePockets(): List<Pt> {
        // Approximate pocket centers slightly inside the playing-surface corners.
        // Manual calibration is still recommended for each table skin/device layout.
        // TableBounds describes the inner felt. Pocket mouths sit just beyond that
        // rectangle, centered on each rail opening.
        val dx = width * 0.022f
        val dy = height * 0.030f
        return listOf(
            Pt(left - dx, top - dy), Pt((left + right) / 2f, top - dy), Pt(right + dx, top - dy),
            Pt(right + dx, bottom + dy), Pt((left + right) / 2f, bottom + dy), Pt(left - dx, bottom + dy)
        )
    }
}
