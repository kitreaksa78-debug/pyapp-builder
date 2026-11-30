package com.poolaim.fourcorner

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.net.Uri
import android.os.Bundle
import android.view.MotionEvent
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.min

class CalibrationActivity : Activity() {
    private val pickCode = 8201
    private lateinit var info: TextView
    private lateinit var board: CalibrationBoard
    private var image: Bitmap? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(14, 14, 14, 14)
            setBackgroundColor(Color.rgb(12, 20, 30))
        }
        val title = TextView(this).apply {
            text = "6-POINT TABLE CALIBRATION"
            textSize = 20f; setTextColor(Color.WHITE); setPadding(4, 8, 4, 8)
        }
        info = TextView(this).apply {
            text = "1) Load a clear 8 Ball Pool screenshot. 2) Drag points 1–6 onto the inner playing-area edge. 3) Save."
            textSize = 14f; setTextColor(Color.LTGRAY); setPadding(4, 6, 4, 8)
        }
        val load = Button(this).apply {
            text = "LOAD GAME SCREENSHOT"
            setOnClickListener { chooseImage() }
        }
        board = CalibrationBoard(this) { count ->
            info.text = if (count == 6) "6 points ready · Adjust each marker, then Save Calibration." else "Load a screenshot to begin calibration."
        }
        val save = Button(this).apply {
            text = "SAVE CALIBRATION"
            setOnClickListener { saveCalibration() }
        }
        val reset = Button(this).apply {
            text = "RESET SIX POINTS"
            setOnClickListener { board.resetPoints(); info.text = "Points reset. Drag them onto the table boundary." }
        }
        val details = TextView(this).apply {
            text = "Point layout: 1 top-left, 2 top-middle, 3 top-right, 4 bottom-left, 5 bottom-middle, 6 bottom-right. Save stores normalized 0–1 coordinates, so values can be scaled to another screenshot size. Recalibrate if the game layout, orientation, or table position changes. This profile is saved for reference; the current detector is still a prototype and does not yet use these points to correct detections."
            textSize = 12f; setTextColor(Color.rgb(190, 205, 218)); setPadding(4, 10, 4, 10)
        }
        root.addView(title); root.addView(info); root.addView(load)
        root.addView(board, LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(save); root.addView(reset); root.addView(details)
        setContentView(root)
    }

    private fun chooseImage() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE); type = "image/*"
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivityForResult(intent, pickCode)
    }

    @Deprecated("Deprecated by Android but retained for broad API compatibility")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == pickCode && resultCode == RESULT_OK && data?.data != null) {
            try {
                contentResolver.openInputStream(data.data!!)?.use {
                    val decoded = BitmapFactory.decodeStream(it) ?: error("Image decode failed")
                    image = decoded
                    board.setImage(decoded)
                    info.text = "Screenshot loaded (${decoded.width}×${decoded.height}). Drag all six numbered points to the inside edge of the table."
                }
            } catch (e: Exception) {
                Toast.makeText(this, "Could not load image: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun saveCalibration() {
        val bmp = image
        if (bmp == null) {
            Toast.makeText(this, "Load a screenshot first", Toast.LENGTH_SHORT).show()
            return
        }
        val points = board.normalizedPoints()
        if (points.size != 6 || points.any { it.first !in 0f..1f || it.second !in 0f..1f }) {
            Toast.makeText(this, "Check all six points", Toast.LENGTH_SHORT).show()
            return
        }
        // Basic geometry validation: top row above bottom row; points progress left-to-right.
        val valid = points[0].second < points[3].second &&
            points[1].second < points[4].second &&
            points[2].second < points[5].second &&
            points[0].first < points[1].first && points[1].first < points[2].first &&
            points[3].first < points[4].first && points[4].first < points[5].first
        if (!valid) {
            Toast.makeText(this, "Point order looks incorrect. Arrange 1–3 across the top and 4–6 across the bottom.", Toast.LENGTH_LONG).show()
            return
        }
        val arr = JSONArray()
        points.forEach { (x, y) -> arr.put(JSONObject().put("x", x.toDouble()).put("y", y.toDouble())) }
        val prefs = getSharedPreferences("pool_calibration", MODE_PRIVATE)
        prefs.edit()
            .putString("points_normalized", arr.toString())
            .putInt("source_width", bmp.width)
            .putInt("source_height", bmp.height)
            .putString("orientation", if (bmp.width >= bmp.height) "landscape" else "portrait")
            .putBoolean("calibration_saved", true)
            .apply()
        info.text = "Calibration saved · ${bmp.width}×${bmp.height} · ${if (bmp.width >= bmp.height) "Landscape" else "Portrait"}"
        Toast.makeText(this, "Six-point calibration saved on this device", Toast.LENGTH_LONG).show()
    }
}

private class CalibrationBoard(
    context: android.content.Context,
    private val onPointsChanged: (Int) -> Unit
) : View(context) {
    private var bitmap: Bitmap? = null
    private val points = mutableListOf<Pair<Float, Float>>()
    private var active = -1
    private val imageRect = RectF()
    private val imagePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.GREEN; style = Paint.Style.STROKE; strokeWidth = 3f
    }
    private val pointPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.YELLOW; style = Paint.Style.FILL
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.BLACK; textSize = 30f; isFakeBoldText = true; textAlign = Paint.Align.CENTER
    }

    fun setImage(value: Bitmap) {
        bitmap = value
        resetPoints()
    }

    fun resetPoints() {
        points.clear()
        val defaults = listOf(
            .12f to .28f, .50f to .25f, .88f to .28f,
            .12f to .78f, .50f to .81f, .88f to .78f
        )
        points.addAll(defaults)
        invalidate()
        onPointsChanged(points.size)
    }

    fun normalizedPoints(): List<Pair<Float, Float>> = points.toList()

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.drawColor(Color.rgb(22, 35, 48))
        val bmp = bitmap ?: run {
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.LTGRAY; textSize = 17f }
            canvas.drawText("Load screenshot to place six points", 18f, height / 2f, p)
            return
        }
        val scale = min(width.toFloat() / bmp.width, height.toFloat() / bmp.height)
        val w = bmp.width * scale
        val h = bmp.height * scale
        val left = (width - w) / 2f
        val top = (height - h) / 2f
        imageRect.set(left, top, left + w, top + h)
        canvas.drawBitmap(bmp, null, imageRect, imagePaint)

        val xy = points.map { (x, y) ->
            (imageRect.left + x * imageRect.width()) to (imageRect.top + y * imageRect.height())
        }
        if (xy.size == 6) {
            val path = android.graphics.Path().apply {
                moveTo(xy[0].first, xy[0].second)
                lineTo(xy[2].first, xy[2].second)
                lineTo(xy[5].first, xy[5].second)
                lineTo(xy[3].first, xy[3].second)
                close()
            }
            canvas.drawPath(path, linePaint)
            canvas.drawLine(xy[0].first, xy[0].second, xy[1].first, xy[1].second, linePaint)
            canvas.drawLine(xy[1].first, xy[1].second, xy[2].first, xy[2].second, linePaint)
            canvas.drawLine(xy[3].first, xy[3].second, xy[4].first, xy[4].second, linePaint)
            canvas.drawLine(xy[4].first, xy[4].second, xy[5].first, xy[5].second, linePaint)
        }
        xy.forEachIndexed { index, p ->
            canvas.drawCircle(p.first, p.second, 22f, pointPaint)
            canvas.drawText((index + 1).toString(), p.first, p.second + 10f, labelPaint)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val bmp = bitmap ?: return false
        when (event.action) {
            MotionEvent.ACTION_DOWN -> {
                val scale = min(width.toFloat() / bmp.width, height.toFloat() / bmp.height)
                val left = (width - bmp.width * scale) / 2f
                val top = (height - bmp.height * scale) / 2f
                val radius = 44f
                active = points.indices.minByOrNull { i ->
                    val px = left + points[i].first * bmp.width * scale
                    val py = top + points[i].second * bmp.height * scale
                    (px - event.x) * (px - event.x) + (py - event.y) * (py - event.y)
                } ?: -1
                if (active >= 0) {
                    val px = left + points[active].first * bmp.width * scale
                    val py = top + points[active].second * bmp.height * scale
                    if ((px - event.x) * (px - event.x) + (py - event.y) * (py - event.y) > radius * radius) active = -1
                }
                return active >= 0
            }
            MotionEvent.ACTION_MOVE -> {
                if (active >= 0) {
                    val scale = min(width.toFloat() / bmp.width, height.toFloat() / bmp.height)
                    val left = (width - bmp.width * scale) / 2f
                    val top = (height - bmp.height * scale) / 2f
                    val x = ((event.x - left) / (bmp.width * scale)).coerceIn(0f, 1f)
                    val y = ((event.y - top) / (bmp.height * scale)).coerceIn(0f, 1f)
                    points[active] = x to y
                    invalidate()
                    return true
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (active >= 0) { active = -1; performClick(); return true }
            }
        }
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }
}
