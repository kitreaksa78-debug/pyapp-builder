package com.example.poolaimassist

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.os.Handler
import android.os.HandlerThread
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

class CaptureEngine(
    private val mediaProjection: MediaProjection,
    initialWidth: Int,
    initialHeight: Int,
    initialDensityDpi: Int,
    captureIntervalMs: Long = 66L,
    private val onFrameCaptured: (Bitmap) -> Unit,
    private val onProjectionStopped: () -> Unit,
    private val onError: (String) -> Unit
) {
    private var captureThread: HandlerThread? = null
    private var captureHandler: Handler? = null
    private var imageReader: ImageReader? = null
    private var virtualDisplay: VirtualDisplay? = null

    private var width: Int = initialWidth.coerceAtLeast(1)
    private var height: Int = initialHeight.coerceAtLeast(1)
    private var densityDpi: Int = initialDensityDpi.coerceAtLeast(120)

    private val running = AtomicBoolean(false)
    private val processing = AtomicBoolean(false)
    private val lastProcessedMs = AtomicLong(0L)
    @Volatile
    var intervalMs: Long = captureIntervalMs.coerceIn(33L, 1000L)

    private var scratchBitmap: Bitmap? = null
    private var pendingBitmap: Bitmap? = null
    private val trailingRunnable = Runnable {
        if (!running.get()) {
            pendingBitmap?.let { if (!it.isRecycled) it.recycle() }
            pendingBitmap = null
            return@Runnable
        }
        val bmp = pendingBitmap ?: return@Runnable
        pendingBitmap = null
        if (bmp.isRecycled) return@Runnable
        if (processing.compareAndSet(false, true)) {
            lastProcessedMs.set(System.currentTimeMillis())
            try {
                onFrameCaptured(bmp)
            } finally {
                processing.set(false)
            }
        } else {
            bmp.recycle()
        }
    }

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            stop()
            onProjectionStopped()
        }
    }

    fun start() {
        if (!running.compareAndSet(false, true)) return

        val thread = HandlerThread("PoolCaptureThread").apply { start() }
        captureThread = thread
        val handler = Handler(thread.looper)
        captureHandler = handler

        try {
            mediaProjection.registerCallback(projectionCallback, handler)
            setupVirtualDisplay(handler)
        } catch (e: Exception) {
            running.set(false)
            onError("CaptureEngine failed to start: ${e.message ?: "Unknown error"}")
            releaseResources()
        }
    }

    fun updateResolution(newWidth: Int, newHeight: Int, newDensityDpi: Int) {
        val safeW = newWidth.coerceAtLeast(1)
        val safeH = newHeight.coerceAtLeast(1)
        val safeDpi = newDensityDpi.coerceAtLeast(120)
        if (safeW == width && safeH == height && safeDpi == densityDpi) return
        width = safeW
        height = safeH
        densityDpi = safeDpi

        val handler = captureHandler ?: return
        handler.post {
            if (!running.get()) return@post
            try {
                val vd = virtualDisplay
                if (vd != null) {
                    val oldReader = imageReader
                    val newReader = createImageReader(handler)
                    imageReader = newReader
                    vd.resize(safeW, safeH, safeDpi)
                    vd.surface = newReader.surface
                    oldReader?.setOnImageAvailableListener(null, null)
                    oldReader?.close()
                    handler.removeCallbacks(trailingRunnable)
                    pendingBitmap?.let { if (!it.isRecycled) it.recycle() }
                    pendingBitmap = null
                    scratchBitmap?.recycle()
                    scratchBitmap = null
                    processing.set(false)
                    lastProcessedMs.set(0L)
                } else {
                    setupVirtualDisplay(handler)
                }
            } catch (_: Exception) {
                try {
                    virtualDisplay?.release()
                    virtualDisplay = null
                    imageReader?.setOnImageAvailableListener(null, null)
                    imageReader?.close()
                    imageReader = null
                    scratchBitmap?.recycle()
                    scratchBitmap = null
                    setupVirtualDisplay(handler)
                } catch (inner: Exception) {
                    onError("Failed to resize capture surface: ${inner.message}")
                }
            }
        }
    }

    @SuppressLint("WrongConstant")
    private fun createImageReader(handler: Handler): ImageReader {
        val reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 3)
        reader.setOnImageAvailableListener({ imgReader ->
            if (!running.get()) return@setOnImageAvailableListener
            var image: Image? = null
            try {
                image = imgReader.acquireLatestImage() ?: return@setOnImageAvailableListener
                val now = System.currentTimeMillis()
                val elapsed = now - lastProcessedMs.get()
                if (elapsed >= intervalMs && processing.compareAndSet(false, true)) {
                    handler.removeCallbacks(trailingRunnable)
                    pendingBitmap?.let { if (!it.isRecycled) it.recycle() }
                    pendingBitmap = null
                    lastProcessedMs.set(now)
                    try {
                        val bitmap = copyImageToBitmap(image)
                        if (bitmap != null) {
                            onFrameCaptured(bitmap)
                        }
                    } finally {
                        processing.set(false)
                    }
                } else {
                    val trailingBmp = copyImageToBitmap(image)
                    if (trailingBmp != null) {
                        pendingBitmap?.let { if (!it.isRecycled) it.recycle() }
                        pendingBitmap = trailingBmp
                        handler.removeCallbacks(trailingRunnable)
                        val delay = (intervalMs - elapsed).coerceIn(16L, intervalMs)
                        handler.postDelayed(trailingRunnable, delay)
                    }
                }
            } catch (e: Exception) {
                processing.set(false)
                onError("Frame capture error: ${e.message}")
            } finally {
                try {
                    image?.close()
                } catch (_: Exception) {
                }
            }
        }, handler)
        return reader
    }

    private fun setupVirtualDisplay(handler: Handler) {
        val reader = createImageReader(handler)
        imageReader = reader
        virtualDisplay = mediaProjection.createVirtualDisplay(
            "PoolAimAssistDisplay",
            width,
            height,
            densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            reader.surface,
            null,
            handler
        )
    }

    private fun copyImageToBitmap(image: Image): Bitmap? {
        val plane = image.planes.firstOrNull() ?: return null
        val buffer = plane.buffer ?: return null
        val pixelStride = plane.pixelStride
        val rowStride = plane.rowStride
        if (pixelStride <= 0) return null

        val rowPadding = rowStride - pixelStride * image.width
        val paddedWidth = image.width + rowPadding / pixelStride

        val raw = scratchBitmap?.takeIf {
            !it.isRecycled && it.width == paddedWidth && it.height == image.height
        } ?: run {
            scratchBitmap?.recycle()
            Bitmap.createBitmap(paddedWidth, image.height, Bitmap.Config.ARGB_8888).also {
                scratchBitmap = it
            }
        }

        buffer.rewind()
        raw.copyPixelsFromBuffer(buffer)

        return if (paddedWidth == image.width) {
            raw.copy(Bitmap.Config.ARGB_8888, false)
        } else {
            Bitmap.createBitmap(raw, 0, 0, image.width, image.height)
        }
    }

    fun stop() {
        if (!running.compareAndSet(true, false)) return
        try {
            mediaProjection.unregisterCallback(projectionCallback)
        } catch (_: Exception) {
        }
        releaseResources()
    }

    private fun releaseResources() {
        try {
            virtualDisplay?.release()
        } catch (_: Exception) {
        }
        virtualDisplay = null

        try {
            imageReader?.setOnImageAvailableListener(null, null)
            imageReader?.close()
        } catch (_: Exception) {
        }
        imageReader = null

        try {
            captureHandler?.removeCallbacks(trailingRunnable)
            pendingBitmap?.let { if (!it.isRecycled) it.recycle() }
        } catch (_: Exception) {
        }
        pendingBitmap = null

        try {
            scratchBitmap?.recycle()
        } catch (_: Exception) {
        }
        scratchBitmap = null

        try {
            mediaProjection.stop()
        } catch (_: Exception) {
        }

        try {
            captureThread?.quitSafely()
        } catch (_: Exception) {
        }
        captureThread = null
        captureHandler = null
    }
}
