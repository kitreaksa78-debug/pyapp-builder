package com.example.poolaimassist

import android.graphics.Bitmap
import android.graphics.RectF
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

data class Pt(
    val x: Float,
    val y: Float
) {
    operator fun plus(other: Pt): Pt = Pt(x + other.x, y + other.y)
    operator fun minus(other: Pt): Pt = Pt(x - other.x, y - other.y)
    operator fun times(scalar: Float): Pt = Pt(x * scalar, y * scalar)

    fun length(): Float = hypot(x.toDouble(), y.toDouble()).toFloat()

    fun distanceTo(other: Pt): Float = hypot((x - other.x).toDouble(), (y - other.y).toDouble()).toFloat()

    fun dot(other: Pt): Float = x * other.x + y * other.y

    fun normalized(): Pt {
        val len = length()
        return if (len > 1e-5f) Pt(x / len, y / len) else Pt(0f, 0f)
    }
}

data class RectBounds(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float
) {
    val width: Float get() = max(0f, right - left)
    val height: Float get() = max(0f, bottom - top)
    val centerX: Float get() = (left + right) * 0.5f
    val centerY: Float get() = (top + bottom) * 0.5f
    val center: Pt get() = Pt(centerX, centerY)

    fun contains(p: Pt, margin: Float = 0f): Boolean =
        p.x >= left + margin && p.x <= right - margin && p.y >= top + margin && p.y <= bottom - margin

    fun inset(dx: Float, dy: Float): RectBounds =
        RectBounds(left + dx, top + dy, right - dx, bottom - dy)

    fun toRectF(): RectF = RectF(left, top, right, bottom)
}

enum class DetectionStatus {
    IDLE,
    SCANNING,
    PARTIAL,
    VERIFIED,
    FAILED,
    MANUAL_CALIBRATED
}

enum class PocketId(val index: Int, val label: String) {
    TOP_LEFT(1, "Top-Left"),
    TOP_MIDDLE(2, "Top-Middle"),
    TOP_RIGHT(3, "Top-Right"),
    BOTTOM_RIGHT(4, "Bottom-Right"),
    BOTTOM_MIDDLE(5, "Bottom-Middle"),
    BOTTOM_LEFT(6, "Bottom-Left")
}

data class PocketCandidate(
    val id: PocketId,
    val index: Int,
    val center: Pt,
    val radius: Float,
    val confidence: Float,
    val passed: Boolean,
    val darknessScore: Float = 0f,
    val edgeScore: Float = 0f,
    val railFeltScore: Float = 0f,
    val shapeScore: Float = 0f,
    val failureReason: String? = null
)

data class PocketDetectionResult(
    val status: DetectionStatus,
    val pockets: List<PocketCandidate>,
    val verifiedCount: Int,
    val statusMessage: String,
    val failureSummary: String? = null,
    val isManualCalibration: Boolean = false
) {
    val allVerified: Boolean
        get() = (status == DetectionStatus.VERIFIED && pockets.size == 6 && pockets.all { it.passed }) ||
            (status == DetectionStatus.MANUAL_CALIBRATED && pockets.size == 6)
}

data class DetectedTable(
    val bounds: RectBounds,
    val feltColorArgb: Int,
    val feltHue: Float,
    val feltSaturation: Float,
    val feltValue: Float,
    val confidence: Float,
    val isValid: Boolean,
    val aspectRatio: Float,
    val failureReason: String? = null
)

enum class BallType {
    CUE,
    SOLID,
    STRIPE,
    EIGHT,
    UNKNOWN
}

data class Ball(
    val id: Int,
    val center: Pt,
    val radius: Float,
    val type: BallType,
    val displayColorArgb: Int,
    val colorName: String,
    val number: Int? = null,
    val label: String = when (type) {
        BallType.CUE -> "CUE"
        BallType.EIGHT -> "8"
        BallType.SOLID -> "SOLID?"
        BallType.STRIPE -> "STRIPE?"
        BallType.UNKNOWN -> "?"
    },
    val ocrConfidence: Float = 0f,
    val detectionConfidence: Float = 0.8f,
    val isOccluded: Boolean = false
)

data class ShotGuide(
    val targetBall: Ball,
    val pocket: PocketCandidate,
    val cueBallCenter: Pt,
    val ghostBallCenter: Pt,
    val firstContactPoint: Pt,
    val aimDirection: Pt,
    val objectBallDirection: Pt,
    val cutAngleDegrees: Float,
    val isBlocked: Boolean,
    val blockingBall: Ball? = null,
    val cushionBouncePoints: List<Pt> = emptyList(),
    val cushionExitDirection: Pt? = null,
    val confidence: Float = 1f,
    val score: Float = 0f
)

data class AimAssistSettings(
    val autoAll: Boolean = true,
    val autoAim: Boolean = true,
    val longAimLine: Boolean = true,
    val ballDetection: Boolean = true,
    val firstContact: Boolean = true,
    val objectBallPath: Boolean = true,
    val cushionPrediction: Boolean = true,
    val sixPocketDetection: Boolean = true,
    val debugMode: Boolean = false,
    val captureIntervalMs: Long = 200L
) {
    fun withAllFeatures(enabled: Boolean): AimAssistSettings = copy(
        autoAll = enabled,
        autoAim = enabled,
        longAimLine = enabled,
        ballDetection = enabled,
        firstContact = enabled,
        objectBallPath = enabled,
        cushionPrediction = enabled,
        sixPocketDetection = enabled
    )

    fun syncAutoAllFlag(): AimAssistSettings {
        val allOn = autoAim && longAimLine && ballDetection && firstContact &&
            objectBallPath && cushionPrediction && sixPocketDetection
        return copy(autoAll = allOn)
    }
}

data class FrameAnalysisResult(
    val timestampMs: Long,
    val frameWidth: Int,
    val frameHeight: Int,
    val table: DetectedTable? = null,
    val pockets: PocketDetectionResult = PocketDetectionResult(
        status = DetectionStatus.IDLE,
        pockets = emptyList(),
        verifiedCount = 0,
        statusMessage = "Waiting for table..."
    ),
    val balls: List<Ball> = emptyList(),
    val shotGuides: List<ShotGuide> = emptyList(),
    val cueAimLine: Pair<Pt, Pt>? = null,
    val processingTimeMs: Long = 0L
)

enum class ServiceState {
    IDLE,
    RUNNING,
    CAPTURING,
    ERROR
}

data class ServiceTelemetry(
    val state: ServiceState = ServiceState.IDLE,
    val statusTitle: String = "Service Stopped",
    val statusDetail: String = "Grant overlay permission and tap START AIM ASSIST.",
    val errorMessage: String? = null,
    val fps: Float = 0f,
    val pocketStatusText: String = "IDLE",
    val detectedBallCount: Int = 0,
    val tableDetected: Boolean = false,
    val usingManualCalibration: Boolean = false
)

interface PixelBuffer {
    val width: Int
    val height: Int
    fun getPixel(x: Int, y: Int): Int
}

class ArrayPixelBuffer(
    override val width: Int,
    override val height: Int,
    private val pixels: IntArray
) : PixelBuffer {
    override fun getPixel(x: Int, y: Int): Int {
        val cx = min(max(0, x), width - 1)
        val cy = min(max(0, y), height - 1)
        return pixels[cy * width + cx]
    }
}

class BitmapPixelBuffer(bitmap: Bitmap) : PixelBuffer {
    override val width: Int = bitmap.width
    override val height: Int = bitmap.height
    private val pixels = IntArray(width * height).also {
        bitmap.getPixels(it, 0, width, 0, 0, width, height)
    }

    override fun getPixel(x: Int, y: Int): Int {
        val cx = min(max(0, x), width - 1)
        val cy = min(max(0, y), height - 1)
        return pixels[cy * width + cx]
    }
}
