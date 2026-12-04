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
import android.hardware.display.DisplayManager
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.util.DisplayMetrics
import android.view.Display
import android.view.Gravity
import android.view.Surface
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import com.example.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

data class RealScreenMetrics(
    val width: Int,
    val height: Int,
    val densityDpi: Int,
    val rotation: Int
)

object DisplayMetricsHelper {
    fun resolve(context: Context, windowManager: WindowManager): RealScreenMetrics {
        val displayManager = context.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager
        val display = displayManager?.getDisplay(Display.DEFAULT_DISPLAY)
        val rotation = if (display != null) {
            display.rotation
        } else {
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay?.rotation ?: Surface.ROTATION_0
        }

        val densityDpi = context.resources.displayMetrics.densityDpi.coerceAtLeast(120)
        var rawW: Int
        var rawH: Int

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = windowManager.maximumWindowMetrics.bounds
            rawW = bounds.width()
            rawH = bounds.height()
        } else {
            val dm = DisplayMetrics()
            @Suppress("DEPRECATION")
            val targetDisplay = display ?: windowManager.defaultDisplay
            @Suppress("DEPRECATION")
            targetDisplay?.getRealMetrics(dm)
            rawW = dm.widthPixels
            rawH = dm.heightPixels
        }

        if (rawW <= 0 || rawH <= 0) {
            val fallback = context.resources.displayMetrics
            rawW = fallback.widthPixels.coerceAtLeast(1)
            rawH = fallback.heightPixels.coerceAtLeast(1)
        }

        return RealScreenMetrics(
            width = rawW.coerceAtLeast(1),
            height = rawH.coerceAtLeast(1),
            densityDpi = densityDpi,
            rotation = rotation
        )
    }
}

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
    private val aimLineDetector = AimLineDetector()
    private val localContactDetector = LocalContactDetector()
    private val aimStabilizer = AimStabilizer { buffer, center, radius ->
        aimLineDetector.isWhiteCueDiscPresent(buffer, center, radius)
    }
    private val trajectoryCalculator = TrajectoryCalculator()

    private var captureEngine: CaptureEngine? = null
    private var overlayView: OverlayView? = null
    private var controlPanelView: ControlPanelView? = null
    private var controlPanelParams: WindowManager.LayoutParams? = null
    private var calibrationOverlay: CalibrationOverlay? = null

    private var currentSettings = AimAssistSettings()
    private var lastDetectedTable: DetectedTable? = null
    private var lastTableSampleMs: Long = 0L
    @Volatile
    private var lastAnalysisResult: FrameAnalysisResult? = null
    @Volatile
    private var resetLockRequested: Boolean = false
    private var lockedAim: DetectedAimLine? = null
    private var lockedContactBall: Ball? = null
    private var lockedTrajectory: TrajectoryOutput? = null
    private var unlockMoveStreak: Int = 0
    private var cueMissingStreak: Int = 0
    private val isProcessingFrame = AtomicBoolean(false)
    private val analysisExecutor = Executors.newSingleThreadExecutor()
    private val analysisDispatcher = analysisExecutor.asCoroutineDispatcher()
    private val serviceScope = CoroutineScope(SupervisorJob() + analysisDispatcher)
    private val mainHandler = Handler(Looper.getMainLooper())
    private var displayManager: DisplayManager? = null
    private var currentScreenMetrics = RealScreenMetrics(720, 1280, 320, Surface.ROTATION_0)

    private var framesCount = 0
    private var fpsWindowStart = System.currentTimeMillis()
    private var currentFps = 0f

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) = Unit
        override fun onDisplayRemoved(displayId: Int) = Unit
        override fun onDisplayChanged(displayId: Int) {
            if (displayId == Display.DEFAULT_DISPLAY) {
                syncDisplayMetricsAndCapture()
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        displayManager = getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager
        calibrationStore = CalibrationStore(this)
        currentSettings = calibrationStore.loadSettings()
        currentScreenMetrics = DisplayMetricsHelper.resolve(this, windowManager)
        displayManager?.registerDisplayListener(displayListener, mainHandler)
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

        val metrics = DisplayMetricsHelper.resolve(this, windowManager)
        currentScreenMetrics = metrics
        overlayView?.updateDisplayMetrics(metrics.width, metrics.height)

        captureEngine = CaptureEngine(
            mediaProjection = projection,
            initialWidth = metrics.width,
            initialHeight = metrics.height,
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
                statusTitle = "Aim Assist Running (${metrics.width}x${metrics.height})",
                statusDetail = "${metrics.width}x${metrics.height} | White Aim + Local Contact Ready",
                statusBadgeText = "ACTIVE"
            )
        )

        return START_STICKY
    }

    private fun clearTrajectoryLock() {
        lockedAim = null
        lockedContactBall = null
        lockedTrajectory = null
        unlockMoveStreak = 0
        cueMissingStreak = 0
        resetLockRequested = false
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        syncDisplayMetricsAndCapture()
    }

    private fun syncDisplayMetricsAndCapture() {
        val next = DisplayMetricsHelper.resolve(this, windowManager)
        val changed = next.width != currentScreenMetrics.width ||
            next.height != currentScreenMetrics.height ||
            next.densityDpi != currentScreenMetrics.densityDpi ||
            next.rotation != currentScreenMetrics.rotation
        if (!changed) return

        currentScreenMetrics = next
        captureEngine?.updateResolution(next.width, next.height, next.densityDpi)
        tableDetector.reset()
        aimLineDetector.reset()
        aimStabilizer.reset()
        lastDetectedTable = null
        lastAnalysisResult = null
        clearTrajectoryLock()
        overlayView?.clearOverlay()
        overlayView?.updateDisplayMetrics(next.width, next.height)
        clampControlPanelToScreen()
    }

    private fun processCapturedFrame(bitmap: Bitmap) {
        if (!isProcessingFrame.compareAndSet(false, true)) {
            if (!bitmap.isRecycled) {
                bitmap.recycle()
            }
            return
        }
        serviceScope.launch {
            val startMs = System.currentTimeMillis()
            try {
                val frameW = bitmap.width
                val frameH = bitmap.height
                val screen = currentScreenMetrics
                val frameIsLandscape = frameW > frameH
                val screenIsLandscape = screen.width > screen.height
                if (frameIsLandscape != screenIsLandscape) {
                    mainHandler.post { syncDisplayMetricsAndCapture() }
                    return@launch
                }

                val buffer = BitmapPixelBuffer(bitmap)
                val settings = currentSettings

                val cachedTable = lastDetectedTable
                val table = if (cachedTable != null && cachedTable.isValid &&
                    startMs - lastTableSampleMs < 2500L
                ) {
                    cachedTable
                } else {
                    val corners = calibrationStore.loadTableCorners()
                    val built = tableDetector.buildCalibratedTable(buffer, corners)
                    lastTableSampleMs = startMs
                    built
                }
                lastDetectedTable = if (table.isValid) table else null

                val pocketsResult = TablePocketMapper.pocketsFromTable(table)

                if (resetLockRequested || !settings.localContactMode || !table.isValid) {
                    clearTrajectoryLock()
                }

                // Stage 1: Raw White Aim Line Detection
                val rawAim = if ((settings.whiteAimLineMode || settings.localContactMode) && table.isValid) {
                    aimLineDetector.detect(
                        buffer = buffer,
                        table = table,
                        smooth = false,
                        previousOverlayResult = lastAnalysisResult
                    )
                } else {
                    null
                }

                // Check if we already have a locked ball-contact trajectory
                var holdLockedFrame = false
                val curLockedAim = lockedAim
                val curLockedBall = lockedContactBall
                val curLockedTraj = lockedTrajectory

                if (curLockedAim != null && curLockedBall != null && curLockedTraj != null) {
                    if (rawAim != null) {
                        cueMissingStreak = 0
                        val originDist = curLockedAim.cueOrigin.distanceTo(rawAim.cueOrigin)
                        val angleDiff = abs(rawAim.angleDeg - curLockedAim.angleDeg).let { min(it, 360f - it) }
                        val sameOrigin = originDist <= max(2.4f, curLockedAim.cueRadius * 0.18f)
                        val sameAngle = angleDiff <= 0.70f

                        if (sameOrigin && sameAngle) {
                            unlockMoveStreak = 0
                            holdLockedFrame = true
                        } else if (angleDiff <= 1.45f && originDist <= curLockedAim.cueRadius * 0.45f) {
                            unlockMoveStreak++
                            if (unlockMoveStreak < 2) {
                                holdLockedFrame = true
                            } else {
                                clearTrajectoryLock()
                            }
                        } else {
                            clearTrajectoryLock()
                        }
                    } else {
                        // Keep frozen only if BOTH cue ball AND white aim line are still at the locked ray
                        val cueStillPresent = aimLineDetector.isWhiteCueDiscPresent(
                            buffer,
                            curLockedAim.cueOrigin,
                            curLockedAim.cueRadius
                        )
                        val rayStillPresent = cueStillPresent && aimLineDetector.isWhiteAimLineStillPresentAlongRay(
                            buffer,
                            table,
                            curLockedAim.cueOrigin,
                            curLockedAim.direction,
                            curLockedAim.cueRadius
                        )
                        if (rayStillPresent) {
                            cueMissingStreak = 0
                            unlockMoveStreak = 0
                            holdLockedFrame = true
                        } else {
                            cueMissingStreak++
                            val maxMiss = if (cueStillPresent) 3 else 2
                            if (cueMissingStreak < maxMiss) {
                                holdLockedFrame = true
                            } else {
                                clearTrajectoryLock()
                                aimStabilizer.reset()
                            }
                        }
                    }
                }

                val liveAim: DetectedAimLine?
                val localContactBall: Ball?
                val trajectory: TrajectoryOutput

                if (holdLockedFrame && curLockedAim != null && curLockedBall != null && curLockedTraj != null) {
                    // Frozen state: skip all ball scanning & recalculation until white line moves
                    liveAim = curLockedAim
                    localContactBall = curLockedBall
                    trajectory = curLockedTraj
                } else {
                    liveAim = if (settings.whiteAimLineMode || settings.localContactMode) {
                        aimStabilizer.stabilizeAim(
                            buffer = buffer,
                            table = table,
                            rawAim = rawAim,
                            nowMs = startMs
                        )
                    } else {
                        aimStabilizer.reset()
                        null
                    }

                    // Stage 2: Local Contact Detection along the STABILIZED Aim Ray
                    val rawContactBall = if (settings.localContactMode && table.isValid && liveAim != null) {
                        localContactDetector.findContactAlongRay(
                            buffer = buffer,
                            table = table,
                            rayOrigin = liveAim.cueOrigin,
                            rayDir = liveAim.direction,
                            cueRadius = liveAim.cueRadius,
                            suggestedEndPoint = rawAim?.lineEndPoint,
                            previousOverlayResult = lastAnalysisResult
                        )
                    } else {
                        null
                    }

                    // Stage 2.5: Contact Ball Temporal Stabilization
                    localContactBall = if (settings.localContactMode && liveAim != null) {
                        aimStabilizer.stabilizeContact(
                            stableAim = liveAim,
                            rawContact = rawContactBall,
                            nowMs = startMs
                        )
                    } else {
                        aimStabilizer.stabilizeContact(null, null, startMs)
                    }

                    val secondaryContactBall = if (settings.localContactMode && table.isValid && liveAim != null && localContactBall != null) {
                        localContactDetector.findSecondaryContactAlongObjectPath(
                            buffer = buffer,
                            table = table,
                            cueOrigin = liveAim.cueOrigin,
                            cueDir = liveAim.direction,
                            cueRadius = liveAim.cueRadius,
                            primaryBall = localContactBall,
                            previousOverlayResult = lastAnalysisResult
                        )
                    } else {
                        null
                    }

                    trajectory = trajectoryCalculator.calculateTwoStage(
                        table = table,
                        pocketsResult = pocketsResult,
                        liveAim = liveAim,
                        localContactBall = localContactBall,
                        enableWhiteAimLine = settings.whiteAimLineMode,
                        enableLocalContact = settings.localContactMode,
                        secondaryContactBall = secondaryContactBall
                    )

                    // Lock & freeze immediately once white line touches a ball and trajectory is computed
                    if (settings.localContactMode && liveAim != null &&
                        liveAim.stickScore >= 0.20f && liveAim.confidence >= 0.44f &&
                        localContactBall != null && trajectory.localContactDetected
                    ) {
                        lockedAim = liveAim
                        lockedContactBall = localContactBall
                        lockedTrajectory = trajectory
                        unlockMoveStreak = 0
                        cueMissingStreak = 0
                    }
                }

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
                    contactedBall = localContactBall,
                    shotGuides = trajectory.shotGuides,
                    cueAimLine = trajectory.cueAimLine,
                    liveAimCushionPath = trajectory.liveAimCushionPath,
                    isLiveAimActive = trajectory.isLiveAimActive,
                    liveAimAngleDeg = trajectory.liveAimAngleDeg,
                    liveAimConfidence = trajectory.liveAimConfidence,
                    localContactDetected = trajectory.localContactDetected,
                    liveAimTrackId = liveAim?.trackId ?: 0,
                    processingTimeMs = elapsed
                )

                lastAnalysisResult = analysis
                overlayView?.updateFrame(analysis, settings)
                OverlayServiceStateHolder.updateAnalysis(analysis)
                val aimStatus = when {
                    trajectory.isLiveAimActive && trajectory.localContactDetected && trajectory.liveAimAngleDeg != null ->
                        "AIM#${liveAim?.trackId ?: 0} ${"%.1f".format(trajectory.liveAimAngleDeg)}° + HIT#${localContactBall?.id ?: 0}"
                    trajectory.isLiveAimActive && trajectory.liveAimAngleDeg != null ->
                        "AIM#${liveAim?.trackId ?: 0} ${"%.1f".format(trajectory.liveAimAngleDeg)}°"
                    else -> pocketsResult.statusMessage
                }
                OverlayServiceStateHolder.updateTelemetry(
                    ServiceTelemetry(
                        state = ServiceState.CAPTURING,
                        statusTitle = "Aim Assist Active (${frameW}x${frameH})",
                        statusDetail = "${frameW}x${frameH} | $aimStatus | ${elapsed}ms",
                        errorMessage = null,
                        fps = currentFps,
                        statusBadgeText = aimStatus,
                        tableDetected = table.isValid,
                        usingCustomCorners = settings.calibrationMode == TableCalibrationMode.PHONE_SCREEN_LOCK,
                        liveAimActive = trajectory.isLiveAimActive,
                        liveAimAngleDeg = trajectory.liveAimAngleDeg,
                        localContactDetected = trajectory.localContactDetected
                    )
                )
            } finally {
                isProcessingFrame.set(false)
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
            val view = OverlayView(this).apply {
                updateDisplayMetrics(currentScreenMetrics.width, currentScreenMetrics.height)
                addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
                    syncDisplayMetricsAndCapture()
                }
            }
            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                overlayType,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                applyCutoutMode(this)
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
                    resetLockRequested = true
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
                applyCutoutMode(this)
                x = calibrationStore.loadMenuX()
                y = calibrationStore.loadMenuY()
            }
            windowManager.addView(panel, lp)
            controlPanelView = panel
            controlPanelParams = lp
            clampControlPanelToScreen()
        }
    }

    private fun applyCutoutMode(lp: WindowManager.LayoutParams) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
    }

    private fun moveControlPanel(dx: Int, dy: Int) {
        val panel = controlPanelView ?: return
        val lp = controlPanelParams ?: return
        val metrics = DisplayMetricsHelper.resolve(this, windowManager)
        val (nx, ny) = ControlPanelView.clampPosition(
            x = lp.x + dx,
            y = lp.y + dy,
            viewWidth = panel.width.coerceAtLeast(140),
            viewHeight = panel.height.coerceAtLeast(140),
            screenWidth = metrics.width,
            screenHeight = metrics.height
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
            val metrics = DisplayMetricsHelper.resolve(this, windowManager)
            val (nx, ny) = ControlPanelView.clampPosition(
                x = lp.x,
                y = lp.y,
                viewWidth = panel.width.coerceAtLeast(120),
                viewHeight = panel.height.coerceAtLeast(120),
                screenWidth = metrics.width,
                screenHeight = metrics.height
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

        val metrics = DisplayMetricsHelper.resolve(this, windowManager)
        val calView = CalibrationOverlay(
            context = this,
            screenWidth = metrics.width,
            screenHeight = metrics.height,
            onCompleted = { corners ->
                calibrationStore.saveTableCorners(corners)
                lastDetectedTable = null
                lastTableSampleMs = 0L
                currentSettings = currentSettings.copy(calibrationMode = TableCalibrationMode.PHONE_SCREEN_LOCK)
                calibrationStore.saveSettings(currentSettings)
                dismissCalibrationOverlay()
            },
            onUsePreset = {
                calibrationStore.resetToPhone1600x720Preset()
                lastDetectedTable = null
                lastTableSampleMs = 0L
                currentSettings = currentSettings.copy(calibrationMode = TableCalibrationMode.PHONE_SCREEN_LOCK)
                calibrationStore.saveSettings(currentSettings)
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
        ).apply {
            applyCutoutMode(this)
        }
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
        lastAnalysisResult = null
        clearTrajectoryLock()
        aimStabilizer.reset()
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
        try {
            displayManager?.unregisterDisplayListener(displayListener)
        } catch (_: Exception) {
        }
        serviceScope.cancel()
        analysisDispatcher.close()
        analysisExecutor.shutdownNow()
        captureEngine?.stop()
        captureEngine = null
        aimStabilizer.reset()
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
