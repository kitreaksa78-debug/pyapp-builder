package com.example.poolaimassist

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PocketDetectionTest {

    private val tableDetector = TableDetector()

    @Test
    fun `B1 1600x720 phone preset locks exact P1-P4 corners and maps all 6 pockets without scanning`() {
        val buffer = SamplePoolScenes.buildJvmPoolScene(
            width = 1600,
            height = 720,
            tableBounds = TableCorners.PHONE_1600x720_PRESET.toBounds()
        )

        val table = tableDetector.buildCalibratedTable(buffer, TableCorners.PHONE_1600x720_PRESET)
        assertTrue(table.isValid)
        assertEquals(318.0f, table.bounds.left, 1f)
        assertEquals(150.0f, table.bounds.top, 1f)
        assertEquals(1329.0f, table.bounds.right, 1f)
        assertEquals(677.0f, table.bounds.bottom, 1f)
        assertEquals(1011.0f, table.bounds.width, 1.5f)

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
        assertEquals(318.0f * 1.5f, bounds.left, 0.5f)
        assertEquals(150.0f * 1.5f, bounds.top, 0.5f)
        assertEquals(1329.0f * 1.5f, bounds.right, 0.5f)
        assertEquals(677.0f * 1.5f, bounds.bottom, 0.5f)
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

    @Test
    fun `B5 sloped cushion nose highlight and shadow sets 19_5px inset, centered pockets, and pockets Top-Middle shot`() {
        val w = 1600
        val h = 720
        val bounds = TableCorners.PHONE_1600x720_PRESET.toBounds() // 318, 150, 1329, 677
        val base = SamplePoolScenes.buildJvmPoolScene(
            width = w,
            height = h,
            tableBounds = bounds,
            feltColor = ColorMath.argb(34, 118, 162),
            drawAimingLine = false
        )
        val pixels = IntArray(w * h) { idx -> base.getPixel(idx % w, idx / w) }

        // Render authentic 8 Ball Pool sloped cushion lip + bright nose highlight (@d=18..19) + dark inner shadow (@d=20..22)
        val cushionCloth = ColorMath.argb(42, 122, 165)
        val noseHighlight = ColorMath.argb(95, 195, 238)
        val noseShadow = ColorMath.argb(8, 65, 95)

        for (x in 340..1308) {
            for (d in 1..17) {
                pixels[(150 + d) * w + x] = cushionCloth
                pixels[(677 - d) * w + x] = cushionCloth
            }
            for (d in 18..19) {
                pixels[(150 + d) * w + x] = noseHighlight
                pixels[(677 - d) * w + x] = noseHighlight
            }
            for (d in 20..22) {
                pixels[(150 + d) * w + x] = noseShadow
                pixels[(677 - d) * w + x] = noseShadow
            }
        }
        for (y in 172..655) {
            for (d in 1..17) {
                pixels[y * w + (318 + d)] = cushionCloth
                pixels[y * w + (1329 - d)] = cushionCloth
            }
            pixels[y * w + (318 + 18)] = noseHighlight
            pixels[y * w + (1329 - 18)] = noseHighlight
            for (d in 19..21) {
                pixels[y * w + (318 + d)] = noseShadow
                pixels[y * w + (1329 - d)] = noseShadow
            }
        }

        val buffer = ArrayPixelBuffer(w, h, pixels)
        val table = tableDetector.buildCalibratedTable(buffer, TableCorners.PHONE_1600x720_PRESET)
        assertTrue(table.isValid)
        assertTrue(
            "Expected measured cushion nose inset ~19..21px, got ${table.cushionInsetPx}",
            table.cushionInsetPx in 18.5f..21.5f
        )

        val pockets = TablePocketMapper.pocketsFromTable(table)
        val tl = pockets.pockets.first { it.id == PocketId.TOP_LEFT }.center
        val tm = pockets.pockets.first { it.id == PocketId.TOP_MIDDLE }.center
        val br = pockets.pockets.first { it.id == PocketId.BOTTOM_RIGHT }.center
        assertTrue("TL should shift inward onto pocket cup (~328,160), got $tl", tl.x in 326f..330f && tl.y in 158f..162f)
        assertTrue("TM should sit centered at (~823.5,152.3), got $tm", tm.x in 822f..825f && tm.y in 151f..154f)
        assertTrue("BR should shift inward onto pocket cup (~1319,667), got $br", br.x in 1317f..1321f && br.y in 665f..669f)

        // Verify the exact 16:28:51 cut shot into Top-Middle pockets cleanly instead of falsely bouncing 3 rails
        val target = Ball(999, Pt(765f, 251f), 17f, BallType.SOLID, ColorMath.argb(24, 148, 52), "Target")
        val aim = DetectedAimLine(
            cueOrigin = Pt(751f, 412f),
            cueRadius = 17f,
            direction = (Pt(744f, 279f) - Pt(751f, 412f)).normalized(),
            angleDeg = 266.8f,
            lineEndPoint = Pt(744f, 279f),
            lineLengthPx = 133f,
            forwardScore = 0.85f,
            stickScore = 0.70f,
            confidence = 0.85f
        )
        val traj = TrajectoryCalculator().calculateTwoStage(table, pockets, aim, target)
        assertTrue(traj.localContactDetected)
        val guide = traj.shotGuides.first()
        assertEquals(PocketId.TOP_MIDDLE, guide.pocketsHitAfterBank?.id)
    }
}
