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


## Motion contact tracking update

This build adds a local post-contact tracking stage:

- `BallMotionTracker.kt` captures a small appearance template for the object ball found by the existing local contact detector.
- When the live aim line disappears, it searches a limited area around the last known ball position and records consecutive ball centers.
- After at least two moving frames, the overlay draws the observed motion trail and a short dashed velocity projection to the table boundary.
- The tracker runs on the device using MediaProjection frames. It does not access, modify, or inject into the game process or game memory.

This is a lightweight prototype. Accuracy depends on screen-capture quality, table calibration, ball visibility, frame rate, and how much the ball appearance changes. It can lose the track when balls overlap, the game hides screen capture, or visual effects cover the ball. The projected segment is a short straight-line estimate; it is not a verified full physics simulation with spin, friction, or cushion response.


## aim 8pallpool Robot
The app includes a named robot coordinator (`Aim8BallPoolRobot`) that locks a contact target only when the live white aim line and local contact detector agree, then follows that ball after the shot using on-screen pixels. See `MOTION_CONTACT_KM.md` for behavior and limitations.
