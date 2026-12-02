package com.example.poolaimassist

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PathEffect
import android.graphics.DashPathEffect
import android.view.View
import kotlin.math.abs

/** Transparent overlay; all drawing is controlled by the floating feature switches. */
class OverlayView(context: Context) : View(context) {
    @Volatile private var cueBall: Ball? = null
    @Volatile private var detectedBalls: List<Ball> = emptyList()
    @Volatile private var guides: List<ShotGuide> = emptyList()
    @Volatile private var firstContact: Ball? = null
    @Volatile private var pocketPoints: List<Pt> = emptyList()
    @Volatile private var settings = AimSettings()

    private val ballPaint = paint(Color.argb(170, 255, 255, 255), Paint.Style.STROKE, 2.5f)
    private val bestLinePaint = paint(Color.YELLOW, Paint.Style.STROKE, 6f)
    private val altLinePaint = paint(Color.argb(130, 255, 255, 255), Paint.Style.STROKE, 2.5f)
    private val ghostPaint = paint(Color.argb(210, 255, 255, 255), Paint.Style.STROKE, 3.5f)
    private val pocketPaint = paint(Color.CYAN, Paint.Style.STROKE, 4f)
    private val firstPaint = paint(Color.MAGENTA, Paint.Style.STROKE, 5f)
    private val cushionPaint = paint(Color.argb(190, 0, 220, 255), Paint.Style.STROKE, 3f).apply {
        pathEffect = DashPathEffect(floatArrayOf(12f, 9f), 0f)
    }

    private fun paint(color: Int, style: Paint.Style, width: Float) = Paint().apply {
        this.color = color; this.style = style; strokeWidth = width; isAntiAlias = true
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (settings.sixPocketDetection) pocketPoints.forEach { canvas.drawCircle(it.x, it.y, 22f, pocketPaint) }
        if (settings.ballDetection) detectedBalls.forEach { canvas.drawCircle(it.center.x, it.center.y, it.radiusPx, ballPaint) }
        val cue = cueBall ?: return
        val best = guides.firstOrNull()
        if (settings.autoAim && best != null) {
            // All calculated object-ball routes, with the best route highlighted.
            if (settings.objectBallPath) {
                guides.forEach { canvas.drawLine(it.objectBall.center.x, it.objectBall.center.y, it.pocket.x, it.pocket.y, altLinePaint) }
                canvas.drawLine(best.objectBall.center.x, best.objectBall.center.y, best.pocket.x, best.pocket.y, bestLinePaint)
            }
            canvas.drawLine(cue.center.x, cue.center.y, best.ghostBallCenter.x, best.ghostBallCenter.y, bestLinePaint)
            canvas.drawCircle(best.ghostBallCenter.x, best.ghostBallCenter.y, best.objectBall.radiusPx, ghostPaint)
            if (settings.longAimLine) drawExtendedAim(canvas, cue.center, best.ghostBallCenter)
            if (settings.firstContact) {
                val target = firstContact ?: best.objectBall
                canvas.drawCircle(target.center.x, target.center.y, target.radiusPx + 8f, firstPaint)
            }
            if (settings.cushionPrediction) drawOneCushionPredictions(canvas, best)
        }
    }

    private fun drawExtendedAim(canvas: Canvas, start: Pt, through: Pt) {
        val d = (through - start).normalized()
        if (d.length() < 0.001f) return
        val candidates = mutableListOf<Float>()
        if (d.x > 0) candidates.add((width - start.x) / d.x) else if (d.x < 0) candidates.add(-start.x / d.x)
        if (d.y > 0) candidates.add((height - start.y) / d.y) else if (d.y < 0) candidates.add(-start.y / d.y)
        val t = candidates.filter { it > 0 }.minOrNull() ?: return
        val end = start + d * t
        canvas.drawLine(start.x, start.y, end.x, end.y, altLinePaint)
    }

    /** Draw a basic one-rail bank prediction using mirrored-pocket geometry. */
    private fun drawOneCushionPredictions(canvas: Canvas, guide: ShotGuide) {
        if (pocketPoints.size != 6) return
        val left = pocketPoints.minOf { it.x }; val right = pocketPoints.maxOf { it.x }
        val top = pocketPoints.minOf { it.y }; val bottom = pocketPoints.maxOf { it.y }
        if (right - left < 100f || bottom - top < 100f) return
        val p = guide.pocket; val s = guide.objectBall.center
        val mirrors = listOf(Pt(p.x, 2f * top - p.y), Pt(p.x, 2f * bottom - p.y), Pt(2f * left - p.x, p.y), Pt(2f * right - p.x, p.y))
        for (m in mirrors) {
            val dx = m.x - s.x; val dy = m.y - s.y
            if (abs(dx) < 0.001f || abs(dy) < 0.001f) continue
            val candidates = mutableListOf<Pt>()
            val yTop = s.y + dx * ((top - s.y) / dy)
            val yBottom = s.y + dx * ((bottom - s.y) / dy)
            val xLeft = s.x + dy * ((left - s.x) / dx)
            val xRight = s.x + dy * ((right - s.x) / dx)
            if (yTop in left..right && yTop.isFinite()) candidates.add(Pt(yTop, top))
            if (yBottom in left..right && yBottom.isFinite()) candidates.add(Pt(yBottom, bottom))
            if (xLeft in top..bottom && xLeft.isFinite()) candidates.add(Pt(left, xLeft))
            if (xRight in top..bottom && xRight.isFinite()) candidates.add(Pt(right, xRight))
            val bounce = candidates.minByOrNull { (it - s).length() } ?: continue
            canvas.drawLine(s.x, s.y, bounce.x, bounce.y, cushionPaint)
            canvas.drawLine(bounce.x, bounce.y, p.x, p.y, cushionPaint)
            break
        }
    }

    fun update(cue: Ball?, balls: List<Ball>, newGuides: List<ShotGuide>, contact: Ball?) {
        cueBall = cue; detectedBalls = balls; guides = newGuides; firstContact = contact
        postInvalidate()
    }
    fun setPockets(newPockets: List<Pt>) { pocketPoints = newPockets; postInvalidate() }
    fun setSettings(newSettings: AimSettings) { settings = newSettings; postInvalidate() }
}
