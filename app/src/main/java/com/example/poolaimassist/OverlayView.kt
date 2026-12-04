package com.example.poolaimassist

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.view.View
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min

object OverlayRenderer {

    private val tablePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#00E676")
        style = Paint.Style.STROKE
        strokeWidth = 4f
        strokeJoin = Paint.Join.ROUND
    }

    private val pocketCyanPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#00E5FF")
        style = Paint.Style.STROKE
        strokeWidth = 4.5f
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
        strokeJoin = Paint.Join.ROUND
    }

    private val cueAimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(225, 140, 242, 255)
        style = Paint.Style.STROKE
        strokeWidth = 2.8f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private val cueDeflectPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(185, 140, 242, 255)
        style = Paint.Style.STROKE
        strokeWidth = 2.4f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private val cueStopDotFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(225, 140, 242, 255)
        style = Paint.Style.FILL
    }

    private val dotOutlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(140, 0, 0, 0)
        style = Paint.Style.FILL
    }

    private val ghostBallPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(165, 140, 242, 255)
        style = Paint.Style.STROKE
        strokeWidth = 2.2f
    }

    private val firstContactPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(220, 255, 214, 0)
        style = Paint.Style.STROKE
        strokeWidth = 2.2f
    }

    private val firstContactFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FF5252")
        style = Paint.Style.FILL
    }

    private val objectYellowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(235, 255, 214, 0)
        style = Paint.Style.STROKE
        strokeWidth = 2.8f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private val objectYellowDotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(240, 255, 214, 0)
        style = Paint.Style.FILL
    }

    private val objectBluePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(235, 255, 214, 0)
        style = Paint.Style.STROKE
        strokeWidth = 2.8f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private val objectBlueDotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(240, 255, 214, 0)
        style = Paint.Style.FILL
    }

    private val comboGreenPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(235, 255, 82, 82)
        style = Paint.Style.STROKE
        strokeWidth = 2.8f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private val comboGreenDotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(240, 255, 82, 82)
        style = Paint.Style.FILL
    }

    private val pocketHighlightPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#00E676")
        style = Paint.Style.STROKE
        strokeWidth = 5.5f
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
        // 1. Show the 6 pocket rings cleanly, without drawing the green border around the table
        if (table != null && table.isValid && result.pockets.pockets.isNotEmpty()) {
            for (pocket in result.pockets.pockets) {
                val px = pocket.center.x * sx
                val py = pocket.center.y * sy
                val pr = max(14f, pocket.radius * sMean)
                canvas.drawCircle(px, py, pr, pocketFillPaint)
                canvas.drawCircle(px, py, pr, pocketCyanPaint)
            }
        }

        // 2. White Aim Line Mode (Solid crisp white cue path + bank bounce markers)
        val guides = result.shotGuides
        val primaryGuide = guides.firstOrNull { !it.isBlocked } ?: guides.firstOrNull()
        val endDotR = max(5.0f, 5.6f * sMean)

        if (settings.whiteAimLineMode && result.isLiveAimActive && result.liveAimCushionPath.size >= 2) {
            val pts = result.liveAimCushionPath
            val cueRadiusPx = max(12f, (table?.bounds?.let { min(it.width, it.height) * 0.032f } ?: 16f) * sMean)
            for (i in 0 until pts.lastIndex) {
                val x1 = pts[i].x * sx
                val y1 = pts[i].y * sy
                val x2 = pts[i + 1].x * sx
                val y2 = pts[i + 1].y * sy
                if (i == 0) {
                    // Do not draw heavy dark outline on primary segment 0 so MediaProjection
                    // does not trigger darkOutlineFraction penalties or self-occlude the game line
                    canvas.drawLine(x1, y1, x2, y2, cueAimPaint)
                } else {
                    canvas.drawLine(x1, y1, x2, y2, cueAimPaint)
                    canvas.drawCircle(x1, y1, endDotR * 0.85f, dotOutlinePaint)
                    canvas.drawCircle(x1, y1, endDotR * 0.65f, cueStopDotFillPaint)
                }
            }
            // Small crisp white center anchor on cue ball (no dark ring so cue-ball white disc stays clean)
            val sx0 = pts.first().x * sx
            val sy0 = pts.first().y * sy
            canvas.drawCircle(sx0, sy0, max(4f, endDotR * 0.55f), cueStopDotFillPaint)

            // On open cushion bank shots, mark end of white path
            if (!settings.localContactMode || primaryGuide == null) {
                val endPt = pts.last()
                canvas.drawCircle(endPt.x * sx, endPt.y * sy, endDotR * 1.15f, dotOutlinePaint)
                canvas.drawCircle(endPt.x * sx, endPt.y * sy, endDotR * 0.90f, cueStopDotFillPaint)
            }
        }

        // 3. Local Contact Mode (Ghost ball, White Cue Deflection, Yellow -> Blue Object Path)
        if (settings.localContactMode && primaryGuide != null) {
            val target = result.contactedBall ?: primaryGuide.targetBall
            val tx = target.center.x * sx
            val ty = target.center.y * sy
            val tr = max(10f, target.radius * sMean)
            ballStrokePaint.color = Color.argb(220, 255, 214, 0)
            canvas.drawCircle(tx, ty, tr + 2f, ballStrokePaint)

            val gx = primaryGuide.ghostBallCenter.x * sx
            val gy = primaryGuide.ghostBallCenter.y * sy
            canvas.drawCircle(gx, gy, tr, dotOutlinePaint.apply { alpha = 40 })
            dotOutlinePaint.alpha = 220
            canvas.drawCircle(gx, gy, tr, ghostBallPaint)

            val fx = primaryGuide.firstContactPoint.x * sx
            val fy = primaryGuide.firstContactPoint.y * sy
            canvas.drawCircle(fx, fy, 6.5f, firstContactFillPaint)
            canvas.drawCircle(fx, fy, 11f, firstContactPaint)

            // Cue Ball Post-Impact Deflection: SOLID WHITE path
            if (primaryGuide.cushionBouncePoints.size >= 2) {
                val cuePts = primaryGuide.cushionBouncePoints
                for (i in 0 until cuePts.lastIndex) {
                    val x1 = cuePts[i].x * sx
                    val y1 = cuePts[i].y * sy
                    val x2 = cuePts[i + 1].x * sx
                    val y2 = cuePts[i + 1].y * sy
                    canvas.drawLine(x1, y1, x2, y2, cueDeflectPaint)
                    if (i > 0 && i < cuePts.lastIndex) {
                        canvas.drawCircle(x1, y1, endDotR * 0.75f, dotOutlinePaint)
                        canvas.drawCircle(x1, y1, endDotR * 0.58f, cueStopDotFillPaint)
                    }
                }
                val cueEnd = cuePts.last()
                canvas.drawCircle(cueEnd.x * sx, cueEnd.y * sy, endDotR * 1.15f, dotOutlinePaint)
                canvas.drawCircle(cueEnd.x * sx, cueEnd.y * sy, endDotR * 0.92f, cueStopDotFillPaint)
            }

            // Object Ball Post-Impact Path (Yellow primary segment, Electric Blue bank/pocket leg)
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

                    canvas.drawLine(x1, y1, x2, y2, linePaint)

                    if (i > 0 && i < objPts.lastIndex) {
                        canvas.drawCircle(x1, y1, endDotR * 0.9f, dotOutlinePaint)
                        canvas.drawCircle(x1, y1, endDotR * 0.7f, objectYellowDotPaint)
                    }
                }

                canvas.drawCircle(tx, ty, endDotR * 0.72f, dotOutlinePaint)
                canvas.drawCircle(tx, ty, endDotR * 0.54f, objectYellowDotPaint)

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

            // Secondary Combo Ball (Ball 1 -> Ball 2 -> Target Pocket)
            val secBall = primaryGuide.secondaryTargetBall
            val secGhost = primaryGuide.secondaryGhostBallCenter
            if (secBall != null && secGhost != null) {
                val stx = secBall.center.x * sx
                val sty = secBall.center.y * sy
                val str = max(10f, secBall.radius * sMean)
                ballStrokePaint.color = Color.argb(230, 255, 82, 82)
                canvas.drawCircle(stx, sty, str + 2f, ballStrokePaint)

                canvas.drawCircle(secGhost.x * sx, secGhost.y * sy, str, ghostBallPaint)
                primaryGuide.secondaryFirstContactPoint?.let { sfc ->
                    canvas.drawCircle(sfc.x * sx, sfc.y * sy, 6.0f, firstContactFillPaint)
                    canvas.drawCircle(sfc.x * sx, sfc.y * sy, 10f, firstContactPaint)
                }

                val secPts = primaryGuide.secondaryObjectBallBouncePoints
                if (secPts.size >= 2) {
                    val secPocketed = primaryGuide.secondaryPocketHit != null
                    for (i in 0 until secPts.lastIndex) {
                        val x1 = secPts[i].x * sx
                        val y1 = secPts[i].y * sy
                        val x2 = secPts[i + 1].x * sx
                        val y2 = secPts[i + 1].y * sy
                        val paint2 = if (secPocketed || (secPts.size >= 3 && i == secPts.lastIndex - 1)) objectBluePaint else comboGreenPaint
                        canvas.drawLine(x1, y1, x2, y2, paint2)
                    }
                    val secEnd = secPts.last()
                    val endDot2 = if (secPocketed || secPts.size >= 3) objectBlueDotPaint else comboGreenDotPaint
                    canvas.drawCircle(secEnd.x * sx, secEnd.y * sy, endDotR * 1.15f, dotOutlinePaint)
                    canvas.drawCircle(secEnd.x * sx, secEnd.y * sy, endDotR * 0.92f, endDot2)

                    primaryGuide.secondaryPocketHit?.let { secPkt ->
                        val px = secPkt.center.x * sx
                        val py = secPkt.center.y * sy
                        val pr = max(16f, secPkt.radius * sMean * 1.15f)
                        canvas.drawCircle(px, py, pr, pocketHighlightPaint)
                    }
                }
            }
        }

        // 4. Debug-only HUD Badge
        if (false && settings.debugMode && table != null && table.isValid) {
            val aimTag = if (result.isLiveAimActive && result.liveAimAngleDeg != null) {
                "AIM ${"%.1f".format(result.liveAimAngleDeg)}°"
            } else {
                "AIM"
            }
            val contactTag = if (result.localContactDetected) "HIT" else "OPEN"
            val statusText = "$aimTag | $contactTag | ${result.frameWidth}x${result.frameHeight}"
            val compact = targetH < 850f
            hudTextPaint.textSize = if (compact) 20f else 24f
            val pillW = minOf(targetW * 0.78f, hudTextPaint.measureText(statusText) + 36f)
            val cx = targetW * 0.5f
            val topY = if (compact) 8f else 16f
            val pillH = if (compact) 34f else 42f
            val pillRect = RectF(cx - pillW * 0.5f, topY, cx + pillW * 0.5f, topY + pillH)
            hudBorderPaint.color = Color.parseColor("#00E676")
            canvas.drawRoundRect(pillRect, 16f, 16f, hudBgPaint)
            canvas.drawRoundRect(pillRect, 16f, 16f, hudBorderPaint)
            canvas.drawText(statusText, cx, topY + pillH * 0.68f, hudTextPaint)
        }
    }
}

class OverlayView(context: Context) : View(context) {

    private var targetResult: FrameAnalysisResult? = null
    private var displayResult: FrameAnalysisResult? = null
    private var currentSettings: AimAssistSettings = AimAssistSettings()
    private var displayWidth: Int = 0
    private var displayHeight: Int = 0
    private var lastDrawNs: Long = 0L
    private val screenOrigin = IntArray(2)

    fun updateDisplayMetrics(realWidth: Int, realHeight: Int) {
        displayWidth = realWidth
        displayHeight = realHeight
        postInvalidate()
    }

    fun updateFrame(result: FrameAnalysisResult, settings: AimAssistSettings) {
        currentSettings = settings
        targetResult = result
        val cur = displayResult
        if (cur != null && canSmoothMorph(cur, result)) {
            postInvalidateOnAnimation()
        } else {
            displayResult = result
            lastDrawNs = System.nanoTime()
            postInvalidate()
        }
    }

    fun clearOverlay() {
        targetResult = null
        displayResult = null
        lastDrawNs = 0L
        postInvalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val target = targetResult
        val current = displayResult ?: target ?: return
        if (current.frameWidth <= 0 || current.frameHeight <= 0) return

        var maxDelta = 0f
        val toRender = if (target != null && current !== target && canSmoothMorph(current, target)) {
            val nowNs = System.nanoTime()
            val dtSec = if (lastDrawNs > 0L) {
                ((nowNs - lastDrawNs) / 1_000_000_000f).coerceIn(0.008f, 0.050f)
            } else {
                0.016f
            }
            lastDrawNs = nowNs
            val alpha = (1f - exp((-24f * dtSec).toDouble()).toFloat()).coerceIn(0.22f, 1f)
            val (morphed, delta) = interpolateResult(current, target, alpha)
            maxDelta = delta
            if (maxDelta <= 0.35f) {
                displayResult = target
                target
            } else {
                displayResult = morphed
                morphed
            }
        } else {
            lastDrawNs = System.nanoTime()
            displayResult = target ?: current
            target ?: current
        }

        getLocationOnScreen(screenOrigin)
        val targetW = if (displayWidth > 0) displayWidth.toFloat() else width.toFloat()
        val targetH = if (displayHeight > 0) displayHeight.toFloat() else height.toFloat()
        val scaleX = targetW / toRender.frameWidth.toFloat()
        val scaleY = targetH / toRender.frameHeight.toFloat()

        val saveCount = canvas.save()
        if (screenOrigin[0] != 0 || screenOrigin[1] != 0) {
            canvas.translate(-screenOrigin[0].toFloat(), -screenOrigin[1].toFloat())
        }
        OverlayRenderer.draw(canvas, toRender, currentSettings, scaleX, scaleY, targetW, targetH)
        canvas.restoreToCount(saveCount)

        if (maxDelta > 0.35f) {
            postInvalidateOnAnimation()
        }
    }

    private fun canSmoothMorph(cur: FrameAnalysisResult, next: FrameAnalysisResult): Boolean {
        if (!cur.isLiveAimActive || !next.isLiveAimActive) return false
        if (cur.frameWidth != next.frameWidth || cur.frameHeight != next.frameHeight) return false
        if (cur.liveAimCushionPath.size != next.liveAimCushionPath.size || cur.liveAimCushionPath.size < 2) return false
        if (cur.liveAimCushionPath.first().distanceTo(next.liveAimCushionPath.first()) > 45f) return false
        if (cur.liveAimCushionPath.last().distanceTo(next.liveAimCushionPath.last()) > 180f) return false
        if (cur.shotGuides.size != next.shotGuides.size) return false
        if (cur.shotGuides.isNotEmpty()) {
            val g1 = cur.shotGuides[0]
            val g2 = next.shotGuides[0]
            if (g1.targetBall.center.distanceTo(g2.targetBall.center) > 32f) return false
            if ((g1.secondaryTargetBall == null) != (g2.secondaryTargetBall == null)) return false
            if (g1.secondaryObjectBallBouncePoints.size != g2.secondaryObjectBallBouncePoints.size) return false
            if (g1.cushionBouncePoints.size != g2.cushionBouncePoints.size) return false
            if (g1.objectBallBouncePoints.size != g2.objectBallBouncePoints.size) return false
            if (g1.objectBallBouncePoints.isNotEmpty() &&
                g1.objectBallBouncePoints.last().distanceTo(g2.objectBallBouncePoints.last()) > 180f
            ) {
                return false
            }
        }
        return true
    }

    private fun interpolateResult(
        cur: FrameAnalysisResult,
        next: FrameAnalysisResult,
        t: Float
    ): Pair<FrameAnalysisResult, Float> {
        var maxDelta = 0f

        fun lerpPt(a: Pt, b: Pt): Pt {
            val d = a.distanceTo(b)
            if (d > maxDelta) maxDelta = d
            return if (d <= 0.2f) b else Pt(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t)
        }

        fun lerpList(aList: List<Pt>, bList: List<Pt>): List<Pt> =
            aList.indices.map { i -> lerpPt(aList[i], bList[i]) }

        val morphedPath = lerpList(cur.liveAimCushionPath, next.liveAimCushionPath)
        val morphedGuides = if (cur.shotGuides.isNotEmpty() && next.shotGuides.isNotEmpty()) {
            val g1 = cur.shotGuides[0]
            val g2 = next.shotGuides[0]
            val morphedTarget = g2.targetBall.copy(center = lerpPt(g1.targetBall.center, g2.targetBall.center))
            listOf(
                g2.copy(
                    targetBall = morphedTarget,
                    cueBallCenter = lerpPt(g1.cueBallCenter, g2.cueBallCenter),
                    ghostBallCenter = lerpPt(g1.ghostBallCenter, g2.ghostBallCenter),
                    firstContactPoint = lerpPt(g1.firstContactPoint, g2.firstContactPoint),
                    cushionBouncePoints = lerpList(g1.cushionBouncePoints, g2.cushionBouncePoints),
                    cueImpactPath = if (g1.cueImpactPath.size == g2.cueImpactPath.size) {
                        lerpList(g1.cueImpactPath, g2.cueImpactPath)
                    } else {
                        g2.cueImpactPath
                    },
                    objectBallBouncePoints = lerpList(g1.objectBallBouncePoints, g2.objectBallBouncePoints)
                )
            )
        } else {
            next.shotGuides
        }

        val morphedContact = if (cur.contactedBall != null && next.contactedBall != null) {
            next.contactedBall.copy(center = lerpPt(cur.contactedBall.center, next.contactedBall.center))
        } else {
            next.contactedBall
        }

        return next.copy(
            contactedBall = morphedContact,
            shotGuides = morphedGuides,
            liveAimCushionPath = morphedPath
        ) to maxDelta
    }
}
