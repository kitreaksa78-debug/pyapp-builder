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
import androidx.compose.material.icons.filled.CheckCircle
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
        mutableStateOf(AimAssistSettings(debugMode = true).withAllFeatures(true))
    }
    var showOriginalOnly by remember { mutableStateOf(false) }

    // Optional manual 6-pocket tap calibration right inside the uploaded screenshot tester
    var manualTapMode by remember { mutableStateOf(false) }
    var manualPockets by remember { mutableStateOf<List<Pt>>(emptyList()) }
    var previewBoxSize by remember { mutableStateOf(IntSize.Zero) }

    var renderedOverlayBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var rawDisplayBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var analysisResult by remember { mutableStateOf<FrameAnalysisResult?>(null) }
    var isAnalyzing by remember { mutableStateOf(false) }

    var testReport by remember { mutableStateOf<List<SelfTestReportItem>>(emptyList()) }
    var isRunningTests by remember { mutableStateOf(false) }

    val handleSelectedUri: (Uri?) -> Unit = { uri ->
        if (uri != null) {
            scope.launch {
                uploadError = null
                val loaded = withContext(Dispatchers.IO) {
                    decodeScaledBitmapFromUri(context, uri, maxDim = 1280)
                }
                if (loaded != null) {
                    selectedScene = null
                    customBitmap = loaded
                    customLabel = "Uploaded Image (${loaded.width}x${loaded.height})"
                    manualPockets = emptyList()
                    manualTapMode = false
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

    LaunchedEffect(selectedScene, customBitmap, previewSettings, manualPockets) {
        isAnalyzing = true
        val (cleanBmp, previewBmp, result) = withContext(Dispatchers.Default) {
            val base = customBitmap ?: SamplePoolScenes.renderSceneBitmap(
                selectedScene ?: SampleSceneType.CLASSIC_TEAL
            )
            val scaled = if (base.width > 1280) {
                val ratio = 1280f / base.width
                Bitmap.createScaledBitmap(base, 1280, (base.height * ratio).roundToInt(), true)
            } else {
                base.copy(Bitmap.Config.ARGB_8888, false)
            }

            val buffer = BitmapPixelBuffer(scaled)
            val tableDetector = TableDetector()
            val pocketDetector = SixPocketDetector()
            val ballDetector = BallDetector()
            val ocr = BallOcrRecognizer()
            val trajectoryCalc = TrajectoryCalculator()

            val start = System.currentTimeMillis()
            val table = tableDetector.detect(buffer, smooth = false)
            val manualCal = if (manualPockets.size == 6) {
                SavedPocketCalibration(
                    pockets = manualPockets,
                    screenWidth = scaled.width,
                    screenHeight = scaled.height,
                    tableLeft = table.bounds.left,
                    tableTop = table.bounds.top,
                    tableRight = table.bounds.right,
                    tableBottom = table.bounds.bottom,
                    savedAtMs = System.currentTimeMillis()
                )
            } else {
                null
            }
            val pockets = pocketDetector.detect(
                buffer = buffer,
                table = table,
                manualCalibration = manualCal,
                singleFrameMode = true
            )
            val rawBalls = if (table.isValid) ballDetector.detect(buffer, table) else emptyList()
            val balls = rawBalls.map { ball ->
                if (ball.type == BallType.CUE) ball else ocr.recognizeBall(scaled, ball)
            }
            val traj = trajectoryCalc.calculate(table, pockets, balls)

            val res = FrameAnalysisResult(
                timestampMs = System.currentTimeMillis(),
                frameWidth = scaled.width,
                frameHeight = scaled.height,
                table = table,
                pockets = pockets,
                balls = balls,
                shotGuides = traj.shotGuides,
                cueAimLine = traj.cueAimLine,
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
                            text = customLabel ?: "Upload a screenshot from 8 Ball Pool or select a sample scene below to test table, 6-pocket, ball, OCR, and trajectory detection.",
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
                                manualPockets = emptyList()
                                manualTapMode = false
                                selectedScene = scene
                            },
                            label = { Text(scene.title) },
                            modifier = Modifier.testTag("chip_scene_${scene.name.lowercase()}")
                        )
                    }
                }
            }

            // 3. Live Image Preview + Overlay Toggle + Manual Pocket Tap Fallback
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
                            val nextIdx = manualPockets.size + 1
                            val prompt = if (nextIdx <= 6) {
                                val pid = PocketId.entries[nextIdx - 1]
                                "Tap Pocket $nextIdx/6 (${pid.label}) directly on the image"
                            } else {
                                "Manual 6-pocket calibration applied!"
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
                                            if (manualTapMode && manualPockets.size < 6 &&
                                                previewBoxSize.width > 0 && previewBoxSize.height > 0
                                            ) {
                                                val mappedX = offset.x * (bmp.width.toFloat() / previewBoxSize.width)
                                                val mappedY = offset.y * (bmp.height.toFloat() / previewBoxSize.height)
                                                val nextList = manualPockets + Pt(mappedX, mappedY)
                                                manualPockets = nextList
                                                if (nextList.size == 6) {
                                                    manualTapMode = false
                                                }
                                            }
                                        }
                                    }
                            )
                        }

                        // Overlay layer toggles + Original compare + Calibrate on image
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
                                    selected = manualTapMode || manualPockets.size == 6,
                                    onClick = {
                                        if (manualPockets.size == 6 && !manualTapMode) {
                                            manualPockets = emptyList()
                                        } else {
                                            manualPockets = emptyList()
                                            manualTapMode = !manualTapMode
                                        }
                                    },
                                    leadingIcon = {
                                        Icon(Icons.Default.TouchApp, contentDescription = null, modifier = Modifier.size(16.dp))
                                    },
                                    label = {
                                        Text(
                                            if (manualPockets.size == 6) "Clear Manual Pockets" else "Tap 6 Pockets"
                                        )
                                    }
                                )
                            }
                            item {
                                FilterChip(
                                    selected = previewSettings.autoAim,
                                    onClick = { previewSettings = previewSettings.copy(autoAim = !previewSettings.autoAim) },
                                    label = { Text("Auto Aim") }
                                )
                            }
                            item {
                                FilterChip(
                                    selected = previewSettings.ballDetection,
                                    onClick = { previewSettings = previewSettings.copy(ballDetection = !previewSettings.ballDetection) },
                                    label = { Text("Balls") }
                                )
                            }
                            item {
                                FilterChip(
                                    selected = previewSettings.objectBallPath,
                                    onClick = { previewSettings = previewSettings.copy(objectBallPath = !previewSettings.objectBallPath) },
                                    label = { Text("Obj Path") }
                                )
                            }
                            item {
                                FilterChip(
                                    selected = previewSettings.cushionPrediction,
                                    onClick = { previewSettings = previewSettings.copy(cushionPrediction = !previewSettings.cushionPrediction) },
                                    label = { Text("Cushion") }
                                )
                            }
                        }

                        analysisResult?.let { res ->
                            val verdictPass = (res.table?.isValid == true) && res.pockets.allVerified && res.balls.isNotEmpty()
                            val verdictText = when {
                                verdictPass -> "PASS — Table, 6 Pockets & ${res.balls.size} Balls Verified (${res.shotGuides.count { !it.isBlocked }} clear shots)"
                                res.table?.isValid == true -> "PARTIAL — Table OK, ${res.pockets.statusMessage}, ${res.balls.size} Balls"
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
                        }
                    }
                }
            }

            // 4. Table & Six Pocket Diagnostics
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
                                text = "Table & Six-Pocket Inspection",
                                style = MaterialTheme.typography.titleMedium,
                                color = CyanAccent
                            )
                            val tbl = res.table
                            if (tbl != null && tbl.isValid) {
                                Text(
                                    text = "TABLE VALID (${(tbl.confidence * 100).toInt()}%) | Bounds: [${tbl.bounds.left.toInt()}, ${tbl.bounds.top.toInt()}, ${tbl.bounds.right.toInt()}, ${tbl.bounds.bottom.toInt()}] | Aspect: ${"%.2f".format(tbl.aspectRatio)}",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = EmeraldPrimary
                                )
                            } else {
                                Text(
                                    text = "TABLE REJECTED: ${tbl?.failureReason ?: "Not detected"}",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = CoralDanger
                                )
                            }

                            Text(
                                text = res.pockets.statusMessage,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = if (res.pockets.allVerified) EmeraldPrimary else AmberWarning
                            )

                            res.pockets.pockets.forEach { pocket ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .background(FeltSurfaceVariant, RoundedCornerShape(8.dp))
                                        .padding(horizontal = 10.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "P${pocket.index} ${pocket.id.label}",
                                        style = MaterialTheme.typography.labelMedium,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Text(
                                        text = "${(pocket.confidence * 100).toInt()}%",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = if (pocket.passed) EmeraldPrimary else CoralDanger
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = if (pocket.passed) "PASS" else "FAIL",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = if (pocket.passed) EmeraldPrimary else CoralDanger
                                    )
                                }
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
                                text = "Detected Balls (${res.balls.size}) & Shot Guides (${res.shotGuides.size})",
                                style = MaterialTheme.typography.titleMedium,
                                color = CyanAccent
                            )
                            if (res.balls.isEmpty()) {
                                Text(
                                    text = "No balls detected inside playable table boundaries.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            } else {
                                res.balls.forEach { ball ->
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(14.dp)
                                                .clip(CircleShape)
                                                .background(Color(ball.displayColorArgb))
                                                .border(1.dp, Color.White, CircleShape)
                                        )
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text(
                                            text = "#${ball.id} ${ball.label} (${ball.type.name}, ${ball.colorName}) r=${ball.radius.toInt()}",
                                            style = MaterialTheme.typography.labelMedium
                                        )
                                    }
                                }
                            }

                            res.shotGuides.take(4).forEach { guide ->
                                Text(
                                    text = "Shot: ${guide.targetBall.label} -> P${guide.pocket.index} (${guide.pocket.id.label}) | Cut ${guide.cutAngleDegrees.toInt()}° | ${if (guide.isBlocked) "BLOCKED" else "CLEAR"}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (guide.isBlocked) AmberWarning else EmeraldPrimary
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
    val pd = SixPocketDetector()
    val bd = BallDetector()
    val tc = TrajectoryCalculator()

    val tealBmp = SamplePoolScenes.renderSceneBitmap(SampleSceneType.CLASSIC_TEAL)
    val tealBuf = BitmapPixelBuffer(tealBmp)
    val tealTable = td.detect(tealBuf, smooth = false)
    reports.add(
        SelfTestReportItem(
            "A",
            "Table Visible + Aim Line",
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

    val pAll = pd.detect(tealBuf, tealTable, singleFrameMode = true)
    reports.add(
        SelfTestReportItem(
            "B",
            "All Six Pockets Verified",
            pAll.status == DetectionStatus.VERIFIED && pAll.verifiedCount == 6,
            pAll.statusMessage
        )
    )

    val obsBmp = SamplePoolScenes.renderSceneBitmap(SampleSceneType.OBSTRUCTED_POCKET)
    val obsBuf = BitmapPixelBuffer(obsBmp)
    val obsTable = td.detect(obsBuf, smooth = false)
    val pObs = pd.detect(obsBuf, obsTable, singleFrameMode = true)
    reports.add(
        SelfTestReportItem(
            "B",
            "Obstructed Pocket P3 Fails",
            pObs.status != DetectionStatus.VERIFIED && pObs.pockets.any { !it.passed && it.index == 3 },
            pObs.failureSummary ?: pObs.statusMessage
        )
    )

    val balls = bd.detect(tealBuf, tealTable)
    val hasCue = balls.any { it.type == BallType.CUE }
    val hasEight = balls.any { it.type == BallType.EIGHT }
    val hasSolid = balls.any { it.type == BallType.SOLID }
    val hasStripe = balls.any { it.type == BallType.STRIPE }
    reports.add(
        SelfTestReportItem(
            "C",
            "Cue / Solid / Stripe / 8-Ball",
            hasCue && hasEight && hasSolid && hasStripe,
            "detected=${balls.size} (cue=$hasCue, 8=$hasEight, solid=$hasSolid, stripe=$hasStripe)"
        )
    )

    val v8 = OcrResultValidator.validate(listOf(OcrCandidateText("8", 0.9f)), BallType.EIGHT)
    val vBad = OcrResultValidator.validate(listOf(OcrCandidateText("88", 0.9f)), BallType.SOLID)
    val vNone = OcrResultValidator.validate(emptyList(), BallType.STRIPE)
    reports.add(
        SelfTestReportItem(
            "D",
            "OCR Range 1-15 & Reject Invalid",
            v8.number == 8 && vBad.number == null && vBad.label == "SOLID?" && vNone.label == "STRIPE?",
            "8->${v8.label}, 88->${vBad.label}, empty->${vNone.label}"
        )
    )

    val traj = tc.calculate(tealTable, pAll, balls)
    val topShot = traj.shotGuides.firstOrNull { !it.isBlocked }
    reports.add(
        SelfTestReportItem(
            "E",
            "Ghost-Ball & Cushion Trajectory",
            topShot != null && topShot.cutAngleDegrees in 0f..82f && topShot.cushionBouncePoints.size >= 2,
            topShot?.let { "cut=${it.cutAngleDegrees.toInt()} deg, bounces=${it.cushionBouncePoints.size - 1}" }
                ?: "No valid shot computed"
        )
    )

    val store = CalibrationStore(context)
    val before = store.loadSettings()
    val testSettings = AimAssistSettings().withAllFeatures(false).copy(autoAim = true)
    store.saveSettings(testSettings)
    val restored = store.loadSettings()
    store.saveSettings(before)
    reports.add(
        SelfTestReportItem(
            "F",
            "Settings Save & Restore",
            restored.autoAim && !restored.autoAll && !restored.ballDetection,
            "autoAim=${restored.autoAim}, autoAll=${restored.autoAll}"
        )
    )

    tealBmp.recycle()
    noTableBmp.recycle()
    obsBmp.recycle()
    return reports
}
