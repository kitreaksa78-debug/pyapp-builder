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
 * Pass-through overlay canvas: draws solid continuous trajectory lines for Primary Aim,
 * Object Ball Path, and Cushion Reflection in landscape game view (w > h).
 */
public final class OverlayView extends View {
    private final Paint linePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pointPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint boundsPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint markerFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint markerTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint markerRingPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint targetRingPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path railPath = new Path();

    private volatile List<TrajectorySegment> segments = Collections.emptyList();
    private volatile List<BallMarker> ballMarkers = Collections.emptyList();
    private volatile boolean linesEnabled = true;
    private volatile boolean showTableBounds = true;
    private volatile boolean ballDetectionEnabled = true;
    private volatile boolean solidStripeEnabled = true;
    private volatile boolean firstContactEnabled = true;
    private volatile boolean objectPathEnabled = true;
    private volatile boolean cushionEnabled = true;
    private volatile boolean longAimEnabled = true;
    private volatile boolean pocketDetectionEnabled = true;
    private volatile TableCalibration calibration = TableCalibration.fourCornerPreset();

    public OverlayView(Context context) {
        super(context);

        linePaint.setStyle(Paint.Style.STROKE);
        linePaint.setStrokeCap(Paint.Cap.ROUND);
        linePaint.setStrokeJoin(Paint.Join.ROUND);

        pointPaint.setStyle(Paint.Style.FILL);
        markerFillPaint.setStyle(Paint.Style.FILL);
        markerRingPaint.setStyle(Paint.Style.STROKE);
        markerRingPaint.setColor(Color.WHITE);
        markerRingPaint.setStrokeWidth(2.2f);
        targetRingPaint.setStyle(Paint.Style.STROKE);
        targetRingPaint.setStrokeWidth(4.2f);
        targetRingPaint.setColor(Color.YELLOW);
        markerTextPaint.setColor(Color.WHITE);
        markerTextPaint.setTextAlign(Paint.Align.CENTER);
        markerTextPaint.setTypeface(android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.BOLD));

        boundsPaint.setColor(Color.argb(235, 255, 64, 129));
        boundsPaint.setStrokeWidth(3.5f);
        boundsPaint.setStyle(Paint.Style.STROKE);
        boundsPaint.setPathEffect(new DashPathEffect(new float[]{12f, 8f}, 0f));

        // Ensure all supported features default to ON immediately upon construction.
        applyAutoDefaults();
    }

    /** Apply all supported MOD features as one unified preset. */
    public void applyAutoDefaults() {
        linesEnabled = true;           // Auto Aim
        longAimEnabled = true;         // Long Aim Line
        ballDetectionEnabled = true;   // Ball Detection 1-15
        solidStripeEnabled = true;     // Solid / Stripe Labels
        firstContactEnabled = true;    // First Contact
        objectPathEnabled = true;      // Object Ball Path
        cushionEnabled = true;         // Cushion Prediction
        pocketDetectionEnabled = true; // Six calibrated pocket markers
        showTableBounds = true;        // 4-Corner Calibration Box
        postInvalidateOnAnimation();
    }

    /** Turn all supported overlay features ON or OFF at once (AUTO ALL). */
    public void setAllFeaturesEnabled(boolean enabled) {
        linesEnabled = enabled;
        longAimEnabled = enabled;
        ballDetectionEnabled = enabled;
        solidStripeEnabled = enabled;
        firstContactEnabled = enabled;
        objectPathEnabled = enabled;
        cushionEnabled = enabled;
        pocketDetectionEnabled = enabled;
        showTableBounds = enabled;
        postInvalidateOnAnimation();
    }

    public void setLinesEnabled(boolean enabled) {
        this.linesEnabled = enabled;
        postInvalidateOnAnimation();
    }

    public void setFeatureEnabled(String feature, boolean enabled) {
        if ("auto_aim".equals(feature)) linesEnabled = enabled;
        else if ("long_aim".equals(feature)) longAimEnabled = enabled;
        else if ("ball_detection".equals(feature)) ballDetectionEnabled = enabled;
        else if ("solid_stripe".equals(feature)) solidStripeEnabled = enabled;
        else if ("first_contact".equals(feature)) firstContactEnabled = enabled;
        else if ("object_path".equals(feature)) objectPathEnabled = enabled;
        else if ("cushion".equals(feature)) cushionEnabled = enabled;
        else if ("pocket".equals(feature)) pocketDetectionEnabled = enabled;
        else if ("calibration_box".equals(feature)) showTableBounds = enabled;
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

    public void updateBallMarkers(List<BallMarker> markers) {
        if (markers == null || markers.isEmpty()) {
            ballMarkers = Collections.emptyList();
        } else {
            ballMarkers = Collections.unmodifiableList(new ArrayList<>(markers));
        }
        postInvalidateOnAnimation();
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

        if (pocketDetectionEnabled && cal != null && cal.isValid()) {
            TableCalibration fitted = cal.fittedToScreen(w, h);
            float sx = w / Math.max(1f, fitted.referenceWidth);
            float sy = h / Math.max(1f, fitted.referenceHeight);
            float left = fitted.minX(sx);
            float right = fitted.maxX(sx);
            float top = fitted.minY(sy);
            float bottom = fitted.maxY(sy);
            float midX = (left + right) * 0.5f;
            float pocketR = Math.max(12f, Math.min(27f, (right - left) * 0.021f));
            float[][] pockets = new float[][] {
                    {left, top}, {midX, top}, {right, top},
                    {left, bottom}, {midX, bottom}, {right, bottom}
            };
            markerFillPaint.setColor(Color.argb(220, 8, 12, 20));
            markerRingPaint.setColor(Color.argb(245, 0, 235, 255));
            markerRingPaint.setStrokeWidth(Math.max(2f, pocketR * 0.12f));
            markerTextPaint.setColor(Color.WHITE);
            markerTextPaint.setTextSize(Math.max(11f, pocketR * 0.92f));
            for (int i = 0; i < pockets.length; i++) {
                float px = pockets[i][0];
                float py = pockets[i][1];
                canvas.drawCircle(px, py, pocketR, markerFillPaint);
                canvas.drawCircle(px, py, pocketR, markerRingPaint);
                Paint.FontMetrics pfm = markerTextPaint.getFontMetrics();
                float baseline = py - (pfm.ascent + pfm.descent) * 0.5f;
                canvas.drawText(String.valueOf(i + 1), px, baseline, markerTextPaint);
            }
        }

        if (ballDetectionEnabled || solidStripeEnabled) {
            markerRingPaint.setColor(Color.WHITE);
            markerRingPaint.setStrokeWidth(2.2f);
            for (BallMarker marker : ballMarkers) {
                if (marker == null) continue;
                float badgeRadius = Math.max(10f, Math.min(17f, marker.radius * 0.72f));
                markerFillPaint.setColor(marker.colorArgb);
                markerTextPaint.setTextSize(badgeRadius * 1.12f);
                float badgeX = marker.x + marker.radius * 0.58f;
                float badgeY = marker.y - marker.radius * 0.58f;
                canvas.drawCircle(badgeX, badgeY, badgeRadius, markerFillPaint);
                canvas.drawCircle(badgeX, badgeY, badgeRadius, markerRingPaint);
                Paint.FontMetrics fm = markerTextPaint.getFontMetrics();
                float baseline = badgeY - (fm.ascent + fm.descent) / 2f;
                String label;
                if (ballDetectionEnabled) {
                    label = String.valueOf(marker.number);
                } else {
                    label = marker.number > 8 ? "ST" : (marker.number == 8 ? "8" : "SO");
                }
                canvas.drawText(label, badgeX, baseline, markerTextPaint);
            }
        }

        if (!linesEnabled) return;

        List<TrajectorySegment> snapshot = segments;
        for (int i = 0; i < snapshot.size(); i++) {
            TrajectorySegment seg = snapshot.get(i);
            if (seg != null && seg.isValid(w, h)) {
                int color = seg.colorArgb != 0 ? seg.colorArgb : Color.argb(245, 255, 255, 255);
                if (seg.kind == TrajectorySegment.Kind.TARGET_CONTACT) {
                    if (!firstContactEnabled) continue;
                    targetRingPaint.setColor(Color.YELLOW);
                    float ringRadius = 18f;
                    for (BallMarker marker : ballMarkers) {
                        if (marker != null && Math.hypot(marker.x - seg.startX, marker.y - seg.startY) < 24f) {
                            ringRadius = Math.max(16f, marker.radius * 1.35f);
                            break;
                        }
                    }
                    canvas.drawCircle(seg.startX, seg.startY, ringRadius, targetRingPaint);
                    continue;
                }
                if (seg.kind == TrajectorySegment.Kind.PRIMARY_AIM && !longAimEnabled) continue;
                if (seg.kind == TrajectorySegment.Kind.OBJECT_BALL_PATH && !objectPathEnabled) continue;
                if (seg.kind == TrajectorySegment.Kind.CUSHION_REFLECTION && !cushionEnabled) continue;

                // Use solid, continuous lines (no DashPathEffect) for Object Ball and Cushion paths
                linePaint.setColor(color);
                linePaint.setPathEffect(null);
                if (seg.kind == TrajectorySegment.Kind.CUSHION_REFLECTION) {
                    linePaint.setStrokeWidth(5.2f);
                } else if (seg.kind == TrajectorySegment.Kind.OBJECT_BALL_PATH) {
                    linePaint.setStrokeWidth(5.8f);
                } else {
                    linePaint.setStrokeWidth(5.8f);
                }

                pointPaint.setColor(color);
                canvas.drawLine(seg.startX, seg.startY, seg.endX, seg.endY, linePaint);
                canvas.drawCircle(seg.startX, seg.startY, 6.5f, pointPaint);
                canvas.drawCircle(seg.endX, seg.endY, 6.5f, pointPaint);
            }
        }
    }
}
