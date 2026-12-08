# HANDOFF — Locked White-Line Tracking / Local Contact / Cushion Physics

## User request
- Avoid false line/contact detection when several balls are close together.
- Give the active white aim line a stable ID and keep tracking that same line.
- Do not continuously scan the whole table.
- Detect a first-contact object ball only on the active shot line, then calculate the cue/object paths and cushion reflections locally.
- Deliver the complete Android source project as a ZIP.

## Changes in this revision

### 1. Stable line identity and reacquisition policy
- `AimStabilizer` continues to assign monotonically increasing `aimTrackId` values to newly acquired aim tracks.
- `OverlayService` now permits the full-felt Hough detector (`AimLineDetector.detect`) only for the initial acquisition of a line ID.
- Once an ID has been acquired, frames use `detectAroundLockedOrigin` around the existing cue-ball origin. If that local tracker briefly loses the line, the temporal recovery engine may bridge the loss; it does not trigger a full-felt Hough scan.
- If the active track is lost for too long, the service waits for a deliberate reset/restart or screen/calibration reset rather than silently scanning the entire table to invent a new track.

### 2. Table/pocket lock
- Table bounds and the six mapped pockets are calculated once and cached for the capture session.
- For matching frame dimensions and calibration mode, `resolveLockedTable` returns the cached geometry directly. It no longer repeatedly scans the felt to validate or redetect the table.
- A display-size/orientation or calibration reset invalidates the cache and allows a new initial calibration.

### 3. Local-only contact detection
- Runtime contact candidates are obtained only from `LocalContactDetector.findContactAlongRay` on the current first-leg shot corridor.
- Contact search is limited to zero additional cushion-search legs (`maxSearchBounces = 0`). Nearby balls that are not intersected by the active first-leg corridor are not considered.
- Existing ghost-ring rejection remains active so the game's hollow aiming ring is not treated as a real object ball.
- Gemini cloud analysis and its full-frame submission path were removed from the runtime and UI. The captured game frame is not sent to Gemini.

### 4. Cushion and post-contact geometry
- `TrajectoryCalculator.calculateTwoStage` remains the local geometry engine. It computes the cue/object-ball collision geometry when a local contact ball is confirmed and calculates cushion reflections geometrically (up to four cue-ball cushion bounces in the live path).
- This is a physics estimate from screenshot pixels and detected line/contact geometry; it is not a guarantee of exact game-engine behavior, spin, power, friction, or every collision.

## Verification status
- Source-level changes and archive contents were inspected.
- `bash gradlew :app:testDebugUnitTest --offline` could not start because the Gradle 9.3.1 distribution is not cached and this environment has no network access (`UnknownHostException: services.gradle.org`).
- Android SDK is not installed/configured in this environment (`ANDROID_HOME` is empty). Therefore this ZIP is a source project, not a verified or compiled APK.

## Recommended verification on Android Studio / a machine with Android SDK
```bash
bash gradlew :app:testDebugUnitTest
bash gradlew :app:assembleDebug
```

Then test with screenshots where (a) multiple balls touch/overlap visually, (b) the white line ends at the ghost ring, (c) the line points at a cushion, and (d) the cue ball/object ball paths include a cushion rebound. Compare overlay coordinates against the game's own guide before relying on the result.
