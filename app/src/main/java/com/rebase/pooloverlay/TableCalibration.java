package com.rebase.pooloverlay;

import android.content.Context;
import android.content.SharedPreferences;

public final class TableCalibration {
    private static final String PREFS_NAME = "pool_overlay_device_cal_v32";
    private static final String KEY_SAVED = "saved_for_device";
    private static final String KEY_LOCKED = "table_locked";
    private static final String KEY_REF_W = "ref_w";
    private static final String KEY_REF_H = "ref_h";
    private static final String KEY_P1X = "p1x";
    private static final String KEY_P1Y = "p1y";
    private static final String KEY_P2X = "p2x";
    private static final String KEY_P2Y = "p2y";
    private static final String KEY_P3X = "p3x";
    private static final String KEY_P3Y = "p3y";
    private static final String KEY_P4X = "p4x";
    private static final String KEY_P4Y = "p4y";
    private static final String KEY_RADIUS_RATIO = "ball_radius_ratio";
    private static final String KEY_MAX_BOUNCES = "max_bounces";
    private static final String KEY_STRIDE = "scan_stride";

    public final float p1x;
    public final float p1y;
    public final float p2x;
    public final float p2y;
    public final float p3x;
    public final float p3y;
    public final float p4x;
    public final float p4y;
    public final float referenceWidth;
    public final float referenceHeight;
    public final float ballRadiusRatio;
    public final int maxBounces;
    public final int scanStridePx;
    public final boolean locked;

    public TableCalibration(
            float p1x, float p1y,
            float p2x, float p2y,
            float p3x, float p3y,
            float p4x, float p4y,
            float referenceWidth,
            float referenceHeight,
            float ballRadiusRatio,
            int maxBounces,
            int scanStridePx) {
        this(
                p1x, p1y, p2x, p2y, p3x, p3y, p4x, p4y,
                referenceWidth, referenceHeight, ballRadiusRatio, maxBounces, scanStridePx, false
        );
    }

    public TableCalibration(
            float p1x, float p1y,
            float p2x, float p2y,
            float p3x, float p3y,
            float p4x, float p4y,
            float referenceWidth,
            float referenceHeight,
            float ballRadiusRatio,
            int maxBounces,
            int scanStridePx,
            boolean locked) {
        this.p1x = p1x;
        this.p1y = p1y;
        this.p2x = p2x;
        this.p2y = p2y;
        this.p3x = p3x;
        this.p3y = p3y;
        this.p4x = p4x;
        this.p4y = p4y;
        this.referenceWidth = referenceWidth;
        this.referenceHeight = referenceHeight;
        this.ballRadiusRatio = ballRadiusRatio;
        this.maxBounces = maxBounces;
        this.scanStridePx = scanStridePx;
        this.locked = locked;
    }

    public static TableCalibration fourCornerPreset() {
        return fromScreenSize(1600f, 820f);
    }

    public static TableCalibration fromScreenSize(float screenW, float screenH) {
        float w = Math.max(320f, screenW);
        float h = Math.max(240f, screenH);
        if (w < h) {
            float tmp = w;
            w = h;
            h = tmp;
        }
        float left = w * 0.182f;
        float right = w * 0.852f;
        float top = h * 0.146f;
        float bottom = h * 0.858f;
        float taperX = w * 0.005f;
        float tiltY = h * 0.004f;

        return new TableCalibration(
                left + taperX, top + tiltY,
                left, bottom,
                right, bottom + tiltY,
                right + taperX, top,
                w, h,
                0.0155f,
                2,
                2,
                false
        );
    }

    public TableCalibration fittedToScreen(float screenW, float screenH) {
        float w = Math.max(320f, screenW);
        float h = Math.max(240f, screenH);
        if (w < h) {
            float tmp = w;
            w = h;
            h = tmp;
        }
        if (Math.abs(referenceWidth - w) < 2f && Math.abs(referenceHeight - h) < 2f) {
            return this;
        }
        float sx = w / Math.max(1f, referenceWidth);
        float sy = h / Math.max(1f, referenceHeight);
        return new TableCalibration(
                p1x * sx, p1y * sy,
                p2x * sx, p2y * sy,
                p3x * sx, p3y * sy,
                p4x * sx, p4y * sy,
                w, h,
                ballRadiusRatio,
                maxBounces,
                scanStridePx,
                locked
        );
    }

    public TableCalibration withCorners(
            float nP1x, float nP1y,
            float nP2x, float nP2y,
            float nP3x, float nP3y,
            float nP4x, float nP4y,
            float refW, float refH,
            boolean isLocked) {
        return new TableCalibration(
                nP1x, nP1y,
                nP2x, nP2y,
                nP3x, nP3y,
                nP4x, nP4y,
                refW, refH,
                ballRadiusRatio,
                maxBounces,
                scanStridePx,
                isLocked
        );
    }

    public static TableCalibration loadForDevice(Context context, float screenW, float screenH) {
        TableCalibration fallback = fromScreenSize(screenW, screenH);
        if (context == null) {
            return fallback;
        }
        SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        if (!prefs.getBoolean(KEY_SAVED, false)) {
            return fallback;
        }
        float savedW = prefs.getFloat(KEY_REF_W, screenW);
        float savedH = prefs.getFloat(KEY_REF_H, screenH);
        TableCalibration loaded = new TableCalibration(
                prefs.getFloat(KEY_P1X, fallback.p1x),
                prefs.getFloat(KEY_P1Y, fallback.p1y),
                prefs.getFloat(KEY_P2X, fallback.p2x),
                prefs.getFloat(KEY_P2Y, fallback.p2y),
                prefs.getFloat(KEY_P3X, fallback.p3x),
                prefs.getFloat(KEY_P3Y, fallback.p3y),
                prefs.getFloat(KEY_P4X, fallback.p4x),
                prefs.getFloat(KEY_P4Y, fallback.p4y),
                savedW,
                savedH,
                prefs.getFloat(KEY_RADIUS_RATIO, 0.0155f),
                prefs.getInt(KEY_MAX_BOUNCES, 2),
                prefs.getInt(KEY_STRIDE, 2),
                prefs.getBoolean(KEY_LOCKED, false)
        );
        if (!loaded.isValid()) {
            return fallback;
        }
        return loaded.fittedToScreen(screenW, screenH);
    }

    public static void saveForDevice(Context context, TableCalibration cal) {
        if (context == null || cal == null || !cal.isValid()) {
            return;
        }
        SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        prefs.edit()
                .putBoolean(KEY_SAVED, true)
                .putBoolean(KEY_LOCKED, cal.locked)
                .putFloat(KEY_REF_W, cal.referenceWidth)
                .putFloat(KEY_REF_H, cal.referenceHeight)
                .putFloat(KEY_P1X, cal.p1x)
                .putFloat(KEY_P1Y, cal.p1y)
                .putFloat(KEY_P2X, cal.p2x)
                .putFloat(KEY_P2Y, cal.p2y)
                .putFloat(KEY_P3X, cal.p3x)
                .putFloat(KEY_P3Y, cal.p3y)
                .putFloat(KEY_P4X, cal.p4x)
                .putFloat(KEY_P4Y, cal.p4y)
                .putFloat(KEY_RADIUS_RATIO, cal.ballRadiusRatio)
                .putInt(KEY_MAX_BOUNCES, cal.maxBounces)
                .putInt(KEY_STRIDE, cal.scanStridePx)
                .apply();
    }

    public TableCalibration withMaxBounces(int bounces) {
        int clamped = Math.max(0, Math.min(4, bounces));
        return new TableCalibration(
                p1x, p1y,
                p2x, p2y,
                p3x, p3y,
                p4x, p4y,
                referenceWidth, referenceHeight,
                ballRadiusRatio, clamped, scanStridePx, locked
        );
    }

    public float minX(float scaleX) {
        return Math.min(p1x, p2x) * scaleX;
    }

    public float maxX(float scaleX) {
        return Math.max(p3x, p4x) * scaleX;
    }

    public float minY(float scaleY) {
        return Math.min(p1y, p4y) * scaleY;
    }

    public float maxY(float scaleY) {
        return Math.max(p2y, p3y) * scaleY;
    }

    public float avgWidthPx(float scaleX) {
        float topW = (p4x - p1x) * scaleX;
        float botW = (p3x - p2x) * scaleX;
        return (topW + botW) * 0.5f;
    }

    public boolean isValid() {
        return Float.isFinite(p1x) && Float.isFinite(p1y)
                && Float.isFinite(p2x) && Float.isFinite(p2y)
                && Float.isFinite(p3x) && Float.isFinite(p3y)
                && Float.isFinite(p4x) && Float.isFinite(p4y)
                && referenceWidth > 100f && referenceHeight > 100f
                && avgWidthPx(1f) > 120f
                && (maxY(1f) - minY(1f)) > 90f
                && ballRadiusRatio > 0.003f && ballRadiusRatio < 0.08f
                && maxBounces >= 0 && maxBounces <= 6
                && scanStridePx >= 1 && scanStridePx <= 16;
    }
}
