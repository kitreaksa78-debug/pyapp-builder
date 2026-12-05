package com.rebase.poolreader

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RectF
import android.view.View

class TrajectoryOverlayView(context: Context) : View(context) {

    var tableScreenRect = RectF(180f, 140f, 1740f, 940f)
    var showLines: Boolean = true
    var debugMode: Boolean = true
    var flipY: Boolean = false

    private var packedData: FloatArray? = null
    private var statusMessage: String = "Waiting..."

    private val cuePrePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        strokeWidth = 4f
        style = Paint.Style.STROKE
    }

    private val legalObjectPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.GREEN
        strokeWidth = 5f
        style = Paint.Style.STROKE
    }

    private val illegalObjectPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.RED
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

    private val debugBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(180, 0, 255, 255)
        strokeWidth = 2.5f
        style = Paint.Style.STROKE
    }

    private val debugBallPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(200, 255, 165, 0)
        strokeWidth = 2.5f
        style = Paint.Style.STROKE
    }

    private val debugPocketPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(200, 144, 238, 144)
        strokeWidth = 2.5f
        style = Paint.Style.STROKE
    }

    private val pocketHitPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.GREEN
        strokeWidth = 4f
        style = Paint.Style.STROKE
    }

    private val scratchPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.RED
        strokeWidth = 4f
        style = Paint.Style.STROKE
    }

    private val statusBgPaint = Paint().apply {
        color = Color.argb(170, 0, 0, 0)
        style = Paint.Style.FILL
    }

    private val statusTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 26f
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
        val norm = if (flipY) (maxY - ty) / span else (ty - minY) / span
        return tableScreenRect.top + norm * tableScreenRect.height()
    }

    private fun scaleRadius(r: Float, minX: Float, maxX: Float): Float {
        val span = (maxX - minX).takeIf { it > 1e-4f } ?: 1f
        return (r / span) * tableScreenRect.width()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)

        if (debugMode) {
            canvas.drawRect(tableScreenRect, debugBorderPaint)
        }

        val data = packedData
        val statusCode = if (data != null && data.isNotEmpty()) data[0].toInt() else -1
        val isAiming = data != null && data.size >= 18 && data[9] > 0.5f

        val label = if (!showLines) {
            "PoolReader | Paused"
        } else if (statusCode == 0 && data != null && data.size >= 18) {
            if (!isAiming) {
                "PoolReader | Waiting for aim"
            } else {
                val powerPct = (data[5] * 100f).toInt().coerceIn(0, 100)
                val legalTag = if (data[10] > 0.5f) "" else " | WRONG BALL"
                val pocketTag = if (data[11] > 0.5f) " | POCKET" else ""
                val scratchTag = if (data[12] > 0.5f) " | SCRATCH" else ""
                "PoolReader | $statusMessage | Power: $powerPct%$legalTag$pocketTag$scratchTag"
            }
        } else {
            "PoolReader | $statusMessage"
        }

        val textWidth = statusTextPaint.measureText(label)
        canvas.drawRoundRect(20f, 20f, 44f + textWidth, 68f, 10f, 10f, statusBgPaint)
        canvas.drawText(label, 32f, 52f, statusTextPaint)

        if (!showLines || statusCode != 0 || data == null || data.size < 18 || !isAiming) {
            return
        }

        val minX = data[1]
        val maxX = data[2]
        val minY = data[3]
        val maxY = data[4]
        val hitBall = data[6] > 0.5f
        val ghostX = data[7]
        val ghostY = data[8]
        val legalTarget = data[10] > 0.5f
        val objectPocketed = data[11] > 0.5f
        val cueScratched = data[12] > 0.5f
        val n1 = data[13].toInt().coerceAtLeast(0)
        val n2 = data[14].toInt().coerceAtLeast(0)
        val n3 = data[15].toInt().coerceAtLeast(0)
        val nb = data[16].toInt().coerceAtLeast(0)
        val np = data[17].toInt().coerceAtLeast(0)

        val expectedSize = 18 + (n1 + n2 + n3) * 4 + nb * 4 + np * 3
        if (data.size < expectedSize) return

        var idx = 18
        var lastObjEndX = 0f
        var lastObjEndY = 0f
        var lastCueEndX = 0f
        var lastCueEndY = 0f

        fun drawSegments(count: Int, paint: Paint, recordCueEnd: Boolean, recordObjEnd: Boolean) {
            for (i in 0 until count) {
                val sx = mapX(data[idx], minX, maxX)
                val sy = mapY(data[idx + 1], minY, maxY)
                val ex = mapX(data[idx + 2], minX, maxX)
                val ey = mapY(data[idx + 3], minY, maxY)
                canvas.drawLine(sx, sy, ex, ey, paint)
                if (recordCueEnd) {
                    lastCueEndX = ex
                    lastCueEndY = ey
                }
                if (recordObjEnd) {
                    lastObjEndX = ex
                    lastObjEndY = ey
                }
                idx += 4
            }
        }

        drawSegments(n1, cuePrePaint, recordCueEnd = true, recordObjEnd = false)
        drawSegments(n2, if (legalTarget) legalObjectPaint else illegalObjectPaint, recordCueEnd = false, recordObjEnd = true)
        drawSegments(n3, cuePostPaint, recordCueEnd = true, recordObjEnd = false)

        if (debugMode) {
            for (i in 0 until nb) {
                val bx = mapX(data[idx + 1], minX, maxX)
                val by = mapY(data[idx + 2], minY, maxY)
                val br = scaleRadius(data[idx + 3], minX, maxX).coerceAtLeast(8f)
                canvas.drawCircle(bx, by, br, debugBallPaint)
                idx += 4
            }
            for (i in 0 until np) {
                val px = mapX(data[idx], minX, maxX)
                val py = mapY(data[idx + 1], minY, maxY)
                val pr = scaleRadius(data[idx + 2], minX, maxX).coerceAtLeast(10f)
                canvas.drawCircle(px, py, pr, debugPocketPaint)
                idx += 3
            }
        }

        if (hitBall) {
            val gx = mapX(ghostX, minX, maxX)
            val gy = mapY(ghostY, minY, maxY)
            canvas.drawCircle(gx, gy, 16f, ghostBallPaint)
        }

        if (objectPocketed && n2 > 0) {
            canvas.drawCircle(lastObjEndX, lastObjEndY, 20f, pocketHitPaint)
        }

        if (cueScratched && (n1 > 0 || n3 > 0)) {
            canvas.drawCircle(lastCueEndX, lastCueEndY, 20f, scratchPaint)
        }
    }
}
