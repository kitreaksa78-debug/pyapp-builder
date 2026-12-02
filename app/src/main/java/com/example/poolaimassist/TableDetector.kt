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
            .take(6)

        if (candidates.isEmpty()) {
            return invalidTable("No dominant pool felt color detected")
        }

        var bestCandidate: DetectedTable? = null
        var bestScore = -1f

        val testedHues = mutableListOf<Float>()
        for (bin in candidates) {
            val count = histCounts[bin].coerceAtLeast(1)
            val avgR = (sumR[bin] / count).toInt()
            val avgG = (sumG[bin] / count).toInt()
            val avgB = (sumB[bin] / count).toInt()
            val feltArgb = ColorMath.argb(avgR, avgG, avgB)
            val feltHsv = ColorMath.rgbToHsv(feltArgb)

            if (testedHues.any { ColorMath.hueDistance(it, feltHsv[0]) < 16f }) continue
            testedHues.add(feltHsv[0])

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

        return DetectedTable(
            bounds = bounds,
            feltColorArgb = feltArgb,
            feltHue = feltHsv[0],
            feltSaturation = feltHsv[1],
            feltValue = feltHsv[2],
            confidence = confidence,
            isValid = confidence >= 0.50f,
            aspectRatio = aspect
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
        val pad = 10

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
        if (scratch[1] < 0.14f || scratch[2] < 0.12f) return false
        return hueDiff <= 16f && satDiff <= 0.24f && valDiff <= 0.16f &&
            ColorMath.rgbDistance(px, feltArgb) <= 48f
    }

    private fun isCloseLayout(a: RectBounds, b: RectBounds, w: Int, h: Int): Boolean {
        val tolX = w * 0.12f
        val tolY = h * 0.12f
        return abs(a.left - b.left) <= tolX &&
            abs(a.right - b.right) <= tolX &&
            abs(a.top - b.top) <= tolY &&
            abs(a.bottom - b.bottom) <= tolY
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

class SixPocketDetector {

    private var smoothedPockets: MutableMap<PocketId, PocketCandidate> = mutableMapOf()
    private var scanFrameCount: Int = 0
    private var lastTableBounds: RectBounds? = null

    fun reset() {
        smoothedPockets.clear()
        scanFrameCount = 0
        lastTableBounds = null
    }

    fun detect(
        buffer: PixelBuffer,
        table: DetectedTable?,
        manualCalibration: SavedPocketCalibration? = null,
        singleFrameMode: Boolean = false
    ): PocketDetectionResult {
        if (table == null || !table.isValid) {
            reset()
            return PocketDetectionResult(
                status = DetectionStatus.FAILED,
                pockets = emptyList(),
                verifiedCount = 0,
                statusMessage = "Table boundaries unavailable — cannot verify six pockets",
                failureSummary = table?.failureReason ?: "No valid table detected"
            )
        }

        // Check if table layout shifted drastically -> invalidate smoothing
        val prevTable = lastTableBounds
        if (prevTable != null && !CalibrationStore.isLayoutCompatible(prevTable, table.bounds)) {
            smoothedPockets.clear()
            scanFrameCount = 0
        }
        lastTableBounds = table.bounds

        // If user explicitly provided layout-compatible manual calibration as fallback
        if (manualCalibration != null && manualCalibration.pockets.size == 6) {
            val expectedRadius = max(12f, min(table.bounds.width, table.bounds.height) * 0.045f)
            val calibrated = PocketId.entries.mapIndexed { idx, id ->
                PocketCandidate(
                    id = id,
                    index = id.index,
                    center = manualCalibration.pockets[idx],
                    radius = expectedRadius,
                    confidence = 1f,
                    passed = true,
                    darknessScore = 1f,
                    edgeScore = 1f,
                    railFeltScore = 1f,
                    shapeScore = 1f
                )
            }
            return PocketDetectionResult(
                status = DetectionStatus.MANUAL_CALIBRATED,
                pockets = calibrated,
                verifiedCount = 6,
                statusMessage = "MANUAL CALIBRATION ACTIVE (6/6)",
                isManualCalibration = true
            )
        }

        scanFrameCount++
        val initialAnchors = computeInitialPocketAnchors(table.bounds)
        val expectedRadius = max(10f, min(table.bounds.width, table.bounds.height) * 0.044f)
        val searchRadius = expectedRadius * 1.45f

        val evaluated = initialAnchors.map { (id, anchor) ->
            val candidate = inspectPocketRegion(
                buffer = buffer,
                table = table,
                id = id,
                anchor = anchor,
                expectedRadius = expectedRadius,
                searchRadius = searchRadius
            )
            smoothPocket(candidate)
        }

        val passedCount = evaluated.count { it.passed }
        val failedList = evaluated.filter { !it.passed }

        // Prevent staying stuck indefinitely in SCANNING
        val status: DetectionStatus
        val statusMessage: String
        val failureSummary: String?

        when {
            passedCount == 6 -> {
                status = DetectionStatus.VERIFIED
                statusMessage = "SIX POCKETS VERIFIED"
                failureSummary = null
            }
            !singleFrameMode && scanFrameCount < 3 -> {
                status = DetectionStatus.SCANNING
                val nextIndex = (failedList.firstOrNull()?.index ?: 1).coerceIn(1, 6)
                statusMessage = "SCANNING SIX POCKETS... POCKET $nextIndex/6"
                failureSummary = null
            }
            passedCount > 0 -> {
                status = DetectionStatus.PARTIAL
                val failedLabels = failedList.joinToString(", ") { "P${it.index} (${it.id.label})" }
                statusMessage = "POCKET $passedCount/6 VERIFIED — Failed: $failedLabels"
                failureSummary = failedList.joinToString("; ") {
                    "P${it.index} ${it.id.label}: ${it.failureReason ?: "Low confidence"}"
                }
            }
            else -> {
                status = DetectionStatus.FAILED
                statusMessage = "POCKET DETECTION FAILED (0/6)"
                failureSummary = failedList.joinToString("; ") {
                    "P${it.index} ${it.id.label}: ${it.failureReason ?: "No pocket opening found"}"
                }
            }
        }

        return PocketDetectionResult(
            status = status,
            pockets = evaluated,
            verifiedCount = passedCount,
            statusMessage = statusMessage,
            failureSummary = failureSummary,
            isManualCalibration = false
        )
    }

    private fun computeInitialPocketAnchors(bounds: RectBounds): List<Pair<PocketId, Pt>> {
        val midX = bounds.centerX
        val isPortrait = bounds.height > bounds.width * 1.1f
        return if (!isPortrait) {
            listOf(
                PocketId.TOP_LEFT to Pt(bounds.left, bounds.top),
                PocketId.TOP_MIDDLE to Pt(midX, bounds.top),
                PocketId.TOP_RIGHT to Pt(bounds.right, bounds.top),
                PocketId.BOTTOM_RIGHT to Pt(bounds.right, bounds.bottom),
                PocketId.BOTTOM_MIDDLE to Pt(midX, bounds.bottom),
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
    }

    private fun inspectPocketRegion(
        buffer: PixelBuffer,
        table: DetectedTable,
        id: PocketId,
        anchor: Pt,
        expectedRadius: Float,
        searchRadius: Float
    ): PocketCandidate {
        val w = buffer.width
        val h = buffer.height

        val minX = (anchor.x - searchRadius).toInt().coerceIn(0, w - 1)
        val maxX = (anchor.x + searchRadius).toInt().coerceIn(minX, w - 1)
        val minY = (anchor.y - searchRadius).toInt().coerceIn(0, h - 1)
        val maxY = (anchor.y + searchRadius).toInt().coerceIn(minY, h - 1)

        // Step 1: Collect very dark candidate pixels inside pocket search region
        val feltLum = ColorMath.luminance(table.feltColorArgb)
        val darkThreshold = min(0.18f, max(0.08f, feltLum * 0.58f))
        var sumWX = 0.0
        var sumWY = 0.0
        var sumWeight = 0.0
        var darkCount = 0
        var totalSamples = 0

        val darkXs = mutableListOf<Int>()
        val darkYs = mutableListOf<Int>()
        val step = max(1, (expectedRadius / 10f).toInt())

        for (y in minY..maxY step step) {
            for (x in minX..maxX step step) {
                val dx = x - anchor.x
                val dy = y - anchor.y
                if (dx * dx + dy * dy > searchRadius * searchRadius) continue
                totalSamples++
                val px = buffer.getPixel(x, y)
                val lum = ColorMath.luminance(px)
                if (lum <= darkThreshold) {
                    val weight = (darkThreshold - lum + 0.05f).toDouble()
                    sumWX += x * weight
                    sumWY += y * weight
                    sumWeight += weight
                    darkCount++
                    darkXs.add(x)
                    darkYs.add(y)
                }
            }
        }

        if (totalSamples == 0 || darkCount < 4 || sumWeight <= 0.0) {
            return PocketCandidate(
                id = id,
                index = id.index,
                center = anchor,
                radius = expectedRadius,
                confidence = 0.08f,
                passed = false,
                darknessScore = 0f,
                edgeScore = 0f,
                railFeltScore = 0f,
                shapeScore = 0f,
                failureReason = "No dark pocket opening detected"
            )
        }

        // Refined pocket center from dark pixel center-of-mass
        val refinedX = (sumWX / sumWeight).toFloat()
        val refinedY = (sumWY / sumWeight).toFloat()
        val refinedCenter = Pt(refinedX, refinedY)

        // Step 2: Darkness score inside core circle (0.65 * expectedRadius)
        var coreDarkSum = 0f
        var coreSamples = 0
        val coreR = max(3f, expectedRadius * 0.65f)
        for (dy in (-coreR.toInt())..(coreR.toInt()) step max(1, step)) {
            for (dx in (-coreR.toInt())..(coreR.toInt()) step max(1, step)) {
                if (dx * dx + dy * dy > coreR * coreR) continue
                val sx = (refinedX + dx).toInt().coerceIn(0, w - 1)
                val sy = (refinedY + dy).toInt().coerceIn(0, h - 1)
                coreDarkSum += ColorMath.luminance(buffer.getPixel(sx, sy))
                coreSamples++
            }
        }
        val meanCoreLum = if (coreSamples > 0) coreDarkSum / coreSamples else 1f
        val darkRef = max(0.20f, feltLum * 0.72f)
        val darknessScore = ((darkRef - meanCoreLum) / max(0.12f, feltLum * 0.65f)).coerceIn(0f, 1f)

        // Step 3: Pocket edge & nearby rail/felt consistency along 16 radial angles
        val ringR = expectedRadius * 1.35f
        val feltHsv = FloatArray(3).apply {
            this[0] = table.feltHue
            this[1] = table.feltSaturation
            this[2] = table.feltValue
        }
        val scratch = FloatArray(3)
        var brighterRimHits = 0
        var inwardTotal = 0
        var inwardFeltHits = 0
        var outwardTotal = 0
        var outwardRailHits = 0

        val toTableCenter = (table.bounds.center - refinedCenter).normalized()
        val rimContrastDelta = max(0.06f, feltLum * 0.30f)

        for (i in 0 until 16) {
            val angle = (i * 2.0 * PI / 16.0).toFloat()
            val dir = Pt(cos(angle), sin(angle))
            val sx = (refinedX + dir.x * ringR).toInt().coerceIn(0, w - 1)
            val sy = (refinedY + dir.y * ringR).toInt().coerceIn(0, h - 1)
            val px = buffer.getPixel(sx, sy)
            val ringLum = ColorMath.luminance(px)
            if (ringLum - meanCoreLum >= rimContrastDelta) {
                brighterRimHits++
            }

            val outerR = expectedRadius * 1.70f
            val ox = (refinedX + dir.x * outerR).toInt().coerceIn(0, w - 1)
            val oy = (refinedY + dir.y * outerR).toInt().coerceIn(0, h - 1)
            val opx = buffer.getPixel(ox, oy)
            ColorMath.rgbToHsv(opx, scratch)
            val isFelt = scratch[1] >= 0.14f &&
                ColorMath.hueDistance(scratch[0], feltHsv[0]) <= 22f &&
                ColorMath.rgbDistance(opx, table.feltColorArgb) <= 85f

            val align = dir.dot(toTableCenter)
            if (align > 0.25f) {
                inwardTotal++
                if (isFelt) inwardFeltHits++
            } else if (align < -0.25f) {
                outwardTotal++
                if (!isFelt) outwardRailHits++
            }
        }

        val edgeScore = (brighterRimHits / 12f).coerceIn(0f, 1f)
        val inwardRatio = if (inwardTotal > 0) inwardFeltHits.toFloat() / inwardTotal else 0f
        val outwardRatio = if (outwardTotal > 0) outwardRailHits.toFloat() / outwardTotal else 0f
        val railFeltScore = (inwardRatio * 0.60f + outwardRatio * 0.40f).coerceIn(0f, 1f)

        // Step 4: Shape & compactness consistency (reject long shadow bars or giant dark blobs)
        var minDX = Int.MAX_VALUE
        var maxDX = Int.MIN_VALUE
        var minDY = Int.MAX_VALUE
        var maxDY = Int.MIN_VALUE
        var withinExpected = 0
        for (i in darkXs.indices) {
            val dx = darkXs[i]
            val dy = darkYs[i]
            if (dx < minDX) minDX = dx
            if (dx > maxDX) maxDX = dx
            if (dy < minDY) minDY = dy
            if (dy > maxDY) maxDY = dy
            val dist = hypot((dx - refinedX).toDouble(), (dy - refinedY).toDouble()).toFloat()
            if (dist <= expectedRadius * 1.25f) withinExpected++
        }
        val spanW = max(1, maxDX - minDX + step).toFloat()
        val spanH = max(1, maxDY - minDY + step).toFloat()
        val aspectBalance = min(spanW, spanH) / max(spanW, spanH)
        val concentration = withinExpected.toFloat() / max(1, darkXs.size)
        val estimatedDiameter = (spanW + spanH) * 0.5f
        val sizeMatch = (1f - abs(estimatedDiameter - expectedRadius * 1.6f) / (expectedRadius * 2.2f))
            .coerceIn(0f, 1f)
        val shapeScore = (aspectBalance * 0.40f + concentration * 0.35f + sizeMatch * 0.25f)
            .coerceIn(0f, 1f)

        // Position consistency: refined center must not drift wildly outside search radius
        val driftRatio = refinedCenter.distanceTo(anchor) / max(1f, searchRadius)
        val positionScore = (1f - driftRatio * 0.7f).coerceIn(0f, 1f)

        val confidence = (
            darknessScore * 0.34f +
                edgeScore * 0.24f +
                railFeltScore * 0.22f +
                shapeScore * 0.14f +
                positionScore * 0.06f
            ).coerceIn(0f, 1f)

        val failureReason = when {
            darknessScore < 0.32f -> "Pocket opening too bright or obscured"
            edgeScore < 0.28f -> "Weak pocket rim contrast (possible shadow or banner)"
            railFeltScore < 0.30f -> "Missing surrounding felt/rail signature"
            shapeScore < 0.30f -> "Irregular or elongated dark region"
            confidence < 0.50f -> "Low combined pocket confidence (${(confidence * 100).roundToInt()}%)"
            else -> null
        }

        val passed = failureReason == null && confidence >= 0.50f

        return PocketCandidate(
            id = id,
            index = id.index,
            center = refinedCenter,
            radius = expectedRadius,
            confidence = confidence,
            passed = passed,
            darknessScore = darknessScore,
            edgeScore = edgeScore,
            railFeltScore = railFeltScore,
            shapeScore = shapeScore,
            failureReason = failureReason
        )
    }

    private fun smoothPocket(candidate: PocketCandidate): PocketCandidate {
        val prev = smoothedPockets[candidate.id]
        val result = if (prev != null && candidate.passed && prev.passed &&
            prev.center.distanceTo(candidate.center) <= candidate.radius * 1.4f
        ) {
            val alpha = 0.35f
            candidate.copy(
                center = Pt(
                    prev.center.x + (candidate.center.x - prev.center.x) * alpha,
                    prev.center.y + (candidate.center.y - prev.center.y) * alpha
                ),
                confidence = prev.confidence * 0.4f + candidate.confidence * 0.6f
            )
        } else {
            candidate
        }
        smoothedPockets[candidate.id] = result
        return result
    }
}
