package com.example.poolaimassist

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.pm.ServiceInfo
import android.content.Intent
import android.graphics.PixelFormat
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.IBinder
import android.view.Gravity
import android.view.WindowManager
import androidx.core.app.NotificationCompat

/**
 * Foreground service that owns the MediaProjection session, runs the capture ->
 * detect -> compute-guides -> draw loop, and hosts the overlay window.
 *
 * Started with the MediaProjection permission result Intent + resultCode from MainActivity.
 */
class OverlayService : Service() {

    companion object {
        val EXTRA_RESULT_CODE = "extra_result_code"
        val EXTRA_RESULT_DATA = "extra_result_data"
        private const val CHANNEL_ID = "pool_aim_assist_channel"
        private const val NOTIFICATION_ID = 1
    }

    private var mediaProjection: MediaProjection? = null
    private var captureEngine: CaptureEngine? = null
    private var overlayView: OverlayView? = null
    private var controlPanel: ControlPanelView? = null
    private var calibrationOverlay: CalibrationOverlay? = null
    private var windowManager: WindowManager? = null
    private val detector = BallDetector()
    private val tableDetector = TableDetector()
    @Volatile private var lastDetectedTable: TableBounds? = null
    private var calibrating = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Android 10+ requires the foreground-service type to be declared at runtime.
        // This service is started only after the user accepts the MediaProjection prompt.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                buildNotification(),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            )
        } else {
            startForeground(NOTIFICATION_ID, buildNotification())
        }

        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, -1) ?: -1
        val resultData: Intent? = getResultData(intent)

        if (resultCode == -1 || resultData == null) {
            stopSelf()
            return START_NOT_STICKY
        }

        val projectionManager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        mediaProjection = projectionManager.getMediaProjection(resultCode, resultData)

        // Required since Android 14: a callback must be registered before createVirtualDisplay()
        // is called, or the system throws a SecurityException.
        mediaProjection?.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                stopSelf()
            }
        }, Handler(Looper.getMainLooper()))

        addOverlayWindow()
        addControlPanel()

        mediaProjection?.let { projection ->
            captureEngine = CaptureEngine(this, projection) { bitmap ->
                processFrame(bitmap)
            }
            captureEngine?.start()
        }

        return START_STICKY
    }

    private fun processFrame(bitmap: android.graphics.Bitmap) {
        if (calibrating) {
            if (!bitmap.isRecycled) bitmap.recycle()
            return
        }
        val table = tableDetector.detect(bitmap) ?: lastDetectedTable
        if (table != null) lastDetectedTable = table
        val balls = detector.detectBalls(bitmap, table)
        val cue = balls.firstOrNull { it.isCueBall }
        val objectBalls = balls.filterNot { it.isCueBall }
        // User calibration takes precedence; otherwise estimate the six pockets from the table edges.
        val savedPockets = CalibrationStore.loadPockets(this)
        val pockets = if (savedPockets.size == 6) savedPockets else table?.estimatePockets().orEmpty()

        val guides = if (cue != null && pockets.isNotEmpty()) {
            TrajectoryCalculator.computeShotGuides(cue, objectBalls, pockets)
        } else emptyList()

        overlayView?.updateTableBounds(table)
        overlayView?.setPockets(pockets)
        overlayView?.update(cue, guides, balls)

        if (!bitmap.isRecycled) bitmap.recycle()
    }

    private fun addOverlayWindow() {
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val view = OverlayView(this)
        overlayView = view

        val overlayType = getOverlayWindowType()

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            overlayType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        )
        params.gravity = Gravity.TOP or Gravity.START

        windowManager?.addView(view, params)
    }

    private fun addControlPanel() {
        val wm = windowManager ?: return
        val overlayType = getOverlayWindowType()

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        )
        params.gravity = Gravity.TOP or Gravity.START
        params.x = 24
        params.y = 120

        val panel = ControlPanelView(
            this, wm, params,
            onCalibrate = { startCalibration() },
            onToggleAssist = { enabled -> overlayView?.setGuidesEnabled(enabled) },
            onStop = { stopSelf() }
        )
        controlPanel = panel
        wm.addView(panel, params)
    }

    private fun startCalibration() {
        if (calibrating) return
        calibrating = true
        val wm = windowManager ?: return

        val overlayType = getOverlayWindowType()

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            overlayType,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        )
        params.gravity = Gravity.TOP or Gravity.START

        val calib = CalibrationOverlay(this) { pockets ->
            CalibrationStore.savePockets(this, pockets)
            stopCalibration()
        }
        calibrationOverlay = calib
        wm.addView(calib, params)
    }

    private fun stopCalibration() {
        calibrating = false
        calibrationOverlay?.let { windowManager?.removeView(it) }
        calibrationOverlay = null
        overlayView?.setPockets(CalibrationStore.loadPockets(this))
    }

    private fun getResultData(source: Intent?): Intent? {
        if (source == null) return null
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            source.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            source.getParcelableExtra(EXTRA_RESULT_DATA) as? Intent
        }
    }

    @Suppress("DEPRECATION")
    private fun getOverlayWindowType(): Int {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            WindowManager.LayoutParams.TYPE_PHONE
        }
    }

    private fun buildNotification(): Notification {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID, "Pool Aim Assist", NotificationManager.IMPORTANCE_LOW
            )
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(channel)
        }
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Pool Aim Assist is running")
            .setContentText("Screen capture active — analyzing the pool table")
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setOngoing(true)
            .build()
    }

    override fun onDestroy() {
        super.onDestroy()
        captureEngine?.stop()
        overlayView?.let { runCatching { windowManager?.removeView(it) } }
        controlPanel?.let { runCatching { windowManager?.removeView(it) } }
        calibrationOverlay?.let { runCatching { windowManager?.removeView(it) } }
        mediaProjection?.stop()
    }
}
