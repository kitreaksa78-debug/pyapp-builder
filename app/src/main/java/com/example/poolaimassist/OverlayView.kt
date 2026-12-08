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

    // Saturated amber is rejected by the white-line detectors, so these lines are not read back as game lines.
    private fun cleanPaint(argb: Int, width: Float) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = argb
        style = Paint.Style.STROKE
        strokeWidth = width
        strokeCap = Paint.Cap.ROUND
    }

    private val cleanObjectPaint = cleanPaint(Color.rgb(255, 196, 0), 2.4f)
    private val cleanCuePaint = cleanPaint(Color.rgb(255, 150, 0), 1.8f)
    private val cleanPocketPaint = cleanPaint(Color.rgb(0, 230, 118), 2.6f)

    /** Draws a polyline minus its first [skip] frame pixels, with a ring at every inner bounce point. */
    private fun drawCleanPath(
        canvas: Canvas,
        points: List<Pt>,
        skip: Float,
        ringRadius: Float,
        sx: Float,
        sy: Float,
        paint: Paint
    ) {
        var remaining = skip
        for (i in 1 until points.size) {
            var from = points[i - 1]
            val to = points[i]
            val len = from.distanceTo(to)
            if (len <= remaining) {
                remaining -= len
                continue
            }
            from += (to - from).normalized() * remaining
            remaining = 0f
            canvas.drawLine(from.x * sx, from.y * sy, to.x * sx, to.y * sy, paint)
            if (i < points.lastIndex) {
                canvas.drawCircle(to.x * sx, to.y * sy, ringRadius * (sx + sy) * 0.5f, paint)
            }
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

        // Clean style: thin solid lines with a ring at each cushion bounce. Each path starts a little
        // way out so the game's own white ring and stubs stay visible to the screen detector.
        if (settings.whiteAimLineMode && result.isLiveAimActive && table != null && table.isValid) {
            if (result.localContactDetected && primaryGuide != null) {
                val r = primaryGuide.targetBall.radius
                val pocket = primaryGuide.pocketsHitAfterBank
                // Object ball: up to 3 legs.
                drawCleanPath(
                    canvas, primaryGuide.objectBallBouncePoints.take(4), r * 3.2f, r, sx, sy,
                    if (pocket != null) cleanPocketPaint else cleanObjectPaint
                )
                // Cue ball after contact: one leg only (later banks are unreliable).
                drawCleanPath(
                    canvas, primaryGuide.cushionBouncePoints.take(2), r * 2.6f, r, sx, sy, cleanCuePaint
                )
                // Cushion legs before the contact, if the shot banks first.
                drawCleanPath(canvas, primaryGuide.cueImpactPath.drop(1), r * 1.4f, r, sx, sy, cleanCuePaint)
                if (pocket != null && primaryGuide.objectBallBouncePoints.size <= 4) {
                    canvas.drawCircle(
                        pocket.center.x * sx, pocket.center.y * sy,
                        max(13f, pocket.radius * sMean), pocketHighlightPaint
                    )
                }
            } else {
                // No contact: leg 1 is the game's white line; draw legs 2 and 3.
                val path = result.liveAimCushionPath.take(4)
                if (path.size >= 3) {
                    val inset = table.bounds.width.coerceAtMost(table.bounds.height) * 0.033f
                    drawCleanPath(canvas, path.drop(1), inset * 1.4f, inset, sx, sy, cleanObjectPaint)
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
        if (cur.liveAimCushionPath.last().distanceTo(next.liveAimCushionPath.last()) > 360f) return false
        if (cur.shotGuides.size != next.shotGuides.size) return false
        if (cur.shotGuides.isNotEmpty()) {
            val g1 = cur.shotGuides[0]
            val g2 = next.shotGuides[0]
            if (g1.targetBall.center.distanceTo(g2.targetBall.center) > 32f) return false
            if (g1.cushionBouncePoints.size != g2.cushionBouncePoints.size) return false
            if (g1.objectBallBouncePoints.size != g2.objectBallBouncePoints.size) return false
            if (g1.objectBallBouncePoints.isNotEmpty() &&
                g1.objectBallBouncePoints.last().distanceTo(g2.objectBallBouncePoints.last()) > 360f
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
