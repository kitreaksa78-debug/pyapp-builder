package com.rebase.pooloverlay;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;

/**
 * Interactive in-game Floating Mod Menu (draggable floating button + collapsible control panel).
 * Attached to WindowManager without FLAG_NOT_TOUCHABLE so user can toggle features live over 8 Ball Pool.
 */
public final class FloatingModMenuView extends LinearLayout {
    public interface Listener {
        void onToggleLines(boolean enabled);
        void onToggleBounds(boolean showBounds);
        void onCycleBounces(int newBounces);
        void onAdjustBounds(float dLeft, float dTop, float dRight, float dBottom);
        void onStopService();
    }

    private final WindowManager windowManager;
    private final WindowManager.LayoutParams layoutParams;
    private final Listener listener;

    private final TextView floatingBubble;
    private final LinearLayout panelContainer;
    private final Button bounceButton;
    private boolean expanded = false;
    private int currentBounces = 2;

    public FloatingModMenuView(
            Context context,
            WindowManager windowManager,
            WindowManager.LayoutParams layoutParams,
            Listener listener) {
        super(context);
        this.windowManager = windowManager;
        this.layoutParams = layoutParams;
        this.listener = listener;

        setOrientation(VERTICAL);

        float density = context.getResources().getDisplayMetrics().density;
        int pad = Math.round(10f * density);

        // 1. Draggable collapsed floating icon chip
        floatingBubble = new TextView(context);
        floatingBubble.setText("MOD");
        floatingBubble.setTextColor(Color.WHITE);
        floatingBubble.setTextSize(13f);
        floatingBubble.setTypeface(Typeface.DEFAULT_BOLD);
        floatingBubble.setGravity(Gravity.CENTER);
        int bubbleSize = Math.round(46f * density);
        floatingBubble.setLayoutParams(new LayoutParams(bubbleSize, bubbleSize));

        GradientDrawable bubbleBg = new GradientDrawable();
        bubbleBg.setShape(GradientDrawable.OVAL);
        bubbleBg.setColor(Color.argb(230, 0, 175, 95));
        bubbleBg.setStroke(Math.round(2f * density), Color.WHITE);
        floatingBubble.setBackground(bubbleBg);

        // 2. Expanded Mod Menu panel
        panelContainer = new LinearLayout(context);
        panelContainer.setOrientation(VERTICAL);
        panelContainer.setPadding(pad, pad, pad, pad);
        panelContainer.setVisibility(GONE);

        GradientDrawable panelBg = new GradientDrawable();
        panelBg.setCornerRadius(14f * density);
        panelBg.setColor(Color.argb(235, 22, 26, 34));
        panelBg.setStroke(Math.round(1.5f * density), Color.argb(200, 0, 220, 130));
        panelContainer.setBackground(panelBg);

        LinearLayout headerRow = new LinearLayout(context);
        headerRow.setOrientation(HORIZONTAL);
        headerRow.setGravity(Gravity.CENTER_VERTICAL);

        TextView title = new TextView(context);
        title.setText("POOL MOD MENU");
        title.setTextColor(Color.rgb(0, 255, 136));
        title.setTextSize(14f);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        LayoutParams titleLp = new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f);
        title.setLayoutParams(titleLp);

        Button minimizeBtn = makeSmallButton(context, "—", density);
        minimizeBtn.setOnClickListener(v -> toggleExpanded());

        headerRow.addView(title);
        headerRow.addView(minimizeBtn);
        panelContainer.addView(headerRow);

        // Toggle Aim & Reflection Lines
        Switch linesSwitch = new Switch(context);
        linesSwitch.setText("Aim & Reflection Lines  ");
        linesSwitch.setTextColor(Color.WHITE);
        linesSwitch.setChecked(true);
        linesSwitch.setOnCheckedChangeListener((btn, isChecked) -> {
            if (this.listener != null) {
                this.listener.onToggleLines(isChecked);
            }
        });
        panelContainer.addView(linesSwitch);

        // Toggle Table Calibration Box
        Switch boundsSwitch = new Switch(context);
        boundsSwitch.setText("Show Table Box (Calibrate)  ");
        boundsSwitch.setTextColor(Color.WHITE);
        boundsSwitch.setChecked(false);
        boundsSwitch.setOnCheckedChangeListener((btn, isChecked) -> {
            if (this.listener != null) {
                this.listener.onToggleBounds(isChecked);
            }
        });
        panelContainer.addView(boundsSwitch);

        // Cycle Cushion Bounces (1 -> 2 -> 3)
        bounceButton = makeActionButton(context, "Cushion Bounces: 2", density);
        bounceButton.setOnClickListener(v -> {
            currentBounces = (currentBounces % 3) + 1;
            bounceButton.setText("Cushion Bounces: " + currentBounces);
            if (this.listener != null) {
                this.listener.onCycleBounces(currentBounces);
            }
        });
        panelContainer.addView(bounceButton);

        // Quick table bounds nudge controls (in-game calibration)
        LinearLayout nudgeRow1 = new LinearLayout(context);
        nudgeRow1.setOrientation(HORIZONTAL);
        Button narrowerBtn = makeSmallButton(context, "W -", density);
        narrowerBtn.setOnClickListener(v -> notifyNudge(0.005f, 0f, -0.005f, 0f));
        Button widerBtn = makeSmallButton(context, "W +", density);
        widerBtn.setOnClickListener(v -> notifyNudge(-0.005f, 0f, 0.005f, 0f));
        Button shorterBtn = makeSmallButton(context, "H -", density);
        shorterBtn.setOnClickListener(v -> notifyNudge(0f, 0.005f, 0f, -0.005f));
        Button tallerBtn = makeSmallButton(context, "H +", density);
        tallerBtn.setOnClickListener(v -> notifyNudge(0f, -0.005f, 0f, 0.005f));
        nudgeRow1.addView(narrowerBtn);
        nudgeRow1.addView(widerBtn);
        nudgeRow1.addView(shorterBtn);
        nudgeRow1.addView(tallerBtn);
        panelContainer.addView(nudgeRow1);

        // Stop Service Button
        Button stopBtn = makeActionButton(context, "EXIT MOD MENU", density);
        stopBtn.setTextColor(Color.rgb(255, 110, 110));
        stopBtn.setOnClickListener(v -> {
            if (this.listener != null) {
                this.listener.onStopService();
            }
        });
        panelContainer.addView(stopBtn);

        addView(floatingBubble);
        addView(panelContainer);

        setupDragAndTap(floatingBubble, density);
    }

    private void notifyNudge(float dl, float dt, float dr, float db) {
        if (listener != null) {
            listener.onAdjustBounds(dl, dt, dr, db);
        }
    }

    private void toggleExpanded() {
        expanded = !expanded;
        floatingBubble.setVisibility(expanded ? GONE : VISIBLE);
        panelContainer.setVisibility(expanded ? VISIBLE : GONE);
        if (windowManager != null && isAttachedToWindow()) {
            try {
                windowManager.updateViewLayout(this, layoutParams);
            } catch (RuntimeException ignored) {
            }
        }
    }

    private void setupDragAndTap(View dragTarget, float density) {
        final float touchSlop = 8f * density;
        dragTarget.setOnTouchListener(new OnTouchListener() {
            private int initialX;
            private int initialY;
            private float initialTouchX;
            private float initialTouchY;
            private boolean moved;

            @Override
            public boolean onTouch(View v, MotionEvent event) {
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        initialX = layoutParams.x;
                        initialY = layoutParams.y;
                        initialTouchX = event.getRawX();
                        initialTouchY = event.getRawY();
                        moved = false;
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        float dx = event.getRawX() - initialTouchX;
                        float dy = event.getRawY() - initialTouchY;
                        if (Math.hypot(dx, dy) > touchSlop) {
                            moved = true;
                        }
                        layoutParams.x = initialX + Math.round(dx);
                        layoutParams.y = initialY + Math.round(dy);
                        if (windowManager != null && isAttachedToWindow()) {
                            try {
                                windowManager.updateViewLayout(FloatingModMenuView.this, layoutParams);
                            } catch (RuntimeException ignored) {
                            }
                        }
                        return true;
                    case MotionEvent.ACTION_UP:
                        if (!moved) {
                            toggleExpanded();
                        }
                        return true;
                    default:
                        return false;
                }
            }
        });
    }

    private static Button makeActionButton(Context context, String text, float density) {
        Button b = new Button(context);
        b.setText(text);
        b.setTextSize(12f);
        b.setAllCaps(false);
        b.setTextColor(Color.WHITE);
        LayoutParams lp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        lp.topMargin = Math.round(6f * density);
        b.setLayoutParams(lp);
        return b;
    }

    private static Button makeSmallButton(Context context, String text, float density) {
        Button b = new Button(context);
        b.setText(text);
        b.setTextSize(11f);
        b.setAllCaps(false);
        b.setTextColor(Color.WHITE);
        LayoutParams lp = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        lp.leftMargin = Math.round(4f * density);
        b.setLayoutParams(lp);
        return b;
    }
}
