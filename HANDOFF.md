# HANDOFF — White Aim Line Tracking + Fast Physics Engine

## Request
- **Keep White Aim Line Tracking**: Track only the white aim line, find contact along the line, do not scan the whole table, and calculate new trajectory when hitting a ball or cushion wall.
- **Use Fast Physics Engine**: Calculate trajectory inside the app, update when ball position changes slightly, and calculate collisions and trajectory continuation.
- **Remove Gemini AI Analysis**: No Gemini AI image/physics analysis or AI advice.
- **Remove Full-table Auto Play**: Remove full-table scanning, ball group recognition, automatic target locking, and automatic shot path finding.
- Deliver the full Android project as a ZIP.

## Changes made
- Deleted Auto Play & Full-table Scanner files:
  - `AutoPlayAccessibilityService.kt`
  - `AutoPlayController.kt`
  - `AutoPlayShotPlanner.kt`
  - `FullTableAutoPlayScanner.kt`
  - `auto_play_accessibility_config.xml`
  - `AutoPlayPlannerTest.kt`
- Removed `AutoPlayAccessibilityService` from `AndroidManifest.xml` and Auto Play strings from `strings.xml`.
- Removed `autoPlayMode`, `AutoPlayPhase`, `PlayerBallGroup`, `AutoShotType`, `HudPlayerStatus`, and `AutoShotPlan` from `Models.kt`, `CalibrationStore.kt`, `OverlayService.kt`, `OverlayView.kt`, `ControlPanelView.kt`, `MainActivity.kt`, `DebugTestScreen.kt`, `AimLineDetector.kt`, and `LocalContactDetector.kt`.
- `OverlayService` now runs strictly in White Aim Line + endpoint-only `LocalContactDetector` (`lineEndpointOnly = true`, `maxSearchBounces = 0`) + in-app `TrajectoryCalculator` (`calculateTwoStage` with up to 4 cushion bounces and post-contact cue/object paths).
- Updated `AppBehaviorTest.kt` to verify `switch_auto_play_mode` is removed while `switch_white_aim_line_mode` remains.
- Verified zero Gemini AI analysis dependencies or calls exist in the project.

## Next verification
On a machine with network access and Android SDK Platform 36 installed, run:
```bash
bash gradlew :app:testDebugUnitTest
bash gradlew :app:assembleDebug
```


## Ghost-ball collision geometry update
- Live first contact uses the detected cue radius plus detected object-ball radius.
- Ghost-ball center is the cue-center ray intersection with the target's expanded circle.
- Object-ball direction and first-contact point use the collision line-of-centers normal; noisy observedObjectDirection no longer overrides physics.
- Added E10/E11 regression tests for conflicting observed direction and unequal ball radii.


## Endpoint-area contact scan removed
- Runtime no longer calls LocalContactDetector.findContactAlongRay from OverlayService.
- No pixel region around the detected white aim-line endpoint is probed for a target ball.
- Runtime forces localContactBall=null and disables local-contact trajectory generation, preventing false CONTACT/Ghost Ball output.
- White Aim Line detection remains active. Full-table ball scanning is a separate future replacement; this change intentionally does not claim object-ball trajectories remain available.
