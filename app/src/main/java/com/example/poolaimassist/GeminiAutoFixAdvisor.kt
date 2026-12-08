package com.example.poolaimassist

import android.content.Context
import android.graphics.Bitmap
import android.util.Base64
import com.google.firebase.Firebase
import com.google.firebase.FirebaseApp
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.GenerativeBackend
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Asynchronous Gemini Cloud AI full-pipeline auto-fix advisor (`gemini-3.8-flash`).
 *
 * Inspects the live screenshot across Aim Line, Target Ball Contact, Ghost Ball, and
 * Open/Hit classification, and returns a [GeminiFixVerdict] with override authority:
 * - Can correct subtle aim-line angle drift (`correctedAimAngleDeg`)
 * - Can supply or refine the contacted object ball (`contactedBall`)
 * - Can veto false-positive hits on empty felt/cushion rings (`vetoFalseHit = true`)
 */
class GeminiAutoFixAdvisor(private val context: Context) {

    data class GeminiFixVerdict(
        val aimTrackId: Long,
        val sourceAimAngleDeg: Float,
        val cueOrigin: Pt,
        val correctedAimAngleDeg: Float?,
        val hit: Boolean,
        val contactedBall: Ball?,
        val vetoFalseHit: Boolean,
        val confidence: Float,
        val updatedAtMs: Long
    )

    private val calibrationStore = CalibrationStore(context)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var inFlight = false

    @Volatile
    private var lastRequestMs = 0L

    @Volatile
    private var cachedVerdict: GeminiFixVerdict? = null

    @Volatile
    var lastStatus: String = "Idle"
        private set

    private val firebaseModel: GenerativeModel? by lazy {
        runCatching {
            if (FirebaseApp.getApps(context).isEmpty()) {
                FirebaseApp.initializeApp(context)
            }
            Firebase.ai(backend = GenerativeBackend.googleAI()).generativeModel(
                modelName = MODEL_NAME,
                generationConfig = generationConfig {
                    responseMimeType = "application/json"
                    temperature = 0.1f
                }
            )
        }.getOrNull()
    }

    fun reset() {
        cachedVerdict = null
        lastRequestMs = 0L
        lastStatus = "Idle"
    }

    fun getCachedOrRequest(
        bitmap: Bitmap,
        table: DetectedTable,
        liveAim: DetectedAimLine,
        localBall: Ball?,
        nowMs: Long
    ): GeminiFixVerdict? {
        val current = cachedVerdict?.takeIf { fix ->
            fix.aimTrackId == liveAim.aimTrackId &&
                (nowMs - fix.updatedAtMs) <= CACHE_TTL_MS &&
                fix.cueOrigin.distanceTo(liveAim.cueOrigin) <= liveAim.cueRadius * 0.8f &&
                abs(fix.sourceAimAngleDeg - liveAim.angleDeg).let { min(it, 360f - it) } <= 1.8f
        }

        if (!inFlight && (nowMs - lastRequestMs) >= REQUEST_COOLDOWN_MS && !bitmap.isRecycled) {
            val apiKey = calibrationStore.loadGeminiApiKey()
            val useDirectRest = apiKey.isNotBlank()
            val activeFirebaseModel = if (!useDirectRest) firebaseModel else null

            if (!useDirectRest && activeFirebaseModel == null) {
                lastStatus = "Add Gemini API Key"
                return current
            }

            inFlight = true
            lastRequestMs = nowMs

            val copyBmp = createCompactCopy(bitmap, maxWidth = 800)
            val origW = bitmap.width
            val origH = bitmap.height
            val aimSnapshot = liveAim
            val tableSnapshot = table
            val localSnapshot = localBall

            scope.launch {
                try {
                    if (copyBmp == null) return@launch
                    val bounds = tableSnapshot.bounds
                    val localInfo = if (localSnapshot != null) {
                        "Local detector currently thinks there is a ball hit at (${localSnapshot.center.x.roundToInt()}, ${localSnapshot.center.y.roundToInt()})."
                    } else {
                        "Local detector currently thinks the shot is OPEN (no ball hit)."
                    }
                    val prompt = buildString {
                        append("You are the Auto-Fix Supervisor for an 8 Ball Pool aim assist app (${origW}x${origH}). ")
                        append("Table felt bounds in original pixels: left=${bounds.left.roundToInt()}, ")
                        append("top=${bounds.top.roundToInt()}, right=${bounds.right.roundToInt()}, bottom=${bounds.bottom.roundToInt()}. ")
                        append("Detected white cue ball: (${aimSnapshot.cueOrigin.x.roundToInt()}, ${aimSnapshot.cueOrigin.y.roundToInt()}), ")
                        append("radius ~${aimSnapshot.cueRadius.roundToInt()}px, detected aim angle=${"%.2f".format(aimSnapshot.angleDeg)} deg. ")
                        append("$localInfo ")
                        append("Inspect the game's white aiming line, hollow white ghost-ball circle, and any object ball along it: ")
                        append("1) If the detected aim angle is slightly off from the game's white aiming line, set correctedAimAngleDeg (0..360), else null. ")
                        append("2) CRITICAL: On an open cushion shot, the game STILL draws a hollow white circle at the cushion; that is NOT a ball -> hit:false. ")
                        append("3) Return hit:true ONLY if a real solid, striped, or black 8-ball is physically touching the white ghost-ball circle along this line, with its center (targetX, targetY) and radius (targetRadius). ")
                        append("Return strict JSON: {\"correctedAimAngleDeg\":<float or null>,\"hit\":<bool>,\"targetX\":<float>,\"targetY\":<float>,\"targetRadius\":<float>,\"confidence\":<0..1>}.")
                    }

                    val text = if (useDirectRest) {
                        callGeminiRestApi(apiKey, copyBmp, prompt)
                    } else {
                        val response = activeFirebaseModel!!.generateContent(
                            content {
                                image(copyBmp)
                                text(prompt)
                            }
                        )
                        response.text?.trim().orEmpty()
                    }

                    val parsed = parseVerdictJson(text, aimSnapshot, tableSnapshot)
                    if (parsed != null) {
                        cachedVerdict = parsed
                        lastStatus = when {
                            parsed.vetoFalseHit -> "Gemini VETO"
                            parsed.hit -> "Gemini HIT"
                            else -> "Gemini OPEN"
                        }
                    }
                } catch (e: Exception) {
                    lastStatus = "Gemini Err: ${e.message?.take(28) ?: "network"}"
                } finally {
                    if (copyBmp != null && !copyBmp.isRecycled) {
                        copyBmp.recycle()
                    }
                    inFlight = false
                }
            }
        }

        return current
    }

    fun applyAimAngleOverride(aim: DetectedAimLine, verdict: GeminiFixVerdict?): DetectedAimLine {
        val correctedDeg = verdict?.correctedAimAngleDeg ?: return aim
        if (verdict.confidence < 0.80f) return aim
        val diff = abs(correctedDeg - aim.angleDeg).let { min(it, 360f - it) }
        if (diff !in 0.35f..4.0f) return aim
        val rad = correctedDeg * PI / 180.0
        val dir = Pt(cos(rad).toFloat(), sin(rad).toFloat()).normalized()
        return aim.copy(
            direction = dir,
            angleDeg = ((correctedDeg % 360f) + 360f) % 360f,
            isRecovered = true,
            recoverySource = "GEMINI_FIX"
        )
    }

    private fun callGeminiRestApi(apiKey: String, bitmap: Bitmap, prompt: String): String {
        val baos = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, 82, baos)
        val b64 = Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)

        val inlineData = JSONObject()
            .put("mime_type", "image/jpeg")
            .put("data", b64)
        val parts = JSONArray()
            .put(JSONObject().put("inline_data", inlineData))
            .put(JSONObject().put("text", prompt))
        val contents = JSONArray()
            .put(JSONObject().put("parts", parts))
        val genConfig = JSONObject()
            .put("responseMimeType", "application/json")
            .put("temperature", 0.1)
        val body = JSONObject()
            .put("contents", contents)
            .put("generationConfig", genConfig)
            .toString()

        val url = URL("https://generativelanguage.googleapis.com/v1beta/models/$MODEL_NAME:generateContent?key=$apiKey")
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 5000
            readTimeout = 8000
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
        }
        try {
            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val respText = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                throw IllegalStateException("HTTP $code")
            }
            val root = JSONObject(respText)
            val candidates = root.optJSONArray("candidates") ?: return ""
            if (candidates.length() == 0) return ""
            val contentObj = candidates.getJSONObject(0).optJSONObject("content") ?: return ""
            val respParts = contentObj.optJSONArray("parts") ?: return ""
            for (i in 0 until respParts.length()) {
                val txt = respParts.getJSONObject(i).optString("text", "")
                if (txt.isNotBlank()) return txt
            }
            return ""
        } finally {
            conn.disconnect()
        }
    }

    private fun parseVerdictJson(
        rawText: String,
        aim: DetectedAimLine,
        table: DetectedTable
    ): GeminiFixVerdict? {
        if (rawText.isBlank()) return null
        val jsonStart = rawText.indexOf('{')
        val jsonEnd = rawText.lastIndexOf('}')
        if (jsonStart < 0 || jsonEnd <= jsonStart) return null
        val obj = JSONObject(rawText.substring(jsonStart, jsonEnd + 1))

        val conf = obj.optDouble("confidence", 0.85).toFloat().coerceIn(0f, 1f)
        val correctedAngleRaw = if (obj.isNull("correctedAimAngleDeg")) {
            null
        } else {
            obj.optDouble("correctedAimAngleDeg", Double.NaN).toFloat().takeIf { it.isFinite() }
        }

        val hit = obj.optBoolean("hit", false)
        if (!hit) {
            return GeminiFixVerdict(
                aimTrackId = aim.aimTrackId,
                sourceAimAngleDeg = aim.angleDeg,
                cueOrigin = aim.cueOrigin,
                correctedAimAngleDeg = correctedAngleRaw,
                hit = false,
                contactedBall = null,
                vetoFalseHit = conf >= 0.82f,
                confidence = conf,
                updatedAtMs = System.currentTimeMillis()
            )
        }

        val tx = obj.optDouble("targetX", Double.NaN).toFloat()
        val ty = obj.optDouble("targetY", Double.NaN).toFloat()
        val tr = obj.optDouble("targetRadius", aim.cueRadius.toDouble()).toFloat()
            .let { if (it.isFinite()) it.coerceIn(aim.cueRadius * 0.85f, aim.cueRadius * 1.15f) else aim.cueRadius }

        if (!tx.isFinite() || !ty.isFinite() || conf < 0.55f) return null

        val pt = Pt(tx, ty)
        if (!table.bounds.contains(pt, margin = aim.cueRadius * 0.5f)) return null

        val dir = aim.direction.normalized()
        val rel = pt - aim.cueOrigin
        val proj = rel.dot(dir)
        val perp = abs(rel.x * (-dir.y) + rel.y * dir.x)
        if (proj <= aim.cueRadius * 1.6f || perp > aim.cueRadius * 2.15f) {
            return null
        }

        val ball = Ball(
            id = 999,
            center = pt,
            radius = tr,
            type = BallType.SOLID,
            displayColorArgb = ColorMath.argb(0, 229, 255),
            colorName = "GeminiTarget",
            label = "GEMINI",
            detectionConfidence = conf
        )
        return GeminiFixVerdict(
            aimTrackId = aim.aimTrackId,
            sourceAimAngleDeg = aim.angleDeg,
            cueOrigin = aim.cueOrigin,
            correctedAimAngleDeg = correctedAngleRaw,
            hit = true,
            contactedBall = ball,
            vetoFalseHit = false,
            confidence = conf,
            updatedAtMs = System.currentTimeMillis()
        )
    }

    private fun createCompactCopy(src: Bitmap, maxWidth: Int): Bitmap? {
        return runCatching {
            if (src.width <= maxWidth) {
                src.copy(Bitmap.Config.ARGB_8888, false)
            } else {
                val ratio = maxWidth.toFloat() / src.width.toFloat()
                val h = max(1, (src.height * ratio).roundToInt())
                Bitmap.createScaledBitmap(src, maxWidth, h, true)
            }
        }.getOrNull()
    }

    companion object {
        private const val MODEL_NAME = "gemini-3.8-flash"
        private const val REQUEST_COOLDOWN_MS = 900L
        private const val CACHE_TTL_MS = 2200L
    }
}
