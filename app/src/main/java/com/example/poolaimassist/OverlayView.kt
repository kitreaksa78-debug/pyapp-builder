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

    private val cueAimOutlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(180, 0, 0, 0)
        style = Paint.Style.STROKE
        strokeWidth = 7.5f
        strokeCap = Paint.Cap.ROUND
    }

    private val cueAimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 4.2f
        strokeCap = Paint.Cap.ROUND
    }

    private val bounceNodePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FFD54F")
        style = Paint.Style.FILL
    }

    private val longAimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(190, 255, 255, 255)
        style = Paint.Style.STROKE
        strokeWidth = 2.8f
        pathEffect = DashPathEffect(floatArrayOf(18f, 12f), 0f)
    }

    private val ghostBallPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 3.2f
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
        strokeWidth = 4.8f
        strokeCap = Paint.Cap.ROUND
    }

    private val cushionPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FFD54F")
        style = Paint.Style.STROKE
        strokeWidth = 3.5f
        pathEffect = DashPathEffect(floatArrayOf(14f, 10f), 0f)
    }

    private val pocketHighlightPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#00E676")
        style = Paint.Style.STROKE
        strokeWidth = 5.5f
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
        scaleY: Float = 1f,
        displayWidth: Float? = null,
        displayHeight: Float? = null
    ) {
        val sx = scaleX
        val sy = scaleY
        val sMean = (sx + sy) * 0.5f
        val targetW = displayWidth ?: canvas.width.toFloat()
        val targetH = displayHeight ?: canvas.height.toFloat()

        val table = result.table
        // 1. Green table boundary (uses exact 4-corner polygon when calibrated, or rect bounds)
        if (table != null && table.isValid && (settings.debugMode || settings.autoAim)) {
            val c = table.corners
            if (c != null) {
                val p1x = c.p1TopLeft.x * sx
                val p1y = c.p1TopLeft.y * sy
                val p2x = c.p2BottomLeft.x * sx
                val p2y = c.p2BottomLeft.y * sy
                val p3x = c.p3BottomRight.x * sx
                val p3y = c.p3BottomRight.y * sy
                val p4x = c.p4TopRight.x * sx
                val p4y = c.p4TopRight.y * sy
                canvas.drawLine(p1x, p1y, p2x, p2y, tablePaint)
                canvas.drawLine(p2x, p2y, p3x, p3y, tablePaint)
                canvas.drawLine(p3x, p3y, p4x, p4y, tablePaint)
                canvas.drawLine(p4x, p4y, p1x, p1y, tablePaint)
            } else {
                val rect = RectF(
                    table.bounds.left * sx,
                    table.bounds.top * sy,
                    table.bounds.right * sx,
                    table.bounds.bottom * sy
                )
                canvas.drawRect(rect, tablePaint)
            }
        }

        // 2. Pocket target rings shown ONLY in Debug Mode (no 6-pocket scanning HUD)
        if (settings.debugMode && result.pockets.pockets.isNotEmpty()) {
            for (pocket in result.pockets.pockets) {
                val px = pocket.center.x * sx
                val py = pocket.center.y * sy
                val pr = max(14f, pocket.radius * sMean)
                canvas.drawCircle(px, py, pr, pocketFillPaint)
                canvas.drawCircle(px, py, pr, pocketCyanPaint)
                drawPillLabel(canvas, "${pocket.index}", px, py - pr - 10f, Color.parseColor("#00E5FF"))
            }
        }

        // 3. White cue origin + first local contact markers (no whole-table ball labels)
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

        // 4. Trajectory & Live Aiming Lines
        val guides = result.shotGuides
        val primaryGuide = guides.firstOrNull { !it.isBlocked } ?: guides.firstOrNull()

        // Draw multi-segment live cue path (supports direct shot OR 1-3 cushion kick shots!)
        if ((settings.longAimLine || settings.autoAim) && result.isLiveAimActive && result.liveAimCushionPath.size >= 2) {
            val pts = result.liveAimCushionPath
            for (i in 0 until pts.lastIndex) {
                val x1 = pts[i].x * sx
                val y1 = pts[i].y * sy
                val x2 = pts[i + 1].x * sx
                val y2 = pts[i + 1].y * sy
                canvas.drawLine(x1, y1, x2, y2, cueAimOutlinePaint)
                canvas.drawLine(x1, y1, x2, y2, cueAimPaint)
                if (i > 0 && i < pts.lastIndex) {
                    canvas.drawCircle(x1, y1, 6f, bounceNodePaint)
                }
            }
        } else if (settings.longAimLine && result.cueAimLine != null) {
            val (p1, p2) = result.cueAimLine
            canvas.drawLine(p1.x * sx, p1.y * sy, p2.x * sx, p2.y * sy, longAimPaint)
        }

        if (primaryGuide != null) {
            if (settings.autoAim) {
                if (!result.isLiveAimActive) {
                    canvas.drawLine(
                        primaryGuide.cueBallCenter.x * sx,
                        primaryGuide.cueBallCenter.y * sy,
                        primaryGuide.ghostBallCenter.x * sx,
                        primaryGuide.ghostBallCenter.y * sy,
                        cueAimPaint
                    )
                }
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
                if (primaryGuide.isLiveAim && primaryGuide.objectBallBouncePoints.size >= 2) {
                    val objPts = primaryGuide.objectBallBouncePoints
                    objectPathPaint.pathEffect = null
                    objectPathPaint.color = if (primaryGuide.pocketsHitAfterBank != null) {
                        Color.parseColor("#00E676")
                    } else {
                        Color.parseColor("#FFD54F")
                    }
                    for (i in 0 until objPts.lastIndex) {
                        val x1 = objPts[i].x * sx
                        val y1 = objPts[i].y * sy
                        val x2 = objPts[i + 1].x * sx
                        val y2 = objPts[i + 1].y * sy
                        canvas.drawLine(x1, y1, x2, y2, cueAimOutlinePaint)
                        canvas.drawLine(x1, y1, x2, y2, objectPathPaint)
                        if (i > 0 && i < objPts.lastIndex) {
                            canvas.drawCircle(x1, y1, 6f, bounceNodePaint)
                        }
                    }
                    primaryGuide.pocketsHitAfterBank?.let { targetPocket ->
                        val px = targetPocket.center.x * sx
                        val py = targetPocket.center.y * sy
                        val pr = max(16f, targetPocket.radius * sMean * 1.15f)
                        canvas.drawCircle(px, py, pr, pocketHighlightPaint)
                    }
                } else {
                    val visibleGuides = guides.filter { !it.isBlocked }.take(2)
                        .ifEmpty { listOf(primaryGuide) }
                    objectPathPaint.pathEffect = DashPathEffect(floatArrayOf(20f, 10f), 0f)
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

        // 5. Compact table-dimension & live-aim badge shown ONLY when Debug Mode is enabled
        if (settings.debugMode && table != null && table.isValid) {
            val aimTag = if (result.isLiveAimActive && result.liveAimAngleDeg != null) {
                "LIVE ${"%.1f".format(result.liveAimAngleDeg)}°"
            } else {
                "AUTO"
            }
            val statusText = "$aimTag | ${result.frameWidth}x${result.frameHeight} | WHITE LINE / CONTACT"
            val compact = targetH < 850f
            hudTextPaint.textSize = if (compact) 20f else 24f
            val pillW = minOf(targetW * 0.78f, hudTextPaint.measureText(statusText) + 36f)
            val cx = targetW * 0.5f
            val topY = if (compact) 8f else 16f
            val pillH = if (compact) 34f else 42f
            val pillRect = RectF(cx - pillW * 0.5f, topY, cx + pillW * 0.5f, topY + pillH)
            hudBorderPaint.color = if (result.isLiveAimActive) Color.parseColor("#00E5FF") else Color.parseColor("#00E676")
            canvas.drawRoundRect(pillRect, 16f, 16f, hudBgPaint)
            canvas.drawRoundRect(pillRect, 16f, 16f, hudBorderPaint)
            canvas.drawText(statusText, cx, topY + pillH * 0.68f, hudTextPaint)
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
    private var displayWidth: Int = 0
    private var displayHeight: Int = 0
    private val screenOrigin = IntArray(2)

    fun updateDisplayMetrics(realWidth: Int, realHeight: Int) {
        displayWidth = realWidth
        displayHeight = realHeight
        postInvalidate()
    }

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

        getLocationOnScreen(screenOrigin)
        val targetW = if (displayWidth > 0) displayWidth.toFloat() else width.toFloat()
        val targetH = if (displayHeight > 0) displayHeight.toFloat() else height.toFloat()
        val scaleX = targetW / res.frameWidth.toFloat()
        val scaleY = targetH / res.frameHeight.toFloat()

        val saveCount = canvas.save()
        if (screenOrigin[0] != 0 || screenOrigin[1] != 0) {
            canvas.translate(-screenOrigin[0].toFloat(), -screenOrigin[1].toFloat())
        }
        OverlayRenderer.draw(canvas, res, currentSettings, scaleX, scaleY, targetW, targetH)
        canvas.restoreToCount(saveCount)
    }
}
