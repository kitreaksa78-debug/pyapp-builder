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
import android.os.Looper
import android.os.IBinder
import android.util.Log
import android.view.Gravity
import android.view.WindowManager
import android.widget.Toast
import androidx.core.app.NotificationCompat

/**
 * Foreground service for screen capture and the floating aim-assist overlay.
 * The foreground notification is created before any overlay/capture work so startup
 * failures are visible rather than silently leaving the app apparently idle.
 */
class OverlayService : Service() {

    companion object {
        val EXTRA_RESULT_CODE = "extra_result_code"
        val EXTRA_RESULT_DATA = "extra_result_data"
        private const val CHANNEL_ID = "pool_aim_assist_channel"
        private const val NOTIFICATION_ID = 1
        private const val TAG = "PoolAimAssist"
    }

    private var mediaProjection: MediaProjection? = null
    private var captureEngine: CaptureEngine? = null
    private var overlayView: OverlayView? = null
    private var controlPanel: ControlPanelView? = null
    private var calibrationOverlay: CalibrationOverlay? = null
    private var windowManager: WindowManager? = null
    private val detector = BallDetector()
    private val tableDetector = TableDetector()
    private var calibrating = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        try {
            createNotificationChannel()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIFICATION_ID,
                    buildNotification("Starting screen capture…"),
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
                )
            } else {
                startForeground(NOTIFICATION_ID, buildNotification("Starting screen capture…"))
            }

            val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, -1) ?: -1
            val resultData: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent?.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent?.getParcelableExtra(EXTRA_RESULT_DATA)
            }

            if (resultCode != android.app.Activity.RESULT_OK || resultData == null) {
                showStartupError("Screen capture permission data is missing. Tap START again.")
                stopSelf(startId)
                return START_NOT_STICKY
            }

            val projectionManager =
                getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            mediaProjection = projectionManager.getMediaProjection(resultCode, resultData)
                ?: throw IllegalStateException("Android did not create a MediaProjection session")

            mediaProjection?.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() {
                    Log.w(TAG, "MediaProjection stopped by Android")
                    stopSelf()
                }
            }, Handler(Looper.getMainLooper()))

            if (!android.provider.Settings.canDrawOverlays(this)) {
                throw SecurityException("Display over other apps permission is not enabled")
            }

            addOverlayWindow()
            addControlPanel()

            val projection = mediaProjection
                ?: throw IllegalStateException("MediaProjection session is unavailable")
            captureEngine = CaptureEngine(this, projection) { bitmap -> processFrame(bitmap) }
            captureEngine?.start()

            val nm = getSystemService(NotificationManager::class.java)
            nm.notify(NOTIFICATION_ID, buildNotification("Running — open your pool game"))
            Toast.makeText(this, "Pool Aim Assist is running", Toast.LENGTH_SHORT).show()
            Log.i(TAG, "Service started successfully")
            return START_NOT_STICKY
        } catch (e: Exception) {
            Log.e(TAG, "Service startup failed", e)
            showStartupError("${e.javaClass.simpleName}: ${e.message ?: "unknown error"}")
            cleanup()
            stopSelf(startId)
            return START_NOT_STICKY
        }
    }

    private fun processFrame(bitmap: android.graphics.Bitmap) {
        try {
            if (calibrating) return
            val table = tableDetector.detect(bitmap)
            val tableBounds = table?.let { floatArrayOf(it.left, it.top, it.right, it.bottom) }
            // If the table boundary is not confidently found, do not scan the HUD or
            // side controls as if they were billiard balls.
            val balls = if (tableBounds != null) detector.detectBalls(bitmap, tableBounds) else emptyList()
            val cue = balls.firstOrNull { it.isCueBall }
            val objectBalls = balls.filterNot { it.isCueBall }
            // Do not reuse stale/manual coordinates when live detection fails: hide markers
            // until all six pocket openings have been visually verified in the current frame.
            val pockets = table?.pockets ?: emptyList()
            if (table != null && pockets.size == 6) CalibrationStore.savePockets(this, pockets)
            val guides = if (cue != null && pockets.size == 6) {
                TrajectoryCalculator.computeShotGuides(cue, objectBalls, pockets)
            } else emptyList()
            overlayView?.post {
                overlayView?.setTableBounds(table?.let {
                    floatArrayOf(it.left, it.top, it.right, it.bottom)
                })
                overlayView?.setPockets(pockets)
                overlayView?.update(cue, guides, balls)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Frame processing failed", e)
        } finally {
            if (!bitmap.isRecycled) bitmap.recycle()
        }
    }

    private fun addOverlayWindow() {
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val view = OverlayView(this)
        overlayView = view
        val overlayType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        else
            @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE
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
        val overlayType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        else
            @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE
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
            onStop = { stopSelf() },
            onSettingsChanged = { settings -> overlayView?.setFeatureSettings(settings) }
        )
        controlPanel = panel
        wm.addView(panel, params)
    }

    private fun startCalibration() {
        if (calibrating) return
        calibrating = true
        val wm = windowManager ?: throw IllegalStateException("Overlay window manager is unavailable")
        val overlayType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        else
            @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE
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
        calibrationOverlay?.let { runCatching { windowManager?.removeView(it) } }
        calibrationOverlay = null
        overlayView?.setPockets(CalibrationStore.loadPockets(this))
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID, "Pool Aim Assist", NotificationManager.IMPORTANCE_LOW
            ).apply { description = "Shows when Pool Aim Assist screen capture is active" }
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun buildNotification(message: String): Notification {
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Pool Aim Assist")
            .setContentText(message)
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
    }

    private fun showStartupError(message: String) {
        Log.e(TAG, message)
        runCatching {
            val nm = getSystemService(NotificationManager::class.java)
            nm.notify(NOTIFICATION_ID, buildNotification("Startup failed: $message"))
        }
        Handler(Looper.getMainLooper()).post {
            Toast.makeText(this, "Aim Assist error: $message", Toast.LENGTH_LONG).show()
        }
    }

    private fun cleanup() {
        runCatching { captureEngine?.stop() }
        captureEngine = null
        runCatching { detector.close() }
        overlayView?.let { runCatching { windowManager?.removeView(it) } }
        overlayView = null
        controlPanel?.let { runCatching { windowManager?.removeView(it) } }
        controlPanel = null
        calibrationOverlay?.let { runCatching { windowManager?.removeView(it) } }
        calibrationOverlay = null
        runCatching { mediaProjection?.stop() }
        mediaProjection = null
    }

    override fun onDestroy() {
        cleanup()
        super.onDestroy()
    }
}
