# Pool Aim – Four Corner Tool (Fixed)

## ការកែប្រែ
- បង្ហាញកូអរដោនេជា **Screen X/Y** ដោយបូកទីតាំងពិតរបស់ Overlay view លើអេក្រង់។
- ពេលបានចុច 4 ជ្រុង បង្ហាញ Width avg, Height avg និង Area ជា px/px²។
- ផ្ទាំងព័ត៌មានតូចជាងមុន ដើម្បីកុំឱ្យប៊ូតុងកាត់ផ្នែកខាងក្រោម។
- ចុច P1 → P2 → P3 → P4 តាមលំដាប់ជុំវិញតុ (កុំឆ្លងកាត់អង្កត់ទ្រូង)។

## របៀបប្រើ
1. Build APK ដោយ GitHub Actions (workflow មានក្នុង `.github/workflows/android-apk.yml`)។
2. ដំឡើង APK និងអនុញ្ញាត Display over other apps។
3. បើកហ្គេម ហើយបើក DRAW ON។
4. ចុចចំណុចទាំង 4 តាមលំដាប់ជុំវិញតំបន់តុដែលចង់វាស់។
5. ពេលបង្ហាញទំហំហើយ ចុច DRAW OFF ដើម្បីចុចហ្គេមវិញ។

## ចំណាំសំខាន់
- Width/Height ជាមធ្យមនៃជ្រុងទល់មុខទាំងពីរ មិនមែនជាទំហំស្តង់ដារដែលបានកែ perspective ទេ។
- ដាក់ចំណុចលើគែមខាងក្នុងនៃ cushion ប្រសិនបើចង់បានទំហំ playable area; ដាក់លើគែមក្រៅ ប្រសិនបើចង់បានទំហំខាងក្រៅតុ។
- កូអរដោនេ Screen X/Y ជាទីតាំងលើអេក្រង់ Android។ អាចនៅតែខុសពី coordinate system របស់ game engine ប្រសិនបើ game render មាន scaling/crop ផ្សេង។
- Source project នេះមិនទាន់បាន compile/test ជា APK នៅទីនេះទេ។ Build ប្រើ JDK 17 និង JVM target 17។
