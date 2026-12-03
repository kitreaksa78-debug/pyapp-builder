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
        suggestedEndPoint: Pt? = null
    ): Ball? {
        val dir = rayDir.normalized()
        if (dir.length() < 1e-4f || !table.isValid) return null

        val bounds = table.bounds
        val minDim = min(bounds.width, bounds.height)
        val expectedR = cueRadius.coerceIn(6f, minDim * 0.06f)
        val cueBounds = bounds.inset(expectedR * 0.90f, expectedR * 0.90f)

        val wallDist = distanceToBounds(rayOrigin, dir, cueBounds)
        if (wallDist <= expectedR * 1.8f) return null

        val feltHsv = floatArrayOf(table.feltHue, table.feltSaturation, table.feltValue)
        val feltLum = ColorMath.luminance(table.feltColorArgb)
        val hsvScratch = FloatArray(3)
        val perp = Pt(-dir.y, dir.x)

        // Scan along the aiming ray from just past cue ball edge out to wallDist.
        // We scan a narrow swept corridor (+/- 1.65*R perpendicular to rayDir) so glancing cut shots are caught.
        val startT = expectedR * 2.15f
        val endT = wallDist + expectedR * 0.4f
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
                            // Ignore isolated crisp thin white aiming-line pixels when inside center lane,
                            // while keeping colored/black/stripe ball body pixels!
                            val isThinWhite = abs(lat) <= expectedR * 0.45f &&
                                hsvScratch[1] <= 0.28f && hsvScratch[2] >= 0.72f
                            if (!isThinWhite) {
                                nonFeltHits++
                                if (hsvScratch[1] >= 0.26f || hsvScratch[2] <= 0.25f) {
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

            // If a cluster of non-felt (ball body) pixels spans across adjacent corridor steps
            if (nonFeltHits >= 2 || coloredHits >= 2) {
                consecutiveBlobSteps++
                if (firstBlobPt == null) {
                    firstBlobPt = Pt(sumLatX / max(1, nonFeltHits), sumLatY / max(1, nonFeltHits))
                }
                if (consecutiveBlobSteps >= 2) {
                    // Found target ball front region along the ray! Run precise local circle finder
                    val localCenter = firstBlobPt + dir * (expectedR * 0.75f)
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
        val searchR = (cueRadius * 2.4f).roundToInt().coerceAtLeast(16)
        val x0 = (approxCenter.x - searchR).roundToInt().coerceIn(0, buffer.width - 2)
        val y0 = (approxCenter.y - searchR).roundToInt().coerceIn(0, buffer.height - 2)
        val x1 = (approxCenter.x + searchR).roundToInt().coerceIn(x0 + 2, buffer.width)
        val y1 = (approxCenter.y + searchR).roundToInt().coerceIn(y0 + 2, buffer.height)
        val rw = x1 - x0
        val rh = y1 - y0
        if (rw < 10 || rh < 10) return null

        val fgMask = BooleanArray(rw * rh)
        for (ry in 0 until rh) {
            val y = y0 + ry
            for (rx in 0 until rw) {
                val x = x0 + rx
                if (!table.bounds.contains(Pt(x.toFloat(), y.toFloat()), margin = 1f)) continue
                val px = buffer.getPixel(x, y)
                if (!isFeltPixel(px, table.feltColorArgb, feltHsv, hsvScratch)) {
                    fgMask[ry * rw + rx] = true
                }
            }
        }

        // Compute distance clearance at every pixel inside local ROI to locate exact ball center peak
        val maxClearance = (cueRadius * 1.45f).roundToInt().coerceAtLeast(4)
        val minClearance = max(3, (cueRadius * 0.62f).roundToInt())

        var bestCx = -1f
        var bestCy = -1f
        var bestClearR = 0
        var bestScore = -1f

        val cueSafeDist = cueRadius * 1.85f
        for (ry in 2 until (rh - 2) step 2) {
            for (rx in 2 until (rw - 2) step 2) {
                val idx = ry * rw + rx
                if (!fgMask[idx]) continue

                var r = 1
                while (r <= maxClearance) {
                    if (rx - r < 0 || rx + r >= rw || ry - r < 0 || ry + r >= rh) break
                    val diag = max(1, (r * 0.707f).roundToInt())
                    val hitsBg = !fgMask[ry * rw + (rx - r)] ||
                        !fgMask[ry * rw + (rx + r)] ||
                        !fgMask[(ry - r) * rw + rx] ||
                        !fgMask[(ry + r) * rw + rx] ||
                        !fgMask[(ry - diag) * rw + (rx - diag)] ||
                        !fgMask[(ry - diag) * rw + (rx + diag)] ||
                        !fgMask[(ry + diag) * rw + (rx - diag)] ||
                        !fgMask[(ry + diag) * rw + (rx + diag)]
                    if (hitsBg) break
                    r++
                }

                if (r < minClearance) continue
                val gx = (x0 + rx).toFloat()
                val gy = (y0 + ry).toFloat()
                val pt = Pt(gx, gy)
                val fromCue = pt - rayOrigin
                val proj = fromCue.dot(rayDir)
                if (proj < cueSafeDist) continue
                val perpDist = abs(fromCue.x * (-rayDir.y) + fromCue.y * rayDir.x)
                if (perpDist > cueRadius * 2.05f) continue

                // Prefer true circular clearance near expected cueRadius AND earliest hit along ray
                val sizeScore = 1f - (abs(r - cueRadius) / max(4f, cueRadius)).coerceIn(0f, 1f)
                val alignScore = 1f - (perpDist / (cueRadius * 2.1f)).coerceIn(0f, 1f)
                val score = r * 0.55f + sizeScore * 6f + alignScore * 3f - (proj * 0.01f)
                if (score > bestScore) {
                    bestScore = score
                    bestCx = gx
                    bestCy = gy
                    bestClearR = r
                }
            }
        }

        if (bestCx < 0f) return null

        val center = Pt(bestCx, bestCy)
        val radius = bestClearR.toFloat().coerceIn(cueRadius * 0.75f, cueRadius * 1.30f)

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
            detectionConfidence = 0.90f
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
}
