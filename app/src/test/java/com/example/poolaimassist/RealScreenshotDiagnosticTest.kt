package com.example.poolaimassist

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import javax.imageio.ImageIO

class RealScreenshotDiagnosticTest {

    @Test
    fun `real 1600x720 8 ball pool screenshot verifies calibrated table cue 8-ball and trajectories`() {
        val candidates = listOf(
            File("public/assets/aistudio/Screenshot_20261202_133746_2aebb6c3.jpg"),
            File("../public/assets/aistudio/Screenshot_20261202_133746_2aebb6c3.jpg")
        )
        val file = candidates.firstOrNull { it.exists() } ?: return

        val img = ImageIO.read(file)
        val w = img.width
        val h = img.height
        val pixels = IntArray(w * h)
        img.getRGB(0, 0, w, h, pixels, 0, w)
        val buffer = ArrayPixelBuffer(w, h, pixels)

        val td = TableDetector()
        val table = td.buildCalibratedTable(buffer, TableCorners.PHONE_1600x720_PRESET)
        assertTrue("Expected valid calibrated table on 1600x720 screenshot", table.isValid)
        assertEquals(321.5f, table.bounds.left, 1f)
        assertEquals(1323.0f, table.bounds.right, 1f)

        val pockets = TablePocketMapper.pocketsFromTable(table)
        assertEquals(6, pockets.pockets.size)

        val bd = BallDetector()
        val balls = bd.detect(buffer, table)
        assertTrue("Expected at least 12 real balls, got ${balls.size}", balls.size >= 12)
        assertTrue("Expected CUE ball", balls.any { it.type == BallType.CUE })
        assertTrue("Expected BLACK 8-ball", balls.any { it.type == BallType.EIGHT })

        val tc = TrajectoryCalculator()
        val aimDetector = AimLineDetector()
        val liveAim = aimDetector.detect(buffer, table, balls, smooth = false)
        assertNotNull("Expected live white aiming line detected on real in-game screenshot", liveAim)
        // Player is aiming cue ball from right (~1214,341) toward left-down (~664,434) => angle ~170.5 deg
        val angle = liveAim!!.angleDeg
        assertTrue("Expected aim angle around 160..185 deg, got $angle", angle in 160f..185f)

        val traj = tc.calculate(table, pockets, balls, liveAim = liveAim)
        assertTrue("Expected live aim trajectory active", traj.isLiveAimActive)
        assertNotNull("Expected primary live shot guide", traj.shotGuides.firstOrNull())
        assertTrue("Expected object ball bounce/pocket path", traj.shotGuides.first().objectBallBouncePoints.size >= 2)
    }

    @Test
    fun `user 1600x720 break screenshot aligns 4 corners detects cue ball and computes trajectories`() {
        val candidates = listOf(
            File("public/assets/aistudio/Screenshot_20261203_074942_9bfbe341.jpg"),
            File("../public/assets/aistudio/Screenshot_20261203_074942_9bfbe341.jpg")
        )
        val file = candidates.firstOrNull { it.exists() } ?: return

        val img = ImageIO.read(file)
        val w = img.width
        val h = img.height
        val pixels = IntArray(w * h)
        img.getRGB(0, 0, w, h, pixels, 0, w)
        val buffer = ArrayPixelBuffer(w, h, pixels)

        val td = TableDetector()
        val table = td.buildCalibratedTable(buffer, TableCorners.PHONE_1600x720_PRESET)
        assertTrue(table.isValid)
        assertEquals(1001.5f, table.bounds.width, 1.5f)

        val pockets = TablePocketMapper.pocketsFromTable(table)
        val bd = BallDetector()
        val balls = bd.detect(buffer, table)
        assertTrue("Expected CUE ball on break shot", balls.any { it.type == BallType.CUE })
        assertTrue("Expected at least 10 balls with calibrated 1600x720 bounds, got ${balls.size}", balls.size >= 10)

        val aimDetector = AimLineDetector()
        val liveAim = aimDetector.detect(buffer, table, balls, smooth = false)
        assertNotNull("Expected live break-shot white aiming line detected", liveAim)
        // Break shot aims straight horizontally right (~0 deg / ~360 deg) into rack, ignoring vertical head-string
        val bAngle = liveAim!!.angleDeg
        assertTrue(
            "Expected horizontal right break angle near 0/360 deg, got $bAngle",
            bAngle <= 10f || bAngle >= 350f
        )

        val tc = TrajectoryCalculator()
        val traj = tc.calculate(table, pockets, balls, liveAim = liveAim)
        assertTrue(traj.isLiveAimActive)
        assertTrue("Expected computed shot guides on break shot", traj.shotGuides.isNotEmpty())
    }
}
