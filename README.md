# PoolOverlay with In-Game Floating Mod Menu (Android)

100% offline Android app combining `MediaProjection` screen capture, pure-Java `VisionGeometryTrajectorySolver`, pass-through `OverlayView`, and an interactive draggable `FloatingModMenuView` over 8 Ball Pool.

## In-Game Mod Menu Controls
- Draggable **MOD** floating button (tap to expand/collapse).
- **Aim & Reflection Lines**: toggle trajectory lines live in-game.
- **Show Table Box (Calibrate)**: draw the table playfield rectangle over the game to align cushions.
- **Cushion Bounces**: switch between 1, 2, or 3 wall reflections live.
- **W - / W + / H - / H +**: nudge table width and height bounds directly while inside 8 Ball Pool.
- **EXIT MOD MENU**: cleanly stop capture and remove overlays.

## Caveats
- Default `TableCalibration` values are uncalibrated; use **Show Table Box (Calibrate)** + **W/H** buttons in-game to align with your screen.
- Not compiled (`./gradlew assembleDebug`) or verified on a live device in this sandbox environment.
