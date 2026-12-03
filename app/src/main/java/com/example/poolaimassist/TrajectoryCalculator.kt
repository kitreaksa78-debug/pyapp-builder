package com.example.poolaimassist

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

data class TrajectoryOutput(
    val shotGuides: List<ShotGuide>,
    val cueAimLine: Pair<Pt, Pt>?,
    val uncertaintyWarning: String? = null,
    val liveAimCushionPath: List<Pt> = emptyList(),
    val isLiveAimActive: Boolean = false,
    val liveAimAngleDeg: Float? = null,
    val liveAimConfidence: Float = 0f
)

class TrajectoryCalculator {

    fun calculate(
        table: DetectedTable?,
        pocketsResult: PocketDetectionResult,
        balls: List<Ball>,
        liveAim: DetectedAimLine? = null
    ): TrajectoryOutput {
        if (table == null || !table.isValid) {
            return TrajectoryOutput(emptyList(), null, "Table boundaries uncertain")
        }
        if (!pocketsResult.allVerified || pocketsResult.pockets.size != 6) {
            return TrajectoryOutput(emptyList(), null, "Six pockets not yet verified")
        }

        if (liveAim != null) {
            return calculateLiveTrajectory(table, pocketsResult, balls, liveAim)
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
                    initialDir = computePostImpactCueDirection(cueDir, objDir),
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
                        score = totalScore,
                        cueImpactPath = listOf(cueBall.center, ghostBallCenter),
                        objectBallBouncePoints = listOf(target.center, pocket.center),
                        pocketsHitAfterBank = if (!isBlocked) pocket else null,
                        isLiveAim = false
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
     * Traces the detected straight live guideline to its first local object-ball contact
     * or the first cushion. It never invents bank segments without a separately detected
     * reflected guideline. After contact it traces the object-ball path and cue-ball tangent.
     */
    private fun calculateLiveTrajectory(
        table: DetectedTable,
        pocketsResult: PocketDetectionResult,
        balls: List<Ball>,
        liveAim: DetectedAimLine
    ): TrajectoryOutput {
        val cueBall = liveAim.cueBall
        val objectBalls = balls.filter { it.id != cueBall.id }
        val cueBounds = table.bounds.inset(cueBall.radius * 0.90f, cueBall.radius * 0.90f)

        val cuePathPts = mutableListOf(cueBall.center)
        var curOrigin = cueBall.center
        var curDir = liveAim.direction.normalized()
        if (curDir.length() < 1e-4f) {
            return TrajectoryOutput(emptyList(), null, "Invalid aim direction")
        }

        var impactedGuide: ShotGuide? = null

        for (bounceIdx in 0..0) {
            val wallHit = intersectRayWithRectAndNormal(curOrigin, curDir, cueBounds)
            val wallDist = wallHit?.first?.distanceTo(curOrigin) ?: Float.MAX_VALUE

            // Check swept-circle collision with every object ball before reaching wall
            var hitBall: Ball? = null
            var hitT = Float.MAX_VALUE
            for (obj in objectBalls) {
                val t = intersectRayWithSweptCircle(
                    origin = curOrigin,
                    dir = curDir,
                    targetCenter = obj.center,
                    collisionRadius = cueBall.radius + obj.radius
                ) ?: continue
                if (t in 0.25f..wallDist && t < hitT) {
                    hitT = t
                    hitBall = obj
                }
            }

            if (hitBall != null) {
                val ghostCenter = curOrigin + curDir * hitT
                cuePathPts.add(ghostCenter)

                val objDir = (hitBall.center - ghostCenter).normalized()
                val firstContact = ghostCenter + objDir * cueBall.radius
                val dot = curDir.dot(objDir).coerceIn(-1f, 1f)
                val cutAngleDeg = (acos(dot.toDouble()) * 180.0 / PI).toFloat()

                val objTrace = traceObjectBallPath(
                    startCenter = hitBall.center,
                    initialDir = objDir,
                    ballRadius = hitBall.radius,
                    ignoreId = hitBall.id,
                    cueId = cueBall.id,
                    tableBounds = table.bounds,
                    pockets = pocketsResult.pockets,
                    otherBalls = balls,
                    maxBounces = 2
                )

                val cueDeflectDir = computePostImpactCueDirection(curDir, objDir)
                val cuePostBounces = predictCushionPath(
                    start = ghostCenter,
                    initialDir = cueDeflectDir,
                    bounds = cueBounds,
                    maxBounces = 2
                )
                val exitDir = if (cuePostBounces.size >= 2) {
                    (cuePostBounces.last() - cuePostBounces[cuePostBounces.lastIndex - 1]).normalized()
                } else {
                    null
                }

                val targetPocket = objTrace.pocketHit ?: pocketsResult.pockets.maxByOrNull { p ->
                    (p.center - hitBall.center).normalized().dot(objDir)
                } ?: pocketsResult.pockets.first()

                impactedGuide = ShotGuide(
                    targetBall = hitBall,
                    pocket = targetPocket,
                    cueBallCenter = cueBall.center,
                    ghostBallCenter = ghostCenter,
                    firstContactPoint = firstContact,
                    aimDirection = curDir,
                    objectBallDirection = objDir,
                    cutAngleDegrees = cutAngleDeg,
                    isBlocked = false,
                    blockingBall = null,
                    cushionBouncePoints = cuePostBounces,
                    cushionExitDirection = exitDir,
                    confidence = min(table.confidence, liveAim.confidence),
                    score = 1f,
                    cueImpactPath = cuePathPts.toList(),
                    objectBallBouncePoints = objTrace.points,
                    pocketsHitAfterBank = objTrace.pocketHit,
                    isLiveAim = true
                )
                break
            }

            if (wallHit == null) break
            val hitPt = wallHit.first
            cuePathPts.add(hitPt)

            // Stop if cue ball rolls directly into a pocket opening
            val scratchedPocket = pocketsResult.pockets.firstOrNull {
                it.center.distanceTo(hitPt) <= it.radius * 1.45f
            }
            if (scratchedPocket != null) break

            // The detected white guideline is a straight live ray. We do not invent
            // extra bank segments when no local target was actually detected on that ray.
            // A bank shot needs a separately detected reflected guideline, not blind
            // reflections that can create the false zig-zag seen in the user's screenshot.
            break
        }

        val firstSegEnd = cuePathPts.getOrElse(1) {
            intersectRayWithRect(cueBall.center, liveAim.direction, cueBounds) ?: cueBall.center
        }

        return TrajectoryOutput(
            shotGuides = listOfNotNull(impactedGuide),
            cueAimLine = cueBall.center to firstSegEnd,
            uncertaintyWarning = null,
            liveAimCushionPath = cuePathPts,
            isLiveAimActive = true,
            liveAimAngleDeg = liveAim.angleDeg,
            liveAimConfidence = liveAim.confidence
        )
    }

    private data class ObjectBallTrace(
        val points: List<Pt>,
        val pocketHit: PocketCandidate?
    )

    private fun traceObjectBallPath(
        startCenter: Pt,
        initialDir: Pt,
        ballRadius: Float,
        ignoreId: Int,
        cueId: Int,
        tableBounds: RectBounds,
        pockets: List<PocketCandidate>,
        otherBalls: List<Ball>,
        maxBounces: Int = 2
    ): ObjectBallTrace {
        if (initialDir.length() < 1e-4f) return ObjectBallTrace(emptyList(), null)
        val innerBounds = tableBounds.inset(ballRadius * 0.90f, ballRadius * 0.90f)
        val pts = mutableListOf(startCenter)
        var cur = Pt(
            startCenter.x.coerceIn(innerBounds.left + 0.5f, innerBounds.right - 0.5f),
            startCenter.y.coerceIn(innerBounds.top + 0.5f, innerBounds.bottom - 0.5f)
        )
        var dir = initialDir.normalized()

        for (step in 0..maxBounces) {
            val wallHit = intersectRayWithRectAndNormal(cur, dir, innerBounds)
            val wallDist = wallHit?.first?.distanceTo(cur) ?: Float.MAX_VALUE

            // 1. Check if object ball collides with another ball along this path before rail
            var hitOtherT = Float.MAX_VALUE
            for (b in otherBalls) {
                if (b.id == ignoreId || b.id == cueId) continue
                val t = intersectRayWithSweptCircle(cur, dir, b.center, ballRadius + b.radius) ?: continue
                if (t in 0.5f..wallDist && t < hitOtherT) {
                    hitOtherT = t
                }
            }

            // 2. Check if ray enters any pocket opening before reaching wall / secondary ball
            var pocketHit: PocketCandidate? = null
            var pocketHitT = Float.MAX_VALUE
            val limitDist = min(wallDist, hitOtherT)
            for (p in pockets) {
                val toPocket = p.center - cur
                val proj = toPocket.dot(dir)
                if (proj <= 0.5f || proj > limitDist + p.radius * 1.15f) continue
                val closestPt = cur + dir * proj
                val perpDist = p.center.distanceTo(closestPt)
                if (perpDist <= p.radius * 1.32f && proj < pocketHitT) {
                    pocketHitT = proj
                    pocketHit = p
                }
            }

            if (pocketHit != null) {
                pts.add(pocketHit.center)
                return ObjectBallTrace(pts, pocketHit)
            }

            if (hitOtherT < wallDist && hitOtherT < Float.MAX_VALUE) {
                pts.add(cur + dir * hitOtherT)
                return ObjectBallTrace(pts, null)
            }

            if (wallHit == null) break
            val (hitPt, wallNormal) = wallHit
            pts.add(hitPt)

            // Also treat touching a pocket rim cleanly as pocketed
            val rimPocket = pockets.firstOrNull { it.center.distanceTo(hitPt) <= it.radius * 1.45f }
            if (rimPocket != null) {
                pts[pts.lastIndex] = rimPocket.center
                return ObjectBallTrace(pts, rimPocket)
            }

            if (step == maxBounces) break
            val dDotN = dir.dot(wallNormal)
            dir = (dir - wallNormal * (2f * dDotN)).normalized()
            cur = hitPt + wallNormal * 1.0f
        }

        return ObjectBallTrace(pts, null)
    }

    fun intersectRayWithSweptCircle(
        origin: Pt,
        dir: Pt,
        targetCenter: Pt,
        collisionRadius: Float
    ): Float? {
        val toTarget = targetCenter - origin
        val proj = toTarget.dot(dir)
        if (proj <= 0f) return null
        val perpSq = toTarget.dot(toTarget) - proj * proj
        val rSq = collisionRadius * collisionRadius
        if (perpSq > rSq) return null
        val halfChord = sqrt(max(0f, rSq - perpSq))
        val impactT = proj - halfChord
        return if (impactT > 0.1f) impactT else null
    }

    /**
     * Computes cue ball post-impact tangent direction (90 deg to line of centers for stun/rolling cut).
     */
    fun computePostImpactCueDirection(cueDir: Pt, objDir: Pt): Pt {
        val incoming = cueDir.normalized()
        val normal = objDir.normalized()
        if (incoming.length() < 1e-4f || normal.length() < 1e-4f) return Pt(0f, 0f)

        // For a neutral/no-spin equal-mass collision, the component along the
        // line-of-centres transfers to the object ball. The cue ball keeps only
        // its tangential component. A near-full hit therefore has almost no
        // predicted cue-ball travel after impact.
        val tangent = incoming - normal * incoming.dot(normal)
        return if (tangent.length() < 0.035f) Pt(0f, 0f) else tangent.normalized()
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
