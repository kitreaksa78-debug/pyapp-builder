package com.example.poolaimassist

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.view.Gravity
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import com.example.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

object OverlayServiceStateHolder {
    private val _telemetry = MutableStateFlow(ServiceTelemetry())
    val telemetry: StateFlow<ServiceTelemetry> = _telemetry.asStateFlow()

    private val _isRunning = MutableStateFlow(false)
    val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

    private val _latestFrameResult = MutableStateFlow<FrameAnalysisResult?>(null)
    val latestFrameResult: StateFlow<FrameAnalysisResult?> = _latestFrameResult.asStateFlow()

    fun updateRunning(running: Boolean) {
        _isRunning.value = running
    }

    fun updateTelemetry(telemetry: ServiceTelemetry) {
        _telemetry.value = telemetry
    }

    fun updateAnalysis(result: FrameAnalysisResult) {
        _latestFrameResult.value = result
    }
}

class OverlayService : Service() {

    private lateinit var windowManager: WindowManager
    private lateinit var calibrationStore: CalibrationStore

    private val tableDetector = TableDetector()
    private val sixPocketDetector = SixPocketDetector()
    private val ballDetector = BallDetector()
    private val ballOcrRecognizer = BallOcrRecognizer()
    private val trajectoryCalculator = TrajectoryCalculator()

    private var captureEngine: CaptureEngine? = null
    private var overlayView: OverlayView? = null
    private var controlPanelView: ControlPanelView? = null
    private var controlPanelParams: WindowManager.LayoutParams? = null
    private var calibrationOverlay: CalibrationOverlay? = null

    private var currentSettings = AimAssistSettings()
    private var lastDetectedTable: DetectedTable? = null
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private var framesCount = 0
    private var fpsWindowStart = System.currentTimeMillis()
    private var currentFps = 0f

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        calibrationStore = CalibrationStore(this)
        currentSettings = calibrationStore.loadSettings()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelfCleanly()
            return START_NOT_STICKY
        }

        if (!Settings.canDrawOverlays(this)) {
            OverlayServiceStateHolder.updateTelemetry(
                ServiceTelemetry(
                    state = ServiceState.ERROR,
                    statusTitle = "Overlay Permission Missing",
                    statusDetail = "Grant Display over other apps first.",
                    errorMessage = getString(R.string.error_overlay_required)
                )
            )
            stopSelfCleanly()
            return START_NOT_STICKY
        }

        // Start foreground service FIRST (mandatory on Android 14+ before getMediaProjection)
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }

        // Guard against duplicate service starts / duplicate overlay windows
        if (OverlayServiceStateHolder.isRunning.value && captureEngine != null) {
            return START_STICKY
        }

        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
            ?: Activity.RESULT_CANCELED
        val resultData: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent?.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent?.getParcelableExtra(EXTRA_RESULT_DATA)
        }

        if (resultCode != Activity.RESULT_OK || resultData == null) {
            OverlayServiceStateHolder.updateTelemetry(
                ServiceTelemetry(
                    state = ServiceState.ERROR,
                    statusTitle = "Capture Failed",
                    statusDetail = "Screen capture permission token missing.",
                    errorMessage = getString(R.string.error_capture_denied)
                )
            )
            stopSelfCleanly()
            return START_NOT_STICKY
        }

        attachOverlaysIfNeeded()

        val projectionManager =
            getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val projection = try {
            projectionManager.getMediaProjection(resultCode, resultData)
        } catch (e: Exception) {
            null
        }

        if (projection == null) {
            OverlayServiceStateHolder.updateTelemetry(
                ServiceTelemetry(
                    state = ServiceState.ERROR,
                    statusTitle = "Projection Error",
                    statusDetail = "Failed to initialize MediaProjection.",
                    errorMessage = getString(R.string.error_service_start_failed)
                )
            )
            stopSelfCleanly()
            return START_NOT_STICKY
        }

        val metrics = resources.displayMetrics
        captureEngine = CaptureEngine(
            mediaProjection = projection,
            initialWidth = metrics.widthPixels,
            initialHeight = metrics.heightPixels,
            initialDensityDpi = metrics.densityDpi,
            captureIntervalMs = currentSettings.captureIntervalMs,
            onFrameCaptured = { bitmap -> processCapturedFrame(bitmap) },
            onProjectionStopped = { stopSelfCleanly() },
            onError = { msg ->
                OverlayServiceStateHolder.updateTelemetry(
                    OverlayServiceStateHolder.telemetry.value.copy(
                        state = ServiceState.ERROR,
                        errorMessage = msg
                    )
                )
            }
        ).also { it.start() }

        OverlayServiceStateHolder.updateRunning(true)
        OverlayServiceStateHolder.updateTelemetry(
            ServiceTelemetry(
                state = ServiceState.CAPTURING,
                statusTitle = "Aim Assist Running",
                statusDetail = "SCANNING SIX POCKETS... Capturing at ~5 FPS",
                pocketStatusText = "SCANNING SIX POCKETS..."
            )
        )

        return START_STICKY
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val metrics = resources.displayMetrics
        captureEngine?.updateResolution(metrics.widthPixels, metrics.heightPixels, metrics.densityDpi)
        tableDetector.reset()
        sixPocketDetector.reset()
        ballOcrRecognizer.reset()
        clampControlPanelToScreen()
    }

    private fun processCapturedFrame(bitmap: Bitmap) {
        serviceScope.launch {
            val startMs = System.currentTimeMillis()
            try {
                val frameW = bitmap.width
                val frameH = bitmap.height
                val buffer = BitmapPixelBuffer(bitmap)

                val table = tableDetector.detect(buffer, smooth = true)
                lastDetectedTable = if (table.isValid) table else null

                val manualCal = calibrationStore.loadValidCalibration(
                    screenWidth = frameW,
                    screenHeight = frameH,
                    detectedTable = if (table.isValid) table else null
                )

                val pocketsResult = sixPocketDetector.detect(
                    buffer = buffer,
                    table = table,
                    manualCalibration = manualCal,
                    singleFrameMode = false
                )

                val rawBalls = if (currentSettings.ballDetection && table.isValid) {
                    ballDetector.detect(buffer, table)
                } else {
                    emptyList()
                }

                // Run ML Kit OCR only on detected object ball candidates
                val labeledBalls = rawBalls.map { ball ->
                    if (ball.type == BallType.CUE) ball else ballOcrRecognizer.recognizeBall(bitmap, ball)
                }

                val trajectory = trajectoryCalculator.calculate(table, pocketsResult, labeledBalls)

                val elapsed = System.currentTimeMillis() - startMs
                framesCount++
                val now = System.currentTimeMillis()
                if (now - fpsWindowStart >= 1000L) {
                    currentFps = framesCount * 1000f / maxOf(1L, now - fpsWindowStart)
                    framesCount = 0
                    fpsWindowStart = now
                }

                val analysis = FrameAnalysisResult(
                    timestampMs = now,
                    frameWidth = frameW,
                    frameHeight = frameH,
                    table = table,
                    pockets = pocketsResult,
                    balls = labeledBalls,
                    shotGuides = trajectory.shotGuides,
                    cueAimLine = trajectory.cueAimLine,
                    processingTimeMs = elapsed
                )

                overlayView?.updateFrame(analysis, currentSettings)
                OverlayServiceStateHolder.updateAnalysis(analysis)
                OverlayServiceStateHolder.updateTelemetry(
                    ServiceTelemetry(
                        state = ServiceState.CAPTURING,
                        statusTitle = if (pocketsResult.allVerified) "Six Pockets Verified" else "Aim Assist Active",
                        statusDetail = pocketsResult.statusMessage,
                        errorMessage = null,
                        fps = currentFps,
                        pocketStatusText = pocketsResult.statusMessage,
                        detectedBallCount = labeledBalls.size,
                        tableDetected = table.isValid,
                        usingManualCalibration = pocketsResult.isManualCalibration
                    )
                )
            } finally {
                if (!bitmap.isRecycled) {
                    bitmap.recycle()
                }
            }
        }
    }

    private fun attachOverlaysIfNeeded() {
        val overlayType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        if (overlayView == null) {
            val view = OverlayView(this)
            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                overlayType,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
            }
            windowManager.addView(view, params)
            overlayView = view
        }

        if (controlPanelView == null) {
            val panel = ControlPanelView(
                context = this,
                initialSettings = currentSettings,
                initialCollapsed = calibrationStore.isMenuCollapsed(),
                onSettingsChanged = { updated ->
                    currentSettings = updated
                    captureEngine?.intervalMs = updated.captureIntervalMs
                },
                onSaveClicked = { toSave ->
                    currentSettings = toSave
                    calibrationStore.saveSettings(toSave)
                },
                onCalibrateClicked = {
                    showCalibrationOverlay()
                },
                onStopClicked = {
                    stopSelfCleanly()
                },
                onDragMoved = { dx, dy ->
                    moveControlPanel(dx, dy)
                },
                onCollapseChanged = { collapsed ->
                    val lp = controlPanelParams
                    if (lp != null) {
                        calibrationStore.saveMenuPosition(lp.x, lp.y, collapsed)
                    }
                    clampControlPanelToScreen()
                }
            )

            val lp = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                overlayType,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                x = calibrationStore.loadMenuX()
                y = calibrationStore.loadMenuY()
            }
            windowManager.addView(panel, lp)
            controlPanelView = panel
            controlPanelParams = lp
        }
    }

    private fun moveControlPanel(dx: Int, dy: Int) {
        val panel = controlPanelView ?: return
        val lp = controlPanelParams ?: return
        val metrics = resources.displayMetrics
        val (nx, ny) = ControlPanelView.clampPosition(
            x = lp.x + dx,
            y = lp.y + dy,
            viewWidth = panel.width.coerceAtLeast(140),
            viewHeight = panel.height.coerceAtLeast(140),
            screenWidth = metrics.widthPixels,
            screenHeight = metrics.heightPixels
        )
        lp.x = nx
        lp.y = ny
        try {
            windowManager.updateViewLayout(panel, lp)
            calibrationStore.saveMenuPosition(nx, ny, panel.isCollapsed)
        } catch (_: Exception) {
        }
    }

    private fun clampControlPanelToScreen() {
        val panel = controlPanelView ?: return
        val lp = controlPanelParams ?: return
        panel.post {
            val metrics = resources.displayMetrics
            val (nx, ny) = ControlPanelView.clampPosition(
                x = lp.x,
                y = lp.y,
                viewWidth = panel.width.coerceAtLeast(120),
                viewHeight = panel.height.coerceAtLeast(120),
                screenWidth = metrics.widthPixels,
                screenHeight = metrics.heightPixels
            )
            lp.x = nx
            lp.y = ny
            try {
                windowManager.updateViewLayout(panel, lp)
            } catch (_: Exception) {
            }
        }
    }

    private fun showCalibrationOverlay() {
        if (calibrationOverlay != null) return
        val overlayType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val calView = CalibrationOverlay(
            context = this,
            onCompleted = { pockets ->
                val metrics = resources.displayMetrics
                calibrationStore.savePocketCalibration(
                    pockets = pockets,
                    screenWidth = metrics.widthPixels,
                    screenHeight = metrics.heightPixels,
                    tableBounds = lastDetectedTable?.bounds
                )
                dismissCalibrationOverlay()
            },
            onCancelled = {
                dismissCalibrationOverlay()
            }
        )
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            overlayType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        )
        windowManager.addView(calView, lp)
        calibrationOverlay = calView
    }

    private fun dismissCalibrationOverlay() {
        calibrationOverlay?.let { view ->
            try {
                windowManager.removeView(view)
            } catch (_: Exception) {
            }
        }
        calibrationOverlay = null
    }

    private fun removeAllOverlays() {
        dismissCalibrationOverlay()
        overlayView?.let { view ->
            try {
                view.clearOverlay()
                windowManager.removeView(view)
            } catch (_: Exception) {
            }
        }
        overlayView = null

        controlPanelView?.let { view ->
            try {
                windowManager.removeView(view)
            } catch (_: Exception) {
            }
        }
        controlPanelView = null
        controlPanelParams = null
    }

    private fun stopSelfCleanly() {
        captureEngine?.stop()
        captureEngine = null
        removeAllOverlays()
        OverlayServiceStateHolder.updateRunning(false)
        OverlayServiceStateHolder.updateTelemetry(
            ServiceTelemetry(
                state = ServiceState.IDLE,
                statusTitle = "Service Stopped",
                statusDetail = "All overlays and capture resources released."
            )
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
        stopSelf()
    }

    override fun onDestroy() {
        serviceScope.cancel()
        captureEngine?.stop()
        captureEngine = null
        removeAllOverlays()
        OverlayServiceStateHolder.updateRunning(false)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notification_channel_name),
                NotificationManager.IMPORTANCE_LOW
            )
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification {
        val openAppIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, OverlayService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(getString(R.string.notification_title))
            .setContentText(getString(R.string.notification_text))
            .setContentIntent(openAppIntent)
            .setOngoing(true)
            .addAction(0, getString(R.string.notification_action_stop), stopIntent)
            .build()
    }

    companion object {
        val CHANNEL_ID = "pool_aim_assist_channel"
        val NOTIFICATION_ID = 4042
        val ACTION_STOP = "com.example.poolaimassist.ACTION_STOP"
        val EXTRA_RESULT_CODE = "extra_result_code"
        val EXTRA_RESULT_DATA = "extra_result_data"

        fun createStartIntent(context: Context, resultCode: Int, data: Intent): Intent {
            return Intent(context, OverlayService::class.java).apply {
                putExtra(EXTRA_RESULT_CODE, resultCode)
                putExtra(EXTRA_RESULT_DATA, data)
            }
        }

        fun createStopIntent(context: Context): Intent {
            return Intent(context, OverlayService::class.java).setAction(ACTION_STOP)
        }
    }
}
