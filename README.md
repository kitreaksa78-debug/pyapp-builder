# PoolOverlay with In-Game Floating Mod Menu (Android)

100% offline Android app combining `MediaProjection` screen capture, pure-Java `VisionGeometryTrajectorySolver`, pass-through `OverlayView`, and an interactive draggable `FloatingModMenuView` over 8 Ball Pool.

## Root Gradle Files Included
- `build.gradle`: Root Gradle plugin declaration (`com.android.application` 8.5.2, `apply false`).
- `gradle.properties`: JVM memory (`-Xmx2048m`), UTF-8 encoding, `android.useAndroidX=true`, and `android.nonTransitiveRClass=true`.
- `settings.gradle`: Project name `PoolOverlay` and module `:app`.

## Caveats
- Default `TableCalibration` values are uncalibrated; use **Show Table Box (Calibrate)** + **W/H** buttons in-game to align with your screen.
- Not compiled (`gradle assembleDebug`) or verified on a live device in this sandbox environment.
