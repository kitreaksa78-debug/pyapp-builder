package com.example.poolaimassist

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

enum class PowerSource {
    HUD_POWER_BAR,
    CUE_PULLBACK_GAP,
    PREVIEW_DEFAULT
}

data class DetectedShotPower(
    val normalizedPower: Float,
    val isActivelyPulling: Boolean,
    val source: PowerSource,
    val detectedBarRect: RectBounds? = null
)

/**
 * Live Shot Power Detector for 8 Ball Pool.
 *
 * Reads the real-time shot force P in [0.05..1.0] without touching game memory using:
 * 1) Left / Right / Top HUD Power Slider Bars: measures the warm glowing gradient fill
 *    (yellow -> orange -> red) along the vertical or horizontal power track.
 * 2) Table Cue-Stick Pull-Back Distance: measures the opening felt gap between the
 *    cue ball's back edge and the pulled-back cue tip along -aimDir.
 * 3) Idle Preview Fallback: when neither slider fill nor stick pull-back is active,
 *    defaults to a calibrated 0.72 preview power so players can aim smoothly before pulling.
 */
class ShotPowerDetector {

    private var smoothedPower: Float? = null
    private var idleFramesStreak: Int = 0

    fun reset() {
        smoothedPower = null
        idleFramesStreak = 0
    }

    fun detect(
        buffer: PixelBuffer,
        table: DetectedTable?,
        liveAim: DetectedAimLine?,
        smooth: Boolean = true
    ): DetectedShotPower {
        val w = buffer.width
        val h = buffer.height

        var rawPower: Float? = null
        var rawSource = PowerSource.PREVIEW_DEFAULT
        var barRect: RectBounds? = null

        if (table != null && table.isValid) {
            val leftSlot = detectVerticalHudBarPower(buffer, table, isLeftSide = true)
            val rightSlot = if (leftSlot == null) {
                detectVerticalHudBarPower(buffer, table, isLeftSide = false)
            } else {
                null
            }
            val topSlot = if (leftSlot == null && rightSlot == null) {
                detectTopHorizontalHudBarPower(buffer, table)
            } else {
                null
            }

            val bestBar = leftSlot ?: rightSlot ?: topSlot
            if (bestBar != null) {
                rawPower = bestBar.first
                barRect = bestBar.second
                rawSource = PowerSource.HUD_POWER_BAR
            }
        } else if (w > 0 && h > 0) {
            // Portrait / fallback top power bar check
            val pseudoTop = detectTopHorizontalHudBarPower(
                buffer,
                DetectedTable(
                    bounds = RectBounds(w * 0.1f, h * 0.25f, w * 0.9f, h * 0.75f),
                    feltColorArgb = 0,
                    feltHue = 0f,
                    feltSaturation = 0f,
                    feltValue = 0f,
                    confidence = 1f,
                    isValid = true,
                    aspectRatio = 1f
                )
            )
            if (pseudoTop != null) {
                rawPower = pseudoTop.first
                barRect = pseudoTop.second
                rawSource = PowerSource.HUD_POWER_BAR
            }
        }

        // Cross-check / fallback: physical cue stick pull-back gap along -aimDir on felt
        if (rawPower == null && table != null && table.isValid && liveAim != null) {
            val gapPower = detectCuePullbackGapPower(buffer, table, liveAim)
            if (gapPower != null) {
                rawPower = gapPower
                rawSource = PowerSource.CUE_PULLBACK_GAP
            }
        }

        if (rawPower == null) {
            idleFramesStreak++
            if (idleFramesStreak >= 3) {
                smoothedPower = null
            }
            val held = if (!smooth || idleFramesStreak >= 3) null else smoothedPower
            return if (held != null) {
                DetectedShotPower(held, true, PowerSource.HUD_POWER_BAR, barRect)
            } else {
                DetectedShotPower(DEFAULT_PREVIEW_POWER, false, PowerSource.PREVIEW_DEFAULT, null)
            }
        }

        idleFramesStreak = 0
        val clamped = rawPower.coerceIn(MIN_POWER, 1.0f)
        val finalPower = if (!smooth) {
            clamped
        } else {
            val prev = smoothedPower
            val next = if (prev == null) clamped else prev + (clamped - prev) * 0.55f
            smoothedPower = next
            next
        }

        return DetectedShotPower(
            normalizedPower = finalPower,
            isActivelyPulling = true,
            source = rawSource,
            detectedBarRect = barRect
        )
    }

    /**
     * Scans the vertical 8 Ball Pool cue power bar outside the left or right table rail.
     * As the player pulls the cue down, the top of the track fills downward (or grows)
     * with warm high-saturation yellow/orange/red pixels, whereas at rest the track shows
     * only the neutral wooden/white unpulled cue graphic.
     */
    private fun detectVerticalHudBarPower(
        buffer: PixelBuffer,
        table: DetectedTable,
        isLeftSide: Boolean
    ): Pair<Float, RectBounds>? {
        val w = buffer.width
        val h = buffer.height
        val bounds = table.bounds
        val minDim = min(w, h)
        if (minDim < 120) return null

        val searchL: Int
        val searchR: Int
        if (isLeftSide) {
            searchL = (w * 0.02f).roundToInt().coerceAtLeast(2)
            searchR = min((bounds.left - max(16f, bounds.width * 0.04f)).roundToInt(), (w * 0.16f).roundToInt())
        } else {
            searchL = max((bounds.right + max(16f, bounds.width * 0.04f)).roundToInt(), (w * 0.84f).roundToInt())
            searchR = (w * 0.98f).roundToInt().coerceAtMost(w - 3)
        }
        if (searchR - searchL < 12) return null

        val trackTop = max((h * 0.20f).roundToInt(), (bounds.top + bounds.height * 0.06f).roundToInt())
        val trackBottom = min((h * 0.88f).roundToInt(), (bounds.bottom - bounds.height * 0.08f).roundToInt())
        val trackHeight = trackBottom - trackTop
        if (trackHeight < 60) return null

        val hsv = FloatArray(3)
        val colHotCounts = IntArray(searchR - searchL + 1)

        val rowStep = max(2, trackHeight / 90)
        val totalSampleRows = ((trackBottom - trackTop) / rowStep) + 1

        // Find columns with glowing power fill pixels OR find the vertical power stripe bounds
        for (x in searchL..searchR step 2) {
            var hot = 0
            for (y in trackTop..trackBottom step rowStep) {
                if (isPowerBarFillPixel(buffer.getPixel(x, y), hsv)) {
                    hot++
                }
            }
            colHotCounts[x - searchL] = hot
        }

        // Group adjacent hot columns to ensure it's a cohesive UI slider bar rather than a tiny icon
        var bestColStart = -1
        var bestColEnd = -1
        var bestTotalHot = 0
        var x = searchL
        while (x <= searchR) {
            if (colHotCounts[x - searchL] >= 3) {
                val cStart = x
                var cEnd = x
                var sum = 0
                while (x <= searchR && colHotCounts[x - searchL] >= 2) {
                    sum += colHotCounts[x - searchL]
                    cEnd = x
                    x += 2
                }
                if (sum > bestTotalHot && (cEnd - cStart) >= 2) {
                    bestTotalHot = sum
                    bestColStart = cStart
                    bestColEnd = cEnd
                }
            }
            x += 2
        }

        if (bestColStart < 0 || totalSampleRows < 10) return null
        val barWidth = (bestColEnd - bestColStart + 2)
        // Reject wide UI banners or decorative avatars (power slot is narrow, <= 9% of screen width)
        if (barWidth > w * 0.09f) return null

        var activeRows = 0
        var curRun = 0
        var maxRun = 0
        var firstHotY = Int.MAX_VALUE
        var lastHotY = Int.MIN_VALUE
        for (y in trackTop..trackBottom step rowStep) {
            var rowHot = false
            for (sx in bestColStart..bestColEnd step 2) {
                if (isPowerBarFillPixel(buffer.getPixel(sx, y), hsv)) {
                    rowHot = true
                    break
                }
            }
            if (rowHot) {
                activeRows++
                curRun++
                if (curRun > maxRun) maxRun = curRun
                if (y < firstHotY) firstHotY = y
                if (y > lastHotY) lastHotY = y
            } else {
                curRun = 0
            }
        }

        if (maxRun < 5 || activeRows == 0 || maxRun.toFloat() / activeRows.toFloat() < 0.62f) {
            return null
        }

        val spanFraction = if (lastHotY > firstHotY) {
            (lastHotY - firstHotY).toFloat() / trackHeight.toFloat()
        } else {
            0f
        }
        val densityFraction = activeRows.toFloat() / totalSampleRows.toFloat()
        val power = max(densityFraction, spanFraction * 0.96f)
        if (power < 0.08f) return null

        return power.coerceIn(MIN_POWER, 1.0f) to RectBounds(
            bestColStart.toFloat(),
            trackTop.toFloat(),
            bestColEnd.toFloat(),
            trackBottom.toFloat()
        )
    }

    /**
     * Supports horizontal top power meter (used in Golden Shot & portrait UI layouts).
     */
    private fun detectTopHorizontalHudBarPower(
        buffer: PixelBuffer,
        table: DetectedTable
    ): Pair<Float, RectBounds>? {
        val w = buffer.width
        val h = buffer.height
        val topLimit = min((h * 0.22f).roundToInt(), (table.bounds.top - 8f).roundToInt())
        if (topLimit < 24) return null

        val yStart = max(8, (h * 0.04f).roundToInt())
        val xStart = (w * 0.16f).roundToInt()
        val xEnd = (w * 0.84f).roundToInt()
        val barSpanW = xEnd - xStart
        if (barSpanW < 80) return null

        val hsv = FloatArray(3)
        val colStep = max(2, barSpanW / 90)
        var bestRowY = -1
        var bestRowHot = 0

        for (y in yStart until topLimit step 2) {
            var hotCols = 0
            for (x in xStart..xEnd step colStep) {
                if (isPowerBarFillPixel(buffer.getPixel(x, y), hsv)) {
                    hotCols++
                }
            }
            if (hotCols > bestRowHot) {
                bestRowHot = hotCols
                bestRowY = y
            }
        }

        val totalSampleCols = (barSpanW / colStep) + 1
        if (bestRowY < 0 || bestRowHot < 5 || totalSampleCols < 10) return null

        // Verify narrow vertical band height (slider bar vs large banner)
        var bandTop = bestRowY
        var bandBottom = bestRowY
        while (bandTop > yStart) {
            var hits = 0
            for (x in xStart..xEnd step colStep * 2) {
                if (isPowerBarFillPixel(buffer.getPixel(x, bandTop - 2), hsv)) hits++
            }
            if (hits >= 3) bandTop -= 2 else break
        }
        while (bandBottom < topLimit) {
            var hits = 0
            for (x in xStart..xEnd step colStep * 2) {
                if (isPowerBarFillPixel(buffer.getPixel(x, bandBottom + 2), hsv)) hits++
            }
            if (hits >= 3) bandBottom += 2 else break
        }
        if (bandBottom - bandTop > h * 0.08f) return null

        var firstX = Int.MAX_VALUE
        var lastX = Int.MIN_VALUE
        var activeCols = 0
        var curRun = 0
        var maxRun = 0
        for (x in xStart..xEnd step colStep) {
            var hit = false
            for (y in bandTop..bandBottom step 2) {
                if (isPowerBarFillPixel(buffer.getPixel(x, y), hsv)) {
                    hit = true
                    break
                }
            }
            if (hit) {
                activeCols++
                curRun++
                if (curRun > maxRun) maxRun = curRun
                if (x < firstX) firstX = x
                if (x > lastX) lastX = x
            } else {
                curRun = 0
            }
        }

        val frac = (activeCols.toFloat() / totalSampleCols.toFloat())
        if (frac < 0.12f || lastX <= firstX || maxRun < 8 ||
            maxRun.toFloat() / max(1, activeCols).toFloat() < 0.65f
        ) {
            return null
        }

        return (frac * 1.15f).coerceIn(MIN_POWER, 1.0f) to RectBounds(
            xStart.toFloat(),
            bandTop.toFloat(),
            xEnd.toFloat(),
            bandBottom.toFloat()
        )
    }

    /**
     * Fallback table-space measurement: measures how far backward the cue stick has been pulled
     * from the rear edge of the Cue Ball along -aimDir.
     */
    private fun detectCuePullbackGapPower(
        buffer: PixelBuffer,
        table: DetectedTable,
        liveAim: DetectedAimLine
    ): Float? {
        val r = liveAim.cueRadius.coerceAtLeast(6f)
        val backDir = Pt(-liveAim.direction.x, -liveAim.direction.y)
        val feltArgb = table.feltColorArgb
        val feltHsv = floatArrayOf(table.feltHue, table.feltSaturation, table.feltValue)
        val hsv = FloatArray(3)

        val scanStart = r * 1.30f
        val scanMax = r * 6.0f
        val step = max(1.5f, r * 0.14f)

        var streak = 0
        var firstTipDist: Float? = null
        var d = scanStart
        while (d <= scanMax) {
            val sx = (liveAim.cueOrigin.x + backDir.x * d).roundToInt()
            val sy = (liveAim.cueOrigin.y + backDir.y * d).roundToInt()
            if (sx !in 2 until (buffer.width - 2) || sy !in 2 until (buffer.height - 2)) break
            if (!table.bounds.contains(Pt(sx.toFloat(), sy.toFloat()), margin = 2f)) break

            val isFelt = isFeltPixel(buffer.getPixel(sx, sy), feltArgb, feltHsv, hsv)
            if (!isFelt) {
                streak++
                if (streak >= 2) {
                    firstTipDist = d - step
                    break
                }
            } else {
                streak = 0
            }
            d += step
        }

        val tipDist = firstTipDist ?: return null
        // Normal idle tip hovers around 1.3R .. 2.15R; pulling back widens felt gap to 2.25R .. 5.2R
        if (tipDist < r * 2.25f) return null
        val norm = ((tipDist - r * 2.15f) / (r * 3.05f)).coerceIn(0.10f, 1.0f)
        return norm
    }

    private fun isPowerBarFillPixel(argb: Int, hsv: FloatArray): Boolean {
        ColorMath.rgbToHsv(argb, hsv)
        val hue = hsv[0]
        val sat = hsv[1]
        val valB = hsv[2]
        val rbSpread = ColorMath.red(argb) - ColorMath.blue(argb)
        // Vivid glowing yellow -> orange -> red power bar fill (excludes muted tan/brown wood)
        val isWarmPowerHue = (hue <= 56f || hue >= 344f)
        return isWarmPowerHue && sat >= 0.72f && valB >= 0.68f && rbSpread >= 145
    }

    private fun isFeltPixel(px: Int, feltArgb: Int, feltHsv: FloatArray, scratch: FloatArray): Boolean {
        ColorMath.rgbToHsv(px, scratch)
        if (scratch[1] < 0.14f || scratch[2] < 0.14f) return false
        val feltLum = max(0.06f, ColorMath.luminance(feltArgb))
        val lumRatio = ColorMath.luminance(px) / feltLum
        return ColorMath.hueDistance(scratch[0], feltHsv[0]) <= 16f &&
            abs(scratch[1] - feltHsv[1]) <= 0.36f &&
            abs(scratch[2] - feltHsv[2]) <= 0.36f &&
            lumRatio in 0.35f..1.75f &&
            ColorMath.rgbDistance(px, feltArgb) <= 135f
    }

    companion object {
        val MIN_POWER = 0.08f
        val DEFAULT_PREVIEW_POWER = 0.72f
    }
}
