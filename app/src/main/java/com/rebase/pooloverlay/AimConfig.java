package com.rebase.pooloverlay;

/**
 * Live shared state (v42):
 * - First contact aim, cue-to-target line, auto mix chain, and live scan test are active by default.
 * - autoAim and autoMix stay locked ON even if toggled in UI unless explicitly overridden via dedicated helpers.
 */
public final class AimConfig {
    public volatile boolean autoAim = true;
    public volatile boolean autoMix = true;
    public volatile boolean longAimLine = true;
    public volatile boolean firstContact = true;
    public volatile boolean objectBallPath = true;
    public volatile boolean cushionPrediction = true;
    public volatile boolean pocketPrediction = true;
    public volatile boolean ballDetection = false;
    public volatile boolean solidStripeLabels = true;
    public volatile boolean showCalibrationBox = false;
    public volatile boolean scanLineTest = false;
    public volatile int maxBounces = 2;
    public volatile int maxChainDepth = 4;

    public void enableAll() {
        autoAim = true;
        autoMix = true;
        longAimLine = true;
        firstContact = true;
        objectBallPath = true;
        cushionPrediction = true;
        pocketPrediction = true;
        ballDetection = false;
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
                autoMix = true;
                objectBallPath = true;
                pocketPrediction = true;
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
