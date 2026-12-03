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


## Latest white-guideline live mode

The current live pipeline detects the cue ball and the in-game white guideline, then searches only the local collision corridor along that ray for the first object-ball boundary. It does not run full-table ball classification in the live path. The direct shot uses swept-circle collision geometry and a line-of-centres vector for the object-ball path. If no target is found before the first rail, it shows the straight ray to that rail instead of fabricating repeated bank reflections. See `PATCH_NOTES_LIVE_CONTACT.md` for behavior and limitations.
