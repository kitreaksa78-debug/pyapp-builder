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


## v8 — ការកំណត់តារាង 6 ចំណុច
- បន្ថែមអេក្រង់ 6-Point Table Calibration។
- អាចបញ្ចូល screenshot របស់ 8 Ball Pool ហើយអូសចំណុច 1–6 ដោយដៃ។
- រក្សាទុកកូអរដោនេ normalized (0–1), ទំហំរូបភាព និងទិសបញ្ឈរ/ផ្ដេកក្នុង SharedPreferences។
- អាច Reset និងកំណត់ឡើងវិញបាន។
- ការកំណត់នេះជាទម្រង់រក្សាទុកសម្រាប់យោង/សាកល្បង។ Detector ក្នុង v8 នៅមិនទាន់ប្រើ calibration ដើម្បីកែទីតាំង detection ដោយស្វ័យប្រវត្តិទេ។
- មិនមានម៉ូដែល AI ដែលបានហ្វឹកហាត់សម្រាប់ស្គាល់លេខបាល់ទេ។ OfflineBallVision នៅតែជាវិធី heuristic សាកល្បង។
- គម្រោងនេះជាប្រភព Android Studio; ZIP មិនមែនជា APK ដែលបាន build ឬសាកល្បងលើទូរស័ព្ទទេ។
