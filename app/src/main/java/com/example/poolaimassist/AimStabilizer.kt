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
    private val cueDiscVerifier: ((PixelBuffer, Pt, Float) -> Boolean)? = null
) {

    private var trackedAim: DetectedAimLine? = null
    private var lastAimSeenMs: Long = 0L
    private var lastSampleMs: Long = 0L
    private var filteredVelDegPerSec: Double = 0.0
    private var lastTurnSign: Int = 0
    private var consistentTurnFrames: Int = 0
    private var pendingJumpOrigin: Pt? = null
    private var pendingJumpFrames: Int = 0
    private var nextAimTrackId: Int = 1
    private var activeAimTrackId: Int = 0

    private var trackedContact: Ball? = null
    private var lastContactSeenMs: Long = 0L
    private var lastContactAngleDeg: Float = 0f
    private var filteredObjVelDegPerSec: Double = 0.0
    private var lastObjTurnSign: Int = 0
    private var consistentObjTurnFrames: Int = 0
    private var nextContactTrackId: Int = 1
    private var activeContactTrackId: Int = 0
    private val rememberedContacts = mutableListOf<Ball>()

    fun reset() {
        trackedAim = null
        lastAimSeenMs = 0L
        lastSampleMs = 0L
        filteredVelDegPerSec = 0.0
        lastTurnSign = 0
        consistentTurnFrames = 0
        pendingJumpOrigin = null
        pendingJumpFrames = 0
        activeAimTrackId = 0

        trackedContact = null
        lastContactSeenMs = 0L
        lastContactAngleDeg = 0f
        filteredObjVelDegPerSec = 0.0
        lastObjTurnSign = 0
        consistentObjTurnFrames = 0
        activeContactTrackId = 0
        rememberedContacts.clear()
    }

    fun refreshContactHold(nowMs: Long) {
        if (trackedContact != null) {
            lastContactSeenMs = nowMs
        }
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

        val stableAim = stabilizeAim(buffer, table, rawAim, nowMs)
        val stableContact = stabilizeContact(stableAim, rawContact, nowMs)
        return stableAim to stableContact
    }

    fun stabilizeAim(
        buffer: PixelBuffer,
        table: DetectedTable?,
        rawAim: DetectedAimLine?,
        nowMs: Long
    ): DetectedAimLine? {
        if (table == null || !table.isValid) {
            reset()
            return null
        }
        val prev = trackedAim
        if (rawAim == null) {
            if (prev == null) return null
            val elapsed = nowMs - lastAimSeenMs
            val cueStillThere = cueDiscVerifier?.invoke(buffer, prev.cueOrigin, prev.cueRadius) ?: true
            if (cueStillThere && elapsed in 0L..MAX_AIM_DROP_HOLD_MS) {
                return prev
            }
            trackedAim = null
            lastTurnSign = 0
            consistentTurnFrames = 0
            filteredVelDegPerSec = 0.0
            return null
        }

        val prevSample = if (lastSampleMs > 0L) lastSampleMs else nowMs - 45L
        val dtSec = ((nowMs - prevSample).coerceIn(12L, 250L)) / 1000.0
        lastAimSeenMs = nowMs
        lastSampleMs = nowMs

        if (prev == null) {
            activeAimTrackId = nextAimTrackId++
            val assigned = rawAim.copy(trackId = activeAimTrackId)
            trackedAim = assigned
            lastTurnSign = 0
            consistentTurnFrames = 0
            filteredVelDegPerSec = 0.0
            return assigned
        }

        val originDist = prev.cueOrigin.distanceTo(rawAim.cueOrigin)
        val expectedR = rawAim.cueRadius.coerceAtLeast(6f)
        if (originDist > expectedR * 1.15f) {
            val oldCueStillThere = cueDiscVerifier?.invoke(buffer, prev.cueOrigin, prev.cueRadius) ?: false
            if (oldCueStillThere) {
                val pending = pendingJumpOrigin
                if (pending != null && pending.distanceTo(rawAim.cueOrigin) <= expectedR * 0.8f) {
                    pendingJumpFrames++
                } else {
                    pendingJumpOrigin = rawAim.cueOrigin
                    pendingJumpFrames = 1
                }
                if (pendingJumpFrames < 2) {
                    return prev
                }
            }
            pendingJumpOrigin = null
            pendingJumpFrames = 0
            rememberedContacts.clear()
            trackedContact = null
            activeContactTrackId = 0
            activeAimTrackId = nextAimTrackId++
            val assigned = rawAim.copy(trackId = activeAimTrackId)
            trackedAim = assigned
            lastTurnSign = 0
            consistentTurnFrames = 0
            filteredVelDegPerSec = 0.0
            return assigned
        }
        pendingJumpOrigin = null
        pendingJumpFrames = 0

        // 1. Sub-pixel cue origin lock with micro-tremor deadband
        val smoothedOrigin = when {
            originDist <= 1.1f -> prev.cueOrigin
            originDist <= expectedR * 0.45f -> Pt(
                prev.cueOrigin.x + (rawAim.cueOrigin.x - prev.cueOrigin.x) * 0.28f,
                prev.cueOrigin.y + (rawAim.cueOrigin.y - prev.cueOrigin.y) * 0.28f
            )
            else -> Pt(
                prev.cueOrigin.x + (rawAim.cueOrigin.x - prev.cueOrigin.x) * 0.72f,
                prev.cueOrigin.y + (rawAim.cueOrigin.y - prev.cueOrigin.y) * 0.72f
            )
        }

        // 2. 1-Euro adaptive angular smoothing + steady deadband lock
        val prevRad = atan2(prev.direction.y.toDouble(), prev.direction.x.toDouble())
        val rawRad = atan2(rawAim.direction.y.toDouble(), rawAim.direction.x.toDouble())
        val deltaRad = atan2(sin(rawRad - prevRad), cos(rawRad - prevRad))
        val deltaDeg = deltaRad * 180.0 / PI
        val absDeltaDeg = abs(deltaDeg)

        val turnSign = when {
            deltaDeg > 0.10 -> 1
            deltaDeg < -0.10 -> -1
            else -> 0
        }
        if (turnSign != 0 && turnSign == lastTurnSign) {
            consistentTurnFrames++
        } else {
            consistentTurnFrames = if (turnSign != 0) 1 else 0
            lastTurnSign = turnSign
        }

        val rawVel = deltaDeg / dtSec
        filteredVelDegPerSec = 0.35 * rawVel + 0.65 * filteredVelDegPerSec

        val angleAlpha = when {
            absDeltaDeg <= 0.34 && consistentTurnFrames < 3 -> 0.0
            absDeltaDeg >= 3.80 -> 1.0
            else -> oneEuroAlpha(
                dtSec = dtSec,
                absVelDegPerSec = abs(filteredVelDegPerSec),
                minCutoffHz = 1.7,
                beta = 0.11
            ).coerceIn(0.18, 0.96)
        }

        val aimLockedIdle = originDist <= 1.1f && angleAlpha == 0.0
        val finalRad = prevRad + deltaRad * angleAlpha
        val finalDir = if (aimLockedIdle) prev.direction else Pt(cos(finalRad).toFloat(), sin(finalRad).toFloat()).normalized()
        val finalDeg = if (aimLockedIdle) prev.angleDeg else ((finalRad * 180.0 / PI).toFloat() % 360f + 360f) % 360f
        val smoothR = if (aimLockedIdle) prev.cueRadius else prev.cueRadius + (rawAim.cueRadius - prev.cueRadius) * 0.25f

        val result = rawAim.copy(
            cueOrigin = smoothedOrigin,
            cueRadius = smoothR,
            direction = finalDir,
            angleDeg = finalDeg,
            trackId = activeAimTrackId
        )
        trackedAim = result
        return result
    }

    fun stabilizeContact(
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
                val center = if (dist <= 1.20f) {
                    prev.center
                } else {
                    Pt(
                        prev.center.x + (rawContact.center.x - prev.center.x) * 0.32f,
                        prev.center.y + (rawContact.center.y - prev.center.y) * 0.32f
                    )
                }
                val r = if (abs(rawContact.radius - prev.radius) <= 0.65f) {
                    prev.radius
                } else {
                    prev.radius + (rawContact.radius - prev.radius) * 0.20f
                }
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

                    val obsAlpha = when {
                        absDeltaDeg <= 0.32 && consistentObjTurnFrames < 3 -> 0.0
                        absDeltaDeg >= 3.50 -> 1.0
                        else -> oneEuroAlpha(
                            dtSec = dtSec,
                            absVelDegPerSec = abs(filteredObjVelDegPerSec),
                            minCutoffHz = 1.9,
                            beta = 0.12
                        ).coerceIn(0.20, 0.96)
                    }
                    val finalRad = prevRad + deltaRad * obsAlpha
                    Pt(cos(finalRad).toFloat(), sin(finalRad).toFloat()).normalized()
                } else if (rawObs == null && prevObs != null &&
                    dist <= 1.5f &&
                    abs(stableAim.angleDeg - lastContactAngleDeg).let { min(it, 360f - it) } <= 0.8f
                ) {
                    prevObs
                } else {
                    rawObs
                }
                val keepId = if (activeContactTrackId > 0) activeContactTrackId else nextContactTrackId++
                activeContactTrackId = keepId
                rawContact.copy(
                    id = keepId,
                    label = "T#$keepId",
                    center = center,
                    radius = r,
                    observedObjectDirection = smoothedObs
                )
            } else {
                consistentObjTurnFrames = 0
                lastObjTurnSign = 0
                filteredObjVelDegPerSec = 0.0
                val remembered = findMatchingRememberedContact(rawContact)
                if (remembered != null) {
                    activeContactTrackId = remembered.id
                    rawContact.copy(
                        id = remembered.id,
                        label = remembered.label,
                        center = if (remembered.center.distanceTo(rawContact.center) <= 1.6f) remembered.center else rawContact.center,
                        radius = if (abs(remembered.radius - rawContact.radius) <= 0.65f) remembered.radius else rawContact.radius
                    )
                } else {
                    activeContactTrackId = nextContactTrackId++
                    rawContact.copy(
                        id = activeContactTrackId,
                        label = "T#$activeContactTrackId"
                    )
                }
            }
            rememberContact(smoothed)
            trackedContact = smoothed
            return smoothed
        }

        val prev = trackedContact
        val elapsed = nowMs - lastContactSeenMs
        val angleShift = abs(stableAim.angleDeg - lastContactAngleDeg).let { min(it, 360f - it) }
        if (prev != null &&
            elapsed in 0L..MAX_CONTACT_REMEMBER_HOLD_MS &&
            angleShift <= 14.0f &&
            stillIntersectsRay(stableAim.cueOrigin, stableAim.direction, prev.center, stableAim.cueRadius + prev.radius)
        ) {
            return prev
        }

        val rememberedAlongRay = findClosestRememberedAlongRay(stableAim)
        if (rememberedAlongRay != null) {
            trackedContact = rememberedAlongRay
            activeContactTrackId = rememberedAlongRay.id
            lastContactSeenMs = nowMs
            lastContactAngleDeg = stableAim.angleDeg
            return rememberedAlongRay
        }

        trackedContact = null
        consistentObjTurnFrames = 0
        lastObjTurnSign = 0
        filteredObjVelDegPerSec = 0.0
        return null
    }

    private fun findMatchingRememberedContact(ball: Ball): Ball? {
        return rememberedContacts
            .filter { it.center.distanceTo(ball.center) <= ball.radius * 0.55f }
            .minByOrNull { it.center.distanceTo(ball.center) }
    }

    private fun rememberContact(ball: Ball) {
        val idx = rememberedContacts.indexOfFirst { it.id == ball.id || it.center.distanceTo(ball.center) <= ball.radius * 0.55f }
        if (idx >= 0) {
            rememberedContacts[idx] = ball
        } else {
            rememberedContacts.add(ball)
            if (rememberedContacts.size > 16) {
                rememberedContacts.removeAt(0)
            }
        }
    }

    private fun findClosestRememberedAlongRay(stableAim: DetectedAimLine): Ball? {
        var best: Ball? = null
        var bestT = Float.MAX_VALUE
        for (ball in rememberedContacts) {
            val colR = stableAim.cueRadius + ball.radius
            val toTarget = ball.center - stableAim.cueOrigin
            val proj = toTarget.dot(stableAim.direction)
            if (proj <= stableAim.cueRadius * 1.5f) continue
            val perpSq = toTarget.dot(toTarget) - proj * proj
            val rSq = colR * colR
            if (perpSq > rSq) continue
            val impactT = proj - sqrt(max(0f, rSq - perpSq))
            if (impactT > 0.1f && impactT < bestT) {
                bestT = impactT
                best = ball
            }
        }
        return best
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
        val MAX_CONTACT_DROP_HOLD_MS = 240L
        val MAX_CONTACT_REMEMBER_HOLD_MS = 1800L
    }
}
