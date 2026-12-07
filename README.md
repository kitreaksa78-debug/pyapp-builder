# Pool Aim Assist (Android Kotlin)

A native Android Kotlin application that captures the screen via `MediaProjection`, detects pool table boundaries and six pockets, tracks the White Aim Line, checks only its endpoint region for contact during manual aiming, calculates estimated post-contact paths, and renders a transparent overlay with a draggable floating menu. Auto Play is a separate mode that uses full-table ball and HUD scanning.

## Architecture

- `MainActivity.kt` — Permission orchestration (`SYSTEM_ALERT_WINDOW`, `POST_NOTIFICATIONS`, `MediaProjection`), live service telemetry, and Debug & Verification Lab entry.
- `OverlayService.kt` — Foreground `mediaProjection` service managing `CaptureEngine`, `OverlayView`, `ControlPanelView`, and `CalibrationOverlay` without duplicate instances.
- `CaptureEngine.kt` — Background `HandlerThread` + `VirtualDisplay` + `ImageReader` (~5 FPS configurable) with stride-aware bitmap copying and rotation/resolution handling.
- `TableDetector.kt` — Dominant felt clustering, rectangular boundary refinement, temporal smoothing, and `SixPocketDetector` with independent darkness/edge/rail/shape confidence scoring (`1/6`–`6/6`).
- `BallDetector.kt` — Playable-area foreground segmentation, aiming-line & cue-stick rejection, distance-peak cluster splitting for touching balls, color classification, and ML Kit `BallOcrRecognizer` (`1–15` validation + temporal confirmation).
- `TrajectoryCalculator.kt` — Estimates ghost-ball contact geometry, cut angle, and cue/object-ball cushion paths from the detected endpoint contact. Results depend on image detection and calibration quality.
- `OverlayView.kt` — Hardware-friendly Android `Canvas` renderer (`FLAG_NOT_TOUCHABLE`) drawing only features enabled in the MOD menu.
- `ControlPanelView.kt` — Draggable floating menu with White Aim Line and Auto Play switches, `SAVE`, `CALIBRATE`, `STOP`, and collapse-to-icon behavior. Endpoint contact tracking is automatic and has no separate switch.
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
