package com.example.poolaimassist

import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

class LocalContactDetectionTest {

    private val tableDetector = TableDetector()
    private val localContactDetector = LocalContactDetector()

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
        // Draw white aiming guideline from cue edge toward impact zone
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
        val decoyBall = Pt(420f, 110f) // Away from aiming line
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
}
