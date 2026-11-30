package com.rebase.pooloverlay;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.provider.Settings;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import androidx.appcompat.widget.SwitchCompat;
import java.util.ArrayList;
import java.util.List;

/**
 * Floating Pool MOD menu (v42):
 * - All aim features, auto mix, first-contact aim, and cue-line scan test enabled by default.
 */
public final class FloatingModMenuView extends LinearLayout {
    public interface Listener {
        void onFeatureToggle(String feature, boolean enabled);
        void onCycleBounces(int newBounces);
        void onCycleChainDepth(int newDepth);
        void onResetCalibration();
        void onStopService();
    }

    private final WindowManager windowManager;
    private final WindowManager.LayoutParams layoutParams;
    private final Listener listener;
    private final AimConfig config;
    private final TextView floatingBubble;
    private final LinearLayout panelContainer;
    private final ScrollView scrollContainer;
    private final TextView diagnosticsText;
    private final List<SwitchCompat> managedSwitches = new ArrayList<>();
    private boolean expanded = false;
    private int tapCount = 0;

    public FloatingModMenuView(
            Context context,
            WindowManager wm,
            WindowManager.LayoutParams params,
            AimConfig config,
            Listener listener) {
        super(context);
        this.windowManager = wm;
        this.layoutParams = params;
        this.config = config != null ? config : new AimConfig();
        this.config.enableAll();
        this.listener = listener;
        setOrientation(VERTICAL);
        setClipChildren(false);
        setClipToPadding(false);

        float d = context.getResources().getDisplayMetrics().density;
        int pad = Math.round(10f * d);
        int screenW = Math.max(320, context.getResources().getDisplayMetrics().widthPixels);
        int screenH = Math.max(240, context.getResources().getDisplayMetrics().heightPixels);
        int panelW = Math.max(Math.round(235f * d),
                Math.min(Math.round(310f * d), Math.round(screenW * 0.46f)));

        floatingBubble = new TextView(context);
        floatingBubble.setText("MOD");
        floatingBubble.setTextColor(Color.WHITE);
        floatingBubble.setTextSize(13.5f);
        floatingBubble.setTypeface(Typeface.DEFAULT_BOLD);
        floatingBubble.setGravity(Gravity.CENTER);
        floatingBubble.setClickable(true);
        floatingBubble.setFocusable(false);
        floatingBubble.setContentDescription("Open Pool MOD menu");
        floatingBubble.setElevation(Math.round(8f * d));
        int bubbleSize = Math.round(54f * d);
        floatingBubble.setLayoutParams(new LayoutParams(bubbleSize, bubbleSize));
        GradientDrawable bubbleBg = new GradientDrawable();
        bubbleBg.setShape(GradientDrawable.OVAL);
        bubbleBg.setColor(Color.rgb(0, 175, 95));
        bubbleBg.setStroke(Math.round(2f * d), Color.WHITE);
        floatingBubble.setBackground(bubbleBg);

        panelContainer = new LinearLayout(context);
        panelContainer.setOrientation(VERTICAL);
        panelContainer.setPadding(pad, pad, pad, pad);
        panelContainer.setMinimumWidth(panelW);
        panelContainer.setFocusable(false);
        GradientDrawable panelBg = new GradientDrawable();
        panelBg.setCornerRadius(14f * d);
        panelBg.setColor(Color.argb(246, 16, 21, 30));
        panelBg.setStroke(Math.round(1.5f * d), Color.rgb(0, 225, 135));
        panelContainer.setBackground(panelBg);

        LinearLayout header = new LinearLayout(context);
        header.setOrientation(HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = new TextView(context);
        title.setText("POOL MOD  •  v42");
        title.setTextColor(Color.rgb(0, 255, 145));
        title.setTextSize(14f);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        header.addView(title, new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));
        Button close = smallButton(context, "CLOSE", d);
        close.setOnClickListener(v -> setExpanded(false));
        header.addView(close);
        panelContainer.addView(header);
        addDivider(panelContainer, d);

        Button enableAllBtn = actionButton(context, "AIM ALL ON + AUTO MIX + SCAN TEST", d);
        enableAllBtn.setTextColor(Color.rgb(120, 255, 175));
        enableAllBtn.setOnClickListener(v -> enableAllSwitches(context));
        panelContainer.addView(enableAllBtn);

        addSection(context, "FIRST CONTACT, AIM & AUTO MIX", d);
        addSwitch(context, "Auto Aim (Always ON)", "auto_aim", true, d);
        addSwitch(context, "Auto Mix Chain & Pockets", "auto_mix", true, d);
        addSwitch(context, "White Line to Target Ball", "long_aim", true, d);
        addSwitch(context, "First Contact Aim & Ghost Ring", "first_contact", true, d);
        addSwitch(context, "Next Ball Mix Path", "object_path", true, d);
        addSwitch(context, "Cushion Reflection", "cushion", true, d);
        addSwitch(context, "6-Pocket Alignment & Guide", "pocket", true, d);
        addSwitch(context, "Scan Cue Line Live Test", "scan_line_test", true, d);

        addDivider(panelContainer, d);
        addSection(context, "8-BALL SET RECOGNITION", d);
        addSwitch(context, "Ball Detection (1–15)", "ball_detection", true, d);
        addSwitch(context, "Solid (1–7) / Stripe (9–15)", "solid_stripe", true, d);

        addDivider(panelContainer, d);
        addSection(context, "TABLE & BOUNCE CONTROLS", d);
        addSwitch(context, "4-Corner Table Box", "calibration_box", true, d);

        Button bounceBtn = actionButton(context, "Cushion Bounces: " + this.config.maxBounces, d);
        bounceBtn.setOnClickListener(v -> {
            int next = (this.config.maxBounces % 4) + 1;
            this.config.maxBounces = next;
            bounceBtn.setText("Cushion Bounces: " + next);
            if (this.listener != null) {
                this.listener.onCycleBounces(next);
            }
        });
        panelContainer.addView(bounceBtn);

        Button chainBtn = actionButton(context, "Auto Mix Chain: " + this.config.maxChainDepth + " balls", d);
        chainBtn.setOnClickListener(v -> {
            int nextDepth = (this.config.maxChainDepth % 6) + 1;
            this.config.maxChainDepth = nextDepth;
            chainBtn.setText("Auto Mix Chain: " + nextDepth + " balls");
            if (this.listener != null) {
                this.listener.onCycleChainDepth(nextDepth);
            }
        });
        panelContainer.addView(chainBtn);

        Button resetCal = actionButton(context, "AUTO-DETECT TABLE BOUNDS", d);
        resetCal.setOnClickListener(v -> {
            if (this.listener != null) {
                this.listener.onResetCalibration();
            }
            android.widget.Toast.makeText(
                    context,
                    "Recalibrating table rails & cue line scan...",
                    android.widget.Toast.LENGTH_SHORT
            ).show();
        });
        panelContainer.addView(resetCal);

        addDivider(panelContainer, d);
        addSection(context, "STATUS & DIAGNOSTICS", d);
        diagnosticsText = new TextView(context);
        diagnosticsText.setTextColor(Color.LTGRAY);
        diagnosticsText.setTextSize(11f);
        diagnosticsText.setText("Status: First Contact + Auto Mix + Scan Test ON");
        diagnosticsText.setPadding(0, Math.round(4f * d), 0, Math.round(4f * d));
        panelContainer.addView(diagnosticsText);

        Button diagnostics = actionButton(context, "REFRESH STATUS", d);
        diagnostics.setOnClickListener(v -> updateDiagnostics(context));
        panelContainer.addView(diagnostics);

        Button stop = actionButton(context, "STOP OVERLAY", d);
        stop.setTextColor(Color.rgb(255, 105, 105));
        stop.setOnClickListener(v -> {
            if (this.listener != null) {
                this.listener.onStopService();
            }
        });
        panelContainer.addView(stop);

        scrollContainer = new ScrollView(context);
        scrollContainer.setFillViewport(false);
        scrollContainer.setVerticalScrollBarEnabled(true);
        scrollContainer.addView(panelContainer, new ScrollView.LayoutParams(
                panelW, ScrollView.LayoutParams.WRAP_CONTENT));
        int maxPanelHeight = Math.max(Math.round(210f * d), Math.round(screenH * 0.76f));
        scrollContainer.setLayoutParams(new LayoutParams(panelW, maxPanelHeight));
        scrollContainer.setVisibility(GONE);

        addView(floatingBubble);
        addView(scrollContainer);

        setupBubbleDragAndTap(d);
    }

    private void enableAllSwitches(Context context) {
        config.enableAll();
        for (SwitchCompat sw : managedSwitches) {
            Object tagKey = sw.getTag();
            if (!sw.isChecked()) {
                sw.setChecked(true);
            } else if (tagKey instanceof String && listener != null) {
                listener.onFeatureToggle((String) tagKey, true);
            }
        }
        updateDiagnostics(context);
        android.widget.Toast.makeText(
                context,
                "All Aim, Auto Mix & Cue Scan Test active",
                android.widget.Toast.LENGTH_SHORT
        ).show();
    }

    private void setupBubbleDragAndTap(float density) {
        final float touchSlop = 10f * density;
        floatingBubble.setOnTouchListener(new OnTouchListener() {
            private int startX;
            private int startY;
            private float downRawX;
            private float downRawY;
            private boolean dragged;

            @Override
            public boolean onTouch(View v, MotionEvent event) {
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        startX = layoutParams.x;
                        startY = layoutParams.y;
                        downRawX = event.getRawX();
                        downRawY = event.getRawY();
                        dragged = false;
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        float dx = event.getRawX() - downRawX;
                        float dy = event.getRawY() - downRawY;
                        if (Math.hypot(dx, dy) > touchSlop) {
                            dragged = true;
                        }
                        if (dragged) {
                            layoutParams.x = startX + Math.round(dx);
                            layoutParams.y = startY + Math.round(dy);
                            clampPosition();
                            if (windowManager != null && isAttachedToWindow()) {
                                try {
                                    windowManager.updateViewLayout(FloatingModMenuView.this, layoutParams);
                                } catch (RuntimeException ignored) {
                                }
                            }
                        }
                        return true;
                    case MotionEvent.ACTION_UP:
                        if (!dragged) {
                            tapCount++;
                            v.performClick();
                            setExpanded(!expanded);
                        }
                        return true;
                    default:
                        return false;
                }
            }
        });
    }

    public void setExpanded(boolean open) {
        expanded = open;
        floatingBubble.setVisibility(VISIBLE);
        scrollContainer.setVisibility(expanded ? VISIBLE : GONE);
        measure(
                MeasureSpec.makeMeasureSpec(getResources().getDisplayMetrics().widthPixels, MeasureSpec.AT_MOST),
                MeasureSpec.makeMeasureSpec(getResources().getDisplayMetrics().heightPixels, MeasureSpec.AT_MOST)
        );
        clampPosition();
        if (windowManager != null && isAttachedToWindow()) {
            try {
                windowManager.updateViewLayout(this, layoutParams);
                if (expanded) {
                    updateDiagnostics(getContext());
                }
            } catch (RuntimeException ex) {
                expanded = false;
                scrollContainer.setVisibility(GONE);
                clampPosition();
                try {
                    windowManager.updateViewLayout(this, layoutParams);
                } catch (RuntimeException ignored) {
                }
            }
        }
    }

    private void clampPosition() {
        float d = getResources().getDisplayMetrics().density;
        int sw = Math.max(320, getResources().getDisplayMetrics().widthPixels);
        int sh = Math.max(240, getResources().getDisplayMetrics().heightPixels);
        int bubblePx = Math.round(54f * d);
        int vw = expanded
                ? Math.max(bubblePx, Math.max(getMeasuredWidth(), scrollContainer.getLayoutParams().width))
                : bubblePx;
        int vh = expanded
                ? Math.max(bubblePx, Math.min(sh - Math.round(16f * d), getMeasuredHeight()))
                : bubblePx;
        int margin = Math.round(8f * d);
        layoutParams.x = Math.max(margin, Math.min(layoutParams.x, Math.max(margin, sw - vw - margin)));
        layoutParams.y = Math.max(margin, Math.min(layoutParams.y, Math.max(margin, sh - vh - margin)));
    }

    private SwitchCompat addSwitch(Context c, String label, String key, boolean checked, float d) {
        SwitchCompat sw = new SwitchCompat(c);
        sw.setText(label);
        sw.setTag(key);
        sw.setTextColor(Color.WHITE);
        sw.setTextSize(12f);
        sw.setPadding(0, Math.round(2f * d), 0, Math.round(2f * d));
        sw.setChecked(checked);
        sw.setOnCheckedChangeListener((button, on) -> {
            if (("auto_aim".equals(key) || "auto_mix".equals(key)) && !on) {
                button.setChecked(true);
                config.setFeature(key, true);
                if (listener != null) {
                    listener.onFeatureToggle(key, true);
                }
                return;
            }
            config.setFeature(key, on);
            if (listener != null) {
                listener.onFeatureToggle(key, on);
            }
        });
        panelContainer.addView(sw, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
        managedSwitches.add(sw);
        return sw;
    }

    private void addSection(Context c, String label, float d) {
        TextView t = new TextView(c);
        t.setText(label);
        t.setTextColor(Color.rgb(90, 225, 175));
        t.setTextSize(10.5f);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setPadding(0, Math.round(5f * d), 0, Math.round(3f * d));
        panelContainer.addView(t);
    }

    private static Button actionButton(Context c, String text, float d) {
        Button b = new Button(c);
        b.setText(text);
        b.setTextSize(10.5f);
        b.setAllCaps(false);
        b.setTextColor(Color.WHITE);
        LayoutParams lp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        lp.topMargin = Math.round(3f * d);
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
        lp.topMargin = Math.round(4f * d);
        lp.bottomMargin = Math.round(4f * d);
        parent.addView(line, lp);
    }

    private void updateDiagnostics(Context context) {
        boolean permission = Settings.canDrawOverlays(context);
        diagnosticsText.setText(
                "Menu: " + (expanded ? "OPEN" : "CLOSED") + " • Taps: " + tapCount + "\n"
                + "FirstContactAim: ON | AutoMix: ON | ScanTest: " + (config.scanLineTest ? "ON" : "OFF") + "\n"
                + "Bounces: " + config.maxBounces + " | Chain: " + config.maxChainDepth + " balls\n"
                + "Overlay: " + (permission ? "OK" : "MISSING")
                + " (" + getResources().getDisplayMetrics().widthPixels + "x"
                + getResources().getDisplayMetrics().heightPixels + ")"
        );
    }
}
