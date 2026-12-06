package com.rebase.poollive

import android.content.Context
import org.json.JSONObject
import java.io.File

/**
 * Reads game.json. A copy at <external files dir>/game.json overrides the bundled asset, so offsets
 * can be changed with `adb push` without rebuilding. A field whose value is the string "UNSET" is
 * missing; the helper is not started while a required field is missing.
 */
object LiveConfigLoader {
    data class Table(
        val minX: Double, val maxX: Double,
        val minY: Double, val maxY: Double,
        val ballRadius: Double,
    )

    data class Loaded(
        val flat: String,
        val missing: List<String>,
        val table: Table?,
        val source: String,
        val error: String?,
    )

    private const val UNSET = "UNSET"

    fun overrideFile(ctx: Context): File = File(ctx.getExternalFilesDir(null), "game.json")

    fun load(ctx: Context): Loaded {
        val override = overrideFile(ctx)
        val text: String
        val source: String
        if (override.isFile) {
            text = override.readText()
            source = override.absolutePath
        } else {
            text = ctx.assets.open("game.json").bufferedReader().use { it.readText() }
            source = "assets/game.json"
        }
        return try {
            parse(text, source)
        } catch (e: Exception) {
            Loaded("", emptyList(), null, source, "config parse error: ${e.message}")
        }
    }

    private fun isUnset(v: Any?): Boolean = v == null || v == JSONObject.NULL || (v is String && v == UNSET)

    private fun number(v: Any?): Double? = when (v) {
        is Number -> v.toDouble()
        is String -> v.toDoubleOrNull()
        else -> null
    }

    fun parse(text: String, source: String): Loaded {
        val root = JSONObject(text)
        val sections = listOf(root.getJSONObject("build"), root.getJSONObject("live"))

        val values = LinkedHashMap<String, Any?>()
        for (section in sections) {
            for (key in section.keys()) {
                values[key] = section.getJSONObject(key).opt("value")
            }
        }

        val aimIsAngle = values["aim_kind"] == "angle_rad"
        val flat = StringBuilder()
        val missing = ArrayList<String>()
        for ((key, value) in values) {
            if (isUnset(value)) {
                val optional = key == "aim_b_off" && aimIsAngle
                if (!optional) missing.add(key)
            } else {
                flat.append(key).append('=').append(value.toString()).append('\n')
            }
        }

        val minX = number(values["table_min_x"])
        val maxX = number(values["table_max_x"])
        val minY = number(values["table_min_y"])
        val maxY = number(values["table_max_y"])
        val radius = number(values["ball_radius"])
        val table = if (minX != null && maxX != null && minY != null && maxY != null && radius != null &&
            minX < maxX && minY < maxY && radius > 0.0
        ) Table(minX, maxX, minY, maxY, radius) else null

        return Loaded(flat.toString(), missing, table, source, null)
    }
}
