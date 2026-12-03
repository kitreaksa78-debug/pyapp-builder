package com.example.poolaimassist

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BallDetectionTest {

    private val tableDetector = TableDetector()
    private val ballDetector = BallDetector()

    @Test
    fun `C1 detects cue solid stripe and eight ball accurately`() {
        val bounds = RectBounds(68f, 46f, 412f, 224f)
        val r = 8f
        val specs = listOf(
            // Cue ball
            SamplePoolScenes.JvmBallSpec(Pt(130f, 140f), r, ColorMath.argb(246, 248, 250)),
            // Solid red 3-ball
            SamplePoolScenes.JvmBallSpec(Pt(230f, 110f), r, ColorMath.argb(215, 36, 40), hasNumberDisc = true),
            // Striped yellow 9-ball
            SamplePoolScenes.JvmBallSpec(Pt(290f, 90f), r, ColorMath.argb(235, 188, 22), isStripe = true, hasNumberDisc = true),
            // Black 8-ball
            SamplePoolScenes.JvmBallSpec(Pt(340f, 165f), r, ColorMath.argb(20, 22, 26), hasNumberDisc = true)
        )
        val buffer = SamplePoolScenes.buildJvmPoolScene(
            tableBounds = bounds,
            drawAimingLine = false,
            balls = specs
        )
        val table = tableDetector.detect(buffer, smooth = false)
        assertTrue(table.isValid)

        val balls = ballDetector.detect(buffer, table)
        assertEquals(4, balls.size)
        assertTrue(balls.any { it.type == BallType.CUE })
        assertTrue(balls.any { it.type == BallType.SOLID })
        assertTrue(balls.any { it.type == BallType.STRIPE })
        assertTrue(balls.any { it.type == BallType.EIGHT })
        assertTrue(balls.all { table.bounds.contains(it.center) })
    }

    @Test
    fun `C2 touching balls are split into separate ball candidates`() {
        val bounds = RectBounds(68f, 46f, 412f, 224f)
        val r = 8.5f
        val specs = listOf(
            SamplePoolScenes.JvmBallSpec(Pt(250f, 135f), r, ColorMath.argb(225, 42, 42)),
            SamplePoolScenes.JvmBallSpec(Pt(267f, 136f), r, ColorMath.argb(24, 96, 215))
        )
        val buffer = SamplePoolScenes.buildJvmPoolScene(
            tableBounds = bounds,
            drawAimingLine = false,
            balls = specs
        )
        val table = tableDetector.detect(buffer, smooth = false)
        assertTrue(table.isValid)

        val balls = ballDetector.detect(buffer, table)
        assertTrue("Expected at least 2 split balls, found ${balls.size}", balls.size >= 2)
    }

    @Test
    fun `C3 cue stick crossing table does not produce false ball detections`() {
        val bounds = RectBounds(68f, 46f, 412f, 224f)
        val cueOnly = listOf(
            SamplePoolScenes.JvmBallSpec(Pt(240f, 120f), 8f, ColorMath.argb(246, 248, 250))
        )
        val buffer = SamplePoolScenes.buildJvmPoolScene(
            tableBounds = bounds,
            drawAimingLine = true,
            drawCueStick = true,
            balls = cueOnly
        )
        val table = tableDetector.detect(buffer, smooth = false)
        assertTrue(table.isValid)

        val balls = ballDetector.detect(buffer, table)
        assertEquals("Only the single cue ball should be detected", 1, balls.size)
        assertEquals(BallType.CUE, balls.first().type)
    }
}
