package com.poolaim.fourcorner

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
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
            text = "POOL AI ROBOT · LIVE ASSIST v8"
            textSize = 21f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
            setPadding(4, 12, 4, 12)
        }
        status = TextView(this).apply {
            text = "Ready · Local processing · No API key required"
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
        val calibration = Button(this).apply {
            text = "6-POINT TABLE CALIBRATION"
            setOnClickListener { startActivity(Intent(this@MainActivity, CalibrationActivity::class.java)) }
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
            text = "LIVE MODE: Android will ask permission to share the screen. Open 8 Ball Pool after granting permission. The app analyzes frames locally and displays candidate circles/guide lines in a floating overlay. It does not tap, aim, or shoot for you. Detection is a prototype and can be wrong; verify every marker. Stop from this screen or the persistent notification."
            textSize = 13f; setTextColor(Color.LTGRAY); setPadding(4, 12, 4, 12)
        }
        content.addView(title); content.addView(status)
        content.addView(startLive); content.addView(stopLive)
        content.addView(calibration)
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
                    status.text = "Live screen capture active · local analysis"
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
        status.text = "Analyzing locally…"
        Thread {
            try {
                val result = OfflineBallVision.detect(bitmap)
                val rendered = bitmap.copy(Bitmap.Config.ARGB_8888, true)
                val canvas = Canvas(rendered)
                val scale = bitmap.width / 1000f
                val circle = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE; strokeWidth = 2.8f * scale; color = Color.YELLOW
                }
                val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.WHITE; textSize = 15f * scale; isFakeBoldText = true
                    setShadowLayer(3f * scale, 1f, 1f, Color.BLACK)
                }
                result.balls.forEach { b ->
                    canvas.drawCircle(b.x, b.y, b.radius + 3f * scale, circle)
                    canvas.drawText(b.label, b.x + b.radius, b.y - b.radius, text)
                }
                runOnUiThread {
                    preview.setImageBitmap(rendered)
                    status.text = "Found ${result.balls.size} color/shape candidates"
                    Toast.makeText(this, result.note, Toast.LENGTH_LONG).show()
                }
            } catch (e: Exception) {
                runOnUiThread { status.text = "Analysis failed: ${e.message}" }
            }
        }.start()
    }
}
