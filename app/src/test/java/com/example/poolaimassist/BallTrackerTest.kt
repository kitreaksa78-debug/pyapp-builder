package com.example.poolaimassist

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class BallTrackerTest {
    private fun ball(x: Float, y: Float, type: BallType = BallType.CUE) = Ball(
        id = 0,
        center = Pt(x, y),
        radius = 10f,
        type = type,
        displayColorArgb = 0xFFFFFFFF.toInt(),
        colorName = "white",
        detectionConfidence = 0.95f
    )

    @Test
    fun `keeps stable id when detector ordering changes`() {
        val tracker = BallTracker()
        val first = tracker.update(listOf(ball(100f, 100f), ball(300f, 100f, BallType.SOLID)))
        val cueId = first.first { it.type == BallType.CUE }.id
        val objectId = first.first { it.type == BallType.SOLID }.id

        val second = tracker.update(listOf(ball(301f, 101f, BallType.SOLID), ball(101f, 100f)))
        assertEquals(cueId, second.first { it.type == BallType.CUE }.id)
        assertEquals(objectId, second.first { it.type == BallType.SOLID }.id)
    }

    @Test
    fun `creates a new id for a ball outside association gate`() {
        val tracker = BallTracker()
        val first = tracker.update(listOf(ball(100f, 100f))).single()
        val second = tracker.update(listOf(ball(500f, 100f))).single()
        assertNotEquals(first.id, second.id)
    }
}
