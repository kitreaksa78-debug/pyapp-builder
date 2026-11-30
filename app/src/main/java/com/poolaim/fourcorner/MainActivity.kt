package com.poolaim.fourcorner

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.os.Bundle
import android.view.Gravity
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

/** Offline screenshot analyzer. It never sends images to a server or controls the game. */
class MainActivity : Activity() {
    private lateinit var preview: ImageView
    private lateinit var status: TextView
    private var sourceBitmap: Bitmap? = null
    private val pickCode = 4102

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(18, 18, 18, 18)
            setBackgroundColor(Color.rgb(12, 20, 30))
        }
        val title = TextView(this).apply {
            text = "POOL AI ROBOT · OFFLINE"
            textSize = 21f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(4, 12, 4, 12)
        }
        status = TextView(this).apply {
            text = "Ready · No API · Internet not required"
            textSize = 14f
            setTextColor(Color.rgb(120, 230, 190))
            setPadding(6, 10, 6, 10)
        }
        val pick = Button(this).apply {
            text = "1. Select pool screenshot"
            setOnClickListener { openImagePicker() }
        }
        val analyze = Button(this).apply {
            text = "2. Analyze balls + show 6 directions"
            setOnClickListener { analyzeCurrentImage() }
        }
        preview = ImageView(this).apply {
            adjustViewBounds = true
            scaleType = ImageView.ScaleType.FIT_CENTER
            setBackgroundColor(Color.rgb(22, 35, 48))
        }
        val note = TextView(this).apply {
            text = "Offline prototype: detects likely ball-colored circles in a selected screenshot and draws up to 6 guide lines. Results depend on image quality and may need manual verification. This is not a trained AI model yet."
            textSize = 13f
            setTextColor(Color.LTGRAY)
            setPadding(4, 12, 4, 12)
        }
        root.addView(title)
        root.addView(status)
        root.addView(pick)
        root.addView(analyze)
        root.addView(preview, LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(note)
        setContentView(root)
    }

    private fun openImagePicker() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "image/*"
        }
        startActivityForResult(intent, pickCode)
    }

    @Deprecated("Deprecated by Android but kept for broad project compatibility")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == pickCode && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            try {
                contentResolver.openInputStream(uri)?.use { stream ->
                    val raw = BitmapFactory.decodeStream(stream) ?: error("Cannot read image")
                    val maxW = 1400
                    sourceBitmap = if (raw.width > maxW) {
                        val h = (raw.height * maxW.toFloat() / raw.width).toInt().coerceAtLeast(1)
                        Bitmap.createScaledBitmap(raw, maxW, h, true)
                    } else raw
                    preview.setImageBitmap(sourceBitmap)
                    status.text = "Screenshot loaded · Tap Analyze"
                }
            } catch (e: Exception) {
                Toast.makeText(this, "Image error: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun analyzeCurrentImage() {
        val bitmap = sourceBitmap ?: run {
            Toast.makeText(this, "Select a screenshot first", Toast.LENGTH_SHORT).show()
            return
        }
        status.text = "Analyzing locally…"
        Thread {
            val result = OfflineBallVision.detect(bitmap)
            val rendered = bitmap.copy(Bitmap.Config.ARGB_8888, true)
            val canvas = Canvas(rendered)
            val scale = bitmap.width / 1000f
            val ballPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE; strokeWidth = 2.8f * scale; color = Color.YELLOW
            }
            val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE; strokeWidth = 2.4f * scale; color = Color.CYAN
            }
            val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE; textSize = 15f * scale; isFakeBoldText = true
                setShadowLayer(3f * scale, 1f, 1f, Color.BLACK)
            }
            result.balls.forEachIndexed { index, ball ->
                val r = ball.radius
                canvas.drawCircle(ball.x, ball.y, r + 3f * scale, ballPaint)
                canvas.drawText(ball.label, ball.x + r, ball.y - r, labelPaint)
            }
            val cue = result.balls.firstOrNull { it.label == "WHITE?" }
            var lineCount = 0
            if (cue != null) {
                result.balls.filter { it !== cue }
                    .sortedBy { (it.x - cue.x) * (it.x - cue.x) + (it.y - cue.y) * (it.y - cue.y) }
                    .take(6).forEachIndexed { i, ball ->
                        canvas.drawLine(cue.x, cue.y, ball.x, ball.y, linePaint)
                        canvas.drawText("${i + 1}", ball.x, ball.y + 18f * scale, labelPaint)
                        lineCount++
                    }
            }
            runOnUiThread {
                preview.setImageBitmap(rendered)
                status.text = "Found ${result.balls.size} candidates · $lineCount guide lines · Offline"
                Toast.makeText(this, result.note, Toast.LENGTH_LONG).show()
            }
        }.start()
    }
}
