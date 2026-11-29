package com.rebase.pooloverlay;

/**
 * Table calibration in [0.0, 1.0] normalized screen coordinates (landscape).
 * Initial preset measured from Honor 30 (1600x720 landscape) 8 Ball Pool screenshots;
 * fine-tune live in-game using "Show Table Box (Calibrate)" and W/H buttons if needed.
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

    public TableCalibration withAdjustedBounds(float dLeft, float dTop, float dRight, float dBottom) {
        float nl = clamp(leftRatio + dLeft, 0.02f, 0.45f);
        float nt = clamp(topRatio + dTop, 0.02f, 0.45f);
        float nr = clamp(rightRatio + dRight, 0.55f, 0.98f);
        float nb = clamp(bottomRatio + dBottom, 0.55f, 0.98f);
        return new TableCalibration(nl, nt, nr, nb, ballRadiusRatio, maxBounces, scanStridePx);
    }

    private static float clamp(float v, float min, float max) {
        return Math.max(min, Math.min(max, v));
    }

    public boolean isValid() {
        return Float.isFinite(leftRatio)
                && Float.isFinite(topRatio)
                && Float.isFinite(rightRatio)
                && Float.isFinite(bottomRatio)
                && Float.isFinite(ballRadiusRatio)
                && leftRatio >= 0.0f && rightRatio <= 1.0f && (rightRatio - leftRatio) > 0.2f
                && topRatio >= 0.0f && bottomRatio <= 1.0f && (bottomRatio - topRatio) > 0.2f
                && ballRadiusRatio > 0.003f && ballRadiusRatio < 0.08f
                && maxBounces >= 0 && maxBounces <= 6
                && scanStridePx >= 1 && scanStridePx <= 16;
    }
}
