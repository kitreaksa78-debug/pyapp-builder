# Pool Overlay — v43

Android screen-analysis overlay for 8 Ball Pool-style table geometry.

## What it does
- Uses Android MediaProjection after the user explicitly approves screen capture.
- Uses `SYSTEM_ALERT_WINDOW` only to draw a transparent, touch-through overlay and floating controls.
- Detects table felt, candidate balls, the white cue ball, and the visible white aiming guide.
- Draws geometric cue-ball, first-contact, object-ball-chain, and cushion predictions.
- Stores four-corner table calibration locally on the device.

## v43 improvements
- Six pocket guides are positioned from the four calibrated table corners (top/bottom midpoints follow the calibrated perspective) rather than from an axis-aligned bounding box.
- Adds a `C` marker for the detected cue ball, alongside numbered object-ball markers.
- Estimates table felt color with per-channel medians from felt-like pixels, reducing contamination from balls and bright highlights.
- Tightens candidate ball aspect-ratio filtering to reduce non-ball components.

## v43 improvements
- Aim-guide detection samples a small perpendicular 3-pixel strip to tolerate anti-aliasing and subpixel alignment.
- Uses 1-degree angular scan steps to reduce CPU work compared with the previous 0.5-degree scan.
- Collision checks use each detected ball's measured radius rather than assuming all balls have exactly the same radius.
- Retains the last reliable aim direction for at most three missed capture frames to reduce flicker; it then clears the prediction.

## Important limitations
- This is a visual aid, not a game-integrated API and not a guaranteed 100% solver.
- Prediction is geometric. It does not currently model spin/English, variable shot power, friction, ball-ball energy transfer, cushion restitution, pocket jaws, or exact game physics.
- The app cannot guarantee accurate detection on every graphics quality, table skin, screen scaling, or device.
- Six pocket markers are estimated from the automatically refined four-corner table geometry; the app does not yet recognize each pocket opening independently from pixels. Check alignment on the actual game screen.
- Android MediaProjection requires the system capture consent prompt; Android may limit background capture according to OS policy.

## Build
Open the `PoolOverlay` folder in Android Studio with Android Gradle Plugin support and build the debug APK.


## v43 updates
- Aim-guide recognition now samples a narrow five-point cross-section and tolerates antialiasing/dark outlines.
- Added an AUTO ALL master switch to enable/disable the complete overlay feature set.
- Reduced expanded menu height to fit short landscape displays and simplified menu visibility updates.
- Six-pocket/table calibration logic is retained from v42.


## v44 — AUTO ALL starts automatically
When the MOD overlay service starts, the master `AUTO ALL • MIX ALL FEATURES`
switch is explicitly enabled and its preset is applied to the overlay. This is
done even if the switch was already visually checked during menu construction.
The master preset enables the supported aim line, long aim line, ball detection,
first contact, object-ball path, cushion prediction, six-pocket markers, and
table bounds. Features requiring unavailable shot-power/spin input remain
unavailable and are not represented as active.
