package com.rebase.poolreader

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

class OverlayService : Service() {

    companion object {
        val EXTRA_RECT = "table_rect"
        val EXTRA_DEBUG_MODE = "debug_mode"
        val EXTRA_FLIP_Y = "flip_y"
        val EXTRA_VERIFY_SIM = "verify_sim"
        val EXTRA_PROJ_CODE = "proj_code"
        val EXTRA_PROJ_DATA = "proj_data"
        private const val CHANNEL_ID = "pool_reader_overlay"
        private const val NOTIF_ID = 1001
        private const val FRAME_INTERVAL_MS = 16L
    }

    private lateinit var windowManager: WindowManager
    private lateinit var overlayView: TrajectoryOverlayView
    private lateinit var menuContainer: LinearLayout
    private lateinit var menuParams: WindowManager.LayoutParams

    private val handler = Handler(Looper.getMainLooper())
    private var running = false
    private var verifySimEnabled = false
    private var projResultCode: Int = Activity.RESULT_CANCELED
    private var projDataIntent: Intent? = null

    private lateinit var menuPanel: LinearLayout
    private lateinit var btnTogglePill: TextView
    private lateinit var btnLines: Button
    private lateinit var btnDebug: Button
    private lateinit var btnSim: Button
    private lateinit var btnFlipY: Button

    private val tickRunnable = object : Runnable {
        override fun run() {
            if (!running) return
            val data = NativeBridge.nativeStepAndSolve()
            val status = NativeBridge.nativeGetStatusText()
            overlayView.updateFrame(data, status)
            handler.postDelayed(this, FRAME_INTERVAL_MS)
        }
    }

    override fun onCreate() {
        super.onCreate()
        startForegroundNotification()

        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        overlayView = TrajectoryOverlayView(this)

        val overlayParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
        }

        windowManager.addView(overlayView, overlayParams)
        createFloatingMiniMenu()
        running = true
        handler.post(tickRunnable)
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun createFloatingMiniMenu() {
        menuContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val bg = GradientDrawable().apply {
                setColor(Color.argb(215, 18, 24, 38))
                cornerRadius = 22f
                setStroke(2, Color.argb(180, 56, 189, 248))
            }
            background = bg
            setPadding(12, 10, 12, 10)
        }

        btnTogglePill = TextView(this).apply {
            text = "PR ▾"
            setTextColor(Color.WHITE)
            textSize = 14f
            setPadding(16, 8, 16, 8)
        }

        menuPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(0, 8, 0, 0)
        }

        fun makeToggleBtn(label: String, onClick: () -> Unit): Button {
            return Button(this).apply {
                text = label
                textSize = 11f
                setTextColor(Color.WHITE)
                setBackgroundColor(Color.argb(180, 30, 41, 59))
                val lp = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, 4, 0, 4) }
                layoutParams = lp
                setOnClickListener { onClick() }
            }
        }

        btnLines = makeToggleBtn("Lines: ON") {
            overlayView.showLines = !overlayView.showLines
            btnLines.text = if (overlayView.showLines) "Lines: ON" else "Lines: OFF"
        }

        btnDebug = makeToggleBtn("Debug: ON") {
            overlayView.debugMode = !overlayView.debugMode
            btnDebug.text = if (overlayView.debugMode) "Debug: ON" else "Debug: OFF"
        }

        btnSim = makeToggleBtn("Verify Sim: OFF") {
            verifySimEnabled = !verifySimEnabled
            NativeBridge.nativeSetVerifySimMode(verifySimEnabled, 6.0f, 0.75f, 0.0f, 0.2f)
            btnSim.text = if (verifySimEnabled) "Verify Sim: ON" else "Verify Sim: OFF"
        }

        btnFlipY = makeToggleBtn("Flip Y: OFF") {
            overlayView.flipY = !overlayView.flipY
            btnFlipY.text = if (overlayView.flipY) "Flip Y: ON" else "Flip Y: OFF"
        }

        val btnAutoTable = makeToggleBtn("Auto-Align Table") {
            val data = projDataIntent
            if (projResultCode != Activity.RESULT_OK || data == null) {
                overlayView.updateFrame(null, "Grant Screen Detect in app first")
                return@makeToggleBtn
            }
            val dm = DisplayMetrics()
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay.getRealMetrics(dm)
            ScreenTableDetector.detectOnce(
                this,
                projResultCode,
                data,
                dm.widthPixels,
                dm.heightPixels,
                dm.densityDpi
            ) { rect, msg ->
                if (rect != null) {
                    overlayView.tableScreenRect = rect
                }
                overlayView.updateFrame(null, msg)
            }
        }

        val btnClose = makeToggleBtn("Close") {
            stopSelf()
        }

        menuPanel.addView(btnLines)
        menuPanel.addView(btnDebug)
        menuPanel.addView(btnSim)
        menuPanel.addView(btnFlipY)
        menuPanel.addView(btnAutoTable)
        menuPanel.addView(btnClose)

        menuContainer.addView(btnTogglePill)
        menuContainer.addView(menuPanel)

        menuParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 24
            y = 120
        }

        var startX = 0
        var startY = 0
        var touchX = 0f
        var touchY = 0f
        var moved = false

        btnTogglePill.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    startX = menuParams.x
                    startY = menuParams.y
                    touchX = event.rawX
                    touchY = event.rawY
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - touchX).toInt()
                    val dy = (event.rawY - touchY).toInt()
                    if (kotlin.math.abs(dx) > 8 || kotlin.math.abs(dy) > 8) moved = true
                    menuParams.x = startX + dx
                    menuParams.y = startY + dy
                    windowManager.updateViewLayout(menuContainer, menuParams)
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) {
                        val expanded = menuPanel.visibility == View.VISIBLE
                        menuPanel.visibility = if (expanded) View.GONE else View.VISIBLE
                        btnTogglePill.text = if (expanded) "PR ▾" else "PR ▴"
                    }
                    true
                }
                else -> false
            }
        }

        windowManager.addView(menuContainer, menuParams)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val rect = intent?.getFloatArrayExtra(EXTRA_RECT)
        if (rect != null && rect.size == 4) {
            overlayView.tableScreenRect = RectF(rect[0], rect[1], rect[2], rect[3])
        }
        if (intent != null) {
            overlayView.debugMode = intent.getBooleanExtra(EXTRA_DEBUG_MODE, true)
            overlayView.flipY = intent.getBooleanExtra(EXTRA_FLIP_Y, false)
            verifySimEnabled = intent.getBooleanExtra(EXTRA_VERIFY_SIM, false)
            btnDebug.text = if (overlayView.debugMode) "Debug: ON" else "Debug: OFF"
            btnFlipY.text = if (overlayView.flipY) "Flip Y: ON" else "Flip Y: OFF"
            btnSim.text = if (verifySimEnabled) "Verify Sim: ON" else "Verify Sim: OFF"

            val pCode = intent.getIntExtra(EXTRA_PROJ_CODE, Activity.RESULT_CANCELED)
            @Suppress("DEPRECATION")
            val pData: Intent? = intent.getParcelableExtra(EXTRA_PROJ_DATA)
            if (pCode == Activity.RESULT_OK && pData != null) {
                projResultCode = pCode
                projDataIntent = pData
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        running = false
        handler.removeCallbacks(tickRunnable)
        if (::windowManager.isInitialized) {
            if (::overlayView.isInitialized) windowManager.removeView(overlayView)
            if (::menuContainer.isInitialized) windowManager.removeView(menuContainer)
        }
        NativeBridge.nativeShutdown()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun startForegroundNotification() {
        val mgr = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(
                CHANNEL_ID,
                "PoolReader Overlay",
                NotificationManager.IMPORTANCE_LOW
            )
            mgr.createNotificationChannel(ch)
        }
        val notif = Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("PoolReader Active")
            .setContentText("Floating mini-menu & trajectory overlay active")
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .build()
        startForeground(NOTIF_ID, notif)
    }
}
