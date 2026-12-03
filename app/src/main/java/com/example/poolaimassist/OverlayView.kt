package com.example.poolaimassist

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.view.View
import kotlin.math.max

object OverlayRenderer {

    private val tablePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#00E676")
        style = Paint.Style.STROKE
        strokeWidth = 4f
    }

    private val pocketCyanPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#00E5FF")
        style = Paint.Style.STROKE
        strokeWidth = 4.5f
    }

    private val pocketFailedPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FF5252")
        style = Paint.Style.STROKE
        strokeWidth = 4f
    }

    private val pocketFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(42, 0, 229, 255)
        style = Paint.Style.FILL
    }

    private val ballStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 4f
    }

    private val cueAimOutlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(200, 0, 0, 0)
        style = Paint.Style.STROKE
        strokeWidth = 9.5f
        strokeCap = Paint.Cap.ROUND
    }

    private val cueAimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 5.4f
        strokeCap = Paint.Cap.ROUND
    }

    private val cueStopDotFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.FILL
    }

    private val dotOutlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(220, 0, 0, 0)
        style = Paint.Style.FILL
    }

    private val bounceNodePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FFD600")
        style = Paint.Style.FILL
    }

    private val ghostBallPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 3.6f
    }

    private val firstContactPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FFD600")
        style = Paint.Style.STROKE
        strokeWidth = 3.5f
    }

    private val firstContactFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FF3D00")
        style = Paint.Style.FILL
    }

    private val objectYellowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FFD600")
        style = Paint.Style.STROKE
        strokeWidth = 5.6f
        strokeCap = Paint.Cap.ROUND
    }

    private val objectYellowDotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FFD600")
        style = Paint.Style.FILL
    }

    private val objectBluePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#2979FF")
        style = Paint.Style.STROKE
        strokeWidth = 5.6f
        strokeCap = Paint.Cap.ROUND
    }

    private val objectBlueDotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#2979FF")
        style = Paint.Style.FILL
    }

    private val pocketHighlightPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#00E676")
        style = Paint.Style.STROKE
        strokeWidth = 5.5f
    }

    private val labelBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(205, 8, 22, 17)
        style = Paint.Style.FILL
    }

    private val labelTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 26f
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        textAlign = Paint.Align.CENTER
    }

    private val hudBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(210, 7, 17, 14)
        style = Paint.Style.FILL
    }

    private val hudBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#00E676")
        style = Paint.Style.STROKE
        strokeWidth = 2.5f
    }

    private val hudTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#EAF6F1")
        textSize = 28f
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        textAlign = Paint.Align.CENTER
    }

    fun draw(
        canvas: Canvas,
        result: FrameAnalysisResult,
        settings: AimAssistSettings,
        scaleX: Float = 1f,
        scaleY: Float = 1f,
        displayWidth: Float? = null,
        displayHeight: Float? = null
    ) {
        val sx = scaleX
        val sy = scaleY
        val sMean = (sx + sy) * 0.5f
        val targetW = displayWidth ?: canvas.width.toFloat()
        val targetH = displayHeight ?: canvas.height.toFloat()

        val table = result.table
        // 1. Calibrated 4-corner table border & pocket rings shown ONLY in Debug Mode
        if (settings.debugMode && table != null && table.isValid) {
            val c = table.corners
            if (c != null) {
                canvas.drawLine(c.p1TopLeft.x * sx, c.p1TopLeft.y * sy, c.p2BottomLeft.x * sx, c.p2BottomLeft.y * sy, tablePaint)
                canvas.drawLine(c.p2BottomLeft.x * sx, c.p2BottomLeft.y * sy, c.p3BottomRight.x * sx, c.p3BottomRight.y * sy, tablePaint)
                canvas.drawLine(c.p3BottomRight.x * sx, c.p3BottomRight.y * sy, c.p4TopRight.x * sx, c.p4TopRight.y * sy, tablePaint)
                canvas.drawLine(c.p4TopRight.x * sx, c.p4TopRight.y * sy, c.p1TopLeft.x * sx, c.p1TopLeft.y * sy, tablePaint)
            } else {
                val rect = RectF(
                    table.bounds.left * sx,
                    table.bounds.top * sy,
                    table.bounds.right * sx,
                    table.bounds.bottom * sy
                )
                canvas.drawRect(rect, tablePaint)
            }

            if (result.pockets.pockets.isNotEmpty()) {
                for (pocket in result.pockets.pockets) {
                    val px = pocket.center.x * sx
                    val py = pocket.center.y * sy
                    val pr = max(14f, pocket.radius * sMean)
                    canvas.drawCircle(px, py, pr, pocketFillPaint)
                    canvas.drawCircle(px, py, pr, pocketCyanPaint)
                }
            }
        }

        // 2. White Aim Line Mode (Solid glowing white cue path + start & end dots)
        val guides = result.shotGuides
        val primaryGuide = guides.firstOrNull { !it.isBlocked } ?: guides.firstOrNull()
        val endDotR = max(7.5f, 8.5f * sMean)

        if (settings.whiteAimLineMode && result.isLiveAimActive && result.liveAimCushionPath.size >= 2) {
            val pts = result.liveAimCushionPath
            val cueRadiusPx = max(12f, (table?.bounds?.let { kotlin.math.min(it.width, it.height) * 0.032f } ?: 16f) * sMean)
            for (i in 0 until pts.lastIndex) {
                val x1 = pts[i].x * sx
                val y1 = pts[i].y * sy
                val x2 = pts[i + 1].x * sx
                val y2 = pts[i + 1].y * sy
                if (i == 0) {
                    val segLen = kotlin.math.hypot((x2 - x1).toDouble(), (y2 - y1).toDouble()).toFloat()
                    if (segLen > cueRadiusPx * 1.1f) {
                        val ux = (x2 - x1) / segLen
                        val uy = (y2 - y1) / segLen
                        val ox1 = x1 + ux * (cueRadiusPx * 0.90f)
                        val oy1 = y1 + uy * (cueRadiusPx * 0.90f)
                        canvas.drawLine(ox1, oy1, x2, y2, cueAimOutlinePaint)
                    }
                    canvas.drawLine(x1, y1, x2, y2, cueAimPaint)
                } else {
                    canvas.drawLine(x1, y1, x2, y2, cueAimOutlinePaint)
                    canvas.drawLine(x1, y1, x2, y2, cueAimPaint)
                    canvas.drawCircle(x1, y1, endDotR * 0.85f, dotOutlinePaint)
                    canvas.drawCircle(x1, y1, endDotR * 0.65f, cueStopDotFillPaint)
                }
            }
            // Small crisp white center anchor on cue ball (no dark ring so cue-ball white disc stays clean for MediaProjection)
            val sx0 = pts.first().x * sx
            val sy0 = pts.first().y * sy
            canvas.drawCircle(sx0, sy0, max(4f, endDotR * 0.55f), cueStopDotFillPaint)

            // If no local contact (pure open bank shot), draw final cue stop dot at end of white line
            if (!settings.localContactMode || primaryGuide == null) {
                val endPt = pts.last()
                canvas.drawCircle(endPt.x * sx, endPt.y * sy, endDotR * 1.15f, dotOutlinePaint)
                canvas.drawCircle(endPt.x * sx, endPt.y * sy, endDotR * 0.90f, cueStopDotFillPaint)
            }
        }

        // 3. Local Contact Mode (Ghost ball, Solid White Cue Deflection + Stop Dot, Solid Yellow -> Blue Object Path + Stop Dot)
        if (settings.localContactMode && primaryGuide != null) {
            val target = result.contactedBall ?: primaryGuide.targetBall
            val tx = target.center.x * sx
            val ty = target.center.y * sy
            val tr = max(10f, target.radius * sMean)
            ballStrokePaint.color = Color.parseColor("#FFD600")
            canvas.drawCircle(tx, ty, tr + 2f, ballStrokePaint)

            // Crisp Ghost Ball circle + first contact center mark
            val gx = primaryGuide.ghostBallCenter.x * sx
            val gy = primaryGuide.ghostBallCenter.y * sy
            canvas.drawCircle(gx, gy, tr, dotOutlinePaint.apply { alpha = 40 })
            dotOutlinePaint.alpha = 220
            canvas.drawCircle(gx, gy, tr, ghostBallPaint)

            val fx = primaryGuide.firstContactPoint.x * sx
            val fy = primaryGuide.firstContactPoint.y * sy
            canvas.drawCircle(fx, fy, 6.5f, firstContactFillPaint)
            canvas.drawCircle(fx, fy, 11f, firstContactPaint)

            // Cue Ball Post-Impact Deflection: SOLID WHITE line + WHITE final stopping dot!
            if (primaryGuide.cushionBouncePoints.size >= 2) {
                val cuePts = primaryGuide.cushionBouncePoints
                for (i in 0 until cuePts.lastIndex) {
                    val x1 = cuePts[i].x * sx
                    val y1 = cuePts[i].y * sy
                    val x2 = cuePts[i + 1].x * sx
                    val y2 = cuePts[i + 1].y * sy
                    canvas.drawLine(x1, y1, x2, y2, cueAimOutlinePaint)
                    canvas.drawLine(x1, y1, x2, y2, cueAimPaint)
                    if (i > 0 && i < cuePts.lastIndex) {
                        canvas.drawCircle(x1, y1, endDotR * 0.75f, dotOutlinePaint)
                        canvas.drawCircle(x1, y1, endDotR * 0.58f, cueStopDotFillPaint)
                    }
                }
                val cueEnd = cuePts.last()
                canvas.drawCircle(cueEnd.x * sx, cueEnd.y * sy, endDotR * 1.15f, dotOutlinePaint)
                canvas.drawCircle(cueEnd.x * sx, cueEnd.y * sy, endDotR * 0.92f, cueStopDotFillPaint)
            }

            // Object Ball Post-Impact Path:
            // First segment = SOLID YELLOW (impact -> bounce/target), Final bank / pocket leg = SOLID ELECTRIC BLUE!
            if (primaryGuide.objectBallBouncePoints.size >= 2) {
                val objPts = primaryGuide.objectBallBouncePoints
                val hasMultipleLegs = objPts.size >= 3
                val pocketed = primaryGuide.pocketsHitAfterBank != null

                for (i in 0 until objPts.lastIndex) {
                    val x1 = objPts[i].x * sx
                    val y1 = objPts[i].y * sy
                    val x2 = objPts[i + 1].x * sx
                    val y2 = objPts[i + 1].y * sy
                    val useBlue = (hasMultipleLegs && i == objPts.lastIndex - 1) || (!hasMultipleLegs && pocketed)
                    val linePaint = if (useBlue) objectBluePaint else objectYellowPaint

                    canvas.drawLine(x1, y1, x2, y2, cueAimOutlinePaint)
                    canvas.drawLine(x1, y1, x2, y2, linePaint)

                    if (i > 0 && i < objPts.lastIndex) {
                        canvas.drawCircle(x1, y1, endDotR * 0.9f, dotOutlinePaint)
                        canvas.drawCircle(x1, y1, endDotR * 0.7f, objectYellowDotPaint)
                    }
                }

                // Target ball center anchor ring
                canvas.drawCircle(tx, ty, endDotR * 0.72f, dotOutlinePaint)
                canvas.drawCircle(tx, ty, endDotR * 0.54f, objectYellowDotPaint)

                // Final power-predicted Object Ball resting dot (Blue when banked/pocketed, Yellow on direct stop)
                val objEnd = objPts.last()
                val finalDotPaint = if (hasMultipleLegs || pocketed) objectBlueDotPaint else objectYellowDotPaint
                canvas.drawCircle(objEnd.x * sx, objEnd.y * sy, endDotR * 1.2f, dotOutlinePaint)
                canvas.drawCircle(objEnd.x * sx, objEnd.y * sy, endDotR * 0.96f, finalDotPaint)

                primaryGuide.pocketsHitAfterBank?.let { targetPocket ->
                    val px = targetPocket.center.x * sx
                    val py = targetPocket.center.y * sy
                    val pr = max(16f, targetPocket.radius * sMean * 1.15f)
                    canvas.drawCircle(px, py, pr, pocketHighlightPaint)
                }
            }
        }

        // 4. Live Power & Status Badge (shown when actively pulling power bar OR when Debug Mode is on)
        if ((settings.debugMode || result.isPowerPulling) && table != null && table.isValid) {
            val powerPct = (result.shotPower * 100f).toInt().coerceIn(5, 100)
            val aimTag = if (result.isLiveAimActive && result.liveAimAngleDeg != null) {
                "AIM ${"%.1f".format(result.liveAimAngleDeg)}°"
            } else {
                "AIM"
            }
            val contactTag = if (result.localContactDetected) "HIT" else "OPEN"
            val pwrTag = if (result.isPowerPulling) "PWR $powerPct%" else "PWR AUTO"
            val statusText = if (settings.debugMode) {
                "$aimTag | $contactTag | $pwrTag | ${result.frameWidth}x${result.frameHeight}"
            } else {
                "$pwrTag | $contactTag"
            }
            val compact = targetH < 850f
            hudTextPaint.textSize = if (compact) 20f else 24f
            val pillW = minOf(targetW * 0.78f, hudTextPaint.measureText(statusText) + 36f)
            val cx = targetW * 0.5f
            val topY = if (compact) 8f else 16f
            val pillH = if (compact) 34f else 42f
            val pillRect = RectF(cx - pillW * 0.5f, topY, cx + pillW * 0.5f, topY + pillH)
            hudBorderPaint.color = if (result.isPowerPulling) Color.parseColor("#FFD600") else Color.parseColor("#00E676")
            canvas.drawRoundRect(pillRect, 16f, 16f, hudBgPaint)
            canvas.drawRoundRect(pillRect, 16f, 16f, hudBorderPaint)
            canvas.drawText(statusText, cx, topY + pillH * 0.68f, hudTextPaint)
        }
    }

    private fun drawPillLabel(canvas: Canvas, text: String, cx: Float, baselineY: Float, accentColor: Int) {
        val textW = labelTextPaint.measureText(text)
        val padX = 10f
        val rect = RectF(cx - textW * 0.5f - padX, baselineY - 24f, cx + textW * 0.5f + padX, baselineY + 6f)
        canvas.drawRoundRect(rect, 8f, 8f, labelBgPaint)
        labelTextPaint.color = ensureVisibleStrokeColor(accentColor)
        canvas.drawText(text, cx, baselineY - 2f, labelTextPaint)
    }

    private fun ensureVisibleStrokeColor(argb: Int): Int {
        val r = Color.red(argb)
        val g = Color.green(argb)
        val b = Color.blue(argb)
        // Brighten very dark colors (e.g. 8-ball black) so lines & text remain visible on dark felt
        return if (r + g + b < 130) Color.parseColor("#40C4FF") else argb
    }
}

class OverlayView(context: Context) : View(context) {

    private var currentResult: FrameAnalysisResult? = null
    private var currentSettings: AimAssistSettings = AimAssistSettings()
    private var displayWidth: Int = 0
    private var displayHeight: Int = 0
    private val screenOrigin = IntArray(2)

    fun updateDisplayMetrics(realWidth: Int, realHeight: Int) {
        displayWidth = realWidth
        displayHeight = realHeight
        postInvalidate()
    }

    fun updateFrame(result: FrameAnalysisResult, settings: AimAssistSettings) {
        currentResult = result
        currentSettings = settings
        postInvalidate()
    }

    fun clearOverlay() {
        currentResult = null
        postInvalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val res = currentResult ?: return
        if (res.frameWidth <= 0 || res.frameHeight <= 0) return

        getLocationOnScreen(screenOrigin)
        val targetW = if (displayWidth > 0) displayWidth.toFloat() else width.toFloat()
        val targetH = if (displayHeight > 0) displayHeight.toFloat() else height.toFloat()
        val scaleX = targetW / res.frameWidth.toFloat()
        val scaleY = targetH / res.frameHeight.toFloat()

        val saveCount = canvas.save()
        if (screenOrigin[0] != 0 || screenOrigin[1] != 0) {
            canvas.translate(-screenOrigin[0].toFloat(), -screenOrigin[1].toFloat())
        }
        OverlayRenderer.draw(canvas, res, currentSettings, scaleX, scaleY, targetW, targetH)
        canvas.restoreToCount(saveCount)
    }
}
