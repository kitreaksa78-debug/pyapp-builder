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
 * Floating Pool MOD menu. The drawing canvas is a separate non-touchable window;
 * this window remains touchable and owns all menu controls and bubble dragging.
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
    private boolean expanded = false;
    private int currentBounces = 2;
    private int tapCount = 0;

    public FloatingModMenuView(Context context, WindowManager wm,
            WindowManager.LayoutParams params, Listener listener) {
        super(context);
        this.windowManager = wm;
        this.layoutParams = params;
        this.listener = listener;
        setOrientation(VERTICAL);
        setClipChildren(false);
        setClipToPadding(false);
        setClickable(true);
        setFocusable(false);

        float d = context.getResources().getDisplayMetrics().density;
        int pad = Math.round(9f * d);
        int screenW = context.getResources().getDisplayMetrics().widthPixels;
        int panelW = Math.max(Math.round(220f * d),
                Math.min(Math.round(300f * d), Math.round(screenW * 0.62f)));

        floatingBubble = new TextView(context);
        floatingBubble.setText("MOD");
        floatingBubble.setTextColor(Color.WHITE);
        floatingBubble.setTextSize(14f);
        floatingBubble.setTypeface(Typeface.DEFAULT_BOLD);
        floatingBubble.setGravity(Gravity.CENTER);
        floatingBubble.setClickable(true);
        floatingBubble.setFocusable(false);
        floatingBubble.setContentDescription("Open Pool MOD menu");
        floatingBubble.setElevation(Math.round(8f * d));
        int bubbleSize = Math.round(60f * d);
        floatingBubble.setLayoutParams(new LayoutParams(bubbleSize, bubbleSize));
        GradientDrawable bubbleBg = new GradientDrawable();
        bubbleBg.setShape(GradientDrawable.OVAL);
        bubbleBg.setColor(Color.rgb(0, 165, 90));
        bubbleBg.setStroke(Math.round(2f * d), Color.WHITE);
        floatingBubble.setBackground(bubbleBg);
        attachBubbleDragAndClick(context);

        panelContainer = new LinearLayout(context);
        panelContainer.setOrientation(VERTICAL);
        panelContainer.setPadding(pad, pad, pad, pad);
        panelContainer.setMinimumWidth(panelW);
        panelContainer.setClickable(true);
        panelContainer.setFocusable(false);
        GradientDrawable panelBg = new GradientDrawable();
        panelBg.setCornerRadius(14f * d);
        panelBg.setColor(Color.argb(246, 18, 23, 32));
        panelBg.setStroke(Math.round(1.5f * d), Color.rgb(0, 220, 130));
        panelContainer.setBackground(panelBg);

        LinearLayout header = new LinearLayout(context);
        header.setOrientation(HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = new TextView(context);
        title.setText("POOL MOD  •  v39");
        title.setTextColor(Color.rgb(0, 255, 145));
        title.setTextSize(14f);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        header.addView(title, new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));
        Button close = smallButton(context, "CLOSE", d);
        close.setOnClickListener(v -> toggleExpanded());
        header.addView(close);
        panelContainer.addView(header);
        addDivider(panelContainer, d);

        addSection(context, "AIM & TRAJECTORY", d);
        addSwitch(context, "Auto Aim", "auto_aim", true, d);
        addSwitch(context, "Long Aim Line", "long_aim", true, d);
        addSwitch(context, "First Contact", "first_contact", true, d);
        addSwitch(context, "Object Ball Path", "object_path", true, d);
        addSwitch(context, "Cushion / Ricochet Prediction", "cushion", true, d);
        addSwitch(context, "Six Pocket Detection (1–6)", "pocket", true, d);
        SwitchCompat power = addSwitch(context, "Power Guide (not available yet)", "power", false, d);
        power.setEnabled(false);

        addDivider(panelContainer, d);
        addSection(context, "BALL RECOGNITION", d);
        addSwitch(context, "Ball Detection 1–15", "ball_detection", true, d);
        addSwitch(context, "Solid / Stripe Labels", "solid_stripe", true, d);

        addDivider(panelContainer, d);
        addSection(context, "TABLE & CONTROLS", d);
        SwitchCompat bounds = addSwitch(context, "4-Corner Calibration Box", "calibration_box", true, d);
        bounds.setOnCheckedChangeListener((b, on) -> {
            b.setText(on ? "4-Corner Calibration Box (ON)" : "4-Corner Calibration Box (OFF)");
            if (this.listener != null) this.listener.onToggleBounds(on);
        });
        Button resetCal = actionButton(context, "RESET 4-CORNER CALIBRATION", d);
        resetCal.setOnClickListener(v -> {
            if (this.listener != null) this.listener.onResetCalibration();
            android.widget.Toast.makeText(context,
                    "Calibration reset requested", android.widget.Toast.LENGTH_SHORT).show();
        });
        panelContainer.addView(resetCal);

        SwitchCompat floating = addSwitch(context, "Floating Menu (available)", "floating_menu", true, d);
        floating.setEnabled(false);

        Button bounce = actionButton(context, "Cushion bounces: " + currentBounces, d);
        bounce.setOnClickListener(v -> {
            currentBounces = (currentBounces % 4) + 1;
            bounce.setText("Cushion bounces: " + currentBounces);
            if (this.listener != null) this.listener.onCycleBounces(currentBounces);
        });
        panelContainer.addView(bounce);

        addDivider(panelContainer, d);
        addSection(context, "SETTINGS / DIAGNOSTICS", d);
        diagnosticsText = new TextView(context);
        diagnosticsText.setTextColor(Color.LTGRAY);
        diagnosticsText.setTextSize(11f);
        diagnosticsText.setText("Touch diagnostics: waiting for first tap");
        diagnosticsText.setPadding(0, Math.round(5 * d), 0, Math.round(5 * d));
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

        ScrollView scroll = new ScrollView(context);
        scroll.setFillViewport(false);
        scroll.setVerticalScrollBarEnabled(true);
        scroll.addView(panelContainer, new ScrollView.LayoutParams(
                ScrollView.LayoutParams.WRAP_CONTENT, ScrollView.LayoutParams.WRAP_CONTENT));
        int maxPanelHeight = Math.max(Math.round(220f * d),
                Math.round(context.getResources().getDisplayMetrics().heightPixels * 0.72f));
        scroll.setLayoutParams(new LayoutParams(panelW, maxPanelHeight));
        addView(floatingBubble);
        addView(scroll);
        scroll.setVisibility(GONE);
        this.panelContainer.setTag(scroll);
    }

    private void attachBubbleDragAndClick(Context context) {
        final int touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        final int[] downRaw = new int[2];
        final int[] downPos = new int[2];
        final boolean[] moved = new boolean[1];

        floatingBubble.setOnTouchListener((v, event) -> {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downRaw[0] = Math.round(event.getRawX());
                    downRaw[1] = Math.round(event.getRawY());
                    downPos[0] = layoutParams.x;
                    downPos[1] = layoutParams.y;
                    moved[0] = false;
                    return true;
                case MotionEvent.ACTION_MOVE:
                    int dx = Math.round(event.getRawX()) - downRaw[0];
                    int dy = Math.round(event.getRawY()) - downRaw[1];
                    if (Math.hypot(dx, dy) > touchSlop) {
                        moved[0] = true;
                    }
                    if (moved[0] && windowManager != null && isAttachedToWindow()) {
                        layoutParams.x = downPos[0] + dx;
                        layoutParams.y = downPos[1] + dy;
                        clampPosition();
                        try {
                            windowManager.updateViewLayout(this, layoutParams);
                        } catch (RuntimeException ignored) {
                        }
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                    if (!moved[0]) {
                        tapCount++;
                        toggleExpanded();
                    }
                    return true;
                default:
                    return false;
            }
        });
    }

    private void toggleExpanded() {
        expanded = !expanded;
        floatingBubble.setVisibility(VISIBLE);
        View scroll = (View) panelContainer.getTag();
        if (scroll != null) scroll.setVisibility(expanded ? VISIBLE : GONE);
        panelContainer.setVisibility(expanded ? VISIBLE : GONE);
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
                if (scroll != null) scroll.setVisibility(GONE);
                panelContainer.setVisibility(GONE);
                floatingBubble.setVisibility(VISIBLE);
                requestLayout();
                try {
                    windowManager.updateViewLayout(this, layoutParams);
                } catch (RuntimeException ignored) {
                }
                android.widget.Toast.makeText(getContext(),
                        "MOD menu failed to expand. Recheck overlay permission.",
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
        int m = Math.round(8 * d);
        layoutParams.x = Math.max(m, Math.min(layoutParams.x, Math.max(m, sw - vw - m)));
        layoutParams.y = Math.max(m, Math.min(layoutParams.y, Math.max(m, sh - vh - m)));
    }

    private SwitchCompat addSwitch(Context c, String label, String key, boolean checked, float d) {
        SwitchCompat sw = new SwitchCompat(c);
        sw.setText(label);
        sw.setTextColor(Color.WHITE);
        sw.setTextSize(12f);
        sw.setPadding(0, Math.round(2 * d), 0, Math.round(2 * d));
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
        t.setPadding(0, Math.round(5 * d), 0, Math.round(3 * d));
        panelContainer.addView(t);
    }

    private static Button actionButton(Context c, String text, float d) {
        Button b = new Button(c);
        b.setText(text);
        b.setTextSize(10.5f);
        b.setAllCaps(false);
        b.setTextColor(Color.WHITE);
        LayoutParams lp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        lp.topMargin = Math.round(3 * d);
        b.setLayoutParams(lp);
        return b;
    }

    private static Button smallButton(Context c, String text, float d) {
        Button b = new Button(c);
        b.setText(text);
        b.setTextSize(9.5f);
        b.setAllCaps(false);
        b.setTextColor(Color.WHITE);
        return b;
    }

    private static void addDivider(LinearLayout parent, float d) {
        View line = new View(parent.getContext());
        line.setBackgroundColor(Color.argb(100, 255, 255, 255));
        LayoutParams lp = new LayoutParams(LayoutParams.MATCH_PARENT, Math.max(1, Math.round(d)));
        lp.topMargin = Math.round(4 * d);
        lp.bottomMargin = Math.round(4 * d);
        parent.addView(line, lp);
    }

    private void updateDiagnostics(Context context) {
        boolean permission = Settings.canDrawOverlays(context);
        diagnosticsText.setText("Touch: received " + tapCount + " MOD tap(s)
"
                + "Menu: " + (expanded ? "OPEN" : "CLOSED") + "
"
                + "Overlay permission: " + (permission ? "GRANTED" : "MISSING") + "
"
                + "Window attached: " + isAttachedToWindow() + "
"
                + "Screen: " + getResources().getDisplayMetrics().widthPixels + " × "
                + getResources().getDisplayMetrics().heightPixels);
    }
}
