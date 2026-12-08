package com.example.poolaimassist

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Stage 2: Local Contact Detection.
 *
 * Inspects ONLY the narrow corridor along the live white aiming ray (and its cushion bank
 * legs up to 2 bounces) to detect the contacted object ball center & radius in the immediate
 * impact zone, plus verifies the game's thin forward white post-contact line when present so
 * post-impact trajectories match the real shot angle accurately anywhere on the table.
 */
class LocalContactDetector {

    fun findContactAlongRay(
        buffer: PixelBuffer,
        table: DetectedTable,
        rayOrigin: Pt,
        rayDir: Pt,
        cueRadius: Float,
        suggestedEndPoint: Pt? = null,
        previousOverlayResult: FrameAnalysisResult? = null,
        maxSearchBounces: Int = MAX_SEARCH_BOUNCES,
        lineEndpointOnly: Boolean = false,
        lineEndIsReliable: Boolean = true
    ): Ball? {
        val initialDir = rayDir.normalized()
        if (initialDir.length() < 1e-4f || !table.isValid) return null

        val bounds = table.bounds
        val minDim = min(bounds.width, bounds.height)
        val tableBallR = (minDim * 0.0328f).coerceIn(6f, minDim * 0.06f)
        val expectedR = max(cueRadius, tableBallR * 0.95f).coerceIn(6f, minDim * 0.06f)
        val cueBounds = bounds.inset(
            table.cushionInsetPx + expectedR * 0.96f,
            table.cushionInsetPx + expectedR * 0.96f
        )

        val feltHsv = floatArrayOf(table.feltHue, table.feltSaturation, table.feltValue)
        val feltLum = ColorMath.luminance(table.feltColorArgb)
        val hsvScratch = FloatArray(3)
        val stepT = max(2f, expectedR * 0.16f)
        val corridorHalfW = expectedR * 2.02f
        val latStep = max(2f, expectedR * 0.25f)

        val pocketAnchors = TablePocketMapper.pocketsFromTable(table).pockets.map { it.center }.ifEmpty {
            listOf(
                Pt(bounds.left, bounds.top),
                Pt(bounds.centerX, bounds.top),
                Pt(bounds.right, bounds.top),
                Pt(bounds.right, bounds.bottom),
                Pt(bounds.centerX, bounds.bottom),
                Pt(bounds.left, bounds.bottom)
            )
        }
        val pocketExclR = max(8f, minDim * 0.068f)
        val pocketExclRSq = pocketExclR * pocketExclR
        val pocketScratchRSq = (pocketExclR * 1.15f) * (pocketExclR * 1.15f)
        val ignoredOverlaySegments = buildIgnoredOverlaySegments(previousOverlayResult, expectedR)
        val ignoredOverlayDots = buildIgnoredOverlayDots(previousOverlayResult)
        val ignoreOverlayDistSq = max(3.5f, expectedR * 0.24f).let { it * it }
        val ignoreOverlayDotDistSq = max(5.5f, expectedR * 0.36f).let { it * it }

        var curOrigin = rayOrigin
        var curDir = initialDir
        val rejectedCenters = mutableListOf<Pt>()
        val bounceLimit = maxSearchBounces.coerceAtLeast(0)

        // The game's own ghost-ball ring marks the exact cue-ball centre at first contact. Fit it from pixels
        // (works whether lineEndPoint is the ring's near edge or its centre), then look for the real object ball
        // exactly one ball-diameter away from it.
        val refinedRingCenter: Pt? = if (lineEndIsReliable && suggestedEndPoint != null) {
            refineGhostRingCenter(buffer, suggestedEndPoint, initialDir, expectedR, hsvScratch)
        } else {
            null
        }
        // The line end can overshoot onto the object-ball stub, so also search the whole ray for the
        // FIRST hollow ring. The game's line stops there: nothing earlier can be the contact.
        val rayRingCenter: Pt? = if (lineEndIsReliable && suggestedEndPoint != null) {
            findGhostRingAlongRay(
                buffer, rayOrigin, initialDir, expectedR,
                (suggestedEndPoint - rayOrigin).dot(initialDir) + expectedR * 2.2f, hsvScratch
            )
        } else {
            null
        }
        val rayRingT = rayRingCenter?.let { (it - rayOrigin).dot(initialDir) }

        fun isGhostRingAt(c: Pt): Boolean {
            if (rayRingCenter != null && c.distanceTo(rayRingCenter) <= expectedR * 1.25f) return true
            if (!lineEndIsReliable || suggestedEndPoint == null) return false
            return if (refinedRingCenter != null) {
                c.distanceTo(refinedRingCenter) <= expectedR * 1.25f
            } else {
                isGameGhostRing(c, suggestedEndPoint, initialDir, expectedR)
            }
        }
        val anchorRing = rayRingCenter ?: refinedRingCenter
        if (anchorRing != null) {
            val anchored = findBallAnchoredToGhostRing(
                buffer = buffer,
                table = table,
                ringCenter = anchorRing,
                cueRadius = expectedR,
                feltHsv = feltHsv,
                hsvScratch = hsvScratch,
                aimDir = initialDir,
                rayOrigin = rayOrigin,
                liveCueRadius = cueRadius,
                // Reuse heldDir only when truly stationary so slight aim drags update object direction immediately.
                heldDir = previousOverlayResult?.shotGuides?.firstOrNull()
                    ?.takeIf {
                        it.ghostBallCenter.distanceTo(anchorRing) <= 0.6f &&
                            it.aimDirection.dot(initialDir) >= 0.99999f
                    }
                    ?.objectBallDirection
            )
            if (anchored != null) return anchored
        }

        for (bounceIdx in 0..bounceLimit) {
            val wallHit = intersectRayWithRectAndNormal(curOrigin, curDir, cueBounds)
            val wallDist = wallHit?.first?.distanceTo(curOrigin) ?: Float.MAX_VALUE
            val startT = if (bounceIdx == 0) expectedR * 1.18f else expectedR * 0.45f
            val endT = wallDist + expectedR * 0.10f
            val segEndT = if (bounceIdx == 0 && suggestedEndPoint != null) {
                (suggestedEndPoint - curOrigin).dot(curDir)
            } else {
                null
            }

            fun shouldSkipCandidate(ball: Ball): Boolean {
                if (rejectedCenters.any { it.distanceTo(ball.center) <= expectedR * 1.1f }) {
                    return true
                }
                // The game draws its own hollow ghost-ball ring (with a dark outline) at the end of the
                // white aim line. It is NOT an object ball: reject it so the app does not fabricate a
                // contact (wrong ghost ball / wrong post-contact paths instead of a clean cushion bounce).
                if (bounceIdx == 0 && isGhostRingAt(ball.center)) {
                    rejectedCenters.add(ball.center)
                    return true
                }
                if (bounceIdx > 0) return false
                val hitT = intersectSweptCircle(curOrigin, curDir, ball.center, expectedR + ball.radius)
                    ?: (ball.center - curOrigin).dot(curDir)
                // With a visible game ring, only a ball touched AT the ring is valid (rejects near-miss neighbours).
                if (rayRingT != null && abs(hitT - rayRingT) > expectedR) {
                    rejectedCenters.add(ball.center)
                    return true
                }
                val ghostPos = curOrigin + curDir * hitT
                val objDir = (ball.center - ghostPos).normalized()
                val cutCos = objDir.dot(curDir).coerceIn(-1f, 1f)
                val cutDeg = (kotlin.math.acos(cutCos.toDouble()) * 180.0 / PI).toFloat()

                // Reject phantom razor-edge grazes (> 76.5 deg) unless confirmed by stub or mid-table end-of-line (never at cushion wall)
                if (cutDeg > 76.5f && ball.observedObjectDirection == null) {
                    val suggestedBeforeWall = segEndT != null && segEndT <= wallDist - expectedR * 0.65f
                    val nearSuggestedEnd = suggestedBeforeWall && abs(hitT - segEndT) <= expectedR * 1.25f
                    if (!nearSuggestedEnd) {
                        rejectedCenters.add(ball.center)
                        return true
                    }
                }

                // If game's thin white aiming line continues cleanly past ghostPos along curDir,
                // this ball/glove/artifact was NOT a real impact!
                val cutMissContinuation = ball.observedObjectDirection == null &&
                    (cutDeg > 42f || (cutDeg > 28f && segEndT != null && segEndT > hitT + expectedR * 1.45f)) &&
                    hasWhiteAimContinuationBeyond(
                        buffer = buffer,
                        table = table,
                        origin = curOrigin,
                        dir = curDir,
                        afterT = hitT,
                        wallDist = wallDist,
                        cueRadius = expectedR,
                        feltHsv = feltHsv,
                        feltLum = feltLum,
                        hsvScratch = hsvScratch,
                        ignoredOverlaySegments = ignoredOverlaySegments
                    )
                val openShotLongContinuation = ball.observedObjectDirection == null &&
                    segEndT != null &&
                    segEndT > hitT + expectedR * 5.6f &&
                    hitT + expectedR * 8.0f <= wallDist &&
                    hasWhiteAimContinuationBeyond(
                        buffer = buffer,
                        table = table,
                        origin = curOrigin,
                        dir = curDir,
                        afterT = hitT + expectedR * 3.0f,
                        wallDist = wallDist,
                        cueRadius = expectedR,
                        feltHsv = feltHsv,
                        feltLum = feltLum,
                        hsvScratch = hsvScratch,
                        ignoredOverlaySegments = ignoredOverlaySegments,
                        maxReachMul = 10.5f,
                        minRatio = 0.44f
                    )
                if (cutMissContinuation || openShotLongContinuation) {
                    rejectedCenters.add(ball.center)
                    return true
                }
                return false
            }

            // Line-only fast path: inspect ONLY the tip of the detected white aiming line without scanning
            // the whole ray corridor or across table bounces.
            if (lineEndpointOnly && bounceIdx == 0 && suggestedEndPoint != null && segEndT != null) {
                if (segEndT > expectedR * 0.35f && segEndT < wallDist - expectedR * 0.55f) {
                    val probe = suggestedEndPoint + curDir * (expectedR * 1.25f)
                    val ball = extractLocalBallAt(
                        buffer = buffer,
                        table = table,
                        approxCenter = probe,
                        rayOrigin = curOrigin,
                        rayDir = curDir,
                        cueRadius = expectedR,
                        feltHsv = feltHsv,
                        feltLum = feltLum,
                        hsvScratch = hsvScratch,
                        enforceMinRayOriginDist = true,
                        ignoredOverlaySegments = ignoredOverlaySegments,
                        ignoredOverlayDots = ignoredOverlayDots,
                        suggestedGhostT = segEndT,
                        excludedCenters = rejectedCenters
                    )
                    return if (ball != null && !shouldSkipCandidate(ball)) ball else null
                }
                if (segEndT >= wallDist - expectedR * 0.55f) {
                    // White line reached the cushion wall: treat as clean wall shot unless an unmistakable
                    // game post-contact exit stub proves a rail-hugging ball was struck right at the wall.
                    val clampedWallPt = curOrigin + curDir * min(segEndT, wallDist)
                    val wallProbe = clampedWallPt + curDir * (expectedR * 0.85f)
                    val railBall = extractLocalBallAt(
                        buffer = buffer,
                        table = table,
                        approxCenter = wallProbe,
                        rayOrigin = curOrigin,
                        rayDir = curDir,
                        cueRadius = expectedR,
                        feltHsv = feltHsv,
                        feltLum = feltLum,
                        hsvScratch = hsvScratch,
                        enforceMinRayOriginDist = true,
                        ignoredOverlaySegments = ignoredOverlaySegments,
                        ignoredOverlayDots = ignoredOverlayDots,
                        suggestedGhostT = segEndT,
                        excludedCenters = rejectedCenters
                    )
                    return if (railBall != null && railBall.observedObjectDirection != null && !shouldSkipCandidate(railBall)) {
                        railBall
                    } else {
                        null
                    }
                }
                return null
            }

            if (endT > startT) {
                val perp = Pt(-curDir.y, curDir.x)
                var firstBlobPt: Pt? = null
                var consecutiveBlobSteps = 0

                var t = startT
                while (t <= endT) {
                    val basePt = curOrigin + curDir * t
                    var nonFeltHits = 0
                    var coloredHits = 0
                    var sumLatX = 0f
                    var sumLatY = 0f

                    var lat = -corridorHalfW
                    while (lat <= corridorHalfW + 0.01f) {
                        val sx = (basePt.x + perp.x * lat).roundToInt()
                        val sy = (basePt.y + perp.y * lat).roundToInt()
                        if (sx in 0 until buffer.width && sy in 0 until buffer.height &&
                            bounds.contains(Pt(sx.toFloat(), sy.toFloat()), margin = 2f)
                        ) {
                            val nearPocket = pocketAnchors.any { a ->
                                val dx = sx - a.x
                                val dy = sy - a.y
                                dx * dx + dy * dy <= pocketExclRSq
                            }
                            if (!nearPocket) {
                                val px = buffer.getPixel(sx, y = sy)
                                if (!isFeltPixel(px, table.feltColorArgb, feltHsv, hsvScratch) &&
                                    !isWhitenedFeltTint(px, feltHsv, hsvScratch)
                                ) {
                                    ColorMath.rgbToHsv(px, hsvScratch)
                                    val isLowSatBright = hsvScratch[1] <= 0.28f && hsvScratch[2] >= 0.68f
                                    val isThinUiStroke = if (isLowSatBright) {
                                        val halfW = max(2, (expectedR * 0.14f).roundToInt())
                                        val feltL = isFeltPixel(buffer.getPixel((sx - halfW).coerceAtLeast(0), sy), table.feltColorArgb, feltHsv, hsvScratch)
                                        val feltR = isFeltPixel(buffer.getPixel((sx + halfW).coerceAtMost(buffer.width - 1), sy), table.feltColorArgb, feltHsv, hsvScratch)
                                        val feltU = isFeltPixel(buffer.getPixel(sx, (sy - halfW).coerceAtLeast(0)), table.feltColorArgb, feltHsv, hsvScratch)
                                        val feltD = isFeltPixel(buffer.getPixel(sx, (sy + halfW).coerceAtMost(buffer.height - 1)), table.feltColorArgb, feltHsv, hsvScratch)
                                        (feltL && feltR) || (feltU && feltD)
                                    } else {
                                        false
                                    }

                                    if (!isThinUiStroke &&
                                        !(ignoredOverlaySegments.isNotEmpty() && isNearAnySegmentSq(sx.toFloat(), sy.toFloat(), ignoredOverlaySegments, ignoreOverlayDistSq)) &&
                                        !(ignoredOverlayDots.isNotEmpty() && isNearAnyPointSq(sx.toFloat(), sy.toFloat(), ignoredOverlayDots, ignoreOverlayDotDistSq))
                                    ) {
                                        ColorMath.rgbToHsv(px, hsvScratch)
                                        val isSameHueWatermarkOrShadow = ColorMath.hueDistance(hsvScratch[0], feltHsv[0]) <= 7.0f &&
                                            abs(hsvScratch[1] - feltHsv[1]) <= 0.12f &&
                                            hsvScratch[2] in 0.18f..(feltHsv[2] * 0.84f)
                                        if (!isSameHueWatermarkOrShadow) {
                                            val sameHueFelt = ColorMath.hueDistance(hsvScratch[0], feltHsv[0]) <= 10f &&
                                                hsvScratch[1] < feltHsv[1] - 0.16f &&
                                                hsvScratch[2] >= feltHsv[2] * 0.82f
                                            val isColoredOrDark = !sameHueFelt && (hsvScratch[1] >= 0.24f || hsvScratch[2] <= 0.34f)
                                            nonFeltHits++
                                            if (isColoredOrDark) {
                                                coloredHits++
                                            }
                                            sumLatX += sx
                                            sumLatY += sy
                                        }
                                    }
                                }
                            }
                        }
                        lat += latStep
                    }

                    if (coloredHits >= 2 || (nonFeltHits >= 4 && coloredHits >= 1)) {
                        consecutiveBlobSteps++
                        if (firstBlobPt == null) {
                            firstBlobPt = Pt(sumLatX / max(1, nonFeltHits), sumLatY / max(1, nonFeltHits))
                        }
                        if (consecutiveBlobSteps >= 2) {
                            val localCenter = firstBlobPt + curDir * (expectedR * 0.95f)
                            val ball = extractLocalBallAt(
                                buffer = buffer,
                                table = table,
                                approxCenter = localCenter,
                                rayOrigin = curOrigin,
                                rayDir = curDir,
                                cueRadius = expectedR,
                                feltHsv = feltHsv,
                                feltLum = feltLum,
                                hsvScratch = hsvScratch,
                                enforceMinRayOriginDist = (bounceIdx == 0),
                                ignoredOverlaySegments = ignoredOverlaySegments,
                                ignoredOverlayDots = ignoredOverlayDots,
                                suggestedGhostT = segEndT,
                                excludedCenters = rejectedCenters
                            )
                            val hitsCueOrigin = ball != null && bounceIdx > 0 &&
                                ball.center.distanceTo(rayOrigin) <= expectedR * 1.85f
                            if (ball != null && !hitsCueOrigin && !shouldSkipCandidate(ball)) {
                                return ball
                            }
                            if (ball != null && bounceIdx == 0 && isGhostRingAt(ball.center)) {
                                // Resume just past the ring centre so a real ball behind the ring can still be
                                // found, and the ring outline is not re-detected as a blob.
                                val ringPt = refinedRingCenter
                                    ?: ((suggestedEndPoint ?: curOrigin) + curDir * expectedR)
                                val ringCenterT = (ringPt - curOrigin).dot(curDir)
                                t = max(t, ringCenterT + expectedR * 0.9f)
                                consecutiveBlobSteps = 0
                                firstBlobPt = null
                            } else if (consecutiveBlobSteps >= 4) {
                                consecutiveBlobSteps = 0
                                firstBlobPt = null
                            }
                        }
                    } else {
                        consecutiveBlobSteps = 0
                        firstBlobPt = null
                    }
                    t += stepT
                }
            }

            // Endpoint-area fallback intentionally removed: ray-corridor scanning along the actual shot line
            // already covers every position up to the cushion without probing around lineEndPoint.

            if (wallHit == null || bounceIdx >= bounceLimit) break
            val (hitPt, wallNormal) = wallHit
            val scratched = pocketAnchors.any { a ->
                val dx = hitPt.x - a.x
                val dy = hitPt.y - a.y
                dx * dx + dy * dy <= pocketScratchRSq
            }
            if (scratched) break

            val dDotN = curDir.dot(wallNormal)
            curDir = (curDir - wallNormal * (2f * dDotN)).normalized()
            curOrigin = hitPt + wallNormal * 1.0f
        }

        return null
    }

    private fun isWhiteStroke(px: Int, scratch: FloatArray): Boolean {
        ColorMath.rgbToHsv(px, scratch)
        return scratch[1] <= 0.30f && scratch[2] >= 0.74f
    }

    /**
     * Fits the game's white ghost-ball ring (radius ~[cueRadius]) by sliding a circle along the aim ray from
     * [lineEnd]. Returns the ring centre (typically within ~2 px), or null when no ring-like circle is found.
     */
    fun refineGhostRingCenter(
        buffer: PixelBuffer,
        lineEnd: Pt,
        dir: Pt,
        cueRadius: Float,
        hsvScratch: FloatArray
    ): Pt? {
        val d = dir.normalized()
        if (d.length() < 1e-4f || cueRadius < 4f) return null
        val perp = Pt(-d.y, d.x)
        val lats = floatArrayOf(-3f, -1.5f, 0f, 1.5f, 3f)
        val radii = floatArrayOf(cueRadius - 1.5f, cueRadius, cueRadius + 1.5f)
        val samples = 36

        var bestScore = 0f
        val cands = mutableListOf<Pair<Float, Pt>>()
        var t = -cueRadius * 0.4f
        while (t <= cueRadius * 2.2f) {
            for (lat in lats) {
                val c = lineEnd + d * t + perp * lat
                var hits = 0
                for (i in 0 until samples) {
                    val a = 2.0 * PI * i / samples
                    val ca = cos(a).toFloat()
                    val sa = sin(a).toFloat()
                    var hit = false
                    for (rr in radii) {
                        val x = (c.x + ca * rr).roundToInt()
                        val y = (c.y + sa * rr).roundToInt()
                        if (x in 0 until buffer.width && y in 0 until buffer.height &&
                            isWhiteStroke(buffer.getPixel(x, y), hsvScratch)
                        ) {
                            hit = true
                            break
                        }
                    }
                    if (hit) hits++
                }
                val score = hits.toFloat() / samples
                cands.add(score to c)
                if (score > bestScore) bestScore = score
            }
            t += 0.5f
        }
        if (bestScore < 0.80f) return null
        val top = cands.filter { it.first >= bestScore - 1e-4f }
        return Pt(top.map { it.second.x }.average().toFloat(), top.map { it.second.y }.average().toFloat())
    }

    /**
     * Object-ball direction read from the game's white guide stubs around the ghost ring.
     * Uses the object stub (long on full hits); on thin cuts falls back to the cue-ball stub,
     * which is perpendicular to the object direction. Null when neither is clear.
     */
    fun measureNormalFromStubs(
        buffer: PixelBuffer,
        ring: Pt,
        aimDir: Pt,
        r: Float,
        hsvScratch: FloatArray,
        innerFeltBounds: RectBounds? = null
    ): Pt? {
        val aim = aimDir.normalized()
        val aimRad = atan2(aim.y.toDouble(), aim.x.toDouble())

        fun white(x: Float, y: Float): Boolean {
            val ix = x.roundToInt()
            val iy = y.roundToInt()
            return ix in 0 until buffer.width && iy in 0 until buffer.height &&
                isWhiteStroke(buffer.getPixel(ix, iy), hsvScratch)
        }

        // Returns (coverage, angle) of the best thin white ray between from*r and to*r within felt bounds.
        fun sweep(from: Float, to: Float, limitDeg: Int, minSamples: Int): Pair<Float, Double> {
            val scored = ArrayList<Pair<Float, Double>>()
            for (k in -limitDeg * 2..limitDeg * 2) {
                val a = aimRad + k * 0.5 * PI / 180.0
                val dx = cos(a).toFloat()
                val dy = sin(a).toFloat()
                var n = 0
                var hit = 0
                var d = from * r
                while (d <= to * r) {
                    val x = ring.x + dx * d
                    val y = ring.y + dy * d
                    if (innerFeltBounds != null && !innerFeltBounds.contains(Pt(x, y))) {
                        break
                    }
                    n++
                    val core = white(x, y) || white(x - dy, y + dx) || white(x + dy, y - dx)
                    if (core && !white(x - dy * 5f, y + dx * 5f) && !white(x + dy * 5f, y - dx * 5f)) hit++
                    d += 1f
                }
                val cov = if (n >= minSamples) hit.toFloat() / n else 0f
                scored.add(cov to a)
            }
            val best = scored.maxOf { it.first }
            val top = scored.filter { it.first >= best - 0.03f }
            return best to top.map { it.second }.average()
        }

        val obj = sweep(3.1f, 5.0f, 86, 6)
        if (obj.first >= 0.55f) return Pt(cos(obj.second).toFloat(), sin(obj.second).toFloat())

        val objShort = sweep(2.95f, 4.1f, 86, 5)
        if (objShort.first >= 0.58f) return Pt(cos(objShort.second).toFloat(), sin(objShort.second).toFloat())

        val cue = sweep(1.25f, 2.4f, 89, 5)
        if (cue.first < 0.72f) return null
        val c = Pt(cos(cue.second).toFloat(), sin(cue.second).toFloat())
        val p = Pt(-c.y, c.x)
        return if (p.dot(aim) >= 0f) p else Pt(c.y, -c.x)
    }

    /** First hollow white circle of ball radius centred on the aim ray, or null. */
    fun findGhostRingAlongRay(
        buffer: PixelBuffer,
        origin: Pt,
        dir: Pt,
        cueRadius: Float,
        maxT: Float,
        hsvScratch: FloatArray
    ): Pt? {
        val d = dir.normalized()
        if (d.length() < 1e-4f || cueRadius < 4f) return null
        val perp = Pt(-d.y, d.x)

        fun white(c: Pt, ang: Double, rr: Float): Boolean {
            val x = (c.x + cos(ang).toFloat() * rr).roundToInt()
            val y = (c.y + sin(ang).toFloat() * rr).roundToInt()
            return x in 0 until buffer.width && y in 0 until buffer.height &&
                isWhiteStroke(buffer.getPixel(x, y), hsvScratch)
        }

        fun score(c: Pt): Float {
            var ring = 0
            var inside = 0
            for (i in 0 until 36) {
                val a = 2.0 * PI * i / 36
                if (white(c, a, cueRadius - 1.5f) || white(c, a, cueRadius) || white(c, a, cueRadius + 1.5f)) ring++
                if (white(c, a, cueRadius * 0.55f)) inside++
            }
            // A solid white disc (cue ball, stripe) is not a hollow ring.
            return if (inside > 14) 0f else ring / 36f
        }

        var t = cueRadius * 2f
        val hits = mutableListOf<Pair<Float, Pt>>()
        var bestScore = 0f
        var firstT = 0f
        while (t <= maxT) {
            for (lat in floatArrayOf(-3f, -1.5f, 0f, 1.5f, 3f)) {
                val c = origin + d * t + perp * lat
                val s = score(c)
                if (s >= 0.72f) {
                    if (hits.isEmpty()) firstT = t
                    hits.add(s to c)
                    if (s > bestScore) bestScore = s
                }
            }
            if (hits.isNotEmpty() && t > firstT + cueRadius * 0.6f) break
            t += 1f
        }
        if (hits.isEmpty()) return null
        val top = hits.filter { it.first >= bestScore - 0.03f }
        return Pt(top.map { it.second.x }.average().toFloat(), top.map { it.second.y }.average().toFloat())
    }

    /**
     * Finds the object ball touching the ghost ball: its centre lies exactly one ball diameter from
     * [ringCenter]. Returns a ball whose centre is snapped to that distance, so the app's ghost ball equals
     * the game's ring. Returns null when nothing ball-like is there (e.g. ring at a cushion, clean bank shot).
     */
    fun findBallAnchoredToGhostRing(
        buffer: PixelBuffer,
        table: DetectedTable,
        ringCenter: Pt,
        cueRadius: Float,
        feltHsv: FloatArray,
        hsvScratch: FloatArray,
        aimDir: Pt? = null,
        rayOrigin: Pt? = null,
        liveCueRadius: Float = cueRadius,
        heldDir: Pt? = null
    ): Ball? {
        val r = cueRadius
        val probeR = r * 0.45f
        val inner = table.bounds.inset(table.cushionInsetPx + probeR * 0.70f, table.cushionInsetPx + probeR * 0.70f)
        val innerFeltBounds = table.bounds.inset(table.cushionInsetPx + 1.0f, table.cushionInsetPx + 1.0f)

        fun ballLike(px: Int): Boolean =
            !isFeltPixel(px, table.feltColorArgb, feltHsv, hsvScratch) &&
                !isWhitenedFeltTint(px, feltHsv, hsvScratch) &&
                !isWhiteStroke(px, hsvScratch)

        var bestScore = 0f
        var bestC: Pt? = null
        for (angDeg in 0 until 360 step 4) {
            val a = angDeg * PI / 180.0
            val ca = cos(a).toFloat()
            val sa = sin(a).toFloat()
            for (mul in floatArrayOf(1.8f, 2.0f, 2.2f)) {
                val c = Pt(ringCenter.x + ca * r * mul, ringCenter.y + sa * r * mul)
                if (!inner.contains(c, margin = 0f)) continue
                var n = 0
                var k = 0
                val ri = probeR.roundToInt().coerceAtLeast(2)
                for (dy in -ri..ri) {
                    for (dx in -ri..ri) {
                        if (dx * dx + dy * dy > probeR * probeR) continue
                        n++
                        if (ballLike(buffer.getPixel((c.x + dx).roundToInt(), (c.y + dy).roundToInt()))) k++
                    }
                }
                val score = if (n > 0) k.toFloat() / n else 0f
                if (score > bestScore) {
                    bestScore = score
                    bestC = c
                }
            }
        }
        if (bestScore < 0.75f || bestC == null) return null

        var c: Pt = bestC
        val reach = r * 1.15f
        val ringExclSq = (r * 1.25f) * (r * 1.25f)
        repeat(5) {
            var sx = 0f
            var sy = 0f
            var n = 0
            val x0 = (c.x - reach).roundToInt()
            val x1 = (c.x + reach).roundToInt()
            val y0 = (c.y - reach).roundToInt()
            val y1 = (c.y + reach).roundToInt()
            for (y in y0..y1) {
                if (y < innerFeltBounds.top || y > innerFeltBounds.bottom) continue
                for (x in x0..x1) {
                    if (x < innerFeltBounds.left || x > innerFeltBounds.right) continue
                    val dx = x - c.x
                    val dy = y - c.y
                    if (dx * dx + dy * dy > reach * reach) continue
                    val rx = x - ringCenter.x
                    val ry = y - ringCenter.y
                    if (rx * rx + ry * ry <= ringExclSq) continue
                    if (ballLike(buffer.getPixel(x, y))) {
                        sx += x
                        sy += y
                        n++
                    }
                }
            }
            if (n < 20) return null
            c = Pt(sx / n, sy / n)
        }
        val dist = ringCenter.distanceTo(c)
        if (dist < r * 1.4f || dist > r * 2.8f) return null
        // The game's own guide stubs give the collision normal far more precisely than a ball centroid.
        val stubDir = aimDir?.let { measureNormalFromStubs(buffer, ringCenter, it, r, hsvScratch, innerFeltBounds) }
        val unit = stubDir ?: heldDir ?: (c - ringCenter).normalized()
        // Place the ball so the calculator's ray/circle hit yields exactly this normal, even if the
        // measured aim ray passes a few pixels beside the ring centre.
        val measured = stubDir ?: heldDir
        val center = if (measured != null && rayOrigin != null && aimDir != null) {
            val d = aimDir.normalized()
            rayOrigin + d * (ringCenter - rayOrigin).dot(d) + unit * (liveCueRadius + r)
        } else {
            ringCenter + unit * (r * 2f)
        }
        return Ball(
            observedObjectDirection = stubDir ?: heldDir,
            id = 1,
            center = center,
            radius = r,
            type = BallType.UNKNOWN,
            displayColorArgb = ColorMath.argb(200, 200, 200),
            colorName = "Object",
            detectionConfidence = 0.8f
        )
    }

    /** Ring test that prefers the pixel-fitted ring centre and falls back to the line-end estimate. */
    fun isGhostRingCandidate(buffer: PixelBuffer, center: Pt, lineEnd: Pt, dir: Pt, cueRadius: Float): Boolean {
        val ring = refineGhostRingCenter(buffer, lineEnd, dir, cueRadius, FloatArray(3))
        return if (ring != null) {
            center.distanceTo(ring) <= cueRadius * 1.25f
        } else {
            isGameGhostRing(center, lineEnd, dir, cueRadius)
        }
    }

    /**
     * True when [center] coincides with the game's own ghost-ball ring drawn at the end of the white aim line.
     * `lineEnd` is the last thin-white pixel (the ring's near edge), so the ring centre is about one radius
     * further along [dir]; both estimates are tested. A real object ball touches the ghost ball, so its centre
     * is at least ~2 radii from the ring centre and is never inside this exclusion zone.
     */
    fun isGameGhostRing(center: Pt, lineEnd: Pt, dir: Pt, cueRadius: Float): Boolean {
        val d = dir.normalized()
        if (d.length() < 1e-4f || cueRadius <= 0f) return false
        val ringCenterNearEdgeCase = lineEnd + d * cueRadius
        val limit = cueRadius * 1.25f
        return center.distanceTo(ringCenterNearEdgeCase) <= limit || center.distanceTo(lineEnd) <= limit
    }

    private fun extractLocalBallAt(
        buffer: PixelBuffer,
        table: DetectedTable,
        approxCenter: Pt,
        rayOrigin: Pt,
        rayDir: Pt,
        cueRadius: Float,
        feltHsv: FloatArray,
        feltLum: Float,
        hsvScratch: FloatArray,
        enforceMinRayOriginDist: Boolean,
        ignoredOverlaySegments: List<Pair<Pt, Pt>>,
        ignoredOverlayDots: List<Pt> = emptyList(),
        suggestedGhostT: Float? = null,
        excludedCenters: List<Pt> = emptyList()
    ): Ball? {
        val searchR = (cueRadius * 2.85f).roundToInt().coerceAtLeast(20)
        val x0 = (approxCenter.x - searchR).roundToInt().coerceIn(0, buffer.width - 2)
        val y0 = (approxCenter.y - searchR).roundToInt().coerceIn(0, buffer.height - 2)
        val x1 = (approxCenter.x + searchR).roundToInt().coerceIn(x0 + 2, buffer.width)
        val y1 = (approxCenter.y + searchR).roundToInt().coerceIn(y0 + 2, buffer.height)
        val rw = x1 - x0
        val rh = y1 - y0
        if (rw < 10 || rh < 10) return null

        val ballEdgeInset = max(cueRadius * 0.72f, table.cushionInsetPx + cueRadius * 0.68f)
        val playableBallBounds = table.bounds.inset(ballEdgeInset, ballEdgeInset)
        val innerFeltBounds = table.bounds.inset(
            table.cushionInsetPx + 1.5f,
            table.cushionInsetPx + 1.5f
        )
        val pocketAnchors = TablePocketMapper.pocketsFromTable(table).pockets.map { it.center }
        val pocketExclR = max(8f, min(table.bounds.width, table.bounds.height) * 0.068f)

        val fgMask = BooleanArray(rw * rh)
        val chromaMask = BooleanArray(rw * rh)
        val pureWhiteMask = BooleanArray(rw * rh)
        val trueColorMask = BooleanArray(rw * rh)
        val trueDarkMask = BooleanArray(rw * rh)
        val ignoreSegSq = max(3.6f, cueRadius * 0.25f).let { it * it }
        val ignoreDotSq = max(6.0f, cueRadius * 0.40f).let { it * it }
        for (ry in 0 until rh) {
            val y = y0 + ry
            for (rx in 0 until rw) {
                val x = x0 + rx
                if (!table.bounds.contains(Pt(x.toFloat(), y.toFloat()), margin = 1f)) continue
                val px = buffer.getPixel(x, y)
                if (!isFeltPixel(px, table.feltColorArgb, feltHsv, hsvScratch) &&
                    !isWhitenedFeltTint(px, feltHsv, hsvScratch)
                ) {
                    ColorMath.rgbToHsv(px, hsvScratch)
                    val h = hsvScratch[0]
                    val s = hsvScratch[1]
                    val v = hsvScratch[2]
                    val isSameHueDarkShadow = ColorMath.hueDistance(h, feltHsv[0]) <= 7.0f &&
                        abs(s - feltHsv[1]) <= 0.12f &&
                        v < feltHsv[2] * 0.84f && v >= 0.16f
                    if (isSameHueDarkShadow) continue

                    // Exclude our own overlay dots/lines (yellow #FFD140 or cyan/blue #00E5FF/#29B6F6) so
                    // previous-frame overlay strokes never create false ball paint inside a hollow reticle.
                    if (v >= 0.40f && s >= 0.20f && (h in 24f..74f || h in 175f..222f)) {
                        val xf = x.toFloat()
                        val yf = y.toFloat()
                        val onOverlay = (ignoredOverlayDots.isNotEmpty() && isNearAnyPointSq(xf, yf, ignoredOverlayDots, ignoreDotSq)) ||
                            (ignoredOverlaySegments.isNotEmpty() && isNearAnySegmentSq(xf, yf, ignoredOverlaySegments, ignoreSegSq))
                        if (onOverlay) continue
                    }

                    val isLowSatBright = s <= 0.28f && v >= 0.68f
                    val isThinUiStroke = if (isLowSatBright) {
                        val halfW = max(2, (cueRadius * 0.14f).roundToInt())
                        val pxL = buffer.getPixel((x - halfW).coerceAtLeast(0), y)
                        val pxR = buffer.getPixel((x + halfW).coerceAtMost(buffer.width - 1), y)
                        val pxU = buffer.getPixel(x, (y - halfW).coerceAtLeast(0))
                        val pxD = buffer.getPixel(x, (y + halfW).coerceAtMost(buffer.height - 1))
                        val feltL = isFeltPixel(pxL, table.feltColorArgb, feltHsv, hsvScratch) || isWhitenedFeltTint(pxL, feltHsv, hsvScratch)
                        val feltR = isFeltPixel(pxR, table.feltColorArgb, feltHsv, hsvScratch) || isWhitenedFeltTint(pxR, feltHsv, hsvScratch)
                        val feltU = isFeltPixel(pxU, table.feltColorArgb, feltHsv, hsvScratch) || isWhitenedFeltTint(pxU, feltHsv, hsvScratch)
                        val feltD = isFeltPixel(pxD, table.feltColorArgb, feltHsv, hsvScratch) || isWhitenedFeltTint(pxD, feltHsv, hsvScratch)
                        val horizLine = feltL && feltR && !isChromaticBallPixel(pxU, feltHsv, hsvScratch) && !isChromaticBallPixel(pxD, feltHsv, hsvScratch)
                        val vertLine = feltU && feltD && !isChromaticBallPixel(pxL, feltHsv, hsvScratch) && !isChromaticBallPixel(pxR, feltHsv, hsvScratch)
                        horizLine || vertLine
                    } else {
                        false
                    }
                    if (isThinUiStroke) continue

                    val idx = ry * rw + rx
                    fgMask[idx] = true
                    val isSameHueAsFelt = ColorMath.hueDistance(hsvScratch[0], feltHsv[0]) <= 12f &&
                        s < feltHsv[1] - 0.14f && v >= feltHsv[2] * 0.72f
                    if (!isSameHueAsFelt && (s >= 0.24f || v <= 0.28f)) {
                        chromaMask[idx] = true
                    }
                    if (s <= 0.28f && v >= 0.56f) {
                        pureWhiteMask[idx] = true
                    }
                    if (!isSameHueAsFelt && s >= 0.24f && v >= 0.18f) {
                        trueColorMask[idx] = true
                    }
                    if (v <= 0.22f && s <= 0.58f) {
                        trueDarkMask[idx] = true
                    }
                }
            }
        }

        val tableBallR = (min(table.bounds.width, table.bounds.height) * 0.0328f).coerceIn(6f, 44f)
        val rCandList = floatArrayOf(
            cueRadius * 0.95f,
            cueRadius,
            cueRadius * 1.05f,
            max(cueRadius * 1.08f, tableBallR)
        )
        val minCenterDist = if (enforceMinRayOriginDist) cueRadius * 1.88f else cueRadius * 0.35f
        val minProjDist = if (enforceMinRayOriginDist) cueRadius * 0.45f else -cueRadius * 0.20f
        val minHitTDist = if (enforceMinRayOriginDist) 0.25f else 0.15f
        // Dense angular sampling is important: a glove, cue tip, or UI ornament can
        // have a filled center and felt around it, but unlike a pool ball it will not
        // produce a near-complete circular inside-to-felt boundary.
        val ringAngles = 24
        val cosRing = FloatArray(ringAngles) { i -> cos(2.0 * PI * i / ringAngles).toFloat() }
        val sinRing = FloatArray(ringAngles) { i -> sin(2.0 * PI * i / ringAngles).toFloat() }

        var lastEvalHitT = 0f
        var lastEvalBaseQuality = 0f

        fun scoreCandidate(gx: Float, gy: Float, rCand: Float, fineStep: Boolean = false): Float {
            val pt = Pt(gx, gy)
            if (!playableBallBounds.contains(pt)) return -1f
            if (pocketAnchors.any { it.distanceTo(pt) <= pocketExclR * 0.95f }) return -1f
            if (excludedCenters.any { it.distanceTo(pt) <= cueRadius * 0.95f }) return -1f
            val fromCue = pt - rayOrigin
            if (enforceMinRayOriginDist && fromCue.length() < minCenterDist) return -1f
            val proj = fromCue.dot(rayDir)
            if (proj < minProjDist) return -1f
            val perpDist = abs(fromCue.x * (-rayDir.y) + fromCue.y * rayDir.x)
            if (perpDist > cueRadius * 2.08f) return -1f

            val hitT = intersectSweptCircle(rayOrigin, rayDir, pt, cueRadius + rCand) ?: return -1f
            if (hitT < minHitTDist * 0.85f) return -1f

            val innerR = rCand * 0.84f
            val innerRSq = innerR * innerR
            val coreRSq = (rCand * 0.46f) * (rCand * 0.46f)
            val rInt = innerR.roundToInt().coerceAtLeast(3)
            val step = if (fineStep) 1 else max(1, rInt / 6)
            // Symmetric sample indices centered on 0 so integer step never introduces negative bias
            val kMax = rInt / step

            val dLeft = gx - playableBallBounds.left
            val dRight = playableBallBounds.right - gx
            val dTop = gy - playableBallBounds.top
            val dBottom = playableBallBounds.bottom - gy
            val minWallDist = min(min(dLeft, dRight), min(dTop, dBottom))
            val nearRail = minWallDist <= rCand * 0.95f
            var railInX = 0f
            var railInY = 0f
            if (nearRail) {
                when (minWallDist) {
                    dLeft -> railInX = 1f
                    dRight -> railInX = -1f
                    dTop -> railInY = 1f
                    else -> railInY = -1f
                }
            }

            var innerTotal = 0
            var innerFg = 0
            var innerChroma = 0
            var innerPureWhite = 0
            var innerTrueColor = 0
            var innerTrueDark = 0
            var coreTotal = 0
            var coreFg = 0
            var inwardTotal = 0
            var inwardFg = 0
            var inwardNonWhite = 0

            for (ky in -kMax..kMax) {
                val dy = ky * step
                val sy = (gy + dy).roundToInt()
                val ry = sy - y0
                if (ry !in 0 until rh) continue
                for (kx in -kMax..kMax) {
                    val dx = kx * step
                    val dSq = (dx * dx + dy * dy).toFloat()
                    if (dSq > innerRSq) continue
                    val sx = (gx + dx).roundToInt()
                    val rx = sx - x0
                    if (rx !in 0 until rw) continue
                    innerTotal++
                    val idx = ry * rw + rx
                    val isFg = fgMask[idx]
                    if (isFg) innerFg++
                    if (chromaMask[idx]) innerChroma++
                    if (pureWhiteMask[idx]) innerPureWhite++
                    if (trueColorMask[idx]) innerTrueColor++
                    if (trueDarkMask[idx]) innerTrueDark++
                    if (dSq <= coreRSq) {
                        coreTotal++
                        if (isFg) coreFg++
                    }
                    if (nearRail && (dx * railInX + dy * railInY) >= rCand * 0.12f) {
                        inwardTotal++
                        if (isFg) inwardFg++
                        if (trueColorMask[idx] || trueDarkMask[idx]) inwardNonWhite++
                    }
                }
            }
            if (innerTotal < 6) return -1f
            val fillFrac = innerFg.toFloat() / innerTotal.toFloat()
            if (fillFrac < 0.70f) return -1f
            if (nearRail && inwardTotal >= 4) {
                val inwardFill = inwardFg.toFloat() / inwardTotal.toFloat()
                if (inwardFill < 0.64f) return -1f
                val inwardNonWhiteFrac = inwardNonWhite.toFloat() / inwardTotal.toFloat()
                if (inwardNonWhiteFrac < 0.16f) return -1f
            }
            val coreFillFrac = if (coreTotal > 0) coreFg.toFloat() / coreTotal.toFloat() else fillFrac
            if (coreFillFrac < 0.60f) return -1f
            val chromaFrac = innerChroma.toFloat() / innerTotal.toFloat()
            if (chromaFrac < 0.14f) return -1f
            val pureWhiteFrac = innerPureWhite.toFloat() / innerTotal.toFloat()
            val trueColorFrac = innerTrueColor.toFloat() / innerTotal.toFloat()
            val trueDarkFrac = innerTrueDark.toFloat() / innerTotal.toFloat()
            if (pureWhiteFrac >= 0.48f && trueColorFrac < 0.18f && trueDarkFrac < 0.24f) return -1f
            if (trueColorFrac < 0.14f && trueDarkFrac < 0.40f) return -1f

            // Hollow-reticle guard: a real solid/striped/8-ball has 0% open felt inside [0.32R..0.54R],
            // whereas a hollow aiming reticle (even pressed against a cushion bevel) exposes felt inside its ring.
            var innerRingFelt = 0
            var innerRingSamples = 0
            var inwardRingFelt = 0
            var inwardRingSamples = 0
            val ringRad1 = rCand * 0.34f
            val ringRad2 = rCand * 0.54f
            for (pass in 0..1) {
                val rr = if (pass == 0) ringRad1 else ringRad2
                for (i in 0 until ringAngles) {
                    val ox = cosRing[i] * rr
                    val oy = sinRing[i] * rr
                    val sx = (gx + ox).roundToInt()
                    val sy = (gy + oy).roundToInt()
                    if (sx !in 1 until (buffer.width - 1) || sy !in 1 until (buffer.height - 1)) continue
                    if (!innerFeltBounds.contains(Pt(sx.toFloat(), sy.toFloat()))) continue
                    val rx = sx - x0
                    val ry = sy - y0
                    val isFeltSample = if (rx in 0 until rw && ry in 0 until rh) {
                        !fgMask[ry * rw + rx]
                    } else {
                        val pIn = buffer.getPixel(sx, sy)
                        isFeltPixel(pIn, table.feltColorArgb, feltHsv, hsvScratch) ||
                            isWhitenedFeltTint(pIn, feltHsv, hsvScratch)
                    }
                    innerRingSamples++
                    if (isFeltSample) innerRingFelt++
                    if (nearRail && (ox * railInX + oy * railInY) >= rCand * 0.08f) {
                        inwardRingSamples++
                        if (isFeltSample) inwardRingFelt++
                    }
                }
            }
            if ((innerRingSamples >= 8 && innerRingFelt.toFloat() / innerRingSamples.toFloat() >= 0.25f) ||
                (nearRail && inwardRingSamples >= 4 && inwardRingFelt.toFloat() / inwardRingSamples.toFloat() >= 0.25f)
            ) {
                return -1f
            }

            if (nearRail) {
                val tanX = -railInY
                val tanY = railInX
                val railSpanMuls = floatArrayOf(-3.1f, -2.3f, -1.6f, 1.6f, 2.3f, 3.1f)
                var railBandNonFelt = 0
                var railSpanChecked = 0
                for (m in railSpanMuls) {
                    val tx = (gx + tanX * (rCand * m)).roundToInt()
                    val ty = (gy + tanY * (rCand * m)).roundToInt()
                    if (tx !in 1 until (buffer.width - 1) || ty !in 1 until (buffer.height - 1)) continue
                    railSpanChecked++
                    val rx = tx - x0
                    val ry = ty - y0
                    val isNonFelt = if (rx in 0 until rw && ry in 0 until rh) {
                        fgMask[ry * rw + rx]
                    } else {
                        val p = buffer.getPixel(tx, ty)
                        !isFeltPixel(p, table.feltColorArgb, feltHsv, hsvScratch) &&
                            !isWhitenedFeltTint(p, feltHsv, hsvScratch)
                    }
                    if (isNonFelt) railBandNonFelt++
                }
                if (railSpanChecked >= 5 && railBandNonFelt >= 5) {
                    return -1f
                }
            }

            val outerRingR = rCand * 1.26f
            var outerFelt = 0
            var outerSamples = 0
            for (i in 0 until ringAngles) {
                val sx = (gx + cosRing[i] * outerRingR).roundToInt()
                val sy = (gy + sinRing[i] * outerRingR).roundToInt()
                if (sx !in 2 until (buffer.width - 2) || sy !in 2 until (buffer.height - 2)) continue
                if (!innerFeltBounds.contains(Pt(sx.toFloat(), sy.toFloat()))) continue
                outerSamples++
                val rx = sx - x0
                val ry = sy - y0
                val isFelt = if (rx in 0 until rw && ry in 0 until rh) {
                    !fgMask[ry * rw + rx]
                } else {
                    val pOut = buffer.getPixel(sx, sy)
                    isFeltPixel(pOut, table.feltColorArgb, feltHsv, hsvScratch) ||
                        isWhitenedFeltTint(pOut, feltHsv, hsvScratch)
                }
                if (isFelt) outerFelt++
            }
            val feltSurround = if (outerSamples > 0) outerFelt.toFloat() / outerSamples.toFloat() else 0.5f
            if ((outerSamples >= 6 && (feltSurround < 0.25f || outerFelt < 3)) ||
                (outerSamples in 3..5 && (feltSurround < 0.34f || outerFelt < 2))
            ) return -1f

            // Strict circular silhouette test. A true pool ball must have foreground
            // just inside its expected edge and table felt (or ball drop shadow) just outside
            // it over most visible angles. This rejects hands/gloves, ferrules, and UI shapes.
            var edgePairs = 0
            var edgeSamples = 0
            val innerEdgeR = rCand * 0.76f
            val outerEdgeR = rCand * 1.26f
            for (i in 0 until ringAngles) {
                val c = cosRing[i]
                val sn = sinRing[i]
                val ix = (gx + c * innerEdgeR).roundToInt()
                val iy = (gy + sn * innerEdgeR).roundToInt()
                val ox = (gx + c * outerEdgeR).roundToInt()
                val oy = (gy + sn * outerEdgeR).roundToInt()
                if (ix !in 1 until (buffer.width - 1) || iy !in 1 until (buffer.height - 1) ||
                    ox !in 1 until (buffer.width - 1) || oy !in 1 until (buffer.height - 1) ||
                    !innerFeltBounds.contains(Pt(ox.toFloat(), oy.toFloat()))
                ) continue

                val irx = ix - x0
                val iry = iy - y0
                val innerIsBall = if (irx in 0 until rw && iry in 0 until rh) {
                    fgMask[iry * rw + irx]
                } else {
                    val innerPixel = buffer.getPixel(ix, iy)
                    !isFeltPixel(innerPixel, table.feltColorArgb, feltHsv, hsvScratch) &&
                        !isWhitenedFeltTint(innerPixel, feltHsv, hsvScratch)
                }
                val outerPixel = buffer.getPixel(ox, oy)
                val outerIsFelt = isFeltPixel(outerPixel, table.feltColorArgb, feltHsv, hsvScratch) ||
                    isWhitenedFeltTint(outerPixel, feltHsv, hsvScratch)
                edgeSamples++
                if (innerIsBall && outerIsFelt) edgePairs++
            }
            val minEdgeSamples = if (nearRail) 6 else 9
            if (edgeSamples < minEdgeSamples || edgePairs.toFloat() / edgeSamples.toFloat() < 0.50f) {
                return -1f
            }

            val approxT = (approxCenter - rayOrigin).dot(rayDir)
            val relHitPenalty = ((hitT - approxT) / max(10f, cueRadius)).coerceIn(-2f, 4f) * 0.03f
            val sizePref = 1f - abs(rCand - cueRadius) / max(3f, cueRadius)
            val alignPref = 1f - (perpDist / (cueRadius * 2.15f)).coerceIn(0f, 1f)
            val endMatchBonus = if (suggestedGhostT != null) {
                (1f - (abs(hitT - suggestedGhostT) / max(24f, cueRadius * 2.4f)).coerceIn(0f, 1f)) * 1.35f
            } else {
                0f
            }
            val baseQuality = fillFrac * 3.0f + coreFillFrac * 0.9f + feltSurround * 1.15f +
                chromaFrac * 0.75f + sizePref * 1.65f
            lastEvalHitT = hitT
            lastEvalBaseQuality = baseQuality
            return baseQuality + alignPref * 0.22f + endMatchBonus - relHitPenalty
        }

        data class CoarsePeak(
            val cx: Float,
            val cy: Float,
            val r: Float,
            val hitT: Float,
            val score: Float,
            val baseQuality: Float
        )
        val coarseCandidates = mutableListOf<CoarsePeak>()

        val margin = max(2, (cueRadius * 0.30f).roundToInt())
        for (ry in margin until (rh - margin) step 2) {
            for (rx in margin until (rw - margin) step 2) {
                if (!fgMask[ry * rw + rx]) continue
                val gx = (x0 + rx).toFloat()
                val gy = (y0 + ry).toFloat()
                var pixelBestScore = -1f
                var pixelBestR = cueRadius
                var pixelBestHitT = 0f
                var pixelBestQuality = 0f
                for (rCand in rCandList) {
                    val sc = scoreCandidate(gx, gy, rCand, fineStep = false)
                    if (sc > pixelBestScore) {
                        pixelBestScore = sc
                        pixelBestR = rCand
                        pixelBestHitT = lastEvalHitT
                        pixelBestQuality = lastEvalBaseQuality
                    }
                }
                if (pixelBestScore > 0f) {
                    coarseCandidates.add(CoarsePeak(gx, gy, pixelBestR, pixelBestHitT, pixelBestScore, pixelBestQuality))
                }
            }
        }

        if (coarseCandidates.isEmpty()) return null

        coarseCandidates.sortByDescending { it.score }
        val distinctPeaks = mutableListOf<CoarsePeak>()
        val sepDist = cueRadius * 1.40f
        for (cand in coarseCandidates) {
            val pt = Pt(cand.cx, cand.cy)
            if (distinctPeaks.none { Pt(it.cx, it.cy).distanceTo(pt) < sepDist }) {
                distinctPeaks.add(cand)
                if (distinctPeaks.size >= 6) break
            }
        }

        val topPeak = distinctPeaks.first()
        val chosenPeak = distinctPeaks
            .filter {
                it.hitT <= topPeak.hitT - cueRadius * 0.42f &&
                    it.baseQuality >= max(3.85f, topPeak.baseQuality * 0.72f)
            }
            .minByOrNull { it.hitT } ?: topPeak

        val bestCx = chosenPeak.cx
        val bestCy = chosenPeak.cy
        val bestR = chosenPeak.r

        // Fine grid pass using symmetric step=1 interior sampling
        var refinedX = bestCx
        var refinedY = bestCy
        var fineBestScore = scoreCandidate(bestCx, bestCy, bestR, fineStep = true)
        for (dy in -3..3) {
            for (dx in -3..3) {
                val tx = bestCx + dx
                val ty = bestCy + dy
                val sc = scoreCandidate(tx, ty, bestR, fineStep = true)
                if (sc > fineBestScore) {
                    fineBestScore = sc
                    refinedX = tx
                    refinedY = ty
                }
            }
        }

        // Radial edge-symmetry refinement removes bottom-shadow or specular centroid drift
        val symCenter = refineCenterByEdgeSymmetry(
            buffer = buffer,
            table = table,
            approx = Pt(refinedX, refinedY),
            radius = bestR,
            feltHsv = feltHsv,
            hsvScratch = hsvScratch
        )
        val symScore = scoreCandidate(symCenter.x, symCenter.y, bestR, fineStep = true)
        if (symScore > 0f && symScore >= fineBestScore * 0.96f) {
            refinedX = symCenter.x
            refinedY = symCenter.y
        }

        val radius = bestR.coerceIn(cueRadius * 0.92f, cueRadius * 1.08f)
        var center = Pt(refinedX, refinedY)

        val hitT = intersectSweptCircle(rayOrigin, rayDir, center, cueRadius + radius) ?: return null
        if (hitT < minHitTDist * 0.85f) return null
        val ghostCenter = rayOrigin + rayDir * hitT

        // Verify game's thin white forward guide stub exiting the contacted ball when present
        val stubMatch = detectVerifiedObjectStubDirection(
            buffer = buffer,
            table = table,
            targetCenter = center,
            ghostCenter = ghostCenter,
            incomingDir = rayDir,
            radius = radius,
            feltLum = feltLum,
            hsvScratch = hsvScratch
        )
        val stubDir = stubMatch?.dir
        if (stubMatch != null && stubDir != null) {
            // Re-seat target center along the verified white post-contact stub axis & ghost ball distance
            // so collisionNormal matches the game's true shot angle accurately.
            val fromAnchor = center - stubMatch.anchor
            val projOnStub = stubAnchorProj(fromAnchor, stubDir)
            val lineAligned = stubMatch.anchor + stubDir * projOnStub
            val ghostAligned = ghostCenter + stubDir * (cueRadius + radius)
            val blended = Pt(
                lineAligned.x * 0.35f + ghostAligned.x * 0.65f,
                lineAligned.y * 0.35f + ghostAligned.y * 0.65f
            )
            if (blended.distanceTo(center) <= max(7.5f, radius * 0.65f) &&
                playableBallBounds.contains(blended)
            ) {
                center = blended
            }
        }

        val accentColor = sampleRepresentativeColor(buffer, center, radius, table.feltColorArgb, feltHsv, hsvScratch)
        return Ball(
            id = 999,
            center = center,
            radius = radius,
            type = BallType.SOLID,
            displayColorArgb = accentColor,
            colorName = "Target",
            label = "TARGET",
            detectionConfidence = if (stubDir != null) 0.98f else 0.92f,
            observedObjectDirection = stubDir
        )
    }

    /**
     * Casts 8 opposite-paired rays from [approx] to locate felt-to-ball boundaries along
     * 0/45/90/135 deg axes and balances each clean felt-bounded pair so shadows do not skew center.
     */
    private fun refineCenterByEdgeSymmetry(
        buffer: PixelBuffer,
        table: DetectedTable,
        approx: Pt,
        radius: Float,
        feltHsv: FloatArray,
        hsvScratch: FloatArray
    ): Pt {
        val minEdge = radius * 0.72f
        val maxEdge = radius * 1.24f

        fun castBoundary(dx: Float, dy: Float): Float? {
            var lastBallDist = -1f
            var consecFelt = 0
            val px = -dy
            val py = dx
            var d = radius * 0.45f
            while (d <= maxEdge) {
                val sx = (approx.x + dx * d).roundToInt()
                val sy = (approx.y + dy * d).roundToInt()
                if (sx !in 0 until buffer.width || sy !in 0 until buffer.height) return null
                val pixel = buffer.getPixel(sx, sy)
                val isFelt = isFeltPixel(pixel, table.feltColorArgb, feltHsv, hsvScratch) ||
                    isWhitenedFeltTint(pixel, feltHsv, hsvScratch)
                if (!isFelt) {
                    ColorMath.rgbToHsv(pixel, hsvScratch)
                    val isShadow = ColorMath.hueDistance(hsvScratch[0], feltHsv[0]) <= 6.5f &&
                        abs(hsvScratch[1] - feltHsv[1]) <= 0.12f &&
                        hsvScratch[2] < feltHsv[2] * 0.62f && hsvScratch[2] >= 0.16f
                    val isThinUiOrRingStroke = if (hsvScratch[1] <= 0.30f && hsvScratch[2] >= 0.66f) {
                        val perpOff = max(2.2f, radius * 0.14f)
                        val p1 = buffer.getPixel((sx + px * perpOff).roundToInt().coerceIn(0, buffer.width - 1), (sy + py * perpOff).roundToInt().coerceIn(0, buffer.height - 1))
                        val p2 = buffer.getPixel((sx - px * perpOff).roundToInt().coerceIn(0, buffer.width - 1), (sy - py * perpOff).roundToInt().coerceIn(0, buffer.height - 1))
                        val f1 = isFeltPixel(p1, table.feltColorArgb, feltHsv, hsvScratch) || isWhitenedFeltTint(p1, feltHsv, hsvScratch)
                        val f2 = isFeltPixel(p2, table.feltColorArgb, feltHsv, hsvScratch) || isWhitenedFeltTint(p2, feltHsv, hsvScratch)
                        f1 && f2
                    } else {
                        false
                    }
                    if (isShadow || isThinUiOrRingStroke) {
                        consecFelt++
                    } else {
                        lastBallDist = d
                        consecFelt = 0
                    }
                } else {
                    consecFelt++
                }
                if (consecFelt >= 3 && lastBallDist >= minEdge) {
                    return lastBallDist
                }
                d += 0.5f
            }
            return null
        }

        var shiftX = 0f
        var shiftY = 0f
        var pairCount = 0
        for (i in 0 until 4) {
            val rad = i * (PI / 4.0)
            val dx = cos(rad).toFloat()
            val dy = sin(rad).toFloat()
            val dPos = castBoundary(dx, dy)
            val dNeg = castBoundary(-dx, -dy)
            if (dPos != null && dNeg != null && abs(dPos - dNeg) <= radius * 0.28f) {
                val offset = (dPos - dNeg) * 0.5f
                shiftX += dx * offset
                shiftY += dy * offset
                pairCount++
            }
        }
        if (pairCount == 0) return approx
        val avgShiftX = (shiftX / pairCount).coerceIn(-radius * 0.25f, radius * 0.25f)
        val avgShiftY = (shiftY / pairCount).coerceIn(-radius * 0.25f, radius * 0.25f)
        return Pt(approx.x + avgShiftX, approx.y + avgShiftY)
    }

    private fun stubAnchorProj(v: Pt, dir: Pt): Float = v.dot(dir)

    private data class StubMatch(val anchor: Pt, val dir: Pt)

    /**
     * Detects 8 Ball Pool's crisp thin white post-contact object-ball guide stub outside [targetCenter].
     * Sweeps small lateral anchor offsets (+/-3.5px) around [targetCenter] so slight ball-center bias
     * on striped/shaded balls never misses the thin 2px stub, and never masks out leg 0 with previous
     * object-ball overlay paths.
     */
    private fun detectVerifiedObjectStubDirection(
        buffer: PixelBuffer,
        table: DetectedTable,
        targetCenter: Pt,
        ghostCenter: Pt,
        incomingDir: Pt,
        radius: Float,
        feltLum: Float,
        hsvScratch: FloatArray
    ): StubMatch? {
        val approxObj = (targetCenter - ghostCenter).normalized().let {
            if (it.length() > 0.5f) it else incomingDir.normalized()
        }
        val approxRad = atan2(approxObj.y.toDouble(), approxObj.x.toDouble())
        val perpApprox = Pt(-approxObj.y, approxObj.x)
        val perp1 = Pt(-approxObj.y, approxObj.x)
        val perp2 = Pt(approxObj.y, -approxObj.x)
        val expectedCueDeflect = if (perp1.dot(incomingDir) >= perp2.dot(incomingDir)) perp1 else perp2
        val innerBounds = table.bounds.inset(3f, 3f)
        val feltHsv = floatArrayOf(table.feltHue, table.feltSaturation, table.feltValue)
        val flankDist = max(4.0f, radius * 0.30f)

        fun isBrightWhiteStubPixel(x: Int, y: Int): Boolean {
            if (x !in 0 until buffer.width || y !in 0 until buffer.height) return false
            val px = buffer.getPixel(x, y)
            ColorMath.rgbToHsv(px, hsvScratch)
            return hsvScratch[1] <= 0.36f &&
                (hsvScratch[2] >= 0.68f || ColorMath.luminance(px) >= max(0.58f, feltLum + 0.18f))
        }

        fun isFeltCoord(x: Int, y: Int): Boolean {
            if (x !in 0 until buffer.width || y !in 0 until buffer.height) return false
            return isFeltPixel(buffer.getPixel(x, y), table.feltColorArgb, feltHsv, hsvScratch)
        }

        data class StubEval(val anchor: Pt, val dir: Pt, val angleRad: Double, val score: Float, val thinHits: Int)

        fun evaluateRay(anchor: Pt, candRad: Double, anchorPenalty: Float): StubEval? {
            val dx = cos(candRad).toFloat()
            val dy = sin(candRad).toFloat()
            val candDir = Pt(dx, dy)
            if (candDir.dot(incomingDir) <= 0.05f) return null
            if (candDir.dot(approxObj) < 0.88f) return null
            if (abs(candDir.dot(expectedCueDeflect)) > 0.44f) return null
            val px = -dy
            val py = dx

            var score = 0f
            var thinHits = 0
            var missStreak = 0
            val dStart = radius * 1.12f
            val dEnd = radius * 3.55f
            var d = dStart
            while (d <= dEnd) {
                val sx = anchor.x + dx * d
                val sy = anchor.y + dy * d
                if (!innerBounds.contains(Pt(sx, sy))) break

                val c0 = isBrightWhiteStubPixel(sx.roundToInt(), sy.roundToInt())
                val c1 = isBrightWhiteStubPixel((sx + px).roundToInt(), (sy + py).roundToInt())
                val c2 = isBrightWhiteStubPixel((sx - px).roundToInt(), (sy - py).roundToInt())
                if (c0 || c1 || c2) {
                    val f1x = (sx + px * flankDist).roundToInt()
                    val f1y = (sy + py * flankDist).roundToInt()
                    val f2x = (sx - px * flankDist).roundToInt()
                    val f2y = (sy - py * flankDist).roundToInt()
                    val fl1 = isBrightWhiteStubPixel(f1x, f1y)
                    val fl2 = isBrightWhiteStubPixel(f2x, f2y)
                    val felt1 = isFeltCoord(f1x, f1y)
                    val felt2 = isFeltCoord(f2x, f2y)
                    if (!fl1 && !fl2 && (felt1 || felt2)) {
                        score += if (c0) 1.0f else 0.75f
                        thinHits++
                        missStreak = 0
                    } else if ((!fl1 || !fl2) && (felt1 || felt2)) {
                        score += 0.25f
                    } else {
                        missStreak++
                    }
                } else {
                    missStreak++
                    if (thinHits >= 3 && missStreak >= 4) break
                }
                d += 1.5f
            }

            val netScore = score - anchorPenalty
            return if (netScore >= 2.8f && thinHits >= 3) StubEval(anchor, candDir, candRad, netScore, thinHits) else null
        }

        // Coarse pass: check centered and slightly shifted anchors across +/- 22 deg
        var bestCoarse: StubEval? = null
        val latOffsets = floatArrayOf(0f, -1.8f, 1.8f, -3.4f, 3.4f)
        for (latOff in latOffsets) {
            val anchor = targetCenter + perpApprox * latOff
            val penalty = abs(latOff) * 0.08f
            var deg = -22.0
            while (deg <= 22.01) {
                val eval = evaluateRay(anchor, approxRad + deg * PI / 180.0, penalty)
                if (eval != null && (bestCoarse == null || eval.score > bestCoarse.score)) {
                    bestCoarse = eval
                }
                deg += 1.5
            }
        }
        val coarsePeak = bestCoarse ?: return null

        // Fine sub-degree pass: +/- 2.5 deg step 0.25 deg around coarse peak
        var bestFine = coarsePeak
        var fineDeg = -2.5
        val weightedSumX = doubleArrayOf(0.0)
        val weightedSumY = doubleArrayOf(0.0)
        var totalWeight = 0f
        while (fineDeg <= 2.51) {
            val eval = evaluateRay(coarsePeak.anchor, coarsePeak.angleRad + fineDeg * PI / 180.0, 0f)
            if (eval != null) {
                if (eval.score > bestFine.score) {
                    bestFine = eval
                }
                if (eval.score >= coarsePeak.score * 0.85f) {
                    val w = eval.score * eval.score
                    weightedSumX[0] += eval.dir.x * w
                    weightedSumY[0] += eval.dir.y * w
                    totalWeight += w
                }
            }
            fineDeg += 0.25
        }

        val finalDir = if (totalWeight > 0f) {
            Pt(weightedSumX[0].toFloat(), weightedSumY[0].toFloat()).normalized()
        } else {
            bestFine.dir
        }
        return if (finalDir.dot(incomingDir) > 0.02f && finalDir.length() > 0.9f) {
            StubMatch(coarsePeak.anchor, finalDir)
        } else {
            null
        }
    }

    private fun hasWhiteAimContinuationBeyond(
        buffer: PixelBuffer,
        table: DetectedTable,
        origin: Pt,
        dir: Pt,
        afterT: Float,
        wallDist: Float,
        cueRadius: Float,
        feltHsv: FloatArray,
        feltLum: Float,
        hsvScratch: FloatArray,
        ignoredOverlaySegments: List<Pair<Pt, Pt>>,
        maxReachMul: Float = 5.0f,
        minRatio: Float = 0.42f
    ): Boolean {
        val dStart = afterT + cueRadius * 1.15f
        val dEnd = min(wallDist - cueRadius * 0.85f, afterT + cueRadius * maxReachMul)
        if (dEnd <= dStart + cueRadius * 1.2f) return false

        val step = max(2.5f, cueRadius * 0.22f)
        val px = -dir.y
        val py = dir.x
        val flankOff = max(3.5f, cueRadius * 0.32f)
        val ignoreSq = max(6.5f, cueRadius * 0.44f).let { it * it }
        val innerBounds = table.bounds.inset(3f, 3f)

        var checked = 0
        var thinWhiteHits = 0
        var d = dStart
        while (d <= dEnd) {
            val sx = origin.x + dir.x * d
            val sy = origin.y + dir.y * d
            if (!innerBounds.contains(Pt(sx, sy))) break
            if (ignoredOverlaySegments.isNotEmpty() && isNearAnySegmentSq(sx, sy, ignoredOverlaySegments, ignoreSq)) {
                d += step
                continue
            }
            checked++

            fun isWhite(ix: Int, iy: Int): Boolean {
                if (ix !in 0 until buffer.width || iy !in 0 until buffer.height) return false
                val c = buffer.getPixel(ix, iy)
                ColorMath.rgbToHsv(c, hsvScratch)
                return hsvScratch[1] <= 0.34f &&
                    (hsvScratch[2] >= 0.62f || ColorMath.luminance(c) >= max(0.54f, feltLum + 0.16f))
            }

            val cHit = isWhite(sx.roundToInt(), sy.roundToInt()) ||
                isWhite((sx + px * 1.3f).roundToInt(), (sy + py * 1.3f).roundToInt()) ||
                isWhite((sx - px * 1.3f).roundToInt(), (sy - py * 1.3f).roundToInt())
            if (cHit) {
                val f1x = (sx + px * flankOff).roundToInt().coerceIn(0, buffer.width - 1)
                val f1y = (sy + py * flankOff).roundToInt().coerceIn(0, buffer.height - 1)
                val f2x = (sx - px * flankOff).roundToInt().coerceIn(0, buffer.width - 1)
                val f2y = (sy - py * flankOff).roundToInt().coerceIn(0, buffer.height - 1)
                val w1 = isWhite(f1x, f1y)
                val w2 = isWhite(f2x, f2y)
                val felt1 = !w1 && isFeltPixel(buffer.getPixel(f1x, f1y), table.feltColorArgb, feltHsv, hsvScratch)
                val felt2 = !w2 && isFeltPixel(buffer.getPixel(f2x, f2y), table.feltColorArgb, feltHsv, hsvScratch)
                if (!w1 && !w2 && (felt1 || felt2)) {
                    thinWhiteHits++
                }
            }
            d += step
        }
        return checked >= 5 && thinWhiteHits >= 4 && (thinWhiteHits.toFloat() / checked) >= minRatio
    }

    private fun intersectSweptCircle(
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

    private fun sampleRepresentativeColor(
        buffer: PixelBuffer,
        center: Pt,
        radius: Float,
        feltArgb: Int,
        feltHsv: FloatArray,
        scratch: FloatArray
    ): Int {
        val rInt = (radius * 0.75f).roundToInt().coerceAtLeast(3)
        var sumR = 0L
        var sumG = 0L
        var sumB = 0L
        var count = 0
        for (dy in -rInt..rInt step 2) {
            for (dx in -rInt..rInt step 2) {
                if (dx * dx + dy * dy > rInt * rInt) continue
                val sx = (center.x + dx).roundToInt().coerceIn(0, buffer.width - 1)
                val sy = (center.y + dy).roundToInt().coerceIn(0, buffer.height - 1)
                val px = buffer.getPixel(sx, sy)
                if (isFeltPixel(px, feltArgb, feltHsv, scratch)) continue
                ColorMath.rgbToHsv(px, scratch)
                if (scratch[1] >= 0.24f || scratch[2] <= 0.24f) {
                    sumR += ColorMath.red(px)
                    sumG += ColorMath.green(px)
                    sumB += ColorMath.blue(px)
                    count++
                }
            }
        }
        return if (count > 0) {
            ColorMath.argb((sumR / count).toInt(), (sumG / count).toInt(), (sumB / count).toInt())
        } else {
            ColorMath.argb(255, 213, 79)
        }
    }

    private fun isChromaticBallPixel(px: Int, feltHsv: FloatArray, scratch: FloatArray): Boolean {
        ColorMath.rgbToHsv(px, scratch)
        if (scratch[1] < 0.24f || scratch[2] < 0.14f) return false
        return ColorMath.hueDistance(scratch[0], feltHsv[0]) > 18f || abs(scratch[1] - feltHsv[1]) > 0.30f
    }

    private fun isWhitenedFeltTint(px: Int, feltHsv: FloatArray, scratch: FloatArray): Boolean {
        ColorMath.rgbToHsv(px, scratch)
        return ColorMath.hueDistance(scratch[0], feltHsv[0]) <= 12f &&
            scratch[1] in 0.20f..(feltHsv[1] - 0.06f) &&
            scratch[2] > feltHsv[2] + 0.03f
    }

    private fun isFeltPixel(px: Int, feltArgb: Int, feltHsv: FloatArray, scratch: FloatArray): Boolean {
        ColorMath.rgbToHsv(px, scratch)
        if (scratch[1] < 0.14f || scratch[2] < 0.14f) return false
        val feltLum = max(0.06f, ColorMath.luminance(feltArgb))
        val lumRatio = ColorMath.luminance(px) / feltLum
        return ColorMath.hueDistance(scratch[0], feltHsv[0]) <= 11.5f &&
            abs(scratch[1] - feltHsv[1]) <= 0.26f &&
            abs(scratch[2] - feltHsv[2]) <= 0.28f &&
            lumRatio in 0.44f..1.60f &&
            ColorMath.rgbDistance(px, feltArgb) <= 92f
    }

    private fun buildIgnoredOverlaySegments(
        previous: FrameAnalysisResult?,
        expectedR: Float
    ): List<Pair<Pt, Pt>> {
        if (previous == null) return emptyList()
        val segments = mutableListOf<Pair<Pt, Pt>>()
        val bankPath = previous.liveAimCushionPath
        for (i in 1 until bankPath.lastIndex) {
            segments.add(bankPath[i] to bankPath[i + 1])
        }
        val prevTarget = previous.contactedBall
        for (guide in previous.shotGuides) {
            val cueDeflect = guide.cushionBouncePoints
            for (i in 0 until cueDeflect.lastIndex) {
                segments.add(cueDeflect[i] to cueDeflect[i + 1])
            }
            val objPath = guide.objectBallBouncePoints
            for (i in 0 until objPath.lastIndex) {
                val a = objPath[i]
                val b = objPath[i + 1]
                if (i == 0 && prevTarget != null) {
                    val ab = b - a
                    val len = ab.length()
                    if (len > expectedR * 1.6f) {
                        val safeStart = a + ab.normalized() * (expectedR * 1.45f)
                        segments.add(safeStart to b)
                    }
                } else {
                    segments.add(a to b)
                }
            }
        }
        return segments
    }

    private fun buildIgnoredOverlayDots(previous: FrameAnalysisResult?): List<Pt> {
        if (previous == null) return emptyList()
        val dots = mutableListOf<Pt>()
        val bankPath = previous.liveAimCushionPath
        for (i in 1 until bankPath.size) {
            dots.add(bankPath[i])
        }
        for (guide in previous.shotGuides) {
            dots.add(guide.ghostBallCenter)
            dots.add(guide.firstContactPoint)
            val cueDeflect = guide.cushionBouncePoints
            for (i in 1 until cueDeflect.size) {
                dots.add(cueDeflect[i])
            }
            val objPath = guide.objectBallBouncePoints
            for (i in 1 until objPath.size) {
                dots.add(objPath[i])
            }
        }
        return dots
    }

    private fun isNearAnyPointSq(x: Float, y: Float, points: List<Pt>, threshSq: Float): Boolean {
        for (p in points) {
            val dx = x - p.x
            val dy = y - p.y
            if (dx * dx + dy * dy <= threshSq) return true
        }
        return false
    }

    private fun isNearAnySegmentSq(
        x: Float,
        y: Float,
        segments: List<Pair<Pt, Pt>>,
        threshSq: Float
    ): Boolean {
        for ((a, b) in segments) {
            val abx = b.x - a.x
            val aby = b.y - a.y
            val lenSq = abx * abx + aby * aby
            val distSq = if (lenSq < 1e-4f) {
                (x - a.x) * (x - a.x) + (y - a.y) * (y - a.y)
            } else {
                val t = (((x - a.x) * abx + (y - a.y) * aby) / lenSq).coerceIn(0f, 1f)
                val px = a.x + abx * t
                val py = a.y + aby * t
                (x - px) * (x - px) + (y - py) * (y - py)
            }
            if (distSq <= threshSq) return true
        }
        return false
    }

    /**
     * Fast (<0.1ms) local pixel verification for a candidate ball center supplied by another local detector.
     * Rejects hollow white ghost-ball rings, empty felt, and cushion rails so false hits are never shown.
     */
    fun verifyBallPresenceAt(
        buffer: PixelBuffer,
        table: DetectedTable,
        center: Pt,
        cueRadius: Float
    ): Boolean {
        if (!table.isValid) return false
        val r = cueRadius.coerceIn(6f, min(table.bounds.width, table.bounds.height) * 0.06f)
        val ballInset = max(r * 0.96f, table.cushionInsetPx + r * 0.90f)
        if (!table.bounds.inset(ballInset, ballInset).contains(center)) return false

        val feltHsv = floatArrayOf(table.feltHue, table.feltSaturation, table.feltValue)
        val hsvScratch = FloatArray(3)
        val innerR = (r * 0.70f).roundToInt().coerceAtLeast(3)
        val step = max(1, innerR / 4)
        var total = 0
        var nonFelt = 0
        var chromaOrDark = 0

        for (dy in -innerR..innerR step step) {
            for (dx in -innerR..innerR step step) {
                if (dx * dx + dy * dy > innerR * innerR) continue
                val sx = (center.x + dx).roundToInt().coerceIn(0, buffer.width - 1)
                val sy = (center.y + dy).roundToInt().coerceIn(0, buffer.height - 1)
                val px = buffer.getPixel(sx, sy)
                total++
                if (!isFeltPixel(px, table.feltColorArgb, feltHsv, hsvScratch) &&
                    !isWhitenedFeltTint(px, feltHsv, hsvScratch)
                ) {
                    nonFelt++
                    ColorMath.rgbToHsv(px, hsvScratch)
                    val sameHueFelt = ColorMath.hueDistance(hsvScratch[0], feltHsv[0]) <= 12f &&
                        hsvScratch[1] < feltHsv[1] - 0.14f && hsvScratch[2] >= feltHsv[2] * 0.72f
                    if (!sameHueFelt && (hsvScratch[1] >= 0.24f || hsvScratch[2] <= 0.28f)) {
                        chromaOrDark++
                    }
                }
            }
        }
        if (total < 6) return false
        return (nonFelt.toFloat() / total) >= 0.68f && (chromaOrDark.toFloat() / total) >= 0.16f
    }

    companion object {
        private const val MAX_SEARCH_BOUNCES = 2
    }
}
