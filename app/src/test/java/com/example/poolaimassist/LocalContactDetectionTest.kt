package com.example.poolaimassist

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

class LocalContactDetectionTest {

    private val tableDetector = TableDetector()
    private val localContactDetector = LocalContactDetector()

    @Test
    fun `G1 game ghost ring at end of aim line is never treated as an object ball`() {
        val r = 16f
        val dir = Pt(0.337f, 0.941f)
        val lineEnd = Pt(430f - dir.x * r, 590f - dir.y * r) // last white pixel = ring near edge
        val ringCenter = Pt(430f, 590f)
        assertTrue(localContactDetector.isGameGhostRing(ringCenter, lineEnd, dir, r))
        assertTrue(localContactDetector.isGameGhostRing(Pt(ringCenter.x + 4f, ringCenter.y - 5f), lineEnd, dir, r))
    }

    @Test
    fun `G2 real object ball touching the ghost ring is not rejected`() {
        val r = 16f
        val dir = Pt(0.337f, 0.941f)
        val ringCenter = Pt(430f, 590f)
        val lineEnd = Pt(ringCenter.x - dir.x * r, ringCenter.y - dir.y * r)
        val headOn = Pt(ringCenter.x + dir.x * 2f * r, ringCenter.y + dir.y * 2f * r)
        val cutLeft = Pt(ringCenter.x - dir.y * 2f * r, ringCenter.y + dir.x * 2f * r)
        val cutRight = Pt(ringCenter.x + dir.y * 2f * r, ringCenter.y - dir.x * 2f * r)
        assertTrue(!localContactDetector.isGameGhostRing(headOn, lineEnd, dir, r))
        assertTrue(!localContactDetector.isGameGhostRing(cutLeft, lineEnd, dir, r))
        assertTrue(!localContactDetector.isGameGhostRing(cutRight, lineEnd, dir, r))
    }

    @Test
    fun `C1 detects only contacted ball in local zone along white aim ray`() {
        val w = 640
        val h = 320
        val bounds = RectBounds(90f, 52f, 550f, 272f)
        val cueCenter = Pt(200f, 160f)
        val targetCenter = Pt(380f, 168f) // Slight cut angle along near-horizontal ray
        val decoyCenter = Pt(380f, 95f)   // Decoy ball outside aiming corridor must be ignored
        val r = 11f
        val dir = Pt(1f, 0f)

        val base = SamplePoolScenes.buildJvmPoolScene(
            width = w,
            height = h,
            tableBounds = bounds,
            drawAimingLine = false,
            drawCueStick = false,
            balls = listOf(
                SamplePoolScenes.JvmBallSpec(cueCenter, r, ColorMath.argb(246, 248, 250)),
                SamplePoolScenes.JvmBallSpec(targetCenter, r, ColorMath.argb(215, 36, 40)),
                SamplePoolScenes.JvmBallSpec(decoyCenter, r, ColorMath.argb(24, 148, 52))
            )
        )
        val pixels = IntArray(w * h) { idx -> base.getPixel(idx % w, idx / w) }
        drawSeg(
            pixels,
            w,
            h,
            Pt(cueCenter.x + r + 2f, cueCenter.y),
            Pt(targetCenter.x - r, cueCenter.y),
            ColorMath.argb(248, 248, 250)
        )

        val buf = ArrayPixelBuffer(w, h, pixels)
        val table = tableDetector.detect(buf, smooth = false)
        assertTrue(table.isValid)

        val hitBall = localContactDetector.findContactAlongRay(
            buffer = buf,
            table = table,
            rayOrigin = cueCenter,
            rayDir = dir,
            cueRadius = r,
            suggestedEndPoint = Pt(targetCenter.x - r, cueCenter.y)
        )
        assertNotNull("Expected contacted target ball in impact zone", hitBall)
        assertTrue(
            "Expected center near (${targetCenter.x}, ${targetCenter.y}), got ${hitBall!!.center}",
            hitBall.center.distanceTo(targetCenter) <= r * 0.85f
        )
    }

    @Test
    fun `C2 returns null when white aim ray shoots across open felt with no ball in path`() {
        val w = 640
        val h = 320
        val bounds = RectBounds(90f, 52f, 550f, 272f)
        val cueCenter = Pt(220f, 190f)
        val decoyBall = Pt(420f, 110f)
        val r = 11f
        val rad = 18.0 * PI / 180.0
        val dir = Pt(cos(rad).toFloat(), sin(rad).toFloat())

        val base = SamplePoolScenes.buildJvmPoolScene(
            width = w,
            height = h,
            tableBounds = bounds,
            drawAimingLine = false,
            drawCueStick = false,
            balls = listOf(
                SamplePoolScenes.JvmBallSpec(cueCenter, r, ColorMath.argb(246, 248, 250)),
                SamplePoolScenes.JvmBallSpec(decoyBall, r, ColorMath.argb(215, 36, 40))
            )
        )
        val pixels = IntArray(w * h) { idx -> base.getPixel(idx % w, idx / w) }
        drawSeg(
            pixels,
            w,
            h,
            Pt(cueCenter.x + dir.x * (r + 2f), cueCenter.y + dir.y * (r + 2f)),
            Pt(cueCenter.x + dir.x * 220f, cueCenter.y + dir.y * 220f),
            ColorMath.argb(248, 248, 250)
        )

        val buf = ArrayPixelBuffer(w, h, pixels)
        val table = tableDetector.detect(buf, smooth = false)
        assertTrue(table.isValid)

        val hitBall = localContactDetector.findContactAlongRay(
            buffer = buf,
            table = table,
            rayOrigin = cueCenter,
            rayDir = dir,
            cueRadius = r,
            suggestedEndPoint = Pt(cueCenter.x + dir.x * 220f, cueCenter.y + dir.y * 220f)
        )
        assertNull("Expected null when shooting toward open cushion bank without contacting any ball", hitBall)
    }

    @Test
    fun `C3 detects contacted ball after single cushion bank reflection on kick shot`() {
        val w = 640
        val h = 320
        val bounds = RectBounds(90f, 52f, 550f, 272f)
        val cueCenter = Pt(180f, 170f)
        val r = 11f
        val dir = Pt(1f, -1f).normalized() // 45 deg up-right toward top cushion
        // Bounce occurs near top rail y ~ bounds.top + 11 * 0.96 -> ~(287.4, 62.6), safely clear of center pocket (320, 52)
        val targetCenter = Pt(365f, 140f)
        val railBouncePt = Pt(287.4f, 62.6f)

        val base = SamplePoolScenes.buildJvmPoolScene(
            width = w,
            height = h,
            tableBounds = bounds,
            drawAimingLine = false,
            drawCueStick = false,
            balls = listOf(
                SamplePoolScenes.JvmBallSpec(cueCenter, r, ColorMath.argb(246, 248, 250)),
                SamplePoolScenes.JvmBallSpec(targetCenter, r, ColorMath.argb(225, 140, 22))
            )
        )
        val pixels = IntArray(w * h) { idx -> base.getPixel(idx % w, idx / w) }
        drawSeg(
            pixels,
            w,
            h,
            cueCenter + dir * (r + 2f),
            railBouncePt,
            ColorMath.argb(248, 248, 250)
        )

        val buf = ArrayPixelBuffer(w, h, pixels)
        val table = tableDetector.detect(buf, smooth = false)
        assertTrue(table.isValid)

        val hitBall = localContactDetector.findContactAlongRay(
            buffer = buf,
            table = table,
            rayOrigin = cueCenter,
            rayDir = dir,
            cueRadius = r,
            suggestedEndPoint = railBouncePt
        )
        assertNotNull("Expected contacted object ball found on post-bank reflection leg", hitBall)
        assertTrue(
            "Expected bank-hit ball near (${targetCenter.x}, ${targetCenter.y}), got ${hitBall!!.center}",
            hitBall.center.distanceTo(targetCenter) <= r * 0.95f
        )

        val pockets = TablePocketMapper.pocketsFromTable(table)
        val liveAim = DetectedAimLine(
            cueOrigin = cueCenter,
            cueRadius = r,
            direction = dir,
            angleDeg = 315f,
            lineEndPoint = railBouncePt,
            lineLengthPx = cueCenter.distanceTo(railBouncePt),
            forwardScore = 0.9f,
            stickScore = 0.8f,
            confidence = 0.95f
        )
        val traj = TrajectoryCalculator().calculateTwoStage(table, pockets, liveAim, hitBall)
        assertTrue("Expected trajectory contact after cushion bank", traj.localContactDetected)
        val guide = traj.shotGuides.firstOrNull()
        assertNotNull(guide)
        assertTrue("Expected multi-segment incoming cue path including cushion bank", guide!!.cueImpactPath.size >= 3)
    }

    @Test
    fun `C4 extracts thin white forward stub direction to lock exact post-impact cut trajectory`() {
        val w = 640
        val h = 320
        val bounds = RectBounds(90f, 52f, 550f, 272f)
        val cueCenter = Pt(180f, 160f)
        val targetCenter = Pt(360f, 170f)
        val r = 11f
        val dir = Pt(1f, 0f)

        val base = SamplePoolScenes.buildJvmPoolScene(
            width = w,
            height = h,
            tableBounds = bounds,
            drawAimingLine = false,
            drawCueStick = false,
            balls = listOf(
                SamplePoolScenes.JvmBallSpec(cueCenter, r, ColorMath.argb(246, 248, 250)),
                SamplePoolScenes.JvmBallSpec(targetCenter, r, ColorMath.argb(215, 36, 40))
            )
        )
        val pixels = IntArray(w * h) { idx -> base.getPixel(idx % w, idx / w) }
        drawSeg(
            pixels,
            w,
            h,
            Pt(cueCenter.x + r + 2f, cueCenter.y),
            Pt(targetCenter.x - r, cueCenter.y),
            ColorMath.argb(248, 248, 250)
        )

        // Draw crisp thin white post-contact stub exiting targetCenter at exact +24 deg
        val stubRad = 24.0 * PI / 180.0
        val stubDir = Pt(cos(stubRad).toFloat(), sin(stubRad).toFloat())
        drawThinSeg(
            pixels,
            w,
            h,
            targetCenter + stubDir * (r + 1.5f),
            targetCenter + stubDir * (r * 3.0f),
            ColorMath.argb(250, 250, 252)
        )

        val buf = ArrayPixelBuffer(w, h, pixels)
        val table = tableDetector.detect(buf, smooth = false)
        assertTrue(table.isValid)

        val hitBall = localContactDetector.findContactAlongRay(
            buffer = buf,
            table = table,
            rayOrigin = cueCenter,
            rayDir = dir,
            cueRadius = r,
            suggestedEndPoint = Pt(targetCenter.x - r, cueCenter.y)
        )
        assertNotNull(hitBall)
        val obsDir = hitBall!!.observedObjectDirection
        assertNotNull("Expected verified observedObjectDirection from game white stub", obsDir)

        val obsDeg = (atan2(obsDir!!.y.toDouble(), obsDir.x.toDouble()) * 180.0 / PI).toFloat()
        assertTrue("Expected stub direction close to 24 deg, got $obsDeg", abs(obsDeg - 24f) <= 2.5f)

        val pockets = TablePocketMapper.pocketsFromTable(table)
        val tipPt = Pt(targetCenter.x - r, cueCenter.y)
        val liveAim = DetectedAimLine(
            cueOrigin = cueCenter,
            cueRadius = r,
            direction = dir,
            angleDeg = 0f,
            lineEndPoint = tipPt,
            lineLengthPx = cueCenter.distanceTo(tipPt),
            forwardScore = 0.9f,
            stickScore = 0.8f,
            confidence = 0.95f
        )
        val traj = TrajectoryCalculator().calculateTwoStage(table, pockets, liveAim, hitBall)
        val guide = traj.shotGuides.first()
        val calcDeg = (atan2(guide.objectBallDirection.y.toDouble(), guide.objectBallDirection.x.toDouble()) * 180.0 / PI).toFloat()
        assertTrue("Expected shot trajectory locked to stub ~24 deg, got $calcDeg", abs(calcDeg - 24f) <= 2.5f)
    }

    @Test
    fun `C5 detects steep thin-cut target ball contact accurately without edge bias`() {
        val w = 640
        val h = 320
        val bounds = RectBounds(90f, 52f, 550f, 272f)
        val cueCenter = Pt(180f, 160f)
        // Thin-cut: perp offset = 1.78 * r (within 2.0*r collision contact radius!)
        val r = 11f
        val targetCenter = Pt(340f, 160f + r * 1.78f)
        val dir = Pt(1f, 0f)

        val base = SamplePoolScenes.buildJvmPoolScene(
            width = w,
            height = h,
            tableBounds = bounds,
            drawAimingLine = false,
            drawCueStick = false,
            balls = listOf(
                SamplePoolScenes.JvmBallSpec(cueCenter, r, ColorMath.argb(246, 248, 250)),
                SamplePoolScenes.JvmBallSpec(targetCenter, r, ColorMath.argb(215, 36, 40))
            )
        )
        val pixels = IntArray(w * h) { idx -> base.getPixel(idx % w, idx / w) }
        drawSeg(
            pixels, w, h,
            Pt(cueCenter.x + r + 2f, cueCenter.y),
            Pt(targetCenter.x - r * 0.5f, cueCenter.y),
            ColorMath.argb(248, 248, 250)
        )
        val buf = ArrayPixelBuffer(w, h, pixels)
        val table = tableDetector.detect(buf, smooth = false)
        assertTrue(table.isValid)

        val hitBall = localContactDetector.findContactAlongRay(
            buffer = buf,
            table = table,
            rayOrigin = cueCenter,
            rayDir = dir,
            cueRadius = r
        )
        assertNotNull("Expected thin-cut target ball at 1.78R perp offset to be detected", hitBall)
        assertTrue(
            "Expected center accurate within 0.6R, got ${hitBall!!.center}",
            hitBall.center.distanceTo(targetCenter) <= r * 0.65f
        )
    }

    @Test
    fun `C6 selects first object ball along ray when striped decoy ball sits directly behind it`() {
        val w = 640
        val h = 320
        val bounds = RectBounds(90f, 52f, 550f, 272f)
        val cueCenter = Pt(170f, 160f)
        val r = 11f
        val firstBallCenter = Pt(310f, 173f)
        val behindDecoyCenter = Pt(352f, 160f)
        val dir = Pt(1f, 0f)

        val base = SamplePoolScenes.buildJvmPoolScene(
            width = w,
            height = h,
            tableBounds = bounds,
            drawAimingLine = false,
            drawCueStick = false,
            balls = listOf(
                SamplePoolScenes.JvmBallSpec(cueCenter, r, ColorMath.argb(246, 248, 250)),
                SamplePoolScenes.JvmBallSpec(firstBallCenter, r, ColorMath.argb(24, 152, 58)),
                SamplePoolScenes.JvmBallSpec(behindDecoyCenter, r, ColorMath.argb(215, 36, 40), isStripe = true, hasNumberDisc = true)
            )
        )
        val pixels = IntArray(w * h) { idx -> base.getPixel(idx % w, idx / w) }
        drawSeg(
            pixels, w, h,
            Pt(cueCenter.x + r + 2f, cueCenter.y),
            Pt(firstBallCenter.x - r * 1.4f, cueCenter.y),
            ColorMath.argb(248, 248, 250)
        )
        val buf = ArrayPixelBuffer(w, h, pixels)
        val table = tableDetector.detect(buf, smooth = false)
        assertTrue(table.isValid)

        val hitBall = localContactDetector.findContactAlongRay(
            buffer = buf,
            table = table,
            rayOrigin = cueCenter,
            rayDir = dir,
            cueRadius = r
        )
        assertNotNull(hitBall)
        assertTrue(
            "Expected first ball at (${firstBallCenter.x}, ${firstBallCenter.y}), got ${hitBall!!.center}",
            hitBall.center.distanceTo(firstBallCenter) <= r * 0.70f
        )
    }

    @Test
    fun `C7 centers striped yellow ball with white polar caps and locks dimmer white cut stub despite ghost ring`() {
        val w = 1600
        val h = 720
        val bounds = TableCorners.PHONE_1600x720_PRESET.toBounds()
        val cueCenter = Pt(1032f, 549f)
        val r = 17f
        val targetCenter = Pt(885f, 534f)
        val dir = Pt(-1f, -0.017f).normalized() // ~181 deg

        val base = SamplePoolScenes.buildJvmPoolScene(
            width = w,
            height = h,
            tableBounds = bounds,
            drawAimingLine = false,
            drawCueStick = false,
            balls = listOf(
                SamplePoolScenes.JvmBallSpec(cueCenter, r, ColorMath.argb(246, 248, 250)),
                SamplePoolScenes.JvmBallSpec(targetCenter, r, ColorMath.argb(242, 200, 24), isStripe = true, hasNumberDisc = true)
            )
        )
        val px = IntArray(w * h) { idx -> base.getPixel(idx % w, idx / w) }

        // Incoming white aim ray + hollow white ghost ring around impact zone
        val hitT = TrajectoryCalculator().intersectRayWithSweptCircle(cueCenter, dir, targetCenter, r * 2f)!!
        val ghostCenter = cueCenter + dir * hitT
        drawSeg(px, w, h, cueCenter + dir * (r + 2f), ghostCenter, ColorMath.argb(248, 248, 250))
        // Draw hollow ring around ghostCenter (partially overlapping edge near firstContact)
        for (i in 0 until 72) {
            val a = 2.0 * PI * i / 72
            val gx = (ghostCenter.x + cos(a).toFloat() * r * 0.94f).roundToInt()
            val gy = (ghostCenter.y + sin(a).toFloat() * r * 0.94f).roundToInt()
            if (gx in 0 until w && gy in 0 until h) px[gy * w + gx] = ColorMath.argb(242, 245, 248)
        }

        // Draw slightly dimmer thin white post-contact stub exiting targetCenter at true line-of-centers angle (~204 deg)
        val trueObjDir = (targetCenter - ghostCenter).normalized()
        val trueObjDeg = (atan2(trueObjDir.y.toDouble(), trueObjDir.x.toDouble()) * 180.0 / PI).toFloat()
        drawThinSeg(
            px, w, h,
            targetCenter + trueObjDir * (r + 2f),
            targetCenter + trueObjDir * (r * 2.8f),
            ColorMath.argb(185, 205, 210)
        )

        val buf = ArrayPixelBuffer(w, h, px)
        val table = tableDetector.buildCalibratedTable(buf, TableCorners.PHONE_1600x720_PRESET)
        assertTrue(table.isValid)

        val hitBall = localContactDetector.findContactAlongRay(
            buffer = buf,
            table = table,
            rayOrigin = cueCenter,
            rayDir = dir,
            cueRadius = r,
            suggestedEndPoint = ghostCenter
        )
        assertNotNull("Expected striped yellow ball detected", hitBall)
        assertTrue(
            "Expected center accurate within 0.45R despite white polar caps & ghost ring, got ${hitBall!!.center}",
            hitBall.center.distanceTo(targetCenter) <= r * 0.45f
        )
        val obs = hitBall.observedObjectDirection
        assertNotNull("Expected dimmer post-contact stub direction locked", obs)
        val obsDeg = (atan2(obs!!.y.toDouble(), obs.x.toDouble()) * 180.0 / PI).toFloat()
        val diff = abs(obsDeg - trueObjDeg).let { minOf(it, 360f - it) }
        assertTrue("Expected stub dir within 3.5 deg of $trueObjDeg deg, got $obsDeg", diff <= 3.5f)
    }

    @Test
    fun `C8 skips near-miss side ball when white aim line continues cleanly past it to target ball`() {
        val w = 1600
        val h = 720
        val bounds = TableCorners.PHONE_1600x720_PRESET.toBounds()
        val cueCenter = Pt(1148f, 548f)
        val r = 15f
        val dir = Pt(-0.9997f, -0.024f).normalized() // ~181.4 deg leftward
        // Purple decoy sits just 28.5px above the ray (within inflated 34px corridor, or tiny near-miss)
        // while the real white aiming line continues straight past it all the way to the yellow ball!
        val nearMissPurple = Pt(1028f, 515f)
        val realYellowTarget = Pt(886f, 535f)
        val hitT = TrajectoryCalculator().intersectRayWithSweptCircle(cueCenter, dir, realYellowTarget, r * 2f)!!
        val realGhost = cueCenter + dir * hitT

        val base = SamplePoolScenes.buildJvmPoolScene(
            width = w,
            height = h,
            tableBounds = bounds,
            drawAimingLine = false,
            drawCueStick = false,
            balls = listOf(
                SamplePoolScenes.JvmBallSpec(cueCenter, r, ColorMath.argb(246, 248, 250)),
                SamplePoolScenes.JvmBallSpec(nearMissPurple, r, ColorMath.argb(122, 48, 178)),
                SamplePoolScenes.JvmBallSpec(realYellowTarget, r, ColorMath.argb(242, 200, 24), isStripe = true, hasNumberDisc = true)
            )
        )
        val px = IntArray(w * h) { idx -> base.getPixel(idx % w, idx / w) }
        drawSeg(px, w, h, cueCenter + dir * (r + 2f), realGhost, ColorMath.argb(250, 250, 252))

        val buf = ArrayPixelBuffer(w, h, px)
        val table = tableDetector.buildCalibratedTable(buf, TableCorners.PHONE_1600x720_PRESET)
        val hitBall = localContactDetector.findContactAlongRay(
            buffer = buf,
            table = table,
            rayOrigin = cueCenter,
            rayDir = dir,
            cueRadius = r,
            suggestedEndPoint = realGhost
        )
        assertNotNull("Expected real yellow ball detected beyond near-miss purple ball", hitBall)
        assertTrue(
            "Expected hitBall near yellow target (${realYellowTarget.x}, ${realYellowTarget.y}), got ${hitBall!!.center}",
            hitBall.center.distanceTo(realYellowTarget) <= r * 0.65f
        )
    }

    @Test
    fun `C9 detects striped ball #13 accurately near cluster neighbor without 81 deg phantom cut`() {
        val w = 1600
        val h = 720
        val bounds = TableCorners.PHONE_1600x720_PRESET.toBounds()
        val cueCenter = Pt(1067f, 471f)
        val r = 15f
        val dir = Pt(0.4468f, -0.8946f).normalized() // 296.54 deg
        val striped13Center = Pt(1152f, 297f)
        val neighborSolidCenter = Pt(1173f, 334f) // 33.6px off-axis (phantom 81 deg graze if r inflated)
        val hitT = TrajectoryCalculator().intersectRayWithSweptCircle(cueCenter, dir, striped13Center, r * 2f)!!
        val ghost13 = cueCenter + dir * hitT

        val base = SamplePoolScenes.buildJvmPoolScene(
            width = w,
            height = h,
            tableBounds = bounds,
            drawAimingLine = false,
            drawCueStick = false,
            balls = listOf(
                SamplePoolScenes.JvmBallSpec(cueCenter, r, ColorMath.argb(246, 248, 250)),
                SamplePoolScenes.JvmBallSpec(striped13Center, r, ColorMath.argb(232, 118, 28), isStripe = true, hasNumberDisc = true),
                SamplePoolScenes.JvmBallSpec(neighborSolidCenter, r, ColorMath.argb(210, 34, 38))
            )
        )
        val px = IntArray(w * h) { idx -> base.getPixel(idx % w, idx / w) }
        drawSeg(px, w, h, cueCenter + dir * (r + 2f), ghost13, ColorMath.argb(250, 250, 252))

        val buf = ArrayPixelBuffer(w, h, px)
        val table = tableDetector.buildCalibratedTable(buf, TableCorners.PHONE_1600x720_PRESET)
        val hitBall = localContactDetector.findContactAlongRay(
            buffer = buf,
            table = table,
            rayOrigin = cueCenter,
            rayDir = dir,
            cueRadius = r,
            suggestedEndPoint = ghost13
        )
        assertNotNull("Expected striped ball #13 detected", hitBall)
        assertTrue(
            "Expected center near #13 (${striped13Center.x}, ${striped13Center.y}), got ${hitBall!!.center}",
            hitBall.center.distanceTo(striped13Center) <= r * 0.60f
        )
    }

    @Test
    fun `C10 ignores translucent white ghost disc and crosshair on close shot to center real orange ball and exit angle`() {
        val w = 1600
        val h = 720
        val bounds = TableCorners.PHONE_1600x720_PRESET.toBounds()
        val r = 17f
        val cueCenter = Pt(760f, 405f)
        val targetCenter = Pt(876f, 415f)
        // Aim slightly down-right toward ghost center slightly lower than target y -> object ball exits slightly UP-right (~ -3.4 deg)
        val ghostCenter = Pt(842.06f, 417.0f)
        val aimDir = (ghostCenter - cueCenter).normalized()
        val expectedObjDir = (targetCenter - ghostCenter).normalized()
        val expectedObjDeg = (atan2(expectedObjDir.y.toDouble(), expectedObjDir.x.toDouble()) * 180.0 / PI).toFloat()

        val base = SamplePoolScenes.buildJvmPoolScene(
            width = w,
            height = h,
            tableBounds = bounds,
            drawAimingLine = false,
            drawCueStick = false,
            balls = listOf(
                SamplePoolScenes.JvmBallSpec(cueCenter, r, ColorMath.argb(246, 248, 250)),
                SamplePoolScenes.JvmBallSpec(targetCenter, r, ColorMath.argb(228, 102, 24))
            )
        )
        val px = IntArray(w * h) { idx -> base.getPixel(idx % w, idx / w) }

        // Incoming white aim line
        drawSeg(px, w, h, cueCenter + aimDir * (r + 2f), ghostCenter, ColorMath.argb(248, 248, 250))

        // Translucent whitened-felt ghost disc + white ring + white '+' crosshair at ghostCenter (just like real 8 Ball Pool!)
        val rInt = r.roundToInt()
        for (dy in -rInt..rInt) {
            for (dx in -rInt..rInt) {
                val distSq = dx * dx + dy * dy
                if (distSq > rInt * rInt) continue
                val sx = (ghostCenter.x + dx).roundToInt()
                val sy = (ghostCenter.y + dy).roundToInt()
                if (sx !in 0 until w || sy !in 0 until h) continue
                val distCenter = kotlin.math.sqrt(distSq.toFloat())
                // Leave orange ball pixels untouched; tint felt pixels inside ghost disc with 30% white
                if (Pt(sx.toFloat(), sy.toFloat()).distanceTo(targetCenter) > r * 0.98f) {
                    val c = px[sy * w + sx]
                    val a = 0.30f
                    val nr = (ColorMath.red(c) * (1f - a) + 255f * a).roundToInt().coerceIn(0, 255)
                    val ng = (ColorMath.green(c) * (1f - a) + 255f * a).roundToInt().coerceIn(0, 255)
                    val nb = (ColorMath.blue(c) * (1f - a) + 255f * a).roundToInt().coerceIn(0, 255)
                    px[sy * w + sx] = ColorMath.argb(nr, ng, nb)
                }
                if (abs(distCenter - r * 0.92f) <= 1.2f) {
                    px[sy * w + sx] = ColorMath.argb(248, 248, 250)
                }
            }
        }
        drawSeg(px, w, h, ghostCenter - Pt(8f, 0f), ghostCenter + Pt(8f, 0f), ColorMath.argb(248, 248, 250))
        drawSeg(px, w, h, ghostCenter - Pt(0f, 8f), ghostCenter + Pt(0f, 8f), ColorMath.argb(248, 248, 250))

        // White object-ball exit stub at exact expectedObjDir (~ -3.4 deg)
        drawThinSeg(
            px, w, h,
            targetCenter + expectedObjDir * (r + 1.5f),
            targetCenter + expectedObjDir * (r * 3.0f),
            ColorMath.argb(250, 250, 252)
        )

        val buf = ArrayPixelBuffer(w, h, px)
        val table = tableDetector.buildCalibratedTable(buf, TableCorners.PHONE_1600x720_PRESET)
        assertTrue(table.isValid)

        val hitBall = localContactDetector.findContactAlongRay(
            buffer = buf,
            table = table,
            rayOrigin = cueCenter,
            rayDir = aimDir,
            cueRadius = r,
            suggestedEndPoint = ghostCenter
        )
        assertNotNull("Expected orange target ball detected despite translucent ghost disc + crosshair", hitBall)
        assertTrue(
            "Expected target center within 0.35R of (${targetCenter.x}, ${targetCenter.y}), got ${hitBall!!.center}",
            hitBall.center.distanceTo(targetCenter) <= r * 0.35f
        )

        val pockets = TablePocketMapper.pocketsFromTable(table)
        val liveAim = DetectedAimLine(
            cueOrigin = cueCenter,
            cueRadius = r,
            direction = aimDir,
            angleDeg = ((atan2(aimDir.y.toDouble(), aimDir.x.toDouble()) * 180.0 / PI).toFloat() + 360f) % 360f,
            lineEndPoint = ghostCenter,
            lineLengthPx = cueCenter.distanceTo(ghostCenter),
            forwardScore = 0.9f,
            stickScore = 0.8f,
            confidence = 0.95f
        )
        val traj = TrajectoryCalculator().calculateTwoStage(table, pockets, liveAim, hitBall)
        val guide = traj.shotGuides.first()
        val calcDeg = (atan2(guide.objectBallDirection.y.toDouble(), guide.objectBallDirection.x.toDouble()) * 180.0 / PI).toFloat()
        val errDeg = abs(calcDeg - expectedObjDeg).let { minOf(it, 360f - it) }
        assertTrue("Expected exit direction close to $expectedObjDeg deg, got $calcDeg", errDeg <= 2.5f)
    }

    @Test
    fun `C11 locks leftward object stub on diagonal cut across baulk line and extends both paths to cushions`() {
        val w = 1600
        val h = 720
        val bounds = TableCorners.PHONE_1600x720_PRESET.toBounds()
        val r = 17f
        val cueCenter = Pt(853f, 330f)
        val targetCenter = Pt(570f, 519f)
        val aimDir = (Pt(602f, 515f) - cueCenter).normalized()
        val hitT = TrajectoryCalculator().intersectRayWithSweptCircle(cueCenter, aimDir, targetCenter, r * 2f)!!
        val ghostCenter = cueCenter + aimDir * hitT
        val expectedObjDir = (targetCenter - ghostCenter).normalized()
        val expectedCueDeflect = TrajectoryCalculator().computePostImpactCueDirection(aimDir, expectedObjDir, 45f)

        val base = SamplePoolScenes.buildJvmPoolScene(
            width = w,
            height = h,
            tableBounds = bounds,
            drawAimingLine = false,
            drawCueStick = false,
            balls = listOf(
                SamplePoolScenes.JvmBallSpec(cueCenter, r, ColorMath.argb(246, 248, 250)),
                SamplePoolScenes.JvmBallSpec(targetCenter, r, ColorMath.argb(24, 152, 58), isStripe = true, hasNumberDisc = true)
            )
        )
        val px = IntArray(w * h) { idx -> base.getPixel(idx % w, idx / w) }

        // Faint vertical baulk line passing through ghost/crosshair X
        drawThinSeg(px, w, h, Pt(ghostCenter.x, bounds.top + 8f), Pt(ghostCenter.x, bounds.bottom - 8f), ColorMath.argb(120, 185, 210))
        // Incoming white aim ray to ghostCenter + crosshair + downward cue-deflection stub
        drawSeg(px, w, h, cueCenter + aimDir * (r + 2f), ghostCenter, ColorMath.argb(248, 248, 250))
        drawSeg(px, w, h, ghostCenter - Pt(8f, 0f), ghostCenter + Pt(8f, 0f), ColorMath.argb(248, 248, 250))
        drawSeg(px, w, h, ghostCenter - Pt(0f, 8f), ghostCenter + Pt(0f, 8f), ColorMath.argb(248, 248, 250))
        drawThinSeg(px, w, h, ghostCenter + expectedCueDeflect * (r * 0.6f), ghostCenter + expectedCueDeflect * (r * 3.0f), ColorMath.argb(250, 250, 252))
        // True leftward object-ball stub
        drawThinSeg(px, w, h, targetCenter + expectedObjDir * (r + 1.5f), targetCenter + expectedObjDir * (r * 3.0f), ColorMath.argb(250, 250, 252))

        val buf = ArrayPixelBuffer(w, h, px)
        val table = tableDetector.buildCalibratedTable(buf, TableCorners.PHONE_1600x720_PRESET)
        val pockets = TablePocketMapper.pocketsFromTable(table)

        val hitBall = localContactDetector.findContactAlongRay(
            buffer = buf,
            table = table,
            rayOrigin = cueCenter,
            rayDir = aimDir,
            cueRadius = r,
            suggestedEndPoint = ghostCenter
        )
        assertNotNull(hitBall)
        assertTrue(
            "Expected center close to green striped ball, got ${hitBall!!.center}",
            hitBall.center.distanceTo(targetCenter) <= r * 0.55f
        )

        val liveAim = DetectedAimLine(
            cueOrigin = cueCenter,
            cueRadius = r,
            direction = aimDir,
            angleDeg = ((atan2(aimDir.y.toDouble(), aimDir.x.toDouble()) * 180.0 / PI).toFloat() + 360f) % 360f,
            lineEndPoint = ghostCenter,
            lineLengthPx = cueCenter.distanceTo(ghostCenter),
            forwardScore = 0.9f,
            stickScore = 0.8f,
            confidence = 0.95f
        )
        val traj = TrajectoryCalculator().calculateTwoStage(table, pockets, liveAim, hitBall)
        val guide = traj.shotGuides.first()
        // Object ball path must point leftward (dot(expectedObjDir) > 0.92), never swapped downward
        assertTrue("Expected leftward object path, got ${guide.objectBallDirection}", guide.objectBallDirection.dot(expectedObjDir) >= 0.92f)
        // Both object ball and cue deflection leg 1 must extend fully to cushions (> 110px)
        val objFirstLeg = guide.objectBallBouncePoints[0].distanceTo(guide.objectBallBouncePoints[1])
        val cueFirstLeg = guide.cushionBouncePoints[0].distanceTo(guide.cushionBouncePoints[1])
        assertTrue("Expected full object path reaching cushion, got ${objFirstLeg}px", objFirstLeg > 110f)
        assertTrue("Expected full cue deflection reaching bottom cushion, got ${cueFirstLeg}px", cueFirstLeg > 110f)
    }

    @Test
    fun `C12 locks exact -8 deg white stub on -22_8 deg cut against striped green ball under translucent yellow overlay`() {
        val w = 1600
        val h = 720
        val bounds = TableCorners.PHONE_1600x720_PRESET.toBounds()
        val r = 15.5f
        val cueCenter = Pt(700f, 580f)
        val aimRad = Math.toRadians(-22.8)
        val aimDir = Pt(cos(aimRad).toFloat(), sin(aimRad).toFloat()).normalized()
        val ghostCenter = cueCenter + aimDir * 290f

        // Real 8 Ball Pool cut geometry: object ball #14 center sits on -8.0 deg axis from ghostCenter
        val trueObjDeg = -8.0
        val trueObjRad = Math.toRadians(trueObjDeg)
        val trueObjDir = Pt(cos(trueObjRad).toFloat(), sin(trueObjRad).toFloat()).normalized()
        val targetCenter = ghostCenter + trueObjDir * (r * 2f)
        val expectedCueDeflect = TrajectoryCalculator().computePostImpactCueDirection(aimDir, trueObjDir, 45f)

        val base = SamplePoolScenes.buildJvmPoolScene(
            width = w,
            height = h,
            tableBounds = bounds,
            drawAimingLine = false,
            drawCueStick = false,
            balls = listOf(
                SamplePoolScenes.JvmBallSpec(cueCenter, r, ColorMath.argb(246, 248, 250)),
                SamplePoolScenes.JvmBallSpec(targetCenter, r, ColorMath.argb(24, 152, 58), isStripe = true, hasNumberDisc = true)
            )
        )
        val px = IntArray(w * h) { idx -> base.getPixel(idx % w, idx / w) }

        // Incoming white aim ray to crosshair + crosshair + cue-deflection stub + short white object stub at -8 deg
        drawSeg(px, w, h, cueCenter + aimDir * (r + 2f), ghostCenter, ColorMath.argb(248, 248, 250))
        drawSeg(px, w, h, ghostCenter - Pt(7f, 0f), ghostCenter + Pt(7f, 0f), ColorMath.argb(248, 248, 250))
        drawSeg(px, w, h, ghostCenter - Pt(0f, 7f), ghostCenter + Pt(0f, 7f), ColorMath.argb(248, 248, 250))
        drawThinSeg(px, w, h, ghostCenter + expectedCueDeflect * (r * 0.55f), ghostCenter + expectedCueDeflect * (r * 2.2f), ColorMath.argb(250, 250, 252))
        drawThinSeg(px, w, h, targetCenter + trueObjDir * (r + 1.5f), targetCenter + trueObjDir * (r * 3.1f), ColorMath.argb(250, 250, 252))

        // Composite translucent yellow overlay (alpha=95) slightly stale along -22 deg (simulating tiny aim nudge)
        val staleEnd = ghostCenter + aimDir * 140f
        val steps = (ghostCenter.distanceTo(staleEnd) * 2f).roundToInt().coerceAtLeast(1)
        val alpha = 95f / 255f
        val visited = HashSet<Int>()
        for (i in 0..steps) {
            val t = i.toFloat() / steps
            val x = (ghostCenter.x + (staleEnd.x - ghostCenter.x) * t).roundToInt()
            val y = (ghostCenter.y + (staleEnd.y - ghostCenter.y) * t).roundToInt()
            for (dy in -1..1) {
                for (dx in -1..1) {
                    val qx = x + dx
                    val qy = y + dy
                    if (qx in 0 until w && qy in 0 until h) {
                        val idx = qy * w + qx
                        if (visited.add(idx)) {
                            val b = px[idx]
                            val rr = (ColorMath.red(b) * (1f - alpha) + 255f * alpha).roundToInt().coerceIn(0, 255)
                            val gg = (ColorMath.green(b) * (1f - alpha) + 224f * alpha).roundToInt().coerceIn(0, 255)
                            val bb = (ColorMath.blue(b) * (1f - alpha) + 102f * alpha).roundToInt().coerceIn(0, 255)
                            px[idx] = ColorMath.argb(rr, gg, bb)
                        }
                    }
                }
            }
        }

        val buf = ArrayPixelBuffer(w, h, px)
        val table = tableDetector.buildCalibratedTable(buf, TableCorners.PHONE_1600x720_PRESET)
        val pockets = TablePocketMapper.pocketsFromTable(table)

        val hitBall = localContactDetector.findContactAlongRay(
            buffer = buf,
            table = table,
            rayOrigin = cueCenter,
            rayDir = aimDir,
            cueRadius = r,
            suggestedEndPoint = ghostCenter
        )
        assertNotNull(hitBall)
        val obs = hitBall!!.observedObjectDirection
        assertNotNull("Expected observedObjectDirection locked onto -8 deg white stub despite alpha=95 overlay", obs)

        val liveAim = DetectedAimLine(
            cueOrigin = cueCenter,
            cueRadius = r,
            direction = aimDir,
            angleDeg = ((aimRad * 180.0 / PI).toFloat() + 360f) % 360f,
            lineEndPoint = ghostCenter,
            lineLengthPx = cueCenter.distanceTo(ghostCenter),
            forwardScore = 0.9f,
            stickScore = 0.8f,
            confidence = 0.95f
        )
        val traj = TrajectoryCalculator().calculateTwoStage(table, pockets, liveAim, hitBall)
        val guide = traj.shotGuides.first()
        val objDeg = atan2(guide.objectBallDirection.y.toDouble(), guide.objectBallDirection.x.toDouble()) * 180.0 / PI
        val errObj = abs(objDeg - trueObjDeg)
        assertTrue("Expected object ball trajectory locked near -8.0 deg (not head-on -22.8 deg), got $objDeg", errObj <= 3.0)
        val cueDeflectDir = (guide.cushionBouncePoints[1] - guide.cushionBouncePoints[0]).normalized()
        assertTrue(
            "Expected cue deflection aligned near -98 deg, got $cueDeflectDir",
            cueDeflectDir.dot(expectedCueDeflect) >= 0.95f
        )
    }

    @Test
    fun `C13 detects first clustered striped purple ball near right cushion on red felt and locks 90 deg stub`() {
        val w = 1600
        val h = 720
        val bounds = TableCorners.PHONE_1600x720_PRESET.toBounds()
        val r = 16f
        val cueCenter = Pt(1235f, 224f)
        val aimRad = Math.toRadians(73.0)
        val aimDir = Pt(cos(aimRad).toFloat(), sin(aimRad).toFloat()).normalized()
        val ghostCenter = cueCenter + aimDir * 78f
        val trueObjDir = Pt(0f, 1f) // Straight down (+90 deg) along the right cushion
        val target12Center = ghostCenter + trueObjDir * (r * 2f)
        // Touching brown cluster neighbor beside target #12 + decoy ball deeper on the bank path
        val touchingBrown7 = Pt(target12Center.x - r * 2.02f, target12Center.y - r * 0.65f)
        val touchingRailNeighbor = Pt(target12Center.x - r * 0.25f, target12Center.y + r * 2.05f)
        val deepPurpleDecoy = Pt(1040f, 470f)

        val redFelt = ColorMath.argb(168, 30, 24)
        val base = SamplePoolScenes.buildJvmPoolScene(
            width = w,
            height = h,
            tableBounds = bounds,
            feltColor = redFelt,
            drawAimingLine = false,
            drawCueStick = false,
            balls = listOf(
                SamplePoolScenes.JvmBallSpec(cueCenter, r, ColorMath.argb(246, 248, 250)),
                SamplePoolScenes.JvmBallSpec(target12Center, r, ColorMath.argb(122, 46, 174), isStripe = true, hasNumberDisc = true),
                SamplePoolScenes.JvmBallSpec(touchingBrown7, r, ColorMath.argb(98, 36, 18)),
                SamplePoolScenes.JvmBallSpec(touchingRailNeighbor, r, ColorMath.argb(24, 152, 58), isStripe = true, hasNumberDisc = true),
                SamplePoolScenes.JvmBallSpec(deepPurpleDecoy, r, ColorMath.argb(122, 46, 174))
            )
        )
        val px = IntArray(w * h) { idx -> base.getPixel(idx % w, idx / w) }
        drawSeg(px, w, h, cueCenter + aimDir * (r + 2f), ghostCenter, ColorMath.argb(248, 248, 250))
        drawSeg(px, w, h, ghostCenter - Pt(6f, 0f), ghostCenter + Pt(6f, 0f), ColorMath.argb(248, 248, 250))
        drawSeg(px, w, h, ghostCenter - Pt(0f, 6f), ghostCenter + Pt(0f, 6f), ColorMath.argb(248, 248, 250))
        // White +90 deg stub exiting target #12 near right cushion
        drawThinSeg(
            px, w, h,
            target12Center + trueObjDir * (r + 1.5f),
            target12Center + trueObjDir * (r * 2.4f),
            ColorMath.argb(250, 250, 252)
        )

        val buf = ArrayPixelBuffer(w, h, px)
        val table = tableDetector.buildCalibratedTable(buf, TableCorners.PHONE_1600x720_PRESET)
        val pockets = TablePocketMapper.pocketsFromTable(table)

        val hitBall = localContactDetector.findContactAlongRay(
            buffer = buf,
            table = table,
            rayOrigin = cueCenter,
            rayDir = aimDir,
            cueRadius = r,
            suggestedEndPoint = ghostCenter
        )
        assertNotNull("Expected first clustered ball near right cushion detected on Leg 0", hitBall)
        assertTrue(
            "Expected target #12 near (${target12Center.x}, ${target12Center.y}), got ${hitBall!!.center}",
            hitBall.center.distanceTo(target12Center) <= r * 0.65f
        )

        val liveAim = DetectedAimLine(
            cueOrigin = cueCenter,
            cueRadius = r,
            direction = aimDir,
            angleDeg = 73f,
            lineEndPoint = ghostCenter,
            lineLengthPx = cueCenter.distanceTo(ghostCenter),
            forwardScore = 0.9f,
            stickScore = 0.8f,
            confidence = 0.95f
        )
        val traj = TrajectoryCalculator().calculateTwoStage(table, pockets, liveAim, hitBall)
        val guide = traj.shotGuides.first()
        assertEquals("Expected direct Leg 0 contact without bouncing past cluster", 2, guide.cueImpactPath.size)
        assertTrue(
            "Expected vertical ~90 deg object path, got ${guide.objectBallDirection}",
            guide.objectBallDirection.dot(trueObjDir) >= 0.94f
        )
    }

    @Test
    fun `C14 detects striped brown ball 15 on red felt during post-cushion bank even under cyan overlay`() {
        val w = 1600
        val h = 720
        val bounds = TableCorners.PHONE_1600x720_PRESET.toBounds()
        val r = 16f
        val cueCenter = Pt(1180f, 358f)
        val aimRad = Math.toRadians(171.5)
        val aimDir = Pt(cos(aimRad).toFloat(), sin(aimRad).toFloat()).normalized()
        val redFelt = ColorMath.argb(165, 22, 16)

        val baseSetup = SamplePoolScenes.buildJvmPoolScene(
            width = w,
            height = h,
            tableBounds = bounds,
            feltColor = redFelt,
            drawAimingLine = false,
            drawCueStick = false
        )
        val table = tableDetector.buildCalibratedTable(baseSetup, TableCorners.PHONE_1600x720_PRESET)
        val pockets = TablePocketMapper.pocketsFromTable(table)

        // Compute exact left-cushion bounce point and place striped brown #15 along Leg 1
        val liveAim = DetectedAimLine(
            cueOrigin = cueCenter,
            cueRadius = r,
            direction = aimDir,
            angleDeg = 171.5f,
            lineEndPoint = Pt(bounds.left + table.cushionInsetPx + r, 466f),
            lineLengthPx = 800f,
            forwardScore = 0.9f,
            stickScore = 0.8f,
            confidence = 0.95f
        )
        val openBank = TrajectoryCalculator().calculateTwoStage(table, pockets, liveAim, null)
        assertTrue("Expected left cushion bounce path", openBank.liveAimCushionPath.size >= 3)
        val bouncePt = openBank.liveAimCushionPath[1]
        val leg1Dir = (openBank.liveAimCushionPath[2] - bouncePt).normalized()
        val brown15Center = bouncePt + leg1Dir * 175f

        val fullScene = SamplePoolScenes.buildJvmPoolScene(
            width = w,
            height = h,
            tableBounds = bounds,
            feltColor = redFelt,
            drawAimingLine = false,
            drawCueStick = false,
            balls = listOf(
                SamplePoolScenes.JvmBallSpec(cueCenter, r, ColorMath.argb(246, 248, 250)),
                SamplePoolScenes.JvmBallSpec(brown15Center, r, ColorMath.argb(96, 36, 18), isStripe = true, hasNumberDisc = true)
            )
        )
        val px = IntArray(w * h) { idx -> fullScene.getPixel(idx % w, idx / w) }
        drawSeg(px, w, h, cueCenter + aimDir * (r + 2f), bouncePt, ColorMath.argb(248, 248, 250))

        val buf = ArrayPixelBuffer(w, h, px)
        val stalePrevOverlay = FrameAnalysisResult(
            timestampMs = 0L,
            frameWidth = w,
            frameHeight = h,
            liveAimCushionPath = openBank.liveAimCushionPath,
            isLiveAimActive = true
        )
        val hitBall = localContactDetector.findContactAlongRay(
            buffer = buf,
            table = table,
            rayOrigin = cueCenter,
            rayDir = aimDir,
            cueRadius = r,
            suggestedEndPoint = bouncePt,
            previousOverlayResult = stalePrevOverlay
        )
        assertNotNull("Expected striped brown #15 detected on red felt post-bank leg", hitBall)
        assertTrue(
            "Expected center near #15 (${brown15Center.x}, ${brown15Center.y}), got ${hitBall!!.center}",
            hitBall.center.distanceTo(brown15Center) <= r * 0.75f
        )

        val bankHitTraj = TrajectoryCalculator().calculateTwoStage(table, pockets, liveAim, hitBall)
        assertTrue("Expected bank trajectory stopped cleanly at #15", bankHitTraj.localContactDetected)
        val guide = bankHitTraj.shotGuides.first()
        assertEquals("Expected incoming path to stop at bounce -> ghost #15", 3, guide.cueImpactPath.size)
        assertTrue("Expected ghost ball before #15", guide.ghostBallCenter.distanceTo(brown15Center) <= r * 2.3f)
    }

    @Test
    fun `C15 selects earliest physically intersected ball inside touching cluster even when second ball has higher surround`() {
        val w = 640
        val h = 320
        val bounds = RectBounds(90f, 52f, 550f, 272f)
        val r = 12f
        val cueCenter = Pt(170f, 160f)
        val dir = Pt(1f, 0f)
        val firstBall = Pt(310f, 166f)
        // Second ball sits directly touching behind firstBall inside the 2.85R search box
        val secondBall = Pt(310f + r * 2.04f, 160f)

        val base = SamplePoolScenes.buildJvmPoolScene(
            width = w,
            height = h,
            tableBounds = bounds,
            feltColor = ColorMath.argb(165, 22, 16),
            drawAimingLine = false,
            drawCueStick = false,
            balls = listOf(
                SamplePoolScenes.JvmBallSpec(cueCenter, r, ColorMath.argb(246, 248, 250)),
                SamplePoolScenes.JvmBallSpec(firstBall, r, ColorMath.argb(122, 46, 174), isStripe = true, hasNumberDisc = true),
                SamplePoolScenes.JvmBallSpec(secondBall, r, ColorMath.argb(24, 152, 58))
            )
        )
        val px = IntArray(w * h) { idx -> base.getPixel(idx % w, idx / w) }
        drawSeg(px, w, h, Pt(cueCenter.x + r + 2f, cueCenter.y), Pt(firstBall.x - r * 1.4f, cueCenter.y), ColorMath.argb(248, 248, 250))

        val buf = ArrayPixelBuffer(w, h, px)
        val table = tableDetector.detect(buf, smooth = false)
        assertTrue(table.isValid)

        val hitBall = localContactDetector.findContactAlongRay(
            buffer = buf,
            table = table,
            rayOrigin = cueCenter,
            rayDir = dir,
            cueRadius = r
        )
        assertNotNull("Expected first ball in cluster detected", hitBall)
        assertTrue(
            "Expected earliest ball (${firstBall.x}, ${firstBall.y}) over trailing ball, got ${hitBall!!.center}",
            hitBall.center.distanceTo(firstBall) <= r * 0.70f
        )
    }

    @Test
    fun `C16 open shot with white glove on cue rim and hollow cushion reticle returns null without false HIT`() {
        val w = 1600
        val h = 720
        val bounds = TableCorners.PHONE_1600x720_PRESET.toBounds()
        val r = 16f
        val cueCenter = Pt(692f, 273f)
        val aimRad = Math.toRadians(47.6)
        val aimDir = Pt(cos(aimRad).toFloat(), sin(aimRad).toFloat()).normalized()
        val cushionReticle = Pt(1034f, 646f)

        val base = SamplePoolScenes.buildJvmPoolScene(
            width = w,
            height = h,
            tableBounds = bounds,
            drawAimingLine = false,
            drawCueStick = false,
            balls = listOf(
                SamplePoolScenes.JvmBallSpec(cueCenter, r, ColorMath.argb(246, 248, 250)),
                SamplePoolScenes.JvmBallSpec(Pt(352f, 267f), r, ColorMath.argb(18, 20, 24)),
                SamplePoolScenes.JvmBallSpec(Pt(570f, 275f), r, ColorMath.argb(228, 108, 24)),
                SamplePoolScenes.JvmBallSpec(Pt(429f, 480f), r, ColorMath.argb(122, 46, 174), isStripe = true, hasNumberDisc = true),
                SamplePoolScenes.JvmBallSpec(Pt(659f, 551f), r, ColorMath.argb(24, 148, 52)),
                SamplePoolScenes.JvmBallSpec(Pt(663f, 614f), r, ColorMath.argb(28, 92, 212)),
                SamplePoolScenes.JvmBallSpec(Pt(1180f, 310f), r, ColorMath.argb(28, 92, 212), isStripe = true, hasNumberDisc = true),
                SamplePoolScenes.JvmBallSpec(Pt(1290f, 520f), r, ColorMath.argb(238, 198, 26), isStripe = true, hasNumberDisc = true)
            )
        )
        val px = IntArray(w * h) { idx -> base.getPixel(idx % w, idx / w) }

        // White + gray-shaded glove overlapping cue ball bottom-right rim along the aiming ray + dark finger seams
        val gloveCenter = cueCenter + aimDir * (r * 1.45f)
        for (dy in -15..15) {
            for (dx in -15..15) {
                val distSq = dx * dx * 0.88f + dy * dy * 1.05f
                if (distSq <= 185f) {
                    val gx = (gloveCenter.x + dx).roundToInt()
                    val gy = (gloveCenter.y + dy).roundToInt()
                    if (gx in 0 until w && gy in 0 until h) {
                        px[gy * w + gx] = if (distSq > 130f) {
                            ColorMath.argb(145, 150, 156)
                        } else {
                            ColorMath.argb(238, 241, 244)
                        }
                    }
                }
            }
        }
        drawSeg(px, w, h, gloveCenter + Pt(-8f, -10f), gloveCenter + Pt(6f, 8f), ColorMath.argb(36, 40, 44))

        // White aiming line into hollow black-outlined cushion reticle near bottom cushion
        drawSeg(px, w, h, cueCenter + aimDir * (r + 3f), cushionReticle, ColorMath.argb(250, 250, 252))
        val steps = 72
        for (i in 0 until steps) {
            val a = 2.0 * PI * i / steps
            val rx = (cushionReticle.x + cos(a).toFloat() * r * 0.96f).roundToInt()
            val ry = (cushionReticle.y + sin(a).toFloat() * r * 0.96f).roundToInt()
            for (dy in -2..2) {
                for (dx in -2..2) {
                    val qx = rx + dx
                    val qy = ry + dy
                    if (qx in 0 until w && qy in 0 until h) {
                        px[qy * w + qx] = if (abs(dx) + abs(dy) <= 1) ColorMath.argb(248, 249, 251) else ColorMath.argb(18, 22, 26)
                    }
                }
            }
        }

        val buf = ArrayPixelBuffer(w, h, px)
        val table = tableDetector.buildCalibratedTable(buf, TableCorners.PHONE_1600x720_PRESET)
        assertTrue(table.isValid)

        val contact = localContactDetector.findContactAlongRay(
            buffer = buf,
            table = table,
            rayOrigin = cueCenter,
            rayDir = aimDir,
            cueRadius = r,
            suggestedEndPoint = cushionReticle
        )
        assertNull("Expected NO false HIT on open shot with white glove or hollow cushion reticle, got $contact", contact)
    }

    @Test
    fun `C17 open cushion bank with felt watermark and previous yellow overlay dot returns null`() {
        val w = 1600
        val h = 720
        val bounds = TableCorners.PHONE_1600x720_PRESET.toBounds()
        val r = 16f
        val cueCenter = Pt(815f, 408f)
        val aimRad = Math.toRadians(176.2)
        val aimDir = Pt(cos(aimRad).toFloat(), sin(aimRad).toFloat()).normalized()
        val leftReticle = Pt(341f, 376f)

        val base = SamplePoolScenes.buildJvmPoolScene(
            width = w,
            height = h,
            tableBounds = bounds,
            feltColor = ColorMath.argb(46, 138, 186),
            drawAimingLine = false,
            drawCueStick = false,
            balls = listOf(
                SamplePoolScenes.JvmBallSpec(cueCenter, r, ColorMath.argb(246, 248, 250)),
                SamplePoolScenes.JvmBallSpec(Pt(874f, 224f), r, ColorMath.argb(215, 36, 40))
            )
        )
        val px = IntArray(w * h) { idx -> base.getPixel(idx % w, idx / w) }

        // "8 POOL" subtle dark-teal watermark patches on felt directly along the ray path
        drawSeg(px, w, h, Pt(660f, 385f), Pt(740f, 405f), ColorMath.argb(35, 112, 152))
        drawSeg(px, w, h, Pt(660f, 408f), Pt(740f, 388f), ColorMath.argb(35, 112, 152))

        // White aiming line into left cushion reticle + small translucent yellow tip artifact from prior frame
        drawSeg(px, w, h, cueCenter + aimDir * (r + 3f), leftReticle, ColorMath.argb(248, 248, 250))
        for (dy in -3..3) {
            for (dx in -3..3) {
                if (dx * dx + dy * dy <= 9) {
                    val qx = (leftReticle.x + dx).roundToInt().coerceIn(0, w - 1)
                    val qy = (leftReticle.y + dy).roundToInt().coerceIn(0, h - 1)
                    px[qy * w + qx] = ColorMath.argb(255, 209, 64)
                }
            }
        }

        val buf = ArrayPixelBuffer(w, h, px)
        val table = tableDetector.buildCalibratedTable(buf, TableCorners.PHONE_1600x720_PRESET)
        assertTrue(table.isValid)

        val prevOverlay = FrameAnalysisResult(
            timestampMs = 0L,
            frameWidth = w,
            frameHeight = h,
            liveAimCushionPath = listOf(cueCenter, leftReticle, Pt(1280f, 326f)),
            isLiveAimActive = true
        )
        val contact = localContactDetector.findContactAlongRay(
            buffer = buf,
            table = table,
            rayOrigin = cueCenter,
            rayDir = aimDir,
            cueRadius = r,
            suggestedEndPoint = leftReticle,
            previousOverlayResult = prevOverlay,
            maxSearchBounces = 1
        )
        assertNull("Expected NO false yellow contact near reticle/watermark on open bank shot, got $contact", contact)
    }

    @Test
    fun `C18 ignores beveled bottom cushion shadow wood rail hollow reticle and glove while keeping real rail-ball hit`() {
        val w = 1600
        val h = 720
        val bounds = TableCorners.PHONE_1600x720_PRESET.toBounds()
        val r = 16f
        val bevelDepth = 14f
        val cueCenter = Pt(826f, 407f)
        val aimRad = Math.toRadians(122.5)
        val aimDir = Pt(cos(aimRad).toFloat(), sin(aimRad).toFloat()).normalized()
        val wallY = bounds.bottom - bevelDepth - r
        val tWall = (wallY - cueCenter.y) / aimDir.y
        val cushionReticle = cueCenter + aimDir * tWall

        // Place a real purple ball #4 touching right against the beveled top cushion on upper-right quadrant
        val topRailBall = Pt(1050f, bounds.top + bevelDepth + r * 1.05f)

        val feltColor = ColorMath.argb(38, 126, 178)
        val base = SamplePoolScenes.buildJvmPoolScene(
            width = w,
            height = h,
            tableBounds = bounds,
            feltColor = feltColor,
            drawAimingLine = false,
            drawCueStick = false,
            balls = listOf(
                SamplePoolScenes.JvmBallSpec(cueCenter, r, ColorMath.argb(246, 248, 250)),
                SamplePoolScenes.JvmBallSpec(topRailBall, r, ColorMath.argb(118, 42, 168)),
                // Decoy solid #5 near left rail (must NOT get hit by open bottom cushion shot)
                SamplePoolScenes.JvmBallSpec(Pt(370f, 515f), r, ColorMath.argb(228, 108, 24))
            )
        )
        val px = IntArray(w * h) { idx -> base.getPixel(idx % w, idx / w) }

        // 1. Draw outer red mahogany wood rails (22px around bounds) and sloped bright-cyan cushion bevels + dark underside lip
        val l = bounds.left.roundToInt()
        val t = bounds.top.roundToInt()
        val ri = bounds.right.roundToInt()
        val b = bounds.bottom.roundToInt()
        val railOuter = 22
        val woodDark = ColorMath.argb(128, 26, 18)
        val woodMid = ColorMath.argb(156, 36, 24)
        for (y in (t - railOuter).coerceAtLeast(0) until (b + railOuter).coerceAtMost(h)) {
            for (x in (l - railOuter).coerceAtLeast(0) until (ri + railOuter).coerceAtMost(w)) {
                val insideBounds = x in l until ri && y in t until b
                if (!insideBounds) {
                    val distEdge = minOf(
                        if (x < l) l - x else if (x >= ri) x - ri + 1 else 999,
                        if (y < t) t - y else if (y >= b) y - b + 1 else 999
                    )
                    px[y * w + x] = if (distEdge < 6) woodDark else woodMid
                } else {
                    val dLeft = x - l
                    val dRight = ri - 1 - x
                    val dTop = y - t
                    val dBot = b - 1 - y
                    val dEdge = minOf(dLeft, dRight, dTop, dBot)
                    if (dEdge < bevelDepth.roundToInt()) {
                        // Sloped bright cushion highlight + 3px dark rail underside shadow at inner nose
                        val noseStart = bevelDepth.roundToInt() - 3
                        px[y * w + x] = when {
                            dEdge >= noseStart -> ColorMath.argb(16, 56, 86)
                            dEdge >= noseStart - 3 -> ColorMath.argb(58, 166, 218)
                            else -> ColorMath.argb(34, 122, 174)
                        }
                    }
                }
            }
        }

        // 2. Redraw cue ball & topRailBall cleanly on top of felt (keep balls crisp) with white+gray glove on cue bottom-right rim
        val gloveCenter = cueCenter + Pt(11f, 8f)
        for (dy in -14..14) {
            for (dx in -14..14) {
                val distSq = dx * dx * 0.85f + dy * dy * 1.1f
                if (distSq <= 165f) {
                    val gx = (gloveCenter.x + dx).roundToInt()
                    val gy = (gloveCenter.y + dy).roundToInt()
                    if (gx in 0 until w && gy in 0 until h) {
                        px[gy * w + gx] = if (distSq > 118f) ColorMath.argb(148, 152, 158) else ColorMath.argb(238, 240, 244)
                    }
                }
            }
        }

        // 3. White aiming line down-left (+122.5 deg) into hollow black-outlined reticle right on beveled bottom cushion
        drawSeg(px, w, h, cueCenter + aimDir * (r + 3f), cushionReticle, ColorMath.argb(248, 249, 251))
        for (i in 0 until 72) {
            val a = 2.0 * PI * i / 72
            val rx = (cushionReticle.x + cos(a).toFloat() * r * 0.96f).roundToInt()
            val ry = (cushionReticle.y + sin(a).toFloat() * r * 0.96f).roundToInt()
            for (dy in -2..2) {
                for (dx in -2..2) {
                    val qx = rx + dx
                    val qy = ry + dy
                    if (qx in 0 until w && qy in 0 until h) {
                        px[qy * w + qx] = if (abs(dx) + abs(dy) <= 1) ColorMath.argb(248, 249, 251) else ColorMath.argb(18, 22, 26)
                    }
                }
            }
        }

        val buf = ArrayPixelBuffer(w, h, px)
        val autoTable = tableDetector.detect(buf, smooth = false)
        val lockedTable = tableDetector.buildCalibratedTable(buf, TableCorners.PHONE_1600x720_PRESET)

        for ((label, table) in listOf("AUTO_DETECT" to autoTable, "PHONE_SCREEN_LOCK" to lockedTable)) {
            assertTrue("$label table must be valid", table.isValid)
            assertTrue(
                "$label expected cushionInsetPx >= 8f on beveled cushion table, got ${table.cushionInsetPx}",
                table.cushionInsetPx >= 8f
            )

            val contact = localContactDetector.findContactAlongRay(
                buffer = buf,
                table = table,
                rayOrigin = cueCenter,
                rayDir = aimDir,
                cueRadius = r,
                suggestedEndPoint = cushionReticle,
                maxSearchBounces = 1
            )
            assertNull(
                "$label expected NO false HIT on beveled bottom cushion / hollow reticle / glove, got $contact",
                contact
            )

            val pockets = TablePocketMapper.pocketsFromTable(table)
            val liveAim = DetectedAimLine(
                cueOrigin = cueCenter,
                cueRadius = r,
                direction = aimDir,
                angleDeg = 122.5f,
                lineEndPoint = cushionReticle,
                lineLengthPx = cueCenter.distanceTo(cushionReticle),
                forwardScore = 0.92f,
                stickScore = 0.85f,
                confidence = 0.95f
            )
            val traj = TrajectoryCalculator().calculateTwoStage(table, pockets, liveAim, null)
            assertTrue("$label open cushion shot must have localContactDetected = false", !traj.localContactDetected)
            assertTrue("$label open cushion shot must have empty shotGuides", traj.shotGuides.isEmpty())
            assertTrue("$label expected clean bank reflection path", traj.liveAimCushionPath.size >= 3)
            val leg1Dir = (traj.liveAimCushionPath[2] - traj.liveAimCushionPath[1]).normalized()
            val reflectDeg = (atan2(leg1Dir.y.toDouble(), leg1Dir.x.toDouble()) * 180.0 / PI).toFloat()
            val reflectErr = abs(reflectDeg - (-122.5f)).let { minOf(it, 360f - it) }
            assertTrue(
                "$label expected clean up-left reflection near -122.5 deg, got $reflectDeg",
                reflectErr <= 3.5f
            )

            // Verify real ball touching the beveled top cushion STILL detects cleanly!
            val probeOrigin = Pt(970f, 270f)
            val probeDir = (topRailBall - probeOrigin).normalized()
            val realHit = localContactDetector.findContactAlongRay(
                buffer = buf,
                table = table,
                rayOrigin = probeOrigin,
                rayDir = probeDir,
                cueRadius = r,
                maxSearchBounces = 0
            )
            assertNotNull("$label expected real ball touching beveled top rail to still be detected", realHit)
            assertTrue(
                "$label expected center near topRailBall (${topRailBall.x}, ${topRailBall.y}), got ${realHit!!.center}",
                realHit.center.distanceTo(topRailBall) <= r * 0.70f
            )
        }
    }

    @Test
    fun `C19 lineEndpointOnly inspects strictly aiming line tip ignoring bounce legs and unreached balls`() {
        val w = 1600
        val h = 720
        val bounds = TableCorners.PHONE_1600x720_PRESET.toBounds()
        val r = 16f
        val cueCenter = Pt(700f, 360f)
        val aimRad = Math.toRadians(55.0)
        val aimDir = Pt(cos(aimRad).toFloat(), sin(aimRad).toFloat()).normalized()
        val wallY = bounds.bottom - r * 0.96f
        val tWall = (wallY - cueCenter.y) / aimDir.y
        val wallTip = cueCenter + aimDir * tWall
        val bounceDir = Pt(aimDir.x, -aimDir.y).normalized()
        val bounceLegBall = wallTip + bounceDir * 150f

        // 1. Wall shot with a colored ball along bounce leg: lineEndpointOnly must return null (no bounce scan)
        val wallScene = SamplePoolScenes.buildJvmPoolScene(
            width = w,
            height = h,
            tableBounds = bounds,
            drawAimingLine = false,
            drawCueStick = false,
            balls = listOf(
                SamplePoolScenes.JvmBallSpec(cueCenter, r, ColorMath.argb(246, 248, 250)),
                SamplePoolScenes.JvmBallSpec(bounceLegBall, r, ColorMath.argb(215, 36, 40))
            )
        )
        val pxWall = IntArray(w * h) { idx -> wallScene.getPixel(idx % w, idx / w) }
        drawSeg(pxWall, w, h, cueCenter + aimDir * (r + 3f), wallTip, ColorMath.argb(248, 248, 250))
        val bufWall = ArrayPixelBuffer(w, h, pxWall)
        val tableWall = tableDetector.buildCalibratedTable(bufWall, TableCorners.PHONE_1600x720_PRESET)
        assertTrue(tableWall.isValid)

        val wallContact = localContactDetector.findContactAlongRay(
            buffer = bufWall,
            table = tableWall,
            rayOrigin = cueCenter,
            rayDir = aimDir,
            cueRadius = r,
            suggestedEndPoint = wallTip,
            maxSearchBounces = 0,
            lineEndpointOnly = true
        )
        assertNull("Expected wall-ending line to skip bounce-leg scanning in lineEndpointOnly mode", wallContact)

        // 2. Ray with a ball at +260px along felt, tested first with early mid-felt tip (+120px) and then ball tip
        val horizDir = Pt(1f, 0f)
        val targetBall = cueCenter + horizDir * 260f
        val feltScene = SamplePoolScenes.buildJvmPoolScene(
            width = w,
            height = h,
            tableBounds = bounds,
            drawAimingLine = false,
            drawCueStick = false,
            balls = listOf(
                SamplePoolScenes.JvmBallSpec(cueCenter, r, ColorMath.argb(246, 248, 250)),
                SamplePoolScenes.JvmBallSpec(targetBall, r, ColorMath.argb(24, 148, 52))
            )
        )
        val pxFelt = IntArray(w * h) { idx -> feltScene.getPixel(idx % w, idx / w) }
        val earlyTip = cueCenter + horizDir * 120f
        val ballTip = targetBall - horizDir * (r * 1.35f)
        drawSeg(pxFelt, w, h, cueCenter + horizDir * (r + 3f), earlyTip, ColorMath.argb(248, 248, 250))
        val bufEarly = ArrayPixelBuffer(w, h, pxFelt)

        val earlyContact = localContactDetector.findContactAlongRay(
            buffer = bufEarly,
            table = tableWall,
            rayOrigin = cueCenter,
            rayDir = horizDir,
            cueRadius = r,
            suggestedEndPoint = earlyTip,
            maxSearchBounces = 0,
            lineEndpointOnly = true
        )
        assertNull("Expected early mid-felt endpoint NOT to walk corridor down to unreached ball", earlyContact)

        drawSeg(pxFelt, w, h, earlyTip, ballTip, ColorMath.argb(248, 248, 250))
        val bufHit = ArrayPixelBuffer(w, h, pxFelt)
        val directContact = localContactDetector.findContactAlongRay(
            buffer = bufHit,
            table = tableWall,
            rayOrigin = cueCenter,
            rayDir = horizDir,
            cueRadius = r,
            suggestedEndPoint = ballTip,
            maxSearchBounces = 0,
            lineEndpointOnly = true
        )
        assertNotNull("Expected direct ball-ending line to detect target ball at tip", directContact)
        assertTrue(
            "Expected center near (${targetBall.x}, ${targetBall.y}), got ${directContact!!.center}",
            directContact.center.distanceTo(targetBall) <= r * 0.65f
        )
    }

    @Test
    fun `C20 rejects hollow cushion reticle with inner-rim endpoint and yellow overlay dot on beveled rail`() {
        val w = 1600
        val h = 720
        val bounds = TableCorners.PHONE_1600x720_PRESET.toBounds()
        val r = 16f
        val bevelDepth = 16f
        val cueCenter = Pt(870f, 575f)
        val aimRad = Math.toRadians(36.0)
        val aimDir = Pt(cos(aimRad).toFloat(), sin(aimRad).toFloat()).normalized()
        val wallY = bounds.bottom - bevelDepth - r
        val tWall = (wallY - cueCenter.y) / aimDir.y
        val reticleCenter = cueCenter + aimDir * tWall
        // Real AimLineDetector stops ~1R before reticle center at its inner rim!
        val innerRimTip = reticleCenter - aimDir * r

        val feltColor = ColorMath.argb(38, 126, 178)
        val realRailBall = Pt(510f, bounds.bottom - bevelDepth - r * 1.04f)
        val base = SamplePoolScenes.buildJvmPoolScene(
            width = w,
            height = h,
            tableBounds = bounds,
            feltColor = feltColor,
            drawAimingLine = false,
            drawCueStick = false,
            balls = listOf(
                SamplePoolScenes.JvmBallSpec(cueCenter, r, ColorMath.argb(246, 248, 250)),
                SamplePoolScenes.JvmBallSpec(realRailBall, r, ColorMath.argb(28, 92, 212), isStripe = true, hasNumberDisc = true)
            )
        )
        val px = IntArray(w * h) { idx -> base.getPixel(idx % w, idx / w) }

        // Draw mahogany wood rails + sloped bright cyan bevel + dark inner nose shadow around bounds
        val l = bounds.left.roundToInt()
        val t = bounds.top.roundToInt()
        val ri = bounds.right.roundToInt()
        val b = bounds.bottom.roundToInt()
        val railOuter = 24
        for (y in (t - railOuter).coerceAtLeast(0) until (b + railOuter).coerceAtMost(h)) {
            for (x in (l - railOuter).coerceAtLeast(0) until (ri + railOuter).coerceAtMost(w)) {
                val inside = x in l until ri && y in t until b
                if (!inside) {
                    px[y * w + x] = ColorMath.argb(148, 34, 22)
                } else {
                    val dEdge = minOf(x - l, ri - 1 - x, y - t, b - 1 - y)
                    if (dEdge < bevelDepth.roundToInt()) {
                        val noseStart = bevelDepth.roundToInt() - 3
                        px[y * w + x] = when {
                            dEdge >= noseStart -> ColorMath.argb(16, 56, 86)
                            dEdge >= noseStart - 3 -> ColorMath.argb(60, 168, 222)
                            else -> ColorMath.argb(34, 122, 174)
                        }
                    }
                }
            }
        }

        // White aiming line into hollow reticle centered at bottom cushion + thick black-and-white reticle rim
        drawSeg(px, w, h, cueCenter + aimDir * (r + 2f), reticleCenter, ColorMath.argb(250, 250, 252))
        for (i in 0 until 72) {
            val a = 2.0 * PI * i / 72
            val rx = (reticleCenter.x + cos(a).toFloat() * r * 0.96f).roundToInt()
            val ry = (reticleCenter.y + sin(a).toFloat() * r * 0.96f).roundToInt()
            for (dy in -2..2) {
                for (dx in -2..2) {
                    val qx = rx + dx
                    val qy = ry + dy
                    if (qx in 0 until w && qy in 0 until h) {
                        px[qy * w + qx] = if (abs(dx) + abs(dy) <= 1) ColorMath.argb(248, 249, 251) else ColorMath.argb(18, 22, 26)
                    }
                }
            }
        }
        // Simulate small yellow dot inside reticle from prior-frame overlay capture
        val dotPt = reticleCenter + Pt(4f, 1f)
        for (dy in -4..4) {
            for (dx in -4..4) {
                if (dx * dx + dy * dy <= 16) {
                    val qx = (dotPt.x + dx).roundToInt().coerceIn(0, w - 1)
                    val qy = (dotPt.y + dy).roundToInt().coerceIn(0, h - 1)
                    px[qy * w + qx] = ColorMath.argb(255, 209, 64)
                }
            }
        }

        val buf = ArrayPixelBuffer(w, h, px)
        val table = tableDetector.buildCalibratedTable(buf, TableCorners.PHONE_1600x720_PRESET)
        assertTrue(table.isValid)
        val pockets = TablePocketMapper.pocketsFromTable(table)

        val prevOverlay = FrameAnalysisResult(
            timestampMs = 0L,
            frameWidth = w,
            frameHeight = h,
            liveAimCushionPath = listOf(cueCenter, reticleCenter, Pt(1180f, 410f)),
            isLiveAimActive = true
        )

        for (endpointOnly in listOf(true, false)) {
            val contact = localContactDetector.findContactAlongRay(
                buffer = buf,
                table = table,
                rayOrigin = cueCenter,
                rayDir = aimDir,
                cueRadius = r,
                suggestedEndPoint = innerRimTip,
                previousOverlayResult = prevOverlay,
                maxSearchBounces = 0,
                lineEndpointOnly = endpointOnly
            )
            assertNull(
                "endpointOnly=$endpointOnly expected NO false ball hit on hollow cushion reticle / yellow dot, got $contact",
                contact
            )
        }

        val liveAim = DetectedAimLine(
            cueOrigin = cueCenter,
            cueRadius = r,
            direction = aimDir,
            angleDeg = 36f,
            lineEndPoint = innerRimTip,
            lineLengthPx = cueCenter.distanceTo(innerRimTip),
            forwardScore = 0.90f,
            stickScore = 0.85f,
            confidence = 0.94f
        )
        val traj = TrajectoryCalculator().calculateTwoStage(table, pockets, liveAim, null)
        assertTrue("Expected pure cushion shot with localContactDetected = false", !traj.localContactDetected)
        assertTrue("Expected empty shotGuides", traj.shotGuides.isEmpty())
        assertTrue("Expected clean blue cushion reflection >= 3 points", traj.liveAimCushionPath.size >= 3)

        // Confirm real striped ball resting on beveled bottom rail STILL detects accurately in lineEndpointOnly mode!
        val railCue = Pt(640f, 540f)
        val railDir = (realRailBall - railCue).normalized()
        val railGhost = realRailBall - railDir * (r * 2f)
        val railHit = localContactDetector.findContactAlongRay(
            buffer = buf,
            table = table,
            rayOrigin = railCue,
            rayDir = railDir,
            cueRadius = r,
            suggestedEndPoint = railGhost,
            maxSearchBounces = 0,
            lineEndpointOnly = true
        )
        assertNotNull("Expected real striped ball touching bottom rail to still detect in lineEndpointOnly", railHit)
        assertTrue(
            "Expected center near realRailBall (${realRailBall.x}, ${realRailBall.y}), got ${railHit!!.center}",
            railHit.center.distanceTo(realRailBall) <= r * 0.75f
        )
    }

    private fun drawSeg(pixels: IntArray, w: Int, h: Int, p1: Pt, p2: Pt, color: Int) {
        val steps = (p1.distanceTo(p2) * 2f).roundToInt().coerceAtLeast(1)
        for (i in 0..steps) {
            val t = i.toFloat() / steps
            val x = (p1.x + (p2.x - p1.x) * t).roundToInt()
            val y = (p1.y + (p2.y - p1.y) * t).roundToInt()
            for (dy in -1..1) {
                for (dx in -1..1) {
                    val px = x + dx
                    val py = y + dy
                    if (px in 0 until w && py in 0 until h) {
                        pixels[py * w + px] = color
                    }
                }
            }
        }
    }

    private fun drawThinSeg(pixels: IntArray, w: Int, h: Int, p1: Pt, p2: Pt, color: Int) {
        val steps = (p1.distanceTo(p2) * 3f).roundToInt().coerceAtLeast(1)
        for (i in 0..steps) {
            val t = i.toFloat() / steps
            val x = (p1.x + (p2.x - p1.x) * t).roundToInt()
            val y = (p1.y + (p2.y - p1.y) * t).roundToInt()
            if (x in 0 until w && y in 0 until h) {
                pixels[y * w + x] = color
            }
        }
    }
}
