package com.example.poolaimassist

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat

class MainActivity : AppCompatActivity() {

    private lateinit var statusText: TextView

    private val projectionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK && result.data != null) {
            try {
                val serviceIntent = Intent(this, OverlayService::class.java).apply {
                    putExtra(OverlayService.EXTRA_RESULT_CODE, result.resultCode)
                    putExtra(OverlayService.EXTRA_RESULT_DATA, result.data)
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    ContextCompat.startForegroundService(this, serviceIntent)
                } else {
                    startService(serviceIntent)
                }
                statusText.text = "Permission received. Starting Aim Assist… Please wait."
                Toast.makeText(this, "Starting Pool Aim Assist…", Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                statusText.text = "Could not start service: ${e.javaClass.simpleName}: ${e.message}"
                Toast.makeText(this, "Service failed to start. Check the message on screen.", Toast.LENGTH_LONG).show()
            }
        } else {
            statusText.text = "Screen-capture permission was not granted. Tap START again."
        }
    }

    private val notifPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (!granted && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            statusText.text = "Notification permission denied. Android may hide the running notification; continue by tapping START."
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 120, 48, 48)
        }

        statusText = TextView(this).apply {
            textSize = 16f
            text = "1) Grant display-over-other-apps permission\n2) Tap START and allow screen capture\n3) Wait for the running notification and floating controls\n4) Open your pool game"
        }
        root.addView(statusText)

        val overlayPermBtn = Button(this).apply {
            text = "GRANT OVERLAY PERMISSION"
            setOnClickListener { requestOverlayPermission() }
        }
        root.addView(overlayPermBtn)

        val startBtn = Button(this).apply {
            text = "START AIM ASSIST"
            setOnClickListener { startFlow() }
        }
        root.addView(startBtn)

        val stopBtn = Button(this).apply {
            text = "STOP AIM ASSIST"
            setOnClickListener {
                stopService(Intent(this@MainActivity, OverlayService::class.java))
                statusText.text = "Stop requested."
            }
        }
        root.addView(stopBtn)

        setContentView(root)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ActivityCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    private fun requestOverlayPermission() {
        if (!Settings.canDrawOverlays(this)) {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")
            )
            startActivity(intent)
        } else {
            statusText.text = "Overlay permission is already granted."
        }
    }

    private fun startFlow() {
        if (!Settings.canDrawOverlays(this)) {
            statusText.text = "Please grant overlay permission first, then return and tap START."
            requestOverlayPermission()
            return
        }
        val projectionManager = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        statusText.text = "Waiting for screen-capture permission…"
        projectionLauncher.launch(projectionManager.createScreenCaptureIntent())
    }
}
