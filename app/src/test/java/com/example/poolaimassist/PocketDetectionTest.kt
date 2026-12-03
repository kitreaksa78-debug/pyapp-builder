package com.example.poolaimassist

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import javax.imageio.ImageIO

class PocketDetectionTest {

    private val tableDetector = TableDetector()

    @Test
    fun `B1 1600x720 phone preset locks exact P1-P4 corners and maps all 6 pockets without scanning`() {
        val candidates = listOf(
            File("public/assets/aistudio/Screenshot_20261203_074942_9bfbe341.jpg"),
            File("../public/assets/aistudio/Screenshot_20261203_074942_9bfbe341.jpg")
        )
        val file = candidates.firstOrNull { it.exists() }
        val buffer = if (file != null) {
            val img = ImageIO.read(file)
            val pixels = IntArray(img.width * img.height)
            img.getRGB(0, 0, img.width, img.height, pixels, 0, img.width)
            ArrayPixelBuffer(img.width, img.height, pixels)
        } else {
            SamplePoolScenes.buildJvmPoolScene(width = 1600, height = 720)
        }

        val table = tableDetector.buildCalibratedTable(buffer, TableCorners.PHONE_1600x720_PRESET)
        assertTrue(table.isValid)
        assertEquals(321.5f, table.bounds.left, 1f)
        assertEquals(153.5f, table.bounds.top, 1f)
        assertEquals(1323.0f, table.bounds.right, 1f)
        assertEquals(677.5f, table.bounds.bottom, 1f)
        assertEquals(1001.5f, table.bounds.width, 1.5f)

        val pockets = TablePocketMapper.pocketsFromTable(table)
        assertEquals(DetectionStatus.MANUAL_CALIBRATED, pockets.status)
        assertEquals(6, pockets.verifiedCount)
        assertTrue(pockets.allVerified)
        assertTrue(pockets.pockets.all { it.passed })
    }

    @Test
    fun `B2 calibrated corners scale proportionally to different landscape phone resolutions`() {
        val scaled = TableCorners.PHONE_1600x720_PRESET.scaledTo(2400, 1080)
        val bounds = scaled.toBounds()
        assertEquals(321.5f * 1.5f, bounds.left, 0.5f)
        assertEquals(153.5f * 1.5f, bounds.top, 0.5f)
        assertEquals(1323.0f * 1.5f, bounds.right, 0.5f)
        assertEquals(677.5f * 1.5f, bounds.bottom, 0.5f)
    }

    @Test
    fun `B3 different table felt skins map all 6 pockets deterministically`() {
        val skins = listOf(
            ColorMath.argb(14, 138, 138),  // Classic Teal
            ColorMath.argb(24, 114, 178),  // Tournament Blue
            ColorMath.argb(22, 132, 68)    // Championship Green
        )
        for (felt in skins) {
            val buffer = SamplePoolScenes.buildJvmPoolScene(feltColor = felt)
            val table = tableDetector.detect(buffer, smooth = false)
            assertTrue(table.isValid)
            val pockets = TablePocketMapper.pocketsFromTable(table)
            assertEquals(DetectionStatus.VERIFIED, pockets.status)
            assertEquals(6, pockets.verifiedCount)
        }
    }

    @Test
    fun `B4 invalid table produces empty pocket list safely`() {
        val invalidTable = DetectedTable(
            bounds = RectBounds(0f, 0f, 0f, 0f),
            feltColorArgb = 0,
            feltHue = 0f,
            feltSaturation = 0f,
            feltValue = 0f,
            confidence = 0f,
            isValid = false,
            aspectRatio = 0f
        )
        val pockets = TablePocketMapper.pocketsFromTable(invalidTable)
        assertFalse(pockets.allVerified)
        assertEquals(0, pockets.pockets.size)
    }
}
