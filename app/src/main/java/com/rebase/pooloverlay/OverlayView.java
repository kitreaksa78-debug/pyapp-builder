package com.rebase.pooloverlay;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Pass-through overlay canvas: draws trajectory lines ONLY when in landscape game view
 * (w > h) and segments exist; draws 4-corner rail box scaled dynamically to the user's screen.
 */
public final class OverlayView extends View {
    private final Paint linePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pointPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint boundsPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path railPath = new Path();

    private volatile List<TrajectorySegment> segments = Collections.emptyList();
    private volatile boolean linesEnabled = true;
    private volatile boolean showTableBounds = false;
    private volatile TableCalibration calibration = TableCalibration.fourCornerPreset();

    public OverlayView(Context context) {
        super(context);

        linePaint.setStyle(Paint.Style.STROKE);
        linePaint.setStrokeCap(Paint.Cap.ROUND);

        pointPaint.setStyle(Paint.Style.FILL);

        boundsPaint.setColor(Color.argb(235, 255, 64, 129));
        boundsPaint.setStrokeWidth(3.5f);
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
        // Only draw 8 Ball Pool table overlay in landscape mode (w > h).
        if (w <= 0 || h <= 0 || w <= h) {
            return;
        }

        TableCalibration cal = this.calibration;
        if (showTableBounds && cal != null && cal.isValid()) {
            TableCalibration fitted = cal.fittedToScreen(w, h);
            float sx = w / fitted.referenceWidth;
            float sy = h / fitted.referenceHeight;
            railPath.reset();
            railPath.moveTo(fitted.p1x * sx, fitted.p1y * sy);
            railPath.lineTo(fitted.p4x * sx, fitted.p4y * sy);
            railPath.lineTo(fitted.p3x * sx, fitted.p3y * sy);
            railPath.lineTo(fitted.p2x * sx, fitted.p2y * sy);
            railPath.close();
            canvas.drawPath(railPath, boundsPaint);
        }

        if (!linesEnabled) {
            return;
        }

        List<TrajectorySegment> snapshot = segments;
        for (int i = 0; i < snapshot.size(); i++) {
            TrajectorySegment seg = snapshot.get(i);
            if (seg != null && seg.isValid(w, h)) {
                int color = seg.colorArgb != 0 ? seg.colorArgb : Color.argb(245, 255, 255, 255);
                linePaint.setColor(color);
                if (seg.kind == TrajectorySegment.Kind.CUSHION_REFLECTION) {
                    linePaint.setStrokeWidth(5f);
                    linePaint.setPathEffect(new DashPathEffect(new float[]{14f, 10f}, 0f));
                } else if (seg.kind == TrajectorySegment.Kind.OBJECT_BALL_PATH) {
                    linePaint.setStrokeWidth(5.5f);
                    linePaint.setPathEffect(new DashPathEffect(new float[]{14f, 10f}, 0f));
                } else {
                    linePaint.setStrokeWidth(5.5f);
                    linePaint.setPathEffect(null);
                }

                pointPaint.setColor(color);
                canvas.drawLine(seg.startX, seg.startY, seg.endX, seg.endY, linePaint);
                canvas.drawCircle(seg.startX, seg.startY, 7f, pointPaint);
                canvas.drawCircle(seg.endX, seg.endY, 7f, pointPaint);
            }
        }
    }
}
