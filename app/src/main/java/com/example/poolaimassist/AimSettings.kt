package com.example.poolaimassist

import android.content.Context

data class AimSettings(
    val autoAim: Boolean = true,
    val longAimLine: Boolean = true,
    val ballDetection: Boolean = true,
    val firstContact: Boolean = true,
    val objectBallPath: Boolean = true,
    val cushionPrediction: Boolean = false,
    val sixPocketDetection: Boolean = true
) {
    fun withAll(enabled: Boolean) = copy(
        autoAim = enabled, longAimLine = enabled, ballDetection = enabled,
        firstContact = enabled, objectBallPath = enabled,
        cushionPrediction = enabled, sixPocketDetection = enabled
    )
}

object AimSettingsStore {
    private const val PREFS = "pool_aim_assist_settings"
    fun load(context: Context): AimSettings {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return AimSettings(
            autoAim = p.getBoolean("autoAim", true),
            longAimLine = p.getBoolean("longAimLine", true),
            ballDetection = p.getBoolean("ballDetection", true),
            firstContact = p.getBoolean("firstContact", true),
            objectBallPath = p.getBoolean("objectBallPath", true),
            cushionPrediction = p.getBoolean("cushionPrediction", false),
            sixPocketDetection = p.getBoolean("sixPocketDetection", true)
        )
    }
    fun save(context: Context, s: AimSettings) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean("autoAim", s.autoAim)
            .putBoolean("longAimLine", s.longAimLine)
            .putBoolean("ballDetection", s.ballDetection)
            .putBoolean("firstContact", s.firstContact)
            .putBoolean("objectBallPath", s.objectBallPath)
            .putBoolean("cushionPrediction", s.cushionPrediction)
            .putBoolean("sixPocketDetection", s.sixPocketDetection)
            .apply()
    }
}
