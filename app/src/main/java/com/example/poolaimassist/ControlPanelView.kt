package com.example.poolaimassist

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.Button
import android.widget.CompoundButton
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

class ControlPanelView(
    context: Context,
    initialSettings: AimAssistSettings,
    initialCollapsed: Boolean = false,
    private val onSettingsChanged: (AimAssistSettings) -> Unit,
    private val onSaveClicked: (AimAssistSettings) -> Unit,
    private val onCalibrateClicked: () -> Unit,
    private val onStopClicked: () -> Unit,
    private val onDragMoved: (deltaX: Int, deltaY: Int) -> Unit,
    private val onCollapseChanged: (collapsed: Boolean) -> Unit
) : FrameLayout(context) {

    var settings: AimAssistSettings = initialSettings
        private set

    var isCollapsed: Boolean = initialCollapsed
        private set

    private val expandedContainer: LinearLayout
    private val itemsListContainer: LinearLayout
    private val collapsedIconButton: TextView

    private val switchAutoAll: Switch
    private val switchAutoAim: Switch
    private val switchLongAimLine: Switch
    private val switchBallDetection: Switch
    private val switchFirstContact: Switch
    private val switchObjectBallPath: Switch
    private val switchCushionPrediction: Switch

    val saveButton: Button
    val calibrateButton: Button
    val stopButton: Button

    private var suppressSwitchCallbacks = false
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop

    init {
        expandedContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(Color.argb(232, 8, 22, 17))
                cornerRadius = dp(16).toFloat()
                setStroke(dp(2), Color.parseColor("#00E676"))
            }
            setPadding(dp(12), dp(8), dp(12), dp(10))
            layoutParams = LayoutParams(dp(250), LayoutParams.WRAP_CONTENT)
        }

        // Draggable Header
        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(2), dp(4), dp(6))
        }
        val titleText = TextView(context).apply {
            text = "Pool Aim Assist"
            setTextColor(Color.parseColor("#00E676"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.DEFAULT_BOLD
            layoutParams = LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
        }
        val collapseBtn = TextView(context).apply {
            text = "—"
            setTextColor(Color.parseColor("#9BB8AE"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            minWidth = dp(40)
            minHeight = dp(40)
            contentDescription = "Collapse menu"
            setOnClickListener { setCollapsedState(true) }
        }
        header.addView(titleText)
        header.addView(collapseBtn)
        attachDragListener(header)
        expandedContainer.addView(header)

        // Scrollable inner body so expanded menu never overflows 720p/1600x720 landscape height
        val scrollBody = ScrollView(context).apply {
            isVerticalScrollBarEnabled = true
            layoutParams = LinearLayout.LayoutParams(
                LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        }
        itemsListContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }

        // AUTO ALL Master Switch
        val autoAllRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#0B5E31"))
                cornerRadius = dp(10).toFloat()
            }
            setPadding(dp(10), dp(5), dp(8), dp(5))
            layoutParams = LinearLayout.LayoutParams(
                LayoutParams.MATCH_PARENT,
                LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(6) }
        }
        val autoAllLabel = TextView(context).apply {
            text = "AUTO ALL"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = Typeface.DEFAULT_BOLD
            layoutParams = LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
        }
        switchAutoAll = Switch(context).apply {
            isChecked = settings.autoAll
            contentDescription = "AUTO ALL"
            tag = "switch_auto_all"
        }
        autoAllRow.addView(autoAllLabel)
        autoAllRow.addView(switchAutoAll)
        itemsListContainer.addView(autoAllRow)

        // Individual Switches (no 6-pocket scan switch)
        switchAutoAim = addToggleRow("Auto Aim", settings.autoAim, "switch_auto_aim")
        switchLongAimLine = addToggleRow("Long Aim Line", settings.longAimLine, "switch_long_aim_line")
        switchBallDetection = addToggleRow("Ball Detection", settings.ballDetection, "switch_ball_detection")
        switchFirstContact = addToggleRow("First Contact", settings.firstContact, "switch_first_contact")
        switchObjectBallPath = addToggleRow("Object Ball Path", settings.objectBallPath, "switch_object_ball_path")
        switchCushionPrediction = addToggleRow("Cushion Prediction", settings.cushionPrediction, "switch_cushion_prediction")

        wireSwitchListeners()

        scrollBody.addView(itemsListContainer)
        expandedContainer.addView(scrollBody)

        // Action Buttons Row: SAVE, 4 CORNERS, STOP (pinned below ScrollView)
        val buttonRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                LayoutParams.MATCH_PARENT,
                LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        }

        saveButton = createMenuButton("SAVE", "#0D47A1") {
            onSaveClicked(settings)
            setCollapsedState(true)
        }.apply { tag = "btn_save" }

        calibrateButton = createMenuButton("4 CORNERS", "#00695C") {
            onCalibrateClicked()
        }.apply { tag = "btn_calibrate" }

        stopButton = createMenuButton("STOP", "#B71C1C") {
            onStopClicked()
        }.apply { tag = "btn_stop" }

        buttonRow.addView(saveButton)
        buttonRow.addView(calibrateButton)
        buttonRow.addView(stopButton)
        expandedContainer.addView(buttonRow)

        // Collapsed Floating Icon
        collapsedIconButton = TextView(context).apply {
            text = "◎"
            setTextColor(Color.parseColor("#00E676"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 24f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            contentDescription = "Expand Pool Aim Assist menu"
            tag = "collapsed_menu_icon"
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.argb(238, 8, 22, 17))
                setStroke(dp(2), Color.parseColor("#00E676"))
            }
            layoutParams = LayoutParams(dp(52), dp(52))
        }
        attachDragOrClickListener(collapsedIconButton) {
            setCollapsedState(false)
        }

        addView(expandedContainer)
        addView(collapsedIconButton)
        applyVisibilityState()
    }

    private fun addToggleRow(label: String, initialValue: Boolean, testTag: String): Switch {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(2), dp(4), dp(2))
        }
        val tv = TextView(context).apply {
            text = label
            setTextColor(Color.parseColor("#EAF6F1"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            layoutParams = LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
        }
        val sw = Switch(context).apply {
            isChecked = initialValue
            contentDescription = label
            tag = testTag
        }
        row.addView(tv)
        row.addView(sw)
        itemsListContainer.addView(row)
        return sw
    }

    private fun createMenuButton(label: String, bgHex: String, onClick: () -> Unit): Button {
        return Button(context).apply {
            text = label
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            typeface = Typeface.DEFAULT_BOLD
            isAllCaps = true
            setPadding(dp(4), dp(4), dp(4), dp(4))
            minHeight = dp(48)
            background = GradientDrawable().apply {
                setColor(Color.parseColor(bgHex))
                cornerRadius = dp(8).toFloat()
            }
            layoutParams = LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(3)
                marginEnd = dp(3)
            }
            setOnClickListener { onClick() }
        }
    }

    private fun wireSwitchListeners() {
        switchAutoAll.setOnCheckedChangeListener { _: CompoundButton, isChecked: Boolean ->
            if (suppressSwitchCallbacks) return@setOnCheckedChangeListener
            updateSettings(settings.withAllFeatures(isChecked))
        }

        val individualListener = {
            if (!suppressSwitchCallbacks) {
                val updated = settings.copy(
                    autoAim = switchAutoAim.isChecked,
                    longAimLine = switchLongAimLine.isChecked,
                    ballDetection = switchBallDetection.isChecked,
                    firstContact = switchFirstContact.isChecked,
                    objectBallPath = switchObjectBallPath.isChecked,
                    cushionPrediction = switchCushionPrediction.isChecked
                ).syncAutoAllFlag()
                updateSettings(updated)
            }
        }

        switchAutoAim.setOnCheckedChangeListener { _, _ -> individualListener() }
        switchLongAimLine.setOnCheckedChangeListener { _, _ -> individualListener() }
        switchBallDetection.setOnCheckedChangeListener { _, _ -> individualListener() }
        switchFirstContact.setOnCheckedChangeListener { _, _ -> individualListener() }
        switchObjectBallPath.setOnCheckedChangeListener { _, _ -> individualListener() }
        switchCushionPrediction.setOnCheckedChangeListener { _, _ -> individualListener() }
    }

    fun updateSettings(newSettings: AimAssistSettings) {
        settings = newSettings
        suppressSwitchCallbacks = true
        switchAutoAll.isChecked = newSettings.autoAll
        switchAutoAim.isChecked = newSettings.autoAim
        switchLongAimLine.isChecked = newSettings.longAimLine
        switchBallDetection.isChecked = newSettings.ballDetection
        switchFirstContact.isChecked = newSettings.firstContact
        switchObjectBallPath.isChecked = newSettings.objectBallPath
        switchCushionPrediction.isChecked = newSettings.cushionPrediction
        suppressSwitchCallbacks = false
        onSettingsChanged(newSettings)
    }

    fun setCollapsedState(collapsed: Boolean) {
        if (isCollapsed == collapsed) return
        isCollapsed = collapsed
        applyVisibilityState()
        onCollapseChanged(collapsed)
    }

    fun toggleAutoAll(enabled: Boolean) {
        switchAutoAll.isChecked = enabled
    }

    private fun applyVisibilityState() {
        expandedContainer.visibility = if (isCollapsed) View.GONE else View.VISIBLE
        collapsedIconButton.visibility = if (isCollapsed) View.VISIBLE else View.GONE
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachDragListener(target: View) {
        var lastRawX = 0f
        var lastRawY = 0f
        target.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    lastRawX = event.rawX
                    lastRawY = event.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - lastRawX).toInt()
                    val dy = (event.rawY - lastRawY).toInt()
                    if (dx != 0 || dy != 0) {
                        onDragMoved(dx, dy)
                        lastRawX = event.rawX
                        lastRawY = event.rawY
                    }
                    true
                }
                else -> false
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachDragOrClickListener(target: View, onClick: () -> Unit) {
        var downRawX = 0f
        var downRawY = 0f
        var lastRawX = 0f
        var lastRawY = 0f
        var dragging = false

        target.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = event.rawX
                    downRawY = event.rawY
                    lastRawX = event.rawX
                    lastRawY = event.rawY
                    dragging = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val totalDx = abs(event.rawX - downRawX)
                    val totalDy = abs(event.rawY - downRawY)
                    if (totalDx > touchSlop || totalDy > touchSlop) {
                        dragging = true
                    }
                    if (dragging) {
                        val dx = (event.rawX - lastRawX).toInt()
                        val dy = (event.rawY - lastRawY).toInt()
                        if (dx != 0 || dy != 0) {
                            onDragMoved(dx, dy)
                            lastRawX = event.rawX
                            lastRawY = event.rawY
                        }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!dragging) {
                        onClick()
                    }
                    true
                }
                else -> false
            }
        }
    }

    private fun dp(value: Int): Int =
        TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            resources.displayMetrics
        ).toInt()

    companion object {
        fun clampPosition(
            x: Int,
            y: Int,
            viewWidth: Int,
            viewHeight: Int,
            screenWidth: Int,
            screenHeight: Int
        ): Pair<Int, Int> {
            val maxX = max(0, screenWidth - viewWidth)
            val maxY = max(0, screenHeight - viewHeight)
            return min(max(0, x), maxX) to min(max(0, y), maxY)
        }
    }
}
