package com.example.poolaimassist

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

class AutoPlayPlannerTest {

    private val planner = AutoPlayShotPlanner()

    private fun fillDisc(
        pixels: IntArray,
        w: Int,
        h: Int,
        cx: Float,
        cy: Float,
        r: Float,
        color: Int
    ) {
        val rInt = r.roundToInt() + 1
        val rSq = r * r
        for (dy in -rInt..rInt) {
            val py = (cy + dy).roundToInt()
            if (py !in 0 until h) continue
            for (dx in -rInt..rInt) {
                if (dx * dx + dy * dy <= rSq) {
                    val px = (cx + dx).roundToInt()
                    if (px in 0 until w) {
                        pixels[py * w + px] = color
                    }
                }
            }
        }
    }

    private fun drawHudSolidBall(pixels: IntArray, w: Int, h: Int, cx: Float, cy: Float, r: Float, color: Int) {
        fillDisc(pixels, w, h, cx, cy, r, color)
        fillDisc(pixels, w, h, cx, cy, r * 0.28f, ColorMath.argb(245, 245, 245))
    }

    private fun drawHudStripeBall(pixels: IntArray, w: Int, h: Int, cx: Float, cy: Float, r: Float, color: Int) {
        fillDisc(pixels, w, h, cx, cy, r, ColorMath.argb(246, 248, 250))
        val rInt = r.roundToInt() + 1
        val rSq = r * r
        for (dy in -rInt..rInt) {
            if (abs(dy) > r * 0.42f) continue
            val py = (cy + dy).roundToInt()
            if (py !in 0 until h) continue
            for (dx in -rInt..rInt) {
                if (dx * dx + dy * dy <= rSq) {
                    val px = (cx + dx).roundToInt()
                    if (px in 0 until w) {
                        pixels[py * w + px] = color
                    }
                }
            }
        }
        fillDisc(pixels, w, h, cx, cy, r * 0.28f, ColorMath.argb(245, 245, 245))
    }

    private fun drawEmptyHudSlot(pixels: IntArray, w: Int, h: Int, cx: Float, cy: Float, r: Float) {
        fillDisc(pixels, w, h, cx, cy, r, ColorMath.argb(18, 22, 30))
    }

    private fun drawTurnAvatarBorder(pixels: IntArray, w: Int, h: Int, cx: Float, cy: Float, halfW: Float, halfH: Float, color: Int) {
        val x0 = (cx - halfW).roundToInt().coerceIn(0, w - 1)
        val x1 = (cx + halfW).roundToInt().coerceIn(0, w - 1)
        val y0 = (cy - halfH).roundToInt().coerceIn(0, h - 1)
        val y1 = (cy + halfH).roundToInt().coerceIn(0, h - 1)
        for (t in 0..3) {
            for (x in x0..x1) {
                if (y0 + t < h) pixels[(y0 + t) * w + x] = color
                if (y1 - t >= 0) pixels[(y1 - t) * w + x] = color
            }
            for (y in y0..y1) {
                if (x0 + t < w) pixels[y * w + (x0 + t)] = color
                if (x1 - t >= 0) pixels[y * w + (x1 - t)] = color
            }
        }
    }

    private fun testTable1600x720(buffer: PixelBuffer): Pair<DetectedTable, PocketDetectionResult> {
        val td = TableDetector()
        val table = td.buildCalibratedTable(buffer, TableCorners.PHONE_1600x720_PRESET)
        val pockets = TablePocketMapper.pocketsFromTable(table)
        return table to pockets
    }

    @Test
    fun `AP1 detects Player One SOLIDS vs STRIPES from HUD trays and transitions to EIGHT_ONLY when group cleared`() {
        val w = 1600
        val h = 720
        val bounds = TableCorners.PHONE_1600x720_PRESET.toBounds()
        val r = 17f
        val cueCenter = Pt(560f, 390f)
        val solidBall = Pt(920f, 360f)
        val stripeBall = Pt(1100f, 450f)
        val eightBall = Pt(800f, 360f)

        val base = SamplePoolScenes.buildJvmPoolScene(
            width = w,
            height = h,
            tableBounds = bounds,
            drawAimingLine = false,
            drawCueStick = false,
            balls = listOf(
                SamplePoolScenes.JvmBallSpec(cueCenter, r, ColorMath.argb(246, 248, 250)),
                SamplePoolScenes.JvmBallSpec(solidBall, r, ColorMath.argb(220, 42, 42)),
                SamplePoolScenes.JvmBallSpec(eightBall, r, ColorMath.argb(20, 22, 26))
            )
        )
        val pixels = IntArray(w * h) { idx -> base.getPixel(idx % w, idx / w) }
        drawHudStripeBall(pixels, w, h, stripeBall.x, stripeBall.y, r, ColorMath.argb(42, 165, 58))

        val slotY = bounds.top - maxOf(22f, bounds.height * 0.115f)
        val slotR = (bounds.height * 0.032f)
        val p1Start = bounds.left + bounds.width * 0.024f
        val p1Step = (bounds.width * (0.296f - 0.024f)) / 6f
        val p2Start = bounds.right - bounds.width * 0.296f
        val p2Step = (bounds.width * (0.296f - 0.024f)) / 6f

        val solidColors = listOf(
            ColorMath.argb(28, 108, 215),
            ColorMath.argb(220, 40, 42),
            ColorMath.argb(128, 42, 178),
            ColorMath.argb(235, 130, 28),
            ColorMath.argb(150, 42, 34)
        )
        for (i in 0..6) {
            val cx = p1Start + i * p1Step
            if (i < 5) drawHudSolidBall(pixels, w, h, cx, slotY, slotR, solidColors[i])
            else drawEmptyHudSlot(pixels, w, h, cx, slotY, slotR)
        }
        val stripeColors = listOf(
            ColorMath.argb(38, 152, 54),
            ColorMath.argb(128, 42, 178),
            ColorMath.argb(220, 40, 42),
            ColorMath.argb(238, 198, 26)
        )
        for (i in 0..6) {
            val cx = p2Start + i * p2Step
            if (i >= 3) drawHudStripeBall(pixels, w, h, cx, slotY, slotR, stripeColors[i - 3])
            else drawEmptyHudSlot(pixels, w, h, cx, slotY, slotR)
        }
        drawTurnAvatarBorder(
            pixels, w, h,
            bounds.left + bounds.width * 0.370f,
            bounds.top - bounds.height * 0.175f,
            bounds.width * 0.034f,
            bounds.height * 0.072f,
            ColorMath.argb(24, 240, 64)
        )

        val buffer = ArrayPixelBuffer(w, h, pixels)
        val (table, _) = testTable1600x720(buffer)
        val scanner = FullTableAutoPlayScanner()
        val (hud, detectedBalls) = scanner.inspectHudAndTable(buffer, table)

        assertEquals(PlayerBallGroup.SOLIDS, hud.playerOneGroup)
        assertEquals(5, hud.playerOneRemainingCount)
        assertTrue("Expected Player One turn border to be recognized", hud.isPlayerOneTurn)
        assertTrue(detectedBalls.any { it.type == BallType.SOLID })
        assertTrue(detectedBalls.any { it.type == BallType.STRIPE })
        assertTrue(detectedBalls.any { it.type == BallType.EIGHT })

        // Now clear P1's HUD tray and remove all SOLID balls from table -> must transition to EIGHT_ONLY!
        for (i in 0..6) {
            drawEmptyHudSlot(pixels, w, h, p1Start + i * p1Step, slotY, slotR)
        }
        val clearedBase = SamplePoolScenes.buildJvmPoolScene(
            width = w,
            height = h,
            tableBounds = bounds,
            drawAimingLine = false,
            drawCueStick = false,
            balls = listOf(
                SamplePoolScenes.JvmBallSpec(cueCenter, r, ColorMath.argb(246, 248, 250)),
                SamplePoolScenes.JvmBallSpec(eightBall, r, ColorMath.argb(20, 22, 26))
            )
        )
        val clearedPixels = IntArray(w * h) { idx -> clearedBase.getPixel(idx % w, idx / w) }
        drawHudStripeBall(clearedPixels, w, h, stripeBall.x, stripeBall.y, r, ColorMath.argb(42, 165, 58))
        for (i in 0..6) {
            drawEmptyHudSlot(clearedPixels, w, h, p1Start + i * p1Step, slotY, slotR)
            val cx2 = p2Start + i * p2Step
            if (i >= 3) drawHudStripeBall(clearedPixels, w, h, cx2, slotY, slotR, stripeColors[i - 3])
            else drawEmptyHudSlot(clearedPixels, w, h, cx2, slotY, slotR)
        }
        val (clearedHud, _) = scanner.inspectHudAndTable(ArrayPixelBuffer(w, h, clearedPixels), table)
        assertEquals(PlayerBallGroup.EIGHT_ONLY, clearedHud.playerOneGroup)
    }

    @Test
    fun `AP2 planner NEVER shoots opponent balls or 8-ball while group balls remain and shoots 8-ball last`() {
        val dummyBuf = SamplePoolScenes.buildJvmPoolScene(
            width = 1600,
            height = 720,
            tableBounds = TableCorners.PHONE_1600x720_PRESET.toBounds(),
            drawAimingLine = false,
            drawCueStick = false,
            balls = emptyList()
        )
        val (table, pockets) = testTable1600x720(dummyBuf)
        val r = 17f
        val cue = Ball(1, Pt(820f, 360f), r, BallType.CUE, ColorMath.argb(245, 245, 245), "Cue")
        // Put an opponent STRIPE ball & the 8-BALL dead-straight in front of corner pockets
        val easyOpponent = Ball(2, Pt(1260f, 200f), r, BallType.STRIPE, ColorMath.argb(30, 170, 60), "Stripe")
        val easyEight = Ball(3, Pt(1240f, 600f), r, BallType.EIGHT, ColorMath.argb(20, 20, 20), "8")
        // Put our ONLY SOLID ball at a slightly angled shot toward Bottom-Middle
        val ourSolid = Ball(4, Pt(740f, 520f), r, BallType.SOLID, ColorMath.argb(220, 40, 40), "Solid")

        val balls = listOf(cue, easyOpponent, easyEight, ourSolid)
        val planForSolids = planner.findBestAutoShot(table, pockets, balls, PlayerBallGroup.SOLIDS)
        assertNotNull(planForSolids)
        assertEquals(ourSolid.id, planForSolids!!.targetBall.id)
        assertNotEquals(BallType.STRIPE, planForSolids.targetBall.type)
        assertNotEquals(BallType.EIGHT, planForSolids.targetBall.type)

        // Open table must also NEVER pick the 8-ball
        val planOpen = planner.findBestAutoShot(table, pockets, listOf(cue, easyEight), PlayerBallGroup.OPEN_TABLE)
        assertEquals(null, planOpen)

        // When EIGHT_ONLY (our group finished), MUST pick the 8-ball!
        val planEightLast = planner.findBestAutoShot(
            table,
            pockets,
            listOf(cue, easyOpponent, easyEight),
            PlayerBallGroup.EIGHT_ONLY
        )
        assertNotNull(planEightLast)
        assertEquals(BallType.EIGHT, planEightLast!!.targetBall.type)
    }

    @Test
    fun `AP3 blocked direct pocket automatically switches to clear 1-cushion Bank Shot or alternative pocket`() {
        val dummyBuf = SamplePoolScenes.buildJvmPoolScene(
            width = 1600,
            height = 720,
            tableBounds = TableCorners.PHONE_1600x720_PRESET.toBounds(),
            drawAimingLine = false,
            drawCueStick = false,
            balls = emptyList()
        )
        val (table, pockets) = testTable1600x720(dummyBuf)
        val r = 17f

        // Cue at (640, 340), our SOLID at (724, 340).
        // Wall off TOP_RIGHT and BOTTOM_RIGHT direct pockets with opponent STRIPES,
        // and block BOTTOM_MIDDLE / TOP_LEFT / BOTTOM_LEFT with blockers while leaving the
        // 1-cushion BANK off the BOTTOM rail straight into TOP_MIDDLE (824, 147) 100% open!
        val cue = Ball(1, Pt(636f, 274f), r, BallType.CUE, ColorMath.argb(245, 245, 245), "Cue")
        val target = Ball(2, Pt(724f, 360f), r, BallType.SOLID, ColorMath.argb(220, 40, 40), "Solid")
        val blockerTopRight = Ball(3, Pt(960f, 275f), r, BallType.STRIPE, ColorMath.argb(30, 170, 60), "B1")
        val blockerBotRight = Ball(4, Pt(960f, 490f), r, BallType.STRIPE, ColorMath.argb(30, 170, 60), "B2")
        val blockerTopMid = Ball(5, Pt(775f, 252f), r, BallType.STRIPE, ColorMath.argb(30, 170, 60), "B3")
        val blockerTopLeft = Ball(6, Pt(520f, 255f), r, BallType.STRIPE, ColorMath.argb(30, 170, 60), "B4")
        val blockerBotLeft = Ball(7, Pt(520f, 520f), r, BallType.STRIPE, ColorMath.argb(30, 170, 60), "B5")
        val blockerBotMid = Ball(8, Pt(805f, 620f), r, BallType.STRIPE, ColorMath.argb(30, 170, 60), "B6")
        val blockerBankTopRight = Ball(9, Pt(1070f, 502f), r, BallType.STRIPE, ColorMath.argb(30, 170, 60), "B7")

        // Align cue cleanly for the bank off bottom rail -> Top-Middle:
        val bankWallY = table.bounds.bottom - table.cushionInsetPx - r * 0.96f
        val topMid = pockets.pockets.first { it.id == PocketId.TOP_MIDDLE }.center
        val bankBounceX = target.center.x + (topMid.x - target.center.x) * ((bankWallY - target.center.y) / ((bankWallY - target.center.y) + (bankWallY - topMid.y)))
        val bankObjDir = (Pt(bankBounceX, bankWallY) - target.center).normalized()
        val bankGhost = target.center - bankObjDir * (r * 2f)
        val alignedCue = Ball(1, bankGhost - bankObjDir * 110f, r, BallType.CUE, ColorMath.argb(245, 245, 245), "Cue")

        val balls = listOf(
            alignedCue, target,
            blockerTopRight, blockerBotRight, blockerTopMid, blockerTopLeft, blockerBotLeft, blockerBotMid, blockerBankTopRight
        )

        val plan = planner.findBestAutoShot(table, pockets, balls, PlayerBallGroup.SOLIDS)
        assertNotNull("Expected planner to discover unblocked 1-cushion bank shot", plan)
        assertEquals(AutoShotType.BANK_SHOT, plan!!.shotType)
        assertEquals(PocketId.TOP_MIDDLE, plan.pocket.id)
        assertTrue("Expected 3 object points [target, bounce, pocket]", plan.objectPath.size == 3)
        assertTrue("Expected bypassed blockers recorded", plan.bypassedBlockers.isNotEmpty())
    }

    @Test
    fun `AP4 blocked direct cue line discovers clear 1-cushion Kick Shot`() {
        val dummyBuf = SamplePoolScenes.buildJvmPoolScene(
            width = 1600,
            height = 720,
            tableBounds = TableCorners.PHONE_1600x720_PRESET.toBounds(),
            drawAimingLine = false,
            drawCueStick = false,
            balls = emptyList()
        )
        val (table, pockets) = testTable1600x720(dummyBuf)
        val r = 17f

        // Place target near Top-Right pocket, blocker wall between Cue and Target so NO direct or bank cue->ghost works
        val cue = Ball(1, Pt(520f, 380f), r, BallType.CUE, ColorMath.argb(245, 245, 245), "Cue")
        val target = Ball(2, Pt(1140f, 250f), r, BallType.SOLID, ColorMath.argb(220, 40, 40), "Solid")

        // Shield cue completely from direct line to target with a tight vertical wall of blockers at x=880,
        // while leaving the bottom-rail kick bounce at x ~ 762 cleanly open to reach ghost!
        val midBlocker0 = Ball(8, Pt(880f, 365f), r, BallType.STRIPE, ColorMath.argb(30, 170, 60), "B0")
        val midBlocker1 = Ball(3, Pt(880f, 325f), r, BallType.STRIPE, ColorMath.argb(30, 170, 60), "B1")
        val midBlocker2 = Ball(4, Pt(880f, 285f), r, BallType.STRIPE, ColorMath.argb(30, 170, 60), "B2")
        val midBlocker3 = Ball(5, Pt(880f, 240f), r, BallType.STRIPE, ColorMath.argb(30, 170, 60), "B3")
        val topWallShield = Ball(6, Pt(960f, 196f), r, BallType.STRIPE, ColorMath.argb(30, 170, 60), "B4")
        val leftShield = Ball(7, Pt(740f, 340f), r, BallType.STRIPE, ColorMath.argb(30, 170, 60), "B5")

        val balls = listOf(cue, target, midBlocker0, midBlocker1, midBlocker2, midBlocker3, topWallShield, leftShield)
        val plan = planner.findBestAutoShot(table, pockets, balls, PlayerBallGroup.SOLIDS)
        assertNotNull("Expected 1-cushion kick shot to bypass shield", plan)
        assertEquals(AutoShotType.KICK_SHOT, plan!!.shotType)
        assertEquals(target.id, plan.targetBall.id)
        assertTrue("Expected cuePath [cue, kickBounce, ghost]", plan.cuePath.size == 3)
    }

    @Test
    fun `AP5 AutoPlayController closed-loop steps from aiming to verification to power shot`() {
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
                SamplePoolScenes.JvmBallSpec(apexCenter, r, ColorMath.argb(220, 40, 40))
            )
        )
        val buffer = ArrayPixelBuffer(w, h, IntArray(w * h) { idx -> base.getPixel(idx % w, idx / w) })
        val (table, pockets) = testTable1600x720(buffer)
        val targetPocket = pockets.pockets.first { it.id == PocketId.TOP_RIGHT }
        val toPocketDir = (targetPocket.center - apexCenter).normalized()
        val ghost = apexCenter - toPocketDir * (r * 2f)
        val exactAimDir = (ghost - cueCenter).normalized()
        val exactDeg = ((kotlin.math.atan2(exactAimDir.y.toDouble(), exactAimDir.x.toDouble()) * 180.0 / PI).toFloat() + 360f) % 360f

        var taps = 0
        var swipes = 0
        var lastSwipeYDelta = 0f
        val fakeDispatcher = object : TouchGestureDispatcher {
            override val isReady: Boolean = true
            override fun performTap(x: Float, y: Float, durationMs: Long, onComplete: (Boolean) -> Unit) {
                taps++
                onComplete(true)
            }

            override fun performSwipe(startX: Float, startY: Float, endX: Float, endY: Float, durationMs: Long, onComplete: (Boolean) -> Unit) {
                swipes++
                lastSwipeYDelta = endY - startY
                onComplete(true)
            }
        }

        val controller = AutoPlayController()

        // Step 1: Misaligned by 28 degrees -> triggers coarse tap
        val coarseAim = DetectedAimLine(cueCenter, r, Pt(1f, 0f), 0f, Pt(900f, 414f), 340f, 0.9f, 0.8f, 0.9f)
        val out1 = controller.step(buffer, table, pockets, coarseAim, null, emptyList(), null, w, h, 1000L, fakeDispatcher)
        assertTrue(taps == 1 || out1.phase == AutoPlayPhase.AIMING_FINE)

        // Step 2: Within 3 degrees -> dispatches fine tangential swipe
        val offBy3Deg = ((exactDeg - 3f + 360f) % 360f)
        val offRad = offBy3Deg * PI / 180.0
        val nearAim = DetectedAimLine(cueCenter, r, Pt(cos(offRad).toFloat(), sin(offRad).toFloat()), offBy3Deg, ghost, 480f, 0.9f, 0.8f, 0.9f)
        val out2 = controller.step(buffer, table, pockets, nearAim, null, emptyList(), null, w, h, 1500L, fakeDispatcher)
        assertTrue("Expected fine swipe dispatched or fine phase, swipes=$swipes, phase=${out2.phase}", swipes >= 1)

        // Step 3: Converged within 0.1 deg -> verifies contact x2 -> shoots down power bar!
        val lockedAim = DetectedAimLine(cueCenter, r, exactAimDir, exactDeg, ghost, 480f, 0.95f, 0.85f, 0.95f)
        val targetBall = Ball(2, apexCenter, r, BallType.SOLID, ColorMath.argb(220, 40, 40), "Solid")
        val matchingGuide = ShotGuide(targetBall, targetPocket, cueCenter, ghost, apexCenter - toPocketDir * r, exactAimDir, toPocketDir, 18f, false, pocketsHitAfterBank = targetPocket)

        controller.step(buffer, table, pockets, lockedAim, targetBall, listOf(matchingGuide), null, w, h, 2000L, fakeDispatcher)
        controller.step(buffer, table, pockets, lockedAim, targetBall, listOf(matchingGuide), null, w, h, 2250L, fakeDispatcher)
        val verifyOut = controller.step(buffer, table, pockets, lockedAim, targetBall, listOf(matchingGuide), null, w, h, 2500L, fakeDispatcher)
        val shootOut = controller.step(buffer, table, pockets, lockedAim, targetBall, listOf(matchingGuide), null, w, h, 2800L, fakeDispatcher)

        assertTrue(
            "Expected controller to execute power shot (WAITING_STILL), got ${shootOut.phase} (prev ${verifyOut.phase})",
            shootOut.phase == AutoPlayPhase.WAITING_STILL || verifyOut.phase == AutoPlayPhase.SHOOTING
        )
        assertTrue("Expected downward pull on power bar (deltaY > 50px), got $lastSwipeYDelta", lastSwipeYDelta > 50f)
    }

    @Test
    fun `AP6 detects dimmed HUD SOLIDS group, excludes dark menu overlay, and blocks AutoPlay on Player Two turn`() {
        val w = 1600
        val h = 720
        val bounds = TableCorners.PHONE_1600x720_PRESET.toBounds()
        val r = 16f
        val cueCenter = Pt(1200f, 252f)
        val ourSolid = Pt(1134f, 446f)
        val oppStripe = Pt(764f, 438f)

        val base = SamplePoolScenes.buildJvmPoolScene(
            width = w,
            height = h,
            tableBounds = bounds,
            drawAimingLine = false,
            drawCueStick = false,
            balls = listOf(
                SamplePoolScenes.JvmBallSpec(cueCenter, r, ColorMath.argb(246, 248, 250)),
                SamplePoolScenes.JvmBallSpec(ourSolid, r, ColorMath.argb(128, 42, 178)),
                SamplePoolScenes.JvmBallSpec(Pt(800f, 360f), r, ColorMath.argb(20, 22, 26))
            )
        )
        val pixels = IntArray(w * h) { idx -> base.getPixel(idx % w, idx / w) }
        drawHudStripeBall(pixels, w, h, oppStripe.x, oppStripe.y, r, ColorMath.argb(232, 118, 28))

        // Dimmed Player One SOLIDS tray (v ~ 0.34 like when Player Two is actively aiming)
        val slotY = bounds.top - maxOf(22f, bounds.height * 0.115f)
        val slotR = bounds.height * 0.032f
        val p1Start = bounds.left + bounds.width * 0.024f
        val p1Step = (bounds.width * (0.296f - 0.024f)) / 6f
        val p2Start = bounds.right - bounds.width * 0.296f
        val p2Step = (bounds.width * (0.296f - 0.024f)) / 6f

        val dimmedSolidColors = listOf(
            ColorMath.argb(72, 28, 28),
            ColorMath.argb(56, 26, 78),
            ColorMath.argb(82, 46, 18),
            ColorMath.argb(22, 68, 30),
            ColorMath.argb(58, 24, 22)
        )
        for (i in 0..6) {
            val cx = p1Start + i * p1Step
            if (i < 5) {
                fillDisc(pixels, w, h, cx, slotY, slotR, dimmedSolidColors[i])
                fillDisc(pixels, w, h, cx, slotY, slotR * 0.28f, ColorMath.argb(85, 86, 88))
            } else {
                drawEmptyHudSlot(pixels, w, h, cx, slotY, slotR)
            }
        }
        val brightStripeColors = listOf(
            ColorMath.argb(110, 42, 24),
            ColorMath.argb(28, 92, 212),
            ColorMath.argb(220, 40, 42),
            ColorMath.argb(128, 42, 178),
            ColorMath.argb(235, 130, 28),
            ColorMath.argb(24, 152, 58),
            ColorMath.argb(238, 198, 26)
        )
        for (i in 0..6) {
            drawHudStripeBall(pixels, w, h, p2Start + i * p2Step, slotY, slotR, brightStripeColors[i])
        }

        // Real 8BP Player Two green timer glow along left & top edge of P2 avatar (0.391 * W)
        val p2AvatarCx = bounds.right - bounds.width * 0.391f
        val p2AvatarCy = bounds.top - maxOf(28f, bounds.height * 0.165f)
        val p2HalfW = bounds.width * 0.043f
        val p2HalfH = maxOf(18f, bounds.height * 0.095f)
        val x0 = (p2AvatarCx - p2HalfW).roundToInt().coerceIn(0, w - 1)
        val x1 = (p2AvatarCx + p2HalfW).roundToInt().coerceIn(0, w - 1)
        val y0 = (p2AvatarCy - p2HalfH).roundToInt().coerceIn(0, h - 1)
        val y1 = (p2AvatarCy + p2HalfH).roundToInt().coerceIn(0, h - 1)
        for (t in 0..4) {
            for (y in y0..y1) pixels[y * w + (x0 + t).coerceAtMost(w - 1)] = ColorMath.argb(22, 238, 60)
            for (x in x0..(x0 + (p2HalfW * 0.9f).roundToInt())) pixels[(y0 + t).coerceAtMost(h - 1) * w + x] = ColorMath.argb(22, 238, 60)
        }

        // Draw an open dark UI control panel menu on left side of table with circular dark icons
        val menuRect = RectBounds(260f, 160f, 440f, 520f)
        for (y in menuRect.top.roundToInt()..menuRect.bottom.roundToInt()) {
            for (x in menuRect.left.roundToInt()..menuRect.right.roundToInt()) {
                pixels[y * w + x] = ColorMath.argb(26, 30, 38)
            }
        }
        fillDisc(pixels, w, h, 350f, 300f, r, ColorMath.argb(14, 16, 20))

        val buffer = ArrayPixelBuffer(w, h, pixels)
        val (table, pockets) = testTable1600x720(buffer)
        val scanner = FullTableAutoPlayScanner()
        val (hud, detectedBalls) = scanner.inspectHudAndTable(buffer, table, excludedUiRect = menuRect)

        assertEquals("Expected dimmed Player One tray still classified as SOLIDS", PlayerBallGroup.SOLIDS, hud.playerOneGroup)
        assertEquals(5, hud.playerOneRemainingCount)
        assertTrue("Expected Player Two green timer edge detected as not Player One turn", !hud.isPlayerOneTurn)
        assertTrue(
            "Expected dark icon inside excludedUiRect ignored",
            detectedBalls.none { menuRect.contains(it.center, margin = 4f) }
        )

        var dispatchedActions = 0
        val dispatcher = object : TouchGestureDispatcher {
            override val isReady: Boolean = true
            override fun performTap(x: Float, y: Float, durationMs: Long, onComplete: (Boolean) -> Unit) {
                dispatchedActions++
                onComplete(true)
            }
            override fun performSwipe(startX: Float, startY: Float, endX: Float, endY: Float, durationMs: Long, onComplete: (Boolean) -> Unit) {
                dispatchedActions++
                onComplete(true)
            }
        }
        val controller = AutoPlayController()
        // Even with Player Two's white liveAim visible, AutoPlay must stay in WAITING_TURN and never tap/shoot!
        val p2Aim = DetectedAimLine(cueCenter, r, Pt(-1f, -0.25f).normalized(), 194f, Pt(900f, 180f), 310f, 0.9f, 0.8f, 0.9f)
        val stepOut = controller.step(
            buffer = buffer,
            table = table,
            pocketsResult = pockets,
            liveAim = p2Aim,
            localContactBall = null,
            shotGuides = emptyList(),
            previousOverlayResult = null,
            screenWidth = w,
            screenHeight = h,
            nowMs = 1000L,
            dispatcher = dispatcher,
            excludedUiRect = menuRect
        )
        assertEquals(AutoPlayPhase.WAITING_TURN, stepOut.phase)
        assertEquals("Expected zero taps/swipes during Player Two turn", 0, dispatchedActions)
    }

    @Test
    fun `AP7 AutoPlayController keeps target locked across Tap-to-Aim fallback and slow slop-eaten swipes`() {
        val w = 1600
        val h = 720
        val bounds = TableCorners.PHONE_1600x720_PRESET.toBounds()
        val r = 17f
        val cueCenter = Pt(558f, 414f)
        val solidA = Pt(1060f, 360f)
        val solidB = Pt(760f, 540f)

        val base = SamplePoolScenes.buildJvmPoolScene(
            width = w,
            height = h,
            tableBounds = bounds,
            drawAimingLine = false,
            drawCueStick = false,
            balls = listOf(
                SamplePoolScenes.JvmBallSpec(cueCenter, r, ColorMath.argb(246, 248, 250)),
                SamplePoolScenes.JvmBallSpec(solidA, r, ColorMath.argb(220, 40, 42)),
                SamplePoolScenes.JvmBallSpec(solidB, r, ColorMath.argb(28, 108, 215))
            )
        )
        val buffer = ArrayPixelBuffer(w, h, IntArray(w * h) { idx -> base.getPixel(idx % w, idx / w) })
        val (table, pockets) = testTable1600x720(buffer)

        var taps = 0
        var swipes = 0
        var lastSwipeLen = 0f
        var lastSwipeYDelta = 0f
        val fakeDispatcher = object : TouchGestureDispatcher {
            override val isReady: Boolean = true
            override fun performTap(x: Float, y: Float, durationMs: Long, onComplete: (Boolean) -> Unit) {
                taps++
                onComplete(true)
            }

            override fun performSwipe(startX: Float, startY: Float, endX: Float, endY: Float, durationMs: Long, onComplete: (Boolean) -> Unit) {
                swipes++
                lastSwipeLen = hypot((endX - startX).toDouble(), (endY - startY).toDouble()).toFloat()
                lastSwipeYDelta = endY - startY
                onComplete(true)
            }
        }

        val controller = AutoPlayController()

        // Step 1: Aim pointing completely opposite (180 deg) -> chooses and LOCKS target + sends coarse tap
        val wrongAim = DetectedAimLine(cueCenter, r, Pt(-1f, 0f), 180f, Pt(240f, 414f), 318f, 0.9f, 0.8f, 0.9f)
        val out1 = controller.step(buffer, table, pockets, wrongAim, null, emptyList(), null, w, h, 1000L, fakeDispatcher)
        val lockedPlan = out1.activePlan
        assertNotNull("Expected initial shot plan", lockedPlan)
        assertEquals(AutoPlayPhase.AIMING_COARSE, out1.phase)
        assertEquals(1, taps)

        val lockedTargetId = lockedPlan!!.targetBall.id
        val lockedPocketId = lockedPlan.pocket.id
        val exactDeg = lockedPlan.aimAngleDeg

        // Step 2: Simulate Tap-to-Aim disabled in game (angle stayed 180 deg) -> must fallback immediately to wide sweep
        val out2 = controller.step(buffer, table, pockets, wrongAim, null, emptyList(), null, w, h, 1250L, fakeDispatcher)
        assertEquals(lockedTargetId, out2.activePlan?.targetBall?.id)
        assertEquals(lockedPocketId, out2.activePlan?.pocket?.id)
        assertEquals(1, swipes)
        assertTrue("Expected wide fallback sweep > 50px, got $lastSwipeLen", lastSwipeLen > 50f)

        // Step 3..20: 18 fine steps including initial touch-slop stagnation (no movement for 2 swipes),
        // verifying controller NEVER drops target lock back to SCANNING_PLAN
        var curDeg = (exactDeg - 5.5f + 360f) % 360f
        var nowMs = 1500L
        val targetBall = lockedPlan.targetBall
        val matchingPocket = lockedPlan.pocket
        val objDir = (matchingPocket.center - targetBall.center).normalized()
        var phaseOut = out2
        for (i in 0 until 18) {
            val rad = curDeg * PI / 180.0
            val dir = Pt(cos(rad).toFloat(), sin(rad).toFloat())
            val aim = DetectedAimLine(cueCenter, r, dir, curDeg, cueCenter + dir * 320f, 320f, 0.95f, 0.85f, 0.95f)
            val err = abs(AutoPlayController.signedAngleDiffDeg(exactDeg, curDeg))
            val guides = if (err <= 0.30f) {
                listOf(
                    ShotGuide(
                        targetBall = targetBall,
                        pocket = matchingPocket,
                        cueBallCenter = cueCenter,
                        ghostBallCenter = lockedPlan.ghostBallCenter,
                        firstContactPoint = lockedPlan.firstContactPoint,
                        aimDirection = dir,
                        objectBallDirection = objDir,
                        cutAngleDegrees = lockedPlan.cutAngleDegrees,
                        isBlocked = false,
                        pocketsHitAfterBank = matchingPocket
                    )
                )
            } else emptyList()

            phaseOut = controller.step(
                buffer = buffer,
                table = table,
                pocketsResult = pockets,
                liveAim = aim,
                localContactBall = if (err <= 0.30f) targetBall else null,
                shotGuides = guides,
                previousOverlayResult = null,
                screenWidth = w,
                screenHeight = h,
                nowMs = nowMs,
                dispatcher = fakeDispatcher
            )
            assertNotEquals("Must never unlock & re-scan mid-aim at step $i", AutoPlayPhase.SCANNING_PLAN, phaseOut.phase)
            assertEquals(lockedTargetId, phaseOut.activePlan?.targetBall?.id)
            assertEquals(lockedPocketId, phaseOut.activePlan?.pocket?.id)

            // First 2 fine steps suffer from touch slop (0 deg movement), then converge cleanly
            if (i >= 2 && err > 0.15f) {
                val delta = AutoPlayController.signedAngleDiffDeg(exactDeg, curDeg) * 0.42f
                curDeg = ((curDeg + delta + 360f) % 360f)
                if (abs(AutoPlayController.signedAngleDiffDeg(exactDeg, curDeg)) < 0.20f) {
                    curDeg = exactDeg
                }
            }
            nowMs += 200L
            if (phaseOut.phase == AutoPlayPhase.WAITING_STILL) break
        }
        assertTrue(
            "Expected locked shot to verify & execute power pull, ended at ${phaseOut.phase}",
            phaseOut.phase == AutoPlayPhase.WAITING_STILL || phaseOut.phase == AutoPlayPhase.SHOOTING
        )
        assertTrue("Expected downward power pull on shot execution, got $lastSwipeYDelta", lastSwipeYDelta > 50f)
    }

    @Test
    fun `AP8 planner rejects pocket-mouth blocker and controller refines Stage-2 residual pocket center`() {
        val w = 1600
        val h = 720
        val bounds = TableCorners.PHONE_1600x720_PRESET.toBounds()
        val r = 17f
        val dummyBuf = SamplePoolScenes.buildJvmPoolScene(
            width = w,
            height = h,
            tableBounds = bounds,
            drawAimingLine = false,
            drawCueStick = false,
            balls = emptyList()
        )
        val (table, pockets) = testTable1600x720(dummyBuf)
        val topRight = pockets.pockets.first { it.id == PocketId.TOP_RIGHT }
        val cue = Ball(1, Pt(820f, 360f), r, BallType.CUE, ColorMath.argb(245, 245, 245), "Cue")
        val target = Ball(2, Pt(1140f, 240f), r, BallType.SOLID, ColorMath.argb(220, 40, 40), "Solid")

        // Place an opponent ball sitting right inside TOP_RIGHT pocket mouth (t ~ 0.992 along target -> pocket)
        val mouthPos = Pt(
            target.center.x + (topRight.center.x - target.center.x) * 0.992f,
            target.center.y + (topRight.center.y - target.center.y) * 0.992f
        )
        val mouthBlocker = Ball(3, mouthPos, r, BallType.STRIPE, ColorMath.argb(30, 170, 60), "MouthBlocker")

        val mouthCheckedPlan = planner.findBestAutoShot(
            table = table,
            pocketsResult = pockets,
            balls = listOf(cue, target, mouthBlocker),
            playerGroup = PlayerBallGroup.SOLIDS
        )
        assertTrue(
            "Expected planner to reject pocket guarded inside mouth by opponent ball",
            mouthCheckedPlan == null || mouthCheckedPlan.pocket.id != PocketId.TOP_RIGHT
        )

        // Part B: Stage-2 closed-loop pocket center refinement without unlocking target
        val sceneBuf = SamplePoolScenes.buildJvmPoolScene(
            width = w,
            height = h,
            tableBounds = bounds,
            drawAimingLine = false,
            drawCueStick = false,
            balls = listOf(
                SamplePoolScenes.JvmBallSpec(cue.center, r, ColorMath.argb(246, 248, 250)),
                SamplePoolScenes.JvmBallSpec(target.center, r, ColorMath.argb(220, 40, 42))
            )
        )
        val fakeDispatcher = object : TouchGestureDispatcher {
            override val isReady: Boolean = true
            override fun performTap(x: Float, y: Float, durationMs: Long, onComplete: (Boolean) -> Unit) = onComplete(true)
            override fun performSwipe(startX: Float, startY: Float, endX: Float, endY: Float, durationMs: Long, onComplete: (Boolean) -> Unit) = onComplete(true)
        }
        val controller = AutoPlayController()

        val initialToPocket = (topRight.center - target.center).normalized()
        val initialGhost = target.center - initialToPocket * (r * 2f)
        val initialAimDir = (initialGhost - cue.center).normalized()
        val initialAimDeg = ((kotlin.math.atan2(initialAimDir.y.toDouble(), initialAimDir.x.toDouble()) * 180.0 / PI).toFloat() + 360f) % 360f
        val initAim = DetectedAimLine(cue.center, r, initialAimDir, initialAimDeg, initialGhost, 320f, 0.95f, 0.85f, 0.95f)

        val scanOut = controller.step(sceneBuf, table, pockets, initAim, null, emptyList(), null, w, h, 1000L, fakeDispatcher)
        val plan0 = scanOut.activePlan!!
        val originalDeg = plan0.aimAngleDeg

        // Enter VERIFYING_CONTACT at plan0's angle
        val exactAim0Dir = plan0.aimDirection
        val exactAim0 = DetectedAimLine(cue.center, r, exactAim0Dir, originalDeg, plan0.ghostBallCenter, 320f, 0.95f, 0.85f, 0.95f)
        val verifyStart = controller.step(sceneBuf, table, pockets, exactAim0, null, emptyList(), null, w, h, 1200L, fakeDispatcher)
        assertEquals(AutoPlayPhase.VERIFYING_CONTACT, verifyStart.phase)

        // Feed close-up ShotGuide where true target center is shifted by +3px in Y and misses pocket (pocketsHitAfterBank = null)
        val refinedBall = plan0.targetBall.copy(center = Pt(plan0.targetBall.center.x, plan0.targetBall.center.y + 3.0f))
        val missedGuide = ShotGuide(
            targetBall = refinedBall,
            pocket = plan0.pocket,
            cueBallCenter = cue.center,
            ghostBallCenter = plan0.ghostBallCenter,
            firstContactPoint = plan0.firstContactPoint,
            aimDirection = exactAim0Dir,
            objectBallDirection = Pt(1f, 0f),
            cutAngleDegrees = 10f,
            isBlocked = false,
            pocketsHitAfterBank = null
        )
        val refineOut = controller.step(sceneBuf, table, pockets, exactAim0, refinedBall, listOf(missedGuide), null, w, h, 1400L, fakeDispatcher)
        assertEquals(plan0.targetBall.id, refineOut.activePlan?.targetBall?.id)
        assertEquals(plan0.pocket.id, refineOut.activePlan?.pocket?.id)
        val updatedDeg = refineOut.activePlan!!.aimAngleDeg
        assertTrue(
            "Expected Stage-2 refinement to update locked aimAngleDeg (before=$originalDeg, after=$updatedDeg)",
            abs(AutoPlayController.signedAngleDiffDeg(updatedDeg, originalDeg)) > 0.1f
        )
        assertEquals(AutoPlayPhase.AIMING_FINE, refineOut.phase)
    }
}


