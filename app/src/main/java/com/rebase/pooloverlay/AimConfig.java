package com.rebase.pooloverlay;

/**
 * Live shared state (v41):
 * - Live aim and mixed trajectory prediction remain active even before shooting.
 * - All menu switches default to ON so features work immediately without toggling one by one.
 */
public final class AimConfig {
    public volatile boolean autoAim = true;
    public volatile boolean longAimLine = true;
    public volatile boolean firstContact = true;
    public volatile boolean objectBallPath = true;
    public volatile boolean cushionPrediction = true;
    public volatile boolean pocketPrediction = true;
    public volatile boolean ballDetection = true;
    public volatile boolean solidStripeLabels = true;
    public volatile boolean showCalibrationBox = true;
    public volatile int maxBounces = 2;
    public volatile int maxChainDepth = 4;

    public void enableAll() {
        autoAim = true;
        longAimLine = true;
        firstContact = true;
        objectBallPath = true;
        cushionPrediction = true;
        pocketPrediction = true;
        ballDetection = true;
        solidStripeLabels = true;
        showCalibrationBox = true;
    }

    public void setFeature(String key, boolean enabled) {
        if (key == null) return;
        switch (key) {
            case "auto_aim":
                autoAim = enabled;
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
            default:
                break;
        }
    }
}
