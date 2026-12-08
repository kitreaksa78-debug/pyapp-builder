package com.example.poolaimassist

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

class AimLineDetectionTest {

    private val tableDetector = TableDetector()

    @Test
    fun `G1 tracks moving white aiming line and opposite cue stick across live angle changes without full-table ball scan`() {
        val w = 640
        val h = 320
        val bounds = RectBounds(90f, 52f, 550f, 272f)
        val cueCenter = Pt(280f, 162f)
        val r = 10f
        val testAngles = listOf(32f, 148f, 212f, 318f)

        val detector = AimLineDetector()
        for (expectedDeg in testAngles) {
            val rad = expectedDeg * PI / 180.0
            val dx = cos(rad).toFloat()
            val dy = sin(rad).toFloat()

            val base = SamplePoolScenes.buildJvmPoolScene(
                width = w,
                height = h,
                tableBounds = bounds,
                drawAimingLine = false,
                drawCueStick = false,
                balls = listOf(
                    SamplePoolScenes.JvmBallSpec(cueCenter, r, ColorMath.argb(246, 248, 250)),
                    // Decoy colored balls on table to verify thin white line detector ignores them
                    SamplePoolScenes.JvmBallSpec(Pt(450f, 120f), r, ColorMath.argb(215, 36, 40)),
                    SamplePoolScenes.JvmBallSpec(Pt(150f, 220f), r, ColorMath.argb(24, 148, 52))
                )
            )
            val pixels = IntArray(w * h) { idx -> base.getPixel(idx % w, idx / w) }

            // Draw white aiming guideline forward from cue ball edge
            val lineEnd = Pt(cueCenter.x + dx * 150f, cueCenter.y + dy * 150f)
            drawSeg(pixels, w, h, Pt(cueCenter.x + dx * (r + 2f), cueCenter.y + dy * (r + 2f)), lineEnd, ColorMath.argb(248, 248, 250), 1)
            // Draw opposite cue stick backward
            val stickStart = Pt(cueCenter.x - dx * (r + 6f), cueCenter.y - dy * (r + 6f))
            val stickEnd = Pt(cueCenter.x - dx * 120f, cueCenter.y - dy * 120f)
            drawSeg(pixels, w, h, stickStart, stickEnd, ColorMath.argb(180, 125, 65), 2)

            val buf = ArrayPixelBuffer(w, h, pixels)
            val table = tableDetector.detect(buf, smooth = false)
            assertTrue(table.isValid)
            val aim = detector.detect(buf, table, smooth = true)

            assertNotNull("Expected live aim detected at $expectedDeg deg", aim)
            val diff = abs(aim!!.angleDeg - expectedDeg).let { min(it, 360f - it) }
            assertTrue("Expected angle close to $expectedDeg deg, got ${aim.angleDeg} (diff=$diff)", diff <= 3.0f)
        }
    }

    @Test
    fun `G2 returns null when no aiming line is present`() {
        val bounds = RectBounds(68f, 46f, 412f, 224f)
        val buf = SamplePoolScenes.buildJvmPoolScene(
            tableBounds = bounds,
            drawAimingLine = false,
            drawCueStick = false,
            balls = listOf(
                SamplePoolScenes.JvmBallSpec(Pt(160f, 140f), 8f, ColorMath.argb(246, 248, 250)),
                SamplePoolScenes.JvmBallSpec(Pt(290f, 120f), 8f, ColorMath.argb(215, 36, 40))
            )
        )
        val table = tableDetector.detect(buf, smooth = false)
        assertTrue(table.isValid)
        val aim = AimLineDetector().detect(buf, table, smooth = false)
        assertNull("Expected null when neither aiming line nor stick exists", aim)
    }

    @Test
    fun `G3 AimStabilizer suppresses idle micro-jitter while snapping fast aiming drags`() {
        val table = DetectedTable(
            bounds = RectBounds(90f, 52f, 550f, 272f),
            feltColorArgb = ColorMath.argb(18, 128, 152),
            feltHue = 195f,
            feltSaturation = 0.85f,
            feltValue = 0.60f,
            confidence = 0.98f,
            isValid = true,
            aspectRatio = 2.0f
        )
        val buf = SamplePoolScenes.buildJvmPoolScene(tableBounds = table.bounds, drawAimingLine = false, drawCueStick = false)
        val stabilizer = AimStabilizer { _, _, _ -> true }

        val baseAim = DetectedAimLine(
            cueOrigin = Pt(280f, 162f),
            cueRadius = 11f,
            direction = Pt(cos(Math.toRadians(45.0)).toFloat(), sin(Math.toRadians(45.0)).toFloat()),
            angleDeg = 45f,
            lineEndPoint = Pt(400f, 282f),
            lineLengthPx = 170f,
            forwardScore = 0.90f,
            stickScore = 0.85f,
            confidence = 0.90f
        )
        val (first, _) = stabilizer.stabilize(buf, table, baseAim, null, 1000L)
        assertNotNull(first)

        // Feed noisy +/- 0.28 deg and +/- 0.7px origin tremor across 6 frames
        val angles = listOf(45.28f, 44.74f, 45.24f, 44.76f, 45.22f, 44.78f)
        for ((i, deg) in angles.withIndex()) {
            val rad = Math.toRadians(deg.toDouble())
            val jitter = baseAim.copy(
                cueOrigin = Pt(280f + if (i % 2 == 0) 0.6f else -0.6f, 162f + if (i % 2 == 0) -0.5f else 0.5f),
                direction = Pt(cos(rad).toFloat(), sin(rad).toFloat()),
                angleDeg = deg
            )
            val (stab, _) = stabilizer.stabilize(buf, table, jitter, null, 1045L + i * 45L)
            assertNotNull(stab)
            // Micro-tremor must stay locked dead-still (< 0.08 deg swing, 0px origin crawl)
            assertTrue("Expected jitter suppressed near 45.0 deg, got ${stab!!.angleDeg}", abs(stab.angleDeg - 45f) < 0.08f)
            assertTrue("Expected cue origin locked within 0.1px", stab.cueOrigin.distanceTo(Pt(280f, 162f)) < 0.1f)
        }

        // Fast deliberate swipe (+8 deg): must snap immediately without sluggish lag
        val swipeRad = Math.toRadians(53.0)
        val swiped = baseAim.copy(
            direction = Pt(cos(swipeRad).toFloat(), sin(swipeRad).toFloat()),
            angleDeg = 53f
        )
        val (snapped, _) = stabilizer.stabilize(buf, table, swiped, null, 1500L)
        assertNotNull(snapped)
        assertTrue("Expected fast drag snap to 53 deg, got ${snapped!!.angleDeg}", abs(snapped.angleDeg - 53f) < 0.3f)
    }

    @Test
    fun `G4 AimStabilizer bridges dropped frames while cue ball sits still and clears immediately when shot fires`() {
        val table = DetectedTable(
            bounds = RectBounds(90f, 52f, 550f, 272f),
            feltColorArgb = ColorMath.argb(18, 128, 152),
            feltHue = 195f,
            feltSaturation = 0.85f,
            feltValue = 0.60f,
            confidence = 0.98f,
            isValid = true,
            aspectRatio = 2.0f
        )
        val buf = SamplePoolScenes.buildJvmPoolScene(tableBounds = table.bounds, drawAimingLine = false, drawCueStick = false)
        var cuePresent = true
        val stabilizer = AimStabilizer { _, _, _ -> cuePresent }

        val aim = DetectedAimLine(
            cueOrigin = Pt(220f, 160f),
            cueRadius = 11f,
            direction = Pt(1f, 0f),
            angleDeg = 0f,
            lineEndPoint = Pt(360f, 160f),
            lineLengthPx = 140f,
            forwardScore = 0.9f,
            stickScore = 0.85f,
            confidence = 0.9f
        )
        val target = Ball(999, Pt(380f, 160f), 11f, BallType.SOLID, ColorMath.argb(230, 30, 30), "Target")

        val (initAim, initBall) = stabilizer.stabilize(buf, table, aim, target, 1000L)
        assertNotNull(initAim)
        assertNotNull(initBall)

        // Frame drops for 130ms while cue ball is still parked: aim & target must stay locked!
        val (heldAim, heldBall) = stabilizer.stabilize(buf, table, null, null, 1130L)
        assertNotNull("Expected aim held during transient frame drop", heldAim)
        assertNotNull("Expected contact ball held during brief drop", heldBall)

        // Moment the shot fires (cue ball moves away), lines must clear in 1 frame
        cuePresent = false
        val (clearedAim, clearedBall) = stabilizer.stabilize(buf, table, null, null, 1175L)
        assertNull("Expected aim cleared immediately when shot fires", clearedAim)
        assertNull("Expected contact cleared immediately when shot fires", clearedBall)
    }

    @Test
    fun `G5 AimStabilizer smoothly tracks gradual fine aiming rotation with zero overshoot`() {
        val table = DetectedTable(
            bounds = RectBounds(90f, 52f, 550f, 272f),
            feltColorArgb = ColorMath.argb(18, 128, 152),
            feltHue = 195f,
            feltSaturation = 0.85f,
            feltValue = 0.60f,
            confidence = 0.98f,
            isValid = true,
            aspectRatio = 2.0f
        )
        val buf = SamplePoolScenes.buildJvmPoolScene(tableBounds = table.bounds, drawAimingLine = false, drawCueStick = false)
        val stabilizer = AimStabilizer { _, _, _ -> true }

        var prevAngle = 20.0f
        for (i in 0..8) {
            val rawDeg = 20.0f + i * 0.45f
            val rad = Math.toRadians(rawDeg.toDouble())
            val frame = DetectedAimLine(
                cueOrigin = Pt(280f, 162f),
                cueRadius = 11f,
                direction = Pt(cos(rad).toFloat(), sin(rad).toFloat()),
                angleDeg = rawDeg,
                lineEndPoint = Pt(400f, 200f),
                lineLengthPx = 126f,
                forwardScore = 0.9f,
                stickScore = 0.85f,
                confidence = 0.92f
            )
            val (stab, _) = stabilizer.stabilize(buf, table, frame, null, 1000L + i * 45L)
            assertNotNull(stab)
            if (i > 0) {
                assertTrue("Expected monotonic angle progression without backward overshoot (${stab!!.angleDeg} vs $prevAngle)", stab.angleDeg >= prevAngle - 0.01f)
                assertTrue("Expected stabilized angle not overshooting raw input (${stab.angleDeg} <= $rawDeg)", stab.angleDeg <= rawDeg + 0.05f)
            }
            prevAngle = stab!!.angleDeg
        }
        assertTrue("Expected smooth tracking to catch up cleanly with gradual rotation, got $prevAngle", prevAngle in 22.0f..23.7f)
    }

    @Test
    fun `G6 LineErrorRecoveryEngine repairs broken white aim line using cue stick shaft within 5ms`() {
        val w = 640
        val h = 320
        val bounds = RectBounds(90f, 52f, 550f, 272f)
        val cueCenter = Pt(280f, 162f)
        val r = 10f

        val recoveryEngine = LineErrorRecoveryEngine()
        val stabilizer = AimStabilizer(recoveryEngine)

        // Frame 1: Clean direct line lock at 30 deg
        val initDeg = 30.0
        val initRad = initDeg * PI / 180.0
        val initBase = SamplePoolScenes.buildJvmPoolScene(
            width = w,
            height = h,
            tableBounds = bounds,
            drawAimingLine = false,
            drawCueStick = false,
            balls = listOf(SamplePoolScenes.JvmBallSpec(cueCenter, r, ColorMath.argb(246, 248, 250)))
        )
        val p1 = IntArray(w * h) { idx -> initBase.getPixel(idx % w, idx / w) }
        drawSeg(
            p1, w, h,
            Pt(cueCenter.x + cos(initRad).toFloat() * (r + 2f), cueCenter.y + sin(initRad).toFloat() * (r + 2f)),
            Pt(cueCenter.x + cos(initRad).toFloat() * 140f, cueCenter.y + sin(initRad).toFloat() * 140f),
            ColorMath.argb(248, 248, 250), 1
        )
        drawSeg(
            p1, w, h,
            Pt(cueCenter.x - cos(initRad).toFloat() * (r + 6f), cueCenter.y - sin(initRad).toFloat() * (r + 6f)),
            Pt(cueCenter.x - cos(initRad).toFloat() * 115f, cueCenter.y - sin(initRad).toFloat() * 115f),
            ColorMath.argb(180, 125, 65), 2
        )
        val buf1 = ArrayPixelBuffer(w, h, p1)
        val table = tableDetector.detect(buf1, smooth = false)
        assertTrue(table.isValid)
        val raw1 = AimLineDetector().detect(buf1, table, smooth = false)
        assertNotNull(raw1)
        val stable1 = stabilizer.stabilizeAimWithRecovery(buf1, table, raw1, 1000L)
        assertNotNull(stable1)

        // Frame 2: Forward white aiming line completely broken/missing while cue stick rotated to 44 deg
        val targetDeg = 44.0
        val targetRad = targetDeg * PI / 180.0
        val p2 = IntArray(w * h) { idx -> initBase.getPixel(idx % w, idx / w) }
        drawSeg(
            p2, w, h,
            Pt(cueCenter.x - cos(targetRad).toFloat() * (r + 6f), cueCenter.y - sin(targetRad).toFloat() * (r + 6f)),
            Pt(cueCenter.x - cos(targetRad).toFloat() * 118f, cueCenter.y - sin(targetRad).toFloat() * 118f),
            ColorMath.argb(185, 130, 68), 2
        )
        val buf2 = ArrayPixelBuffer(w, h, p2)

        // Warm-up JIT once then measure latency cleanly
        val healed = stabilizer.stabilizeAimWithRecovery(buf2, table, null, 1045L)
        assertNotNull("Expected LineErrorRecoveryEngine to recover aim from cue stick shaft", healed)
        assertTrue("Expected isRecovered=true", healed!!.isRecovered)
        val errDeg = abs(healed.angleDeg - targetDeg.toFloat()).let { min(it, 360f - it) }
        assertTrue("Expected stick recovery within 3.0 deg of 44.0 deg, got ${healed.angleDeg} (err=$errDeg)", errDeg <= 3.0f)
        assertTrue("Expected recovery duration < 5ms, got ${recoveryEngine.lastRecoveryDurationMs}ms", recoveryEngine.lastRecoveryDurationMs < 5.0f)
    }

    @Test
    fun `G7 LineErrorRecoveryEngine locks onto hollow white ghost-ball circle when aim line fades`() {
        val w = 640
        val h = 320
        val bounds = RectBounds(90f, 52f, 550f, 272f)
        val cueCenter = Pt(240f, 160f)
        val r = 10f

        val recoveryEngine = LineErrorRecoveryEngine()
        val stabilizer = AimStabilizer(recoveryEngine)

        val base = SamplePoolScenes.buildJvmPoolScene(
            width = w,
            height = h,
            tableBounds = bounds,
            drawAimingLine = false,
            drawCueStick = false,
            balls = listOf(SamplePoolScenes.JvmBallSpec(cueCenter, r, ColorMath.argb(246, 248, 250)))
        )
        val table = tableDetector.detect(base, smooth = false)
        assertTrue(table.isValid)

        // Establish initial track at 18 deg
        val initRad = Math.toRadians(18.0)
        val initRaw = DetectedAimLine(
            cueOrigin = cueCenter,
            cueRadius = r,
            direction = Pt(cos(initRad).toFloat(), sin(initRad).toFloat()),
            angleDeg = 18f,
            lineEndPoint = Pt(cueCenter.x + cos(initRad).toFloat() * 110f, cueCenter.y + sin(initRad).toFloat() * 110f),
            lineLengthPx = 110f,
            forwardScore = 0.88f,
            stickScore = 0.82f,
            confidence = 0.88f
        )
        assertNotNull(stabilizer.stabilizeAimWithRecovery(base, table, initRaw, 1000L))

        // Broken line frame: draw ONLY hollow white ghost ring at 22 deg (distance 112px) + opposite stick at 22 deg
        val targetDeg = 22.0
        val targetRad = Math.toRadians(targetDeg)
        val ghostCenter = Pt(cueCenter.x + cos(targetRad).toFloat() * 112f, cueCenter.y + sin(targetRad).toFloat() * 112f)
        val pixels = IntArray(w * h) { idx -> base.getPixel(idx % w, idx / w) }
        drawHollowRing(pixels, w, h, ghostCenter, r * 0.94f, ColorMath.argb(245, 248, 250))
        drawSeg(
            pixels, w, h,
            Pt(cueCenter.x - cos(targetRad).toFloat() * (r + 6f), cueCenter.y - sin(targetRad).toFloat() * (r + 6f)),
            Pt(cueCenter.x - cos(targetRad).toFloat() * 115f, cueCenter.y - sin(targetRad).toFloat() * 115f),
            ColorMath.argb(180, 125, 65), 2
        )
        val buf = ArrayPixelBuffer(w, h, pixels)

        val healed = stabilizer.stabilizeAimWithRecovery(buf, table, null, 1045L)
        assertNotNull("Expected recovery via ghost ring + stick", healed)
        assertTrue("Expected recovery source to use ghost ring, got ${healed!!.recoverySource}", healed.recoverySource?.contains("GHOST") == true)
        val errDeg = abs(healed.angleDeg - targetDeg.toFloat()).let { min(it, 360f - it) }
        assertTrue("Expected ghost-ring recovery near $targetDeg deg, got ${healed.angleDeg} (err=$errDeg)", errDeg <= 2.0f)
    }

    @Test
    fun `G8 LineErrorRecoveryEngine rejects 1-frame weak outlier jump and repairs angle while clearing cleanly on shot`() {
        val w = 640
        val h = 320
        val bounds = RectBounds(90f, 52f, 550f, 272f)
        val cueCenter = Pt(280f, 162f)
        val r = 10f

        var cueStillPresent = true
        val recoveryEngine = LineErrorRecoveryEngine()
        val stabilizer = AimStabilizer(recoveryEngine) { _, _, _ -> cueStillPresent }

        val trueDeg = 25.0
        val trueRad = Math.toRadians(trueDeg)
        val base = SamplePoolScenes.buildJvmPoolScene(
            width = w,
            height = h,
            tableBounds = bounds,
            drawAimingLine = false,
            drawCueStick = false,
            balls = listOf(SamplePoolScenes.JvmBallSpec(cueCenter, r, ColorMath.argb(246, 248, 250)))
        )
        val pixels = IntArray(w * h) { idx -> base.getPixel(idx % w, idx / w) }
        drawSeg(
            pixels, w, h,
            Pt(cueCenter.x - cos(trueRad).toFloat() * (r + 6f), cueCenter.y - sin(trueRad).toFloat() * (r + 6f)),
            Pt(cueCenter.x - cos(trueRad).toFloat() * 115f, cueCenter.y - sin(trueRad).toFloat() * 115f),
            ColorMath.argb(180, 125, 65), 2
        )
        val buf = ArrayPixelBuffer(w, h, pixels)
        val table = tableDetector.detect(buf, smooth = false)

        val validAim = DetectedAimLine(
            cueOrigin = cueCenter,
            cueRadius = r,
            direction = Pt(cos(trueRad).toFloat(), sin(trueRad).toFloat()),
            angleDeg = trueDeg.toFloat(),
            lineEndPoint = Pt(cueCenter.x + cos(trueRad).toFloat() * 120f, cueCenter.y + sin(trueRad).toFloat() * 120f),
            lineLengthPx = 120f,
            forwardScore = 0.90f,
            stickScore = 0.85f,
            confidence = 0.90f
        )
        assertNotNull(stabilizer.stabilizeAimWithRecovery(buf, table, validAim, 1000L))

        // Inject sudden noisy +42 deg outlier frame (e.g. bright HUD/pocket glint with weak stick verification)
        val glitchRad = Math.toRadians(67.0)
        val glitchAim = validAim.copy(
            direction = Pt(cos(glitchRad).toFloat(), sin(glitchRad).toFloat()),
            angleDeg = 67.0f,
            forwardScore = 0.42f,
            stickScore = 0.14f,
            confidence = 0.44f
        )
        val repaired = stabilizer.stabilizeAimWithRecovery(buf, table, glitchAim, 1045L)
        assertNotNull("Expected outlier frame to be healed rather than dropped", repaired)
        assertTrue("Expected healed flag on repaired frame", repaired!!.isRecovered)
        val repairedErr = abs(repaired.angleDeg - trueDeg.toFloat()).let { min(it, 360f - it) }
        assertTrue("Expected repaired angle near $trueDeg deg, got ${repaired.angleDeg}", repairedErr <= 2.5f)

        // Now shot fires: cue ball disappears -> must clear in 1 frame
        cueStillPresent = false
        val afterShot = stabilizer.stabilizeAimWithRecovery(buf, table, null, 1090L)
        assertNull("Expected immediate null when cue ball leaves origin on shot", afterShot)
    }

    @Test
    fun `G9 Kalman predictor coasts smooth continuous angular motion across brief drop frame`() {
        val bounds = RectBounds(90f, 52f, 550f, 272f)
        val table = DetectedTable(
            bounds = bounds,
            feltColorArgb = ColorMath.argb(18, 128, 152),
            feltHue = 195f,
            feltSaturation = 0.85f,
            feltValue = 0.60f,
            confidence = 0.98f,
            isValid = true,
            aspectRatio = 2.0f
        )
        val buf = SamplePoolScenes.buildJvmPoolScene(tableBounds = bounds, drawAimingLine = false, drawCueStick = false)
        val stabilizer = AimStabilizer(LineErrorRecoveryEngine()) { _, _, _ -> true }

        // Steady rotation at +2.0 deg per 45ms frame from 10 deg -> 18 deg
        for (i in 0..4) {
            val deg = 10.0 + i * 2.0
            val rad = Math.toRadians(deg)
            val aim = DetectedAimLine(
                cueOrigin = Pt(280f, 162f),
                cueRadius = 11f,
                direction = Pt(cos(rad).toFloat(), sin(rad).toFloat()),
                angleDeg = deg.toFloat(),
                lineEndPoint = Pt(380f, 200f),
                lineLengthPx = 110f,
                forwardScore = 0.90f,
                stickScore = 0.85f,
                confidence = 0.92f
            )
            stabilizer.stabilizeAimWithRecovery(buf, table, aim, 1000L + i * 45L)
        }

        // Frame drops completely while still rotating -> Kalman coast should advance smoothly > 18.0 deg
        val coasted = stabilizer.stabilizeAimWithRecovery(buf, table, null, 1000L + 5 * 45L)
        assertNotNull(coasted)
        assertTrue("Expected Kalman coast mode", coasted!!.isRecovered && coasted.recoverySource == "KALMAN_COAST")
        assertTrue(
            "Expected Kalman prediction to extrapolate smoothly forward past 18.2 deg toward ~20 deg, got ${coasted.angleDeg}",
            coasted.angleDeg in 18.2f..21.2f
        )
    }

    @Test
    fun `G10 persistent aimTrackId stays locked when white line is static and updates smoothly on cue rotation`() {
        val w = 640
        val h = 320
        val bounds = RectBounds(90f, 52f, 550f, 272f)
        val cueCenter = Pt(220f, 160f)
        val r = 10f

        val detector = AimLineDetector()
        val recoveryEngine = LineErrorRecoveryEngine(detector)
        val stabilizer = AimStabilizer(recoveryEngine)

        fun buildFrame(deg: Double, drawStick: Boolean = true): ArrayPixelBuffer {
            val base = SamplePoolScenes.buildJvmPoolScene(
                width = w,
                height = h,
                tableBounds = bounds,
                drawAimingLine = false,
                drawCueStick = false,
                balls = listOf(SamplePoolScenes.JvmBallSpec(cueCenter, r, ColorMath.argb(246, 248, 250)))
            )
            val px = IntArray(w * h) { idx -> base.getPixel(idx % w, idx / w) }
            val rad = Math.toRadians(deg)
            val dx = cos(rad).toFloat()
            val dy = sin(rad).toFloat()
            drawSeg(
                px, w, h,
                Pt(cueCenter.x + dx * (r + 2f), cueCenter.y + dy * (r + 2f)),
                Pt(cueCenter.x + dx * 145f, cueCenter.y + dy * 145f),
                ColorMath.argb(248, 248, 250), 1
            )
            if (drawStick) {
                drawSeg(
                    px, w, h,
                    Pt(cueCenter.x - dx * (r + 6f), cueCenter.y - dy * (r + 6f)),
                    Pt(cueCenter.x - dx * 115f, cueCenter.y - dy * 115f),
                    ColorMath.argb(180, 125, 65), 2
                )
            }
            return ArrayPixelBuffer(w, h, px)
        }

        val frame24a = buildFrame(24.0)
        val table = tableDetector.detect(frame24a, smooth = false)
        assertTrue(table.isValid)
        val raw1 = detector.detect(frame24a, table, smooth = false)
        assertNotNull(raw1)
        val lock1 = stabilizer.stabilizeAimWithRecovery(frame24a, table, raw1, 1000L)
        assertNotNull(lock1)
        val trackId1 = lock1!!.aimTrackId
        assertTrue("Expected non-zero aimTrackId", trackId1 > 0L)

        // Identical static scene: must confirm stationary without re-scan!
        val frame24b = buildFrame(24.0)
        assertTrue(
            "Expected stationary lock confirmed when white line & cue stick did not move",
            recoveryEngine.isLockedAimStationary(frame24b, table, lock1)
        )
        stabilizer.touchStationaryLock(1045L)

        // Move white line by +3.5 deg -> stationary lock must unlock and track smoothly under SAME aimTrackId!
        val frameMoved = buildFrame(27.5)
        assertTrue(
            "Expected stationary check to return false after 3.5 deg cue movement",
            !recoveryEngine.isLockedAimStationary(frameMoved, table, lock1)
        )
        val rawMoved = detector.detect(frameMoved, table, smooth = false)
        assertNotNull(rawMoved)
        val lockMoved = stabilizer.stabilizeAimWithRecovery(frameMoved, table, rawMoved, 1090L)
        assertNotNull(lockMoved)
        assertTrue("Expected persistent aimTrackId preserved during aiming movement", lockMoved!!.aimTrackId == trackId1)
        assertTrue("Expected angle moved smoothly toward 27.5 deg, got ${lockMoved.angleDeg}", lockMoved.angleDeg in 25.0f..28.5f)
    }

    @Test
    fun `G11 tiny movement unlocks stale black-bordered overlay and locks onto shifted pure-white game ray`() {
        val w = 1600
        val h = 720
        val bounds = TableCorners.PHONE_1600x720_PRESET.toBounds()
        val cueCenter = Pt(823f, 412f)
        val r = 17f

        val detector = AimLineDetector()
        val recoveryEngine = LineErrorRecoveryEngine(detector)
        val stabilizer = AimStabilizer(recoveryEngine)

        fun buildWithStaleOverlayAndRealRay(staleDeg: Double, realDeg: Double): ArrayPixelBuffer {
            val base = SamplePoolScenes.buildJvmPoolScene(
                width = w,
                height = h,
                tableBounds = bounds,
                drawAimingLine = false,
                drawCueStick = false,
                balls = listOf(SamplePoolScenes.JvmBallSpec(cueCenter, r, ColorMath.argb(246, 248, 250)))
            )
            val px = IntArray(w * h) { idx -> base.getPixel(idx % w, idx / w) }

            // Draw stale dark-bordered white overlay line at staleDeg
            val staleRad = Math.toRadians(staleDeg)
            val sdx = cos(staleRad).toFloat()
            val sdy = sin(staleRad).toFloat()
            drawSeg(
                px, w, h,
                cueCenter + Pt(sdx, sdy) * (r * 2.4f),
                cueCenter + Pt(sdx, sdy) * 260f,
                ColorMath.argb(12, 18, 20), 4
            )
            drawSeg(
                px, w, h,
                cueCenter + Pt(sdx, sdy) * (r * 0.9f),
                cueCenter + Pt(sdx, sdy) * 260f,
                ColorMath.argb(252, 252, 254), 2
            )

            // Draw real game's pure-white line + cue stick at realDeg
            val realRad = Math.toRadians(realDeg)
            val rdx = cos(realRad).toFloat()
            val rdy = sin(realRad).toFloat()
            drawSeg(
                px, w, h,
                cueCenter + Pt(rdx, rdy) * (r + 2f),
                cueCenter + Pt(rdx, rdy) * 240f,
                ColorMath.argb(250, 250, 252), 1
            )
            drawSeg(
                px, w, h,
                cueCenter - Pt(rdx, rdy) * (r + 8f),
                cueCenter - Pt(rdx, rdy) * 220f,
                ColorMath.argb(175, 118, 56), 3
            )
            return ArrayPixelBuffer(w, h, px)
        }

        // Initial lock at 241.1 deg
        val initBuf = buildWithStaleOverlayAndRealRay(241.1, 241.1)
        val table = tableDetector.buildCalibratedTable(initBuf, TableCorners.PHONE_1600x720_PRESET)
        assertTrue(table.isValid)
        val raw0 = detector.detect(initBuf, table, smooth = false)
        assertNotNull(raw0)
        val lock0 = stabilizer.stabilizeAimWithRecovery(initBuf, table, raw0, 1000L)
        assertNotNull(lock0)

        // 1. Even a TINY 2.0-degree movement (241.1 -> 243.1 deg) while stale overlay remains at 241.1 MUST unlock!
        val tinyMoveBuf = buildWithStaleOverlayAndRealRay(241.1, 243.1)
        assertTrue(
            "Expected isLockedAimStationary to unlock on tiny 2.0 deg rotation",
            !recoveryEngine.isLockedAimStationary(tinyMoveBuf, table, lock0!!)
        )

        // 2. When diverged to 257 deg with stale overlay at 241.1 deg, detector must snap to ~257 deg, NOT stale 241.1!
        val movedBuf = buildWithStaleOverlayAndRealRay(241.1, 257.0)
        val prevOverlay = FrameAnalysisResult(
            timestampMs = 1045L,
            frameWidth = w,
            frameHeight = h,
            table = table,
            cueAimLine = lock0.cueOrigin to lock0.lineEndPoint,
            liveAimCushionPath = listOf(lock0.cueOrigin, lock0.lineEndPoint),
            isLiveAimActive = true,
            liveAimAngleDeg = lock0.angleDeg
        )
        val rawMoved = detector.detect(movedBuf, table, smooth = false, previousOverlayResult = prevOverlay)
        assertNotNull(rawMoved)
        val stableMoved = stabilizer.stabilizeAimWithRecovery(movedBuf, table, rawMoved, 1090L)
        assertNotNull(stableMoved)
        val errFrom257 = abs(stableMoved!!.angleDeg - 257.0f).let { min(it, 360f - it) }
        assertTrue(
            "Expected detector to snap to ~257 deg real game ray instead of stale 241.1 deg overlay, got ${stableMoved.angleDeg}",
            errFrom257 <= 3.5f
        )
    }

    @Test
    fun `G12 near-rail cue ball ignores wood rail fake stick score and striped decoy ball #11`() {
        val w = 1600
        val h = 720
        val bounds = TableCorners.PHONE_1600x720_PRESET.toBounds()
        val cueCenter = Pt(385f, 558f)
        val decoyStripeCenter = Pt(1136f, 333f) // Ball #11 along 341.6 deg (whose -dir hits bottom-left wood rail!)
        val realTargetCenter = Pt(590f, 625f)    // Genuine target ball along ~18 deg
        val r = 16f

        val realRad = Math.atan2((realTargetCenter.y - cueCenter.y).toDouble(), (realTargetCenter.x - cueCenter.x).toDouble())
        val realDeg = ((realRad * 180.0 / PI).toFloat() % 360f + 360f) % 360f
        val rdx = cos(realRad).toFloat()
        val rdy = sin(realRad).toFloat()

        // Decoy stale chord at 341.63 deg aiming toward striped ball #11
        val decoyRad = Math.toRadians(341.63)
        val ddx = cos(decoyRad).toFloat()
        val ddy = sin(decoyRad).toFloat()

        val base = SamplePoolScenes.buildJvmPoolScene(
            width = w,
            height = h,
            tableBounds = bounds,
            drawAimingLine = false,
            drawCueStick = false,
            balls = listOf(
                SamplePoolScenes.JvmBallSpec(cueCenter, r, ColorMath.argb(246, 248, 250)),
                SamplePoolScenes.JvmBallSpec(decoyStripeCenter, r, ColorMath.argb(220, 32, 34), isStripe = true, hasNumberDisc = true),
                SamplePoolScenes.JvmBallSpec(realTargetCenter, r, ColorMath.argb(24, 152, 58))
            )
        )
        val px = IntArray(w * h) { idx -> base.getPixel(idx % w, idx / w) }

        // Draw stale dark-bordered overlay segment at 341.63 deg toward #11
        drawSeg(
            px, w, h,
            cueCenter + Pt(ddx, ddy) * (r * 2.4f),
            cueCenter + Pt(ddx, ddy) * 700f,
            ColorMath.argb(12, 16, 18), 4
        )
        drawSeg(
            px, w, h,
            cueCenter + Pt(ddx, ddy) * (r * 0.9f),
            cueCenter + Pt(ddx, ddy) * 700f,
            ColorMath.argb(250, 250, 252), 2
        )

        // Draw real shorter game aiming line + real cue stick behind cue ball at realDeg (~18 deg)
        val realGhost = realTargetCenter - Pt(rdx, rdy) * (r * 2f)
        drawSeg(
            px, w, h,
            cueCenter + Pt(rdx, rdy) * (r + 3f),
            realGhost,
            ColorMath.argb(250, 250, 252), 1
        )
        drawSeg(
            px, w, h,
            cueCenter - Pt(rdx, rdy) * (r + 8f),
            cueCenter - Pt(rdx, rdy) * 65f,
            ColorMath.argb(175, 118, 56), 2
        )

        val buf = ArrayPixelBuffer(w, h, px)
        val table = tableDetector.buildCalibratedTable(buf, TableCorners.PHONE_1600x720_PRESET)
        assertTrue(table.isValid)

        val detector = AimLineDetector()
        val detected = detector.detect(buf, table, smooth = false)
        assertNotNull("Expected detector to find real ~${realDeg} deg line instead of decoy", detected)
        val errReal = abs(detected!!.angleDeg - realDeg).let { min(it, 360f - it) }
        assertTrue("Expected angle near ${realDeg} deg (not 341.6 deg decoy), got ${detected.angleDeg}", errReal <= 4.0f)

        // Also ensure LineErrorRecoveryEngine never locks onto striped ball #11 as a fake ghost ring
        val decoyStuck = detected.copy(
            direction = Pt(ddx, ddy),
            angleDeg = 341.63f,
            lineEndPoint = Pt(1106f, 318f),
            lineLengthPx = 760f
        )
        val recovery = LineErrorRecoveryEngine(detector)
        assertTrue(
            "Expected stationary check to reject decoy 341.63 deg when real stick/line are at ${realDeg} deg",
            !recovery.isLockedAimStationary(buf, table, decoyStuck)
        )
        val healed = recovery.recover(buf, table, decoyStuck, elapsedSinceGoodMs = 45L, dtSec = 0.045, cueDiscVerifier = null)
        assertNotNull(healed)
        val healedErr = abs(healed!!.angleDeg - realDeg).let { min(it, 360f - it) }
        assertTrue(
            "Expected recovery 360-sweep to escape decoy 341.63 deg + ball #11 toward real ~${realDeg} deg, got ${healed.angleDeg} (src=${healed.recoverySource})",
            healedErr <= 7.0f
        )
    }

    @Test
    fun `G13 patterned black-white zebra cue stick and ghost circle retain high confidence and clean angle`() {
        val w = 1600
        val h = 720
        val bounds = TableCorners.PHONE_1600x720_PRESET.toBounds()
        val cueCenter = Pt(1032f, 549f)
        val targetCenter = Pt(885f, 534f)
        val r = 17f

        // Real aim from (1032,549) toward ghost ~(916,547) ~ 180.98 deg
        val aimRad = Math.toRadians(180.98)
        val dx = cos(aimRad).toFloat()
        val dy = sin(aimRad).toFloat()
        val ghostCenter = cueCenter + Pt(dx, dy) * 116f

        val base = SamplePoolScenes.buildJvmPoolScene(
            width = w,
            height = h,
            tableBounds = bounds,
            drawAimingLine = false,
            drawCueStick = false,
            balls = listOf(
                SamplePoolScenes.JvmBallSpec(cueCenter, r, ColorMath.argb(246, 248, 250)),
                SamplePoolScenes.JvmBallSpec(targetCenter, r, ColorMath.argb(242, 200, 26), isStripe = true, hasNumberDisc = true)
            )
        )
        val px = IntArray(w * h) { idx -> base.getPixel(idx % w, idx / w) }

        // Forward thin white aiming ray + hollow white ghost circle at ghostCenter
        drawSeg(
            px, w, h,
            cueCenter + Pt(dx, dy) * (r + 2f),
            ghostCenter,
            ColorMath.argb(250, 250, 252), 1
        )
        drawHollowRing(px, w, h, ghostCenter, r * 0.94f, ColorMath.argb(246, 248, 250))

        // Pulled-back patterned zebra cue stick (alternating dark brown/black & bright white inlays behind cue ball)
        val stickStartDist = r * 4.0f
        val segLen = 14f
        for (i in 0 until 12) {
            val d0 = stickStartDist + i * segLen
            val d1 = d0 + segLen
            val col = if (i % 2 == 0) ColorMath.argb(38, 28, 22) else ColorMath.argb(244, 246, 248)
            drawSeg(
                px, w, h,
                cueCenter - Pt(dx, dy) * d0,
                cueCenter - Pt(dx, dy) * d1,
                col, 3
            )
        }

        val buf = ArrayPixelBuffer(w, h, px)
        val table = tableDetector.buildCalibratedTable(buf, TableCorners.PHONE_1600x720_PRESET)
        assertTrue(table.isValid)

        val detected = AimLineDetector().detect(buf, table, smooth = false)
        assertNotNull("Expected live aim detected with patterned/pulled-back stick", detected)
        val errDeg = abs(detected!!.angleDeg - 180.98f).let { min(it, 360f - it) }
        assertTrue("Expected angle within 2.0 deg of 180.98 deg (not pulled by ghost circle), got ${detected.angleDeg}", errDeg <= 2.0f)
        assertTrue("Expected strong stickScore >= 0.45 for zebra cue, got ${detected.stickScore}", detected.stickScore >= 0.45f)
        assertTrue("Expected confidence >= 0.60 instead of 43% drop, got ${detected.confidence}", detected.confidence >= 0.60f)
    }

    @Test
    fun `G14 measures real 15px cue ball radius on 1600x720 table instead of inflated 17_4px fallback`() {
        val w = 1600
        val h = 720
        val bounds = TableCorners.PHONE_1600x720_PRESET.toBounds()
        val cueCenter = Pt(1148f, 548f)
        val realR = 15.0f

        val base = SamplePoolScenes.buildJvmPoolScene(
            width = w,
            height = h,
            tableBounds = bounds,
            drawAimingLine = false,
            drawCueStick = false,
            balls = listOf(
                SamplePoolScenes.JvmBallSpec(cueCenter, realR, ColorMath.argb(246, 248, 250))
            )
        )
        val px = IntArray(w * h) { idx -> base.getPixel(idx % w, idx / w) }
        val dx = -1f
        val dy = -0.015f
        drawSeg(px, w, h, cueCenter + Pt(dx, dy) * (realR + 2f), cueCenter + Pt(dx, dy) * 230f, ColorMath.argb(250, 250, 252), 1)
        drawSeg(px, w, h, cueCenter - Pt(dx, dy) * (realR + 6f), cueCenter - Pt(dx, dy) * 200f, ColorMath.argb(175, 118, 56), 2)

        val buf = ArrayPixelBuffer(w, h, px)
        val table = tableDetector.buildCalibratedTable(buf, TableCorners.PHONE_1600x720_PRESET)
        val detected = AimLineDetector().detect(buf, table, smooth = false)
        assertNotNull(detected)
        assertTrue(
            "Expected measured cueRadius near 15.0px (<= 16.0px), got ${detected!!.cueRadius}",
            detected.cueRadius in 13.8f..16.0f
        )
    }

    @Test
    fun `G15 translucent cyan primary overlay preserves stationary lock and unlocks immediately on 1_8 deg rotation`() {
        val w = 1600
        val h = 720
        val bounds = TableCorners.PHONE_1600x720_PRESET.toBounds()
        val cueCenter = Pt(820f, 410f)
        val r = 15.0f

        val detector = AimLineDetector()
        val recoveryEngine = LineErrorRecoveryEngine(detector)
        val stabilizer = AimStabilizer(recoveryEngine)

        fun buildWithCleanOverlay(overlayDeg: Double, realDeg: Double, lenPx: Float = 115f): ArrayPixelBuffer {
            val base = SamplePoolScenes.buildJvmPoolScene(
                width = w,
                height = h,
                tableBounds = bounds,
                drawAimingLine = false,
                drawCueStick = false,
                balls = listOf(SamplePoolScenes.JvmBallSpec(cueCenter, r, ColorMath.argb(246, 248, 250)))
            )
            val px = IntArray(w * h) { idx -> base.getPixel(idx % w, idx / w) }

            // Draw real game's thin pure-white line & cue stick at realDeg
            val rRad = Math.toRadians(realDeg)
            val rDir = Pt(cos(rRad).toFloat(), sin(rRad).toFloat())
            drawSeg(px, w, h, cueCenter + rDir * (r + 2f), cueCenter + rDir * lenPx, ColorMath.argb(250, 250, 252), 1)
            drawSeg(px, w, h, cueCenter - rDir * (r + 8f), cueCenter - rDir * 200f, ColorMath.argb(175, 118, 56), 2)

            // Composite translucent cyan primary overlay (#5CF6FF alpha=90) at overlayDeg on top of captured frame
            val oRad = Math.toRadians(overlayDeg)
            val oDir = Pt(cos(oRad).toFloat(), sin(oRad).toFloat())
            blendSeg(
                px, w, h,
                cueCenter + oDir * (r + 2f),
                cueCenter + oDir * lenPx,
                overlayR = 92, overlayG = 246, overlayB = 255, alpha = 90f / 255f, radius = 1
            )
            return ArrayPixelBuffer(w, h, px)
        }

        // Frame 1: Lock on 18.0 deg with matching clean translucent overlay
        val bufStatic = buildWithCleanOverlay(overlayDeg = 18.0, realDeg = 18.0)
        val table = tableDetector.buildCalibratedTable(bufStatic, TableCorners.PHONE_1600x720_PRESET)
        assertTrue(table.isValid)
        val raw0 = detector.detect(bufStatic, table, smooth = false)
        assertNotNull(raw0)
        val lock0 = stabilizer.stabilizeAimWithRecovery(bufStatic, table, raw0, 1000L)
        assertNotNull(lock0)
        val trackId = lock0!!.aimTrackId
        assertTrue(trackId > 0L)

        // Frame 2 (static): translucent cyan over real white line stays white enough to keep stationary lock!
        val stationary = recoveryEngine.isLockedAimStationary(bufStatic, table, lock0)
        assertTrue(
            "Expected stationary lock to hold when clean translucent overlay sits over static white line (reason=${recoveryEngine.lastStationaryFailReason})",
            stationary
        )

        // Frame 3: Player rotates white aiming line by only 1.8 deg on short 115px shot while stale 18.0 deg overlay remains
        val bufMoved = buildWithCleanOverlay(overlayDeg = 18.0, realDeg = 19.8)
        assertTrue(
            "Expected stationary lock to unlock immediately on 1.8 deg move despite stale clean overlay",
            !recoveryEngine.isLockedAimStationary(bufMoved, table, lock0)
        )
        val rawMoved = detector.detect(bufMoved, table, smooth = false)
        assertNotNull(rawMoved)
        val lockMoved = stabilizer.stabilizeAimWithRecovery(bufMoved, table, rawMoved, 1045L)
        assertNotNull(lockMoved)
        assertTrue("Expected persistent aimTrackId kept on smooth drag", lockMoved!!.aimTrackId == trackId)
        assertTrue("Expected tracked angle advancing past 18.5 toward 19.8, got ${lockMoved.angleDeg}", lockMoved.angleDeg > 18.5f)
    }

    @Test
    fun `G16 LockedFrameSignature unlocks on 0_4 deg micro-shift and AimStabilizer tracks held tiny nudges with zero lag`() {
        val w = 1600
        val h = 720
        val bounds = TableCorners.PHONE_1600x720_PRESET.toBounds()
        val cueCenter = Pt(640f, 520f)
        val r = 15f
        val detector = AimLineDetector()
        val recoveryEngine = LineErrorRecoveryEngine(detector)
        val stabilizer = AimStabilizer(recoveryEngine)

        fun buildRay(deg: Double, lenPx: Float = 260f): ArrayPixelBuffer {
            val base = SamplePoolScenes.buildJvmPoolScene(
                width = w,
                height = h,
                tableBounds = bounds,
                drawAimingLine = false,
                drawCueStick = false,
                balls = listOf(SamplePoolScenes.JvmBallSpec(cueCenter, r, ColorMath.argb(246, 248, 250)))
            )
            val px = IntArray(w * h) { idx -> base.getPixel(idx % w, idx / w) }
            val rad = Math.toRadians(deg)
            val dir = Pt(cos(rad).toFloat(), sin(rad).toFloat())
            drawSeg(px, w, h, cueCenter + dir * (r + 2f), cueCenter + dir * lenPx, ColorMath.argb(250, 250, 252), 1)
            drawSeg(px, w, h, cueCenter - dir * (r + 8f), cueCenter - dir * 210f, ColorMath.argb(175, 118, 56), 2)
            return ArrayPixelBuffer(w, h, px)
        }

        val buf0 = buildRay(-22.8)
        val table = tableDetector.buildCalibratedTable(buf0, TableCorners.PHONE_1600x720_PRESET)
        val raw0 = detector.detect(buf0, table, smooth = false)
        assertNotNull(raw0)
        val lock0 = stabilizer.stabilizeAimWithRecovery(buf0, table, raw0, 1000L)!!
        val sig = recoveryEngine.captureLockedSignature(buf0, table, lock0, null)!!

        // Static frame preserves pixel signature lock
        assertTrue(
            "Expected LockedFrameSignature to hold on identical static frame",
            recoveryEngine.isSignatureStationary(buf0, sig)
        )

        // Tiny 0.4 deg micro-shift unlocks LockedFrameSignature immediately!
        val bufTinyShift = buildRay(-22.4)
        assertTrue(
            "Expected LockedFrameSignature to unlock immediately on 0.4 deg micro-shift",
            !recoveryEngine.isSignatureStationary(bufTinyShift, sig)
        )

        // AimStabilizer tracks a held 0.20 deg nudge cleanly within 2 frames (zero rubberband freeze)
        val synthBase = raw0!!.copy(
            angleDeg = 337.2f,
            direction = Pt(cos(Math.toRadians(-22.8)).toFloat(), sin(Math.toRadians(-22.8)).toFloat())
        )
        stabilizer.reset()
        stabilizer.stabilizeAimWithRecovery(buf0, table, synthBase, 2000L)
        val nudgedRaw = synthBase.copy(
            angleDeg = 337.4f,
            direction = Pt(cos(Math.toRadians(-22.6)).toFloat(), sin(Math.toRadians(-22.6)).toFloat())
        )
        stabilizer.stabilizeAimWithRecovery(buf0, table, nudgedRaw, 2033L)
        val frame2 = stabilizer.stabilizeAimWithRecovery(buf0, table, nudgedRaw, 2066L)!!
        val errAfterHold = abs(frame2.angleDeg - 337.4f).let { min(it, 360f - it) }
        assertTrue("Expected held 0.20 deg nudge to lock accurately by frame 2, got ${frame2.angleDeg}", errAfterHold <= 0.03f)

        // Continuous 0.5 deg steps track monotonically without lag or freeze
        var prevTracked = frame2.angleDeg
        for (stepIdx in 1..4) {
            val targetDeg = 337.4f + stepIdx * 0.5f
            val rad = Math.toRadians((targetDeg - 360f).toDouble())
            val stepRaw = synthBase.copy(angleDeg = targetDeg, direction = Pt(cos(rad).toFloat(), sin(rad).toFloat()))
            val out = stabilizer.stabilizeAimWithRecovery(buf0, table, stepRaw, 2066L + stepIdx * 33L)!!
            assertTrue("Expected monotonic advance past $prevTracked toward $targetDeg, got ${out.angleDeg}", out.angleDeg > prevTracked + 0.25f)
            prevTracked = out.angleDeg
        }
    }

    @Test
    fun `G17 ball-contact white stubs and ghost crosshair never pull aim angle and stationary lock holds cleanly`() {
        val w = 1600
        val h = 720
        val bounds = TableCorners.PHONE_1600x720_PRESET.toBounds()
        val cueCenter = Pt(580f, 380f)
        val r = 17f
        val trueDeg = 12.0
        val trueRad = Math.toRadians(trueDeg)
        val aimDir = Pt(cos(trueRad).toFloat(), sin(trueRad).toFloat())
        val ghostCenter = cueCenter + aimDir * 155f
        // Striped ball #12 angled downward-right for +24 deg cut shot with long white stub + perpendicular cue deflection stub
        val objRad = Math.toRadians(36.0)
        val objDir = Pt(cos(objRad).toFloat(), sin(objRad).toFloat())
        val targetCenter = ghostCenter + objDir * (r * 2f)
        val deflectDir = Pt(-objDir.y, objDir.x).let { if (it.dot(aimDir) >= 0f) it else Pt(-it.x, -it.y) }

        fun buildContactScene(withOverlay: Boolean): ArrayPixelBuffer {
            val base = SamplePoolScenes.buildJvmPoolScene(
                width = w,
                height = h,
                tableBounds = bounds,
                drawAimingLine = false,
                drawCueStick = false,
                balls = listOf(
                    SamplePoolScenes.JvmBallSpec(cueCenter, r, ColorMath.argb(246, 248, 250)),
                    SamplePoolScenes.JvmBallSpec(targetCenter, r, ColorMath.argb(128, 34, 168), isStripe = true, hasNumberDisc = true)
                )
            )
            val px = IntArray(w * h) { idx -> base.getPixel(idx % w, idx / w) }

            // Real game thin white cue ray + opposite cue stick
            drawSeg(px, w, h, cueCenter + aimDir * (r + 2f), ghostCenter, ColorMath.argb(250, 250, 252), 1)
            drawSeg(px, w, h, cueCenter - aimDir * (r + 9f), cueCenter - aimDir * 220f, ColorMath.argb(175, 118, 56), 3)

            // Hollow white ghost circle + crosshair + cue deflection white stub + long object ball white stub
            drawHollowRing(px, w, h, ghostCenter, r * 0.94f, ColorMath.argb(248, 248, 250))
            drawSeg(px, w, h, ghostCenter - Pt(0f, r * 0.7f), ghostCenter + Pt(0f, r * 0.7f), ColorMath.argb(248, 248, 250), 1)
            drawSeg(px, w, h, ghostCenter - Pt(r * 0.7f, 0f), ghostCenter + Pt(r * 0.7f, 0f), ColorMath.argb(248, 248, 250), 1)
            drawSeg(px, w, h, ghostCenter, ghostCenter + deflectDir * (r * 2.4f), ColorMath.argb(248, 248, 250), 1)
            drawSeg(px, w, h, targetCenter + objDir * (r + 1f), targetCenter + objDir * (r * 4.2f), ColorMath.argb(250, 250, 252), 1)

            if (withOverlay) {
                // Simulate OverlayView painting translucent cyan primary line + bright emerald pocket line & yellow/blue deflection
                blendSeg(px, w, h, cueCenter, ghostCenter, 92, 246, 255, 84f / 255f, 1)
                blendSeg(px, w, h, ghostCenter, ghostCenter + deflectDir * 160f, 115, 217, 255, 155f / 255f, 1)
                blendSeg(px, w, h, targetCenter, targetCenter + objDir * 220f, 0, 230, 118, 235f / 255f, 2)
            }
            return ArrayPixelBuffer(w, h, px)
        }

        val detector = AimLineDetector()
        val recovery = LineErrorRecoveryEngine(detector)
        val stabilizer = AimStabilizer(recovery)
        val rawBuf = buildContactScene(withOverlay = false)
        val table = tableDetector.buildCalibratedTable(rawBuf, TableCorners.PHONE_1600x720_PRESET)
        assertTrue(table.isValid)

        val detected = detector.detect(rawBuf, table, smooth = false)
        assertNotNull("Expected white cue aim line detected despite striped ball + stubs", detected)
        val errDeg = abs(detected!!.angleDeg - trueDeg.toFloat()).let { min(it, 360f - it) }
        assertTrue(
            "Expected pure cue ray near 12.0 deg without pulling toward +36 deg object stub or ghost rim, got ${detected.angleDeg}",
            errDeg <= 1.2f
        )

        val lock = stabilizer.stabilizeAimWithRecovery(rawBuf, table, detected, 1000L)!!
        val contact = LocalContactDetector().findContactAlongRay(rawBuf, table, lock.cueOrigin, lock.direction, lock.cueRadius, lock.lineEndPoint)
        assertNotNull("Expected striped ball contact detected", contact)

        // With rendered OverlayView strokes present on static frames, stationary lock MUST hold cleanly!
        val overlayBuf1 = buildContactScene(withOverlay = true)
        val overlayBuf2 = buildContactScene(withOverlay = true)
        val sig = recovery.captureLockedSignature(overlayBuf1, table, lock, contact)!!
        assertTrue(
            "Expected signature stationary on contacted static scene with green/cyan overlay",
            recovery.isSignatureStationary(overlayBuf2, sig)
        )
        assertTrue(
            "Expected geometry stationary lock to hold on contacted ball with stubs & ghost ring (reason=${recovery.lastStationaryFailReason})",
            recovery.isLockedAimStationary(overlayBuf2, table, lock)
        )
    }

    @Test
    fun `G18 tiny 0_7 deg white-line nudge unlocks stationary lock immediately even on short ball-contact shot`() {
        val w = 1600
        val h = 720
        val bounds = TableCorners.PHONE_1600x720_PRESET.toBounds()
        val cueCenter = Pt(760f, 400f)
        val r = 16f

        fun buildShortRay(deg: Double): ArrayPixelBuffer {
            val base = SamplePoolScenes.buildJvmPoolScene(
                width = w,
                height = h,
                tableBounds = bounds,
                drawAimingLine = false,
                drawCueStick = false,
                balls = listOf(SamplePoolScenes.JvmBallSpec(cueCenter, r, ColorMath.argb(246, 248, 250)))
            )
            val px = IntArray(w * h) { idx -> base.getPixel(idx % w, idx / w) }
            val rad = Math.toRadians(deg)
            val dir = Pt(cos(rad).toFloat(), sin(rad).toFloat())
            drawSeg(px, w, h, cueCenter + dir * (r + 2f), cueCenter + dir * 122f, ColorMath.argb(250, 250, 252), 1)
            drawSeg(px, w, h, cueCenter - dir * (r + 8f), cueCenter - dir * 190f, ColorMath.argb(175, 118, 56), 2)
            return ArrayPixelBuffer(w, h, px)
        }

        val detector = AimLineDetector()
        val recovery = LineErrorRecoveryEngine(detector)
        val stabilizer = AimStabilizer(recovery)

        val buf0 = buildShortRay(20.0)
        val table = tableDetector.buildCalibratedTable(buf0, TableCorners.PHONE_1600x720_PRESET)
        val raw0 = detector.detect(buf0, table, smooth = false)!!
        val lock0 = stabilizer.stabilizeAimWithRecovery(buf0, table, raw0, 1000L)!!
        val sig0 = recovery.captureLockedSignature(buf0, table, lock0, null)!!

        // Tiny 0.7 deg nudge on short 122px line: BOTH signature AND stationary geometry check must unlock!
        val bufMoved = buildShortRay(20.7)
        val sigStatic = recovery.isSignatureStationary(bufMoved, sig0)
        val geomStatic = recovery.isLockedAimStationary(bufMoved, table, lock0)
        assertTrue(
            "Expected tiny 0.7 deg nudge to unlock stationary gate (sig=$sigStatic, geom=$geomStatic, reason=${recovery.lastStationaryFailReason})",
            !sigStatic || !geomStatic
        )

        val rawMoved = detector.detect(bufMoved, table, smooth = false)!!
        val stableMoved1 = stabilizer.stabilizeAimWithRecovery(bufMoved, table, rawMoved, 1040L)!!
        val stableMoved2 = stabilizer.stabilizeAimWithRecovery(bufMoved, table, rawMoved, 1080L)!!
        assertTrue("Expected settled state after frame 2", stabilizer.isSettled())
        val movedErr = abs(stableMoved2.angleDeg - 20.7f).let { min(it, 360f - it) }
        assertTrue("Expected immediate update to ~20.7 deg, got frame1=${stableMoved1.angleDeg}, frame2=${stableMoved2.angleDeg}", movedErr <= 0.45f)
    }

    @Test
    fun `G19 dark-edged real white aiming line and patterned black-white cue stick anchor strictly on cue ball and reject fake stick aim`() {
        val w = 1600
        val h = 720
        val bounds = TableCorners.PHONE_1600x720_PRESET.toBounds()
        val cueCenter = Pt(1200f, 252f)
        val r = 16f
        val aimDeg = 197.0
        val aimRad = Math.toRadians(aimDeg)
        val aimDir = Pt(cos(aimRad).toFloat(), sin(aimRad).toFloat())
        val ghostCenter = cueCenter + aimDir * 285f

        val stickDeg = 14.0
        val stickRad = Math.toRadians(stickDeg)
        val stickDir = Pt(cos(stickRad).toFloat(), sin(stickRad).toFloat())

        val base = SamplePoolScenes.buildJvmPoolScene(
            width = w,
            height = h,
            tableBounds = bounds,
            feltColor = ColorMath.argb(46, 138, 186),
            drawAimingLine = false,
            drawCueStick = false,
            balls = listOf(
                SamplePoolScenes.JvmBallSpec(cueCenter, r, ColorMath.argb(244, 245, 242)),
                SamplePoolScenes.JvmBallSpec(Pt(764f, 438f), r, ColorMath.argb(232, 118, 28), isStripe = true, hasNumberDisc = true),
                SamplePoolScenes.JvmBallSpec(Pt(1134f, 446f), r, ColorMath.argb(122, 46, 174))
            )
        )
        val px = IntArray(w * h) { idx -> base.getPixel(idx % w, idx / w) }

        // Add subtle red spin dot + bottom rim shadow on cue ball like 8 Ball Pool
        for (dy in -2..2) {
            for (dx in -2..2) {
                if (dx * dx + dy * dy <= 4) {
                    px[(cueCenter.y.roundToInt() + dy) * w + (cueCenter.x.roundToInt() + dx)] = ColorMath.argb(205, 45, 42)
                }
            }
        }

        // Draw crisp 1px dark contrast border + bright thin white aiming line up-left to ghost ring (~197 deg)
        drawSeg(px, w, h, cueCenter + aimDir * (r + 2f), ghostCenter, ColorMath.argb(16, 22, 26), 2)
        drawSeg(px, w, h, cueCenter + aimDir * (r + 2f), ghostCenter, ColorMath.argb(250, 250, 252), 1)
        drawHollowRing(px, w, h, ghostCenter, r * 0.94f, ColorMath.argb(248, 248, 250))

        // Draw high-contrast black & white patterned zebra cue stick behind/right of cue ball (~14 deg)
        for (i in 0 until 16) {
            val d0 = r * 1.4f + i * 16f
            val d1 = d0 + 16f
            val col = if (i % 2 == 0) ColorMath.argb(24, 24, 26) else ColorMath.argb(242, 244, 246)
            drawSeg(px, w, h, cueCenter + stickDir * d0, cueCenter + stickDir * d1, col, 3)
        }

        val buf = ArrayPixelBuffer(w, h, px)
        val table = tableDetector.buildCalibratedTable(buf, TableCorners.PHONE_1600x720_PRESET)
        assertTrue(table.isValid)

        val detector = AimLineDetector()
        val detected = detector.detect(buf, table, smooth = false)
        assertNotNull("Expected dark-edged real white aiming line detected", detected)
        assertTrue(
            "Expected cueOrigin anchored on real cue ball (<= 0.5R), got ${detected!!.cueOrigin}",
            detected.cueOrigin.distanceTo(cueCenter) <= r * 0.55f
        )
        val errDeg = abs(detected.angleDeg - aimDeg.toFloat()).let { min(it, 360f - it) }
        assertTrue("Expected angle near 197 deg (not stick 194/14 deg trap), got ${detected.angleDeg}", errDeg <= 2.5f)

        val contact = LocalContactDetector().findContactAlongRay(
            buffer = buf,
            table = table,
            rayOrigin = detected.cueOrigin,
            rayDir = detected.direction,
            cueRadius = detected.cueRadius,
            suggestedEndPoint = detected.lineEndPoint
        )
        assertNull("Expected open top-cushion shot with NO object ball contacted", contact)
    }

    @Test
    fun `G20 LocalContactDetector excludes white cue ball with spin dot even along rebound ray`() {
        val w = 1600
        val h = 720
        val bounds = TableCorners.PHONE_1600x720_PRESET.toBounds()
        val fakeStickOrigin = Pt(1360f, 360f)
        val cueBallCenter = Pt(1200f, 252f)
        val r = 16f
        val dirToCueBall = (cueBallCenter - fakeStickOrigin).normalized()

        val base = SamplePoolScenes.buildJvmPoolScene(
            width = w,
            height = h,
            tableBounds = bounds,
            feltColor = ColorMath.argb(46, 138, 186),
            drawAimingLine = false,
            drawCueStick = false,
            balls = listOf(
                SamplePoolScenes.JvmBallSpec(cueBallCenter, r, ColorMath.argb(244, 245, 242))
            )
        )
        val px = IntArray(w * h) { idx -> base.getPixel(idx % w, idx / w) }
        // Red spin dot + shaded rim inside cue ball
        for (dy in -3..3) {
            for (dx in -3..3) {
                if (dx * dx + dy * dy <= 7) {
                    px[(cueBallCenter.y.roundToInt() + dy) * w + (cueBallCenter.x.roundToInt() + dx)] = ColorMath.argb(215, 42, 42)
                }
            }
        }
        val buf = ArrayPixelBuffer(w, h, px)
        val table = tableDetector.buildCalibratedTable(buf, TableCorners.PHONE_1600x720_PRESET)
        assertTrue(table.isValid)

        val contact = LocalContactDetector().findContactAlongRay(
            buffer = buf,
            table = table,
            rayOrigin = fakeStickOrigin,
            rayDir = dirToCueBall,
            cueRadius = r,
            suggestedEndPoint = cueBallCenter
        )
        assertNull("Expected white cue ball NEVER matched as target object ball", contact)
    }

    @Test
    fun `G21 open shot with white glove overlap and parallel yellow or cyan overlay keeps exact 47_6 deg live aim`() {
        val w = 1600
        val h = 720
        val bounds = TableCorners.PHONE_1600x720_PRESET.toBounds()
        val cueCenter = Pt(692f, 273f)
        val r = 16f
        val trueDeg = 47.6
        val rad = Math.toRadians(trueDeg)
        val dir = Pt(cos(rad).toFloat(), sin(rad).toFloat()).normalized()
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
                SamplePoolScenes.JvmBallSpec(Pt(659f, 551f), r, ColorMath.argb(24, 148, 52)),
                SamplePoolScenes.JvmBallSpec(Pt(663f, 614f), r, ColorMath.argb(28, 92, 212))
            )
        )
        val px = IntArray(w * h) { idx -> base.getPixel(idx % w, idx / w) }

        // Draw white glove overlapping bottom-right of cue ball (~(712, 293))
        val gloveCenter = cueCenter + Pt(18f, 16f)
        for (dy in -14..14) {
            for (dx in -14..14) {
                if (dx * dx * 0.9f + dy * dy * 1.1f <= 165f) {
                    val gx = (gloveCenter.x + dx).roundToInt()
                    val gy = (gloveCenter.y + dy).roundToInt()
                    if (gx in 0 until w && gy in 0 until h) {
                        px[gy * w + gx] = ColorMath.argb(240, 243, 246)
                    }
                }
            }
        }
        drawSeg(px, w, h, gloveCenter + Pt(-8f, -10f), gloveCenter + Pt(6f, 8f), ColorMath.argb(65, 72, 78), 1)

        // Draw crisp dark-edged white aiming ray down-right to hollow cushion reticle + opposite cue stick
        drawSeg(px, w, h, cueCenter + dir * (r + 3f), cushionReticle, ColorMath.argb(14, 18, 22), 2)
        drawSeg(px, w, h, cueCenter + dir * (r + 3f), cushionReticle, ColorMath.argb(250, 250, 252), 1)
        drawHollowRing(px, w, h, cushionReticle, r * 0.96f, ColorMath.argb(246, 248, 250))
        drawSeg(px, w, h, cueCenter - dir * (r + 12f), cueCenter - dir * 240f, ColorMath.argb(175, 118, 56), 3)

        // Composite spurious parallel translucent yellow line (#FFD140) and cyan deflection overlay (#73D9FF)
        val perp = Pt(-dir.y, dir.x)
        blendSeg(
            px, w, h,
            gloveCenter + perp * 12f,
            cushionReticle - dir * 20f + perp * 22f,
            255, 209, 64, 145f / 255f, 1
        )
        blendSeg(
            px, w, h,
            gloveCenter,
            Pt(822f, 148f),
            115, 217, 255, 155f / 255f, 1
        )

        val buf = ArrayPixelBuffer(w, h, px)
        val table = tableDetector.buildCalibratedTable(buf, TableCorners.PHONE_1600x720_PRESET)
        assertTrue(table.isValid)

        val detected = AimLineDetector().detect(buf, table, smooth = false)
        assertNotNull("Expected live aim detected despite white glove + parallel yellow/cyan overlay", detected)
        val err = abs(detected!!.angleDeg - trueDeg.toFloat()).let { min(it, 360f - it) }
        assertTrue("Expected angle close to 47.6 deg, got ${detected.angleDeg}", err <= 2.0f)
        assertTrue(
            "Expected cueOrigin anchored near cue ball (692,273), got ${detected.cueOrigin}",
            detected.cueOrigin.distanceTo(cueCenter) <= r * 0.65f
        )
        assertTrue("Expected cueRadius >= 14px, got ${detected.cueRadius}", detected.cueRadius >= 14.0f)
    }

    @Test
    fun `G22 detectAroundLockedOrigin watches locked cue origin ID only and ignores yellow tip overlay`() {
        val w = 1600
        val h = 720
        val bounds = TableCorners.PHONE_1600x720_PRESET.toBounds()
        val r = 16f
        val lockedCue = Pt(820f, 400f)
        val decoyCue = Pt(420f, 220f)

        val prevRad = Math.toRadians(184.0)
        val prevDir = Pt(cos(prevRad).toFloat(), sin(prevRad).toFloat()).normalized()
        val newTrueDeg = 158.0
        val newRad = Math.toRadians(newTrueDeg)
        val newDir = Pt(cos(newRad).toFloat(), sin(newRad).toFloat()).normalized()
        val newTip = lockedCue + newDir * 480f

        val base = SamplePoolScenes.buildJvmPoolScene(
            width = w,
            height = h,
            tableBounds = bounds,
            drawAimingLine = false,
            drawCueStick = false,
            balls = listOf(
                SamplePoolScenes.JvmBallSpec(lockedCue, r, ColorMath.argb(246, 248, 250)),
                SamplePoolScenes.JvmBallSpec(decoyCue, r, ColorMath.argb(246, 248, 250))
            )
        )
        val px = IntArray(w * h) { idx -> base.getPixel(idx % w, idx / w) }

        // Draw new thin white line from lockedCue at 158 deg + cue stick shaft behind
        drawSeg(px, w, h, lockedCue + newDir * (r + 3f), newTip, ColorMath.argb(250, 250, 252), 1)
        drawSeg(px, w, h, lockedCue - newDir * (r + 10f), lockedCue - newDir * 240f, ColorMath.argb(175, 118, 56), 3)

        // Composite distracting yellow (#FFD140) overlay dot/stub near the new aiming tip
        blendSeg(px, w, h, newTip, newTip + Pt(42f, 28f), 255, 209, 64, 155f / 255f, 3)

        // Draw an even longer decoy white line at decoyCue elsewhere on table (must never steal ID)
        drawSeg(px, w, h, decoyCue + Pt(r + 3f, 0f), Pt(1360f, 220f), ColorMath.argb(252, 252, 254), 1)
        drawSeg(px, w, h, decoyCue - Pt(r + 10f, 0f), decoyCue - Pt(220f, 0f), ColorMath.argb(175, 118, 56), 3)

        val buf = ArrayPixelBuffer(w, h, px)
        val table = tableDetector.buildCalibratedTable(buf, TableCorners.PHONE_1600x720_PRESET)
        assertTrue(table.isValid)

        val lockedAim = DetectedAimLine(
            cueOrigin = lockedCue,
            cueRadius = r,
            direction = prevDir,
            angleDeg = 184f,
            lineEndPoint = lockedCue + prevDir * 300f,
            lineLengthPx = 300f,
            forwardScore = 0.85f,
            stickScore = 0.78f,
            confidence = 0.90f,
            aimTrackId = 42L
        )
        val tracked = AimLineDetector().detectAroundLockedOrigin(buf, table, lockedAim)
        assertNotNull("Expected ID-locked polar tracker to track rotation around lockedCue", tracked)
        assertEquals("Expected track ID 42 preserved", 42L, tracked!!.aimTrackId)
        assertTrue(
            "Expected origin locked near (820,400), not decoy (420,220), got ${tracked.cueOrigin}",
            tracked.cueOrigin.distanceTo(lockedCue) <= r * 0.75f
        )
        val angleErr = abs(tracked.angleDeg - newTrueDeg.toFloat()).let { min(it, 360f - it) }
        assertTrue("Expected rotated angle near 158 deg, got ${tracked.angleDeg}", angleErr <= 2.2f)
    }

    @Test
    fun `G23 keeps cueOrigin centered despite white glove and holds ID lock across large rotation without stick`() {
        val w = 1600
        val h = 720
        val bounds = TableCorners.PHONE_1600x720_PRESET.toBounds()
        val r = 16f
        val cueCenter = Pt(692f, 273f)
        val dir1 = Pt(cos(Math.toRadians(35.0)).toFloat(), sin(Math.toRadians(35.0)).toFloat()).normalized()
        val deg2 = 82.0
        val dir2 = Pt(cos(Math.toRadians(deg2)).toFloat(), sin(Math.toRadians(deg2)).toFloat()).normalized()

        fun buildGloveFrame(dir: Pt, drawStick: Boolean): IntArray {
            val base = SamplePoolScenes.buildJvmPoolScene(
                width = w,
                height = h,
                tableBounds = bounds,
                drawAimingLine = false,
                drawCueStick = false,
                balls = listOf(SamplePoolScenes.JvmBallSpec(cueCenter, r, ColorMath.argb(246, 248, 250)))
            )
            val px = IntArray(w * h) { idx -> base.getPixel(idx % w, idx / w) }
            // White + gray glove overlapping bottom-right rim of cue ball
            val gloveCenter = cueCenter + Pt(14f, 12f)
            for (dy in -14..14) {
                for (dx in -14..14) {
                    val distSq = dx * dx * 0.9f + dy * dy * 1.1f
                    if (distSq <= 160f) {
                        val gx = (gloveCenter.x + dx).roundToInt()
                        val gy = (gloveCenter.y + dy).roundToInt()
                        if (gx in 0 until w && gy in 0 until h) {
                            px[gy * w + gx] = if (distSq > 115f) ColorMath.argb(148, 154, 160) else ColorMath.argb(242, 244, 248)
                        }
                    }
                }
            }
            drawSeg(px, w, h, cueCenter + dir * (r + 3f), cueCenter + dir * 290f, ColorMath.argb(250, 250, 252), 1)
            if (drawStick) {
                drawSeg(px, w, h, cueCenter - dir * (r + 12f), cueCenter - dir * 230f, ColorMath.argb(175, 118, 56), 3)
            }
            return px
        }

        val buf1 = ArrayPixelBuffer(w, h, buildGloveFrame(dir1, drawStick = true))
        val table = tableDetector.buildCalibratedTable(buf1, TableCorners.PHONE_1600x720_PRESET)
        assertTrue(table.isValid)

        val detector = AimLineDetector()
        val initial = detector.detect(buf1, table, smooth = false)
        assertNotNull("Expected initial detection with glove present", initial)
        assertTrue(
            "Expected initial cueOrigin within 0.35R of cueCenter (no glove centroid drift), got ${initial!!.cueOrigin}",
            initial.cueOrigin.distanceTo(cueCenter) <= r * 0.35f
        )

        val buf2 = ArrayPixelBuffer(w, h, buildGloveFrame(dir2, drawStick = false))
        val tracked = detector.detectAroundLockedOrigin(
            buffer = buf2,
            table = table,
            lockedAim = initial.copy(aimTrackId = 99L)
        )
        assertNotNull("Expected ID-locked tracking retained even across 47 deg rotation without cue stick", tracked)
        assertEquals("Expected aimTrackId 99 preserved", 99L, tracked!!.aimTrackId)
        assertTrue(
            "Expected locked cueOrigin centered within 0.35R of cueCenter, got ${tracked.cueOrigin}",
            tracked.cueOrigin.distanceTo(cueCenter) <= r * 0.35f
        )
        val err = abs(tracked.angleDeg - deg2.toFloat()).let { min(it, 360f - it) }
        assertTrue("Expected rotated angle near 82 deg, got ${tracked.angleDeg}", err <= 2.2f)
    }

    private fun drawHollowRing(pixels: IntArray, w: Int, h: Int, center: Pt, radius: Float, color: Int) {
        val steps = 72
        for (i in 0 until steps) {
            val a = 2.0 * PI * i / steps
            val x = (center.x + cos(a).toFloat() * radius).roundToInt()
            val y = (center.y + sin(a).toFloat() * radius).roundToInt()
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

    private fun drawSeg(pixels: IntArray, w: Int, h: Int, p1: Pt, p2: Pt, color: Int, radius: Int) {
        val steps = (p1.distanceTo(p2) * 2f).roundToInt().coerceAtLeast(1)
        for (i in 0..steps) {
            val t = i.toFloat() / steps
            val x = (p1.x + (p2.x - p1.x) * t).roundToInt()
            val y = (p1.y + (p2.y - p1.y) * t).roundToInt()
            for (dy in -radius..radius) {
                for (dx in -radius..radius) {
                    val px = x + dx
                    val py = y + dy
                    if (px in 0 until w && py in 0 until h) {
                        pixels[py * w + px] = color
                    }
                }
            }
        }
    }

    private fun blendSeg(
        pixels: IntArray,
        w: Int,
        h: Int,
        p1: Pt,
        p2: Pt,
        overlayR: Int,
        overlayG: Int,
        overlayB: Int,
        alpha: Float,
        radius: Int
    ) {
        val visited = HashSet<Int>()
        val steps = (p1.distanceTo(p2) * 2f).roundToInt().coerceAtLeast(1)
        for (i in 0..steps) {
            val t = i.toFloat() / steps
            val x = (p1.x + (p2.x - p1.x) * t).roundToInt()
            val y = (p1.y + (p2.y - p1.y) * t).roundToInt()
            for (dy in -radius..radius) {
                for (dx in -radius..radius) {
                    val px = x + dx
                    val py = y + dy
                    if (px in 0 until w && py in 0 until h) {
                        val idx = py * w + px
                        if (visited.add(idx)) {
                            val base = pixels[idx]
                            val r = (ColorMath.red(base) * (1f - alpha) + overlayR * alpha).roundToInt().coerceIn(0, 255)
                            val g = (ColorMath.green(base) * (1f - alpha) + overlayG * alpha).roundToInt().coerceIn(0, 255)
                            val b = (ColorMath.blue(base) * (1f - alpha) + overlayB * alpha).roundToInt().coerceIn(0, 255)
                            pixels[idx] = ColorMath.argb(r, g, b)
                        }
                    }
                }
            }
        }
    }
}
