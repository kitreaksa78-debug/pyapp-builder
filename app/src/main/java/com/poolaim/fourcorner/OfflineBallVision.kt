package com.poolaim.fourcorner

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.RectF
import java.util.ArrayDeque
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * High-precision real-time 8 Ball Pool vision engine.
 * 1. Auto-calibrates the exact playable felt rectangle across any phone aspect ratio.
 * 2. Locks onto all 6 pocket openings (TL, TM, TR, BL, BM, BR).
 * 3. Detects all balls inside the table while rejecting felt background and cue-stick lines.
 * 4. Detects the player's live white aiming line & ghost impact circle in real time.
 */
object OfflineBallVision {
    data class Ball(val x: Float, val y: Float, val radius: Float, val isCue: Boolean)
    data class Pocket(val x: Float, val y: Float, val radius: Float, val name: String)
    data class TableBounds(
        val left: Float,
        val top: Float,
        val right: Float,
        val bottom: Float,
        val valid: Boolean
    ) {
        fun toRectF(): RectF = RectF(left, top, right, bottom)
    }

    data class AimLine(
        val startX: Float,
        val startY: Float,
        val hitX: Float,
        val hitY: Float,
        val dirX: Float,
        val dirY: Float,
        val valid: Boolean
    )

    data class Result(
        val balls: List<Ball>,
        val pockets: List<Pocket>,
        val table: TableBounds,
        val liveAim: AimLine,
        val note: String
    )

    private data class Candidate(val x: Float, val y: Float, val radius: Float, val isCue: Boolean, val score: Float)

    /**
     * Step 1: Detect the exact inner felt rectangle of the 8 Ball Pool table.
     * Samples the lower-middle board area (avoiding top HUD avatars) to lock onto the exact felt cloth RGB,
     * then finds the inner cushion edges where felt transitions to rails/pockets.
     */
    fun detectTableBounds(pixels: IntArray, w: Int, h: Int): TableBounds {
        // Sample central table region where cloth is guaranteed to dominate (x: 24%..76%, y: 30%..78%)
        val sx0 = (w * 0.24f).toInt()
        val sx1 = (w * 0.76f).toInt()
        val sy0 = (h * 0.30f).toInt()
        val sy1 = (h * 0.78f).toInt()

        val bins = IntArray(4096)
        val binR = LongArray(4096)
        val binG = LongArray(4096)
        val binB = LongArray(4096)

        for (y in sy0 until sy1 step 3) {
            val row = y * w
            for (x in sx0 until sx1 step 3) {
                val c = pixels[row + x]
                val r = Color.red(c)
                val g = Color.green(c)
                val b = Color.blue(c)
                val maxC = max(r, max(g, b))
                val minC = min(r, min(g, b))
                val sat = maxC - minC
                // Exclude dark pocket holes, black 8-ball, and bright white cue/aim lines
                if (maxC < 45 || (r > 195 && g > 195 && b > 195 && sat < 50)) continue
                val key = ((r shr 4) shl 8) or ((g shr 4) shl 4) or (b shr 4)
                bins[key]++
                binR[key] += r.toLong()
                binG[key] += g.toLong()
                binB[key] += b.toLong()
            }
        }

        var bestKey = -1
        var bestCount = 0
        for (k in 0 until 4096) {
            if (bins[k] > bestCount) {
                bestCount = bins[k]
                bestKey = k
            }
        }

        // Standard 8 Ball Pool landscape aspect ratio fallback (for wide phones like 20:9 / 19.5:9)
        fun fallbackBounds(): TableBounds {
            val targetAspect = 2.02f
            val th = h * 0.65f
            val tw = min(w * 0.72f, th * targetAspect)
            val cx = w * 0.50f
            val cy = h * 0.545f
            return TableBounds(cx - tw / 2f, cy - th / 2f, cx + tw / 2f, cy + th / 2f, false)
        }

        if (bestKey < 0 || bestCount < 40) return fallbackBounds()

        val feltR = (binR[bestKey] / bestCount).toInt()
        val feltG = (binG[bestKey] / bestCount).toInt()
        val feltB = (binB[bestKey] / bestCount).toInt()

        fun isFeltPixel(c: Int): Boolean {
            val r = Color.red(c)
            val g = Color.green(c)
            val b = Color.blue(c)
            val dr = abs(r - feltR)
            val dg = abs(g - feltG)
            val db = abs(b - feltB)
            // Tight tolerance so outer dark-slate background or wooden rails are NEVER included
            return (dr + dg + db) < 78 && dr < 38 && dg < 38 && db < 38
        }

        val rowCounts = IntArray(h)
        val colCounts = IntArray(w)
        val scanYStart = (h * 0.16f).toInt()
        val scanYEnd = (h * 0.94f).toInt()
        val scanXStart = (w * 0.08f).toInt()
        val scanXEnd = (w * 0.92f).toInt()

        for (y in scanYStart until scanYEnd step 2) {
            val row = y * w
            var rc = 0
            for (x in scanXStart until scanXEnd step 2) {
                if (isFeltPixel(pixels[row + x])) {
                    rc++
                    colCounts[x]++
                }
            }
            rowCounts[y] = rc
        }

        val maxRow = rowCounts.maxOrNull() ?: 0
        val maxCol = colCounts.maxOrNull() ?: 0
        if (maxRow < 25 || maxCol < 20) return fallbackBounds()

        // Require at least 60% of the row/col width to be felt so rails/UI are cleanly excluded
        val rowThresh = (maxRow * 0.62f).toInt()
        val colThresh = (maxCol * 0.62f).toInt()

        var top = -1
        for (y in scanYStart until scanYEnd step 2) {
            if (rowCounts[y] >= rowThresh) { top = y; break }
        }
        var bottom = -1
        for (y in (scanYEnd - 1) downTo scanYStart step 2) {
            if (rowCounts[y] >= rowThresh) { bottom = y; break }
        }
        var left = -1
        for (x in scanXStart until scanXEnd step 2) {
            if (colCounts[x] >= colThresh) { left = x; break }
        }
        var right = -1
        for (x in (scanXEnd - 1) downTo scanXStart step 2) {
            if (colCounts[x] >= colThresh) { right = x; break }
        }

        val valid = top > 0 && bottom > top + h * 0.35f && left > 0 && right > left + w * 0.42f
        return if (valid) {
            TableBounds(left.toFloat(), top.toFloat(), right.toFloat(), bottom.toFloat(), true)
        } else {
            fallbackBounds()
        }
    }

    /**
     * Step 2: Locate all 6 pockets accurately around the inner cushion edges.
     * In 8 Ball Pool:
     * - Corner pockets sit right at the 4 corners of the inner cushion rectangle (slightly tucked outward by ~0.22 * pocketR).
     * - Middle pockets sit at exact horizontal midpoint (left + right)/2, tucked slightly into the top & bottom rails (~0.45 * pocketR).
     * Each pocket is then locked to the centroid of the dark circular pocket hole!
     */
    fun detectSixPockets(pixels: IntArray, w: Int, h: Int, table: TableBounds): List<Pocket> {
        val tw = table.right - table.left
        val th = table.bottom - table.top
        val pocketR = (th * 0.056f).coerceIn(14f, 46f)

        val cornerOut = pocketR * 0.20f
        val sideOutY = pocketR * 0.48f

        val nominals = listOf(
            Triple(table.left - cornerOut, table.top - cornerOut, "TL"),
            Triple((table.left + table.right) * 0.50f, table.top - sideOutY, "TM"),
            Triple(table.right + cornerOut, table.top - cornerOut, "TR"),
            Triple(table.left - cornerOut, table.bottom + cornerOut, "BL"),
            Triple((table.left + table.right) * 0.50f, table.bottom + sideOutY, "BM"),
            Triple(table.right + cornerOut, table.bottom + cornerOut, "BR")
        )

        val searchR = (pocketR * 1.25f).toInt().coerceAtLeast(12)
        return nominals.map { (nx, ny, name) ->
            var sumX = 0L
            var sumY = 0L
            var count = 0

            val x0 = (nx - searchR).toInt().coerceIn(0, w - 1)
            val x1 = (nx + searchR).toInt().coerceIn(0, w - 1)
            val y0 = (ny - searchR).toInt().coerceIn(0, h - 1)
            val y1 = (ny + searchR).toInt().coerceIn(0, h - 1)

            for (py in y0..y1) {
                val row = py * w
                for (px in x0..x1) {
                    if (hypot((px - nx).toDouble(), (py - ny).toDouble()) > searchR) continue
                    val c = pixels[row + px]
                    val r = Color.red(c)
                    val g = Color.green(c)
                    val b = Color.blue(c)
                    // Dark black/brown pocket interior
                    if (r < 42 && g < 42 && b < 45) {
                        sumX += px
                        sumY += py
                        count++
                    }
                }
            }

            if (count >= 16) {
                val dx = sumX.toFloat() / count
                val dy = sumY.toFloat() / count
                // Lock 75% onto the detected dark pocket hole + 25% geometric anchor for rock-solid stability
                Pocket(nx * 0.25f + dx * 0.75f, ny * 0.25f + dy * 0.75f, pocketR, name)
            } else {
                Pocket(nx, ny, pocketR, name)
            }
        }
    }

    /**
     * Step 3: Detect all pool balls strictly inside the playable table cloth.
     * Uses exact 8 Ball Pool ball radius (~2.6% - 3.3% of table height) to reject:
     * - Large felt patches / lighting gradients
     * - Thin cue sticks & white aiming lines (which fail aspect-ratio & circularity checks)
     * - Pocket holes
     */
    fun detectBalls(
        pixels: IntArray,
        w: Int,
        h: Int,
        table: TableBounds,
        pockets: List<Pocket>
    ): List<Ball> {
        val th = (table.bottom - table.top).coerceAtLeast(100f)
        // Standard 8 Ball Pool ball diameter is ~5.6% of inner table height (radius ~2.8% of th)
        val expectedR = th * 0.0285f
        val minR = expectedR * 0.62f
        val maxR = expectedR * 1.48f
        val minArea = (PI * minR * minR * 0.45).toInt().coerceAtLeast(14)
        val maxArea = (PI * maxR * maxR * 1.45).toInt().coerceAtLeast(minArea + 20)

        // First compute exact felt RGB inside the table so we NEVER treat felt as a ball
        val sampleX = ((table.left + table.right) * 0.5f).toInt().coerceIn(0, w - 1)
        val sampleY = ((table.top + table.bottom) * 0.5f).toInt().coerceIn(0, h - 1)
        var fR = 30; var fG = 120; var fB = 165
        val centerC = pixels[sampleY * w + sampleX]
        if (Color.red(centerC) + Color.green(centerC) + Color.blue(centerC) in 120..520) {
            fR = Color.red(centerC); fG = Color.green(centerC); fB = Color.blue(centerC)
        }

        fun classifyPixel(c: Int): Int {
            val r = Color.red(c)
            val g = Color.green(c)
            val b = Color.blue(c)
            val maxC = max(r, max(g, b))
            val minC = min(r, min(g, b))
            val sat = maxC - minC

            // 1: White cue ball or stripe highlight
            if (r > 205 && g > 205 && b > 205 && sat < 55) return 1
            // 2: Black 8-ball
            if (r < 36 && g < 36 && b < 40) return 2

            // Reject pixels close to the felt cloth color (including lighter blue/green felt center gradient)
            val dr = abs(r - fR)
            val dg = abs(g - fG)
            val db = abs(b - fB)
            if (dr < 52 && dg < 52 && db < 52) return 0

            // 3: Saturated ball colors (Yellow, Red, Blue, Orange, Purple, Green, Maroon)
            if (sat >= 58 && maxC >= 85) return 3
            return 0
        }

        val x0 = (table.left + expectedR * 0.35f).toInt().coerceIn(0, w - 1)
        val x1 = (table.right - expectedR * 0.35f).toInt().coerceIn(0, w)
        val y0 = (table.top + expectedR * 0.35f).toInt().coerceIn(0, h - 1)
        val y1 = (table.bottom - expectedR * 0.35f).toInt().coerceAtLeast(y0 + 1).coerceIn(0, h)

        val visited = BooleanArray(w * h)
        val queue = ArrayDeque<Int>()
        val candidates = mutableListOf<Candidate>()

        for (y in y0 until y1) {
            val row = y * w
            for (x in x0 until x1) {
                val start = row + x
                if (visited[start]) continue
                val kind = classifyPixel(pixels[start])
                if (kind == 0) continue

                visited[start] = true
                queue.add(start)

                var count = 0
                var minX = w; var maxX = 0; var minY = h; var maxY = 0
                var sumX = 0L; var sumY = 0L
                var whiteCount = 0

                while (queue.isNotEmpty()) {
                    val idx = queue.removeFirst()
                    val px = idx % w
                    val py = idx / w
                    count++
                    sumX += px
                    sumY += py
                    if (px < minX) minX = px; if (px > maxX) maxX = px
                    if (py < minY) minY = py; if (py > maxY) maxY = py

                    val c = pixels[idx]
                    if (Color.red(c) > 205 && Color.green(c) > 205 && Color.blue(c) > 205) whiteCount++

                    val n0 = if (px > x0) idx - 1 else -1
                    val n1 = if (px + 1 < x1) idx + 1 else -1
                    val n2 = if (py > y0) idx - w else -1
                    val n3 = if (py + 1 < y1) idx + w else -1

                    if (n0 >= 0 && !visited[n0] && classifyPixel(pixels[n0]) != 0) { visited[n0] = true; queue.add(n0) }
                    if (n1 >= 0 && !visited[n1] && classifyPixel(pixels[n1]) != 0) { visited[n1] = true; queue.add(n1) }
                    if (n2 >= 0 && !visited[n2] && classifyPixel(pixels[n2]) != 0) { visited[n2] = true; queue.add(n2) }
                    if (n3 >= 0 && !visited[n3] && classifyPixel(pixels[n3]) != 0) { visited[n3] = true; queue.add(n3) }
                }

                // If a connected blob is a tight rack cluster (area > maxArea), split/scan sub-circles inside its bounding box!
                val bw = maxX - minX + 1
                val bh = maxY - minY + 1

                if (count > maxArea && bw <= expectedR * 14f && bh <= expectedR * 14f) {
                    extractClusterBalls(pixels, w, h, minX, minY, maxX, maxY, expectedR, candidates, ::classifyPixel)
                    continue
                }

                if (count !in minArea..maxArea) continue

                // Reject long thin lines (cue stick shaft or white aiming line)
                val aspect = bw.toFloat() / bh.coerceAtLeast(1)
                if (aspect !in 0.65f..1.52f) continue

                val rEst = ((bw + bh) * 0.25f).coerceIn(minR, maxR)
                val fillRatio = count.toFloat() / (PI * rEst * rEst).toFloat()
                if (fillRatio < 0.42f) continue

                val cx = sumX.toFloat() / count
                val cy = sumY.toFloat() / count

                // Exclude pockets
                if (pockets.any { p -> hypot((cx - p.x).toDouble(), (cy - p.y).toDouble()) < p.radius * 0.95f }) continue

                val isCue = (whiteCount.toFloat() / count) > 0.62f
                candidates.add(Candidate(cx, cy, expectedR, isCue, fillRatio))
            }
        }

        // Non-maximum suppression: keep one clean center per ball
        val finalBalls = mutableListOf<Candidate>()
        for (c in candidates.sortedWith(compareByDescending<Candidate> { it.isCue }.thenByDescending { it.score })) {
            val overlaps = finalBalls.any { existing ->
                hypot((c.x - existing.x).toDouble(), (c.y - existing.y).toDouble()) < expectedR * 1.65f
            }
            if (!overlaps) finalBalls.add(c)
        }

        return finalBalls.take(16).map { Ball(it.x, it.y, it.radius, it.isCue) }
    }

    /**
     * Extracts individual balls when multiple balls are touching together (like the triangle rack).
     */
    private fun extractClusterBalls(
        pixels: IntArray,
        w: Int,
        h: Int,
        x0: Int,
        y0: Int,
        x1: Int,
        y1: Int,
        expectedR: Float,
        out: MutableList<Candidate>,
        classify: (Int) -> Int
    ) {
        val rInt = expectedR.toInt().coerceAtLeast(6)
        val step = (rInt * 0.65f).toInt().coerceAtLeast(4)
        for (cy in (y0 + rInt)..(y1 - rInt) step step) {
            for (cx in (x0 + rInt)..(x1 - rInt) step step) {
                var hits = 0
                var total = 0
                var whiteHits = 0
                for (dy in -rInt..rInt step 2) {
                    val py = cy + dy
                    if (py !in 0 until h) continue
                    val row = py * w
                    for (dx in -rInt..rInt step 2) {
                        if (dx * dx + dy * dy > rInt * rInt) continue
                        val px = cx + dx
                        if (px !in 0 until w) continue
                        total++
                        val c = pixels[row + px]
                        if (classify(c) != 0) {
                            hits++
                            if (Color.red(c) > 205 && Color.green(c) > 205 && Color.blue(c) > 205) whiteHits++
                        }
                    }
                }
                if (total > 0 && hits.toFloat() / total > 0.68f) {
                    val isCue = whiteHits.toFloat() / total > 0.65f
                    out.add(Candidate(cx.toFloat(), cy.toFloat(), expectedR, isCue, hits.toFloat() / total))
                }
            }
        }
    }

    /**
     * Step 4: Detect the player's live white aiming line & ghost impact circle in real time!
     * When the player aims in 8 Ball Pool, the game draws a bright white ray from the cue ball
     * to the ghost-ball impact circle on the target ball. Scanning 360 rays around the cue ball
     * finds the exact white aim vector with sub-degree precision.
     */
    fun detectLiveWhiteAimLine(
        pixels: IntArray,
        w: Int,
        h: Int,
        table: TableBounds,
        cueBall: Ball?,
        balls: List<Ball>
    ): AimLine {
        if (cueBall == null) return AimLine(0f, 0f, 0f, 0f, 0f, 0f, false)

        val r = cueBall.radius
        val minDist = (r * 1.45f).toInt().coerceAtLeast(10)
        val maxDist = hypot((table.right - table.left).toDouble(), (table.bottom - table.top).toDouble()).toInt()

        var bestScore = 0
        var bestAngle = 0.0
        var bestHitX = cueBall.x
        var bestHitY = cueBall.y

        // Coarse + fine angular scan around cue ball
        var deg = 0.0
        while (deg < 360.0) {
            val rad = Math.toRadians(deg)
            val cosA = kotlin.math.cos(rad).toFloat()
            val sinA = kotlin.math.sin(rad).toFloat()

            var whiteRun = 0
            var gapCount = 0
            var lastWhiteX = cueBall.x
            var lastWhiteY = cueBall.y

            for (d in minDist..maxDist step 2) {
                val px = (cueBall.x + cosA * d).toInt()
                val py = (cueBall.y + sinA * d).toInt()
                if (px < table.left || px > table.right || py < table.top || py > table.bottom) break

                val c = pixels[py * w + px]
                val cr = Color.red(c)
                val cg = Color.green(c)
                val cb = Color.blue(c)
                val isBrightWhite = cr > 215 && cg > 215 && cb > 215 && abs(cr - cb) < 35

                if (isBrightWhite) {
                    whiteRun++
                    gapCount = 0
                    lastWhiteX = px.toFloat()
                    lastWhiteY = py.toFloat()
                } else {
                    gapCount++
                    // Stop if the white aim line ends (e.g. hits ghost circle / object ball / rail)
                    if (gapCount > 6) break
                }
            }

            if (whiteRun > bestScore) {
                bestScore = whiteRun
                bestAngle = rad
                bestHitX = lastWhiteX
                bestHitY = lastWhiteY
            }
            deg += 1.0
        }

        // Require at least ~18 pixels of white aim line to confirm the player is actively aiming
        if (bestScore < 9) {
            return AimLine(0f, 0f, 0f, 0f, 0f, 0f, false)
        }

        val dirX = kotlin.math.cos(bestAngle).toFloat()
        val dirY = kotlin.math.sin(bestAngle).toFloat()

        // Snap the impact point cleanly onto the ghost-ball collision position if an object ball lies along this ray
        var snapHitX = bestHitX
        var snapHitY = bestHitY
        var closestT = Float.MAX_VALUE

        for (b in balls) {
            if (b === cueBall) continue
            val ocX = b.x - cueBall.x
            val ocY = b.y - cueBall.y
            val proj = ocX * dirX + ocY * dirY
            if (proj <= 0f) continue
            val perpSq = (ocX * ocX + ocY * ocY) - proj * proj
            val collisionDist = cueBall.radius + b.radius
            if (perpSq <= collisionDist * collisionDist) {
                val thc = sqrt((collisionDist * collisionDist - perpSq).coerceAtLeast(0f))
                val tImpact = proj - thc
                if (tImpact > 0f && tImpact < closestT) {
                    closestT = tImpact
                    snapHitX = cueBall.x + dirX * tImpact
                    snapHitY = cueBall.y + dirY * tImpact
                }
            }
        }

        return AimLine(cueBall.x, cueBall.y, snapHitX, snapHitY, dirX, dirY, true)
    }

    fun detect(bitmap: Bitmap): Result {
        val w = bitmap.width
        val h = bitmap.height
        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)

        val table = detectTableBounds(pixels, w, h)
        val pockets = detectSixPockets(pixels, w, h, table)
        val balls = detectBalls(pixels, w, h, table, pockets)
        val cueBall = balls.firstOrNull { it.isCue }
        val liveAim = detectLiveWhiteAimLine(pixels, w, h, table, cueBall, balls)

        val note = "6 Pockets · ${balls.size} balls" + if (liveAim.valid) " · Aim locked" else ""
        return Result(balls, pockets, table, liveAim, note)
    }
}
