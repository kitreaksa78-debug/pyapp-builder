# Pool Aim Assist (Android Kotlin)

A native Android Kotlin application that captures the screen via `MediaProjection`, locks table boundaries, tracks only the White Aim Line, detects endpoint contact along the line without scanning the whole table, calculates post-contact and cushion trajectories in-app via the Fast Physics Engine, and renders a transparent overlay with a draggable floating menu.

## Features

- **White Aim Line Tracking**: Tracks only the white aiming line and finds endpoint contact along the ray without full-table scanning.
- **Fast Physics Engine**: Computes post-contact object-ball and cue-ball deflection paths plus cushion reflections in-app (`TrajectoryCalculator`), updating immediately when ball position or aim angle changes slightly (`AimStabilizer` + `LineErrorRecoveryEngine`).
- **No Gemini AI Analysis**: Zero cloud/Gemini AI image or physics analysis; all tracking and physics run locally on-device.
- **No Full-Table Auto Play**: Full-table scanning, ball-group recognition, automatic target locking, and automated touch shooting are removed.

## Architecture

- `MainActivity.kt` — Permission orchestration (`SYSTEM_ALERT_WINDOW`, `POST_NOTIFICATIONS`, `MediaProjection`), live service telemetry, and Debug & Verification Lab entry.
- `OverlayService.kt` — Foreground `mediaProjection` service managing `CaptureEngine`, `OverlayView`, `ControlPanelView`, and `CalibrationOverlay`.
- `CaptureEngine.kt` — Background `HandlerThread` + `VirtualDisplay` + `ImageReader` with stride-aware bitmap copying and rotation/resolution handling.
- `TableDetector.kt` — Locked 4-corner table profile (`1600x720` scaled) and auto-detect fallback with `TablePocketMapper`.
- `AimLineDetector.kt` & `AimStabilizer.kt` & `LineErrorRecoveryEngine.kt` — White Aim Line detection, locked-origin tracking, and subtle-movement/occlusion stabilization.
- `LocalContactDetector.kt` — Endpoint-only contact detection along the white aiming ray.
- `TrajectoryCalculator.kt` — In-app Fast Physics Engine computing cushion reflections, ghost-ball contact geometry, cut angle, and cue/object-ball post-contact paths.
- `OverlayView.kt` — Hardware-friendly Android `Canvas` renderer (`FLAG_NOT_TOUCHABLE`) drawing the White Aim Line and post-contact physics paths.
- `ControlPanelView.kt` — Draggable floating menu with White Aim Line Mode switch, `SAVE`, `4 CORNERS`, `STOP`, and collapse-to-icon behavior.
- `CalibrationOverlay.kt` & `CalibrationStore.kt` — 4-corner manual calibration persisted in `SharedPreferences`.
- `DebugTestScreen.kt` & `SamplePoolScenes.kt` — Visual inspection lab for sample screenshots, Photo Picker device screenshots, and on-device verification suite.

## Build & Test Instructions

### Prerequisites
- JDK 17+
- Android SDK (Compile SDK 36, Min SDK 24)
- Gradle 9.3.1 (or Android Studio)

### Commands
```bash
# Run unit & Robolectric tests
./gradlew :app:testDebugUnitTest

# Run Android Lint
./gradlew :app:lintDebug

# Build debug APK
./gradlew :app:assembleDebug
```

The output APK is generated at `app/build/outputs/apk/debug/app-debug.apk`.
