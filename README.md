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


## Live color-marker update (v1.1)

- Keeps the existing screen-capture/live trajectory update pipeline.
- Ball overlay badges display a dominant-color code instead of a guessed ball number: R red, O orange, Y yellow, G green, B blue, P purple, M maroon, and 8 dark/black.
- Color badges are visual estimates from captured screen pixels; lighting, motion blur, overlapping balls, and low resolution can still cause missed or incorrect detections.
- The overlay follows the game's visible aiming guide; it does not guarantee a pocket or shot outcome.


## v42 — Draggable floating MOD menu refresh

- MOD bubble can be dragged to reposition the floating control; a short tap opens/closes the menu.
- The expanded menu can be repositioned by dragging its title bar.
- Menu uses a refreshed dark panel, green LIVE status, clearer section labels, and a close control.
- Menu content remains vertically scrollable and its width adapts to screen width.
- Existing menu callbacks and overlay drawing features are preserved.
- This source update has not been compiled or device-tested in this environment. Build and test on the target Android device.


## v43 — Estimated ball number badges and mid-range capture pacing

- Ball markers now show the estimated ball number (1–15) inside the detected-color badge, rather than only a color letter.
- The current number classifier uses dominant HSV color plus the detected white/stripe pixel ratio: yellow 1/9, blue 2/10, red 3/11, purple 4/12, orange 5/13, green 6/14, maroon 7/15, and dark 8.
- Screen analysis is throttled to about 15 processed frames per second (66 ms minimum interval) to reduce CPU load on mid-range Android phones such as Honor Play 30. Screen capture itself remains Android MediaProjection-based.
- Aim direction continues to be derived from the visible white aiming guide on the captured game screen; trajectory segments are geometric predictions from detected ball centres and calibrated table bounds.
- Important limitations: number labels are estimates, not OCR of the printed digits. Overlap, glare, motion blur, low resolution, shadows, or inaccurate table calibration can cause incorrect labels or missed contacts. The overlay cannot access the game's internal physics and cannot guarantee exact collision paths, pocket outcomes, zero lag, or error-free operation on Honor Play 30 without a real-device build and test.

## v44 menu stability patch
- The MOD open/close action now changes the ScrollView visibility and requests layout without calling `WindowManager.updateViewLayout()` from inside the active touch callback.
- This avoids a vendor-specific overlay relayout crash seen on some Android builds when a WRAP_CONTENT overlay changes size during touch dispatch.
- Drag updates remain guarded against WindowManager runtime exceptions.
- This patch is source-level only; build and test on the target phone before relying on it.


## v45 — Printed ball-digit OCR
- Adds bundled on-device Google ML Kit Latin text recognition. No cloud API or network upload is used for OCR.
- Each detected ball is cropped from the captured screen, enlarged 4x, converted to grayscale, and passed to OCR.
- OCR runs in throttled batches (about every 500 ms); unreadable/ambiguous digits display `?` instead of falling back to the old HSV number guess.
- Color detection and cue/trajectory geometry remain based on the existing local vision solver.
- OCR accuracy depends heavily on the rendered digit size, image sharpness, glare, ball overlap, and screen capture resolution. This is not guaranteed to read every ball correctly.
- Source-level implementation only: Gradle build and Honor Play 30 runtime tests are still required.


## v47 — Automatic Aim startup when opening the app

- The launcher checks whether `ScreenCaptureService` is already running.
- If it is running, the app shows MOD ON without starting a duplicate capture session.
- If it is not running, the app automatically begins the permission/start flow on launch.
- Auto Aim Guide remains enabled by default in the floating menu.
- Android MediaProjection is privacy-protected: the user must approve the system screen-capture prompt for each new capture session. The app cannot silently bypass that prompt.
- If screen-capture permission is denied, the live aim overlay will not start.
- Source-level change; build and test on the target Android device.
