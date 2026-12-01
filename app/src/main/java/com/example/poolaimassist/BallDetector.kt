package com.example.poolaimassist

import android.graphics.Bitmap
import android.graphics.Color
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Lightweight, dependency-free ball and white aim-line detector.
 */
class BallDetector(
    private val gridStep: Int = 6,
    private val colorDiffThreshold: Int = 42,
    private val minBlobDiameterPx: Int = 10,
    private val maxBlobDiameterFraction: Float = 0.12f
) {

    fun detectBalls(bitmap: Bitmap, table: TableBounds? = null): List<Ball> {
        val w = bitmap.width
        val h = bitmap.height
        val cols = w / gridStep
        val rows = h / gridStep
        if (cols < 4 || rows < 4) return emptyList()

        val grid = IntArray(cols * rows)
        for (r in 0 until rows) {
            for (c in 0 until cols) {
                grid[r * cols + c] = bitmap.getPixel(c * gridStep, r * gridStep)
            }
        }

        val tableColor = estimateDominantColor(grid, cols, rows, table)

        val visited = BooleanArray(cols * rows)
        val balls = mutableListOf<Ball>()
        val maxBlobDiameterPx = w * maxBlobDiameterFraction

        for (r in 0 until rows) {
            for (c in 0 until cols) {
                val idx = r * cols + c
                if (visited[idx]) continue
                val sampleX = c * gridStep + gridStep / 2f
                val sampleY = r * gridStep + gridStep / 2f
                if (table != null && !table.contains(Pt(sampleX, sampleY))) {
                    visited[idx] = true
                    continue
                }
                val color = grid[idx]
                if (!isForeground(color, tableColor)) {
                    visited[idx] = true
                    continue
                }
                val stack = ArrayDeque<Int>()
                stack.addLast(idx)
                visited[idx] = true
                var minC = c; var maxC = c; var minR = r; var maxR = r
                var sumR = 0L; var sumG = 0L; var sumB = 0L; var count = 0L

                while (stack.isNotEmpty()) {
                    val cur = stack.removeLast()
                    val cr = cur / cols
                    val cc = cur % cols
                    val curColor = grid[cur]
                    sumR += (curColor shr 16) and 0xFF
                    sumG += (curColor shr 8) and 0xFF
                    sumB += curColor and 0xFF
                    count++
                    minC = min(minC, cc); maxC = max(maxC, cc)
                    minR = min(minR, cr); maxR = max(maxR, cr)

                    val neighbors = intArrayOf(
                        if (cc > 0) cur - 1 else -1,
                        if (cc + 1 < cols) cur + 1 else -1,
                        if (cr > 0) cur - cols else -1,
                        if (cr + 1 < rows) cur + cols else -1
                    )
                    for (n in neighbors) {
                        if (n < 0 || visited[n]) continue
                        visited[n] = true
                        if (isForeground(grid[n], tableColor)) stack.addLast(n)
                    }
                }

                val blobWpx = (maxC - minC + 1) * gridStep
                val blobHpx = (maxR - minR + 1) * gridStep
                val diameter = max(blobWpx, blobHpx).toFloat()
                val aspect = blobWpx.toFloat() / blobHpx.toFloat()

                val looksRound = aspect in 0.6f..1.6f
                val plausibleSize = diameter in minBlobDiameterPx.toFloat()..maxBlobDiameterPx

                if (looksRound && plausibleSize && count > 0) {
                    val avgR = (sumR / count).toInt()
                    val avgG = (sumG / count).toInt()
                    val avgB = (sumB / count).toInt()
                    val centerX = (minC + maxC) / 2f * gridStep + gridStep / 2f
                    val centerY = (minR + maxR) / 2f * gridStep + gridStep / 2f
                    val center = Pt(centerX, centerY)
                    if (table == null || table.contains(center)) {
                        val isCue = isNearWhite(avgR, avgG, avgB)
                        balls.add(Ball(center, diameter / 2f, isCue))
                    }
                }
            }
        }

        return balls
    }

    /**
     * Scans rays from the cue ball inside the table bounds to detect the white aim guide line.
     */
    fun detectWhiteAimLine(bitmap: Bitmap, cueBall: Ball, table: TableBounds?): WhiteAimLine? {
        val w = bitmap.width
        val h = bitmap.height
        if (w <= 0 || h <= 0) return null

        val bounds = table ?: TableBounds(0f, 0f, w.toFloat(), h.toFloat())
        val minX = bounds.left.toInt().coerceIn(0, w - 1)
        val maxX = bounds.right.toInt().coerceIn(0, w - 1)
        val minY = bounds.top.toInt().coerceIn(0, h - 1)
        val maxY = bounds.bottom.toInt().coerceIn(0, h - 1)

        val maxScanDist = hypot(bounds.width, bounds.height) * 0.55f
        val startDist = max(6f, cueBall.radiusPx * 1.15f)
        val stepDist = 3.0f

        var bestAngle = 0f
        var bestScore = 0f
        var bestEnd = Pt(cueBall.center.x, cueBall.center.y)

        for (deg in -180 until 180) {
            val rad = Math.toRadians(deg.toDouble()).toFloat()
            val dx = cos(rad)
            val dy = sin(rad)

            var whiteHits = 0
            var totalSamples = 0
            var consecutiveMisses = 0
            var lastHitX = cueBall.center.x
            var lastHitY = cueBall.center.y

            var d = startDist
            while (d <= maxScanDist) {
                val px = (cueBall.center.x + dx * d).toInt()
                val py = (cueBall.center.y + dy * d).toInt()
                if (px !in minX..maxX || py !in minY..maxY) break

                totalSamples++
                if (isWhiteAimPixel(bitmap.getPixel(px, py))) {
                    whiteHits++
                    consecutiveMisses = 0
                    lastHitX = px.toFloat()
                    lastHitY = py.toFloat()
                } else {
                    consecutiveMisses++
                    if (consecutiveMisses > 16 && totalSamples > 20) break
                }
                d += stepDist
            }

            if (totalSamples >= 8 && whiteHits >= 5) {
                val hitRatio = whiteHits.toFloat() / totalSamples.toFloat()
                val score = whiteHits * (0.5f + hitRatio)
                if (score > bestScore) {
                    bestScore = score
                    bestAngle = rad
                    bestEnd = Pt(lastHitX, lastHitY)
                }
            }
        }

        if (bestScore <= 0f) return null
        val confidence = (bestScore / 45f).coerceIn(0f, 1f)
        return WhiteAimLine(
            start = cueBall.center,
            end = bestEnd,
            angleRad = bestAngle,
            confidence = confidence
        )
    }

    private fun isWhiteAimPixel(color: Int): Boolean {
        val r = Color.red(color)
        val g = Color.green(color)
        val b = Color.blue(color)
        val maxC = maxOf(r, g, b)
        val minC = minOf(r, g, b)
        val brightness = (r + g + b) / 3f
        val saturation = if (maxC == 0) 0f else (maxC - minC).toFloat() / maxC.toFloat()
        return brightness >= 215f && saturation <= 0.22f
    }

    private fun isForeground(color: Int, tableColor: Int): Boolean {
        val dr = ((color shr 16) and 0xFF) - ((tableColor shr 16) and 0xFF)
        val dg = ((color shr 8) and 0xFF) - ((tableColor shr 8) and 0xFF)
        val db = (color and 0xFF) - (tableColor and 0xFF)
        val dist = sqrt((dr * dr + dg * dg + db * db).toDouble())
        return dist > colorDiffThreshold
    }

    private fun isNearWhite(r: Int, g: Int, b: Int): Boolean {
        return r > 190 && g > 190 && b > 190
    }

    private fun estimateDominantColor(grid: IntArray, cols: Int, rows: Int, table: TableBounds?): Int {
        val buckets = HashMap<Int, Int>()
        val bucketSize = 16
        for (r in 0 until rows) for (c in 0 until cols) {
            val x = c * gridStep + gridStep / 2f
            val y = r * gridStep + gridStep / 2f
            if (table != null && !table.contains(Pt(x, y))) continue
            val color = grid[r * cols + c]
            val red = ((color shr 16) and 0xFF) / bucketSize * bucketSize
            val green = ((color shr 8) and 0xFF) / bucketSize * bucketSize
            val blue = (color and 0xFF) / bucketSize * bucketSize
            val key = (red shl 16) or (green shl 8) or blue
            buckets[key] = (buckets[key] ?: 0) + 1
        }
        return buckets.maxByOrNull { it.value }?.key ?: 0x228B22
    }
}
