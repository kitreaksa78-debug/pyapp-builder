package com.rebase.pooloverlay;

/**
 * Exact 4-corner rail calibration for 8 Ball Pool:
 * P1 (top-left):     293, 122
 * P2 (bottom-left):  284, 699
 * P3 (bottom-right): 1356, 705
 * P4 (top-right):    1363, 119
 * Width avg: ~1071 px
 */
public final class TableCalibration {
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
    }

    public static TableCalibration fourCornerPreset() {
        return new TableCalibration(
                293f, 122f,
                284f, 699f,
                1356f, 705f,
                1363f, 119f,
                1600f, 820f,
                0.0155f,
                2,
                2
        );
    }

    public static TableCalibration eightBallPreset() {
        return fourCornerPreset();
    }

    public static TableCalibration gameTablePreset() {
        return fourCornerPreset();
    }

    public static TableCalibration honor30Preset() {
        return fourCornerPreset();
    }

    public static TableCalibration uncalibratedDefault() {
        return fourCornerPreset();
    }

    public TableCalibration withMaxBounces(int bounces) {
        int clamped = Math.max(0, Math.min(4, bounces));
        return new TableCalibration(
                p1x, p1y,
                p2x, p2y,
                p3x, p3y,
                p4x, p4y,
                referenceWidth, referenceHeight,
                ballRadiusRatio, clamped, scanStridePx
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
                && avgWidthPx(1f) > 200f
                && (maxY(1f) - minY(1f)) > 150f
                && ballRadiusRatio > 0.003f && ballRadiusRatio < 0.08f
                && maxBounces >= 0 && maxBounces <= 6
                && scanStridePx >= 1 && scanStridePx <= 16;
    }
}
