package com.poolcv.whitelinedetector

import android.graphics.Bitmap
import android.graphics.Color
import kotlin.math.*
import kotlin.random.Random

/**
 * Full-resolution Dark-Border Sandwich White Line Detector ported 1:1
 * from the verified web tester (pool_cv_tester.html).
 *
 * Isolates the in-game aiming guideline (bright white core surrounded by
 * dark border pixels within 1..4 px on opposite sides along 4 axes),
 * fits the main cue line with RANSAC, votes for the Ghost Ball circle,
 * and detects the object-ball impact stub line.
 */
class WhiteLineDetector(private val config: WhiteLineConfig = WhiteLineConfig()) {

    private val axes = arrayOf(
        intArrayOf(1, 0),
        intArrayOf(0, 1),
        intArrayOf(1, 1),
        intArrayOf(1, -1)
    )

    fun detect(bitmap: Bitmap, table: TableBounds, cueBall: Pt? = null): WhiteLineResult {
        val w = bitmap.width
        val h = bitmap.height
        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)

        val lum = FloatArray(w * h)
        val sat = FloatArray(w * h)
        for (i in pixels.indices) {
            val c = pixels[i]
            val r = Color.red(c)
            val g = Color.green(c)
            val b = Color.blue(c)
            lum[i] = 0.299f * r + 0.587f * g + 0.114f * b
            val mx = max(r, max(g, b))
            val mn = min(r, min(g, b))
            sat[i] = if (mx == 0) 0f else ((mx - mn).toFloat() / mx) * 100f
        }

        val xMin = max(5, table.left + 6)
        val xMax = min(w - 6, table.right - 6)
        val yMin = max(5, table.top + 6)
        val yMax = min(h - 6, table.bottom - 6)

        val pts = ArrayList<Pt>(1024)
        val kMax = config.maxSandwichOffsetPx

        for (y in yMin..yMax) {
            val rowOff = y * w
            for (x in xMin..xMax) {
                val p = rowOff + x
                if (lum[p] < config.whiteLineLumMin || sat[p] > config.whiteLineMaxSat) continue

                var isSandwich = false
                for (axis in axes) {
                    val dy = axis[0]
                    val dx = axis[1]
                    var posDark = false
                    var negDark = false
                    for (k in 1..kMax) {
                        val y1 = y + dy * k
                        val x1 = x + dx * k
                        val y2 = y - dy * k
                        val x2 = x - dx * k
                        if (y1 in 0 until h && x1 in 0 until w && lum[y1 * w + x1] <= config.lineDarkOutlineLumMax) {
                            posDark = true
                        }
                        if (y2 in 0 until h && x2 in 0 until w && lum[y2 * w + x2] <= config.lineDarkOutlineLumMax) {
                            negDark = true
                        }
                        if (posDark && negDark) {
                            isSandwich = true
                            break
                        }
                    }
                    if (isSandwich) break
                }
                if (isSandwich) pts.add(Pt(x.toFloat(), y.toFloat()))
            }
        }

        if (pts.size < 25) return WhiteLineResult(sandwichPixelCount = pts.size)

        val rng = Random(421337)
        val bestMain = ransacLine(pts, rng, iterations = 420, minSegLen = 32f, inlierDist = 2.4f)
        if (bestMain.size < 22) return WhiteLineResult(sandwichPixelCount = pts.size)

        val inlierSet = bestMain.toHashSet()
        val mainPts = bestMain.map { pts[it] }
        val (mx, my, rawDx, rawDy) = pcaLine(mainPts)
        var dx = rawDx
        var dy = rawDy

        if (cueBall != null) {
            var pos = 0
            var neg = 0
            for (p in mainPts) {
                val proj = (p.x - cueBall.x) * dx + (p.y - cueBall.y) * dy
                if (proj > 12f) pos++ else if (proj < -12f) neg++
            }
            if (neg > pos) {
                dx = -dx
                dy = -dy
            }
        }

        val forwardPts = if (cueBall != null) {
            mainPts.filter { (it.x - cueBall.x) * dx + (it.y - cueBall.y) * dy >= -3f }
        } else {
            mainPts
        }
        if (forwardPts.size < 18) return WhiteLineResult(sandwichPixelCount = pts.size)

        var minProj = Float.POSITIVE_INFINITY
        var maxProj = Float.NEGATIVE_INFINITY
        for (p in forwardPts) {
            val pr = (p.x - mx) * dx + (p.y - my) * dy
            if (pr < minProj) minProj = pr
            if (pr > maxProj) maxProj = pr
        }

        val cueStart = cueBall ?: Pt(mx + dx * minProj, my + dy * minProj)
        val cueEnd = Pt(mx + dx * maxProj, my + dy * maxProj)
        val mainAngle = Math.toDegrees(atan2(dy.toDouble(), dx.toDouble())).toFloat()

        // Remaining points excluding main cue line & anything behind cue ball
        val remPts = ArrayList<Pt>()
        for (i in pts.indices) {
            if (i in inlierSet) continue
            val p = pts[i]
            if (cueBall != null && (p.x - cueBall.x) * dx + (p.y - cueBall.y) * dy < 0f) continue
            remPts.add(p)
        }

        // Ghost Ball Circle Vote along main ray
        val rGuess = config.ballRadiusPx
        val rMin = max(7f, rGuess * 0.72f)
        val rMax = min(34f, rGuess * 1.28f)
        val endDist = hypot((cueEnd.x - cueStart.x).toDouble(), (cueEnd.y - cueStart.y).toDouble()).toFloat()

        var bestGhost: Pt? = null
        var bestR = rGuess
        var bestScore = 0
        var tStep = max(rGuess, endDist - rMax * 2.2f)
        val scanEnd = endDist + rGuess * 0.6f
        while (tStep <= scanEnd) {
            val cx = cueStart.x + dx * tStep
            val cy = cueStart.y + dy * tStep
            var rad = rMin
            while (rad <= rMax) {
                var votes = 0
                for (rp in remPts) {
                    val d = hypot((rp.x - cx).toDouble(), (rp.y - cy).toDouble()).toFloat()
                    if (abs(d - rad) <= 2.2f) votes++
                }
                if (votes > bestScore) {
                    bestScore = votes
                    bestGhost = Pt(cx, cy)
                    bestR = rad
                }
                rad += 1f
            }
            tStep += 1.5f
        }

        val ghost = if (bestGhost != null && bestScore >= 12) bestGhost
        else Pt(cueEnd.x - dx * rGuess, cueEnd.y - dy * rGuess)

        // Object Ball Impact Stub ("បន្ទាត់ពេលប៉ះបាល់") strictly outside Ball 1 rim
        val stubCandidates = remPts.filter {
            val dg = hypot((it.x - ghost.x).toDouble(), (it.y - ghost.y).toDouble()).toFloat()
            dg in (bestR * 2.1f)..(bestR * 11f)
        }

        var stubFound = false
        var stubInliers = 0
        var stubDir: Pt? = null
        var stubAngle: Float? = null

        if (stubCandidates.size >= 10) {
            val bestStub = ransacLine(stubCandidates, rng, iterations = 300, minSegLen = 10f, inlierDist = 1.8f)
            if (bestStub.size >= 10) {
                val sPts = bestStub.map { stubCandidates[it] }
                val (smx, smy, sdx0, sdy0) = pcaLine(sPts)
                var sdx = sdx0
                var sdy = sdy0
                val perpDist = abs((ghost.x - smx) * (-sdy) + (ghost.y - smy) * sdx)
                if (perpDist <= bestR * 0.95f) {
                    val avgProj = sPts.map { (it.x - ghost.x) * sdx + (it.y - ghost.y) * sdy }.average()
                    if (avgProj < 0) {
                        sdx = -sdx
                        sdy = -sdy
                    }
                    stubFound = true
                    stubInliers = sPts.size
                    stubDir = Pt(sdx, sdy)
                    stubAngle = Math.toDegrees(atan2(sdy.toDouble(), sdx.toDouble())).toFloat()
                }
            }
        }

        return WhiteLineResult(
            detectorId = config.detectorId,
            found = true,
            sandwichPixelCount = pts.size,
            mainInliers = forwardPts.size,
            mainDir = Pt(dx, dy),
            mainAngleDeg = mainAngle,
            cueStart = cueStart,
            cueEnd = cueEnd,
            ghostBall = ghost,
            ghostRadius = bestR,
            stubId = WhiteLineIds.DETECTOR_ID_IMPACT_STUB,
            stubFound = stubFound,
            stubInliers = stubInliers,
            stubDir = stubDir,
            stubAngleDeg = stubAngle
        )
    }

    private fun ransacLine(
        pts: List<Pt>,
        rng: Random,
        iterations: Int,
        minSegLen: Float,
        inlierDist: Float
    ): List<Int> {
        var best = emptyList<Int>()
        for (i in 0 until iterations) {
            val a = rng.nextInt(pts.size)
            val b = rng.nextInt(pts.size)
            if (a == b) continue
            val p1 = pts[a]
            val p2 = pts[b]
            val dx = p2.x - p1.x
            val dy = p2.y - p1.y
            val len = hypot(dx.toDouble(), dy.toDouble()).toFloat()
            if (len < minSegLen) continue
            val nx = -dy / len
            val ny = dx / len
            val inl = ArrayList<Int>()
            for (k in pts.indices) {
                val p = pts[k]
                if (abs((p.x - p1.x) * nx + (p.y - p1.y) * ny) <= inlierDist) inl.add(k)
            }
            if (inl.size > best.size) best = inl
        }
        return best
    }

    private data class PcaLine(val mx: Float, val my: Float, val dx: Float, val dy: Float)

    private fun pcaLine(pts: List<Pt>): PcaLine {
        var mx = 0f
        var my = 0f
        for (p in pts) { mx += p.x; my += p.y }
        mx /= pts.size
        my /= pts.size
        var sxx = 0f; var syy = 0f; var sxy = 0f
        for (p in pts) {
            val dx = p.x - mx
            val dy = p.y - my
            sxx += dx * dx; syy += dy * dy; sxy += dx * dy
        }
        val theta = 0.5 * atan2((2f * sxy).toDouble(), (sxx - syy).toDouble())
        return PcaLine(mx, my, cos(theta).toFloat(), sin(theta).toFloat())
    }
}
