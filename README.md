# Pool Aim Assist (Android Kotlin)

A native Android Kotlin application that captures the screen via `MediaProjection`, locks table boundaries once per capture session, tracks a stable White Aim Line ID around the cue-ball origin, checks contact only along the active first-leg ray, calculates post-contact and cushion trajectories locally, and renders a transparent overlay with a draggable floating menu.

## Features

- **Stable Line ID Tracking**: Acquires the line once, then follows its ID around the locked cue-ball origin; short losses use temporal recovery instead of a whole-felt Hough reacquisition scan.
- **Locked Table Geometry**: Caches table bounds and six pockets for the capture session; it does not rescan the felt on every frame.
- **Local First-Leg Contact**: Checks candidate balls only in a narrow corridor along the active first-leg aiming ray; it does not search additional cushion legs for other balls.
- **Fast Physics Engine**: Computes post-contact object-ball and cue-ball deflection paths plus cushion reflections in-app (`TrajectoryCalculator`), updating immediately when ball position or aim angle changes slightly (`AimStabilizer` + `LineErrorRecoveryEngine`).
- **Local-only Processing**: No Gemini/cloud image or physics analysis; the game frame stays on-device.
- **No Full-Table Auto Play**: Full-table scanning, ball-group recognition, automatic target locking, and automated touch shooting are removed.

## Architecture

- `MainActivity.kt` — Permission orchestration (`SYSTEM_ALERT_WINDOW`, `POST_NOTIFICATIONS`, `MediaProjection`), live service telemetry, and Debug & Verification Lab entry.
- `OverlayService.kt` — Foreground `mediaProjection` service managing `CaptureEngine`, `OverlayView`, `ControlPanelView`, and `CalibrationOverlay`.
- `CaptureEngine.kt` — Background `HandlerThread` + `VirtualDisplay` + `ImageReader` with stride-aware bitmap copying and rotation/resolution handling.
- `TableDetector.kt` — Initial 4-corner table profile (`1600x720` scaled) and initial auto-detect fallback with `TablePocketMapper`; geometry is cached for the capture session.
- `AimLineDetector.kt` & `AimStabilizer.kt` & `LineErrorRecoveryEngine.kt` — White Aim Line detection, locked-origin tracking, and subtle-movement/occlusion stabilization.
- `LocalContactDetector.kt` — Local first-leg contact candidate detection and ghost-ring rejection along the white aiming ray.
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

## Post-impact-only overlay behavior (2026-12-08)

The overlay renderer no longer draws the pre-impact live aim ray, ghost-ball ring, or first-contact marker. It renders the calculated cue-ball deflection and object-ball path only while `FrameAnalysisResult.localContactDetected` is true and a local contact guide is available.

Important limitation: in the current pipeline, `localContactDetected` means a target ball has been locked in the local impact zone along the detected aim ray. It is not a verified physical collision event from ball motion after the player takes a shot. Therefore the displayed post-impact paths are calculated predictions after the contact point, not measured live post-shot trajectories. Build/runtime validation remains pending.
