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

/**
 * Compact floating MOD bubble & menu without zoom controls:
 * toggle aim lines, toggle 4-corner box, cycle bounces, and stop service.
 */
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
    private int collapsedX;
    private int collapsedY;

    public FloatingModMenuView(
            Context context,
            WindowManager windowManager,
            WindowManager.LayoutParams layoutParams,
            Listener listener) {
        super(context);
        this.windowManager = windowManager;
        this.layoutParams = layoutParams;
        this.listener = listener;
        this.collapsedX = layoutParams.x;
        this.collapsedY = layoutParams.y;

        setOrientation(VERTICAL);

        float density = context.getResources().getDisplayMetrics().density;
        int pad = Math.round(9f * density);
        int screenW = context.getResources().getDisplayMetrics().widthPixels;
        int panelMaxW = Math.max(Math.round(200f * density),
                Math.min(Math.round(280f * density), Math.round(screenW * 0.52f)));

        floatingBubble = new TextView(context);
        floatingBubble.setText("MOD");
        floatingBubble.setTextColor(Color.WHITE);
        floatingBubble.setTextSize(12f);
        floatingBubble.setTypeface(Typeface.DEFAULT_BOLD);
        floatingBubble.setGravity(Gravity.CENTER);
        floatingBubble.setClickable(true);
        floatingBubble.setFocusable(false);
        // Larger hit target than the visible MOD label to make taps reliable on phones.
        int bubbleSize = Math.round(58f * density);
        floatingBubble.setLayoutParams(new LayoutParams(bubbleSize, bubbleSize));
        floatingBubble.setMinWidth(bubbleSize);
        floatingBubble.setMinHeight(bubbleSize);

        GradientDrawable bubbleBg = new GradientDrawable();
        bubbleBg.setShape(GradientDrawable.OVAL);
        bubbleBg.setColor(Color.argb(225, 0, 175, 95));
        bubbleBg.setStroke(Math.round(2f * density), Color.WHITE);
        floatingBubble.setBackground(bubbleBg);

        panelContainer = new LinearLayout(context);
        panelContainer.setOrientation(VERTICAL);
        panelContainer.setPadding(pad, pad, pad, pad);
        panelContainer.setMinimumWidth(panelMaxW);
        panelContainer.setVisibility(GONE);

        GradientDrawable panelBg = new GradientDrawable();
        panelBg.setCornerRadius(12f * density);
        panelBg.setColor(Color.argb(235, 20, 24, 32));
        panelBg.setStroke(Math.round(1.5f * density), Color.argb(200, 0, 220, 130));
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
        minimizeBtn.setOnClickListener(v -> toggleExpanded());

        headerRow.addView(title);
        headerRow.addView(minimizeBtn);
        panelContainer.addView(headerRow);

        SwitchCompat linesSwitch = new SwitchCompat(context);
        linesSwitch.setText("Auto Aim (ON)");
        linesSwitch.setTextColor(Color.WHITE);
        linesSwitch.setChecked(true);
        linesSwitch.setOnCheckedChangeListener((btn, isChecked) -> {
            linesSwitch.setText(isChecked ? "Auto Aim (ON)" : "Auto Aim (OFF)");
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

        // Use a real click listener for reliable taps on Android overlay windows.
        // The MOD button stays fixed so touch-up/drag gesture cancellation cannot
        // swallow a tap before the menu opens.
        floatingBubble.setOnClickListener(v -> toggleExpanded());
        floatingBubble.setOnTouchListener((v, event) -> {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    v.setPressed(true);
                    return true;
                case MotionEvent.ACTION_UP:
                    v.setPressed(false);
                    v.performClick();
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    v.setPressed(false);
                    return true;
                default:
                    return true;
            }
        });
    }

    private void toggleExpanded() {
        expanded = !expanded;
        if (expanded) {
            collapsedX = layoutParams.x;
            collapsedY = layoutParams.y;
            floatingBubble.setVisibility(GONE);
            panelContainer.setVisibility(VISIBLE);
            // Wait for measurement so the complete panel can be placed inside the display.
            post(() -> {
                int sw = getResources().getDisplayMetrics().widthPixels;
                int sh = getResources().getDisplayMetrics().heightPixels;
                int margin = Math.round(8f * getResources().getDisplayMetrics().density);
                int panelW = Math.max(getMeasuredWidth(), panelContainer.getMeasuredWidth());
                int panelH = Math.max(getMeasuredHeight(), panelContainer.getMeasuredHeight());
                layoutParams.x = Math.max(margin, Math.min(collapsedX, sw - panelW - margin));
                layoutParams.y = Math.max(margin, Math.min(collapsedY, sh - panelH - margin));
                clampPositionToScreen();
                if (!updateWindowLayout()) {
                    expanded = false;
                    panelContainer.setVisibility(GONE);
                    floatingBubble.setVisibility(VISIBLE);
                    layoutParams.x = collapsedX;
                    layoutParams.y = collapsedY;
                    updateWindowLayout();
                    android.widget.Toast.makeText(getContext(),
                            "MOD menu could not open. Check overlay permission.",
                            android.widget.Toast.LENGTH_LONG).show();
                }
            });
        } else {
            panelContainer.setVisibility(GONE);
            floatingBubble.setVisibility(VISIBLE);
            layoutParams.x = collapsedX;
            layoutParams.y = collapsedY;
            clampPositionToScreen();
            updateWindowLayout();
        }
    }

    private boolean updateWindowLayout() {
        if (windowManager == null || !isAttachedToWindow()) {
            return false;
        }
        try {
            windowManager.updateViewLayout(this, layoutParams);
            return true;
        } catch (RuntimeException ex) {
            android.util.Log.e("PoolOverlay", "Unable to update MOD overlay window", ex);
            return false;
        }
    }

    private void clampPositionToScreen() {
        float density = getResources().getDisplayMetrics().density;
        int sw = getResources().getDisplayMetrics().widthPixels;
        int sh = getResources().getDisplayMetrics().heightPixels;
        int viewW = Math.max(getWidth(), getMeasuredWidth());
        int viewH = Math.max(getHeight(), getMeasuredHeight());
        if (viewW <= 0) viewW = Math.round(48f * density);
        if (viewH <= 0) viewH = Math.round(48f * density);
        int margin = Math.round(8f * density);
        int maxX = Math.max(margin, sw - viewW - margin);
        int maxY = Math.max(margin, sh - viewH - margin);
        layoutParams.x = Math.max(margin, Math.min(layoutParams.x, maxX));
        layoutParams.y = Math.max(margin, Math.min(layoutParams.y, maxY));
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
                        clampPositionToScreen();
                        updateWindowLayout();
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
