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
 * Floating control bubble + manual screen-size adjustment menu:
 * Zoom in/out, width longer/shorter, height taller/shorter, move box, and live aim controls.
 */
public final class FloatingModMenuView extends LinearLayout {
    public interface Listener {
        void onToggleLines(boolean enabled);
        void onToggleBounds(boolean showBounds);
        void onCycleBounces(int newBounces);
        void onZoomTable(float deltaZoom);
        void onAdjustWidth(float deltaWidth);
        void onAdjustHeight(float deltaHeight);
        void onShiftBox(float dxRatio, float dyRatio);
        void onResetPreset();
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
        int panelMaxW = Math.max(Math.round(220f * density), Math.min(Math.round(270f * density), screenW / 3));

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

        Switch linesSwitch = new Switch(context);
        linesSwitch.setText("Live Aim Lines");
        linesSwitch.setTextColor(Color.WHITE);
        linesSwitch.setChecked(true);
        linesSwitch.setOnCheckedChangeListener((btn, isChecked) -> {
            if (this.listener != null) {
                this.listener.onToggleLines(isChecked);
            }
        });
        panelContainer.addView(linesSwitch);

        Switch boundsSwitch = new Switch(context);
        boundsSwitch.setText("Table Box");
        boundsSwitch.setTextColor(Color.WHITE);
        boundsSwitch.setChecked(true);
        boundsSwitch.setOnCheckedChangeListener((btn, isChecked) -> {
            if (this.listener != null) {
                this.listener.onToggleBounds(isChecked);
            }
        });
        panelContainer.addView(boundsSwitch);

        // Zoom row: Zoom - (smaller box) / Zoom + (larger box)
        LinearLayout zoomRow = new LinearLayout(context);
        zoomRow.setOrientation(HORIZONTAL);
        zoomRow.setTopMarginIfNeeded(density);
        Button zoomOutBtn = makeRowButton(context, "Zoom -", density, 0);
        Button zoomInBtn = makeRowButton(context, "Zoom +", density, 4);
        zoomOutBtn.setOnClickListener(v -> {
            if (this.listener != null) this.listener.onZoomTable(-0.015f);
        });
        zoomInBtn.setOnClickListener(v -> {
            if (this.listener != null) this.listener.onZoomTable(+0.015f);
        });
        zoomRow.addView(zoomOutBtn);
        zoomRow.addView(zoomInBtn);
        panelContainer.addView(zoomRow);

        // Width row: Shorter / Longer
        LinearLayout widthRow = new LinearLayout(context);
        widthRow.setOrientation(HORIZONTAL);
        widthRow.setTopMarginIfNeeded(density);
        Button widthShortBtn = makeRowButton(context, "W Shorter", density, 0);
        Button widthLongBtn = makeRowButton(context, "W Longer", density, 4);
        widthShortBtn.setOnClickListener(v -> {
            if (this.listener != null) this.listener.onAdjustWidth(-0.015f);
        });
        widthLongBtn.setOnClickListener(v -> {
            if (this.listener != null) this.listener.onAdjustWidth(+0.015f);
        });
        widthRow.addView(widthShortBtn);
        widthRow.addView(widthLongBtn);
        panelContainer.addView(widthRow);

        // Height row: Shorter / Taller
        LinearLayout heightRow = new LinearLayout(context);
        heightRow.setOrientation(HORIZONTAL);
        heightRow.setTopMarginIfNeeded(density);
        Button heightShortBtn = makeRowButton(context, "H Shorter", density, 0);
        Button heightTallBtn = makeRowButton(context, "H Taller", density, 4);
        heightShortBtn.setOnClickListener(v -> {
            if (this.listener != null) this.listener.onAdjustHeight(-0.015f);
        });
        heightTallBtn.setOnClickListener(v -> {
            if (this.listener != null) this.listener.onAdjustHeight(+0.015f);
        });
        heightRow.addView(heightShortBtn);
        heightRow.addView(heightTallBtn);
        panelContainer.addView(heightRow);

        // Move box row: Left / Right / Up / Down
        LinearLayout moveRow = new LinearLayout(context);
        moveRow.setOrientation(HORIZONTAL);
        moveRow.setTopMarginIfNeeded(density);
        Button moveLeftBtn = makeMiniStepButton(context, "←", density, 0);
        Button moveRightBtn = makeMiniStepButton(context, "→", density, 3);
        Button moveUpBtn = makeMiniStepButton(context, "↑", density, 3);
        Button moveDownBtn = makeMiniStepButton(context, "↓", density, 3);
        moveLeftBtn.setOnClickListener(v -> {
            if (this.listener != null) this.listener.onShiftBox(-0.012f, 0f);
        });
        moveRightBtn.setOnClickListener(v -> {
            if (this.listener != null) this.listener.onShiftBox(+0.012f, 0f);
        });
        moveUpBtn.setOnClickListener(v -> {
            if (this.listener != null) this.listener.onShiftBox(0f, -0.012f);
        });
        moveDownBtn.setOnClickListener(v -> {
            if (this.listener != null) this.listener.onShiftBox(0f, +0.012f);
        });
        moveRow.addView(moveLeftBtn);
        moveRow.addView(moveRightBtn);
        moveRow.addView(moveUpBtn);
        moveRow.addView(moveDownBtn);
        panelContainer.addView(moveRow);

        bounceButton = makeActionButton(context, "Bounces: 2", density);
        bounceButton.setOnClickListener(v -> {
            currentBounces = (currentBounces % 3) + 1;
            bounceButton.setText("Bounces: " + currentBounces);
            if (this.listener != null) {
                this.listener.onCycleBounces(currentBounces);
            }
        });
        panelContainer.addView(bounceButton);

        Button resetBtn = makeActionButton(context, "Reset Size", density);
        resetBtn.setOnClickListener(v -> {
            if (this.listener != null) {
                this.listener.onResetPreset();
            }
        });
        panelContainer.addView(resetBtn);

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

    private void toggleExpanded() {
        expanded = !expanded;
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
        int sw = getResources().getDisplayMetrics().widthPixels;
        int sh = getResources().getDisplayMetrics().heightPixels;
        int maxX = Math.max(8, sw - Math.round(48f * getResources().getDisplayMetrics().density));
        int maxY = Math.max(8, sh - Math.round(48f * getResources().getDisplayMetrics().density));
        if (layoutParams.x < 8) layoutParams.x = 8;
        if (layoutParams.x > maxX) layoutParams.x = maxX;
        if (layoutParams.y < 8) layoutParams.y = 8;
        if (layoutParams.y > maxY) layoutParams.y = maxY;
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
        b.setTextSize(11.5f);
        b.setAllCaps(false);
        b.setTextColor(Color.WHITE);
        LayoutParams lp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        lp.topMargin = Math.round(4f * density);
        b.setLayoutParams(lp);
        return b;
    }

    private static Button makeRowButton(Context context, String text, float density, int leftMarginDp) {
        Button b = new Button(context);
        b.setText(text);
        b.setTextSize(11f);
        b.setAllCaps(false);
        b.setTextColor(Color.WHITE);
        LayoutParams lp = new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f);
        lp.leftMargin = Math.round(leftMarginDp * density);
        b.setLayoutParams(lp);
        return b;
    }

    private static Button makeMiniStepButton(Context context, String text, float density, int leftMarginDp) {
        Button b = new Button(context);
        b.setText(text);
        b.setTextSize(12f);
        b.setAllCaps(false);
        b.setTextColor(Color.rgb(0, 255, 136));
        LayoutParams lp = new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f);
        lp.leftMargin = Math.round(leftMarginDp * density);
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

    private void setTopMarginIfNeeded(float density) {
        LayoutParams lp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        lp.topMargin = Math.round(4f * density);
        setLayoutParams(lp);
    }
}
