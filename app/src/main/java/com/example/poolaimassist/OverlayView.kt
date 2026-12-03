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
        // Clean gameplay renderer: never draw calibration borders, pocket numbers,
        // ball labels, debug HUD, or speculative cushion rebounds over the game.
        val sx = scaleX
        val sy = scaleY
        val sMean = (sx + sy) * 0.5f

        if (!result.isLiveAimActive) return

        // White line: show only the detected cue guideline up to the first real contact
        // (or its detected endpoint). This is the one reliable live visual input.
        val cuePts = result.liveAimCushionPath
        if (cuePts.size >= 2) {
            for (i in 0 until cuePts.lastIndex) {
                val a = cuePts[i]
                val b = cuePts[i + 1]
                canvas.drawLine(a.x * sx, a.y * sy, b.x * sx, b.y * sy, cueAimOutlinePaint)
                canvas.drawLine(a.x * sx, a.y * sy, b.x * sx, b.y * sy, cueAimPaint)
            }
        } else if (result.cueAimLine != null) {
            val (a, b) = result.cueAimLine
            canvas.drawLine(a.x * sx, a.y * sy, b.x * sx, b.y * sy, cueAimOutlinePaint)
            canvas.drawLine(a.x * sx, a.y * sy, b.x * sx, b.y * sy, cueAimPaint)
        }

        val guide = result.shotGuides.firstOrNull { it.isLiveAim && !it.isBlocked }
            ?: result.shotGuides.firstOrNull { it.isLiveAim }
            ?: return

        // A small ring identifies the estimated first contact; no text badge is drawn.
        if (settings.firstContact) {
            val x = guide.firstContactPoint.x * sx
            val y = guide.firstContactPoint.y * sy
            canvas.drawCircle(x, y, max(7f, guide.targetBall.radius * sMean * 0.55f), firstContactPaint)
        }

        // Draw only the detected first object's straight path. Cushion prediction is
        // intentionally omitted: the current capture pipeline does not measure spin,
        // speed, or later ball contacts well enough to claim a reliable bank/chain path.
        if (settings.objectBallPath && guide.pocketsHitAfterBank != null && guide.objectBallBouncePoints.size >= 2) {
            val points = guide.objectBallBouncePoints
            objectPathPaint.pathEffect = null
            objectPathPaint.color = Color.parseColor("#FFD54F")
            for (i in 0 until points.lastIndex) {
                val a = points[i]
                val b = points[i + 1]
                canvas.drawLine(a.x * sx, a.y * sy, b.x * sx, b.y * sy, cueAimOutlinePaint)
                canvas.drawLine(a.x * sx, a.y * sy, b.x * sx, b.y * sy, objectPathPaint)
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
