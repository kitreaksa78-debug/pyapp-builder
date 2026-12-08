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

object ColorMath {
    fun red(argb: Int): Int = (argb ushr 16) and 0xFF
    fun green(argb: Int): Int = (argb ushr 8) and 0xFF
    fun blue(argb: Int): Int = argb and 0xFF

    fun argb(r: Int, g: Int, b: Int, a: Int = 255): Int =
        ((a and 0xFF) shl 24) or ((r and 0xFF) shl 16) or ((g and 0xFF) shl 8) or (b and 0xFF)

    fun luminance(argb: Int): Float {
        val r = red(argb) / 255f
        val g = green(argb) / 255f
        val b = blue(argb) / 255f
        return 0.2126f * r + 0.7152f * g + 0.0722f * b
    }

    /**
     * Converts ARGB int to [hue (0..360), saturation (0..1), value (0..1)].
     * Pure Kotlin so it runs identically on JVM unit tests and Android.
     */
    fun rgbToHsv(argb: Int, out: FloatArray = FloatArray(3)): FloatArray {
        val r = red(argb) / 255f
        val g = green(argb) / 255f
        val b = blue(argb) / 255f

        val maxC = max(r, max(g, b))
        val minC = min(r, min(g, b))
        val delta = maxC - minC

        val h = when {
            delta < 1e-5f -> 0f
            maxC == r -> 60f * (((g - b) / delta) % 6f)
            maxC == g -> 60f * (((b - r) / delta) + 2f)
            else -> 60f * (((r - g) / delta) + 4f)
        }.let { if (it < 0f) it + 360f else it }

        val s = if (maxC < 1e-5f) 0f else delta / maxC
        out[0] = h
        out[1] = s
        out[2] = maxC
        return out
    }

    fun hueDistance(h1: Float, h2: Float): Float {
        val d = abs(h1 - h2)
        return min(d, 360f - d)
    }

    fun rgbDistance(c1: Int, c2: Int): Float {
        val dr = (red(c1) - red(c2)).toFloat()
        val dg = (green(c1) - green(c2)).toFloat()
        val db = (blue(c1) - blue(c2)).toFloat()
        return sqrt(dr * dr + dg * dg + db * db)
    }
}

class TableDetector {

    private var smoothedTable: DetectedTable? = null

    fun reset() {
        smoothedTable = null
    }

    fun detect(buffer: PixelBuffer, smooth: Boolean = true): DetectedTable {
        val w = buffer.width
        val h = buffer.height
        if (w < 120 || h < 120) {
            return invalidTable("Frame resolution too small (${w}x${h})")
        }

        val step = max(2, min(w, h) / 140)
        val hueBins = 36 // 10 degrees per bin
        val satBins = 4
        val valBins = 4
        val totalBins = hueBins * satBins * valBins
        val histCounts = IntArray(totalBins)
        val sumR = LongArray(totalBins)
        val sumG = LongArray(totalBins)
        val sumB = LongArray(totalBins)
        val hsv = FloatArray(3)

        var totalSampled = 0
        for (y in 0 until h step step) {
            for (x in 0 until w step step) {
                val px = buffer.getPixel(x, y)
                ColorMath.rgbToHsv(px, hsv)
                val hue = hsv[0]
                val sat = hsv[1]
                val value = hsv[2]
                // Pool table felt is moderately to strongly saturated and mid-luminance.
                if (sat >= 0.20f && value in 0.16f..0.94f) {
                    val hb = ((hue / 10f).toInt()).coerceIn(0, hueBins - 1)
                    val sb = ((sat * satBins).toInt()).coerceIn(0, satBins - 1)
                    val vb = ((value * valBins).toInt()).coerceIn(0, valBins - 1)
                    val idx = (hb * satBins + sb) * valBins + vb
                    histCounts[idx]++
                    sumR[idx] += ColorMath.red(px).toLong()
                    sumG[idx] += ColorMath.green(px).toLong()
                    sumB[idx] += ColorMath.blue(px).toLong()
                }
                totalSampled++
            }
        }

        if (totalSampled == 0) {
            return invalidTable("Empty frame buffer")
        }

        // Gather top candidate color bins (merged with immediate hue neighbors)
        val candidates = (0 until totalBins)
            .filter { histCounts[it] > max(12, totalSampled / 35) }
            .sortedByDescending { histCounts[it] }
            .take(10)

        if (candidates.isEmpty()) {
            return invalidTable("No dominant pool felt color detected")
        }

        var bestCandidate: DetectedTable? = null
        var bestScore = -1f

        val testedSeeds = mutableListOf<Pair<Float, Float>>()
        for (bin in candidates) {
            val count = histCounts[bin].coerceAtLeast(1)
            val seedR = (sumR[bin] / count).toInt()
            val seedG = (sumG[bin] / count).toInt()
            val seedB = (sumB[bin] / count).toInt()
            val seedArgb = ColorMath.argb(seedR, seedG, seedB)
            val seedHsv = ColorMath.rgbToHsv(seedArgb)

            if (testedSeeds.any { (hPrev, vPrev) ->
                    ColorMath.hueDistance(hPrev, seedHsv[0]) < 12f && abs(vPrev - seedHsv[2]) < 0.22f
                }
            ) {
                continue
            }
            testedSeeds.add(seedHsv[0] to seedHsv[2])

            // Merge neighboring brightness/saturation bins of the same felt hue so lighting gradients
            // across the center and cushions form a single representative felt prototype.
            var mergedR = 0L
            var mergedG = 0L
            var mergedB = 0L
            var mergedCount = 0L
            for (otherBin in 0 until totalBins) {
                val oCount = histCounts[otherBin]
                if (oCount <= 0) continue
                val oArgb = ColorMath.argb(
                    (sumR[otherBin] / oCount).toInt(),
                    (sumG[otherBin] / oCount).toInt(),
                    (sumB[otherBin] / oCount).toInt()
                )
                val oHsv = ColorMath.rgbToHsv(oArgb)
                if (ColorMath.hueDistance(oHsv[0], seedHsv[0]) <= 12f &&
                    abs(oHsv[2] - seedHsv[2]) <= 0.34f &&
                    oHsv[1] >= 0.18f &&
                    oHsv[2] >= 0.24f
                ) {
                    mergedR += sumR[otherBin]
                    mergedG += sumG[otherBin]
                    mergedB += sumB[otherBin]
                    mergedCount += oCount
                }
            }

            val feltArgb = if (mergedCount > 0L) {
                ColorMath.argb(
                    (mergedR / mergedCount).toInt(),
                    (mergedG / mergedCount).toInt(),
                    (mergedB / mergedCount).toInt()
                )
            } else {
                seedArgb
            }
            val feltHsv = ColorMath.rgbToHsv(feltArgb)

            val evaluated = evaluateFeltCandidate(buffer, feltArgb, feltHsv, step)
            if (evaluated != null && evaluated.isValid && evaluated.confidence > bestScore) {
                bestScore = evaluated.confidence
                bestCandidate = evaluated
            }
        }

        val rawResult = bestCandidate ?: invalidTable("Could not isolate rectangular playable felt boundaries")

        if (!smooth || !rawResult.isValid) {
            if (!rawResult.isValid) smoothedTable = null
            return rawResult
        }

        val prev = smoothedTable
        val finalResult = if (prev != null && prev.isValid && isCloseLayout(prev.bounds, rawResult.bounds, w, h)) {
            val alpha = 0.35f
            val blended = RectBounds(
                left = prev.bounds.left + (rawResult.bounds.left - prev.bounds.left) * alpha,
                top = prev.bounds.top + (rawResult.bounds.top - prev.bounds.top) * alpha,
                right = prev.bounds.right + (rawResult.bounds.right - prev.bounds.right) * alpha,
                bottom = prev.bounds.bottom + (rawResult.bounds.bottom - prev.bounds.bottom) * alpha
            )
            rawResult.copy(
                bounds = blended,
                aspectRatio = blended.width / max(1f, blended.height)
            )
        } else {
            rawResult
        }
        smoothedTable = finalResult
        return finalResult
    }

    private fun evaluateFeltCandidate(
        buffer: PixelBuffer,
        feltArgb: Int,
        feltHsv: FloatArray,
        step: Int
    ): DetectedTable? {
        val w = buffer.width
        val h = buffer.height
        val cols = (w + step - 1) / step
        val rows = (h + step - 1) / step
        val isFeltGrid = BooleanArray(rows * cols)
        val rowCounts = IntArray(rows)
        val colCounts = IntArray(cols)
        val hsv = FloatArray(3)

        var totalFelt = 0
        for (ry in 0 until rows) {
            val y = ry * step
            for (rx in 0 until cols) {
                val x = rx * step
                val px = buffer.getPixel(x, y)
                if (isFeltPixel(px, feltArgb, feltHsv, hsv)) {
                    isFeltGrid[ry * cols + rx] = true
                    rowCounts[ry]++
                    colCounts[rx]++
                    totalFelt++
                }
            }
        }

        if (totalFelt < (rows * cols) * 0.14f) return null

        // Find dominant contiguous vertical span using row density
        val maxRowCount = rowCounts.maxOrNull() ?: 0
        if (maxRowCount < cols * 0.28f) return null
        val rowThreshold = max(cols * 0.25f, maxRowCount * 0.52f).toInt()
        val (topRow, bottomRow) = findLongestContiguousRun(rowCounts, rowThreshold, allowSmallGaps = 2)
            ?: return null

        // Recompute column felt counts restricted to [topRow, bottomRow] so top/bottom HUD is ignored!
        val bandHeight = bottomRow - topRow + 1
        if (bandHeight < rows * 0.20f) return null

        val bandColCounts = IntArray(cols)
        for (ry in topRow..bottomRow) {
            val rowOffset = ry * cols
            for (rx in 0 until cols) {
                if (isFeltGrid[rowOffset + rx]) {
                    bandColCounts[rx]++
                }
            }
        }
        val maxColCount = bandColCounts.maxOrNull() ?: 0
        if (maxColCount < bandHeight * 0.45f) return null
        val colThreshold = max(bandHeight * 0.40f, maxColCount * 0.58f).toInt()
        val (leftCol, rightCol) = findLongestContiguousRun(bandColCounts, colThreshold, allowSmallGaps = 2)
            ?: return null

        // Refine top/bottom within [leftCol, rightCol] so side menus/controls don't skew rows
        val bandWidth = rightCol - leftCol + 1
        if (bandWidth < cols * 0.30f) return null

        val bandRowCounts = IntArray(rows)
        for (ry in 0 until rows) {
            val rowOffset = ry * cols
            for (rx in leftCol..rightCol) {
                if (isFeltGrid[rowOffset + rx]) {
                    bandRowCounts[ry]++
                }
            }
        }
        val refinedMaxRow = bandRowCounts.maxOrNull() ?: 0
        val refinedRowThreshold = max(bandWidth * 0.40f, refinedMaxRow * 0.58f).toInt()
        val (refinedTopRow, refinedBottomRow) = findLongestContiguousRun(
            bandRowCounts,
            refinedRowThreshold,
            allowSmallGaps = 2
        ) ?: return null

        // Pixel-level boundary refinement at 1px precision near detected edges
        val rawLeft = (leftCol * step).toFloat()
        val rawRight = min(w - 1, rightCol * step + step).toFloat()
        val rawTop = (refinedTopRow * step).toFloat()
        val rawBottom = min(h - 1, refinedBottomRow * step + step).toFloat()

        val bounds = refineEdges1Px(buffer, rawLeft, rawTop, rawRight, rawBottom, feltArgb, feltHsv)

        val tableW = bounds.width
        val tableH = bounds.height
        if (tableW < w * 0.32f || tableH < h * 0.22f) return null

        // Never assume the entire screen is the table unless there are genuine border margins or rails
        val coversAlmostEntireScreen = bounds.left <= 2f && bounds.top <= 2f &&
            bounds.right >= w - 3f && bounds.bottom >= h - 3f
        if (coversAlmostEntireScreen) {
            return invalidTable("Rejected full-screen region without table rail margins")
        }

        val aspect = tableW / max(1f, tableH)
        val validAspect = aspect in 1.25f..2.85f || aspect in 0.35f..0.80f
        if (!validAspect) return null

        // Compute interior felt purity (accounting for white aiming lines and balls)
        var interiorFelt = 0
        var interiorTotal = 0
        val rStart = ((bounds.top / step).toInt() + 1).coerceIn(0, rows - 1)
        val rEnd = ((bounds.bottom / step).toInt() - 1).coerceIn(rStart, rows - 1)
        val cStart = ((bounds.left / step).toInt() + 1).coerceIn(0, cols - 1)
        val cEnd = ((bounds.right / step).toInt() - 1).coerceIn(cStart, cols - 1)

        for (ry in rStart..rEnd) {
            val offset = ry * cols
            for (rx in cStart..cEnd) {
                if (isFeltGrid[offset + rx]) interiorFelt++
                interiorTotal++
            }
        }
        val interiorRatio = if (interiorTotal > 0) interiorFelt.toFloat() / interiorTotal else 0f
        if (interiorRatio < 0.55f) return null

        // Verify outside-boundary contrast (rails/HUD should differ from felt along at least 3 edges)
        val railContrastScore = measureRailContrast(buffer, bounds, feltArgb, feltHsv)
        if (railContrastScore < 0.40f) return null

        val areaScore = ((tableW * tableH) / (w * h).toFloat()).coerceIn(0.15f, 0.85f)
        val confidence = (interiorRatio * 0.50f + railContrastScore * 0.35f + areaScore * 0.15f)
            .coerceIn(0f, 1f)
        val isValid = confidence >= 0.50f
        val cushionInset = if (isValid) {
            measureCushionInsetInsideBounds(buffer, bounds, feltArgb, feltHsv)
        } else {
            0f
        }

        return DetectedTable(
            bounds = bounds,
            feltColorArgb = feltArgb,
            feltHue = feltHsv[0],
            feltSaturation = feltHsv[1],
            feltValue = feltHsv[2],
            confidence = confidence,
            isValid = isValid,
            aspectRatio = aspect,
            cushionInsetPx = cushionInset
        )
    }

    private fun refineEdges1Px(
        buffer: PixelBuffer,
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        feltArgb: Int,
        feltHsv: FloatArray
    ): RectBounds {
        val w = buffer.width
        val h = buffer.height
        val hsv = FloatArray(3)
        val pad = max(14, min(w, h) / 45)

        fun scanHorizontal(startX: Int, endX: Int, dir: Int): Float {
            val yStart = (top + (bottom - top) * 0.18f).toInt().coerceIn(0, h - 1)
            val yEnd = (bottom - (bottom - top) * 0.18f).toInt().coerceIn(yStart + 1, h)
            val yStep = max(1, (yEnd - yStart) / 24)
            var bestX = startX
            var x = startX
            while (x in 0 until w && ((dir > 0 && x <= endX) || (dir < 0 && x >= endX))) {
                var hits = 0
                var count = 0
                var y = yStart
                while (y < yEnd) {
                    if (isFeltPixel(buffer.getPixel(x, y), feltArgb, feltHsv, hsv)) hits++
                    count++
                    y += yStep
                }
                if (count > 0 && hits.toFloat() / count >= 0.48f) {
                    bestX = x
                    break
                }
                x += dir
            }
            return bestX.toFloat()
        }

        fun scanVertical(startY: Int, endY: Int, dir: Int): Float {
            val xStart = (left + (right - left) * 0.14f).toInt().coerceIn(0, w - 1)
            val xEnd = (right - (right - left) * 0.14f).toInt().coerceIn(xStart + 1, w)
            val xStep = max(1, (xEnd - xStart) / 30)
            var bestY = startY
            var y = startY
            while (y in 0 until h && ((dir > 0 && y <= endY) || (dir < 0 && y >= endY))) {
                var hits = 0
                var count = 0
                var x = xStart
                while (x < xEnd) {
                    if (isFeltPixel(buffer.getPixel(x, y), feltArgb, feltHsv, hsv)) hits++
                    count++
                    x += xStep
                }
                if (count > 0 && hits.toFloat() / count >= 0.48f) {
                    bestY = y
                    break
                }
                y += dir
            }
            return bestY.toFloat()
        }

        val rLeft = scanHorizontal((left - pad).toInt().coerceAtLeast(0), (left + pad * 2).toInt().coerceAtMost(w - 1), 1)
        val rRight = scanHorizontal((right + pad).toInt().coerceAtMost(w - 1), (right - pad * 2).toInt().coerceAtLeast(0), -1)
        val rTop = scanVertical((top - pad).toInt().coerceAtLeast(0), (top + pad * 2).toInt().coerceAtMost(h - 1), 1)
        val rBottom = scanVertical((bottom + pad).toInt().coerceAtMost(h - 1), (bottom - pad * 2).toInt().coerceAtLeast(0), -1)

        return if (rRight > rLeft + 40f && rBottom > rTop + 40f) {
            RectBounds(rLeft, rTop, rRight, rBottom)
        } else {
            RectBounds(left, top, right, bottom)
        }
    }

    private fun measureRailContrast(
        buffer: PixelBuffer,
        bounds: RectBounds,
        feltArgb: Int,
        feltHsv: FloatArray
    ): Float {
        val w = buffer.width
        val h = buffer.height
        val hsv = FloatArray(3)
        val offset = max(4, (min(bounds.width, bounds.height) * 0.025f).toInt())
        var edgesWithRail = 0

        // Check outside Left, Right, Top, Bottom strips
        fun stripNonFeltRatio(xs: IntProgression, ys: IntProgression): Float {
            var nonFelt = 0
            var total = 0
            for (y in ys) {
                if (y !in 0 until h) continue
                for (x in xs) {
                    if (x !in 0 until w) continue
                    if (!isFeltPixel(buffer.getPixel(x, y), feltArgb, feltHsv, hsv)) nonFelt++
                    total++
                }
            }
            return if (total > 0) nonFelt.toFloat() / total else 0f
        }

        val yStep = max(2, (bounds.height / 16).toInt())
        val xStep = max(2, (bounds.width / 20).toInt())
        val yMidStart = (bounds.top + bounds.height * 0.15f).toInt()
        val yMidEnd = (bounds.bottom - bounds.height * 0.15f).toInt()
        val xMidStart = (bounds.left + bounds.width * 0.15f).toInt()
        val xMidEnd = (bounds.right - bounds.width * 0.15f).toInt()

        val lx = (bounds.left - offset).toInt()
        val rx = (bounds.right + offset).toInt()
        val ty = (bounds.top - offset).toInt()
        val by = (bounds.bottom + offset).toInt()

        if (lx >= 0 && stripNonFeltRatio(lx..lx, yMidStart..yMidEnd step yStep) >= 0.55f) edgesWithRail++
        if (rx < w && stripNonFeltRatio(rx..rx, yMidStart..yMidEnd step yStep) >= 0.55f) edgesWithRail++
        if (ty >= 0 && stripNonFeltRatio(xMidStart..xMidEnd step xStep, ty..ty) >= 0.55f) edgesWithRail++
        if (by < h && stripNonFeltRatio(xMidStart..xMidEnd step xStep, by..by) >= 0.55f) edgesWithRail++

        return edgesWithRail / 4f
    }

    private fun findLongestContiguousRun(
        counts: IntArray,
        threshold: Int,
        allowSmallGaps: Int
    ): Pair<Int, Int>? {
        var bestStart = -1
        var bestEnd = -1
        var curStart = -1
        var gapCount = 0

        for (i in counts.indices) {
            if (counts[i] >= threshold) {
                if (curStart == -1) curStart = i
                gapCount = 0
                val curLen = i - curStart + 1
                if (bestStart == -1 || curLen > (bestEnd - bestStart + 1)) {
                    bestStart = curStart
                    bestEnd = i
                }
            } else if (curStart != -1) {
                gapCount++
                if (gapCount > allowSmallGaps) {
                    curStart = -1
                    gapCount = 0
                }
            }
        }
        return if (bestStart >= 0 && bestEnd > bestStart) bestStart to bestEnd else null
    }

    private fun isFeltPixel(px: Int, feltArgb: Int, feltHsv: FloatArray, scratch: FloatArray): Boolean {
        ColorMath.rgbToHsv(px, scratch)
        val hueDiff = ColorMath.hueDistance(scratch[0], feltHsv[0])
        val satDiff = abs(scratch[1] - feltHsv[1])
        val valDiff = abs(scratch[2] - feltHsv[2])
        if (scratch[1] < 0.14f || scratch[2] < 0.14f) return false
        val feltLum = max(0.06f, ColorMath.luminance(feltArgb))
        val lumRatio = ColorMath.luminance(px) / feltLum
        return hueDiff <= 15f &&
            satDiff <= 0.36f &&
            valDiff <= 0.36f &&
            lumRatio in 0.35f..1.75f &&
            ColorMath.rgbDistance(px, feltArgb) <= 130f
    }

    private fun isCloseLayout(a: RectBounds, b: RectBounds, w: Int, h: Int): Boolean {
        val tolX = w * 0.12f
        val tolY = h * 0.12f
        return abs(a.left - b.left) <= tolX &&
            abs(a.right - b.right) <= tolX &&
            abs(a.top - b.top) <= tolY &&
            abs(a.bottom - b.bottom) <= tolY
    }

    /**
     * Uses calibrated 4-corner phone screen coordinates (scaled to current frame resolution)
     * and samples the dominant felt color inside the interior so BallDetector adapts to any table skin.
     */
    fun buildCalibratedTable(buffer: PixelBuffer, corners: TableCorners): DetectedTable {
        val scaled = corners.scaledTo(buffer.width, buffer.height)
        val rawBounds = scaled.toBounds()
        val clampedBounds = RectBounds(
            left = rawBounds.left.coerceIn(0f, (buffer.width - 2).toFloat()),
            top = rawBounds.top.coerceIn(0f, (buffer.height - 2).toFloat()),
            right = rawBounds.right.coerceIn(1f, (buffer.width - 1).toFloat()),
            bottom = rawBounds.bottom.coerceIn(1f, (buffer.height - 1).toFloat())
        )
        if (clampedBounds.width < 60f || clampedBounds.height < 60f) {
            return invalidTable("Calibrated table region too small for ${buffer.width}x${buffer.height}")
        }

        val (feltArgb, feltHsv) = sampleDominantFeltInsideBounds(buffer, clampedBounds)
        val cushionInset = measureCushionInsetInsideBounds(buffer, clampedBounds, feltArgb, feltHsv)
        return DetectedTable(
            bounds = clampedBounds,
            feltColorArgb = feltArgb,
            feltHue = feltHsv[0],
            feltSaturation = feltHsv[1],
            feltValue = feltHsv[2],
            confidence = 1f,
            isValid = true,
            aspectRatio = clampedBounds.width / max(1f, clampedBounds.height),
            corners = scaled,
            cushionInsetPx = cushionInset
        )
    }

    /**
     * Measures how many pixels inside the 4-corner outer rail rectangle lie the sloped cushion
     * highlight ridge + dark underside shadow (typically ~19.5px on 1600x720 8 Ball Pool tables).
     * Falls back cleanly for flat synthetic buffers that have no sloped cushion highlight.
     */
    private fun measureCushionInsetInsideBounds(
        buffer: PixelBuffer,
        bounds: RectBounds,
        feltArgb: Int,
        feltHsv: FloatArray
    ): Float {
        val minDim = min(bounds.width, bounds.height)
        val maxScan = max(12, (minDim * 0.056f).roundToInt())
        val minNose = max(8, (minDim * 0.022f).roundToInt())
        val maxNose = min(maxScan - 3, (minDim * 0.050f).roundToInt())
        val feltLum = max(0.08f, ColorMath.luminance(feltArgb))

        val xSamples = listOf(
            (bounds.left + bounds.width * 0.24f).roundToInt(),
            (bounds.left + bounds.width * 0.36f).roundToInt(),
            (bounds.left + bounds.width * 0.64f).roundToInt(),
            (bounds.left + bounds.width * 0.76f).roundToInt()
        )
        val ySamples = listOf(
            (bounds.top + bounds.height * 0.28f).roundToInt(),
            (bounds.top + bounds.height * 0.72f).roundToInt()
        )

        val detectedNosings = mutableListOf<Float>()
        var hasSlopedCushionSamples = false

        fun inspectRay(startX: Int, startY: Int, stepX: Int, stepY: Int) {
            if (maxNose <= minNose) return
            val lums = FloatArray(maxScan + 1)
            for (d in 0..maxScan) {
                val sx = (startX + stepX * d).coerceIn(0, buffer.width - 1)
                val sy = (startY + stepY * d).coerceIn(0, buffer.height - 1)
                lums[d] = ColorMath.luminance(buffer.getPixel(sx, sy))
            }

            // Detect real cushion nose signature: bright nose highlight ridge immediately before dark inner shadow
            var bestDrop = 0f
            var bestNoseD = -1
            for (d in minNose..maxNose) {
                val peakLum = lums[d]
                var innerMin = Float.MAX_VALUE
                for (k in 1..4) {
                    val idx = (d + k).coerceAtMost(maxScan)
                    if (lums[idx] < innerMin) innerMin = lums[idx]
                }
                val drop = peakLum - innerMin
                if (peakLum >= feltLum * 1.12f && innerMin <= feltLum * 0.94f && drop >= 0.14f && drop > bestDrop) {
                    bestDrop = drop
                    bestNoseD = d
                }
            }
            if (bestNoseD >= minNose) {
                hasSlopedCushionSamples = true
                detectedNosings.add(bestNoseD + 1.0f)
            }
        }

        for (sx in xSamples) {
            if (sx in 2 until buffer.width - 2) {
                inspectRay(sx, bounds.top.roundToInt(), 0, 1)
                inspectRay(sx, bounds.bottom.roundToInt(), 0, -1)
            }
        }
        for (sy in ySamples) {
            if (sy in 2 until buffer.height - 2) {
                inspectRay(bounds.left.roundToInt(), sy, 1, 0)
                inspectRay(bounds.right.roundToInt(), sy, -1, 0)
            }
        }

        if (detectedNosings.isNotEmpty() && hasSlopedCushionSamples) {
            val sorted = detectedNosings.sorted()
            return sorted[sorted.size / 2].coerceIn(minDim * 0.025f, minDim * 0.048f)
        }

        // Check if pixels just inside outer bounds are already uniform flat felt (synthetic buffer without cushion slope)
        val hsv = FloatArray(3)
        var immediateFlatHits = 0
        var immediateTotal = 0
        for (sx in xSamples) {
            val sy = (bounds.top + 3f).roundToInt().coerceIn(0, buffer.height - 1)
            val px = buffer.getPixel(sx.coerceIn(0, buffer.width - 1), sy)
            ColorMath.rgbToHsv(px, hsv)
            immediateTotal++
            if (ColorMath.hueDistance(hsv[0], feltHsv[0]) <= 12f && ColorMath.rgbDistance(px, feltArgb) <= 35f) {
                immediateFlatHits++
            }
        }
        if (immediateTotal > 0 && immediateFlatHits == immediateTotal) {
            return minDim * 0.018f
        }

        return minDim * 0.037f
    }

    private fun sampleDominantFeltInsideBounds(
        buffer: PixelBuffer,
        bounds: RectBounds
    ): Pair<Int, FloatArray> {
        val hueBins = 36
        val satBins = 4
        val valBins = 4
        val totalBins = hueBins * satBins * valBins
        val histCounts = IntArray(totalBins)
        val sumR = LongArray(totalBins)
        val sumG = LongArray(totalBins)
        val sumB = LongArray(totalBins)
        val hsv = FloatArray(3)

        val x0 = (bounds.left + bounds.width * 0.12f).toInt().coerceIn(0, buffer.width - 1)
        val x1 = (bounds.right - bounds.width * 0.12f).toInt().coerceIn(x0 + 1, buffer.width)
        val y0 = (bounds.top + bounds.height * 0.12f).toInt().coerceIn(0, buffer.height - 1)
        val y1 = (bounds.bottom - bounds.height * 0.12f).toInt().coerceIn(y0 + 1, buffer.height)
        val step = max(3, min(x1 - x0, y1 - y0) / 48)

        for (y in y0 until y1 step step) {
            for (x in x0 until x1 step step) {
                val px = buffer.getPixel(x, y)
                ColorMath.rgbToHsv(px, hsv)
                if (hsv[1] >= 0.18f && hsv[2] in 0.16f..0.92f) {
                    val hb = ((hsv[0] / 10f).toInt()).coerceIn(0, hueBins - 1)
                    val sb = ((hsv[1] * satBins).toInt()).coerceIn(0, satBins - 1)
                    val vb = ((hsv[2] * valBins).toInt()).coerceIn(0, valBins - 1)
                    val idx = (hb * satBins + sb) * valBins + vb
                    histCounts[idx]++
                    sumR[idx] += ColorMath.red(px).toLong()
                    sumG[idx] += ColorMath.green(px).toLong()
                    sumB[idx] += ColorMath.blue(px).toLong()
                }
            }
        }

        val bestBin = histCounts.indices.maxByOrNull { histCounts[it] } ?: -1
        if (bestBin < 0 || histCounts[bestBin] == 0) {
            val fallback = ColorMath.argb(63, 152, 186)
            return fallback to ColorMath.rgbToHsv(fallback)
        }

        val seedCount = histCounts[bestBin].coerceAtLeast(1)
        val seedArgb = ColorMath.argb(
            (sumR[bestBin] / seedCount).toInt(),
            (sumG[bestBin] / seedCount).toInt(),
            (sumB[bestBin] / seedCount).toInt()
        )
        val seedHsv = ColorMath.rgbToHsv(seedArgb)

        var mergedR = 0L
        var mergedG = 0L
        var mergedB = 0L
        var mergedCount = 0L
        for (b in 0 until totalBins) {
            val c = histCounts[b]
            if (c <= 0) continue
            val oArgb = ColorMath.argb(
                (sumR[b] / c).toInt(),
                (sumG[b] / c).toInt(),
                (sumB[b] / c).toInt()
            )
            val oHsv = ColorMath.rgbToHsv(oArgb)
            if (ColorMath.hueDistance(oHsv[0], seedHsv[0]) <= 12f &&
                abs(oHsv[2] - seedHsv[2]) <= 0.34f &&
                oHsv[1] >= 0.16f
            ) {
                mergedR += sumR[b]
                mergedG += sumG[b]
                mergedB += sumB[b]
                mergedCount += c
            }
        }

        val feltArgb = if (mergedCount > 0L) {
            ColorMath.argb(
                (mergedR / mergedCount).toInt(),
                (mergedG / mergedCount).toInt(),
                (mergedB / mergedCount).toInt()
            )
        } else {
            seedArgb
        }
        return feltArgb to ColorMath.rgbToHsv(feltArgb)
    }

    /**
     * Ultra-fast O(1) 12-point check verifying the cached locked table still matches the visible
     * felt color (avoids re-scanning the entire table every frame while allowing table switches).
     */
    fun hasMatchingLockedFelt(buffer: PixelBuffer, locked: DetectedTable): Boolean {
        if (!locked.isValid) return false
        val b = locked.bounds
        if (b.width < 40f || b.height < 40f) return false
        val feltHsv = floatArrayOf(locked.feltHue, locked.feltSaturation, locked.feltValue)
        val scratch = FloatArray(3)
        var matches = 0
        val xs = floatArrayOf(0.22f, 0.42f, 0.58f, 0.78f)
        val ys = floatArrayOf(0.26f, 0.50f, 0.74f)
        for (yf in ys) {
            val y = (b.top + b.height * yf).roundToInt().coerceIn(0, buffer.height - 1)
            for (xf in xs) {
                val x = (b.left + b.width * xf).roundToInt().coerceIn(0, buffer.width - 1)
                if (isFeltPixel(buffer.getPixel(x, y), locked.feltColorArgb, feltHsv, scratch)) {
                    matches++
                }
            }
        }
        return matches >= 4
    }

    private fun invalidTable(reason: String): DetectedTable = DetectedTable(
        bounds = RectBounds(0f, 0f, 0f, 0f),
        feltColorArgb = 0,
        feltHue = 0f,
        feltSaturation = 0f,
        feltValue = 0f,
        confidence = 0f,
        isValid = false,
        aspectRatio = 0f,
        failureReason = reason
    )
}

/**
 * Computes the six pocket centers directly from the calibrated 4-corner table bounds
 * without multi-frame scanning or blocking verification delays.
 */
object TablePocketMapper {

    fun pocketsFromTable(table: DetectedTable?): PocketDetectionResult {
        if (table == null || !table.isValid) {
            return PocketDetectionResult(
                status = DetectionStatus.FAILED,
                pockets = emptyList(),
                verifiedCount = 0,
                statusMessage = "Waiting for table"
            )
        }

        val bounds = table.bounds
        val corners = table.corners
        val minDim = min(bounds.width, bounds.height)
        val expectedRadius = max(10f, minDim * 0.045f)
        val isPortrait = bounds.height > bounds.width * 1.1f

        val positions: List<Pair<PocketId, Pt>> = if (corners != null && !isPortrait) {
            val effectiveInset = max(minDim * 0.028f, table.cushionInsetPx)
            val cornerShift = effectiveInset * 0.50f
            val midTopX = (corners.p1TopLeft.x + corners.p4TopRight.x) * 0.5f
            val midTopY = (corners.p1TopLeft.y + corners.p4TopRight.y) * 0.5f + effectiveInset * 0.12f
            val midBotX = (corners.p2BottomLeft.x + corners.p3BottomRight.x) * 0.5f
            val midBotY = (corners.p2BottomLeft.y + corners.p3BottomRight.y) * 0.5f - effectiveInset * 0.05f
            listOf(
                PocketId.TOP_LEFT to Pt(corners.p1TopLeft.x + cornerShift, corners.p1TopLeft.y + cornerShift),
                PocketId.TOP_MIDDLE to Pt(midTopX, midTopY),
                PocketId.TOP_RIGHT to Pt(corners.p4TopRight.x - cornerShift, corners.p4TopRight.y + cornerShift),
                PocketId.BOTTOM_RIGHT to Pt(corners.p3BottomRight.x - cornerShift, corners.p3BottomRight.y - cornerShift),
                PocketId.BOTTOM_MIDDLE to Pt(midBotX, midBotY),
                PocketId.BOTTOM_LEFT to Pt(corners.p2BottomLeft.x + cornerShift, corners.p2BottomLeft.y - cornerShift)
            )
        } else if (!isPortrait) {
            listOf(
                PocketId.TOP_LEFT to Pt(bounds.left, bounds.top),
                PocketId.TOP_MIDDLE to Pt(bounds.centerX, bounds.top),
                PocketId.TOP_RIGHT to Pt(bounds.right, bounds.top),
                PocketId.BOTTOM_RIGHT to Pt(bounds.right, bounds.bottom),
                PocketId.BOTTOM_MIDDLE to Pt(bounds.centerX, bounds.bottom),
                PocketId.BOTTOM_LEFT to Pt(bounds.left, bounds.bottom)
            )
        } else {
            val midY = bounds.centerY
            listOf(
                PocketId.TOP_LEFT to Pt(bounds.left, bounds.top),
                PocketId.TOP_MIDDLE to Pt(bounds.right, bounds.top),
                PocketId.TOP_RIGHT to Pt(bounds.right, midY),
                PocketId.BOTTOM_RIGHT to Pt(bounds.right, bounds.bottom),
                PocketId.BOTTOM_MIDDLE to Pt(bounds.left, bounds.bottom),
                PocketId.BOTTOM_LEFT to Pt(bounds.left, midY)
            )
        }

        val candidates = positions.map { (id, pt) ->
            PocketCandidate(
                id = id,
                index = id.index,
                center = pt,
                radius = expectedRadius,
                confidence = 1f,
                passed = true
            )
        }

        return PocketDetectionResult(
            status = if (corners != null) DetectionStatus.MANUAL_CALIBRATED else DetectionStatus.VERIFIED,
            pockets = candidates,
            verifiedCount = 6,
            statusMessage = "Table ${bounds.width.roundToInt()}x${bounds.height.roundToInt()} Locked",
            isManualCalibration = corners != null
        )
    }
}
