package com.example.poolaimassist

import android.content.Context
import android.graphics.Color
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import kotlin.math.abs

/**
 * Draggable floating menu. MENU expands/collapses controls; ASSIST toggles
 * the visual analysis overlay without stopping screen capture.
 */
class ControlPanelView(
    context: Context,
    private val windowManager: WindowManager,
    private val layoutParams: WindowManager.LayoutParams,
    private val onCalibrate: () -> Unit,
    private val onToggleAssist: (Boolean) -> Unit,
    private val onStop: () -> Unit
) : LinearLayout(context) {

    private var downX = 0f
    private var downY = 0f
    private var startWx = 0
    private var startWy = 0
    private var expanded = true
    private var assistEnabled = true

    private val actions = LinearLayout(context).apply {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    private val menuButton = Button(context).apply {
        text = "MENU ▾"
        setOnClickListener {
            expanded = !expanded
            actions.visibility = if (expanded) View.VISIBLE else View.GONE
            text = if (expanded) "MENU ▾" else "MENU ▸"
            requestLayout()
        }
    }
    private val assistButton = Button(context).apply {
        text = "ASSIST ON"
        setOnClickListener {
            assistEnabled = !assistEnabled
            text = if (assistEnabled) "ASSIST ON" else "ASSIST OFF"
            onToggleAssist(assistEnabled)
        }
    }

    init {
        orientation = VERTICAL
        setBackgroundColor(Color.argb(220, 20, 20, 20))
        setPadding(8, 6, 8, 6)

        val header = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(menuButton)
        header.addView(assistButton)
        addView(header)

        val calibrateButton = Button(context).apply {
            text = "CALIBRATE"
            setOnClickListener { onCalibrate() }
        }
        val stopButton = Button(context).apply {
            text = "STOP"
            setOnClickListener { onStop() }
        }
        actions.addView(calibrateButton)
        actions.addView(stopButton)
        addView(actions)

        // Drag from the menu header to reposition the floating panel.
        header.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.rawX
                    downY = event.rawY
                    startWx = layoutParams.x
                    startWy = layoutParams.y
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - downX
                    val dy = event.rawY - downY
                    if (abs(dx) > 4 || abs(dy) > 4) {
                        layoutParams.x = startWx + dx.toInt()
                        layoutParams.y = startWy + dy.toInt()
                        runCatching { windowManager.updateViewLayout(this, layoutParams) }
                    }
                    true
                }
                else -> false
            }
        }
    }
}
