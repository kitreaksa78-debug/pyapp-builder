# PoolAimAssist — revised Android Kotlin project

This project is a local Android screen-capture and visual-analysis prototype. It does not inject code into or modify a game.

## Current functions

- MediaProjection screen capture (about 5 frames/second).
- Floating non-touchable drawing overlay and draggable Calibrate/Stop panel.
- Heuristic table-felt detection: dominant green/blue hue plus largest connected region.
- Ball candidates from coarse color-difference blobs; near-white candidates are treated as cue-ball candidates.
- Six pocket positions estimated from detected table bounds, or manually tapped and saved.
- Direct-shot ghost-ball geometry, with basic checks for other detected balls blocking the cue path or object-ball path.

## Important limitations

This is **not a 100%-accurate or production-validated detector**. The project has no trained 8 Ball Pool model and no dedicated detector for the in-game white aiming line. It does not yet robustly identify every ball number/stripe/solid, pocket mouth geometry, table perspective, spin, power, or bank shots. The table detector can fail on unusual skins, animations, overlays, or low-contrast scenes. Ball blobs can be confused with UI elements or table decorations.

The automatic pocket locations are approximations. For best results, use the floating **Calibrate** action and tap the six pocket centers on the current table. Recalibrate after changing orientation, screen resolution, or table layout. Do not treat a guide as valid unless the detected table outline and ball markers visibly line up with the game.

## Key files

- `CaptureEngine.kt` — MediaProjection/ImageReader screen capture.
- `TableDetector.kt` — felt-region detection; returns a table rectangle or `null`.
- `BallDetector.kt` — candidate ball blob detection and cue-ball color heuristic.
- `CalibrationOverlay.kt` / `CalibrationStore.kt` — manual pocket calibration and local storage.
- `TrajectoryCalculator.kt` — direct-shot ghost-ball geometry and basic obstruction filtering.
- `OverlayView.kt` / `OverlayService.kt` — visual guides and foreground overlay service.

## Build

1. Open the project folder in Android Studio with JDK 17.
2. Allow Gradle sync (Gradle 8.7 / Android Gradle Plugin 8.5.2).
3. Build `app` > `assembleDebug`.
4. Install the generated debug APK from `app/build/outputs/apk/debug/`.

The repository includes a GitHub Actions workflow to build a debug APK on push or manual workflow dispatch.

## Permissions

- Draw over other apps (`SYSTEM_ALERT_WINDOW`) for the floating overlay.
- Screen capture (`MediaProjection`) is requested explicitly by Android at runtime.
- Foreground service and notification permissions for the ongoing capture service.

No Camera, Microphone, Contacts, or Accessibility permission is required.

## Recommended validation

Test with still screenshots first: verify table rectangle, six pocket markers, and ball centers against known positions. Then test several table skins, portrait/landscape layouts, and different screen sizes. Record false positives/false negatives before tuning thresholds. Do not claim 100% accuracy without a representative test set and measured results.

Check the game’s terms before using any third-party overlay or aim-assistance tool.


## Build configuration

This project is configured for JDK 17, Gradle Wrapper 8.7, Android Gradle
Plugin 8.5.2, Kotlin 1.9.24, and Android SDK 34. Build with the checked-in
wrapper (`./gradlew`), not a globally installed Gradle version. The GitHub
Actions workflow prints the wrapper version, compiles Kotlin as a separate
step, and then assembles the debug APK so compiler diagnostics are visible.

If a build still fails, use the first Kotlin diagnostic line beginning with
`e: file:///...`; the generic `Execution failed for task
':app:compileDebugKotlin'` line is only the task summary, not the root cause.
