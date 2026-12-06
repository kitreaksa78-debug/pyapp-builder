# Pool Live Guideline (8 Ball Pool, live memory)

កម្មវិធី Android ដែលអានទិន្នន័យបាល់ និងទិសដៅ aim ពី memory របស់ហ្គេមដែលកំពុងដំណើរការ ហើយគូរគន្លង (បន្ទាត់ cue, ចំណុចប៉ះ, ទិសបាល់គោលដៅ, ទិស cue ក្រោយប៉ះ) ពីលើអេក្រង់។

## ស្ថានភាពពិតប្រាកដ

| ផ្នែក | ស្ថានភាព |
|---|---|
| Offset / pointer chain / struct layout របស់ 8 Ball Pool | **មិនមាន** ។ ក្នុង `game.json` ទាំង ២៣ field គឺ `UNSET` ។ ខ្ញុំមិនបានវាស់ពីហ្គេមពិត ហើយមិនបានបង្កើតលេខសម្រាប់ជំនួសទេ |
| ឈ្មោះ module `libgame-BPM-GooglePlay-Gold-Release-Module-4098.so` និង package `com.miniclip.eightballpool` | យកពី zip ដែលអ្នកផ្ញើ មិនទាន់បញ្ជាក់ក្នុង `/proc/<pid>/maps` |
| Geometry (cushion bounce, ball contact, ប៉ះគ្នាបែប ideal) | បានពិនិត្យ ១៧ ករណីលើ host |
| Reader, module lookup, pointer chain, ដោះ tag byte, decode snapshot | បានពិនិត្យលើ process កូនដែលផ្ទុកទិន្នន័យ **ក្លែងក្លាយ** ប៉ុណ្ណោះ |
| ការ build APK (Gradle + NDK) | **មិនទាន់ build** ។ sandbox មិនមាន Android SDK/NDK/Gradle |
| ដំណើរការលើ device ឬ emulator ពិត, root helper, overlay | **មិនទាន់ត្រួតពិនិត្យ** |
| ដំណើរការក្នុងហ្គេមពិត | **មិនទាន់ត្រួតពិនិត្យ** |

កម្មវិធីនឹងមិនគូរអ្វីទេ រហូតដល់ field ចាំបាច់ទាំងអស់មានតម្លៃ (ដំណើរការ root មិនចាប់ផ្តើនទេ ហើយអេក្រង់បង្ហាញ field ដែលនៅខ្វះ)។

## ស្ថាបត្យកម្ម

- **App ធម្មតា** (Kotlin): `MainActivity` (ប៊ូតុង, calibrate, ស្ថានភាព), `OverlayService` (overlay foreground service), `TrajectoryView` (គូរ), `Calibration` (ប្តូរ game unit ទៅ pixel), `LiveConfigLoader` (អាន `game.json`, ទប់ស្កាត់ពេលមាន `UNSET`)។
- **Root helper**: `RootRunner` ដំណើរការ `su -c "CLASSPATH=<apk> app_process / com.rebase.poollive.RootMain <lib> <cfg>"` ។ `RootMain` ផ្ទុក `libpoollive.so` ហើយហៅ `NativeBridge.step()` រៀងរាល់ ~33 ms រួចបោះពុម្ព text frame ទៅ stdout។ ត្រូវការ root ព្រោះ app ធម្មតាមិនអាចអាន `/proc/<pid>/mem` របស់ app ផ្សេង។
- **Native** (`app/src/main/cpp`, C++20): `process_mem` (រក pid ពី cmdline, រក module ពី maps ដោយយក mapping ដែល file offset 0, អានដោយ `process_vm_readv` បន្ទាប់មក `/proc/pid/mem`, ពិនិត្យ pid ជាន់គ្នាតាម starttime), `game_state` (resolve chain, decode បាល់ និង aim, ពិនិត្យតម្លៃ, បង្កើត frame), `aim_math` (geometry), `live_config` (parse)។
- Pointer ដែលអានពី game ត្រូវដោះ top byte (heap tag របស់ Android 11+) មុនប្រើ។

## Build

ត្រូវការ Android Studio ថ្មី (ឬ Gradle 8.7+), Android SDK 34, NDK និង CMake 3.22.1 (ពី SDK Manager)។ ខ្ញុំមិនបាន build ទេ ដូច្នេះជំនាន់ plugin (AGP 8.5.2, Kotlin 1.9.24) មិនទាន់បានបញ្ជាក់។ មិនមាន Gradle wrapper ក្នុង zip។

```
gradle :app:assembleDebug
```

Host checks (Linux, g++, python3):

```
sh native-tests/run.sh
```

## ការប្រើប្រាស់

1. Device ត្រូវ root (Magisk) ឬ emulator ដែលអនុញ្ញាត `su`។ ដំឡើង APK។
2. វាស់ field ក្នុង `game.json` (ខាងក្រោម)។ ដាក់ឯកសារដោយមិនចាំបាច់ build ឡើងវិញ៖
   `adb push game.json /sdcard/Android/data/com.rebase.poollive/files/game.json`
   (ឯកសារនេះបដិសេធ asset ដែលបង្កប់។ ពិនិត្យទម្រង់ជាមុនដោយ `python3 tools/check_config.py game.json`)
3. បើកកម្មវិធី → Grant overlay permission → Start overlay។ បើកហ្គេម ហើយចូលតុ។
4. Calibrate: ចុច "Calibrate" រួចប៉ះជ្រុងទល់គ្នាពីរនៃតំបន់ដែល **ចំណុចកណ្តាលបាល់** អាចផ្លាស់ទី (ត្រូវនឹង `table_min/max`)។ បើបន្ទាត់ចាប់ផ្តើនមិនត្រង់បាល់ cue សាកល្បង "Swap axes", "Flip horizontal", "Flip vertical"។

## វិធីវាស់ field (គ្មាន offset ដែលខ្ញុំអាចផ្តល់ឱ្យទេ)

ឧបករណ៍ដែលអាចប្រើលើ device root ឬ emulator៖ GameGuardian, scanmem, Frida, ឬ ReClass ។ សូមកត់ត្រា `source` និង `build` គ្រប់ field។

1. **Package/module**: `cat /proc/<pid>/maps | grep libgame` ដើម្បីបញ្ជាក់ឈ្មោះ module។ `rva` ទាំងអស់ = អាសយដ្ឋាន − start នៃ mapping ដែល file offset 0 របស់ module នោះ។
2. **បញ្ជីបាល់**: រក float x,y របស់បាល់ cue (scan តម្លៃ, ផ្លាស់ទីបាល់ពេល ball-in-hand, scan តម្លៃដែលប្តូរ)។ struct បាល់ជាប់គ្នាមាន `id` (int32), x, y, និង byte ស្ថានភាព។ វាស់ចម្ងាយរវាងបាល់ជាប់គ្នា → `balls_stride` ហើយ offset ក្នុង struct → `balls_*_off` ។ បញ្ជាក់ `balls_coord_type` (f32 ឬ f64)។
3. **Array និង count**: scan រក pointer ដែលចង្អុលទៅ array (ក្នុង memory តម្លៃអាចមាន tag `0xb4…` ពីខាងលើ ចូលរួមស្វែងរកដោយ mask)។ ត្រូវរក root ក្នុង region `rw-p` របស់ module (`.data`/`.bss`) ដើម្បីបាន `rva` ស្ថិរភាព ហើយកត់ chain `rva:off1,off2`។ count គឺ int32 (ប្តូរពេលបាល់ចូលហោប៉ៅ) ឬ end pointer បើជា vector → `balls_count_kind=end_ptr`។ បើបាល់ជា pointer ក្នុង array → `balls_elem_is_pointer=true`, `balls_stride=8`។
4. **Present**: byte ដែលប្តូរពេលបាល់ចូលហោប៉ៅ → `balls_present_off` និង `balls_present_mode`។ `cue_ball_id` = id ដែលបាល់ cue មាន។
5. **Aim**: ពេលអូស aim តម្លៃដែលប្តូរជាបន្តបន្ទាប់។ បើ x²+y²≈1 → `dir_xy`; បើតម្លៃតែមួយ → `angle_rad` (កម្មវិធីអានជា atan2(y,x) ក្នុង game coordinates ។ បើហ្គេមប្រើ convention ផ្សេង បន្ទាត់នឹងខុសទិស ហើយត្រូវកែ)។
6. **Table**: `table_min/max_x/y` = កូអរដោនេកណ្តាលបាល់ពេលបាល់ជាប់ cushion (អានពីបាល់ដែលឈប់ជាប់ cushion)។ `ball_radius` = ពាក់កណ្តាលចម្ងាយកណ្តាលរវាងបាល់ពីរដែលប៉ះគ្នា។ ឯកតា = ឯកតារបស់ហ្គេម មិនមែន meter ទេ។
7. **ផ្ទៀងផ្ទាត់ក្នុងហ្គេម**: បន្ទាត់ cue ត្រូវចាប់ផ្តើនត្រង់បាល់ cue និងស្របនឹងបន្ទាត់របស់ហ្គេម។ បន្ទាប់ពីចាប់ផ្តើមហ្គេមឡើងវិញ ត្រូវបញ្ជាក់ chain ម្តងទៀត (heap address ប្តូរ ប៉ុន្តែ rva របស់ root គួរថេរក្នុង build ដូចគ្នា)។

បើ field ណាមួយត្រូវបានការពារ (XOR, ការអ៊ិនគ្រីប, ឬ anti-tamper) ការអានត្រង់ៗនឹងមិនបានទេ ហើយនោះមិនទាន់ដោះស្រាយក្នុង project នេះ។

## ដែនកំណត់នៃគំរូ

- Physics: ideal ប៉ុណ្ណោះ (មុំចូល = មុំចេញ, គ្មាន spin/english, គ្មានការបាត់បង់ថាមពល, បាល់ស្មើម៉ាស់, គ្មានកកិត)។ ហ្គេមពិតមិនដូចនេះទាំងស្រុង ដូច្នេះបន្ទាត់ក្រោយ cushion ឬក្រោយប៉ះអាចខុស។
- ហោប៉ៅ (pocket) មិនត្រូវបានគណនាទេ។ បន្ទាត់ក្រោយប៉ះបាល់ផ្សេងមិនគិតបាល់ទីបី។
- ការអានមិន lock ទៅតាម frame ដូច្នេះអាចមាន tear កម្រ ១ frame។
- Table ត្រូវតែ axis-aligned ជាមួយអេក្រង់ (មានតែ swap/flip ប៉ុណ្ណោះ)។

## Frame protocol (stdout របស់ root helper)

```
FRAME <seq> balls=<n> dropped=<m>
CUE x y            AIM dx dy
SEG x1 y1 x2 y2    (path cue; ច្រើនបន្ទាត់)
HIT id cx cy ox oy (cue centre ពេលប៉ះ, centre បាល់គោលដៅ)
OSEG ...           (path បាល់គោលដៅ)    CSEG ... (path cue ក្រោយប៉ះ)
END
```
Line `STATUS ...` = ស្ថានភាព, `HB` = heartbeat (ឱ្យ helper ចេញពេល app បិទ)។
