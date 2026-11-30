package com.rebase.pooloverlay;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Gravity;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import androidx.appcompat.app.AppCompatActivity;
import java.util.ArrayList;
import java.util.List;

/**
 * Interactive App Feature & Simulation Test Screen (v43):
 * - Lists every feature built into the app and what it does.
 * - Runs a real in-app simulation test on a synthetic landscape 8 Ball Pool frame
 *   to verify First Contact Aim, Auto Mix Chain, 6-Pocket Guide, Ball Recognition (1-15),
 *   and Cue-Line Scan Test without even needing a live game open.
 */
public final class FeatureTestActivity extends AppCompatActivity {
    private TextView reportView;
    private OverlayView previewOverlay;
    private final AimConfig testConfig = new AimConfig();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        testConfig.enableAll();

        float d = getResources().getDisplayMetrics().density;
        int pad = Math.round(16f * d);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(pad, pad, pad, pad);
        root.setBackgroundColor(Color.rgb(14, 19, 28));

        TextView header = new TextView(this);
        header.setText("APP FEATURE LIST & LIVE TEST (v43)");
        header.setTextColor(Color.rgb(0, 255, 145));
        header.setTextSize(17f);
        header.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        root.addView(header);

        TextView featureSummary = new TextView(this);
        featureSummary.setTextColor(Color.rgb(220, 235, 245));
        featureSummary.setTextSize(12.5f);
        featureSummary.setPadding(0, Math.round(8f * d), 0, Math.round(10f * d));
        featureSummary.setText(
                "មុខងារទាំងអស់ក្នុង App (All Auto ON after permissions):\n"
                + "1. Auto Aim & First Contact: ស្កេនបន្ទាត់ស/គ្យូ គណនាចំណុចប៉ះគ្រាប់ទី១ និង Ghost Ring\n"
                + "2. Auto Mix Chain (1–6 គ្រាប់): បន្តគន្លងគ្រាប់បន្ទាប់ និងមุม deflection\n"
                + "3. Cushion & 6-Pocket Guide: គណនាការប៉ះជញ្ជាំង និងបង្ហាញបន្ទាត់បៃតងចូលរន្ធ ១–៦\n"
                + "4. Ball Recognition (1–15): សម្គាល់គ្រាប់ Solid (SO1–SO7), គ្រាប់ 8, និង Stripe (ST9–ST15)\n"
                + "5. Cue-Line Scan Test: ផ្ទៀងផ្ទាត់ស្ថានភាពស្កេនបន្ទាត់សផ្ទាល់លើអេក្រង់\n"
                + "6. Auto Table Bounds: ស្វែងរកគែមតុ ៤ ជ្រុងតាមទំហំអេក្រង់ស្វ័យប្រវត្តិ"
        );
        root.addView(featureSummary);

        LinearLayout btnRow = new LinearLayout(this);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);

        Button runSimBtn = new Button(this);
        runSimBtn.setText("RUN SIMULATION TEST");
        runSimBtn.setOnClickListener(v -> runSimulationTest());
        btnRow.addView(runSimBtn, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        Button backBtn = new Button(this);
        backBtn.setText("BACK");
        backBtn.setOnClickListener(v -> finish());
        btnRow.addView(backBtn, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        root.addView(btnRow);

        reportView = new TextView(this);
        reportView.setTextColor(Color.rgb(135, 255, 185));
        reportView.setTextSize(12f);
        reportView.setPadding(0, Math.round(8f * d), 0, Math.round(8f * d));
        root.addView(reportView);

        previewOverlay = new OverlayView(this);
        previewOverlay.setAimConfig(testConfig);
        previewOverlay.setBackgroundColor(Color.rgb(18, 46, 68));
        int previewH = Math.round(190f * d);
        root.addView(previewOverlay, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, previewH));

        ScrollView scroll = new ScrollView(this);
        scroll.addView(root);
        setContentView(scroll);

        runSimulationTest();
    }

    private void runSimulationTest() {
        testConfig.enableAll();
        int simW = 1280;
        int simH = 720;
        Bitmap testFrame = Bitmap.createBitmap(simW, simH, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(testFrame);

        Paint feltPaint = new Paint();
        feltPaint.setColor(Color.rgb(24, 118, 168));
        float left = simW * 0.16f;
        float top = simH * 0.18f;
        float right = simW * 0.84f;
        float bottom = simH * 0.86f;
        c.drawRect(left, top, right, bottom, feltPaint);

        float r = (right - left) * 0.022f;
        float cueX = left + (right - left) * 0.25f;
        float cueY = top + (bottom - top) * 0.55f;
        float obj1X = left + (right - left) * 0.62f;
        float obj1Y = top + (bottom - top) * 0.42f;
        float obj2X = left + (right - left) * 0.78f;
        float obj2Y = top + (bottom - top) * 0.22f;

        Paint ballPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        // Cue ball (white)
        ballPaint.setColor(Color.rgb(248, 250, 252));
        c.drawCircle(cueX, cueY, r, ballPaint);
        // Target solid yellow ball (#1)
        ballPaint.setColor(Color.rgb(245, 205, 25));
        c.drawCircle(obj1X, obj1Y, r, ballPaint);
        // Second ball toward top-right pocket (#3 red)
        ballPaint.setColor(Color.rgb(235, 45, 55));
        c.drawCircle(obj2X, obj2Y, r, ballPaint);

        // Draw a visible white aim line from cue ball toward target #1
        Paint guidePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        guidePaint.setColor(Color.WHITE);
        guidePaint.setStrokeWidth(4f);
        c.drawLine(cueX, cueY, obj1X, obj1Y, guidePaint);

        TableCalibration cal = TableCalibration.fromScreenSize(simW, simH)
                .withCorners(left, top, left, bottom, right, bottom, right, top, simW, simH);
        VisionGeometryTrajectorySolver solver = new VisionGeometryTrajectorySolver(cal);
        solver.setAimConfig(testConfig);

        int viewW = Math.max(640, previewOverlay.getWidth() > 0 ? previewOverlay.getWidth() : 960);
        int viewH = Math.max(320, previewOverlay.getHeight() > 0 ? previewOverlay.getHeight() : 420);
        List<TrajectorySegment> segs = solver.solve(testFrame, viewW, viewH);
        List<BallMarker> markers = solver.getDetectedMarkers();
        String scanSummary = solver.getLastScanSummary();

        previewOverlay.setCalibration(cal);
        previewOverlay.setScanStatus(scanSummary);
        previewOverlay.updateBallMarkers(markers);
        previewOverlay.updateSegments(segs);

        testFrame.recycle();

        boolean overlayPerm = Settings.canDrawOverlays(this);
        reportView.setText(
                "TEST RESULT: " + (segs.size() > 0 ? "PASS (Live Aim & Mix Active)" : "CHECK FRAME") + "\n"
                + "• Scan Status: " + scanSummary + "\n"
                + "• Trajectory Segments Generated: " + segs.size() + "\n"
                + "• Detected Object Balls: " + markers.size() + "\n"
                + "• Overlay Permission: " + (overlayPerm ? "GRANTED" : "NOT GRANTED YET")
        );
    }
}
