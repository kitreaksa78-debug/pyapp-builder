package com.rebase.poolreader

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity

class MainActivity : AppCompatActivity() {

    private lateinit var statusText: TextView
    private lateinit var configEditor: EditText
    private lateinit var rectInput: EditText

    private val defaultConfigTemplate = """
        # 8 Ball Pool Build Offset Config (UNSET values gate memory reading)
        target_package = com.miniclip.eightballpool
        target_module = libgame.so
        build_version = UNSET
        offset_kind = RVA
        expected_module_size = UNSET

        # Required offsets (measure on your build via Frida/IDA/GameGuardian)
        ball_manager_ptr = UNSET
        ball_array_offset = UNSET
        ball_count_offset = UNSET
        ball_stride = UNSET
        ball_pos_x = UNSET
        ball_pos_y = UNSET
        ball_radius = UNSET
        ball_active = UNSET
        ball_id = UNSET

        cue_manager_ptr = UNSET
        cue_angle_offset = UNSET
        cue_power_offset = UNSET
        table_bounds_offset = UNSET

        # Uncalibrated physics defaults
        max_shot_speed = 1200.0
        power_exponent = 1.5
        table_deceleration = 220.0
        wall_restitution = 0.80
        ball_restitution = 0.95
    """.trimIndent()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 32, 32, 32)
        }

        statusText = TextView(this).apply {
            text = "Status: Ready to load config"
            textSize = 15f
        }

        rectInput = EditText(this).apply {
            hint = "Table screen rect: left,top,right,bottom"
            setText("180,140,1740,940")
        }

        configEditor = EditText(this).apply {
            setText(defaultConfigTemplate)
            textSize = 12f
        }

        val btnPermission = Button(this).apply {
            text = "Grant Overlay Permission"
            setOnClickListener {
                if (!Settings.canDrawOverlays(this@MainActivity)) {
                    val intent = Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:$packageName")
                    )
                    startActivity(intent)
                } else {
                    statusText.text = "Overlay permission already granted"
                }
            }
        }

        val btnStart = Button(this).apply {
            text = "Load Config & Start Overlay"
            setOnClickListener {
                if (!Settings.canDrawOverlays(this@MainActivity)) {
                    statusText.text = "Please grant overlay permission first"
                    return@setOnClickListener
                }
                val ok = NativeBridge.nativeLoadConfig(configEditor.text.toString())
                statusText.text = NativeBridge.nativeGetStatusText()
                if (!ok) return@setOnClickListener

                val rectParts = rectInput.text.toString().split(",")
                    .mapNotNull { it.trim().toFloatOrNull() }
                val serviceIntent = Intent(this@MainActivity, OverlayService::class.java)
                if (rectParts.size == 4) {
                    serviceIntent.putExtra(OverlayService.EXTRA_RECT, rectParts.toFloatArray())
                }
                startForegroundService(serviceIntent)
            }
        }

        val btnStop = Button(this).apply {
            text = "Stop Overlay"
            setOnClickListener {
                stopService(Intent(this@MainActivity, OverlayService::class.java))
                statusText.text = "Overlay stopped"
            }
        }

        root.addView(statusText)
        root.addView(btnPermission)
        root.addView(rectInput)
        root.addView(btnStart)
        root.addView(btnStop)
        root.addView(configEditor)

        val scroll = ScrollView(this).apply { addView(root) }
        setContentView(scroll)
    }
}
