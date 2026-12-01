package com.example.poolaimassist

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.View

/**
 * Transparent full-screen view drawn via WindowManager (TYPE_APPLICATION_OVERLAY) that
 * renders the current shot guides and detected white aim line on top of the game.
 */
class OverlayView(context: Context) : View(context) {

    @Volatile
    private var guidesEnabled: Boolean = true

    @Volatile
    private var captureStatus: String = "CAPTURE: WAITING"

    private val statusPaint = Paint().apply {
        color = Color.WHITE
        textSize = 30f
        style = Paint.Style.FILL
        isAntiAlias = true
    }

    @Volatile
    var cueBall: Ball? = null
    @Volatile
    var detectedBalls: List<Ball> = emptyList()
    @Volatile
    var guides: List<ShotGuide> = emptyList()
    @Volatile
    var pocketPoints: List<Pt> = emptyList()
    @Volatile
    var tableBounds: TableBounds? = null
    @Volatile
    var whiteAimLine: WhiteAimLine? = null

    private val bestLinePaint = Paint().apply {
        color = Color.YELLOW
        strokeWidth = 6f
        style = Paint.Style.STROKE
        isAntiAlias = true
    }
    private val aimLinePaint = Paint().apply {
        color = Color.argb(230, 80, 255, 120)
        strokeWidth = 5f
        style = Paint.Style.STROKE
        isAntiAlias = true
    }
    private val altLinePaint = Paint().apply {
        color = Color.argb(140, 255, 255, 255)
        strokeWidth = 3f
        style = Paint.Style.STROKE
        isAntiAlias = true
    }
    private val ghostBallPaint = Paint().apply {
        color = Color.argb(180, 255, 255, 255)
        style = Paint.Style.STROKE
        strokeWidth = 4f
        isAntiAlias = true
    }
    private val tablePaint = Paint().apply {
        color = Color.argb(170, 0, 255, 180)
        strokeWidth = 3f
        style = Paint.Style.STROKE
        isAntiAlias = true
    }
    private val pocketPaint = Paint().apply {
        color = Color.argb(190, 0, 200, 255)
        style = Paint.Style.STROKE
        strokeWidth = 4f
        isAntiAlias = true
    }
    private val ballMarkerPaint = Paint().apply {
        color = Color.argb(210, 255, 80, 40)
        style = Paint.Style.STROKE
        strokeWidth = 3f
        isAntiAlias = true
    }
    private val cueMarkerPaint = Paint().apply {
        color = Color.YELLOW
        style = Paint.Style.STROKE
        strokeWidth = 4f
        isAntiAlias = true
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.drawText(captureStatus, 24f, 42f, statusPaint)
        if (!guidesEnabled) return

        tableBounds?.let { b -> canvas.drawRect(b.left, b.top, b.right, b.bottom, tablePaint) }
        for (p in pocketPoints) {
            canvas.drawCircle(p.x, p.y, 22f, pocketPaint)
        }

        for (ball in detectedBalls) {
            canvas.drawCircle(
                ball.center.x, ball.center.y,
                (ball.radiusPx + 5f).coerceAtLeast(8f),
                if (ball.isCueBall) cueMarkerPaint else ballMarkerPaint
            )
        }

        whiteAimLine?.let { aim ->
            canvas.drawLine(aim.start.x, aim.start.y, aim.end.x, aim.end.y, aimLinePaint)
        }

        val cue = cueBall ?: return
        if (guides.isEmpty()) return

        for (g in guides) {
            canvas.drawLine(g.objectBall.center.x, g.objectBall.center.y, g.pocket.x, g.pocket.y, altLinePaint)
        }

        val best = guides.first()
        canvas.drawLine(cue.center.x, cue.center.y, best.ghostBallCenter.x, best.ghostBallCenter.y, bestLinePaint)
        canvas.drawLine(best.objectBall.center.x, best.objectBall.center.y, best.pocket.x, best.pocket.y, bestLinePaint)
        canvas.drawCircle(best.ghostBallCenter.x, best.ghostBallCenter.y, best.objectBall.radiusPx, ghostBallPaint)
    }

    fun setCaptureStatus(status: String) {
        captureStatus = status
        postInvalidate()
    }

    fun setGuidesEnabled(enabled: Boolean) {
        guidesEnabled = enabled
        postInvalidate()
    }

    fun update(
        cue: Ball?,
        newGuides: List<ShotGuide>,
        balls: List<Ball> = emptyList(),
        aimLine: WhiteAimLine? = null
    ) {
        cueBall = cue
        guides = newGuides
        detectedBalls = balls
        whiteAimLine = aimLine
        postInvalidate()
    }

    fun updateTableBounds(bounds: TableBounds?) {
        tableBounds = bounds
        postInvalidate()
    }

    fun setPockets(newPockets: List<Pt>) {
        pocketPoints = newPockets
        postInvalidate()
    }
}
