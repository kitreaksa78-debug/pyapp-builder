package com.example.poolaimassist

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

enum class SampleSceneType(val title: String, val subtitle: String) {
    CLASSIC_TEAL("Classic Teal (6 Pockets)", "Standard 8-ball layout with clear shots & aiming line"),
    TOURNAMENT_BLUE("Tournament Blue + Solids/Stripes", "Blue felt with cue, 1, 3, 8, 11 balls & cue stick"),
    OBSTRUCTED_POCKET("Obstructed Top-Right Pocket", "Banner covering P3 to test partial pocket failure"),
    TOUCHING_BALLS("Touching Balls & Cue Stick", "Clustered balls + angled cue stick rejection"),
    DARK_SHADOWS("Heavy Rail Shadows", "Low-contrast shadow pockets + burgundy felt"),
    NO_TABLE_HUD("Invalid / Menu Screen", "No pool table present — tests false-detection rejection")
}

object SamplePoolScenes {

    fun renderSceneBitmap(
        type: SampleSceneType,
        width: Int = 960,
        height: Int = 540
    ): Bitmap {
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)

        // Background HUD
        canvas.drawColor(Color.rgb(16, 22, 34))

        if (type == SampleSceneType.NO_TABLE_HUD) {
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.rgb(34, 46, 66)
            }
            canvas.drawRoundRect(RectF(80f, 60f, width - 80f, height - 60f), 28f, 28f, p)
            val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                textSize = 36f
                textAlign = Paint.Align.CENTER
            }
            canvas.drawText("GAME LOBBY MENU", width * 0.5f, height * 0.5f, txt)
            return bmp
        }

        // Top HUD bar + Side controls
        val hudPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(24, 34, 52) }
        canvas.drawRect(0f, 0f, width.toFloat(), height * 0.13f, hudPaint)
        canvas.drawRect(0f, height * 0.89f, width.toFloat(), height.toFloat(), hudPaint)
        canvas.drawRect(0f, 0f, width * 0.08f, height.toFloat(), hudPaint)
        canvas.drawRect(width * 0.92f, 0f, width.toFloat(), height.toFloat(), hudPaint)

        // Table frame & playable felt bounds
        val tableLeft = width * 0.14f
        val tableTop = height * 0.18f
        val tableRight = width * 0.86f
        val tableBottom = height * 0.84f
        val tableW = tableRight - tableLeft
        val tableH = tableBottom - tableTop
        val railPad = max(16f, tableH * 0.065f)

        // Wooden / metallic outer rail
        val railColor = when (type) {
            SampleSceneType.DARK_SHADOWS -> Color.rgb(74, 32, 24)
            SampleSceneType.TOURNAMENT_BLUE -> Color.rgb(55, 62, 74)
            else -> Color.rgb(112, 58, 22)
        }
        val railPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = railColor }
        canvas.drawRoundRect(
            RectF(tableLeft - railPad, tableTop - railPad, tableRight + railPad, tableBottom + railPad),
            20f, 20f, railPaint
        )

        // Playable felt
        val feltColor = when (type) {
            SampleSceneType.TOURNAMENT_BLUE -> Color.rgb(24, 114, 178)
            SampleSceneType.DARK_SHADOWS -> Color.rgb(122, 30, 42)
            else -> Color.rgb(14, 138, 138)
        }
        val feltPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = feltColor }
        canvas.drawRect(tableLeft, tableTop, tableRight, tableBottom, feltPaint)

        // Pocket rim + dark pocket opening
        val pocketR = tableH * 0.052f
        val pocketPositions = listOf(
            Pt(tableLeft, tableTop),
            Pt((tableLeft + tableRight) * 0.5f, tableTop),
            Pt(tableRight, tableTop),
            Pt(tableRight, tableBottom),
            Pt((tableLeft + tableRight) * 0.5f, tableBottom),
            Pt(tableLeft, tableBottom)
        )
        val pocketRimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(190, 152, 92) }
        val pocketDarkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (type == SampleSceneType.DARK_SHADOWS) Color.rgb(18, 12, 14) else Color.rgb(8, 10, 14)
        }

        for ((idx, pt) in pocketPositions.withIndex()) {
            canvas.drawCircle(pt.x, pt.y, pocketR * 1.25f, pocketRimPaint)
            if (type == SampleSceneType.OBSTRUCTED_POCKET && idx == 2) {
                // Draw bright popup card obstructing Pocket 3 (Top-Right)
                val obsPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(235, 240, 245) }
                canvas.drawRoundRect(
                    RectF(pt.x - pocketR * 2.1f, pt.y - pocketR * 1.8f, pt.x + pocketR * 2.1f, pt.y + pocketR * 1.8f),
                    10f, 10f, obsPaint
                )
            } else {
                canvas.drawCircle(pt.x, pt.y, pocketR, pocketDarkPaint)
            }
        }

        if (type == SampleSceneType.DARK_SHADOWS) {
            val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(120, 10, 5, 8)
            }
            canvas.drawRect(tableLeft, tableTop, tableRight, tableTop + tableH * 0.06f, shadowPaint)
        }

        val ballR = max(10f, tableH * 0.036f)
        val cuePos = Pt(tableLeft + tableW * 0.24f, tableTop + tableH * 0.62f)

        // Draw white aiming line crossing the table (tests line suppression in TableDetector & BallDetector)
        val aimLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(215, 250, 250, 250)
            strokeWidth = 2.2f
        }
        canvas.drawLine(
            cuePos.x,
            cuePos.y,
            tableLeft + tableW * 0.72f,
            tableTop + tableH * 0.30f,
            aimLinePaint
        )

        // Draw cue stick behind cue ball
        val stickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(186, 128, 64)
            strokeWidth = max(4f, ballR * 0.45f)
            strokeCap = Paint.Cap.ROUND
        }
        canvas.drawLine(
            cuePos.x - ballR * 1.5f,
            cuePos.y + ballR * 0.9f,
            cuePos.x - tableW * 0.22f,
            cuePos.y + tableH * 0.22f,
            stickPaint
        )

        // Draw Cue Ball
        drawPoolBall(canvas, cuePos, ballR, Color.rgb(245, 247, 250), null, isStripe = false, isCue = true)

        when (type) {
            SampleSceneType.TOUCHING_BALLS -> {
                val b1 = Pt(tableLeft + tableW * 0.56f, tableTop + tableH * 0.46f)
                val b2 = Pt(b1.x + ballR * 2.02f, b1.y + ballR * 0.15f)
                val b3 = Pt(b1.x + ballR * 1.01f, b1.y - ballR * 1.78f)
                drawPoolBall(canvas, b1, ballR, Color.rgb(230, 190, 20), 1, false)
                drawPoolBall(canvas, b2, ballR, Color.rgb(22, 92, 210), 2, false)
                drawPoolBall(canvas, b3, ballR, Color.rgb(215, 38, 42), 3, false)
            }
            else -> {
                drawPoolBall(
                    canvas,
                    Pt(tableLeft + tableW * 0.52f, tableTop + tableH * 0.44f),
                    ballR,
                    Color.rgb(218, 36, 40),
                    3,
                    false
                )
                drawPoolBall(
                    canvas,
                    Pt(tableLeft + tableW * 0.68f, tableTop + tableH * 0.48f),
                    ballR,
                    Color.rgb(22, 24, 28),
                    8,
                    false
                )
                drawPoolBall(
                    canvas,
                    Pt(tableLeft + tableW * 0.58f, tableTop + tableH * 0.24f),
                    ballR,
                    Color.rgb(236, 186, 22),
                    9,
                    true
                )
                drawPoolBall(
                    canvas,
                    Pt(tableLeft + tableW * 0.76f, tableTop + tableH * 0.72f),
                    ballR,
                    Color.rgb(24, 148, 52),
                    6,
                    false
                )
            }
        }

        return bmp
    }

    fun drawPoolBall(
        canvas: Canvas,
        center: Pt,
        radius: Float,
        color: Int,
        number: Int?,
        isStripe: Boolean,
        isCue: Boolean = false
    ) {
        if (isCue) {
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
            canvas.drawCircle(center.x, center.y, radius, p)
            return
        }

        if (isStripe) {
            val whitePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = Color.rgb(245, 247, 250) }
            canvas.drawCircle(center.x, center.y, radius, whitePaint)
            val bandPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
            canvas.save()
            val clipPath = android.graphics.Path().apply {
                addCircle(center.x, center.y, radius, android.graphics.Path.Direction.CW)
            }
            canvas.clipPath(clipPath)
            canvas.drawRect(
                center.x - radius,
                center.y - radius * 0.48f,
                center.x + radius,
                center.y + radius * 0.48f,
                bandPaint
            )
            canvas.restore()
        } else {
            val solidPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
            canvas.drawCircle(center.x, center.y, radius, solidPaint)
        }

        if (number != null) {
            val discPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = Color.WHITE }
            canvas.drawCircle(center.x, center.y, radius * 0.45f, discPaint)

            val txtPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                this.color = Color.BLACK
                textSize = radius * 0.62f
                typeface = Typeface.DEFAULT_BOLD
                textAlign = Paint.Align.CENTER
            }
            val yOffset = (txtPaint.descent() + txtPaint.ascent()) * 0.5f
            canvas.drawText(number.toString(), center.x, center.y - yOffset, txtPaint)
        }
    }

    /**
     * Pure JVM PixelBuffer builder for unit tests without Robolectric / Android Canvas.
     */
    fun buildJvmPoolScene(
        width: Int = 480,
        height: Int = 270,
        tableBounds: RectBounds = RectBounds(68f, 46f, 412f, 224f),
        feltColor: Int = ColorMath.argb(14, 138, 138),
        railColor: Int = ColorMath.argb(112, 58, 22),
        bgColor: Int = ColorMath.argb(16, 22, 34),
        obstructPocketIndex: Int? = null,
        includeDarkShadowBand: Boolean = false,
        drawAimingLine: Boolean = true,
        drawCueStick: Boolean = false,
        balls: List<JvmBallSpec> = emptyList(),
        omitTable: Boolean = false
    ): ArrayPixelBuffer {
        val pixels = IntArray(width * height) { bgColor }

        if (omitTable) {
            return ArrayPixelBuffer(width, height, pixels)
        }

        val railPad = max(10f, tableBounds.height * 0.08f)
        val rL = (tableBounds.left - railPad).roundToInt().coerceIn(0, width - 1)
        val rT = (tableBounds.top - railPad).roundToInt().coerceIn(0, height - 1)
        val rR = (tableBounds.right + railPad).roundToInt().coerceIn(0, width - 1)
        val rB = (tableBounds.bottom + railPad).roundToInt().coerceIn(0, height - 1)

        for (y in rT..rB) {
            for (x in rL..rR) {
                pixels[y * width + x] = railColor
            }
        }

        val tL = tableBounds.left.roundToInt().coerceIn(0, width - 1)
        val tT = tableBounds.top.roundToInt().coerceIn(0, height - 1)
        val tR = tableBounds.right.roundToInt().coerceIn(0, width - 1)
        val tB = tableBounds.bottom.roundToInt().coerceIn(0, height - 1)

        for (y in tT..tB) {
            for (x in tL..tR) {
                pixels[y * width + x] = feltColor
            }
        }

        if (includeDarkShadowBand) {
            val shadowBottom = min(tB, tT + max(4, (tableBounds.height * 0.05f).roundToInt()))
            for (y in tT..shadowBottom) {
                for (x in tL..tR) {
                    val p = pixels[y * width + x]
                    pixels[y * width + x] = ColorMath.argb(
                        (ColorMath.red(p) * 0.55f).toInt(),
                        (ColorMath.green(p) * 0.55f).toInt(),
                        (ColorMath.blue(p) * 0.55f).toInt()
                    )
                }
            }
        }

        val pocketR = max(5f, min(tableBounds.width, tableBounds.height) * 0.052f)
        val midX = tableBounds.centerX
        val pocketCenters = listOf(
            Pt(tableBounds.left, tableBounds.top),
            Pt(midX, tableBounds.top),
            Pt(tableBounds.right, tableBounds.top),
            Pt(tableBounds.right, tableBounds.bottom),
            Pt(midX, tableBounds.bottom),
            Pt(tableBounds.left, tableBounds.bottom)
        )

        val rimColor = ColorMath.argb(190, 152, 92)
        val darkPocket = ColorMath.argb(10, 12, 16)
        val obstructColor = ColorMath.argb(235, 238, 242)

        for ((idx, c) in pocketCenters.withIndex()) {
            val pocketIdx = idx + 1
            if (obstructPocketIndex == pocketIdx) {
                fillCircle(pixels, width, height, c, pocketR * 1.4f, obstructColor)
            } else {
                fillCircle(pixels, width, height, c, pocketR * 1.28f, rimColor)
                fillCircle(pixels, width, height, c, pocketR, darkPocket)
            }
        }

        if (drawAimingLine) {
            drawLine(
                pixels, width, height,
                Pt(tableBounds.left + tableBounds.width * 0.15f, tableBounds.top + tableBounds.height * 0.65f),
                Pt(tableBounds.left + tableBounds.width * 0.85f, tableBounds.top + tableBounds.height * 0.25f),
                ColorMath.argb(245, 245, 245),
                thickness = 1
            )
        }

        if (drawCueStick) {
            drawLine(
                pixels, width, height,
                Pt(tableBounds.left + tableBounds.width * 0.05f, tableBounds.top + tableBounds.height * 0.85f),
                Pt(tableBounds.left + tableBounds.width * 0.45f, tableBounds.top + tableBounds.height * 0.50f),
                ColorMath.argb(180, 125, 65),
                thickness = 3
            )
        }

        for (b in balls) {
            if (b.isStripe) {
                fillCircle(pixels, width, height, b.center, b.radius, ColorMath.argb(245, 247, 250))
                val rInt = b.radius.roundToInt()
                val bandHalf = (b.radius * 0.46f).roundToInt()
                for (dy in -bandHalf..bandHalf) {
                    for (dx in -rInt..rInt) {
                        if (dx * dx + dy * dy <= b.radius * b.radius) {
                            val px = (b.center.x + dx).roundToInt()
                            val py = (b.center.y + dy).roundToInt()
                            if (px in 0 until width && py in 0 until height) {
                                pixels[py * width + px] = b.color
                            }
                        }
                    }
                }
            } else {
                fillCircle(pixels, width, height, b.center, b.radius, b.color)
            }
            if (b.hasNumberDisc) {
                fillCircle(pixels, width, height, b.center, b.radius * 0.42f, ColorMath.argb(248, 248, 250))
            }
        }

        return ArrayPixelBuffer(width, height, pixels)
    }

    data class JvmBallSpec(
        val center: Pt,
        val radius: Float,
        val color: Int,
        val isStripe: Boolean = false,
        val hasNumberDisc: Boolean = false
    )

    private fun fillCircle(
        pixels: IntArray,
        width: Int,
        height: Int,
        center: Pt,
        radius: Float,
        color: Int
    ) {
        val rInt = radius.roundToInt() + 1
        val rSq = radius * radius
        for (dy in -rInt..rInt) {
            val py = (center.y + dy).roundToInt()
            if (py !in 0 until height) continue
            for (dx in -rInt..rInt) {
                val px = (center.x + dx).roundToInt()
                if (px !in 0 until width) continue
                if (dx * dx + dy * dy <= rSq) {
                    pixels[py * width + px] = color
                }
            }
        }
    }

    private fun drawLine(
        pixels: IntArray,
        width: Int,
        height: Int,
        p1: Pt,
        p2: Pt,
        color: Int,
        thickness: Int
    ) {
        val dist = p1.distanceTo(p2).coerceAtLeast(1f)
        val steps = dist.roundToInt() * 2
        for (i in 0..steps) {
            val t = i.toFloat() / steps
            val x = (p1.x + (p2.x - p1.x) * t).roundToInt()
            val y = (p1.y + (p2.y - p1.y) * t).roundToInt()
            for (dy in -thickness..thickness) {
                for (dx in -thickness..thickness) {
                    val px = x + dx
                    val py = y + dy
                    if (px in 0 until width && py in 0 until height) {
                        pixels[py * width + px] = color
                    }
                }
            }
        }
    }
}
