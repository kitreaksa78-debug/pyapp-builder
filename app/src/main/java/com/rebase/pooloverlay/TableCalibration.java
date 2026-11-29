package com.rebase.pooloverlay;

/**
 * Manual user-adjustable playfield bounds [0.0, 1.0] (zoom in/out, stretch width/height, drag box)
 * with zero automatic 6-pocket scanning.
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

    /**
     * Zooms in (shrinks margin -> larger box) or zooms out (expands margin -> smaller box)
     * uniformly around the table center. deltaZoom > 0 zooms in (larger table box), < 0 zooms out.
     */
    public TableCalibration zoomTable(float deltaZoom) {
        float cx = (leftRatio + rightRatio) * 0.5f;
        float cy = (topRatio + bottomRatio) * 0.5f;
        float halfW = Math.max(0.14f, Math.min(0.48f, (rightRatio - leftRatio) * 0.5f + deltaZoom));
        float halfH = Math.max(0.14f, Math.min(0.46f, (bottomRatio - topRatio) * 0.5f + deltaZoom * 0.75f));

        float l = Math.max(0.01f, Math.min(0.45f, cx - halfW));
        float r = Math.max(0.55f, Math.min(0.99f, cx + halfW));
        float t = Math.max(0.01f, Math.min(0.45f, cy - halfH));
        float b = Math.max(0.55f, Math.min(0.99f, cy + halfH));
        return withBounds(l, t, r, b);
    }

    /**
     * Adjusts table width (longer/shorter horizontally) around horizontal center.
     * deltaWidth > 0 makes wider/longer, < 0 makes narrower/shorter.
     */
    public TableCalibration adjustWidth(float deltaWidth) {
        float cx = (leftRatio + rightRatio) * 0.5f;
        float halfW = Math.max(0.14f, Math.min(0.485f, (rightRatio - leftRatio) * 0.5f + deltaWidth));
        float l = Math.max(0.01f, Math.min(0.45f, cx - halfW));
        float r = Math.max(0.55f, Math.min(0.99f, cx + halfW));
        return withBounds(l, topRatio, r, bottomRatio);
    }

    /**
     * Adjusts table height (taller/shorter vertically) around vertical center.
     * deltaHeight > 0 makes taller, < 0 makes shorter.
     */
    public TableCalibration adjustHeight(float deltaHeight) {
        float cy = (topRatio + bottomRatio) * 0.5f;
        float halfH = Math.max(0.14f, Math.min(0.475f, (bottomRatio - topRatio) * 0.5f + deltaHeight));
        float t = Math.max(0.01f, Math.min(0.45f, cy - halfH));
        float b = Math.max(0.55f, Math.min(0.99f, cy + halfH));
        return withBounds(leftRatio, t, rightRatio, b);
    }

    /**
     * Shifts the manual table box in screen ratio space.
     */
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
