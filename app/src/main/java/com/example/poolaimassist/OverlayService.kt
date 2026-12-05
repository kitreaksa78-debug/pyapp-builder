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
import android.view.View
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import com.example.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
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

    private val _diagnosticState = MutableStateFlow<DiagnosticReportState>(DiagnosticReportState.Idle)
    val diagnosticState: StateFlow<DiagnosticReportState> = _diagnosticState.asStateFlow()

    fun updateRunning(running: Boolean) {
        _isRunning.value = running
    }

    fun updateTelemetry(telemetry: ServiceTelemetry) {
        _telemetry.value = telemetry
    }

    fun updateAnalysis(result: FrameAnalysisResult) {
        _latestFrameResult.value = result
    }

    fun updateDiagnosticState(state: DiagnosticReportState) {
        _diagnosticState.value = state
    }
}

class OverlayService : Service() {

    private lateinit var windowManager: WindowManager
    private lateinit var calibrationStore: CalibrationStore

    private val tableDetector = TableDetector()
    private val aimLineDetector = AimLineDetector()
    private val lineRecoveryEngine = LineErrorRecoveryEngine(aimLineDetector)
    private val localContactDetector = LocalContactDetector()
    private val aimStabilizer = AimStabilizer(lineRecoveryEngine) { buffer, center, radius ->
        aimLineDetector.isWhiteCueDiscPresent(buffer, center, radius)
    }
    private val trajectoryCalculator = TrajectoryCalculator()
    private val autoIdRegistry = AutoTargetIdRegistry()
    private val miniclipAssetSync = MiniclipAssetSync()
    private var lastMiniclipProbeMs: Long = 0L

    private var captureEngine: CaptureEngine? = null
    private var overlayView: OverlayView? = null
    private var controlPanelView: ControlPanelView? = null
    private var controlPanelParams: WindowManager.LayoutParams? = null
    private var calibrationOverlay: CalibrationOverlay? = null
    private var aiDiagnosticOverlayView: AiDiagnosticOverlayView? = null
    private var aiDiagnosticParams: WindowManager.LayoutParams? = null

    private var currentSettings = AimAssistSettings()
    private var cachedTableCorners: TableCorners? = null
    private var lockedTable: DetectedTable? = null
    private var lockedPockets: PocketDetectionResult? = null
    private var lockedTableW: Int = 0
    private var lockedTableH: Int = 0
    private var lockedCalibMode: TableCalibrationMode? = null
    private var lockedLiveAim: DetectedAimLine? = null
    private var lockedSettingsSnapshot: AimAssistSettings? = null
    private var lastDetectedTable: DetectedTable? = null
    @Volatile
    private var lastAnalysisResult: FrameAnalysisResult? = null
    private val isProcessingFrame = AtomicBoolean(false)
    private val pendingDiagnosticCapture = AtomicBoolean(false)
    private val analysisExecutor = Executors.newSingleThreadExecutor()
    private val analysisDispatcher = analysisExecutor.asCoroutineDispatcher()
    private val serviceScope = CoroutineScope(SupervisorJob() + analysisDispatcher)
    private val diagnosticScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var aiDiagnosticJob: Job? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private var displayManager: DisplayManager? = null
    private var currentScreenMetrics = RealScreenMetrics(720, 1280, 320, Surface.ROTATION_0)
    private val restoreOverlayRunnable = Runnable {
        pendingDiagnosticCapture.set(false)
        overlayView?.visibility = View.VISIBLE
        if (OverlayServiceStateHolder.diagnosticState.value is DiagnosticReportState.Analyzing) {
            val errState = DiagnosticReportState.Error(
                sourceLabel = "Live 8 Ball Pool Overlay",
                message = "មិនទទួលបានរូបភាពពីអេក្រង់ទាន់ពេលទេ — សូមចុច RE-SCAN ម្តងទៀត។",
                telemetrySummary = GeminiScreenDiagnostics.buildTelemetrySummary(
                    lastAnalysisResult,
                    currentSettings,
                    "Live Overlay"
                )
            )
            OverlayServiceStateHolder.updateDiagnosticState(errState)
            showOrUpdateDiagnosticPopup(errState)
        }
    }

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
        cachedTableCorners = calibrationStore.loadTableCorners()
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
        invalidateTableAndAimLocks()
        lastAnalysisResult = null
        overlayView?.clearOverlay()
        overlayView?.updateDisplayMetrics(next.width, next.height)
        clampControlPanelToScreen()
    }

    private fun invalidateTableAndAimLocks() {
        tableDetector.reset()
        aimLineDetector.reset()
        aimStabilizer.reset()
        autoIdRegistry.clearAll()
        lockedTable = null
        lockedPockets = null
        lockedLiveAim = null
        lockedSettingsSnapshot = null
        lastDetectedTable = null
    }

    private fun resolveLockedTable(
        buffer: BitmapPixelBuffer,
        settings: AimAssistSettings,
        frameIsLandscape: Boolean
    ): Pair<DetectedTable, PocketDetectionResult> {
        val w = buffer.width
        val h = buffer.height
        val cached = lockedTable
        val cachedPockets = lockedPockets
        if (cached != null && cached.isValid && cachedPockets != null &&
            lockedTableW == w && lockedTableH == h &&
            lockedCalibMode == settings.calibrationMode
        ) {
            if (lockedLiveAim != null || tableDetector.hasMatchingLockedFelt(buffer, cached)) {
                return cached to cachedPockets
            }
        }

        val freshTable = if (settings.calibrationMode == TableCalibrationMode.PHONE_SCREEN_LOCK && frameIsLandscape) {
            val corners = cachedTableCorners ?: calibrationStore.loadTableCorners().also { cachedTableCorners = it }
            tableDetector.buildCalibratedTable(buffer, corners)
        } else {
            tableDetector.detect(buffer, smooth = false)
        }
        val freshPockets = TablePocketMapper.pocketsFromTable(freshTable)
        if (freshTable.isValid) {
            lockedTable = freshTable
            lockedPockets = freshPockets
            lockedTableW = w
            lockedTableH = h
            lockedCalibMode = settings.calibrationMode
        }
        return freshTable to freshPockets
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

                // Lock table once without continuous full-screen table re-scanning
                val (table, pocketsResult) = resolveLockedTable(buffer, settings, frameIsLandscape)
                lastDetectedTable = if (table.isValid) table else null

                val modesActive = settings.whiteAimLineMode || settings.localContactMode
                val prevLockedAim = lockedLiveAim
                val prevResult = lastAnalysisResult
                val sameModeFlags = lockedSettingsSnapshot?.let {
                    it.whiteAimLineMode == settings.whiteAimLineMode &&
                        it.localContactMode == settings.localContactMode &&
                        it.calibrationMode == settings.calibrationMode
                } ?: false

                val captureForGemini = pendingDiagnosticCapture.compareAndSet(true, false)

                // Stationary White Aim Line Lock: if white line + cue stick did not move, keep lock with zero re-scan
                val stationaryHit = if (!captureForGemini && modesActive && table.isValid && prevLockedAim != null && prevResult != null && !prevResult.localContactDetected && sameModeFlags) {
                    lineRecoveryEngine.isLockedAimStationary(buffer, table, prevLockedAim) { b, c, r ->
                        aimLineDetector.isWhiteCueDiscPresent(b, c, r)
                    }
                } else {
                    false
                }

                if (stationaryHit && prevResult != null && prevLockedAim != null) {
                    aimStabilizer.touchStationaryLock(startMs)
                    val elapsed = System.currentTimeMillis() - startMs
                    framesCount++
                    val now = System.currentTimeMillis()
                    if (now - fpsWindowStart >= 1000L) {
                        currentFps = framesCount * 1000f / maxOf(1L, now - fpsWindowStart)
                        framesCount = 0
                        fpsWindowStart = now
                    }
                    val lockedAnalysis = prevResult.copy(
                        timestampMs = now,
                        processingTimeMs = elapsed
                    )
                    lastAnalysisResult = lockedAnalysis
                    overlayView?.updateFrame(lockedAnalysis, settings)
                    OverlayServiceStateHolder.updateAnalysis(lockedAnalysis)
                    val lockBadge = if (lockedAnalysis.localContactDetected && lockedAnalysis.liveAimAngleDeg != null) {
                        "LOCK #${prevLockedAim.aimTrackId} ${"%.1f".format(lockedAnalysis.liveAimAngleDeg)}° + CONTACT"
                    } else if (lockedAnalysis.liveAimAngleDeg != null) {
                        "LOCK #${prevLockedAim.aimTrackId} ${"%.1f".format(lockedAnalysis.liveAimAngleDeg)}°"
                    } else {
                        "LOCK #${prevLockedAim.aimTrackId}"
                    }
                    OverlayServiceStateHolder.updateTelemetry(
                        ServiceTelemetry(
                            state = ServiceState.CAPTURING,
                            statusTitle = "Aim Assist Active (${frameW}x${frameH})",
                            statusDetail = "${frameW}x${frameH} | $lockBadge | ${elapsed}ms",
                            errorMessage = null,
                            fps = currentFps,
                            statusBadgeText = lockBadge,
                            tableDetected = table.isValid,
                            usingCustomCorners = settings.calibrationMode == TableCalibrationMode.PHONE_SCREEN_LOCK,
                            liveAimActive = lockedAnalysis.isLiveAimActive,
                            liveAimAngleDeg = lockedAnalysis.liveAimAngleDeg,
                            localContactDetected = lockedAnalysis.localContactDetected
                        )
                    )
                    return@launch
                }

                val nowSyncMs = android.os.SystemClock.elapsedRealtime()
                if (nowSyncMs - lastMiniclipProbeMs > 30_000L) {
                    lastMiniclipProbeMs = nowSyncMs
                    serviceScope.launch {
                        miniclipAssetSync.probeMiniclipAssets(nowSyncMs)
                    }
                }

                // Stage 1: Raw White Aim Line Detection (runs only when unlocked or line moved)
                val rawAim = if (modesActive && table.isValid) {
                    aimLineDetector.detect(
                        buffer = buffer,
                        table = table,
                        smooth = false,
                        previousOverlayResult = lastAnalysisResult
                    )
                } else {
                    null
                }

                // Stage 1.5: <5ms Self-Healing AI Recovery (Kalman + Cue-Stick + Ghost-Ring + Outlier Gate) & 1-Euro Lock
                val liveAim = if (modesActive && table.isValid) {
                    aimStabilizer.stabilizeAimWithRecovery(
                        buffer = buffer,
                        table = table,
                        rawAim = rawAim,
                        nowMs = startMs
                    )
                } else {
                    aimStabilizer.reset()
                    null
                }

                // Stage 2: Local Contact Detection along repaired/stabilized ray (ignores previous overlay strokes)
                val rawContactBall = if (settings.localContactMode && table.isValid && liveAim != null) {
                    localContactDetector.findContactAlongRay(
                        buffer = buffer,
                        table = table,
                        rayOrigin = liveAim.cueOrigin,
                        rayDir = liveAim.direction,
                        cueRadius = liveAim.cueRadius,
                        suggestedEndPoint = liveAim.lineEndPoint,
                        previousOverlayResult = lastAnalysisResult
                    )
                } else {
                    null
                }

                // Stage 2.5: Contact Ball Temporal Stabilization
                val localContactBall = if (settings.localContactMode && table.isValid) {
                    aimStabilizer.stabilizeContactOnly(
                        stableAim = liveAim,
                        rawContact = rawContactBall,
                        nowMs = startMs
                    )
                } else {
                    null
                }

                // Bind/update Auto IDs automatically for cue ball, aim line end, and contacted ball
                if (liveAim != null) {
                    autoIdRegistry.bindOrCreate(
                        kind = "CUE_BALL",
                        point = liveAim.cueOrigin,
                        radius = liveAim.cueRadius,
                        confidence = liveAim.confidence,
                        nowMs = startMs,
                        fixedId = "CUE_BALL_MAIN"
                    )
                    autoIdRegistry.bindOrCreate(
                        kind = "AIM_LINE",
                        point = liveAim.lineEndPoint,
                        radius = 4f,
                        confidence = liveAim.confidence,
                        nowMs = startMs,
                        fixedId = "AIM_LINE_MAIN"
                    )
                }
                if (localContactBall != null) {
                    autoIdRegistry.bindOrCreate(
                        kind = "CONTACT_BALL",
                        point = localContactBall.center,
                        radius = localContactBall.radius,
                        confidence = 1f,
                        nowMs = startMs
                    )
                }

                lockedLiveAim = liveAim
                lockedSettingsSnapshot = settings

                val trajectory = trajectoryCalculator.calculateTwoStage(
                    table = table,
                    pocketsResult = pocketsResult,
                    liveAim = liveAim,
                    localContactBall = localContactBall,
                    enableWhiteAimLine = settings.whiteAimLineMode,
                    enableLocalContact = settings.localContactMode
                )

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
                    processingTimeMs = elapsed,
                    aimTrackId = liveAim?.aimTrackId ?: 0L
                )

                lastAnalysisResult = analysis
                overlayView?.updateFrame(analysis, settings)
                OverlayServiceStateHolder.updateAnalysis(analysis)
                val idTag = if (liveAim != null && liveAim.aimTrackId > 0L) " #${liveAim.aimTrackId}" else ""
                val healTag = if (liveAim?.isRecovered == true) " [HEALED:${liveAim.recoverySource}]" else ""
                val aimStatus = when {
                    trajectory.isLiveAimActive && trajectory.localContactDetected && trajectory.liveAimAngleDeg != null ->
                        "AIM$idTag ${"%.1f".format(trajectory.liveAimAngleDeg)}° + CONTACT$healTag"
                    trajectory.isLiveAimActive && trajectory.liveAimAngleDeg != null ->
                        "WHITE AIM$idTag ${"%.1f".format(trajectory.liveAimAngleDeg)}°$healTag"
                    else -> pocketsResult.statusMessage
                }
                OverlayServiceStateHolder.updateTelemetry(
                    ServiceTelemetry(
                        state = ServiceState.CAPTURING,
                        statusTitle = "Aim Assist Active (${frameW}x${frameH})",
                        statusDetail = "${frameW}x${frameH} | $aimStatus | ${miniclipAssetSync.latestStatus.note} | ${autoIdRegistry.getSummary()} | ${elapsed}ms",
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

                if (captureForGemini) {
                    dispatchGeminiDiagnostic(bitmap, analysis, settings)
                }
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
                },
                onDiagnoseClicked = {
                    requestLiveGeminiDiagnostic()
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
                cachedTableCorners = corners
                calibrationStore.saveTableCorners(corners)
                currentSettings = currentSettings.copy(calibrationMode = TableCalibrationMode.PHONE_SCREEN_LOCK)
                calibrationStore.saveSettings(currentSettings)
                invalidateTableAndAimLocks()
                dismissCalibrationOverlay()
            },
            onUsePreset = {
                calibrationStore.resetToPhone1600x720Preset()
                cachedTableCorners = TableCorners.PHONE_1600x720_PRESET
                currentSettings = currentSettings.copy(calibrationMode = TableCalibrationMode.PHONE_SCREEN_LOCK)
                calibrationStore.saveSettings(currentSettings)
                invalidateTableAndAimLocks()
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

    private fun requestLiveGeminiDiagnostic() {
        mainHandler.removeCallbacks(restoreOverlayRunnable)
        val previewTelemetry = GeminiScreenDiagnostics.buildTelemetrySummary(
            lastAnalysisResult,
            currentSettings,
            "Live 8 Ball Pool"
        )
        val analyzingState = DiagnosticReportState.Analyzing(
            sourceLabel = "Live 8 Ball Pool",
            telemetrySummary = previewTelemetry
        )
        OverlayServiceStateHolder.updateDiagnosticState(analyzingState)

        // Hide overlay & popup briefly for 1 frame so MediaProjection captures the clean raw game screen
        overlayView?.visibility = View.INVISIBLE
        aiDiagnosticOverlayView?.visibility = View.INVISIBLE

        mainHandler.postDelayed({
            pendingDiagnosticCapture.set(true)
        }, 90L)
        mainHandler.postDelayed(restoreOverlayRunnable, 2000L)
    }

    private fun dispatchGeminiDiagnostic(
        rawScreenBitmap: Bitmap,
        analysis: FrameAnalysisResult,
        settings: AimAssistSettings
    ) {
        val rawCopy = GeminiScreenDiagnostics.scaleForVision(rawScreenBitmap)
        val annotatedCopy = GeminiScreenDiagnostics.renderAnnotatedBitmap(rawCopy, analysis, settings)
        val sourceLabel = "Live 8 Ball Pool (${analysis.frameWidth}x${analysis.frameHeight})"
        val telemetrySummary = GeminiScreenDiagnostics.buildTelemetrySummary(analysis, settings, sourceLabel)
        val analyzingState = DiagnosticReportState.Analyzing(
            sourceLabel = sourceLabel,
            telemetrySummary = telemetrySummary
        )
        OverlayServiceStateHolder.updateDiagnosticState(analyzingState)

        mainHandler.post {
            mainHandler.removeCallbacks(restoreOverlayRunnable)
            overlayView?.visibility = View.VISIBLE
            showOrUpdateDiagnosticPopup(analyzingState)
        }

        aiDiagnosticJob?.cancel()
        aiDiagnosticJob = diagnosticScope.launch {
            try {
                val resultState = GeminiScreenDiagnostics.diagnoseScreen(
                    context = applicationContext,
                    rawBitmap = rawCopy,
                    annotatedBitmap = annotatedCopy,
                    result = analysis,
                    settings = settings,
                    sourceLabel = sourceLabel
                )
                if (resultState is DiagnosticReportState.Success) {
                    GeminiAutoIdExtractor.parseFromReport(resultState.reportText)?.let { payload ->
                        val syncMs = System.currentTimeMillis()
                        payload.cueBallPt?.let { pt ->
                            autoIdRegistry.bindOrCreate("CUE_BALL", pt, 14f, 0.95f, syncMs, fixedId = "CUE_BALL_MAIN")
                        }
                        payload.aimEndPt?.let { pt ->
                            autoIdRegistry.bindOrCreate("AIM_LINE", pt, 4f, 0.95f, syncMs, fixedId = payload.aimLineId)
                        }
                        payload.contactBallPt?.let { pt ->
                            autoIdRegistry.bindOrCreate("CONTACT_BALL", pt, 14f, 0.95f, syncMs, fixedId = payload.contactBallId)
                        }
                    }
                }
                OverlayServiceStateHolder.updateDiagnosticState(resultState)
                mainHandler.post {
                    if (OverlayServiceStateHolder.isRunning.value) {
                        showOrUpdateDiagnosticPopup(resultState)
                    }
                }
            } finally {
                if (!rawCopy.isRecycled) rawCopy.recycle()
                if (!annotatedCopy.isRecycled) annotatedCopy.recycle()
            }
        }
    }

    private fun showOrUpdateDiagnosticPopup(state: DiagnosticReportState) {
        val existing = aiDiagnosticOverlayView
        if (existing != null) {
            existing.visibility = View.VISIBLE
            existing.renderState(state)
            return
        }

        val overlayType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val popup = AiDiagnosticOverlayView(
            context = this,
            onRescanClicked = { requestLiveGeminiDiagnostic() },
            onCloseClicked = { dismissDiagnosticPopup() },
            onDragMoved = { dx, dy -> moveDiagnosticPopup(dx, dy) }
        ).apply {
            renderState(state)
        }

        val metrics = DisplayMetricsHelper.resolve(this, windowManager)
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
            x = max(12, (metrics.width - 700) / 2)
            y = 20
        }
        try {
            windowManager.addView(popup, lp)
            aiDiagnosticOverlayView = popup
            aiDiagnosticParams = lp
        } catch (_: Exception) {
        }
    }

    private fun moveDiagnosticPopup(dx: Int, dy: Int) {
        val view = aiDiagnosticOverlayView ?: return
        val lp = aiDiagnosticParams ?: return
        val metrics = DisplayMetricsHelper.resolve(this, windowManager)
        val (nx, ny) = ControlPanelView.clampPosition(
            x = lp.x + dx,
            y = lp.y + dy,
            viewWidth = view.width.coerceAtLeast(240),
            viewHeight = view.height.coerceAtLeast(180),
            screenWidth = metrics.width,
            screenHeight = metrics.height
        )
        lp.x = nx
        lp.y = ny
        try {
            windowManager.updateViewLayout(view, lp)
        } catch (_: Exception) {
        }
    }

    private fun dismissDiagnosticPopup() {
        aiDiagnosticOverlayView?.let { view ->
            try {
                windowManager.removeView(view)
            } catch (_: Exception) {
            }
        }
        aiDiagnosticOverlayView = null
        aiDiagnosticParams = null
    }

    private fun removeAllOverlays() {
        dismissCalibrationOverlay()
        dismissDiagnosticPopup()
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
        mainHandler.removeCallbacks(restoreOverlayRunnable)
        pendingDiagnosticCapture.set(false)
        aiDiagnosticJob?.cancel()
        captureEngine?.stop()
        captureEngine = null
        lastAnalysisResult = null
        invalidateTableAndAimLocks()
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
        mainHandler.removeCallbacks(restoreOverlayRunnable)
        aiDiagnosticJob?.cancel()
        diagnosticScope.cancel()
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
