package com.rebase.mloverlay;

public final class ModState {
    public volatile boolean showMinimapCenter = true;
    public volatile boolean showSafeZoneGuide = true;
    public volatile boolean showMatchTimerBadge = true;
    public volatile boolean showQuickNotes = true;
    public volatile boolean minimapProximityReminder = true;
    public volatile long matchStartElapsedMs = 0L;
    public volatile long lastMinimapAlertElapsedMs = 0L;

    public void setAll(boolean enabled) {
        showMinimapCenter = enabled;
        showSafeZoneGuide = enabled;
        showMatchTimerBadge = enabled;
        showQuickNotes = enabled;
        minimapProximityReminder = enabled;
    }
}
