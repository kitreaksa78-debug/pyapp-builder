package com.poolaim.fourcorner

import kotlin.math.hypot

/**
 * Estimates visible ball movement between consecutive frames.
 */
class CollisionObserver {
    data class Observation(
        val motionX1: FloatArray, val motionY1: FloatArray,
        val motionX2: FloatArray, val motionY2: FloatArray,
        val contactX: FloatArray, val contactY: FloatArray,
        val contactAge: FloatArray
    )
    private data class Previous(val x: Float, val y: Float, val radius: Float, val label: String)
    private data class Motion(val x1: Float, val y1: Float, val x2: Float, val y2: Float, val dx: Float, val dy: Float)
    private var previous: List<Previous> = emptyList()
    private var lastContacts: List<Triple<Float, Float, Long>> = emptyList()

    fun observe(current: List<OfflineBallVision.Ball>): Observation {
        val now = System.currentTimeMillis()
        val used = HashSet<Int>()
        val motions = mutableListOf<Motion>()
        val matched = mutableMapOf<Int, Motion>()

        current.forEachIndexed { index, ball ->
            var best = -1
            var bestDistance = Float.MAX_VALUE
            previous.forEachIndexed { oldIndex, old ->
                if (oldIndex in used) return@forEachIndexed
                val distance = hypot(ball.x - old.x, ball.y - old.y)
                val maxJump = (maxOf(ball.radius, old.radius) * 3.2f).coerceAtLeast(18f)
                if (distance < bestDistance && distance <= maxJump &&
                    (ball.label == old.label || ball.label == "CUE" || old.label == "CUE")) {
                    best = oldIndex
                    bestDistance = distance
                }
            }
            if (best >= 0) {
                used.add(best)
                val old = previous[best]
                val dx = ball.x - old.x
                val dy = ball.y - old.y
                if (hypot(dx, dy) >= 1.5f) {
                    val motion = Motion(old.x, old.y, ball.x, ball.y, dx, dy)
                    motions.add(motion)
                    matched[index] = motion
                }
            }
        }

        val contacts = mutableListOf<Triple<Float, Float, Long>>()
        for (i in current.indices) for (j in i + 1 until current.size) {
            val a = current[i]; val b = current[j]
            val ma = matched[i] ?: continue
            val mb = matched[j] ?: continue
            val distance = hypot(a.x - b.x, a.y - b.y)
            val touchingDistance = a.radius + b.radius + maxOf(a.radius, b.radius) * 0.28f
            if (distance <= touchingDistance) {
                val movementA = hypot(ma.dx, ma.dy)
                val movementB = hypot(mb.dx, mb.dy)
                if (movementA + movementB >= 4f) {
                    contacts.add(Triple((a.x + b.x) / 2f, (a.y + b.y) / 2f, now))
                }
            }
        }
        if (contacts.isNotEmpty()) lastContacts = contacts
        lastContacts = lastContacts.filter { now - it.third < 1400L }
        previous = current.map { Previous(it.x, it.y, it.radius, it.label) }

        return Observation(
            motionX1 = motions.map { it.x1 }.toFloatArray(),
            motionY1 = motions.map { it.y1 }.toFloatArray(),
            motionX2 = motions.map { it.x2 }.toFloatArray(),
            motionY2 = motions.map { it.y2 }.toFloatArray(),
            contactX = lastContacts.map { it.first }.toFloatArray(),
            contactY = lastContacts.map { it.second }.toFloatArray(),
            contactAge = lastContacts.map { (now - it.third).toFloat() }.toFloatArray()
        )
    }
}
