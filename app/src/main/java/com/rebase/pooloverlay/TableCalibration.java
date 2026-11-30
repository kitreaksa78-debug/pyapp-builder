package com.rebase.pooloverlay;

/**
 * Playfield bounds [0.0, 1.0] calibrated to landscape pool table geometry
 * (horizontal rail span ~1006px, vertical span ~522px, diagonal ~1132px).
 */
public final class TableCalibration {
    public final float leftRatio;
    public final float topRatio;
    public final float rightRatio;
    public final float bottomRatio;
    public final float ballRadiusRatio;
    public final int maxBounces;
    public final int scanStridePx;

    public TableCalibration(
            float leftRatio,
            float topRatio,
            float rightRatio,
            float bottomRatio,
            float ballRadiusRatio,
            int maxBounces,
            int scanStridePx) {
        this.leftRatio = leftRatio;
        this.topRatio = topRatio;
        this.rightRatio = rightRatio;
        this.bottomRatio = bottomRatio;
        this.ballRadiusRatio = ballRadiusRatio;
        this.maxBounces = maxBounces;
        this.scanStridePx = scanStridePx;
    }

    public static TableCalibration gameTablePreset() {
        return new TableCalibration(
                0.224f,
                0.228f,
                0.788f,
                0.892f,
                0.0145f,
                2,
                2
        );
    }

    public static TableCalibration honor30Preset() {
        return gameTablePreset();
    }

    public static TableCalibration uncalibratedDefault() {
        return gameTablePreset();
    }

    public TableCalibration withMaxBounces(int bounces) {
        int clamped = Math.max(0, Math.min(4, bounces));
        return new TableCalibration(leftRatio, topRatio, rightRatio, bottomRatio, ballRadiusRatio, clamped, scanStridePx);
    }

    public TableCalibration withBounds(float l, float t, float r, float b) {
        return new TableCalibration(l, t, r, b, ballRadiusRatio, maxBounces, scanStridePx);
    }

    public TableCalibration zoomTable(float deltaZoom) {
        float cx = (leftRatio + rightRatio) * 0.5f;
        float cy = (topRatio + bottomRatio) * 0.5f;
        float halfW = Math.max(0.14f, Math.min(0.485f, (rightRatio - leftRatio) * 0.5f + deltaZoom));
        float halfH = Math.max(0.14f, Math.min(0.475f, (bottomRatio - topRatio) * 0.5f + deltaZoom * 0.80f));

        float l = Math.max(0.01f, Math.min(0.45f, cx - halfW));
        float r = Math.max(0.55f, Math.min(0.99f, cx + halfW));
        float t = Math.max(0.01f, Math.min(0.45f, cy - halfH));
        float b = Math.max(0.55f, Math.min(0.99f, cy + halfH));
        return withBounds(l, t, r, b);
    }

    public TableCalibration adjustWidth(float deltaWidth) {
        float cx = (leftRatio + rightRatio) * 0.5f;
        float halfW = Math.max(0.14f, Math.min(0.485f, (rightRatio - leftRatio) * 0.5f + deltaWidth));
        float l = Math.max(0.01f, Math.min(0.45f, cx - halfW));
        float r = Math.max(0.55f, Math.min(0.99f, cx + halfW));
        return withBounds(l, topRatio, r, bottomRatio);
    }

    public TableCalibration adjustHeight(float deltaHeight) {
        float cy = (topRatio + bottomRatio) * 0.5f;
        float halfH = Math.max(0.14f, Math.min(0.475f, (bottomRatio - topRatio) * 0.5f + deltaHeight));
        float t = Math.max(0.01f, Math.min(0.45f, cy - halfH));
        float b = Math.max(0.55f, Math.min(0.99f, cy + halfH));
        return withBounds(leftRatio, t, rightRatio, b);
    }

    public TableCalibration shiftBox(float dxRatio, float dyRatio) {
        float w = rightRatio - leftRatio;
        float h = bottomRatio - topRatio;
        float l = leftRatio + dxRatio;
        float r = rightRatio + dxRatio;
        if (l < 0.01f) {
            l = 0.01f;
            r = Math.min(0.99f, l + w);
        } else if (r > 0.99f) {
            r = 0.99f;
            l = Math.max(0.01f, r - w);
        }

        float t = topRatio + dyRatio;
        float b = bottomRatio + dyRatio;
        if (t < 0.01f) {
            t = 0.01f;
            b = Math.min(0.99f, t + h);
        } else if (b > 0.99f) {
            b = 0.99f;
            t = Math.max(0.01f, b - h);
        }
        return withBounds(l, t, r, b);
    }

    public boolean isValid() {
        return Float.isFinite(leftRatio)
                && Float.isFinite(topRatio)
                && Float.isFinite(rightRatio)
                && Float.isFinite(bottomRatio)
                && Float.isFinite(ballRadiusRatio)
                && leftRatio >= 0.0f && rightRatio <= 1.0f && (rightRatio - leftRatio) > 0.20f
                && topRatio >= 0.0f && bottomRatio <= 1.0f && (bottomRatio - topRatio) > 0.20f
                && ballRadiusRatio > 0.003f && ballRadiusRatio < 0.08f
                && maxBounces >= 0 && maxBounces <= 6
                && scanStridePx >= 1 && scanStridePx <= 16;
    }
}
