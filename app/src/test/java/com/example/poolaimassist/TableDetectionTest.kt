package com.example.poolaimassist

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class TableDetectionTest {

    private val detector = TableDetector()

    @Test
    fun `A1 table visible on teal felt is detected accurately`() {
        val expected = RectBounds(68f, 46f, 412f, 224f)
        val buffer = SamplePoolScenes.buildJvmPoolScene(
            width = 480,
            height = 270,
            tableBounds = expected,
            drawAimingLine = false
        )
        val result = detector.detect(buffer, smooth = false)
        assertTrue("Expected valid table, got ${result.failureReason}", result.isValid)
        assertTrue("Expected confidence >= 0.5, got ${result.confidence}", result.confidence >= 0.5f)
        assertTrue(abs(result.bounds.left - expected.left) <= 8f)
        assertTrue(abs(result.bounds.right - expected.right) <= 8f)
        assertTrue(abs(result.bounds.top - expected.top) <= 8f)
        assertTrue(abs(result.bounds.bottom - expected.bottom) <= 8f)
    }

    @Test
    fun `A2 table partially obscured along top edge by HUD banner is still detected`() {
        val expected = RectBounds(68f, 46f, 412f, 224f)
        val width = 480
        val height = 270
        val base = SamplePoolScenes.buildJvmPoolScene(
            width = width,
            height = height,
            tableBounds = expected
        )
        // Paint an opaque dark-blue notification banner overlapping top-middle rail & top strip
        val pixels = IntArray(width * height) { yx ->
            val x = yx % width
            val y = yx / width
            if (x in 130..350 && y in 24..60) ColorMath.argb(30, 35, 50) else base.getPixel(x, y)
        }
        val obscured = ArrayPixelBuffer(width, height, pixels)
        val result = detector.detect(obscured, smooth = false)
        assertTrue("Partially obscured table should still detect", result.isValid)
        assertTrue(result.bounds.width >= expected.width * 0.85f)
    }

    @Test
    fun `A3 aiming line crossing the table does not break table detection`() {
        val buffer = SamplePoolScenes.buildJvmPoolScene(
            width = 480,
            height = 270,
            drawAimingLine = true
        )
        val result = detector.detect(buffer, smooth = false)
        assertTrue(result.isValid)
        assertTrue(result.bounds.width > 300f)
        assertTrue(result.bounds.height > 140f)
    }

    @Test
    fun `A4 different screen aspect ratios detect table reliably`() {
        // 20:9 ultrawide phone
        val wide = SamplePoolScenes.buildJvmPoolScene(
            width = 600,
            height = 270,
            tableBounds = RectBounds(95f, 44f, 505f, 232f)
        )
        assertTrue(detector.detect(wide, smooth = false).isValid)

        // 4:3 tablet
        val tablet = SamplePoolScenes.buildJvmPoolScene(
            width = 480,
            height = 360,
            tableBounds = RectBounds(54f, 90f, 426f, 274f)
        )
        assertTrue(detector.detect(tablet, smooth = false).isValid)

        // Portrait 9:16
        val portrait = SamplePoolScenes.buildJvmPoolScene(
            width = 270,
            height = 480,
            tableBounds = RectBounds(48f, 92f, 222f, 396f)
        )
        assertTrue(detector.detect(portrait, smooth = false).isValid)
    }

    @Test
    fun `A5 non-table lobby screen is rejected`() {
        val noTable = SamplePoolScenes.buildJvmPoolScene(omitTable = true)
        val result = detector.detect(noTable, smooth = false)
        assertFalse(result.isValid)
    }
}
