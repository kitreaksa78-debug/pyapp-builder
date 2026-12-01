package com.poolaim.fourcorner

import kotlin.math.hypot

class CollisionObserver {
    data class Observation(
        val motionX1: FloatArray, val motionY1: FloatArray,
        val motionX2: FloatArray, val motionY2: FloatArray,
        val contactX: FloatArray, val contactY: FloatArray
    )
    private data class Previous(val x: Float, val y: Float, val radius: Float, val isCue: Boolean)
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
                val distance = hypot((ball.x - old.x).toDouble(), (ball.y - old.y).toDouble()).toFloat()
                val maxJump = (maxOf(ball.radius, old.radius) * 3.0f).coerceAtLeast(16f)
                if (distance < bestDistance && distance <= maxJump && ball.isCue == old.isCue) {
                    best = oldIndex
                    bestDistance = distance
                }
            }
            if (best >= 0) {
                used.add(best)
                val old = previous[best]
                val dx = ball.x - old.x
                val dy = ball.y - old.y
                if (hypot(dx.toDouble(), dy.toDouble()) >= 2.0) {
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
            val distance = hypot((a.x - b.x).toDouble(), (a.y - b.y).toDouble()).toFloat()
            val touchingDistance = a.radius + b.radius + maxOf(a.radius, b.radius) * 0.28f
            if (distance <= touchingDistance) {
                if (hypot(ma.dx.toDouble(), ma.dy.toDouble()) + hypot(mb.dx.toDouble(), mb.dy.toDouble()) >= 4.0) {
                    contacts.add(Triple((a.x + b.x) / 2f, (a.y + b.y) / 2f, now))
                }
            }
        }
        if (contacts.isNotEmpty()) lastContacts = contacts
        lastContacts = lastContacts.filter { now - it.third < 1200L }
        previous = current.map { Previous(it.x, it.y, it.radius, it.isCue) }

        return Observation(
            motionX1 = motions.map { it.x1 }.toFloatArray(),
            motionY1 = motions.map { it.y1 }.toFloatArray(),
            motionX2 = motions.map { it.x2 }.toFloatArray(),
            motionY2 = motions.map { it.y2 }.toFloatArray(),
            contactX = lastContacts.map { it.first }.toFloatArray(),
            contactY = lastContacts.map { it.second }.toFloatArray()
        )
    }
}
