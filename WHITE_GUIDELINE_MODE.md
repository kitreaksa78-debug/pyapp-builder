# White Guideline + Local Contact Mode

The live `OverlayService` pipeline no longer invokes whole-table `BallDetector`,
`BallTracker`, or ML Kit ball OCR.

1. `WhiteCueDetector` searches the calibrated table for only the white cue ball.
   It checks a filled bright-neutral disc and circular white-to-background edge
   support so long guideline strokes and embossed UI text are less likely to be
   mistaken for the cue ball.
2. `AimLineDetector` evaluates the bright, thin guideline in front of each cue
   candidate. It uses a 3-degree coarse radial scan and 0.20-degree local
   refinement, with a bounded gap bridge for brief visual occlusions.
3. `LocalContactDetector` searches a narrow corridor around the detected ray.
   It checks only the first filled circular non-felt patch near the guideline
   endpoint. It does not identify ball colour or number.
4. The existing trajectory calculator receives only the cue ball and this local
   contact candidate, then calculates the first collision and projected paths.

The existing table calibration, screen capture, overlay controls, and signing
configuration are preserved. The `Ball Detection` switch is relabeled
`Local Contact`; it now controls this local contact check rather than full-table
ball recognition.

## Validation performed

- Compiled the pure Kotlin detector/model/calculator subset with `kotlinc`.
- Ran a detector integration test against the included 1600x720 pool screenshot.
  The test found the cue origin near (1211,345), aim direction about 170.15
  degrees, and the first local contact near (632,439), then produced a live
  trajectory result.
- This is a source-level detector test, not a full Android Gradle build or a
  live test on the HONOR Play 30. Screen scaling, other table skins, and game
  states still require on-device validation.
