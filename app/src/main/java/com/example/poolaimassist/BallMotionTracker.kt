package com.example.poolaimassist

import android.graphics.Bitmap
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Tracks the locally detected object ball after the aiming ray disappears.
 *
 * It uses a small grayscale appearance template and searches only near the last
 * known ball position. This is intentionally local and CPU-light for 4 GB devices.
 * It does not read or modify game memory.
 */
data class BallMotionState(
    val trail: List<Pt> = emptyList(),
    val projectedPath: List<Pt> = emptyList(),
    val impactDetected: Boolean = false,
    val confidence: Float = 0f,
    val speedPxPerSecond: Float = 0f,
    val center: Pt? = null
)

class BallMotionTracker(
    private val templateGrid: Int = 7,
    private val maxTrailPoints: Int = 24
) {
    private var template: IntArray? = null
    private var radiusPx: Float = 0f
    private var lastCenter: Pt? = null
    private var lastTimestampMs: Long = 0L
    private var lastMotionTimestampMs: Long = 0L
    private var previousVelocity = Pt(0f, 0f)
    private var movingFrames = 0
    private var stationaryFrames = 0
    private val trail = mutableListOf<Pt>()

    @Synchronized
    fun update(
        frame: Bitmap,
        table: DetectedTable?,
        seedBall: Ball?,
        timestampMs: Long
    ): BallMotionState {
        if (frame.isRecycled || frame.width < 20 || frame.height < 20) return snapshot(table, 0f)

        if (seedBall != null && table?.isValid == true) {
            val seedCenter = seedBall.center
            val oldCenter = lastCenter
            val shouldReSeed = template == null ||
                radiusPx <= 0f ||
                abs(radiusPx - seedBall.radius) > seedBall.radius * 0.55f ||
                (oldCenter != null && oldCenter.distanceTo(seedCenter) > seedBall.radius * 5f &&
                    timestampMs - lastMotionTimestampMs > 700L)

            if (shouldReSeed) {
                radiusPx = seedBall.radius.coerceIn(5f, min(frame.width, frame.height) * 0.08f)
                template = captureTemplate(frame, seedCenter, radiusPx)
                lastCenter = seedCenter
                lastTimestampMs = timestampMs
                lastMotionTimestampMs = timestampMs
                previousVelocity = Pt(0f, 0f)
                movingFrames = 0
                stationaryFrames = 0
                trail.clear()
                trail.add(seedCenter)
                return snapshot(table, 1f)
            }

            // While the aim ray is visible, refresh the lock from the detector.
            // Small detector jitter is filtered instead of being counted as motion.
            if (oldCenter == null) {
                lastCenter = seedCenter
                lastTimestampMs = timestampMs
                trail.add(seedCenter)
            } else {
                val displacement = oldCenter.distanceTo(seedCenter)
                val dt = ((timestampMs - lastTimestampMs).coerceAtLeast(16L) / 1000f).coerceAtMost(0.25f)
                if (displacement >= max(1.8f, radiusPx * 0.16f) &&
                    displacement <= radiusPx * 5f
                ) {
                    val measured = (seedCenter - oldCenter) * (1f / dt)
                    previousVelocity = Pt(
                        previousVelocity.x * 0.25f + measured.x * 0.75f,
                        previousVelocity.y * 0.25f + measured.y * 0.75f
                    )
                    movingFrames++
                    stationaryFrames = 0
                    lastMotionTimestampMs = timestampMs
                    if (trail.isEmpty() || trail.last().distanceTo(seedCenter) >= radiusPx * 0.12f) {
                        trail.add(seedCenter)
                        while (trail.size > maxTrailPoints) trail.removeAt(0)
                    }
                    lastCenter = seedCenter
                } else if (displacement <= radiusPx * 0.65f) {
                    val stable = Pt(
                        oldCenter.x * 0.72f + seedCenter.x * 0.28f,
                        oldCenter.y * 0.72f + seedCenter.y * 0.28f
                    )
                    lastCenter = stable
                    template = blendTemplate(template, captureTemplate(frame, stable, radiusPx), 0.08f)
                    stationaryFrames++
                    previousVelocity = previousVelocity * 0.35f
                    if (stationaryFrames >= 2) movingFrames = 0
                }
                lastTimestampMs = timestampMs
            }
            return snapshot(table, 1f)
        }

        val currentTemplate = template ?: return BallMotionState()
        val center = lastCenter ?: return BallMotionState()
        if (table?.isValid != true) return snapshot(null, 0f)

        val dt = ((timestampMs - lastTimestampMs).coerceAtLeast(16L) / 1000f).coerceAtMost(0.25f)
        val predicted = center + previousVelocity * dt
        val velocityMagnitude = previousVelocity.length()
        val searchRadius = max(radiusPx * 3.8f, velocityMagnitude * dt * 1.9f + radiusPx * 1.8f)
            .coerceAtMost(min(table.bounds.width, table.bounds.height) * 0.22f)
        val step = max(3, (radiusPx / 4f).roundToInt())
        val best = findBestMatch(
            frame = frame,
            template = currentTemplate,
            around = predicted,
            searchRadius = searchRadius,
            step = step,
            radius = radiusPx
        )

        if (best == null || best.second > MATCH_THRESHOLD) {
            if (timestampMs - lastMotionTimestampMs > 1400L) reset()
            lastTimestampMs = timestampMs
            return snapshot(table, 0f)
        }

        val next = best.first
        val displacement = next.distanceTo(center)
        val minMotion = max(1.8f, radiusPx * 0.16f)
        if (displacement >= minMotion) {
            val measuredVelocity = (next - center) * (1f / dt)
            previousVelocity = Pt(
                previousVelocity.x * 0.25f + measuredVelocity.x * 0.75f,
                previousVelocity.y * 0.25f + measuredVelocity.y * 0.75f
            )
            movingFrames++
            stationaryFrames = 0
            lastMotionTimestampMs = timestampMs
            if (trail.isEmpty() || trail.last().distanceTo(next) >= radiusPx * 0.12f) {
                trail.add(next)
                while (trail.size > maxTrailPoints) trail.removeAt(0)
            }
            lastCenter = next
        } else {
            movingFrames = 0
            previousVelocity = previousVelocity * 0.45f
        }
        lastTimestampMs = timestampMs
        return snapshot(table, (1f - best.second / MATCH_THRESHOLD).coerceIn(0f, 1f))
    }

    @Synchronized
    fun reset() {
        template = null
        radiusPx = 0f
        lastCenter = null
        lastTimestampMs = 0L
        lastMotionTimestampMs = 0L
        previousVelocity = Pt(0f, 0f)
        movingFrames = 0
        stationaryFrames = 0
        trail.clear()
    }

    private fun snapshot(table: DetectedTable?, confidence: Float): BallMotionState {
        val center = lastCenter
        val trailList = trail.toList()
        val projected = if (center != null && table?.isValid == true && previousVelocity.length() > 8f) {
            val dir = previousVelocity.normalized()
            val bounds = table.bounds.inset(
                table.cushionInsetPx + radiusPx,
                table.cushionInsetPx + radiusPx
            )
            val hit = rayToBounds(center, dir, bounds)
            if (hit != null && hit.distanceTo(center) > radiusPx * 1.5f) {
                val hitVerticalRail = abs(hit.x - bounds.left) <= 2f || abs(hit.x - bounds.right) <= 2f
                val reflected = if (hitVerticalRail) Pt(-dir.x, dir.y) else Pt(dir.x, -dir.y)
                val nextHit = rayToBounds(hit + reflected * 1.5f, reflected, bounds)
                if (nextHit != null) listOf(center, hit, nextHit) else listOf(center, hit)
            } else emptyList()
        } else emptyList()
        return BallMotionState(
            trail = trailList,
            projectedPath = projected,
            impactDetected = movingFrames >= 2,
            confidence = confidence,
            speedPxPerSecond = previousVelocity.length(),
            center = center
        )
    }

    private fun captureTemplate(bitmap: Bitmap, center: Pt, radius: Float): IntArray? {
        val half = max(3f, radius * 0.58f)
        val values = IntArray(templateGrid * templateGrid)
        var index = 0
        for (gy in 0 until templateGrid) {
            for (gx in 0 until templateGrid) {
                val x = (center.x - half + (2f * half * gx / (templateGrid - 1))).roundToInt()
                val y = (center.y - half + (2f * half * gy / (templateGrid - 1))).roundToInt()
                if (x !in 0 until bitmap.width || y !in 0 until bitmap.height) return null
                values[index++] = luminance(bitmap.getPixel(x, y))
            }
        }
        return values
    }

    private fun findBestMatch(
        frame: Bitmap,
        template: IntArray,
        around: Pt,
        searchRadius: Float,
        step: Int,
        radius: Float
    ): Pair<Pt, Float>? {
        val half = max(3f, radius * 0.58f)
        val left = max(half.toInt() + 1, (around.x - searchRadius).toInt())
        val right = min(frame.width - half.toInt() - 2, (around.x + searchRadius).toInt())
        val top = max(half.toInt() + 1, (around.y - searchRadius).toInt())
        val bottom = min(frame.height - half.toInt() - 2, (around.y + searchRadius).toInt())
        if (left >= right || top >= bottom) return null

        var bestPoint: Pt? = null
        var bestScore = Float.MAX_VALUE
        var y = top
        while (y <= bottom) {
            var x = left
            while (x <= right) {
                val patch = IntArray(templateGrid * templateGrid)
                var idx = 0
                for (gy in 0 until templateGrid) {
                    for (gx in 0 until templateGrid) {
                        val px = (x - half + (2f * half * gx / (templateGrid - 1))).roundToInt()
                        val py = (y - half + (2f * half * gy / (templateGrid - 1))).roundToInt()
                        patch[idx++] = luminance(frame.getPixel(px, py))
                    }
                }
                var error = 0f
                for (i in patch.indices) error += abs(patch[i] - template[i])
                error /= patch.size
                if (error < bestScore) {
                    bestScore = error
                    bestPoint = Pt(x.toFloat(), y.toFloat())
                }
                x += step
            }
            y += step
        }
        return bestPoint?.let { it to bestScore }
    }

    private fun blendTemplate(old: IntArray?, fresh: IntArray?, alpha: Float): IntArray? {
        if (old == null) return fresh
        if (fresh == null || fresh.size != old.size) return old
        return IntArray(old.size) { (old[it] * (1f - alpha) + fresh[it] * alpha).roundToInt() }
    }

    private fun luminance(color: Int): Int {
        val r = (color shr 16) and 0xFF
        val g = (color shr 8) and 0xFF
        val b = color and 0xFF
        return (0.299f * r + 0.587f * g + 0.114f * b).roundToInt()
    }

    private fun rayToBounds(origin: Pt, direction: Pt, bounds: RectBounds): Pt? {
        var bestT = Float.MAX_VALUE
        if (direction.x > 1e-4f) bestT = min(bestT, (bounds.right - origin.x) / direction.x)
        if (direction.x < -1e-4f) bestT = min(bestT, (bounds.left - origin.x) / direction.x)
        if (direction.y > 1e-4f) bestT = min(bestT, (bounds.bottom - origin.y) / direction.y)
        if (direction.y < -1e-4f) bestT = min(bestT, (bounds.top - origin.y) / direction.y)
        if (bestT <= 0f || bestT == Float.MAX_VALUE) return null
        return origin + direction * bestT
    }

    companion object {
        private const val MATCH_THRESHOLD = 42f
    }
}
