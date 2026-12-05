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
    private lateinit var powerBarInput: EditText

    private val defaultConfigTemplate = """
        # 8 Ball Pool Build Offset Config (UNSET values gate memory reading)
        target_package = com.miniclip.eightballpool
        target_module = libgame.so
        build_version = UNSET
        offset_kind = RVA
        expected_module_size = UNSET

        # 1. Ball State (Required)
        ball_manager_ptr = UNSET
        ball_array_offset = UNSET
        ball_count_offset = UNSET
        ball_stride = UNSET
        ball_pos_x = UNSET
        ball_pos_y = UNSET
        ball_radius = UNSET
        ball_active = UNSET
        ball_id = UNSET

        # 2. Cue & Power (Required: cue_angle_offset OR cue_dir_x_offset + cue_dir_y_offset)
        cue_manager_ptr = UNSET
        cue_angle_offset = UNSET
        cue_dir_x_offset = UNSET
        cue_dir_y_offset = UNSET
        cue_power_offset = UNSET

        # 3. Spin / English (Optional: [-1.0, 1.0])
        cue_spin_x_offset = UNSET
        cue_spin_y_offset = UNSET

        # 4. Table Bounds (Required) & 6 Pockets (Optional)
        table_bounds_offset = UNSET
        pockets_offset = UNSET
        pocket_stride = UNSET
        pocket_pos_x = UNSET
        pocket_pos_y = UNSET
        pocket_radius = UNSET

        # 5. Match / Turn State (Optional)
        match_manager_ptr = UNSET
        is_aiming_offset = UNSET
        player_group_offset = UNSET

        # 6. Physics Constants (Uncalibrated defaults; measure on your build)
        max_shot_speed = 1200.0
        power_exponent = 1.5
        table_deceleration = 220.0
        wall_restitution = 0.80
        ball_restitution = 0.95
        spin_follow_factor = 0.45
        spin_side_wall_factor = 0.35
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

        powerBarInput = EditText(this).apply {
            hint = "Power bar (x,topY,bottomY)"
            setText("135,340,860")
        }

        configEditor = EditText(this).apply {
            setText(defaultConfigTemplate)
            textSize = 12f
        }

        val btnPermission = Button(this).apply {
            text = "1. Grant Overlay Permission"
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

        val btnAccessibility = Button(this).apply {
            text = "2. Enable Auto-Click Accessibility"
            setOnClickListener {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }
        }

        val btnStart = Button(this).apply {
            text = "3. Load Config & Start Overlay"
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

        val btnAutoCalibrate = Button(this).apply {
            text = "4. Run Auto-Calibrate Shot (Practice)"
            setOnClickListener {
                val svc = PoolAccessibilityService.instance
                if (svc == null) {
                    statusText.text = "Enable PoolReader Accessibility service first"
                    return@setOnClickListener
                }
                val pb = powerBarInput.text.toString().split(",")
                    .mapNotNull { it.trim().toFloatOrNull() }
                if (pb.size != 3) {
                    statusText.text = "Invalid power bar coords (x,topY,bottomY)"
                    return@setOnClickListener
                }
                svc.startAutoCalibration(pb[0], pb[1], pb[2], 0.5f)
                statusText.text = PoolAccessibilityService.lastAutoStatus
            }
        }

        val btnStop = Button(this).apply {
            text = "Stop Overlay & Auto-Calibrate"
            setOnClickListener {
                PoolAccessibilityService.instance?.stopCalibration()
                stopService(Intent(this@MainActivity, OverlayService::class.java))
                statusText.text = "Stopped"
            }
        }

        root.addView(statusText)
        root.addView(btnPermission)
        root.addView(btnAccessibility)
        root.addView(rectInput)
        root.addView(powerBarInput)
        root.addView(btnStart)
        root.addView(btnAutoCalibrate)
        root.addView(btnStop)
        root.addView(configEditor)

        val scroll = ScrollView(this).apply { addView(root) }
        setContentView(scroll)
    }
}
