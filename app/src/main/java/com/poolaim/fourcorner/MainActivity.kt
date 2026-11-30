package com.poolaim.fourcorner

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class MainActivity : Activity() {
    private lateinit var status: TextView
    private val exportCode = 4103
    private val captureCode = 4104
    private val datasetAssetRoot = "training_dataset"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 24, 24, 24)
            setBackgroundColor(Color.rgb(12, 20, 30))
        }
        val scroll = ScrollView(this)
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, 0, 16)
        }
        val title = TextView(this).apply {
            text = "POOL AI ROBOT · REAL-TIME 6-POCKET ASSIST v12"
            textSize = 20f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(4, 16, 4, 16)
        }
        status = TextView(this).apply {
            text = "Ready · Auto-calibrates table size, 6 pockets & live white aim line"
            textSize = 14f
            setTextColor(Color.rgb(120, 230, 190))
            setPadding(6, 12, 6, 16)
        }
        val startLive = Button(this).apply {
            text = "START LIVE SCREEN ANALYSIS"
            setOnClickListener { startLiveAssist() }
        }
        val stopLive = Button(this).apply {
            text = "STOP LIVE ANALYSIS"
            setOnClickListener { stopLiveAssist() }
        }
        val export = Button(this).apply {
            text = "Download training data ZIP"
            setOnClickListener { createDatasetZip() }
        }
        val note = TextView(this).apply {
            text = "របៀបប្រើ៖
" +
                "1. ចុច START LIVE SCREEN ANALYSIS ហើយអនុញ្ញាត Screen Capture។
" +
                "2. បើកហ្គេម 8 Ball Pool (ផ្ដេកអេក្រង់)៖ កម្មវិធីនឹងស្គាល់ទំហំតុក្នុងទូរស័ព្ទ រន្ធទាំង 6 គ្រាប់បាល់ និងតាមដានបន្ទាត់សរពេលតម្រង់ប៉ះគោលដៅដោយស្វ័យប្រវត្តិ (Real-Time)។
" +
                "3. ចុច STOP LIVE ANALYSIS ឬប៊ូតុង ✕ លើអេក្រង់ដើម្បីបិទ។"
            textSize = 13.5f
            setTextColor(Color.LTGRAY)
            setPadding(6, 18, 6, 12)
        }

        val btnLp = LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = 10
            bottomMargin = 10
        }
        content.addView(title)
        content.addView(status)
        content.addView(startLive, btnLp)
        content.addView(stopLive, btnLp)
        content.addView(export, btnLp)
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
                    status.text = "Live real-time analysis active · Open 8 Ball Pool"
                } catch (e: Exception) {
                    status.text = "Could not start capture: ${e.message}"
                    Toast.makeText(this, status.text, Toast.LENGTH_LONG).show()
                }
            }
            exportCode -> exportDatasetTo(data.data ?: return)
        }
    }

    private fun createDatasetZip() {
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "application/zip"
            putExtra(Intent.EXTRA_TITLE, "pool-ai-robot-training-dataset.zip")
        }
        startActivityForResult(intent, exportCode)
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
            val childAsset = "$assetPath/$child"
            val childZip = "$zipPath/$child"
            val nested = assets.list(childAsset) ?: emptyArray()
            if (nested.isNotEmpty()) addAssetTreeToZip(zip, childAsset, childZip)
            else {
                zip.putNextEntry(ZipEntry(childZip))
                assets.open(childAsset).use { it.copyTo(zip) }
                zip.closeEntry()
            }
        }
    }
}
