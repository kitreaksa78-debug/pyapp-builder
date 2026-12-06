package com.example.poolaimassist

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Temporal tracking & stabilization layer for live MediaProjection frames.
 *
 * Implements a velocity-adaptive 1-Euro Filter with hysteresis deadband locking:
 * 1. Dead-locks idle sub-pixel tremor (0 deg/px creep when cue is steady).
 * 2. Glides continuously with minimal phase lag during deliberate fine aiming drags.
 * 3. Snaps instantaneously on fast swipes or table jumps without sluggish rubberbanding.
 * 4. Bridges brief occluded/dropped frames while cue ball remains stationary, yet clears in
 *    a single frame the moment a shot is fired.
 */
class AimStabilizer(
    private val recoveryEngine: LineErrorRecoveryEngine = LineErrorRecoveryEngine(),
    private val cueDiscVerifier: ((PixelBuffer, Pt, Float) -> Boolean)? = null
) {

    private var trackedAim: DetectedAimLine? = null
    private var nextTrackId: Long = 1L
    private var currentTrackId: Long = 0L
    private var lastAimSeenMs: Long = 0L
    private var lastGoodDirectAimMs: Long = 0L
    private var lastSampleMs: Long = 0L
    private var filteredVelDegPerSec: Double = 0.0
    private var lastTurnSign: Int = 0
    private var consistentTurnFrames: Int = 0

    private var trackedContact: Ball? = null
    private var lastContactSeenMs: Long = 0L
    private var lastContactAngleDeg: Float = 0f
    private var filteredObjVelDegPerSec: Double = 0.0
    private var lastObjTurnSign: Int = 0
    private var consistentObjTurnFrames: Int = 0

    fun reset() {
        recoveryEngine.reset()
        trackedAim = null
        currentTrackId = 0L
        lastAimSeenMs = 0L
        lastGoodDirectAimMs = 0L
        lastSampleMs = 0L
        filteredVelDegPerSec = 0.0
        lastTurnSign = 0
        consistentTurnFrames = 0

        trackedContact = null
        lastContactSeenMs = 0L
        lastContactAngleDeg = 0f
        filteredObjVelDegPerSec = 0.0
        lastObjTurnSign = 0
        consistentObjTurnFrames = 0
    }

    fun stabilize(
        buffer: PixelBuffer,
        table: DetectedTable?,
        rawAim: DetectedAimLine?,
        rawContact: Ball?,
        nowMs: Long
    ): Pair<DetectedAimLine?, Ball?> {
        if (table == null || !table.isValid) {
            reset()
            return null to null
        }

        val stableAim = stabilizeAimWithRecovery(buffer, table, rawAim, nowMs)
        val stableContact = stabilizeContactOnly(stableAim, rawContact, nowMs)
        return stableAim to stableContact
    }

    fun touchStationaryLock(nowMs: Long) {
        if (trackedAim != null) {
            lastGoodDirectAimMs = nowMs
            lastAimSeenMs = nowMs
            lastSampleMs = nowMs
        }
        if (trackedContact != null) {
            lastContactSeenMs = nowMs
        }
    }

    fun stabilizeAimWithRecovery(
        buffer: PixelBuffer,
        table: DetectedTable?,
        rawAim: DetectedAimLine?,
        nowMs: Long
    ): DetectedAimLine? {
        if (table == null || !table.isValid) {
            reset()
            return null
        }
        return stabilizeAim(buffer, table, rawAim, nowMs)
    }

    fun stabilizeContactOnly(
        stableAim: DetectedAimLine?,
        rawContact: Ball?,
        nowMs: Long
    ): Ball? = stabilizeContact(stableAim, rawContact, nowMs)

    private fun stabilizeAim(
        buffer: PixelBuffer,
        table: DetectedTable,
        rawAim: DetectedAimLine?,
        nowMs: Long
    ): DetectedAimLine? {
        val prev = trackedAim
        val prevSample = if (lastSampleMs > 0L) lastSampleMs else nowMs - 45L
        val rawDtMs = (nowMs - prevSample).coerceAtLeast(1L)
        val dtSec = (rawDtMs.coerceIn(12L, 350L)) / 1000.0

        val needsRecovery = rawAim == null || (prev != null && recoveryEngine.shouldRepairOutlier(prev, rawAim, rawDtMs))
        if (needsRecovery) {
            if (prev == null) return null
            val elapsedDirect = (nowMs - lastGoodDirectAimMs).coerceAtLeast(0L)
            val recovered = recoveryEngine.recover(
                buffer = buffer,
                table = table,
                prevAim = prev,
                elapsedSinceGoodMs = elapsedDirect,
                dtSec = dtSec,
                cueDiscVerifier = cueDiscVerifier
            )
            if (recovered != null) {
                lastSampleMs = nowMs
                val smoothed = smoothRecoveredTransition(prev, recovered, dtSec)
                    .copy(aimTrackId = currentTrackId)
                trackedAim = smoothed
                return smoothed
            }
            trackedAim = null
            currentTrackId = 0L
            lastTurnSign = 0
            consistentTurnFrames = 0
            filteredVelDegPerSec = 0.0
            recoveryEngine.reset()
            return null
        }

        val validRaw = rawAim
        lastGoodDirectAimMs = nowMs
        lastAimSeenMs = nowMs
        lastSampleMs = nowMs
        val rawRad = atan2(validRaw.direction.y.toDouble(), validRaw.direction.x.toDouble())

        if (prev == null) {
            currentTrackId = nextTrackId++
            recoveryEngine.updateKalman(rawRad, validRaw.confidence, dtSec)
            trackedAim = validRaw.copy(isRecovered = false, recoverySource = null, aimTrackId = currentTrackId)
            lastTurnSign = 0
            consistentTurnFrames = 0
            filteredVelDegPerSec = 0.0
            return trackedAim
        }

        val originDist = prev.cueOrigin.distanceTo(validRaw.cueOrigin)
        val expectedR = validRaw.cueRadius.coerceAtLeast(6f)
        if (originDist > expectedR * 1.15f) {
            currentTrackId = nextTrackId++
            recoveryEngine.reset()
            recoveryEngine.updateKalman(rawRad, validRaw.confidence, dtSec)
            trackedAim = validRaw.copy(isRecovered = false, recoverySource = null, aimTrackId = currentTrackId)
            lastTurnSign = 0
            consistentTurnFrames = 0
            filteredVelDegPerSec = 0.0
            return trackedAim
        }
        if (currentTrackId == 0L) {
            currentTrackId = nextTrackId++
        }

        // Feed verified direct detection into 2-state Angular Kalman Predictor
        recoveryEngine.updateKalman(rawRad, validRaw.confidence, dtSec)

        // 1. Sub-pixel cue origin lock with single-frame micro-tremor deadband
        val smoothedOrigin = when {
            originDist <= 0.35f -> prev.cueOrigin
            originDist <= expectedR * 0.45f -> Pt(
                prev.cueOrigin.x + (validRaw.cueOrigin.x - prev.cueOrigin.x) * 0.38f,
                prev.cueOrigin.y + (validRaw.cueOrigin.y - prev.cueOrigin.y) * 0.38f
            )
            else -> Pt(
                prev.cueOrigin.x + (validRaw.cueOrigin.x - prev.cueOrigin.x) * 0.78f,
                prev.cueOrigin.y + (validRaw.cueOrigin.y - prev.cueOrigin.y) * 0.78f
            )
        }

        // 2. 1-Euro adaptive angular smoothing: suppresses oscillating jitter while tracking monotonic tiny moves
        val prevRad = atan2(prev.direction.y.toDouble(), prev.direction.x.toDouble())
        val deltaRad = atan2(sin(rawRad - prevRad), cos(rawRad - prevRad))
        val deltaDeg = deltaRad * 180.0 / PI
        val absDeltaDeg = abs(deltaDeg)

        // Ignore tiny one-frame angle jitter. A small movement must persist
        // in the same direction across consecutive captures before it is accepted.
        val turnSign = when {
            deltaDeg > 0.12 -> 1
            deltaDeg < -0.12 -> -1
            else -> 0
        }
        if (turnSign != 0 && turnSign == lastTurnSign) {
            consistentTurnFrames++
        } else {
            consistentTurnFrames = if (turnSign != 0) 1 else 0
            lastTurnSign = turnSign
        }

        val rawVel = deltaDeg / dtSec
        filteredVelDegPerSec = 0.40 * rawVel + 0.60 * filteredVelDegPerSec

        // Do not freeze sub-degree intentional drags. Keep only a very small
        // anti-jitter deadband; once a real direction change is detected, move
        // the displayed trajectory by at least 35% of that measured change.
        val angleAlpha = when {
            // Sub-0.18 degree changes are treated as detector/capture noise.
            absDeltaDeg < 0.18 -> 0.0
            // For small drags, require two consecutive samples with the same
            // turn direction; otherwise keep the previous trajectory unchanged.
            absDeltaDeg < 0.55 && consistentTurnFrames < 2 -> 0.0
            absDeltaDeg < 0.55 -> 0.42
            absDeltaDeg >= 1.80 -> 1.0
            else -> oneEuroAlpha(
                dtSec = dtSec,
                absVelDegPerSec = abs(filteredVelDegPerSec),
                minCutoffHz = 2.4,
                beta = 0.16
            ).coerceIn(0.35, 1.0)
        }

        val finalRad = prevRad + deltaRad * angleAlpha
        val finalDir = Pt(cos(finalRad).toFloat(), sin(finalRad).toFloat()).normalized()
        val finalDeg = ((finalRad * 180.0 / PI).toFloat() % 360f + 360f) % 360f
        val smoothR = prev.cueRadius + (validRaw.cueRadius - prev.cueRadius) * 0.25f

        val result = validRaw.copy(
            cueOrigin = smoothedOrigin,
            cueRadius = smoothR,
            direction = finalDir,
            angleDeg = finalDeg,
            isRecovered = false,
            recoverySource = null,
            aimTrackId = currentTrackId
        )
        trackedAim = result
        return result
    }

    private fun smoothRecoveredTransition(
        prev: DetectedAimLine,
        recovered: DetectedAimLine,
        dtSec: Double
    ): DetectedAimLine {
        val prevRad = atan2(prev.direction.y.toDouble(), prev.direction.x.toDouble())
        val recRad = atan2(recovered.direction.y.toDouble(), recovered.direction.x.toDouble())
        val deltaRad = atan2(sin(recRad - prevRad), cos(recRad - prevRad))
        val absDeltaDeg = abs(deltaRad * 180.0 / PI)

        val alpha = when {
            recovered.recoverySource == "KALMAN_COAST" -> 1.0
            absDeltaDeg <= 0.28 -> 0.0
            absDeltaDeg >= 4.0 -> 0.88
            else -> oneEuroAlpha(
                dtSec = dtSec,
                absVelDegPerSec = absDeltaDeg / dtSec.coerceAtLeast(0.015),
                minCutoffHz = 1.9,
                beta = 0.12
            ).coerceIn(0.24, 0.90)
        }
        val finalRad = prevRad + deltaRad * alpha
        val finalDir = Pt(cos(finalRad).toFloat(), sin(finalRad).toFloat()).normalized()
        val finalDeg = ((finalRad * 180.0 / PI).toFloat() % 360f + 360f) % 360f
        return recovered.copy(
            direction = finalDir,
            angleDeg = finalDeg
        )
    }

    private fun stabilizeContact(
        stableAim: DetectedAimLine?,
        rawContact: Ball?,
        nowMs: Long
    ): Ball? {
        if (stableAim == null) {
            trackedContact = null
            consistentObjTurnFrames = 0
            lastObjTurnSign = 0
            filteredObjVelDegPerSec = 0.0
            return null
        }

        if (rawContact != null) {
            val dtSec = if (lastContactSeenMs > 0L) {
                ((nowMs - lastContactSeenMs).coerceIn(12L, 250L)) / 1000.0
            } else {
                0.045
            }
            lastContactSeenMs = nowMs
            lastContactAngleDeg = stableAim.angleDeg
            val prev = trackedContact
            val smoothed = if (prev != null && prev.center.distanceTo(rawContact.center) <= rawContact.radius * 0.55f) {
                val dist = prev.center.distanceTo(rawContact.center)
                val center = if (dist <= 0.85f) {
                    prev.center
                } else {
                    Pt(
                        prev.center.x + (rawContact.center.x - prev.center.x) * 0.32f,
                        prev.center.y + (rawContact.center.y - prev.center.y) * 0.32f
                    )
                }
                val r = prev.radius + (rawContact.radius - prev.radius) * 0.25f
                val prevObs = prev.observedObjectDirection
                val rawObs = rawContact.observedObjectDirection
                val smoothedObs = if (prevObs != null && rawObs != null &&
                    prevObs.length() > 0.5f && rawObs.length() > 0.5f
                ) {
                    val prevRad = atan2(prevObs.y.toDouble(), prevObs.x.toDouble())
                    val rawRad = atan2(rawObs.y.toDouble(), rawObs.x.toDouble())
                    val deltaRad = atan2(sin(rawRad - prevRad), cos(rawRad - prevRad))
                    val deltaDeg = deltaRad * 180.0 / PI
                    val absDeltaDeg = abs(deltaDeg)

                    val objTurnSign = when {
                        deltaDeg > 0.10 -> 1
                        deltaDeg < -0.10 -> -1
                        else -> 0
                    }
                    if (objTurnSign != 0 && objTurnSign == lastObjTurnSign) {
                        consistentObjTurnFrames++
                    } else {
                        consistentObjTurnFrames = if (objTurnSign != 0) 1 else 0
                        lastObjTurnSign = objTurnSign
                    }
                    filteredObjVelDegPerSec = 0.35 * (deltaDeg / dtSec) + 0.65 * filteredObjVelDegPerSec

                    // Update the object-ball direction on small but consistent
                    // aim movements instead of retaining the previous collision path.
                    val obsAlpha = when {
                        absDeltaDeg <= 0.08 && consistentObjTurnFrames < 2 -> 0.0
                        absDeltaDeg >= 3.50 -> 1.0
                        else -> oneEuroAlpha(
                            dtSec = dtSec,
                            absVelDegPerSec = abs(filteredObjVelDegPerSec),
                            minCutoffHz = 1.9,
                            beta = 0.12
                        ).coerceIn(0.30, 0.98)
                    }
                    val finalRad = prevRad + deltaRad * obsAlpha
                    Pt(cos(finalRad).toFloat(), sin(finalRad).toFloat()).normalized()
                } else {
                    rawObs
                }
                rawContact.copy(
                    center = center,
                    radius = r,
                    observedObjectDirection = smoothedObs
                )
            } else {
                consistentObjTurnFrames = 0
                lastObjTurnSign = 0
                filteredObjVelDegPerSec = 0.0
                rawContact
            }
            trackedContact = smoothed
            return smoothed
        }

        val prev = trackedContact ?: return null
        val elapsed = nowMs - lastContactSeenMs
        val angleShift = abs(stableAim.angleDeg - lastContactAngleDeg).let { min(it, 360f - it) }
        if (elapsed in 0L..MAX_CONTACT_DROP_HOLD_MS &&
            angleShift <= 1.25f &&
            stillIntersectsRay(stableAim.cueOrigin, stableAim.direction, prev.center, stableAim.cueRadius + prev.radius)
        ) {
            return prev
        }

        trackedContact = null
        consistentObjTurnFrames = 0
        lastObjTurnSign = 0
        filteredObjVelDegPerSec = 0.0
        return null
    }

    private fun oneEuroAlpha(
        dtSec: Double,
        absVelDegPerSec: Double,
        minCutoffHz: Double,
        beta: Double
    ): Double {
        val cutoff = minCutoffHz + beta * absVelDegPerSec
        val tau = 1.0 / (2.0 * PI * cutoff)
        return dtSec / (dtSec + tau)
    }

    private fun stillIntersectsRay(
        origin: Pt,
        dir: Pt,
        targetCenter: Pt,
        collisionRadius: Float
    ): Boolean {
        val toTarget = targetCenter - origin
        val proj = toTarget.dot(dir)
        if (proj <= 0f) return false
        val perpSq = toTarget.dot(toTarget) - proj * proj
        val rSq = collisionRadius * collisionRadius
        if (perpSq > rSq) return false
        val impactT = proj - sqrt(max(0f, rSq - perpSq))
        return impactT > 0.1f
    }

    companion object {
        val MAX_AIM_DROP_HOLD_MS = 380L
        val MAX_CONTACT_DROP_HOLD_MS = 200L
    }
}
