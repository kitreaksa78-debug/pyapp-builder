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
    fun `E6 live aim tracks cue kick bank off top cushion into target ball`() {
        val r = 15f
        val cue = Ball(1, Pt(300f, 300f), r, BallType.CUE, 0, "White")
        // Aim up-right with slope -0.75 so bounce hits top rail at x ~ 548.7 (clear of Top-Middle pocket at x=500)
        val aimDir = Pt(1f, -0.75f).normalized()
        // Reflected ray passes straight through (700, 227)
        val target = Ball(2, Pt(700f, 227f), r, BallType.SOLID, 0xFFFF0000.toInt(), "Red")
        val liveAim = DetectedAimLine(
            cueOrigin = cue.center,
            cueRadius = r,
            direction = aimDir,
            angleDeg = 323.1f,
            lineEndPoint = Pt(530f, 127f),
            lineLengthPx = 280f,
            forwardScore = 0.85f,
            stickScore = 0.70f,
            confidence = 0.82f
        )

        val output = calculator.calculateTwoStage(
            table = testTable(),
            pocketsResult = testPockets(),
            liveAim = liveAim,
            localContactBall = target
        )
        assertTrue(output.isLiveAimActive)
        assertTrue(output.localContactDetected)
        // Cue path should have: start -> top cushion bounce -> ghostBallCenter (3 points)
        assertTrue(
            "Expected multi-segment kick path (>= 3 pts), got ${output.liveAimCushionPath.size}",
            output.liveAimCushionPath.size >= 3
        )
        val guide = output.shotGuides.firstOrNull()
        assertNotNull("Expected kick shot to impact target ball after top cushion bounce", guide)
        assertTrue(guide!!.isLiveAim)
        assertTrue("Expected object ball path after kick collision", guide.objectBallBouncePoints.size >= 2)
    }

    @Test
    fun `E7 white aim line mode extends up to 4 cushion banks when no local contact ball exists`() {
        val r = 15f
        val liveAim = DetectedAimLine(
            cueOrigin = Pt(310f, 240f),
            cueRadius = r,
            direction = Pt(0.28f, -0.96f).normalized(),
            angleDeg = 286.3f,
            lineEndPoint = Pt(345f, 120f),
            lineLengthPx = 125f,
            forwardScore = 0.88f,
            stickScore = 0.75f,
            confidence = 0.86f
        )

        val output = calculator.calculateTwoStage(
            table = testTable(),
            pocketsResult = testPockets(),
            liveAim = liveAim,
            localContactBall = null,
            enableWhiteAimLine = true,
            enableLocalContact = false
        )
        assertTrue(output.isLiveAimActive)
        assertFalse(output.localContactDetected)
        assertTrue(output.shotGuides.isEmpty())
        // Should trace start + multiple bank segments across cushions
        assertTrue(
            "Expected multi-cushion bank path (>= 3 pts), got ${output.liveAimCushionPath.size}",
            output.liveAimCushionPath.size >= 3
        )
    }

    @Test
    fun `E8 shot power scales post-impact stopping points and determines pocket reachability`() {
        val r = 15f
        val cueCenter = Pt(220f, 380f)
        // Cut angle ~26 deg upward-right so both object ball & cue deflection move meaningfully
        val targetCenter = Pt(360f, 360f)
        val dir = Pt(1f, -0.05f).normalized()
        val liveAim = DetectedAimLine(
            cueOrigin = cueCenter,
            cueRadius = r,
            direction = dir,
            angleDeg = 357.1f,
            lineEndPoint = Pt(340f, 370f),
            lineLengthPx = 122f,
            forwardScore = 0.9f,
            stickScore = 0.8f,
            confidence = 0.9f
        )
        val target = Ball(2, targetCenter, r, BallType.SOLID, 0xFFFFD600.toInt(), "Yellow")

        val weakOut = calculator.calculateTwoStage(testTable(), testPockets(), liveAim, target, shotPower = 0.22f)
        val midOut = calculator.calculateTwoStage(testTable(), testPockets(), liveAim, target, shotPower = 0.55f)
        val fullOut = calculator.calculateTwoStage(testTable(), testPockets(), liveAim, target, shotPower = 1.00f)

        val weakGuide = weakOut.shotGuides.first()
        val midGuide = midOut.shotGuides.first()
        val fullGuide = fullOut.shotGuides.first()

        fun totalPathLength(pts: List<Pt>): Float {
            var sum = 0f
            for (i in 0 until pts.lastIndex) sum += pts[i].distanceTo(pts[i + 1])
            return sum
        }

        val weakObjLen = totalPathLength(weakGuide.objectBallBouncePoints)
        val midObjLen = totalPathLength(midGuide.objectBallBouncePoints)
        val fullObjLen = totalPathLength(fullGuide.objectBallBouncePoints)

        assertTrue("Expected weak < mid object distance ($weakObjLen vs $midObjLen)", weakObjLen < midObjLen)
        assertTrue("Expected mid <= full object distance ($midObjLen vs $fullObjLen)", midObjLen <= fullObjLen)
        assertNotNull("Expected weak stop point", weakOut.objectFinalStopPoint)
        assertNotNull("Expected cue deflection stop point", fullOut.cueFinalStopPoint)

        // Straight shot toward distant Top-Right pocket (900, 100) from (260, 420) -> distance ~ 715px
        val farAimDir = (Pt(900f, 100f) - Pt(220f, 440f)).normalized()
        val farCue = Pt(220f, 440f)
        val farTarget = Ball(3, farCue + farAimDir * 90f, r, BallType.SOLID, 0xFFFF0000.toInt(), "Red")
        val farAim = DetectedAimLine(
            cueOrigin = farCue,
            cueRadius = r,
            direction = farAimDir,
            angleDeg = 333f,
            lineEndPoint = farTarget.center,
            lineLengthPx = 90f,
            forwardScore = 0.9f,
            stickScore = 0.8f,
            confidence = 0.9f
        )

        val tooSoft = calculator.calculateTwoStage(testTable(), testPockets(), farAim, farTarget, shotPower = 0.16f)
        val hardEnough = calculator.calculateTwoStage(testTable(), testPockets(), farAim, farTarget, shotPower = 0.90f)
        assertTrue("Weak 16% shot should stop short of distant Top-Right pocket", tooSoft.shotGuides.first().pocketsHitAfterBank == null)
        assertEquals(PocketId.TOP_RIGHT, hardEnough.shotGuides.first().pocketsHitAfterBank?.id)
    }
}
