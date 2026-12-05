package com.example.poolaimassist

import org.json.JSONObject

data class GeminiAutoIdPayload(
    val aimLineId: String,
    val cueBallPt: Pt?,
    val aimEndPt: Pt?,
    val contactBallId: String?,
    val contactBallPt: Pt?
)

object GeminiAutoIdExtractor {
    fun buildAutoIdPromptBlock(): String {
        return """
            បន្ថែមពីលើរបាយការណ៍ខាងលើ សូមបញ្ចូលប្លុក JSON នៅចុងបញ្ចប់បង្អស់ (ចាប់ផ្តើមដោយ AUTO_ID_JSON:) ដើម្បីឱ្យ App បង្កើត Auto ID សម្រាប់បន្ទាត់តម្រង់ បាល់ស និងបាល់គោលដៅដោយស្វ័យប្រវត្តិ៖
            AUTO_ID_JSON:{"aimLineId":"AIM_LINE_MAIN","cueBall":{"x":0,"y":0},"aimEnd":{"x":0,"y":0},"contactBallId":"CONTACT_1","contactBall":{"x":0,"y":0}}
            (បើរកមិនឃើញធាតុណាមួយ ឱ្យដាក់ null ជំនួស {"x":0,"y":0})
        """.trimIndent()
    }

    fun parseFromReport(rawResponse: String): GeminiAutoIdPayload? {
        return try {
            val marker = "AUTO_ID_JSON:"
            val markerIdx = rawResponse.indexOf(marker)
            val candidate = if (markerIdx >= 0) {
                rawResponse.substring(markerIdx + marker.length)
            } else {
                rawResponse
            }
            val cleaned = candidate
                .replace("```json", "")
                .replace("```", "")
                .trim()
            val startIdx = cleaned.indexOf('{')
            val endIdx = cleaned.lastIndexOf('}')
            if (startIdx < 0 || endIdx <= startIdx) return null
            val obj = JSONObject(cleaned.substring(startIdx, endIdx + 1))

            fun readPt(key: String): Pt? {
                if (!obj.has(key) || obj.isNull(key)) return null
                val p = obj.getJSONObject(key)
                val x = p.optDouble("x", Double.NaN)
                val y = p.optDouble("y", Double.NaN)
                if (x.isNaN() || y.isNaN() || (x == 0.0 && y == 0.0)) return null
                return Pt(x.toFloat(), y.toFloat())
            }

            GeminiAutoIdPayload(
                aimLineId = obj.optString("aimLineId", "AIM_LINE_MAIN"),
                cueBallPt = readPt("cueBall"),
                aimEndPt = readPt("aimEnd"),
                contactBallId = if (obj.isNull("contactBallId")) null else obj.optString("contactBallId"),
                contactBallPt = readPt("contactBall")
            )
        } catch (_: Exception) {
            null
        }
    }
}
