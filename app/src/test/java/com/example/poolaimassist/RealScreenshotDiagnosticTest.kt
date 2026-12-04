package com.example.poolaimassist

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Programmatic 1600x720 regressions validating all core 8 Ball Pool scenarios
 * (long cut shot with white guide stub, break shot, short near-rail cut, and 2-rail bank kick hit)
 * without bundling any external screenshot assets.
 */
class RealScreenshotDiagnosticTest {

    private fun dirDeg(dir: Pt): Float =
        ((atan2(dir.y.toDouble(), dir.x.toDouble()) * 180.0 / PI).toFloat() + 360f) % 360f

    private fun drawLinePixels(pixels: IntArray, w: Int, h: Int, p1: Pt, p2: Pt, color: Int, halfWidth: Int = 1) {
        val steps = (p1.distanceTo(p2) * 2.5f).roundToInt().coerceAtLeast(1)
        for (i in 0..steps) {
            val t = i.toFloat() / steps
            val x = (p1.x + (p2.x - p1.x) * t).roundToInt()
            val y = (p1.y + (p2.y - p1.y) * t).roundToInt()
            for (dy in -halfWidth..halfWidth) {
                for (dx in -halfWidth..halfWidth) {
                    val px = x + dx
                    val py = y + dy
                    if (px in 0 until w && py in 0 until h) {
                        pixels[py * w + px] = color
                    }
                }
            }
        }
    }

    @Test
    fun `1600x720 long cut shot verifies white aim line and post-contact stub trajectory`() {
        val w = 1600
        val h = 720
        val bounds = TableCorners.PHONE_1600x720_PRESET.toBounds()
        val r = 17f
        val cueCenter = Pt(1213f, 346f)
        val targetCenter = Pt(637f, 439f)
        val aimRad = 170.2 * PI / 180.0
        val aimDir = Pt(cos(aimRad).toFloat(), sin(aimRad).toFloat())
        val ghostApprox = Pt(671f, 441f)
        val objRad = 186.5 * PI / 180.0
        val objStubDir = Pt(cos(objRad).toFloat(), sin(objRad).toFloat())

        val base = SamplePoolScenes.buildJvmPoolScene(
            width = w,
            height = h,
            tableBounds = bounds,
            drawAimingLine = false,
            drawCueStick = false,
            balls = listOf(
                SamplePoolScenes.JvmBallSpec(cueCenter, r, ColorMath.argb(246, 248, 250)),
                SamplePoolScenes.JvmBallSpec(targetCenter, r, ColorMath.argb(215, 36, 40))
            )
        )
        val pixels = IntArray(w * h) { idx -> base.getPixel(idx % w, idx / w) }
        drawLinePixels(pixels, w, h, cueCenter + aimDir * (r + 3f), ghostApprox, ColorMath.argb(248, 248, 250), 1)
        drawLinePixels(pixels, w, h, cueCenter - aimDir * (r + 10f), cueCenter - aimDir * 240f, ColorMath.argb(175, 118, 56), 3)
        drawLinePixels(pixels, w, h, targetCenter + objStubDir * (r + 2f), targetCenter + objStubDir * (r * 3.0f), ColorMath.argb(250, 250, 252), 0)

        val buffer = ArrayPixelBuffer(w, h, pixels)
        val table = TableDetector().buildCalibratedTable(buffer, TableCorners.PHONE_1600x720_PRESET)
        assertTrue(table.isValid)
        val pockets = TablePocketMapper.pocketsFromTable(table)

        val liveAim = AimLineDetector().detect(buffer, table, smooth = false)
        assertNotNull(liveAim)
        assertTrue("Expected aim ~160..185 deg, got ${liveAim!!.angleDeg}", liveAim.angleDeg in 160f..185f)

        val contactBall = LocalContactDetector().findContactAlongRay(
            buffer = buffer,
            table = table,
            rayOrigin = liveAim.cueOrigin,
            rayDir = liveAim.direction,
            cueRadius = liveAim.cueRadius,
            suggestedEndPoint = liveAim.lineEndPoint
        )
        assertNotNull(contactBall)

        val traj = TrajectoryCalculator().calculateTwoStage(table, pockets, liveAim, contactBall)
        assertTrue(traj.isLiveAimActive && traj.localContactDetected)
        val guide = traj.shotGuides.first()
        val objDeg = dirDeg(guide.objectBallDirection)
        assertTrue("Expected object ball direction 183..191 deg, got $objDeg", objDeg in 183f..191f)
    }

    @Test
    fun `1600x720 break shot aligns 4 corners detects white aim line and rack apex contact`() {
        val w = 1600
        val h = 720
        val bounds = TableCorners.PHONE_1600x720_PRESET.toBounds()
        val r = 17f
        val cueCenter = Pt(558f, 414f)
        val apexCenter = Pt(1066f, 414f)

        val base = SamplePoolScenes.buildJvmPoolScene(
            width = w,
            height = h,
            tableBounds = bounds,
            drawAimingLine = false,
            drawCueStick = false,
            balls = listOf(
                SamplePoolScenes.JvmBallSpec(cueCenter, r, ColorMath.argb(246, 248, 250)),
                SamplePoolScenes.JvmBallSpec(apexCenter, r, ColorMath.argb(235, 195, 25))
            )
        )
        val pixels = IntArray(w * h) { idx -> base.getPixel(idx % w, idx / w) }
        drawLinePixels(pixels, w, h, Pt(cueCenter.x + r + 3f, cueCenter.y), Pt(apexCenter.x - r, apexCenter.y), ColorMath.argb(248, 248, 250), 1)
        drawLinePixels(pixels, w, h, Pt(cueCenter.x - r - 10f, cueCenter.y), Pt(cueCenter.x - 240f, cueCenter.y), ColorMath.argb(175, 118, 56), 3)

        val buffer = ArrayPixelBuffer(w, h, pixels)
        val table = TableDetector().buildCalibratedTable(buffer, TableCorners.PHONE_1600x720_PRESET)
        assertTrue(table.isValid)
        val pockets = TablePocketMapper.pocketsFromTable(table)

        val liveAim = AimLineDetector().detect(buffer, table, smooth = false)
        assertNotNull(liveAim)
        assertTrue("Expected horizontal break angle near 0/360, got ${liveAim!!.angleDeg}", liveAim.angleDeg <= 5f || liveAim.angleDeg >= 355f)

        val contactBall = LocalContactDetector().findContactAlongRay(
            buffer = buffer,
            table = table,
            rayOrigin = liveAim.cueOrigin,
            rayDir = liveAim.direction,
            cueRadius = liveAim.cueRadius,
            suggestedEndPoint = liveAim.lineEndPoint
        )
        assertNotNull(contactBall)

        val traj = TrajectoryCalculator().calculateTwoStage(table, pockets, liveAim, contactBall)
        assertTrue(traj.localContactDetected)
        val objDeg = dirDeg(traj.shotGuides.first().objectBallDirection)
        assertTrue("Expected break direction near 0/360, got $objDeg", objDeg <= 2.5f || objDeg >= 357.5f)
    }

    @Test
    fun `1600x720 short near-rail vertical cut shot aligns object ball stub trajectory`() {
        val w = 1600
        val h = 720
        val bounds = TableCorners.PHONE_1600x720_PRESET.toBounds()
        val r = 17f
        val cueCenter = Pt(428f, 286f)
        val targetCenter = Pt(421f, 200f)
        val dir = (Pt(431f, 232f) - cueCenter).normalized()
        val objRad = 254.0 * PI / 180.0
        val objStubDir = Pt(cos(objRad).toFloat(), sin(objRad).toFloat())

        val base = SamplePoolScenes.buildJvmPoolScene(
            width = w,
            height = h,
            tableBounds = bounds,
            drawAimingLine = false,
            drawCueStick = false,
            balls = listOf(
                SamplePoolScenes.JvmBallSpec(cueCenter, r, ColorMath.argb(246, 248, 250)),
                SamplePoolScenes.JvmBallSpec(targetCenter, r, ColorMath.argb(215, 36, 40))
            )
        )
        val pixels = IntArray(w * h) { idx -> base.getPixel(idx % w, idx / w) }
        drawLinePixels(pixels, w, h, cueCenter + dir * (r + 3f), Pt(431f, 232f), ColorMath.argb(248, 248, 250), 1)
        drawLinePixels(pixels, w, h, cueCenter - dir * (r + 10f), cueCenter - dir * 200f, ColorMath.argb(175, 118, 56), 3)
        drawLinePixels(pixels, w, h, targetCenter + objStubDir * (r + 1.5f), targetCenter + objStubDir * (r * 2.5f), ColorMath.argb(250, 250, 252), 0)

        val buffer = ArrayPixelBuffer(w, h, pixels)
        val table = TableDetector().buildCalibratedTable(buffer, TableCorners.PHONE_1600x720_PRESET)
        val pockets = TablePocketMapper.pocketsFromTable(table)
        val liveAim = AimLineDetector().detect(buffer, table, smooth = false)
        assertNotNull(liveAim)

        val contactBall = LocalContactDetector().findContactAlongRay(
            buffer = buffer,
            table = table,
            rayOrigin = liveAim!!.cueOrigin,
            rayDir = liveAim.direction,
            cueRadius = liveAim.cueRadius,
            suggestedEndPoint = liveAim.lineEndPoint
        )
        assertNotNull(contactBall)
        val traj = TrajectoryCalculator().calculateTwoStage(table, pockets, liveAim, contactBall)
        val objDeg = dirDeg(traj.shotGuides.first().objectBallDirection)
        assertTrue("Expected cut angle 250..258 deg, got $objDeg", objDeg in 250f..258f)
    }

    @Test
    fun `1600x720 bank kick shot traces multi-cushion reflection into object ball contact`() {
        val w = 1600
        val h = 720
        val bounds = TableCorners.PHONE_1600x720_PRESET.toBounds()
        val r = 17f
        val cueCenter = Pt(670f, 337f)
        val aimRad = 58.1 * PI / 180.0
        val dir = Pt(cos(aimRad).toFloat(), sin(aimRad).toFloat())
        val targetCenter = Pt(1174f, 251f)

        val base = SamplePoolScenes.buildJvmPoolScene(
            width = w,
            height = h,
            tableBounds = bounds,
            drawAimingLine = false,
            drawCueStick = false,
            balls = listOf(
                SamplePoolScenes.JvmBallSpec(cueCenter, r, ColorMath.argb(246, 248, 250)),
                SamplePoolScenes.JvmBallSpec(targetCenter, r, ColorMath.argb(122, 48, 178))
            )
        )
        val pixels = IntArray(w * h) { idx -> base.getPixel(idx % w, idx / w) }
        drawLinePixels(pixels, w, h, cueCenter + dir * (r + 3f), cueCenter + dir * 355f, ColorMath.argb(248, 248, 250), 1)
        drawLinePixels(pixels, w, h, cueCenter - dir * (r + 10f), cueCenter - dir * 240f, ColorMath.argb(175, 118, 56), 3)

        val buffer = ArrayPixelBuffer(w, h, pixels)
        val table = TableDetector().buildCalibratedTable(buffer, TableCorners.PHONE_1600x720_PRESET)
        val pockets = TablePocketMapper.pocketsFromTable(table)
        val liveAim = AimLineDetector().detect(buffer, table, smooth = false)
        assertNotNull(liveAim)
        assertTrue("Expected aim ~56..60 deg, got ${liveAim!!.angleDeg}", liveAim.angleDeg in 56f..60f)

        val contactBall = LocalContactDetector().findContactAlongRay(
            buffer = buffer,
            table = table,
            rayOrigin = liveAim.cueOrigin,
            rayDir = liveAim.direction,
            cueRadius = liveAim.cueRadius,
            suggestedEndPoint = liveAim.lineEndPoint
        )
        val traj = TrajectoryCalculator().calculateTwoStage(table, pockets, liveAim, contactBall)
        assertTrue("Expected bank path >= 3 pts", traj.liveAimCushionPath.size >= 3)
        assertTrue("Expected leg-2 contact on ball near (1174, 251)", traj.localContactDetected && contactBall != null)
        assertTrue(contactBall!!.center.distanceTo(targetCenter) <= 22f)
    }
}
