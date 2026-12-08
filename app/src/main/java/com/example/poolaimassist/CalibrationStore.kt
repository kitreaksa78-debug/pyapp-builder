package com.example.poolaimassist

import android.content.Context
import android.content.SharedPreferences
import kotlin.math.abs

class CalibrationStore(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun saveSettings(settings: AimAssistSettings) {
        prefs.edit()
            .putBoolean(KEY_WHITE_AIM_LINE_MODE, settings.whiteAimLineMode)
            .putBoolean(KEY_LOCAL_CONTACT_MODE, settings.localContactMode)
            .putString(KEY_CALIBRATION_MODE, settings.calibrationMode.name)
            .putBoolean(KEY_DEBUG_MODE, settings.debugMode)
            .putLong(KEY_CAPTURE_INTERVAL_MS, settings.captureIntervalMs.coerceIn(25L, 1000L))
            .putBoolean(KEY_GEMINI_AUTO_FIX_MODE, settings.geminiAutoFixMode)
            .apply()
    }

    fun loadSettings(): AimAssistSettings {
        val modeName = prefs.getString(KEY_CALIBRATION_MODE, TableCalibrationMode.PHONE_SCREEN_LOCK.name)
        val mode = runCatching {
            TableCalibrationMode.valueOf(modeName ?: TableCalibrationMode.PHONE_SCREEN_LOCK.name)
        }.getOrDefault(TableCalibrationMode.PHONE_SCREEN_LOCK)

        return AimAssistSettings(
            whiteAimLineMode = prefs.getBoolean(KEY_WHITE_AIM_LINE_MODE, true),
            // Legacy preference retained for backward compatibility; endpoint tracking is automatic.
            localContactMode = true,
            calibrationMode = mode,
            debugMode = prefs.getBoolean(KEY_DEBUG_MODE, false),
            captureIntervalMs = prefs.getLong(KEY_CAPTURE_INTERVAL_MS, 33L).coerceIn(25L, 1000L),
            geminiAutoFixMode = prefs.getBoolean(KEY_GEMINI_AUTO_FIX_MODE, true)
        )
    }

    fun saveMenuPosition(x: Int, y: Int, collapsed: Boolean) {
        prefs.edit()
            .putInt(KEY_MENU_X, x)
            .putInt(KEY_MENU_Y, y)
            .putBoolean(KEY_MENU_COLLAPSED, collapsed)
            .apply()
    }

    fun loadMenuX(defaultX: Int = 24): Int = prefs.getInt(KEY_MENU_X, defaultX)
    fun loadMenuY(defaultY: Int = 96): Int = prefs.getInt(KEY_MENU_Y, defaultY)
    fun isMenuCollapsed(): Boolean = prefs.getBoolean(KEY_MENU_COLLAPSED, false)

    fun saveTableCorners(corners: TableCorners) {
        prefs.edit()
            .putFloat(KEY_P1_X, corners.p1TopLeft.x)
            .putFloat(KEY_P1_Y, corners.p1TopLeft.y)
            .putFloat(KEY_P2_X, corners.p2BottomLeft.x)
            .putFloat(KEY_P2_Y, corners.p2BottomLeft.y)
            .putFloat(KEY_P3_X, corners.p3BottomRight.x)
            .putFloat(KEY_P3_Y, corners.p3BottomRight.y)
            .putFloat(KEY_P4_X, corners.p4TopRight.x)
            .putFloat(KEY_P4_Y, corners.p4TopRight.y)
            .putInt(KEY_CORNER_REF_W, corners.referenceWidth)
            .putInt(KEY_CORNER_REF_H, corners.referenceHeight)
            .putBoolean(KEY_HAS_CUSTOM_CORNERS, true)
            .apply()
    }

    fun loadTableCorners(): TableCorners {
        if (!prefs.getBoolean(KEY_HAS_CUSTOM_CORNERS, false)) {
            return TableCorners.PHONE_1600x720_PRESET
        }
        val refW = prefs.getInt(KEY_CORNER_REF_W, 1600).coerceAtLeast(100)
        val refH = prefs.getInt(KEY_CORNER_REF_H, 720).coerceAtLeast(100)
        val p1 = Pt(prefs.getFloat(KEY_P1_X, 319f), prefs.getFloat(KEY_P1_Y, 150f))
        val p2 = Pt(prefs.getFloat(KEY_P2_X, 324f), prefs.getFloat(KEY_P2_Y, 677f))
        val p3 = Pt(prefs.getFloat(KEY_P3_X, 1317f), prefs.getFloat(KEY_P3_Y, 678f))
        val p4 = Pt(prefs.getFloat(KEY_P4_X, 1329f), prefs.getFloat(KEY_P4_Y, 157f))
        val candidate = TableCorners(p1, p2, p3, p4, refW, refH)
        val bounds = candidate.toBounds()
        return if (bounds.width >= 100f && bounds.height >= 100f) {
            candidate
        } else {
            TableCorners.PHONE_1600x720_PRESET
        }
    }

    fun saveGeminiApiKey(apiKey: String) {
        prefs.edit().putString(KEY_GEMINI_API_KEY, apiKey.trim()).apply()
    }

    fun loadGeminiApiKey(): String = prefs.getString(KEY_GEMINI_API_KEY, "").orEmpty().trim()

    fun hasCustomCorners(): Boolean = prefs.getBoolean(KEY_HAS_CUSTOM_CORNERS, false)

    fun resetToPhone1600x720Preset() {
        prefs.edit()
            .remove(KEY_HAS_CUSTOM_CORNERS)
            .remove(KEY_P1_X).remove(KEY_P1_Y)
            .remove(KEY_P2_X).remove(KEY_P2_Y)
            .remove(KEY_P3_X).remove(KEY_P3_Y)
            .remove(KEY_P4_X).remove(KEY_P4_Y)
            .remove(KEY_CORNER_REF_W).remove(KEY_CORNER_REF_H)
            .apply()
    }

    companion object {
        private const val PREFS_NAME = "pool_aim_assist_prefs"
        private const val KEY_WHITE_AIM_LINE_MODE = "white_aim_line_mode"
        private const val KEY_LOCAL_CONTACT_MODE = "local_contact_mode"
        private const val KEY_CALIBRATION_MODE = "calibration_mode"
        private const val KEY_DEBUG_MODE = "debug_mode"
        private const val KEY_CAPTURE_INTERVAL_MS = "capture_interval_ms"
        private const val KEY_GEMINI_AUTO_FIX_MODE = "gemini_auto_fix_mode"
        private const val KEY_GEMINI_API_KEY = "gemini_api_key"

        private const val KEY_MENU_X = "menu_x"
        private const val KEY_MENU_Y = "menu_y"
        private const val KEY_MENU_COLLAPSED = "menu_collapsed"

        private const val KEY_HAS_CUSTOM_CORNERS = "has_custom_corners"
        private const val KEY_P1_X = "corner_p1_x"
        private const val KEY_P1_Y = "corner_p1_y"
        private const val KEY_P2_X = "corner_p2_x"
        private const val KEY_P2_Y = "corner_p2_y"
        private const val KEY_P3_X = "corner_p3_x"
        private const val KEY_P3_Y = "corner_p3_y"
        private const val KEY_P4_X = "corner_p4_x"
        private const val KEY_P4_Y = "corner_p4_y"
        private const val KEY_CORNER_REF_W = "corner_ref_w"
        private const val KEY_CORNER_REF_H = "corner_ref_h"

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
