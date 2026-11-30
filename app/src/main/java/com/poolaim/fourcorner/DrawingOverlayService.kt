package com.poolaim.fourcorner

import android.app.Service
import android.content.BroadcastReceiver
import android.content.Intent
import android.content.IntentFilter
import android.graphics.*
import android.os.IBinder
import android.view.*
import android.widget.*
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Clean visual overlay for 8 Ball Pool.
 * Displays ONLY clean geometric analysis lines, 6 pocket targets, and ball rings — zero text clutter on the table.
 */
class DrawingOverlayService : Service() {
    private lateinit var wm: WindowManager
    private lateinit var canvasView: DrawView
    private lateinit var miniButton: TextView
    private var miniLp: WindowManager.LayoutParams? = null

    private var detectedX = FloatArray(0)
    private var detectedY = FloatArray(0)
    private var detectedR = FloatArray(0)
    private var detectedLabels = emptyArray<String>()
    private var pocketX = FloatArray(0)
    private var pocketY = FloatArray(0)
    private var pocketR = FloatArray(0)
    private var tableLeft = 0f
    private var tableTop = 0f
    private var tableRight = 0f
    private var tableBottom = 0f
    private var tableValid = false
    private var detectedScreenWidth = 0
    private var detectedScreenHeight = 0
    private var motionX1 = FloatArray(0)
    private var motionY1 = FloatArray(0)
    private var motionX2 = FloatArray(0)
    private var motionY2 = FloatArray(0)
    private var contactX = FloatArray(0)
    private var contactY = FloatArray(0)

    private val detectionReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: android.content.Context?, intent: Intent?) {
            if (intent?.action != ScreenCaptureService.ACTION_DETECTIONS) return
            detectedX = intent.getFloatArrayExtra("ball_x") ?: FloatArray(0)
            detectedY = intent.getFloatArrayExtra("ball_y") ?: FloatArray(0)
            detectedR = intent.getFloatArrayExtra("ball_r") ?: FloatArray(0)
            detectedLabels = intent.getStringArrayExtra("ball_labels") ?: emptyArray()
            pocketX = intent.getFloatArrayExtra("pocket_x") ?: FloatArray(0)
            pocketY = intent.getFloatArrayExtra("pocket_y") ?: FloatArray(0)
            pocketR = intent.getFloatArrayExtra("pocket_r") ?: FloatArray(0)
            tableLeft = intent.getFloatExtra("table_left", 0f)
            tableTop = intent.getFloatExtra("table_top", 0f)
            tableRight = intent.getFloatExtra("table_right", 0f)
            tableBottom = intent.getFloatExtra("table_bottom", 0f)
            tableValid = intent.getBooleanExtra("table_valid", false)
            detectedScreenWidth = intent.getIntExtra("screen_width", 0)
            detectedScreenHeight = intent.getIntExtra("screen_height", 0)
            motionX1 = intent.getFloatArrayExtra("motion_x1") ?: FloatArray(0)
            motionY1 = intent.getFloatArrayExtra("motion_y1") ?: FloatArray(0)
            motionX2 = intent.getFloatArrayExtra("motion_x2") ?: FloatArray(0)
            motionY2 = intent.getFloatArrayExtra("motion_y2") ?: FloatArray(0)
            contactX = intent.getFloatArrayExtra("contact_x") ?: FloatArray(0)
            contactY = intent.getFloatArrayExtra("contact_y") ?: FloatArray(0)
            if (::canvasView.isInitialized) canvasView.invalidate()
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        val filter = IntentFilter(ScreenCaptureService.ACTION_DETECTIONS)
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            registerReceiver(detectionReceiver, filter, RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            registerReceiver(detectionReceiver, filter)
        }

        val type = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        canvasView = DrawView()
        val canvasLp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT
        )
        wm.addView(canvasView, canvasLp)

        // Compact floating close/toggle pill in top-right corner so nothing blocks the 8 Ball Pool board
        miniButton = TextView(this).apply {
            text = "✕"
            textSize = 15f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.argb(180, 200, 45, 55))
            setPadding(dp(8), dp(2), dp(8), dp(2))
        }
        miniLp = WindowManager.LayoutParams(
            dp(36), dp(32), type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.RIGHT
            x = dp(8)
            y = dp(8)
        }
        wm.addView(miniButton, miniLp)
        enableMiniDrag()
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density + 0.5f).toInt()

    private fun enableMiniDrag() {
        var startX = 0
        var startY = 0
        var touchX = 0f
        var touchY = 0f
        var moved = false
        miniButton.setOnTouchListener { _, event ->
            val lp = miniLp ?: return@setOnTouchListener false
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    startX = lp.x; startY = lp.y
                    touchX = event.rawX; touchY = event.rawY
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - touchX).toInt()
                    val dy = (event.rawY - touchY).toInt()
                    if (kotlin.math.abs(dx) + kotlin.math.abs(dy) > dp(5)) moved = true
                    lp.x = (startX - dx).coerceAtLeast(0)
                    lp.y = (startY + dy).coerceAtLeast(0)
                    wm.updateViewLayout(miniButton, lp)
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) {
                        stopService(Intent(this, ScreenCaptureService::class.java))
                        stopSelf()
                    }
                    true
                }
                else -> true
            }
        }
    }

    override fun onDestroy() {
        try { wm.removeView(canvasView) } catch (_: Exception) {}
        try { wm.removeView(miniButton) } catch (_: Exception) {}
        try { unregisterReceiver(detectionReceiver) } catch (_: Exception) {}
        super.onDestroy()
    }

    inner class DrawView : View(this@DrawingOverlayService) {
        private val tableBoundaryPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(110, 0, 255, 170)
            style = Paint.Style.STROKE
            strokeWidth = 2.5f
        }
        private val pocketRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(220, 0, 255, 136)
            style = Paint.Style.STROKE
            strokeWidth = 3.5f
        }
        private val pocketCenterPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(230, 0, 255, 136)
            style = Paint.Style.FILL
        }
        private val cueBallPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.STROKE
            strokeWidth = 3.5f
        }
        private val objectBallPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(210, 255, 225, 60)
            style = Paint.Style.STROKE
            strokeWidth = 2.8f
        }
        private val aimLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(215, 255, 255, 255)
            style = Paint.Style.STROKE
            strokeWidth = 3.0f
            pathEffect = DashPathEffect(floatArrayOf(14f, 10f), 0f)
        }
        private val pocketLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(230, 0, 240, 255)
            style = Paint.Style.STROKE
            strokeWidth = 3.2f
        }
        private val ghostBallPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(190, 0, 240, 255)
            style = Paint.Style.STROKE
            strokeWidth = 2.2f
        }
        private val motionPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(190, 80, 220, 255)
            strokeWidth = 3.2f
            style = Paint.Style.STROKE
        }
        private val contactPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(210, 255, 80, 220)
            strokeWidth = 3.2f
            style = Paint.Style.STROKE
        }

        override fun onDraw(c: Canvas) {
            super.onDraw(c)
            if (detectedScreenWidth <= 0 || detectedScreenHeight <= 0) return
            val sx = width.toFloat() / detectedScreenWidth.toFloat()
            val sy = height.toFloat() / detectedScreenHeight.toFloat()
            val avgScale = (sx + sy) / 2f

            // 1. Subtle table cushion boundary
            if (tableValid && tableRight > tableLeft && tableBottom > tableTop) {
                c.drawRect(tableLeft * sx, tableTop * sy, tableRight * sx, tableBottom * sy, tableBoundaryPaint)
            }

            // 2. Draw all 6 detected pockets (clean rings + center dots, NO text)
            for (i in pocketX.indices) {
                val px = pocketX[i] * sx
                val py = pocketY.getOrElse(i) { 0f } * sy
                val pr = (pocketR.getOrElse(i) { 18f } * avgScale).coerceAtLeast(10f)
                c.drawCircle(px, py, pr, pocketRingPaint)
                c.drawCircle(px, py, 4f, pocketCenterPaint)
            }

            if (detectedX.isEmpty()) return

            // 3. Draw clean circles around detected balls (NO text labels!)
            val cueIndex = detectedLabels.indexOf("CUE")
            for (i in detectedX.indices) {
                val x = detectedX[i] * sx
                val y = detectedY[i] * sy
                val r = (detectedR.getOrElse(i) { 12f } * avgScale).coerceAtLeast(8f)
                val paint = if (i == cueIndex) cueBallPaint else objectBallPaint
                c.drawCircle(x, y, r + 2f, paint)
            }

            // 4. Draw clean analysis lines: Cue Ball -> Ghost Ball -> Best Straight Pocket Shot
            if (cueIndex >= 0 && pocketX.size == 6) {
                val cx = detectedX[cueIndex] * sx
                val cy = detectedY[cueIndex] * sy
                val cueR = (detectedR.getOrElse(cueIndex) { 12f } * avgScale).coerceAtLeast(8f)

                data class ShotCandidate(
                    val bx: Float, val by: Float, val br: Float,
                    val gx: Float, val gy: Float,
                    val px: Float, val py: Float,
                    val score: Float
                )

                val shots = mutableListOf<ShotCandidate>()
                for (i in detectedX.indices) {
                    if (i == cueIndex) continue
                    val bx = detectedX[i] * sx
                    val by = detectedY[i] * sy
                    val br = (detectedR.getOrElse(i) { 12f } * avgScale).coerceAtLeast(8f)

                    // Find the straightest/closest pocket for this ball
                    for (p in pocketX.indices) {
                        val px = pocketX[p] * sx
                        val py = pocketY[p] * sy

                        val toPocketX = px - bx
                        val toPocketY = py - by
                        val distToPocket = hypot(toPocketX, toPocketY)
                        if (distToPocket < 1f) continue

                        val dirX = toPocketX / distToPocket
                        val dirY = toPocketY / distToPocket

                        // Ghost ball center is 2*R behind the object ball away from the target pocket
                        val ghostDist = cueR + br
                        val gx = bx - dirX * ghostDist
                        val gy = by - dirY * ghostDist

                        val cueToGhostX = gx - cx
                        val cueToGhostY = gy - cy
                        val distCueToGhost = hypot(cueToGhostX, cueToGhostY)
                        if (distCueToGhost < 1f) continue

                        // Cut angle check: cos(theta) between cue->ghost and ball->pocket
                        val dot = (cueToGhostX / distCueToGhost) * dirX + (cueToGhostY / distCueToGhost) * dirY
                        // Only show physically makeable cut shots (angle < ~68 degrees, dot > 0.38)
                        if (dot > 0.38f) {
                            val score = dot * 1000f - (distCueToGhost + distToPocket) * 0.25f
                            shots.add(ShotCandidate(bx, by, br, gx, gy, px, py, score))
                        }
                    }
                }

                // Draw top 3 cleanest shot lines (Cue -> Ghost -> Pocket)
                shots.sortedByDescending { it.score }.take(3).forEach { s ->
                    // Line from Cue Ball to Ghost Ball impact point
                    c.drawLine(cx, cy, s.gx, s.gy, aimLinePaint)
                    // Ghost ball circle
                    c.drawCircle(s.gx, s.gy, s.br, ghostBallPaint)
                    // Line from Object Ball center straight into the target pocket
                    c.drawLine(s.bx, s.by, s.px, s.py, pocketLinePaint)
                }
            }

            // 5. Observed motion lines & contact markers (clean geometry only)
            for (i in motionX1.indices) {
                c.drawLine(
                    motionX1[i] * sx, motionY1.getOrElse(i) { 0f } * sy,
                    motionX2.getOrElse(i) { 0f } * sx, motionY2.getOrElse(i) { 0f } * sy,
                    motionPaint
                )
            }
            for (i in contactX.indices) {
                val x = contactX[i] * sx
                val y = contactY.getOrElse(i) { 0f } * sy
                c.drawCircle(x, y, dp(10).toFloat(), contactPaint)
            }
        }
    }
}
