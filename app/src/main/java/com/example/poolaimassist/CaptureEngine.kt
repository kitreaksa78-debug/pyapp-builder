package com.example.poolaimassist

import android.content.Context
import android.graphics.Bitmap
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.os.Handler
import android.os.HandlerThread
import android.util.DisplayMetrics
import android.view.WindowManager

/**
 * Captures the current display through MediaProjection.
 * The virtual display is resized when the phone rotates, which is important
 * because pool games commonly switch from portrait launcher to landscape play.
 */
class CaptureEngine(
    private val context: Context,
    private val mediaProjection: MediaProjection,
    private val intervalMs: Long = 200L,
    private val onFrame: (Bitmap) -> Unit,
    private val onStatus: (String) -> Unit = {}
) {
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private val thread = HandlerThread("CaptureEngineThread").apply { start() }
    private val handler = Handler(thread.looper)
    private var running = false

    private var width = 0
    private var height = 0
    private var density = 0

    private val displayManager =
        context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) = Unit
        override fun onDisplayRemoved(displayId: Int) = Unit
        override fun onDisplayChanged(displayId: Int) {
            if (displayId == android.view.Display.DEFAULT_DISPLAY) {
                resizeForCurrentDisplay()
            }
        }
    }

    private fun readDisplayMetrics(): DisplayMetrics {
        val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        wm.defaultDisplay.getRealMetrics(metrics)
        return metrics
    }

    fun start() {
        if (running) return
        running = true

        val metrics = readDisplayMetrics()
        width = metrics.widthPixels
        height = metrics.heightPixels
        density = metrics.densityDpi

        onStatus("CAPTURE: creating display ${width}x${height}")
        imageReader = newImageReader(width, height)
        virtualDisplay = mediaProjection.createVirtualDisplay(
            "PoolAimAssistCapture",
            width, height, density,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            imageReader!!.surface,
            null, handler
        )
        if (virtualDisplay == null) throw IllegalStateException("VirtualDisplay creation returned null")
        displayManager.registerDisplayListener(displayListener, handler)
        onStatus("CAPTURE: waiting for first frame")
        scheduleNextGrab()
    }

    private fun newImageReader(w: Int, h: Int): ImageReader =
        ImageReader.newInstance(
            w.coerceAtLeast(1),
            h.coerceAtLeast(1),
            android.graphics.PixelFormat.RGBA_8888,
            3
        )

    /** Runs on the capture thread; update the surface after a rotation/resize. */
    private fun resizeForCurrentDisplay() {
        if (!running) return
        val metrics = readDisplayMetrics()
        val newWidth = metrics.widthPixels
        val newHeight = metrics.heightPixels
        val newDensity = metrics.densityDpi
        if (newWidth == width && newHeight == height && newDensity == density) return

        val newReader = newImageReader(newWidth, newHeight)
        val oldReader = imageReader
        try {
            virtualDisplay?.resize(newWidth, newHeight, newDensity)
            virtualDisplay?.setSurface(newReader.surface)
            imageReader = newReader
            width = newWidth
            height = newHeight
            density = newDensity
            oldReader?.close()
        } catch (e: Exception) {
            newReader.close()
        }
    }

    private fun scheduleNextGrab() {
        if (!running) return
        handler.postDelayed({
            grabFrame()
            scheduleNextGrab()
        }, intervalMs)
    }

    private fun grabFrame() {
        val reader = imageReader ?: return
        val frameWidth = width
        val frameHeight = height
        val image = try {
            reader.acquireLatestImage()
        } catch (e: Exception) {
            null
        } ?: run {
            return
        }

        try {
            val plane = image.planes[0]
            val buffer = plane.buffer
            val pixelStride = plane.pixelStride
            val rowStride = plane.rowStride
            val rowPadding = rowStride - pixelStride * frameWidth
            val paddedWidth = frameWidth + rowPadding / pixelStride

            val bitmap = Bitmap.createBitmap(
                paddedWidth, frameHeight, Bitmap.Config.ARGB_8888
            )
            buffer.rewind()
            bitmap.copyPixelsFromBuffer(buffer)
            val cropped = Bitmap.createBitmap(bitmap, 0, 0, frameWidth, frameHeight)
            bitmap.recycle()
            onStatus("CAPTURE: frame received ${frameWidth}x${frameHeight}")
            onFrame(cropped)
        } catch (e: Exception) {
            onStatus("CAPTURE ERROR: ${e.javaClass.simpleName}: ${e.message ?: "frame conversion failed"}")
        } finally {
            image.close()
        }
    }

    fun stop() {
        if (!running) return
        running = false
        displayManager.unregisterDisplayListener(displayListener)
        handler.removeCallbacksAndMessages(null)
        virtualDisplay?.setSurface(null)
        virtualDisplay?.release()
        virtualDisplay = null
        imageReader?.close()
        imageReader = null
        thread.quitSafely()
    }
}
