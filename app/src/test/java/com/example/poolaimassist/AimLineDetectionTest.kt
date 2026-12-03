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
