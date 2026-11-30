package com.rebase.pooloverlay;

/** Screen-space label for a detected numbered pool ball. */
public final class BallMarker {
    public final float x;
    public final float y;
    public final float radius;
    public final int number;
    public final int colorArgb;
    public final boolean isStripe;

    public BallMarker(float x, float y, float radius, int number, int colorArgb) {
        this(x, y, radius, number, colorArgb, number >= 9 && number <= 15);
    }

    public BallMarker(float x, float y, float radius, int number, int colorArgb, boolean isStripe) {
        this.x = x;
        this.y = y;
        this.radius = radius;
        this.number = number;
        this.colorArgb = colorArgb;
        this.isStripe = isStripe;
    }
}
