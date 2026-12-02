package com.example.poolaimassist

import android.content.Context
import android.graphics.Color
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import kotlin.math.abs

/** Compact, horizontally scrollable floating settings panel. */
class ControlPanelView(
    context: Context,
    private val windowManager: WindowManager,
    private val layoutParams: WindowManager.LayoutParams,
    initialSettings: AimSettings,
    private val onSettingsChanged: (AimSettings) -> Unit,
    private val onSave: (AimSettings) -> Unit,
    private val onCalibrate: () -> Unit,
    private val onStop: () -> Unit
) : LinearLayout(context) {
    private var settings = initialSettings
    private var downX = 0f
    private var downY = 0f
    private var startWx = 0
    private var startWy = 0

    private val allButton = Button(context)
    private val toggles = mutableMapOf<String, Button>()

    init {
        orientation = VERTICAL
        setBackgroundColor(Color.argb(220, 20, 20, 20))
        setPadding(6, 4, 6, 4)
        val scroller = HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = true }
        val row = LinearLayout(context).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        allButton.textSize = 11f
        allButton.setOnClickListener {
            settings = settings.withAll(!allEnabled())
            refreshButtons(); onSettingsChanged(settings)
        }
        row.addView(allButton)
        addToggle(row, "Auto Aim", "autoAim")
        addToggle(row, "Long Line", "longAimLine")
        addToggle(row, "Ball Detect", "ballDetection")
        addToggle(row, "First Contact", "firstContact")
        addToggle(row, "Object Path", "objectBallPath")
        addToggle(row, "Cushion", "cushionPrediction")
        addToggle(row, "6 Pockets", "sixPocketDetection")
        addAction(row, "Save Settings") { onSave(settings) }
        addAction(row, "Calibrate") { onCalibrate() }
        addAction(row, "Stop") { onStop() }
        scroller.addView(row)
        addView(scroller, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        refreshButtons()

        setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> { downX = event.rawX; downY = event.rawY; startWx = layoutParams.x; startWy = layoutParams.y; false }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - downX; val dy = event.rawY - downY
                    if (abs(dx) > 12 || abs(dy) > 12) {
                        layoutParams.x = startWx + dx.toInt(); layoutParams.y = startWy + dy.toInt()
                        windowManager.updateViewLayout(this, layoutParams); true
                    } else false
                }
                else -> false
            }
        }
    }

    private fun addToggle(row: LinearLayout, label: String, key: String) {
        val b = Button(context).apply { textSize = 10f; setOnClickListener {
            settings = when (key) {
                "autoAim" -> settings.copy(autoAim = !settings.autoAim)
                "longAimLine" -> settings.copy(longAimLine = !settings.longAimLine)
                "ballDetection" -> settings.copy(ballDetection = !settings.ballDetection)
                "firstContact" -> settings.copy(firstContact = !settings.firstContact)
                "objectBallPath" -> settings.copy(objectBallPath = !settings.objectBallPath)
                "cushionPrediction" -> settings.copy(cushionPrediction = !settings.cushionPrediction)
                else -> settings.copy(sixPocketDetection = !settings.sixPocketDetection)
            }
            refreshButtons(); onSettingsChanged(settings)
        } }
        toggles[key] = b; row.addView(b)
    }
    private fun addAction(row: LinearLayout, label: String, action: () -> Unit) {
        row.addView(Button(context).apply { text = label; textSize = 10f; setOnClickListener { action() } })
    }
    private fun allEnabled() = settings.autoAim && settings.longAimLine && settings.ballDetection &&
        settings.firstContact && settings.objectBallPath && settings.cushionPrediction && settings.sixPocketDetection
    private fun refreshButtons() {
        allButton.text = if (allEnabled()) "AUTO ALL: ON" else "AUTO ALL: OFF"
        val labels = mapOf("autoAim" to "Auto Aim", "longAimLine" to "Long Line", "ballDetection" to "Ball Detect",
            "firstContact" to "First Contact", "objectBallPath" to "Object Path", "cushionPrediction" to "Cushion", "sixPocketDetection" to "6 Pockets")
        for ((key, button) in toggles) {
            val enabled = when (key) {
                "autoAim" -> settings.autoAim; "longAimLine" -> settings.longAimLine
                "ballDetection" -> settings.ballDetection; "firstContact" -> settings.firstContact
                "objectBallPath" -> settings.objectBallPath; "cushionPrediction" -> settings.cushionPrediction
                else -> settings.sixPocketDetection
            }
            button.text = "${labels[key]}: ${if (enabled) "ON" else "OFF"}"
            button.setTextColor(if (enabled) Color.GREEN else Color.LTGRAY)
        }
    }
}
