package com.example.poolaimassist

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * Compact, draggable floating window displaying Gemini's live diagnosis of the 8 Ball Pool screen
 * with one-tap Copy Report and Re-Scan actions. Fits comfortably on landscape screens (e.g. 360dp tall).
 */
class AiDiagnosticOverlayView(
    context: Context,
    private val onRescanClicked: () -> Unit,
    private val onCloseClicked: () -> Unit,
    private val onDragMoved: (deltaX: Int, deltaY: Int) -> Unit
) : FrameLayout(context) {

    private val statusLabel: TextView
    private val bodyText: TextView
    private val copyButton: Button
    private val rescanButton: Button
    private val closeButton: Button
    private val mainHandler = Handler(Looper.getMainLooper())

    private var currentCopyText: String = ""

    init {
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(Color.argb(242, 7, 19, 15))
                cornerRadius = dp(14).toFloat()
                setStroke(dp(2), Color.parseColor("#00E5FF"))
            }
            setPadding(dp(12), dp(8), dp(12), dp(10))
            layoutParams = LayoutParams(dp(344), LayoutParams.WRAP_CONTENT)
        }

        // Draggable Header
        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2), dp(2), dp(2), dp(6))
        }

        val titleView = TextView(context).apply {
            text = "Gemini AI Report"
            maxLines = 1
            setTextColor(Color.parseColor("#00E5FF"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.DEFAULT_BOLD
            layoutParams = LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
        }

        statusLabel = TextView(context).apply {
            text = "READY"
            setTextColor(Color.parseColor("#00E676"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.MONOSPACE
            setPadding(0, 0, dp(8), 0)
        }

        closeButton = Button(context).apply {
            text = "✕"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.DEFAULT_BOLD
            contentDescription = "Close Gemini diagnostic popup"
            tag = "btn_overlay_close_diag"
            minWidth = dp(40)
            minHeight = dp(40)
            setPadding(dp(6), dp(2), dp(6), dp(2))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#2A3A34"))
                cornerRadius = dp(8).toFloat()
            }
            layoutParams = LinearLayout.LayoutParams(dp(40), dp(36))
            setOnClickListener { onCloseClicked() }
        }

        header.addView(titleView)
        header.addView(statusLabel)
        header.addView(closeButton)
        attachDragListener(header)
        card.addView(header)

        // Scrollable report body constrained for 360dp-tall landscape screens
        val scrollView = ScrollView(context).apply {
            background = GradientDrawable().apply {
                setColor(Color.argb(210, 4, 11, 9))
                cornerRadius = dp(8).toFloat()
                setStroke(dp(1), Color.parseColor("#1B4332"))
            }
            setPadding(dp(10), dp(8), dp(10), dp(8))
            layoutParams = LinearLayout.LayoutParams(
                LayoutParams.MATCH_PARENT,
                dp(156)
            )
        }

        bodyText = TextView(context).apply {
            text = "កំពុងរៀបចំ..."
            setTextColor(Color.parseColor("#EAF6F1"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setLineSpacing(dp(2).toFloat(), 1.12f)
            setTextIsSelectable(true)
        }
        scrollView.addView(bodyText)
        card.addView(scrollView)

        // Footer buttons: COPY REPORT + RE-SCAN
        val footer = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LayoutParams.MATCH_PARENT,
                LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        }

        copyButton = Button(context).apply {
            text = "COPY REPORT"
            setTextColor(Color.parseColor("#002110"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.DEFAULT_BOLD
            tag = "btn_overlay_copy_report"
            minHeight = dp(48)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#00E676"))
                cornerRadius = dp(8).toFloat()
            }
            layoutParams = LinearLayout.LayoutParams(0, dp(42), 1.3f).apply {
                marginEnd = dp(6)
            }
            setOnClickListener {
                if (currentCopyText.isNotBlank()) {
                    val copied = GeminiScreenDiagnostics.copyReportToClipboard(context, currentCopyText)
                    if (copied) {
                        text = "COPIED ✓"
                        mainHandler.removeCallbacksAndMessages(null)
                        mainHandler.postDelayed({ text = "COPY REPORT" }, 2000L)
                    }
                }
            }
        }

        rescanButton = Button(context).apply {
            text = "RE-SCAN"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.DEFAULT_BOLD
            tag = "btn_overlay_rescan"
            minHeight = dp(48)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#0277BD"))
                cornerRadius = dp(8).toFloat()
            }
            layoutParams = LinearLayout.LayoutParams(0, dp(42), 1f)
            setOnClickListener { onRescanClicked() }
        }

        footer.addView(copyButton)
        footer.addView(rescanButton)
        card.addView(footer)

        addView(card)
    }

    fun renderState(state: DiagnosticReportState) {
        when (state) {
            is DiagnosticReportState.Idle -> {
                statusLabel.text = "IDLE"
                statusLabel.setTextColor(Color.parseColor("#9BB8AE"))
                bodyText.text = "ចុច RE-SCAN ដើម្បីឱ្យ Gemini មើលអេក្រង់ហ្គេមបច្ចុប្បន្ន។"
                currentCopyText = ""
                copyButton.isEnabled = false
                copyButton.alpha = 0.45f
                rescanButton.isEnabled = true
            }

            is DiagnosticReportState.Analyzing -> {
                statusLabel.text = "ANALYZING..."
                statusLabel.setTextColor(Color.parseColor("#FFD600"))
                bodyText.text = "Gemini កំពុងមើលអេក្រង់ហ្គេម និងប្រៀបធៀបគន្លង...\n\n${state.telemetrySummary}"
                currentCopyText = state.telemetrySummary
                copyButton.isEnabled = true
                copyButton.alpha = 0.85f
                rescanButton.isEnabled = false
            }

            is DiagnosticReportState.Success -> {
                statusLabel.text = "AUTO-ID ✓"
                statusLabel.setTextColor(Color.parseColor("#00E676"))
                val cleanDisplay = state.reportText.substringBefore("AUTO_ID_JSON:").trim()
                bodyText.text = cleanDisplay.ifEmpty { state.reportText }
                currentCopyText = state.fullCopyableReport
                copyButton.isEnabled = true
                copyButton.alpha = 1f
                rescanButton.isEnabled = true
            }

            is DiagnosticReportState.Error -> {
                statusLabel.text = "ERROR"
                statusLabel.setTextColor(Color.parseColor("#FF5252"))
                bodyText.text = "App មានបញ្ហាក្នុងការវិភាគ Gemini៖\nមកពី៖ ${state.message}\n\nTelemetry:\n${state.telemetrySummary}"
                currentCopyText = state.fullCopyableErrorReport
                copyButton.isEnabled = true
                copyButton.alpha = 1f
                rescanButton.isEnabled = true
            }
        }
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

    private fun dp(value: Int): Int =
        TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            resources.displayMetrics
        ).toInt()
}
