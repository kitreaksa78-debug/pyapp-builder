package com.poolaim.fourcorner

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.RectF
import java.util.ArrayDeque
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sqrt

/**
 * Local table, 6-pocket, and ball vision detector.
 * Detects the playable pool table surface first, locates all 6 pockets (4 corners + 2 side pockets),
 * and filters balls strictly inside the playable table area to eliminate background/UI clutter.
 */
object OfflineBallVision {
    data class Ball(val x: Float, val y: Float, val radius: Float, val label: String)
    data class Pocket(val x: Float, val y: Float, val radius: Float, val name: String)
    data class TableBounds(
        val left: Float,
        val top: Float,
        val right: Float,
        val bottom: Float,
        val valid: Boolean
    ) {
        fun toRectF(): RectF = RectF(left, top, right, bottom)
        fun contains(px: Float, py: Float, margin: Float = 0f): Boolean {
            return px >= (left - margin) && px <= (right + margin) &&
                   py >= (top - margin) && py <= (bottom + margin)
        }
    }

    data class Result(
        val balls: List<Ball>,
        val pockets: List<Pocket>,
        val table: TableBounds,
        val note: String
    )

    private data class Candidate(val x: Float, val y: Float, val radius: Float, val label: String)

    /**
     * Step 1: Detect the rectangular felt surface of the 8 Ball Pool table.
     * In landscape mode, the table cloth occupies a dominant contiguous region of green, blue, teal, or red/purple felt.
     */
    fun detectTableBounds(pixels: IntArray, w: Int, h: Int): TableBounds {
        // Sample grid to find dominant felt color in the central region of the screen
        val sampleXStart = (w * 0.18f).toInt()
        val sampleXEnd = (w * 0.82f).toInt()
        val sampleYStart = (h * 0.22f).toInt()
        val sampleYEnd = (h * 0.85f).toInt()

        // Quantize colors into coarse bins (16 levels per channel -> 4096 bins)
        val bins = IntArray(4096)
        val binR = LongArray(4096)
        val binG = LongArray(4096)
        val binB = LongArray(4096)

        val step = 3
        for (y in sampleYStart until sampleYEnd step step) {
            val rowOffset = y * w
            for (x in sampleXStart until sampleXEnd step step) {
                val c = pixels[rowOffset + x]
                val r = Color.red(c)
                val g = Color.green(c)
                val b = Color.blue(c)
                // Ignore pure white/bright glare and pure black pocket holes
                val max = maxOf(r, g, b)
                val min = minOf(r, g, b)
                val sat = max - min
                if (max < 35 || (r > 200 && g > 200 && b > 200 && sat < 45)) continue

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

        if (bestKey < 0 || bestCount < 50) {
            // Fallback reasonable landscape table bounds
            return TableBounds(w * 0.11f, h * 0.20f, w * 0.89f, h * 0.88f, false)
        }

        val feltR = (binR[bestKey] / bestCount).toInt()
        val feltG = (binG[bestKey] / bestCount).toInt()
        val feltB = (binB[bestKey] / bestCount).toInt()

        fun isFelt(c: Int): Boolean {
            val r = Color.red(c)
            val g = Color.green(c)
            val b = Color.blue(c)
            val dr = abs(r - feltR)
            val dg = abs(g - feltG)
            val db = abs(b - feltB)
            // Allow moderate lighting gradient across the table surface
            return (dr + dg + db) < 95 && dr < 48 && dg < 48 && db < 48
        }

        // Row & column projection of felt pixels to locate exact inner cushion boundaries
        val rowCounts = IntArray(h)
        val colCounts = IntArray(w)
        val scanStep = 2
        for (y in (h * 0.10f).toInt() until (h * 0.94f).toInt() step scanStep) {
            val rowOffset = y * w
            var rc = 0
            for (x in (w * 0.05f).toInt() until (w * 0.95f).toInt() step scanStep) {
                if (isFelt(pixels[rowOffset + x])) {
                    rc++
                    colCounts[x]++
                }
            }
            rowCounts[y] = rc
        }

        val maxRow = rowCounts.maxOrNull() ?: 0
        val maxCol = colCounts.maxOrNull() ?: 0
        if (maxRow < 20 || maxCol < 15) {
            return TableBounds(w * 0.11f, h * 0.20f, w * 0.89f, h * 0.88f, false)
        }

        val rowThresh = (maxRow * 0.48f).toInt()
        val colThresh = (maxCol * 0.48f).toInt()

        var top = -1
        for (y in (h * 0.10f).toInt() until (h * 0.94f).toInt() step scanStep) {
            if (rowCounts[y] >= rowThresh) { top = y; break }
        }
        var bottom = -1
        for (y in ((h * 0.94f).toInt() - 1) downTo (h * 0.10f).toInt() step scanStep) {
            if (rowCounts[y] >= rowThresh) { bottom = y; break }
        }
        var left = -1
        for (x in (w * 0.05f).toInt() until (w * 0.95f).toInt() step scanStep) {
            if (colCounts[x] >= colThresh) { left = x; break }
        }
        var right = -1
        for (x in ((w * 0.95f).toInt() - 1) downTo (w * 0.05f).toInt() step scanStep) {
            if (colCounts[x] >= colThresh) { right = x; break }
        }

        val valid = top > 0 && bottom > top + h * 0.28f && left > 0 && right > left + w * 0.40f
        return if (valid) {
            TableBounds(left.toFloat(), top.toFloat(), right.toFloat(), bottom.toFloat(), true)
        } else {
            TableBounds(w * 0.11f, h * 0.20f, w * 0.89f, h * 0.88f, false)
        }
    }

    /**
     * Step 2: Detect and refine all 6 pockets around the detected table perimeter:
     * 1. Top-Left Corner (TL)
     * 2. Top-Middle Side (TM)
     * 3. Top-Right Corner (TR)
     * 4. Bottom-Left Corner (BL)
     * 5. Bottom-Middle Side (BM)
     * 6. Bottom-Right Corner (BR)
     */
    fun detectSixPockets(pixels: IntArray, w: Int, h: Int, table: TableBounds): List<Pocket> {
        val tw = table.right - table.left
        val th = table.bottom - table.top
        val pocketRadius = (minOf(tw, th) * 0.052f).coerceIn(14f, 44f)

        // Geometric nominal positions of the 6 pockets relative to the inner cushion bounds
        // Corner pockets sit slightly tucked into the corners; side pockets sit at exact horizontal midpoint slightly recessed into top/bottom rails
        val cornerInsetX = pocketRadius * 0.18f
        val cornerInsetY = pocketRadius * 0.18f
        val sideRecessY = pocketRadius * 0.32f

        val anchors = listOf(
            Triple(table.left + cornerInsetX, table.top + cornerInsetY, "TL"),
            Triple((table.left + table.right) * 0.5f, table.top - sideRecessY, "TM"),
            Triple(table.right - cornerInsetX, table.top + cornerInsetY, "TR"),
            Triple(table.left + cornerInsetX, table.bottom - cornerInsetY, "BL"),
            Triple((table.left + table.right) * 0.5f, table.bottom + sideRecessY, "BM"),
            Triple(table.right - cornerInsetX, table.bottom - cornerInsetY, "BR")
        )

        // Refine each pocket center by searching for the dark circular pocket opening near the anchor
        val searchRadius = (pocketRadius * 1.35f).toInt().coerceAtLeast(12)
        return anchors.map { (ax, ay, name) ->
            var darkSumX = 0L
            var darkSumY = 0L
            var darkCount = 0

            val x0 = (ax - searchRadius).toInt().coerceIn(0, w - 1)
            val x1 = (ax + searchRadius).toInt().coerceIn(0, w - 1)
            val y0 = (ay - searchRadius).toInt().coerceIn(0, h - 1)
            val y1 = (ay + searchRadius).toInt().coerceIn(0, h - 1)

            for (py in y0..y1) {
                val rowOffset = py * w
                for (px in x0..x1) {
                    if (hypot((px - ax).toDouble(), (py - ay).toDouble()) > searchRadius) continue
                    val c = pixels[rowOffset + px]
                    val r = Color.red(c)
                    val g = Color.green(c)
                    val b = Color.blue(c)
                    // Dark pocket hole interior
                    if (r < 48 && g < 48 && b < 52) {
                        darkSumX += px
                        darkSumY += py
                        darkCount++
                    }
                }
            }

            if (darkCount >= 18) {
                val rx = darkSumX.toFloat() / darkCount
                val ry = darkSumY.toFloat() / darkCount
                // Blend dark centroid with geometric anchor so cushions/shadows don't pull it off-center
                Pocket(ax * 0.35f + rx * 0.65f, ay * 0.35f + ry * 0.65f, pocketRadius, name)
            } else {
                Pocket(ax, ay, pocketRadius, name)
            }
        }
    }

    fun detect(bitmap: Bitmap): Result {
        val w = bitmap.width
        val h = bitmap.height
        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)

        val table = detectTableBounds(pixels, w, h)
        val pockets = detectSixPockets(pixels, w, h, table)

        val visited = BooleanArray(w * h)
        val queue = ArrayDeque<Int>()
        val found = mutableListOf<Candidate>()
        val tableMinDim = minOf(table.right - table.left, table.bottom - table.top).coerceAtLeast(100f)
        val minArea = (tableMinDim * tableMinDim * 0.00018f).toInt().coerceAtLeast(14)
        val maxArea = (tableMinDim * tableMinDim * 0.0055f).toInt().coerceAtLeast(minArea + 1)

        fun label(c: Int): String? {
            val r = Color.red(c); val g = Color.green(c); val b = Color.blue(c)
            val max = maxOf(r, g, b); val min = minOf(r, g, b)
            val sat = max - min
            if (r > 195 && g > 195 && b > 195 && sat < 65) return "CUE"
            if (r > 155 && g > 130 && b < 130 && r > b * 1.35) return "YELLOW"
            if (r > 145 && r > g * 1.45 && r > b * 1.35) return "RED"
            if (b > 135 && b > r * 1.25 && b > g * 1.08) return "BLUE"
            if (g > 115 && g > r * 1.18 && g > b * 1.10) return "GREEN"
            if (r > 155 && g > 80 && b < 120 && r > b * 1.4) return "ORANGE"
            if (r > 95 && b > 95 && r > g * 1.2 && b > g * 1.15) return "PURPLE"
            if (r < 42 && g < 42 && b < 46) return "EIGHT"
            return null
        }

        // Scan ONLY inside the playable table bounds to avoid HUD avatars, chat icons, and power bars
        val scanX0 = table.left.toInt().coerceIn(0, w - 1)
        val scanX1 = table.right.toInt().coerceIn(0, w)
        val scanY0 = table.top.toInt().coerceIn(0, h - 1)
        val scanY1 = table.bottom.toInt().coerceIn(0, h)

        for (y in scanY0 until scanY1) {
            val rowOffset = y * w
            for (x in scanX0 until scanX1) {
                val start = rowOffset + x
                if (visited[start]) continue
                val startLabel = label(pixels[start]) ?: continue
                visited[start] = true
                queue.add(start)
                var count = 0
                var minX = w; var maxX = 0; var minY = h; var maxY = 0
                var sumX = 0L; var sumY = 0L
                while (queue.isNotEmpty()) {
                    val idx = queue.removeFirst()
                    val px = idx % w; val py = idx / w
                    count++; sumX += px; sumY += py
                    if (px < minX) minX = px; if (px > maxX) maxX = px
                    if (py < minY) minY = py; if (py > maxY) maxY = py
                    val neighbors = intArrayOf(
                        if (px > scanX0) idx - 1 else -1,
                        if (px + 1 < scanX1) idx + 1 else -1,
                        if (py > scanY0) idx - w else -1,
                        if (py + 1 < scanY1) idx + w else -1
                    )
                    for (n in neighbors) {
                        if (n >= 0 && !visited[n] && label(pixels[n]) == startLabel) {
                            visited[n] = true; queue.add(n)
                        }
                    }
                }
                if (count !in minArea..maxArea) continue
                val bw = maxX - minX + 1
                val bh = maxY - minY + 1
                val ratio = bw.toFloat() / bh.coerceAtLeast(1)
                val circularity = count / (PI * (maxOf(bw, bh) / 2.0).let { it * it })
                if (ratio !in 0.68f..1.45f || circularity < 0.28 || bw < tableMinDim * 0.015f) continue

                val cx = sumX.toFloat() / count
                val cy = sumY.toFloat() / count
                val radius = (bw + bh) / 4f

                // Exclude dark pocket holes themselves from being misclassified as the 8-ball
                val insidePocket = pockets.any { p ->
                    hypot((cx - p.x).toDouble(), (cy - p.y).toDouble()) < p.radius * 0.85f
                }
                if (insidePocket) continue

                found.add(Candidate(cx, cy, radius, startLabel))
            }
        }

        // Merge overlapping fragments (e.g. striped ball color bands + white center) into one ball
        val merged = mutableListOf<Candidate>()
        for (c in found.sortedByDescending { it.radius }) {
            val duplicate = merged.any { m ->
                val dx = c.x - m.x; val dy = c.y - m.y
                sqrt(dx * dx + dy * dy) < maxOf(c.radius, m.radius) * 0.95f
            }
            if (!duplicate) merged.add(c)
        }

        val limited = merged.sortedByDescending { it.radius }.take(16)
        val balls = limited.map { Ball(it.x, it.y, it.radius, it.label) }
        val cueCount = balls.count { it.label == "CUE" }
        val note = "6 Pockets locked · ${balls.size} balls inside table" +
            if (cueCount == 1) " · Cue ball ready" else ""
        return Result(balls, pockets, table, note)
    }
}
