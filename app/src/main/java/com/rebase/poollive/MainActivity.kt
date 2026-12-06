package com.rebase.poollive

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.graphics.Typeface
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

class MainActivity : Activity() {
    private lateinit var statusView: TextView
    private lateinit var calibration: Calibration
    private val handler = Handler(Looper.getMainLooper())

    private val refresh = object : Runnable {
        override fun run() {
            statusView.text = buildStatus()
            handler.postDelayed(this, 500)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        calibration = Calibration(this)

        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 48, 32, 32)
        }
        statusView = TextView(this).apply { typeface = Typeface.MONOSPACE; textSize = 12f }
        column.addView(statusView)

        fun button(label: String, action: () -> Unit) {
            column.addView(Button(this).apply { text = label; setOnClickListener { action() } })
        }
        button("1. Grant overlay permission") {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        }
        button("2. Start overlay") { startOverlay(null) }
        button("3. Calibrate table rectangle") { startOverlay(OverlayService.ACTION_CALIBRATE) }
        button("Stop overlay") {
            if (OverlayService.running) {
                startService(Intent(this, OverlayService::class.java).setAction(OverlayService.ACTION_STOP))
            }
        }

        fun toggle(label: String, initial: Boolean, apply: (Boolean) -> Unit) {
            column.addView(CheckBox(this).apply {
                text = label
                isChecked = initial
                setOnCheckedChangeListener { _, checked ->
                    apply(checked)
                    calibration.save()
                    if (OverlayService.running) {
                        startService(Intent(this@MainActivity, OverlayService::class.java)
                            .setAction(OverlayService.ACTION_RELOAD_CALIBRATION))
                    }
                }
            })
        }
        toggle("Swap axes (game x runs along screen vertical)", calibration.swapAxes) { calibration.swapAxes = it }
        toggle("Flip horizontal", calibration.flipX) { calibration.flipX = it }
        toggle("Flip vertical", calibration.flipY) { calibration.flipY = it }

        setContentView(ScrollView(this).apply { addView(column) })

        if (Build.VERSION.SDK_INT >= 33) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
    }

    override fun onResume() {
        super.onResume()
        calibration.reload()
        handler.post(refresh)
    }

    override fun onPause() {
        handler.removeCallbacks(refresh)
        super.onPause()
    }

    private fun startOverlay(action: String?) {
        if (!Settings.canDrawOverlays(this)) {
            statusView.text = "Overlay permission is not granted yet."
            return
        }
        val intent = Intent(this, OverlayService::class.java)
        if (action != null) intent.action = action
        startForegroundService(intent)
    }

    private fun buildStatus(): String {
        val cfg = LiveConfigLoader.load(this)
        val sb = StringBuilder()
        sb.append("overlay permission: ").append(Settings.canDrawOverlays(this)).append('\n')
        sb.append("overlay running: ").append(OverlayService.running).append('\n')
        sb.append("status: ").append(OverlayService.statusLine).append('\n')
        sb.append("calibrated: ").append(calibration.isSet).append('\n')
        sb.append("config source: ").append(cfg.source).append('\n')
        sb.append("override path: ").append(LiveConfigLoader.overrideFile(this).absolutePath).append('\n')
        when {
            cfg.error != null -> sb.append(cfg.error).append('\n')
            cfg.missing.isEmpty() -> sb.append("config: complete\n")
            else -> sb.append("config: ${cfg.missing.size} UNSET fields:\n  ").append(cfg.missing.joinToString("\n  ")).append('\n')
        }
        return sb.toString()
    }
}
