package com.example.poolaimassist

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PocketDetectionTest {

    private val tableDetector = TableDetector()
    private val pocketDetector = SixPocketDetector()

    @Test
    fun `B1 all six pockets visible returns VERIFIED with 6 of 6`() {
        val buffer = SamplePoolScenes.buildJvmPoolScene()
        val table = tableDetector.detect(buffer, smooth = false)
        assertTrue(table.isValid)

        val pockets = pocketDetector.detect(buffer, table, singleFrameMode = true)
        assertEquals(DetectionStatus.VERIFIED, pockets.status)
        assertEquals(6, pockets.verifiedCount)
        assertEquals("SIX POCKETS VERIFIED", pockets.statusMessage)
        assertTrue(pockets.pockets.all { it.passed && it.confidence >= 0.50f })
    }

    @Test
    fun `B2 one pocket partially obstructed fails verification and identifies pocket`() {
        val buffer = SamplePoolScenes.buildJvmPoolScene(obstructPocketIndex = 3)
        val table = tableDetector.detect(buffer, smooth = false)
        assertTrue(table.isValid)

        val pockets = pocketDetector.detect(buffer, table, singleFrameMode = true)
        assertNotEquals(DetectionStatus.VERIFIED, pockets.status)
        assertTrue(pockets.verifiedCount < 6)
        val p3 = pockets.pockets.first { it.index == 3 }
        assertFalse("Pocket 3 should fail when obstructed", p3.passed)
        assertTrue(pockets.statusMessage.contains("P3") || (pockets.failureSummary?.contains("P3") == true))
    }

    @Test
    fun `B3 dark shadows along top rail still evaluates pockets reliably`() {
        val buffer = SamplePoolScenes.buildJvmPoolScene(
            feltColor = ColorMath.argb(122, 30, 42),
            railColor = ColorMath.argb(74, 32, 24),
            includeDarkShadowBand = true
        )
        val table = tableDetector.detect(buffer, smooth = false)
        assertTrue(table.isValid)

        val pockets = pocketDetector.detect(buffer, table, singleFrameMode = true)
        assertEquals(6, pockets.pockets.size)
        // Bottom pockets unaffected by top shadow band must still pass
        val bottomPassed = pockets.pockets.filter { it.index in 4..6 }.count { it.passed }
        assertEquals(3, bottomPassed)
    }

    @Test
    fun `B4 different table felt skins verify all six pockets`() {
        val skins = listOf(
            ColorMath.argb(14, 138, 138),  // Classic Teal
            ColorMath.argb(24, 114, 178),  // Tournament Blue
            ColorMath.argb(22, 132, 68)    // Championship Green
        )
        for (felt in skins) {
            pocketDetector.reset()
            val buffer = SamplePoolScenes.buildJvmPoolScene(feltColor = felt)
            val table = tableDetector.detect(buffer, smooth = false)
            assertTrue(table.isValid)
            val pockets = pocketDetector.detect(buffer, table, singleFrameMode = true)
            assertEquals("Skin $felt should verify 6 pockets", DetectionStatus.VERIFIED, pockets.status)
            assertEquals(6, pockets.verifiedCount)
        }
    }

    @Test
    fun `B5 incorrect table boundary rejects pocket verification`() {
        val buffer = SamplePoolScenes.buildJvmPoolScene()
        val wrongTable = DetectedTable(
            bounds = RectBounds(10f, 10f, 150f, 90f),
            feltColorArgb = ColorMath.argb(14, 138, 138),
            feltHue = 180f,
            feltSaturation = 0.8f,
            feltValue = 0.54f,
            confidence = 0.7f,
            isValid = true,
            aspectRatio = 1.75f
        )
        val pockets = pocketDetector.detect(buffer, wrongTable, singleFrameMode = true)
        assertNotEquals(DetectionStatus.VERIFIED, pockets.status)
        assertTrue(pockets.verifiedCount < 6)
    }
}
