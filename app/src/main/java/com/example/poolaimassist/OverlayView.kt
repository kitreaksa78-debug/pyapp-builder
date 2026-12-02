package com.example.poolaimassist

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.view.View
import kotlin.math.max

object OverlayRenderer {

    private val tablePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#00E676")
        style = Paint.Style.STROKE
        strokeWidth = 4f
    }

    private val pocketCyanPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#00E5FF")
        style = Paint.Style.STROKE
        strokeWidth = 4.5f
    }

    private val pocketFailedPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FF5252")
        style = Paint.Style.STROKE
        strokeWidth = 4f
    }

    private val pocketFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(42, 0, 229, 255)
        style = Paint.Style.FILL
    }

    private val ballStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 4f
    }

    private val cueAimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 4.5f
        strokeCap = Paint.Cap.ROUND
    }

    private val longAimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(180, 255, 255, 255)
        style = Paint.Style.STROKE
        strokeWidth = 2.5f
        pathEffect = DashPathEffect(floatArrayOf(18f, 12f), 0f)
    }

    private val ghostBallPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 3f
        pathEffect = DashPathEffect(floatArrayOf(10f, 8f), 0f)
    }

    private val firstContactPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FF5252")
        style = Paint.Style.STROKE
        strokeWidth = 3.5f
    }

    private val firstContactFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FF5252")
        style = Paint.Style.FILL
    }

    private val objectPathPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 4.5f
        pathEffect = DashPathEffect(floatArrayOf(20f, 10f), 0f)
        strokeCap = Paint.Cap.ROUND
    }

    private val cushionPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FFD54F")
        style = Paint.Style.STROKE
        strokeWidth = 3.5f
        pathEffect = DashPathEffect(floatArrayOf(14f, 10f), 0f)
    }

    private val labelBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(205, 8, 22, 17)
        style = Paint.Style.FILL
    }

    private val labelTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 26f
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        textAlign = Paint.Align.CENTER
    }

    private val hudBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(210, 7, 17, 14)
        style = Paint.Style.FILL
    }

    private val hudBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#00E676")
        style = Paint.Style.STROKE
        strokeWidth = 2.5f
    }

    private val hudTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#EAF6F1")
        textSize = 28f
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        textAlign = Paint.Align.CENTER
    }

    fun draw(
        canvas: Canvas,
        result: FrameAnalysisResult,
        settings: AimAssistSettings,
        scaleX: Float = 1f,
        scaleY: Float = 1f
    ) {
        val sx = scaleX
        val sy = scaleY
        val sMean = (sx + sy) * 0.5f

        val table = result.table
        // 1. Green table boundary
        if (table != null && table.isValid && (settings.debugMode || settings.sixPocketDetection || settings.autoAim)) {
            val rect = RectF(
                table.bounds.left * sx,
                table.bounds.top * sy,
                table.bounds.right * sx,
                table.bounds.bottom * sy
            )
            canvas.drawRect(rect, tablePaint)
        }

        // 2. Six Pocket Detection (cyan circles + pocket numbers 1..6)
        if (settings.sixPocketDetection && result.pockets.pockets.isNotEmpty()) {
            for (pocket in result.pockets.pockets) {
                val px = pocket.center.x * sx
                val py = pocket.center.y * sy
                val pr = max(14f, pocket.radius * sMean)

                if (pocket.passed) {
                    canvas.drawCircle(px, py, pr, pocketFillPaint)
                    canvas.drawCircle(px, py, pr, pocketCyanPaint)
                } else {
                    canvas.drawCircle(px, py, pr, pocketFailedPaint)
                }

                val label = if (settings.debugMode) {
                    "${pocket.index}:${(pocket.confidence * 100).toInt()}%"
                } else {
                    "${pocket.index}"
                }
                drawPillLabel(canvas, label, px, py - pr - 12f, if (pocket.passed) Color.parseColor("#00E5FF") else Color.parseColor("#FF5252"))
            }
        }

        // 3. Ball detection circles + ball number labels
        if (settings.ballDetection && result.balls.isNotEmpty()) {
            for (ball in result.balls) {
                if (table != null && table.isValid && !table.bounds.contains(ball.center, margin = -2f)) {
                    continue
                }
                val bx = ball.center.x * sx
                val by = ball.center.y * sy
                val br = max(10f, ball.radius * sMean)

                ballStrokePaint.color = if (ball.type == BallType.CUE) Color.WHITE else ball.displayColorArgb
                canvas.drawCircle(bx, by, br + 2f, ballStrokePaint)

                val badgeColor = if (ball.type == BallType.CUE) Color.WHITE else ball.displayColorArgb
                drawPillLabel(canvas, ball.label, bx, by - br - 10f, badgeColor)
            }
        }

        // 4. Trajectory & Aiming Lines
        val guides = result.shotGuides
        val primaryGuide = guides.firstOrNull { !it.isBlocked } ?: guides.firstOrNull()

        if (settings.longAimLine && result.cueAimLine != null) {
            val (p1, p2) = result.cueAimLine
            canvas.drawLine(p1.x * sx, p1.y * sy, p2.x * sx, p2.y * sy, longAimPaint)
        }

        if (primaryGuide != null) {
            if (settings.autoAim) {
                canvas.drawLine(
                    primaryGuide.cueBallCenter.x * sx,
                    primaryGuide.cueBallCenter.y * sy,
                    primaryGuide.ghostBallCenter.x * sx,
                    primaryGuide.ghostBallCenter.y * sy,
                    cueAimPaint
                )
                val ghostR = max(10f, primaryGuide.targetBall.radius * sMean)
                canvas.drawCircle(
                    primaryGuide.ghostBallCenter.x * sx,
                    primaryGuide.ghostBallCenter.y * sy,
                    ghostR,
                    ghostBallPaint
                )
            }

            if (settings.firstContact) {
                val fx = primaryGuide.firstContactPoint.x * sx
                val fy = primaryGuide.firstContactPoint.y * sy
                canvas.drawCircle(fx, fy, 9f, firstContactFillPaint)
                canvas.drawCircle(fx, fy, 15f, firstContactPaint)
            }

            if (settings.objectBallPath) {
                // Draw top 2 clear object-ball paths color-coded to each ball's detected color
                val visibleGuides = guides.filter { !it.isBlocked }.take(2)
                    .ifEmpty { listOf(primaryGuide) }
                for (guide in visibleGuides) {
                    objectPathPaint.color = ensureVisibleStrokeColor(guide.targetBall.displayColorArgb)
                    canvas.drawLine(
                        guide.targetBall.center.x * sx,
                        guide.targetBall.center.y * sy,
                        guide.pocket.center.x * sx,
                        guide.pocket.center.y * sy,
                        objectPathPaint
                    )
                }
            }

            if (settings.cushionPrediction && primaryGuide.cushionBouncePoints.size >= 2) {
                val pts = primaryGuide.cushionBouncePoints
                for (i in 0 until pts.lastIndex) {
                    canvas.drawLine(
                        pts[i].x * sx,
                        pts[i].y * sy,
                        pts[i + 1].x * sx,
                        pts[i + 1].y * sy,
                        cushionPaint
                    )
                }
            }
        }

        // 5. Status pill at top center
        if (settings.sixPocketDetection || settings.debugMode) {
            val statusText = result.pockets.statusMessage
            if (statusText.isNotBlank()) {
                val pillW = minOf(canvas.width * 0.85f, hudTextPaint.measureText(statusText) + 48f)
                val cx = canvas.width * 0.5f
                val topY = 18f
                val pillRect = RectF(cx - pillW * 0.5f, topY, cx + pillW * 0.5f, topY + 46f)
                hudBorderPaint.color = when (result.pockets.status) {
                    DetectionStatus.VERIFIED, DetectionStatus.MANUAL_CALIBRATED -> Color.parseColor("#00E676")
                    DetectionStatus.SCANNING -> Color.parseColor("#00E5FF")
                    DetectionStatus.PARTIAL -> Color.parseColor("#FFB300")
                    else -> Color.parseColor("#FF5252")
                }
                canvas.drawRoundRect(pillRect, 22f, 22f, hudBgPaint)
                canvas.drawRoundRect(pillRect, 22f, 22f, hudBorderPaint)
                canvas.drawText(statusText, cx, topY + 32f, hudTextPaint)
            }
        }
    }

    private fun drawPillLabel(canvas: Canvas, text: String, cx: Float, baselineY: Float, accentColor: Int) {
        val textW = labelTextPaint.measureText(text)
        val padX = 10f
        val rect = RectF(cx - textW * 0.5f - padX, baselineY - 24f, cx + textW * 0.5f + padX, baselineY + 6f)
        canvas.drawRoundRect(rect, 8f, 8f, labelBgPaint)
        labelTextPaint.color = ensureVisibleStrokeColor(accentColor)
        canvas.drawText(text, cx, baselineY - 2f, labelTextPaint)
    }

    private fun ensureVisibleStrokeColor(argb: Int): Int {
        val r = Color.red(argb)
        val g = Color.green(argb)
        val b = Color.blue(argb)
        // Brighten very dark colors (e.g. 8-ball black) so lines & text remain visible on dark felt
        return if (r + g + b < 130) Color.parseColor("#40C4FF") else argb
    }
}

class OverlayView(context: Context) : View(context) {

    private var currentResult: FrameAnalysisResult? = null
    private var currentSettings: AimAssistSettings = AimAssistSettings()

    fun updateFrame(result: FrameAnalysisResult, settings: AimAssistSettings) {
        currentResult = result
        currentSettings = settings
        postInvalidate()
    }

    fun clearOverlay() {
        currentResult = null
        postInvalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val res = currentResult ?: return
        if (res.frameWidth <= 0 || res.frameHeight <= 0) return
        val scaleX = width.toFloat() / res.frameWidth.toFloat()
        val scaleY = height.toFloat() / res.frameHeight.toFloat()
        OverlayRenderer.draw(canvas, res, currentSettings, scaleX, scaleY)
    }
}
