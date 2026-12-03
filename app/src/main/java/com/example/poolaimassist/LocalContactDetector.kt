package com.example.poolaimassist

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Stage 2: Local Contact Detection.
 *
 * Instead of detecting/classifying all 16 balls on the table, this inspects ONLY the narrow
 * corridor ahead along the live white aiming ray (stopping at the first rail) to detect
 * the contacted object ball center & radius in the immediate contact zone.
 */
class LocalContactDetector {

    fun findContactAlongRay(
        buffer: PixelBuffer,
        table: DetectedTable,
        rayOrigin: Pt,
        rayDir: Pt,
        cueRadius: Float,
        suggestedEndPoint: Pt? = null,
        previousOverlayResult: FrameAnalysisResult? = null
    ): Ball? {
        val dir = rayDir.normalized()
        if (dir.length() < 1e-4f || !table.isValid) return null

        val bounds = table.bounds
        val minDim = min(bounds.width, bounds.height)
        val expectedR = cueRadius.coerceIn(6f, minDim * 0.06f)
        val cueBounds = bounds.inset(table.cushionInsetPx + expectedR * 0.94f, table.cushionInsetPx + expectedR * 0.94f)

        val wallDist = distanceToBounds(rayOrigin, dir, cueBounds)
        if (wallDist <= expectedR * 1.8f) return null

        val feltHsv = floatArrayOf(table.feltHue, table.feltSaturation, table.feltValue)
        val feltLum = ColorMath.luminance(table.feltColorArgb)
        val hsvScratch = FloatArray(3)
        val perp = Pt(-dir.y, dir.x)

        // Scan along the aiming ray from just past cue ball edge up to the inner cushion collision boundary.
        // We scan a narrow swept corridor (+/- 1.55*R perpendicular to rayDir) so glancing cut shots are caught.
        val startT = expectedR * 2.15f
        val endT = wallDist - expectedR * 0.05f
        if (endT <= startT) return null
        val stepT = max(2f, expectedR * 0.16f)
        val corridorHalfW = expectedR * 1.55f
        val latStep = max(2f, expectedR * 0.25f)

        // Also avoid scanning inside perimeter pocket holes at corners/sides
        val pocketAnchors = listOf(
            Pt(bounds.left, bounds.top),
            Pt(bounds.centerX, bounds.top),
            Pt(bounds.right, bounds.top),
            Pt(bounds.right, bounds.bottom),
            Pt(bounds.centerX, bounds.bottom),
            Pt(bounds.left, bounds.bottom)
        )
        val pocketExclR = max(8f, minDim * 0.072f)
        val pocketExclRSq = pocketExclR * pocketExclR
        val ignoredOverlaySegments = buildIgnoredOverlaySegments(previousOverlayResult, expectedR)
        val ignoreOverlayDistSq = max(7.5f, expectedR * 0.48f).let { it * it }

        var firstBlobPt: Pt? = null
        var consecutiveBlobSteps = 0

        var t = startT
        while (t <= endT) {
            val basePt = rayOrigin + dir * t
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
                        val px = buffer.getPixel(sx, sy)
                        if (!isFeltPixel(px, table.feltColorArgb, feltHsv, hsvScratch)) {
                            ColorMath.rgbToHsv(px, hsvScratch)
                            val isLowSatBright = hsvScratch[1] <= 0.28f && hsvScratch[2] >= 0.68f
                            val isThinUiStroke = if (isLowSatBright) {
                                // Ignore thin white aiming lines, preview lines, and hollow white ghost-ball rings
                                val halfW = max(3, (expectedR * 0.24f).roundToInt())
                                val feltL = isFeltPixel(buffer.getPixel((sx - halfW).coerceAtLeast(0), sy), table.feltColorArgb, feltHsv, hsvScratch)
                                val feltR = isFeltPixel(buffer.getPixel((sx + halfW).coerceAtMost(buffer.width - 1), sy), table.feltColorArgb, feltHsv, hsvScratch)
                                val feltU = isFeltPixel(buffer.getPixel(sx, (sy - halfW).coerceAtLeast(0)), table.feltColorArgb, feltHsv, hsvScratch)
                                val feltD = isFeltPixel(buffer.getPixel(sx, (sy + halfW).coerceAtMost(buffer.height - 1)), table.feltColorArgb, feltHsv, hsvScratch)
                                (feltL && feltR) || (feltU && feltD)
                            } else {
                                false
                            }

                            if (!isThinUiStroke &&
                                !(ignoredOverlaySegments.isNotEmpty() && isNearAnySegmentSq(sx.toFloat(), sy.toFloat(), ignoredOverlaySegments, ignoreOverlayDistSq))
                            ) {
                                ColorMath.rgbToHsv(px, hsvScratch)
                                val isColoredOrDark = hsvScratch[1] >= 0.24f || hsvScratch[2] <= 0.36f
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
                lat += latStep
            }

            // Require real ball body pixels (colored/dark OR wide solid patch), not hollow UI rings
            if (coloredHits >= 2 || nonFeltHits >= 3) {
                consecutiveBlobSteps++
                if (firstBlobPt == null) {
                    firstBlobPt = Pt(sumLatX / max(1, nonFeltHits), sumLatY / max(1, nonFeltHits))
                }
                if (consecutiveBlobSteps >= 2) {
                    // Found target ball front region along the ray! Run precise local circle finder
                    val localCenter = firstBlobPt + dir * (expectedR * 0.85f)
                    val ball = extractLocalBallAt(
                        buffer = buffer,
                        table = table,
                        approxCenter = localCenter,
                        rayOrigin = rayOrigin,
                        rayDir = dir,
                        cueRadius = expectedR,
                        feltHsv = feltHsv,
                        feltLum = feltLum,
                        hsvScratch = hsvScratch
                    )
                    if (ball != null) {
                        return ball
                    }
                }
            } else {
                consecutiveBlobSteps = 0
                firstBlobPt = null
            }
            t += stepT
        }

        // Fallback: if white aim line terminated sharply well inside the table (> 2.6*R from rails),
        // probe a compact ROI immediately around aimTip + dir * expectedR (handles faint/white-reticle covered balls)
        if (suggestedEndPoint != null) {
            val endT = (suggestedEndPoint - rayOrigin).dot(dir)
            if (endT > expectedR * 2.2f && endT < wallDist - expectedR * 1.2f) {
                val probe = suggestedEndPoint + dir * expectedR
                return extractLocalBallAt(
                    buffer = buffer,
                    table = table,
                    approxCenter = probe,
                    rayOrigin = rayOrigin,
                    rayDir = dir,
                    cueRadius = expectedR,
                    feltHsv = feltHsv,
                    feltLum = feltLum,
                    hsvScratch = hsvScratch
                )
            }
        }

        return null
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
        hsvScratch: FloatArray
    ): Ball? {
        val searchR = (cueRadius * 2.6f).roundToInt().coerceAtLeast(18)
        val x0 = (approxCenter.x - searchR).roundToInt().coerceIn(0, buffer.width - 2)
        val y0 = (approxCenter.y - searchR).roundToInt().coerceIn(0, buffer.height - 2)
        val x1 = (approxCenter.x + searchR).roundToInt().coerceIn(x0 + 2, buffer.width)
        val y1 = (approxCenter.y + searchR).roundToInt().coerceIn(y0 + 2, buffer.height)
        val rw = x1 - x0
        val rh = y1 - y0
        if (rw < 10 || rh < 10) return null

        val playableBallBounds = table.bounds.inset(
            table.cushionInsetPx + cueRadius * 0.72f,
            table.cushionInsetPx + cueRadius * 0.72f
        )

        val fgMask = BooleanArray(rw * rh)
        val chromaMask = BooleanArray(rw * rh)
        for (ry in 0 until rh) {
            val y = y0 + ry
            for (rx in 0 until rw) {
                val x = x0 + rx
                if (!table.bounds.contains(Pt(x.toFloat(), y.toFloat()), margin = 1f)) continue
                val px = buffer.getPixel(x, y)
                if (!isFeltPixel(px, table.feltColorArgb, feltHsv, hsvScratch)) {
                    ColorMath.rgbToHsv(px, hsvScratch)
                    val s = hsvScratch[1]
                    val v = hsvScratch[2]
                    val isSameHueDarkShadow = ColorMath.hueDistance(hsvScratch[0], feltHsv[0]) <= 15f &&
                        v < feltHsv[2] * 0.72f && s >= 0.30f
                    if (isSameHueDarkShadow) continue

                    val isLowSatBright = s <= 0.28f && v >= 0.68f
                    val isThinUiStroke = if (isLowSatBright) {
                        val halfW = max(3, (cueRadius * 0.24f).roundToInt())
                        val feltL = isFeltPixel(buffer.getPixel((x - halfW).coerceAtLeast(0), y), table.feltColorArgb, feltHsv, hsvScratch)
                        val feltR = isFeltPixel(buffer.getPixel((x + halfW).coerceAtMost(buffer.width - 1), y), table.feltColorArgb, feltHsv, hsvScratch)
                        val feltU = isFeltPixel(buffer.getPixel(x, (y - halfW).coerceAtLeast(0)), table.feltColorArgb, feltHsv, hsvScratch)
                        val feltD = isFeltPixel(buffer.getPixel(x, (y + halfW).coerceAtMost(buffer.height - 1)), table.feltColorArgb, feltHsv, hsvScratch)
                        (feltL && feltR) || (feltU && feltD)
                    } else {
                        false
                    }
                    if (isThinUiStroke) continue

                    val idx = ry * rw + rx
                    fgMask[idx] = true
                    if (s >= 0.22f || v <= 0.28f) {
                        chromaMask[idx] = true
                    }
                }
            }
        }

        val rCandList = floatArrayOf(cueRadius * 0.94f, cueRadius, cueRadius * 1.04f)
        val cueSafeDist = cueRadius * 1.85f
        val ringAngles = 12
        val cosRing = FloatArray(ringAngles) { i -> kotlin.math.cos(2.0 * PI * i / ringAngles).toFloat() }
        val sinRing = FloatArray(ringAngles) { i -> kotlin.math.sin(2.0 * PI * i / ringAngles).toFloat() }

        fun scoreCandidate(gx: Float, gy: Float, rCand: Float): Float {
            val pt = Pt(gx, gy)
            if (!playableBallBounds.contains(pt)) return -1f
            val fromCue = pt - rayOrigin
            val proj = fromCue.dot(rayDir)
            if (proj < cueSafeDist) return -1f
            val perpDist = abs(fromCue.x * (-rayDir.y) + fromCue.y * rayDir.x)
            if (perpDist > cueRadius * 2.15f) return -1f

            // Verify swept-circle impact exists before scoring
            val hitT = intersectSweptCircle(rayOrigin, rayDir, pt, cueRadius + rCand) ?: return -1f
            if (hitT < cueRadius * 0.4f) return -1f

            val innerR = (rCand * 0.82f)
            val innerRSq = innerR * innerR
            val coreRSq = (rCand * 0.46f) * (rCand * 0.46f)
            val rInt = innerR.roundToInt().coerceAtLeast(3)
            val step = max(1, rInt / 5)

            var innerTotal = 0
            var innerFg = 0
            var innerChroma = 0
            var coreTotal = 0
            var coreFg = 0
            val cxLocal = (gx - x0).roundToInt()
            val cyLocal = (gy - y0).roundToInt()

            for (dy in -rInt..rInt step step) {
                val ry = cyLocal + dy
                if (ry !in 0 until rh) continue
                for (dx in -rInt..rInt step step) {
                    val dSq = (dx * dx + dy * dy).toFloat()
                    if (dSq > innerRSq) continue
                    val rx = cxLocal + dx
                    if (rx !in 0 until rw) continue
                    innerTotal++
                    val idx = ry * rw + rx
                    val isFg = fgMask[idx]
                    if (isFg) innerFg++
                    if (chromaMask[idx]) innerChroma++
                    if (dSq <= coreRSq) {
                        coreTotal++
                        if (isFg) coreFg++
                    }
                }
            }
            if (innerTotal < 6) return -1f
            val fillFrac = innerFg.toFloat() / innerTotal.toFloat()
            if (fillFrac < 0.72f) return -1f
            val coreFillFrac = if (coreTotal > 0) coreFg.toFloat() / coreTotal.toFloat() else fillFrac
            if (coreFillFrac < 0.65f) return -1f
            val chromaFrac = innerChroma.toFloat() / innerTotal.toFloat()
            if (chromaFrac < 0.28f) return -1f

            // Outer ring felt check at 1.24 * rCand centers circle tightly inside surrounding felt
            val outerRingR = rCand * 1.24f
            var outerFelt = 0
            var outerSamples = 0
            for (i in 0 until ringAngles) {
                val sx = (gx + cosRing[i] * outerRingR).roundToInt()
                val sy = (gy + sinRing[i] * outerRingR).roundToInt()
                if (sx !in 2 until (buffer.width - 2) || sy !in 2 until (buffer.height - 2)) continue
                outerSamples++
                val rx = sx - x0
                val ry = sy - y0
                val isFelt = if (rx in 0 until rw && ry in 0 until rh) {
                    !fgMask[ry * rw + rx]
                } else {
                    isFeltPixel(buffer.getPixel(sx, sy), table.feltColorArgb, feltHsv, hsvScratch)
                }
                if (isFelt) outerFelt++
            }
            val feltSurround = if (outerSamples > 0) outerFelt.toFloat() / outerSamples.toFloat() else 0.5f
            if (feltSurround < 0.55f) return -1f

            val sizePref = 1f - abs(rCand - cueRadius) / max(3f, cueRadius)
            val alignPref = 1f - (perpDist / (cueRadius * 2.2f)).coerceIn(0f, 1f)
            return fillFrac * 3.0f + chromaFrac * 1.5f + feltSurround * 2.4f + sizePref * 1.2f + alignPref * 0.4f - (proj * 0.002f)
        }

        var bestCx = -1f
        var bestCy = -1f
        var bestR = cueRadius
        var bestScore = -1f

        val margin = max(4, (cueRadius * 0.65f).roundToInt())
        for (ry in margin until (rh - margin) step 2) {
            for (rx in margin until (rw - margin) step 2) {
                if (!fgMask[ry * rw + rx]) continue
                val gx = (x0 + rx).toFloat()
                val gy = (y0 + ry).toFloat()
                for (rCand in rCandList) {
                    val sc = scoreCandidate(gx, gy, rCand)
                    if (sc > bestScore) {
                        bestScore = sc
                        bestCx = gx
                        bestCy = gy
                        bestR = rCand
                    }
                }
            }
        }

        if (bestCx < 0f) return null

        // Sub-2px fine refinement around coarse center peak
        var refinedX = bestCx
        var refinedY = bestCy
        for (dy in -2..2) {
            for (dx in -2..2) {
                val tx = bestCx + dx
                val ty = bestCy + dy
                val sc = scoreCandidate(tx, ty, bestR)
                if (sc > bestScore) {
                    bestScore = sc
                    refinedX = tx
                    refinedY = ty
                }
            }
        }

        val center = Pt(refinedX, refinedY)
        val radius = bestR.coerceIn(cueRadius * 0.88f, cueRadius * 1.12f)

        // Verify swept-circle impact actually exists along rayOrigin -> rayDir
        val hitT = intersectSweptCircle(rayOrigin, rayDir, center, cueRadius + radius) ?: return null
        if (hitT < cueRadius * 0.5f) return null

        val accentColor = sampleRepresentativeColor(buffer, center, radius, table.feltColorArgb, feltHsv, hsvScratch)
        return Ball(
            id = 999,
            center = center,
            radius = radius,
            type = BallType.SOLID,
            displayColorArgb = accentColor,
            colorName = "Target",
            label = "TARGET",
            detectionConfidence = 0.92f
        )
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

    private fun distanceToBounds(origin: Pt, dir: Pt, bounds: RectBounds): Float {
        var bestT = Float.MAX_VALUE
        if (abs(dir.x) > 1e-5f) {
            val tL = (bounds.left - origin.x) / dir.x
            if (tL > 0.5f && tL < bestT) bestT = tL
            val tR = (bounds.right - origin.x) / dir.x
            if (tR > 0.5f && tR < bestT) bestT = tR
        }
        if (abs(dir.y) > 1e-5f) {
            val tT = (bounds.top - origin.y) / dir.y
            if (tT > 0.5f && tT < bestT) bestT = tT
            val tB = (bounds.bottom - origin.y) / dir.y
            if (tB > 0.5f && tB < bestT) bestT = tB
        }
        return bestT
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

    private fun isFeltPixel(px: Int, feltArgb: Int, feltHsv: FloatArray, scratch: FloatArray): Boolean {
        ColorMath.rgbToHsv(px, scratch)
        if (scratch[1] < 0.14f || scratch[2] < 0.14f) return false
        val feltLum = max(0.06f, ColorMath.luminance(feltArgb))
        val lumRatio = ColorMath.luminance(px) / feltLum
        return ColorMath.hueDistance(scratch[0], feltHsv[0]) <= 15f &&
            abs(scratch[1] - feltHsv[1]) <= 0.36f &&
            abs(scratch[2] - feltHsv[2]) <= 0.36f &&
            lumRatio in 0.35f..1.75f &&
            ColorMath.rgbDistance(px, feltArgb) <= 130f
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
            // Keep region around the actual target ball unmasked so a real stationary ball is never skipped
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
}
