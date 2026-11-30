# Pool AI Robot v7 — Live Assist Prototype

## មុខងារ
- Live screen capture ដោយ Android MediaProjection (ត្រូវអនុញ្ញាតពីអ្នកប្រើរាល់ session)
- Local image analysis ដោយ OfflineBallVision
- Floating overlay បង្ហាញ candidate circles និងបន្ទាត់ណែនាំពី cue-ball candidate ទៅកាន់ candidate ជិតៗរហូតដល់ 6
- Upload screenshot test និង export training dataset ZIP ដូច v6
- មិនត្រូវការ API key ឬ Internet សម្រាប់ការវិភាគ

## របៀបប្រើ
1. Install APK (បន្ទាប់ពី Build)។
2. បើក App ហើយចុច `START LIVE SCREEN ANALYSIS`។
3. អនុញ្ញាត `Display over other apps` ប្រសិនបើ Android សួរ។
4. ចុច START ម្តងទៀត ហើយអនុញ្ញាត Android screen-sharing prompt។
5. បន្ទាប់ពីចាប់ផ្តើមបាន សូមបើក 8 Ball Pool។ Overlay នឹងបង្ហាញ candidate circles និង guide lines។
6. ចុច STOP ក្នុង App ឬក្នុង notification ដើម្បីបញ្ឈប់ screen capture។

## កំណត់សម្គាល់សំខាន់
- Android ត្រូវបង្ហាញការអនុញ្ញាត Screen Capture ជូនអ្នកប្រើ។ App មិនអាចចាប់អេក្រង់ដោយសម្ងាត់បានទេ។
- Detector គឺ heuristic ពណ៌/រាងចាស់ មិនមែន trained AI/number OCR ទេ។ Labels ដូចជា RED/BLUE/WHITE? មិនមែនលេខគ្រាប់ 1–15។
- Guide lines គ្រាន់តែជាបន្ទាត់ពី cue-ball candidate ទៅ candidate ជិតៗ មិនមែនការគណនាចលនាបាល់/ការប៉ះជញ្ជាំង/គោលដៅចូលរន្ធដែលបានផ្ទៀងផ្ទាត់ទេ។
- Overlay អាចមាន false positives ពី UI, ads, buttons និង background។ ប្រើវាជា visual prototype ប៉ុណ្ណោះ ហើយពិនិត្យដោយខ្លួនឯង។
- មិនមាន auto-tap, auto-aim, ឬ auto-shoot។
- Project source ZIP មិនទាន់បាន build ឬសាកល្បងលើទូរស័ព្ទពិតទេ។ សាកល្បង Build តាម GitHub Actions មុនប្រើ។


## v10: វិភាគចលនា និងចំណុចប៉ះ (Prototype)
- បង្ហាញបន្ទាត់ពណ៌ខៀវខ្ចីសម្រាប់ចលនាដែលបានសង្កេតរវាង frame ពីរជាប់គ្នា។
- សញ្ញាពណ៌ស្វាយបង្ហាញតំបន់ដែលអាចមានការប៉ះគ្នា ពេលបាល់នៅជិតគ្នា និងមានចលនា។
- នេះជាការប៉ាន់ស្មានពីរូបភាព មិនមែនការបញ្ជាក់ការប៉ះ 100% ទេ។ កំហុសអាចកើតមានពីការចាប់បាល់មិនបានត្រឹមត្រូវ ឬ frame ចន្លោះពេល។
- មិនមានមុខងារបញ្ជាទិស ឬកម្លាំងបាញ់ទេ; អ្នកប្រើកំណត់ដោយខ្លួនឯង។
