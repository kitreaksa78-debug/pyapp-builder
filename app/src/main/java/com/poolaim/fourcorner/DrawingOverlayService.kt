package com.poolaim.fourcorner

import android.app.Service
import android.content.Intent
import android.graphics.*
import android.os.IBinder
import android.view.*
import android.widget.*
import android.graphics.PixelFormat
import kotlin.math.hypot

class DrawingOverlayService : Service() {
    private lateinit var wm: WindowManager
    private lateinit var canvasView: DrawView
    private lateinit var panel: LinearLayout
    private lateinit var info: TextView
    private var drawEnabled = false
    private var cornerMode = true
    private var panelLp: WindowManager.LayoutParams? = null
    private var canvasLp: WindowManager.LayoutParams? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        val type = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        canvasView = DrawView()
        canvasLp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT
        )
        wm.addView(canvasView, canvasLp)

        panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(10, 10, 10, 10)
            setBackgroundColor(Color.argb(220, 25, 30, 40))
        }
        info = TextView(this).apply {
            text = "4-CORNER MODE\nTap 4 corners"
            textSize = 14f
            setTextColor(Color.WHITE)
            setPadding(8, 8, 8, 8)
        }
        panel.addView(info)
        addButton("DRAW OFF / ON") { setDrawEnabled(!drawEnabled) }
        addButton("MODE: 4 CORNERS / LINE") {
            cornerMode = !cornerMode
            canvasView.cornerMode = cornerMode
            updateInfo()
        }
        addButton("UNDO") { canvasView.undo(); updateInfo() }
        addButton("CLEAR") { canvasView.clear(); updateInfo() }
        addButton("CLOSE") { stopSelf() }

        val p = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.RIGHT or Gravity.CENTER_VERTICAL
            x = 8
            y = 0
        }
        panelLp = p
        wm.addView(panel, p)
        canvasView.onPointsChanged = { updateInfo() }
    }

    private fun addButton(label: String, action: () -> Unit) {
        val b = Button(this).apply {
            text = label
            textSize = 12f
            isAllCaps = false
            setOnClickListener { action() }
        }
        panel.addView(b, LinearLayout.LayoutParams(190, 58))
    }

    private fun setDrawEnabled(enabled: Boolean) {
        drawEnabled = enabled
        val lp = canvasLp ?: return
        lp.flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            if (enabled) 0 else WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        wm.updateViewLayout(canvasView, lp)
        updateInfo()
    }

    private fun updateInfo() {
        if (!::info.isInitialized) return
        val pts = canvasView.points
        val details = pts.mapIndexed { i, p -> "P${i + 1}: ${p.x.toInt()}, ${p.y.toInt()}" }
        info.text = (if (cornerMode) "4-CORNER" else "LINE") +
            "\nDRAW: " + if (drawEnabled) "ON" else "OFF" +
            "\nCorners: ${pts.size}/4" +
            if (details.isEmpty()) "\nTap four table corners" else "\n" + details.joinToString("\n")
    }

    override fun onDestroy() {
        try { wm.removeView(canvasView) } catch (_: Exception) {}
        try { wm.removeView(panel) } catch (_: Exception) {}
        super.onDestroy()
    }

    inner class DrawView : View(this@DrawingOverlayService) {
        val points = mutableListOf<PointF>()
        var cornerMode = true
        var onPointsChanged: (() -> Unit)? = null
        private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.GREEN
            strokeWidth = 5f
            style = Paint.Style.STROKE
        }
        private val pointPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.YELLOW
            style = Paint.Style.FILL
        }
        private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 28f
            typeface = Typeface.DEFAULT_BOLD
            setShadowLayer(4f, 1f, 1f, Color.BLACK)
        }
        private val cyanPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.CYAN
            strokeWidth = 5f
            style = Paint.Style.STROKE
        }
        private var lineStart: PointF? = null
        private var lineEnd: PointF? = null

        override fun onTouchEvent(event: android.view.MotionEvent): Boolean {
            if (!drawEnabled) return false
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    if (cornerMode) {
                        if (points.size == 4) points.clear()
                        points.add(PointF(event.x, event.y))
                        invalidate()
                        onPointsChanged?.invoke()
                    } else {
                        lineStart = PointF(event.x, event.y)
                        lineEnd = PointF(event.x, event.y)
                    }
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (!cornerMode && lineStart != null) {
                        lineEnd = PointF(event.x, event.y)
                        invalidate()
                    }
                    return true
                }
                MotionEvent.ACTION_UP -> {
                    if (!cornerMode && lineStart != null && lineEnd != null) {
                        points.clear()
                        points.add(lineStart!!)
                        points.add(lineEnd!!)
                        invalidate()
                        onPointsChanged?.invoke()
                    }
                    return true
                }
            }
            return true
        }

        fun undo() {
            if (points.isNotEmpty()) points.removeAt(points.lastIndex)
            invalidate()
        }
        fun clear() {
            points.clear(); lineStart = null; lineEnd = null
            invalidate(); onPointsChanged?.invoke()
        }

        override fun onDraw(c: Canvas) {
            super.onDraw(c)
            if (cornerMode) {
                for (i in 0 until points.size - 1) c.drawLine(points[i].x, points[i].y, points[i + 1].x, points[i + 1].y, linePaint)
                if (points.size == 4) c.drawLine(points[3].x, points[3].y, points[0].x, points[0].y, linePaint)
                points.forEachIndexed { i, p ->
                    c.drawCircle(p.x, p.y, 10f, pointPaint)
                    c.drawText("P${i + 1}", p.x + 12f, p.y - 12f, textPaint)
                }
            } else {
                val a = lineStart
                val b = lineEnd
                if (a != null && b != null) {
                    c.drawLine(a.x, a.y, b.x, b.y, cyanPaint)
                    val d = hypot((b.x - a.x).toDouble(), (b.y - a.y).toDouble()).toInt()
                    c.drawText("${d}px", b.x + 12f, b.y - 12f, textPaint)
                }
                if (points.size == 2) {
                    c.drawLine(points[0].x, points[0].y, points[1].x, points[1].y, cyanPaint)
                }
            }
        }
    }
}
