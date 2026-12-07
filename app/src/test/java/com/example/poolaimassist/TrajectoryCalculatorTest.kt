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
    fun `E8 computes full post-impact object ball and cue deflection cushion bank trajectories to pocket`() {
        val r = 15f
        val cueCenter = Pt(220f, 380f)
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

        val out = calculator.calculateTwoStage(testTable(), testPockets(), liveAim, target)
        assertTrue(out.isLiveAimActive)
        assertTrue(out.localContactDetected)
        val guide = out.shotGuides.first()
        assertTrue("Expected full object ball bank path (>= 2 pts)", guide.objectBallBouncePoints.size >= 2)
        assertTrue("Expected full cue deflection path (>= 2 pts)", guide.cushionBouncePoints.size >= 2)

        // Straight shot toward distant Top-Right pocket (900, 100) from (220, 440) should reach pocket directly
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

        val farOut = calculator.calculateTwoStage(testTable(), testPockets(), farAim, farTarget)
        assertEquals(PocketId.TOP_RIGHT, farOut.shotGuides.first().pocketsHitAfterBank?.id)
    }

    @Test
    fun `E9 trims speculative multi-rail zigzags when shot does not pocket while keeping valid pocket banks complete`() {
        val r = 17.3f
        val table = DetectedTable(
            bounds = RectBounds(321f, 153f, 1323f, 677f),
            feltColorArgb = ColorMath.argb(14, 138, 138),
            feltHue = 180f,
            feltSaturation = 0.85f,
            feltValue = 0.54f,
            confidence = 1.0f,
            isValid = true,
            aspectRatio = 1002f / 524f,
            cushionInsetPx = 14.5f
        )
        val corners = listOf(
            PocketCandidate(PocketId.TOP_LEFT, 1, Pt(319f, 150f), 23f, 0.98f, true),
            PocketCandidate(PocketId.TOP_MIDDLE, 2, Pt(824f, 147f), 23f, 0.98f, true),
            PocketCandidate(PocketId.TOP_RIGHT, 3, Pt(1329f, 157f), 23f, 0.98f, true),
            PocketCandidate(PocketId.BOTTOM_RIGHT, 4, Pt(1317f, 678f), 23f, 0.98f, true),
            PocketCandidate(PocketId.BOTTOM_MIDDLE, 5, Pt(820f, 681f), 23f, 0.98f, true),
            PocketCandidate(PocketId.BOTTOM_LEFT, 6, Pt(324f, 677f), 23f, 0.98f, true)
        )
        val pockets = PocketDetectionResult(DetectionStatus.VERIFIED, corners, 6, "OK")

        // Unpocketed cut shot from (1032,549) hitting (885,534): previously drew 3-bounce cross-table loops
        val aimDir = Pt(-0.9999f, -0.0110f).normalized()
        val liveAim = DetectedAimLine(
            cueOrigin = Pt(1032f, 549f),
            cueRadius = r,
            direction = aimDir,
            angleDeg = 180.63f,
            lineEndPoint = Pt(916f, 547f),
            lineLengthPx = 116f,
            forwardScore = 0.9f,
            stickScore = 0.7f,
            confidence = 0.85f
        )
        val target = Ball(999, Pt(885f, 534f), r, BallType.SOLID, ColorMath.argb(240, 198, 22), "Yellow")

        val unpocketedOut = calculator.calculateTwoStage(table, pockets, liveAim, target)
        assertTrue(unpocketedOut.localContactDetected)
        val guide = unpocketedOut.shotGuides.first()
        assertEquals(null, guide.pocketsHitAfterBank)
        assertTrue(
            "Expected speculative unpocketed ObjectPath capped at <= 3 pts (1 bounce max), got ${guide.objectBallBouncePoints.size}",
            guide.objectBallBouncePoints.size <= 3
        )
        assertTrue(
            "Expected speculative unpocketed CueDeflect capped at <= 3 pts (no 2-rail cross-table loop), got ${guide.cushionBouncePoints.size}",
            guide.cushionBouncePoints.size <= 3
        )

        // Contrast: genuine 1-cushion bank shot straight into Top-Middle pocket (824, 147) MUST preserve full bank to pocket!
        val bankCue = Pt(650f, 360f)
        val bankTarget = Pt(724f, 360f)
        // Compute reflection point off bottom cushion y = 677 - 14.5 - 17.3*0.96 = 645.9 toward (824, 147)
        val bounceY = 677f - 14.5f - r * 0.96f
        val totalDy = (bounceY - bankTarget.y) + (bounceY - 147f)
        val bankObjDir = Pt(824f - bankTarget.x, totalDy).normalized()
        val bankAimDir = Pt(1f, 0f)
        val bankAim = liveAim.copy(cueOrigin = bankCue, direction = bankAimDir, angleDeg = 0f)
        val bankBall = Ball(
            id = 998,
            center = bankTarget,
            radius = r,
            type = BallType.SOLID,
            displayColorArgb = ColorMath.argb(240, 198, 22),
            colorName = "Yellow",
            observedObjectDirection = bankObjDir
        )
        val pocketBankOut = calculator.calculateTwoStage(table, pockets, bankAim, bankBall)
        val bankGuide = pocketBankOut.shotGuides.first()
        assertEquals(PocketId.TOP_MIDDLE, bankGuide.pocketsHitAfterBank?.id)
        assertTrue("Expected banked pocket path to preserve bounce + pocket endpoint (>= 3 pts)", bankGuide.objectBallBouncePoints.size >= 3)
    }

    @Test
    fun `E10 scales unpocketed post-contact tails by cut angle and caps open bank bounces cleanly`() {
        val r = 15f
        val table = testTable()
        val pockets = testPockets()

        // Thin 65-degree cut shot away from pockets: object path capped to 1 short leg without multi-rail clutter
        val cue = Pt(300f, 320f)
        val dir = Pt(1f, 0f)
        val thinTargetCenter = Pt(500f, 320f + 2f * r * kotlin.math.sin(Math.toRadians(65.0)).toFloat())
        val liveAim = DetectedAimLine(
            cueOrigin = cue,
            cueRadius = r,
            direction = dir,
            angleDeg = 0f,
            lineEndPoint = Pt(480f, 320f),
            lineLengthPx = 180f,
            forwardScore = 0.9f,
            stickScore = 0.8f,
            confidence = 0.9f
        )
        val thinTarget = Ball(10, thinTargetCenter, r, BallType.SOLID, ColorMath.argb(220, 36, 40), "Red")
        val thinOut = calculator.calculateTwoStage(table, pockets, liveAim, thinTarget)
        assertTrue(thinOut.localContactDetected)
        val thinGuide = thinOut.shotGuides.first()
        assertEquals(null, thinGuide.pocketsHitAfterBank)
        assertTrue("Expected thin-cut unpocketed object path <= 2 pts, got ${thinGuide.objectBallBouncePoints.size}", thinGuide.objectBallBouncePoints.size <= 2)

        // Open bank shot with no target ball: shows 1 -> 2 -> 3 cushion bounce legs (up to 5 points)
        val openOut = calculator.calculateTwoStage(
            table = table,
            pocketsResult = pockets,
            liveAim = liveAim.copy(direction = Pt(0.4f, -0.9165f).normalized(), angleDeg = 293.6f),
            localContactBall = null,
            enableWhiteAimLine = true,
            enableLocalContact = false
        )
        assertTrue(openOut.isLiveAimActive)
        assertTrue(
            "Expected open bank path to extend across 1->2->3 cushion bounces (4..5 pts), got ${openOut.liveAimCushionPath.size}",
            openOut.liveAimCushionPath.size in 4..5
        )
    }

    @Test
    fun `E10 ghost ball uses measured cue and object radii and collision normal not noisy observed direction`() {
        val cueRadius = 20f
        val objectRadius = 10f
        val cueCenter = Pt(200f, 300f)
        val targetCenter = Pt(400f, 310f)
        val liveAim = DetectedAimLine(
            cueOrigin = cueCenter,
            cueRadius = cueRadius,
            direction = Pt(1f, 0f),
            angleDeg = 0f,
            lineEndPoint = Pt(500f, 300f),
            lineLengthPx = 300f,
            forwardScore = 0.95f,
            stickScore = 0.95f,
            confidence = 0.95f
        )
        // Deliberately conflicting visual estimate: physics must use measured geometry.
        val target = Ball(
            id = 2, center = targetCenter, radius = objectRadius,
            type = BallType.SOLID, displayColorArgb = 0xFFFF0000.toInt(),
            colorName = "Red", observedObjectDirection = Pt(1f, 0f)
        )
        val output = calculator.calculateTwoStage(testTable(), testPockets(), liveAim, target)
        val guide = output.shotGuides.single()
        val ghostDistance = guide.ghostBallCenter.distanceTo(targetCenter)
        assertEquals(cueRadius + objectRadius, ghostDistance, 0.05f)
        assertEquals(guide.ghostBallCenter, guide.cueImpactPath.last())
        val expectedNormal = (targetCenter - guide.ghostBallCenter).normalized()
        assertEquals(expectedNormal.x, guide.objectBallDirection.x, 0.001f)
        assertEquals(expectedNormal.y, guide.objectBallDirection.y, 0.001f)
        assertEquals(targetCenter.x - expectedNormal.x * objectRadius, guide.firstContactPoint.x, 0.05f)
        assertEquals(targetCenter.y - expectedNormal.y * objectRadius, guide.firstContactPoint.y, 0.05f)
        assertTrue(kotlin.math.abs(guide.objectBallDirection.y) > 0.2f)
    }

    @Test
    fun `E11 ghost ball contact distance scales with unequal measured ball sizes`() {
        val cueRadius = 18f
        val objectRadius = 13f
        val cueCenter = Pt(200f, 300f)
        val targetCenter = Pt(400f, 300f)
        val liveAim = DetectedAimLine(
            cueOrigin = cueCenter, cueRadius = cueRadius, direction = Pt(1f, 0f),
            angleDeg = 0f, lineEndPoint = Pt(500f, 300f), lineLengthPx = 300f,
            forwardScore = 0.95f, stickScore = 0.95f, confidence = 0.95f
        )
        val target = Ball(3, targetCenter, objectRadius, BallType.SOLID, 0xFFFF0000.toInt(), "Red")
        val guide = calculator.calculateTwoStage(testTable(), testPockets(), liveAim, target)
            .shotGuides.single()
        assertEquals(cueRadius + objectRadius, guide.ghostBallCenter.distanceTo(targetCenter), 0.05f)
        assertEquals(targetCenter.x - objectRadius, guide.firstContactPoint.x, 0.05f)
        assertEquals(targetCenter.y, guide.firstContactPoint.y, 0.05f)
    }
}
