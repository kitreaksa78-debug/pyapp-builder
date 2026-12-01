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


## v42 — stable live guide and clearer MOD controls

- Keeps the last verified aim direction briefly when one or more captured frames fail to detect the thin white guide, reducing line flicker.
- Keeps the last complete trajectory briefly when cue-ball segmentation misses a frame. The retained path is not a new detection; it is marked as a short visual hold.
- Makes thin-line detection more tolerant of small anti-aliased guide widths while still checking for nearby felt pixels to reject wide cue-stick artwork.
- Renames pocket and ball-label controls to describe what the current vision code actually does. Pocket markers are not pocket-entry prediction, and ball numbers remain estimated from color/stripe appearance rather than OCR.
- The solver still uses image-based geometry, not the game's internal state. It can mis-detect the cue ball/aim guide under glare, scaling, animation, low contrast, or overlapping balls. Exact collision/pocket outcomes are not guaranteed.
- Build and test on the target Android device; this source bundle does not include a Gradle wrapper.


## v43 — reduce white-guide false positives

- Reworks the white guide detector to require a sustained narrow white trace rather than isolated bright pixels.
- Uses inner and wider outer perpendicular samples; both outer sides must match table felt, helping reject wider cue-stick shafts and inlays.
- Rejects detected object-ball regions with a larger clearance to avoid counting ball glare/stripe highlights as guide pixels.
- Requires a minimum run length, trace span, thin-line ratio, and limited interruptions; ambiguous frames return no new direction instead of guessing.
- This is a heuristic image detector. Cue-stick artwork, glare, scaling, or low contrast can still cause ambiguity; verify against real screenshots and tune thresholds for the device/game resolution.
