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


## v40 — Full MOD Menu Synchronization & Enhanced Next-Ball Aim

- Synchronizes all MOD Menu switches and controls through `AimConfig` across `FloatingModMenuView`, `ScreenCaptureService`, `VisionGeometryTrajectorySolver`, and `OverlayView`.
- Adds bubble drag + tap toggle with accurate layout measurement clamping inside landscape screen bounds.
- Enhances aim direction detection using multi-band line sampling (including dashed/dotted aim guides) + cue-stick shaft axis fallback and short frame hold-over so aim stays locked smoothly.
- Renders Ghost Ball impact ring, First Contact target ring, multi-ball Next-Ball chain (`Next Ball Chain`), and green `POCKET_GUIDE` lines when a ball path aligns into any of the 6 pockets.


## v41 — Always-On Live Aim Before Shot, All-On Menu & Ball Recognition Refinement

- Keeps live aim and mix trajectory prediction active even before shooting by synthesizing a clean pocket-aligned preview aim vector when no manual aim line or cue stick is detected.
- Enables all MOD Menu features by default on startup and adds an **ALL ON (LIVE + MIX AIM)** button to turn every toggle on in a single tap.
- Refines `identifyBallNumber` color-hue and white-band thresholds for clearer Solid (1–7), 8-Ball, and Stripe (9–15) recognition.


## v42 — First-Contact Aim Lock, Always-On Auto Mix & Live Cue-Line Scan Test

- Keeps First Contact Aim, White Cue-to-Target Aim Line, Auto Mix Chain (`maxChainDepth`), and 6-Pocket Guide active automatically.
- Adds real-time cue-line scan telemetry (`SCAN OK • WHITE-LINE LOCK / CUE-STICK SCAN / AUTO-MIX PREVIEW`) rendered on the overlay when `Scan Cue Line Live Test` is enabled.


## v43 — Auto-Enable After Permission Grant & Built-In App Feature / Simulation Test

- Automatically initiates overlay and capture setup once overlay permission is granted, with every MOD feature enabled by default.
- Adds `FeatureTestActivity` (`3. TEST APP & VIEW ALL FEATURES`) to inspect all app features and run an immediate simulated 8 Ball Pool trajectory + scan test.


## v44 — Exact White-Line Contact Detection & Target/Rail Pinpoint Callout

- Detects where the white aim line from the cue ball first contacts an object ball (`CONTACT BALL #n`) or cushion rail (`CONTACT TOP/BOTTOM/LEFT/RIGHT RAIL`).
- Renders a crosshair pin + live contact callout badge right at the impact point on `OverlayView` and displays the contact destination in the live scan status bar.


## v45 — Clean Screen & Continuous Live White-Line Tracking

- Removes top-left status banners, contact callout boxes, table box outlines, and ball label clutter so the screen stays clean.
- Keeps live white aim line calculation responsive continuously across frames as the aim angle changes.


## v46 — Ball Recognition Active, White-Line Contact & Accurate Aim Line Colors

- Restores object ball recognition markers on the overlay so detected balls are recognized while keeping the screen clean (no clutter HUD/box).
- Ensures white aim line tracking, cue-to-ball contact, and trajectory colors display accurately.


## v47 — Auto Target Calculator (គណនាគោលដៅ Auto)

- Evaluates candidate object balls and all 6 pockets on the table, filters obstructed shot lines, computes the optimal ghost-ball contact point, and displays the cue-to-ghost aim line, target ball highlight, and pocket trajectory automatically.


## v48 — Fix Duplicate `viewScaleY` Compilation Error in `VisionGeometryTrajectorySolver.java`

- Removes the duplicate `float viewScaleY` declaration at line 570 that caused `:app:compileDebugJavaWithJavac` to fail.


## v49 — Always-On Auto Features & Continuous Live Scan (1600x720 Ready)

- Keeps every aim, auto-mix, ball recognition, and scan feature permanently ON (`true`) with zero manual toggling required.
- Allows `OverlayView` to render across both landscape and portrait screen orientations on `1600x720` devices.


## v50 — Pure Real White-Line Aim & Actual Hit Trajectory (Auto-Target Removed)

- Removes automatic target selection / easy-shot guessing (`autoMix = false`, `computeAutoTargetSolution` returns `null`).
- Tracks only the real white aim line / cue direction from the cue ball and shows the resulting hit/deflection/cushion trajectory only when the white line contacts an actual ball or rail.


## v51 — Real-Time Multi-Line Cue & Hit Trajectory Overlay

- Updates cue aim line, first-contact ghost ring, hit-ball deflection/target line, and multi-rail cushion reflection lines in real time as the cue aim line moves.


## v52 — Fix Missing `getCalibration()` and `VisionGeometryTrajectorySolver(TableCalibration)` Constructor

- Adds `getCalibration()` and `VisionGeometryTrajectorySolver(TableCalibration)` to `VisionGeometryTrajectorySolver.java` so `ScreenCaptureService.java` and `FeatureTestActivity.java` compile cleanly.


## v53 — Continuous Live Aim Tracking Along the Active Line

- Increases aim tracking responsiveness (`dirAlpha` / `alpha` and `MAX_MISSED_AIM_FRAMES`) so trajectory segments follow the cue aim line continuously as it moves across the table.


## v54 — Clean Real-Game Screen Overlay (`MediaProjection` + `WindowManager`)

- Ensures the trajectory canvas overlay passes touches cleanly through to the live 8 Ball Pool game (`FLAG_NOT_TOUCHABLE`) while drawing live aim lines and ball markers from screen frames.


## v55 — Complete Clean `VisionGeometryTrajectorySolver.java` Compilation Fix

- Replaces `VisionGeometryTrajectorySolver.java` with a complete, self-contained implementation of `TrajectorySolver.solve(...)` and all supporting types/methods (`WhiteLineContact`, `AutoTargetSolution`, `getCalibration()`, `setCalibration(...)`, `setAimConfig(...)`, `clearState()`, `requestImmediateRefine()`, `getDetectedMarkers()`, `getLastScanSummary()`, `getLastScanConfidence()`, `getLastScannedRay()`).
