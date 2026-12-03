package com.example.poolaimassist

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.roundToInt

class ShotPowerDetectionTest {

    private val detector = ShotPowerDetector()

    private fun baseTable(): DetectedTable = DetectedTable(
        bounds = RectBounds(320f, 150f, 1320f, 675f),
        feltColorArgb = ColorMath.argb(35, 138, 198),
        feltHue = 198f,
        feltSaturation = 0.82f,
        feltValue = 0.78f,
        confidence = 0.96f,
        isValid = true,
        aspectRatio = 1000f / 525f
    )

    private fun blankFrameWithFelt(w: Int = 1600, h: Int = 720, table: DetectedTable = baseTable()): IntArray {
        val pixels = IntArray(w * h) { ColorMath.argb(18, 22, 34) }
        val l = table.bounds.left.toInt().coerceIn(0, w - 1)
        val t = table.bounds.top.toInt().coerceIn(0, h - 1)
        val r = table.bounds.right.toInt().coerceIn(0, w - 1)
        val b = table.bounds.bottom.toInt().coerceIn(0, h - 1)
        for (y in t..b) {
            for (x in l..r) {
                pixels[y * w + x] = table.feltColorArgb
            }
        }
        return pixels
    }

    private fun paintLeftVerticalPowerBar(pixels: IntArray, w: Int, h: Int, table: DetectedTable, fillFraction: Float) {
        val trackTop = maxOf((h * 0.20f).roundToInt(), (table.bounds.top + table.bounds.height * 0.06f).roundToInt())
        val trackBottom = minOf((h * 0.88f).roundToInt(), (table.bounds.bottom - table.bounds.height * 0.08f).roundToInt())
        val trackH = trackBottom - trackTop
        val fillEndY = (trackTop + trackH * fillFraction).roundToInt().coerceIn(trackTop, trackBottom)

        for (y in trackTop..trackBottom) {
            for (x in 88..116) {
                if (y <= fillEndY) {
                    val t = (y - trackTop).toFloat() / maxOf(1, trackH)
                    val g = (210 - (t * 155f)).roundToInt().coerceIn(35, 220)
                    pixels[y * w + x] = ColorMath.argb(255, g, 18)
                } else {
                    pixels[y * w + x] = ColorMath.argb(150, 125, 95)
                }
            }
        }
    }

    @Test
    fun `idle frame without power glow or pullback returns preview default`() {
        val table = baseTable()
        val pixels = blankFrameWithFelt(table = table)
        val result = detector.detect(ArrayPixelBuffer(1600, 720, pixels), table, liveAim = null, smooth = false)
        assertFalse(result.isActivelyPulling)
        assertEquals(PowerSource.PREVIEW_DEFAULT, result.source)
        assertEquals(ShotPowerDetector.DEFAULT_PREVIEW_POWER, result.normalizedPower, 0.01f)
    }

    @Test
    fun `left vertical HUD bar reads low medium and high shot power monotonically`() {
        val table = baseTable()

        val lowPx = blankFrameWithFelt(table = table)
        paintLeftVerticalPowerBar(lowPx, 1600, 720, table, 0.28f)
        val lowRes = detector.detect(ArrayPixelBuffer(1600, 720, lowPx), table, null, smooth = false)

        val midPx = blankFrameWithFelt(table = table)
        paintLeftVerticalPowerBar(midPx, 1600, 720, table, 0.62f)
        val midRes = detector.detect(ArrayPixelBuffer(1600, 720, midPx), table, null, smooth = false)

        val highPx = blankFrameWithFelt(table = table)
        paintLeftVerticalPowerBar(highPx, 1600, 720, table, 0.94f)
        val highRes = detector.detect(ArrayPixelBuffer(1600, 720, highPx), table, null, smooth = false)

        assertTrue("Expected HUD_POWER_BAR for low pull", lowRes.isActivelyPulling && lowRes.source == PowerSource.HUD_POWER_BAR)
        assertTrue("Expected HUD_POWER_BAR for mid pull", midRes.isActivelyPulling && midRes.source == PowerSource.HUD_POWER_BAR)
        assertTrue("Expected HUD_POWER_BAR for high pull", highRes.isActivelyPulling && highRes.source == PowerSource.HUD_POWER_BAR)

        assertTrue("Expected low (~0.28) in 0.18..0.42, got ${lowRes.normalizedPower}", lowRes.normalizedPower in 0.18f..0.42f)
        assertTrue("Expected mid (~0.62) in 0.50..0.75, got ${midRes.normalizedPower}", midRes.normalizedPower in 0.50f..0.75f)
        assertTrue("Expected high (~0.94) >= 0.85, got ${highRes.normalizedPower}", highRes.normalizedPower >= 0.85f)
        assertTrue(lowRes.normalizedPower < midRes.normalizedPower && midRes.normalizedPower < highRes.normalizedPower)
    }

    @Test
    fun `top horizontal Golden Shot HUD power bar is detected accurately`() {
        val table = baseTable()
        val pixels = blankFrameWithFelt(table = table)
        val barTop = 64
        val barBottom = 86
        val xStart = 320
        val xFullEnd = 1280
        val fillEnd = (xStart + (xFullEnd - xStart) * 0.55f).roundToInt()

        for (y in barTop..barBottom) {
            for (x in xStart..fillEnd) {
                pixels[y * 1600 + x] = ColorMath.argb(255, 165, 22)
            }
        }

        val res = detector.detect(ArrayPixelBuffer(1600, 720, pixels), table, null, smooth = false)
        assertTrue(res.isActivelyPulling)
        assertEquals(PowerSource.HUD_POWER_BAR, res.source)
        assertTrue("Expected ~0.50..0.68 for top horizontal slider, got ${res.normalizedPower}", res.normalizedPower in 0.45f..0.72f)
    }

    @Test
    fun `cue stick pullback gap behind cue ball measures shot power when HUD bar absent`() {
        val table = baseTable()
        val pixels = blankFrameWithFelt(table = table)
        val cueCenter = Pt(760f, 410f)
        val r = 18f
        val liveAim = DetectedAimLine(
            cueOrigin = cueCenter,
            cueRadius = r,
            direction = Pt(1f, 0f),
            angleDeg = 0f,
            lineEndPoint = Pt(1050f, 410f),
            lineLengthPx = 290f,
            forwardScore = 0.9f,
            stickScore = 0.8f,
            confidence = 0.9f
        )

        // Paint wooden brown cue stick pulled back 4.0 * R behind cueOrigin (along -x)
        val tipX = (cueCenter.x - r * 4.0f).roundToInt()
        for (y in (cueCenter.y.roundToInt() - 4)..(cueCenter.y.roundToInt() + 4)) {
            for (x in (tipX - 240)..tipX) {
                if (x in 325 until 1315) {
                    pixels[y * 1600 + x] = ColorMath.argb(175, 118, 62)
                }
            }
        }

        val res = detector.detect(ArrayPixelBuffer(1600, 720, pixels), table, liveAim, smooth = false)
        assertTrue("Expected pullback gap detected", res.isActivelyPulling)
        assertEquals(PowerSource.CUE_PULLBACK_GAP, res.source)
        assertTrue("Expected pullback power around 0.45..0.75, got ${res.normalizedPower}", res.normalizedPower in 0.45f..0.75f)
    }
}
