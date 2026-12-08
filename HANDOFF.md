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


## Ghost-ring false contact fix (wall bounce / ghost ball marked in the wrong place)
- Symptom (8 Ball Pool screenshots): the app's ghost ring + first-contact dot sat about one ball radius BEFORE the game's own ring, and the line after a cushion hit left the wall at the wrong angle.
- Cause found by reading the code and measuring the screenshots: the game's own hollow ghost-ball ring at the end of the white aim line (dark outline) was returned by `LocalContactDetector.findContactAlongRay` as an object ball, so post-contact cue/object paths replaced the clean cushion reflection.
- Fix: `LocalContactDetector.isGameGhostRing()` rejects any candidate within 1.25 radius of the ring centre estimate (`lineEndPoint` and `lineEndPoint + dir*R`). The corridor scan then resumes just past the ring, so a real ball behind the ring can still be found. `OverlayService` also filters the Gemini-sourced ball with the same check; skipped when the aim line is a recovered one (`isRecovered`).
- Tests added: `G1`, `G2` in `LocalContactDetectionTest.kt`.
- NOT built, NOT run: no Kotlin compiler / Android SDK / network in this session. Run `bash gradlew :app:testDebugUnitTest` and then check on the real game.
- Still unknown: whether the real object ball behind the ring is found reliably after the ring is skipped (blue ball on blue felt is the risky case). If it is missed, log `lastAnalysisResult.contactedBall` on that frame.


## Update 2 - ring-anchored contact search (from real screenshot Screenshot_20261208_113023.jpg)
- Measured on the real 1600x720 screenshot: ring centre (656.5, 582.5), ring radius 15.3, purple object ball centre (628.9, 590.1), ring-to-ball distance 28.7 (about 2R).
- `LocalContactDetector.refineGhostRingCenter()`: fits the white ghost ring from pixels (python simulation: error ~2 px, independent of whether `lineEndPoint` is the ring edge or centre).
- `LocalContactDetector.findBallAnchoredToGhostRing()`: sweeps 2R around the ring for a ball-like disc, refines by centroid (excluding the ring), snaps the centre to exactly 2R from the ring. The app ghost ball therefore equals the game's ring. Python simulation of the same algorithm: ball centre error ~4 px, 0 false hits on empty felt.
- Corridor scan stays as fallback. `isGhostRingCandidate()` is used by `OverlayService` for the Gemini-sourced ball.
- Real-screenshot test: `RealGhostRingScreenshotTest` (resource `app/src/test/resources/real_ring_cut_shot_1600x720.jpg`, read via `javax.imageio`).
- NOT built, NOT run (no Kotlin compiler / SDK / network here). Python only simulated the algorithm; Kotlin `isFeltPixel` is looser than the felt test used in the simulation (risk: blue balls on blue felt).
