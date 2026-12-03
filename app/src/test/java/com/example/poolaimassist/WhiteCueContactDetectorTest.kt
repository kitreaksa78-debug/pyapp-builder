package com.example.poolaimassist

import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class WhiteCueContactDetectorTest {

    @Test
    fun whiteGuidelineFindsCueAndOnlyTheFirstLocalContact() {
        val width = 1600
        val height = 720
        val felt = ColorMath.argb(50, 140, 170)
        val white = ColorMath.argb(250, 250, 250)
        val red = ColorMath.argb(210, 42, 42)
        val pixels = IntArray(width * height) { felt }

        fun drawDisc(cx: Int, cy: Int, radius: Int, color: Int) {
            for (y in cy - radius..cy + radius) {
                for (x in cx - radius..cx + radius) {
                    if (x !in 0 until width || y !in 0 until height) continue
                    val dx = x - cx
                    val dy = y - cy
                    if (dx * dx + dy * dy <= radius * radius) pixels[y * width + x] = color
                }
            }
        }

        // Cue at (1100,360), target at (820,430); guideline connects them.
        drawDisc(1100, 360, 15, white)
        for (x in 835..1085) {
            val y = (360 + (1100 - x) * 0.25f).toInt()
            for (dy in -1..1) pixels[(y + dy) * width + x] = white
        }
        drawDisc(820, 430, 15, red)

        val hsv = ColorMath.rgbToHsv(felt)
        val table = DetectedTable(
            bounds = RectBounds(300f, 120f, 1350f, 680f),
            feltColorArgb = felt,
            feltHue = hsv[0],
            feltSaturation = hsv[1],
            feltValue = hsv[2],
            confidence = 0.95f,
            isValid = true,
            aspectRatio = 1.875f
        )
        val buffer = ArrayPixelBuffer(width, height, pixels)

        val cueCandidates = WhiteCueDetector().detectCandidates(buffer, table)
        val aim = AimLineDetector().detect(buffer, table, cueCandidates, smooth = false)
        assertNotNull("White cue guideline should be detected", aim)
        val detectedAim = aim!!
        assertTrue(abs(detectedAim.cueBall.center.x - 1100f) < 8f)
        assertTrue(abs(detectedAim.cueBall.center.y - 360f) < 8f)

        val contact = LocalContactDetector().detectFirstContact(buffer, table, detectedAim)
        assertNotNull("First local contact on the white ray should be found", contact)
        assertTrue(abs(contact!!.center.x - 820f) < 18f)
        assertTrue(abs(contact.center.y - 430f) < 18f)
    }
    @Test
    fun localContactSearchFindsCutShotTargetOutsideNarrowRayStrip() {
        val width = 1200
        val height = 600
        val felt = ColorMath.argb(50, 140, 170)
        val white = ColorMath.argb(250, 250, 250)
        val red = ColorMath.argb(210, 42, 42)
        val pixels = IntArray(width * height) { felt }

        fun drawDisc(cx: Int, cy: Int, radius: Int, color: Int) {
            for (y in cy - radius..cy + radius) {
                for (x in cx - radius..cx + radius) {
                    if (x !in 0 until width || y !in 0 until height) continue
                    val dx = x - cx
                    val dy = y - cy
                    if (dx * dx + dy * dy <= radius * radius) pixels[y * width + x] = color
                }
            }
        }

        // Cue ray is horizontal. Target centre is 20 px away from the ray,
        // which is a valid cut collision for two ~15 px radius balls.
        drawDisc(1000, 300, 15, white)
        for (x in 680..985) {
            for (dy in -1..1) pixels[(300 + dy) * width + x] = white
        }
        drawDisc(700, 320, 15, red)

        val hsv = ColorMath.rgbToHsv(felt)
        val table = DetectedTable(
            bounds = RectBounds(100f, 100f, 1100f, 550f),
            feltColorArgb = felt,
            feltHue = hsv[0],
            feltSaturation = hsv[1],
            feltValue = hsv[2],
            confidence = 0.95f,
            isValid = true,
            aspectRatio = 2.22f
        )
        val cue = Ball(100, Pt(1000f, 300f), 15f, BallType.CUE, white, "White cue")
        val aim = DetectedAimLine(
            cueBall = cue,
            direction = Pt(-1f, 0f),
            angleDeg = 180f,
            lineEndPoint = Pt(680f, 300f),
            forwardScore = 0.9f,
            stickScore = 0f,
            confidence = 0.9f
        )

        val contact = LocalContactDetector().detectFirstContact(
            ArrayPixelBuffer(width, height, pixels), table, aim
        )
        assertNotNull("Cut target outside the old narrow strip should be found", contact)
        assertTrue(kotlin.math.abs(contact!!.center.x - 700f) < 12f)
        assertTrue(kotlin.math.abs(contact.center.y - 320f) < 12f)
    }

}
