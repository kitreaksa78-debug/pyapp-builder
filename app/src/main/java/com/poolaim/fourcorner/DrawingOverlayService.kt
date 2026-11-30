package com.poolaim.fourcorner

import android.app.Service
import android.content.Intent
import android.content.BroadcastReceiver
import android.content.IntentFilter
import android.graphics.*
import android.os.IBinder
import android.view.*
import android.widget.*
import android.graphics.PixelFormat
import kotlin.math.hypot
import kotlin.math.abs

class DrawingOverlayService : Service() {
    private lateinit var wm: WindowManager
    private lateinit var canvasView: DrawView
    private lateinit var panel: LinearLayout
    private lateinit var info: TextView
    private lateinit var miniButton: TextView
    private var drawEnabled = false
    private var cornerMode = true
    private var canvasLp: WindowManager.LayoutParams? = null
    private var panelLp: WindowManager.LayoutParams? = null
    private var miniLp: WindowManager.LayoutParams? = null
    private var detectedX = FloatArray(0)
    private var detectedY = FloatArray(0)
    private var detectedR = FloatArray(0)
    private var detectedLabels = emptyArray<String>()
    private var detectedScreenWidth = 0
    private var detectedScreenHeight = 0
    private val detectionReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: android.content.Context?, intent: Intent?) {
            if (intent?.action != ScreenCaptureService.ACTION_DETECTIONS) return
            detectedX = intent.getFloatArrayExtra("ball_x") ?: FloatArray(0)
            detectedY = intent.getFloatArrayExtra("ball_y") ?: FloatArray(0)
            detectedR = intent.getFloatArrayExtra("ball_r") ?: FloatArray(0)
            detectedLabels = intent.getStringArrayExtra("ball_labels") ?: emptyArray()
            detectedScreenWidth = intent.getIntExtra("screen_width", 0)
            detectedScreenHeight = intent.getIntExtra("screen_height", 0)
            if (::canvasView.isInitialized) canvasView.invalidate()
            updateInfo()
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        val filter = IntentFilter(ScreenCaptureService.ACTION_DETECTIONS)
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            registerReceiver(detectionReceiver, filter, RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            registerReceiver(detectionReceiver, filter)
        }
        val type = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY

        // Full-screen transparent drawing layer.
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
            setPadding(6, 6, 6, 6)
            setBackgroundColor(Color.argb(230, 22, 28, 39))
        }
        info = TextView(this).apply {
            textSize = 11f
            maxLines = 8
            setTextColor(Color.WHITE)
            setPadding(6, 5, 6, 5)
        }
        panel.addView(info, LinearLayout.LayoutParams(dp(174), LinearLayout.LayoutParams.WRAP_CONTENT))
        addButton("MINIMIZE MENU") { collapseMenu() }
        addButton("DRAW: OFF / ON") { setDrawEnabled(!drawEnabled) }
        addButton("MODE: 4 CORNERS / LINE") {
            cornerMode = !cornerMode
            canvasView.cornerMode = cornerMode
            updateInfo()
        }
        addButton("UNDO") { canvasView.undo(); updateInfo() }
        addButton("CLEAR") { canvasView.clear(); updateInfo() }
        addButton("CLOSE") { stopSelf() }

        panelLp = WindowManager.LayoutParams(
            dp(188),
            WindowManager.LayoutParams.WRAP_CONTENT,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.RIGHT or Gravity.TOP
            x = dp(5)
            y = dp(8)
        }
        wm.addView(panel, panelLp)

        // Small always-available menu handle, kept outside the table area by default.
        miniButton = TextView(this).apply {
            text = "☰"
            textSize = 24f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.argb(235, 25, 90, 160))
            setPadding(dp(10), dp(4), dp(10), dp(4))
            visibility = View.GONE
            setOnClickListener { expandMenu() }
        }
        miniLp = WindowManager.LayoutParams(
            dp(52), dp(48), type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.RIGHT
            x = dp(8)
            y = dp(8)
        }
        wm.addView(miniButton, miniLp)
        enableMiniDrag()

        canvasView.onPointsChanged = { updateInfo() }
        canvasView.post { updateInfo() }
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density + 0.5f).toInt()

    private fun addButton(label: String, action: () -> Unit) {
        val b = Button(this).apply {
            text = label
            textSize = 10f
            isAllCaps = false
            minHeight = 0
            setPadding(3, 0, 3, 0)
            setOnClickListener { action() }
        }
        panel.addView(b, LinearLayout.LayoutParams(dp(176), dp(40)).apply {
            topMargin = dp(2)
            bottomMargin = dp(2)
        })
    }

    private fun collapseMenu() {
        panel.visibility = View.GONE
        miniButton.visibility = View.VISIBLE
    }

    private fun expandMenu() {
        panel.visibility = View.VISIBLE
        miniButton.visibility = View.GONE
    }

    // Drag the compact menu handle away from any table corner if necessary.
    private fun enableMiniDrag() {
        var startX = 0
        var startY = 0
        var touchX = 0f
        var touchY = 0f
        var moved = false
        miniButton.setOnTouchListener { _, event ->
            val lp = miniLp ?: return@setOnTouchListener false
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    startX = lp.x
                    startY = lp.y
                    touchX = event.rawX
                    touchY = event.rawY
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - touchX).toInt()
                    val dy = (event.rawY - touchY).toInt()
                    if (kotlin.math.abs(dx) + kotlin.math.abs(dy) > dp(5)) moved = true
                    lp.x = (startX - dx).coerceAtLeast(0)
                    lp.y = (startY + dy).coerceAtLeast(0)
                    wm.updateViewLayout(miniButton, lp)
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) expandMenu()
                    true
                }
                else -> true
            }
        }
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
        if (!::info.isInitialized || !::canvasView.isInitialized) return
        val pts = canvasView.points
        val offset = IntArray(2)
        canvasView.getLocationOnScreen(offset)
        val lines = mutableListOf<String>()
        lines += if (cornerMode) "4 CORNERS" else "LINE MODE"
        lines += "DRAW: ${if (drawEnabled) "ON" else "OFF"}"
        lines += "LIVE CANDIDATES: ${detectedX.size}"
        if (cornerMode) {
            lines += "Points: ${pts.size}/4"
            pts.forEachIndexed { i, p ->
                lines += "P${i + 1}: ${p.x.toInt() + offset[0]}, ${p.y.toInt() + offset[1]}"
            }
            if (pts.size == 4) {
                fun dist(a: PointF, b: PointF): Double =
                    hypot((a.x - b.x).toDouble(), (a.y - b.y).toDouble())
                val top = dist(pts[0], pts[3])
                val bottom = dist(pts[1], pts[2])
                val left = dist(pts[0], pts[1])
                val right = dist(pts[3], pts[2])
                val area2 = abs(pts.indices.sumOf { i ->
                    val j = (i + 1) % 4
                    (pts[i].x * pts[j].y - pts[j].x * pts[i].y).toDouble()
                })
                lines += "Width avg: ${((top + bottom) / 2).toInt()} px"
                lines += "Height avg: ${((left + right) / 2).toInt()} px"
                lines += "Area: ${(area2 / 2).toLong()} px2"
            } else {
                lines += "Tap P1-P2-P3-P4 around table"
            }
        } else if (pts.size == 2) {
            val d = hypot((pts[1].x - pts[0].x).toDouble(), (pts[1].y - pts[0].y).toDouble())
            lines += "Length: ${d.toInt()} px"
        }
        info.text = lines.joinToString("\n")
    }

    override fun onDestroy() {
        try { wm.removeView(canvasView) } catch (_: Exception) {}
        try { wm.removeView(panel) } catch (_: Exception) {}
        try { wm.removeView(miniButton) } catch (_: Exception) {}
        try { unregisterReceiver(detectionReceiver) } catch (_: Exception) {}
        super.onDestroy()
    }

    inner class DrawView : View(this@DrawingOverlayService) {
        val points = mutableListOf<PointF>()
        var cornerMode = true
        var onPointsChanged: (() -> Unit)? = null
        private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.GREEN; strokeWidth = 5f; style = Paint.Style.STROKE
        }
        private val pointPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.YELLOW; style = Paint.Style.FILL
        }
        private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE; textSize = 28f; typeface = Typeface.DEFAULT_BOLD
            setShadowLayer(4f, 1f, 1f, Color.BLACK)
        }
        private val cyanPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.CYAN; strokeWidth = 5f; style = Paint.Style.STROKE
        }
        private var lineStart: PointF? = null
        private var lineEnd: PointF? = null

        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (!drawEnabled) return false
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    if (cornerMode) {
                        if (points.size == 4) points.clear()
                        points.add(PointF(event.x, event.y))
                        invalidate(); onPointsChanged?.invoke()
                    } else {
                        lineStart = PointF(event.x, event.y)
                        lineEnd = PointF(event.x, event.y)
                    }
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (!cornerMode && lineStart != null) {
                        lineEnd = PointF(event.x, event.y); invalidate()
                    }
                    return true
                }
                MotionEvent.ACTION_UP -> {
                    if (!cornerMode && lineStart != null && lineEnd != null) {
                        points.clear()
                        points.add(lineStart!!); points.add(lineEnd!!)
                        invalidate(); onPointsChanged?.invoke()
                    }
                    return true
                }
            }
            return true
        }

        fun undo() {
            if (points.isNotEmpty()) points.removeAt(points.lastIndex)
            invalidate(); onPointsChanged?.invoke()
        }
        fun clear() {
            points.clear(); lineStart = null; lineEnd = null
            invalidate(); onPointsChanged?.invoke()
        }

        override fun onDraw(c: Canvas) {
            super.onDraw(c)
            if (detectedScreenWidth > 0 && detectedScreenHeight > 0 && detectedX.isNotEmpty()) {
                val sx = width.toFloat() / detectedScreenWidth.toFloat()
                val sy = height.toFloat() / detectedScreenHeight.toFloat()
                val livePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.YELLOW; style = Paint.Style.STROKE; strokeWidth = 3f
                }
                val liveText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.WHITE; textSize = 22f; typeface = Typeface.DEFAULT_BOLD
                    setShadowLayer(4f, 1f, 1f, Color.BLACK)
                }
                val cueIndex = detectedLabels.indexOf("WHITE?")
                for (i in detectedX.indices) {
                    val x = detectedX[i] * sx
                    val y = detectedY[i] * sy
                    val r = (detectedR.getOrElse(i) { 12f } * (sx + sy) / 2f).coerceAtLeast(8f)
                    c.drawCircle(x, y, r + 3f, livePaint)
                    c.drawText(detectedLabels.getOrElse(i) { "?" }, x + r, y - r, liveText)
                }
                if (cueIndex >= 0) {
                    val cueX = detectedX[cueIndex] * sx
                    val cueY = detectedY[cueIndex] * sy
                    val guidePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        color = Color.CYAN; strokeWidth = 3f; style = Paint.Style.STROKE
                    }
                    val others = detectedX.indices.filter { it != cueIndex }
                        .sortedBy { i ->
                            val dx = detectedX[i] - detectedX[cueIndex]
                            val dy = detectedY[i] - detectedY[cueIndex]
                            dx * dx + dy * dy
                        }.take(6)
                    others.forEachIndexed { index, i ->
                        c.drawLine(cueX, cueY, detectedX[i] * sx, detectedY[i] * sy, guidePaint)
                        c.drawText("${index + 1}", detectedX[i] * sx, detectedY[i] * sy + 22f, liveText)
                    }
                }
            }
            if (cornerMode) {
                for (i in 0 until points.size - 1)
                    c.drawLine(points[i].x, points[i].y, points[i + 1].x, points[i + 1].y, linePaint)
                if (points.size == 4)
                    c.drawLine(points[3].x, points[3].y, points[0].x, points[0].y, linePaint)
                points.forEachIndexed { i, p ->
                    c.drawCircle(p.x, p.y, 10f, pointPaint)
                    c.drawText("P${i + 1}", p.x + 12f, p.y - 12f, textPaint)
                }
            } else {
                val a = lineStart; val b = lineEnd
                if (a != null && b != null) {
                    c.drawLine(a.x, a.y, b.x, b.y, cyanPaint)
                    val d = hypot((b.x - a.x).toDouble(), (b.y - a.y).toDouble()).toInt()
                    c.drawText("${d}px", b.x + 12f, b.y - 12f, textPaint)
                }
                if (points.size == 2)
                    c.drawLine(points[0].x, points[0].y, points[1].x, points[1].y, cyanPaint)
            }
        }
    }
}
