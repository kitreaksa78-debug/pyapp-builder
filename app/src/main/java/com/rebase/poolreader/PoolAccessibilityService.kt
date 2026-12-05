package com.rebase.poolreader

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent

class PoolAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile
        var instance: PoolAccessibilityService? = null
            private set

        @Volatile
        var lastAutoStatus: String = "Auto-Calibrate idle"
            private set
    }

    private val handler = Handler(Looper.getMainLooper())
    private var calibrating = false

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // No-op: gestures are triggered explicitly by the calibration controller
    }

    override fun onInterrupt() {
        calibrating = false
    }

    override fun onDestroy() {
        calibrating = false
        instance = null
        super.onDestroy()
    }

    fun stopCalibration() {
        calibrating = false
        lastAutoStatus = "Auto-Calibrate stopped"
    }

    /**
     * Performs controlled power-bar swipes only after memory offsets are valid.
     * Cannot discover unknown memory offsets without GameGuardian/Frida first.
     */
    fun startAutoCalibration(powerBarX: Float, topY: Float, bottomY: Float, pullFraction: Float = 0.5f) {
        if (calibrating) return

        val probe = NativeBridge.nativeStepAndSolve()
        if (probe.isEmpty() || probe[0].toInt() != 0) {
            lastAutoStatus = "Blocked: ${NativeBridge.nativeGetStatusText()}"
            return
        }

        calibrating = true
        val clampedPull = pullFraction.coerceIn(0.1f, 0.95f)
        val targetY = topY + (bottomY - topY) * clampedPull

        lastAutoStatus = "Swiping power bar (${(clampedPull * 100).toInt()}%)..."
        dispatchSwipe(powerBarX, topY, powerBarX, targetY, 450L) {
            if (!calibrating) return@dispatchSwipe
            lastAutoStatus = "Shot released; waiting for balls to settle..."
            handler.postDelayed({
                calibrating = false
                lastAutoStatus = "Calibration shot complete (read settled state)"
            }, 3500L)
        }
    }

    private fun dispatchSwipe(
        startX: Float,
        startY: Float,
        endX: Float,
        endY: Float,
        durationMs: Long,
        onComplete: () -> Unit
    ) {
        val path = Path().apply {
            moveTo(startX, startY)
            lineTo(endX, endY)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        dispatchGesture(gesture, object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) {
                onComplete()
            }

            override fun onCancelled(gestureDescription: GestureDescription?) {
                calibrating = false
                lastAutoStatus = "Gesture cancelled"
            }
        }, handler)
    }
}
