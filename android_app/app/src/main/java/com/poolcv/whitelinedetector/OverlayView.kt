package com.poolcv.whitelinedetector

import android.content.Context
import android.graphics.*
import android.view.View

/**
 * Clean thin color-coded overlay canvas:
 *   - White: cue path, ghost ball outline, contact dot, dashed deflection
 *   - Yellow: Ball 1 full geometric path
 *   - Red: Ball 2 combo full geometric path
 * No debug borders or pocket rings on the live overlay.
 */
class OverlayView(context: Context) : View(context) {

    var config: WhiteLineConfig = WhiteLineConfig()
    var tableBounds: TableBounds? = null
    var result: WhiteLineResult? = null
    var ball2: Pt? = null

    private val whitePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val whiteDashPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(195, 255, 255, 255)
        style = Paint.Style.STROKE
        pathEffect = DashPathEffect(floatArrayOf(10f, 10f), 0f)
    }
    private val whiteDotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.FILL
    }
    private val yellowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(250, 204, 21)
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val redPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(239, 68, 68)
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val wl = result ?: return
        val table = tableBounds ?: return
        if (!wl.found) return

        val cue = wl.cueStart ?: return
        val dir = wl.mainDir ?: return
        val ghost = wl.ghostBall ?: return
        val r = wl.ghostRadius
        val lw = config.lineWidthPx

        whitePaint.strokeWidth = lw
        whiteDashPaint.strokeWidth = (lw * 0.9f).coerceAtLeast(1f)
        yellowPaint.strokeWidth = lw
        redPaint.strokeWidth = lw

        // 1. White cue path to ghost ball + ghost ball thin circle
        canvas.drawLine(cue.x, cue.y, ghost.x, ghost.y, whitePaint)
        canvas.drawCircle(ghost.x, ghost.y, r, whitePaint)

        // 2. If in-game impact stub found, draw exact full geometric paths
        val stubDir = wl.stubDir
        if (wl.stubFound && stubDir != null) {
            val contact = Pt(ghost.x + stubDir.x * r, ghost.y + stubDir.y * r)
            canvas.drawCircle(contact.x, contact.y, (lw * 1.1f).coerceAtLeast(2f), whiteDotPaint)

            // Cue ball deflection tangent
            val cross = dir.x * stubDir.y - dir.y * stubDir.x
            val perp = if (cross >= 0f) Pt(stubDir.y, -stubDir.x) else Pt(-stubDir.y, stubDir.x)
            val deflectPts = TrajectoryEngine.traceRayWithBounces(ghost, perp, table, r, 1)
            drawPolyline(canvas, deflectPts, whiteDashPaint)

            val b1Start = Pt(ghost.x + stubDir.x * (r * 2f), ghost.y + stubDir.y * (r * 2f))
            val b2 = ball2
            val tHit2 = if (b2 != null) TrajectoryEngine.rayCircleHit(b1Start, stubDir, b2, r * 2f) else null
            if (b2 != null && tHit2 != null) {
                val ghost2 = Pt(b1Start.x + stubDir.x * tHit2, b1Start.y + stubDir.y * tHit2)
                canvas.drawLine(b1Start.x, b1Start.y, ghost2.x, ghost2.y, yellowPaint)
                canvas.drawCircle(ghost2.x, ghost2.y, r, yellowPaint)

                val b2Dir = Pt(b2.x - ghost2.x, b2.y - ghost2.y)
                val b2Pts = TrajectoryEngine.traceRayWithBounces(b2, b2Dir, table, r, config.maxBounces)
                drawPolyline(canvas, b2Pts, redPaint)
            } else {
                val b1Pts = TrajectoryEngine.traceRayWithBounces(b1Start, stubDir, table, r, config.maxBounces)
                drawPolyline(canvas, b1Pts, yellowPaint)
            }
        } else {
            val cuePts = TrajectoryEngine.traceRayWithBounces(cue, dir, table, r, config.maxBounces)
            drawPolyline(canvas, cuePts, whitePaint)
        }
    }

    private fun drawPolyline(canvas: Canvas, pts: List<Pt>, paint: Paint) {
        if (pts.size < 2) return
        val path = Path()
        path.moveTo(pts[0].x, pts[0].y)
        for (i in 1 until pts.size) path.lineTo(pts[i].x, pts[i].y)
        canvas.drawPath(path, paint)
    }
}
