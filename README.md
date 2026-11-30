# MLOverlayHelper

A clean Android floating overlay utility (`WindowManager` + `ForegroundService`) built for **Mobile Legends** match helpers such as a live match timer, safe-zone spacing frame, and quick reminder notes without modifying game files or memory.


## v2 — Minimap Check Frame & Proximity Reminder

- Adds a non-touchable minimap border frame, on-screen `CHECK MINIMAP: Enemy Nearby Alert` reminder banner, and quick vibration/reminder button in `FloatingMenuView`.


## v3 — Fix `com.android.application` Plugin Repository Resolution

- Configures `pluginManagement` repositories (`gradlePluginPortal()`, `google()`, `mavenCentral()`) in `settings.gradle` and `buildscript` classpath in `build.gradle` so Gradle resolves `com.android.application:8.2.2` cleanly.
