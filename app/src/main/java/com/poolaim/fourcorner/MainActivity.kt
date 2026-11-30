package com.poolaim.fourcorner

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.math.hypot

class MainActivity : Activity() {
    private lateinit var preview: ImageView
    private lateinit var status: TextView
    private var sourceBitmap: Bitmap? = null
    private val pickCode = 4102
    private val exportCode = 4103
    private val captureCode = 4104
    private val datasetAssetRoot = "training_dataset"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(18, 18, 18, 18)
            setBackgroundColor(Color.rgb(12, 20, 30))
        }
        val scroll = ScrollView(this)
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, 0, 12)
        }
        val title = TextView(this).apply {
            text = "POOL AI ROBOT · 6-POCKET & LINE ASSIST v11"
            textSize = 20f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
            setPadding(4, 12, 4, 12)
        }
        status = TextView(this).apply {
            text = "Ready · 6-Pocket Vision + Clean Guideline Overlay"
            textSize = 14f; setTextColor(Color.rgb(120, 230, 190))
            setPadding(6, 10, 6, 10)
        }
        val startLive = Button(this).apply {
            text = "START LIVE SCREEN ANALYSIS"
            setOnClickListener { startLiveAssist() }
        }
        val stopLive = Button(this).apply {
            text = "STOP LIVE ANALYSIS"
            setOnClickListener { stopLiveAssist() }
        }
        val pick = Button(this).apply {
            text = "TEST: Upload 8 Ball Pool screenshot"
            setOnClickListener { openImagePicker() }
        }
        val analyze = Button(this).apply {
            text = "Analyze uploaded image"
            setOnClickListener { analyzeCurrentImage() }
        }
        val export = Button(this).apply {
            text = "Download training data ZIP"
            setOnClickListener { createDatasetZip() }
        }
        preview = ImageView(this).apply {
            adjustViewBounds = true; scaleType = ImageView.ScaleType.FIT_CENTER
            setBackgroundColor(Color.rgb(22, 35, 48)); minimumHeight = 320
        }
        val note = TextView(this).apply {
            text = "LIVE MODE: Automatically detects the 8 Ball Pool table and all 6 pockets (4 corners + 2 middle pockets), and draws clean aiming/pocket guidelines without text clutter on your screen."
            textSize = 13f; setTextColor(Color.LTGRAY); setPadding(4, 12, 4, 12)
        }
        content.addView(title); content.addView(status)
        content.addView(startLive); content.addView(stopLive)
        content.addView(pick); content.addView(analyze); content.addView(export)
        content.addView(preview, LinearLayout.LayoutParams(-1, -2))
        content.addView(note)
        scroll.addView(content)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
    }

    private fun startLiveAssist() {
        if (!Settings.canDrawOverlays(this)) {
            val i = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
            startActivity(i)
            Toast.makeText(this, "Allow display over other apps, then tap START again", Toast.LENGTH_LONG).show()
            return
        }
        val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        startActivityForResult(manager.createScreenCaptureIntent(), captureCode)
    }

    private fun stopLiveAssist() {
        stopService(Intent(this, ScreenCaptureService::class.java))
        stopService(Intent(this, DrawingOverlayService::class.java))
        status.text = "Live analysis stopped"
    }

    @Deprecated("Deprecated by Android but retained for broad API compatibility")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK || data == null) return
        when (requestCode) {
            captureCode -> {
                startService(Intent(this, DrawingOverlayService::class.java))
                val service = Intent(this, ScreenCaptureService::class.java).apply {
                    putExtra(ScreenCaptureService.EXTRA_RESULT_CODE, resultCode)
                    putExtra(ScreenCaptureService.EXTRA_RESULT_DATA, data)
                }
                try {
                    startForegroundService(service)
                    status.text = "Live 6-pocket & guideline overlay active"
                } catch (e: Exception) {
                    status.text = "Could not start capture: ${e.message}"
                    Toast.makeText(this, status.text, Toast.LENGTH_LONG).show()
                }
            }
            pickCode -> loadSelectedImage(data.data ?: return)
            exportCode -> exportDatasetTo(data.data ?: return)
        }
    }

    private fun openImagePicker() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE); type = "image/*"
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivityForResult(intent, pickCode)
    }

    private fun createDatasetZip() {
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE); type = "application/zip"
            putExtra(Intent.EXTRA_TITLE, "pool-ai-robot-training-dataset.zip")
        }
        startActivityForResult(intent, exportCode)
    }

    private fun loadSelectedImage(uri: Uri) {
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

    private fun exportDatasetTo(uri: Uri) {
        try {
            contentResolver.openOutputStream(uri)?.use { output ->
                ZipOutputStream(output).use { zip -> addAssetTreeToZip(zip, datasetAssetRoot, datasetAssetRoot) }
            } ?: error("Cannot create output file")
            status.text = "Dataset ZIP exported"
            Toast.makeText(this, "Training dataset ZIP saved", Toast.LENGTH_LONG).show()
        } catch (e: Exception) {
            status.text = "Dataset export failed"
            Toast.makeText(this, "ZIP export error: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun addAssetTreeToZip(zip: ZipOutputStream, assetPath: String, zipPath: String) {
        val children = assets.list(assetPath) ?: emptyArray()
        for (child in children) {
            val childAsset = "$assetPath/$child"; val childZip = "$zipPath/$child"
            val nested = assets.list(childAsset) ?: emptyArray()
            if (nested.isNotEmpty()) addAssetTreeToZip(zip, childAsset, childZip)
            else {
                zip.putNextEntry(ZipEntry(childZip))
                assets.open(childAsset).use { it.copyTo(zip) }
                zip.closeEntry()
            }
        }
    }

    private fun analyzeCurrentImage() {
        val bitmap = sourceBitmap ?: run {
            Toast.makeText(this, "Upload a screenshot first", Toast.LENGTH_SHORT).show(); return
        }
        status.text = "Analyzing 6 pockets & guidelines…"
        Thread {
            try {
                val result = OfflineBallVision.detect(bitmap)
                val rendered = bitmap.copy(Bitmap.Config.ARGB_8888, true)
                val canvas = Canvas(rendered)
                val scale = bitmap.width / 1000f

                val tablePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE; strokeWidth = 2f * scale; color = Color.argb(140, 0, 255, 170)
                }
                val pocketPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE; strokeWidth = 3f * scale; color = Color.rgb(0, 255, 136)
                }
                val ballPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE; strokeWidth = 2.6f * scale; color = Color.YELLOW
                }
                val cuePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE; strokeWidth = 3.2f * scale; color = Color.WHITE
                }
                val aimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE; strokeWidth = 2.5f * scale; color = Color.WHITE
                    pathEffect = DashPathEffect(floatArrayOf(12f * scale, 8f * scale), 0f)
                }
                val pocketLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE; strokeWidth = 2.8f * scale; color = Color.CYAN
                }

                if (result.table.valid) {
                    canvas.drawRect(result.table.toRectF(), tablePaint)
                }
                result.pockets.forEach { p ->
                    canvas.drawCircle(p.x, p.y, p.radius, pocketPaint)
                }
                val cue = result.balls.firstOrNull { it.label == "CUE" }
                result.balls.forEach { b ->
                    canvas.drawCircle(b.x, b.y, b.radius + 2f * scale, if (b === cue) cuePaint else ballPaint)
                }

                if (cue != null && result.pockets.size == 6) {
                    for (b in result.balls) {
                        if (b === cue) continue
                        for (p in result.pockets) {
                            val dx = p.x - b.x; val dy = p.y - b.y
                            val dist = hypot(dx, dy)
                            if (dist < 1f) continue
                            val ux = dx / dist; val uy = dy / dist
                            val gx = b.x - ux * (cue.radius + b.radius)
                            val gy = b.y - uy * (cue.radius + b.radius)
                            val cdx = gx - cue.x; val cdy = gy - cue.y
                            val cdist = hypot(cdx, cdy)
                            if (cdist < 1f) continue
                            val dot = (cdx / cdist) * ux + (cdy / cdist) * uy
                            if (dot > 0.45f) {
                                canvas.drawLine(cue.x, cue.y, gx, gy, aimPaint)
                                canvas.drawLine(b.x, b.y, p.x, p.y, pocketLinePaint)
                            }
                        }
                    }
                }

                runOnUiThread {
                    preview.setImageBitmap(rendered)
                    status.text = result.note
                    Toast.makeText(this, result.note, Toast.LENGTH_LONG).show()
                }
            } catch (e: Exception) {
                runOnUiThread { status.text = "Analysis failed: ${e.message}" }
            }
        }.start()
    }
}
