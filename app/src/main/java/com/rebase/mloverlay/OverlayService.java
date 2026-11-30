package com.rebase.mloverlay;

import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.PixelFormat;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.WindowManager;
import androidx.core.app.NotificationCompat;

public final class OverlayService extends Service {
    public static final String ACTION_START = "com.rebase.mloverlay.START";
    public static final String ACTION_STOP = "com.rebase.mloverlay.STOP";
    public static final String EXTRA_RESULT_CODE = "result_code";
    public static final String EXTRA_RESULT_DATA = "result_data";
    private static final String CHANNEL_ID = "ml_overlay_channel";

    private WindowManager windowManager;
    private FloatingMenuView menuView;
    private OverlayCanvasView canvasView;
    private MediaProjection mediaProjection;
    private final ModState modState = new ModState();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            if (canvasView != null && canvasView.isAttachedToWindow()) {
                canvasView.invalidate();
            }
            mainHandler.postDelayed(this, 1000L);
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        windowManager = (WindowManager) getSystemService(WINDOW_SERVICE);
        modState.matchStartElapsedMs = SystemClock.elapsedRealtime();
        createChannel();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            stopSelf();
            return START_NOT_STICKY;
        }

        Notification notif = new NotificationCompat.Builder(this, CHANNEL_ID)
                .setContentTitle("ML Overlay Helper")
                .setContentText("Floating overlay active")
                .setSmallIcon(android.R.drawable.ic_menu_compass)
                .setOngoing(true)
                .build();

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(101, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
        } else {
            startForeground(101, notif);
        }

        if (intent != null && ACTION_START.equals(intent.getAction())) {
            int code = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED);
            Intent data = intent.getParcelableExtra(EXTRA_RESULT_DATA);
            if (code == Activity.RESULT_OK && data != null) {
                MediaProjectionManager mpm = (MediaProjectionManager) getSystemService(MEDIA_PROJECTION_SERVICE);
                if (mpm != null && mediaProjection == null) {
                    mediaProjection = mpm.getMediaProjection(code, data);
                }
            }
        }

        attachOverlays();
        mainHandler.removeCallbacks(ticker);
        mainHandler.post(ticker);
        return START_STICKY;
    }

    private void attachOverlays() {
        if (windowManager == null) return;
        int type = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;

        if (canvasView == null) {
            canvasView = new OverlayCanvasView(this, modState);
            WindowManager.LayoutParams cp = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.MATCH_PARENT,
                    type,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    PixelFormat.TRANSLUCENT
            );
            cp.gravity = Gravity.TOP | Gravity.START;
            try {
                windowManager.addView(canvasView, cp);
            } catch (RuntimeException ignored) {
            }
        }

        if (menuView == null) {
            WindowManager.LayoutParams mp = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    type,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    PixelFormat.TRANSLUCENT
            );
            mp.gravity = Gravity.TOP | Gravity.START;
            mp.x = 60;
            mp.y = 140;
            menuView = new FloatingMenuView(this, windowManager, mp, modState, this::stopSelf);
            try {
                windowManager.addView(menuView, mp);
            } catch (RuntimeException ignored) {
            }
        }
    }

    private void createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel ch = new NotificationChannel(
                    CHANNEL_ID, "ML Overlay Service", NotificationManager.IMPORTANCE_LOW);
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null) nm.createNotificationChannel(ch);
        }
    }

    @Override
    public void onDestroy() {
        mainHandler.removeCallbacks(ticker);
        if (windowManager != null) {
            if (menuView != null) {
                try { windowManager.removeView(menuView); } catch (RuntimeException ignored) {}
                menuView = null;
            }
            if (canvasView != null) {
                try { windowManager.removeView(canvasView); } catch (RuntimeException ignored) {}
                canvasView = null;
            }
        }
        if (mediaProjection != null) {
            try { mediaProjection.stop(); } catch (RuntimeException ignored) {}
            mediaProjection = null;
        }
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
