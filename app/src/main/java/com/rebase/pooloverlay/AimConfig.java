package com.rebase.pooloverlay;

/**
 * Real-Time Trajectory Overlay Config (v51):
 * - Computes live cue aim, first contact, hit-ball deflection/pocket line, and cushion reflection
 *   in real time as the cue line moves.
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
        enableRealTimeLines();
    }

    public void enableAll() {
        enableRealTimeLines();
    }

    public void enableRealTimeLines() {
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
            case "long_aim":
                longAimLine = enabled;
                break;
            case "first_contact":
                firstContact = enabled;
                break;
            case "object_path":
                objectBallPath = enabled;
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
