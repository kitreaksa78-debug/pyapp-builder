package com.example.poolaimassist

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import javax.imageio.ImageIO

class RealScreenshotDiagnosticTest {

    @Test
    fun `real 1600x720 8 ball pool screenshot verifies white aim line and local contact ball without full-table ball scan`() {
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

        val aimDetector = AimLineDetector()
        val liveAim = aimDetector.detect(buffer, table, smooth = false)
        assertNotNull("Expected Stage 1 white aiming line detected on real in-game screenshot", liveAim)
        // Player is aiming cue ball from right (~1214,341) toward left-down (~664,434) => angle ~170.5 deg
        val angle = liveAim!!.angleDeg
        assertTrue("Expected aim angle around 160..185 deg, got $angle", angle in 160f..185f)

        val contactDetector = LocalContactDetector()
        val contactBall = contactDetector.findContactAlongRay(
            buffer = buffer,
            table = table,
            rayOrigin = liveAim.cueOrigin,
            rayDir = liveAim.direction,
            cueRadius = liveAim.cueRadius,
            suggestedEndPoint = liveAim.lineEndPoint
        )
        assertNotNull("Expected Stage 2 local contact ball detected along white aiming line", contactBall)

        val tc = TrajectoryCalculator()
        val traj = tc.calculateTwoStage(table, pockets, liveAim, contactBall)
        assertTrue("Expected live aim trajectory active", traj.isLiveAimActive)
        assertTrue("Expected local contact flag true", traj.localContactDetected)
        val guide = traj.shotGuides.firstOrNull()
        assertNotNull("Expected primary live shot guide", guide)
        assertTrue("Expected object ball bounce/pocket path", guide!!.objectBallBouncePoints.size >= 2)
    }

    @Test
    fun `user 1600x720 break screenshot aligns 4 corners detects white aim line and local rack contact`() {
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
        val aimDetector = AimLineDetector()
        val liveAim = aimDetector.detect(buffer, table, smooth = false)
        assertNotNull("Expected live break-shot white aiming line detected", liveAim)
        // Break shot aims straight horizontally right (~0 deg / ~360 deg) into rack, ignoring vertical head-string
        val bAngle = liveAim!!.angleDeg
        assertTrue(
            "Expected horizontal right break angle near 0/360 deg, got $bAngle",
            bAngle <= 10f || bAngle >= 350f
        )

        val contactDetector = LocalContactDetector()
        val contactBall = contactDetector.findContactAlongRay(
            buffer = buffer,
            table = table,
            rayOrigin = liveAim.cueOrigin,
            rayDir = liveAim.direction,
            cueRadius = liveAim.cueRadius,
            suggestedEndPoint = liveAim.lineEndPoint
        )
        assertNotNull("Expected Stage 2 local contact ball at rack apex", contactBall)

        val tc = TrajectoryCalculator()
        val power = ShotPowerDetector().detect(buffer, table, liveAim, smooth = false)
        assertFalse("Static break screenshot has unpulled power slider", power.isActivelyPulling)
        val traj = tc.calculateTwoStage(table, pockets, liveAim, contactBall, shotPower = power.normalizedPower)
        assertTrue(traj.isLiveAimActive)
        assertTrue(traj.localContactDetected)
        assertNotNull(traj.objectFinalStopPoint)
        assertTrue("Expected computed shot guides on break shot", traj.shotGuides.isNotEmpty())
    }

    @Test
    fun `user 1600x720 short vertical red ball cut shot screenshot aligns 100 percent`() {
        val candidates = listOf(
            File("public/assets/aistudio/Screenshot_20261203_230635_aff0b7bb.jpg"),
            File("../public/assets/aistudio/Screenshot_20261203_230635_aff0b7bb.jpg")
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

        val pockets = TablePocketMapper.pocketsFromTable(table)
        val aimDetector = AimLineDetector()
        val liveAim = aimDetector.detect(buffer, table, smooth = false)

        val contactDetector = LocalContactDetector()
        val contactBall = if (liveAim != null) {
            contactDetector.findContactAlongRay(
                buffer = buffer,
                table = table,
                rayOrigin = liveAim.cueOrigin,
                rayDir = liveAim.direction,
                cueRadius = liveAim.cueRadius,
                suggestedEndPoint = liveAim.lineEndPoint
            )
        } else {
            null
        }
        val power = ShotPowerDetector().detect(buffer, table, liveAim, smooth = false)
        val tc = TrajectoryCalculator()
        val traj = tc.calculateTwoStage(table, pockets, liveAim, contactBall, shotPower = power.normalizedPower)
        val guide = traj.shotGuides.firstOrNull()

        assertNotNull("Expected live aim line detected", liveAim)
        // Cue ball is around (428, 286), aiming almost straight UP (angle ~ 270 deg) toward Red 3-ball (~422, 193)
        assertEquals("Cue origin should match white cue ball around (428, 286)", 428f, liveAim!!.cueOrigin.x, 18f)
        assertEquals("Cue origin Y should match white cue ball around (428, 286)", 286f, liveAim.cueOrigin.y, 18f)
        assertTrue("Expected upward aim angle ~250..295 deg, got ${liveAim.angleDeg}", liveAim.angleDeg in 250f..295f)
        assertNotNull("Expected local contact on Red 3-ball", contactBall)
        assertEquals("Target Red 3-ball X ~422", 422f, contactBall!!.center.x, 18f)
        assertEquals("Target Red 3-ball Y ~193", 193f, contactBall.center.y, 18f)
        assertNotNull("Expected calculated shot guide", guide)
    }

    @Test
    fun `user 1600x720 bank screenshot aligns white aim line angle and cushion reflection 100 percent`() {
        val candidates = listOf(
            File("public/assets/aistudio/Screenshot_20261203_231820_3e14f01b.jpg"),
            File("../public/assets/aistudio/Screenshot_20261203_231820_3e14f01b.jpg")
        )
        val file = candidates.firstOrNull { it.exists() } ?: return

        val img = ImageIO.read(file)
        val w = img.width
        val h = img.height
        val pixels = IntArray(w * h)
        img.getRGB(0, 0, w, h, pixels, 0, w)
        val buffer = ArrayPixelBuffer(w, h, pixels)

        val td = TableDetector()
        val presetTable = td.buildCalibratedTable(buffer, TableCorners.PHONE_1600x720_PRESET)
        assertTrue(presetTable.isValid)

        val pockets = TablePocketMapper.pocketsFromTable(presetTable)
        val aimDetector = AimLineDetector()
        val liveAim = aimDetector.detect(buffer, presetTable, smooth = false)
        assertNotNull("Expected live aim line detected on Screenshot_20261203_231820", liveAim)

        val contactDetector = LocalContactDetector()
        val contactBall = contactDetector.findContactAlongRay(
            buffer = buffer,
            table = presetTable,
            rayOrigin = liveAim!!.cueOrigin,
            rayDir = liveAim.direction,
            cueRadius = liveAim.cueRadius,
            suggestedEndPoint = liveAim.lineEndPoint
        )

        val power = ShotPowerDetector().detect(buffer, presetTable, liveAim, smooth = false)
        val tc = TrajectoryCalculator()
        val traj = tc.calculateTwoStage(presetTable, pockets, liveAim, contactBall, shotPower = power.normalizedPower)

        // Real cue ball sits around (670, 337); real game white aim line points ~58.1 deg into ghost ball ~(855, 646)
        assertEquals("Cue ball X ~670", 670f, liveAim.cueOrigin.x, 16f)
        assertEquals("Cue ball Y ~337", 337f, liveAim.cueOrigin.y, 16f)
        assertTrue(
            "Expected true game aim angle ~56.5..59.8 deg (ignoring stale 53.6 deg overlay), got ${liveAim.angleDeg}",
            liveAim.angleDeg in 56.5f..59.8f
        )
        assertFalse("Open bank shot has no ball at ghost-ball impact", traj.localContactDetected)
        assertTrue("Expected multi-cushion bank path >= 3 pts", traj.liveAimCushionPath.size >= 3)
        val firstBounce = traj.liveAimCushionPath[1]
        assertTrue(
            "Expected first bottom cushion bounce X near ghost ball ~855 (838..875), got ${firstBounce.x}",
            firstBounce.x in 838f..875f
        )
        assertTrue(
            "Expected first bottom cushion bounce Y near inner cushion center ~646 (638..654), got ${firstBounce.y}",
            firstBounce.y in 638f..654f
        )
    }
}
