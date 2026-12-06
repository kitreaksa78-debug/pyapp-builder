package com.rebase.poollive

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.graphics.PixelFormat
import android.os.Build
import android.os.IBinder
import android.view.Gravity
import android.view.WindowManager

class OverlayService : Service() {
    private lateinit var windowManager: WindowManager
    private lateinit var calibration: Calibration
    private var view: TrajectoryView? = null
    private var params: WindowManager.LayoutParams? = null
    private var runner: RootRunner? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        running = true
        startInForeground()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        calibration = Calibration(this)

        val loaded = LiveConfigLoader.load(this)
        val v = TrajectoryView(this, calibration)
        v.table = loaded.table
        v.onCalibrationDone = { setTouchable(false); setStatus("calibration saved") }
        view = v
        addOverlay(v)

        when {
            loaded.error != null -> setStatus(loaded.error)
            loaded.missing.isNotEmpty() ->
                setStatus("blocked, ${loaded.missing.size} config fields UNSET: ${loaded.missing.take(4).joinToString()}...")
            else -> {
                val r = RootRunner(this, { f -> v.newFrame(f); setStatus("frame ${f.seq}") }, { s -> setStatus(s) })
                runner = r
                r.start(loaded.flat)
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_CALIBRATE -> {
                view?.calibrating = true
                setTouchable(true)
                view?.postInvalidate()
            }
            ACTION_RELOAD_CALIBRATION -> {
                calibration.reload()
                view?.postInvalidate()
            }
            ACTION_STOP -> stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        runner?.stop()
        view?.let { runCatching { windowManager.removeView(it) } }
        view = null
        running = false
        statusLine = "stopped"
        super.onDestroy()
    }

    private fun setStatus(s: String) {
        statusLine = s
        view?.newStatus(s)
    }

    private fun overlayFlags(touchable: Boolean): Int {
        var flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
        if (!touchable) flags = flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        return flags
    }

    private fun addOverlay(v: TrajectoryView) {
        val p = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            overlayFlags(false),
            PixelFormat.TRANSLUCENT,
        )
        p.gravity = Gravity.TOP or Gravity.START
        if (Build.VERSION.SDK_INT >= 28) {
            p.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        params = p
        windowManager.addView(v, p)
    }

    private fun setTouchable(touchable: Boolean) {
        val v = view ?: return
        val p = params ?: return
        p.flags = overlayFlags(touchable)
        windowManager.updateViewLayout(v, p)
    }

    private fun startInForeground() {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Overlay", NotificationManager.IMPORTANCE_LOW),
        )
        val notification: Notification = Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("Pool Live Guideline")
            .setContentText("Overlay is running")
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .build()
        startForeground(NOTIFICATION_ID, notification)
    }

    companion object {
        val ACTION_CALIBRATE = "com.rebase.poollive.CALIBRATE"
        val ACTION_RELOAD_CALIBRATION = "com.rebase.poollive.RELOAD_CALIBRATION"
        val ACTION_STOP = "com.rebase.poollive.STOP"
        private const val CHANNEL_ID = "overlay"
        private const val NOTIFICATION_ID = 1

        @Volatile var running = false
        @Volatile var statusLine = "not running"
    }
}
