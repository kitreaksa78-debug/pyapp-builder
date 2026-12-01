# PoolOverlay — Device-Calibrated 8 Ball Pool White Cue Aim App (v30)

- Reads real screen dimensions directly from the user's Android device (`getCurrentWindowMetrics` / `getRealSize`).
- Auto-detects actual pool table bounds on the device screen and saves calibration locally in `SharedPreferences` for reuse.
- Enforces strict white cue ball filtering (`isStrictWhiteCueBall`) so striped balls, solids, or other objects are not mistaken for the cue ball.
\n\n## v33 MOD tap reliability fix\n- MOD bubble uses an explicit click listener instead of a drag/tap gesture handler.\n- Menu overlay uses NOT_TOUCH_MODAL so touches outside the MOD window continue to the game.\n- Expanded panel is clamped to the visible display bounds.\n\n\n## v34 MOD touch-target and window recovery\n- Enlarges the MOD tap target to 58dp.\n- Handles ACTION_DOWN/ACTION_UP explicitly and calls performClick().\n- Logs WindowManager update failures and restores the bubble if expansion fails.\n- Places the MOD touch target inward from the right edge in landscape.\n\n\n## v35 extended trajectory and first-contact target\n- Cue-ball ray still terminates at the first detected ball/cushion using circle collision geometry.\n- First contacted object ball is marked with a yellow target ring.\n- Object-ball path is extended to the next detected ball or table cushion, rather than a fixed 16-radius stub.\n- Cue-ball tangent path is extended to the table cushion.\n- Predictions depend on screen-based ball detection and calibrated table bounds; they are not the game's internal physics state.\n\n\n## v36 MOD menu window/touch correction (source update)\n- Replaces custom ACTION_DOWN/ACTION_UP interception with Android's standard clickable TextView dispatch.\n- Keeps the MOD bubble visible while the panel expands, so the touch target does not disappear during window resize.\n- Resizes the existing overlay window after layout measurement and reports WindowManager update failure.\n- Positions the window using the expanded panel width so the panel starts within the display bounds.\n- The existing menu controls remain Auto Aim, 4-Corner Box, Bounces, and Stop; other proposed features are not implemented in this source.\n- Build/test on the target Android device is still required.\n
## v37 Full MOD menu

- Adds grouped menu controls for Auto Aim, Long Aim Line, Ball Detection 1–15, Solid/Stripe labels, First Contact, Object Ball Path, Cushion Prediction, 4-Corner Calibration Box, Floating Menu, Settings/Diagnostics, and Touch Diagnostics.
- Wires drawing toggles to OverlayView and adds a reset-to-device-screen calibration action.
- MOD menu is a separate touchable overlay window; trajectory canvas remains FLAG_NOT_TOUCHABLE so it cannot intercept the MOD tap.
- Pocket Prediction and Power Guide controls are shown as unavailable/unchecked because the current vision solver does not yet calculate pocket entry or shot power. Do not treat those as implemented.
- Ball labels are based on the current color/white-ratio heuristic; not guaranteed OCR of printed ball numbers.
- Build and test on device before relying on touch or trajectory accuracy.

## v38 live multi-ball chain prediction

- Extends the first object-ball prediction into a bounded chain of successive object-ball contacts (up to 12 contact levels).
- Each newly struck ball is projected along the line of centres at impact; detected balls are marked as visited to avoid collision loops.
- Predicted object-ball paths are drawn using each moving ball's detected color; contacts are marked at the detected target centre; rail segments use cyan.
- The solver already runs on successive captured frames and re-detects the visible aiming guide, so the chain is recalculated from each processed frame while the player adjusts aim.
- This is a geometric approximation for stationary balls and equal radii. It does not simulate spin, cue elevation, English, friction, ball speed, exact game physics, or pocket capture; predictions can differ from the game.
- Build verification was not possible in this environment because Gradle is not installed. Compile and test on device before use.


## v39 — Six-pocket location detection

- Adds six calibrated pocket markers to the overlay: top-left, top-middle, top-right, bottom-left, bottom-middle, bottom-right.
- Pocket centers are derived from the calibrated table bounds and scaled to the live overlay dimensions.
- Each pocket is labelled 1–6 and drawn with a cyan ring and dark center.
- Adds a MOD switch to show/hide six-pocket detection; enabled by default.
- This version identifies/displays pocket locations. It does not yet implement full pocket-entry prediction or the game's capture physics; that requires calibration against actual pocket mouth geometry and game motion.


## v45 — cue-ball and aim-guide detection improvements

- Added a 3x3 morphological opening to separate the cue ball from the cue-stick shaft when they touch in the screen capture.
- Relaxed cue-ball white-pixel checks to tolerate normal shading and antialiasing while still rejecting strongly colored balls.
- Reworked aim-guide detection to sample a narrow perpendicular strip around each candidate ray, tolerate dark outlines/antialiasing, and prefer continuous white guide segments.
- Preserved the existing four-corner table calibration and six-pocket geometry.

This is a source-level improvement only. It still requires a real-device build and visual testing; it cannot guarantee perfect detection on every graphics setting or screen.

## v46 — Live guide-line detection stability
- Kept the existing MediaProjection/ImageReader live frame loop (33 ms minimum processing interval; actual rate depends on device load).
- Reworked cue-guide detection to scan at 1-degree increments, sample a wider perpendicular band, accept antialiased neutral-bright pixels against the felt, and tolerate tiny gaps.
- Added short temporal hysteresis: a previously detected cue-ball position and aim direction may be retained for a maximum of 7/8 missed frames to reduce flicker. It is cleared after that; it is not an indefinitely frozen prediction.
- Trajectory remains a geometric estimate based on detected ball centres and calibrated table bounds. It does not model spin, shot power, friction, or the game's hidden physics.

Build status: source ZIP checked for archive integrity and basic Java delimiter balance. Gradle is not installed in this environment, so APK compilation and on-device validation have not been performed.
