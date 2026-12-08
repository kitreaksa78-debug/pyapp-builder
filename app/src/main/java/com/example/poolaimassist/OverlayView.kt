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

    private val pocketSubtlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(95, 0, 229, 255)
        style = Paint.Style.STROKE
        strokeWidth = 2.0f
    }

    // Soft subtle shadow halo (low alpha, thin) only for confirmed pocketed object-ball lines
    private val softHaloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(56, 0, 0, 0)
        style = Paint.Style.STROKE
        strokeWidth = 4.0f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    // Primary cue path: translucent cyan so underlying white game aiming ray remains crisp & detectable on MediaProjection
    private val cuePrimaryOverlayPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(84, 92, 246, 255)
        style = Paint.Style.STROKE
        strokeWidth = 2.0f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    // Cushion bank leg: clean dotted + whisper-thin translucent cyan (high saturation -> never triggers white-line filter)
    private val cueBankLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(105, 0, 229, 255)
        style = Paint.Style.STROKE
        strokeWidth = 1.4f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private val cueBankDotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(205, 0, 229, 255)
        style = Paint.Style.FILL
    }

    // Cue ball post-impact deflection: AimLine._cueAfterColor #73D9FF (saturation 0.55 -> ignores white-line detector cleanly)
    private val cueDeflectPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(155, 115, 217, 255)
        style = Paint.Style.STROKE
        strokeWidth = 1.9f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private val cueDeflectDotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(235, 115, 217, 255)
        style = Paint.Style.FILL
    }

    private val ghostBallRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(245, 0, 229, 255)
        style = Paint.Style.STROKE
        strokeWidth = 3.0f
    }

    private val firstContactDotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(250, 255, 209, 64)
        style = Paint.Style.FILL
    }

    // Struck object ball unpocketed path: pure translucent blue (#29B6F6, high saturation -> never triggers white-line detector)
    private val objectBlueLegPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(120, 41, 182, 246)
        style = Paint.Style.STROKE
        strokeWidth = 1.9f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private val objectBluePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(180, 41, 182, 246)
        style = Paint.Style.STROKE
        strokeWidth = 2.0f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private val objectPocketGreenPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(235, 0, 230, 118)
        style = Paint.Style.STROKE
        strokeWidth = 2.8f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private val objectPocketGreenDotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(242, 0, 230, 118)
        style = Paint.Style.FILL
    }

    private val objectBlueDotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(215, 41, 182, 246)
        style = Paint.Style.FILL
    }

    private val pocketHighlightPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(235, 0, 230, 118)
        style = Paint.Style.STROKE
        strokeWidth = 3.0f
    }

    private val hudBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(200, 7, 17, 14)
        style = Paint.Style.FILL
    }

    private val hudBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#00E676")
        style = Paint.Style.STROKE
        strokeWidth = 2.0f
    }

    private val hudTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#EAF6F1")
        textSize = 26f
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        textAlign = Paint.Align.CENTER
    }

    private val autoCuePlanPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(175, 0, 229, 255)
        style = Paint.Style.STROKE
        strokeWidth = 2.4f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private val autoObjPlanPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(230, 0, 230, 118)
        style = Paint.Style.STROKE
        strokeWidth = 3.0f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private val autoTargetRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(240, 0, 230, 118)
        style = Paint.Style.STROKE
        strokeWidth = 3.2f
    }

    private val autoBlockerMarkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(215, 255, 82, 82)
        style = Paint.Style.STROKE
        strokeWidth = 2.6f
        strokeCap = Paint.Cap.ROUND
    }

    private fun drawDottedPath(
        canvas: Canvas,
        points: List<Pt>,
        sx: Float,
        sy: Float,
        dotSpacing: Float,
        dotRadius: Float,
        dotPaint: Paint,
        startOffsetPx: Float = 0f,
        maxDots: Int = 64
    ) {
        if (points.size < 2 || dotSpacing <= 1f) return
        var sinceLastDot = -startOffsetPx
        var drawn = 0
        for (i in 1 until points.size) {
            if (drawn >= maxDots) break
            val x1 = points[i - 1].x * sx
            val y1 = points[i - 1].y * sy
            val x2 = points[i].x * sx
            val y2 = points[i].y * sy
            val dx = x2 - x1
            val dy = y2 - y1
            val segLen = kotlin.math.hypot(dx.toDouble(), dy.toDouble()).toFloat()
            if (segLen <= 0.5f) continue
            val ux = dx / segLen
            val uy = dy / segLen
            var along = dotSpacing - sinceLastDot
            while (along <= segLen && drawn < maxDots) {
                if (along >= 0f) {
                    canvas.drawCircle(x1 + ux * along, y1 + uy * along, dotRadius, dotPaint)
                    drawn++
                }
                along += dotSpacing
            }
            sinceLastDot = segLen - (along - dotSpacing)
        }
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
        val guides = result.shotGuides
        val primaryGuide = guides.firstOrNull { !it.isBlocked } ?: guides.firstOrNull()
        val pocketedTargetId = primaryGuide?.pocketsHitAfterBank?.id

        // 1. Subtle thin pocket rings (highlight ONLY the active target pocket brightly)
        if (table != null && table.isValid && result.pockets.pockets.isNotEmpty()) {
            for (pocket in result.pockets.pockets) {
                val px = pocket.center.x * sx
                val py = pocket.center.y * sy
                val pr = max(13f, pocket.radius * sMean)
                if (pocket.id == pocketedTargetId) {
                    canvas.drawCircle(px, py, pr * 1.12f, pocketHighlightPaint)
                } else {
                    canvas.drawCircle(px, py, pr * 0.92f, pocketSubtlePaint)
                }
            }
        }

        val ballRadiusPx = max(10f, (primaryGuide?.targetBall?.radius ?: 16.5f) * sMean)
        val ballDiameterPx = ballRadiusPx * 2f
        val dotSpacingPx = (ballDiameterPx * 0.88f).coerceIn(18f, 38f)
        val dotR = (ballDiameterPx * 0.11f).coerceIn(3.1f, 4.4f)

        // 2. White Aim Line / Local Contact clean aim + cushion bank line
        if (settings.whiteAimLineMode && result.isLiveAimActive && result.liveAimCushionPath.size >= 2) {
            val pts = result.liveAimCushionPath
            for (i in 0 until pts.lastIndex) {
                val x1 = pts[i].x * sx
                val y1 = pts[i].y * sy
                val x2 = pts[i + 1].x * sx
                val y2 = pts[i + 1].y * sy
                if (i == 0) {
                    canvas.drawLine(x1, y1, x2, y2, cuePrimaryOverlayPaint)
                } else {
                    canvas.drawLine(x1, y1, x2, y2, cueBankLinePaint)
                    canvas.drawCircle(x1, y1, dotR * 0.9f, cueBankDotPaint)
                }
            }
            if (pts.size >= 3) {
                drawDottedPath(
                    canvas = canvas,
                    points = pts.subList(1, pts.size),
                    sx = sx,
                    sy = sy,
                    dotSpacing = dotSpacingPx,
                    dotRadius = dotR * 0.92f,
                    dotPaint = cueBankDotPaint,
                    maxDots = 180
                )
            }
            if (!settings.whiteAimLineMode || primaryGuide == null) {
                val endPt = pts.last()
                canvas.drawCircle(endPt.x * sx, endPt.y * sy, dotR, cueBankDotPaint)
            }
        }

        // 3. Ghost Ball, First Contact, and post-impact trajectories
        if (settings.whiteAimLineMode && primaryGuide != null) {
            val target = result.contactedBall ?: primaryGuide.targetBall
            val tr = max(10f, target.radius * sMean)
            val cueR = max(10f, (if (primaryGuide.cueRadius > 0f) primaryGuide.cueRadius else target.radius) * sMean)
            canvas.drawCircle(
                primaryGuide.ghostBallCenter.x * sx,
                primaryGuide.ghostBallCenter.y * sy,
                cueR,
                ghostBallRingPaint
            )
            val contactPaint = if (primaryGuide.pocketsHitAfterBank != null) {
                objectPocketGreenDotPaint
            } else {
                firstContactDotPaint
            }
            canvas.drawCircle(
                primaryGuide.firstContactPoint.x * sx,
                primaryGuide.firstContactPoint.y * sy,
                dotR * 1.25f,
                contactPaint
            )

            // Cue Ball Post-Impact Deflection: clean AimLine._cueAfterColor (#73D9FF) full line + dots
            if (primaryGuide.cushionBouncePoints.size >= 2) {
                val cuePts = primaryGuide.cushionBouncePoints
                for (i in 0 until cuePts.lastIndex) {
                    val x1 = cuePts[i].x * sx
                    val y1 = cuePts[i].y * sy
                    val x2 = cuePts[i + 1].x * sx
                    val y2 = cuePts[i + 1].y * sy
                    canvas.drawLine(x1, y1, x2, y2, cueDeflectPaint)
                    if (i > 0 && i < cuePts.lastIndex) {
                        canvas.drawCircle(x1, y1, dotR * 0.82f, cueDeflectDotPaint)
                    }
                }
                drawDottedPath(
                    canvas = canvas,
                    points = cuePts,
                    sx = sx,
                    sy = sy,
                    dotSpacing = dotSpacingPx,
                    dotRadius = dotR * 0.90f,
                    dotPaint = cueDeflectDotPaint,
                    startOffsetPx = max(tr * 0.42f, 10f)
                )
                val cueEnd = cuePts.last()
                canvas.drawCircle(cueEnd.x * sx, cueEnd.y * sy, dotR * 0.90f, cueDeflectDotPaint)
            }

            // Object Ball Post-Impact Path: Emerald solid+dots when pocketed; clean pure blue otherwise (zero yellow dots)
            if (primaryGuide.objectBallBouncePoints.size >= 2) {
                val rawObjPts = primaryGuide.objectBallBouncePoints
                val leg0Vec = rawObjPts[1] - rawObjPts[0]
                val leg0Len = leg0Vec.length()
                val objPts = if (leg0Len > target.radius * 1.15f) {
                    val trimmedStart = rawObjPts[0] + leg0Vec.normalized() * (target.radius * 0.98f)
                    listOf(trimmedStart) + rawObjPts.drop(1)
                } else {
                    rawObjPts
                }
                val hasMultipleLegs = objPts.size >= 3
                val pocketed = primaryGuide.pocketsHitAfterBank != null

                for (i in 0 until objPts.lastIndex) {
                    val x1 = objPts[i].x * sx
                    val y1 = objPts[i].y * sy
                    val x2 = objPts[i + 1].x * sx
                    val y2 = objPts[i + 1].y * sy
                    val isPocketLeg = pocketed && i == objPts.lastIndex - 1
                    val linePaint = when {
                        isPocketLeg -> objectPocketGreenPaint
                        hasMultipleLegs && i == objPts.lastIndex - 1 -> objectBluePaint
                        else -> objectBlueLegPaint
                    }

                    if (pocketed) {
                        canvas.drawLine(x1, y1, x2, y2, softHaloPaint)
                    }
                    canvas.drawLine(x1, y1, x2, y2, linePaint)

                    if (i > 0 && i < objPts.lastIndex) {
                        canvas.drawCircle(x1, y1, dotR * 0.85f, objectBlueDotPaint)
                    }
                }

                if (pocketed) {
                    drawDottedPath(
                        canvas = canvas,
                        points = objPts,
                        sx = sx,
                        sy = sy,
                        dotSpacing = dotSpacingPx,
                        dotRadius = dotR * 0.96f,
                        dotPaint = objectPocketGreenDotPaint,
                        startOffsetPx = tr * 0.25f
                    )
                } else {
                    drawDottedPath(
                        canvas = canvas,
                        points = objPts.take(2),
                        sx = sx,
                        sy = sy,
                        dotSpacing = dotSpacingPx,
                        dotRadius = dotR * 0.86f,
                        dotPaint = objectBlueDotPaint,
                        startOffsetPx = max(tr * 0.45f, 10f)
                    )
                    if (objPts.size >= 3) {
                        drawDottedPath(
                            canvas = canvas,
                            points = objPts.subList(1, objPts.size),
                            sx = sx,
                            sy = sy,
                            dotSpacing = dotSpacingPx,
                            dotRadius = dotR * 0.92f,
                            dotPaint = objectBlueDotPaint
                        )
                    }
                }

                if (pocketed || hasMultipleLegs) {
                    val objEnd = objPts.last()
                    val finalDotPaint = if (pocketed) objectPocketGreenDotPaint else objectBlueDotPaint
                    canvas.drawCircle(objEnd.x * sx, objEnd.y * sy, dotR, finalDotPaint)
                }
            }
        }

        // 4. Debug-only HUD Badge
        if (settings.debugMode && table != null && table.isValid) {
            val idStr = if (result.aimTrackId > 0L) " #${result.aimTrackId}" else ""
            val aimTag = if (result.isLiveAimActive && result.liveAimAngleDeg != null) {
                "AIM$idStr ${"%.1f".format(result.liveAimAngleDeg)}°"
            } else {
                "AIM"
            }
            val contactTag = if (result.localContactDetected) {
                if (result.contactTrackId > 0L) "HIT #${result.contactTrackId}" else "HIT"
            } else {
                "OPEN"
            }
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
            val alpha = (1f - exp((-55f * dtSec).toDouble()).toFloat()).coerceIn(0.45f, 1f)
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
        if (cur.aimTrackId > 0L && next.aimTrackId > 0L && cur.aimTrackId != next.aimTrackId) return false
        if (cur.contactTrackId > 0L && next.contactTrackId > 0L && cur.contactTrackId != next.contactTrackId) return false
        if (cur.frameWidth != next.frameWidth || cur.frameHeight != next.frameHeight) return false
        if (cur.liveAimCushionPath.size != next.liveAimCushionPath.size || cur.liveAimCushionPath.size < 2) return false
        if (cur.liveAimCushionPath.first().distanceTo(next.liveAimCushionPath.first()) > 45f) return false
        if (cur.liveAimCushionPath.last().distanceTo(next.liveAimCushionPath.last()) > 180f) return false
        if (cur.shotGuides.size != next.shotGuides.size) return false
        if (cur.shotGuides.isNotEmpty()) {
            val g1 = cur.shotGuides[0]
            val g2 = next.shotGuides[0]
            if (g1.targetBall.center.distanceTo(g2.targetBall.center) > 32f) return false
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
