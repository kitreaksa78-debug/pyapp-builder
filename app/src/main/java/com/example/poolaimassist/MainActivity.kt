package com.example.poolaimassist

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.ui.theme.AmberWarning
import com.example.ui.theme.CoralDanger
import com.example.ui.theme.CyanAccent
import com.example.ui.theme.EmeraldPrimary
import com.example.ui.theme.FeltCardBorder
import com.example.ui.theme.FeltSurface
import com.example.ui.theme.FeltSurfaceVariant
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.PoolAimAssistTheme

class MainActivity : AppCompatActivity() {

    private lateinit var calibrationStore: CalibrationStore
    private var uiErrorMessage = mutableStateOf<String?>(null)
    private var hasOverlayPermission = mutableStateOf(false)

    private val overlayPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            val granted = Settings.canDrawOverlays(this)
            hasOverlayPermission.value = granted
            uiErrorMessage.value = if (granted) {
                null
            } else {
                getString(R.string.error_overlay_required)
            }
        }

    private val notificationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) {
            launchMediaProjectionPrompt()
        }

    private val mediaProjectionLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode == Activity.RESULT_OK && result.data != null) {
                try {
                    val serviceIntent = OverlayService.createStartIntent(
                        context = this,
                        resultCode = result.resultCode,
                        data = result.data!!
                    )
                    ContextCompat.startForegroundService(this, serviceIntent)
                    uiErrorMessage.value = null
                } catch (e: Exception) {
                    uiErrorMessage.value = "${getString(R.string.error_service_start_failed)} (${e.message})"
                }
            } else {
                uiErrorMessage.value = getString(R.string.error_capture_denied)
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Configure Firebase App Check with launch intent before any UI or Firebase operations
        configureAppCheck(this, intent)
        enableEdgeToEdge()
        calibrationStore = CalibrationStore(this)
        hasOverlayPermission.value = Settings.canDrawOverlays(this)

        setContent {
            PoolAimAssistTheme {
                var showDebugLab by remember { mutableStateOf(false) }

                if (showDebugLab) {
                    DebugTestScreen(onBack = { showDebugLab = false })
                } else {
                    MainDashboardScreen(
                        calibrationStore = calibrationStore,
                        hasOverlayPermission = hasOverlayPermission.value,
                        localError = uiErrorMessage.value,
                        onRefreshPermissions = {
                            hasOverlayPermission.value = Settings.canDrawOverlays(this)
                        },
                        onGrantOverlayPermission = { requestOverlayPermission() },
                        onStartAimAssist = { startAimAssistFlow() },
                        onStopAimAssist = { stopAimAssistService() },
                        onOpenDebugLab = { showDebugLab = true }
                    )
                }
            }
        }
    }

    private fun requestOverlayPermission() {
        val intent = Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:$packageName")
        )
        overlayPermissionLauncher.launch(intent)
    }

    private fun startAimAssistFlow() {
        val overlayGranted = Settings.canDrawOverlays(this)
        hasOverlayPermission.value = overlayGranted
        if (!overlayGranted) {
            uiErrorMessage.value = getString(R.string.error_overlay_required)
            return
        }

        if (OverlayServiceStateHolder.isRunning.value) {
            uiErrorMessage.value = null
            return
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            return
        }

        launchMediaProjectionPrompt()
    }

    private fun launchMediaProjectionPrompt() {
        val mgr = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        mediaProjectionLauncher.launch(mgr.createScreenCaptureIntent())
    }

    private fun stopAimAssistService() {
        stopService(OverlayService.createStopIntent(this))
        OverlayServiceStateHolder.updateRunning(false)
        OverlayServiceStateHolder.updateTelemetry(
            ServiceTelemetry(
                state = ServiceState.IDLE,
                statusTitle = "Service Stopped",
                statusDetail = "Overlay windows and screen capture stopped."
            )
        )
        uiErrorMessage.value = null
    }
}

@Composable
fun MainDashboardScreen(
    calibrationStore: CalibrationStore,
    hasOverlayPermission: Boolean,
    localError: String?,
    onRefreshPermissions: () -> Unit,
    onGrantOverlayPermission: () -> Unit,
    onStartAimAssist: () -> Unit,
    onStopAimAssist: () -> Unit,
    onOpenDebugLab: () -> Unit
) {
    val telemetry by OverlayServiceStateHolder.telemetry.collectAsStateWithLifecycle()
    val isRunning by OverlayServiceStateHolder.isRunning.collectAsStateWithLifecycle()
    val diagnosticState by OverlayServiceStateHolder.diagnosticState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var settings by remember { mutableStateOf(calibrationStore.loadSettings()) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                onRefreshPermissions()
                settings = calibrationStore.loadSettings()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val combinedError = localError ?: telemetry.errorMessage

    Scaffold(
        containerColor = ObsidianBg,
        modifier = Modifier.fillMaxSize()
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        listOf(Color(0xFF0A1D16), ObsidianBg, Color(0xFF050B09))
                    )
                )
                .padding(innerPadding)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 620.dp)
                    .align(Alignment.TopCenter)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                // Header
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Image(
                        painter = painterResource(R.drawable.ic_pool_aim_foreground_1796190680175),
                        contentDescription = "Pool Aim Assist icon",
                        modifier = Modifier
                            .size(52.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .border(1.5.dp, EmeraldPrimary, RoundedCornerShape(14.dp))
                    )
                    Spacer(modifier = Modifier.width(14.dp))
                    Column {
                        Text(
                            text = stringResource(R.string.app_name),
                            style = MaterialTheme.typography.headlineMedium,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                        Text(
                            text = "White Aim Line + Local Contact Trajectory Overlay",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                // Error Banner
                AnimatedVisibility(visible = !combinedError.isNullOrBlank()) {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = Color(0xFF331114)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, CoralDanger, RoundedCornerShape(12.dp))
                            .testTag("error_banner")
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Default.Warning,
                                contentDescription = "Error",
                                tint = CoralDanger
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Text(
                                text = combinedError.orEmpty(),
                                style = MaterialTheme.typography.bodyMedium,
                                color = Color(0xFFFFD6D6)
                            )
                        }
                    }
                }

                // Service Status Card
                Card(
                    colors = CardDefaults.cardColors(containerColor = FeltSurface),
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, FeltCardBorder, RoundedCornerShape(16.dp))
                        .testTag("service_status_card")
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            val dotColor = when {
                                isRunning && telemetry.tableDetected -> EmeraldPrimary
                                isRunning -> CyanAccent
                                telemetry.state == ServiceState.ERROR -> CoralDanger
                                else -> AmberWarning
                            }
                            Box(
                                modifier = Modifier
                                    .size(12.dp)
                                    .clip(CircleShape)
                                    .background(dotColor)
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Text(
                                text = telemetry.statusTitle,
                                style = MaterialTheme.typography.titleMedium,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = if (isRunning) "${"%.1f".format(telemetry.fps)} FPS" else "IDLE",
                                style = MaterialTheme.typography.labelMedium,
                                color = CyanAccent
                            )
                        }
                        Text(
                            text = telemetry.statusDetail,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                StatusPill(
                                    label = if (hasOverlayPermission) "Overlay: ON" else "Overlay: NEEDED",
                                    active = hasOverlayPermission,
                                    modifier = Modifier.weight(1f)
                                )
                                StatusPill(
                                    label = if (telemetry.tableDetected) "Table: LOCKED" else "Table: SCAN",
                                    active = telemetry.tableDetected,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                StatusPill(
                                    label = if (telemetry.liveAimActive) {
                                        "Cue #${telemetry.cueCircleId}: ${telemetry.liveAimAngleDeg?.let { "%.0f°".format(it) } ?: "LOCK"}"
                                    } else {
                                        "Cue Circle: WAIT"
                                    },
                                    active = telemetry.liveAimActive,
                                    modifier = Modifier.weight(1f)
                                )
                                StatusPill(
                                    label = if (telemetry.localContactDetected) "Contact: HIT" else "Contact: OPEN",
                                    active = telemetry.localContactDetected,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                }

                // Latest Gemini AI Live Screen Diagnostic Report Card
                AnimatedVisibility(visible = diagnosticState !is DiagnosticReportState.Idle) {
                    DashboardGeminiDiagnosticCard(
                        context = context,
                        state = diagnosticState,
                        onClear = { OverlayServiceStateHolder.updateDiagnosticState(DiagnosticReportState.Idle) }
                    )
                }

                // Primary Action Buttons
                Button(
                    onClick = onGrantOverlayPermission,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (hasOverlayPermission) FeltSurfaceVariant else AmberWarning,
                        contentColor = if (hasOverlayPermission) EmeraldPrimary else Color(0xFF1F1400)
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .testTag("btn_grant_overlay")
                ) {
                    Icon(
                        imageVector = if (hasOverlayPermission) Icons.Default.CheckCircle else Icons.Default.Layers,
                        contentDescription = null
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = stringResource(R.string.grant_overlay_permission),
                        style = MaterialTheme.typography.labelLarge
                    )
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Button(
                        onClick = onStartAimAssist,
                        enabled = !isRunning,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = EmeraldPrimary,
                            contentColor = Color(0xFF002110)
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .height(54.dp)
                            .testTag("btn_start_aim_assist")
                    ) {
                        Icon(Icons.Default.PlayArrow, contentDescription = null)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.start_aim_assist),
                            style = MaterialTheme.typography.labelLarge
                        )
                    }

                    Button(
                        onClick = onStopAimAssist,
                        enabled = isRunning,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = CoralDanger,
                            contentColor = Color.White
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .height(54.dp)
                            .testTag("btn_stop_aim_assist")
                    ) {
                        Icon(Icons.Default.Stop, contentDescription = null)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.stop_aim_assist),
                            style = MaterialTheme.typography.labelLarge
                        )
                    }
                }

                // Phone Screen Table Geometry (1600x720 P1..P4 & Auto Mode)
                Card(
                    colors = CardDefaults.cardColors(containerColor = FeltSurface),
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, FeltCardBorder, RoundedCornerShape(16.dp))
                ) {
                    var activeCorners by remember { mutableStateOf(calibrationStore.loadTableCorners()) }
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = "Screen Table Geometry (${activeCorners.referenceWidth}x${activeCorners.referenceHeight})",
                            style = MaterialTheme.typography.titleMedium,
                            color = EmeraldPrimary
                        )
                        val bounds = activeCorners.toBounds()
                        Text(
                            text = "P1(${activeCorners.p1TopLeft.x.toInt()},${activeCorners.p1TopLeft.y.toInt()})  P2(${activeCorners.p2BottomLeft.x.toInt()},${activeCorners.p2BottomLeft.y.toInt()})  P3(${activeCorners.p3BottomRight.x.toInt()},${activeCorners.p3BottomRight.y.toInt()})  P4(${activeCorners.p4TopRight.x.toInt()},${activeCorners.p4TopRight.y.toInt()})\nWidth avg: ${bounds.width.toInt()} px • Auto-scaled for your phone",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(
                                selected = settings.calibrationMode == TableCalibrationMode.PHONE_SCREEN_LOCK,
                                onClick = {
                                    val updated = settings.copy(calibrationMode = TableCalibrationMode.PHONE_SCREEN_LOCK)
                                    settings = updated
                                    calibrationStore.saveSettings(updated)
                                },
                                label = { Text("Phone Screen Lock") }
                            )
                            FilterChip(
                                selected = settings.calibrationMode == TableCalibrationMode.AUTO_DETECT,
                                onClick = {
                                    val updated = settings.copy(calibrationMode = TableCalibrationMode.AUTO_DETECT)
                                    settings = updated
                                    calibrationStore.saveSettings(updated)
                                },
                                label = { Text("Auto Detect") }
                            )
                        }
                        if (calibrationStore.hasCustomCorners()) {
                            OutlinedButton(
                                onClick = {
                                    calibrationStore.resetToPhone1600x720Preset()
                                    activeCorners = calibrationStore.loadTableCorners()
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("RESET TO 1600x720 PRESET (P1-P4)")
                            }
                        }
                    }
                }

                // Capture Rate & Debug Mode Configuration
                Card(
                    colors = CardDefaults.cardColors(containerColor = FeltSurface),
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, FeltCardBorder, RoundedCornerShape(16.dp))
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = "Capture & Diagnostics",
                            style = MaterialTheme.typography.titleMedium,
                            color = CyanAccent
                        )
                        Text(
                            text = "Capture Speed (${1000 / settings.captureIntervalMs.coerceAtLeast(1)} FPS — Recommended: 22 FPS)",
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(83L to "12 FPS", 55L to "18 FPS", 45L to "22 FPS").forEach { (ms, label) ->
                                FilterChip(
                                    selected = settings.captureIntervalMs == ms,
                                    onClick = {
                                        val updated = settings.copy(captureIntervalMs = ms)
                                        settings = updated
                                        calibrationStore.saveSettings(updated)
                                    },
                                    label = { Text(label) }
                                )
                            }
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Debug Overlay Mode",
                                    style = MaterialTheme.typography.bodyLarge
                                )
                                Text(
                                    text = "Draw calibrated 4-corner frame & pocket rings",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = settings.debugMode,
                                onCheckedChange = { checked ->
                                    val updated = settings.copy(debugMode = checked)
                                    settings = updated
                                    calibrationStore.saveSettings(updated)
                                },
                                modifier = Modifier.testTag("switch_debug_mode")
                            )
                        }
                    }
                }

                // Direct In-App Gemini API Key Card (for standalone ZIP / local APK builds)
                GeminiApiKeyCard(calibrationStore = calibrationStore)

                // Permission Instructions
                Card(
                    colors = CardDefaults.cardColors(containerColor = FeltSurface),
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, FeltCardBorder, RoundedCornerShape(16.dp))
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.permission_instructions_title),
                            style = MaterialTheme.typography.titleMedium,
                            color = EmeraldPrimary
                        )
                        Text(
                            text = stringResource(R.string.permission_instructions_body),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                // Prominent Test Upload Screenshot Button
                Button(
                    onClick = onOpenDebugLab,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = FeltSurfaceVariant,
                        contentColor = CyanAccent
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .border(1.dp, CyanAccent, RoundedCornerShape(26.dp))
                        .testTag("btn_test_upload_image")
                ) {
                    Icon(Icons.Default.BugReport, contentDescription = null)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = stringResource(R.string.test_upload_image),
                        style = MaterialTheme.typography.labelLarge
                    )
                }

                // Debug & Test Lab Button
                OutlinedButton(
                    onClick = onOpenDebugLab,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp)
                        .testTag("btn_open_debug_lab")
                ) {
                    Icon(Icons.Default.BugReport, contentDescription = null)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = stringResource(R.string.open_debug_lab),
                        style = MaterialTheme.typography.labelLarge
                    )
                }
            }
        }
    }
}

@Composable
private fun StatusPill(
    label: String,
    active: Boolean,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .background(
                color = if (active) Color(0xFF0A3823) else FeltSurfaceVariant,
                shape = RoundedCornerShape(10.dp)
            )
            .border(
                width = 1.dp,
                color = if (active) EmeraldPrimary else FeltCardBorder,
                shape = RoundedCornerShape(10.dp)
            )
            .padding(horizontal = 10.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = if (active) EmeraldPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
            fontWeight = FontWeight.SemiBold
        )
    }
}

@Composable
private fun DashboardGeminiDiagnosticCard(
    context: Context,
    state: DiagnosticReportState,
    onClear: () -> Unit
) {
    var copiedNotice by remember(state) { mutableStateOf(false) }

    Card(
        colors = CardDefaults.cardColors(containerColor = FeltSurface),
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, CyanAccent, RoundedCornerShape(16.dp))
            .testTag("dashboard_gemini_report_card")
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Default.AutoAwesome, contentDescription = null, tint = CyanAccent, modifier = Modifier.size(20.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "Gemini AI Screen Report",
                    style = MaterialTheme.typography.titleMedium,
                    color = CyanAccent,
                    modifier = Modifier.weight(1f)
                )
            }

            when (state) {
                is DiagnosticReportState.Idle -> Unit
                is DiagnosticReportState.Analyzing -> {
                    Text(
                        text = stringResource(R.string.gemini_analyzing),
                        style = MaterialTheme.typography.bodyMedium,
                        color = AmberWarning
                    )
                }
                is DiagnosticReportState.Success -> {
                    Text(
                        text = state.reportText,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(
                            onClick = {
                                if (GeminiScreenDiagnostics.copyReportToClipboard(context, state.fullCopyableReport)) {
                                    copiedNotice = true
                                }
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = EmeraldPrimary, contentColor = Color(0xFF002110)),
                            modifier = Modifier.weight(1f).testTag("btn_dashboard_copy_report")
                        ) {
                            Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(if (copiedNotice) "COPIED ✓" else stringResource(R.string.gemini_copy_report))
                        }
                        OutlinedButton(
                            onClick = onClear,
                            modifier = Modifier.testTag("btn_dashboard_clear_report")
                        ) {
                            Text("CLEAR")
                        }
                    }
                }
                is DiagnosticReportState.Error -> {
                    Text(
                        text = "App មានបញ្ហា៖ ${state.message}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = CoralDanger
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        OutlinedButton(
                            onClick = {
                                if (GeminiScreenDiagnostics.copyReportToClipboard(context, state.fullCopyableErrorReport)) {
                                    copiedNotice = true
                                }
                            },
                            modifier = Modifier.weight(1f).testTag("btn_dashboard_copy_report")
                        ) {
                            Text(if (copiedNotice) "COPIED ✓" else "COPY ERROR + TELEMETRY")
                        }
                        OutlinedButton(onClick = onClear) {
                            Text("CLEAR")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun GeminiApiKeyCard(calibrationStore: CalibrationStore) {
    var savedKey by remember { mutableStateOf(calibrationStore.loadUserGeminiApiKey()) }
    var keyInput by remember { mutableStateOf(savedKey) }
    var showKey by remember { mutableStateOf(false) }
    var feedbackMsg by remember { mutableStateOf<String?>(null) }

    Card(
        colors = CardDefaults.cardColors(containerColor = FeltSurface),
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, FeltCardBorder, RoundedCornerShape(16.dp))
            .testTag("card_gemini_api_key")
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Default.Key, contentDescription = null, tint = CyanAccent, modifier = Modifier.size(20.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "Gemini API Key (សម្រាប់ APK ក្រៅ)",
                    style = MaterialTheme.typography.titleMedium,
                    color = CyanAccent,
                    modifier = Modifier.weight(1f)
                )
            }

            StatusPill(
                label = if (savedKey.isNotEmpty()) {
                    "Active Mode: User Gemini API Key (Direct)"
                } else {
                    "Active Mode: Firebase AI Logic (Auto / No Key Needed)"
                },
                active = savedKey.isNotEmpty(),
                modifier = Modifier.fillMaxWidth()
            )

            Text(
                text = "• នៅក្នុង AI Studio ដំណើរការដោយស្វ័យប្រវត្តិ មិនបាច់បំពេញ Key ទេ។\n• បើអ្នក Download ZIP ទៅ Build APK ប្រើផ្ទាល់ សូមដាក់ Gemini API Key របស់អ្នកខាងក្រោម ដើម្បីឱ្យ Gemini មើលអេក្រង់ដំណើរការ 100%។",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            OutlinedTextField(
                value = keyInput,
                onValueChange = {
                    keyInput = it
                    feedbackMsg = null
                },
                label = { Text("Paste Gemini API Key (AIza...)") },
                singleLine = true,
                visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = {
                    IconButton(onClick = { showKey = !showKey }) {
                        Icon(
                            imageVector = if (showKey) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                            contentDescription = if (showKey) "Hide API Key" else "Show API Key"
                        )
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("input_gemini_api_key")
            )

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Button(
                    onClick = {
                        val cleaned = keyInput.trim()
                        calibrationStore.saveUserGeminiApiKey(cleaned)
                        savedKey = calibrationStore.loadUserGeminiApiKey()
                        keyInput = savedKey
                        feedbackMsg = if (savedKey.isNotEmpty()) {
                            "បានរក្សាទុក Gemini Key រួចរាល់ (ដំណើរការផ្ទាល់)!"
                        } else {
                            "បានសម្អាត Key — ប្រើ Firebase AI Logic ស្វ័យប្រវត្តិ។"
                        }
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = EmeraldPrimary,
                        contentColor = Color(0xFF002110)
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("btn_save_gemini_key")
                ) {
                    Text("SAVE KEY")
                }

                OutlinedButton(
                    onClick = {
                        calibrationStore.clearUserGeminiApiKey()
                        savedKey = ""
                        keyInput = ""
                        feedbackMsg = "បានលុប Key — ត្រឡប់ទៅប្រើ Firebase AI Logic វិញ។"
                    },
                    modifier = Modifier.testTag("btn_clear_gemini_key")
                ) {
                    Text("CLEAR")
                }
            }

            if (!feedbackMsg.isNullOrBlank()) {
                Text(
                    text = feedbackMsg.orEmpty(),
                    style = MaterialTheme.typography.labelMedium,
                    color = EmeraldPrimary
                )
            }
        }
    }
}
