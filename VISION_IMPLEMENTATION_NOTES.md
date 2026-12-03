# Live Vision Integration Notes

This build adapts ideas from public pool-computer-vision projects to the existing Android MediaProjection pipeline.

## References reviewed

- MatthewLarson/BilliardsOverlay: stable ball IDs across frames; cue-stick edge/line detection with collinear segment merging; ghost-ball and cushion-ray geometry. Its reference setup is a fixed overhead Kinect camera plus projector, not an Android game-screen capture.
- abwahidmoto-beep/PoolAimAssist: Android MediaProjection + ImageReader architecture, lightweight on-device ball detection, manual pocket calibration, and ghost-ball geometry. It explicitly describes its detector as a lightweight starting point rather than production-grade vision.
- OpenCV Hough line detection is a common way to detect cue-stick axes, but this project does not bundle OpenCV native libraries. Instead, the existing Kotlin radial angle accumulator and opposite-ray shaft sampling are retained and strengthened with short-gap segment merging to keep the APK lightweight for a 4 GB RAM phone.

## Changes in this ZIP

1. Added `BallTracker`: global nearest-neighbour association with a short velocity prediction, compatible ball classes, persistent IDs, and light centre smoothing.
2. Integrated tracking before OCR and aim-line detection so cue/object selection sees stable IDs rather than detector-local IDs that restart every frame.
3. Improved cue-shaft confirmation: contiguous non-felt shaft samples can bridge up to two small gaps, approximating collinear segment merging without OpenCV JNI overhead.
4. Improved aim-angle temporal filtering: small angle shimmer is damped, medium changes follow promptly, and large intentional angle changes snap to the new direction.
5. Briefly holds a high-confidence previous aim result for at most 85 ms through an isolated missed frame, then clears it.
6. Prevents overlapping full-frame CV jobs; stale captured frames are dropped and recycled instead of building a queue.
7. Resets ball tracking after screen resolution/rotation changes.

## Validation and limitations

- ZIP structure and required signing/environment fixes were verified.
- `BallTracker` was compiled with Kotlin and passed a smoke test confirming stable IDs when detector ordering changes.
- A full Android Gradle build was not run in this environment (the project archive has no Gradle wrapper and no configured Android build runner here).
- The reference BilliardsOverlay uses a fixed overhead camera. Its exact OpenCV/Kinect pipeline cannot be copied unchanged into an Android screen-capture overlay. The implementation here is an Android-friendly adaptation, not a claim of 100% accuracy.
- Aim-line and ball accuracy still need validation against actual 8 Ball Pool screen recordings from the target HONOR device, across table themes, cue skins, aim angles, and motion speeds.
