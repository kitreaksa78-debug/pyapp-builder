package com.example.poolaimassist

import android.content.Context

/**
 * Persists the 6 pocket positions and optional manual table bounds in screen-pixel coordinates.
 */
object CalibrationStore {
    private const val PREFS = "pool_aim_assist_calibration"
    private const val KEY_POCKETS = "pockets"
    private const val KEY_TABLE = "table_bounds"

    fun savePockets(context: Context, pockets: List<Pt>) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val serialized = pockets.joinToString(";") { "${it.x},${it.y}" }
        prefs.edit().putString(KEY_POCKETS, serialized).apply()
    }

    fun loadPockets(context: Context): List<Pt> {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_POCKETS, null) ?: return emptyList()
        if (raw.isBlank()) return emptyList()
        return raw.split(";").mapNotNull { entry ->
            val parts = entry.split(",")
            if (parts.size != 2) return@mapNotNull null
            val x = parts[0].toFloatOrNull() ?: return@mapNotNull null
            val y = parts[1].toFloatOrNull() ?: return@mapNotNull null
            Pt(x, y)
        }
    }

    fun hasCalibration(context: Context): Boolean = loadPockets(context).size == 6

    fun saveTableBounds(context: Context, bounds: TableBounds?) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (bounds == null) {
            prefs.edit().remove(KEY_TABLE).apply()
            return
        }
        val serialized = "${bounds.left},${bounds.top},${bounds.right},${bounds.bottom}"
        prefs.edit().putString(KEY_TABLE, serialized).apply()
    }

    fun loadTableBounds(context: Context): TableBounds? {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_TABLE, null) ?: return null
        val parts = raw.split(",")
        if (parts.size != 4) return null
        val l = parts[0].toFloatOrNull() ?: return null
        val t = parts[1].toFloatOrNull() ?: return null
        val r = parts[2].toFloatOrNull() ?: return null
        val b = parts[3].toFloatOrNull() ?: return null
        if (r <= l || b <= t) return null
        return TableBounds(l, t, r, b)
    }
}
