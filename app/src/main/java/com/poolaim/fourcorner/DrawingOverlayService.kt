package com.poolaim.fourcorner

import android.app.Service
import android.content.BroadcastReceiver
import android.content.Intent
import android.content.IntentFilter
import android.graphics.*
import android.graphics.PixelFormat
import android.os.IBinder
import android.view.*
import android.widget.*

/** Simple visual overlay menu. Manual screen measuring/drawing controls are intentionally removed. */
class DrawingOverlayService : Service() {
    private lateinit var wm: WindowManager
    private lateinit var canvasView: DrawView
    private lateinit var panel: LinearLayout
    private lateinit var info: TextView
    private lateinit var miniButton: TextView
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
        canvasView = DrawView()
        val canvasLp = WindowManager.LayoutParams(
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
            setPadding(dp(8), dp(8), dp(8), dp(8))
            setBackgroundColor(Color.argb(230, 22, 28, 39))
        }
        info = TextView(this).apply {
            textSize = 12f
            maxLines = 3
            setTextColor(Color.WHITE)
            setPadding(dp(6), dp(6), dp(6), dp(6))
        }
        panel.addView(info, LinearLayout.LayoutParams(dp(160), LinearLayout.LayoutParams.WRAP_CONTENT))
        addButton("MINIMIZE") { collapseMenu() }
        addButton("CLOSE") { stopSelf() }

        panelLp = WindowManager.LayoutParams(
            dp(176), WindowManager.LayoutParams.WRAP_CONTENT, type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.RIGHT or Gravity.TOP
            x = dp(5)
            y = dp(8)
        }
        wm.addView(panel, panelLp)

        miniButton = TextView(this).apply {
            text = "☰"
            textSize = 24f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.argb(235, 25, 90, 160))
            setPadding(dp(10), dp(4), dp(10), dp(4))
            visibility = View.GONE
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
        miniButton.setOnClickListener { expandMenu() }
        updateInfo()
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density + 0.5f).toInt()

    private fun addButton(label: String, action: () -> Unit) {
        val b = Button(this).apply {
            text = label
            textSize = 11f
            isAllCaps = false
            minHeight = 0
            setPadding(dp(4), 0, dp(4), 0)
            setOnClickListener { action() }
        }
        panel.addView(b, LinearLayout.LayoutParams(dp(160), dp(38)).apply {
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
                    startX = lp.x; startY = lp.y
                    touchX = event.rawX; touchY = event.rawY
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

    private fun updateInfo() {
        if (!::info.isInitialized) return
        info.text = "LIVE BALLS: ${detectedX.size}\nVisual analysis overlay"
    }

    override fun onDestroy() {
        try { wm.removeView(canvasView) } catch (_: Exception) {}
        try { wm.removeView(panel) } catch (_: Exception) {}
        try { wm.removeView(miniButton) } catch (_: Exception) {}
        try { unregisterReceiver(detectionReceiver) } catch (_: Exception) {}
        super.onDestroy()
    }

    inner class DrawView : View(this@DrawingOverlayService) {
        private val ballPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.YELLOW
            style = Paint.Style.STROKE
            strokeWidth = 3f
        }
        private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 22f
            typeface = Typeface.DEFAULT_BOLD
            setShadowLayer(4f, 1f, 1f, Color.BLACK)
        }
        private val guidePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.CYAN
            strokeWidth = 3f
            style = Paint.Style.STROKE
        }

        override fun onDraw(c: Canvas) {
            super.onDraw(c)
            if (detectedScreenWidth <= 0 || detectedScreenHeight <= 0 || detectedX.isEmpty()) return
            val sx = width.toFloat() / detectedScreenWidth.toFloat()
            val sy = height.toFloat() / detectedScreenHeight.toFloat()
            val cueIndex = detectedLabels.indexOf("WHITE?")
            for (i in detectedX.indices) {
                val x = detectedX[i] * sx
                val y = detectedY[i] * sy
                val r = (detectedR.getOrElse(i) { 12f } * (sx + sy) / 2f).coerceAtLeast(8f)
                c.drawCircle(x, y, r + 3f, ballPaint)
                c.drawText(detectedLabels.getOrElse(i) { "?" }, x + r, y - r, labelPaint)
            }
            if (cueIndex >= 0) {
                val cueX = detectedX[cueIndex] * sx
                val cueY = detectedY[cueIndex] * sy
                val others = detectedX.indices.filter { it != cueIndex }
                    .sortedBy { i ->
                        val dx = detectedX[i] - detectedX[cueIndex]
                        val dy = detectedY[i] - detectedY[cueIndex]
                        dx * dx + dy * dy
                    }.take(6)
                others.forEachIndexed { index, i ->
                    c.drawLine(cueX, cueY, detectedX[i] * sx, detectedY[i] * sy, guidePaint)
                    c.drawText("${index + 1}", detectedX[i] * sx, detectedY[i] * sy + 22f, labelPaint)
                }
            }
        }
    }
}
