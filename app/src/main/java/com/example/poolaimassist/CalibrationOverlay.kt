package com.example.poolaimassist

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

class CalibrationOverlay(
    context: Context,
    private val onCompleted: (List<Pt>) -> Unit,
    private val onCancelled: () -> Unit
) : FrameLayout(context) {

    private val tappedPockets = mutableListOf<Pt>()
    private val pocketLabels = PocketId.entries.map { "${it.index}/6: Tap ${it.label} Pocket" }

    private val promptView: TextView
    private val canvasView: CalibrationCanvasView

    init {
        setBackgroundColor(Color.argb(120, 0, 12, 9))

        canvasView = CalibrationCanvasView(context)
        addView(canvasView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

        val topBar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable().apply {
                setColor(Color.argb(230, 8, 22, 17))
                cornerRadius = dp(12).toFloat()
                setStroke(dp(1), Color.parseColor("#00E5FF"))
            }
            setPadding(dp(12), dp(8), dp(12), dp(8))
            layoutParams = LayoutParams(
                LayoutParams.WRAP_CONTENT,
                LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.CENTER_HORIZONTAL
            ).apply { topMargin = dp(24) }
        }

        promptView = TextView(context).apply {
            text = pocketLabels.first()
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, 0, dp(12), 0)
        }

        val undoBtn = createBarButton("UNDO") {
            if (tappedPockets.isNotEmpty()) {
                tappedPockets.removeAt(tappedPockets.lastIndex)
                updatePrompt()
            }
        }
        val resetBtn = createBarButton("RESET") {
            tappedPockets.clear()
            updatePrompt()
        }
        val cancelBtn = createBarButton("CANCEL") {
            onCancelled()
        }

        topBar.addView(promptView)
        topBar.addView(undoBtn)
        topBar.addView(resetBtn)
        topBar.addView(cancelBtn)
        addView(topBar)
    }

    private fun createBarButton(label: String, onClick: () -> Unit): Button =
        Button(context).apply {
            text = label
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            minHeight = dp(48)
            setPadding(dp(8), dp(4), dp(8), dp(4))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#13382C"))
                cornerRadius = dp(8).toFloat()
            }
            layoutParams = LinearLayout.LayoutParams(
                LayoutParams.WRAP_CONTENT,
                LayoutParams.WRAP_CONTENT
            ).apply { marginStart = dp(6) }
            setOnClickListener { onClick() }
        }

    private fun updatePrompt() {
        val nextIdx = tappedPockets.size
        promptView.text = if (nextIdx < 6) {
            pocketLabels[nextIdx]
        } else {
            "Calibration Complete!"
        }
        canvasView.invalidate()
    }

    private fun dp(v: Int): Int =
        TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            v.toFloat(),
            resources.displayMetrics
        ).toInt()

    private inner class CalibrationCanvasView(context: Context) : View(context) {
        private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#00E5FF")
            style = Paint.Style.STROKE
            strokeWidth = 5f
        }
        private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#00E676")
            style = Paint.Style.FILL
        }
        private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 30f
            typeface = Typeface.DEFAULT_BOLD
            textAlign = Paint.Align.CENTER
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (event.actionMasked == MotionEvent.ACTION_UP) {
                if (tappedPockets.size < 6) {
                    tappedPockets.add(Pt(event.x, event.y))
                    updatePrompt()
                    if (tappedPockets.size == 6) {
                        onCompleted(tappedPockets.toList())
                    }
                }
                return true
            }
            return event.actionMasked == MotionEvent.ACTION_DOWN
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            for ((idx, pt) in tappedPockets.withIndex()) {
                canvas.drawCircle(pt.x, pt.y, 26f, ringPaint)
                canvas.drawCircle(pt.x, pt.y, 6f, dotPaint)
                canvas.drawText("${idx + 1}", pt.x, pt.y - 34f, textPaint)
            }
        }
    }
}
