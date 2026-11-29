package com.rebase.pooloverlay;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.view.View;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Pass-through overlay canvas rendering trajectory lines and optional table bounds debug box.
 * Lines remain active automatically regardless of whether the floating mod menu is opened or closed.
 */
public final class OverlayView extends View {
    private final Paint primaryPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint reflectionPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint targetBallPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pointPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint boundsPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private volatile List<TrajectorySegment> segments = Collections.emptyList();
    private volatile boolean linesEnabled = true;
    private volatile boolean showTableBounds = false;
    private volatile TableCalibration calibration = TableCalibration.honor30Preset();

    public OverlayView(Context context) {
        super(context);

        primaryPaint.setColor(Color.argb(235, 0, 255, 136));
        primaryPaint.setStrokeWidth(5f);
        primaryPaint.setStyle(Paint.Style.STROKE);
        primaryPaint.setStrokeCap(Paint.Cap.ROUND);

        reflectionPaint.setColor(Color.argb(230, 0, 210, 255));
        reflectionPaint.setStrokeWidth(4.5f);
        reflectionPaint.setStyle(Paint.Style.STROKE);
        reflectionPaint.setStrokeCap(Paint.Cap.ROUND);
        reflectionPaint.setPathEffect(new DashPathEffect(new float[]{16f, 10f}, 0f));

        targetBallPaint.setColor(Color.argb(240, 255, 165, 0));
        targetBallPaint.setStrokeWidth(5f);
        targetBallPaint.setStyle(Paint.Style.STROKE);
        targetBallPaint.setStrokeCap(Paint.Cap.ROUND);

        pointPaint.setColor(Color.argb(245, 255, 235, 80));
        pointPaint.setStyle(Paint.Style.FILL);

        boundsPaint.setColor(Color.argb(220, 255, 64, 129));
        boundsPaint.setStrokeWidth(3f);
        boundsPaint.setStyle(Paint.Style.STROKE);
        boundsPaint.setPathEffect(new DashPathEffect(new float[]{12f, 8f}, 0f));
    }

    public void setLinesEnabled(boolean enabled) {
        this.linesEnabled = enabled;
        postInvalidateOnAnimation();
    }

    public void setShowTableBounds(boolean show) {
        this.showTableBounds = show;
        postInvalidateOnAnimation();
    }

    public void setCalibration(TableCalibration cal) {
        if (cal != null && cal.isValid()) {
            this.calibration = cal;
            postInvalidateOnAnimation();
        }
    }

    public void updateSegments(List<TrajectorySegment> newSegments) {
        if (newSegments == null || newSegments.isEmpty()) {
            segments = Collections.emptyList();
        } else {
            segments = Collections.unmodifiableList(new ArrayList<>(newSegments));
        }
        postInvalidateOnAnimation();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) {
            return;
        }

        TableCalibration cal = this.calibration;
        if (showTableBounds && cal != null && cal.isValid()) {
            boolean portrait = h > w;
            float l = (portrait ? cal.topRatio : cal.leftRatio) * w;
            float t = (portrait ? cal.leftRatio : cal.topRatio) * h;
            float r = (portrait ? cal.bottomRatio : cal.rightRatio) * w;
            float b = (portrait ? cal.rightRatio : cal.bottomRatio) * h;
            canvas.drawRect(l, t, r, b, boundsPaint);
        }

        if (!linesEnabled) {
            return;
        }

        List<TrajectorySegment> snapshot = segments;
        for (int i = 0; i < snapshot.size(); i++) {
            TrajectorySegment seg = snapshot.get(i);
            if (seg != null && seg.isValid(w, h)) {
                Paint p;
                switch (seg.kind) {
                    case CUSHION_REFLECTION:
                        p = reflectionPaint;
                        break;
                    case OBJECT_BALL_PATH:
                        p = targetBallPaint;
                        break;
                    case PRIMARY_AIM:
                    default:
                        p = primaryPaint;
                        break;
                }
                canvas.drawLine(seg.startX, seg.startY, seg.endX, seg.endY, p);
                canvas.drawCircle(seg.startX, seg.startY, 6f, pointPaint);
                canvas.drawCircle(seg.endX, seg.endY, 6f, pointPaint);
            }
        }
    }
}
