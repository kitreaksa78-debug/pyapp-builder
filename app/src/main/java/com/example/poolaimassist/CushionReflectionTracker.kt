package com.example.poolaimassist

/** Exactly three values are exposed for each detected cushion reflection. */
data class CushionReflection(
    val wallId: WallId,
    val incomingDirection: Pt,
    val outgoingDirection: Pt
)

enum class WallId { TOP, RIGHT, BOTTOM, LEFT, UNKNOWN }

/** Derives reflection metadata from an already calculated path; it does not scan the table. */
object CushionReflectionTracker {
    fun fromPath(path: List<Pt>, bounds: RectBounds, tolerancePx: Float = 24f): List<CushionReflection> {
        if (path.size < 3) return emptyList()
        val result = mutableListOf<CushionReflection>()
        for (i in 1 until path.lastIndex) {
            val hit = path[i]
            val wall = nearestWall(hit, bounds)
            val distance = when (wall) {
                WallId.TOP -> kotlin.math.abs(hit.y - bounds.top)
                WallId.RIGHT -> kotlin.math.abs(hit.x - bounds.right)
                WallId.BOTTOM -> kotlin.math.abs(hit.y - bounds.bottom)
                WallId.LEFT -> kotlin.math.abs(hit.x - bounds.left)
                WallId.UNKNOWN -> Float.MAX_VALUE
            }
            if (distance > tolerancePx) continue
            result += CushionReflection(
                wallId = wall,
                incomingDirection = (hit - path[i - 1]).normalized(),
                outgoingDirection = (path[i + 1] - hit).normalized()
            )
        }
        return result
    }

    private fun nearestWall(p: Pt, b: RectBounds): WallId {
        val distances = listOf(
            WallId.TOP to kotlin.math.abs(p.y - b.top),
            WallId.RIGHT to kotlin.math.abs(p.x - b.right),
            WallId.BOTTOM to kotlin.math.abs(p.y - b.bottom),
            WallId.LEFT to kotlin.math.abs(p.x - b.left)
        )
        return distances.minByOrNull { it.second }?.first ?: WallId.UNKNOWN
    }
}
