package com.rebase.mloverlay;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.os.SystemClock;
import android.view.View;

public final class OverlayCanvasView extends View {
    private final ModState state;
    private final Paint guidePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint minimapPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint alertPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint badgeBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint badgeBorderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    public OverlayCanvasView(Context context, ModState state) {
        super(context);
        this.state = state;

        guidePaint.setStyle(Paint.Style.STROKE);
        guidePaint.setStrokeWidth(2.2f);
        guidePaint.setColor(Color.argb(135, 0, 235, 175));
        guidePaint.setPathEffect(new DashPathEffect(new float[]{12f, 10f}, 0f));

        minimapPaint.setStyle(Paint.Style.STROKE);
        minimapPaint.setStrokeWidth(2.6f);
        minimapPaint.setColor(Color.argb(215, 255, 195, 35));

        alertPaint.setStyle(Paint.Style.FILL);
        alertPaint.setColor(Color.argb(225, 145, 35, 25));

        badgeBgPaint.setStyle(Paint.Style.FILL);
        badgeBgPaint.setColor(Color.argb(205, 14, 20, 30));

        badgeBorderPaint.setStyle(Paint.Style.STROKE);
        badgeBorderPaint.setStrokeWidth(2f);
        badgeBorderPaint.setColor(Color.rgb(0, 220, 140));

        textPaint.setColor(Color.WHITE);
        textPaint.setTextSize(13f);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;

        if (state.showSafeZoneGuide) {
            float marginX = w * 0.14f;
            float marginY = h * 0.12f;
            canvas.drawRect(marginX, marginY, w - marginX, h - marginY, guidePaint);
        }

        if (state.minimapProximityReminder || state.showMinimapCenter) {
            float mapSize = Math.min(w, h) * 0.25f;
            float mapLeft = 18f;
            float mapBottom = h - 18f;
            float mapTop = mapBottom - mapSize;
            float mapRight = mapLeft + mapSize;
            canvas.drawRoundRect(mapLeft, mapTop, mapRight, mapBottom, 12f, 12f, minimapPaint);
        }

        if (state.showMatchTimerBadge) {
            long elapsedSec = state.matchStartElapsedMs > 0L
                    ? Math.max(0L, (SystemClock.elapsedRealtime() - state.matchStartElapsedMs) / 1000L)
                    : 0L;
            long mins = elapsedSec / 60L;
            long secs = elapsedSec % 60L;
            String label = String.format("MATCH %02d:%02d", mins, secs);

            float boxL = 20f;
            float boxT = 16f;
            float boxR = boxL + 132f;
            float boxB = boxT + 30f;
            canvas.drawRoundRect(boxL, boxT, boxR, boxB, 8f, 8f, badgeBgPaint);
            canvas.drawRoundRect(boxL, boxT, boxR, boxB, 8f, 8f, badgeBorderPaint);
            canvas.drawText(label, boxL + 14f, boxT + 20f, textPaint);
        }

        if (state.minimapProximityReminder) {
            float boxL = 164f;
            float boxT = 16f;
            float boxR = boxL + 235f;
            float boxB = boxT + 30f;
            canvas.drawRoundRect(boxL, boxT, boxR, boxB, 8f, 8f, alertPaint);
            canvas.drawRoundRect(boxL, boxT, boxR, boxB, 8f, 8f, minimapPaint);
            canvas.drawText("CHECK MINIMAP: Enemy Nearby Alert", boxL + 12f, boxT + 20f, textPaint);
        }

        if (state.showQuickNotes) {
            float boxL = 20f;
            float boxT = 54f;
            float boxR = boxL + 245f;
            float boxB = boxT + 28f;
            canvas.drawRoundRect(boxL, boxT, boxR, boxB, 7f, 7f, badgeBgPaint);
            canvas.drawRoundRect(boxL, boxT, boxR, boxB, 7f, 7f, badgeBorderPaint);
            canvas.drawText("Watch Minimap & Bush Before Pushing", boxL + 10f, boxT + 18f, textPaint);
        }
    }
}
