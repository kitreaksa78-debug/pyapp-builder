package com.example.poolaimassist

import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

object TrajectoryCalculator {

    private const val MAX_CUT_ANGLE_DEG = 80f

    fun computeShotGuides(cueBall: Ball, objectBalls: List<Ball>, pockets: List<Pt>): List<ShotGuide> {
        if (pockets.isEmpty()) return emptyList()
        val ballDiameter = cueBall.radiusPx * 2f

        val guides = mutableListOf<ShotGuide>()
        for (obj in objectBalls) {
            for (pocket in pockets) {
                val travelDir = (pocket - obj.center).normalized()
                if (travelDir.length() < 0.01f) continue

                val ghost = obj.center - (travelDir * ballDiameter)
                val cueToGhost = (ghost - cueBall.center).normalized()
                val cutAngle = angleBetweenDeg(cueToGhost, travelDir)

                val blockers = objectBalls.filter { it !== obj }
                val cuePathBlocked = blockers.any {
                    distancePointToSegment(it.center, cueBall.center, ghost) < it.radiusPx + cueBall.radiusPx * 0.85f
                }
                val objectPathBlocked = blockers.any {
                    distancePointToSegment(it.center, obj.center, pocket) < it.radiusPx + obj.radiusPx * 0.85f
                }

                if (cutAngle <= MAX_CUT_ANGLE_DEG && !cuePathBlocked && !objectPathBlocked) {
                    guides.add(ShotGuide(obj, pocket, ghost, cutAngle))
                }
            }
        }
        return guides.sortedBy { it.cutAngleDeg }
    }

    /**
     * Ranks shot guides so shots aligned with the detected white aim line get priority when available.
     */
    fun prioritizeWithAimLine(
        guides: List<ShotGuide>,
        cueBall: Ball,
        aimLine: WhiteAimLine?
    ): List<ShotGuide> {
        if (guides.isEmpty() || aimLine == null) return guides
        val aimDir = Pt(cos(aimLine.angleRad), sin(aimLine.angleRad)).normalized()
        return guides.sortedWith(
            compareBy<ShotGuide> { guide ->
                val toGhost = (guide.ghostBallCenter - cueBall.center).normalized()
                angleBetweenDeg(aimDir, toGhost)
            }.thenBy { it.cutAngleDeg }
        )
    }

    private fun distancePointToSegment(p: Pt, a: Pt, b: Pt): Float {
        val ab = b - a
        val denom = ab.x * ab.x + ab.y * ab.y
        if (denom < 0.0001f) return (p - a).length()
        val ap = p - a
        val t = ((ap.x * ab.x + ap.y * ab.y) / denom).coerceIn(0f, 1f)
        val closest = a + ab * t
        return (p - closest).length()
    }

    private fun angleBetweenDeg(a: Pt, b: Pt): Float {
        val dot = (a.x * b.x + a.y * b.y).toDouble()
        val clamped = min(1.0, max(-1.0, dot))
        return (acos(clamped) * 180.0 / PI).toFloat()
    }
}
