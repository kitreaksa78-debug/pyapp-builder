package com.rebase.pooloverlay;

import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.PixelFormat;
import android.graphics.Point;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.Image;
import android.media.ImageReader;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Looper;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import java.nio.ByteBuffer;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Local-only foreground service: reads real screen size directly from the user's device,
 * synchronizes AimConfig across MOD menu, trajectory solver, and overlay canvas.
 */
public final class ScreenCaptureService extends Service {
    public static final String ACTION_START = "com.rebase.pooloverlay.action.START";
    public static final String ACTION_STOP = "com.rebase.pooloverlay.action.STOP";
    public static final String EXTRA_RESULT_CODE = "com.rebase.pooloverlay.extra.RESULT_CODE";
    public static final String EXTRA_RESULT_DATA = "com.rebase.pooloverlay.extra.RESULT_DATA";

    private static final String CHANNEL_ID = "pool_overlay_channel";
    private static final int NOTIFICATION_ID = 1001;
    private static final long MIN_FRAME_INTERVAL_MS = 28L;

    private final AtomicBoolean running = new AtomicBoolean(false);
    private final AtomicBoolean processingFrame = new AtomicBoolean(false);
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final AimConfig aimConfig = new AimConfig();
    private final VisionGeometryTrajectorySolver solver = new VisionGeometryTrajectorySolver();

    private HandlerThread captureThread;
    private Handler captureHandler;
    private WindowManager windowManager;
    private OverlayView overlayView;
    private FloatingModMenuView modMenuView;
    private MediaProjectionManager projectionManager;
    private MediaProjection mediaProjection;
    private VirtualDisplay virtualDisplay;
    private ImageReader imageReader;
    private MediaProjection.Callback projectionCallback;

    private int cachedResultCode = Activity.RESULT_CANCELED;
    private Intent cachedResultData = null;

    private int captureWidth;
    private int captureHeight;
    private int captureDpi;
    private long lastProcessedMs = 0L;

    @Override
    public void onCreate() {
        super.onCreate();
        windowManager = (WindowManager) getSystemService(Context.WINDOW_SERVICE);
        projectionManager = (MediaProjectionManager) getSystemService(Context.MEDIA_PROJECTION_SERVICE);
        solver.setAimConfig(aimConfig);
        solver.setCalibrationUpdateListener(updated -> {
            if (updated != null && updated.isValid()) {
                TableCalibration.saveForDevice(getApplicationContext(), updated);
                mainHandler.post(() -> {
                    if (overlayView != null) {
                        overlayView.setCalibration(updated);
                    }
                });
            }
        });
        createNotificationChannel();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null) {
            stopSelfCleanly();
            return START_NOT_STICKY;
        }

        String action = intent.getAction();
        if (ACTION_STOP.equals(action)) {
            stopSelfCleanly();
            return START_NOT_STICKY;
        }

        if (!ACTION_START.equals(action)) {
            return START_NOT_STICKY;
        }

        int resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED);
        Intent resultData = getResultDataExtra(intent);
        if (resultCode != Activity.RESULT_OK || resultData == null) {
            stopSelfCleanly();
            return START_NOT_STICKY;
        }

        cachedResultCode = resultCode;
        cachedResultData = resultData;

        startForegroundNotification();
        stopCaptureAndOverlay();

        if (!initDisplayMetrics()) {
            stopSelfCleanly();
            return START_NOT_STICKY;
        }

        TableCalibration deviceCal = TableCalibration.loadForDevice(
                getApplicationContext(), captureWidth, captureHeight
        );
        aimConfig.maxBounces = deviceCal.maxBounces;
        solver.setCalibration(deviceCal);

        if (!attachOverlayAndModMenu()) {
            stopSelfCleanly();
            return START_NOT_STICKY;
        }

        if (!startProjection(cachedResultCode, cachedResultData)) {
            stopSelfCleanly();
            return START_NOT_STICKY;
        }

        running.set(true);
        return START_STICKY;
    }

    @SuppressWarnings("deprecation")
    private static Intent getResultDataExtra(Intent intent) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent.class);
        }
        return intent.getParcelableExtra(EXTRA_RESULT_DATA);
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (!running.get() || cachedResultCode != Activity.RESULT_OK || cachedResultData == null) {
            return;
        }
        int prevW = captureWidth;
        int prevH = captureHeight;
        if (!initDisplayMetrics()) {
            return;
        }
        if (captureWidth != prevW || captureHeight != prevH) {
            if (overlayView != null) {
                overlayView.updateSegments(Collections.emptyList());
                overlayView.updateBallMarkers(Collections.emptyList());
            }
            TableCalibration updated = TableCalibration.loadForDevice(
                    getApplicationContext(), captureWidth, captureHeight
            ).withMaxBounces(aimConfig.maxBounces);
            solver.setCalibration(updated);
            restartCaptureForNewSize();
        }
    }

    private void restartCaptureForNewSize() {
        running.set(false);
        releaseVirtualDisplayAndReader();
        if (mediaProjection != null) {
            if (projectionCallback != null) {
                mediaProjection.unregisterCallback(projectionCallback);
                projectionCallback = null;
            }
            try {
                mediaProjection.stop();
            } catch (RuntimeException ignored) {
            }
            mediaProjection = null;
        }
        removeOverlayViews();
        if (attachOverlayAndModMenu() && startProjection(cachedResultCode, cachedResultData)) {
            running.set(true);
        } else {
            stopSelfCleanly();
        }
    }

    @SuppressWarnings("deprecation")
    private boolean initDisplayMetrics() {
        DisplayMetrics metrics = getResources().getDisplayMetrics();
        if (metrics == null || metrics.densityDpi <= 0) {
            return false;
        }
        int w = metrics.widthPixels;
        int h = metrics.heightPixels;
        if (windowManager != null && windowManager.getDefaultDisplay() != null) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                android.view.WindowMetrics wm = windowManager.getCurrentWindowMetrics();
                if (wm != null && wm.getBounds() != null) {
                    int bw = wm.getBounds().width();
                    int bh = wm.getBounds().height();
                    if (bw > 0 && bh > 0) {
                        w = bw;
                        h = bh;
                    }
                }
            } else {
                Point realSize = new Point();
                windowManager.getDefaultDisplay().getRealSize(realSize);
                if (realSize.x > 0 && realSize.y > 0) {
                    w = realSize.x;
                    h = realSize.y;
                }
            }
        }
        if (w <= 0 || h <= 0) {
            return false;
        }
        captureWidth = w;
        captureHeight = h;
        captureDpi = metrics.densityDpi;
        return true;
    }

    private void applyCalibrationChange(TableCalibration updated) {
        if (updated != null && updated.isValid()) {
            solver.setCalibration(updated);
            TableCalibration.saveForDevice(getApplicationContext(), updated);
            if (overlayView != null) {
                overlayView.setCalibration(updated);
            }
        }
    }

    private boolean attachOverlayAndModMenu() {
        if (windowManager == null) {
            return false;
        }
        int layoutType = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;

        int canvasFlags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS;

        WindowManager.LayoutParams canvasParams = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                layoutType,
                canvasFlags,
                PixelFormat.TRANSLUCENT
        );
        canvasParams.gravity = Gravity.TOP | Gravity.START;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            canvasParams.layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        }

        int menuFlags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN;

        WindowManager.LayoutParams menuParams = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                layoutType,
                menuFlags,
                PixelFormat.TRANSLUCENT
        );
        menuParams.gravity = Gravity.TOP | Gravity.START;
        float density = captureDpi / 160f;
        int marginPx = Math.round(12f * density);
        int bubbleSizePx = Math.round(54f * density);
        menuParams.x = Math.max(marginPx, captureWidth - bubbleSizePx - marginPx);
        menuParams.y = Math.max(marginPx, (int) (captureHeight * 0.08f));

        OverlayView canvasView = new OverlayView(this);
        canvasView.setAimConfig(aimConfig);
        canvasView.setCalibration(solver.getCalibration());

        FloatingModMenuView menuView = new FloatingModMenuView(
                this,
                windowManager,
                menuParams,
                aimConfig,
                new FloatingModMenuView.Listener() {
                    @Override
                    public void onFeatureToggle(String feature, boolean enabled) {
                        aimConfig.setFeature(feature, enabled);
                        if ("auto_aim".equals(feature) && !enabled) {
                            solver.clearState();
                            if (overlayView != null) {
                                overlayView.updateSegments(Collections.emptyList());
                            }
                        }
                        if ("ball_detection".equals(feature) && !enabled) {
                            if (overlayView != null) {
                                overlayView.updateBallMarkers(Collections.emptyList());
                            }
                        }
                        if (overlayView != null) {
                            overlayView.postInvalidateOnAnimation();
                        }
                    }

                    @Override
                    public void onCycleBounces(int newBounces) {
                        aimConfig.maxBounces = newBounces;
                        applyCalibrationChange(solver.getCalibration().withMaxBounces(newBounces));
                    }

                    @Override
                    public void onCycleChainDepth(int newDepth) {
                        aimConfig.maxChainDepth = newDepth;
                    }

                    @Override
                    public void onResetCalibration() {
                        TableCalibration reset = TableCalibration
                                .fromScreenSize(captureWidth, captureHeight)
                                .withMaxBounces(aimConfig.maxBounces);
                        solver.requestImmediateRefine();
                        applyCalibrationChange(reset);
                        aimConfig.showCalibrationBox = true;
                        if (overlayView != null) {
                            overlayView.postInvalidateOnAnimation();
                        }
                    }

                    @Override
                    public void onStopService() {
                        stopSelfCleanly();
                    }
                }
        );

        try {
            windowManager.addView(canvasView, canvasParams);
            overlayView = canvasView;
            windowManager.addView(menuView, menuParams);
            modMenuView = menuView;
            return true;
        } catch (RuntimeException ex) {
            removeOverlayViews();
            return false;
        }
    }

    private boolean startProjection(int resultCode, Intent resultData) {
        if (projectionManager == null) {
            return false;
        }

        if (captureThread == null || !captureThread.isAlive()) {
            captureThread = new HandlerThread("ScreenCaptureThread");
            captureThread.start();
            captureHandler = new Handler(captureThread.getLooper());
        }

        mediaProjection = projectionManager.getMediaProjection(resultCode, resultData);
        if (mediaProjection == null) {
            return false;
        }

        projectionCallback = new MediaProjection.Callback() {
            @Override
            public void onStop() {
                mainHandler.post(() -> stopSelfCleanly());
            }
        };
        mediaProjection.registerCallback(projectionCallback, mainHandler);

        imageReader = ImageReader.newInstance(
                captureWidth,
                captureHeight,
                PixelFormat.RGBA_8888,
                2
        );
        imageReader.setOnImageAvailableListener(this::onImageAvailable, captureHandler);

        try {
            virtualDisplay = mediaProjection.createVirtualDisplay(
                    "PoolOverlayDisplay",
                    captureWidth,
                    captureHeight,
                    captureDpi,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                    imageReader.getSurface(),
                    null,
                    captureHandler
            );
            return virtualDisplay != null;
        } catch (RuntimeException ex) {
            releaseVirtualDisplayAndReader();
            return false;
        }
    }

    private void onImageAvailable(ImageReader reader) {
        if (!running.get() || reader == null) {
            return;
        }

        long now = System.currentTimeMillis();
        if (now - lastProcessedMs < MIN_FRAME_INTERVAL_MS) {
            try {
                Image stale = reader.acquireLatestImage();
                if (stale != null) stale.close();
            } catch (RuntimeException ignored) {
            }
            return;
        }

        if (!processingFrame.compareAndSet(false, true)) {
            try {
                Image busyFrame = reader.acquireLatestImage();
                if (busyFrame != null) busyFrame.close();
            } catch (RuntimeException ignored) {
            }
            return;
        }

        lastProcessedMs = now;
        Bitmap frameBitmap = null;
        try (Image image = reader.acquireLatestImage()) {
            if (image == null || image.getWidth() <= 0 || image.getHeight() <= 0) {
                return;
            }
            if (!aimConfig.autoAim && !aimConfig.ballDetection) {
                mainHandler.post(() -> {
                    if (running.get() && overlayView != null) {
                        overlayView.updateSegments(Collections.emptyList());
                        overlayView.updateBallMarkers(Collections.emptyList());
                    }
                });
                return;
            }

            frameBitmap = imageToBitmap(image);
            if (frameBitmap == null) {
                return;
            }

            final int viewW = overlayView != null && overlayView.getWidth() > 0 ? overlayView.getWidth() : captureWidth;
            final int viewH = overlayView != null && overlayView.getHeight() > 0 ? overlayView.getHeight() : captureHeight;
            final List<TrajectorySegment> computed = aimConfig.autoAim
                    ? solver.solve(frameBitmap, viewW, viewH)
                    : Collections.emptyList();
            final List<BallMarker> markers = aimConfig.ballDetection
                    ? solver.getDetectedMarkers()
                    : Collections.emptyList();

            final String scanSummary = aimConfig.scanLineTest
                    ? solver.getLastScanSummary()
                    : null;
            final VisionGeometryTrajectorySolver.WhiteLineContact contactInfo =
                    solver.getLastWhiteLineContact();
            final VisionGeometryTrajectorySolver.AutoTargetSolution autoSol =
                    solver.getLastAutoTarget();
            mainHandler.post(() -> {
                if (running.get() && overlayView != null) {
                    overlayView.setScanStatus(scanSummary);
                    overlayView.setWhiteLineContact(contactInfo);
                    overlayView.setAutoTarget(autoSol);
                    overlayView.updateSegments(computed);
                    overlayView.updateBallMarkers(markers);
                }
            });
        } catch (RuntimeException ignored) {
        } finally {
            if (frameBitmap != null && !frameBitmap.isRecycled()) {
                frameBitmap.recycle();
            }
            processingFrame.set(false);
        }
    }

    private static Bitmap imageToBitmap(Image image) {
        Image.Plane[] planes = image.getPlanes();
        if (planes == null || planes.length == 0) {
            return null;
        }
        Image.Plane plane = planes[0];
        ByteBuffer buffer = plane.getBuffer();
        if (buffer == null) {
            return null;
        }

        int width = image.getWidth();
        int height = image.getHeight();
        int pixelStride = plane.getPixelStride();
        int rowStride = plane.getRowStride();
        if (pixelStride <= 0 || rowStride < width * pixelStride) {
            return null;
        }

        int rowPadding = rowStride - pixelStride * width;
        Bitmap rawBitmap = Bitmap.createBitmap(
                width + rowPadding / pixelStride,
                height,
                Bitmap.Config.ARGB_8888
        );
        buffer.rewind();
        rawBitmap.copyPixelsFromBuffer(buffer);

        if (rowPadding == 0) {
            return rawBitmap;
        }
        Bitmap cropped = Bitmap.createBitmap(rawBitmap, 0, 0, width, height);
        rawBitmap.recycle();
        return cropped;
    }

    private void startForegroundNotification() {
        Notification.Builder builder = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? new Notification.Builder(this, CHANNEL_ID)
                : new Notification.Builder(this);

        Notification notification = builder
                .setContentTitle("Pool Overlay v40")
                .setContentText("8 Ball Pool live aim & next-ball predictor active")
                .setSmallIcon(android.R.drawable.ic_menu_view)
                .setOngoing(true)
                .build();

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            );
        } else {
            startForeground(NOTIFICATION_ID, notification);
        }
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationManager manager = getSystemService(NotificationManager.class);
            if (manager != null) {
                NotificationChannel channel = new NotificationChannel(
                        CHANNEL_ID,
                        "Pool Overlay Service",
                        NotificationManager.IMPORTANCE_LOW
                );
                manager.createNotificationChannel(channel);
            }
        }
    }

    private void removeOverlayViews() {
        final View canvasToRemove = overlayView;
        final View menuToRemove = modMenuView;
        overlayView = null;
        modMenuView = null;
        if (windowManager == null) {
            return;
        }
        Runnable removeRunnable = () -> {
            if (menuToRemove != null) {
                try {
                    windowManager.removeViewImmediate(menuToRemove);
                } catch (RuntimeException ignored) {
                }
            }
            if (canvasToRemove != null) {
                try {
                    windowManager.removeViewImmediate(canvasToRemove);
                } catch (RuntimeException ignored) {
                }
            }
        };
        if (Looper.myLooper() == Looper.getMainLooper()) {
            removeRunnable.run();
        } else {
            mainHandler.post(removeRunnable);
        }
    }

    private void releaseVirtualDisplayAndReader() {
        if (virtualDisplay != null) {
            try {
                virtualDisplay.release();
            } catch (RuntimeException ignored) {
            }
            virtualDisplay = null;
        }
        if (imageReader != null) {
            try {
                imageReader.setOnImageAvailableListener(null, null);
                imageReader.close();
            } catch (RuntimeException ignored) {
            }
            imageReader = null;
        }
    }

    private void stopCaptureAndOverlay() {
        running.set(false);
        releaseVirtualDisplayAndReader();

        if (mediaProjection != null) {
            if (projectionCallback != null) {
                try {
                    mediaProjection.unregisterCallback(projectionCallback);
                } catch (RuntimeException ignored) {
                }
                projectionCallback = null;
            }
            try {
                mediaProjection.stop();
            } catch (RuntimeException ignored) {
            }
            mediaProjection = null;
        }
        if (captureThread != null) {
            captureThread.quitSafely();
            try {
                captureThread.join(1000L);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
            captureThread = null;
            captureHandler = null;
        }

        removeOverlayViews();
    }

    private void stopSelfCleanly() {
        stopCaptureAndOverlay();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            try {
                stopForeground(STOP_FOREGROUND_REMOVE);
            } catch (RuntimeException ignored) {
            }
        } else {
            stopForegroundCompat();
        }
        stopSelf();
    }

    @SuppressWarnings("deprecation")
    private void stopForegroundCompat() {
        try {
            stopForeground(true);
        } catch (RuntimeException ignored) {
        }
    }

    @Override
    public void onDestroy() {
        stopCaptureAndOverlay();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
