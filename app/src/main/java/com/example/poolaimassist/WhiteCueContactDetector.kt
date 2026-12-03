package com.example.poolaimassist

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Lightweight two-stage detector for low-memory Android devices.
 *
 * Stage 1 finds only the white cue ball (not every ball on the table).
 * Stage 2 looks only along the detected white guideline for the first local
 * circular object boundary. It does not classify object-ball colours/numbers.
 */
class WhiteCueDetector {
    private val hsv = FloatArray(3)
    private val ringAngles = FloatArray(24) { i -> (2.0 * PI * i / 24.0).toFloat() }
    private val innerRadii = floatArrayOf(0.42f, 0.70f)
    private var lastCueCenter: Pt? = null
    private var frameCounter = 0

    fun reset() {
        lastCueCenter = null
        frameCounter = 0
    }

    /** Remember the cue selected by the live-line detector to make later frames cheap. */
    fun rememberCue(center: Pt) {
        lastCueCenter = center
    }

    fun detectCandidates(buffer: PixelBuffer, table: DetectedTable?, maxCandidates: Int = 4): List<Ball> {
        if (table == null || !table.isValid || buffer.width < 100 || buffer.height < 100) return emptyList()

        val b = table.bounds
        val radius = (b.height * 0.027f).coerceIn(6f, 25f)
        val step = 2
        val fullLeft = (b.left + radius * 1.4f).roundToInt().coerceIn(0, buffer.width - 1)
        val fullRight = (b.right - radius * 1.4f).roundToInt().coerceIn(fullLeft + 1, buffer.width - 1)
        val fullTop = (b.top + radius * 1.4f).roundToInt().coerceIn(0, buffer.height - 1)
        val fullBottom = (b.bottom - radius * 1.4f).roundToInt().coerceIn(fullTop + 1, buffer.height - 1)

        frameCounter++
        val previous = lastCueCenter
        val doFullScan = previous == null || frameCounter % 30 == 0
        var left = fullLeft
        var right = fullRight
        var top = fullTop
        var bottom = fullBottom
        if (previous != null && frameCounter % 30 != 0) {
            val roi = radius * 2.5f
            left = max(fullLeft, (previous.x - roi).roundToInt())
            right = min(fullRight, (previous.x + roi).roundToInt())
            top = max(fullTop, (previous.y - roi).roundToInt())
            bottom = min(fullBottom, (previous.y + roi).roundToInt())
        }

        var candidates = scanCandidates(buffer, table, radius, step, left, right, top, bottom, maxCandidates)
        // If the cue moved after a shot or the local patch was occluded, reacquire globally.
        if (candidates.isEmpty() && !doFullScan) {
            candidates = scanCandidates(buffer, table, radius, step, fullLeft, fullRight, fullTop, fullBottom, maxCandidates)
        }

        val refinedCandidates = candidates.sortedByDescending { it.second }.take(maxCandidates).mapNotNull { item ->
            var bestCenter = item.first
            var bestScore = item.second
            val refineRange = max(3, (radius * 0.48f).roundToInt())
            val x0 = item.first.x.roundToInt()
            val y0 = item.first.y.roundToInt()
            for (ry in -refineRange..refineRange) {
                for (rx in -refineRange..refineRange) {
                    val px = (x0 + rx).coerceIn(left, right)
                    val py = (y0 + ry).coerceIn(top, bottom)
                    if (!isBrightNeutral(buffer.getPixel(px, py))) continue
                    val score = scoreWhiteDisc(buffer, px.toFloat(), py.toFloat(), radius, table)
                    if (score > bestScore) {
                        bestScore = score
                        bestCenter = Pt(px.toFloat(), py.toFloat())
                    }
                }
            }
            if (bestScore < 0.69f) null else bestCenter to bestScore
        }.sortedByDescending { it.second }

        return refinedCandidates.mapIndexed { index, item ->
            Ball(
                id = 100 + index,
                center = item.first,
                radius = radius,
                type = BallType.CUE,
                displayColorArgb = ColorMath.argb(248, 249, 250),
                colorName = "White cue",
                label = "CUE",
                detectionConfidence = item.second.coerceIn(0.4f, 0.99f)
            )
        }
    }

    private fun scanCandidates(
        buffer: PixelBuffer,
        table: DetectedTable,
        radius: Float,
        step: Int,
        left: Int,
        right: Int,
        top: Int,
        bottom: Int,
        maxCandidates: Int
    ): ArrayList<Pair<Pt, Float>> {
        val candidates = ArrayList<Pair<Pt, Float>>(maxCandidates * 3)
        var y = top
        while (y <= bottom) {
            var x = left
            while (x <= right) {
                if (isBrightNeutral(buffer.getPixel(x, y))) {
                    val score = scoreWhiteDisc(buffer, x.toFloat(), y.toFloat(), radius, table)
                    if (score >= 0.69f) {
                        val center = Pt(x.toFloat(), y.toFloat())
                        if (candidates.none { it.first.distanceTo(center) < radius * 1.05f }) {
                            candidates.add(center to score)
                            candidates.sortByDescending { it.second }
                            while (candidates.size > maxCandidates * 3) candidates.removeAt(candidates.lastIndex)
                        }
                    }
                }
                x += step
            }
            y += step
        }
        return candidates
    }

    private fun scoreWhiteDisc(
        buffer: PixelBuffer,
        cx: Float,
        cy: Float,
        radius: Float,
        table: DetectedTable
    ): Float {
        var innerWhite = 0
        var outerFelt = 0
        var innerTotal = 0
        var outerTotal = 0
        for (a in ringAngles.indices) {
            val c = cos(ringAngles[a])
            val s = sin(ringAngles[a])
            for (rr in innerRadii) {
                val x = (cx + c * radius * rr).roundToInt().coerceIn(0, buffer.width - 1)
                val y = (cy + s * radius * rr).roundToInt().coerceIn(0, buffer.height - 1)
                innerTotal++
                if (isBrightNeutral(buffer.getPixel(x, y))) innerWhite++
            }
            val ox = (cx + c * radius * 1.20f).roundToInt().coerceIn(0, buffer.width - 1)
            val oy = (cy + s * radius * 1.20f).roundToInt().coerceIn(0, buffer.height - 1)
            outerTotal++
            if (isFelt(buffer.getPixel(ox, oy), table)) outerFelt++
        }
        val inner = innerWhite.toFloat() / max(1, innerTotal)
        val outer = outerFelt.toFloat() / max(1, outerTotal)
        var circularEdgeSupport = 0
        for (angle in ringAngles) {
            val c = cos(angle)
            val s = sin(angle)
            val ix = (cx + c * radius * 0.70f).roundToInt().coerceIn(0, buffer.width - 1)
            val iy = (cy + s * radius * 0.70f).roundToInt().coerceIn(0, buffer.height - 1)
            val ox = (cx + c * radius * 1.30f).roundToInt().coerceIn(0, buffer.width - 1)
            val oy = (cy + s * radius * 1.30f).roundToInt().coerceIn(0, buffer.height - 1)
            if (isBrightNeutral(buffer.getPixel(ix, iy)) && !isBrightNeutral(buffer.getPixel(ox, oy))) {
                circularEdgeSupport++
            }
        }
        val edge = circularEdgeSupport.toFloat() / max(1, ringAngles.size)
        // The game guideline and embossed table text can be bright; a real cue ball
        // has a much more complete circular white-to-background boundary.
        if (edge < 0.68f) return 0f
        return (inner * 0.58f + outer * 0.22f + edge * 0.20f)
    }

    private fun isBrightNeutral(pixel: Int): Boolean {
        ColorMath.rgbToHsv(pixel, hsv)
        return hsv[2] >= 0.64f && hsv[1] <= 0.34f
    }

    private fun isFelt(pixel: Int, table: DetectedTable): Boolean {
        ColorMath.rgbToHsv(pixel, hsv)
        if (hsv[1] < 0.12f || hsv[2] < 0.12f) return false
        val refLum = max(0.05f, ColorMath.luminance(table.feltColorArgb))
        val lumRatio = ColorMath.luminance(pixel) / refLum
        return ColorMath.hueDistance(hsv[0], table.feltHue) <= 18f &&
            kotlin.math.abs(hsv[1] - table.feltSaturation) <= 0.42f &&
            kotlin.math.abs(hsv[2] - table.feltValue) <= 0.42f &&
            lumRatio in 0.30f..1.85f &&
            ColorMath.rgbDistance(pixel, table.feltColorArgb) <= 145f
    }
}

class LocalContactDetector {
    private val hsv = FloatArray(3)
    private val angles = FloatArray(16) { i -> (2.0 * PI * i / 16.0).toFloat() }
    private val innerRadii = floatArrayOf(0.38f, 0.68f)

    /**
     * Search a narrow corridor around the white aim ray. The first circular,
     * non-felt patch with a felt outer ring is returned as an unclassified target.
     */
    fun detectFirstContact(
        buffer: PixelBuffer,
        table: DetectedTable?,
        aim: DetectedAimLine
    ): Ball? {
        if (table == null || !table.isValid) return null

        val cue = aim.cueBall
        val radius = cue.radius.coerceIn(5f, 28f)
        val dir = aim.direction.normalized()
        if (dir.length() < 0.9f) return null

        val perp = Pt(-dir.y, dir.x)
        val bounds = table.bounds.inset(radius * 0.55f, radius * 0.55f)
        val maxRay = rayDistanceToBounds(cue.center, dir, bounds).coerceAtLeast(radius * 3f)
        val lineEndDist = aim.lineEndPoint?.let { (it - cue.center).dot(dir) }
        // The guideline can disappear under the target ball. Continue a short distance
        // beyond its last visible pixel, but never scan beyond the table.
        val searchEnd = min(maxRay, (lineEndDist?.coerceAtLeast(0f) ?: maxRay) + radius * 3.2f)
        val start = radius * 1.65f
        val step = max(2f, radius * 0.22f)

        // A cut shot's target centre is not on the cue ray. The ray can pass as far as
        // (cueRadius + objectRadius) from that centre and still make contact. Search the
        // complete local collision corridor rather than the old narrow +/-0.48r strip.
        val maxLateral = radius * 1.75f
        val lateralStep = max(2f, radius * 0.28f)
        val lateralOffsets = mutableListOf<Float>()
        var lateral = -maxLateral
        while (lateral <= maxLateral + 0.01f) {
            lateralOffsets.add(lateral)
            lateral += lateralStep
        }
        if (lateralOffsets.none { kotlin.math.abs(it) < 0.01f }) lateralOffsets.add(0f)

        var d = start
        while (d <= searchEnd) {
            var bestAtThisDistance: Pair<Pt, Float>? = null
            for (offset in lateralOffsets) {
                val center = cue.center + dir * d + perp * offset
                if (!bounds.contains(center, margin = radius * 0.75f)) continue

                val (score, fill) = scoreLocalCircle(buffer, center, radius, table)
                if (fill >= 0.84f && score >= 0.73f) {
                    if (bestAtThisDistance == null || score > bestAtThisDistance.second) {
                        bestAtThisDistance = center to score
                    }
                }
            }

            // Stop at the first plausible target along the ray. Refine only locally so a
            // later, brighter ball cannot replace the actual first contact.
            if (bestAtThisDistance != null) {
                var bestCenter = bestAtThisDistance.first
                var bestScore = bestAtThisDistance.second
                val refine = max(2, (radius * 0.22f).roundToInt())
                val cx = bestCenter.x.roundToInt()
                val cy = bestCenter.y.roundToInt()
                for (ry in -refine..refine) {
                    for (rx in -refine..refine) {
                        val candidate = Pt(
                            (cx + rx).toFloat(),
                            (cy + ry).toFloat()
                        )
                        val (score, fill) = scoreLocalCircle(buffer, candidate, radius, table)
                        if (fill >= 0.84f && score > bestScore) {
                            bestCenter = candidate
                            bestScore = score
                        }
                    }
                }

                return Ball(
                    id = 200,
                    center = bestCenter,
                    radius = radius,
                    type = BallType.UNKNOWN,
                    displayColorArgb = ColorMath.argb(0, 229, 255),
                    colorName = "Local contact",
                    label = "CONTACT",
                    detectionConfidence = bestScore.coerceIn(0.4f, 0.95f)
                )
            }
            d += step
        }
        return null
    }

    private fun scoreLocalCircle(
        buffer: PixelBuffer,
        center: Pt,
        radius: Float,
        table: DetectedTable
    ): Pair<Float, Float> {
        var insideObject = 0
        var outerFelt = 0
        var insideTotal = 0
        var outerTotal = 0
        if (!isFelt(buffer.getPixel(center.x.roundToInt(), center.y.roundToInt()), table)) {
            insideObject++
        }
        insideTotal++
        for (a in angles.indices) {
            val c = cos(angles[a])
            val s = sin(angles[a])
            for (rr in innerRadii) {
                val x = (center.x + c * radius * rr).roundToInt().coerceIn(0, buffer.width - 1)
                val y = (center.y + s * radius * rr).roundToInt().coerceIn(0, buffer.height - 1)
                insideTotal++
                if (!isFelt(buffer.getPixel(x, y), table)) insideObject++
            }
            val ox = (center.x + c * radius * 1.65f).roundToInt().coerceIn(0, buffer.width - 1)
            val oy = (center.y + s * radius * 1.65f).roundToInt().coerceIn(0, buffer.height - 1)
            outerTotal++
            if (isFelt(buffer.getPixel(ox, oy), table)) outerFelt++
        }
        val inside = insideObject.toFloat() / max(1, insideTotal)
        val outside = outerFelt.toFloat() / max(1, outerTotal)
        return (inside * 0.72f + outside * 0.28f) to inside
    }

    private fun isFelt(pixel: Int, table: DetectedTable): Boolean {
        ColorMath.rgbToHsv(pixel, hsv)
        if (hsv[1] < 0.12f || hsv[2] < 0.12f) return false
        val refLum = max(0.05f, ColorMath.luminance(table.feltColorArgb))
        val lumRatio = ColorMath.luminance(pixel) / refLum
        return ColorMath.hueDistance(hsv[0], table.feltHue) <= 18f &&
            kotlin.math.abs(hsv[1] - table.feltSaturation) <= 0.42f &&
            kotlin.math.abs(hsv[2] - table.feltValue) <= 0.42f &&
            lumRatio in 0.30f..1.85f &&
            ColorMath.rgbDistance(pixel, table.feltColorArgb) <= 145f
    }

    private fun rayDistanceToBounds(origin: Pt, dir: Pt, bounds: RectBounds): Float {
        var best = Float.MAX_VALUE
        if (dir.x > 1e-5f) best = min(best, (bounds.right - origin.x) / dir.x)
        if (dir.x < -1e-5f) best = min(best, (bounds.left - origin.x) / dir.x)
        if (dir.y > 1e-5f) best = min(best, (bounds.bottom - origin.y) / dir.y)
        if (dir.y < -1e-5f) best = min(best, (bounds.top - origin.y) / dir.y)
        return if (best.isFinite() && best > 0f) best else 0f
    }
}
