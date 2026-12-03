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
import kotlin.math.roundToInt

/**
 * 4-Corner Table Calibration overlay (P1 Top-Left, P2 Bottom-Left, P3 Bottom-Right, P4 Top-Right)
 * plus a one-tap 1600x720 phone preset button matching the user's measured coordinates.
 */
class CalibrationOverlay(
    context: Context,
    private val screenWidth: Int,
    private val screenHeight: Int,
    private val onCompleted: (TableCorners) -> Unit,
    private val onUsePreset: () -> Unit,
    private val onCancelled: () -> Unit
) : FrameLayout(context) {

    private val tappedCorners = mutableListOf<Pt>()
    private val cornerPrompts = listOf(
        "1/4: Tap P1 (Top-Left Corner)",
        "2/4: Tap P2 (Bottom-Left Corner)",
        "3/4: Tap P3 (Bottom-Right Corner)",
        "4/4: Tap P4 (Top-Right Corner)"
    )

    private val promptView: TextView
    private val canvasView: CalibrationCanvasView

    init {
        setBackgroundColor(Color.argb(105, 0, 12, 9))

        canvasView = CalibrationCanvasView(context)
        addView(canvasView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

        val topBar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable().apply {
                setColor(Color.argb(232, 8, 22, 17))
                cornerRadius = dp(12).toFloat()
                setStroke(dp(1), Color.parseColor("#00E676"))
            }
            setPadding(dp(10), dp(6), dp(10), dp(6))
            layoutParams = LayoutParams(
                LayoutParams.WRAP_CONTENT,
                LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.CENTER_HORIZONTAL
            ).apply { topMargin = dp(16) }
        }

        promptView = TextView(context).apply {
            text = cornerPrompts.first()
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, 0, dp(10), 0)
        }

        val presetBtn = createBarButton("1600x720", "#0B5E31") {
            onUsePreset()
        }
        val undoBtn = createBarButton("UNDO") {
            if (tappedCorners.isNotEmpty()) {
                tappedCorners.removeAt(tappedCorners.lastIndex)
                updatePrompt()
            }
        }
        val resetBtn = createBarButton("RESET") {
            tappedCorners.clear()
            updatePrompt()
        }
        val cancelBtn = createBarButton("CANCEL") {
            onCancelled()
        }

        topBar.addView(promptView)
        topBar.addView(presetBtn)
        topBar.addView(undoBtn)
        topBar.addView(resetBtn)
        topBar.addView(cancelBtn)
        addView(topBar)
    }

    private fun createBarButton(
        label: String,
        bgHex: String = "#13382C",
        onClick: () -> Unit
    ): Button =
        Button(context).apply {
            text = label
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            minHeight = dp(44)
            setPadding(dp(8), dp(4), dp(8), dp(4))
            background = GradientDrawable().apply {
                setColor(Color.parseColor(bgHex))
                cornerRadius = dp(8).toFloat()
            }
            layoutParams = LinearLayout.LayoutParams(
                LayoutParams.WRAP_CONTENT,
                LayoutParams.WRAP_CONTENT
            ).apply { marginStart = dp(5) }
            setOnClickListener { onClick() }
        }

    private fun updatePrompt() {
        val nextIdx = tappedCorners.size
        promptView.text = if (nextIdx < 4) {
            cornerPrompts[nextIdx]
        } else {
            "4/4 Corners Saved!"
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
        private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#00E676")
            style = Paint.Style.STROKE
            strokeWidth = 5f
        }
        private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#FFD600")
            style = Paint.Style.FILL
        }
        private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 28f
            typeface = Typeface.DEFAULT_BOLD
            textAlign = Paint.Align.LEFT
        }
        private val screenOrigin = IntArray(2)

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (event.actionMasked == MotionEvent.ACTION_UP) {
                if (tappedCorners.size < 4) {
                    getLocationOnScreen(screenOrigin)
                    tappedCorners.add(Pt(screenOrigin[0] + event.x, screenOrigin[1] + event.y))
                    updatePrompt()
                    if (tappedCorners.size == 4) {
                        val corners = TableCorners(
                            p1TopLeft = tappedCorners[0],
                            p2BottomLeft = tappedCorners[1],
                            p3BottomRight = tappedCorners[2],
                            p4TopRight = tappedCorners[3],
                            referenceWidth = screenWidth,
                            referenceHeight = screenHeight
                        )
                        onCompleted(corners)
                    }
                }
                return true
            }
            return event.actionMasked == MotionEvent.ACTION_DOWN
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            getLocationOnScreen(screenOrigin)
            val ox = screenOrigin[0].toFloat()
            val oy = screenOrigin[1].toFloat()

            for (i in 0 until tappedCorners.lastIndex) {
                val a = tappedCorners[i]
                val b = tappedCorners[i + 1]
                canvas.drawLine(a.x - ox, a.y - oy, b.x - ox, b.y - oy, linePaint)
            }
            if (tappedCorners.size == 4) {
                val last = tappedCorners[3]
                val first = tappedCorners[0]
                canvas.drawLine(last.x - ox, last.y - oy, first.x - ox, first.y - oy, linePaint)
            }

            for ((idx, pt) in tappedCorners.withIndex()) {
                val lx = pt.x - ox
                val ly = pt.y - oy
                canvas.drawCircle(lx, ly, 12f, dotPaint)
                canvas.drawText(
                    "P${idx + 1} (${pt.x.roundToInt()}, ${pt.y.roundToInt()})",
                    lx + 14f,
                    ly - 10f,
                    textPaint
                )
            }
        }
    }
}
