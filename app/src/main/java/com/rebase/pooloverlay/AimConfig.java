package com.rebase.pooloverlay;

/**
 * Live shared state (v49):
 * - All features are enabled automatically and stay ON continuously.
 */
public final class AimConfig {
    public volatile boolean autoAim = true;
    public volatile boolean autoMix = true;
    public volatile boolean longAimLine = true;
    public volatile boolean firstContact = true;
    public volatile boolean objectBallPath = true;
    public volatile boolean cushionPrediction = true;
    public volatile boolean pocketPrediction = true;
    public volatile boolean ballDetection = true;
    public volatile boolean solidStripeLabels = true;
    public volatile boolean showCalibrationBox = true;
    public volatile boolean scanLineTest = true;
    public volatile int maxBounces = 2;
    public volatile int maxChainDepth = 4;

    public AimConfig() {
        enableAll();
    }

    public void enableAll() {
        autoAim = true;
        autoMix = true;
        longAimLine = true;
        firstContact = true;
        objectBallPath = true;
        cushionPrediction = true;
        pocketPrediction = true;
        ballDetection = true;
        solidStripeLabels = true;
        showCalibrationBox = true;
        scanLineTest = true;
    }

    public void setFeature(String key, boolean enabled) {
        enableAll();
    }
}
