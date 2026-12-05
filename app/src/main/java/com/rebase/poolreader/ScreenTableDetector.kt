package com.rebase.poolreader

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.graphics.RectF
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Handler
import android.os.Looper
import kotlin.math.max
import kotlin.math.min

/**
 * Captures a single on-device frame via MediaProjection (with user consent)
 * to locate the pool table felt bounding box (table_screen_rect), then releases
 * all capture resources immediately.
 */
object ScreenTableDetector {

    fun detectOnce(
        context: Context,
        resultCode: Int,
        data: Intent,
        width: Int,
        height: Int,
        densityDpi: Int,
        onResult: (RectF?, String) -> Unit
    ) {
        val mgr = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val projection: MediaProjection? = mgr.getMediaProjection(resultCode, data)
        if (projection == null) {
            onResult(null, "MediaProjection denied")
            return
        }

        val imageReader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
        var virtualDisplay: VirtualDisplay? = null
        val handler = Handler(Looper.getMainLooper())
        var handled = false

        fun cleanup() {
            try { virtualDisplay?.release() } catch (_: Throwable) {}
            try { imageReader.close() } catch (_: Throwable) {}
            try { projection.stop() } catch (_: Throwable) {}
        }

        imageReader.setOnImageAvailableListener({ reader ->
            if (handled) return@setOnImageAvailableListener
            val image = reader.acquireLatestImage() ?: return@setOnImageAvailableListener
            handled = true
            try {
                val plane = image.planes[0]
                val buffer = plane.buffer
                val pixelStride = plane.pixelStride
                val rowStride = plane.rowStride
                val rowPadding = rowStride - pixelStride * width
                val bmp = Bitmap.createBitmap(
                    width + rowPadding / pixelStride,
                    height,
                    Bitmap.Config.ARGB_8888
                )
                bmp.copyPixelsFromBuffer(buffer)
                val rect = findFeltBoundingBox(bmp, width, height)
                bmp.recycle()
                handler.post {
                    if (rect != null) {
                        onResult(rect, "Detected table: ${rect.left.toInt()},${rect.top.toInt()},${rect.right.toInt()},${rect.bottom.toInt()}")
                    } else {
                        onResult(null, "Could not detect table felt on screen")
                    }
                }
            } catch (t: Throwable) {
                handler.post { onResult(null, "Capture error: ${t.message}") }
            } finally {
                image.close()
                cleanup()
            }
        }, handler)

        virtualDisplay = projection.createVirtualDisplay(
            "PoolReaderTableDetect",
            width,
            height,
            densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            imageReader.surface,
            null,
            handler
        )

        // Safety timeout if no frame arrives
        handler.postDelayed({
            if (!handled) {
                handled = true
                cleanup()
                onResult(null, "Screen capture timed out")
            }
        }, 2500L)
    }

    private fun findFeltBoundingBox(bmp: Bitmap, w: Int, h: Int): RectF? {
        val step = 4
        var minX = w
        var minY = h
        var maxX = 0
        var maxY = 0
        var count = 0

        // Sample interior (skip outer 5% status/nav edges)
        val xStart = (w * 0.05f).toInt()
        val xEnd = (w * 0.95f).toInt()
        val yStart = (h * 0.10f).toInt()
        val yEnd = (h * 0.95f).toInt()

        for (y in yStart until yEnd step step) {
            for (x in xStart until xEnd step step) {
                val px = bmp.getPixel(x, y)
                val r = (px shr 16) and 0xFF
                val g = (px shr 8) and 0xFF
                val b = px and 0xFF

                // Match typical 8 Ball Pool blue/cyan or green felt
                val isBlueFelt = (b > 110 && g > 70 && r < 95 && (b - r) > 35)
                val isGreenFelt = (g > 100 && r < 80 && b < 95 && (g - r) > 30)
                if (isBlueFelt || isGreenFelt) {
                    minX = min(minX, x)
                    minY = min(minY, y)
                    maxX = max(maxX, x)
                    maxY = max(maxY, y)
                    count++
                }
            }
        }

        // Require at least a plausible felt area
        if (count < 200 || (maxX - minX) < w * 0.30f || (maxY - minY) < h * 0.25f) {
            return null
        }
        return RectF(minX.toFloat(), minY.toFloat(), maxX.toFloat(), maxY.toFloat())
    }
}
