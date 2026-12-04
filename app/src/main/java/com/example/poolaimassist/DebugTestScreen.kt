package com.example.poolaimassist

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.example.ui.theme.AmberWarning
import com.example.ui.theme.CoralDanger
import com.example.ui.theme.CyanAccent
import com.example.ui.theme.EmeraldPrimary
import com.example.ui.theme.FeltCardBorder
import com.example.ui.theme.FeltSurface
import com.example.ui.theme.FeltSurfaceVariant
import com.example.ui.theme.ObsidianBg
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.roundToInt

data class SelfTestReportItem(
    val category: String,
    val name: String,
    val passed: Boolean,
    val detail: String
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DebugTestScreen(
    onBack: () -> Unit
) {
    BackHandler(onBack = onBack)

    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var selectedScene by remember { mutableStateOf<SampleSceneType?>(SampleSceneType.CLASSIC_TEAL) }
    var customBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var customLabel by remember { mutableStateOf<String?>(null) }
    var uploadError by remember { mutableStateOf<String?>(null) }

    var previewSettings by remember {
        mutableStateOf(
            AimAssistSettings(
                whiteAimLineMode = true,
                localContactMode = true,
                debugMode = true
            )
        )
    }
    var showOriginalOnly by remember { mutableStateOf(false) }

    // 4-Corner screen calibration mode for uploaded screenshots (defaults to 1600x720 preset for landscape uploads)
    var usePhone1600x720Preset by remember { mutableStateOf(false) }
    var manualTapMode by remember { mutableStateOf(false) }
    var manualCornersList by remember { mutableStateOf<List<Pt>>(emptyList()) }
    var previewBoxSize by remember { mutableStateOf(IntSize.Zero) }

    var renderedOverlayBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var rawDisplayBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var analysisResult by remember { mutableStateOf<FrameAnalysisResult?>(null) }
    var isAnalyzing by remember { mutableStateOf(false) }

    var testReport by remember { mutableStateOf<List<SelfTestReportItem>>(emptyList()) }
    var isRunningTests by remember { mutableStateOf(false) }

    var geminiDiagState by remember { mutableStateOf<DiagnosticReportState>(DiagnosticReportState.Idle) }
    var copiedReportNotice by remember { mutableStateOf(false) }

    val handleSelectedUri: (Uri?) -> Unit = { uri ->
        if (uri != null) {
            scope.launch {
                uploadError = null
                val loaded = withContext(Dispatchers.IO) {
                    decodeScaledBitmapFromUri(context, uri, maxDim = 1600)
                }
                if (loaded != null) {
                    selectedScene = null
                    customBitmap = loaded
                    customLabel = "Uploaded Image (${loaded.width}x${loaded.height})"
                    manualCornersList = emptyList()
                    manualTapMode = false
                    usePhone1600x720Preset = loaded.width > loaded.height
                    showOriginalOnly = false
                } else {
                    uploadError = "Could not decode the selected image. Please choose a valid PNG or JPEG screenshot."
                }
            }
        }
    }

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri -> handleSelectedUri(uri) }

    val filePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri -> handleSelectedUri(uri) }

    LaunchedEffect(selectedScene, customBitmap, previewSettings, manualCornersList, usePhone1600x720Preset) {
        isAnalyzing = true
        val (cleanBmp, previewBmp, result) = withContext(Dispatchers.Default) {
            val base = customBitmap ?: SamplePoolScenes.renderSceneBitmap(
                selectedScene ?: SampleSceneType.CLASSIC_TEAL
            )
            val scaled = if (base.width > 1600) {
                val ratio = 1600f / base.width
                Bitmap.createScaledBitmap(base, 1600, (base.height * ratio).roundToInt(), true)
            } else {
                base.copy(Bitmap.Config.ARGB_8888, false)
            }

            val buffer = BitmapPixelBuffer(scaled)
            val tableDetector = TableDetector()
            val aimLineDetector = AimLineDetector()
            val localContactDetector = LocalContactDetector()
            val trajectoryCalc = TrajectoryCalculator()

            val start = System.currentTimeMillis()
            val activeCorners: TableCorners? = when {
                manualCornersList.size == 4 -> TableCorners(
                    p1TopLeft = manualCornersList[0],
                    p2BottomLeft = manualCornersList[1],
                    p3BottomRight = manualCornersList[2],
                    p4TopRight = manualCornersList[3],
                    referenceWidth = scaled.width,
                    referenceHeight = scaled.height
                )
                usePhone1600x720Preset && scaled.width > scaled.height -> TableCorners.PHONE_1600x720_PRESET
                else -> null
            }

            val table = if (activeCorners != null) {
                tableDetector.buildCalibratedTable(buffer, activeCorners)
            } else {
                tableDetector.detect(buffer, smooth = false)
            }
            val pockets = TablePocketMapper.pocketsFromTable(table)
            val liveAim = if ((previewSettings.whiteAimLineMode || previewSettings.localContactMode) && table.isValid) {
                aimLineDetector.detect(buffer, table, smooth = false)
            } else {
                null
            }
            val contactBall = if (previewSettings.localContactMode && table.isValid && liveAim != null) {
                localContactDetector.findContactAlongRay(
                    buffer = buffer,
                    table = table,
                    rayOrigin = liveAim.cueOrigin,
                    rayDir = liveAim.direction,
                    cueRadius = liveAim.cueRadius,
                    suggestedEndPoint = liveAim.lineEndPoint
                )
            } else {
                null
            }

            val traj = trajectoryCalc.calculateTwoStage(
                table = table,
                pocketsResult = pockets,
                liveAim = liveAim,
                localContactBall = contactBall,
                enableWhiteAimLine = previewSettings.whiteAimLineMode,
                enableLocalContact = previewSettings.localContactMode
            )

            val res = FrameAnalysisResult(
                timestampMs = System.currentTimeMillis(),
                frameWidth = scaled.width,
                frameHeight = scaled.height,
                table = table,
                pockets = pockets,
                contactedBall = contactBall,
                shotGuides = traj.shotGuides,
                cueAimLine = traj.cueAimLine,
                liveAimCushionPath = traj.liveAimCushionPath,
                isLiveAimActive = traj.isLiveAimActive,
                liveAimAngleDeg = traj.liveAimAngleDeg,
                liveAimConfidence = traj.liveAimConfidence,
                localContactDetected = traj.localContactDetected,
                processingTimeMs = System.currentTimeMillis() - start
            )

            val annotated = scaled.copy(Bitmap.Config.ARGB_8888, true)
            val canvas = Canvas(annotated)
            OverlayRenderer.draw(
                canvas = canvas,
                result = res,
                settings = previewSettings
            )
            Triple(scaled, annotated, res)
        }
        rawDisplayBitmap = cleanBmp
        renderedOverlayBitmap = previewBmp
        analysisResult = result
        isAnalyzing = false
    }

    Scaffold(
        containerColor = ObsidianBg,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = "Upload & Verification Lab",
                        style = MaterialTheme.typography.titleMedium
                    )
                },
                navigationIcon = {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.testTag("btn_debug_back")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back"
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = FeltSurface,
                    titleContentColor = MaterialTheme.colorScheme.onSurface
                )
            )
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // 1. Upload Pool Screenshot Card (Top-most for instant testing)
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = FeltSurface),
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, CyanAccent.copy(alpha = 0.6f), RoundedCornerShape(14.dp))
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = "Test Upload Pool Screenshot",
                            style = MaterialTheme.typography.titleMedium,
                            color = CyanAccent
                        )
                        Text(
                            text = customLabel ?: "Upload a screenshot from 8 Ball Pool (e.g. 1600x720) or select a sample scene below to test White Aim Line & Local Contact alignment.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        Row(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Button(
                                onClick = {
                                    photoPickerLauncher.launch(
                                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                    )
                                },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = EmeraldPrimary,
                                    contentColor = Color(0xFF002110)
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("btn_pick_screenshot")
                            ) {
                                Icon(Icons.Default.Image, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("PHOTO PICKER", style = MaterialTheme.typography.labelMedium)
                            }

                            OutlinedButton(
                                onClick = { filePickerLauncher.launch("image/*") },
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("btn_browse_image")
                            ) {
                                Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("BROWSE FILES", style = MaterialTheme.typography.labelMedium)
                            }
                        }

                        if (!uploadError.isNullOrBlank()) {
                            Text(
                                text = uploadError.orEmpty(),
                                style = MaterialTheme.typography.bodyMedium,
                                color = CoralDanger
                            )
                        }
                    }
                }
            }

            // 2. Built-in Sample Scenes Selector
            item {
                Text(
                    text = "Or Test Built-In Sample Scenes",
                    style = MaterialTheme.typography.titleMedium,
                    color = EmeraldPrimary
                )
                Spacer(modifier = Modifier.height(6.dp))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(SampleSceneType.entries) { scene ->
                        FilterChip(
                            selected = selectedScene == scene && customBitmap == null,
                            onClick = {
                                customBitmap = null
                                customLabel = null
                                uploadError = null
                                manualCornersList = emptyList()
                                manualTapMode = false
                                usePhone1600x720Preset = false
                                selectedScene = scene
                            },
                            label = { Text(scene.title) },
                            modifier = Modifier.testTag("chip_scene_${scene.name.lowercase()}")
                        )
                    }
                }
            }

            // 3. Live Image Preview + Overlay Toggle + 4-Corner Screen Calibration
            item {
                val bmp = if (showOriginalOnly) rawDisplayBitmap else renderedOverlayBitmap
                Card(
                    colors = CardDefaults.cardColors(containerColor = FeltSurface),
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, FeltCardBorder, RoundedCornerShape(14.dp))
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (isAnalyzing) {
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        }

                        if (manualTapMode) {
                            val cornerNames = listOf(
                                "P1 (Top-Left)",
                                "P2 (Bottom-Left)",
                                "P3 (Bottom-Right)",
                                "P4 (Top-Right)"
                            )
                            val nextIdx = manualCornersList.size
                            val prompt = if (nextIdx < 4) {
                                "Tap ${nextIdx + 1}/4: ${cornerNames[nextIdx]} directly on the image"
                            } else {
                                "4-Corner calibration applied!"
                            }
                            Text(
                                text = prompt,
                                style = MaterialTheme.typography.labelMedium,
                                color = CyanAccent,
                                fontWeight = FontWeight.Bold
                            )
                        }

                        if (bmp != null) {
                            Image(
                                bitmap = bmp.asImageBitmap(),
                                contentDescription = "Analyzed pool screenshot overlay",
                                contentScale = ContentScale.Fit,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .aspectRatio(bmp.width.toFloat() / maxOf(1, bmp.height))
                                    .clip(RoundedCornerShape(10.dp))
                                    .onSizeChanged { previewBoxSize = it }
                                    .pointerInput(manualTapMode, bmp.width, bmp.height, previewBoxSize) {
                                        detectTapGestures { offset ->
                                            if (manualTapMode && manualCornersList.size < 4 &&
                                                previewBoxSize.width > 0 && previewBoxSize.height > 0
                                            ) {
                                                val mappedX = offset.x * (bmp.width.toFloat() / previewBoxSize.width)
                                                val mappedY = offset.y * (bmp.height.toFloat() / previewBoxSize.height)
                                                val nextList = manualCornersList + Pt(mappedX, mappedY)
                                                manualCornersList = nextList
                                                if (nextList.size == 4) {
                                                    manualTapMode = false
                                                }
                                            }
                                        }
                                    }
                            )
                        }

                        // Overlay layer toggles + Original compare + 4-Corner / 1600x720 preset
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            item {
                                FilterChip(
                                    selected = showOriginalOnly,
                                    onClick = { showOriginalOnly = !showOriginalOnly },
                                    label = { Text("Original") }
                                )
                            }
                            item {
                                FilterChip(
                                    selected = usePhone1600x720Preset && manualCornersList.size < 4,
                                    onClick = {
                                        manualCornersList = emptyList()
                                        manualTapMode = false
                                        usePhone1600x720Preset = !usePhone1600x720Preset
                                    },
                                    label = { Text("1600x720 Screen (P1-P4)") }
                                )
                            }
                            item {
                                FilterChip(
                                    selected = manualTapMode || manualCornersList.size == 4,
                                    onClick = {
                                        if (manualCornersList.size == 4 && !manualTapMode) {
                                            manualCornersList = emptyList()
                                        } else {
                                            manualCornersList = emptyList()
                                            manualTapMode = !manualTapMode
                                        }
                                    },
                                    leadingIcon = {
                                        Icon(Icons.Default.TouchApp, contentDescription = null, modifier = Modifier.size(16.dp))
                                    },
                                    label = {
                                        Text(
                                            if (manualCornersList.size == 4) "Clear 4 Corners" else "Tap 4 Corners"
                                        )
                                    }
                                )
                            }
                            item {
                                FilterChip(
                                    selected = previewSettings.whiteAimLineMode,
                                    onClick = {
                                        previewSettings = previewSettings.copy(
                                            whiteAimLineMode = !previewSettings.whiteAimLineMode
                                        )
                                    },
                                    label = { Text("White Aim Line Mode") }
                                )
                            }
                            item {
                                FilterChip(
                                    selected = previewSettings.localContactMode,
                                    onClick = {
                                        previewSettings = previewSettings.copy(
                                            localContactMode = !previewSettings.localContactMode
                                        )
                                    },
                                    label = { Text("Local Contact Mode") }
                                )
                            }
                        }

                        analysisResult?.let { res ->
                            val verdictPass = (res.table?.isValid == true) && res.isLiveAimActive
                            val liveTag = if (res.isLiveAimActive && res.liveAimAngleDeg != null) {
                                "AIM ${"%.1f".format(res.liveAimAngleDeg)}° (${(res.liveAimCushionPath.size - 1).coerceAtLeast(0)} segs)"
                            } else {
                                "NO WHITE AIM LINE"
                            }
                            val contactTag = if (res.localContactDetected) " | LOCAL CONTACT LOCKED" else " | OPEN CUSHION PATH"
                            val verdictText = when {
                                verdictPass -> "PASS — Table Locked | $liveTag$contactTag"
                                res.table?.isValid == true -> "PARTIAL — Table Locked (${res.table.bounds.width.toInt()}x${res.table.bounds.height.toInt()}), $liveTag"
                                else -> "FAIL — ${res.table?.failureReason ?: "No pool table detected"}"
                            }
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(
                                        color = if (verdictPass) Color(0xFF0A3823) else if (res.table?.isValid == true) Color(0xFF332600) else Color(0xFF331114),
                                        shape = RoundedCornerShape(8.dp)
                                    )
                                    .padding(10.dp)
                            ) {
                                Text(
                                    text = verdictText,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = if (verdictPass) EmeraldPrimary else if (res.table?.isValid == true) AmberWarning else CoralDanger
                                )
                            }
                            Text(
                                text = "Processed in ${res.processingTimeMs} ms | ${res.frameWidth}x${res.frameHeight}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )

                            val rawBmpNow = rawDisplayBitmap
                            val annBmpNow = renderedOverlayBitmap
                            Button(
                                onClick = {
                                    if (rawBmpNow != null && annBmpNow != null &&
                                        !rawBmpNow.isRecycled && !annBmpNow.isRecycled
                                    ) {
                                        val label = customLabel ?: (selectedScene?.title ?: "Debug Preview")
                                        val tel = GeminiScreenDiagnostics.buildTelemetrySummary(res, previewSettings, label)
                                        val loading = DiagnosticReportState.Analyzing(label, tel)
                                        geminiDiagState = loading
                                        copiedReportNotice = false
                                        OverlayServiceStateHolder.updateDiagnosticState(loading)
                                        scope.launch {
                                            val out = GeminiScreenDiagnostics.diagnoseScreen(
                                                context = context,
                                                rawBitmap = rawBmpNow,
                                                annotatedBitmap = annBmpNow,
                                                result = res,
                                                settings = previewSettings,
                                                sourceLabel = label
                                            )
                                            geminiDiagState = out
                                            OverlayServiceStateHolder.updateDiagnosticState(out)
                                        }
                                    }
                                },
                                enabled = rawBmpNow != null && annBmpNow != null && geminiDiagState !is DiagnosticReportState.Analyzing,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = CyanAccent,
                                    contentColor = Color(0xFF001E28)
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("btn_debug_gemini_diagnose")
                            ) {
                                Icon(Icons.Default.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = if (geminiDiagState is DiagnosticReportState.Analyzing) {
                                        "GEMINI កំពុងវិភាគរូបភាព..."
                                    } else {
                                        "GEMINI AI វិភាគរូបនេះ (មើលកំហុស & Copy)"
                                    },
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold
                                )
                            }

                            when (val diag = geminiDiagState) {
                                is DiagnosticReportState.Idle -> Unit
                                is DiagnosticReportState.Analyzing -> {
                                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = CyanAccent)
                                }
                                is DiagnosticReportState.Success -> {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .background(Color(0xFF071B16), RoundedCornerShape(10.dp))
                                            .border(1.dp, CyanAccent, RoundedCornerShape(10.dp))
                                            .padding(12.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Text(
                                            text = "របាយការណ៍ Gemini AI (${diag.modelUsed})",
                                            style = MaterialTheme.typography.titleSmall,
                                            color = CyanAccent
                                        )
                                        Text(
                                            text = diag.reportText,
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = Color(0xFFEAF6F1)
                                        )
                                        Button(
                                            onClick = {
                                                if (GeminiScreenDiagnostics.copyReportToClipboard(context, diag.fullCopyableReport)) {
                                                    copiedReportNotice = true
                                                }
                                            },
                                            colors = ButtonDefaults.buttonColors(
                                                containerColor = EmeraldPrimary,
                                                contentColor = Color(0xFF002110)
                                            ),
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .testTag("btn_debug_copy_report")
                                        ) {
                                            Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text(if (copiedReportNotice) "COPIED REPORT ✓" else "COPY REPORT")
                                        }
                                    }
                                }
                                is DiagnosticReportState.Error -> {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .background(Color(0xFF331114), RoundedCornerShape(10.dp))
                                            .border(1.dp, CoralDanger, RoundedCornerShape(10.dp))
                                            .padding(12.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Text(
                                            text = "App មានបញ្ហាក្នុងការវិភាគ Gemini៖ ${diag.message}",
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = Color(0xFFFFD6D6)
                                        )
                                        OutlinedButton(
                                            onClick = {
                                                if (GeminiScreenDiagnostics.copyReportToClipboard(context, diag.fullCopyableErrorReport)) {
                                                    copiedReportNotice = true
                                                }
                                            },
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .testTag("btn_debug_copy_report")
                                        ) {
                                            Text(if (copiedReportNotice) "COPIED ERROR + TELEMETRY ✓" else "COPY ERROR + TELEMETRY")
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 4. Table & Screen Geometry Diagnostics (no 6-pocket scan status)
            analysisResult?.let { res ->
                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = FeltSurface),
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, FeltCardBorder, RoundedCornerShape(14.dp))
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "Table & Screen Alignment",
                                style = MaterialTheme.typography.titleMedium,
                                color = CyanAccent
                            )
                            val tbl = res.table
                            if (tbl != null && tbl.isValid) {
                                Text(
                                    text = "TABLE LOCKED | Width ${tbl.bounds.width.toInt()}px x Height ${tbl.bounds.height.toInt()}px | Bounds: [${tbl.bounds.left.toInt()}, ${tbl.bounds.top.toInt()}, ${tbl.bounds.right.toInt()}, ${tbl.bounds.bottom.toInt()}]",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = EmeraldPrimary
                                )
                                tbl.corners?.let { c ->
                                    Text(
                                        text = "P1(${c.p1TopLeft.x.toInt()},${c.p1TopLeft.y.toInt()})  P2(${c.p2BottomLeft.x.toInt()},${c.p2BottomLeft.y.toInt()})  P3(${c.p3BottomRight.x.toInt()},${c.p3BottomRight.y.toInt()})  P4(${c.p4TopRight.x.toInt()},${c.p4TopRight.y.toInt()})",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            } else {
                                Text(
                                    text = "TABLE NOT DETECTED: ${tbl?.failureReason ?: "Unknown"}",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = CoralDanger
                                )
                            }
                        }
                    }
                }

                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = FeltSurface),
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, FeltCardBorder, RoundedCornerShape(14.dp))
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = "Stage 1: White Aim Line & Stage 2: Local Contact",
                                style = MaterialTheme.typography.titleMedium,
                                color = CyanAccent
                            )
                            Text(
                                text = if (res.isLiveAimActive) {
                                    "White Aim Line: ACTIVE | Angle ${res.liveAimAngleDeg?.let { "%.1f°".format(it) } ?: "-"} | Segments ${(res.liveAimCushionPath.size - 1).coerceAtLeast(0)} | Conf ${(res.liveAimConfidence * 100).toInt()}%"
                                } else {
                                    "White Aim Line: Not detected inside table bounds."
                                },
                                style = MaterialTheme.typography.labelMedium,
                                color = if (res.isLiveAimActive) EmeraldPrimary else MaterialTheme.colorScheme.onSurfaceVariant
                            )

                            val target = res.contactedBall
                            val guide = res.shotGuides.firstOrNull()
                            if (target != null && guide != null) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(14.dp)
                                            .clip(CircleShape)
                                            .background(Color(target.displayColorArgb))
                                            .border(1.dp, Color.White, CircleShape)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = "Local Contact Ball: (${target.center.x.toInt()}, ${target.center.y.toInt()}) r=${target.radius.toInt()}",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = EmeraldPrimary
                                    )
                                }
                                Text(
                                    text = "Cut ${guide.cutAngleDegrees.toInt()}° -> ${guide.pocketsHitAfterBank?.id?.label ?: "Bank (${guide.objectBallBouncePoints.size - 1} segs)"}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = CyanAccent
                                )
                            } else {
                                Text(
                                    text = "Local Contact: No target ball blocking white aiming path.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }

            // 5. On-Device Automated Verification Suite
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = FeltSurface),
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, FeltCardBorder, RoundedCornerShape(14.dp))
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = "Automated Verification Suite (A-F)",
                            style = MaterialTheme.typography.titleMedium,
                            color = EmeraldPrimary
                        )
                        Button(
                            onClick = {
                                isRunningTests = true
                                scope.launch {
                                    testReport = withContext(Dispatchers.Default) {
                                        runDeterministicSelfTests(context)
                                    }
                                    isRunningTests = false
                                }
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = EmeraldPrimary),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("btn_run_verification_suite")
                        ) {
                            Icon(Icons.Default.PlayArrow, contentDescription = null)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(if (isRunningTests) "RUNNING..." else "RUN VERIFICATION TESTS")
                        }

                        testReport.forEach { item ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(FeltSurfaceVariant, RoundedCornerShape(8.dp))
                                    .padding(10.dp)
                            ) {
                                Icon(
                                    imageVector = if (item.passed) Icons.Default.CheckCircle else Icons.Default.Error,
                                    contentDescription = if (item.passed) "PASS" else "FAIL",
                                    tint = if (item.passed) EmeraldPrimary else CoralDanger,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "[${item.category}] ${item.name}",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        text = item.detail,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Text(
                                    text = if (item.passed) "PASS" else "FAIL",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = if (item.passed) EmeraldPrimary else CoralDanger
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun decodeScaledBitmapFromUri(context: Context, uri: Uri, maxDim: Int): Bitmap? {
    return try {
        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, boundsOpts)
        }
        val rawW = boundsOpts.outWidth
        val rawH = boundsOpts.outHeight
        if (rawW <= 0 || rawH <= 0) return null

        var sampleSize = 1
        while (max(rawW / sampleSize, rawH / sampleSize) > maxDim * 2) {
            sampleSize *= 2
        }

        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = context.contentResolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, decodeOpts)
        } ?: return null

        val maxSide = max(decoded.width, decoded.height)
        if (maxSide > maxDim) {
            val scale = maxDim.toFloat() / maxSide
            val resized = Bitmap.createScaledBitmap(
                decoded,
                max(1, (decoded.width * scale).roundToInt()),
                max(1, (decoded.height * scale).roundToInt()),
                true
            )
            if (resized !== decoded) decoded.recycle()
            resized
        } else {
            decoded
        }
    } catch (_: Exception) {
        null
    }
}

private fun runDeterministicSelfTests(context: Context): List<SelfTestReportItem> {
    val reports = mutableListOf<SelfTestReportItem>()
    val td = TableDetector()
    val aimDetector = AimLineDetector()
    val contactDetector = LocalContactDetector()
    val tc = TrajectoryCalculator()

    val tealBmp = SamplePoolScenes.renderSceneBitmap(SampleSceneType.CLASSIC_TEAL)
    val tealBuf = BitmapPixelBuffer(tealBmp)
    val tealTable = td.detect(tealBuf, smooth = false)
    reports.add(
        SelfTestReportItem(
            "A",
            "Table Visible Detection",
            tealTable.isValid && tealTable.confidence >= 0.5f,
            "valid=${tealTable.isValid}, conf=${(tealTable.confidence * 100).toInt()}%"
        )
    )

    val noTableBmp = SamplePoolScenes.renderSceneBitmap(SampleSceneType.NO_TABLE_HUD)
    val noTable = td.detect(BitmapPixelBuffer(noTableBmp), smooth = false)
    reports.add(
        SelfTestReportItem(
            "A",
            "Reject Lobby Screen",
            !noTable.isValid,
            noTable.failureReason ?: "Rejected=${!noTable.isValid}"
        )
    )

    val presetTable = td.buildCalibratedTable(tealBuf, TableCorners.PHONE_1600x720_PRESET)
    val presetPockets = TablePocketMapper.pocketsFromTable(presetTable)
    reports.add(
        SelfTestReportItem(
            "B",
            "Phone Screen 1600x720 P1-P4 Lock",
            presetTable.isValid && presetPockets.pockets.size == 6,
            "Width=${presetTable.bounds.width.toInt()}px, Pockets=${presetPockets.pockets.size}"
        )
    )

    val pAll = TablePocketMapper.pocketsFromTable(tealTable)
    val liveAim = aimDetector.detect(tealBuf, tealTable, smooth = false)
    reports.add(
        SelfTestReportItem(
            "C",
            "Stage 1: White Aim Line (Hough+PCA)",
            liveAim != null && liveAim.confidence >= 0.45f,
            liveAim?.let { "angle=${"%.1f".format(it.angleDeg)}°, len=${it.lineLengthPx.toInt()}px" }
                ?: "No white aim line detected"
        )
    )

    val contactBall = if (liveAim != null) {
        contactDetector.findContactAlongRay(
            buffer = tealBuf,
            table = tealTable,
            rayOrigin = liveAim.cueOrigin,
            rayDir = liveAim.direction,
            cueRadius = liveAim.cueRadius,
            suggestedEndPoint = liveAim.lineEndPoint
        )
    } else {
        null
    }
    reports.add(
        SelfTestReportItem(
            "D",
            "Stage 2: Local Contact Zone Detection",
            contactBall != null,
            contactBall?.let { "target=(${it.center.x.toInt()},${it.center.y.toInt()}) r=${it.radius.toInt()}" }
                ?: "No local contact ball found"
        )
    )

    val traj = tc.calculateTwoStage(tealTable, pAll, liveAim, contactBall)
    val topShot = traj.shotGuides.firstOrNull()
    reports.add(
        SelfTestReportItem(
            "E",
            "Ghost-Ball & Bank Trajectory",
            traj.isLiveAimActive && topShot != null && topShot.objectBallBouncePoints.size >= 2,
            topShot?.let { "cut=${it.cutAngleDegrees.toInt()}°, objSegs=${it.objectBallBouncePoints.size - 1}" }
                ?: "No trajectory computed"
        )
    )

    val store = CalibrationStore(context)
    val before = store.loadSettings()
    val testSettings = AimAssistSettings(whiteAimLineMode = true, localContactMode = false)
    store.saveSettings(testSettings)
    val restored = store.loadSettings()
    store.saveSettings(before)
    reports.add(
        SelfTestReportItem(
            "F",
            "Two-Mode Settings Save & Restore",
            restored.whiteAimLineMode && !restored.localContactMode,
            "whiteAim=${restored.whiteAimLineMode}, localContact=${restored.localContactMode}"
        )
    )

    tealBmp.recycle()
    noTableBmp.recycle()
    return reports
}
