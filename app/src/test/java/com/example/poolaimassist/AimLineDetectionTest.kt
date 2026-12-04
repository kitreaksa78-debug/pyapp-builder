package com.example.poolaimassist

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
}
