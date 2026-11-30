package com.rebase.pooloverlay;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.provider.Settings;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import androidx.appcompat.widget.SwitchCompat;

/**
 * Draggable floating MOD control. Drag the bubble or the panel title bar
 * to reposition it; tap the bubble to open/close the panel.
 */
public final class FloatingModMenuView extends LinearLayout {
    public interface Listener {
        void onToggleLines(boolean enabled);
        void onToggleBounds(boolean showBounds);
        void onCycleBounces(int newBounces);
        void onStopService();
        void onFeatureToggle(String feature, boolean enabled);
        void onResetCalibration();
    }

    private final WindowManager windowManager;
    private final WindowManager.LayoutParams layoutParams;
    private final Listener listener;
    private final TextView floatingBubble;
    private final LinearLayout panelContainer;
    private final TextView diagnosticsText;
    private final ScrollView scroll;
    private boolean expanded = false;
    private int currentBounces = 2;
    private int tapCount = 0;
    private final int touchSlop;
    private float downRawX, downRawY;
    private int downWindowX, downWindowY;
    private boolean dragging;

    public FloatingModMenuView(Context context, WindowManager wm,
            WindowManager.LayoutParams params, Listener listener) {
        super(context);
        this.windowManager = wm;
        this.layoutParams = params;
        this.listener = listener;
        this.touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        setOrientation(VERTICAL);
        setClipChildren(false);
        setClipToPadding(false);

        float d = context.getResources().getDisplayMetrics().density;
        int pad = Math.round(12f * d);
        int screenW = context.getResources().getDisplayMetrics().widthPixels;
        int panelW = Math.min(Math.round(310f * d), Math.max(Math.round(230f * d),
                Math.round(screenW * 0.86f)));

        floatingBubble = new TextView(context);
        floatingBubble.setText("MOD\nON");
        floatingBubble.setTextColor(Color.WHITE);
        floatingBubble.setTextSize(14f);
        floatingBubble.setTypeface(Typeface.DEFAULT_BOLD);
        floatingBubble.setGravity(Gravity.CENTER);
        floatingBubble.setClickable(true);
        floatingBubble.setFocusable(true);
        floatingBubble.setContentDescription("Drag or tap to open Pool MOD menu");
        floatingBubble.setElevation(Math.round(9f * d));
        int bubbleSize = Math.round(62f * d);
        floatingBubble.setLayoutParams(new LayoutParams(bubbleSize, bubbleSize));
        GradientDrawable bubbleBg = new GradientDrawable();
        bubbleBg.setShape(GradientDrawable.OVAL);
        bubbleBg.setColor(Color.rgb(0, 166, 105));
        bubbleBg.setStroke(Math.round(2f * d), Color.WHITE);
        floatingBubble.setBackground(bubbleBg);
        floatingBubble.setOnClickListener(v -> toggleExpanded());
        floatingBubble.setOnTouchListener((v, event) -> handleDragTouch(event, true));

        panelContainer = new LinearLayout(context);
        panelContainer.setOrientation(VERTICAL);
        panelContainer.setPadding(pad, pad, pad, pad);
        panelContainer.setMinimumWidth(panelW);
        panelContainer.setFocusable(false);
        panelContainer.setElevation(Math.round(12f * d));
        GradientDrawable panelBg = new GradientDrawable();
        panelBg.setCornerRadius(18f * d);
        panelBg.setColor(Color.argb(248, 12, 20, 31));
        panelBg.setStroke(Math.round(1.4f * d), Color.rgb(0, 220, 145));
        panelContainer.setBackground(panelBg);

        // Header is also the drag handle for moving the open panel.
        LinearLayout header = new LinearLayout(context);
        header.setOrientation(HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(Math.round(5*d), Math.round(4*d), Math.round(3*d), Math.round(7*d));

        TextView title = new TextView(context);
        title.setText("☷   POOL MOD");
        title.setTextColor(Color.rgb(0, 255, 165));
        title.setTextSize(16f);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setContentDescription("Drag this title bar to move the MOD menu");
        title.setPadding(0, Math.round(5*d), 0, Math.round(5*d));
        title.setOnTouchListener((v, event) -> handleDragTouch(event, false));
        header.addView(title, new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));

        TextView status = new TextView(context);
        status.setText("● LIVE");
        status.setTextColor(Color.rgb(90, 255, 160));
        status.setTextSize(10f);
        status.setTypeface(Typeface.DEFAULT_BOLD);
        status.setPadding(Math.round(5*d), 0, Math.round(8*d), 0);
        header.addView(status);

        Button close = smallButton(context, "✕", d);
        close.setOnClickListener(v -> toggleExpanded());
        header.addView(close);
        panelContainer.addView(header);
        addDivider(panelContainer, d);

        addSection(context, "AIM & TRAJECTORY", d);
        addSwitch(context, "Auto Aim Guide", "auto_aim", true, d);
        addSwitch(context, "Long Aim Line", "long_aim", true, d);
        addSwitch(context, "First Contact Marker", "first_contact", true, d);
        addSwitch(context, "Object Ball Path", "object_path", true, d);
        addSwitch(context, "Cushion Prediction", "cushion", true, d);
        addSwitch(context, "Six Pocket Markers", "pocket", true, d);
        SwitchCompat power = addSwitch(context, "Power Guide (not available)", "power", false, d);
        power.setEnabled(false);

        addDivider(panelContainer, d);
        addSection(context, "BALL RECOGNITION", d);
        addSwitch(context, "Ball Color Detection", "ball_detection", true, d);
        addSwitch(context, "Solid / Stripe Labels", "solid_stripe", true, d);

        addDivider(panelContainer, d);
        addSection(context, "TABLE & CONTROLS", d);
        SwitchCompat bounds = addSwitch(context, "4-Corner Table Bounds", "calibration_box", true, d);
        bounds.setOnCheckedChangeListener((b, on) -> {
            b.setText(on ? "4-Corner Table Bounds  ON" : "4-Corner Table Bounds  OFF");
            if (this.listener != null) this.listener.onToggleBounds(on);
        });

        Button resetCal = actionButton(context, "RESET TABLE CALIBRATION", d);
        resetCal.setOnClickListener(v -> {
            if (this.listener != null) this.listener.onResetCalibration();
            android.widget.Toast.makeText(context, "Calibration reset requested",
                    android.widget.Toast.LENGTH_SHORT).show();
        });
        panelContainer.addView(resetCal);

        SwitchCompat floating = addSwitch(context, "Floating Menu", "floating_menu", true, d);
        floating.setEnabled(false);

        Button bounce = actionButton(context, "Cushion bounces: 2", d);
        bounce.setOnClickListener(v -> {
            currentBounces = (currentBounces % 4) + 1;
            bounce.setText("Cushion bounces: " + currentBounces);
            if (this.listener != null) this.listener.onCycleBounces(currentBounces);
        });
        panelContainer.addView(bounce);

        addDivider(panelContainer, d);
        addSection(context, "DIAGNOSTICS", d);
        diagnosticsText = new TextView(context);
        diagnosticsText.setTextColor(Color.LTGRAY);
        diagnosticsText.setTextSize(11f);
        diagnosticsText.setText("Touch diagnostics: waiting");
        diagnosticsText.setPadding(0, Math.round(5*d), 0, Math.round(5*d));
        panelContainer.addView(diagnosticsText);
        Button diagnostics = actionButton(context, "RUN TOUCH DIAGNOSTICS", d);
        diagnostics.setOnClickListener(v -> updateDiagnostics(context));
        panelContainer.addView(diagnostics);

        Button stop = actionButton(context, "STOP OVERLAY", d);
        stop.setTextColor(Color.rgb(255, 105, 105));
        stop.setOnClickListener(v -> {
            if (this.listener != null) this.listener.onStopService();
        });
        panelContainer.addView(stop);

        scroll = new ScrollView(context);
        scroll.setFillViewport(false);
        scroll.setVerticalScrollBarEnabled(true);
        scroll.setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS);
        scroll.addView(panelContainer, new ScrollView.LayoutParams(
                ScrollView.LayoutParams.MATCH_PARENT, ScrollView.LayoutParams.WRAP_CONTENT));
        int maxPanelHeight = Math.max(Math.round(180f*d),
                Math.round(context.getResources().getDisplayMetrics().heightPixels * 0.70f));
        scroll.setLayoutParams(new LayoutParams(panelW, maxPanelHeight));
        addView(floatingBubble);
        addView(scroll);
        scroll.setVisibility(GONE);
    }

    private boolean handleDragTouch(MotionEvent event, boolean bubble) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downRawX = event.getRawX();
                downRawY = event.getRawY();
                downWindowX = layoutParams.x;
                downWindowY = layoutParams.y;
                dragging = false;
                return true;
            case MotionEvent.ACTION_MOVE:
                float dx = event.getRawX() - downRawX;
                float dy = event.getRawY() - downRawY;
                if (!dragging && Math.hypot(dx, dy) > touchSlop) dragging = true;
                if (dragging) {
                    layoutParams.x = downWindowX + Math.round(dx);
                    layoutParams.y = downWindowY + Math.round(dy);
                    clampPosition();
                    try {
                        if (isAttachedToWindow()) windowManager.updateViewLayout(this, layoutParams);
                    } catch (RuntimeException ex) {
                        android.util.Log.w("PoolOverlay", "MOD drag update failed", ex);
                    }
                }
                return true;
            case MotionEvent.ACTION_UP:
                if (bubble && !dragging) {
                    tapCount++;
                    floatingBubble.performClick();
                }
                if (!bubble && dragging) {
                    diagnosticsText.setText("Menu moved • drag title to reposition");
                }
                dragging = false;
                return true;
            case MotionEvent.ACTION_CANCEL:
                dragging = false;
                return true;
            default:
                return true;
        }
    }

    private void toggleExpanded() {
        expanded = !expanded;
        scroll.setVisibility(expanded ? VISIBLE : GONE);
        requestLayout();
        post(() -> {
            try {
                if (windowManager == null || !isAttachedToWindow()) {
                    throw new IllegalStateException("MOD window is not attached");
                }
                clampPosition();
                windowManager.updateViewLayout(this, layoutParams);
                if (expanded) diagnosticsText.setText("Touch OK • tap #" + tapCount + " • menu OPEN");
            } catch (RuntimeException ex) {
                android.util.Log.e("PoolOverlay", "MOD menu expand failed", ex);
                expanded = false;
                scroll.setVisibility(GONE);
                requestLayout();
                try { windowManager.updateViewLayout(this, layoutParams); }
                catch (RuntimeException ignored) {}
                android.widget.Toast.makeText(getContext(),
                        "MOD menu could not open. Check overlay permission.",
                        android.widget.Toast.LENGTH_LONG).show();
            }
        });
    }

    private void clampPosition() {
        float d = getResources().getDisplayMetrics().density;
        int sw = getResources().getDisplayMetrics().widthPixels;
        int sh = getResources().getDisplayMetrics().heightPixels;
        int vw = Math.max(getMeasuredWidth(), getWidth());
        int vh = Math.max(getMeasuredHeight(), getHeight());
        int margin = Math.round(6 * d);
        layoutParams.x = Math.max(margin, Math.min(layoutParams.x, Math.max(margin, sw-vw-margin)));
        layoutParams.y = Math.max(margin, Math.min(layoutParams.y, Math.max(margin, sh-vh-margin)));
    }

    private SwitchCompat addSwitch(Context c, String label, String key, boolean checked, float d) {
        SwitchCompat sw = new SwitchCompat(c);
        sw.setText(label);
        sw.setTextColor(Color.WHITE);
        sw.setTextSize(12f);
        sw.setPadding(0, Math.round(3*d), 0, Math.round(3*d));
        sw.setChecked(checked);
        sw.setOnCheckedChangeListener((button, on) -> {
            if (listener != null) listener.onFeatureToggle(key, on);
        });
        panelContainer.addView(sw, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
        return sw;
    }

    private void addSection(Context c, String label, float d) {
        TextView t = new TextView(c);
        t.setText(label);
        t.setTextColor(Color.rgb(90, 220, 170));
        t.setTextSize(10.5f);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setPadding(Math.round(2*d), Math.round(7*d), 0, Math.round(3*d));
        panelContainer.addView(t);
    }

    private static Button actionButton(Context c, String text, float d) {
        Button b = new Button(c);
        b.setText(text);
        b.setTextSize(10.5f);
        b.setAllCaps(false);
        b.setTextColor(Color.WHITE);
        LayoutParams lp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        lp.topMargin = Math.round(3*d);
        b.setLayoutParams(lp);
        return b;
    }

    private static Button smallButton(Context c, String text, float d) {
        Button b = new Button(c);
        b.setText(text);
        b.setTextSize(12f);
        b.setAllCaps(false);
        b.setTextColor(Color.WHITE);
        return b;
    }

    private static void addDivider(LinearLayout parent, float d) {
        View line = new View(parent.getContext());
        line.setBackgroundColor(Color.argb(110, 255, 255, 255));
        LayoutParams lp = new LayoutParams(LayoutParams.MATCH_PARENT, Math.max(1, Math.round(d)));
        lp.topMargin = Math.round(5*d);
        lp.bottomMargin = Math.round(5*d);
        parent.addView(line, lp);
    }

    private void updateDiagnostics(Context context) {
        boolean permission = Settings.canDrawOverlays(context);
        diagnosticsText.setText("Touch: received " + tapCount + " MOD tap(s)\n"
                + "Menu: " + (expanded ? "OPEN" : "CLOSED") + "\n"
                + "Overlay permission: " + (permission ? "GRANTED" : "MISSING") + "\n"
                + "Window attached: " + isAttachedToWindow() + "\n"
                + "Screen: " + getResources().getDisplayMetrics().widthPixels + " × "
                + getResources().getDisplayMetrics().heightPixels);
    }
}
