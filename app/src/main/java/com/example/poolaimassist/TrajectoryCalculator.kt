package com.example.poolaimassist

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

data class TrajectoryOutput(
    val shotGuides: List<ShotGuide>,
    val cueAimLine: Pair<Pt, Pt>?,
    val uncertaintyWarning: String? = null,
    val liveAimCushionPath: List<Pt> = emptyList(),
    val isLiveAimActive: Boolean = false,
    val liveAimAngleDeg: Float? = null,
    val liveAimConfidence: Float = 0f,
    val localContactDetected: Boolean = false,
    val shotPower: Float = ShotPowerDetector.DEFAULT_PREVIEW_POWER,
    val cueFinalStopPoint: Pt? = null,
    val objectFinalStopPoint: Pt? = null
)

class TrajectoryCalculator {

    /**
     * Two-Stage Live Pipeline:
     * 1) White Aim Line Detection: traces the live white aiming line from cueOrigin across
     *    up to 4 cushion bank segments (no full-table ball scanning).
     * 2) Local Contact Detection: when localContactBall != null (detected ONLY in the impact zone
     *    along the ray), computes Ghost Ball, First Contact dot, Object Ball path (with cushion banks
     *    & pocket interception), and Cue Ball deflection path.
     */
    fun calculateTwoStage(
        table: DetectedTable?,
        pocketsResult: PocketDetectionResult,
        liveAim: DetectedAimLine?,
        localContactBall: Ball?,
        shotPower: Float = ShotPowerDetector.DEFAULT_PREVIEW_POWER,
        enableWhiteAimLine: Boolean = true,
        enableLocalContact: Boolean = true
    ): TrajectoryOutput {
        if (table == null || !table.isValid) {
            return TrajectoryOutput(emptyList(), null, "Table boundaries uncertain")
        }
        if (!pocketsResult.allVerified || pocketsResult.pockets.size != 6) {
            return TrajectoryOutput(emptyList(), null, "Six pockets not yet verified")
        }
        if (liveAim == null || (!enableWhiteAimLine && !enableLocalContact)) {
            return TrajectoryOutput(emptyList(), null, null)
        }

        val cueBall = Ball(
            id = 0,
            center = liveAim.cueOrigin,
            radius = liveAim.cueRadius,
            type = BallType.CUE,
            displayColorArgb = ColorMath.argb(245, 248, 250),
            colorName = "White",
            label = "CUE"
        )

        val targets = if (enableLocalContact && localContactBall != null) {
            listOf(localContactBall)
        } else {
            emptyList()
        }

        return calculateLiveTrajectory(
            table = table,
            pocketsResult = pocketsResult,
            cueBall = cueBall,
            localTargetBalls = targets,
            liveAim = liveAim,
            shotPower = shotPower.coerceIn(ShotPowerDetector.MIN_POWER, 1.0f),
            maxCueBounces = if (enableLocalContact && localContactBall != null) 3 else 4
        )
    }

    /**
     * General trajectory helper preserving full compatibility for direct geometry / physics tests.
     */
    fun calculate(
        table: DetectedTable?,
        pocketsResult: PocketDetectionResult,
        balls: List<Ball>,
        liveAim: DetectedAimLine? = null,
        shotPower: Float = ShotPowerDetector.DEFAULT_PREVIEW_POWER
    ): TrajectoryOutput {
        if (table == null || !table.isValid) {
            return TrajectoryOutput(emptyList(), null, "Table boundaries uncertain")
        }
        if (!pocketsResult.allVerified || pocketsResult.pockets.size != 6) {
            return TrajectoryOutput(emptyList(), null, "Six pockets not yet verified")
        }

        if (liveAim != null) {
            val cueBall = balls.firstOrNull { it.type == BallType.CUE }
                ?: Ball(0, liveAim.cueOrigin, liveAim.cueRadius, BallType.CUE, ColorMath.argb(245, 248, 250), "White")
            val objectBalls = balls.filter { it.id != cueBall.id }
            return calculateLiveTrajectory(
                table = table,
                pocketsResult = pocketsResult,
                cueBall = cueBall,
                localTargetBalls = objectBalls,
                liveAim = liveAim,
                shotPower = shotPower.coerceIn(ShotPowerDetector.MIN_POWER, 1.0f),
                maxCueBounces = 3
            )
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
                if (!table.bounds.contains(ghostBallCenter, margin = cueBall.radius * 0.35f)) continue

                val cueVec = ghostBallCenter - cueBall.center
                val cueDist = cueVec.length()
                if (cueDist < avgBallRadius * 0.5f) continue
                val cueDir = cueVec.normalized()

                val dot = cueDir.dot(objDir).coerceIn(-1f, 1f)
                val cutAngleDeg = (acos(dot.toDouble()) * 180.0 / PI).toFloat()
                if (cutAngleDeg > 82f) continue

                val cueBlock = findBlockingBall(cueBall.center, ghostBallCenter, balls, setOf(cueBall.id, target.id), cueBall.radius * 1.88f)
                val objBlock = findBlockingBall(target.center, pocket.center, balls, setOf(cueBall.id, target.id), target.radius * 1.88f)
                val blockingBall = cueBlock ?: objBlock
                val isBlocked = blockingBall != null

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
                val totalScore = (if (isBlocked) 0.15f else 1.0f) *
                    (angleScore * 0.65f + distFactor * 0.20f + pocket.confidence * 0.15f)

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
     * Stopping distance formula on cloth friction: d = (V_max * P)^2 / (2 * mu * g) ~ K * W * P^1.85.
     */
    fun computeMaxTravelPx(tableWidth: Float, shotPower: Float): Float {
        val p = shotPower.coerceIn(ShotPowerDetector.MIN_POWER, 1.0f)
        return tableWidth.coerceAtLeast(120f) * 5.4f * p.toDouble().pow(1.85).toFloat()
    }

    private fun calculateLiveTrajectory(
        table: DetectedTable,
        pocketsResult: PocketDetectionResult,
        cueBall: Ball,
        localTargetBalls: List<Ball>,
        liveAim: DetectedAimLine,
        shotPower: Float,
        maxCueBounces: Int
    ): TrajectoryOutput {
        val cueEdgeInset = table.cushionInsetPx + cueBall.radius * 0.96f
        val cueBounds = table.bounds.inset(cueEdgeInset, cueEdgeInset)

        val cuePathPts = mutableListOf(cueBall.center)
        var curOrigin = cueBall.center
        var curDir = liveAim.direction.normalized()
        if (curDir.length() < 1e-4f) {
            return TrajectoryOutput(emptyList(), null, "Invalid aim direction")
        }

        // Total kinetic energy-equivalent distance available from current shot power
        var remainingBudgetPx = computeMaxTravelPx(table.bounds.width, shotPower)
        var impactedGuide: ShotGuide? = null
        var cueStopPt: Pt? = null
        var objStopPt: Pt? = null

        for (bounceIdx in 0..maxCueBounces) {
            val wallHit = intersectRayWithRectAndNormal(curOrigin, curDir, cueBounds)
            val wallDist = wallHit?.first?.distanceTo(curOrigin) ?: Float.MAX_VALUE

            var hitBall: Ball? = null
            var hitT = Float.MAX_VALUE
            for (obj in localTargetBalls) {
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
                if (hitT > remainingBudgetPx) {
                    // Shot power is too weak for cue ball to even reach the target ball
                    val stopPt = curOrigin + curDir * remainingBudgetPx
                    cuePathPts.add(stopPt)
                    cueStopPt = stopPt
                    break
                }

                val ghostCenter = curOrigin + curDir * hitT
                cuePathPts.add(ghostCenter)
                val postImpactEnergyDist = max(0f, remainingBudgetPx - hitT)

                val objDir = (hitBall.center - ghostCenter).normalized()
                val firstContact = ghostCenter + objDir * cueBall.radius
                val dot = curDir.dot(objDir).coerceIn(-1f, 1f)
                val cutAngleDeg = (acos(dot.toDouble()) * 180.0 / PI).toFloat()
                val cosCut = dot.coerceIn(0f, 1f)
                val sinSq = max(0f, 1f - cosCut * cosCut)

                // Elastic momentum & energy split: object ball takes cos^2(cut), cue takes sin^2(cut)
                val objBudgetPx = postImpactEnergyDist * (cosCut * cosCut) * 0.94f
                val cuePostBudgetPx = if (cutAngleDeg >= 2f) {
                    postImpactEnergyDist * max(0.035f, sinSq) * 0.92f
                } else {
                    0f
                }

                val objTrace = traceBallWithPhysics(
                    startCenter = hitBall.center,
                    initialDir = objDir,
                    ballRadius = hitBall.radius,
                    tableBounds = table.bounds,
                    cushionInsetPx = table.cushionInsetPx,
                    pockets = pocketsResult.pockets,
                    distanceBudgetPx = objBudgetPx,
                    maxBounces = 2
                )
                objStopPt = objTrace.points.lastOrNull()

                val cueDeflectDir = computePostImpactCueDirection(curDir, objDir, cutAngleDeg)
                val cueDeflectTrace = if (cuePostBudgetPx >= cueBall.radius * 0.6f) {
                    traceBallWithPhysics(
                        startCenter = ghostCenter,
                        initialDir = cueDeflectDir,
                        ballRadius = cueBall.radius,
                        tableBounds = table.bounds,
                        cushionInsetPx = table.cushionInsetPx,
                        pockets = pocketsResult.pockets,
                        distanceBudgetPx = cuePostBudgetPx,
                        maxBounces = 2
                    )
                } else {
                    ObjectBallTrace(listOf(ghostCenter), null)
                }
                val cuePostBounces = cueDeflectTrace.points
                cueStopPt = cuePostBounces.lastOrNull() ?: ghostCenter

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

            if (remainingBudgetPx <= wallDist) {
                val stopPt = curOrigin + curDir * remainingBudgetPx
                cuePathPts.add(stopPt)
                cueStopPt = stopPt
                break
            }

            if (wallHit == null || bounceIdx == maxCueBounces) {
                cueStopPt = cuePathPts.lastOrNull()
                break
            }
            val (hitPt, wallNormal) = wallHit
            cuePathPts.add(hitPt)
            cueStopPt = hitPt

            val scratchedPocket = pocketsResult.pockets.firstOrNull {
                it.center.distanceTo(hitPt) <= it.radius * 1.45f
            }
            if (scratchedPocket != null) break

            // Deduct travel + cushion restitution energy loss (78% energy retained)
            remainingBudgetPx = max(0f, (remainingBudgetPx - wallDist) * 0.78f)
            if (remainingBudgetPx <= cueBall.radius * 0.5f) break

            val dDotN = curDir.dot(wallNormal)
            curDir = (curDir - wallNormal * (2f * dDotN)).normalized()
            curOrigin = hitPt + wallNormal * 1.0f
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
            liveAimConfidence = liveAim.confidence,
            localContactDetected = impactedGuide != null,
            shotPower = shotPower,
            cueFinalStopPoint = cueStopPt,
            objectFinalStopPoint = objStopPt
        )
    }

    private data class ObjectBallTrace(
        val points: List<Pt>,
        val pocketHit: PocketCandidate?
    )

    private fun traceBallWithPhysics(
        startCenter: Pt,
        initialDir: Pt,
        ballRadius: Float,
        tableBounds: RectBounds,
        cushionInsetPx: Float = 0f,
        pockets: List<PocketCandidate>,
        distanceBudgetPx: Float,
        maxBounces: Int = 2
    ): ObjectBallTrace {
        if (initialDir.length() < 1e-4f || distanceBudgetPx <= 1f) {
            return ObjectBallTrace(listOf(startCenter), null)
        }
        val totalInset = cushionInsetPx + ballRadius * 0.96f
        val innerBounds = tableBounds.inset(totalInset, totalInset)
        val pts = mutableListOf(startCenter)
        var cur = Pt(
            startCenter.x.coerceIn(innerBounds.left + 0.5f, innerBounds.right - 0.5f),
            startCenter.y.coerceIn(innerBounds.top + 0.5f, innerBounds.bottom - 0.5f)
        )
        var dir = initialDir.normalized()
        var budget = distanceBudgetPx

        for (step in 0..maxBounces) {
            val wallHit = intersectRayWithRectAndNormal(cur, dir, innerBounds)
            val wallDist = wallHit?.first?.distanceTo(cur) ?: Float.MAX_VALUE

            // Check if ball enters pocket WITHIN available kinetic distance budget
            var pocketHit: PocketCandidate? = null
            var pocketHitT = Float.MAX_VALUE
            for (p in pockets) {
                val toPocket = p.center - cur
                val proj = toPocket.dot(dir)
                if (proj <= 0.5f || proj > wallDist + p.radius * 1.15f) continue
                if (proj > budget + p.radius * 0.5f) continue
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

            // Ball friction slows it to a complete stop BEFORE reaching cushion!
            if (budget <= wallDist) {
                pts.add(cur + dir * budget)
                return ObjectBallTrace(pts, null)
            }

            if (wallHit == null) break
            val (hitPt, wallNormal) = wallHit
            pts.add(hitPt)

            val rimPocket = pockets.firstOrNull { it.center.distanceTo(hitPt) <= it.radius * 1.45f }
            if (rimPocket != null) {
                pts[pts.lastIndex] = rimPocket.center
                return ObjectBallTrace(pts, rimPocket)
            }

            // Deduct travel + cushion restitution energy loss (0.78 per rail bounce)
            budget = max(0f, (budget - wallDist) * 0.78f)
            if (step == maxBounces || budget <= ballRadius * 0.4f) break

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

    fun computePostImpactCueDirection(cueDir: Pt, objDir: Pt, cutAngleDeg: Float): Pt {
        if (cutAngleDeg < 2f) return cueDir
        val perp1 = Pt(-objDir.y, objDir.x)
        val perp2 = Pt(objDir.y, -objDir.x)
        return if (perp1.dot(cueDir) >= perp2.dot(cueDir)) perp1 else perp2
    }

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
