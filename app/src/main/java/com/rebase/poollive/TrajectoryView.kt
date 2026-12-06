package com.rebase.poollive

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PointF
import android.view.MotionEvent
import android.view.View
import kotlin.math.max
import kotlin.math.min

/** Full-screen transparent view that draws the predicted lines on top of the game. */
class TrajectoryView(context: Context, private val calibration: Calibration) : View(context) {
    @Volatile var frame: Frame? = null
    @Volatile var table: LiveConfigLoader.Table? = null
    @Volatile var statusText: String = ""

    var calibrating = false
    var onCalibrationDone: (() -> Unit)? = null
    private var firstTap: PointF? = null

    private fun stroke(argb: Int, width: Float) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = argb
        strokeWidth = width
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }

    private val cuePaint = stroke(Color.WHITE, 5f)
    private val objectPaint = stroke(Color.YELLOW, 5f)
    private val afterPaint = stroke(Color.CYAN, 4f)
    private val ghostPaint = stroke(Color.WHITE, 3f)
    private val rectPaint = stroke(Color.GREEN, 3f)
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 34f
        setShadowLayer(4f, 0f, 0f, Color.BLACK)
    }

    fun newFrame(f: Frame) {
        frame = f
        postInvalidate()
    }

    fun newStatus(s: String) {
        statusText = s
        postInvalidate()
    }

    override fun onDraw(canvas: Canvas) {
        if (calibrating) {
            drawCalibration(canvas)
            return
        }
        val f = frame
        val t = table
        if (f == null || t == null || !calibration.isSet) {
            val hint = when {
                t == null -> "config: table limits or ball radius not set"
                !calibration.isSet -> "not calibrated: open the app and tap Calibrate"
                else -> statusText
            }
            canvas.drawText(hint, 24f, 48f, textPaint)
            return
        }

        fun draw(segments: List<Seg>, paint: Paint) {
            for (s in segments) {
                val a = calibration.toScreen(t, s.a.x, s.a.y)
                val b = calibration.toScreen(t, s.b.x, s.b.y)
                canvas.drawLine(a.x, a.y, b.x, b.y, paint)
            }
        }
        draw(f.cuePath, cuePaint)
        draw(f.objectPath, objectPaint)
        draw(f.cueAfterPath, afterPaint)
        f.hit?.let {
            val c = calibration.toScreen(t, it.cueCenter.x, it.cueCenter.y)
            canvas.drawCircle(c.x, c.y, calibration.radiusPx(t), ghostPaint)
        }
    }

    private fun drawCalibration(canvas: Canvas) {
        canvas.drawText("Tap two opposite corners of the area where a ball CENTRE can travel", 24f, 48f, textPaint)
        val a = firstTap
        canvas.drawText(if (a == null) "1/2: tap one corner" else "2/2: tap the opposite corner", 24f, 96f, textPaint)
        if (a != null) canvas.drawCircle(a.x, a.y, 14f, rectPaint)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (!calibrating) return false
        if (e.actionMasked != MotionEvent.ACTION_DOWN) return true
        val a = firstTap
        if (a == null) {
            firstTap = PointF(e.x, e.y)
        } else {
            val l = min(a.x, e.x)
            val r = max(a.x, e.x)
            val t = min(a.y, e.y)
            val b = max(a.y, e.y)
            firstTap = null
            if (r - l > 50f && b - t > 50f) {
                calibration.setRect(l, t, r, b)
                calibration.save()
                calibrating = false
                onCalibrationDone?.invoke()
            }
        }
        invalidate()
        return true
    }
}
