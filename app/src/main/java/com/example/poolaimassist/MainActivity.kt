package com.example.poolaimassist

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.R
import com.example.ui.theme.AmberWarning
import com.example.ui.theme.CoralDanger
import com.example.ui.theme.EmeraldPrimary
import com.example.ui.theme.FeltCardBorder
import com.example.ui.theme.FeltSurface
import com.example.ui.theme.FeltSurfaceVariant
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.PoolAimAssistTheme

class MainActivity : AppCompatActivity() {

    private var uiErrorMessage = mutableStateOf<String?>(null)
    private var hasOverlayPermission = mutableStateOf(false)
    private var isGuidelineRunning = mutableStateOf(false)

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
            launchPoolGuidelineService()
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        hasOverlayPermission.value = Settings.canDrawOverlays(this)

        setContent {
            PoolAimAssistTheme {
                MainDashboardScreen(
                    hasOverlayPermission = hasOverlayPermission.value,
                    isGuidelineRunning = isGuidelineRunning.value,
                    localError = uiErrorMessage.value,
                    onRefreshPermissions = {
                        hasOverlayPermission.value = Settings.canDrawOverlays(this)
                    },
                    onGrantOverlayPermission = { requestOverlayPermission() },
                    onStartPoolGuideline = { startPoolGuidelineService() },
                    onStopPoolGuideline = { stopPoolGuidelineService() }
                )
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

    private fun startPoolGuidelineService() {
        val overlayGranted = Settings.canDrawOverlays(this)
        hasOverlayPermission.value = overlayGranted
        if (!overlayGranted) {
            uiErrorMessage.value = getString(R.string.error_overlay_required)
            requestOverlayPermission()
            return
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            return
        }

        launchPoolGuidelineService()
    }

    private fun launchPoolGuidelineService() {
        try {
            val intent = Intent(this, app.hack.eightballpool.ViewService::class.java)
            ContextCompat.startForegroundService(this, intent)
            isGuidelineRunning.value = true
            uiErrorMessage.value = null
        } catch (e: Exception) {
            uiErrorMessage.value = "Could not start PoolGuideline overlay: ${e.message}"
        }
    }

    private fun stopPoolGuidelineService() {
        stopService(Intent(this, app.hack.eightballpool.ViewService::class.java))
        isGuidelineRunning.value = false
        uiErrorMessage.value = null
    }
}

@Composable
fun MainDashboardScreen(
    hasOverlayPermission: Boolean,
    isGuidelineRunning: Boolean,
    localError: String?,
    onRefreshPermissions: () -> Unit,
    onGrantOverlayPermission: () -> Unit,
    onStartPoolGuideline: () -> Unit,
    onStopPoolGuideline: () -> Unit
) {
    val lifecycleOwner = LocalLifecycleOwner.current

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                onRefreshPermissions()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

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
                            text = "Manual Pool Guideline Overlay",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                // Error Banner
                AnimatedVisibility(visible = !localError.isNullOrBlank()) {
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
                                text = localError.orEmpty(),
                                style = MaterialTheme.typography.bodyMedium,
                                color = Color(0xFFFFD6D6)
                            )
                        }
                    }
                }

                // Status Card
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
                                label = if (isGuidelineRunning) "Guideline: ACTIVE" else "Guideline: IDLE",
                                active = isGuidelineRunning,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }

                // Overlay Permission Button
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

                // Manual PoolGuideline Controls
                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Button(
                        onClick = onStartPoolGuideline,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = EmeraldPrimary,
                            contentColor = Color(0xFF002110)
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .height(54.dp)
                    ) {
                        Icon(Icons.Default.PlayArrow, contentDescription = null)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("START GUIDELINE", style = MaterialTheme.typography.labelLarge)
                    }

                    OutlinedButton(
                        onClick = onStopPoolGuideline,
                        modifier = Modifier
                            .weight(1f)
                            .height(54.dp)
                    ) {
                        Icon(Icons.Default.Stop, contentDescription = null)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("STOP GUIDELINE", style = MaterialTheme.typography.labelLarge)
                    }
                }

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
