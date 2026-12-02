package com.example.poolaimassist

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.max
import kotlin.math.min

data class TrajectoryOutput(
    val shotGuides: List<ShotGuide>,
    val cueAimLine: Pair<Pt, Pt>?,
    val uncertaintyWarning: String? = null
)

class TrajectoryCalculator {

    fun calculate(
        table: DetectedTable?,
        pocketsResult: PocketDetectionResult,
        balls: List<Ball>
    ): TrajectoryOutput {
        if (table == null || !table.isValid) {
            return TrajectoryOutput(emptyList(), null, "Table boundaries uncertain")
        }
        if (!pocketsResult.allVerified || pocketsResult.pockets.size != 6) {
            return TrajectoryOutput(emptyList(), null, "Six pockets not yet verified")
        }
        val cueBall = balls.firstOrNull { it.type == BallType.CUE }
            ?: return TrajectoryOutput(emptyList(), null, "Cue ball not detected")

        val objectBalls = balls.filter { it.type != BallType.CUE }
        if (objectBalls.isEmpty()) {
            return TrajectoryOutput(emptyList(), null, "No object balls detected")
        }

        val avgBallRadius = balls.map { it.radius }.average().toFloat().coerceAtLeast(6f)
        val playableInner = table.bounds.inset(avgBallRadius * 0.9f, avgBallRadius * 0.9f)
        val guides = mutableListOf<ShotGuide>()

        for (target in objectBalls) {
            for (pocket in pocketsResult.pockets) {
                val objVec = pocket.center - target.center
                val objDist = objVec.length()
                if (objDist < avgBallRadius * 1.5f) continue
                val objDir = objVec.normalized()

                val collisionDist = cueBall.radius + target.radius
                val ghostBallCenter = target.center - objDir * collisionDist
                val firstContactPoint = target.center - objDir * target.radius

                // Reject ghost ball outside table cushions
                if (!table.bounds.contains(ghostBallCenter, margin = cueBall.radius * 0.35f)) {
                    continue
                }

                val cueVec = ghostBallCenter - cueBall.center
                val cueDist = cueVec.length()
                if (cueDist < avgBallRadius * 0.5f) continue
                val cueDir = cueVec.normalized()

                val dot = cueDir.dot(objDir).coerceIn(-1f, 1f)
                val cutAngleDeg = (acos(dot.toDouble()) * 180.0 / PI).toFloat()

                // Physically impossible cut (> 82 deg backwards/grazing)
                if (cutAngleDeg > 82f) continue

                val cueBlock = findBlockingBall(
                    start = cueBall.center,
                    end = ghostBallCenter,
                    balls = balls,
                    ignoreIds = setOf(cueBall.id, target.id),
                    clearanceRadius = cueBall.radius * 1.88f
                )
                val objBlock = findBlockingBall(
                    start = target.center,
                    end = pocket.center,
                    balls = balls,
                    ignoreIds = setOf(cueBall.id, target.id),
                    clearanceRadius = target.radius * 1.88f
                )
                val blockingBall = cueBlock ?: objBlock
                val isBlocked = blockingBall != null

                // Cushion reflection prediction: cue ball tangent/deflection or bank reflection
                val cushionPoints = predictCushionPath(
                    start = ghostBallCenter,
                    initialDir = computePostImpactCueDirection(cueDir, objDir, cutAngleDeg),
                    bounds = playableInner,
                    maxBounces = 2
                )
                val exitDir = if (cushionPoints.size >= 2) {
                    (cushionPoints.last() - cushionPoints[cushionPoints.lastIndex - 1]).normalized()
                } else {
                    null
                }

                val angleScore = (1f - (cutAngleDeg / 82f)).coerceIn(0f, 1f)
                val distFactor = (1f - ((cueDist + objDist) / (table.bounds.width * 2.2f))).coerceIn(0.1f, 1f)
                val pocketConf = pocket.confidence
                val totalScore = (if (isBlocked) 0.15f else 1.0f) *
                    (angleScore * 0.65f + distFactor * 0.20f + pocketConf * 0.15f)

                guides.add(
                    ShotGuide(
                        targetBall = target,
                        pocket = pocket,
                        cueBallCenter = cueBall.center,
                        ghostBallCenter = ghostBallCenter,
                        firstContactPoint = firstContactPoint,
                        aimDirection = cueDir,
                        objectBallDirection = objDir,
                        cutAngleDegrees = cutAngleDeg,
                        isBlocked = isBlocked,
                        blockingBall = blockingBall,
                        cushionBouncePoints = cushionPoints,
                        cushionExitDirection = exitDir,
                        confidence = min(table.confidence, pocket.confidence),
                        score = totalScore
                    )
                )
            }
        }

        // Sort: unblocked first, then smallest cut angle ascending
        val sortedGuides = guides.sortedWith(
            compareBy<ShotGuide> { it.isBlocked }
                .thenBy { it.cutAngleDegrees }
                .thenByDescending { it.score }
        )

        val primaryGuide = sortedGuides.firstOrNull { !it.isBlocked } ?: sortedGuides.firstOrNull()
        val longAimLine = primaryGuide?.let { guide ->
            val rayHit = intersectRayWithRect(cueBall.center, guide.aimDirection, playableInner)
            cueBall.center to (rayHit ?: guide.ghostBallCenter)
        }

        return TrajectoryOutput(
            shotGuides = sortedGuides,
            cueAimLine = longAimLine,
            uncertaintyWarning = null
        )
    }

    /**
     * Computes cue ball post-impact tangent direction (90 deg to line of centers for stun/rolling cut).
     */
    fun computePostImpactCueDirection(cueDir: Pt, objDir: Pt, cutAngleDeg: Float): Pt {
        if (cutAngleDeg < 2f) return cueDir
        // Tangent perpendicular to object ball travel direction on the same side as cueDir
        val perp1 = Pt(-objDir.y, objDir.x)
        val perp2 = Pt(objDir.y, -objDir.x)
        return if (perp1.dot(cueDir) >= perp2.dot(cueDir)) perp1 else perp2
    }

    /**
     * Predicts reflection bounce points off inner cushion rectangle boundaries.
     */
    fun predictCushionPath(
        start: Pt,
        initialDir: Pt,
        bounds: RectBounds,
        maxBounces: Int = 2
    ): List<Pt> {
        val dirLen = initialDir.length()
        if (dirLen < 1e-4f || bounds.width <= 4f || bounds.height <= 4f) return emptyList()

        val pts = mutableListOf(start)
        var cur = Pt(
            start.x.coerceIn(bounds.left + 0.5f, bounds.right - 0.5f),
            start.y.coerceIn(bounds.top + 0.5f, bounds.bottom - 0.5f)
        )
        var dir = initialDir.normalized()

        repeat(maxBounces) {
            val hit = intersectRayWithRectAndNormal(cur, dir, bounds) ?: return pts
            val (hitPt, normal) = hit
            pts.add(hitPt)
            // Reflect: d' = d - 2 * dot(d, n) * n
            val dDotN = dir.dot(normal)
            dir = (dir - normal * (2f * dDotN)).normalized()
            cur = hitPt + normal * 1.0f
        }
        return pts
    }

    fun intersectRayWithRect(origin: Pt, dir: Pt, bounds: RectBounds): Pt? {
        return intersectRayWithRectAndNormal(origin, dir, bounds)?.first
    }

    private fun intersectRayWithRectAndNormal(
        origin: Pt,
        dir: Pt,
        bounds: RectBounds
    ): Pair<Pt, Pt>? {
        var bestT = Float.MAX_VALUE
        var bestNormal = Pt(0f, 0f)

        if (abs(dir.x) > 1e-5f) {
            val tLeft = (bounds.left - origin.x) / dir.x
            if (tLeft > 0.5f && tLeft < bestT) {
                val y = origin.y + dir.y * tLeft
                if (y in bounds.top..bounds.bottom) {
                    bestT = tLeft
                    bestNormal = Pt(1f, 0f)
                }
            }
            val tRight = (bounds.right - origin.x) / dir.x
            if (tRight > 0.5f && tRight < bestT) {
                val y = origin.y + dir.y * tRight
                if (y in bounds.top..bounds.bottom) {
                    bestT = tRight
                    bestNormal = Pt(-1f, 0f)
                }
            }
        }

        if (abs(dir.y) > 1e-5f) {
            val tTop = (bounds.top - origin.y) / dir.y
            if (tTop > 0.5f && tTop < bestT) {
                val x = origin.x + dir.x * tTop
                if (x in bounds.left..bounds.right) {
                    bestT = tTop
                    bestNormal = Pt(0f, 1f)
                }
            }
            val tBottom = (bounds.bottom - origin.y) / dir.y
            if (tBottom > 0.5f && tBottom < bestT) {
                val x = origin.x + dir.x * tBottom
                if (x in bounds.left..bounds.right) {
                    bestT = tBottom
                    bestNormal = Pt(0f, -1f)
                }
            }
        }

        return if (bestT < Float.MAX_VALUE) {
            (origin + dir * bestT) to bestNormal
        } else {
            null
        }
    }

    private fun findBlockingBall(
        start: Pt,
        end: Pt,
        balls: List<Ball>,
        ignoreIds: Set<Int>,
        clearanceRadius: Float
    ): Ball? {
        val seg = end - start
        val segLenSq = seg.dot(seg)
        if (segLenSq < 1e-4f) return null

        var closestBall: Ball? = null
        var minProj = Float.MAX_VALUE

        for (b in balls) {
            if (b.id in ignoreIds) continue
            val t = ((b.center - start).dot(seg) / segLenSq).coerceIn(0f, 1f)
            if (t <= 0.02f || t >= 0.98f) continue
            val proj = start + seg * t
            val dist = b.center.distanceTo(proj)
            if (dist < clearanceRadius && t < minProj) {
                minProj = t
                closestBall = b
            }
        }
        return closestBall
    }
}
