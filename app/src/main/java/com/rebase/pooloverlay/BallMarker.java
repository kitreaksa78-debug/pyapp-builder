package com.rebase.pooloverlay;

/** Screen-space label for a detected numbered pool ball. */
public final class BallMarker {
    public final float x;
    public final float y;
    public final float radius;
    public final int number;
    public final int colorArgb;
    /** Short visual color code; avoids presenting a guessed ball number as certain. */
    public final String colorCode;

    public BallMarker(float x, float y, float radius, int number, int colorArgb) {
        this.x = x;
        this.y = y;
        this.radius = radius;
        this.number = number;
        this.colorArgb = colorArgb;
        this.colorCode = colorCodeFor(colorArgb);
    }

    private static String colorCodeFor(int color) {
        int r = (color >> 16) & 0xFF;
        int g = (color >> 8) & 0xFF;
        int b = color & 0xFF;
        float[] hsv = new float[3];
        android.graphics.Color.colorToHSV(color, hsv);
        float hue = hsv[0];
        if (hsv[2] < 0.24f || hsv[1] < 0.18f) return "8";
        if (hue < 12f || hue >= 345f) return "R";
        if (hue < 38f) return "O";
        if (hue < 72f) return "Y";
        if (hue < 170f) return "G";
        if (hue < 250f) return "B";
        if (hue < 315f) return "P";
        return "M";
    }
}
