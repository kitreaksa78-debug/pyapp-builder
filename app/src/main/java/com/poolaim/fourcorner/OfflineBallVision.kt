package com.poolaim.fourcorner

import android.graphics.Bitmap
import android.graphics.Color
import java.util.ArrayDeque
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sqrt

/** Lightweight color/shape heuristic. This is a starter detector, not a trained neural network. */
object OfflineBallVision {
    data class Ball(val x: Float, val y: Float, val radius: Float, val label: String)
    data class Result(val balls: List<Ball>, val note: String)
    private data class Candidate(val x: Float, val y: Float, val radius: Float, val label: String)

    fun detect(bitmap: Bitmap): Result {
        val w = bitmap.width
        val h = bitmap.height
        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
        val visited = BooleanArray(w * h)
        val queue = ArrayDeque<Int>()
        val found = mutableListOf<Candidate>()
        val minDim = minOf(w, h).toFloat()
        val minArea = (minDim * minDim * 0.000012f).toInt().coerceAtLeast(10)
        val maxArea = (minDim * minDim * 0.0018f).toInt().coerceAtLeast(minArea + 1)
        val step = 1

        fun label(c: Int): String? {
            val r = Color.red(c); val g = Color.green(c); val b = Color.blue(c)
            val max = maxOf(r, g, b); val min = minOf(r, g, b)
            val sat = max - min
            if (r > 185 && g > 185 && b > 185 && sat < 75) return "WHITE?"
            if (r > 145 && g > 125 && b < 145 && r > b * 1.25) return "YELLOW"
            if (r > 135 && r > g * 1.35 && r > b * 1.25) return "RED"
            if (b > 125 && b > r * 1.2 && b > g * 1.05) return "BLUE"
            if (g > 105 && g > r * 1.12 && g > b * 1.05) return "GREEN"
            if (r > 145 && g > 75 && b < 130 && r > b * 1.3) return "ORANGE"
            if (r > 90 && b > 90 && r > g * 1.15 && b > g * 1.1) return "PURPLE"
            if (r < 65 && g < 65 && b < 70) return "DARK"
            return null
        }

        for (start in 0 until w * h step step) {
            if (visited[start]) continue
            val startLabel = label(pixels[start]) ?: continue
            visited[start] = true
            queue.add(start)
            var count = 0
            var minX = w; var maxX = 0; var minY = h; var maxY = 0
            var sumX = 0L; var sumY = 0L
            while (queue.isNotEmpty()) {
                val idx = queue.removeFirst()
                val x = idx % w; val y = idx / w
                count++; sumX += x; sumY += y
                if (x < minX) minX = x; if (x > maxX) maxX = x
                if (y < minY) minY = y; if (y > maxY) maxY = y
                val neighbors = intArrayOf(
                    if (x > 0) idx - 1 else -1,
                    if (x + 1 < w) idx + 1 else -1,
                    if (y > 0) idx - w else -1,
                    if (y + 1 < h) idx + w else -1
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
            if (ratio !in 0.62f..1.55f || circularity < 0.22 || bw < minDim * 0.008f) continue
            val radius = (bw + bh) / 4f
            found.add(Candidate(sumX.toFloat() / count, sumY.toFloat() / count, radius, startLabel))
        }

        // Merge nearby fragments and overlapping color regions into one approximate ball center.
        val merged = mutableListOf<Candidate>()
        for (c in found.sortedByDescending { it.radius }) {
            val duplicate = merged.any { m ->
                val dx = c.x - m.x; val dy = c.y - m.y
                sqrt(dx * dx + dy * dy) < maxOf(c.radius, m.radius) * 0.8f
            }
            if (!duplicate) merged.add(c)
        }
        val limited = merged.sortedByDescending { it.radius }.take(20)
        val balls = limited.map { Ball(it.x, it.y, it.radius, it.label) }
        val whiteCount = balls.count { it.label == "WHITE?" }
        val note = when {
            balls.isEmpty() -> "No clear ball candidates found. Try a sharper screenshot with the full table visible."
            whiteCount == 0 -> "${balls.size} candidates found, but cue ball was not confidently identified."
            whiteCount > 1 -> "${balls.size} candidates found. Multiple white candidates; verify manually."
            else -> "${balls.size} candidate balls found. Check the circles and guide lines manually."
        }
        return Result(balls, note)
    }
}
