package com.rebase.pooloverlay;

/**
 * Pure Real White-Line Aim State (v50):
 * - Removes auto-target / easy-shot guessing.
 * - Computes trajectory strictly along the real white aim line / cue direction from the cue ball,
 *   and reveals the hit ball / cushion deflection path only when the cue line actually strikes a ball or rail.
 */
public final class AimConfig {
    public volatile boolean autoAim = true;
    public volatile boolean autoMix = false;
    public volatile boolean longAimLine = true;
    public volatile boolean firstContact = true;
    public volatile boolean objectBallPath = true;
    public volatile boolean cushionPrediction = true;
    public volatile boolean pocketPrediction = true;
    public volatile boolean ballDetection = true;
    public volatile boolean solidStripeLabels = true;
    public volatile boolean showCalibrationBox = false;
    public volatile boolean scanLineTest = false;
    public volatile int maxBounces = 3;
    public volatile int maxChainDepth = 1;

    public AimConfig() {
        enableRealAimOnly();
    }

    public void enableAll() {
        enableRealAimOnly();
    }

    public void enableRealAimOnly() {
        autoAim = true;
        autoMix = false;
        longAimLine = true;
        firstContact = true;
        objectBallPath = true;
        cushionPrediction = true;
        pocketPrediction = true;
        ballDetection = true;
        solidStripeLabels = true;
        showCalibrationBox = false;
        scanLineTest = false;
    }

    public void setFeature(String key, boolean enabled) {
        if (key == null) return;
        switch (key) {
            case "auto_aim":
                autoAim = true;
                break;
            case "auto_mix":
            case "object_path":
                autoMix = false;
                objectBallPath = enabled;
                break;
            case "long_aim":
                longAimLine = enabled;
                break;
            case "first_contact":
                firstContact = enabled;
                break;
            case "cushion":
                cushionPrediction = enabled;
                break;
            case "pocket":
                pocketPrediction = enabled;
                break;
            case "ball_detection":
                ballDetection = enabled;
                break;
            case "solid_stripe":
                solidStripeLabels = enabled;
                break;
            case "calibration_box":
                showCalibrationBox = enabled;
                break;
            case "scan_line_test":
                scanLineTest = enabled;
                break;
            default:
                break;
        }
    }
}
