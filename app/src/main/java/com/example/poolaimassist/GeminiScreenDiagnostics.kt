package com.example.poolaimassist

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.util.Base64
import android.util.Log
import com.google.firebase.Firebase
import com.google.firebase.FirebaseApp
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.GenerativeBackend
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToInt

sealed class DiagnosticReportState {
    data object Idle : DiagnosticReportState()

    data class Analyzing(
        val sourceLabel: String,
        val telemetrySummary: String
    ) : DiagnosticReportState()

    data class Success(
        val sourceLabel: String,
        val timestampMs: Long,
        val reportText: String,
        val telemetrySummary: String,
        val modelUsed: String
    ) : DiagnosticReportState() {
        val fullCopyableReport: String
            get() = buildString {
                appendLine(reportText.trim())
                appendLine()
                appendLine("--- TELEMETRY ($modelUsed) ---")
                append(telemetrySummary.trim())
            }
    }

    data class Error(
        val sourceLabel: String,
        val message: String,
        val telemetrySummary: String
    ) : DiagnosticReportState() {
        val fullCopyableErrorReport: String
            get() = buildString {
                appendLine("App មានបញ្ហាក្នុងការវិភាគ Gemini៖")
                appendLine("មកពី៖ $message")
                appendLine()
                appendLine("--- TELEMETRY ---")
                append(telemetrySummary.trim())
            }
    }
}

private class DirectApiTransientException(val httpCode: Int, message: String) : Exception(message)
private class DirectApiFatalException(val httpCode: Int, message: String) : Exception(message)

object GeminiScreenDiagnostics {
    private const val TAG = "GeminiScreenDiag"
    private const val PRIMARY_FIREBASE_MODEL = "gemini-4-hydrogen"
    private const val FALLBACK_FIREBASE_MODEL = "gemini-3.5-flash-lite"
    internal const val PRIMARY_DIRECT_MODEL = "gemini-3.5-flash-lite"
    internal const val FALLBACK_DIRECT_MODEL = "gemini-4-hydrogen"
    private const val PRIMARY_TIMEOUT_MS = 25_000L
    private const val FALLBACK_TIMEOUT_MS = 35_000L
    private const val MAX_IMAGE_DIM = 1024

    private val primaryModel: GenerativeModel by lazy {
        Firebase.ai(backend = GenerativeBackend.googleAI()).generativeModel(
            modelName = PRIMARY_FIREBASE_MODEL,
            generationConfig = generationConfig {
                temperature = 0.2f
                thinkingConfig = thinkingConfig {
                    thinkingLevel = ThinkingLevel.LOW
                }
            }
        )
    }

    private val fallbackModel: GenerativeModel by lazy {
        Firebase.ai(backend = GenerativeBackend.googleAI()).generativeModel(
            modelName = FALLBACK_FIREBASE_MODEL,
            generationConfig = generationConfig {
                temperature = 0.2f
                thinkingConfig = thinkingConfig {
                    thinkingLevel = ThinkingLevel.MINIMAL
                }
            }
        )
    }

    fun copyReportToClipboard(context: Context, text: String): Boolean {
        return try {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                ?: return false
            cm.setPrimaryClip(ClipData.newPlainText("PoolAimAssist_Gemini_Report", text))
            true
        } catch (e: Exception) {
            Log.e(TAG, "Clipboard copy failed", e)
            false
        }
    }

    fun scaleForVision(source: Bitmap, maxDim: Int = MAX_IMAGE_DIM): Bitmap {
        val w = source.width.coerceAtLeast(1)
        val h = source.height.coerceAtLeast(1)
        val maxSide = max(w, h)
        return if (maxSide <= maxDim) {
            source.copy(Bitmap.Config.ARGB_8888, false)
        } else {
            val scale = maxDim.toFloat() / maxSide.toFloat()
            val nw = (w * scale).roundToInt().coerceAtLeast(1)
            val nh = (h * scale).roundToInt().coerceAtLeast(1)
            Bitmap.createScaledBitmap(source, nw, nh, true)
        }
    }

    fun renderAnnotatedBitmap(
        rawBitmap: Bitmap,
        result: FrameAnalysisResult?,
        settings: AimAssistSettings,
        maxDim: Int = MAX_IMAGE_DIM
    ): Bitmap {
        val scaledRaw = scaleForVision(rawBitmap, maxDim)
        if (result == null || result.frameWidth <= 0 || result.frameHeight <= 0) {
            return scaledRaw
        }
        val annotated = scaledRaw.copy(Bitmap.Config.ARGB_8888, true)
        val canvas = Canvas(annotated)
        val sx = annotated.width.toFloat() / result.frameWidth.toFloat()
        val sy = annotated.height.toFloat() / result.frameHeight.toFloat()
        OverlayRenderer.draw(
            canvas = canvas,
            result = result,
            settings = settings,
            scaleX = sx,
            scaleY = sy,
            displayWidth = annotated.width.toFloat(),
            displayHeight = annotated.height.toFloat()
        )
        scaledRaw.recycle()
        return annotated
    }

    fun buildTelemetrySummary(
        result: FrameAnalysisResult?,
        settings: AimAssistSettings,
        sourceLabel: String
    ): String {
        val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
        if (result == null) {
            return "Time=$timeFmt | Source=$sourceLabel | No FrameAnalysisResult yet."
        }
        val sb = StringBuilder()
        sb.appendLine("Time=$timeFmt | Source=$sourceLabel | Frame=${result.frameWidth}x${result.frameHeight} | Process=${result.processingTimeMs}ms")
        sb.appendLine("CircleIDs: cue=#${result.cueCircleId} ghost=#${result.ghostCircleId} target=#${result.targetCircleId}")
        sb.appendLine("Modes: WhiteAim=${settings.whiteAimLineMode}, LocalContact=${settings.localContactMode}, Calib=${settings.calibrationMode}")
        val tbl = result.table
        if (tbl != null && tbl.isValid) {
            sb.appendLine(
                "Table: LOCKED bounds=[L=${tbl.bounds.left.toInt()}, T=${tbl.bounds.top.toInt()}, R=${tbl.bounds.right.toInt()}, B=${tbl.bounds.bottom.toInt()}] " +
                    "size=${tbl.bounds.width.toInt()}x${tbl.bounds.height.toInt()} inset=${"%.1f".format(tbl.cushionInsetPx)}px conf=${(tbl.confidence * 100).toInt()}%"
            )
            tbl.corners?.let { c ->
                sb.appendLine(
                    "Corners: P1(${c.p1TopLeft.x.toInt()},${c.p1TopLeft.y.toInt()}) P2(${c.p2BottomLeft.x.toInt()},${c.p2BottomLeft.y.toInt()}) " +
                        "P3(${c.p3BottomRight.x.toInt()},${c.p3BottomRight.y.toInt()}) P4(${c.p4TopRight.x.toInt()},${c.p4TopRight.y.toInt()})"
                )
            }
        } else {
            sb.appendLine("Table: INVALID (${tbl?.failureReason ?: "null"})")
        }

        if (result.pockets.pockets.isNotEmpty()) {
            val pocketStr = result.pockets.pockets.joinToString(", ") {
                "${it.id.label}(${it.center.x.toInt()},${it.center.y.toInt()},r=${it.radius.toInt()})"
            }
            sb.appendLine("Pockets(${result.pockets.pockets.size}): $pocketStr")
        }

        if (result.isLiveAimActive) {
            val pathStr = result.liveAimCushionPath.joinToString("->") { "(${it.x.toInt()},${it.y.toInt()})" }
            sb.appendLine(
                "Stage1_Aim: ACTIVE TrackId=#${result.aimTrackId} Angle=${result.liveAimAngleDeg?.let { "%.2f".format(it) } ?: "?"}° " +
                    "Conf=${(result.liveAimConfidence * 100).toInt()}% Path=[$pathStr]"
            )
        } else {
            sb.appendLine("Stage1_Aim: INACTIVE (no white aim line locked)")
        }

        val target = result.contactedBall
        val guide = result.shotGuides.firstOrNull()
        if (result.localContactDetected && target != null && guide != null) {
            val objPathStr = guide.objectBallBouncePoints.joinToString("->") { "(${it.x.toInt()},${it.y.toInt()})" }
            val cueDeflectStr = guide.cushionBouncePoints.joinToString("->") { "(${it.x.toInt()},${it.y.toInt()})" }
            sb.appendLine(
                "Stage2_Contact: HIT target=(${target.center.x.toInt()},${target.center.y.toInt()},r=${"%.1f".format(target.radius)}) " +
                    "ghost=(${guide.ghostBallCenter.x.toInt()},${guide.ghostBallCenter.y.toInt()}) " +
                    "firstContact=(${guide.firstContactPoint.x.toInt()},${guide.firstContactPoint.y.toInt()}) " +
                    "cut=${"%.1f".format(guide.cutAngleDegrees)}° targetPocket=${guide.pocketsHitAfterBank?.id?.label ?: "Bank/None"}"
            )
            sb.appendLine("ObjectPath: [$objPathStr] | CueDeflect: [$cueDeflectStr]")
        } else {
            sb.appendLine("Stage2_Contact: OPEN (no target ball locked along ray)")
        }
        return sb.toString().trim()
    }

    suspend fun diagnoseScreen(
        context: Context,
        rawBitmap: Bitmap,
        annotatedBitmap: Bitmap,
        result: FrameAnalysisResult?,
        settings: AimAssistSettings,
        sourceLabel: String
    ): DiagnosticReportState {
        val telemetrySummary = buildTelemetrySummary(result, settings, sourceLabel)
        val userApiKey = CalibrationStore(context).loadUserGeminiApiKey()

        val scaledRaw = withContext(Dispatchers.Default) { scaleForVision(rawBitmap) }
        val scaledAnnotated = withContext(Dispatchers.Default) { scaleForVision(annotatedBitmap) }

        return try {
            val promptText = buildDiagnosticPrompt(telemetrySummary)

            val (responseText, modelUsed) = if (userApiKey.isNotEmpty()) {
                diagnoseViaUserApiKey(
                    apiKey = userApiKey,
                    rawBitmap = scaledRaw,
                    annotatedBitmap = scaledAnnotated,
                    promptText = promptText
                )
            } else {
                diagnoseViaFirebaseAiLogic(
                    context = context,
                    rawBitmap = scaledRaw,
                    annotatedBitmap = scaledAnnotated,
                    promptText = promptText
                )
            }

            if (responseText.isBlank()) {
                DiagnosticReportState.Error(
                    sourceLabel = sourceLabel,
                    message = "Gemini មិនបានត្រឡប់លទ្ធផលជាអក្សរទេ (Empty response)។",
                    telemetrySummary = telemetrySummary
                )
            } else {
                DiagnosticReportState.Success(
                    sourceLabel = sourceLabel,
                    timestampMs = System.currentTimeMillis(),
                    reportText = responseText,
                    telemetrySummary = telemetrySummary,
                    modelUsed = modelUsed
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Gemini screen diagnosis failed", e)
            DiagnosticReportState.Error(
                sourceLabel = sourceLabel,
                message = formatReadableError(e, usedCustomKey = userApiKey.isNotEmpty()),
                telemetrySummary = telemetrySummary
            )
        } finally {
            if (scaledRaw !== rawBitmap && !scaledRaw.isRecycled) {
                scaledRaw.recycle()
            }
            if (scaledAnnotated !== annotatedBitmap && !scaledAnnotated.isRecycled) {
                scaledAnnotated.recycle()
            }
        }
    }

    private suspend fun diagnoseViaFirebaseAiLogic(
        context: Context,
        rawBitmap: Bitmap,
        annotatedBitmap: Bitmap,
        promptText: String
    ): Pair<String, String> {
        if (FirebaseApp.getApps(context).isEmpty()) {
            FirebaseApp.initializeApp(context)
        }

        val inputContent = content {
            image(rawBitmap)
            image(annotatedBitmap)
            text(promptText)
        }

        var modelUsed = PRIMARY_FIREBASE_MODEL
        val text = try {
            val resp = withTimeout(PRIMARY_TIMEOUT_MS) {
                primaryModel.generateContent(inputContent)
            }
            resp.text?.trim().orEmpty()
        } catch (e: CancellationException) {
            throw e
        } catch (primaryErr: Exception) {
            if (isTransientFallbackEligible(primaryErr)) {
                Log.w(TAG, "Primary Firebase AI model transient failure, trying fallback $FALLBACK_FIREBASE_MODEL", primaryErr)
                modelUsed = FALLBACK_FIREBASE_MODEL
                val resp = withTimeout(FALLBACK_TIMEOUT_MS) {
                    fallbackModel.generateContent(inputContent)
                }
                resp.text?.trim().orEmpty()
            } else {
                throw primaryErr
            }
        }
        return text to modelUsed
    }

    private suspend fun diagnoseViaUserApiKey(
        apiKey: String,
        rawBitmap: Bitmap,
        annotatedBitmap: Bitmap,
        promptText: String
    ): Pair<String, String> {
        val rawB64 = withContext(Dispatchers.Default) { bitmapToJpegBase64(rawBitmap) }
        val annB64 = withContext(Dispatchers.Default) { bitmapToJpegBase64(annotatedBitmap) }

        return try {
            val text = withTimeout(PRIMARY_TIMEOUT_MS) {
                callDirectGeminiRest(
                    model = PRIMARY_DIRECT_MODEL,
                    apiKey = apiKey,
                    rawBase64 = rawB64,
                    annotatedBase64 = annB64,
                    promptText = promptText,
                    timeoutMs = PRIMARY_TIMEOUT_MS.toInt()
                )
            }
            text to "$PRIMARY_DIRECT_MODEL (App Key)"
        } catch (e: CancellationException) {
            throw e
        } catch (primaryErr: Exception) {
            if (isDirectFallbackEligible(primaryErr)) {
                Log.w(TAG, "Direct REST primary error, trying fallback $FALLBACK_DIRECT_MODEL", primaryErr)
                val text = withTimeout(FALLBACK_TIMEOUT_MS) {
                    callDirectGeminiRest(
                        model = FALLBACK_DIRECT_MODEL,
                        apiKey = apiKey,
                        rawBase64 = rawB64,
                        annotatedBase64 = annB64,
                        promptText = promptText,
                        timeoutMs = FALLBACK_TIMEOUT_MS.toInt()
                    )
                }
                text to "$FALLBACK_DIRECT_MODEL (App Key)"
            } else {
                throw primaryErr
            }
        }
    }

    private suspend fun callDirectGeminiRest(
        model: String,
        apiKey: String,
        rawBase64: String,
        annotatedBase64: String,
        promptText: String,
        timeoutMs: Int
    ): String = withContext(Dispatchers.IO) {
        val url = URL("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent")
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = timeoutMs
            readTimeout = timeoutMs
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            setRequestProperty("x-goog-api-key", apiKey)
        }

        try {
            val payload = JSONObject().apply {
                put("contents", JSONArray().apply {
                    put(JSONObject().apply {
                        put("parts", JSONArray().apply {
                            put(JSONObject().apply {
                                put("inlineData", JSONObject().apply {
                                    put("mimeType", "image/jpeg")
                                    put("data", rawBase64)
                                })
                            })
                            put(JSONObject().apply {
                                put("inlineData", JSONObject().apply {
                                    put("mimeType", "image/jpeg")
                                    put("data", annotatedBase64)
                                })
                            })
                            put(JSONObject().apply {
                                put("text", promptText)
                            })
                        })
                    })
                })
                put("generationConfig", JSONObject().apply {
                    put("temperature", 0.2)
                    if (model == FALLBACK_DIRECT_MODEL) {
                        put("thinkingConfig", JSONObject().apply {
                            put("thinkingLevel", "LOW")
                        })
                    }
                })
            }.toString()

            conn.outputStream.use { os ->
                os.write(payload.toByteArray(Charsets.UTF_8))
            }

            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()

            if (code !in 200..299) {
                val errMsg = runCatching {
                    JSONObject(body).optJSONObject("error")?.optString("message").orEmpty()
                }.getOrDefault("").ifBlank { "HTTP $code: $body" }
                if (code == 429 || code == 503 || code == 504 || code == 408) {
                    throw DirectApiTransientException(code, errMsg)
                } else {
                    throw DirectApiFatalException(code, errMsg)
                }
            }

            parseGeminiRestResponseText(body)
        } finally {
            conn.disconnect()
        }
    }

    internal fun parseGeminiRestResponseText(jsonBody: String): String {
        val root = JSONObject(jsonBody)
        val candidates = root.optJSONArray("candidates") ?: return ""
        if (candidates.length() == 0) return ""
        val parts = candidates.optJSONObject(0)
            ?.optJSONObject("content")
            ?.optJSONArray("parts") ?: return ""
        val sb = StringBuilder()
        for (i in 0 until parts.length()) {
            val txt = parts.optJSONObject(i)?.optString("text").orEmpty()
            if (txt.isNotEmpty()) sb.append(txt)
        }
        return sb.toString().trim()
    }

    private fun bitmapToJpegBase64(bitmap: Bitmap): String {
        val baos = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, 85, baos)
        return Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)
    }

    private fun isTransientFallbackEligible(e: Throwable): Boolean {
        if (e is TimeoutCancellationException ||
            e is RequestTimeoutException ||
            e is QuotaExceededException ||
            e is DirectApiTransientException
        ) {
            return true
        }
        if (e is ServerException) {
            val msg = e.message.orEmpty()
            return msg.contains("429") || msg.contains("503") || msg.contains("504") ||
                msg.contains("overloaded", ignoreCase = true) ||
                msg.contains("unavailable", ignoreCase = true) ||
                msg.contains("timeout", ignoreCase = true)
        }
        return false
    }

    private fun isDirectFallbackEligible(e: Throwable): Boolean {
        if (isTransientFallbackEligible(e)) return true
        if (e is DirectApiFatalException && (e.httpCode == 400 || e.httpCode == 404)) {
            val msg = e.message.orEmpty().lowercase()
            return "no longer available" in msg ||
                "not found" in msg ||
                "not supported" in msg ||
                "deprecated" in msg
        }
        return false
    }

    private fun formatReadableError(e: Exception, usedCustomKey: Boolean): String {
        val raw = e.message ?: e::class.java.simpleName
        return when {
            !usedCustomKey && (raw.contains("403") || raw.contains("AppCheck", ignoreCase = true)) ->
                "Firebase App Check ត្រូវបានបដិសេធ (403) — ប្រសិនបើអ្នកបាន build APK ពី ZIP ខាងក្រៅ សូមបញ្ចូល Gemini API Key របស់អ្នកផ្ទាល់នៅក្នុងទំព័រដើមរបស់ App ដើម្បីប្រើដោយផ្ទាល់។ ($raw)"
            usedCustomKey && e is DirectApiFatalException && (e.httpCode == 400 || e.httpCode == 401 || e.httpCode == 403) ->
                "Gemini API Key មិនត្រឹមត្រូវ ឬគ្មានសិទ្ធិ (${e.httpCode}): $raw"
            e is TimeoutCancellationException || e is RequestTimeoutException ->
                "ការតភ្ជាប់ Gemini យូរពេក (Timeout) — សូមពិនិត្យអ៊ីនធឺណិត ហើយសាកម្តងទៀត។"
            e is QuotaExceededException || (e is DirectApiTransientException && e.httpCode == 429) ->
                "លើសកម្រិត Quota របស់ Gemini ជាបណ្តោះអាសន្ន ($raw)"
            else -> raw
        }
    }

    private fun buildDiagnosticPrompt(telemetrySummary: String): String = """
        អ្នកជាអ្នកជំនាញវិភាគ computer vision សម្រាប់កម្មវិធី Pool Aim Assist ក្នុងហ្គេម 8 Ball Pool។
        ខ្ញុំបានបញ្ជូនរូបភាព ២ សន្លឹកមកអ្នក៖
        - រូបភាពទី ១៖ អេក្រង់ហ្គេម 8 Ball Pool ដើម (គ្មានគំនូស overlay របស់ app ទេ)។
        - រូបភាពទី ២៖ អេក្រង់ហ្គេមដដែល ដែលមានគំនូស overlay របស់ app គូរពីលើ (រង្វង់ពណ៌ខៀវខ្ចី 6 នៅរន្ធតុ, បន្ទាត់តម្រង់ពណ៌ស, រង្វង់សខ្មោច ghost ball, រង្វង់លឿងលើបាល់គោលដៅ, និងគន្លងលឿង/ខៀវរបស់បាល់គោលដៅ)។

        ទិន្នន័យតេឡេម៉ែត្រពី app៖
        $telemetrySummary

        ភារកិច្ចរបស់អ្នក៖
        ប្រៀបធៀបរូបភាពទី ១ (ហ្គេមពិត) ជាមួយរូបភាពទី ២ (គំនូស app) និងទិន្នន័យតេឡេម៉ែត្រ ដើម្បីរកឱ្យឃើញកំហុសទាំងអស់ដែលធ្វើឱ្យបង្ហាញគន្លងបាញ់មិនត្រូវ ឬរន្ធតុ/បាល់ខុសទីតាំង។
        សូមសរសេររបាយការណ៍ជាភាសាខ្មែរច្បាស់ៗ ខ្លីល្មម អាច copy ផ្ញើទៅអ្នកអភិវឌ្ឍន៍បានភ្លាមៗ ដោយប្រើទម្រង់ដូចខាងក្រោម៖

        App មានបញ្ហា៖ [ប្រាប់បញ្ហាសំខាន់បំផុត ឬសរសេរថា "គ្មានបញ្ហាធំ — គន្លងត្រូវគ្នាល្អ" ប្រសិនបើត្រូវ 100%]
        មកពី៖ [ពន្យល់មូលហេតុបច្ចេកទេសពិតប្រាកដដែលមើលឃើញក្នុងរូប ឧ. កែងតុ ឬរន្ធខៀវ 6 ខុសទីតាំង X px, បន្ទាត់សរ app លោតខុសមុំពីបន្ទាត់សរហ្គេម, ចាប់បាល់គោលដៅច្រឡំគ្រាប់, ghost ball មិនត្រួតលើរង្វង់សហ្គេម, cut angle ឬគន្លងបាល់គោលដៅលោតខុសទិស ។ល។]

        ការត្រួតពិនិត្យលម្អិត៖
        1. តុ និង រន្ធទាំង ៦៖ [ត្រូវ ឬ ខុសយ៉ាងម៉េច?]
        2. បន្ទាត់តម្រង់ពណ៌ស (White Aim Line)៖ [ត្រួតស៊ី ឬ ខុសមុំ/ចំណុចចាប់ផ្តើមពីបន្ទាត់ហ្គេម?]
        3. បាល់គោលដៅ និង រង្វង់សខ្មោច (Contact & Ghost Ball)៖ [ចាប់ត្រូវគ្រាប់បាល់ ឬ ច្រឡំគ្រាប់/ខុសទីតាំង?]
        4. គន្លងបាញ់ (Yellow/Blue Trajectory)៖ [ទិសដៅបាល់គោលដៅ និង ការផ្លាតបាល់ស ត្រូវ ឬ ខុស?]
        5. ចំណុចគួរកែប្រែក្នុងកូដ៖ [បញ្ជាក់ 1-2 ចំណុចជាក់លាក់]

        ចំណាំ៖ កុំស្មានទិន្នន័យបើមើលមិនច្បាស់ សូមប្រាប់ត្រង់ៗនូវអ្វីដែលឃើញក្នុងរូបភាពទាំង ២។
    """.trimIndent()
}
