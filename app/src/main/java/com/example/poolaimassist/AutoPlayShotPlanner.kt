package com.example.poolaimassist

import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.max
import kotlin.math.min

/**
 * Strategic Auto-Play Shot Planner:
 * - Strictly targets ONLY our assigned ball group (SOLIDS / STRIPES / OPEN_TABLE excl. 8-ball / EIGHT_ONLY last).
 * - Never targets opponent balls or premature 8-ball.
 * - Searches 100% obstacle-free Direct pocket paths first, and when blocked, automatically finds
 *   unblocked Cut, 1-Cushion Bank, and 1-Cushion Kick paths verified with forward pocket trace & scratch guards.
 */
class AutoPlayShotPlanner(
    private val trajectoryCalculator: TrajectoryCalculator = TrajectoryCalculator()
) {

    fun legalTargets(balls: List<Ball>, playerGroup: PlayerBallGroup): List<Ball> {
        return when (playerGroup) {
            PlayerBallGroup.SOLIDS -> balls.filter { it.type == BallType.SOLID }
            PlayerBallGroup.STRIPES -> balls.filter { it.type == BallType.STRIPE }
            PlayerBallGroup.EIGHT_ONLY -> balls.filter { it.type == BallType.EIGHT }
            PlayerBallGroup.OPEN_TABLE -> balls.filter { it.type == BallType.SOLID || it.type == BallType.STRIPE }
        }
    }

    fun findBestAutoShot(
        table: DetectedTable,
        pocketsResult: PocketDetectionResult,
        balls: List<Ball>,
        playerGroup: PlayerBallGroup
    ): AutoShotPlan? {
        if (!table.isValid || pocketsResult.pockets.size != 6) return null
        val cueBall = balls.firstOrNull { it.type == BallType.CUE } ?: return null
        val targets = legalTargets(balls, playerGroup)
        if (targets.isEmpty()) return null

        val innerCueBounds = table.bounds.inset(
            table.cushionInsetPx + cueBall.radius * 0.96f,
            table.cushionInsetPx + cueBall.radius * 0.96f
        )
        val tableDiag = max(120f, kotlin.math.hypot(table.bounds.width.toDouble(), table.bounds.height.toDouble()).toFloat())

        val directCandidates = mutableListOf<AutoShotPlan>()
        val fallbackCandidates = mutableListOf<AutoShotPlan>()
        val collectedDirectBlockers = mutableListOf<Ball>()

        for (target in targets) {
            val innerObjBounds = table.bounds.inset(
                table.cushionInsetPx + target.radius * 0.96f,
                table.cushionInsetPx + target.radius * 0.96f
            )
            val clearanceCue = (cueBall.radius + target.radius) * 1.05f
            val clearanceObj = (target.radius * 2f) * 1.05f
            val ignoreCueAndTarget = setOf(cueBall.id, target.id)

            for (pocket in pocketsResult.pockets) {
                // 1) Try Direct Shot: cue -> ghost -> target -> pocket
                val directVec = pocket.center - target.center
                val directObjDist = directVec.length()
                if (directObjDist >= max(6f, target.radius * 0.55f)) {
                    val objDir = directVec.normalized()
                    val ghost = target.center - objDir * (cueBall.radius + target.radius)
                    val firstContact = target.center - objDir * target.radius

                    if (innerCueBounds.contains(ghost, margin = -cueBall.radius * 0.14f)) {
                        val cueVec = ghost - cueBall.center
                        val cueDist = cueVec.length()
                        if (cueDist >= cueBall.radius * 0.45f) {
                            val cueDir = cueVec.normalized()
                            val cutDeg = angleBetweenDeg(cueDir, objDir)
                            val entryAlign = computePocketEntryAlignment(objDir, pocket)
                            if (cutDeg <= 60f && entryAlign >= 0.28f) {
                                val cueBlocker = findSweptBlockingBall(
                                    start = cueBall.center,
                                    end = ghost,
                                    balls = balls,
                                    ignoreIds = ignoreCueAndTarget,
                                    extraMarginPx = 2.0f,
                                    movingRadius = cueBall.radius
                                )
                                val objBlocker = findSweptBlockingBall(
                                    start = target.center,
                                    end = pocket.center,
                                    balls = balls,
                                    ignoreIds = ignoreCueAndTarget,
                                    extraMarginPx = 2.0f,
                                    movingRadius = target.radius,
                                    checkEndMouth = true
                                )
                                val directBlocker = cueBlocker ?: objBlocker
                                if (directBlocker != null) {
                                    if (collectedDirectBlockers.none { it.id == directBlocker.id }) {
                                        collectedDirectBlockers.add(directBlocker)
                                    }
                                } else if (verifyPocketEntryForward(
                                        startCenter = target.center,
                                        dir = objDir,
                                        radius = target.radius,
                                        table = table,
                                        expectedPocket = pocket,
                                        pockets = pocketsResult.pockets,
                                        maxBounces = 0,
                                        pocketAcceptanceScale = 0.74f
                                    )
                                ) {
                                    val scratchRisk = estimateCueScratchOrEightFoul(
                                        ghost = ghost,
                                        cueDir = cueDir,
                                        objDir = objDir,
                                        cutDeg = cutDeg,
                                        cueRadius = cueBall.radius,
                                        table = table,
                                        pockets = pocketsResult.pockets,
                                        balls = balls,
                                        targetId = target.id,
                                        playerGroup = playerGroup
                                    )
                                    if (!scratchRisk.hardFoul) {
                                        val cutScore = (1f - cutDeg / 62f).coerceIn(0f, 1f)
                                        val steepPenalty = if (cutDeg > 48f) (cutDeg - 48f) * 0.015f else 0f
                                        val distScore = (1f - (cueDist + directObjDist) / (tableDiag * 1.45f)).coerceIn(0.15f, 1f)
                                        val foulPenalty = if (scratchRisk.softWarning) 0.28f else 0f
                                        val score = 1.0f * (cutScore * 0.50f + distScore * 0.24f + entryAlign * 0.18f + pocket.confidence * 0.08f) - foulPenalty - steepPenalty
                                        val power = computeShotPower(cueDist + directObjDist, cutDeg, tableDiag, extraRailBounce = false)
                                        directCandidates.add(
                                            AutoShotPlan(
                                                targetBall = target,
                                                pocket = pocket,
                                                shotType = AutoShotType.DIRECT,
                                                playerGroup = playerGroup,
                                                cueBallCenter = cueBall.center,
                                                ghostBallCenter = ghost,
                                                firstContactPoint = firstContact,
                                                aimPoint = ghost,
                                                aimDirection = cueDir,
                                                aimAngleDeg = dirDeg(cueDir),
                                                cuePath = listOf(cueBall.center, ghost),
                                                objectPath = listOf(target.center, pocket.center),
                                                cutAngleDegrees = cutDeg,
                                                estimatedPower01 = power,
                                                score = score,
                                                confidence = min(table.confidence, pocket.confidence)
                                            )
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // 2) Try 1-Cushion Kick Shot (when cue -> ghost is blocked, bounce cue off a cushion to hit ghost!)
                    evaluateKickShots(
                        table = table,
                        pockets = pocketsResult.pockets,
                        cueBall = cueBall,
                        target = target,
                        pocket = pocket,
                        ghost = ghost,
                        firstContact = firstContact,
                        objDir = objDir,
                        innerCueBounds = innerCueBounds,
                        balls = balls,
                        ignoreIds = ignoreCueAndTarget,
                        tableDiag = tableDiag,
                        playerGroup = playerGroup,
                        outPlans = fallbackCandidates
                    )
                }

                // 3) Try 1-Cushion Bank Shot (when direct target -> pocket is blocked, bank target off a cushion!)
                evaluateBankShots(
                    table = table,
                    pockets = pocketsResult.pockets,
                    cueBall = cueBall,
                    target = target,
                    pocket = pocket,
                    innerCueBounds = innerCueBounds,
                    innerObjBounds = innerObjBounds,
                    balls = balls,
                    ignoreIds = ignoreCueAndTarget,
                    tableDiag = tableDiag,
                    playerGroup = playerGroup,
                    outPlans = fallbackCandidates
                )
            }
        }

        val bestDirect = directCandidates.maxByOrNull { it.score }
        if (bestDirect != null) {
            return bestDirect
        }

        val bestAlt = fallbackCandidates.maxByOrNull { it.score }
        return bestAlt?.copy(bypassedBlockers = collectedDirectBlockers.toList())
    }

    private fun evaluateKickShots(
        table: DetectedTable,
        pockets: List<PocketCandidate>,
        cueBall: Ball,
        target: Ball,
        pocket: PocketCandidate,
        ghost: Pt,
        firstContact: Pt,
        objDir: Pt,
        innerCueBounds: RectBounds,
        balls: List<Ball>,
        ignoreIds: Set<Int>,
        tableDiag: Float,
        playerGroup: PlayerBallGroup,
        outPlans: MutableList<AutoShotPlan>
    ) {
        if (!innerCueBounds.contains(ghost, margin = -cueBall.radius * 0.1f)) return

        // Object path target -> pocket must itself be 100% clear
        if (findSweptBlockingBall(target.center, pocket.center, balls, ignoreIds, 1.6f, target.radius, checkEndMouth = true) != null) return
        if (!verifyPocketEntryForward(target.center, objDir, target.radius, table, pocket, pockets, maxBounces = 0, pocketAcceptanceScale = 0.78f)) return

        val reflectedGhosts = listOf(
            Pt(ghost.x, 2f * innerCueBounds.top - ghost.y) to WallSide.TOP,
            Pt(ghost.x, 2f * innerCueBounds.bottom - ghost.y) to WallSide.BOTTOM,
            Pt(2f * innerCueBounds.left - ghost.x, ghost.y) to WallSide.LEFT,
            Pt(2f * innerCueBounds.right - ghost.x, ghost.y) to WallSide.RIGHT
        )

        for ((mirroredGhost, wall) in reflectedGhosts) {
            val kickBounce = intersectSegmentWithWall(cueBall.center, mirroredGhost, innerCueBounds, wall) ?: continue
            // Reject bounces right inside a pocket jaw
            if (isInsidePocketJaw(kickBounce, pockets)) continue

            val leg1Len = cueBall.center.distanceTo(kickBounce)
            val leg2Len = kickBounce.distanceTo(ghost)
            if (leg1Len < cueBall.radius * 1.2f || leg2Len < cueBall.radius * 1.2f) continue

            val cueBlock1 = findSweptBlockingBall(cueBall.center, kickBounce, balls, ignoreIds, 1.6f, cueBall.radius)
            if (cueBlock1 != null) continue
            val cueBlock2 = findSweptBlockingBall(kickBounce, ghost, balls, ignoreIds, 1.6f, cueBall.radius)
            if (cueBlock2 != null) continue

            val leg2Dir = (ghost - kickBounce).normalized()
            val cutDeg = angleBetweenDeg(leg2Dir, objDir)
            if (cutDeg > 48f) continue

            val scratchRisk = estimateCueScratchOrEightFoul(
                ghost = ghost,
                cueDir = leg2Dir,
                objDir = objDir,
                cutDeg = cutDeg,
                cueRadius = cueBall.radius,
                table = table,
                pockets = pockets,
                balls = balls,
                targetId = target.id,
                playerGroup = playerGroup
            )
            if (scratchRisk.hardFoul) continue

            val aimDir = (kickBounce - cueBall.center).normalized()
            val totalDist = leg1Len + leg2Len + target.center.distanceTo(pocket.center)
            val cutScore = (1f - cutDeg / 50f).coerceIn(0f, 1f)
            val distScore = (1f - totalDist / (tableDiag * 1.85f)).coerceIn(0.10f, 1f)
            val score = 0.72f * (cutScore * 0.65f + distScore * 0.35f) - (if (scratchRisk.softWarning) 0.18f else 0f)
            val power = computeShotPower(totalDist, cutDeg, tableDiag, extraRailBounce = true)

            outPlans.add(
                AutoShotPlan(
                    targetBall = target,
                    pocket = pocket,
                    shotType = AutoShotType.KICK_SHOT,
                    playerGroup = playerGroup,
                    cueBallCenter = cueBall.center,
                    ghostBallCenter = ghost,
                    firstContactPoint = firstContact,
                    aimPoint = kickBounce,
                    aimDirection = aimDir,
                    aimAngleDeg = dirDeg(aimDir),
                    cuePath = listOf(cueBall.center, kickBounce, ghost),
                    objectPath = listOf(target.center, pocket.center),
                    cutAngleDegrees = cutDeg,
                    estimatedPower01 = power,
                    score = score,
                    confidence = min(table.confidence, pocket.confidence) * 0.90f
                )
            )
        }
    }

    private fun evaluateBankShots(
        table: DetectedTable,
        pockets: List<PocketCandidate>,
        cueBall: Ball,
        target: Ball,
        pocket: PocketCandidate,
        innerCueBounds: RectBounds,
        innerObjBounds: RectBounds,
        balls: List<Ball>,
        ignoreIds: Set<Int>,
        tableDiag: Float,
        playerGroup: PlayerBallGroup,
        outPlans: MutableList<AutoShotPlan>
    ) {
        val reflectedPockets = listOf(
            Pt(pocket.center.x, 2f * innerObjBounds.top - pocket.center.y) to WallSide.TOP,
            Pt(pocket.center.x, 2f * innerObjBounds.bottom - pocket.center.y) to WallSide.BOTTOM,
            Pt(2f * innerObjBounds.left - pocket.center.x, pocket.center.y) to WallSide.LEFT,
            Pt(2f * innerObjBounds.right - pocket.center.x, pocket.center.y) to WallSide.RIGHT
        )

        for ((mirroredPocket, wall) in reflectedPockets) {
            val bankBounce = intersectSegmentWithWall(target.center, mirroredPocket, innerObjBounds, wall) ?: continue
            if (isInsidePocketJaw(bankBounce, pockets)) continue

            val leg1Len = target.center.distanceTo(bankBounce)
            val leg2Len = bankBounce.distanceTo(pocket.center)
            if (leg1Len < target.radius * 1.2f || leg2Len < target.radius * 1.2f) continue

            val objDir = (bankBounce - target.center).normalized()
            val ghost = target.center - objDir * (cueBall.radius + target.radius)
            val firstContact = target.center - objDir * target.radius
            if (!innerCueBounds.contains(ghost, margin = -cueBall.radius * 0.1f)) continue

            val cueVec = ghost - cueBall.center
            val cueDist = cueVec.length()
            if (cueDist < cueBall.radius * 0.45f) continue
            val cueDir = cueVec.normalized()
            val cutDeg = angleBetweenDeg(cueDir, objDir)
            if (cutDeg > 52f) continue

            // Check 100% clearance along all 3 legs: cue -> ghost, target -> bounce, bounce -> pocket
            if (findSweptBlockingBall(cueBall.center, ghost, balls, ignoreIds, 1.6f, cueBall.radius) != null) continue
            if (findSweptBlockingBall(target.center, bankBounce, balls, ignoreIds, 1.6f, target.radius) != null) continue
            if (findSweptBlockingBall(bankBounce, pocket.center, balls, ignoreIds, 1.6f, target.radius, checkEndMouth = true) != null) continue

            if (!verifyPocketEntryForward(target.center, objDir, target.radius, table, pocket, pockets, maxBounces = 1, pocketAcceptanceScale = 0.76f)) continue

            val scratchRisk = estimateCueScratchOrEightFoul(
                ghost = ghost,
                cueDir = cueDir,
                objDir = objDir,
                cutDeg = cutDeg,
                cueRadius = cueBall.radius,
                table = table,
                pockets = pockets,
                balls = balls,
                targetId = target.id,
                playerGroup = playerGroup
            )
            if (scratchRisk.hardFoul) continue

            val totalDist = cueDist + leg1Len + leg2Len
            val cutScore = (1f - cutDeg / 54f).coerceIn(0f, 1f)
            val distScore = (1f - totalDist / (tableDiag * 1.85f)).coerceIn(0.10f, 1f)
            val score = 0.78f * (cutScore * 0.65f + distScore * 0.35f) - (if (scratchRisk.softWarning) 0.18f else 0f)
            val power = computeShotPower(totalDist, cutDeg, tableDiag, extraRailBounce = true)

            outPlans.add(
                AutoShotPlan(
                    targetBall = target,
                    pocket = pocket,
                    shotType = AutoShotType.BANK_SHOT,
                    playerGroup = playerGroup,
                    cueBallCenter = cueBall.center,
                    ghostBallCenter = ghost,
                    firstContactPoint = firstContact,
                    aimPoint = ghost,
                    aimDirection = cueDir,
                    aimAngleDeg = dirDeg(cueDir),
                    cuePath = listOf(cueBall.center, ghost),
                    objectPath = listOf(target.center, bankBounce, pocket.center),
                    cutAngleDegrees = cutDeg,
                    estimatedPower01 = power,
                    score = score,
                    confidence = min(table.confidence, pocket.confidence) * 0.93f
                )
            )
        }
    }

    private fun isInsidePocketJaw(bounce: Pt, pockets: List<PocketCandidate>): Boolean {
        return pockets.any { p ->
            if (p.id == PocketId.TOP_MIDDLE || p.id == PocketId.BOTTOM_MIDDLE) {
                kotlin.math.abs(bounce.x - p.center.x) <= p.radius * 1.05f &&
                    kotlin.math.abs(bounce.y - p.center.y) <= p.radius * 1.45f
            } else {
                p.center.distanceTo(bounce) <= p.radius * 1.32f
            }
        }
    }

    private enum class WallSide { TOP, BOTTOM, LEFT, RIGHT }

    private fun intersectSegmentWithWall(a: Pt, b: Pt, rect: RectBounds, wall: WallSide): Pt? {
        return when (wall) {
            WallSide.TOP -> {
                val dy = b.y - a.y
                if (kotlin.math.abs(dy) < 1e-4f) return null
                val t = (rect.top - a.y) / dy
                if (t !in 0.02f..0.98f) return null
                val x = a.x + (b.x - a.x) * t
                if (x in (rect.left + 4f)..(rect.right - 4f)) Pt(x, rect.top) else null
            }
            WallSide.BOTTOM -> {
                val dy = b.y - a.y
                if (kotlin.math.abs(dy) < 1e-4f) return null
                val t = (rect.bottom - a.y) / dy
                if (t !in 0.02f..0.98f) return null
                val x = a.x + (b.x - a.x) * t
                if (x in (rect.left + 4f)..(rect.right - 4f)) Pt(x, rect.bottom) else null
            }
            WallSide.LEFT -> {
                val dx = b.x - a.x
                if (kotlin.math.abs(dx) < 1e-4f) return null
                val t = (rect.left - a.x) / dx
                if (t !in 0.02f..0.98f) return null
                val y = a.y + (b.y - a.y) * t
                if (y in (rect.top + 4f)..(rect.bottom - 4f)) Pt(rect.left, y) else null
            }
            WallSide.RIGHT -> {
                val dx = b.x - a.x
                if (kotlin.math.abs(dx) < 1e-4f) return null
                val t = (rect.right - a.x) / dx
                if (t !in 0.02f..0.98f) return null
                val y = a.y + (b.y - a.y) * t
                if (y in (rect.top + 4f)..(rect.bottom - 4f)) Pt(rect.right, y) else null
            }
        }
    }

    /**
     * Reuses TrajectoryCalculator's exact cushion/pocket trace geometry to confirm that starting
     * at [startCenter] moving along [dir], the object ball cleanly enters [expectedPocket].
     */
    private fun verifyPocketEntryForward(
        startCenter: Pt,
        dir: Pt,
        radius: Float,
        table: DetectedTable,
        expectedPocket: PocketCandidate,
        pockets: List<PocketCandidate>,
        maxBounces: Int,
        pocketAcceptanceScale: Float = 0.78f
    ): Boolean {
        val hitPocket = trajectoryCalculator.verifyObjectPocketPath(
            startCenter = startCenter,
            initialDir = dir,
            ballRadius = radius,
            table = table,
            pockets = pockets,
            maxBounces = maxBounces,
            pocketAcceptanceScale = pocketAcceptanceScale
        ) ?: return false
        return hitPocket.id == expectedPocket.id
    }

    private fun computePocketEntryAlignment(objDir: Pt, pocket: PocketCandidate): Float {
        val d = objDir.normalized()
        return if (pocket.id == PocketId.TOP_MIDDLE || pocket.id == PocketId.BOTTOM_MIDDLE) {
            kotlin.math.abs(d.y).coerceIn(0f, 1f)
        } else {
            val diagBalance = 1f - kotlin.math.abs(kotlin.math.abs(d.x) - kotlin.math.abs(d.y))
            (0.40f + 0.60f * diagBalance).coerceIn(0f, 1f)
        }
    }

    private data class ScratchSafety(val hardFoul: Boolean, val softWarning: Boolean)

    private fun estimateCueScratchOrEightFoul(
        ghost: Pt,
        cueDir: Pt,
        objDir: Pt,
        cutDeg: Float,
        cueRadius: Float,
        table: DetectedTable,
        pockets: List<PocketCandidate>,
        balls: List<Ball>,
        targetId: Int,
        playerGroup: PlayerBallGroup
    ): ScratchSafety {
        if (cutDeg < 3f) return ScratchSafety(hardFoul = false, softWarning = false)
        val deflectDir = trajectoryCalculator.computePostImpactCueDirection(cueDir, objDir, cutDeg)
        val innerCue = table.bounds.inset(
            table.cushionInsetPx + cueRadius * 0.96f,
            table.cushionInsetPx + cueRadius * 0.96f
        )
        val wallHit = trajectoryCalculator.intersectRayWithRect(ghost, deflectDir, innerCue)
        val legEnd = wallHit ?: (ghost + deflectDir * table.bounds.height)

        // Check direct cue scratch into a pocket on the post-impact tangent leg
        val cuePocketHit = pockets.any { p ->
            val seg = legEnd - ghost
            val segLenSq = seg.dot(seg)
            if (segLenSq < 1f) false
            else {
                val t = ((p.center - ghost).dot(seg) / segLenSq).coerceIn(0f, 1f)
                val proj = ghost + seg * t
                proj.distanceTo(p.center) <= p.radius * 0.95f
            }
        }
        if (cuePocketHit) {
            return ScratchSafety(hardFoul = true, softWarning = true)
        }

        // Check if cue ball immediately slams into the 8-ball when we are NOT on the 8-ball yet
        if (playerGroup != PlayerBallGroup.EIGHT_ONLY) {
            val eightBall = balls.firstOrNull { it.type == BallType.EIGHT && it.id != targetId }
            if (eightBall != null) {
                val hitT = trajectoryCalculator.intersectRayWithSweptCircle(
                    origin = ghost,
                    dir = deflectDir,
                    targetCenter = eightBall.center,
                    collisionRadius = cueRadius + eightBall.radius
                )
                if (hitT != null && hitT < cueRadius * 7.5f) {
                    return ScratchSafety(hardFoul = false, softWarning = true)
                }
            }
        }
        return ScratchSafety(hardFoul = false, softWarning = false)
    }

    private fun findSweptBlockingBall(
        start: Pt,
        end: Pt,
        balls: List<Ball>,
        ignoreIds: Set<Int>,
        extraMarginPx: Float,
        movingRadius: Float,
        checkEndMouth: Boolean = false
    ): Ball? {
        val seg = end - start
        val segLen = seg.length()
        if (segLen < 1f) return null
        val segLenSq = segLen * segLen
        val maxT = if (checkEndMouth) 0.996f else 0.985f

        var closest: Ball? = null
        var minT = Float.MAX_VALUE
        for (b in balls) {
            if (b.id in ignoreIds) continue
            val t = ((b.center - start).dot(seg) / segLenSq).coerceIn(0f, 1f)
            if (t <= 0.015f || t >= maxT) continue
            val closestPt = start + seg * t
            val minClearance = movingRadius + b.radius + extraMarginPx
            if (b.center.distanceTo(closestPt) < minClearance && t < minT) {
                minT = t
                closest = b
            }
        }
        return closest
    }

    private fun computeShotPower(
        totalDistPx: Float,
        cutAngleDeg: Float,
        tableDiagPx: Float,
        extraRailBounce: Boolean
    ): Float {
        val normDist = (totalDistPx / max(200f, tableDiagPx)).coerceIn(0.1f, 1.4f)
        val cutFactor = (cutAngleDeg / 65f).coerceIn(0f, 1f) * 0.13f
        val bankBoost = if (extraRailBounce) 0.16f else 0f
        return (0.38f + normDist * 0.32f + cutFactor + bankBoost).coerceIn(0.38f, 0.90f)
    }

    private fun angleBetweenDeg(a: Pt, b: Pt): Float {
        val dot = a.normalized().dot(b.normalized()).coerceIn(-1f, 1f)
        return (acos(dot.toDouble()) * 180.0 / PI).toFloat()
    }

    private fun dirDeg(dir: Pt): Float =
        ((atan2(dir.y.toDouble(), dir.x.toDouble()) * 180.0 / PI).toFloat() + 360f) % 360f
}
