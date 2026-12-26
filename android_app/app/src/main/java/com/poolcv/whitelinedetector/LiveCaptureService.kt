package com.poolcv.whitelinedetector

import android.app.*
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.*
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.WindowManager
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Foreground Service using standard Android MediaProjection + ImageReader APIs
 * to read screen frames and render full geometric trajectory lines on OverlayView.
 */
class LiveCaptureService : Service() {

    companion object {
        val ACTION_START = "com.poolcv.whitelinedetector.ACTION_START"
        val ACTION_STOP = "com.poolcv.whitelinedetector.ACTION_STOP"
        val EXTRA_RESULT_CODE = "result_code"
        val EXTRA_RESULT_DATA = "result_data"
        private const val CHANNEL_ID = "pool_cv_overlay_channel"
        private const val NOTIF_ID = 101
        private const val TARGET_FRAME_INTERVAL_MS = 90L
    }

    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var windowManager: WindowManager? = null
    private var overlayView: OverlayView? = null

    private var bgThread: HandlerThread? = null
    private var bgHandler: Handler? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private val isProcessing = AtomicBoolean(false)

    private var screenW = 0
    private var screenH = 0
    private var screenDensity = 0
    private var lastFrameMs = 0L
    private var lastBoundsMs = 0L
    private var cachedBounds: TableBounds? = null

    private val config = WhiteLineConfig()
    private val detector = WhiteLineDetector(config)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        bgThread = HandlerThread("PoolCvFrameThread").also { it.start() }
        bgHandler = Handler(bgThread!!.looper)
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopCapture()
            stopSelf()
            return START_NOT_STICKY
        }

        startForeground(NOTIF_ID, buildNotification())

        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
            ?: Activity.RESULT_CANCELED
        val resultData: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent?.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent?.getParcelableExtra(EXTRA_RESULT_DATA)
        }

        if (resultCode != Activity.RESULT_OK || resultData == null) {
            stopSelf()
            return START_NOT_STICKY
        }

        initDisplayMetrics()
        setupOverlayView()
        startProjection(resultCode, resultData)

        return START_STICKY
    }

    private fun initDisplayMetrics() {
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        windowManager?.defaultDisplay?.getRealMetrics(metrics)
        screenW = metrics.widthPixels
        screenH = metrics.heightPixels
        screenDensity = metrics.densityDpi
    }

    private fun setupOverlayView() {
        if (overlayView != null) return
        val view = OverlayView(this).apply {
            this.config = this@LiveCaptureService.config
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            else
                @Suppress("DEPRECATION")
                WindowManager.LayoutParams.TYPE_PHONE,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
        }
        windowManager?.addView(view, params)
        overlayView = view
    }

    private fun startProjection(resultCode: Int, data: Intent) {
        val mgr = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val projection = mgr.getMediaProjection(resultCode, data) ?: return
        mediaProjection = projection

        projection.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                mainHandler.post { stopCapture(); stopSelf() }
            }
        }, mainHandler)

        val reader = ImageReader.newInstance(screenW, screenH, PixelFormat.RGBA_8888, 2)
        imageReader = reader

        reader.setOnImageAvailableListener({ ir ->
            val image = ir.acquireLatestImage() ?: return@setOnImageAvailableListener
            val now = SystemClock.elapsedRealtime()
            if (now - lastFrameMs < TARGET_FRAME_INTERVAL_MS || !isProcessing.compareAndSet(false, true)) {
                image.close()
                return@setOnImageAvailableListener
            }
            lastFrameMs = now

            try {
                val plane = image.planes[0]
                val buffer = plane.buffer
                val pixelStride = plane.pixelStride
                val rowStride = plane.rowStride
                val rowPadding = rowStride - pixelStride * screenW

                val rawBitmap = Bitmap.createBitmap(
                    screenW + rowPadding / pixelStride,
                    screenH,
                    Bitmap.Config.ARGB_8888
                )
                rawBitmap.copyPixelsFromBuffer(buffer)

                val frameBitmap = if (rawBitmap.width != screenW || rawBitmap.height != screenH) {
                    Bitmap.createBitmap(rawBitmap, 0, 0, screenW, screenH).also {
                        rawBitmap.recycle()
                    }
                } else {
                    rawBitmap
                }

                if (cachedBounds == null || now - lastBoundsMs > 1000L) {
                    cachedBounds = TableBoundsDetector.detectTableBounds(frameBitmap, config.feltHueTolDeg)
                    lastBoundsMs = now
                }
                val bounds = cachedBounds!!

                val result = detector.detect(frameBitmap, bounds)
                frameBitmap.recycle()

                mainHandler.post {
                    overlayView?.let { ov ->
                        ov.tableBounds = bounds
                        ov.result = result
                        ov.invalidate()
                    }
                }
            } catch (_: Throwable) {
                // Skip transient frame errors cleanly
            } finally {
                image.close()
                isProcessing.set(false)
            }
        }, bgHandler)

        virtualDisplay = projection.createVirtualDisplay(
            "PoolCvCapture",
            screenW,
            screenH,
            screenDensity,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            reader.surface,
            null,
            bgHandler
        )
    }

    private fun stopCapture() {
        virtualDisplay?.release()
        virtualDisplay = null
        imageReader?.close()
        imageReader = null
        mediaProjection?.stop()
        mediaProjection = null
        overlayView?.let {
            try { windowManager?.removeView(it) } catch (_: Throwable) {}
        }
        overlayView = null
    }

    override fun onDestroy() {
        stopCapture()
        bgThread?.quitSafely()
        super.onDestroy()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Pool CV Live Overlay",
                NotificationManager.IMPORTANCE_LOW
            )
            (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
                .createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification {
        val stopIntent = Intent(this, LiveCaptureService::class.java).apply { action = ACTION_STOP }
        val stopPi = PendingIntent.getService(
            this, 0, stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        return builder
            .setContentTitle("Pool CV White Line")
            .setContentText("កំពុងមើលអេក្រង់ផ្ទាល់")
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .addAction(
                Notification.Action.Builder(
                    android.R.drawable.ic_menu_close_clear_cancel,
                    "Stop",
                    stopPi
                ).build()
            )
            .setOngoing(true)
            .build()
    }
}
