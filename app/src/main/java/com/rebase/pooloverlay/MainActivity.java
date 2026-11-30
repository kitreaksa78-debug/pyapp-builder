package com.rebase.pooloverlay;

import android.Manifest;
import android.app.Activity;
import android.app.ActivityManager;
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
 * Clean launcher UI: checks overlay permission and starts screen-capture overlay safely.
 */
public final class MainActivity extends AppCompatActivity {
    private MediaProjectionManager projectionManager;
    private TextView statusText;
    private boolean pendingStartAfterOverlay = false;
    private boolean modActive = false;
    private Button modToggleButton;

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
                        modActive = true;
                        updateModButton();
                        statusText.setText("MOD ON • supported features enabled automatically");
                    } catch (RuntimeException ex) {
                        statusText.setText("Failed to start overlay: " + ex.getMessage());
                    }
                } else {
                    statusText.setText("Screen capture denied");
                    modActive = false;
                    updateModButton();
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
                ? "Overlay permission granted — ready"
                : "Grant Display over other apps permission first");
        statusText.setTextSize(15f);

        Button grantOverlayButton = new Button(this);
        grantOverlayButton.setText("OVERLAY PERMISSION");
        grantOverlayButton.setOnClickListener(v -> openOverlaySettings());

        modToggleButton = new Button(this);
        updateModButton();
        modToggleButton.setOnClickListener(v -> {
            if (modActive) {
                stopOverlayService();
            } else {
                beginStartFlow();
            }
        });

        root.addView(statusText);
        root.addView(grantOverlayButton);
        root.addView(modToggleButton);
        setContentView(root);

        // Start the live aim overlay automatically when the launcher app opens.
        // Android still requires the user to approve each new MediaProjection session.
        root.post(() -> {
            if (isScreenCaptureServiceRunning()) {
                modActive = true;
                updateModButton();
                statusText.setText("MOD ON • live aim overlay is already running");
            } else {
                beginStartFlow();
            }
        });
    }

    @SuppressWarnings("deprecation")
    private boolean isScreenCaptureServiceRunning() {
        ActivityManager manager = (ActivityManager) getSystemService(ACTIVITY_SERVICE);
        if (manager == null) return false;
        for (ActivityManager.RunningServiceInfo service : manager.getRunningServices(Integer.MAX_VALUE)) {
            if (ScreenCaptureService.class.getName().equals(service.service.getClassName())) {
                return true;
            }
        }
        return false;
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (Settings.canDrawOverlays(this) && statusText != null && statusText.getText() != null
                && statusText.getText().toString().contains("Grant Display")) {
            statusText.setText("Overlay permission granted — ready");
        }
    }

    private void openOverlaySettings() {
        pendingStartAfterOverlay = false;
        Intent intent = new Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:" + getPackageName())
        );
        try {
            overlayPermissionLauncher.launch(intent);
        } catch (RuntimeException ex) {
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

    private void updateModButton() {
        if (modToggleButton != null) {
            modToggleButton.setText(modActive ? "MOD OFF" : "MOD ON");
        }
    }

    private void stopOverlayService() {
        try {
            Intent stopIntent = new Intent(this, ScreenCaptureService.class);
            stopIntent.setAction(ScreenCaptureService.ACTION_STOP);
            startService(stopIntent);
            modActive = false;
            updateModButton();
            statusText.setText("MOD OFF • overlay stopped");
        } catch (RuntimeException ex) {
            statusText.setText("Stop error");
        }
    }
}
