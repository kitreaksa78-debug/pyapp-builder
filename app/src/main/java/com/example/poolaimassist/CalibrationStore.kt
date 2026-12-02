package com.example.poolaimassist

import android.content.Context
import android.content.SharedPreferences
import kotlin.math.abs

data class SavedPocketCalibration(
    val pockets: List<Pt>,
    val screenWidth: Int,
    val screenHeight: Int,
    val tableLeft: Float,
    val tableTop: Float,
    val tableRight: Float,
    val tableBottom: Float,
    val savedAtMs: Long
)

class CalibrationStore(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun saveSettings(settings: AimAssistSettings) {
        prefs.edit()
            .putBoolean(KEY_AUTO_ALL, settings.autoAll)
            .putBoolean(KEY_AUTO_AIM, settings.autoAim)
            .putBoolean(KEY_LONG_AIM_LINE, settings.longAimLine)
            .putBoolean(KEY_BALL_DETECTION, settings.ballDetection)
            .putBoolean(KEY_FIRST_CONTACT, settings.firstContact)
            .putBoolean(KEY_OBJECT_BALL_PATH, settings.objectBallPath)
            .putBoolean(KEY_CUSHION_PREDICTION, settings.cushionPrediction)
            .putBoolean(KEY_SIX_POCKET_DETECTION, settings.sixPocketDetection)
            .putBoolean(KEY_DEBUG_MODE, settings.debugMode)
            .putLong(KEY_CAPTURE_INTERVAL_MS, settings.captureIntervalMs.coerceIn(100L, 1000L))
            .apply()
    }

    fun loadSettings(): AimAssistSettings {
        val loaded = AimAssistSettings(
            autoAll = prefs.getBoolean(KEY_AUTO_ALL, true),
            autoAim = prefs.getBoolean(KEY_AUTO_AIM, true),
            longAimLine = prefs.getBoolean(KEY_LONG_AIM_LINE, true),
            ballDetection = prefs.getBoolean(KEY_BALL_DETECTION, true),
            firstContact = prefs.getBoolean(KEY_FIRST_CONTACT, true),
            objectBallPath = prefs.getBoolean(KEY_OBJECT_BALL_PATH, true),
            cushionPrediction = prefs.getBoolean(KEY_CUSHION_PREDICTION, true),
            sixPocketDetection = prefs.getBoolean(KEY_SIX_POCKET_DETECTION, true),
            debugMode = prefs.getBoolean(KEY_DEBUG_MODE, false),
            captureIntervalMs = prefs.getLong(KEY_CAPTURE_INTERVAL_MS, 200L).coerceIn(100L, 1000L)
        )
        return loaded.syncAutoAllFlag()
    }

    fun saveMenuPosition(x: Int, y: Int, collapsed: Boolean) {
        prefs.edit()
            .putInt(KEY_MENU_X, x)
            .putInt(KEY_MENU_Y, y)
            .putBoolean(KEY_MENU_COLLAPSED, collapsed)
            .apply()
    }

    fun loadMenuX(defaultX: Int = 24): Int = prefs.getInt(KEY_MENU_X, defaultX)
    fun loadMenuY(defaultY: Int = 120): Int = prefs.getInt(KEY_MENU_Y, defaultY)
    fun isMenuCollapsed(): Boolean = prefs.getBoolean(KEY_MENU_COLLAPSED, false)

    fun savePocketCalibration(
        pockets: List<Pt>,
        screenWidth: Int,
        screenHeight: Int,
        tableBounds: RectBounds?
    ) {
        if (pockets.size != 6) return
        val bounds = tableBounds ?: inferBoundsFromPockets(pockets)
        val serialized = pockets.joinToString(";") { "${it.x},${it.y}" }
        prefs.edit()
            .putString(KEY_POCKETS, serialized)
            .putInt(KEY_CAL_SCREEN_W, screenWidth)
            .putInt(KEY_CAL_SCREEN_H, screenHeight)
            .putFloat(KEY_CAL_TABLE_L, bounds.left)
            .putFloat(KEY_CAL_TABLE_T, bounds.top)
            .putFloat(KEY_CAL_TABLE_R, bounds.right)
            .putFloat(KEY_CAL_TABLE_B, bounds.bottom)
            .putLong(KEY_CAL_TIMESTAMP, System.currentTimeMillis())
            .apply()
    }

    fun loadRawCalibration(): SavedPocketCalibration? {
        val raw = prefs.getString(KEY_POCKETS, null) ?: return null
        val parts = raw.split(";")
        if (parts.size != 6) return null
        val pts = parts.mapNotNull { token ->
            val xy = token.split(",")
            if (xy.size != 2) return@mapNotNull null
            val x = xy[0].toFloatOrNull() ?: return@mapNotNull null
            val y = xy[1].toFloatOrNull() ?: return@mapNotNull null
            Pt(x, y)
        }
        if (pts.size != 6) return null
        return SavedPocketCalibration(
            pockets = pts,
            screenWidth = prefs.getInt(KEY_CAL_SCREEN_W, 0),
            screenHeight = prefs.getInt(KEY_CAL_SCREEN_H, 0),
            tableLeft = prefs.getFloat(KEY_CAL_TABLE_L, 0f),
            tableTop = prefs.getFloat(KEY_CAL_TABLE_T, 0f),
            tableRight = prefs.getFloat(KEY_CAL_TABLE_R, 0f),
            tableBottom = prefs.getFloat(KEY_CAL_TABLE_B, 0f),
            savedAtMs = prefs.getLong(KEY_CAL_TIMESTAMP, 0L)
        )
    }

    /**
     * Loads saved calibration ONLY if screen dimensions match and, if a live table layout
     * is currently detected, the calibrated table layout matches the live table bounds.
     * Prevents mixing stale calibration coordinates with a newly detected table layout.
     */
    fun loadValidCalibration(
        screenWidth: Int,
        screenHeight: Int,
        detectedTable: DetectedTable?
    ): SavedPocketCalibration? {
        val saved = loadRawCalibration() ?: return null
        if (saved.screenWidth != screenWidth || saved.screenHeight != screenHeight) {
            return null
        }
        if (detectedTable != null && detectedTable.isValid) {
            val savedBounds = RectBounds(
                saved.tableLeft,
                saved.tableTop,
                saved.tableRight,
                saved.tableBottom
            )
            if (!isLayoutCompatible(savedBounds, detectedTable.bounds)) {
                return null
            }
        }
        return saved
    }

    fun clearCalibration() {
        prefs.edit()
            .remove(KEY_POCKETS)
            .remove(KEY_CAL_SCREEN_W)
            .remove(KEY_CAL_SCREEN_H)
            .remove(KEY_CAL_TABLE_L)
            .remove(KEY_CAL_TABLE_T)
            .remove(KEY_CAL_TABLE_R)
            .remove(KEY_CAL_TABLE_B)
            .remove(KEY_CAL_TIMESTAMP)
            .apply()
    }

    private fun inferBoundsFromPockets(pockets: List<Pt>): RectBounds {
        val minX = pockets.minOf { it.x }
        val maxX = pockets.maxOf { it.x }
        val minY = pockets.minOf { it.y }
        val maxY = pockets.maxOf { it.y }
        return RectBounds(minX, minY, maxX, maxY)
    }

    companion object {
        private const val PREFS_NAME = "pool_aim_assist_prefs"
        private const val KEY_AUTO_ALL = "auto_all"
        private const val KEY_AUTO_AIM = "auto_aim"
        private const val KEY_LONG_AIM_LINE = "long_aim_line"
        private const val KEY_BALL_DETECTION = "ball_detection"
        private const val KEY_FIRST_CONTACT = "first_contact"
        private const val KEY_OBJECT_BALL_PATH = "object_ball_path"
        private const val KEY_CUSHION_PREDICTION = "cushion_prediction"
        private const val KEY_SIX_POCKET_DETECTION = "six_pocket_detection"
        private const val KEY_DEBUG_MODE = "debug_mode"
        private const val KEY_CAPTURE_INTERVAL_MS = "capture_interval_ms"

        private const val KEY_MENU_X = "menu_x"
        private const val KEY_MENU_Y = "menu_y"
        private const val KEY_MENU_COLLAPSED = "menu_collapsed"

        private const val KEY_POCKETS = "calibrated_pockets"
        private const val KEY_CAL_SCREEN_W = "cal_screen_w"
        private const val KEY_CAL_SCREEN_H = "cal_screen_h"
        private const val KEY_CAL_TABLE_L = "cal_table_l"
        private const val KEY_CAL_TABLE_T = "cal_table_t"
        private const val KEY_CAL_TABLE_R = "cal_table_r"
        private const val KEY_CAL_TABLE_B = "cal_table_b"
        private const val KEY_CAL_TIMESTAMP = "cal_timestamp"

        fun isLayoutCompatible(a: RectBounds, b: RectBounds): Boolean {
            if (a.width <= 10f || a.height <= 10f || b.width <= 10f || b.height <= 10f) return false
            val tolX = maxOf(a.width, b.width) * 0.14f
            val tolY = maxOf(a.height, b.height) * 0.14f
            return abs(a.left - b.left) <= tolX &&
                abs(a.right - b.right) <= tolX &&
                abs(a.top - b.top) <= tolY &&
                abs(a.bottom - b.bottom) <= tolY
        }
    }
}
