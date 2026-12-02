package com.example.poolaimassist

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.view.View

/** Transparent live guide layer. Coordinates use the captured full-screen pixel space. */
class OverlayView(context: Context) : View(context) {
    @Volatile var cueBall: Ball? = null
    @Volatile var guides: List<ShotGuide> = emptyList()
    @Volatile var pocketPoints: List<Pt> = emptyList()
    @Volatile var detectedBalls: List<Ball> = emptyList()
    @Volatile private var tableBounds: FloatArray? = null
    @Volatile private var featureSettings: Map<String, Boolean> = emptyMap()

    fun setFeatureSettings(settings: Map<String, Boolean>) {
        featureSettings = settings
        postInvalidate()
    }

    private fun enabled(key: String) = featureSettings[key] ?: true

    private val cueLine = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; strokeWidth = 5f; style = Paint.Style.STROKE
    }
    private val faintLine = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(75, 255, 255, 255); strokeWidth = 2.5f; style = Paint.Style.STROKE
    }
    private val targetLine = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeWidth = 6f; style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND
    }
    private val ballRing = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 3f
    }
    private val pocketPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.CYAN; style = Paint.Style.STROKE; strokeWidth = 4f
    }
    private val tablePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.GREEN; style = Paint.Style.STROKE; strokeWidth = 3f
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; textSize = 28f; setShadowLayer(5f, 1f, 1f, Color.BLACK)
    }
    private val pocketStatusPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.YELLOW; textSize = 25f; isFakeBoldText = true
        setShadowLayer(5f, 1f, 1f, Color.BLACK)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (enabled("pockets")) {
            tableBounds?.let { b ->
                if (b.size >= 4) canvas.drawRect(b[0], b[1], b[2], b[3], tablePaint)
            }
            pocketPoints.forEachIndexed { index, point ->
                canvas.drawCircle(point.x, point.y, 22f, pocketPaint)
                canvas.drawText("${index + 1}", point.x + 18f, point.y - 18f, textPaint)
            }
            pocketStatusPaint.color = if (pocketPoints.size == 6) Color.GREEN else Color.YELLOW
            canvas.drawText(if (pocketPoints.size == 6) "SIX POCKETS LOCKED" else "SCANNING SIX POCKETS...", 24f, 42f, pocketStatusPaint)
        }

        // Live ball markers: outline each ball using its sampled color.
        if (enabled("ball_detection")) detectedBalls.forEach { ball ->
            ballRing.color = if (ball.isCueBall) Color.WHITE else ball.displayColor
            canvas.drawCircle(ball.center.x, ball.center.y, ball.radiusPx + 5f, ballRing)
            if (ball.label.isNotBlank()) {
                textPaint.textSize = 18f
                textPaint.textAlign = Paint.Align.CENTER
                canvas.drawText(ball.label, ball.center.x, ball.center.y + 6f, textPaint)
            }
        }

        val cue = cueBall ?: return
        val best = guides.firstOrNull() ?: return

        // Alternative target paths remain faint; the selected target path is color-coded.
        if (enabled("object_path")) {
            guides.drop(1).take(8).forEach { g ->
                canvas.drawLine(g.objectBall.center.x, g.objectBall.center.y, g.pocket.x, g.pocket.y, faintLine)
            }
            targetLine.color = best.objectBall.displayColor
            canvas.drawLine(best.objectBall.center.x, best.objectBall.center.y, best.pocket.x, best.pocket.y, targetLine)
        }

        // Cue-ball aiming line to the ghost-ball contact point.
        if (enabled("auto_aim") || enabled("long_line")) {
            canvas.drawLine(cue.center.x, cue.center.y, best.ghostBallCenter.x, best.ghostBallCenter.y, cueLine)
        }

        if (enabled("first_contact")) {
            ballRing.color = best.objectBall.displayColor
            ballRing.strokeWidth = 7f
            canvas.drawCircle(best.objectBall.center.x, best.objectBall.center.y, best.objectBall.radiusPx + 10f, ballRing)
            canvas.drawText("FIRST CONTACT", best.objectBall.center.x + best.objectBall.radiusPx + 10f,
                best.objectBall.center.y - best.objectBall.radiusPx - 8f, textPaint)
        }

        // Ghost-ball position indicates where the cue ball should contact the target.
        if (enabled("auto_aim")) {
            ballRing.color = Color.WHITE
            ballRing.strokeWidth = 3f
            canvas.drawCircle(best.ghostBallCenter.x, best.ghostBallCenter.y, best.objectBall.radiusPx, ballRing)
        }
    }

    fun update(cue: Ball?, newGuides: List<ShotGuide>, balls: List<Ball> = emptyList()) {
        cueBall = cue
        guides = newGuides
        detectedBalls = balls
        postInvalidate()
    }

    fun setPockets(newPockets: List<Pt>) {
        pocketPoints = newPockets
        postInvalidate()
    }

    fun setTableBounds(bounds: FloatArray?) {
        tableBounds = bounds
        postInvalidate()
    }
}
