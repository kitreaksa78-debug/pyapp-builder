# Pool Aim Assist (Android Kotlin)

A native Android Kotlin application that captures the screen via `MediaProjection`, detects pool table boundaries and six pockets using HSV/geometry analysis, identifies cue/solid/striped/8-balls with Google ML Kit OCR numbering, calculates ghost-ball & cushion reflection trajectories, and renders a non-intercepting transparent overlay with a draggable floating MOD menu.

## Architecture

- `MainActivity.kt` — Permission orchestration (`SYSTEM_ALERT_WINDOW`, `POST_NOTIFICATIONS`, `MediaProjection`), live service telemetry, and Debug & Verification Lab entry.
- `OverlayService.kt` — Foreground `mediaProjection` service managing `CaptureEngine`, `OverlayView`, `ControlPanelView`, and `CalibrationOverlay` without duplicate instances.
- `CaptureEngine.kt` — Background `HandlerThread` + `VirtualDisplay` + `ImageReader` (~5 FPS configurable) with stride-aware bitmap copying and rotation/resolution handling.
- `TableDetector.kt` — Dominant felt clustering, rectangular boundary refinement, temporal smoothing, and `SixPocketDetector` with independent darkness/edge/rail/shape confidence scoring (`1/6`–`6/6`).
- `BallDetector.kt` — Playable-area foreground segmentation, aiming-line & cue-stick rejection, distance-peak cluster splitting for touching balls, color classification, and ML Kit `BallOcrRecognizer` (`1–15` validation + temporal confirmation).
- `TrajectoryCalculator.kt` — Ghost-ball contact math, cut-angle filtering/sorting, ball-path collision blocking, and multi-bounce rail cushion reflection.
- `OverlayView.kt` — Hardware-friendly Android `Canvas` renderer (`FLAG_NOT_TOUCHABLE`) drawing only features enabled in the MOD menu.
- `ControlPanelView.kt` — Draggable floating MOD menu with `AUTO ALL`, 7 independent switches, `SAVE`, `CALIBRATE`, `STOP`, and collapse-to-icon behavior.
- `CalibrationOverlay.kt` & `CalibrationStore.kt` — Sequential 6-pocket manual fallback calibration persisted in `SharedPreferences` with layout compatibility checks.
- `DebugTestScreen.kt` & `SamplePoolScenes.kt` — Visual inspection lab for sample screenshots, Photo Picker device screenshots, and on-device verification suite.

## Build & Test Instructions

### Prerequisites
- JDK 17+
- Android SDK (Compile SDK 36, Min SDK 24)
- Gradle 9.3.1 (or Android Studio)

### Commands
```bash
# Run unit & Robolectric tests
gradle :app:testDebugUnitTest

# Run Android Lint
gradle :app:lintDebug

# Build debug APK
gradle :app:assembleDebug
```

The output APK is generated at `app/build/outputs/apk/debug/app-debug.apk`.


## Combined PoolGuideline mode

This project also includes the manual PoolGuideline overlay mode:
- Start it from the dashboard using **START GUIDELINE**.
- Stop it using **STOP GUIDELINE**.
- It uses the original Normal / Trickshot / NineBall overlay views and remains separate from the live screen-analysis service.
- Overlay permission is required.

The two systems are combined in one Android application, but their detection and drawing systems are not a single fused algorithm. Accuracy depends on device resolution, table layout, game UI changes, and manual calibration. No 100% accuracy guarantee is made.

## Build compatibility
- Android Gradle Plugin: 8.13.2
- Gradle wrapper: 8.14.3
- Kotlin Android and Kotlin Compose plugins are both applied.
