package com.poolaim.fourcorner

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.RectF
import java.util.ArrayDeque
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Real-time 8 Ball Pool vision engine (v13):
 * 1. Detects all 6 pocket holes (TL, TM, TR, BL, BM, BR) directly on the live game frame.
 * 2. Uses the 6 detected pocket positions & scale to calibrate and lock the exact playable table rectangle.
 * 3. Detects balls inside the calibrated table while avoiding pockets, rails, and UI.
 * 4. Tracks the live white aim line & ghost impact point.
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

    private fun isDarkPocketHole(c: Int): Boolean {
        val r = Color.red(c)
        val g = Color.green(c)
        val b = Color.blue(c)
        val maxC = max(r, max(g, b))
        val sat = maxC - min(r, min(g, b))
        return maxC < 44 && sat < 26
    }

    /**
     * Step 1A: Estimate baseline table geometry for scanning pockets across screen sizes.
     */
    private fun estimateBaselineTable(pixels: IntArray, w: Int, h: Int): TableBounds {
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
            return (dr + dg + db) < 82 && dr < 40 && dg < 40 && db < 40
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
     * Step 1B: Detect all 6 pockets (TL, TM, TR, BL, BM, BR) directly on the live game frame,
     * measuring dark pocket hole centroids and pocket radius to calibrate the game scale.
     */
    fun detectSixPockets(pixels: IntArray, w: Int, h: Int, baseline: TableBounds): Pair<List<Pocket>, Int> {
        val th = (baseline.bottom - baseline.top).coerceAtLeast(100f)
        val pocketR = (th * 0.056f).coerceIn(14f, 48f)
        val cornerOut = pocketR * 0.20f
        val sideOutY = pocketR * 0.48f

        val nominals = listOf(
            Triple(baseline.left - cornerOut, baseline.top - cornerOut, "TL"),
            Triple((baseline.left + baseline.right) * 0.50f, baseline.top - sideOutY, "TM"),
            Triple(baseline.right + cornerOut, baseline.top - cornerOut, "TR"),
            Triple(baseline.left - cornerOut, baseline.bottom + cornerOut, "BL"),
            Triple((baseline.left + baseline.right) * 0.50f, baseline.bottom + sideOutY, "BM"),
            Triple(baseline.right + cornerOut, baseline.bottom + cornerOut, "BR")
        )

        val searchR = (pocketR * 1.45f).toInt().coerceAtLeast(14)
        var lockedCount = 0

        val pockets = nominals.map { (nx, ny, name) ->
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
                    if (hypot((px - nx).toDouble(), (py - ny).toDouble()) > searchR.toDouble()) continue
                    if (isDarkPocketHole(pixels[row + px])) {
                        sumX += px.toLong()
                        sumY += py.toLong()
                        count++
                    }
                }
            }

            if (count >= 12) {
                lockedCount++
                val dx = sumX.toFloat() / count.toFloat()
                val dy = sumY.toFloat() / count.toFloat()
                Pocket(nx * 0.20f + dx * 0.80f, ny * 0.20f + dy * 0.80f, pocketR, name)
            } else {
                Pocket(nx, ny, pocketR, name)
            }
        }
        return Pair(pockets, lockedCount)
    }

    /**
     * Step 2: Calibrate/refine the playable table dimensions directly from the 6 detected pockets
     * combined with the felt scan so table size adapts accurately to the active game screen.
     */
    fun calibrateTableFromPockets(baseline: TableBounds, pockets: List<Pocket>, lockedPockets: Int): TableBounds {
        if (pockets.size < 6) return baseline
        val tl = pockets[0]
        val tm = pockets[1]
        val tr = pockets[2]
        val bl = pockets[3]
        val bm = pockets[4]
        val br = pockets[5]

        val avgPocketR = pockets.map { it.radius }.average().toFloat().coerceAtLeast(10f)
        val cornerOffset = avgPocketR * 0.20f
        val sideOffsetY = avgPocketR * 0.48f

        val pLeft = ((tl.x + bl.x) * 0.5f) + cornerOffset
        val pRight = ((tr.x + br.x) * 0.5f) - cornerOffset
        val pTop = (((tl.y + tr.y) * 0.5f) + cornerOffset + (tm.y + sideOffsetY)) * 0.5f
        val pBottom = (((bl.y + br.y) * 0.5f) - cornerOffset + (bm.y - sideOffsetY)) * 0.5f

        if (pRight <= pLeft + 60f || pBottom <= pTop + 40f) return baseline

        val pocketWeight = when {
            lockedPockets >= 4 -> 0.75f
            lockedPockets >= 2 -> 0.50f
            else -> 0.25f
        }
        val feltWeight = 1.0f - pocketWeight

        return TableBounds(
            left = baseline.left * feltWeight + pLeft * pocketWeight,
            top = baseline.top * feltWeight + pTop * pocketWeight,
            right = baseline.right * feltWeight + pRight * pocketWeight,
            bottom = baseline.bottom * feltWeight + pBottom * pocketWeight,
            valid = baseline.valid || lockedPockets >= 3
        )
    }

    /**
     * Step 3: Detect balls inside the calibrated table bounds.
     */
    fun detectBalls(
        pixels: IntArray,
        w: Int,
        h: Int,
        table: TableBounds,
        pockets: List<Pocket>
    ): List<Ball> {
        val th = (table.bottom - table.top).coerceAtLeast(100f)
        val expectedR = th * 0.0285f
        val minR = expectedR * 0.62f
        val maxR = expectedR * 1.48f
        val minArea = (PI * minR * minR * 0.45).toInt().coerceAtLeast(14)
        val maxArea = (PI * maxR * maxR * 1.45).toInt().coerceAtLeast(minArea + 20)

        val sampleX = ((table.left + table.right) * 0.5f).toInt().coerceIn(0, w - 1)
        val sampleY = ((table.top + table.bottom) * 0.5f).toInt().coerceIn(0, h - 1)
        var fR = 30
        var fG = 120
        var fB = 165
        val centerC = pixels[sampleY * w + sampleX]
        val sumRgb = Color.red(centerC) + Color.green(centerC) + Color.blue(centerC)
        if (sumRgb in 120..520) {
            fR = Color.red(centerC)
            fG = Color.green(centerC)
            fB = Color.blue(centerC)
        }

        fun classifyPixel(c: Int): Int {
            val r = Color.red(c)
            val g = Color.green(c)
            val b = Color.blue(c)
            val maxC = max(r, max(g, b))
            val minC = min(r, min(g, b))
            val sat = maxC - minC

            if (r > 205 && g > 205 && b > 205 && sat < 55) return 1
            if (r < 36 && g < 36 && b < 40) return 2

            val dr = abs(r - fR)
            val dg = abs(g - fG)
            val db = abs(b - fB)
            if (dr < 52 && dg < 52 && db < 52) return 0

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
                var minX = w
                var maxX = 0
                var minY = h
                var maxY = 0
                var sumX = 0L
                var sumY = 0L
                var whiteCount = 0

                while (queue.isNotEmpty()) {
                    val idx = queue.removeFirst()
                    val px = idx % w
                    val py = idx / w
                    count++
                    sumX += px.toLong()
                    sumY += py.toLong()
                    if (px < minX) minX = px
                    if (px > maxX) maxX = px
                    if (py < minY) minY = py
                    if (py > maxY) maxY = py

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

                val bw = maxX - minX + 1
                val bh = maxY - minY + 1

                if (count > maxArea && bw <= expectedR * 14f && bh <= expectedR * 14f) {
                    extractClusterBalls(pixels, w, h, minX, minY, maxX, maxY, expectedR, candidates, ::classifyPixel)
                    continue
                }

                if (count !in minArea..maxArea) continue

                val aspect = bw.toFloat() / bh.coerceAtLeast(1).toFloat()
                if (aspect !in 0.65f..1.52f) continue

                val rEst = ((bw + bh) * 0.25f).coerceIn(minR, maxR)
                val fillRatio = count.toFloat() / (PI * rEst * rEst).toFloat()
                if (fillRatio < 0.42f) continue

                val cx = sumX.toFloat() / count.toFloat()
                val cy = sumY.toFloat() / count.toFloat()

                if (pockets.any { p -> hypot((cx - p.x).toDouble(), (cy - p.y).toDouble()) < (p.radius * 0.95f).toDouble() }) continue

                val isCue = (whiteCount.toFloat() / count.toFloat()) > 0.62f
                candidates.add(Candidate(cx, cy, expectedR, isCue, fillRatio))
            }
        }

        val finalBalls = mutableListOf<Candidate>()
        for (c in candidates.sortedWith(compareByDescending<Candidate> { it.isCue }.thenByDescending { it.score })) {
            val overlaps = finalBalls.any { existing ->
                hypot((c.x - existing.x).toDouble(), (c.y - existing.y).toDouble()) < (expectedR * 1.65f).toDouble()
            }
            if (!overlaps) finalBalls.add(c)
        }

        return finalBalls.take(16).map { Ball(it.x, it.y, it.radius, it.isCue) }
    }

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
                if (total > 0 && hits.toFloat() / total.toFloat() > 0.68f) {
                    val isCue = whiteHits.toFloat() / total.toFloat() > 0.65f
                    out.add(Candidate(cx.toFloat(), cy.toFloat(), expectedR, isCue, hits.toFloat() / total.toFloat()))
                }
            }
        }
    }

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

        var deg = 0.0
        while (deg < 360.0) {
            val rad = Math.toRadians(deg)
            val cosA = cos(rad).toFloat()
            val sinA = sin(rad).toFloat()

            var whiteRun = 0
            var gapCount = 0
            var lastWhiteX = cueBall.x
            var lastWhiteY = cueBall.y

            for (d in minDist..maxDist step 2) {
                val px = (cueBall.x + cosA * d).toInt()
                val py = (cueBall.y + sinA * d).toInt()
                if (px < table.left || px > table.right || py < table.top || py > table.bottom) break
                if (px !in 0 until w || py !in 0 until h) break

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

        if (bestScore < 9) {
            return AimLine(0f, 0f, 0f, 0f, 0f, 0f, false)
        }

        val dirX = cos(bestAngle).toFloat()
        val dirY = sin(bestAngle).toFloat()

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

        val baselineTable = estimateBaselineTable(pixels, w, h)
        val (pockets, lockedPockets) = detectSixPockets(pixels, w, h, baselineTable)
        val table = calibrateTableFromPockets(baselineTable, pockets, lockedPockets)
        val balls = detectBalls(pixels, w, h, table, pockets)
        val cueBall = balls.firstOrNull { it.isCue }
        val liveAim = detectLiveWhiteAimLine(pixels, w, h, table, cueBall, balls)

        val note = "6 Pockets ($lockedPockets/6 locked) · ${balls.size} balls" + if (liveAim.valid) " · Aim locked" else ""
        return Result(balls, pockets, table, liveAim, note)
    }
}
