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
 * Pass-through overlay canvas: renders live aim line, ghost impact ring, next-ball chain,
 * pocket-entry alignment lines, and ball badges synchronized with AimConfig.
 */
public final class OverlayView extends View {
    private final Paint linePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pointPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint boundsPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint markerFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint markerTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint markerRingPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint targetRingPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ghostRingPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path railPath = new Path();

    private volatile List<TrajectorySegment> segments = Collections.emptyList();
    private volatile List<BallMarker> ballMarkers = Collections.emptyList();
    private volatile String scanStatusText = "SCAN LIVE: ACTIVE";
    private volatile VisionGeometryTrajectorySolver.WhiteLineContact whiteContact = null;

    public void setWhiteLineContact(VisionGeometryTrajectorySolver.WhiteLineContact contact) {
        this.whiteContact = contact;
        postInvalidateOnAnimation();
    }

    private volatile AimConfig config = new AimConfig();
    private volatile TableCalibration calibration = TableCalibration.fourCornerPreset();

    public OverlayView(Context context) {
        super(context);

        linePaint.setStyle(Paint.Style.STROKE);
        linePaint.setStrokeCap(Paint.Cap.ROUND);

        pointPaint.setStyle(Paint.Style.FILL);
        markerFillPaint.setStyle(Paint.Style.FILL);
        markerRingPaint.setStyle(Paint.Style.STROKE);
        markerRingPaint.setColor(Color.WHITE);
        markerRingPaint.setStrokeWidth(2.2f);

        targetRingPaint.setStyle(Paint.Style.STROKE);
        targetRingPaint.setStrokeWidth(4.2f);
        targetRingPaint.setColor(Color.YELLOW);

        ghostRingPaint.setStyle(Paint.Style.STROKE);
        ghostRingPaint.setStrokeWidth(3.2f);
        ghostRingPaint.setColor(Color.argb(235, 255, 255, 255));
        ghostRingPaint.setPathEffect(new DashPathEffect(new float[]{8f, 6f}, 0f));

        markerTextPaint.setColor(Color.WHITE);
        markerTextPaint.setTextAlign(Paint.Align.CENTER);
        markerTextPaint.setTypeface(android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.BOLD));

        boundsPaint.setColor(Color.argb(235, 255, 64, 129));
        boundsPaint.setStrokeWidth(3.5f);
        boundsPaint.setStyle(Paint.Style.STROKE);
        boundsPaint.setPathEffect(new DashPathEffect(new float[]{12f, 8f}, 0f));
    }

    public void setAimConfig(AimConfig cfg) {
        if (cfg != null) {
            this.config = cfg;
            postInvalidateOnAnimation();
        }
    }

    public void setCalibration(TableCalibration cal) {
        if (cal != null && cal.isValid()) {
            this.calibration = cal;
            postInvalidateOnAnimation();
        }
    }

    public void setScanStatus(String status) {
        this.scanStatusText = status;
        postInvalidateOnAnimation();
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

        AimConfig cfg = this.config;
        TableCalibration cal = this.calibration;

        if (cfg.showCalibrationBox && cal != null && cal.isValid()) {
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

        if (cfg.pocketPrediction && cal != null && cal.isValid()) {
            TableCalibration fitted = cal.fittedToScreen(w, h);
            float sx = w / Math.max(1f, fitted.referenceWidth);
            float sy = h / Math.max(1f, fitted.referenceHeight);
            float left = fitted.minX(sx);
            float right = fitted.maxX(sx);
            float top = fitted.minY(sy);
            float bottom = fitted.maxY(sy);
            float midX = (left + right) * 0.5f;
            float pocketR = Math.max(12f, Math.min(26f, (right - left) * 0.021f));
            float[][] pockets = new float[][]{
                    {left, top}, {midX, top}, {right, top},
                    {left, bottom}, {midX, bottom}, {right, bottom}
            };
            markerFillPaint.setColor(Color.argb(215, 8, 12, 20));
            markerRingPaint.setColor(Color.argb(245, 0, 235, 255));
            markerRingPaint.setStrokeWidth(Math.max(2f, pocketR * 0.12f));
            markerTextPaint.setColor(Color.WHITE);
            markerTextPaint.setTextSize(Math.max(11f, pocketR * 0.90f));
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

        if (cfg.ballDetection) {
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
                String label = cfg.solidStripeLabels
                        ? (marker.number == 8 ? "8" : (marker.isStripe ? "ST" + marker.number : "SO" + marker.number))
                        : String.valueOf(marker.number);
                canvas.drawText(label, badgeX, baseline, markerTextPaint);
            }
        }

        VisionGeometryTrajectorySolver.WhiteLineContact wc = this.whiteContact;
        if (wc != null && wc.contactLabel != null) {
            int pinColor = wc.hitObjectBall
                    ? Color.rgb(255, 220, 35)
                    : Color.rgb(0, 235, 255);
            markerRingPaint.setColor(pinColor);
            markerRingPaint.setStrokeWidth(4f);
            canvas.drawCircle(wc.contactX, wc.contactY, 16f, markerRingPaint);
            canvas.drawLine(wc.contactX - 22f, wc.contactY, wc.contactX + 22f, wc.contactY, markerRingPaint);
            canvas.drawLine(wc.contactX, wc.contactY - 22f, wc.contactX, wc.contactY + 22f, markerRingPaint);

            float tagW = 190f;
            float tagH = 26f;
            float tagX = Math.max(12f, Math.min(w - tagW - 12f, wc.contactX + 18f));
            float tagY = Math.max(48f, Math.min(h - tagH - 12f, wc.contactY - tagH - 8f));
            markerFillPaint.setColor(Color.argb(225, 14, 22, 34));
            markerRingPaint.setStrokeWidth(2f);
            canvas.drawRoundRect(tagX, tagY, tagX + tagW, tagY + tagH, 7f, 7f, markerFillPaint);
            canvas.drawRoundRect(tagX, tagY, tagX + tagW, tagY + tagH, 7f, 7f, markerRingPaint);
            markerTextPaint.setColor(pinColor);
            markerTextPaint.setTextSize(12f);
            markerTextPaint.setTextAlign(Paint.Align.LEFT);
            canvas.drawText(wc.contactLabel, tagX + 8f, tagY + 17f, markerTextPaint);
            markerTextPaint.setTextAlign(Paint.Align.CENTER);
        }

        if (cfg.scanLineTest && scanStatusText != null && !scanStatusText.isEmpty()) {
            markerFillPaint.setColor(Color.argb(215, 10, 18, 28));
            markerRingPaint.setColor(Color.rgb(0, 235, 155));
            markerRingPaint.setStrokeWidth(2f);
            float boxL = 16f;
            float boxT = 14f;
            float boxR = Math.min(w - 16f, boxL + 330f);
            float boxB = boxT + 30f;
            canvas.drawRoundRect(boxL, boxT, boxR, boxB, 8f, 8f, markerFillPaint);
            canvas.drawRoundRect(boxL, boxT, boxR, boxB, 8f, 8f, markerRingPaint);
            markerTextPaint.setColor(Color.rgb(135, 255, 185));
            markerTextPaint.setTextSize(13.5f);
            markerTextPaint.setTextAlign(Paint.Align.LEFT);
            canvas.drawText(scanStatusText, boxL + 10f, boxT + 20f, markerTextPaint);
            markerTextPaint.setTextAlign(Paint.Align.CENTER);
        }
        if (!cfg.autoAim) return;

        List<TrajectorySegment> snapshot = segments;
        for (int i = 0; i < snapshot.size(); i++) {
            TrajectorySegment seg = snapshot.get(i);
            if (seg == null || !seg.isValid(w, h)) continue;

            int color = seg.colorArgb != 0 ? seg.colorArgb : Color.argb(245, 255, 255, 255);

            if (seg.kind == TrajectorySegment.Kind.TARGET_CONTACT) {
                targetRingPaint.setColor(color);
                float ringRadius = 18f;
                for (BallMarker marker : ballMarkers) {
                    if (marker != null && Math.hypot(marker.x - seg.startX, marker.y - seg.startY) < 26f) {
                        ringRadius = Math.max(16f, marker.radius * 1.38f);
                        break;
                    }
                }
                canvas.drawCircle(seg.startX, seg.startY, ringRadius, targetRingPaint);
                if (Math.hypot(seg.endX - seg.startX, seg.endY - seg.startY) > 2f) {
                    canvas.drawCircle(seg.endX, seg.endY, ringRadius * 0.85f, ghostRingPaint);
                }
                continue;
            }

            if (seg.kind == TrajectorySegment.Kind.PRIMARY_AIM && !cfg.longAimLine) continue;
            if (seg.kind == TrajectorySegment.Kind.OBJECT_BALL_PATH && !cfg.objectBallPath) continue;
            if (seg.kind == TrajectorySegment.Kind.CUSHION_REFLECTION && !cfg.cushionPrediction) continue;
            if (seg.kind == TrajectorySegment.Kind.POCKET_GUIDE && !cfg.pocketPrediction) continue;

            linePaint.setColor(color);
            if (seg.kind == TrajectorySegment.Kind.POCKET_GUIDE) {
                linePaint.setStrokeWidth(6.5f);
                linePaint.setPathEffect(null);
            } else if (seg.kind == TrajectorySegment.Kind.CUSHION_REFLECTION) {
                linePaint.setStrokeWidth(5f);
                linePaint.setPathEffect(new DashPathEffect(new float[]{14f, 10f}, 0f));
            } else if (seg.kind == TrajectorySegment.Kind.OBJECT_BALL_PATH) {
                linePaint.setStrokeWidth(6f);
                linePaint.setPathEffect(null);
            } else {
                linePaint.setStrokeWidth(5.5f);
                linePaint.setPathEffect(null);
            }

            pointPaint.setColor(color);
            canvas.drawLine(seg.startX, seg.startY, seg.endX, seg.endY, linePaint);
            canvas.drawCircle(seg.startX, seg.startY, 6.5f, pointPaint);
            canvas.drawCircle(seg.endX, seg.endY, 7.5f, pointPaint);
        }
    }
}
