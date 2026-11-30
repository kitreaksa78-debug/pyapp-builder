package com.rebase.pooloverlay;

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

/**
 * Auto-Permission & Auto-Start Launcher (v43):
 * - Once overlay + notification + screen capture permissions are granted, automatically
 *   launches the MOD overlay with all features enabled by default.
 * - Includes "TEST APP & FEATURES" to view all features and run an immediate simulation test.
 */
public final class MainActivity extends AppCompatActivity {
    private MediaProjectionManager projectionManager;
    private TextView statusText;
    private boolean pendingStartAfterOverlay = false;
    private boolean autoTriggeredOnLaunch = false;

    private final ActivityResultLauncher<Intent> overlayPermissionLauncher =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
                if (!pendingStartAfterOverlay) {
                    return;
                }
                pendingStartAfterOverlay = false;
                if (Settings.canDrawOverlays(this)) {
                    requestScreenCapture();
                } else {
                    statusText.setText("Overlay permission required (Display over other apps)");
                }
            });

    private final ActivityResultLauncher<String> notificationPermissionLauncher =
            registerForActivityResult(new ActivityResultContracts.RequestPermission(), granted -> {
                ensureOverlayThenCapture();
            });

    private final ActivityResultLauncher<Intent> screenCaptureLauncher =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
                if (result.getResultCode() == Activity.RESULT_OK && result.getData() != null) {
                    try {
                        Intent serviceIntent = new Intent(this, ScreenCaptureService.class);
                        serviceIntent.setAction(ScreenCaptureService.ACTION_START);
                        serviceIntent.putExtra(ScreenCaptureService.EXTRA_RESULT_CODE, result.getResultCode());
                        serviceIntent.putExtra(ScreenCaptureService.EXTRA_RESULT_DATA, result.getData());
                        ContextCompat.startForegroundService(this, serviceIntent);
                        statusText.setText("ALL FEATURES AUTO-ACTIVE: First Contact + Auto Mix + Scan");
                    } catch (RuntimeException ex) {
                        statusText.setText("Failed to start overlay: " + ex.getMessage());
                    }
                } else {
                    statusText.setText("Screen capture permission needed to start live overlay");
                }
            });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        projectionManager = (MediaProjectionManager) getSystemService(MEDIA_PROJECTION_SERVICE);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER);
        int pad = (int) (24f * getResources().getDisplayMetrics().density);
        root.setPadding(pad, pad, pad, pad);

        statusText = new TextView(this);
        statusText.setText(Settings.canDrawOverlays(this)
                ? "Permissions ready — all MOD features auto-enabled"
                : "Grant overlay permission — all MOD features turn ON automatically");
        statusText.setTextSize(15f);

        Button grantOverlayButton = new Button(this);
        grantOverlayButton.setText("1. GRANT OVERLAY PERMISSION");
        grantOverlayButton.setOnClickListener(v -> openOverlaySettings());

        Button startButton = new Button(this);
        startButton.setText("2. START MOD (ALL AUTO ON)");
        startButton.setOnClickListener(v -> beginStartFlow());

        Button testAppButton = new Button(this);
        testAppButton.setText("3. TEST APP & VIEW ALL FEATURES");
        testAppButton.setOnClickListener(v ->
                startActivity(new Intent(this, FeatureTestActivity.class)));

        Button stopButton = new Button(this);
        stopButton.setText("STOP OVERLAY");
        stopButton.setOnClickListener(v -> stopOverlayService());

        root.addView(statusText);
        root.addView(grantOverlayButton);
        root.addView(startButton);
        root.addView(testAppButton);
        root.addView(stopButton);
        setContentView(root);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (Settings.canDrawOverlays(this)) {
            if (statusText != null && statusText.getText() != null
                    && statusText.getText().toString().contains("Grant overlay")) {
                statusText.setText("Overlay permission granted — all MOD features auto-enabled");
            }
            if (!autoTriggeredOnLaunch) {
                autoTriggeredOnLaunch = true;
                beginStartFlow();
            }
        }
    }

    private void openOverlaySettings() {
        pendingStartAfterOverlay = true;
        Intent intent = new Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:" + getPackageName())
        );
        try {
            overlayPermissionLauncher.launch(intent);
        } catch (RuntimeException ex) {
            pendingStartAfterOverlay = false;
            statusText.setText("Cannot open overlay settings");
        }
    }

    private void beginStartFlow() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS);
            return;
        }
        ensureOverlayThenCapture();
    }

    private void ensureOverlayThenCapture() {
        if (!Settings.canDrawOverlays(this)) {
            pendingStartAfterOverlay = true;
            statusText.setText("Grant Display over other apps permission");
            Intent intent = new Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + getPackageName())
            );
            try {
                overlayPermissionLauncher.launch(intent);
            } catch (RuntimeException ex) {
                pendingStartAfterOverlay = false;
                statusText.setText("Cannot open overlay settings");
            }
            return;
        }
        requestScreenCapture();
    }

    private void requestScreenCapture() {
        if (projectionManager == null) {
            statusText.setText("MediaProjection unavailable");
            return;
        }
        try {
            screenCaptureLauncher.launch(projectionManager.createScreenCaptureIntent());
        } catch (RuntimeException ex) {
            statusText.setText("Cannot launch screen capture");
        }
    }

    private void stopOverlayService() {
        try {
            Intent stopIntent = new Intent(this, ScreenCaptureService.class);
            stopIntent.setAction(ScreenCaptureService.ACTION_STOP);
            startService(stopIntent);
            statusText.setText("Stopped");
        } catch (RuntimeException ex) {
            statusText.setText("Stop error");
        }
    }
}
