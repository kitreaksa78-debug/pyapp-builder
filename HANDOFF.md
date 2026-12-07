# HANDOFF — White Aim Line / Endpoint Contact / Auto Play

## Request
Remove the separate Local Contact Mode control. Keep endpoint-only contact detection automatically tied to White Aim Line. Keep Auto Play separate and retain its full-table ball/HUD scanner. Remove unused screenshot imagery from the ZIP. Deliver the full Android project.

## Facts from source inspection
- `OverlayService` runs `LocalContactDetector.findContactAlongRay(...)` with `lineEndpointOnly = !settings.autoPlayMode` for manual White Aim Line use.
- `AutoPlayController` owns a `FullTableAutoPlayScanner`; its `step(...)` calls `inspectHudAndTable(...)`, which scans the playable felt and reads the HUD.
- `AimStabilizer` maintains `aimTrackId`, stabilizes contact centers and observed object direction, and briefly holds a recent contact only while the aim still intersects it.
- `TrajectoryCalculator.calculateTwoStage(...)` derives object-ball and cue-ball post-contact paths from the detected local target. It is an estimate based on screen detections, not a guarantee of pocketing.

## Changes made
- Removed Local Contact Mode switch from `ControlPanelView`.
- Removed Local Contact Mode chip from `DebugTestScreen`.
- Endpoint contact tracking is enabled automatically when White Aim Line or Auto Play is enabled.
- Runtime no longer reads the legacy `localContactMode` flag to decide whether to detect or render endpoint contact.
- Legacy preference is normalized to `true` when settings load and when the floating panel receives settings.
- Updated behavior tests and README.
- Removed unreferenced screenshot JPGs from `public/assets/aistudio` and `.aistudio` generated media logs. Kept app launcher artwork and source test files.

## Build and tests
- JDK observed: OpenJDK 21.0.12.
- `./gradlew :app:testDebugUnitTest --no-daemon` could not start because the wrapper script lacks executable permission (exit 126).
- `bash gradlew :app:testDebugUnitTest --no-daemon` started the wrapper but failed to download Gradle 9.3.1 because DNS/network access to `services.gradle.org` is unavailable (exit 1).
- No Android SDK / `android.jar` was found in the inspected environment.
- Unit tests, APK build, and in-game verification have not run.

## Next verification
On a machine with network access and Android SDK Platform 36.1 installed, run:
```bash
bash gradlew :app:testDebugUnitTest
bash gradlew :app:assembleDebug
```
Then test on the exact target game/device: confirm the white line remains stable while rotating, endpoint contact appears only at the ray endpoint, a new aim track replaces old paths, and Auto Play's full-table scanner correctly identifies HUD turn/group and ball centers. No 100% pocketing accuracy is claimed.
