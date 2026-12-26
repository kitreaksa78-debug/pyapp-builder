# 8 Ball Pool — Live Screen White Line CV App (ZIP)

Package នេះមាន 2 ផ្នែក:
1. **`web_tester/index.html`** — វេបសាយ Upload រូបភាព តេស្តការស្គាល់បន្ទាត់សរ
2. **`android_app/`** — Project Android Kotlin (មិនប្រើ library ខាងក្រៅ ងាយ Compile ក្នុង Android Studio) ដែលមាន **Live Screen Capture (`MediaProjection`)** និង **Overlay Canvas**!

## IDs & Identifiers
- **App / Package ID:** `com.poolcv.whitelinedetector`
- **Detector IDs (`WhiteLineIds.kt`):**
  - `TBL_FELT_BOUNDS_V1` — ស្គាល់ព្រំដែនតុ (`TableBoundsDetector.kt`)
  - `WL_SANDWICH_MAIN_V1` — ស្គាល់បន្ទាត់សរក្នុង Game (`WhiteLineDetector.kt`)
  - `GHOST_RING_VOTE_V1` — ស្គាល់រង្វង់ Ghost Ball
  - `WL_IMPACT_STUB_V1` — ស្គាល់បន្ទាត់ពេលប៉ះបាល់ (Impact Stub)
  - `GEO_COMBO_RAY_V1` — គូសខ្សែគន្លងពេញលេញ (ស / លឿង / ក្រហម)

## របៀប Build & Run ក្នុង Android Studio
1. បើក Folder `android_app/` ក្នុង Android Studio (ឬ Copy files `.kt` ទាំង 7 និង `AndroidManifest.xml` ចូលក្នុង Project Kotlin របស់អ្នក)។
2. Build & Install លើទូរស័ព្ទ Android (API 24 ឡើងទៅ)។
3. បើក App → ចុច **Start Live Screen Overlay** → អនុញ្ញាតសិទ្ធិ **Display over other apps** និង **Start now (Screen Recording)**។
4. កម្មវិធីនឹងមើលអេក្រង់ផ្ទាល់ (~11 FPS) ដោយមិនកែ APK ឬចូលមើល Memory របស់ Game ឡើយ។ ចុច **Stop** នៅលើ Notification ដើម្បីបិទ។
5. ចំណាំ: សូមប្រើតេស្តក្នុង Practice / Offline Table Mode (ការប្រើ Overlay ក្នុងការប្រកួត Online អាចខុសលក្ខខណ្ឌរបស់ Game)។
