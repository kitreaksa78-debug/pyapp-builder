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
 * Implements OpenCV / 8-Ball-Pool tracking best practices:
 * 1. Adaptive velocity-aware deadband smoothing (eliminates idle sub-pixel tremor while
 *    snapping instantaneously on deliberate fast aiming drags).
 * 2. Cue-ball origin locking & deadband (prevents minor disc-centroid noise from swaying long bank lines).
 * 3. Cue-ball-verified frame-drop persistence (bridges 1..4 dropped detection frames seamlessly
 *    while the cue ball remains stationary, yet clears immediately the moment a shot is fired).
 * 4. Target contact ball spatial smoothing & brief drop tolerance at steady angles.
 */
class AimStabilizer(
    private val cueDiscVerifier: ((PixelBuffer, Pt, Float) -> Boolean)? = null
) {

    private var trackedAim: DetectedAimLine? = null
    private var lastAimSeenMs: Long = 0L
    private var lastTurnSign: Int = 0
    private var consistentTurnFrames: Int = 0

    private var trackedContact: Ball? = null
    private var lastContactSeenMs: Long = 0L
    private var lastContactAngleDeg: Float = 0f

    fun reset() {
        trackedAim = null
        lastAimSeenMs = 0L
        lastTurnSign = 0
        consistentTurnFrames = 0
        trackedContact = null
        lastContactSeenMs = 0L
        lastContactAngleDeg = 0f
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

        val stableAim = stabilizeAim(buffer, rawAim, nowMs)
        val stableContact = stabilizeContact(stableAim, rawContact, nowMs)
        return stableAim to stableContact
    }

    private fun stabilizeAim(
        buffer: PixelBuffer,
        rawAim: DetectedAimLine?,
        nowMs: Long
    ): DetectedAimLine? {
        val prev = trackedAim
        if (rawAim == null) {
            if (prev == null) return null
            val elapsed = nowMs - lastAimSeenMs
            val cueStillThere = cueDiscVerifier?.invoke(buffer, prev.cueOrigin, prev.cueRadius) ?: true
            // Hold smoothly across brief occlusions while cue ball is still parked; clear fast if shot fired
            if (cueStillThere && elapsed in 0L..MAX_AIM_DROP_HOLD_MS) {
                return prev
            }
            trackedAim = null
            lastTurnSign = 0
            consistentTurnFrames = 0
            return null
        }

        lastAimSeenMs = nowMs
        if (prev == null) {
            trackedAim = rawAim
            lastTurnSign = 0
            consistentTurnFrames = 0
            return rawAim
        }

        val originDist = prev.cueOrigin.distanceTo(rawAim.cueOrigin)
        val expectedR = rawAim.cueRadius.coerceAtLeast(6f)
        // If cue ball jumped to a new spot on table, reset smoothing cleanly
        if (originDist > expectedR * 1.15f) {
            trackedAim = rawAim
            lastTurnSign = 0
            consistentTurnFrames = 0
            return rawAim
        }

        // 1. Stabilize Cue Ball Origin with micro-deadband
        val smoothedOrigin = when {
            originDist <= 0.9f -> prev.cueOrigin
            originDist <= expectedR * 0.55f -> Pt(
                prev.cueOrigin.x + (rawAim.cueOrigin.x - prev.cueOrigin.x) * 0.24f,
                prev.cueOrigin.y + (rawAim.cueOrigin.y - prev.cueOrigin.y) * 0.24f
            )
            else -> Pt(
                prev.cueOrigin.x + (rawAim.cueOrigin.x - prev.cueOrigin.x) * 0.65f,
                prev.cueOrigin.y + (rawAim.cueOrigin.y - prev.cueOrigin.y) * 0.65f
            )
        }

        // 2. Adaptive velocity-aware angle deadband smoothing
        val prevRad = atan2(prev.direction.y.toDouble(), prev.direction.x.toDouble())
        val rawRad = atan2(rawAim.direction.y.toDouble(), rawAim.direction.x.toDouble())
        val deltaRad = atan2(sin(rawRad - prevRad), cos(rawRad - prevRad))
        val deltaDeg = abs(deltaRad * 180.0 / PI)

        val turnSign = when {
            deltaRad > 0.002 -> 1
            deltaRad < -0.002 -> -1
            else -> 0
        }
        if (turnSign != 0 && turnSign == lastTurnSign) {
            consistentTurnFrames++
        } else {
            consistentTurnFrames = if (turnSign != 0) 1 else 0
            lastTurnSign = turnSign
        }

        val angleAlpha = when {
            deltaDeg <= 0.30 -> 0.08
            deltaDeg <= 0.95 -> if (consistentTurnFrames >= 2) 0.46 else 0.24
            deltaDeg <= 2.40 -> 0.68
            else -> 1.0
        }

        val finalRad = prevRad + deltaRad * angleAlpha
        val finalDir = Pt(cos(finalRad).toFloat(), sin(finalRad).toFloat()).normalized()
        val finalDeg = ((finalRad * 180.0 / PI).toFloat() % 360f + 360f) % 360f
        val smoothR = prev.cueRadius + (rawAim.cueRadius - prev.cueRadius) * 0.25f

        val result = rawAim.copy(
            cueOrigin = smoothedOrigin,
            cueRadius = smoothR,
            direction = finalDir,
            angleDeg = finalDeg
        )
        trackedAim = result
        return result
    }

    private fun stabilizeContact(
        stableAim: DetectedAimLine?,
        rawContact: Ball?,
        nowMs: Long
    ): Ball? {
        if (stableAim == null) {
            trackedContact = null
            return null
        }

        if (rawContact != null) {
            lastContactSeenMs = nowMs
            lastContactAngleDeg = stableAim.angleDeg
            val prev = trackedContact
            val smoothed = if (prev != null && prev.center.distanceTo(rawContact.center) <= rawContact.radius * 0.55f) {
                val dist = prev.center.distanceTo(rawContact.center)
                val center = if (dist <= 0.7f) {
                    prev.center
                } else {
                    Pt(
                        prev.center.x + (rawContact.center.x - prev.center.x) * 0.34f,
                        prev.center.y + (rawContact.center.y - prev.center.y) * 0.34f
                    )
                }
                val r = prev.radius + (rawContact.radius - prev.radius) * 0.25f
                rawContact.copy(center = center, radius = r)
            } else {
                rawContact
            }
            trackedContact = smoothed
            return smoothed
        }

        // rawContact == null: hold briefly ONLY if aim angle is nearly steady and ball still blocks ray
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
        return null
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
