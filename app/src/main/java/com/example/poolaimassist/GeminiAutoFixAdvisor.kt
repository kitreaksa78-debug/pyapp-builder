package com.example.poolaimassist

import android.content.Context
import android.graphics.Bitmap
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
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Asynchronous Gemini Cloud AI (firebase-ai) verification & auto-fix helper.
 *
 * Runs off the 30 FPS capture thread with rate-limiting (~900ms) so live aiming
 * never stutters, while correcting/confirming contacted object ball coordinates
 * from the real game screenshot via `gemini-2.5-flash`.
 */
class GeminiAutoFixAdvisor(private val context: Context) {

    data class CachedFix(
        val aimTrackId: Long,
        val aimAngleDeg: Float,
        val cueOrigin: Pt,
        val contactedBall: Ball?,
        val updatedAtMs: Long
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var inFlight = false

    @Volatile
    private var lastRequestMs = 0L

    @Volatile
    private var cachedFix: CachedFix? = null

    @Volatile
    var lastStatus: String = "Idle"
        private set

    private val model: GenerativeModel? by lazy {
        runCatching {
            if (FirebaseApp.getApps(context).isEmpty()) {
                FirebaseApp.initializeApp(context)
            }
            Firebase.ai(backend = GenerativeBackend.googleAI()).generativeModel(
                modelName = "gemini-3.8-flash",
                generationConfig = generationConfig {
                    responseMimeType = "application/json"
                    temperature = 0.1f
                }
            )
        }.getOrNull()
    }

    fun reset() {
        cachedFix = null
        lastRequestMs = 0L
        lastStatus = "Idle"
    }

    /**
     * Returns a valid cached Gemini fix if it still matches the current aim ray,
     * and triggers a background Gemini Cloud AI refresh when cooldown has elapsed.
     */
    fun getCachedOrRequest(
        bitmap: Bitmap,
        table: DetectedTable,
        liveAim: DetectedAimLine,
        nowMs: Long
    ): Ball? {
        val current = cachedFix?.takeIf { fix ->
            fix.aimTrackId == liveAim.aimTrackId &&
                (nowMs - fix.updatedAtMs) <= CACHE_TTL_MS &&
                fix.cueOrigin.distanceTo(liveAim.cueOrigin) <= liveAim.cueRadius * 0.8f &&
                abs(fix.aimAngleDeg - liveAim.angleDeg).let { min(it, 360f - it) } <= 1.8f
        }

        if (!inFlight && (nowMs - lastRequestMs) >= REQUEST_COOLDOWN_MS && !bitmap.isRecycled) {
            val activeModel = model ?: run {
                lastStatus = "Firebase AI unavailable"
                return current?.contactedBall
            }
            inFlight = true
            lastRequestMs = nowMs

            // Copy a compact table-sized bitmap for fast upload before the capture bitmap is recycled
            val copyBmp = createCompactCopy(bitmap, maxWidth = 800)
            val origW = bitmap.width
            val origH = bitmap.height
            val aimSnapshot = liveAim
            val tableSnapshot = table

            scope.launch {
                try {
                    if (copyBmp == null) return@launch
                    val bounds = tableSnapshot.bounds
                    val prompt = buildString {
                        append("You are analyzing an 8 Ball Pool screenshot (${origW}x${origH}). ")
                        append("Table felt bounds in original pixels: left=${bounds.left.roundToInt()}, ")
                        append("top=${bounds.top.roundToInt()}, right=${bounds.right.roundToInt()}, bottom=${bounds.bottom.roundToInt()}. ")
                        append("The white cue ball is at (${aimSnapshot.cueOrigin.x.roundToInt()}, ${aimSnapshot.cueOrigin.y.roundToInt()}) ")
                        append("with radius ~${aimSnapshot.cueRadius.roundToInt()}px, aiming along angle ${"%.1f".format(aimSnapshot.angleDeg)} deg. ")
                        append("Check ONLY along this white aiming line (do not scan unrelated balls). ")
                        append("CRITICAL: On an open shot hitting only a cushion/rail, the game STILL draws a hollow white ghost-ball circle at the cushion. ")
                        append("A hollow white circle on empty felt or touching a cushion rail is NOT an object ball — return hit:false! ")
                        append("Return hit:true ONLY if a real solid, striped, or black 8-ball is physically touching the white ghost-ball circle along this line: ")
                        append("{\"hit\":true,\"targetX\":<float x in original px>,\"targetY\":<float y in original px>,\"confidence\":<0..1>}. ")
                        append("Otherwise return {\"hit\":false,\"targetX\":0,\"targetY\":0,\"confidence\":1.0}.")
                    }

                    val response = activeModel.generateContent(
                        content {
                            image(copyBmp)
                            text(prompt)
                        }
                    )
                    val text = response.text?.trim().orEmpty()
                    val parsed = parseFixJson(text, aimSnapshot, tableSnapshot)
                    cachedFix = CachedFix(
                        aimTrackId = aimSnapshot.aimTrackId,
                        aimAngleDeg = aimSnapshot.angleDeg,
                        cueOrigin = aimSnapshot.cueOrigin,
                        contactedBall = parsed,
                        updatedAtMs = System.currentTimeMillis()
                    )
                    lastStatus = if (parsed != null) "Gemini HIT" else "Gemini OPEN"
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

        return current?.contactedBall
    }

    private fun parseFixJson(
        rawText: String,
        aim: DetectedAimLine,
        table: DetectedTable
    ): Ball? {
        if (rawText.isBlank()) return null
        val jsonStart = rawText.indexOf('{')
        val jsonEnd = rawText.lastIndexOf('}')
        if (jsonStart < 0 || jsonEnd <= jsonStart) return null
        val obj = JSONObject(rawText.substring(jsonStart, jsonEnd + 1))
        if (!obj.optBoolean("hit", false)) return null

        val tx = obj.optDouble("targetX", Double.NaN).toFloat()
        val ty = obj.optDouble("targetY", Double.NaN).toFloat()
        val conf = obj.optDouble("confidence", 0.85).toFloat().coerceIn(0f, 1f)
        if (!tx.isFinite() || !ty.isFinite() || conf < 0.55f) return null

        val pt = Pt(tx, ty)
        if (!table.bounds.contains(pt, margin = aim.cueRadius * 0.5f)) return null

        // Verify the Gemini-reported ball actually lies along the live aim ray corridor
        val dir = aim.direction.normalized()
        val rel = pt - aim.cueOrigin
        val proj = rel.dot(dir)
        val perp = abs(rel.x * (-dir.y) + rel.y * dir.x)
        if (proj <= aim.cueRadius * 1.6f || perp > aim.cueRadius * 2.15f) {
            return null
        }

        return Ball(
            id = 999,
            center = pt,
            radius = aim.cueRadius,
            type = BallType.SOLID,
            displayColorArgb = ColorMath.argb(0, 229, 255),
            colorName = "GeminiTarget",
            label = "GEMINI",
            detectionConfidence = conf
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
        private const val REQUEST_COOLDOWN_MS = 900L
        private const val CACHE_TTL_MS = 2200L
    }
}
