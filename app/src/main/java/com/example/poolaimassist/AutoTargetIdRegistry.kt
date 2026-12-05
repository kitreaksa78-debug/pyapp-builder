package com.example.poolaimassist

import kotlin.math.hypot

data class TrackedEntityId(
    val id: String,
    val kind: String, // "AIM_LINE", "CUE_BALL", "CONTACT_BALL", "POCKET"
    val anchor: Pt,
    val radius: Float,
    val lastSeenMs: Long,
    val confidence: Float
)

/**
 * Auto ID / Auto-Anchor registry so the app tracks key game entities (cue ball,
 * white aim line, contacted object ball) automatically without redundant full-frame scans.
 */
class AutoTargetIdRegistry(
    private val matchRadiusPx: Float = 28f,
    private val ttlMs: Long = 180L
) {
    private val entities = mutableMapOf<String, TrackedEntityId>()
    private var seq = 1

    fun clearAll() {
        entities.clear()
        seq = 1
    }

    fun clearExpired(nowMs: Long) {
        val it = entities.iterator()
        while (it.hasNext()) {
            val entry = it.next()
            if (nowMs - entry.value.lastSeenMs > ttlMs) {
                it.remove()
            }
        }
    }

    fun bindOrCreate(
        kind: String,
        point: Pt,
        radius: Float,
        confidence: Float,
        nowMs: Long,
        fixedId: String? = null
    ): TrackedEntityId {
        clearExpired(nowMs)

        if (fixedId != null) {
            val updated = TrackedEntityId(fixedId, kind, point, radius, nowMs, confidence)
            entities[fixedId] = updated
            return updated
        }

        var bestMatch: TrackedEntityId? = null
        var bestDist = matchRadiusPx
        for (item in entities.values) {
            if (item.kind != kind) continue
            val d = hypot(point.x - item.anchor.x, point.y - item.anchor.y)
            if (d <= bestDist) {
                bestDist = d
                bestMatch = item
            }
        }

        return if (bestMatch != null) {
            val updated = bestMatch.copy(
                anchor = point,
                radius = radius,
                lastSeenMs = nowMs,
                confidence = confidence
            )
            entities[bestMatch.id] = updated
            updated
        } else {
            val newId = "${kind}_${seq++}"
            val created = TrackedEntityId(newId, kind, point, radius, nowMs, confidence)
            entities[newId] = created
            created
        }
    }

    fun get(id: String): TrackedEntityId? = entities[id]

    fun getSummary(): String {
        if (entities.isEmpty()) return "AutoIDs: none"
        return entities.values.joinToString(", ") {
            "${it.id}@(${it.anchor.x.toInt()},${it.anchor.y.toInt()})"
        }
    }
}
