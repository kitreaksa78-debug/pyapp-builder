package com.example.poolaimassist

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

data class AutoPlayStepOutput(
    val phase: AutoPlayPhase,
    val playerGroup: PlayerBallGroup,
    val hudStatus: HudPlayerStatus?,
    val detectedBalls: List<Ball>,
    val activePlan: AutoShotPlan?,
    val statusText: String
)

class AutoPlayController(
    private val scanner: FullTableAutoPlayScanner = FullTableAutoPlayScanner(),
    private val planner: AutoPlayShotPlanner = AutoPlayShotPlanner()
) {

    var phase: AutoPlayPhase = AutoPlayPhase.IDLE
        private set

    private var activePlan: AutoShotPlan? = null
    private var activeHudStatus: HudPlayerStatus? = null
    private var activePlayerGroup: PlayerBallGroup = PlayerBallGroup.OPEN_TABLE
    private var activeBalls: List<Ball> = emptyList()

    private var lastGestureSentMs: Long = 0L
    private var shotDispatchedAtMs: Long = 0L
    @Volatile
    private var gestureInFlight: Boolean = false

    private var verifiedContactFrames: Int = 0
    private var stillFramesCount: Int = 0
    private var lastMotionSample: IntArray? = null
    private var fineAttempts: Int = 0
    private var prevFineErrDeg: Float? = null
    private var sensitivityGain: Float = 0.65f
    private var stepSign: Float = 1f

    fun reset() {
        phase = AutoPlayPhase.IDLE
        activePlan = null
        activeHudStatus = null
        activePlayerGroup = PlayerBallGroup.OPEN_TABLE
        activeBalls = emptyList()
        lastGestureSentMs = 0L
        shotDispatchedAtMs = 0L
        gestureInFlight = false
        verifiedContactFrames = 0
        stillFramesCount = 0
        lastMotionSample = null
        fineAttempts = 0
        prevFineErrDeg = null
        sensitivityGain = 0.65f
        stepSign = 1f
        scanner.resetMatchHistory()
    }

    fun step(
        buffer: PixelBuffer,
        table: DetectedTable,
        pocketsResult: PocketDetectionResult,
        liveAim: DetectedAimLine?,
        localContactBall: Ball?,
        shotGuides: List<ShotGuide>,
        previousOverlayResult: FrameAnalysisResult?,
        screenWidth: Int,
        screenHeight: Int,
        nowMs: Long,
        dispatcher: TouchGestureDispatcher?,
        excludedUiRect: RectBounds? = null
    ): AutoPlayStepOutput {
        if (!table.isValid || pocketsResult.pockets.size != 6) {
            phase = AutoPlayPhase.SCANNING_PLAN
            return AutoPlayStepOutput(
                phase = phase,
                playerGroup = activePlayerGroup,
                hudStatus = activeHudStatus,
                detectedBalls = activeBalls,
                activePlan = null,
                statusText = "Waiting for valid table bounds"
            )
        }

        // Wait if a gesture is actively running or post-gesture settle delay has not elapsed
        if (gestureInFlight) {
            return buildOutput("Executing touch gesture...")
        }

        // Waiting for balls to settle after a shot
        if (phase == AutoPlayPhase.WAITING_STILL) {
            val tableQuiet = isTableMotionSettled(buffer, table)
            val hud = scanner.detectHudPlayerStatus(buffer, table, liveAim != null)
            activeHudStatus = hud
            val sinceShot = nowMs - shotDispatchedAtMs
            if (sinceShot >= 1800L && tableQuiet && liveAim != null && hud.isPlayerOneTurn) {
                activePlan = null
                verifiedContactFrames = 0
                fineAttempts = 0
                prevFineErrDeg = null
                phase = AutoPlayPhase.SCANNING_PLAN
            } else if (sinceShot >= 1600L && tableQuiet && !hud.isPlayerOneTurn) {
                activePlan = null
                phase = AutoPlayPhase.WAITING_TURN
                return buildOutput("Waiting for opponent turn...")
            } else {
                return buildOutput("Waiting for balls to settle...")
            }
        }

        // If HUD/table shows it's NOT Player One's turn (including Pass & Play opponent turn), wait cleanly
        if (phase == AutoPlayPhase.WAITING_TURN || phase == AutoPlayPhase.IDLE || phase == AutoPlayPhase.SCANNING_PLAN) {
            val (hud, scannedBalls) = scanner.inspectHudAndTable(
                buffer = buffer,
                table = table,
                liveAim = liveAim,
                previousOverlayResult = previousOverlayResult,
                excludedUiRect = excludedUiRect
            )
            activeHudStatus = hud
            activePlayerGroup = hud.playerOneGroup
            activeBalls = scannedBalls

            if (!hud.isPlayerOneTurn) {
                phase = AutoPlayPhase.WAITING_TURN
                activePlan = null
                return buildOutput("Waiting for Player One turn (${activePlayerGroup.displayLabel})")
            }

            // Compute legal unblocked guaranteed-pocket shot
            val plan = planner.findBestAutoShot(table, pocketsResult, scannedBalls, activePlayerGroup)
            if (plan == null) {
                phase = AutoPlayPhase.SCANNING_PLAN
                activePlan = null
                return buildOutput("No 100% clear ${activePlayerGroup.displayLabel} pocket path found")
            }

            activePlan = plan
            fineAttempts = 0
            verifiedContactFrames = 0
            prevFineErrDeg = null
            sensitivityGain = 0.65f
            stepSign = 1f

            // If aim is already close to plan, go straight to fine tuning; else coarse snap
            val initialErr = liveAim?.let { abs(signedAngleDiffDeg(plan.aimAngleDeg, it.angleDeg)) } ?: 180f
            phase = if (initialErr <= 18f) AutoPlayPhase.AIMING_FINE else AutoPlayPhase.AIMING_COARSE
        }

        val plan = activePlan ?: return buildOutput("Scanning table...")

        if (dispatcher == null || !dispatcher.isReady) {
            return buildOutput(
                "Plan: ${plan.shotType.displayLabel} -> ${plan.pocket.id.label} (${activePlayerGroup.displayLabel}) [Enable Accessibility]"
            )
        }

        val scaleX = screenWidth.toFloat() / max(1, buffer.width).toFloat()
        val scaleY = screenHeight.toFloat() / max(1, buffer.height).toFloat()

        when (phase) {
            AutoPlayPhase.AIMING_COARSE -> {
                if (nowMs - lastGestureSentMs < 240L) {
                    return buildOutput("Coarse aim settling...")
                }
                val err = liveAim?.let { abs(signedAngleDiffDeg(plan.aimAngleDeg, it.angleDeg)) } ?: 180f
                if (liveAim != null && err <= 14f) {
                    phase = AutoPlayPhase.AIMING_FINE
                    return buildOutput("Switching to fine aim (${"%.1f".format(err)}°)")
                }
                val tapPt = computeSafeCoarseTapPoint(plan, table)
                dispatchTapFrameCoord(dispatcher, tapPt, scaleX, scaleY, nowMs)
                phase = AutoPlayPhase.AIMING_FINE
                return buildOutput("Coarse aiming ${plan.shotType.displayLabel} -> ${plan.pocket.id.label}")
            }

            AutoPlayPhase.AIMING_FINE -> {
                if (nowMs - lastGestureSentMs < 210L) {
                    return buildOutput("Fine aim settling...")
                }
                if (liveAim == null) {
                    phase = AutoPlayPhase.AIMING_COARSE
                    return buildOutput("Re-acquiring white aim line...")
                }

                val errDeg = signedAngleDiffDeg(plan.aimAngleDeg, liveAim.angleDeg)
                val absErr = abs(errDeg)

                // Self-calibrate gain/sign if a previous fine nudge moved away from target
                val prevErr = prevFineErrDeg
                if (prevErr != null && fineAttempts > 0) {
                    val prevAbs = abs(prevErr)
                    if (absErr > prevAbs + 0.35f) {
                        if (errDeg * prevErr < 0f) {
                            // Overshot past 0 -> halve gain
                            sensitivityGain = (sensitivityGain * 0.52f).coerceIn(0.18f, 0.90f)
                        } else {
                            // Moved wrong way -> flip sign & soften gain
                            stepSign = -stepSign
                            sensitivityGain = (sensitivityGain * 0.65f).coerceIn(0.18f, 0.90f)
                        }
                    }
                }
                prevFineErrDeg = errDeg

                if (absErr <= 0.45f) {
                    verifiedContactFrames = 0
                    phase = AutoPlayPhase.VERIFYING_CONTACT
                    return buildOutput("Verifying 100% pocket lock...")
                }

                fineAttempts++
                if (fineAttempts > 14) {
                    // Re-scan scene in case a ball moved or HUD updated
                    phase = AutoPlayPhase.SCANNING_PLAN
                    return buildOutput("Refreshing shot plan...")
                }

                val (swipeFrom, swipeTo) = computeFineTangentialSwipe(
                    cueOrigin = liveAim.cueOrigin,
                    curDir = liveAim.direction,
                    table = table,
                    errDeg = errDeg * stepSign,
                    gain = sensitivityGain
                )
                dispatchSwipeFrameCoord(dispatcher, swipeFrom, swipeTo, 130L, scaleX, scaleY, nowMs)
                return buildOutput("Fine tuning aim: ${"%.2f".format(absErr)}°")
            }

            AutoPlayPhase.VERIFYING_CONTACT -> {
                if (liveAim == null) {
                    phase = AutoPlayPhase.AIMING_COARSE
                    return buildOutput("Aim lost, re-aligning...")
                }
                val errDeg = signedAngleDiffDeg(plan.aimAngleDeg, liveAim.angleDeg)
                if (abs(errDeg) > 0.70f) {
                    phase = AutoPlayPhase.AIMING_FINE
                    return buildOutput("Adjusting drift (${"%.1f".format(abs(errDeg))}°)...")
                }

                val contactMatches = localContactBall != null &&
                    localContactBall.center.distanceTo(plan.targetBall.center) <= plan.targetBall.radius * 1.35f
                val guide = shotGuides.firstOrNull()
                val contactVerified = contactMatches || (shotGuides.isEmpty() && abs(errDeg) <= 0.25f)
                val pocketMatches = when (plan.shotType) {
                    AutoShotType.DIRECT, AutoShotType.BANK_SHOT ->
                        guide?.pocketsHitAfterBank?.id == plan.pocket.id ||
                            (contactVerified && abs(errDeg) <= 0.25f && verifiedContactFrames >= 1)
                    AutoShotType.KICK_SHOT ->
                        contactMatches || abs(errDeg) <= 0.35f
                }

                if (!pocketMatches && abs(errDeg) > 0.25f) {
                    phase = AutoPlayPhase.AIMING_FINE
                    return buildOutput("Refining pocket lock...")
                }

                verifiedContactFrames++
                if (verifiedContactFrames >= 2) {
                    phase = AutoPlayPhase.SHOOTING
                }
                return buildOutput("Locked ${plan.shotType.displayLabel} -> ${plan.pocket.id.label}!")
            }

            AutoPlayPhase.SHOOTING -> {
                if (nowMs - lastGestureSentMs < 200L) {
                    return buildOutput("Preparing shot...")
                }
                val (barTop, barBottom) = computePowerPullSegment(table, buffer.width, buffer.height, plan.estimatedPower01)
                dispatchSwipeFrameCoord(dispatcher, barTop, barBottom, 420L, scaleX, scaleY, nowMs)
                shotDispatchedAtMs = nowMs
                stillFramesCount = 0
                lastMotionSample = null
                phase = AutoPlayPhase.WAITING_STILL
                return buildOutput("Shooting (${(plan.estimatedPower01 * 100).roundToInt()}% power)")
            }

            else -> return buildOutput(phase.displayLabel)
        }
    }

    private fun computeSafeCoarseTapPoint(plan: AutoShotPlan, table: DetectedTable): Pt {
        val safeBounds = table.bounds.inset(table.cushionInsetPx + 18f, table.cushionInsetPx + 18f)
        val rawDist = plan.cueBallCenter.distanceTo(plan.aimPoint).coerceIn(60f, table.bounds.width * 0.45f)
        val cand = plan.cueBallCenter + plan.aimDirection.normalized() * rawDist
        return Pt(
            cand.x.coerceIn(safeBounds.left, safeBounds.right),
            cand.y.coerceIn(safeBounds.top, safeBounds.bottom)
        )
    }

    private fun computeFineTangentialSwipe(
        cueOrigin: Pt,
        curDir: Pt,
        table: DetectedTable,
        errDeg: Float,
        gain: Float
    ): Pair<Pt, Pt> {
        val safeBounds = table.bounds.inset(16f, 16f)
        val rAnchor = min(table.bounds.height * 0.36f, 160f).coerceAtLeast(85f)
        val forwardCand = cueOrigin + curDir * rAnchor
        val backwardCand = cueOrigin - curDir * rAnchor

        val useForward = safeBounds.contains(forwardCand, margin = 12f) || !safeBounds.contains(backwardCand, margin = 12f)
        val anchorRaw = if (useForward) forwardCand else backwardCand
        val anchor = Pt(
            anchorRaw.x.coerceIn(safeBounds.left + 12f, safeBounds.right - 12f),
            anchorRaw.y.coerceIn(safeBounds.top + 12f, safeBounds.bottom - 12f)
        )

        // Screen coords (y down): Pt(-dir.y, dir.x) is +90 deg clockwise rotation
        val baseTangent = Pt(-curDir.y, curDir.x)
        val effectiveTangent = if (useForward) baseTangent else Pt(-baseTangent.x, -baseTangent.y)
        val effectiveR = cueOrigin.distanceTo(anchor).coerceAtLeast(60f)
        val arcPx = (errDeg * PI.toFloat() / 180f) * effectiveR * gain
        val clampedPx = arcPx.coerceIn(-56f, 56f).let {
            if (abs(it) < 3.5f) (if (errDeg >= 0f) 3.5f else -3.5f) else it
        }

        val endRaw = anchor + effectiveTangent * clampedPx
        val end = Pt(
            endRaw.x.coerceIn(safeBounds.left, safeBounds.right),
            endRaw.y.coerceIn(safeBounds.top, safeBounds.bottom)
        )
        return anchor to end
    }

    private fun computePowerPullSegment(
        table: DetectedTable,
        frameW: Int,
        frameH: Int,
        power01: Float
    ): Pair<Pt, Pt> {
        val barX = max(20f, min(table.bounds.left * 0.358f, frameW * 0.14f))
        val barTopY = (table.bounds.top + table.bounds.height * 0.165f).coerceIn(40f, frameH * 0.45f)
        val barBottomY = (table.bounds.bottom - table.bounds.height * 0.155f).coerceIn(barTopY + 80f, frameH - 30f)
        val pullLen = (barBottomY - barTopY) * power01.coerceIn(0.32f, 0.96f)
        return Pt(barX, barTopY) to Pt(barX, barTopY + pullLen)
    }

    private fun isTableMotionSettled(buffer: PixelBuffer, table: DetectedTable): Boolean {
        val b = table.bounds.inset(table.cushionInsetPx + 12f, table.cushionInsetPx + 12f)
        val cols = 18
        val rows = 9
        val sample = IntArray(cols * rows)
        for (ry in 0 until rows) {
            val y = (b.top + b.height * (ry + 0.5f) / rows).roundToInt().coerceIn(0, buffer.height - 1)
            for (rx in 0 until cols) {
                val x = (b.left + b.width * (rx + 0.5f) / cols).roundToInt().coerceIn(0, buffer.width - 1)
                sample[ry * cols + rx] = buffer.getPixel(x, y)
            }
        }
        val prev = lastMotionSample
        lastMotionSample = sample
        if (prev == null || prev.size != sample.size) {
            stillFramesCount = 0
            return false
        }
        var changed = 0
        for (i in sample.indices) {
            if (ColorMath.rgbDistance(prev[i], sample[i]) > 22f) {
                changed++
            }
        }
        val movingFrac = changed.toFloat() / sample.size.toFloat()
        if (movingFrac <= 0.03f) {
            stillFramesCount++
        } else {
            stillFramesCount = 0
        }
        return stillFramesCount >= 3
    }

    private fun dispatchTapFrameCoord(
        dispatcher: TouchGestureDispatcher,
        pt: Pt,
        scaleX: Float,
        scaleY: Float,
        nowMs: Long
    ) {
        gestureInFlight = true
        lastGestureSentMs = nowMs
        dispatcher.performTap(pt.x * scaleX, pt.y * scaleY, 55L) {
            gestureInFlight = false
        }
    }

    private fun dispatchSwipeFrameCoord(
        dispatcher: TouchGestureDispatcher,
        from: Pt,
        to: Pt,
        durationMs: Long,
        scaleX: Float,
        scaleY: Float,
        nowMs: Long
    ) {
        gestureInFlight = true
        lastGestureSentMs = nowMs
        dispatcher.performSwipe(
            startX = from.x * scaleX,
            startY = from.y * scaleY,
            endX = to.x * scaleX,
            endY = to.y * scaleY,
            durationMs = durationMs
        ) {
            gestureInFlight = false
        }
    }

    private fun buildOutput(text: String): AutoPlayStepOutput = AutoPlayStepOutput(
        phase = phase,
        playerGroup = activePlayerGroup,
        hudStatus = activeHudStatus,
        detectedBalls = activeBalls,
        activePlan = activePlan,
        statusText = text
    )

    companion object {
        fun signedAngleDiffDeg(targetDeg: Float, currentDeg: Float): Float {
            var diff = (targetDeg - currentDeg) % 360f
            if (diff > 180f) diff -= 360f
            if (diff < -180f) diff += 360f
            return diff
        }
    }
}
