# HANDOFF: UmbraPoolAim

## Exact request
Package a full app for the 8 Ball Pool aim ("long line") feature as a zip that builds an APK,
matching the supplied code files (AndroidManifest.xml, activity_main.xml, MainActivity.java, umbra_engine.cpp).

## Measured vs assumed
- Measured: this project has NOT been compiled. The sandbox had no Android SDK, NDK, Gradle or C++ compiler.
- Assumed: Gradle 8.7 + AGP 8.5.2 + JDK 17 + compileSdk 34 + CMake 3.22.1 is a consistent set. Not verified here.
- Unknown (gated in game_config.h): game module name, aim-line structure offset. The field offset 0x10 and value 9999.0f
  come from the supplied code and are unverified. The supplied addresses (0x7000000000 etc.) were examples and are not used.
- Unverified: the game's package name (left for the user to type in the app).

## Changes against the supplied files
- Manifest: removed INTERNET, WRITE_EXTERNAL_STORAGE, REQUEST_INSTALL_PACKAGES (nothing uses them); theme changed to
  the platform Material theme because MainActivity extends android.app.Activity (AppCompat theme would need a dependency).
- Native code: the original wrote to hardcoded addresses inside its OWN process, which can never reach the game
  (separate process) and would segfault on an unmapped address. It now targets the game process through /proc/<pid>/mem,
  which requires root. Without root, open() fails with EACCES and the app reports that.
- Not included: the anti-ban, coin generator and auto-win buttons.

## Build
    gradle wrapper --gradle-version 8.7      (once, to create gradlew)
    ./gradlew assembleDebug
  APK: app/build/outputs/apk/debug/app-debug.apk
  Needs ANDROID_HOME (SDK 34) and NDK installed.

## Finding the missing values (next verifiable step)
1. Run the game, pull libs: adb shell "su -c 'cat /proc/$(pidof <package>)/maps'" and note which .so is the engine
   (libunity.so / libil2cpp.so or other). Put its file name in kModuleName.
2. In a memory scanner on the device, find the float that changes with the aim line length (changed/unchanged scans
   while aiming), then "what writes to this address" to find the owning structure.
3. Offset = structure address - lowest mapping of that .so; confirm the same offset after a game restart, then set
   kLongLineModuleOffset and re-check that +0x10 is the right field in ReClass.
