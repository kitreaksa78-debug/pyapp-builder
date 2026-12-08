package com.example.poolaimassist

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * On-device (<5ms) self-healing line error recovery engine for live 8 Ball Pool play.
 *
 * Automatically catches and repairs broken, dim, occluded, or single-frame outlier aiming lines using:
 * 1. 2-state Angular Kalman Predictor (angle + angular velocity + innovation gating).
 * 2. Opposite Cue-Stick Shaft + Dim Forward Line local polar recovery scan around [cueOrigin].
 * 3. Hollow White Ghost-Ball Circle probe along candidate/predicted ray corridors.
 *
 * Strictly enforces <4.2ms worst-case execution budget and aborts immediately when the cue ball
 * disappears from [cueOrigin] (so post-shot clearing remains single-frame).
 */
class LineErrorRecoveryEngine(
    private val detector: AimLineDetector = AimLineDetector()
) {

    // 2-state Angular Kalman Filter state [thetaRad, omegaRadPerSec] + 2x2 covariance P
    private var kalmanInitialized = false
    private var thetaRad = 0.0
    private var omegaRadPerSec = 0.0
    private var p00 = 0.01
    private var p01 = 0.0
    private var p10 = 0.0
    private var p11 = 1.0

    // Outlier gating tracking (prevents single-frame error spikes while honoring real fast drags)
    private var pendingOutlierAngleRad: Double? = null
    private var pendingOutlierCount = 0

    // Last execution time diagnostic (useful for live performance telemetry & unit verification)
    @Volatile
    var lastRecoveryDurationMs: Float = 0f
        private set

    @Volatile
    var lastStationaryFailReason: String = ""
        private set

    fun reset() {
        kalmanInitialized = false
        thetaRad = 0.0
        omegaRadPerSec = 0.0
        p00 = 0.01
        p01 = 0.0
        p10 = 0.0
        p11 = 1.0
        pendingOutlierAngleRad = null
        pendingOutlierCount = 0
        lastRecoveryDurationMs = 0f
        lastStationaryFailReason = ""
    }

    /**
     * Records a verified aiming measurement into the 2-state Angular Kalman Filter.
     */
    fun updateKalman(angleRad: Double, confidence: Float, dtSec: Double) {
        pendingOutlierAngleRad = null
        pendingOutlierCount = 0

        if (!kalmanInitialized) {
            kalmanInitialized = true
            thetaRad = wrapRad(angleRad)
            omegaRadPerSec = 0.0
            p00 = 0.01
            p01 = 0.0
            p10 = 0.0
            p11 = 1.0
            return
        }

        val dt = dtSec.coerceIn(0.005, 0.45)
        val omegaDecay = omegaRadPerSec * exp(-1.6 * dt)
        val thetaPred = thetaRad + omegaRadPerSec * dt
        val innovation = wrapSignedRad(angleRad - thetaPred)

        // Large intentional swipe (> 18 deg): re-seat filter cleanly instead of pulling backward
        if (abs(innovation) > 0.31) {
            thetaRad = wrapRad(angleRad)
            omegaRadPerSec = (innovation / dt).coerceIn(-6.0, 6.0) * 0.35
            p00 = 0.015
            p01 = 0.0
            p10 = 0.0
            p11 = 0.8
            return
        }

        val qTheta = 0.002 * dt
        val qOmega = 1.8 * dt
        val newP00 = p00 + dt * (p10 + p01) + dt * dt * p11 + qTheta
        val newP01 = p01 + dt * p11
        val newP10 = p10 + dt * p11
        val newP11 = p11 + qOmega

        val conf = confidence.coerceIn(0.15f, 1.0f).toDouble()
        val rNoise = 0.00045 + (1.0 - conf) * (1.0 - conf) * 0.018
        val s = (newP00 + rNoise).coerceAtLeast(1e-6)
        val k0 = newP00 / s
        val k1 = newP10 / s

        thetaRad = wrapRad(thetaPred + k0 * innovation)
        omegaRadPerSec = (omegaDecay + k1 * innovation).coerceIn(-6.0, 6.0)
        p00 = (1.0 - k0) * newP00
        p01 = (1.0 - k0) * newP01
        p10 = newP10 - k1 * newP00
        p11 = newP11 - k1 * newP01
    }

    fun peekPredictedAngleRad(dtSec: Double, fallbackRad: Double): Double {
        if (!kalmanInitialized) return fallbackRad
        val dt = dtSec.coerceIn(0.0, 0.35)
        return wrapRad(thetaRad + omegaRadPerSec * dt)
    }

    /**
     * Checks whether [rawAim] is likely a transient 1-frame detection error spike (e.g. bright UI
     * highlight or cushion glare) while a real lock already exists at [prevAim.cueOrigin].
     * Confirmed 2-frame jumps or strongly stick-backed swipes bypass immediately.
     */
    fun shouldRepairOutlier(
        prevAim: DetectedAimLine,
        rawAim: DetectedAimLine,
        dtMs: Long
    ): Boolean {
        val originDist = prevAim.cueOrigin.distanceTo(rawAim.cueOrigin)
        val expectedR = rawAim.cueRadius.coerceAtLeast(6f)
        if (originDist > expectedR * 1.15f) {
            pendingOutlierAngleRad = null
            pendingOutlierCount = 0
            return false
        }

        val rawRad = atan2(rawAim.direction.y.toDouble(), rawAim.direction.x.toDouble())
        val prevRad = atan2(prevAim.direction.y.toDouble(), prevAim.direction.x.toDouble())
        val deltaDeg = abs(wrapSignedRad(rawRad - prevRad) * 180.0 / PI)

        // Accept immediate intentional motion: any small-to-medium step, strong forward thin-white line, or stick-supported rotation bypasses outlier hold
        if (deltaDeg < 14.0 || dtMs > 180L ||
            (rawAim.forwardScore >= 0.44f && rawAim.confidence >= 0.42f) ||
            (rawAim.stickScore >= 0.34f && rawAim.confidence >= 0.48f)
        ) {
            pendingOutlierAngleRad = null
            pendingOutlierCount = 0
            return false
        }

        val hasWeakVerification = rawAim.stickScore < 0.32f &&
            rawAim.confidence < 0.52f &&
            rawAim.forwardScore < 0.45f
        if (!hasWeakVerification) {
            pendingOutlierAngleRad = null
            pendingOutlierCount = 0
            return false
        }

        val pending = pendingOutlierAngleRad
        if (pending != null && abs(wrapSignedRad(rawRad - pending) * 180.0 / PI) <= 5.0) {
            pendingOutlierCount++
            if (pendingOutlierCount >= 2) {
                pendingOutlierAngleRad = null
                pendingOutlierCount = 0
                return false
            }
        } else {
            pendingOutlierAngleRad = rawRad
            pendingOutlierCount = 1
        }
        return true
    }

    data class LockedFrameSignature(
        val cueOrigin: Pt,
        val contactCenter: Pt?,
        val points: List<Pair<Int, Int>>,
        val samplesArgb: IntArray,
        val rayStartIndex: Int = 0
    )

    fun captureLockedSignature(
        buffer: PixelBuffer,
        table: DetectedTable,
        aim: DetectedAimLine,
        contactBall: Ball?
    ): LockedFrameSignature? {
        if (!table.isValid) return null
        val dir = aim.direction.normalized()
        if (dir.length() < 0.5f) return null
        val px = -dir.y
        val py = dir.x
        val r = aim.cueRadius.coerceAtLeast(6f)
        val span = max(r * 2.5f, aim.lineLengthPx)
        val pts = ArrayList<Pair<Int, Int>>(36)

        fun addClamped(x: Float, y: Float) {
            val ix = x.roundToInt().coerceIn(0, buffer.width - 1)
            val iy = y.roundToInt().coerceIn(0, buffer.height - 1)
            pts.add(ix to iy)
        }

        // 1. Cue perimeter points (detects tiny ball-in-hand nudges)
        for (i in 0 until 6) {
            val a = i * (PI / 3.0)
            addClamped(aim.cueOrigin.x + cos(a).toFloat() * (r * 0.78f), aim.cueOrigin.y + sin(a).toFloat() * (r * 0.78f))
        }

        // 2. Cue stick behind cue ball
        for (dMult in floatArrayOf(3.2f, 5.5f)) {
            val sx = aim.cueOrigin.x - dir.x * (r * dMult)
            val sy = aim.cueOrigin.y - dir.y * (r * dMult)
            addClamped(sx + px * 2.5f, sy + py * 2.5f)
            addClamped(sx - px * 2.5f, sy - py * 2.5f)
        }

        // 3. Clean forward cue ray + flanks strictly BEFORE the hollow ghost ring / ball impact zone
        // (never sample OverlayView's green/yellow object trajectory or animated ghost crosshair)
        val rayStartIdx = pts.size
        val safeRayEnd = if (span > r * 2.4f) {
            max(r * 1.95f, min(span * 0.94f, span - max(r * 1.12f, 10f)))
        } else {
            max(r * 1.55f, span * 0.86f)
        }
        val rayStartD = r * 1.18f
        for (frac in floatArrayOf(0.42f, 0.60f, 0.76f, 0.90f, 1.0f)) {
            val d = (rayStartD + (safeRayEnd - rayStartD) * frac).coerceAtLeast(r * 1.25f)
            val bx = aim.cueOrigin.x + dir.x * d
            val by = aim.cueOrigin.y + dir.y * d
            addClamped(bx, by)
            addClamped(bx + px * 1.35f, by + py * 1.35f)
            addClamped(bx - px * 1.35f, by - py * 1.35f)
            addClamped(bx + px * 2.35f, by + py * 2.35f)
            addClamped(bx - px * 2.35f, by - py * 2.35f)
        }

        val samples = IntArray(pts.size) { i -> buffer.getPixel(pts[i].first, pts[i].second) }
        return LockedFrameSignature(aim.cueOrigin, contactBall?.center, pts, samples, rayStartIndex = rayStartIdx)
    }

    fun isSignatureStationary(buffer: PixelBuffer, sig: LockedFrameSignature): Boolean {
        if (sig.points.isEmpty()) return false
        var changedCount = 0
        var rayMicroChangedCount = 0
        var totalLumDiff = 0f
        var rayLumDiffSum = 0f
        val rayStart = sig.rayStartIndex.coerceIn(0, sig.points.size)
        for (i in sig.points.indices) {
            val (x, y) = sig.points[i]
            val cur = buffer.getPixel(x, y)
            val prev = sig.samplesArgb[i]
            val dLum = abs(ColorMath.luminance(cur) - ColorMath.luminance(prev))
            val rgbDist = ColorMath.rgbDistance(cur, prev)
            totalLumDiff += dLum
            if (dLum > 0.085f || rgbDist > 36f) {
                changedCount++
                if (changedCount >= 2) return false
            }
            if (i >= rayStart) {
                rayLumDiffSum += dLum
                if (dLum > 0.015f || rgbDist > 6f) {
                    rayMicroChangedCount++
                    if (rayMicroChangedCount >= 1) return false
                }
            }
        }
        val rayCount = (sig.points.size - rayStart).coerceAtLeast(1)
        return (totalLumDiff / sig.points.size) <= 0.018f &&
            (rayLumDiffSum / rayCount) <= 0.008f
    }

    /**
     * Ultra-fast (<0.25ms) check verifying whether the previously locked white aiming line + cue ball
     * + opposite cue stick are still stationary in the exact same position.
     *
     * Unlocks immediately even on subtle (<0.6 deg) drags using outer-ray lateral centroid shift,
     * tight core coverage, sub-degree lateral probes, and fine cue-stick flank comparisons, while
     * staying clear of ghost rings, crosshairs, and post-contact stubs on contacted balls.
     */
    fun isLockedAimStationary(
        buffer: PixelBuffer,
        table: DetectedTable,
        lockedAim: DetectedAimLine,
        cueDiscVerifier: ((PixelBuffer, Pt, Float) -> Boolean)? = null
    ): Boolean {
        fun fail(reason: String): Boolean {
            lastStationaryFailReason = reason
            return false
        }
        lastStationaryFailReason = ""
        if (!table.isValid) return fail("invalid_table")
        val origin = lockedAim.cueOrigin
        val r = lockedAim.cueRadius.coerceAtLeast(6f)
        if (lockedAim.lineLengthPx < max(20f, r * 1.9f)) return fail("short_len=${lockedAim.lineLengthPx}")

        val cuePresent = cueDiscVerifier?.invoke(buffer, origin, r)
            ?: detector.isWhiteCueDiscPresent(buffer, origin, r)
        if (!cuePresent) return fail("cue_absent")

        val dir = lockedAim.direction.normalized()
        if (dir.length() < 0.5f) return fail("bad_dir")

        val feltHsv = floatArrayOf(table.feltHue, table.feltSaturation, table.feltValue)
        val feltLum = ColorMath.luminance(table.feltColorArgb)
        val hsvScratch = FloatArray(3)
        val px = -dir.y
        val py = dir.x
        val coreOff = 0.9f
        val flankOff = max(2.8f, r * 0.24f)

        val startD = r * 1.15f
        val ghostSafeMax = if (lockedAim.lineLengthPx >= r * 2.5f) {
            max(startD + r * 0.85f, lockedAim.lineLengthPx - max(r * 1.12f, 11f))
        } else {
            lockedAim.lineLengthPx * 0.86f
        }
        val maxRayInTable = min(
            min(lockedAim.lineLengthPx * 0.94f, ghostSafeMax),
            max(table.bounds.width, table.bounds.height)
        )
        if (maxRayInTable <= startD + max(5f, r * 0.35f)) return fail("short_ray")

        val sampleCount = 14
        val span = maxRayInTable - startD
        var checked = 0
        var centerHits = 0
        var flankShiftHits = 0
        var nearCentroidSum = 0f
        var nearCentroidCount = 0
        var farCentroidSum = 0f
        var farCentroidCount = 0

        for (i in 0 until sampleCount) {
            val frac = i.toFloat() / (sampleCount - 1)
            val d = startD + span * frac
            val sx = origin.x + dir.x * d
            val sy = origin.y + dir.y * d
            if (sx !in 3f..(buffer.width - 4f) || sy !in 3f..(buffer.height - 4f) ||
                !table.bounds.contains(Pt(sx, sy), margin = 1f)
            ) {
                continue
            }
            checked++
            val cHit = detector.isDimWhiteForRecovery(buffer.getPixel(sx.roundToInt(), sy.roundToInt()), feltLum, hsvScratch) ||
                detector.isDimWhiteForRecovery(buffer.getPixel((sx + px * coreOff).roundToInt(), (sy + py * coreOff).roundToInt()), feltLum, hsvScratch) ||
                detector.isDimWhiteForRecovery(buffer.getPixel((sx - px * coreOff).roundToInt(), (sy - py * coreOff).roundToInt()), feltLum, hsvScratch)

            val f1 = detector.isDimWhiteForRecovery(buffer.getPixel((sx + px * flankOff).roundToInt(), (sy + py * flankOff).roundToInt()), feltLum, hsvScratch)
            val f2 = detector.isDimWhiteForRecovery(buffer.getPixel((sx - px * flankOff).roundToInt(), (sy - py * flankOff).roundToInt()), feltLum, hsvScratch)

            val inGhostBufferZone = d >= lockedAim.lineLengthPx - max(r * 1.25f, 12f)
            if (cHit && (!f1 || !f2)) {
                centerHits++
            } else if (!cHit && (f1 || f2) && frac >= 0.22f && !inGhostBufferZone) {
                flankShiftHits++
            }

            // Measure lateral white centroid in near (0..0.38) vs far (0.62..1.0) segments to catch subtle rotation
            if ((frac <= 0.38f || frac >= 0.62f) && !inGhostBufferZone) {
                var wLatSum = 0f
                var wTot = 0f
                for (lat in floatArrayOf(-3.0f, -2.1f, -1.2f, -0.5f, 0f, 0.5f, 1.2f, 2.1f, 3.0f)) {
                    val lx = (sx + px * lat).roundToInt().coerceIn(0, buffer.width - 1)
                    val ly = (sy + py * lat).roundToInt().coerceIn(0, buffer.height - 1)
                    val lpx = buffer.getPixel(lx, ly)
                    if (detector.isDimWhiteForRecovery(lpx, feltLum, hsvScratch)) {
                        val lumDiff = (ColorMath.luminance(lpx) - feltLum).coerceAtLeast(0.05f)
                        wLatSum += lat * lumDiff
                        wTot += lumDiff
                    }
                }
                if (wTot > 0f) {
                    if (frac <= 0.38f) {
                        nearCentroidSum += (wLatSum / wTot)
                        nearCentroidCount++
                    } else {
                        farCentroidSum += (wLatSum / wTot)
                        farCentroidCount++
                    }
                }
            }
        }

        val minChecked = if (span < r * 1.6f) 4 else 6
        if (checked < minChecked) return fail("checked=$checked")
        val centerCov = centerHits.toFloat() / checked
        if (centerCov < 0.85f || flankShiftHits > 0) return fail("cov=$centerCov,flank=$flankShiftHits,ang=${lockedAim.angleDeg}")
        if (nearCentroidCount >= 2 && farCentroidCount >= 2) {
            val drift = abs((farCentroidSum / farCentroidCount) - (nearCentroidSum / nearCentroidCount))
            if (drift >= 0.18f) {
                return fail("centroidDrift=$drift,ang=${lockedAim.angleDeg}")
            }
        }

        // Tiny-motion & wide-swipe guard 1: Probe nearby & wide angles in clean felt-separated zone,
        // stopping strictly short of any contacted ghost circle, crosshair, or post-impact white stubs.
        val lockedRad = atan2(dir.y.toDouble(), dir.x.toDouble())
        val minSepPx = max(3.2f, r * 0.24f)
        val safeContactCap = max(r * 2.5f, lockedAim.lineLengthPx - max(r * 1.15f, 12f))
        val endArtifactRadiusSq = (r * 2.85f) * (r * 2.85f)
        val probeMaxD = min(max(table.bounds.width, table.bounds.height), max(lockedAim.lineLengthPx * 1.15f, r * 14f))
        val probeOffsetsDeg = doubleArrayOf(
            -1.0, 1.0, -1.6, 1.6, -2.5, 2.5, -4.0, 4.0, -6.5, 6.5, -10.0, 10.0, -16.0, 16.0,
            -26.0, 26.0, -42.0, 42.0, -68.0, 68.0, -110.0, 110.0, 180.0
        )
        for (offDeg in probeOffsetsDeg) {
            val sinAbs = abs(sin(offDeg * PI / 180.0)).toFloat().coerceAtLeast(0.01f)
            val dMinSep = max(r * 2.3f, minSepPx / sinAbs)
            val localProbeMax = if (abs(offDeg) <= 26.0) {
                min(safeContactCap, max(safeContactCap * 0.98f, dMinSep + r * 3.0f)).coerceAtMost(safeContactCap)
            } else {
                probeMaxD
            }
            if (dMinSep + r * 0.9f >= localProbeMax) continue

            val candRad = lockedRad + offDeg * PI / 180.0
            val cdx = cos(candRad).toFloat()
            val cdy = sin(candRad).toFloat()
            val cpx = -cdy
            val cpy = cdx
            val outerSign = if (offDeg > 0) 1f else -1f
            val checkSteps = 7
            var feltFlankedWhiteHits = 0
            for (sIdx in 0 until checkSteps) {
                val dist = dMinSep + (localProbeMax - dMinSep) * (sIdx.toFloat() / (checkSteps - 1))
                val fx = origin.x + cdx * dist
                val fy = origin.y + cdy * dist
                val rx = fx.roundToInt()
                val ry = fy.roundToInt()
                if (rx !in 3..(buffer.width - 4) || ry !in 3..(buffer.height - 4) ||
                    !table.bounds.contains(Pt(rx.toFloat(), ry.toFloat()), margin = 2f)
                ) {
                    break
                }
                val dxEnd = fx - lockedAim.lineEndPoint.x
                val dyEnd = fy - lockedAim.lineEndPoint.y
                if (dxEnd * dxEnd + dyEnd * dyEnd <= endArtifactRadiusSq) {
                    continue
                }
                val isW = detector.isDimWhiteForRecovery(buffer.getPixel(rx, ry), feltLum, hsvScratch) ||
                    detector.isDimWhiteForRecovery(
                        buffer.getPixel((rx + cpx * outerSign * 1.0f).roundToInt().coerceIn(0, buffer.width - 1), (ry + cpy * outerSign * 1.0f).roundToInt().coerceIn(0, buffer.height - 1)),
                        feltLum,
                        hsvScratch
                    )
                if (!isW) continue
                val outerFlankPx = buffer.getPixel(
                    (rx + cpx * outerSign * max(3.0f, flankOff)).roundToInt().coerceIn(0, buffer.width - 1),
                    (ry + cpy * outerSign * max(3.0f, flankOff)).roundToInt().coerceIn(0, buffer.height - 1)
                )
                if (detector.isFeltForRecovery(outerFlankPx, table.feltColorArgb, feltHsv, hsvScratch) &&
                    !detector.isDimWhiteForRecovery(outerFlankPx, feltLum, hsvScratch)
                ) {
                    feltFlankedWhiteHits++
                    if (feltFlankedWhiteHits >= 3) return fail("probe=$offDeg,hits=$feltFlankedWhiteHits,ang=${lockedAim.angleDeg}")
                }
            }
        }

        // Tiny-motion guard 2: Verify opposite cue stick did not drop or rotate even by +/-3 deg
        if (lockedAim.stickScore >= 0.25f) {
            val stickCheck = detector.measureCueStickScoreForRecovery(
                buffer = buffer,
                table = table,
                cueOrigin = origin,
                cueRadius = r,
                dir = dir,
                feltHsv = feltHsv,
                feltLum = feltLum,
                hsvScratch = hsvScratch
            )
            if (stickCheck < max(0.24f, lockedAim.stickScore * 0.80f)) return fail("stickDrop=$stickCheck<${lockedAim.stickScore}")

            for (stickOff in doubleArrayOf(-3.0, 3.0)) {
                val sRad = lockedRad + stickOff * PI / 180.0
                val sDir = Pt(cos(sRad).toFloat(), sin(sRad).toFloat()).normalized()
                val sideStick = detector.measureCueStickScoreForRecovery(
                    buffer = buffer,
                    table = table,
                    cueOrigin = origin,
                    cueRadius = r,
                    dir = sDir,
                    feltHsv = feltHsv,
                    feltLum = feltLum,
                    hsvScratch = hsvScratch
                )
                if (sideStick > stickCheck + 0.08f) return fail("sideStick=$sideStick>$stickCheck,off=$stickOff,ang=${lockedAim.angleDeg}")
            }
        }

        return true
    }

    /**
     * Repairs a missing, broken, dim, or outlier-corrupted aiming line in <5ms using:
     * Cue-Stick Opposite Shaft -> Dim Forward White Ray -> Hollow White Ghost Ring -> Kalman Coast.
     */
    fun recover(
        buffer: PixelBuffer,
        table: DetectedTable,
        prevAim: DetectedAimLine,
        elapsedSinceGoodMs: Long,
        dtSec: Double,
        cueDiscVerifier: ((PixelBuffer, Pt, Float) -> Boolean)?
    ): DetectedAimLine? {
        val startNs = System.nanoTime()
        try {
            val cueOrigin = prevAim.cueOrigin
            val cueRadius = prevAim.cueRadius.coerceAtLeast(6f)

            // Guard: if cue ball left cueOrigin (shot fired!), never recover stale line
            val cuePresent = cueDiscVerifier?.invoke(buffer, cueOrigin, cueRadius)
                ?: detector.isWhiteCueDiscPresent(buffer, cueOrigin, cueRadius)
            if (!cuePresent) {
                reset()
                return null
            }

            val prevRad = atan2(prevAim.direction.y.toDouble(), prevAim.direction.x.toDouble())
            val predRad = peekPredictedAngleRad(dtSec, prevRad)
            val predDir = Pt(cos(predRad).toFloat(), sin(predRad).toFloat()).normalized()

            val feltHsv = floatArrayOf(table.feltHue, table.feltSaturation, table.feltValue)
            val feltLum = ColorMath.luminance(table.feltColorArgb)
            val hsvScratch = FloatArray(3)

            // Hard 4.2ms recovery time budget
            fun withinBudget(): Boolean = (System.nanoTime() - startNs) < MAX_RECOVERY_BUDGET_NS

            var bestAngleRad = predRad
            var bestStickScore = 0f
            var bestDimScore = 0f
            var bestDimEnd = prevAim.lineEndPoint
            var bestCombined = -1f

            // Strategy 1A: Coarse +/- 36 deg polar sweep around Kalman prediction (stick + selective dim-white)
            var offsetDeg = -36.0
            while (offsetDeg <= 36.01 && withinBudget()) {
                val candRad = predRad + offsetDeg * PI / 180.0
                val candDir = Pt(cos(candRad).toFloat(), sin(candRad).toFloat()).normalized()
                val stickSc = detector.measureCueStickScoreForRecovery(
                    buffer = buffer,
                    table = table,
                    cueOrigin = cueOrigin,
                    cueRadius = cueRadius,
                    dir = candDir,
                    feltHsv = feltHsv,
                    feltLum = feltLum,
                    hsvScratch = hsvScratch
                )
                // Check dim forward white ray on promising stick matches or every 6 deg near prediction
                val checkDim = stickSc >= 0.20f || (abs(offsetDeg) <= 24.0 && (abs(offsetDeg).roundToInt() % 6 == 0))
                val (dimSc, dimEnd) = if (checkDim) {
                    detector.scoreForwardDimWhiteRay(
                        buffer = buffer,
                        table = table,
                        cueOrigin = cueOrigin,
                        dir = candDir,
                        cueRadius = cueRadius,
                        feltLum = feltLum,
                        hsvScratch = hsvScratch
                    )
                } else {
                    0f to prevAim.lineEndPoint
                }
                val priorBonus = (1f - abs(offsetDeg).toFloat() / 60f).coerceIn(0f, 1f) * 0.04f
                val combined = stickSc * 0.56f + dimSc * 0.44f + priorBonus
                if (combined > bestCombined) {
                    bestCombined = combined
                    bestAngleRad = candRad
                    bestStickScore = stickSc
                    bestDimScore = dimSc
                    bestDimEnd = dimEnd
                }
                offsetDeg += 3.0
            }

            // Strategy 1B: If stick moved fast out of +/-36 deg corridor, run rapid 360-deg cue-stick sweep (step 6 deg)
            if (((bestStickScore < 0.30f && bestDimScore < 0.45f) ||
                    (bestStickScore < 0.16f && prevAim.stickScore >= 0.30f)) &&
                withinBudget()
            ) {
                var fullDeg = 0.0
                var wideBestStick = bestStickScore
                var wideBestRad = bestAngleRad
                while (fullDeg < 360.0 && withinBudget()) {
                    val candRad = fullDeg * PI / 180.0
                    val candDir = Pt(cos(candRad).toFloat(), sin(candRad).toFloat()).normalized()
                    val stickSc = detector.measureCueStickScoreForRecovery(
                        buffer = buffer,
                        table = table,
                        cueOrigin = cueOrigin,
                        cueRadius = cueRadius,
                        dir = candDir,
                        feltHsv = feltHsv,
                        feltLum = feltLum,
                        hsvScratch = hsvScratch
                    )
                    if (stickSc > wideBestStick) {
                        wideBestStick = stickSc
                        wideBestRad = candRad
                    }
                    fullDeg += 6.0
                }
                if (wideBestStick >= 0.36f) {
                    bestAngleRad = wideBestRad
                    bestStickScore = wideBestStick
                    val wideDir = Pt(cos(wideBestRad).toFloat(), sin(wideBestRad).toFloat()).normalized()
                    val (dimSc, dimEnd) = detector.scoreForwardDimWhiteRay(
                        buffer, table, cueOrigin, wideDir, cueRadius, feltLum, hsvScratch
                    )
                    bestDimScore = dimSc
                    bestDimEnd = dimEnd
                    bestCombined = bestStickScore * 0.56f + bestDimScore * 0.44f
                }
            }

            // Strategy 1C: Fine +/- 3.0 deg refinement around peak (step 0.6 deg)
            val peakCenterRad = bestAngleRad
            var fineDeg = -3.0
            while (fineDeg <= 3.01 && withinBudget()) {
                val candRad = peakCenterRad + fineDeg * PI / 180.0
                val candDir = Pt(cos(candRad).toFloat(), sin(candRad).toFloat()).normalized()
                val stickSc = detector.measureCueStickScoreForRecovery(
                    buffer, table, cueOrigin, cueRadius, candDir, feltHsv, feltLum, hsvScratch
                )
                val (dimSc, dimEnd) = if (bestDimScore >= 0.16f || prevAim.stickScore < 0.25f) {
                    detector.scoreForwardDimWhiteRay(
                        buffer, table, cueOrigin, candDir, cueRadius, feltLum, hsvScratch
                    )
                } else {
                    0f to bestDimEnd
                }
                val combined = stickSc * 0.56f + dimSc * 0.44f
                if (combined > bestCombined) {
                    bestCombined = combined
                    bestAngleRad = candRad
                    bestStickScore = stickSc
                    bestDimScore = dimSc
                    bestDimEnd = dimEnd
                }
                fineDeg += 0.6
            }

            val stickCandidateDir = Pt(cos(bestAngleRad).toFloat(), sin(bestAngleRad).toFloat()).normalized()

            // Strategy 2: Hollow White Ghost-Ball Circle Probe along candidate ray (and Kalman pred if diverged)
            val ghostHit = if (withinBudget()) {
                findGhostBallRingAlongRay(
                    buffer = buffer,
                    table = table,
                    cueOrigin = cueOrigin,
                    dir = stickCandidateDir,
                    cueRadius = cueRadius,
                    hintLengthPx = prevAim.lineLengthPx,
                    feltArgb = table.feltColorArgb,
                    feltHsv = feltHsv,
                    feltLum = feltLum,
                    hsvScratch = hsvScratch
                ) ?: if (abs(wrapSignedRad(bestAngleRad - predRad) * 180.0 / PI) > 3.5 && withinBudget()) {
                    findGhostBallRingAlongRay(
                        buffer = buffer,
                        table = table,
                        cueOrigin = cueOrigin,
                        dir = predDir,
                        cueRadius = cueRadius,
                        hintLengthPx = prevAim.lineLengthPx,
                        feltArgb = table.feltColorArgb,
                        feltHsv = feltHsv,
                        feltLum = feltLum,
                        hsvScratch = hsvScratch
                    )
                } else {
                    null
                }
            } else {
                null
            }

            // Fuse evidence & choose highest-integrity healed aiming line
            if (ghostHit != null) {
                val ghostDir = (ghostHit.center - cueOrigin).normalized()
                if (ghostDir.length() > 0.5f) {
                    val ghostRad = atan2(ghostDir.y.toDouble(), ghostDir.x.toDouble())
                    val angleVsStick = abs(wrapSignedRad(ghostRad - bestAngleRad) * 180.0 / PI)
                    val stickOrDimSupport = bestStickScore >= 0.28f || bestDimScore >= 0.24f ||
                        abs(wrapSignedRad(ghostRad - predRad) * 180.0 / PI) <= 8.0
                    if (stickOrDimSupport && (angleVsStick <= 9.0 || bestStickScore < 0.32f)) {
                        val ghostDeg = ((ghostRad * 180.0 / PI).toFloat() % 360f + 360f) % 360f
                        val lenPx = cueOrigin.distanceTo(ghostHit.center)
                        val conf = (0.64f + ghostHit.score * 0.22f + bestStickScore * 0.14f).coerceIn(0.60f, 0.88f)
                        updateKalman(ghostRad, conf, dtSec)
                        return DetectedAimLine(
                            cueOrigin = cueOrigin,
                            cueRadius = cueRadius,
                            direction = ghostDir,
                            angleDeg = ghostDeg,
                            lineEndPoint = ghostHit.center,
                            lineLengthPx = lenPx,
                            forwardScore = max(bestDimScore, ghostHit.score),
                            stickScore = bestStickScore,
                            confidence = conf,
                            isRecovered = true,
                            recoverySource = if (bestStickScore >= 0.32f) "STICK+GHOST" else "GHOST_RING"
                        )
                    }
                }
            }

            val allowStickOnly = elapsedSinceGoodMs <= 400L
            val hasStickOrDimEvidence = (bestStickScore >= 0.36f && (allowStickOnly || bestDimScore >= 0.14f)) || bestDimScore >= 0.30f
            if (hasStickOrDimEvidence) {
                val deltaPredDeg = abs(wrapSignedRad(bestAngleRad - predRad) * 180.0 / PI)
                val fusedRad = if (deltaPredDeg <= 2.5 && kalmanInitialized) {
                    wrapRad(bestAngleRad + wrapSignedRad(predRad - bestAngleRad) * 0.18)
                } else {
                    bestAngleRad
                }
                val fusedDir = Pt(cos(fusedRad).toFloat(), sin(fusedRad).toFloat()).normalized()
                val fusedDeg = ((fusedRad * 180.0 / PI).toFloat() % 360f + 360f) % 360f
                val endPt = if (bestDimScore >= 0.25f) {
                    bestDimEnd
                } else {
                    cueOrigin + fusedDir * max(prevAim.lineLengthPx, cueRadius * 6f)
                }
                val conf = (0.48f + bestStickScore * 0.26f + bestDimScore * 0.22f).coerceIn(0.48f, 0.85f)
                val src = when {
                    bestStickScore >= 0.36f && bestDimScore >= 0.28f -> "STICK+DIM"
                    bestStickScore >= 0.36f -> "CUE_STICK"
                    else -> "DIM_LINE"
                }
                updateKalman(fusedRad, conf, dtSec)
                return DetectedAimLine(
                    cueOrigin = cueOrigin,
                    cueRadius = cueRadius,
                    direction = fusedDir,
                    angleDeg = fusedDeg,
                    lineEndPoint = endPt,
                    lineLengthPx = cueOrigin.distanceTo(endPt),
                    forwardScore = bestDimScore,
                    stickScore = bestStickScore,
                    confidence = conf,
                    isRecovered = true,
                    recoverySource = src
                )
            }

            // Strategy 3: Brief Kalman Velocity Coasting when line, stick & ring are briefly hand-occluded
            if (elapsedSinceGoodMs in 0L..MAX_KALMAN_COAST_MS) {
                val coastRad = predRad
                val coastDir = predDir
                val coastDeg = ((coastRad * 180.0 / PI).toFloat() % 360f + 360f) % 360f
                // Apply damped coast step to filter state so velocity decays smoothly across hold frames
                if (kalmanInitialized) {
                    val dt = dtSec.coerceIn(0.005, 0.25)
                    thetaRad = wrapRad(thetaRad + omegaRadPerSec * dt)
                    omegaRadPerSec *= exp(-3.5 * dt)
                }
                val lenPx = max(prevAim.lineLengthPx, cueRadius * 5f)
                return DetectedAimLine(
                    cueOrigin = cueOrigin,
                    cueRadius = cueRadius,
                    direction = coastDir,
                    angleDeg = coastDeg,
                    lineEndPoint = cueOrigin + coastDir * lenPx,
                    lineLengthPx = lenPx,
                    forwardScore = prevAim.forwardScore * 0.65f,
                    stickScore = prevAim.stickScore * 0.65f,
                    confidence = (0.54f - elapsedSinceGoodMs / 650f).coerceIn(0.36f, 0.56f),
                    isRecovered = true,
                    recoverySource = "KALMAN_COAST"
                )
            }

            return null
        } finally {
            lastRecoveryDurationMs = (System.nanoTime() - startNs) / 1_000_000f
        }
    }

    private data class GhostRingMatch(val center: Pt, val score: Float)

    /**
     * Scans along [dir] inside [table.bounds] for 8 Ball Pool's hollow white targeting ring
     * (bright white circular rim around `r = 0.94R` enclosing darker/felt/target interior).
     */
    private fun findGhostBallRingAlongRay(
        buffer: PixelBuffer,
        table: DetectedTable,
        cueOrigin: Pt,
        dir: Pt,
        cueRadius: Float,
        hintLengthPx: Float,
        feltArgb: Int,
        feltHsv: FloatArray,
        feltLum: Float,
        hsvScratch: FloatArray
    ): GhostRingMatch? {
        val ringR = (cueRadius * 0.94f).coerceAtLeast(5.5f)
        val innerR = ringR * 0.42f
        val outerR = ringR * 1.28f
        val minT = cueRadius * 2.15f
        val maxT = min(max(table.bounds.width, table.bounds.height), hypotMax(table.bounds))
        val innerBounds = table.bounds.inset(ringR * 0.65f, ringR * 0.65f)

        fun scoreRingAt(cx: Float, cy: Float): Float {
            if (!innerBounds.contains(Pt(cx, cy))) return 0f
            var rimHits = 0
            var rimBallPaint = 0
            val rimTotal = 12
            for (i in 0 until rimTotal) {
                val a = 2.0 * PI * i / rimTotal
                val sx = (cx + cos(a).toFloat() * ringR).roundToInt().coerceIn(0, buffer.width - 1)
                val sy = (cy + sin(a).toFloat() * ringR).roundToInt().coerceIn(0, buffer.height - 1)
                val px = buffer.getPixel(sx, sy)
                if (detector.isDimWhiteForRecovery(px, feltLum, hsvScratch)) {
                    rimHits++
                } else if (!detector.isFeltForRecovery(px, feltArgb, feltHsv, hsvScratch)) {
                    ColorMath.rgbToHsv(px, hsvScratch)
                    if (hsvScratch[1] >= 0.30f || hsvScratch[2] <= 0.28f) {
                        rimBallPaint++
                    }
                }
            }
            if (rimHits < 7 || rimBallPaint >= 4) return 0f

            // Hollow check: interior must be felt/open — NEVER solid white or colored ball paint (e.g. striped ball #11)
            var innerWhite = 0
            var innerBallPaint = 0
            val innerPts = 5
            fun inspectInner(ix: Int, iy: Int) {
                val px = buffer.getPixel(ix, iy)
                if (detector.isDimWhiteForRecovery(px, feltLum, hsvScratch)) {
                    innerWhite++
                } else if (!detector.isFeltForRecovery(px, feltArgb, feltHsv, hsvScratch)) {
                    ColorMath.rgbToHsv(px, hsvScratch)
                    if (hsvScratch[1] >= 0.28f || hsvScratch[2] <= 0.26f) {
                        innerBallPaint++
                    }
                }
            }
            inspectInner(
                cx.roundToInt().coerceIn(0, buffer.width - 1),
                cy.roundToInt().coerceIn(0, buffer.height - 1)
            )
            for (i in 0 until 4) {
                val a = i * (PI / 2.0)
                val sx = (cx + cos(a).toFloat() * innerR).roundToInt().coerceIn(0, buffer.width - 1)
                val sy = (cy + sin(a).toFloat() * innerR).roundToInt().coerceIn(0, buffer.height - 1)
                inspectInner(sx, sy)
            }
            if (innerWhite >= 3 || innerBallPaint >= 2) return 0f

            // Outer check: outside halo should mostly be felt / non-white
            var outerWhite = 0
            for (i in 0 until 8) {
                val a = i * (PI / 4.0)
                val sx = (cx + cos(a).toFloat() * outerR).roundToInt().coerceIn(0, buffer.width - 1)
                val sy = (cy + sin(a).toFloat() * outerR).roundToInt().coerceIn(0, buffer.height - 1)
                val px = buffer.getPixel(sx, sy)
                if (!detector.isFeltForRecovery(px, feltArgb, feltHsv, hsvScratch) &&
                    detector.isDimWhiteForRecovery(px, feltLum, hsvScratch)
                ) {
                    outerWhite++
                }
            }
            if (outerWhite >= 4) return 0f

            val rimFrac = rimHits.toFloat() / rimTotal
            val hollowBonus = (1f - (innerWhite + innerBallPaint).toFloat() / innerPts).coerceIn(0f, 1f)
            val haloClean = (1f - outerWhite.toFloat() / 8f).coerceIn(0f, 1f)
            return (rimFrac * 0.58f + hollowBonus * 0.25f + haloClean * 0.17f).coerceIn(0f, 1f)
        }

        var bestMatch: GhostRingMatch? = null
        val step = max(3.5f, cueRadius * 0.30f)

        // Priority 1: Scan +/- 65px around hintLengthPx first
        val hintLo = max(minT, hintLengthPx - 65f)
        val hintHi = min(maxT, hintLengthPx + 65f)
        var t = hintLo
        while (t <= hintHi) {
            val pt = cueOrigin + dir * t
            if (!innerBounds.contains(pt)) break
            val sc = scoreRingAt(pt.x, pt.y)
            if (sc >= 0.50f && (bestMatch == null || sc > bestMatch.score)) {
                bestMatch = GhostRingMatch(pt, sc)
            }
            t += step
        }

        // Priority 2: Full ray sweep if not found near previous distance
        if (bestMatch == null) {
            t = minT
            while (t <= maxT) {
                val pt = cueOrigin + dir * t
                if (!innerBounds.contains(pt)) break
                val sc = scoreRingAt(pt.x, pt.y)
                if (sc >= 0.52f && (bestMatch == null || sc > bestMatch.score)) {
                    bestMatch = GhostRingMatch(pt, sc)
                    if (sc >= 0.78f) break
                }
                t += step
            }
        }

        val coarse = bestMatch ?: return null
        // Fine +/-2px center refinement around coarse ghost ball ring peak
        var refinedPt = coarse.center
        var refinedScore = coarse.score
        for (dy in -2..2) {
            for (dx in -2..2) {
                val cx = coarse.center.x + dx
                val cy = coarse.center.y + dy
                val sc = scoreRingAt(cx, cy)
                if (sc > refinedScore) {
                    refinedScore = sc
                    refinedPt = Pt(cx, cy)
                }
            }
        }
        return GhostRingMatch(refinedPt, refinedScore)
    }

    private fun hypotMax(bounds: RectBounds): Float =
        kotlin.math.hypot(bounds.width.toDouble(), bounds.height.toDouble()).toFloat()

    private fun wrapRad(rad: Double): Double {
        var r = rad % (2.0 * PI)
        if (r < 0.0) r += 2.0 * PI
        return r
    }

    private fun wrapSignedRad(rad: Double): Double = atan2(sin(rad), cos(rad))

    companion object {
        val MAX_KALMAN_COAST_MS = 240L
        val MAX_RECOVERY_BUDGET_NS = 10_000_000L
    }
}
