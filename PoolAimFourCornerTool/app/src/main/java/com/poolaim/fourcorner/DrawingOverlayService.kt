package com.poolaim.fourcorner

import android.app.Service
import android.content.BroadcastReceiver
import android.content.Intent
import android.content.IntentFilter
import android.graphics.*
import android.os.IBinder
import android.view.*
import android.widget.*
import kotlin.math.hypot

/**
 * Real-time 8 Ball Pool Shot & 6-Pocket Overlay.
 * - Automatically hides when not in landscape game mode (no stray rings on portrait screens).
 * - Locks onto all 6 pockets & all balls inside the table.
 * - Reads the white aiming line in real time, computes exact target ball deflection + bank bounce + cue tangent line!
 */
class DrawingOverlayService : Service() {
    private lateinit var wm: WindowManager
    private lateinit var canvasView: DrawView
    private lateinit var miniButton: TextView
    private var miniLp: WindowManager.LayoutParams? = null

    private var detectedX = FloatArray(0)
    private var detectedY = FloatArray(0)
    private var detectedR = FloatArray(0)
    private var detectedIsCue = BooleanArray(0)
    private var pocketX = FloatArray(0)
    private var pocketY = FloatArray(0)
    private var pocketR = FloatArray(0)
    private var tableLeft = 0f
    private var tableTop = 0f
    private var tableRight = 0f
    private var tableBottom = 0f
    private var tableValid = false
    private var aimValid = false
    private var aimSx = 0f
    private var aimSy = 0f
    private var aimHx = 0f
    private var aimHy = 0f
    private var aimDx = 0f
    private var aimDy = 0f
    private var detectedScreenWidth = 0
    private var detectedScreenHeight = 0

    private val detectionReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: android.content.Context?, intent: Intent?) {
            if (intent?.action != ScreenCaptureService.ACTION_DETECTIONS) return
            detectedX = intent.getFloatArrayExtra("ball_x") ?: FloatArray(0)
            detectedY = intent.getFloatArrayExtra("ball_y") ?: FloatArray(0)
            detectedR = intent.getFloatArrayExtra("ball_r") ?: FloatArray(0)
            detectedIsCue = intent.getBooleanArrayExtra("ball_is_cue") ?: BooleanArray(0)
            pocketX = intent.getFloatArrayExtra("pocket_x") ?: FloatArray(0)
            pocketY = intent.getFloatArrayExtra("pocket_y") ?: FloatArray(0)
            pocketR = intent.getFloatArrayExtra("pocket_r") ?: FloatArray(0)
            tableLeft = intent.getFloatExtra("table_left", 0f)
            tableTop = intent.getFloatExtra("table_top", 0f)
            tableRight = intent.getFloatExtra("table_right", 0f)
            tableBottom = intent.getFloatExtra("table_bottom", 0f)
            tableValid = intent.getBooleanExtra("table_valid", false)
            aimValid = intent.getBooleanExtra("aim_valid", false)
            aimSx = intent.getFloatExtra("aim_sx", 0f)
            aimSy = intent.getFloatExtra("aim_sy", 0f)
            aimHx = intent.getFloatExtra("aim_hx", 0f)
            aimHy = intent.getFloatExtra("aim_hy", 0f)
            aimDx = intent.getFloatExtra("aim_dx", 0f)
            aimDy = intent.getFloatExtra("aim_dy", 0f)
            detectedScreenWidth = intent.getIntExtra("screen_width", 0)
            detectedScreenHeight = intent.getIntExtra("screen_height", 0)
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

        miniButton = TextView(this).apply {
            text = "✕"
            textSize = 14f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.argb(175, 210, 45, 55))
            setPadding(dp(7), dp(2), dp(7), dp(2))
        }
        miniLp = WindowManager.LayoutParams(
            dp(34), dp(30), type,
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
            color = Color.argb(95, 0, 255, 170)
            style = Paint.Style.STROKE
            strokeWidth = 2.0f
        }
        private val pocketRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(230, 0, 255, 136)
            style = Paint.Style.STROKE
            strokeWidth = 3.2f
        }
        private val pocketCenterPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(240, 0, 255, 136)
            style = Paint.Style.FILL
        }
        private val cueBallPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.STROKE
            strokeWidth = 3.2f
        }
        private val objectBallPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(210, 255, 225, 60)
            style = Paint.Style.STROKE
            strokeWidth = 2.5f
        }
        private val liveAimWhitePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(235, 255, 255, 255)
            style = Paint.Style.STROKE
            strokeWidth = 3.2f
        }
        private val ghostRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(230, 0, 245, 255)
            style = Paint.Style.STROKE
            strokeWidth = 2.8f
        }
        private val targetRayPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(245, 0, 255, 140)
            style = Paint.Style.STROKE
            strokeWidth = 3.8f
        }
        private val cueDeflectPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(200, 255, 255, 255)
            style = Paint.Style.STROKE
            strokeWidth = 2.4f
            pathEffect = DashPathEffect(floatArrayOf(12f, 10f), 0f)
        }
        private val suggestedPocketPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(150, 0, 230, 255)
            style = Paint.Style.STROKE
            strokeWidth = 2.2f
            pathEffect = DashPathEffect(floatArrayOf(10f, 10f), 0f)
        }

        override fun onDraw(c: Canvas) {
            super.onDraw(c)
            // Only render when in landscape 8 Ball Pool gameplay (ignore portrait app/home screen)
            if (width <= height || detectedScreenWidth <= detectedScreenHeight) return
            if (detectedScreenWidth <= 0 || detectedScreenHeight <= 0) return

            val sx = width.toFloat() / detectedScreenWidth.toFloat()
            val sy = height.toFloat() / detectedScreenHeight.toFloat()
            val avgScale = (sx + sy) / 2f

            val tL = tableLeft * sx
            val tT = tableTop * sy
            val tR = tableRight * sx
            val tB = tableBottom * sy

            // 1. Subtle table cushion rectangle
            if (tableValid && tR > tL && tB > tT) {
                c.drawRect(tL, tT, tR, tB, tableBoundaryPaint)
            }

            // 2. Draw all 6 pockets locked to the pocket holes
            for (i in pocketX.indices) {
                val px = pocketX[i] * sx
                val py = pocketY.getOrElse(i) { 0f } * sy
                val pr = (pocketR.getOrElse(i) { 18f } * avgScale).coerceAtLeast(10f)
                c.drawCircle(px, py, pr, pocketRingPaint)
                c.drawCircle(px, py, 3.5f, pocketCenterPaint)
            }

            // 3. Draw clean circles on detected balls
            var cueIdx = -1
            for (i in detectedX.indices) {
                val isCue = detectedIsCue.getOrElse(i) { false }
                if (isCue) cueIdx = i
                val x = detectedX[i] * sx
                val y = detectedY[i] * sy
                val r = (detectedR.getOrElse(i) { 12f } * avgScale).coerceAtLeast(7f)
                c.drawCircle(x, y, r + 1.5f, if (isCue) cueBallPaint else objectBallPaint)
            }

            // 4. REAL-TIME LIVE AIMING LINE ANALYSIS (when player aims the white line at any target ball or rail)
            if (aimValid && tR > tL && tB > tT) {
                val sx0 = aimSx * sx
                val sy0 = aimSy * sy
                val hx = aimHx * sx
                val hy = aimHy * sy
                val ballR = if (cueIdx >= 0) (detectedR.getOrElse(cueIdx) { 12f } * avgScale).coerceAtLeast(8f) else 14f

                // White aiming line from cue ball to ghost impact point
                c.drawLine(sx0, sy0, hx, hy, liveAimWhitePaint)
                // Ghost ball impact circle
                c.drawCircle(hx, hy, ballR, ghostRingPaint)

                // Find if ghost ball hits an object ball
                var hitBallIdx = -1
                var bestDist = Float.MAX_VALUE
                for (i in detectedX.indices) {
                    if (i == cueIdx) continue
                    val bx = detectedX[i] * sx
                    val by = detectedY[i] * sy
                    val br = (detectedR.getOrElse(i) { 12f } * avgScale).coerceAtLeast(8f)
                    val d = hypot((bx - hx).toDouble(), (by - hy).toDouble()).toFloat()
                    if (d <= (ballR + br) * 1.25f && d < bestDist) {
                        bestDist = d
                        hitBallIdx = i
                    }
                }

                if (hitBallIdx >= 0) {
                    // Object ball physical trajectory = vector from ghost ball center (hx, hy) -> object ball center (bx, by)
                    val bx = detectedX[hitBallIdx] * sx
                    val by = detectedY[hitBallIdx] * sy
                    val br = (detectedR.getOrElse(hitBallIdx) { 12f } * avgScale).coerceAtLeast(8f)
                    val vx = bx - hx
                    val vy = by - hy
                    val vLen = hypot(vx.toDouble(), vy.toDouble()).toFloat()
                    if (vLen > 0.5f) {
                        val ux = vx / vLen
                        val uy = vy / vLen

                        // Draw extended target ball path (including 1 cushion bounce if it hits a rail!)
                        drawBouncedRay(c, bx, by, ux, uy, br, tL, tT, tR, tB, targetRayPaint)

                        // Draw cue ball post-impact tangent deflection line (90 degrees to object ball path)
                        val dotCue = aimDx * ux + aimDy * uy
                        val tx = aimDx - dotCue * ux
                        val ty = aimDy - dotCue * uy
                        val tLen = hypot(tx.toDouble(), ty.toDouble()).toFloat()
                        if (tLen > 0.08f) {
                            val tux = tx / tLen
                            val tuy = ty / tLen
                            c.drawLine(hx, hy, hx + tux * (ballR * 9f), hy + tuy * (ballR * 9f), cueDeflectPaint)
                        }
                    }
                } else {
                    // Cushion bank shot preview when aiming directly at a rail
                    drawBouncedRay(c, hx, hy, aimDx, aimDy, ballR, tL, tT, tR, tB, cueDeflectPaint)
                }
            } else if (cueIdx >= 0 && pocketX.size == 6) {
                // Standby helper: show top 2 straightest pocket lines before player pulls the cue stick
                val cx = detectedX[cueIdx] * sx
                val cy = detectedY[cueIdx] * sy
                val cueR = (detectedR.getOrElse(cueIdx) { 12f } * avgScale).coerceAtLeast(8f)

                data class Shot(val gx: Float, val gy: Float, val bx: Float, val by: Float, val px: Float, val py: Float, val score: Float)
                val list = mutableListOf<Shot>()
                for (i in detectedX.indices) {
                    if (i == cueIdx) continue
                    val bx = detectedX[i] * sx
                    val by = detectedY[i] * sy
                    val br = (detectedR.getOrElse(i) { 12f } * avgScale).coerceAtLeast(8f)
                    for (p in pocketX.indices) {
                        val px = pocketX[p] * sx
                        val py = pocketY[p] * sy
                        val dx = px - bx; val dy = py - by
                        val dist = hypot(dx.toDouble(), dy.toDouble()).toFloat()
                        if (dist < 1f) continue
                        val ux = dx / dist; val uy = dy / dist
                        val gx = bx - ux * (cueR + br)
                        val gy = by - uy * (cueR + br)
                        val cdx = gx - cx; val cdy = gy - cy
                        val cdist = hypot(cdx.toDouble(), cdy.toDouble()).toFloat()
                        if (cdist < 1f) continue
                        val dot = (cdx / cdist) * ux + (cdy / cdist) * uy
                        if (dot > 0.65f) {
                            list.add(Shot(gx, gy, bx, by, px, py, dot * 1000f - (cdist + dist) * 0.25f))
                        }
                    }
                }
                list.sortedByDescending { it.score }.take(2).forEach { s ->
                    c.drawLine(cx, cy, s.gx, s.gy, suggestedPocketPaint)
                    c.drawLine(s.bx, s.by, s.px, s.py, suggestedPocketPaint)
                }
            }
        }

        /**
         * Casts a ray from (startX, startY) in direction (dirX, dirY) inside the table cushions,
         * stopping if it enters any of the 6 pockets, or reflecting once off a cushion rail!
         */
        private fun drawBouncedRay(
            c: Canvas,
            startX: Float,
            startY: Float,
            dirX: Float,
            dirY: Float,
            ballR: Float,
            tL: Float,
            tT: Float,
            tR: Float,
            tB: Float,
            paint: Paint
        ) {
            val minX = tL + ballR
            val maxX = tR - ballR
            val minY = tT + ballR
            val maxY = tB - ballR
            if (maxX <= minX || maxY <= minY) return

            fun castSegment(x0: Float, y0: Float, dx: Float, dy: Float): Triple<Float, Float, Int> {
                var tMin = Float.MAX_VALUE
                var hitWall = 0 // 1 = vertical wall (flip dx), 2 = horizontal wall (flip dy)

                if (dx > 0.001f) {
                    val t = (maxX - x0) / dx
                    if (t > 0f && t < tMin) { tMin = t; hitWall = 1 }
                } else if (dx < -0.001f) {
                    val t = (minX - x0) / dx
                    if (t > 0f && t < tMin) { tMin = t; hitWall = 1 }
                }
                if (dy > 0.001f) {
                    val t = (maxY - y0) / dy
                    if (t > 0f && t < tMin) { tMin = t; hitWall = 2 }
                } else if (dy < -0.001f) {
                    val t = (minY - y0) / dy
                    if (t > 0f && t < tMin) { tMin = t; hitWall = 2 }
                }
                if (tMin == Float.MAX_VALUE) return Triple(x0, y0, 0)

                val ex = x0 + dx * tMin
                val ey = y0 + dy * tMin

                // Check if this segment drops directly into any of the 6 pockets
                for (p in pocketX.indices) {
                    val px = pocketX[p] * (width.toFloat() / detectedScreenWidth.toFloat())
                    val py = pocketY[p] * (height.toFloat() / detectedScreenHeight.toFloat())
                    val pr = (pocketR.getOrElse(p) { 18f } * ((width.toFloat() / detectedScreenWidth.toFloat() + height.toFloat() / detectedScreenHeight.toFloat()) / 2f)).coerceAtLeast(12f)
                    if (hypot((ex - px).toDouble(), (ey - py).toDouble()) <= pr * 1.45) {
                        return Triple(px, py, 0) // Pocketed!
                    }
                }
                return Triple(ex, ey, hitWall)
            }

            val (x1, y1, wall1) = castSegment(startX, startY, dirX, dirY)
            c.drawLine(startX, startY, x1, y1, paint)

            if (wall1 != 0) {
                val rdx = if (wall1 == 1) -dirX else dirX
                val rdy = if (wall1 == 2) -dirY else dirY
                val (x2, y2, _) = castSegment(x1, y1, rdx, rdy)
                c.drawLine(x1, y1, x2, y2, paint)
            }
        }
    }
}
