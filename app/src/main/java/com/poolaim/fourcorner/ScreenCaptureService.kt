package com.poolaim.fourcorner

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.util.DisplayMetrics
import android.view.WindowManager

class ScreenCaptureService : Service() {
    companion object {
        val EXTRA_RESULT_CODE = "projection_result_code"
        val EXTRA_RESULT_DATA = "projection_result_data"
        val ACTION_STOP = "com.poolaim.fourcorner.STOP_CAPTURE"
        val ACTION_DETECTIONS = "com.poolaim.fourcorner.DETECTIONS"
        private const val CHANNEL_ID = "pool_ai_live_capture"
        private const val NOTIFICATION_ID = 7712
    }

    private var projection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private var thread: HandlerThread? = null
    private var handler: Handler? = null
    private var lastFrameAt = 0L
    private val collisionObserver = CollisionObserver()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        createNotificationChannel()
        startForeground(NOTIFICATION_ID, buildNotification())
        val code = intent?.getIntExtra(EXTRA_RESULT_CODE, 0) ?: 0
        val data = if (Build.VERSION.SDK_INT >= 33)
            intent?.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
        else @Suppress("DEPRECATION") (intent?.getParcelableExtra(EXTRA_RESULT_DATA) as? Intent)

        if (data == null || code == 0) {
            stopSelf()
            return START_NOT_STICKY
        }
        try {
            val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            projection = manager.getMediaProjection(code, data)
            projection?.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() { stopSelf() }
            }, Handler(mainLooper))

            val metrics = DisplayMetrics()
            @Suppress("DEPRECATION")
            (getSystemService(WINDOW_SERVICE) as WindowManager).defaultDisplay.getRealMetrics(metrics)
            val width = metrics.widthPixels
            val height = metrics.heightPixels
            val density = metrics.densityDpi

            thread = HandlerThread("PoolAiFrameAnalysis").also { it.start() }
            handler = Handler(thread!!.looper)
            reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
            reader?.setOnImageAvailableListener({ source ->
                val now = System.currentTimeMillis()
                // Fast ~140ms real-time frame interval (~7 FPS)
                if (now - lastFrameAt < 140L) {
                    source.acquireLatestImage()?.close()
                    return@setOnImageAvailableListener
                }
                lastFrameAt = now
                val image = source.acquireLatestImage() ?: return@setOnImageAvailableListener
                try {
                    val bitmap = imageToBitmap(image)
                    val result = OfflineBallVision.detect(bitmap)
                    val xs = FloatArray(result.balls.size) { result.balls[it].x }
                    val ys = FloatArray(result.balls.size) { result.balls[it].y }
                    val rs = FloatArray(result.balls.size) { result.balls[it].radius }
                    val isCue = BooleanArray(result.balls.size) { result.balls[it].isCue }

                    val pxs = FloatArray(result.pockets.size) { result.pockets[it].x }
                    val pys = FloatArray(result.pockets.size) { result.pockets[it].y }
                    val prs = FloatArray(result.pockets.size) { result.pockets[it].radius }

                    val observation = collisionObserver.observe(result.balls)
                    sendBroadcast(Intent(ACTION_DETECTIONS).apply {
                        setPackage(packageName)
                        putExtra("screen_width", bitmap.width)
                        putExtra("screen_height", bitmap.height)
                        putExtra("ball_x", xs)
                        putExtra("ball_y", ys)
                        putExtra("ball_r", rs)
                        putExtra("ball_is_cue", isCue)
                        putExtra("pocket_x", pxs)
                        putExtra("pocket_y", pys)
                        putExtra("pocket_r", prs)
                        putExtra("table_left", result.table.left)
                        putExtra("table_top", result.table.top)
                        putExtra("table_right", result.table.right)
                        putExtra("table_bottom", result.table.bottom)
                        putExtra("table_valid", result.table.valid)
                        putExtra("aim_valid", result.liveAim.valid)
                        putExtra("aim_sx", result.liveAim.startX)
                        putExtra("aim_sy", result.liveAim.startY)
                        putExtra("aim_hx", result.liveAim.hitX)
                        putExtra("aim_hy", result.liveAim.hitY)
                        putExtra("aim_dx", result.liveAim.dirX)
                        putExtra("aim_dy", result.liveAim.dirY)
                        putExtra("motion_x1", observation.motionX1)
                        putExtra("motion_y1", observation.motionY1)
                        putExtra("motion_x2", observation.motionX2)
                        putExtra("motion_y2", observation.motionY2)
                        putExtra("contact_x", observation.contactX)
                        putExtra("contact_y", observation.contactY)
                    })
                } catch (_: Exception) {
                } finally {
                    image.close()
                }
            }, handler)
            virtualDisplay = projection?.createVirtualDisplay(
                "PoolAiScreenCapture", width, height, density,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                reader?.surface, null, handler
            )
        } catch (_: Exception) {
            stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun imageToBitmap(image: Image): Bitmap {
        val plane = image.planes[0]
        val buffer = plane.buffer
        val pixelStride = plane.pixelStride
        val rowStride = plane.rowStride
        val rowPadding = rowStride - pixelStride * image.width
        val paddedWidth = image.width + rowPadding / pixelStride
        val padded = Bitmap.createBitmap(paddedWidth, image.height, Bitmap.Config.ARGB_8888)
        buffer.rewind()
        padded.copyPixelsFromBuffer(buffer)
        val cropped = Bitmap.createBitmap(padded, 0, 0, image.width, image.height)
        if (cropped !== padded) padded.recycle()
        return cropped
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel(CHANNEL_ID, "Pool AI live analysis", NotificationManager.IMPORTANCE_LOW)
            (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification {
        val stop = Intent(this, ScreenCaptureService::class.java).setAction(ACTION_STOP)
        val pending = android.app.PendingIntent.getService(
            this, 7713, stop,
            android.app.PendingIntent.FLAG_UPDATE_CURRENT or
                (if (Build.VERSION.SDK_INT >= 23) android.app.PendingIntent.FLAG_IMMUTABLE else 0)
        )
        return if (Build.VERSION.SDK_INT >= 26) {
            Notification.Builder(this, CHANNEL_ID)
                .setContentTitle("Pool AI Robot is analyzing")
                .setContentText("Real-time 6-Pocket & Shot Analysis active")
                .setSmallIcon(android.R.drawable.ic_menu_search)
                .addAction(Notification.Action.Builder(null, "Stop", pending).build())
                .setOngoing(true).build()
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this).setContentTitle("Pool AI Robot is analyzing")
                .setContentText("Real-time 6-Pocket & Shot Analysis active")
                .setSmallIcon(android.R.drawable.ic_menu_search).setOngoing(true).build()
        }
    }

    override fun onDestroy() {
        try { virtualDisplay?.release() } catch (_: Exception) {}
        try { reader?.close() } catch (_: Exception) {}
        try { projection?.stop() } catch (_: Exception) {}
        try { thread?.quitSafely() } catch (_: Exception) {}
        super.onDestroy()
    }
}
