package com.example.poolaimassist

import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import javax.imageio.ImageIO

/**
 * Real 8 Ball Pool screenshot (1600x720, no overlay drawn): cut shot where the game's white aim line ends in its
 * hollow ghost-ball ring at about (656.5, 582.5) and the object ball (purple stripe) sits at about (629, 590).
 * Reference values were measured from the pixels of the screenshot.
 */
class RealGhostRingScreenshotTest {

    private val ringCenter = Pt(656.5f, 582.5f)
    private val objectBallCenter = Pt(628.9f, 590.1f)

    private fun loadBuffer(): ArrayPixelBuffer {
        val stream = checkNotNull(javaClass.classLoader?.getResourceAsStream("real_ring_cut_shot_1600x720.jpg")) {
            "missing test resource"
        }
        val img = stream.use { ImageIO.read(it) }
        val w = img.width
        val h = img.height
        val pixels = IntArray(w * h) { i -> img.getRGB(i % w, i / w) or (0xFF shl 24) }
        return ArrayPixelBuffer(w, h, pixels)
    }

    @Test
    fun `R1 real screenshot - ghost ring is not an object ball and contact is the real ball`() {
        val buffer = loadBuffer()
        val table = TableDetector().buildCalibratedTable(buffer, TableCorners.PHONE_1600x720_PRESET)
        assertTrue(table.isValid)

        val aim = AimLineDetector().detect(buffer, table, smooth = false)
        assertNotNull("white aim line must be detected", aim)
        aim!!
        assertTrue("aim angle ~118 deg, got ${aim.angleDeg}", aim.angleDeg in 112f..124f)

        val ball = LocalContactDetector().findContactAlongRay(
            buffer = buffer,
            table = table,
            rayOrigin = aim.cueOrigin,
            rayDir = aim.direction,
            cueRadius = aim.cueRadius,
            suggestedEndPoint = aim.lineEndPoint,
            maxSearchBounces = 2,
            lineEndpointOnly = false
        )
        assertNotNull("real object ball behind the ring must be found", ball)
        ball!!
        assertTrue(
            "contact must not be the game ring, centre=${ball.center}",
            ball.center.distanceTo(ringCenter) >= aim.cueRadius * 1.6f
        )
        assertTrue(
            "contact must be the purple ball (<=10px), centre=${ball.center}",
            ball.center.distanceTo(objectBallCenter) <= 10f
        )

        val pockets = TablePocketMapper.pocketsFromTable(table)
        val out = TrajectoryCalculator().calculateTwoStage(
            table = table,
            pocketsResult = pockets,
            liveAim = aim,
            localContactBall = ball
        )
        val guide = out.shotGuides.firstOrNull()
        assertNotNull("trajectory must contain the contact guide", guide)
        assertTrue(
            "app ghost ball must sit on the game's ring (<=6px), ghost=${guide!!.ghostBallCenter}",
            guide.ghostBallCenter.distanceTo(ringCenter) <= 6f
        )
    }
}
