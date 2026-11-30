package com.poolaim.drawing

import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.*
import android.os.IBinder
import android.view.*
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.hypot

class DrawingOverlayService : Service() {
    private lateinit var wm: WindowManager
    private var canvasView: DrawCanvas? = null
    private var controls: LinearLayout? = null
    private var drawingEnabled = false
    private var straightLine = false
    private var colorIndex = 0
    private val colors = intArrayOf(Color.YELLOW, Color.GREEN, Color.RED, Color.CYAN, Color.WHITE)

    override fun onCreate() {
        super.onCreate()
        wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        addCanvas()
        addControls()
        setDrawing(false)
    }

    private fun overlayType() = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY

    private fun addCanvas() {
        canvasView = DrawCanvas(this) { length ->
            controls?.findViewWithTag<TextView>("measure")?.text =
                "ចម្ងាយ: ${length.toInt()} px"
        }
        val p = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT
        )
        wm.addView(canvasView, p)
    }

    private fun addControls() {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(8, 8, 8, 8)
            setBackgroundColor(0xDD20242A.toInt())
        }
        fun button(label: String, action: () -> Unit) {
            bar.addView(Button(this).apply {
                text = label
                textSize = 11f
                setOnClickListener { action() }
            }, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ))
        }
        val measure = TextView(this).apply {
            tag = "measure"
            text = "ចម្ងាយ: 0 px"
            setTextColor(Color.WHITE)
            textSize = 11f
            setPadding(6, 6, 6, 6)
        }
        bar.addView(measure)
        button("DRAW OFF / ON") { setDrawing(!drawingEnabled) }
        button("បន្ទាត់ត្រង់ / សេរី") {
            straightLine = !straightLine
            canvasView?.straightLine = straightLine
        }
        button("ពណ៌") {
            colorIndex = (colorIndex + 1) % colors.size
            canvasView?.lineColor = colors[colorIndex]
        }
        button("លុបបន្ទាត់") { canvasView?.clearAll() }
        button("បិទ") { stopSelf() }

        controls = bar
        val cp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            x = 12
            y = 110
        }
        wm.addView(bar, cp)
    }

    private fun setDrawing(enabled: Boolean) {
        drawingEnabled = enabled
        val view = canvasView ?: return
        val params = view.layoutParams as WindowManager.LayoutParams
        params.flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            if (enabled) 0 else WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        wm.updateViewLayout(view, params)
        view.invalidate()
    }

    override fun onDestroy() {
        canvasView?.let { if (it.isAttachedToWindow) wm.removeView(it) }
        controls?.let { if (it.isAttachedToWindow) wm.removeView(it) }
        canvasView = null
        controls = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}

private class DrawCanvas(
    context: Context,
    private val onMeasure: (Float) -> Unit
) : View(context) {
    private data class Stroke(val path: Path, val color: Int, val width: Float)
    private val strokes = mutableListOf<Stroke>()
    private var activePath: Path? = null
    private var startX = 0f
    private var startY = 0f
    private var endX = 0f
    private var endY = 0f
    var straightLine = true
    var lineColor = Color.YELLOW
    private val lineWidth = 5f
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.action) {
            MotionEvent.ACTION_DOWN -> {
                startX = e.x; startY = e.y
                endX = e.x; endY = e.y
                activePath = Path().apply { moveTo(startX, startY) }
                invalidate()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                endX = e.x; endY = e.y
                if (!straightLine) activePath?.lineTo(e.x, e.y)
                onMeasure(hypot((endX - startX).toDouble(), (endY - startY).toDouble()).toFloat())
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP -> {
                endX = e.x; endY = e.y
                val path = if (straightLine) {
                    Path().apply { moveTo(startX, startY); lineTo(endX, endY) }
                } else activePath ?: Path()
                strokes.add(Stroke(path, lineColor, lineWidth))
                activePath = null
                onMeasure(hypot((endX - startX).toDouble(), (endY - startY).toDouble()).toFloat())
                invalidate()
                return true
            }
        }
        return true
    }

    override fun onDraw(c: Canvas) {
        super.onDraw(c)
        strokes.forEach {
            paint.color = it.color
            paint.strokeWidth = it.width
            c.drawPath(it.path, paint)
        }
        activePath?.let {
            paint.color = lineColor
            paint.strokeWidth = lineWidth
            if (straightLine) {
                c.drawLine(startX, startY, endX, endY, paint)
            } else c.drawPath(it, paint)
        }
    }

    fun clearAll() {
        strokes.clear()
        activePath = null
        onMeasure(0f)
        invalidate()
    }
}
