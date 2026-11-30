package com.rebase.mloverlay;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.media.projection.MediaProjectionManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Gravity;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

public final class MainActivity extends AppCompatActivity {
    private MediaProjectionManager projectionManager;
    private TextView statusText;

    private final ActivityResultLauncher<String> notificationLauncher =
            registerForActivityResult(new ActivityResultContracts.RequestPermission(), granted ->
                    startOverlayFlow());

    private final ActivityResultLauncher<Intent> overlaySettingsLauncher =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
                if (Settings.canDrawOverlays(this)) {
                    requestCapture();
                } else {
                    statusText.setText("ត្រូវការសិទ្ធិ Display over other apps");
                }
            });

    private final ActivityResultLauncher<Intent> captureLauncher =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
                if (result.getResultCode() == Activity.RESULT_OK && result.getData() != null) {
                    Intent svc = new Intent(this, OverlayService.class);
                    svc.setAction(OverlayService.ACTION_START);
                    svc.putExtra(OverlayService.EXTRA_RESULT_CODE, result.getResultCode());
                    svc.putExtra(OverlayService.EXTRA_RESULT_DATA, result.getData());
                    ContextCompat.startForegroundService(this, svc);
                    statusText.setText("កំពុងដំណើរការ Floating Menu សម្រាប់ Mobile Legends");
                } else {
                    statusText.setText("មិនបានផ្តល់សិទ្ធិ Screen Capture");
                }
            });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        projectionManager = (MediaProjectionManager) getSystemService(MEDIA_PROJECTION_SERVICE);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER);
        int pad = Math.round(24f * getResources().getDisplayMetrics().density);
        root.setPadding(pad, pad, pad, pad);

        statusText = new TextView(this);
        statusText.setText("ML Overlay Helper • រៀបចំសិទ្ធិមុនបើកហ្គេម");
        statusText.setTextSize(15f);

        Button overlayBtn = new Button(this);
        overlayBtn.setText("1. ផ្តល់សិទ្ធិ OVERLAY");
        overlayBtn.setOnClickListener(v -> openOverlayPermission());

        Button startBtn = new Button(this);
        startBtn.setText("2. បើក FLOATING MENU");
        startBtn.setOnClickListener(v -> checkNotifAndStart());

        Button stopBtn = new Button(this);
        stopBtn.setText("3. បិទ FLOATING MENU");
        stopBtn.setOnClickListener(v -> stopOverlay());

        root.addView(statusText);
        root.addView(overlayBtn);
        root.addView(startBtn);
        root.addView(stopBtn);
        setContentView(root);
    }

    private void checkNotifAndStart() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS);
            return;
        }
        startOverlayFlow();
    }

    private void openOverlayPermission() {
        Intent i = new Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:" + getPackageName())
        );
        overlaySettingsLauncher.launch(i);
    }

    private void startOverlayFlow() {
        if (!Settings.canDrawOverlays(this)) {
            openOverlayPermission();
            return;
        }
        requestCapture();
    }

    private void requestCapture() {
        if (projectionManager != null) {
            captureLauncher.launch(projectionManager.createScreenCaptureIntent());
        }
    }

    private void stopOverlay() {
        Intent i = new Intent(this, OverlayService.class);
        i.setAction(OverlayService.ACTION_STOP);
        startService(i);
        statusText.setText("បានបិទ Floating Menu");
    }
}
