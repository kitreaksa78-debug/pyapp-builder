package com.example.poolaimassist

import android.graphics.Bitmap

/**
 * aim 8pallpool Robot
 *
 * Coordinates the live white aim-line/contact detector with the lightweight motion tracker.
 * A target is locked only when both a live aim line and a local contact-ball candidate exist.
 * When the white line disappears after the shot, the tracker continues following that locked
 * ball from screen pixels and draws its observed trail plus a short cushion projection.
 * No game memory, private API, or input automation is used.
 */
class Aim8BallPoolRobot(
    private val motionTracker: BallMotionTracker = BallMotionTracker()
) {
    @Synchronized
    fun update(
        frame: Bitmap,
        table: DetectedTable?,
        whiteAimLine: DetectedAimLine?,
        contactedBall: Ball?,
        timestampMs: Long
    ): BallMotionState {
        val confirmedContact = if (whiteAimLine != null && contactedBall != null) {
            contactedBall
        } else {
            null
        }
        return motionTracker.update(
            frame = frame,
            table = table,
            seedBall = confirmedContact,
            timestampMs = timestampMs
        )
    }

    @Synchronized
    fun reset() = motionTracker.reset()
}
