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
import android.widget.TextView;
import androidx.appcompat.widget.SwitchCompat;

public final class FloatingModMenuView extends LinearLayout {
    public interface Listener {
        void onToggleLines(boolean enabled);
        void onToggleBounds(boolean showBounds);
        void onCycleBounces(int newBounces);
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
        int pad = Math.round(9f * density);
        int screenW = context.getResources().getDisplayMetrics().widthPixels;
        int panelMaxW = Math.max(Math.round(185f * density), Math.min(Math.round(220f * density), Math.max(220, screenW / 4)));

        floatingBubble = new TextView(context);
        floatingBubble.setText("MOD");
        floatingBubble.setTextColor(Color.WHITE);
        floatingBubble.setTextSize(12f);
        floatingBubble.setTypeface(Typeface.DEFAULT_BOLD);
        floatingBubble.setGravity(Gravity.CENTER);
        int bubbleSize = Math.round(42f * density);
        floatingBubble.setLayoutParams(new LayoutParams(bubbleSize, bubbleSize));

        GradientDrawable bubbleBg = new GradientDrawable();
        bubbleBg.setShape(GradientDrawable.OVAL);
        bubbleBg.setColor(Color.argb(230, 0, 175, 95));
        bubbleBg.setStroke(Math.round(2f * density), Color.WHITE);
        floatingBubble.setBackground(bubbleBg);

        panelContainer = new LinearLayout(context);
        panelContainer.setOrientation(VERTICAL);
        panelContainer.setPadding(pad, pad, pad, pad);
        panelContainer.setMinimumWidth(panelMaxW);
        panelContainer.setVisibility(GONE);

        GradientDrawable panelBg = new GradientDrawable();
        panelBg.setCornerRadius(12f * density);
        panelBg.setColor(Color.argb(240, 20, 24, 32));
        panelBg.setStroke(Math.round(1.5f * density), Color.argb(210, 0, 220, 130));
        panelContainer.setBackground(panelBg);

        LinearLayout headerRow = new LinearLayout(context);
        headerRow.setOrientation(HORIZONTAL);
        headerRow.setGravity(Gravity.CENTER_VERTICAL);

        TextView title = new TextView(context);
        title.setText("POOL MOD");
        title.setTextColor(Color.rgb(0, 255, 136));
        title.setTextSize(13f);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        LayoutParams titleLp = new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f);
        title.setLayoutParams(titleLp);

        Button minimizeBtn = makeSmallButton(context, "—", density);
        minimizeBtn.setOnClickListener(v -> setExpanded(false));

        headerRow.addView(title);
        headerRow.addView(minimizeBtn);
        panelContainer.addView(headerRow);

        SwitchCompat linesSwitch = new SwitchCompat(context);
        linesSwitch.setText("Color Aim Lines");
        linesSwitch.setTextColor(Color.WHITE);
        linesSwitch.setChecked(true);
        linesSwitch.setOnCheckedChangeListener((btn, isChecked) -> {
            if (this.listener != null) {
                this.listener.onToggleLines(isChecked);
            }
        });
        panelContainer.addView(linesSwitch);

        SwitchCompat boundsSwitch = new SwitchCompat(context);
        boundsSwitch.setText("4-Corner Box");
        boundsSwitch.setTextColor(Color.WHITE);
        boundsSwitch.setChecked(true);
        boundsSwitch.setOnCheckedChangeListener((btn, isChecked) -> {
            if (this.listener != null) {
                this.listener.onToggleBounds(isChecked);
            }
        });
        panelContainer.addView(boundsSwitch);

        bounceButton = makeActionButton(context, "Bounces: 2", density);
        bounceButton.setOnClickListener(v -> {
            currentBounces = (currentBounces % 3) + 1;
            bounceButton.setText("Bounces: " + currentBounces);
            if (this.listener != null) {
                this.listener.onCycleBounces(currentBounces);
            }
        });
        panelContainer.addView(bounceButton);

        Button stopBtn = makeActionButton(context, "STOP", density);
        stopBtn.setTextColor(Color.rgb(255, 115, 115));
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

    private void setExpanded(boolean expand) {
        expanded = expand;
        floatingBubble.setVisibility(expanded ? GONE : VISIBLE);
        panelContainer.setVisibility(expanded ? VISIBLE : GONE);
        clampPositionToScreen();
        if (windowManager != null && isAttachedToWindow()) {
            try {
                windowManager.updateViewLayout(this, layoutParams);
            } catch (RuntimeException ignored) {
            }
        }
    }

    private void clampPositionToScreen() {
        float density = getResources().getDisplayMetrics().density;
        int sw = Math.max(240, getResources().getDisplayMetrics().widthPixels);
        int sh = Math.max(240, getResources().getDisplayMetrics().heightPixels);
        int viewW = expanded ? Math.max(Math.round(190f * density), getWidth()) : Math.round(48f * density);
        int viewH = expanded ? Math.max(Math.round(170f * density), getHeight()) : Math.round(48f * density);
        int maxX = Math.max(8, sw - viewW - 8);
        int maxY = Math.max(8, sh - viewH - 8);
        if (layoutParams.x < 8) layoutParams.x = 8;
        if (layoutParams.x > maxX) layoutParams.x = maxX;
        if (layoutParams.y < 8) layoutParams.y = 8;
        if (layoutParams.y > maxY) layoutParams.y = maxY;
    }

    private void setupDragAndTap(View dragTarget, float density) {
        final float touchSlop = 10f * density;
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
                        if (moved) {
                            layoutParams.x = initialX + Math.round(dx);
                            layoutParams.y = initialY + Math.round(dy);
                            clampPositionToScreen();
                            if (windowManager != null && isAttachedToWindow()) {
                                try {
                                    windowManager.updateViewLayout(FloatingModMenuView.this, layoutParams);
                                } catch (RuntimeException ignored) {
                                }
                            }
                        }
                        return true;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        if (!moved && event.getActionMasked() == MotionEvent.ACTION_UP) {
                            v.post(() -> setExpanded(!expanded));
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
        b.setTextSize(11.5f);
        b.setAllCaps(false);
        b.setTextColor(Color.WHITE);
        LayoutParams lp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        lp.topMargin = Math.round(4f * density);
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
