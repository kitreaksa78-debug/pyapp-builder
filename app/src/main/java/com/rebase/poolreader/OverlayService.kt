package com.rebase.poolreader

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.graphics.PixelFormat
import android.graphics.RectF
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.Gravity
import android.view.WindowManager

class OverlayService : Service() {

    companion object {
        val EXTRA_RECT = "table_rect"
        val EXTRA_DEBUG_MODE = "debug_mode"
        val EXTRA_FLIP_Y = "flip_y"
        private const val CHANNEL_ID = "pool_reader_overlay"
        private const val NOTIF_ID = 1001
        private const val FRAME_INTERVAL_MS = 16L
    }

    private lateinit var windowManager: WindowManager
    private lateinit var overlayView: TrajectoryOverlayView
    private val handler = Handler(Looper.getMainLooper())
    private var running = false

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

        val params = WindowManager.LayoutParams(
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

        windowManager.addView(overlayView, params)
        running = true
        handler.post(tickRunnable)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val rect = intent?.getFloatArrayExtra(EXTRA_RECT)
        if (rect != null && rect.size == 4) {
            overlayView.tableScreenRect = RectF(rect[0], rect[1], rect[2], rect[3])
        }
        if (intent != null) {
            overlayView.debugMode = intent.getBooleanExtra(EXTRA_DEBUG_MODE, true)
            overlayView.flipY = intent.getBooleanExtra(EXTRA_FLIP_Y, false)
        }
        return START_STICKY
    }

    override fun onDestroy() {
        running = false
        handler.removeCallbacks(tickRunnable)
        if (::windowManager.isInitialized && ::overlayView.isInitialized) {
            windowManager.removeView(overlayView)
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
            .setContentText("Reading game state & rendering trajectory")
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .build()
        startForeground(NOTIF_ID, notif)
    }
}
