package com.poolcv.whitelinedetector

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {

    private val reqOverlay = 2001
    private val reqCapture = 2002

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(64, 64, 64, 64)
            setBackgroundColor(Color.parseColor("#0B0F17"))
        }

        val title = TextView(this).apply {
            text = "8 Ball Pool — Live White Line CV"
            textSize = 20f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
        }

        val idLabel = TextView(this).apply {
            text = "App ID: ${WhiteLineIds.APP_ID}\nDetector: ${WhiteLineIds.DETECTOR_ID_MAIN_LINE}"
            textSize = 12f
            setTextColor(Color.parseColor("#94A3B8"))
            gravity = Gravity.CENTER
            setPadding(0, 16, 0, 48)
        }

        val btnStart = Button(this).apply {
            text = "Start Live Screen Overlay"
            setBackgroundColor(Color.parseColor("#059669"))
            setTextColor(Color.WHITE)
            setPadding(48, 32, 48, 32)
            setOnClickListener { startFlow() }
        }

        val spacer = TextView(this).apply { height = 24 }

        val btnStop = Button(this).apply {
            text = "Stop Overlay"
            setBackgroundColor(Color.parseColor("#334155"))
            setTextColor(Color.WHITE)
            setPadding(48, 28, 48, 28)
            setOnClickListener {
                startService(Intent(this@MainActivity, LiveCaptureService::class.java).apply {
                    action = LiveCaptureService.ACTION_STOP
                })
                Toast.makeText(this@MainActivity, "Overlay Stopped", Toast.LENGTH_SHORT).show()
            }
        }

        root.addView(title)
        root.addView(idLabel)
        root.addView(btnStart)
        root.addView(spacer)
        root.addView(btnStop)
        setContentView(root)
    }

    private fun startFlow() {
        if (!Settings.canDrawOverlays(this)) {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")
            )
            @Suppress("DEPRECATION")
            startActivityForResult(intent, reqOverlay)
            Toast.makeText(this, "សូមអនុញ្ញាត 'Display over other apps'", Toast.LENGTH_LONG).show()
            return
        }
        val mgr = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        @Suppress("DEPRECATION")
        startActivityForResult(mgr.createScreenCaptureIntent(), reqCapture)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == reqOverlay) {
            if (Settings.canDrawOverlays(this)) startFlow()
        } else if (requestCode == reqCapture && resultCode == RESULT_OK && data != null) {
            val svc = Intent(this, LiveCaptureService::class.java).apply {
                action = LiveCaptureService.ACTION_START
                putExtra(LiveCaptureService.EXTRA_RESULT_CODE, resultCode)
                putExtra(LiveCaptureService.EXTRA_RESULT_DATA, data)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(svc)
            else startService(svc)
            moveTaskToBack(true)
        }
    }
}
