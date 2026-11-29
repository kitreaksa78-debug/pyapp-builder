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
 * Clean launcher UI: starts the auto-scaling screen overlay immediately without needing
 * to open or tap the floating mod menu.
 */
public final class MainActivity extends AppCompatActivity {
    private MediaProjectionManager projectionManager;
    private TextView statusText;

    private final ActivityResultLauncher<Intent> overlayPermissionLauncher =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
                if (Settings.canDrawOverlays(this)) {
                    requestScreenCapture();
                } else {
                    statusText.setText("Overlay permission required");
                }
            });

    private final ActivityResultLauncher<String> notificationPermissionLauncher =
            registerForActivityResult(new ActivityResultContracts.RequestPermission(), granted -> {
                ensureOverlayThenCapture();
            });

    private final ActivityResultLauncher<Intent> screenCaptureLauncher =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
                if (result.getResultCode() == Activity.RESULT_OK && result.getData() != null) {
                    Intent serviceIntent = new Intent(this, ScreenCaptureService.class);
                    serviceIntent.setAction(ScreenCaptureService.ACTION_START);
                    serviceIntent.putExtra(ScreenCaptureService.EXTRA_RESULT_CODE, result.getResultCode());
                    serviceIntent.putExtra(ScreenCaptureService.EXTRA_RESULT_DATA, result.getData());
                    ContextCompat.startForegroundService(this, serviceIntent);
                    statusText.setText("Overlay running automatically (open 8 Ball Pool)");
                } else {
                    statusText.setText("Screen capture denied");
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
        statusText.setText("Auto-scaling overlay ready");
        statusText.setTextSize(16f);

        Button startButton = new Button(this);
        startButton.setText("START OVERLAY");
        startButton.setOnClickListener(v -> beginStartFlow());

        Button stopButton = new Button(this);
        stopButton.setText("STOP OVERLAY");
        stopButton.setOnClickListener(v -> stopOverlayService());

        root.addView(statusText);
        root.addView(startButton);
        root.addView(stopButton);
        setContentView(root);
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
            statusText.setText("Grant overlay permission");
            Intent intent = new Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + getPackageName())
            );
            overlayPermissionLauncher.launch(intent);
            return;
        }
        requestScreenCapture();
    }

    private void requestScreenCapture() {
        if (projectionManager == null) {
            statusText.setText("MediaProjection unavailable");
            return;
        }
        screenCaptureLauncher.launch(projectionManager.createScreenCaptureIntent());
    }

    private void stopOverlayService() {
        Intent stopIntent = new Intent(this, ScreenCaptureService.class);
        stopIntent.setAction(ScreenCaptureService.ACTION_STOP);
        startService(stopIntent);
        statusText.setText("Stopped");
    }
}
