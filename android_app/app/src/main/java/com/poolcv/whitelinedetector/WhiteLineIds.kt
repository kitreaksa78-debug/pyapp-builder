package com.poolcv.whitelinedetector

/**
 * Unique identifiers & calibrated configuration for the visual
 * White-Line Sandwich Detector (no game memory access).
 */
object WhiteLineIds {
    const val APP_ID = "com.poolcv.whitelinedetector"

    // Feature / Layer IDs
    const val DETECTOR_ID_TABLE_BOUNDS = "TBL_FELT_BOUNDS_V1"
    const val DETECTOR_ID_MAIN_LINE = "WL_SANDWICH_MAIN_V1"
    const val DETECTOR_ID_GHOST_BALL = "GHOST_RING_VOTE_V1"
    const val DETECTOR_ID_IMPACT_STUB = "WL_IMPACT_STUB_V1"
    const val DETECTOR_ID_COMBO_PATH = "GEO_COMBO_RAY_V1"

    // Overlay Track IDs
    const val LINE_ID_CUE_WHITE = 1001
    const val LINE_ID_BALL1_YELLOW = 1002
    const val LINE_ID_BALL2_RED = 1003
    const val LINE_ID_CUE_DEFLECT = 1004
}

data class WhiteLineConfig(
    val detectorId: String = WhiteLineIds.DETECTOR_ID_MAIN_LINE,
    val feltHueDeg: Float = 195f,
    val feltHueTolDeg: Float = 22f,
    val feltMinValue: Float = 82f,
    val ballRadiusPx: Float = 12f,
    val whiteLineLumMin: Float = 200f,
    val whiteLineMaxSat: Float = 28f,
    val lineDarkOutlineLumMax: Float = 90f,
    val maxSandwichOffsetPx: Int = 4,
    val lineWidthPx: Float = 1.5f,
    val maxBounces: Int = 2,
    val lockToInGameWhiteLine: Boolean = true
)

data class Pt(val x: Float, val y: Float)

data class TableBounds(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int
)

data class WhiteLineResult(
    val detectorId: String = WhiteLineIds.DETECTOR_ID_MAIN_LINE,
    val found: Boolean = false,
    val sandwichPixelCount: Int = 0,
    val mainInliers: Int = 0,
    val mainDir: Pt? = null,
    val mainAngleDeg: Float? = null,
    val cueStart: Pt? = null,
    val cueEnd: Pt? = null,
    val ghostBall: Pt? = null,
    val ghostRadius: Float = 12f,
    val stubId: String = WhiteLineIds.DETECTOR_ID_IMPACT_STUB,
    val stubFound: Boolean = false,
    val stubInliers: Int = 0,
    val stubDir: Pt? = null,
    val stubAngleDeg: Float? = null
)
