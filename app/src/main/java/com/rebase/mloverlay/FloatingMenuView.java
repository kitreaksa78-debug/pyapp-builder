package com.rebase.mloverlay;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.SystemClock;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.appcompat.widget.SwitchCompat;

public final class FloatingMenuView extends LinearLayout {
    private final WindowManager windowManager;
    private final WindowManager.LayoutParams params;
    private final ModState state;
    private final LinearLayout panel;
    private boolean expanded = false;

    public FloatingMenuView(Context context, WindowManager wm, WindowManager.LayoutParams params, ModState state, Runnable onStop) {
        super(context);
        this.windowManager = wm;
        this.params = params;
        this.state = state;
        setOrientation(VERTICAL);

        float d = context.getResources().getDisplayMetrics().density;
        int size = Math.round(52f * d);

        TextView bubble = new TextView(context);
        bubble.setText("ML");
        bubble.setTextColor(Color.WHITE);
        bubble.setTypeface(Typeface.DEFAULT_BOLD);
        bubble.setGravity(Gravity.CENTER);
        bubble.setLayoutParams(new LayoutParams(size, size));
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        bg.setColor(Color.rgb(0, 165, 105));
        bg.setStroke(Math.round(2f * d), Color.WHITE);
        bubble.setBackground(bg);

        panel = new LinearLayout(context);
        panel.setOrientation(VERTICAL);
        int pad = Math.round(10f * d);
        panel.setPadding(pad, pad, pad, pad);
        GradientDrawable panelBg = new GradientDrawable();
        panelBg.setCornerRadius(12f * d);
        panelBg.setColor(Color.argb(242, 16, 22, 32));
        panelBg.setStroke(Math.round(1.5f * d), Color.rgb(0, 215, 145));
        panel.setBackground(panelBg);
        panel.setVisibility(GONE);

        TextView title = new TextView(context);
        title.setText("ML OVERLAY MENU");
        title.setTextColor(Color.rgb(0, 250, 155));
        title.setTypeface(Typeface.DEFAULT_BOLD);
        panel.addView(title);

        addSwitch(context, "Minimap Reminder", state.minimapProximityReminder, (b, on) -> state.minimapProximityReminder = on);
        addSwitch(context, "Match Timer", state.showMatchTimerBadge, (b, on) -> state.showMatchTimerBadge = on);
        addSwitch(context, "Safe Zone Guide", state.showSafeZoneGuide, (b, on) -> state.showSafeZoneGuide = on);
        addSwitch(context, "Reminder Note", state.showQuickNotes, (b, on) -> state.showQuickNotes = on);

        Button pingMapBtn = new Button(context);
        pingMapBtn.setText("REMIND CHECK MAP NOW");
        pingMapBtn.setAllCaps(false);
        pingMapBtn.setOnClickListener(v -> {
            state.minimapProximityReminder = true;
            state.lastMinimapAlertElapsedMs = SystemClock.elapsedRealtime();
            vibrateBriefly(context);
        });
        panel.addView(pingMapBtn);

        Button resetTimer = new Button(context);
        resetTimer.setText("RESET MATCH TIMER");
        resetTimer.setAllCaps(false);
        resetTimer.setOnClickListener(v -> state.matchStartElapsedMs = SystemClock.elapsedRealtime());
        panel.addView(resetTimer);

        Button stopBtn = new Button(context);
        stopBtn.setText("STOP");
        stopBtn.setAllCaps(false);
        stopBtn.setTextColor(Color.rgb(255, 110, 110));
        stopBtn.setOnClickListener(v -> {
            if (onStop != null) onStop.run();
        });
        panel.addView(stopBtn);

        addView(bubble);
        addView(panel);

        bubble.setOnTouchListener(new OnTouchListener() {
            private int startX, startY;
            private float downX, downY;
            private boolean dragged;

            @Override
            public boolean onTouch(View v, MotionEvent event) {
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        startX = params.x;
                        startY = params.y;
                        downX = event.getRawX();
                        downY = event.getRawY();
                        dragged = false;
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        float dx = event.getRawX() - downX;
                        float dy = event.getRawY() - downY;
                        if (Math.hypot(dx, dy) > 8f * d) dragged = true;
                        if (dragged) {
                            params.x = startX + Math.round(dx);
                            params.y = startY + Math.round(dy);
                            try {
                                windowManager.updateViewLayout(FloatingMenuView.this, params);
                            } catch (RuntimeException ignored) {
                            }
                        }
                        return true;
                    case MotionEvent.ACTION_UP:
                        if (!dragged) {
                            expanded = !expanded;
                            panel.setVisibility(expanded ? VISIBLE : GONE);
                            try {
                                windowManager.updateViewLayout(FloatingMenuView.this, params);
                            } catch (RuntimeException ignored) {
                            }
                        }
                        return true;
                    default:
                        return false;
                }
            }
        });
    }

    private void vibrateBriefly(Context context) {
        try {
            Vibrator vib = (Vibrator) context.getSystemService(Context.VIBRATOR_SERVICE);
            if (vib != null && vib.hasVibrator()) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    vib.vibrate(VibrationEffect.createOneShot(120, VibrationEffect.DEFAULT_AMPLITUDE));
                } else {
                    vib.vibrate(120);
                }
            }
        } catch (RuntimeException ignored) {
        }
    }

    private void addSwitch(Context c, String label, boolean checked, android.widget.CompoundButton.OnCheckedChangeListener l) {
        SwitchCompat sw = new SwitchCompat(c);
        sw.setText(label);
        sw.setTextColor(Color.WHITE);
        sw.setChecked(checked);
        sw.setOnCheckedChangeListener(l);
        panel.addView(sw);
    }
}
