# Pool AI Robot — Offline Prototype

## អ្វីដែលមានក្នុង Version 3.0
- ជ្រើសរើស Screenshot តុប៊ីយ៉ាពីទូរស័ព្ទ។
- វិភាគរូបភាពក្នុង Android ដោយមិនផ្ញើទៅ Server និងមិនប្រើ API Key។
- ស្វែងរកតំបន់ពណ៌ដែលអាចជាគ្រាប់បាល់ (ស, លឿង, ក្រហម, ខៀវ, បៃតង, ទឹកក្រូច, ស្វាយ)។
- គូសរង្វង់ជុំវិញគ្រាប់ដែលបានរកឃើញ និងបង្ហាញបន្ទាត់ណែនាំរហូតដល់ 6 ខ្សែ ប្រសិនបើរកឃើញគ្រាប់ស។
- មាន GitHub Actions workflow សម្រាប់ Build APK។

## របៀបប្រើ
1. Build APK តាម GitHub Actions (`Build Android APK`) ឬបើក Project ក្នុង Android Studio។
2. ដំឡើង APK ហើយបើក App។
3. ចុច `Select pool screenshot` ហើយជ្រើសរើស Screenshot ដែលឃើញតុទាំងមូល។
4. ចុច `Analyze balls + show 6 directions`។
5. ពិនិត្យរង្វង់ និងបន្ទាត់ដោយភ្នែក ព្រោះវាជា Prototype។

## ចំណាំសំខាន់
នេះជាការស្គាល់រូបភាពដោយច្បាប់ពណ៌/រាង (computer-vision heuristic) មិនមែន Neural Network ដែលបានបង្រៀនរួចទេ។ វាមិនធានាស្គាល់គ្រាប់បានត្រឹមត្រូវ 100% ហើយមិនទាន់ចាប់រូបភាព Live ពីអេក្រង់ហ្គេម ឬគណនាការប៉ះជញ្ជាំង/រន្ធបាល់ពិតប្រាកដទេ។ ដើម្បីបង្កើត AI Model ពិត ត្រូវមានសំណុំរូបភាពហាត់បង្រៀនដែលបានដាក់ស្លាកទីតាំងគ្រាប់ (labelled dataset) និងធ្វើតេស្តលើឧបករណ៍ Android។

## Privacy និង Internet
ការវិភាគក្នុង Version នេះដំណើរការលើរូបភាពដែលអ្នកជ្រើសរើសនៅលើទូរស័ព្ទ។ មិនមាន API, មិនផ្ញើរូបភាពទៅ Internet និងមិនត្រូវការ Internet សម្រាប់ការវិភាគទេ។


## Dataset Starter v4
រូបគំរូ និង annotation សម្រាប់គ្រាប់លេខ 1–15 ស្ថិតនៅក្នុង `training_dataset/`។ វាជាទិន្នន័យចាប់ផ្តើម មិនមែន model ដែលបាន train រួចទេ។ សូមអាន `training_dataset/README_KM.md` មុនប្រើ។
