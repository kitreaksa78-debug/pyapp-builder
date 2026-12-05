# កំណែ Motion Contact Tracking

## អ្វីដែលបានកែ
1. បន្ថែម `BallMotionTracker.kt` ដើម្បីចាប់ទីតាំងបាល់គោលដៅដែល `LocalContactDetector` រកឃើញតាមបន្ទាត់ Aim។
2. រក្សាទុក Template តូចមួយរបស់បាល់ ដើម្បីតាមដានបាល់នៅ Frame បន្ទាប់។
3. ពេលបន្ទាត់ Aim បាត់ក្រោយចាប់ផ្ដើមបាញ់ App ស្វែងរកបាល់នៅជុំវិញទីតាំងចុងក្រោយ ហើយកត់ត្រាចលនាជាបន្តបន្ទាប់។
4. បន្ទាប់ពីឃើញចលនាយ៉ាងហោចណាស់ 2 Frame Overlay បង្ហាញបន្ទាត់ចលនាពិត (បៃតង) និងការព្យាករណ៍ខ្លីទៅដល់ជញ្ជាំង (លឿងដាច់ៗ)។
5. កែ GitHub Actions ឱ្យប្រើ Gradle 8.14.3 ដូច Gradle Wrapper ហើយបន្ថែម `debug.keystore` សម្រាប់ Debug build។

## របៀបសាកល្បង
1. បើក Project ក្នុង Android Studio ឬ Push ZIP ទៅ GitHub repository របស់អ្នក។
2. Build `:app:assembleDebug`។
3. ដំឡើង APK និងអនុញ្ញាត Display over other apps។
4. បើក App → Start Aim Assist → អនុញ្ញាត Screen Capture។
5. បើកហ្គេមក្នុងទម្រង់ Landscape ហើយកំណត់តារាង/ហោប៉ៅឱ្យត្រឹមត្រូវ។
6. បង្វិលបន្ទាត់ Aim ឱ្យប៉ះបាល់។ នៅពេលបាញ់ បន្ទាត់ Aim បាត់ ហើយបាល់ចាប់ផ្ដើមផ្លាស់ទី App នឹងព្យាយាមតាមដាន និងបង្ហាញគន្លង។

## ដែនកំណត់
- Tracker តាមដានបាល់គោលដៅមួយដែលត្រូវបានរកឃើញជាមុនដោយ Local Contact Detector។
- វាជា Computer Vision លើរូបភាពអេក្រង់ មិនអាន ឬកែប្រែ Memory/API ខាងក្នុងហ្គេមទេ។
- ការតាមដានអាចបាត់បង់ពេលបាល់បាំងគ្នា, ចលនាលឿនខ្លាំង, overlay បាំងបាល់, frame capture មិនបាន ឬហ្គេមបិទការចាប់អេក្រង់។
- បន្ទាត់លឿងគឺការព្យាករណ៍ទិសដៅត្រង់ និងការឆ្លុះជញ្ជាំងមួយដង។ វាមិនទាន់គណនាកម្លាំង, spin, friction ឬការប៉ះបាល់ទីពីរទាំងអស់បានទេ។
- មិនទាន់បាន Build APK ពេញលេញក្នុងបរិស្ថាននេះ ព្រោះ Gradle Distribution មិនអាចទាញយកបានដោយគ្មាន Internet។ Kotlin tracker ត្រូវបាន compile និងសាកល្បងជាមួយរូបភាពបាល់សិប្បនិម្មិត។


## Aim 8pallpool Robot v3

- App display name and foreground notification are branded `aim 8pallpool`.
- `Aim8BallPoolRobot` arms the target only when a live white aim line and a local contact-ball candidate are both present.
- When the aim line disappears after the shot, the existing lightweight pixel-template tracker follows the locked ball, draws the observed green trail, and shows a short dashed cushion projection.
- Debug HUD reports `ROBOT: SCAN`, `ROBOT: LOCKED`, or `ROBOT: HIT/TRACK`.
- This is screen-based computer vision, not a guaranteed game-physics oracle. Spin, power, motion blur, occlusion, low capture FPS, and game-specific rendering can cause prediction error.
