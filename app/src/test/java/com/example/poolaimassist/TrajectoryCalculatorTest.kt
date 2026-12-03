package com.example.poolaimassist

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class TrajectoryCalculatorTest {

    private val calculator = TrajectoryCalculator()

    private fun testTable(): DetectedTable = DetectedTable(
        bounds = RectBounds(100f, 100f, 900f, 500f),
        feltColorArgb = ColorMath.argb(14, 138, 138),
        feltHue = 180f,
        feltSaturation = 0.85f,
        feltValue = 0.54f,
        confidence = 0.95f,
        isValid = true,
        aspectRatio = 2.0f
    )

    private fun testPockets(): PocketDetectionResult {
        val list = listOf(
            PocketCandidate(PocketId.TOP_LEFT, 1, Pt(100f, 100f), 20f, 0.95f, true),
            PocketCandidate(PocketId.TOP_MIDDLE, 2, Pt(500f, 100f), 20f, 0.95f, true),
            PocketCandidate(PocketId.TOP_RIGHT, 3, Pt(900f, 100f), 20f, 0.95f, true),
            PocketCandidate(PocketId.BOTTOM_RIGHT, 4, Pt(900f, 500f), 20f, 0.95f, true),
            PocketCandidate(PocketId.BOTTOM_MIDDLE, 5, Pt(500f, 500f), 20f, 0.95f, true),
            PocketCandidate(PocketId.BOTTOM_LEFT, 6, Pt(100f, 500f), 20f, 0.95f, true)
        )
        return PocketDetectionResult(
            status = DetectionStatus.VERIFIED,
            pockets = list,
            verifiedCount = 6,
            statusMessage = "SIX POCKETS VERIFIED"
        )
    }

    @Test
    fun `E1 straight shot computes exact ghost ball and zero degree cut angle`() {
        val r = 15f
        val cue = Ball(1, Pt(200f, 300f), r, BallType.CUE, 0, "White")
        val target = Ball(2, Pt(500f, 180f), r, BallType.SOLID, 0xFFFF0000.toInt(), "Red")
        // Place target collinear with Top-Right pocket (900, 100) and cue ball
        // Actually collinear with (500, 100) Top-Middle:
        val straightTarget = Ball(2, Pt(500f, 250f), r, BallType.SOLID, 0xFFFF0000.toInt(), "Red")
        val straightCue = Ball(1, Pt(500f, 400f), r, BallType.CUE, 0, "White")

        val output = calculator.calculate(testTable(), testPockets(), listOf(straightCue, straightTarget))
        val topMiddleShot = output.shotGuides.firstOrNull { it.pocket.id == PocketId.TOP_MIDDLE }
        assertNotNull(topMiddleShot)
        assertFalse(topMiddleShot!!.isBlocked)
        assertTrue("Expected ~0 deg cut angle, got ${topMiddleShot.cutAngleDegrees}", topMiddleShot.cutAngleDegrees < 1.5f)
        // Ghost ball should sit 2*r = 30px below target center (at y = 280)
        assertEquals(500f, topMiddleShot.ghostBallCenter.x, 0.5f)
        assertEquals(280f, topMiddleShot.ghostBallCenter.y, 0.5f)
        // First contact at surface y = 265
        assertEquals(265f, topMiddleShot.firstContactPoint.y, 0.5f)
    }

    @Test
    fun `E2 rejects physically impossible backward cut angles`() {
        val r = 15f
        // Cue is on the pocket side of the object ball relative to Top-Left pocket
        val cue = Ball(1, Pt(180f, 180f), r, BallType.CUE, 0, "White")
        val target = Ball(2, Pt(300f, 300f), r, BallType.SOLID, 0xFFFF0000.toInt(), "Red")

        val output = calculator.calculate(testTable(), testPockets(), listOf(cue, target))
        assertTrue(output.shotGuides.none { it.pocket.id == PocketId.TOP_LEFT })
    }

    @Test
    fun `E3 detects blocked shot path when another ball sits between cue and target`() {
        val r = 15f
        val cue = Ball(1, Pt(500f, 420f), r, BallType.CUE, 0, "White")
        val blocker = Ball(2, Pt(500f, 330f), r, BallType.STRIPE, 0xFF0000FF.toInt(), "Blue")
        val target = Ball(3, Pt(500f, 230f), r, BallType.SOLID, 0xFFFF0000.toInt(), "Red")

        val output = calculator.calculate(testTable(), testPockets(), listOf(cue, blocker, target))
        val blockedGuide = output.shotGuides.firstOrNull {
            it.targetBall.id == 3 && it.pocket.id == PocketId.TOP_MIDDLE
        }
        assertNotNull(blockedGuide)
        assertTrue(blockedGuide!!.isBlocked)
        assertEquals(2, blockedGuide.blockingBall?.id)
    }

    @Test
    fun `E4 cushion reflection reflects velocity across rail normal`() {
        val bounds = RectBounds(100f, 100f, 900f, 500f)
        val bounces = calculator.predictCushionPath(
            start = Pt(500f, 300f),
            initialDir = Pt(1f, -1f).normalized(),
            bounds = bounds,
            maxBounces = 2
        )
        assertTrue("Should produce start + 2 bounces", bounces.size == 3)
        // First hit should be top rail y = 100 at x = 700
        assertEquals(700f, bounces[1].x, 1.5f)
        assertEquals(100f, bounces[1].y, 1.5f)
        // Reflected ray goes (+1, +1), hitting right rail x = 900 at y = 300
        assertEquals(900f, bounces[2].x, 2.5f)
        assertEquals(300f, bounces[2].y, 2.5f)
    }

    @Test
    fun `E5 refuses to output paths when pockets are unverified`() {
        val unverified = testPockets().copy(status = DetectionStatus.SCANNING, verifiedCount = 3)
        val cue = Ball(1, Pt(300f, 300f), 15f, BallType.CUE, 0, "White")
        val target = Ball(2, Pt(500f, 250f), 15f, BallType.SOLID, 0xFFFF0000.toInt(), "Red")

        val output = calculator.calculate(testTable(), unverified, listOf(cue, target))
        assertTrue(output.shotGuides.isEmpty())
        assertNotNull(output.uncertaintyWarning)
    }

    @Test
    fun `E6 does not invent multi-cushion path when no local target lies on direct ray`() {
        val r = 15f
        val cue = Ball(1, Pt(300f, 300f), r, BallType.CUE, 0, "White")
        // This ball is beyond the top rail, so it cannot be hit by the direct live ray.
        val target = Ball(2, Pt(700f, 70f), r, BallType.UNKNOWN, 0xFFFF0000.toInt(), "Local")
        val aimDir = Pt(1f, -0.75f).normalized()
        val liveAim = DetectedAimLine(
            cueBall = cue,
            direction = aimDir,
            angleDeg = 323.1f,
            lineEndPoint = Pt(530f, 127f),
            forwardScore = 0.85f,
            stickScore = 0f,
            confidence = 0.82f
        )

        val output = calculator.calculate(testTable(), testPockets(), listOf(cue, target), liveAim = liveAim)
        assertTrue(output.isLiveAimActive)
        assertTrue("No contact should mean no invented object-ball guide", output.shotGuides.isEmpty())
        assertEquals("Only cue origin and first rail intercept should be drawn", 2, output.liveAimCushionPath.size)
    }

    @Test
    fun `E7 live direct shot calculates first contact and object path`() {
        val r = 15f
        val cue = Ball(1, Pt(250f, 300f), r, BallType.CUE, 0, "White")
        val target = Ball(2, Pt(550f, 300f), r, BallType.UNKNOWN, 0xFFFF0000.toInt(), "Local")
        val liveAim = DetectedAimLine(
            cueBall = cue,
            direction = Pt(1f, 0f),
            angleDeg = 0f,
            lineEndPoint = Pt(850f, 300f),
            forwardScore = 0.9f,
            stickScore = 0f,
            confidence = 0.9f
        )

        val output = calculator.calculate(testTable(), testPockets(), listOf(cue, target), liveAim = liveAim)
        val guide = output.shotGuides.firstOrNull()
        assertNotNull("Direct live ray should detect the local target", guide)
        assertTrue(guide!!.isLiveAim)
        assertEquals(520f, guide.ghostBallCenter.x, 1f)
        assertEquals(300f, guide.ghostBallCenter.y, 1f)
        assertEquals(535f, guide.firstContactPoint.x, 1f)
        assertTrue("Object-ball path should start at target centre", guide.objectBallBouncePoints.first().distanceTo(target.center) < 1f)
    }
    @Test
    fun `E8 live cut shot uses line of centres for object ball direction`() {
        val r = 15f
        val cue = Ball(1, Pt(250f, 300f), r, BallType.CUE, 0, "White")
        val target = Ball(2, Pt(550f, 320f), r, BallType.UNKNOWN, 0xFFFF0000.toInt(), "Local")
        val liveAim = DetectedAimLine(
            cueBall = cue,
            direction = Pt(1f, 0f),
            angleDeg = 0f,
            lineEndPoint = Pt(850f, 300f),
            forwardScore = 0.9f,
            stickScore = 0f,
            confidence = 0.9f
        )

        val output = calculator.calculate(testTable(), testPockets(), listOf(cue, target), liveAim = liveAim)
        val guide = output.shotGuides.firstOrNull()
        assertNotNull("Swept-circle collision should detect an off-axis cut target", guide)
        assertTrue(guide!!.objectBallDirection.y > 0.5f)
        assertTrue(guide.cutAngleDegrees in 30f..55f)
        assertTrue(guide.firstContactPoint.distanceTo(target.center) < r + 1f)
    }

    @Test
    fun `E9 neutral full hit predicts cue ball stops at contact`() {
        val postImpact = calculator.computePostImpactCueDirection(
            cueDir = Pt(1f, 0f),
            objDir = Pt(1f, 0f)
        )
        assertTrue(postImpact.length() < 0.001f)
    }

}
