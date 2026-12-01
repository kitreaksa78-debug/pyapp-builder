package com.example.poolaimassist

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.Gravity
import android.view.WindowManager
import androidx.core.app.NotificationCompat

/**
 * Foreground service that owns the MediaProjection session, runs the capture ->
 * detect table/balls/aim-line -> compute-guides -> draw loop, and hosts the overlay window.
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
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIFICATION_ID,
                    buildNotification("Starting screen capture…"),
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
                )
            } else {
                startForeground(NOTIFICATION_ID, buildNotification("Starting screen capture…"))
            }

            lastDetectedTable = CalibrationStore.loadTableBounds(this)

            val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, -1) ?: -1
            val resultData: Intent? = getResultData(intent)
            if (resultCode != android.app.Activity.RESULT_OK || resultData == null) {
                updateCaptureStatus("ERROR: screen-capture permission data missing — reopen app and tap Start")
                return START_NOT_STICKY
            }

            val projectionManager =
                getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            mediaProjection = projectionManager.getMediaProjection(resultCode, resultData)
                ?: throw IllegalStateException("MediaProjection was not created")

            mediaProjection?.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() {
                    updateCaptureStatus("CAPTURE STOPPED by Android")
                    stopSelf()
                }
            }, Handler(Looper.getMainLooper()))

            if (!android.provider.Settings.canDrawOverlays(this)) {
                throw SecurityException("Draw over other apps permission is not enabled")
            }

            addOverlayWindow()
            addControlPanel()
            updateCaptureStatus("SERVICE OK — waiting for screen frames")

            captureEngine = CaptureEngine(
                this,
                mediaProjection!!,
                onFrame = { bitmap ->
                    try {
                        processFrame(bitmap)
                    } catch (e: Exception) {
                        if (!bitmap.isRecycled) bitmap.recycle()
                        updateCaptureStatus("ANALYSIS ERROR: ${e.javaClass.simpleName}")
                    }
                },
                onStatus = { status -> updateCaptureStatus(status) }
            )
            captureEngine?.start()
        } catch (e: Exception) {
            updateCaptureStatus("START ERROR: ${e.javaClass.simpleName}: ${e.message ?: "unknown"}")
            captureEngine?.stop()
            captureEngine = null
            mediaProjection?.stop()
            mediaProjection = null
        }
        return START_NOT_STICKY
    }

    private fun updateCaptureStatus(message: String) {
        Handler(Looper.getMainLooper()).post {
            overlayView?.setCaptureStatus(message.take(90))
            runCatching {
                val nm = getSystemService(NotificationManager::class.java)
                nm.notify(NOTIFICATION_ID, buildNotification(message))
            }
        }
    }

    private fun processFrame(bitmap: android.graphics.Bitmap) {
        if (calibrating) {
            if (!bitmap.isRecycled) bitmap.recycle()
            return
        }
        val savedPockets = CalibrationStore.loadPockets(this)
        val table = tableDetector.detect(bitmap, savedPockets)
            ?: CalibrationStore.loadTableBounds(this)
            ?: lastDetectedTable
        if (table != null) lastDetectedTable = table

        val balls = detector.detectBalls(bitmap, table)
        val cue = balls.firstOrNull { it.isCueBall }
        val objectBalls = balls.filterNot { it.isCueBall }
        val pockets = if (savedPockets.size == 6) savedPockets else table?.estimatePockets().orEmpty()

        val aimLine = if (cue != null) {
            detector.detectWhiteAimLine(bitmap, cue, table)
        } else null

        val rawGuides = if (cue != null && pockets.isNotEmpty()) {
            TrajectoryCalculator.computeShotGuides(cue, objectBalls, pockets)
        } else emptyList()

        val guides = if (cue != null) {
            TrajectoryCalculator.prioritizeWithAimLine(rawGuides, cue, aimLine)
        } else rawGuides

        overlayView?.updateTableBounds(table)
        overlayView?.setPockets(pockets)
        overlayView?.update(cue, guides, balls, aimLine)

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
            val derivedBounds = tableDetector.boundsFromPockets(pockets)
            if (derivedBounds != null) {
                CalibrationStore.saveTableBounds(this, derivedBounds)
                lastDetectedTable = derivedBounds
            }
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
        overlayView?.updateTableBounds(lastDetectedTable)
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

    private fun buildNotification(status: String = "Screen capture active"): Notification {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID, "Pool Aim Assist", NotificationManager.IMPORTANCE_LOW
            )
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(channel)
        }
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Pool Aim Assist is running")
            .setContentText(status.take(120))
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
