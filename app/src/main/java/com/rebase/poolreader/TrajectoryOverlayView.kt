package com.rebase.poolreader

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RectF
import android.view.View

class TrajectoryOverlayView(context: Context) : View(context) {

    // Screen-space rectangle of the playable table felt (calibrated by user in MainActivity)
    var tableScreenRect = RectF(180f, 140f, 1740f, 940f)

    private var packedData: FloatArray? = null
    private var statusMessage: String = "Waiting..."

    private val cuePrePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        strokeWidth = 4f
        style = Paint.Style.STROKE
    }

    private val objectPathPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.GREEN
        strokeWidth = 5f
        style = Paint.Style.STROKE
    }

    private val cuePostPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.CYAN
        strokeWidth = 3.5f
        style = Paint.Style.STROKE
        pathEffect = DashPathEffect(floatArrayOf(14f, 10f), 0f)
    }

    private val ghostBallPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.YELLOW
        strokeWidth = 3f
        style = Paint.Style.STROKE
    }

    private val statusBgPaint = Paint().apply {
        color = Color.argb(160, 0, 0, 0)
        style = Paint.Style.FILL
    }

    private val statusTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 30f
    }

    fun updateFrame(data: FloatArray?, status: String) {
        packedData = data
        statusMessage = status
        invalidate()
    }

    private fun mapX(tx: Float, minX: Float, maxX: Float): Float {
        val span = (maxX - minX).takeIf { it > 1e-4f } ?: 1f
        val norm = (tx - minX) / span
        return tableScreenRect.left + norm * tableScreenRect.width()
    }

    private fun mapY(ty: Float, minY: Float, maxY: Float): Float {
        val span = (maxY - minY).takeIf { it > 1e-4f } ?: 1f
        val norm = (ty - minY) / span
        return tableScreenRect.top + norm * tableScreenRect.height()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)

        val data = packedData
        val statusCode = if (data != null && data.isNotEmpty()) data[0].toInt() else -1

        // Draw compact status pill at top-left
        val label = if (statusCode == 0 && data != null && data.size >= 12) {
            val powerPct = (data[5] * 100f).toInt().coerceIn(0, 100)
            "PoolReader | Power: $powerPct%"
        } else {
            "PoolReader | $statusMessage"
        }
        val textWidth = statusTextPaint.measureText(label)
        canvas.drawRoundRect(20f, 20f, 44f + textWidth, 72f, 10f, 10f, statusBgPaint)
        canvas.drawText(label, 32f, 56f, statusTextPaint)

        if (statusCode != 0 || data == null || data.size < 12) {
            return
        }

        val minX = data[1]
        val maxX = data[2]
        val minY = data[3]
        val maxY = data[4]
        val hitBall = data[6] > 0.5f
        val ghostX = data[7]
        val ghostY = data[8]
        val n1 = data[9].toInt().coerceAtLeast(0)
        val n2 = data[10].toInt().coerceAtLeast(0)
        val n3 = data[11].toInt().coerceAtLeast(0)

        val expectedSize = 12 + (n1 + n2 + n3) * 4
        if (data.size < expectedSize) return

        var idx = 12
        fun drawSegments(count: Int, paint: Paint) {
            for (i in 0 until count) {
                val sx = mapX(data[idx], minX, maxX)
                val sy = mapY(data[idx + 1], minY, maxY)
                val ex = mapX(data[idx + 2], minX, maxX)
                val ey = mapY(data[idx + 3], minY, maxY)
                canvas.drawLine(sx, sy, ex, ey, paint)
                idx += 4
            }
        }

        drawSegments(n1, cuePrePaint)
        drawSegments(n2, objectPathPaint)
        drawSegments(n3, cuePostPaint)

        if (hitBall) {
            val gx = mapX(ghostX, minX, maxX)
            val gy = mapY(ghostY, minY, maxY)
            canvas.drawCircle(gx, gy, 16f, ghostBallPaint)
        }
    }
}
