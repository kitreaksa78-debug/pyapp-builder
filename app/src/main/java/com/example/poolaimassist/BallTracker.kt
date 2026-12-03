package com.example.poolaimassist

import kotlin.math.hypot
import kotlin.math.max

/**
 * Lightweight temporal association for live screen-capture frames.
 * Detections receive persistent IDs using globally sorted nearest-neighbour matches,
 * with a small velocity prediction and class compatibility check. This avoids the
 * per-frame ID churn that otherwise makes cue/object-ball selection flicker.
 */
class BallTracker(
    private val forgetAfterFrames: Int = 7,
    private val maxDistanceInRadii: Float = 2.8f
) {
    private data class Track(
        val id: Int,
        var center: Pt,
        var previousCenter: Pt,
        var radius: Float,
        var type: BallType,
        var missed: Int = 0
    )

    private data class Match(val trackId: Int, val detectionIndex: Int, val distance: Float)

    private val tracks = LinkedHashMap<Int, Track>()
    private var nextId = 1

    @Synchronized
    fun update(detections: List<Ball>): List<Ball> {
        if (detections.isEmpty()) {
            ageUnmatched(emptySet())
            return emptyList()
        }

        val candidates = ArrayList<Match>()
        for ((id, track) in tracks) {
            val predicted = track.center + (track.center - track.previousCenter)
            for (index in detections.indices) {
                val ball = detections[index]
                if (!compatible(track.type, ball.type)) continue
                val distance = hypot(
                    (ball.center.x - predicted.x).toDouble(),
                    (ball.center.y - predicted.y).toDouble()
                ).toFloat()
                val gate = max(track.radius, ball.radius) * maxDistanceInRadii * (1f + track.missed * 0.18f)
                if (distance <= gate) candidates.add(Match(id, index, distance))
            }
        }

        candidates.sortBy { it.distance }
        val usedTracks = HashSet<Int>()
        val usedDetections = HashSet<Int>()
        val assigned = HashMap<Int, Int>()

        for (match in candidates) {
            if (match.trackId in usedTracks || match.detectionIndex in usedDetections) continue
            usedTracks.add(match.trackId)
            usedDetections.add(match.detectionIndex)
            assigned[match.detectionIndex] = match.trackId
        }

        for (index in detections.indices) {
            if (index !in usedDetections) {
                val id = nextId++
                assigned[index] = id
                val ball = detections[index]
                tracks[id] = Track(id, ball.center, ball.center, ball.radius, ball.type)
                usedTracks.add(id)
            }
        }

        val result = detections.mapIndexed { index, ball ->
            val id = assigned.getValue(index)
            val track = tracks.getValue(id)
            if (track.center != ball.center) {
                val old = track.center
                // Fast response while retaining enough smoothing to suppress pixel jitter.
                val alpha = if (old.distanceTo(ball.center) > ball.radius * 0.75f) 0.82f else 0.62f
                val filtered = old + (ball.center - old) * alpha
                track.previousCenter = old
                track.center = filtered
            }
            track.radius = track.radius * 0.35f + ball.radius * 0.65f
            track.type = ball.type
            track.missed = 0
            ball.copy(id = id, center = track.center, radius = track.radius)
        }

        ageUnmatched(usedTracks)
        return result
    }

    @Synchronized
    fun reset() {
        tracks.clear()
        nextId = 1
    }

    private fun ageUnmatched(used: Set<Int>) {
        val iterator = tracks.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            if (entry.key !in used) {
                entry.value.missed++
                if (entry.value.missed > forgetAfterFrames) iterator.remove()
            }
        }
    }

    private fun compatible(a: BallType, b: BallType): Boolean =
        a == b || a == BallType.UNKNOWN || b == BallType.UNKNOWN ||
            (a == BallType.STRIPE && b == BallType.SOLID) ||
            (a == BallType.SOLID && b == BallType.STRIPE)
}
