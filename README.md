# PoolOverlay — Device-Calibrated 8 Ball Pool White Cue Aim App (v30)

- Reads real screen dimensions directly from the user's Android device (`getCurrentWindowMetrics` / `getRealSize`).
- Auto-detects actual pool table bounds on the device screen and saves calibration locally in `SharedPreferences` for reuse.
- Enforces strict white cue ball filtering (`isStrictWhiteCueBall`) so striped balls, solids, or other objects are not mistaken for the cue ball.
\n\n## v33 MOD tap reliability fix\n- MOD bubble uses an explicit click listener instead of a drag/tap gesture handler.\n- Menu overlay uses NOT_TOUCH_MODAL so touches outside the MOD window continue to the game.\n- Expanded panel is clamped to the visible display bounds.\n