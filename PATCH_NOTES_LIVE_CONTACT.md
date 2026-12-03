# Latest patch: direct white-line contact and clean overlay

## What changed
- `LocalContactDetector` now scans the full lateral collision corridor (up to 1.75 cue-ball radii either side of the detected ray), instead of the old narrow +/-0.48-radius strip. This is important for cut shots where the object-ball centre is not on the cue ray.
- Contact search stops at the first plausible local target along the ray and refines only that candidate, reducing the chance that a later ball or bright decoration replaces the first collision.
- Live trajectory uses swept-circle intersection (cue radius + target radius) to calculate the ghost-ball centre and line-of-centres direction.
- Neutral/no-spin cue-ball deflection uses the incoming velocity's tangential component. A near-full hit predicts little/no cue-ball travel after contact.
- If no local contact is detected before the first rail, the overlay draws only the direct ray to that rail. It no longer invents a multi-cushion zig-zag without a detected reflected guideline.
- Object-ball cushion tracing after a detected contact remains enabled.
- Pocket index labels `1–6` are removed from the gameplay overlay. Calibration coordinates remain stored internally; pocket geometry remains available to the calculator.
- MOD switches save immediately. `Local Contact` controls target acquisition; `First Contact` controls only its visual marker, so turning that marker off does not silently disable object-path calculation.
- The collapsed green MOD bubble remains draggable and tap-to-expand; the minus control collapses the expanded menu. STOP still stops the service.

## Validation performed
- Compiled the pure Kotlin vision and trajectory classes with `kotlinc` using minimal Android API stubs for `Bitmap`, `RectF`, and `SystemClock`.
- Ran a JVM smoke test: a cut target 20 px off the cue ray was detected; a straight live shot produced the expected ghost centre and first-contact point.
- Added unit tests E8/E9 and a cut-shot local-contact test.

## Limits
- This patch was not built as a full Android APK here and has not been tested live on the HONOR device.
- The local-only mode deliberately does not identify every other ball. Therefore it cannot reliably detect secondary blockers on the object-ball path.
- Bank/kick shots are not predicted from blind reflections. A reflected guideline must be detected separately before a bank path can be trusted.
- Results depend on game resolution, table calibration, lighting/skin, capture scaling, spin, speed, and collisions. No 100% accuracy claim is made.

## Clean gameplay overlay patch (2026-12-03)

- Gameplay overlay no longer draws the green table perimeter, pocket markers, ball labels,
  CONTACT text, debug HUD, or speculative yellow cushion-rebound lines.
- The live white guideline is drawn with a dark outline for contrast.
- The first-contact marker is a small unlabelled ring.
- The first-object path is drawn only when the current geometric trace reaches a verified
  pocket. Unconfirmed paths are hidden instead of showing a misleading line.
- The floating control panel starts collapsed as a small draggable bubble to avoid
  covering the 8 Ball Pool table. Tap the bubble to open the existing controls.

Limitations:
- This is a visual-cleanup and false-path-suppression patch, not proof of 100% shot accuracy.
- The current capture pipeline detects the cue ball and one local contact candidate; it does
  not yet detect and verify every later ball in a collision chain. Therefore it does not
  claim a reliable ball-1 -> ball-2 -> ball-3 path.
- Cushion outcomes depend on speed, spin, collision response and cushion physics that are
  not fully observable from one screenshot. Cushion prediction is intentionally not drawn.
- Full Android Gradle build and on-device HONOR Play 30 validation were not run in this
  environment.
