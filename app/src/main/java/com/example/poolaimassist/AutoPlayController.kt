package com.example.poolaimassist

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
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
    private var gestureCompletedAtMs: Long = 0L
    private var shotDispatchedAtMs: Long = 0L
    @Volatile
    private var gestureInFlight: Boolean = false

    private var coarseAttempts: Int = 0
    private var missingAimFrames: Int = 0
    private var opponentTurnFrames: Int = 0
    private var verifiedContactFrames: Int = 0
    private var stage2Corrections: Int = 0
    private var stillFramesCount: Int = 0
    private var lastMotionSample: IntArray? = null
    private var fineAttempts: Int = 0
    private var stagnantSwipeCount: Int = 0
    private var minSlopPx: Float = 6.0f
    private var preSwipeAimDeg: Float? = null
    private var lastRequestedDeltaDeg: Float? = null
    private var prevFineErrDeg: Float? = null
    private var sensitivityGain: Float = 0.72f
    private var stepSign: Float = 1f

    fun reset() {
        phase = AutoPlayPhase.IDLE
        activePlan = null
        activeHudStatus = null
        activePlayerGroup = PlayerBallGroup.OPEN_TABLE
        activeBalls = emptyList()
        lastGestureSentMs = 0L
        gestureCompletedAtMs = 0L
        shotDispatchedAtMs = 0L
        gestureInFlight = false
        coarseAttempts = 0
        missingAimFrames = 0
        opponentTurnFrames = 0
        verifiedContactFrames = 0
        stage2Corrections = 0
        stillFramesCount = 0
        lastMotionSample = null
        fineAttempts = 0
        stagnantSwipeCount = 0
        minSlopPx = 6.0f
        preSwipeAimDeg = null
        lastRequestedDeltaDeg = null
        prevFineErrDeg = null
        sensitivityGain = 0.72f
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

        if (gestureInFlight) {
            return buildOutput("Executing touch gesture...")
        }

        // Wait for all balls to stop rolling after our shot before scanning again
        if (phase == AutoPlayPhase.WAITING_STILL) {
            val tableQuiet = isTableMotionSettled(buffer, table)
            val hud = scanner.detectHudPlayerStatus(buffer, table, liveAim != null)
            activeHudStatus = hud
            val sinceShot = nowMs - shotDispatchedAtMs
            if (sinceShot >= 1800L && tableQuiet && liveAim != null && hud.isPlayerOneTurn) {
                clearPlanLocks()
                phase = AutoPlayPhase.SCANNING_PLAN
            } else if (sinceShot >= 1600L && tableQuiet && !hud.isPlayerOneTurn) {
                clearPlanLocks()
                phase = AutoPlayPhase.WAITING_TURN
                return buildOutput("Waiting for opponent turn...")
            } else {
                return buildOutput("Waiting for balls to settle...")
            }
        }

        // Only inspect & choose a target when NOT already locked onto a shot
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
                clearPlanLocks()
                return buildOutput("Waiting for Player One turn (${activePlayerGroup.displayLabel})")
            }

            val plan = planner.findBestAutoShot(table, pocketsResult, scannedBalls, activePlayerGroup)
            if (plan == null) {
                phase = AutoPlayPhase.SCANNING_PLAN
                clearPlanLocks()
                return buildOutput("No 100% clear ${activePlayerGroup.displayLabel} pocket path found")
            }

            // LOCK the selected target & pocket firmly for the entire shot (never re-scan mid-aim)
            activePlan = plan
            coarseAttempts = 0
            missingAimFrames = 0
            opponentTurnFrames = 0
            fineAttempts = 0
            verifiedContactFrames = 0
            stage2Corrections = 0
            stagnantSwipeCount = 0
            minSlopPx = 6.0f
            preSwipeAimDeg = null
            lastRequestedDeltaDeg = null
            prevFineErrDeg = null
            sensitivityGain = 0.72f
            stepSign = 1f

            val initialErr = liveAim?.let { abs(signedAngleDiffDeg(plan.aimAngleDeg, it.angleDeg)) } ?: 180f
            phase = if (initialErr <= 16f) AutoPlayPhase.AIMING_FINE else AutoPlayPhase.AIMING_COARSE
        }

        val plan = activePlan ?: return buildOutput("Scanning table...")

        if (dispatcher == null || !dispatcher.isReady) {
            return buildOutput(
                "Locked: ${plan.shotType.displayLabel} -> ${plan.pocket.id.label} (${activePlayerGroup.displayLabel}) [Enable Accessibility]"
            )
        }

        val scaleX = screenWidth.toFloat() / max(1, buffer.width).toFloat()
        val scaleY = screenHeight.toFloat() / max(1, buffer.height).toFloat()
        val settledMs = nowMs - max(lastGestureSentMs, gestureCompletedAtMs)

        if (liveAim != null) {
            missingAimFrames = 0
            opponentTurnFrames = 0
        }

        // Stage A: Immediate Coarse Move (snap tap first; fallback fast wide swing if Tap-to-Aim is off)
        if (phase == AutoPlayPhase.AIMING_COARSE) {
            if (settledMs < 115L && coarseAttempts > 0) {
                return buildOutput("Locked -> ${plan.pocket.id.label} (moving aim)...")
            }
            val errDeg = liveAim?.let { signedAngleDiffDeg(plan.aimAngleDeg, it.angleDeg) }
            val absErr = errDeg?.let { abs(it) } ?: 180f

            if (liveAim != null && absErr <= 16f) {
                phase = AutoPlayPhase.AIMING_FINE
                // Fall through immediately to fine tuning on the exact same frame
            } else {
                if (coarseAttempts == 0 || liveAim == null) {
                    val tapPt = computeSafeCoarseTapPoint(plan, table)
                    preSwipeAimDeg = liveAim?.angleDeg
                    lastRequestedDeltaDeg = null
                    coarseAttempts++
                    dispatchTapFrameCoord(dispatcher, tapPt, scaleX, scaleY, nowMs)
                    return buildOutput("Snapping aim to locked ${plan.pocket.id.label}...")
                } else {
                    val (swipeFrom, swipeTo) = computeFineTangentialSwipe(
                        cueOrigin = liveAim.cueOrigin,
                        curDir = liveAim.direction,
                        table = table,
                        errDeg = errDeg!! * stepSign,
                        gain = 0.92f,
                        maxArcPx = 175f,
                        minFloorPx = 18f
                    )
                    preSwipeAimDeg = liveAim.angleDeg
                    lastRequestedDeltaDeg = errDeg
                    coarseAttempts++
                    dispatchSwipeFrameCoord(dispatcher, swipeFrom, swipeTo, 115L, scaleX, scaleY, nowMs)
                    return buildOutput("Rotating to locked ${plan.pocket.id.label} (${"%.1f".format(absErr)}°)...")
                }
            }
        }

        // Stage B: Fast, Self-Calibrating Fine Aim (stays locked on activePlan)
        if (phase == AutoPlayPhase.AIMING_FINE) {
            if (settledMs < 110L) {
                return buildOutput("Fine aim settling...")
            }
            if (liveAim == null) {
                missingAimFrames++
                if (missingAimFrames >= 3) {
                    val hudCheck = scanner.detectHudPlayerStatus(buffer, table, false)
                    if (!hudCheck.isPlayerOneTurn) {
                        opponentTurnFrames++
                        if (opponentTurnFrames >= 2) {
                            clearPlanLocks()
                            phase = AutoPlayPhase.WAITING_TURN
                            return buildOutput("Turn ended, waiting for Player One...")
                        }
                    }
                    missingAimFrames = 0
                    coarseAttempts = 0
                    phase = AutoPlayPhase.AIMING_COARSE
                    return buildOutput("Re-snapping aim to locked ${plan.pocket.id.label}...")
                }
                return buildOutput("Holding target lock -> ${plan.pocket.id.label}...")
            }

            // Learn true phone/game sensitivity from the previous swipe's measured angle change
            val prevAngle = preSwipeAimDeg
            val reqDelta = lastRequestedDeltaDeg
            if (prevAngle != null && reqDelta != null && abs(reqDelta) >= 0.15f) {
                val actualDelta = signedAngleDiffDeg(liveAim.angleDeg, prevAngle)
                if (abs(actualDelta) < 0.06f) {
                    stagnantSwipeCount++
                    minSlopPx = min(22f, minSlopPx + 4.0f)
                    sensitivityGain = (sensitivityGain * 1.38f).coerceIn(0.20f, 2.40f)
                } else {
                    stagnantSwipeCount = 0
                    minSlopPx = max(6.0f, minSlopPx * 0.78f)
                    if (actualDelta * reqDelta < 0f) {
                        stepSign = -stepSign
                        sensitivityGain = (sensitivityGain * 0.52f).coerceIn(0.18f, 2.20f)
                    } else {
                        val ratio = (abs(reqDelta) / abs(actualDelta)).coerceIn(0.35f, 2.40f)
                        sensitivityGain = (sensitivityGain * 0.42f + (sensitivityGain * ratio) * 0.58f)
                            .coerceIn(0.18f, 2.20f)
                    }
                }
            }
            preSwipeAimDeg = null
            lastRequestedDeltaDeg = null

            val errDeg = signedAngleDiffDeg(plan.aimAngleDeg, liveAim.angleDeg)
            val absErr = abs(errDeg)

            // Fallback safeguard if a swipe left cue way off (> 22 deg): immediate coarse sweep
            if (absErr > 22f) {
                coarseAttempts = 1
                phase = AutoPlayPhase.AIMING_COARSE
                val (swipeFrom, swipeTo) = computeFineTangentialSwipe(
                    cueOrigin = liveAim.cueOrigin,
                    curDir = liveAim.direction,
                    table = table,
                    errDeg = errDeg * stepSign,
                    gain = 0.90f,
                    maxArcPx = 175f,
                    minFloorPx = 18f
                )
                preSwipeAimDeg = liveAim.angleDeg
                lastRequestedDeltaDeg = errDeg
                dispatchSwipeFrameCoord(dispatcher, swipeFrom, swipeTo, 115L, scaleX, scaleY, nowMs)
                return buildOutput("Fast aligning -> ${plan.pocket.id.label} (${"%.1f".format(absErr)}°)")
            }

            // Secondary overshoot damper if signed error flipped without huge calibration jump
            val prevErr = prevFineErrDeg
            if (prevErr != null && fineAttempts > 0 && absErr > abs(prevErr) + 0.30f && errDeg * prevErr < 0f) {
                sensitivityGain = (sensitivityGain * 0.58f).coerceIn(0.18f, 2.20f)
            }
            prevFineErrDeg = errDeg

            val guide = shotGuides.firstOrNull()
            val stage2PocketReady = guide != null &&
                guide.targetBall.center.distanceTo(plan.targetBall.center) <= plan.targetBall.radius * 1.50f &&
                guide.pocketsHitAfterBank?.id == plan.pocket.id

            if (absErr <= 0.28f || (stage2PocketReady && absErr <= 1.25f)) {
                verifiedContactFrames = 0
                phase = AutoPlayPhase.VERIFYING_CONTACT
                return buildOutput("Locked ${plan.pocket.id.label} (${"%.2f".format(absErr)}°), verifying 100%...")
            }

            fineAttempts++
            val floorPx = if (absErr >= 1.2f) max(minSlopPx, 8.5f) else minSlopPx
            val (swipeFrom, swipeTo) = computeFineTangentialSwipe(
                cueOrigin = liveAim.cueOrigin,
                curDir = liveAim.direction,
                table = table,
                errDeg = errDeg * stepSign,
                gain = sensitivityGain,
                maxArcPx = 96f,
                minFloorPx = floorPx
            )
            preSwipeAimDeg = liveAim.angleDeg
            lastRequestedDeltaDeg = errDeg
            val duration = if (absErr < 2.0f) 95L else 120L
            dispatchSwipeFrameCoord(dispatcher, swipeFrom, swipeTo, duration, scaleX, scaleY, nowMs)
            return buildOutput("Locked -> ${plan.pocket.id.label} (${"%.2f".format(absErr)}°)")
        }

        // Stage C: Closed-Loop 100% Pocket Lock Verification (adjusts residual pocket error without unlocking target)
        if (phase == AutoPlayPhase.VERIFYING_CONTACT) {
            if (liveAim == null) {
                missingAimFrames++
                if (missingAimFrames >= 3) {
                    missingAimFrames = 0
                    coarseAttempts = 0
                    phase = AutoPlayPhase.AIMING_COARSE
                    return buildOutput("Re-acquiring aim on locked target...")
                }
                return buildOutput("Verifying lock -> ${plan.pocket.id.label}...")
            }

            var currentPlan = plan
            var errDeg = signedAngleDiffDeg(currentPlan.aimAngleDeg, liveAim.angleDeg)
            if (abs(errDeg) > 0.70f &&
                shotGuides.firstOrNull()?.pocketsHitAfterBank?.id != currentPlan.pocket.id
            ) {
                phase = AutoPlayPhase.AIMING_FINE
                return buildOutput("Adjusting drift (${"%.2f".format(abs(errDeg))}°)...")
            }

            val contactMatches = localContactBall != null &&
                localContactBall.center.distanceTo(currentPlan.targetBall.center) <= currentPlan.targetBall.radius * 1.45f
            val guide = shotGuides.firstOrNull()
            val guideOnTarget = guide != null &&
                guide.targetBall.center.distanceTo(currentPlan.targetBall.center) <= currentPlan.targetBall.radius * 1.50f

            // Closed-loop Stage-2 pocket center refinement when close-up target center differs slightly
            if (guideOnTarget && guide.pocketsHitAfterBank?.id != currentPlan.pocket.id &&
                stage2Corrections < 3 && currentPlan.shotType == AutoShotType.DIRECT
            ) {
                val refinedTarget = guide.targetBall
                val desiredObjDir = (currentPlan.pocket.center - refinedTarget.center).normalized()
                val refinedGhost = refinedTarget.center - desiredObjDir * (liveAim.cueRadius + refinedTarget.radius)
                val refinedCueVec = refinedGhost - liveAim.cueOrigin
                if (refinedCueVec.length() >= liveAim.cueRadius * 0.45f) {
                    val refinedAimDir = refinedCueVec.normalized()
                    val refinedAimDeg = dirDeg(refinedAimDir)
                    val deltaToNew = abs(signedAngleDiffDeg(refinedAimDeg, currentPlan.aimAngleDeg))
                    if (deltaToNew in 0.12f..3.5f) {
                        currentPlan = currentPlan.copy(
                            targetBall = refinedTarget,
                            cueBallCenter = liveAim.cueOrigin,
                            ghostBallCenter = refinedGhost,
                            firstContactPoint = refinedTarget.center - desiredObjDir * refinedTarget.radius,
                            aimPoint = refinedGhost,
                            aimDirection = refinedAimDir,
                            aimAngleDeg = refinedAimDeg,
                            cuePath = listOf(liveAim.cueOrigin, refinedGhost),
                            objectPath = listOf(refinedTarget.center, currentPlan.pocket.center)
                        )
                        activePlan = currentPlan
                        stage2Corrections++
                        verifiedContactFrames = 0
                        errDeg = signedAngleDiffDeg(currentPlan.aimAngleDeg, liveAim.angleDeg)
                        if (abs(errDeg) > 0.25f) {
                            phase = AutoPlayPhase.AIMING_FINE
                            return buildOutput("Refining 100% pocket center (${"%.2f".format(abs(errDeg))}°)...")
                        }
                    }
                }
            }

            val pocketVerified = when (currentPlan.shotType) {
                AutoShotType.DIRECT, AutoShotType.BANK_SHOT ->
                    (guideOnTarget && guide.pocketsHitAfterBank?.id == currentPlan.pocket.id) ||
                        ((contactMatches || shotGuides.isEmpty()) && abs(errDeg) <= 0.26f)
                AutoShotType.KICK_SHOT ->
                    contactMatches || abs(errDeg) <= 0.30f
            }

            if (!pocketVerified) {
                phase = AutoPlayPhase.AIMING_FINE
                return buildOutput("Dialing pocket center -> ${currentPlan.pocket.id.label}...")
            }

            verifiedContactFrames++
            if (verifiedContactFrames >= 2) {
                phase = AutoPlayPhase.SHOOTING
            }
            return buildOutput("100% Locked: ${currentPlan.shotType.displayLabel} -> ${currentPlan.pocket.id.label}!")
        }

        // Stage D: Execute Smooth Power Pull Shot
        if (phase == AutoPlayPhase.SHOOTING) {
            if (settledMs < 110L) {
                return buildOutput("Preparing shot...")
            }
            val (barTop, barBottom) = computePowerPullSegment(table, buffer.width, buffer.height, plan.estimatedPower01)
            dispatchSwipeFrameCoord(dispatcher, barTop, barBottom, 420L, scaleX, scaleY, nowMs)
            shotDispatchedAtMs = nowMs
            stillFramesCount = 0
            lastMotionSample = null
            phase = AutoPlayPhase.WAITING_STILL
            return buildOutput("Shooting (${(plan.estimatedPower01 * 100).roundToInt()}% power) -> ${plan.pocket.id.label}")
        }

        return buildOutput(phase.displayLabel)
    }

    private fun clearPlanLocks() {
        activePlan = null
        coarseAttempts = 0
        missingAimFrames = 0
        opponentTurnFrames = 0
        verifiedContactFrames = 0
        stage2Corrections = 0
        fineAttempts = 0
        stagnantSwipeCount = 0
        minSlopPx = 6.0f
        preSwipeAimDeg = null
        lastRequestedDeltaDeg = null
        prevFineErrDeg = null
        sensitivityGain = 0.72f
        stepSign = 1f
    }

    private fun computeSafeCoarseTapPoint(plan: AutoShotPlan, table: DetectedTable): Pt {
        val safeBounds = table.bounds.inset(table.cushionInsetPx + 18f, table.cushionInsetPx + 18f)
        val dir = plan.aimDirection.normalized()
        val maxRayT = intersectRayWithBoundsDist(plan.cueBallCenter, dir, safeBounds) ?: 140f
        val minT = min(maxRayT * 0.9f, max(plan.targetBall.radius * 2.8f, 65f))
        val desiredT = plan.cueBallCenter.distanceTo(plan.aimPoint).coerceIn(minT, table.bounds.width * 0.52f)
        val safeT = min(desiredT, max(minT, maxRayT * 0.88f))
        val pt = plan.cueBallCenter + dir * safeT
        return Pt(
            pt.x.coerceIn(safeBounds.left, safeBounds.right),
            pt.y.coerceIn(safeBounds.top, safeBounds.bottom)
        )
    }

    private fun computeFineTangentialSwipe(
        cueOrigin: Pt,
        curDir: Pt,
        table: DetectedTable,
        errDeg: Float,
        gain: Float,
        maxArcPx: Float = 96f,
        minFloorPx: Float = 6.0f
    ): Pair<Pt, Pt> {
        val safeBounds = table.bounds.inset(18f, 18f)
        val dir = curDir.normalized()
        val maxRTarget = min(table.bounds.width * 0.34f, max(table.bounds.height * 0.48f, 220f))

        val fwdRayMax = intersectRayWithBoundsDist(cueOrigin, dir, safeBounds) ?: 0f
        val bwdRayMax = intersectRayWithBoundsDist(cueOrigin, Pt(-dir.x, -dir.y), safeBounds) ?: 0f

        val fwdR = min(maxRTarget, max(0f, fwdRayMax - 22f))
        val bwdR = min(maxRTarget, max(0f, bwdRayMax - 22f))
        val useForward = fwdR >= bwdR * 0.85f || fwdR >= 100f
        val chosenR = (if (useForward) fwdR else bwdR).coerceAtLeast(60f)
        val chosenDir = if (useForward) dir else Pt(-dir.x, -dir.y)

        val anchorRaw = cueOrigin + chosenDir * chosenR
        val anchor = Pt(
            anchorRaw.x.coerceIn(safeBounds.left + 12f, safeBounds.right - 12f),
            anchorRaw.y.coerceIn(safeBounds.top + 12f, safeBounds.bottom - 12f)
        )

        // Screen coords (y down): Pt(-dir.y, dir.x) rotates forward arm clockwise (+angleDeg)
        val baseTangent = Pt(-dir.y, dir.x)
        val effectiveTangent = if (useForward) baseTangent else Pt(-baseTangent.x, -baseTangent.y)
        val effectiveR = cueOrigin.distanceTo(anchor).coerceAtLeast(60f)
        val rawArcPx = (errDeg * PI.toFloat() / 180f) * effectiveR * gain
        val boundedArc = rawArcPx.coerceIn(-maxArcPx, maxArcPx)
        val signedArcPx = if (abs(boundedArc) < minFloorPx) {
            if (errDeg >= 0f) minFloorPx else -minFloorPx
        } else {
            boundedArc
        }

        val endRaw = anchor + effectiveTangent * signedArcPx
        val end = Pt(
            endRaw.x.coerceIn(safeBounds.left, safeBounds.right),
            endRaw.y.coerceIn(safeBounds.top, safeBounds.bottom)
        )
        return anchor to end
    }

    private fun intersectRayWithBoundsDist(origin: Pt, dir: Pt, bounds: RectBounds): Float? {
        var bestT = Float.MAX_VALUE
        if (abs(dir.x) > 1e-5f) {
            val tL = (bounds.left - origin.x) / dir.x
            if (tL > 1f) {
                val y = origin.y + dir.y * tL
                if (y in bounds.top..bounds.bottom && tL < bestT) bestT = tL
            }
            val tR = (bounds.right - origin.x) / dir.x
            if (tR > 1f) {
                val y = origin.y + dir.y * tR
                if (y in bounds.top..bounds.bottom && tR < bestT) bestT = tR
            }
        }
        if (abs(dir.y) > 1e-5f) {
            val tT = (bounds.top - origin.y) / dir.y
            if (tT > 1f) {
                val x = origin.x + dir.x * tT
                if (x in bounds.left..bounds.right && tT < bestT) bestT = tT
            }
            val tB = (bounds.bottom - origin.y) / dir.y
            if (tB > 1f) {
                val x = origin.x + dir.x * tB
                if (x in bounds.left..bounds.right && tB < bestT) bestT = tB
            }
        }
        return if (bestT < Float.MAX_VALUE) bestT else null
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
        val pullLen = (barBottomY - barTopY) * power01.coerceIn(0.32f, 0.94f)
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
        dispatcher.performTap(pt.x * scaleX, pt.y * scaleY, 45L) {
            gestureInFlight = false
            gestureCompletedAtMs = max(gestureCompletedAtMs, nowMs)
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
            gestureCompletedAtMs = max(gestureCompletedAtMs, nowMs)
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

    private fun dirDeg(dir: Pt): Float =
        ((atan2(dir.y.toDouble(), dir.x.toDouble()) * 180.0 / PI).toFloat() + 360f) % 360f

    companion object {
        fun signedAngleDiffDeg(targetDeg: Float, currentDeg: Float): Float {
            var diff = (targetDeg - currentDeg) % 360f
            if (diff > 180f) diff -= 360f
            if (diff < -180f) diff += 360f
            return diff
        }
    }
}
