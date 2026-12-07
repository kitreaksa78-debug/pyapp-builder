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

data class TableCorners(
    val p1TopLeft: Pt,
    val p2BottomLeft: Pt,
    val p3BottomRight: Pt,
    val p4TopRight: Pt,
    val referenceWidth: Int = 1600,
    val referenceHeight: Int = 720
) {
    fun toBounds(): RectBounds = RectBounds(
        left = (p1TopLeft.x + p2BottomLeft.x) * 0.5f,
        top = (p1TopLeft.y + p4TopRight.y) * 0.5f,
        right = (p3BottomRight.x + p4TopRight.x) * 0.5f,
        bottom = (p2BottomLeft.y + p3BottomRight.y) * 0.5f
    )

    fun scaledTo(targetWidth: Int, targetHeight: Int): TableCorners {
        if (referenceWidth <= 0 || referenceHeight <= 0 ||
            (referenceWidth == targetWidth && referenceHeight == targetHeight)
        ) {
            return this
        }
        val sx = targetWidth.toFloat() / referenceWidth.toFloat()
        val sy = targetHeight.toFloat() / referenceHeight.toFloat()
        return TableCorners(
            p1TopLeft = Pt(p1TopLeft.x * sx, p1TopLeft.y * sy),
            p2BottomLeft = Pt(p2BottomLeft.x * sx, p2BottomLeft.y * sy),
            p3BottomRight = Pt(p3BottomRight.x * sx, p3BottomRight.y * sy),
            p4TopRight = Pt(p4TopRight.x * sx, p4TopRight.y * sy),
            referenceWidth = targetWidth,
            referenceHeight = targetHeight
        )
    }

    companion object {
        /** Default 4-corner table profile calibrated for 1600x720 landscape game screen */
        val PHONE_1600x720_PRESET = TableCorners(
            p1TopLeft = Pt(318f, 150f),
            p2BottomLeft = Pt(318f, 677f),
            p3BottomRight = Pt(1329f, 677f),
            p4TopRight = Pt(1329f, 150f),
            referenceWidth = 1600,
            referenceHeight = 720
        )

        fun fromBounds(bounds: RectBounds, width: Int, height: Int): TableCorners = TableCorners(
            p1TopLeft = Pt(bounds.left, bounds.top),
            p2BottomLeft = Pt(bounds.left, bounds.bottom),
            p3BottomRight = Pt(bounds.right, bounds.bottom),
            p4TopRight = Pt(bounds.right, bounds.top),
            referenceWidth = width,
            referenceHeight = height
        )
    }
}

enum class TableCalibrationMode {
    PHONE_SCREEN_LOCK,
    AUTO_DETECT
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
    val darknessScore: Float = 1f,
    val edgeScore: Float = 1f,
    val railFeltScore: Float = 1f,
    val shapeScore: Float = 1f,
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
        get() = pockets.size == 6 && (
            status == DetectionStatus.VERIFIED || status == DetectionStatus.MANUAL_CALIBRATED
            )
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
    val failureReason: String? = null,
    val corners: TableCorners? = null,
    val cushionInsetPx: Float = 0f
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
    val isOccluded: Boolean = false,
    val observedObjectDirection: Pt? = null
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
    val score: Float = 0f,
    val cueImpactPath: List<Pt> = emptyList(),
    val objectBallBouncePoints: List<Pt> = emptyList(),
    val pocketsHitAfterBank: PocketCandidate? = null,
    val isLiveAim: Boolean = false
)

enum class PlayerBallGroup(val displayLabel: String) {
    OPEN_TABLE("OPEN"),
    SOLIDS("SOLIDS"),
    STRIPES("STRIPES"),
    EIGHT_ONLY("8-BALL")
}

enum class AutoShotType(val displayLabel: String) {
    DIRECT("DIRECT"),
    BANK_SHOT("BANK"),
    KICK_SHOT("KICK")
}

enum class AutoPlayPhase(val displayLabel: String) {
    IDLE("OFF"),
    WAITING_TURN("WAIT TURN"),
    SCANNING_PLAN("SCANNING"),
    AIMING_COARSE("AIMING"),
    AIMING_FINE("FINE AIM"),
    VERIFYING_CONTACT("VERIFY"),
    SHOOTING("SHOOTING"),
    WAITING_STILL("ROLLING")
}

data class HudPlayerStatus(
    val playerOneGroup: PlayerBallGroup = PlayerBallGroup.OPEN_TABLE,
    val playerTwoGroup: PlayerBallGroup = PlayerBallGroup.OPEN_TABLE,
    val playerOneRemainingCount: Int = 7,
    val playerTwoRemainingCount: Int = 7,
    val isPlayerOneTurn: Boolean = false,
    val confidence: Float = 0f
)

data class AutoShotPlan(
    val targetBall: Ball,
    val pocket: PocketCandidate,
    val shotType: AutoShotType,
    val playerGroup: PlayerBallGroup,
    val cueBallCenter: Pt,
    val ghostBallCenter: Pt,
    val firstContactPoint: Pt,
    val aimPoint: Pt,
    val aimDirection: Pt,
    val aimAngleDeg: Float,
    val cuePath: List<Pt>,
    val objectPath: List<Pt>,
    val cutAngleDegrees: Float,
    val estimatedPower01: Float,
    val score: Float,
    val confidence: Float = 1f,
    val bypassedBlockers: List<Ball> = emptyList()
)

data class AimAssistSettings(
    val whiteAimLineMode: Boolean = true,
    val localContactMode: Boolean = true,
    val autoPlayMode: Boolean = false,
    val calibrationMode: TableCalibrationMode = TableCalibrationMode.PHONE_SCREEN_LOCK,
    val debugMode: Boolean = false,
    val captureIntervalMs: Long = 33L
)

data class FrameAnalysisResult(
    val timestampMs: Long,
    val frameWidth: Int,
    val frameHeight: Int,
    val table: DetectedTable? = null,
    val pockets: PocketDetectionResult = PocketDetectionResult(
        status = DetectionStatus.IDLE,
        pockets = emptyList(),
        verifiedCount = 0,
        statusMessage = "Table Locked"
    ),
    val contactedBall: Ball? = null,
    val shotGuides: List<ShotGuide> = emptyList(),
    val cueAimLine: Pair<Pt, Pt>? = null,
    val liveAimCushionPath: List<Pt> = emptyList(),
    val isLiveAimActive: Boolean = false,
    val liveAimAngleDeg: Float? = null,
    val liveAimConfidence: Float = 0f,
    val localContactDetected: Boolean = false,
    val processingTimeMs: Long = 0L,
    val aimTrackId: Long = 0L,
    val playerGroup: PlayerBallGroup = PlayerBallGroup.OPEN_TABLE,
    val hudStatus: HudPlayerStatus? = null,
    val detectedTableBalls: List<Ball> = emptyList(),
    val autoShotPlan: AutoShotPlan? = null,
    val autoPlayPhase: AutoPlayPhase = AutoPlayPhase.IDLE,
    val autoPlayStatusText: String = ""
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
    val statusBadgeText: String = "IDLE",
    val tableDetected: Boolean = false,
    val usingCustomCorners: Boolean = true,
    val liveAimActive: Boolean = false,
    val liveAimAngleDeg: Float? = null,
    val localContactDetected: Boolean = false,
    val autoPlayEnabled: Boolean = false,
    val autoPlayPhase: AutoPlayPhase = AutoPlayPhase.IDLE,
    val playerGroup: PlayerBallGroup = PlayerBallGroup.OPEN_TABLE,
    val accessibilityReady: Boolean = false,
    val autoPlayStatusText: String = ""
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
