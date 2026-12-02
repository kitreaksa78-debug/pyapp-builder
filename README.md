# Pool Aim Assist — sample project

An **original**, from-scratch Android project (Kotlin) that shows the same *category* of
feature as commercial "pool guideline" apps — a floating aim-assist overlay for pool/billiards
games — built with its own detection algorithm, its own geometry, and its own UI. No code,
assets, or resources were copied from any existing app.

Fully free, no paywall / IAP / ads of any kind.

## How it works

1. **MainActivity** — walks you through granting the "draw over other apps" permission and
   the screen-capture (MediaProjection) permission, then starts `OverlayService`.
2. **OverlayService** — a foreground service that:
   - Uses `CaptureEngine` (MediaProjection + ImageReader) to grab a screenshot-style Bitmap
     of the screen ~5x/second.
   - Feeds each frame to `BallDetector`, a small dependency-free color/blob detector (no
     OpenCV/TensorFlow needed) that finds round, ball-sized regions whose color differs from
     the dominant table-felt color, and classifies the near-white one as the cue ball.
   - Feeds cue ball + object balls + your calibrated pocket positions into
     `TrajectoryCalculator`, which applies the standard **ghost-ball aiming method** to work
     out, for each object ball/pocket pair, whether the shot is geometrically makeable and
     how hard (cut angle).
   - Draws the result via `OverlayView`, a transparent, **non-touchable** full-screen window
     so it never blocks your taps on the game underneath.
   - Also adds a small **draggable control bar** (`ControlPanelView`) with "Calibrate" and
     "Stop" buttons — this one *is* touchable, positioned wherever you drag it.
3. **Calibration** — the first time you run it (or whenever you tap "Calibrate"), a
   translucent `CalibrationOverlay` appears on top of your still-visible game and asks you to
   tap each of the 6 pockets once. Positions are saved locally via `CalibrationStore`
   (SharedPreferences) — nothing leaves your device.

## Why calibration is manual but ball detection is automatic

Pool games ship with wildly different table skins/art, so reliably auto-detecting pocket
*shape* across all of them without a trained ML model isn't realistic with a lightweight
color-based approach. Balls, by contrast, are reliably round, saturated, and visually distinct
from the felt in virtually every skin — so that part is fully automatic. This hybrid approach
is a reasonable, transparent trade-off; see "Ideas for improving it" below if you want to push
further.

## Build it yourself

This sandbox has no network access or Android SDK, so this is a complete, ready-to-open
**source project**, not a compiled `.apk`. To build a real, installable APK:

1. Install [Android Studio](https://developer.android.com/studio) (free).
2. `File > Open` and select this project folder. Let Gradle sync (downloads the Android
   Gradle Plugin, Kotlin, and the two small AndroidX dependencies — needs internet once).
3. Change `applicationId` in `app/build.gradle.kts` if you plan to publish it (it's currently
   a placeholder, `com.example.poolaimassist`).
4. Plug in a device (or start an emulator) and hit ▶ Run — Android Studio builds, signs with
   a debug key, and installs it automatically.
5. To get a shareable release `.apk`: `Build > Generate Signed Bundle / APK`, choose APK,
   create/select a keystore, and build the release variant.

## Ideas for improving it

- Swap `BallDetector`'s color-blob approach for OpenCV (Hough circle transform) or a small
  on-device ML model for more robust detection across table skins/lighting.
- Detect the table rails automatically (e.g. via edge detection) so you don't need to
  hand-tap all 6 pockets.
- Add bank-shot (rail reflection) geometry to `TrajectoryCalculator`, not just direct shots.
- Detect obstruction: currently a shot line isn't checked against other balls sitting in the
  way — add a simple "does any other ball's center lie within R of this line segment" check.

## A note on where/how you use this

This app only draws on top of your own screen locally — it doesn't modify, inject into, or
communicate with any game. That said, many pool games' terms of service prohibit third-party
aim-assistance tools regardless of how they're implemented, so check the rules of whatever
game you point this at before using it, and use it at your own discretion.


## Live color-coded guidance update

This update adds:
- live detected-ball markers using each detected ball's sampled RGB color;
- a white cue-ball-to-ghost-ball aiming line;
- a target-ball-to-pocket path drawn in the target ball's detected color;
- a FIRST CONTACT ring/label around the selected target ball;
- basic path-obstruction rejection for obvious blocked shots.

Important limitations:
- The detector is a lightweight color/blob heuristic, not a trained vision model. It can miss balls or merge highlights/shadows with the felt.
- The selected "first contact" is the target of the best calculated shot guide, not a guaranteed physical collision prediction.
- Pocket positions still require manual calibration.
- Live processing is currently about 5 frames per second and may lag on low-memory phones.
- Cushion/bank-shot prediction and reliable automatic table/pocket detection are not fully implemented.


## Automatic table and pocket detection

The live capture loop runs `TableDetector` on each frame. It estimates the felt
rectangle from blue/green felt-colored pixels and derives six pocket-center estimates
from the rectangle corners and side midpoints. It updates the overlay and saved pocket
coordinates while a valid table is visible, so first-run manual six-pocket calibration
is no longer forced.

This is a lightweight color/geometry heuristic, not a trained vision model. Different
table skins, lighting, portrait layouts, or game UI overlays can cause false detections.
Verify the green table outline and six cyan pocket markers in the actual game before
relying on shot calculations. It has not been validated on a physical device here.


## Ball recognition and compact MOD menu update

Ball detection now searches only within the detected table rectangle using circular
surface sampling, rather than flood-filling every non-felt pixel (which could merge
rails, cue sticks, and multiple balls into large blobs). It estimates cue/8-ball and
solid/stripe-style labels from the sampled surface colors. The numeric ball label is
a heuristic based on dominant hue and white-stripe proportion; it is not OCR and may
mislabel balls under glare, motion blur, overlap, or different game skins.

After tapping SAVE, the menu stores the switches and collapses to a small draggable
header button. Tap that button to expand the menu again. Dragging remains available
from the header in either state.


## Ball detection + number OCR

Ball detection first proposes circular ball candidates inside the detected table.
The detector samples each ball's surface color and uses bundled on-device ML Kit
Latin text recognition on an enlarged center crop to attempt to read the printed
number (1–15). The cue ball is identified separately from its white-surface ratio.
If OCR does not return a valid number within a short per-ball time budget, the app
falls back to its existing color/stripe heuristic label.

OCR on small, moving, shaded, or overlapping balls is inherently uncertain. Number
labels should be treated as best-effort and visually checked. This version has not
been validated on a physical device. The first Gradle build must download the ML Kit
dependency.


## Ball detection false-positive fix

The detector now scans only when a table rectangle is available. Each ball candidate
must pass both an interior ball-surface test and an outer table-felt ring test; nearby
centers are merged using non-maximum suppression. OCR is run only on accepted candidates,
uses a tight center crop, and accepts a single exact 1–15 number token. If OCR is not
confident, the label is `SOLID?` or `STRIPE?` rather than guessing a number. This is a
heuristic detector and still needs testing on actual game captures and device scaling.


## Continuous six-pocket scan (updated)

The live detector now searches for dark circular pocket openings around all six
expected rail locations. It validates a dark center against a brighter surrounding
ring, requires all six detections before publishing any pocket markers, and smooths
positions across consecutive frames. When detection is uncertain, stale saved pocket
coordinates are not shown; the overlay reports `SCANNING SIX POCKETS...`. When all six
pass validation it reports `SIX POCKETS LOCKED`. This is still a heuristic detector;
actual accuracy must be checked against the game screen and may need tuning for game
resolution, table skin, animation, or overlays.

## Six-pocket live detection correction (2026-12-02)

The live pocket scan now bridges short gaps in the felt scan rows/columns. This
prevents a thin white aiming guideline or highlight from splitting the table into
separate regions and making the table aspect-ratio check fail. Pocket sampling
uses a larger radius so the dark opening is measured against the cushion ring,
with separate sampling radii for corner and side pockets and a less brittle rim
luminance threshold. The expected centers remain constrained to the six geometric
pocket areas, rather than searching arbitrary dark regions across the screen.

Validated against the supplied 1600x720 game screenshot with a local image
simulation: the revised detector finds six candidates at approximately
(324,155), (823,148), (1321,163), (1313,664), (823,679), and (324,672).
This is a screenshot-based algorithm check, not a device/Android runtime test.
