# Pool AI Robot — Number + Color Dataset v5

## គោលការណ៍ស្គាល់គ្រាប់
AI ត្រូវស្គាល់លក្ខណៈ 3 យ៉ាង ហើយបន្ទាប់មកទើបកំណត់អត្តសញ្ញាណគ្រាប់៖
1. លេខលើគ្រាប់ (1–15)
2. ពណ៌ (yellow, blue, red, purple, orange, green, maroon, black)
3. លំនាំ (solid ឬ stripe)

ឧទាហរណ៍៖ លេខ 9 + ពណ៌លឿង + stripe = គ្រាប់លេខ 9។

## Mapping ស្តង់ដារ
- 1/9 = លឿង; 2/10 = ខៀវ; 3/11 = ក្រហម
- 4/12 = ស្វាយ; 5/13 = ទឹកក្រូច; 6/14 = បៃតង
- 7/15 = ក្រហមចាស់; 8 = ខ្មៅ
- 1–7 = solid; 9–15 = stripe; 8 = black
- Cue ball = ស/គ្មានលេខ (មិនមានក្នុងរូប rack គំរូនេះ)

## ទិន្នន័យក្នុង ZIP
- `images/train/eight_ball_rack_sample.jpg`
- `labels/train/eight_ball_rack_sample.txt` (YOLO class labels តាមលេខ)
- `annotations_number_color.json` (លេខ + ពណ៌ + solid/stripe + bounding boxes)
- `ball_identity_map.json` (mapping លេខទៅពណ៌/លំនាំ)

## ការកំណត់
រូបនេះមានតែមួយសន្លឹក។ Bounding boxes ត្រូវបានគូសប្រហាក់ប្រហែលដោយដៃ។ វាជា dataset starter មិនមែន AI model ដែលបាន train រួចទេ។ វាមិនអាចធានាស្គាល់គ្រាប់ក្នុង gameplay បានទេ។ ត្រូវការរូប Screenshot ពីហ្គេមច្រើនសន្លឹក មានមុំ/ពន្លឺ/ទីតាំង/ការបាំងខុសៗគ្នា និង labels ដែលបានពិនិត្យ។

AI inference គួរតែបញ្ចេញលទ្ធផលជា៖ `number`, `color`, `pattern`, `confidence`, `bounding_box`។ ប្រសិនបើ confidence ទាប ត្រូវបង្ហាញ `Unknown` ហើយសុំឱ្យអ្នកប្រើកែតម្រូវ ជំនួសការទាយ។
