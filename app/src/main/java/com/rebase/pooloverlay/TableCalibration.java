package com.rebase.pooloverlay;

/**
 * Dynamic screen-ratio table geometry derived from scanning the 6 table pockets
 * and felt playfield in real time.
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

    public static TableCalibration honor30Preset() {
        return new TableCalibration(
                0.184f,
                0.205f,
                0.816f,
                0.935f,
                0.0175f,
                2,
                2
        );
    }

    public static TableCalibration uncalibratedDefault() {
        return honor30Preset();
    }

    public TableCalibration withMaxBounces(int bounces) {
        int clamped = Math.max(0, Math.min(4, bounces));
        return new TableCalibration(leftRatio, topRatio, rightRatio, bottomRatio, ballRadiusRatio, clamped, scanStridePx);
    }

    public TableCalibration withBounds(float l, float t, float r, float b) {
        return new TableCalibration(l, t, r, b, ballRadiusRatio, maxBounces, scanStridePx);
    }

    public boolean isValid() {
        return Float.isFinite(leftRatio)
                && Float.isFinite(topRatio)
                && Float.isFinite(rightRatio)
                && Float.isFinite(bottomRatio)
                && Float.isFinite(ballRadiusRatio)
                && leftRatio >= 0.0f && rightRatio <= 1.0f && (rightRatio - leftRatio) > 0.25f
                && topRatio >= 0.0f && bottomRatio <= 1.0f && (bottomRatio - topRatio) > 0.25f
                && ballRadiusRatio > 0.003f && ballRadiusRatio < 0.08f
                && maxBounces >= 0 && maxBounces <= 6
                && scanStridePx >= 1 && scanStridePx <= 16;
    }
}
