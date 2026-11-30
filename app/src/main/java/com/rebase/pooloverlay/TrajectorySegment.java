package com.rebase.pooloverlay;

import android.graphics.Color;

public final class TrajectorySegment {
    public enum Kind {
        PRIMARY_AIM,
        CUSHION_REFLECTION,
        OBJECT_BALL_PATH,
        TARGET_CONTACT,
        POCKET_GUIDE
    }

    public final float startX;
    public final float startY;
    public final float endX;
    public final float endY;
    public final Kind kind;
    public final int colorArgb;

    public TrajectorySegment(float startX, float startY, float endX, float endY) {
        this(startX, startY, endX, endY, Kind.PRIMARY_AIM, Color.argb(245, 255, 255, 255));
    }

    public TrajectorySegment(float startX, float startY, float endX, float endY, Kind kind) {
        this(
                startX,
                startY,
                endX,
                endY,
                kind,
                kind == Kind.CUSHION_REFLECTION
                        ? Color.argb(240, 0, 210, 255)
                        : (kind == Kind.OBJECT_BALL_PATH
                                ? Color.argb(245, 255, 165, 0)
                                : (kind == Kind.POCKET_GUIDE
                                        ? Color.argb(245, 0, 255, 145)
                                        : Color.argb(245, 255, 255, 255)))
        );
    }

    public TrajectorySegment(float startX, float startY, float endX, float endY, Kind kind, int colorArgb) {
        this.startX = startX;
        this.startY = startY;
        this.endX = endX;
        this.endY = endY;
        this.kind = kind == null ? Kind.PRIMARY_AIM : kind;
        this.colorArgb = colorArgb;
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
