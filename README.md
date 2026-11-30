# PoolOverlay — Device-Calibrated 8 Ball Pool White Cue Aim App (v30)

- Reads real screen dimensions directly from the user's Android device (`getCurrentWindowMetrics` / `getRealSize`).
- Auto-detects actual pool table bounds on the device screen and saves calibration locally in `SharedPreferences` for reuse.
- Enforces strict white cue ball filtering (`isStrictWhiteCueBall`) so striped balls, solids, or other objects are not mistaken for the cue ball.
