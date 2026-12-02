package com.example.poolaimassist

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import kotlin.math.max
import kotlin.math.min

/** Draggable, touchable MOD menu. Drag only from the title bar so switches remain clickable. */
class ControlPanelView(
    context: Context,
    private val windowManager: WindowManager,
    private val windowLayoutParams: WindowManager.LayoutParams,
    private val onCalibrate: () -> Unit,
    private val onStop: () -> Unit,
    private val onSettingsChanged: (Map<String, Boolean>) -> Unit
) : LinearLayout(context) {

    private val prefs = context.getSharedPreferences("pool_aim_menu", Context.MODE_PRIVATE)
    private val switches = linkedMapOf<String, Switch>()
    private val featureKeys = linkedMapOf(
        "Auto Aim" to "auto_aim",
        "Long Aim Line" to "long_line",
        "Ball Detection" to "ball_detection",
        "First Contact" to "first_contact",
        "Object Ball Path" to "object_path",
        "Cushion Prediction" to "cushion",
        "Six Pocket Detection" to "pockets"
    )

    init {
        orientation = VERTICAL
        background = android.graphics.drawable.GradientDrawable().apply {
            setColor(Color.argb(238, 12, 25, 20))
            setStroke(dp(2), Color.rgb(38, 220, 105))
            cornerRadius = dp(12).toFloat()
        }
        elevation = dp(12).toFloat()
        minimumWidth = dp(220)

        // Dedicated drag handle; buttons and switches below retain normal touch behavior.
        val header = TextView(context).apply {
            text = "☷  POOL AIM ASSIST   ⋮"
            setTextColor(Color.WHITE)
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(12), dp(13), dp(10), dp(13))
            setBackgroundColor(Color.rgb(20, 115, 58))
            gravity = Gravity.CENTER_VERTICAL
        }
        addView(header, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        header.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    dragStartRawX = event.rawX
                    dragStartRawY = event.rawY
                    dragStartX = windowLayoutParams.x
                    dragStartY = windowLayoutParams.y
                    movedHeader = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (kotlin.math.abs(event.rawX - dragStartRawX) > dp(8) ||
                        kotlin.math.abs(event.rawY - dragStartRawY) > dp(8)) movedHeader = true
                    val metrics = context.resources.displayMetrics
                    val dx = (event.rawX - dragStartRawX).toInt()
                    val dy = (event.rawY - dragStartRawY).toInt()
                    val maxX = max(0, metrics.widthPixels - width)
                    val maxY = max(0, metrics.heightPixels - height)
                    windowLayoutParams.x = min(max(0, dragStartX + dx), maxX)
                    windowLayoutParams.y = min(max(0, dragStartY + dy), maxY)
                    runCatching { windowManager.updateViewLayout(this, windowLayoutParams) }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!movedHeader) performHeaderClick()
                    true
                }
                MotionEvent.ACTION_CANCEL -> true
                else -> true
            }
        }

        val autoAll = Switch(context).apply {
            text = "AUTO ALL"
            textSize = 14f
            setTextColor(Color.WHITE)
            setPadding(dp(10), dp(5), dp(10), dp(5))
            isChecked = featureKeys.values.all { prefs.getBoolean(it, true) }
        }
        addView(autoAll, rowParams())

        val scroll = ScrollView(context).apply { isFillViewport = true }
        val list = LinearLayout(context).apply { orientation = VERTICAL; setPadding(dp(8), 0, dp(8), 0) }
        featureKeys.forEach { (label, key) ->
            val toggle = Switch(context).apply {
                text = label
                textSize = 12f
                setTextColor(Color.WHITE)
                isChecked = prefs.getBoolean(key, true)
                setPadding(dp(2), dp(2), dp(2), dp(2))
            }
            switches[key] = toggle
            list.addView(toggle, rowParams())
            toggle.setOnCheckedChangeListener { _, _ ->
                autoAll.setOnCheckedChangeListener(null)
                autoAll.isChecked = switches.values.all { it.isChecked }
                autoAll.setOnCheckedChangeListener { _, checked -> setAll(checked) }
                notifySettings()
            }
        }
        scroll.addView(list)
        addView(scroll, LayoutParams(LayoutParams.MATCH_PARENT, dp(230)))

        autoAll.setOnCheckedChangeListener { _, checked -> setAll(checked) }

        val actions = LinearLayout(context).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER }
        val save = Button(context).apply { text = "Save"; textSize = 11f; setOnClickListener { saveSettings() } }
        val calibrate = Button(context).apply { text = "Calibrate"; textSize = 11f; setOnClickListener { onCalibrate() } }
        val stop = Button(context).apply { text = "Stop"; textSize = 11f; setOnClickListener { onStop() } }
        actions.addView(save, actionParams())
        actions.addView(calibrate, actionParams())
        actions.addView(stop, actionParams())
        addView(actions)
        notifySettings()
    }

    private var collapsed = false
    private var movedHeader = false
    private fun performHeaderClick() {
        if (collapsed) expandMenu() else collapseMenu()
    }

    private fun collapseMenu() {
        if (collapsed) return
        collapsed = true
        for (i in 1 until childCount) getChildAt(i).visibility = View.GONE
        minimumWidth = dp(72)
        val lp = windowLayoutParams
        lp.width = dp(72)
        lp.height = dp(50)
        this.layoutParams = lp
        (getChildAt(0) as? TextView)?.apply {
            text = "☷"
            textSize = 23f
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(6), dp(8), dp(6))
        }
        runCatching { windowManager.updateViewLayout(this, windowLayoutParams) }
    }

    private fun expandMenu() {
        if (!collapsed) return
        collapsed = false
        for (i in 1 until childCount) getChildAt(i).visibility = View.VISIBLE
        minimumWidth = dp(220)
        val lp = windowLayoutParams
        lp.width = LayoutParams.WRAP_CONTENT
        lp.height = LayoutParams.WRAP_CONTENT
        this.layoutParams = lp
        (getChildAt(0) as? TextView)?.apply {
            text = "☷  POOL AIM ASSIST   ⋮"
            textSize = 15f
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(13), dp(10), dp(13))
        }
        runCatching { windowManager.updateViewLayout(this, windowLayoutParams) }
    }

    private var dragStartRawX = 0f
    private var dragStartRawY = 0f
    private var dragStartX = 0
    private var dragStartY = 0

    private fun setAll(enabled: Boolean) {
        switches.values.forEach { it.isChecked = enabled }
        notifySettings()
    }

    private fun notifySettings() = onSettingsChanged(switches.mapValues { it.value.isChecked })

    private fun saveSettings() {
        val editor = prefs.edit()
        switches.forEach { (key, toggle) -> editor.putBoolean(key, toggle.isChecked) }
        editor.apply()
        android.widget.Toast.makeText(context, "Settings saved — menu minimized", android.widget.Toast.LENGTH_SHORT).show()
        collapseMenu()
    }

    private fun rowParams() = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
    private fun actionParams() = LayoutParams(0, dp(46), 1f)
    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
}
