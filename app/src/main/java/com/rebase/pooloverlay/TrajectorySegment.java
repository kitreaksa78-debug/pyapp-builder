package com.rebase.pooloverlay;

public final class TrajectorySegment {
    public enum Kind {
        PRIMARY_AIM,
        CUSHION_REFLECTION,
        OBJECT_BALL_PATH
    }

    public final float startX;
    public final float startY;
    public final float endX;
    public final float endY;
    public final Kind kind;

    public TrajectorySegment(float startX, float startY, float endX, float endY) {
        this(startX, startY, endX, endY, Kind.PRIMARY_AIM);
    }

    public TrajectorySegment(float startX, float startY, float endX, float endY, Kind kind) {
        this.startX = startX;
        this.startY = startY;
        this.endX = endX;
        this.endY = endY;
        this.kind = kind == null ? Kind.PRIMARY_AIM : kind;
    }

    public boolean isValid(int width, int height) {
        return Float.isFinite(startX)
                && Float.isFinite(startY)
                && Float.isFinite(endX)
                && Float.isFinite(endY)
                && width > 0
                && height > 0
                && startX >= -width && startX <= width * 2f
                && startY >= -height && startY <= height * 2f
                && endX >= -width && endX <= width * 2f
                && endY >= -height && endY <= height * 2f;
    }
}
