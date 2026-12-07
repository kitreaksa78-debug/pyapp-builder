package com.example.poolaimassist

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Full-table scanner & HUD inspector for Auto Play:
 * 1) Reads Player One & Player Two top HUD ball trays to identify our assigned group
 *    (SOLIDS vs STRIPES vs OPEN_TABLE vs EIGHT_ONLY) and active turn indicator.
 * 2) Scans the entire playable felt area for every ball (CUE, SOLID, STRIPE, EIGHT)
 *    while rejecting pockets, thin white aim lines, cue sticks, and previous overlay strokes.
 */
class FullTableAutoPlayScanner {

    private var lockedGroupHistory: PlayerBallGroup = PlayerBallGroup.OPEN_TABLE

    fun resetMatchHistory() {
        lockedGroupHistory = PlayerBallGroup.OPEN_TABLE
    }

    fun inspectHudAndTable(
        buffer: PixelBuffer,
        table: DetectedTable,
        liveAim: DetectedAimLine? = null,
        previousOverlayResult: FrameAnalysisResult? = null,
        excludedUiRect: RectBounds? = null
    ): Pair<HudPlayerStatus, List<Ball>> {
        if (!table.isValid) {
            return HudPlayerStatus() to emptyList()
        }
        val balls = scanAllBalls(buffer, table, liveAim, previousOverlayResult, excludedUiRect)
        val rawHud = detectHudPlayerStatus(buffer, table, liveAim != null)
        val resolvedGroup = resolveEffectivePlayerGroup(rawHud, balls)
        val effectiveHud = rawHud.copy(playerOneGroup = resolvedGroup)
        return effectiveHud to balls
    }

    fun resolveEffectivePlayerGroup(rawHud: HudPlayerStatus, balls: List<Ball>): PlayerBallGroup {
        val solidsOnTable = balls.count { it.type == BallType.SOLID }
        val stripesOnTable = balls.count { it.type == BallType.STRIPE }
        val eightOnTable = balls.any { it.type == BallType.EIGHT }

        when (rawHud.playerOneGroup) {
            PlayerBallGroup.SOLIDS -> {
                lockedGroupHistory = PlayerBallGroup.SOLIDS
                if (rawHud.playerOneRemainingCount == 0 || (solidsOnTable == 0 && eightOnTable)) {
                    return PlayerBallGroup.EIGHT_ONLY
                }
                return PlayerBallGroup.SOLIDS
            }
            PlayerBallGroup.STRIPES -> {
                lockedGroupHistory = PlayerBallGroup.STRIPES
                if (rawHud.playerOneRemainingCount == 0 || (stripesOnTable == 0 && eightOnTable)) {
                    return PlayerBallGroup.EIGHT_ONLY
                }
                return PlayerBallGroup.STRIPES
            }
            PlayerBallGroup.EIGHT_ONLY -> {
                return PlayerBallGroup.EIGHT_ONLY
            }
            PlayerBallGroup.OPEN_TABLE -> {
                if (rawHud.playerOneRemainingCount == 0) {
                    if (lockedGroupHistory == PlayerBallGroup.SOLIDS && solidsOnTable == 0 && eightOnTable) {
                        return PlayerBallGroup.EIGHT_ONLY
                    }
                    if (lockedGroupHistory == PlayerBallGroup.STRIPES && stripesOnTable == 0 && eightOnTable) {
                        return PlayerBallGroup.EIGHT_ONLY
                    }
                    // Infer from Player Two tray even on first frame without match history
                    if (rawHud.playerTwoGroup == PlayerBallGroup.STRIPES && solidsOnTable == 0 && eightOnTable) {
                        lockedGroupHistory = PlayerBallGroup.SOLIDS
                        return PlayerBallGroup.EIGHT_ONLY
                    }
                    if (rawHud.playerTwoGroup == PlayerBallGroup.SOLIDS && stripesOnTable == 0 && eightOnTable) {
                        lockedGroupHistory = PlayerBallGroup.STRIPES
                        return PlayerBallGroup.EIGHT_ONLY
                    }
                }
                if (solidsOnTable == 0 && stripesOnTable == 0 && eightOnTable) {
                    return PlayerBallGroup.EIGHT_ONLY
                }
                return PlayerBallGroup.OPEN_TABLE
            }
        }
    }

    fun detectHudPlayerStatus(
        buffer: PixelBuffer,
        table: DetectedTable,
        liveAimPresent: Boolean
    ): HudPlayerStatus {
        val b = table.bounds
        if (!table.isValid || b.width < 120f || b.height < 80f) {
            return HudPlayerStatus(isPlayerOneTurn = liveAimPresent)
        }

        // Top HUD sits cleanly above table top rail; express relative to table bounds so any phone screen scales accurately.
        val slotCenterY = (b.top - max(22f, b.height * 0.115f)).coerceIn(8f, (buffer.height - 8).toFloat())
        val slotRadius = (b.height * 0.032f).coerceIn(7f, 22f)

        // Player One 7 mini-ball slots span left-to-right above top-left rail (34%..62% on 1600x720)
        val p1StartX = b.left + b.width * 0.024f
        val p1EndX = b.left + b.width * 0.296f
        val p1Step = (p1EndX - p1StartX) / 6f

        // Player Two 7 mini-ball slots mirror on the right side above top-right rail
        val p2StartX = b.right - b.width * 0.296f
        val p2EndX = b.right - b.width * 0.024f
        val p2Step = (p2EndX - p2StartX) / 6f

        val p1Slots = (0..6).map { idx ->
            classifyHudMiniBallSlot(buffer, p1StartX + idx * p1Step, slotCenterY, slotRadius)
        }
        val p2Slots = (0..6).map { idx ->
            classifyHudMiniBallSlot(buffer, p2StartX + idx * p2Step, slotCenterY, slotRadius)
        }

        val p1Filled = p1Slots.count { it != HudSlotType.EMPTY }
        val p1Solids = p1Slots.count { it == HudSlotType.SOLID }
        val p1Stripes = p1Slots.count { it == HudSlotType.STRIPE }

        val p2Filled = p2Slots.count { it != HudSlotType.EMPTY }
        val p2Solids = p2Slots.count { it == HudSlotType.SOLID }
        val p2Stripes = p2Slots.count { it == HudSlotType.STRIPE }

        val p1Group = when {
            p1Filled == 0 -> PlayerBallGroup.OPEN_TABLE
            p1Solids > p1Stripes -> PlayerBallGroup.SOLIDS
            p1Stripes > p1Solids -> PlayerBallGroup.STRIPES
            p2Stripes > p2Solids && p2Filled > 0 -> PlayerBallGroup.SOLIDS
            p2Solids > p2Stripes && p2Filled > 0 -> PlayerBallGroup.STRIPES
            else -> PlayerBallGroup.OPEN_TABLE
        }
        val p2Group = when {
            p2Filled == 0 && p1Group == PlayerBallGroup.SOLIDS -> PlayerBallGroup.EIGHT_ONLY
            p2Filled == 0 && p1Group == PlayerBallGroup.STRIPES -> PlayerBallGroup.EIGHT_ONLY
            p2Solids > p2Stripes -> PlayerBallGroup.SOLIDS
            p2Stripes > p2Solids -> PlayerBallGroup.STRIPES
            p1Group == PlayerBallGroup.SOLIDS -> PlayerBallGroup.STRIPES
            p1Group == PlayerBallGroup.STRIPES -> PlayerBallGroup.SOLIDS
            else -> PlayerBallGroup.OPEN_TABLE
        }

        val avatarCenterY = (b.top - max(28f, b.height * 0.165f)).coerceIn(8f, (buffer.height - 8).toFloat())
        val p1TurnBorderScore = max(
            measureAvatarGreenGlow(
                buffer = buffer,
                centerX = b.left + b.width * 0.370f,
                centerY = (b.top - max(28f, b.height * 0.175f)).coerceIn(8f, (buffer.height - 8).toFloat()),
                halfW = b.width * 0.034f,
                halfH = max(14f, b.height * 0.072f)
            ),
            measureAvatarGreenGlow(
                buffer = buffer,
                centerX = b.left + b.width * 0.391f,
                centerY = avatarCenterY,
                halfW = b.width * 0.043f,
                halfH = max(18f, b.height * 0.095f)
            )
        )
        val p2TurnBorderScore = max(
            measureAvatarGreenGlow(
                buffer = buffer,
                centerX = b.right - b.width * 0.370f,
                centerY = (b.top - max(28f, b.height * 0.175f)).coerceIn(8f, (buffer.height - 8).toFloat()),
                halfW = b.width * 0.034f,
                halfH = max(14f, b.height * 0.072f)
            ),
            measureAvatarGreenGlow(
                buffer = buffer,
                centerX = b.right - b.width * 0.391f,
                centerY = avatarCenterY,
                halfW = b.width * 0.043f,
                halfH = max(18f, b.height * 0.095f)
            )
        )

        val isP1Turn = when {
            p1TurnBorderScore >= 0.16f && p1TurnBorderScore > p2TurnBorderScore + 0.05f -> true
            p2TurnBorderScore >= 0.16f && p2TurnBorderScore > p1TurnBorderScore + 0.05f -> false
            else -> liveAimPresent
        }

        val conf = when {
            p1TurnBorderScore >= 0.16f || p2TurnBorderScore >= 0.16f -> 0.95f
            p1Filled > 0 || p2Filled > 0 -> 0.90f
            liveAimPresent -> 0.80f
            else -> 0.55f
        }

        return HudPlayerStatus(
            playerOneGroup = p1Group,
            playerTwoGroup = p2Group,
            playerOneRemainingCount = p1Filled,
            playerTwoRemainingCount = p2Filled,
            isPlayerOneTurn = isP1Turn,
            confidence = conf
        )
    }

    private enum class HudSlotType {
        EMPTY,
        SOLID,
        STRIPE
    }

    private fun classifyHudMiniBallSlot(
        buffer: PixelBuffer,
        cx: Float,
        cy: Float,
        radius: Float
    ): HudSlotType {
        val hsv = FloatArray(3)
        var bestTotal = 0
        var bestFilledRatio = 0f
        var bestPolarWhiteRatio = 0f
        var bestOuterChromaRatio = 0f

        for (yOff in intArrayOf(0, -3, 3)) {
            val probeY = cy + yOff
            val rInt = (radius * 0.84f).roundToInt().coerceAtLeast(4)
            val centerNumberSq = (radius * 0.30f) * (radius * 0.30f)
            val innerSq = (radius * 0.40f) * (radius * 0.40f)
            val outerSq = (radius * 0.84f) * (radius * 0.84f)
            val polarDyMin = radius * 0.44f
            var total = 0
            var darkEmpty = 0
            var polarTotal = 0
            var polarWhite = 0
            var outerTotal = 0
            var outerChroma = 0
            var bandChroma = 0
            var activeSignal = 0

            for (dy in -rInt..rInt) {
                val py = (probeY + dy).roundToInt().coerceIn(0, buffer.height - 1)
                val absDy = abs(dy.toFloat())
                for (dx in -rInt..rInt) {
                    val dSq = (dx * dx + dy * dy).toFloat()
                    if (dSq > outerSq) continue
                    val px = (cx + dx).roundToInt().coerceIn(0, buffer.width - 1)
                    val argb = buffer.getPixel(px, py)
                    ColorMath.rgbToHsv(argb, hsv)
                    val s = hsv[1]
                    val v = hsv[2]
                    total++
                    if (v <= 0.21f && s <= 0.45f) {
                        darkEmpty++
                    }
                    // Handles both full-brightness active tray and dimmed opponent tray (v >= 0.22)
                    val isChroma = (s >= 0.30f && v >= 0.16f) || (s >= 0.42f && v >= 0.14f)
                    val isWhiteCapPixel = s <= 0.33f && v >= 0.23f
                    if (isChroma || (dSq > innerSq && isWhiteCapPixel)) {
                        activeSignal++
                    }
                    if (absDy <= radius * 0.38f && dSq > centerNumberSq && isChroma) {
                        bandChroma++
                    }
                    if (absDy >= polarDyMin && dSq <= outerSq) {
                        polarTotal++
                        if (isWhiteCapPixel) {
                            polarWhite++
                        }
                    }
                    if (dSq > innerSq) {
                        outerTotal++
                        if (isChroma) {
                            outerChroma++
                        }
                    }
                }
            }

            if (total == 0) continue
            val filledRatio = activeSignal.toFloat() / total.toFloat()
            val emptyDarkRatio = darkEmpty.toFloat() / total.toFloat()
            val polarW = if (polarTotal > 0) polarWhite.toFloat() / polarTotal.toFloat() else 0f
            val outerC = if (outerTotal > 0) outerChroma.toFloat() / outerTotal.toFloat() else 0f

            if ((emptyDarkRatio < 0.72f || bandChroma >= (total * 0.14f)) && filledRatio > bestFilledRatio) {
                bestTotal = total
                bestFilledRatio = filledRatio
                bestPolarWhiteRatio = polarW
                bestOuterChromaRatio = outerC
            }
        }

        if (bestTotal == 0 || bestFilledRatio < 0.22f) {
            return HudSlotType.EMPTY
        }
        return if (bestPolarWhiteRatio >= 0.34f && bestPolarWhiteRatio >= bestOuterChromaRatio * 0.45f) {
            HudSlotType.STRIPE
        } else {
            HudSlotType.SOLID
        }
    }

    private fun measureAvatarGreenGlow(
        buffer: PixelBuffer,
        centerX: Float,
        centerY: Float,
        halfW: Float,
        halfH: Float
    ): Float {
        val x0 = (centerX - halfW).roundToInt().coerceIn(0, buffer.width - 1)
        val x1 = (centerX + halfW).roundToInt().coerceIn(x0, buffer.width - 1)
        val y0 = (centerY - halfH).roundToInt().coerceIn(0, buffer.height - 1)
        val y1 = (centerY + halfH).roundToInt().coerceIn(y0, buffer.height - 1)
        val hsv = FloatArray(3)
        var greenHits = 0
        var total = 0
        var topG = 0
        var topN = 0
        var botG = 0
        var botN = 0
        var leftG = 0
        var leftN = 0
        var rightG = 0
        var rightN = 0

        fun isGreen(px: Int, py: Int): Boolean {
            ColorMath.rgbToHsv(buffer.getPixel(px, py), hsv)
            return hsv[0] in 78f..158f && hsv[1] >= 0.45f && hsv[2] >= 0.48f
        }

        val stepX = max(2, (x1 - x0) / 14)
        val stepY = max(2, (y1 - y0) / 14)
        for (x in x0..x1 step stepX) {
            for (yOff in intArrayOf(y0, (y0 + 2).coerceAtMost(buffer.height - 1), (y0 + 4).coerceAtMost(buffer.height - 1))) {
                topN++
                total++
                if (isGreen(x, yOff)) { topG++; greenHits++ }
            }
            for (yOff in intArrayOf(y1, (y1 - 2).coerceAtLeast(0), (y1 - 4).coerceAtLeast(0))) {
                botN++
                total++
                if (isGreen(x, yOff)) { botG++; greenHits++ }
            }
        }
        for (y in y0..y1 step stepY) {
            for (xOff in intArrayOf(x0, (x0 + 2).coerceAtMost(buffer.width - 1), (x0 + 4).coerceAtMost(buffer.width - 1))) {
                leftN++
                total++
                if (isGreen(xOff, y)) { leftG++; greenHits++ }
            }
            for (xOff in intArrayOf(x1, (x1 - 2).coerceAtLeast(0), (x1 - 4).coerceAtLeast(0))) {
                rightN++
                total++
                if (isGreen(xOff, y)) { rightG++; greenHits++ }
            }
        }
        val perimeterFrac = if (total > 0) greenHits.toFloat() / total.toFloat() else 0f
        val maxSideFrac = maxOf(
            if (topN > 0) topG.toFloat() / topN else 0f,
            if (botN > 0) botG.toFloat() / botN else 0f,
            if (leftN > 0) leftG.toFloat() / leftN else 0f,
            if (rightN > 0) rightG.toFloat() / rightN else 0f
        )
        return max(perimeterFrac, maxSideFrac * 0.52f)
    }

    fun scanAllBalls(
        buffer: PixelBuffer,
        table: DetectedTable,
        liveAim: DetectedAimLine? = null,
        previousOverlayResult: FrameAnalysisResult? = null,
        excludedUiRect: RectBounds? = null
    ): List<Ball> {
        if (!table.isValid) return emptyList()
        val bounds = table.bounds
        val minDim = min(bounds.width, bounds.height)
        val expectedR = (liveAim?.cueRadius ?: (minDim * 0.0305f)).coerceIn(7f, minDim * 0.055f)

        val scanLeft = (bounds.left + table.cushionInsetPx + expectedR * 0.40f).roundToInt().coerceIn(1, buffer.width - 2)
        val scanTop = (bounds.top + table.cushionInsetPx + expectedR * 0.40f).roundToInt().coerceIn(1, buffer.height - 2)
        val scanRight = (bounds.right - table.cushionInsetPx - expectedR * 0.40f).roundToInt().coerceIn(scanLeft + 2, buffer.width - 1)
        val scanBottom = (bounds.bottom - table.cushionInsetPx - expectedR * 0.40f).roundToInt().coerceIn(scanTop + 2, buffer.height - 1)

        val gw = scanRight - scanLeft
        val gh = scanBottom - scanTop
        if (gw < 24 || gh < 24) return emptyList()

        val feltHsv = floatArrayOf(table.feltHue, table.feltSaturation, table.feltValue)
        val hsvScratch = FloatArray(3)
        val pockets = TablePocketMapper.pocketsFromTable(table).pockets
        val pocketExclR = max(9f, minDim * 0.068f)
        val pocketExclRSq = pocketExclR * pocketExclR

        val ignoredSegs = buildIgnoredSegments(previousOverlayResult, expectedR)
        val ignoreDistSq = max(3.5f, expectedR * 0.24f).let { it * it }

        val fgMask = BooleanArray(gw * gh)
        val whiteMask = BooleanArray(gw * gh)
        val darkMask = BooleanArray(gw * gh)
        val chromaMask = BooleanArray(gw * gh)

        for (ry in 0 until gh) {
            val y = scanTop + ry
            for (rx in 0 until gw) {
                val x = scanLeft + rx
                if (excludedUiRect != null && excludedUiRect.contains(Pt(x.toFloat(), y.toFloat()), margin = -2f)) {
                    continue
                }
                if (pockets.any { p ->
                        val dx = x - p.center.x
                        val dy = y - p.center.y
                        dx * dx + dy * dy <= pocketExclRSq
                    }
                ) {
                    continue
                }
                val px = buffer.getPixel(x, y)
                if (isFeltOrTint(px, table.feltColorArgb, feltHsv, hsvScratch)) continue
                ColorMath.rgbToHsv(px, hsvScratch)
                val s = hsvScratch[1]
                val v = hsvScratch[2]

                // Reject dark ball-drop shadow matching felt hue
                if (ColorMath.hueDistance(hsvScratch[0], feltHsv[0]) <= 7f &&
                    abs(s - feltHsv[1]) <= 0.14f &&
                    v < feltHsv[2] * 0.62f &&
                    v >= 0.15f
                ) {
                    continue
                }

                // Reject thin bright white aiming/UI strokes
                if (s <= 0.28f && v >= 0.68f) {
                    val halfW = max(2, (expectedR * 0.14f).roundToInt())
                    val fL = isFeltOrTint(buffer.getPixel((x - halfW).coerceAtLeast(0), y), table.feltColorArgb, feltHsv, hsvScratch)
                    val fR = isFeltOrTint(buffer.getPixel((x + halfW).coerceAtMost(buffer.width - 1), y), table.feltColorArgb, feltHsv, hsvScratch)
                    val fU = isFeltOrTint(buffer.getPixel(x, (y - halfW).coerceAtLeast(0)), table.feltColorArgb, feltHsv, hsvScratch)
                    val fD = isFeltOrTint(buffer.getPixel(x, (y + halfW).coerceAtMost(buffer.height - 1)), table.feltColorArgb, feltHsv, hsvScratch)
                    if ((fL && fR) || (fU && fD)) continue
                }

                if (ignoredSegs.isNotEmpty() && isNearSegmentSq(x.toFloat(), y.toFloat(), ignoredSegs, ignoreDistSq)) {
                    continue
                }

                ColorMath.rgbToHsv(px, hsvScratch)
                val fs = hsvScratch[1]
                val fv = hsvScratch[2]
                val sameHueWash = ColorMath.hueDistance(hsvScratch[0], feltHsv[0]) <= 10f &&
                    fs < feltHsv[1] - 0.16f && fv >= feltHsv[2] * 0.82f
                if (sameHueWash) continue

                val idx = ry * gw + rx
                fgMask[idx] = true
                when {
                    fv <= 0.27f && fs <= 0.45f -> darkMask[idx] = true
                    fs <= 0.28f && fv >= 0.66f -> whiteMask[idx] = true
                    fs >= 0.26f && fv >= 0.18f -> chromaMask[idx] = true
                }
            }
        }

        val ballPlayableBounds = bounds.inset(
            table.cushionInsetPx + expectedR * 0.72f,
            table.cushionInsetPx + expectedR * 0.72f
        )
        val innerFeltBounds = bounds.inset(
            max(2f, table.cushionInsetPx * 0.85f),
            max(2f, table.cushionInsetPx * 0.85f)
        )
        val ringAngles = 12
        val cosRing = FloatArray(ringAngles) { i -> cos(2.0 * PI * i / ringAngles).toFloat() }
        val sinRing = FloatArray(ringAngles) { i -> sin(2.0 * PI * i / ringAngles).toFloat() }

        fun scoreBallCircle(cx: Float, cy: Float, rCand: Float, fine: Boolean): Float {
            if (!ballPlayableBounds.contains(Pt(cx, cy))) return -1f
            if (excludedUiRect != null && excludedUiRect.contains(Pt(cx, cy), margin = -rCand)) return -1f
            val innerR = rCand * 0.84f
            val innerRSq = innerR * innerR
            val coreRSq = (rCand * 0.44f) * (rCand * 0.44f)
            val rInt = innerR.roundToInt().coerceAtLeast(4)
            val step = if (fine) 1 else max(1, rInt / 5)
            val kMax = rInt / step

            var total = 0
            var fg = 0
            var coreTotal = 0
            var coreFg = 0
            var nwTot = 0; var nwFg = 0
            var neTot = 0; var neFg = 0
            var swTot = 0; var swFg = 0
            var seTot = 0; var seFg = 0
            for (ky in -kMax..kMax) {
                val dy = ky * step
                val ry = (cy + dy).roundToInt() - scanTop
                if (ry !in 0 until gh) continue
                for (kx in -kMax..kMax) {
                    val dx = kx * step
                    val dSq = (dx * dx + dy * dy).toFloat()
                    if (dSq > innerRSq) continue
                    val rx = (cx + dx).roundToInt() - scanLeft
                    if (rx !in 0 until gw) continue
                    total++
                    val hit = fgMask[ry * gw + rx]
                    if (hit) fg++
                    if (dSq <= coreRSq) {
                        coreTotal++
                        if (hit) coreFg++
                    }
                    if (dx <= 0 && dy <= 0) { nwTot++; if (hit) nwFg++ }
                    if (dx >= 0 && dy <= 0) { neTot++; if (hit) neFg++ }
                    if (dx <= 0 && dy >= 0) { swTot++; if (hit) swFg++ }
                    if (dx >= 0 && dy >= 0) { seTot++; if (hit) seFg++ }
                }
            }
            if (total < 8) return -1f
            val fillFrac = fg.toFloat() / total.toFloat()
            if (fillFrac < 0.70f) return -1f
            val coreFill = if (coreTotal > 0) coreFg.toFloat() / coreTotal.toFloat() else fillFrac
            if (coreFill < 0.62f) return -1f
            val minQuadFill = minOf(
                if (nwTot >= 2) nwFg.toFloat() / nwTot else 1f,
                if (neTot >= 2) neFg.toFloat() / neTot else 1f,
                if (swTot >= 2) swFg.toFloat() / swTot else 1f,
                if (seTot >= 2) seFg.toFloat() / seTot else 1f
            )
            if (minQuadFill < 0.42f) return -1f

            // Verify circular isolation + orthogonal cardinal felt clearance (rejects UI menu borders & rails)
            val outerR = rCand * 1.28f
            var outerFelt = 0
            var outerSamples = 0
            var upFelt = 0; var upSamples = 0
            var downFelt = 0; var downSamples = 0
            var leftFelt = 0; var leftSamples = 0
            var rightFelt = 0; var rightSamples = 0
            for (i in 0 until ringAngles) {
                val cAng = cosRing[i]
                val sAng = sinRing[i]
                val sx = (cx + cAng * outerR).roundToInt()
                val sy = (cy + sAng * outerR).roundToInt()
                if (sx !in 2 until buffer.width - 2 || sy !in 2 until buffer.height - 2) continue
                if (!innerFeltBounds.contains(Pt(sx.toFloat(), sy.toFloat()))) continue
                outerSamples++
                val rx = sx - scanLeft
                val ry = sy - scanTop
                val isFelt = if (rx in 0 until gw && ry in 0 until gh) {
                    !fgMask[ry * gw + rx]
                } else {
                    isFeltOrTint(buffer.getPixel(sx, sy), table.feltColorArgb, feltHsv, hsvScratch)
                }
                if (isFelt) outerFelt++
                if (cAng >= 0.90f) { rightSamples++; if (isFelt) rightFelt++ }
                if (cAng <= -0.90f) { leftSamples++; if (isFelt) leftFelt++ }
                if (sAng >= 0.90f) { downSamples++; if (isFelt) downFelt++ }
                if (sAng <= -0.90f) { upSamples++; if (isFelt) upFelt++ }
            }
            val surround = if (outerSamples > 0) outerFelt.toFloat() / outerSamples.toFloat() else 0.5f
            if (outerSamples >= 4 && surround < 0.30f) return -1f
            val horizClear = (leftFelt > 0 || rightFelt > 0) || (leftSamples + rightSamples == 0)
            val vertClear = (upFelt > 0 || downFelt > 0) || (upSamples + downSamples == 0)
            if (!horizClear || !vertClear) return -1f

            return fillFrac * 3.0f + coreFill * 1.0f + surround * 1.35f
        }

        data class RawPeak(val center: Pt, val radius: Float, val score: Float)
        val rawPeaks = mutableListOf<RawPeak>()
        val gridStep = max(3, (expectedR * 0.24f).roundToInt())
        val margin = max(3, (expectedR * 0.45f).roundToInt())

        for (ry in margin until (gh - margin) step gridStep) {
            for (rx in margin until (gw - margin) step gridStep) {
                if (!fgMask[ry * gw + rx]) continue
                val cx = (scanLeft + rx).toFloat()
                val cy = (scanTop + ry).toFloat()
                val sc = scoreBallCircle(cx, cy, expectedR, fine = false)
                if (sc > 0f) {
                    rawPeaks.add(RawPeak(Pt(cx, cy), expectedR, sc))
                }
            }
        }

        // Also seed cue origin explicitly if liveAim detected it
        if (liveAim != null) {
            val sc = scoreBallCircle(liveAim.cueOrigin.x, liveAim.cueOrigin.y, expectedR, fine = true)
            if (sc > 0f) {
                rawPeaks.add(RawPeak(liveAim.cueOrigin, liveAim.cueRadius, sc + 0.5f))
            }
        }

        rawPeaks.sortByDescending { it.score }
        val keptPeaks = mutableListOf<RawPeak>()
        val nmsSep = expectedR * 1.72f
        for (p in rawPeaks) {
            if (keptPeaks.none { it.center.distanceTo(p.center) < nmsSep }) {
                keptPeaks.add(p)
                if (keptPeaks.size >= 22) break
            }
        }

        val refinedBalls = mutableListOf<Ball>()
        var nextId = 1
        val rOptions = floatArrayOf(expectedR * 0.95f, expectedR, expectedR * 1.05f)

        for (peak in keptPeaks) {
            var bestX = peak.center.x
            var bestY = peak.center.y
            var bestR = peak.radius
            var bestSc = -1f
            for (rCand in rOptions) {
                for (dy in -2..2) {
                    for (dx in -2..2) {
                        val sc = scoreBallCircle(peak.center.x + dx, peak.center.y + dy, rCand, fine = true)
                        if (sc > bestSc) {
                            bestSc = sc
                            bestX = peak.center.x + dx
                            bestY = peak.center.y + dy
                            bestR = rCand
                        }
                    }
                }
            }
            if (bestSc <= 0f) continue

            val symCenter = refineBallCenterByEdgeSymmetry(
                buffer = buffer,
                table = table,
                approx = Pt(bestX, bestY),
                radius = bestR,
                feltHsv = feltHsv,
                hsvScratch = hsvScratch
            )
            val symScore = scoreBallCircle(symCenter.x, symCenter.y, bestR, fine = true)
            val center = if (symScore > 0f && symScore >= bestSc * 0.94f) {
                symCenter
            } else {
                Pt(bestX, bestY)
            }
            // Classify pixel statistics inside core vs annulus
            val rInt = (bestR * 0.84f).roundToInt().coerceAtLeast(4)
            val innerSq = (bestR * 0.38f) * (bestR * 0.38f)
            val outerSq = (bestR * 0.84f) * (bestR * 0.84f)
            var total = 0
            var whiteAll = 0
            var darkAll = 0
            var chromaAll = 0
            var annTotal = 0
            var annWhite = 0
            var sumR = 0L
            var sumG = 0L
            var sumB = 0L
            var colorSamples = 0

            for (dy in -rInt..rInt) {
                val ry = (center.y + dy).roundToInt() - scanTop
                val sy = scanTop + ry
                if (ry !in 0 until gh || sy !in 0 until buffer.height) continue
                for (dx in -rInt..rInt) {
                    val dSq = (dx * dx + dy * dy).toFloat()
                    if (dSq > outerSq) continue
                    val rx = (center.x + dx).roundToInt() - scanLeft
                    val sx = scanLeft + rx
                    if (rx !in 0 until gw || sx !in 0 until buffer.width) continue
                    val idx = ry * gw + rx
                    if (!fgMask[idx]) continue
                    total++
                    if (whiteMask[idx]) whiteAll++
                    if (darkMask[idx]) darkAll++
                    if (chromaMask[idx]) {
                        chromaAll++
                        val c = buffer.getPixel(sx, sy)
                        sumR += ColorMath.red(c)
                        sumG += ColorMath.green(c)
                        sumB += ColorMath.blue(c)
                        colorSamples++
                    }
                    if (dSq > innerSq) {
                        annTotal++
                        if (whiteMask[idx]) annWhite++
                    }
                }
            }

            if (total < 10) continue
            val whiteFrac = whiteAll.toFloat() / total.toFloat()
            val darkFrac = darkAll.toFloat() / total.toFloat()
            val chromaFrac = chromaAll.toFloat() / total.toFloat()
            val annWhiteFrac = if (annTotal > 0) annWhite.toFloat() / annTotal.toFloat() else whiteFrac

            val isCueByLive = liveAim != null && center.distanceTo(liveAim.cueOrigin) <= bestR * 0.88f
            val ballType = when {
                isCueByLive -> BallType.CUE
                whiteFrac >= 0.68f && chromaFrac <= 0.16f && darkFrac <= 0.16f -> BallType.CUE
                darkFrac >= 0.44f && chromaFrac <= 0.24f -> BallType.EIGHT
                annWhiteFrac >= 0.22f || (whiteFrac >= 0.28f && chromaFrac >= 0.16f) -> BallType.STRIPE
                chromaFrac >= 0.18f -> BallType.SOLID
                else -> BallType.UNKNOWN
            }
            if (ballType == BallType.UNKNOWN) continue

            val displayArgb = when {
                ballType == BallType.CUE -> ColorMath.argb(246, 248, 250)
                ballType == BallType.EIGHT -> ColorMath.argb(22, 24, 28)
                colorSamples > 0 -> ColorMath.argb(
                    (sumR / colorSamples).toInt(),
                    (sumG / colorSamples).toInt(),
                    (sumB / colorSamples).toInt()
                )
                else -> ColorMath.argb(220, 180, 40)
            }

            refinedBalls.add(
                Ball(
                    id = nextId++,
                    center = center,
                    radius = bestR,
                    type = ballType,
                    displayColorArgb = displayArgb,
                    colorName = ballType.name,
                    detectionConfidence = (bestSc / 5.0f).coerceIn(0.6f, 0.99f)
                )
            )
        }

        // Enforce at most 1 CUE (reclassify extras near CUE or keep best match) and 1 EIGHT
        val cueCandidates = refinedBalls.filter { it.type == BallType.CUE }
        val primaryCue = if (liveAim != null && cueCandidates.isNotEmpty()) {
            cueCandidates.minByOrNull { it.center.distanceTo(liveAim.cueOrigin) }
        } else {
            cueCandidates.maxByOrNull { it.detectionConfidence }
        }

        return refinedBalls.mapNotNull { ball ->
            when {
                ball.type == BallType.CUE && primaryCue != null && ball.id != primaryCue.id -> null
                else -> ball
            }
        }.ifEmpty {
            if (liveAim != null) {
                listOf(
                    Ball(
                        id = 0,
                        center = liveAim.cueOrigin,
                        radius = liveAim.cueRadius,
                        type = BallType.CUE,
                        displayColorArgb = ColorMath.argb(246, 248, 250),
                        colorName = "CUE"
                    )
                )
            } else {
                emptyList()
            }
        }
    }

    private fun refineBallCenterByEdgeSymmetry(
        buffer: PixelBuffer,
        table: DetectedTable,
        approx: Pt,
        radius: Float,
        feltHsv: FloatArray,
        hsvScratch: FloatArray
    ): Pt {
        val minEdge = radius * 0.72f
        val maxEdge = radius * 1.24f

        fun castBoundary(dx: Float, dy: Float): Float? {
            var lastBallDist = -1f
            var consecFelt = 0
            val px = -dy
            val py = dx
            var d = radius * 0.45f
            while (d <= maxEdge) {
                val sx = (approx.x + dx * d).roundToInt()
                val sy = (approx.y + dy * d).roundToInt()
                if (sx !in 0 until buffer.width || sy !in 0 until buffer.height) return null
                val pixel = buffer.getPixel(sx, sy)
                val isFelt = isFeltOrTint(pixel, table.feltColorArgb, feltHsv, hsvScratch)
                if (!isFelt) {
                    ColorMath.rgbToHsv(pixel, hsvScratch)
                    val isShadow = ColorMath.hueDistance(hsvScratch[0], feltHsv[0]) <= 7f &&
                        abs(hsvScratch[1] - feltHsv[1]) <= 0.14f &&
                        hsvScratch[2] < feltHsv[2] * 0.62f && hsvScratch[2] >= 0.15f
                    val isThinUiOrRingStroke = if (hsvScratch[1] <= 0.30f && hsvScratch[2] >= 0.66f) {
                        val perpOff = max(2.2f, radius * 0.14f)
                        val p1 = buffer.getPixel((sx + px * perpOff).roundToInt().coerceIn(0, buffer.width - 1), (sy + py * perpOff).roundToInt().coerceIn(0, buffer.height - 1))
                        val p2 = buffer.getPixel((sx - px * perpOff).roundToInt().coerceIn(0, buffer.width - 1), (sy - py * perpOff).roundToInt().coerceIn(0, buffer.height - 1))
                        isFeltOrTint(p1, table.feltColorArgb, feltHsv, hsvScratch) &&
                            isFeltOrTint(p2, table.feltColorArgb, feltHsv, hsvScratch)
                    } else {
                        false
                    }
                    if (isShadow || isThinUiOrRingStroke) {
                        consecFelt++
                    } else {
                        lastBallDist = d
                        consecFelt = 0
                    }
                } else {
                    consecFelt++
                }
                if (consecFelt >= 3 && lastBallDist >= minEdge) {
                    return lastBallDist
                }
                d += 0.5f
            }
            return null
        }

        var shiftX = 0f
        var shiftY = 0f
        var pairCount = 0
        for (i in 0 until 4) {
            val rad = i * (PI / 4.0)
            val dx = cos(rad).toFloat()
            val dy = sin(rad).toFloat()
            val dPos = castBoundary(dx, dy)
            val dNeg = castBoundary(-dx, -dy)
            if (dPos != null && dNeg != null && abs(dPos - dNeg) <= radius * 0.28f) {
                val offset = (dPos - dNeg) * 0.5f
                shiftX += dx * offset
                shiftY += dy * offset
                pairCount++
            }
        }
        if (pairCount == 0) return approx
        return Pt(
            approx.x + (shiftX / pairCount).coerceIn(-radius * 0.25f, radius * 0.25f),
            approx.y + (shiftY / pairCount).coerceIn(-radius * 0.25f, radius * 0.25f)
        )
    }

    private fun isFeltOrTint(
        px: Int,
        feltArgb: Int,
        feltHsv: FloatArray,
        scratch: FloatArray
    ): Boolean {
        ColorMath.rgbToHsv(px, scratch)
        val s = scratch[1]
        val v = scratch[2]
        if (s >= 0.14f && v >= 0.14f) {
            val hueDiff = ColorMath.hueDistance(scratch[0], feltHsv[0])
            if (hueDiff <= 18f &&
                abs(s - feltHsv[1]) <= 0.36f &&
                abs(v - feltHsv[2]) <= 0.36f &&
                ColorMath.rgbDistance(px, feltArgb) <= 130f
            ) {
                return true
            }
        }
        val hueDiff = ColorMath.hueDistance(scratch[0], feltHsv[0])
        return hueDiff <= 15f && s in 0.08f..0.46f && v >= feltHsv[2] * 0.72f
    }

    private fun buildIgnoredSegments(prev: FrameAnalysisResult?, radius: Float): List<Pair<Pt, Pt>> {
        if (prev == null) return emptyList()
        val segs = mutableListOf<Pair<Pt, Pt>>()
        if (prev.liveAimCushionPath.size >= 3) {
            for (i in 1 until prev.liveAimCushionPath.lastIndex) {
                segs.add(prev.liveAimCushionPath[i] to prev.liveAimCushionPath[i + 1])
            }
        }
        val g = prev.shotGuides.firstOrNull()
        if (g != null) {
            for (i in 0 until g.cushionBouncePoints.lastIndex) {
                segs.add(g.cushionBouncePoints[i] to g.cushionBouncePoints[i + 1])
            }
            for (i in 0 until g.objectBallBouncePoints.lastIndex) {
                val a = g.objectBallBouncePoints[i]
                val b = g.objectBallBouncePoints[i + 1]
                if (i == 0) {
                    val ab = b - a
                    if (ab.length() > radius * 1.6f) {
                        segs.add((a + ab.normalized() * (radius * 1.45f)) to b)
                    }
                } else {
                    segs.add(a to b)
                }
            }
        }
        val autoPlan = prev.autoShotPlan
        if (autoPlan != null) {
            for (i in 1 until autoPlan.cuePath.lastIndex) {
                segs.add(autoPlan.cuePath[i] to autoPlan.cuePath[i + 1])
            }
            for (i in 0 until autoPlan.objectPath.lastIndex) {
                val a = autoPlan.objectPath[i]
                val b = autoPlan.objectPath[i + 1]
                if (i == 0) {
                    val ab = b - a
                    if (ab.length() > radius * 1.6f) {
                        segs.add((a + ab.normalized() * (radius * 1.45f)) to b)
                    }
                } else {
                    segs.add(a to b)
                }
            }
        }
        return segs
    }

    private fun isNearSegmentSq(x: Float, y: Float, segs: List<Pair<Pt, Pt>>, maxDistSq: Float): Boolean {
        for ((a, b) in segs) {
            val minX = min(a.x, b.x) - 8f
            val maxX = max(a.x, b.x) + 8f
            val minY = min(a.y, b.y) - 8f
            val maxY = max(a.y, b.y) + 8f
            if (x < minX || x > maxX || y < minY || y > maxY) continue
            val vx = b.x - a.x
            val vy = b.y - a.y
            val lenSq = vx * vx + vy * vy
            if (lenSq < 1f) continue
            val t = (((x - a.x) * vx + (y - a.y) * vy) / lenSq).coerceIn(0f, 1f)
            val dx = x - (a.x + vx * t)
            val dy = y - (a.y + vy * t)
            if (dx * dx + dy * dy <= maxDistSq) return true
        }
        return false
    }
}
