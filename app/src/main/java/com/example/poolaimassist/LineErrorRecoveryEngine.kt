package com.example.poolaimassist

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * On-device (<5ms) self-healing line error recovery engine for live 8 Ball Pool play.
 *
 * Automatically catches and repairs broken, dim, occluded, or single-frame outlier aiming lines using:
 * 1. 2-state Angular Kalman Predictor (angle + angular velocity + innovation gating).
 * 2. Opposite Cue-Stick Shaft + Dim Forward Line local polar recovery scan around [cueOrigin].
 * 3. Hollow White Ghost-Ball Circle probe along candidate/predicted ray corridors.
 *
 * Strictly enforces <4.2ms worst-case execution budget and aborts immediately when the cue ball
 * disappears from [cueOrigin] (so post-shot clearing remains single-frame).
 */
class LineErrorRecoveryEngine(
    private val detector: AimLineDetector = AimLineDetector()
) {

    // 2-state Angular Kalman Filter state [thetaRad, omegaRadPerSec] + 2x2 covariance P
    private var kalmanInitialized = false
    private var thetaRad = 0.0
    private var omegaRadPerSec = 0.0
    private var p00 = 0.01
    private var p01 = 0.0
    private var p10 = 0.0
    private var p11 = 1.0

    // Outlier gating tracking (prevents single-frame error spikes while honoring real fast drags)
    private var pendingOutlierAngleRad: Double? = null
    private var pendingOutlierCount = 0

    // Last execution time diagnostic (useful for live performance telemetry & unit verification)
    @Volatile
    var lastRecoveryDurationMs: Float = 0f
        private set

    fun reset() {
        kalmanInitialized = false
        thetaRad = 0.0
        omegaRadPerSec = 0.0
        p00 = 0.01
        p01 = 0.0
        p10 = 0.0
        p11 = 1.0
        pendingOutlierAngleRad = null
        pendingOutlierCount = 0
        lastRecoveryDurationMs = 0f
    }

    /**
     * Records a verified aiming measurement into the 2-state Angular Kalman Filter.
     */
    fun updateKalman(angleRad: Double, confidence: Float, dtSec: Double) {
        pendingOutlierAngleRad = null
        pendingOutlierCount = 0

        if (!kalmanInitialized) {
            kalmanInitialized = true
            thetaRad = wrapRad(angleRad)
            omegaRadPerSec = 0.0
            p00 = 0.01
            p01 = 0.0
            p10 = 0.0
            p11 = 1.0
            return
        }

        val dt = dtSec.coerceIn(0.005, 0.45)
        val omegaDecay = omegaRadPerSec * exp(-1.6 * dt)
        val thetaPred = thetaRad + omegaRadPerSec * dt
        val innovation = wrapSignedRad(angleRad - thetaPred)

        // Large intentional swipe (> 18 deg): re-seat filter cleanly instead of pulling backward
        if (abs(innovation) > 0.31) {
            thetaRad = wrapRad(angleRad)
            omegaRadPerSec = (innovation / dt).coerceIn(-6.0, 6.0) * 0.35
            p00 = 0.015
            p01 = 0.0
            p10 = 0.0
            p11 = 0.8
            return
        }

        val qTheta = 0.002 * dt
        val qOmega = 1.8 * dt
        val newP00 = p00 + dt * (p10 + p01) + dt * dt * p11 + qTheta
        val newP01 = p01 + dt * p11
        val newP10 = p10 + dt * p11
        val newP11 = p11 + qOmega

        val conf = confidence.coerceIn(0.15f, 1.0f).toDouble()
        val rNoise = 0.00045 + (1.0 - conf) * (1.0 - conf) * 0.018
        val s = (newP00 + rNoise).coerceAtLeast(1e-6)
        val k0 = newP00 / s
        val k1 = newP10 / s

        thetaRad = wrapRad(thetaPred + k0 * innovation)
        omegaRadPerSec = (omegaDecay + k1 * innovation).coerceIn(-6.0, 6.0)
        p00 = (1.0 - k0) * newP00
        p01 = (1.0 - k0) * newP01
        p10 = newP10 - k1 * newP00
        p11 = newP11 - k1 * newP01
    }

    fun peekPredictedAngleRad(dtSec: Double, fallbackRad: Double): Double {
        if (!kalmanInitialized) return fallbackRad
        val dt = dtSec.coerceIn(0.0, 0.35)
        return wrapRad(thetaRad + omegaRadPerSec * dt)
    }

    /**
     * Checks whether [rawAim] is likely a transient 1-frame detection error spike (e.g. bright UI
     * highlight or cushion glare) while a real lock already exists at [prevAim.cueOrigin].
     * Confirmed 2-frame jumps or strongly stick-backed swipes bypass immediately.
     */
    fun shouldRepairOutlier(
        prevAim: DetectedAimLine,
        rawAim: DetectedAimLine,
        dtMs: Long
    ): Boolean {
        val originDist = prevAim.cueOrigin.distanceTo(rawAim.cueOrigin)
        val expectedR = rawAim.cueRadius.coerceAtLeast(6f)
        if (originDist > expectedR * 1.15f) {
            pendingOutlierAngleRad = null
            pendingOutlierCount = 0
            return false
        }

        val rawRad = atan2(rawAim.direction.y.toDouble(), rawAim.direction.x.toDouble())
        val prevRad = atan2(prevAim.direction.y.toDouble(), prevAim.direction.x.toDouble())
        val deltaDeg = abs(wrapSignedRad(rawRad - prevRad) * 180.0 / PI)

        // Accept immediate intentional motion: any small-to-medium step or stick-supported rotation bypasses outlier hold
        if (deltaDeg < 14.0 || dtMs > 180L || (rawAim.stickScore >= 0.34f && rawAim.confidence >= 0.48f)) {
            pendingOutlierAngleRad = null
            pendingOutlierCount = 0
            return false
        }

        val hasWeakVerification = rawAim.stickScore < 0.32f &&
            rawAim.confidence < 0.52f &&
            rawAim.forwardScore < 0.45f
        if (!hasWeakVerification) {
            pendingOutlierAngleRad = null
            pendingOutlierCount = 0
            return false
        }

        val pending = pendingOutlierAngleRad
        if (pending != null && abs(wrapSignedRad(rawRad - pending) * 180.0 / PI) <= 5.0) {
            pendingOutlierCount++
            if (pendingOutlierCount >= 2) {
                pendingOutlierAngleRad = null
                pendingOutlierCount = 0
                return false
            }
        } else {
            pendingOutlierAngleRad = rawRad
            pendingOutlierCount = 1
        }
        return true
    }

    /**
     * Ultra-fast (<0.2ms) check verifying whether the previously locked white aiming line + cue ball
     * + opposite cue stick are still stationary in the exact same position.
     *
     * Returns true ONLY when the cue ball sits at [lockedAim.cueOrigin], the white aiming line sits
     * cleanly along [lockedAim.direction] without lateral shift onto ±flanks, and any visible cue
     * stick remains aligned. When true, the caller skips full-frame scanning & locks trajectories.
     */
    fun isLockedAimStationary(
        buffer: PixelBuffer,
        table: DetectedTable,
        lockedAim: DetectedAimLine,
        cueDiscVerifier: ((PixelBuffer, Pt, Float) -> Boolean)? = null
    ): Boolean {
        if (!table.isValid) return false
        val origin = lockedAim.cueOrigin
        val r = lockedAim.cueRadius.coerceAtLeast(6f)
        if (lockedAim.lineLengthPx < max(22f, r * 2.1f)) return false

        val cuePresent = cueDiscVerifier?.invoke(buffer, origin, r)
            ?: detector.isWhiteCueDiscPresent(buffer, origin, r)
        if (!cuePresent) return false

        val dir = lockedAim.direction.normalized()
        if (dir.length() < 0.5f) return false

        val feltHsv = floatArrayOf(table.feltHue, table.feltSaturation, table.feltValue)
        val feltLum = ColorMath.luminance(table.feltColorArgb)
        val hsvScratch = FloatArray(3)
        val px = -dir.y
        val py = dir.x
        val coreOff = 0.9f
        val flankOff = max(2.8f, r * 0.25f)

        val startD = r * 1.25f
        val maxRayInTable = min(lockedAim.lineLengthPx * 0.94f, max(table.bounds.width, table.bounds.height))
        if (maxRayInTable <= startD + r * 0.8f) return false

        val sampleCount = 12
        val span = maxRayInTable - startD
        var checked = 0
        var centerHits = 0
        var flankShiftHits = 0

        for (i in 0 until sampleCount) {
            val d = startD + span * (i.toFloat() / (sampleCount - 1))
            val sx = origin.x + dir.x * d
            val sy = origin.y + dir.y * d
            if (sx !in 2f..(buffer.width - 3f) || sy !in 2f..(buffer.height - 3f) ||
                !table.bounds.contains(Pt(sx, sy), margin = 1f)
            ) {
                continue
            }
            checked++
            val cHit = detector.isDimWhiteForRecovery(buffer.getPixel(sx.roundToInt(), sy.roundToInt()), feltLum, hsvScratch) ||
                detector.isDimWhiteForRecovery(buffer.getPixel((sx + px * coreOff).roundToInt(), (sy + py * coreOff).roundToInt()), feltLum, hsvScratch) ||
                detector.isDimWhiteForRecovery(buffer.getPixel((sx - px * coreOff).roundToInt(), (sy - py * coreOff).roundToInt()), feltLum, hsvScratch)

            val f1 = detector.isDimWhiteForRecovery(buffer.getPixel((sx + px * flankOff).roundToInt(), (sy + py * flankOff).roundToInt()), feltLum, hsvScratch)
            val f2 = detector.isDimWhiteForRecovery(buffer.getPixel((sx - px * flankOff).roundToInt(), (sy - py * flankOff).roundToInt()), feltLum, hsvScratch)

            if (cHit && (!f1 || !f2)) {
                centerHits++
            } else if (!cHit && (f1 || f2) && d >= startD + span * 0.25f) {
                flankShiftHits++
            }
        }

        if (checked < 5) return false
        val centerCov = centerHits.toFloat() / checked
        if (centerCov < 0.78f || flankShiftHits > 0) return false

        // Tiny-motion & wide-swipe guard 1: Probe nearby & wide angles in felt-separated zone.
        // Concentrate nearby probes along lockedAim.lineLengthPx so short cut-shot lines still unlock on ~1.5-2 deg drags!
        val lockedRad = atan2(dir.y.toDouble(), dir.x.toDouble())
        val minSepPx = max(3.2f, r * 0.24f)
        val probeMaxD = min(max(table.bounds.width, table.bounds.height), max(lockedAim.lineLengthPx * 1.15f, r * 14f))
        // Include sub-degree probes: a small drag must unlock the cached trajectory
        // instead of being mistaken for a stationary aim.
        val probeOffsetsDeg = doubleArrayOf(
            -0.30, 0.30, -0.50, 0.50, -0.80, 0.80, -1.15, 1.15,
            -1.6, 1.6, -2.5, 2.5, -4.0, 4.0, -6.5, 6.5, -10.0, 10.0, -16.0, 16.0,
            -26.0, 26.0, -42.0, 42.0, -68.0, 68.0, -110.0, 110.0, 180.0
        )
        for (offDeg in probeOffsetsDeg) {
            val sinAbs = abs(sin(offDeg * PI / 180.0)).toFloat().coerceAtLeast(0.01f)
            val dMinSep = max(r * 2.5f, minSepPx / sinAbs)
            val localProbeMax = if (abs(offDeg) <= 16.0) {
                min(probeMaxD, max(lockedAim.lineLengthPx * 1.05f, dMinSep + r * 3.5f))
            } else {
                probeMaxD
            }
            if (dMinSep + r * 1.0f >= localProbeMax) continue

            val candRad = lockedRad + offDeg * PI / 180.0
            val cdx = cos(candRad).toFloat()
            val cdy = sin(candRad).toFloat()
            val cpx = -cdy
            val cpy = cdx
            val outerSign = if (offDeg > 0) 1f else -1f
            val checkSteps = 8
            var feltFlankedWhiteHits = 0
            for (sIdx in 0 until checkSteps) {
                val dist = dMinSep + (localProbeMax - dMinSep) * (sIdx.toFloat() / (checkSteps - 1))
                val rx = (origin.x + cdx * dist).roundToInt()
                val ry = (origin.y + cdy * dist).roundToInt()
                if (rx !in 3..(buffer.width - 4) || ry !in 3..(buffer.height - 4) ||
                    !table.bounds.contains(Pt(rx.toFloat(), ry.toFloat()), margin = 2f)
                ) {
                    break
                }
                val isW = detector.isDimWhiteForRecovery(buffer.getPixel(rx, ry), feltLum, hsvScratch) ||
                    detector.isDimWhiteForRecovery(
                        buffer.getPixel((rx + cpx * outerSign * 1.0f).roundToInt().coerceIn(0, buffer.width - 1), (ry + cpy * outerSign * 1.0f).roundToInt().coerceIn(0, buffer.height - 1)),
                        feltLum,
                        hsvScratch
                    )
                if (!isW) continue
                val outerFlankPx = buffer.getPixel(
                    (rx + cpx * outerSign * max(3.0f, flankOff)).roundToInt().coerceIn(0, buffer.width - 1),
                    (ry + cpy * outerSign * max(3.0f, flankOff)).roundToInt().coerceIn(0, buffer.height - 1)
                )
                if (detector.isFeltForRecovery(outerFlankPx, table.feltColorArgb, feltHsv, hsvScratch) &&
                    !detector.isDimWhiteForRecovery(outerFlankPx, feltLum, hsvScratch)
                ) {
                    feltFlankedWhiteHits++
                    if (feltFlankedWhiteHits >= 3) return false
                }
            }
        }

        // Tiny-motion guard 2: Verify opposite cue stick did not drop or rotate even by +/-3 deg
        if (lockedAim.stickScore >= 0.25f) {
            val stickCheck = detector.measureCueStickScoreForRecovery(
                buffer = buffer,
                table = table,
                cueOrigin = origin,
                cueRadius = r,
                dir = dir,
                feltHsv = feltHsv,
                feltLum = feltLum,
                hsvScratch = hsvScratch
            )
            if (stickCheck < max(0.24f, lockedAim.stickScore * 0.80f)) return false

            for (stickOff in doubleArrayOf(-3.0, 3.0)) {
                val sRad = lockedRad + stickOff * PI / 180.0
                val sDir = Pt(cos(sRad).toFloat(), sin(sRad).toFloat()).normalized()
                val sideStick = detector.measureCueStickScoreForRecovery(
                    buffer = buffer,
                    table = table,
                    cueOrigin = origin,
                    cueRadius = r,
                    dir = sDir,
                    feltHsv = feltHsv,
                    feltLum = feltLum,
                    hsvScratch = hsvScratch
                )
                if (sideStick > stickCheck + 0.04f) return false
            }
        }

        return true
    }

    /**
     * Repairs a missing, broken, dim, or outlier-corrupted aiming line in <5ms using:
     * Cue-Stick Opposite Shaft -> Dim Forward White Ray -> Hollow White Ghost Ring -> Kalman Coast.
     */
    fun recover(
        buffer: PixelBuffer,
        table: DetectedTable,
        prevAim: DetectedAimLine,
        elapsedSinceGoodMs: Long,
        dtSec: Double,
        cueDiscVerifier: ((PixelBuffer, Pt, Float) -> Boolean)?
    ): DetectedAimLine? {
        val startNs = System.nanoTime()
        try {
            val cueOrigin = prevAim.cueOrigin
            val cueRadius = prevAim.cueRadius.coerceAtLeast(6f)

            // Guard: if cue ball left cueOrigin (shot fired!), never recover stale line
            val cuePresent = cueDiscVerifier?.invoke(buffer, cueOrigin, cueRadius)
                ?: detector.isWhiteCueDiscPresent(buffer, cueOrigin, cueRadius)
            if (!cuePresent) {
                reset()
                return null
            }

            val prevRad = atan2(prevAim.direction.y.toDouble(), prevAim.direction.x.toDouble())
            val predRad = peekPredictedAngleRad(dtSec, prevRad)
            val predDir = Pt(cos(predRad).toFloat(), sin(predRad).toFloat()).normalized()

            val feltHsv = floatArrayOf(table.feltHue, table.feltSaturation, table.feltValue)
            val feltLum = ColorMath.luminance(table.feltColorArgb)
            val hsvScratch = FloatArray(3)

            // Hard 4.2ms recovery time budget
            fun withinBudget(): Boolean = (System.nanoTime() - startNs) < MAX_RECOVERY_BUDGET_NS

            var bestAngleRad = predRad
            var bestStickScore = 0f
            var bestDimScore = 0f
            var bestDimEnd = prevAim.lineEndPoint
            var bestCombined = -1f

            // Strategy 1A: Coarse +/- 36 deg polar sweep around Kalman prediction (stick + selective dim-white)
            var offsetDeg = -36.0
            while (offsetDeg <= 36.01 && withinBudget()) {
                val candRad = predRad + offsetDeg * PI / 180.0
                val candDir = Pt(cos(candRad).toFloat(), sin(candRad).toFloat()).normalized()
                val stickSc = detector.measureCueStickScoreForRecovery(
                    buffer = buffer,
                    table = table,
                    cueOrigin = cueOrigin,
                    cueRadius = cueRadius,
                    dir = candDir,
                    feltHsv = feltHsv,
                    feltLum = feltLum,
                    hsvScratch = hsvScratch
                )
                // Check dim forward white ray on promising stick matches or every 6 deg near prediction
                val checkDim = stickSc >= 0.20f || (abs(offsetDeg) <= 24.0 && (abs(offsetDeg).roundToInt() % 6 == 0))
                val (dimSc, dimEnd) = if (checkDim) {
                    detector.scoreForwardDimWhiteRay(
                        buffer = buffer,
                        table = table,
                        cueOrigin = cueOrigin,
                        dir = candDir,
                        cueRadius = cueRadius,
                        feltLum = feltLum,
                        hsvScratch = hsvScratch
                    )
                } else {
                    0f to prevAim.lineEndPoint
                }
                val priorBonus = (1f - abs(offsetDeg).toFloat() / 60f).coerceIn(0f, 1f) * 0.04f
                val combined = stickSc * 0.56f + dimSc * 0.44f + priorBonus
                if (combined > bestCombined) {
                    bestCombined = combined
                    bestAngleRad = candRad
                    bestStickScore = stickSc
                    bestDimScore = dimSc
                    bestDimEnd = dimEnd
                }
                offsetDeg += 3.0
            }

            // Strategy 1B: If stick moved fast out of +/-36 deg corridor, run rapid 360-deg cue-stick sweep (step 6 deg)
            if (((bestStickScore < 0.30f && bestDimScore < 0.45f) ||
                    (bestStickScore < 0.16f && prevAim.stickScore >= 0.30f)) &&
                withinBudget()
            ) {
                var fullDeg = 0.0
                var wideBestStick = bestStickScore
                var wideBestRad = bestAngleRad
                while (fullDeg < 360.0 && withinBudget()) {
                    val candRad = fullDeg * PI / 180.0
                    val candDir = Pt(cos(candRad).toFloat(), sin(candRad).toFloat()).normalized()
                    val stickSc = detector.measureCueStickScoreForRecovery(
                        buffer = buffer,
                        table = table,
                        cueOrigin = cueOrigin,
                        cueRadius = cueRadius,
                        dir = candDir,
                        feltHsv = feltHsv,
                        feltLum = feltLum,
                        hsvScratch = hsvScratch
                    )
                    if (stickSc > wideBestStick) {
                        wideBestStick = stickSc
                        wideBestRad = candRad
                    }
                    fullDeg += 6.0
                }
                if (wideBestStick >= 0.36f) {
                    bestAngleRad = wideBestRad
                    bestStickScore = wideBestStick
                    val wideDir = Pt(cos(wideBestRad).toFloat(), sin(wideBestRad).toFloat()).normalized()
                    val (dimSc, dimEnd) = detector.scoreForwardDimWhiteRay(
                        buffer, table, cueOrigin, wideDir, cueRadius, feltLum, hsvScratch
                    )
                    bestDimScore = dimSc
                    bestDimEnd = dimEnd
                    bestCombined = bestStickScore * 0.56f + bestDimScore * 0.44f
                }
            }

            // Strategy 1C: Fine +/- 3.5 deg refinement around peak (step 0.5 deg)
            val peakCenterRad = bestAngleRad
            var fineDeg = -3.5
            while (fineDeg <= 3.51 && withinBudget()) {
                val candRad = peakCenterRad + fineDeg * PI / 180.0
                val candDir = Pt(cos(candRad).toFloat(), sin(candRad).toFloat()).normalized()
                val stickSc = detector.measureCueStickScoreForRecovery(
                    buffer, table, cueOrigin, cueRadius, candDir, feltHsv, feltLum, hsvScratch
                )
                val (dimSc, dimEnd) = detector.scoreForwardDimWhiteRay(
                    buffer, table, cueOrigin, candDir, cueRadius, feltLum, hsvScratch
                )
                val combined = stickSc * 0.56f + dimSc * 0.44f
                if (combined > bestCombined) {
                    bestCombined = combined
                    bestAngleRad = candRad
                    bestStickScore = stickSc
                    bestDimScore = dimSc
                    bestDimEnd = dimEnd
                }
                fineDeg += 0.5
            }

            val stickCandidateDir = Pt(cos(bestAngleRad).toFloat(), sin(bestAngleRad).toFloat()).normalized()

            // Strategy 2: Hollow White Ghost-Ball Circle Probe along candidate ray (and Kalman pred if diverged)
            val ghostHit = if (withinBudget()) {
                findGhostBallRingAlongRay(
                    buffer = buffer,
                    table = table,
                    cueOrigin = cueOrigin,
                    dir = stickCandidateDir,
                    cueRadius = cueRadius,
                    hintLengthPx = prevAim.lineLengthPx,
                    feltArgb = table.feltColorArgb,
                    feltHsv = feltHsv,
                    feltLum = feltLum,
                    hsvScratch = hsvScratch
                ) ?: if (abs(wrapSignedRad(bestAngleRad - predRad) * 180.0 / PI) > 3.5 && withinBudget()) {
                    findGhostBallRingAlongRay(
                        buffer = buffer,
                        table = table,
                        cueOrigin = cueOrigin,
                        dir = predDir,
                        cueRadius = cueRadius,
                        hintLengthPx = prevAim.lineLengthPx,
                        feltArgb = table.feltColorArgb,
                        feltHsv = feltHsv,
                        feltLum = feltLum,
                        hsvScratch = hsvScratch
                    )
                } else {
                    null
                }
            } else {
                null
            }

            // Fuse evidence & choose highest-integrity healed aiming line
            if (ghostHit != null) {
                val ghostDir = (ghostHit.center - cueOrigin).normalized()
                if (ghostDir.length() > 0.5f) {
                    val ghostRad = atan2(ghostDir.y.toDouble(), ghostDir.x.toDouble())
                    val angleVsStick = abs(wrapSignedRad(ghostRad - bestAngleRad) * 180.0 / PI)
                    val stickOrDimSupport = bestStickScore >= 0.28f || bestDimScore >= 0.24f ||
                        abs(wrapSignedRad(ghostRad - predRad) * 180.0 / PI) <= 8.0
                    if (stickOrDimSupport && (angleVsStick <= 9.0 || bestStickScore < 0.32f)) {
                        val ghostDeg = ((ghostRad * 180.0 / PI).toFloat() % 360f + 360f) % 360f
                        val lenPx = cueOrigin.distanceTo(ghostHit.center)
                        val conf = (0.64f + ghostHit.score * 0.22f + bestStickScore * 0.14f).coerceIn(0.60f, 0.88f)
                        updateKalman(ghostRad, conf, dtSec)
                        return DetectedAimLine(
                            cueOrigin = cueOrigin,
                            cueRadius = cueRadius,
                            direction = ghostDir,
                            angleDeg = ghostDeg,
                            lineEndPoint = ghostHit.center,
                            lineLengthPx = lenPx,
                            forwardScore = max(bestDimScore, ghostHit.score),
                            stickScore = bestStickScore,
                            confidence = conf,
                            isRecovered = true,
                            recoverySource = if (bestStickScore >= 0.32f) "STICK+GHOST" else "GHOST_RING"
                        )
                    }
                }
            }

            val hasStickOrDimEvidence = bestStickScore >= 0.36f || bestDimScore >= 0.30f
            if (hasStickOrDimEvidence) {
                val deltaPredDeg = abs(wrapSignedRad(bestAngleRad - predRad) * 180.0 / PI)
                val fusedRad = if (deltaPredDeg <= 2.5 && kalmanInitialized) {
                    wrapRad(bestAngleRad + wrapSignedRad(predRad - bestAngleRad) * 0.18)
                } else {
                    bestAngleRad
                }
                val fusedDir = Pt(cos(fusedRad).toFloat(), sin(fusedRad).toFloat()).normalized()
                val fusedDeg = ((fusedRad * 180.0 / PI).toFloat() % 360f + 360f) % 360f
                val endPt = if (bestDimScore >= 0.25f) {
                    bestDimEnd
                } else {
                    cueOrigin + fusedDir * max(prevAim.lineLengthPx, cueRadius * 6f)
                }
                val conf = (0.48f + bestStickScore * 0.26f + bestDimScore * 0.22f).coerceIn(0.48f, 0.85f)
                val src = when {
                    bestStickScore >= 0.36f && bestDimScore >= 0.28f -> "STICK+DIM"
                    bestStickScore >= 0.36f -> "CUE_STICK"
                    else -> "DIM_LINE"
                }
                updateKalman(fusedRad, conf, dtSec)
                return DetectedAimLine(
                    cueOrigin = cueOrigin,
                    cueRadius = cueRadius,
                    direction = fusedDir,
                    angleDeg = fusedDeg,
                    lineEndPoint = endPt,
                    lineLengthPx = cueOrigin.distanceTo(endPt),
                    forwardScore = bestDimScore,
                    stickScore = bestStickScore,
                    confidence = conf,
                    isRecovered = true,
                    recoverySource = src
                )
            }

            // Strategy 3: Brief Kalman Velocity Coasting when line, stick & ring are briefly hand-occluded
            if (elapsedSinceGoodMs in 0L..MAX_KALMAN_COAST_MS) {
                val coastRad = predRad
                val coastDir = predDir
                val coastDeg = ((coastRad * 180.0 / PI).toFloat() % 360f + 360f) % 360f
                // Apply damped coast step to filter state so velocity decays smoothly across hold frames
                if (kalmanInitialized) {
                    val dt = dtSec.coerceIn(0.005, 0.25)
                    thetaRad = wrapRad(thetaRad + omegaRadPerSec * dt)
                    omegaRadPerSec *= exp(-3.5 * dt)
                }
                val lenPx = max(prevAim.lineLengthPx, cueRadius * 5f)
                return DetectedAimLine(
                    cueOrigin = cueOrigin,
                    cueRadius = cueRadius,
                    direction = coastDir,
                    angleDeg = coastDeg,
                    lineEndPoint = cueOrigin + coastDir * lenPx,
                    lineLengthPx = lenPx,
                    forwardScore = prevAim.forwardScore * 0.65f,
                    stickScore = prevAim.stickScore * 0.65f,
                    confidence = (0.54f - elapsedSinceGoodMs / 650f).coerceIn(0.36f, 0.56f),
                    isRecovered = true,
                    recoverySource = "KALMAN_COAST"
                )
            }

            return null
        } finally {
            lastRecoveryDurationMs = (System.nanoTime() - startNs) / 1_000_000f
        }
    }

    private data class GhostRingMatch(val center: Pt, val score: Float)

    /**
     * Scans along [dir] inside [table.bounds] for 8 Ball Pool's hollow white targeting ring
     * (bright white circular rim around `r = 0.94R` enclosing darker/felt/target interior).
     */
    private fun findGhostBallRingAlongRay(
        buffer: PixelBuffer,
        table: DetectedTable,
        cueOrigin: Pt,
        dir: Pt,
        cueRadius: Float,
        hintLengthPx: Float,
        feltArgb: Int,
        feltHsv: FloatArray,
        feltLum: Float,
        hsvScratch: FloatArray
    ): GhostRingMatch? {
        val ringR = (cueRadius * 0.94f).coerceAtLeast(5.5f)
        val innerR = ringR * 0.42f
        val outerR = ringR * 1.28f
        val minT = cueRadius * 2.15f
        val maxT = min(max(table.bounds.width, table.bounds.height), hypotMax(table.bounds))
        val innerBounds = table.bounds.inset(ringR * 0.65f, ringR * 0.65f)

        fun scoreRingAt(cx: Float, cy: Float): Float {
            if (!innerBounds.contains(Pt(cx, cy))) return 0f
            var rimHits = 0
            var rimBallPaint = 0
            val rimTotal = 12
            for (i in 0 until rimTotal) {
                val a = 2.0 * PI * i / rimTotal
                val sx = (cx + cos(a).toFloat() * ringR).roundToInt().coerceIn(0, buffer.width - 1)
                val sy = (cy + sin(a).toFloat() * ringR).roundToInt().coerceIn(0, buffer.height - 1)
                val px = buffer.getPixel(sx, sy)
                if (detector.isDimWhiteForRecovery(px, feltLum, hsvScratch)) {
                    rimHits++
                } else if (!detector.isFeltForRecovery(px, feltArgb, feltHsv, hsvScratch)) {
                    ColorMath.rgbToHsv(px, hsvScratch)
                    if (hsvScratch[1] >= 0.30f || hsvScratch[2] <= 0.28f) {
                        rimBallPaint++
                    }
                }
            }
            if (rimHits < 7 || rimBallPaint >= 4) return 0f

            // Hollow check: interior must be felt/open — NEVER solid white or colored ball paint (e.g. striped ball #11)
            var innerWhite = 0
            var innerBallPaint = 0
            val innerPts = 5
            fun inspectInner(ix: Int, iy: Int) {
                val px = buffer.getPixel(ix, iy)
                if (detector.isDimWhiteForRecovery(px, feltLum, hsvScratch)) {
                    innerWhite++
                } else if (!detector.isFeltForRecovery(px, feltArgb, feltHsv, hsvScratch)) {
                    ColorMath.rgbToHsv(px, hsvScratch)
                    if (hsvScratch[1] >= 0.28f || hsvScratch[2] <= 0.26f) {
                        innerBallPaint++
                    }
                }
            }
            inspectInner(
                cx.roundToInt().coerceIn(0, buffer.width - 1),
                cy.roundToInt().coerceIn(0, buffer.height - 1)
            )
            for (i in 0 until 4) {
                val a = i * (PI / 2.0)
                val sx = (cx + cos(a).toFloat() * innerR).roundToInt().coerceIn(0, buffer.width - 1)
                val sy = (cy + sin(a).toFloat() * innerR).roundToInt().coerceIn(0, buffer.height - 1)
                inspectInner(sx, sy)
            }
            if (innerWhite >= 3 || innerBallPaint >= 2) return 0f

            // Outer check: outside halo should mostly be felt / non-white
            var outerWhite = 0
            for (i in 0 until 8) {
                val a = i * (PI / 4.0)
                val sx = (cx + cos(a).toFloat() * outerR).roundToInt().coerceIn(0, buffer.width - 1)
                val sy = (cy + sin(a).toFloat() * outerR).roundToInt().coerceIn(0, buffer.height - 1)
                val px = buffer.getPixel(sx, sy)
                if (!detector.isFeltForRecovery(px, feltArgb, feltHsv, hsvScratch) &&
                    detector.isDimWhiteForRecovery(px, feltLum, hsvScratch)
                ) {
                    outerWhite++
                }
            }
            if (outerWhite >= 4) return 0f

            val rimFrac = rimHits.toFloat() / rimTotal
            val hollowBonus = (1f - (innerWhite + innerBallPaint).toFloat() / innerPts).coerceIn(0f, 1f)
            val haloClean = (1f - outerWhite.toFloat() / 8f).coerceIn(0f, 1f)
            return (rimFrac * 0.58f + hollowBonus * 0.25f + haloClean * 0.17f).coerceIn(0f, 1f)
        }

        var bestMatch: GhostRingMatch? = null
        val step = max(3.5f, cueRadius * 0.30f)

        // Priority 1: Scan +/- 65px around hintLengthPx first
        val hintLo = max(minT, hintLengthPx - 65f)
        val hintHi = min(maxT, hintLengthPx + 65f)
        var t = hintLo
        while (t <= hintHi) {
            val pt = cueOrigin + dir * t
            if (!innerBounds.contains(pt)) break
            val sc = scoreRingAt(pt.x, pt.y)
            if (sc >= 0.50f && (bestMatch == null || sc > bestMatch.score)) {
                bestMatch = GhostRingMatch(pt, sc)
            }
            t += step
        }

        // Priority 2: Full ray sweep if not found near previous distance
        if (bestMatch == null) {
            t = minT
            while (t <= maxT) {
                val pt = cueOrigin + dir * t
                if (!innerBounds.contains(pt)) break
                val sc = scoreRingAt(pt.x, pt.y)
                if (sc >= 0.52f && (bestMatch == null || sc > bestMatch.score)) {
                    bestMatch = GhostRingMatch(pt, sc)
                    if (sc >= 0.78f) break
                }
                t += step
            }
        }

        val coarse = bestMatch ?: return null
        // Fine +/-2px center refinement around coarse ghost ball ring peak
        var refinedPt = coarse.center
        var refinedScore = coarse.score
        for (dy in -2..2) {
            for (dx in -2..2) {
                val cx = coarse.center.x + dx
                val cy = coarse.center.y + dy
                val sc = scoreRingAt(cx, cy)
                if (sc > refinedScore) {
                    refinedScore = sc
                    refinedPt = Pt(cx, cy)
                }
            }
        }
        return GhostRingMatch(refinedPt, refinedScore)
    }

    private fun hypotMax(bounds: RectBounds): Float =
        kotlin.math.hypot(bounds.width.toDouble(), bounds.height.toDouble()).toFloat()

    private fun wrapRad(rad: Double): Double {
        var r = rad % (2.0 * PI)
        if (r < 0.0) r += 2.0 * PI
        return r
    }

    private fun wrapSignedRad(rad: Double): Double = atan2(sin(rad), cos(rad))

    companion object {
        val MAX_KALMAN_COAST_MS = 240L
        val MAX_RECOVERY_BUDGET_NS = 4_200_000L
    }
}
