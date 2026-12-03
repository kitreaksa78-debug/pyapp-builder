#!/usr/bin/env python3
"""តេស្ត ZIP → APK backend: ពន្លា/ពិនិត្យ ZIP និង endpoint /api/zip/build។

រត់: python3 tests/test_zipbuild.py
APK ពិតកើតចេញពី GitHub Actions — នៅទីនេះពិនិត្យ validation, zip-slip, root
detection និងសារកំហុស (គ្មាន GH_TOKEN ក្នុង VM → endpoint ត្រឡប់ 503 ជាការត្រឹមត្រូវ)។
"""
import io
import os
import sys
import xml.etree.ElementTree as ET
import zipfile

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
sys.path.insert(0, ROOT)
import zipbuild  # noqa: E402

fails = 0


def ok(cond, label):
    global fails
    if cond:
        print('  ok   ' + label)
    else:
        fails += 1
        print('  FAIL ' + label)


def eq(actual, expected, label):
    ok(actual == expected, label if actual == expected
       else '%s  (got %r want %r)' % (label, actual, expected))


def make_zip(entries):
    buf = io.BytesIO()
    with zipfile.ZipFile(buf, 'w', zipfile.ZIP_DEFLATED) as zf:
        for name, data in entries.items():
            zf.writestr(name, data)
    return buf.getvalue()


SETTINGS = 'rootProject.name = "Demo"\ninclude(":app")\n'
ROOT_BUILD = '''
plugins {
    id("com.android.application") version "8.5.2" apply false
}
'''
APP_BUILD = '''
plugins { id("com.android.application") }
android {
    namespace = "com.example.demo"
    compileSdk = 34
    defaultConfig {
        applicationId = "com.example.demo"
        minSdk = 24
        targetSdk = 34
    }
}
'''
MANIFEST = '<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="com.example.demo"><application/></manifest>'
KT = 'package com.example.demo\nclass MainActivity\n'
WRAPPER = 'distributionUrl=https\\://services.gradle.org/distributions/gradle-8.7-bin.zip\n'

FLAT = {
    'settings.gradle.kts': SETTINGS,
    'build.gradle.kts': ROOT_BUILD,
    'gradlew': '#!/bin/sh\n',
    'gradle/wrapper/gradle-wrapper.properties': WRAPPER,
    'app/build.gradle.kts': APP_BUILD,
    'app/src/main/AndroidManifest.xml': MANIFEST,
    'app/src/main/java/com/example/demo/MainActivity.kt': KT,
    'app/build/intermediates/junk.txt': 'skip me',
    '.git/config': '[core]',
    'README.md': '# demo',
}

print('== extract / zip-slip ==')
files = zipbuild.extract(make_zip(FLAT))
ok('app/build/intermediates/junk.txt' not in files, 'កាត់ folder build/ ចេញ')
ok('.git/config' not in files, 'កាត់ .git ចេញ')
eq(len(files), 8, 'ចំនួន file បន្ទាប់ពីកាត់ (10 - build - .git)')
for bad in ('../evil.txt', '/etc/passwd', 'a/../../evil.txt', 'C:/evil.txt'):
    try:
        zipbuild.extract(make_zip({'settings.gradle': SETTINGS, bad: 'x'}))
        ok(False, 'បដិសេធ path គ្រោះថ្នាក់: ' + bad)
    except zipbuild.ZipError:
        ok(True, 'បដិសេធ path គ្រោះថ្នាក់: ' + bad)
try:
    zipbuild.extract(b'not a zip')
    ok(False, 'បដិសេធ file មិនមែន ZIP')
except zipbuild.ZipError:
    ok(True, 'បដិសេធ file មិនមែន ZIP')
try:
    zipbuild.extract(make_zip({}))
    ok(False, 'បដិសេធ ZIP ទទេ')
except zipbuild.ZipError:
    ok(True, 'បដិសេធ ZIP ទទេ')

print('== inspect (project ត្រឹមត្រូវ) ==')
info = zipbuild.inspect_zip(make_zip(FLAT))
eq(info['problems'], [], 'គ្មានបញ្ហា')
eq(info['root'], '', 'root = zip root')
eq(info['package'], 'com.example.demo', 'applicationId → package សម្រាប់ job')
eq(info['summary']['app_id'], 'com.example.demo', 'summary app_id')
eq(info['summary']['compile_sdk'], '34', 'summary compileSdk')
eq(info['summary']['min_sdk'], '24', 'summary minSdk')
eq(info['summary']['wrapper'], '8.7', 'Gradle wrapper version')
ok(info['summary']['gradlew'] is True, 'រកឃើញ gradlew')
ok(info['files']['app/src/main/AndroidManifest.xml'], 'មាន manifest')

print('== inspect (ZIP មាន top folder) ==')
wrapped = {('MyApp/' + k): v for k, v in FLAT.items()}
info2 = zipbuild.inspect_zip(make_zip(wrapped))
eq(info2['root'], 'MyApp', 'រកឃើញ top folder')
eq(info2['problems'], [], 'top folder → គ្មានបញ្ហា')
ok('settings.gradle.kts' in info2['files'], 'strip prefix រួច keys ចាប់ពី root')
eq(info2['summary']['root'], 'MyApp', 'summary បង្ហាញ root')

print('== inspect (ZIP ខ្វះ file) ==')
missing = {'settings.gradle.kts': SETTINGS, 'app/build.gradle.kts': APP_BUILD}
info3 = zipbuild.inspect_zip(make_zip(missing))
ok(any('AndroidManifest' in p for p in info3['problems']), 'រាយបញ្ហាខ្វះ Manifest')
ok(any('source' in p for p in info3['problems']), 'រាយបញ្ហាខ្វះ source')
nosettings = {'build.gradle.kts': ROOT_BUILD, 'app/src/main/AndroidManifest.xml': MANIFEST,
              'app/src/main/java/A.kt': KT}
info4 = zipbuild.inspect_zip(make_zip(nosettings))
ok(any('settings.gradle' in p for p in info4['problems']), 'រាយបញ្ហាខ្វះ settings.gradle')

print('== inspect (project គ្រប់ប្រភេទ) ==')
_fl = zipbuild.inspect_zip(make_zip({
    'pubspec.yaml': 'name: demo\n', 'lib/main.dart': 'void main() {}\n',
    'README.md': '# demo',
}))
eq(_fl['kind'], 'flutter', 'Flutter ZIP → kind=flutter')
eq(_fl['problems'], [], 'Flutter ZIP មិនបដិសេធ (គ្មាន Gradle)')
ok(_fl['summary']['kind'] == 'Flutter (Dart)', 'summary បង្ហាញ kind Flutter')
_rn = zipbuild.inspect_zip(make_zip({
    'package.json': '{"dependencies":{"expo":"~51.0.0"}}',
    'App.js': 'export default function App(){return null}\n',
}))
eq(_rn['kind'], 'reactnative', 'RN ZIP → kind=reactnative')
eq(_rn['problems'], [], 'RN ZIP មិនបដិសេធ')
_py = zipbuild.inspect_zip(make_zip({
    'buildozer.spec': '[app]\ntitle = Demo\n', 'main.py': 'print(1)\n',
}))
eq(_py['kind'], 'python', 'Kivy ZIP → kind=python')
eq(_py['problems'], [], 'Python ZIP មិនបដិសេធ')
_custom = zipbuild.inspect_zip(make_zip({
    '.pyapp-build.json': '{"build_command":"make apk","artifact_glob":"bin/*.apk"}',
    'Makefile': 'apk:\n\techo hi\n',
}))
eq(_custom['kind'], 'custom', 'build_command → kind=custom')
eq(_custom['problems'], [], 'Custom build ZIP មិនបដិសេធ')
_bad = zipbuild.inspect_zip(make_zip({'notes.txt': 'x'}))
eq(_bad['kind'], 'unknown', 'គ្មាន marker → kind=unknown')
ok(any('មិនស្គាល់ប្រភេទ' in p for p in _bad['problems']),
   'unknown → សារប្រាប់ប្រភេទដែលគាំទ្រ')
_wrap_fl = zipbuild.inspect_zip(make_zip({
    'MyApp/pubspec.yaml': 'name: demo\n', 'MyApp/lib/main.dart': 'void main() {}\n',
}))
eq(_wrap_fl['root'], 'MyApp', 'Flutter ZIP មាន top folder → root ត្រឹមត្រូវ')
eq(_wrap_fl['problems'], [], 'Flutter top folder → គ្មានបញ្ហា')

print('== Java multi-catch មិនត្រឹមត្រូវ → កែស្វ័យប្រវត្តិ ==')
_java_bad = (
    'package com.example.demo;\n'
    'import java.io.*;\n'
    'class A {\n'
    '  void f() throws Exception {\n'
    '    try { g(); }\n'
    '    catch (IOException | FileNotFoundException e) { }\n'
    '    catch (RuntimeException | Exception e) { }\n'
    '    catch (InterruptedException | IOException e) { }\n'
    '  }\n'
    '}\n')
_ji = zipbuild.inspect_zip(make_zip({**FLAT,
    'app/src/main/java/com/example/demo/A.java': _java_bad}))
_src = _ji['files']['app/src/main/java/com/example/demo/A.java']
ok('catch (IOException e)' in _src,
   'IOException | FileNotFoundException → IOException')
ok('catch (Exception e)' in _src, 'RuntimeException | Exception → Exception')
ok('catch (InterruptedException | IOException e)' in _src,
   'type មិនជាប់ subclass → រក្សាដើម')
eq(len(_ji['fixes']), 2, 'រាយ 2 កន្លែងដែលបានកែ')
ok(all(f.startswith('app/src/main/java/') for f in _ji['fixes']),
   'fix បញ្ជាក់ឈ្មោះ file')

print('== endpoint /api/zip/build ==')
import app as web  # noqa: E402
client = web.app.test_client()
r = client.post('/api/zip/build', data={}, content_type='multipart/form-data')
eq(r.status_code, 400, 'គ្មាន file → 400')
eq((r.get_json() or {}).get('step'), 'upload', 'step=upload')
bad = client.post('/api/zip/build',
                  data={'zip': (io.BytesIO(make_zip({'a.txt': 'x'})), 'bad.zip')},
                  content_type='multipart/form-data')
eq(bad.status_code, 400, 'ZIP គ្មាន project ស្គាល់ → 400')
ok('មិនស្គាល់ប្រភេទ' in (bad.get_json() or {}).get('error', ''),
   'សារកំហុសច្បាស់ពី validation')
good = client.post('/api/zip/build',
                   data={'zip': (io.BytesIO(make_zip(FLAT)), 'demo.zip')},
                   content_type='multipart/form-data')
gh_ready = bool(web.GH_REPO and web.GH_TOKEN)
if gh_ready:
    eq(good.status_code, 201, 'project ត្រឹមត្រូវ → 201 (បញ្ជូនទៅ build)')
    jid = (good.get_json() or {}).get('id', '')
    ok(bool(jid), 'ត្រឡប់ job id')
else:
    eq(good.status_code, 503, 'គ្មាន GH_TOKEN → 503 (build ក្នុង cloud មិនអាចធ្វើ)')
    ok('GH_REPO' in (good.get_json() or {}).get('error', ''), 'សារបញ្ជាក់ GH_REPO/GH_TOKEN')

print('== endpoint /api/zip/inspect (បង្ហាញឯកសារមុន build) ==')
ins = client.post('/api/zip/inspect',
                  data={'zip': (io.BytesIO(make_zip(FLAT)), 'demo.zip')},
                  content_type='multipart/form-data')
ij = ins.get_json() or {}
eq(ins.status_code, 200, 'ZIP ត្រឹមត្រូវ → 200')
ok(ij.get('ok') is True, 'ok=true')
ok(bool(ij.get('upload_id')), 'ត្រឡប់ upload_id (build ដោយមិន upload ម្តងទៀត)')
ok(len(ij.get('list') or []) >= 5, 'បញ្ជីឯកសារពេញលេញ')
ok(all(set(e) == {'path', 'size'} for e in ij['list']), 'ធាតុនីមួយៗមាន path + size')
ok('app/src/main/AndroidManifest.xml' in [e['path'] for e in ij['list']], 'បញ្ជីមាន manifest')
eq(ij.get('name'), 'demo.zip', 'ឈ្មោះ file សម្រាប់ title')
badins = client.post('/api/zip/inspect',
                     data={'zip': (io.BytesIO(make_zip({'a.txt': 'x'})), 'bad.zip')},
                     content_type='multipart/form-data')
eq(badins.status_code, 400, 'ZIP ខ្វះ Gradle → 400')
ok(bool((badins.get_json() or {}).get('problems')), 'បង្ហាញបញ្ហាទាំងអស់')
ok(not (badins.get_json() or {}).get('upload_id'), 'ZIP ខូច → គ្មាន upload_id')

print('== upload cache (inspect → build) ==')
token = zipbuild.save_upload(make_zip(FLAT), 'demo.zip')
data, name = zipbuild.load_upload(token)
eq(name, 'demo.zip', 'load_upload ត្រឡប់ឈ្មោះ')
ok(len(data) > 0, 'load_upload ត្រឡប់ ZIP')
try:
    zipbuild.load_upload('../../etc/passwd')
    ok(False, 'token មិនត្រឹមត្រូវ → ZipError')
except zipbuild.ZipError:
    ok(True, 'token មិនត្រឹមត្រូវ → ZipError')
try:
    zipbuild.load_upload('0' * 16)
    ok(False, 'token បាត់ → ZipError')
except zipbuild.ZipError:
    ok(True, 'token បាត់ → ZipError')
b2 = client.post('/api/zip/build', data={'upload_id': token},
                 content_type='multipart/form-data')
eq(b2.status_code, 503 if not gh_ready else 201, 'build ពី upload_id ដំណើរការ')
exp = client.post('/api/zip/build', data={'upload_id': 'f' * 16},
                  content_type='multipart/form-data')
eq(exp.status_code, 410, 'upload ផុតកំណត់ → 410 (UI upload ម្តងទៀត)')
ok((exp.get_json() or {}).get('expired') is True, 'flag expired')

print('== push_branch clean (គ្មាន file repo មេលាយ) ==')


class FakeGH(web.GitHub):
    def __init__(self):
        self.repo = 'o/r'
        self.calls = []
        self.tree = None

    def call(self, path, method='GET', body=None):
        self.calls.append((path, method))
        if '/git/ref/heads/' in path:
            return {'object': {'sha': 'BASE'}}
        if '/git/commits/' in path and method == 'GET':
            return {'tree': {'sha': 'TREE'}}
        if 'recursive=1' in path:
            return {'tree': [
                {'path': '.github/workflows/build-zip-apk.yml', 'type': 'blob',
                 'mode': '100644', 'sha': 'WF'},
                {'path': 'settings.gradle.kts', 'type': 'blob', 'mode': '100644',
                 'sha': 'STALE'},
                {'path': 'app', 'type': 'tree', 'mode': '040000', 'sha': 'SUBTREE'},
            ]}
        if path.endswith('/git/trees') and method == 'POST':
            self.tree = body
            return {'sha': 'NEWTREE'}
        if path.endswith('/git/commits') and method == 'POST':
            return {'sha': 'COMMIT'}
        return {}


fake = FakeGH()
fake.push_branch('build/x', {'settings.gradle': 'rootProject.name = "x"',
                            'app/build.gradle': 'x'}, 'm', clean=True)
paths = [e['path'] for e in (fake.tree or {}).get('tree', [])]
ok('base_tree' not in (fake.tree or {}), 'clean → គ្មាន base_tree')
ok('.github/workflows/build-zip-apk.yml' in paths, 'clean → workflow នៅជាប់')
ok('settings.gradle.kts' not in paths, 'clean → គ្មាន settings.gradle.kts ចាស់របស់ repo')
ok('settings.gradle' in paths, 'clean → file របស់អ្នកប្រើមាន')
ok('app' not in paths, 'clean → app/ របស់ repo (Flask) មិនលាយ')
fake2 = FakeGH()
fake2.push_branch('build/y', {'a.txt': 'x'}, 'm')
ok('base_tree' in (fake2.tree or {}), 'ធម្មតា → base_tree នៅដូចដើម')

print('== ចាត់ប្រភេទ project ពេល import (គ្រប់ app ទាំងអស់) ==')
import ide  # noqa: E402 — ត្រូវការបន្ទាប់ពី app/zipbuild

ok(ide.project_kind(FLAT) == 'gradle', 'Android project ពេញលេញ → gradle (build ដូចដើម)')
ok(ide.is_android_project({'AndroidManifest.xml': '<manifest/>'}),
   'Manifest មួយក៏រាប់ជា Android project')
SRC_ONLY = {
    'app/src/main/AndroidManifest.xml':
        '<manifest xmlns:android="http://schemas.android.com/apk/res/android" '
        'package="com.example.pool"><application android:label="@string/app_name"/></manifest>',
    'app/src/main/java/com/example/pool/OverlayService.java':
        'package com.example.pool;\nclass OverlayService {}\n',
}
ok(ide.project_kind(SRC_ONLY) == 'android', 'source សុទ្ធ (គ្មាន settings.gradle) → android')
wrapped = ide.prepare_android_project(SRC_ONLY, 'Pool Floating')
ok(all(k in wrapped for k in SRC_ONLY), 'file អ្នកប្រើមិនត្រូវបាត់/របួស')
ok('settings.gradle.kts' in wrapped and 'include(":app")' in wrapped['settings.gradle.kts'],
   'បំពេញ settings.gradle.kts')
ok('app/build.gradle.kts' in wrapped and
   'applicationId = "com.example.pool"' in wrapped['app/build.gradle.kts'],
   'build.gradle.kts ប្រើ package ពី Manifest')
ok('signing/debug.p12' not in wrapped['app/build.gradle.kts'],
   'គ្មាន signing config ដែលខ្វះ file ក្នុង build branch')
ok('com.android.application' in wrapped['build.gradle.kts'], 'root build.gradle.kts មាន AGP')
ok('@string/app_name' in wrapped['app/src/main/AndroidManifest.xml'] and
   'res/values/strings.xml' in "".join(wrapped.keys()),
   'បំពេញ string ដែល Manifest សំដៅ')
KEEP = {'app/build.gradle.kts': 'android { }\n'}
ok(ide.prepare_android_project(dict(SRC_ONLY, **KEEP), 'x')['app/build.gradle.kts'] == 'android { }\n',
   'build.gradle របស់អ្នកប្រើមិនត្រូវសរសេរជំនួស')
ROOTMOD = {'src/main/AndroidManifest.xml': SRC_ONLY['app/src/main/AndroidManifest.xml'],
           'src/main/java/A.kt': 'package com.example.pool\n'}
root_out = ide.prepare_android_project(ROOTMOD, 'Root')
ok('include(":app")' not in root_out['settings.gradle.kts'] and
   'id("com.android.application") version "8.5.2"' in root_out['build.gradle.kts'],
   'project module តែមួយនៅ root → build.gradle.kts មាន version ដែរ')
ok(ide.project_kind({'index.html': ''}) == 'webview', 'HTML → webview')
ok(ide.project_kind({'site/home.html': ''}) == 'webview', 'HTML ឈ្មោះផ្សេង → webview')
ok(ide.project_kind({'MainActivity.kt': ''}) == 'kotlin', '.kt → kotlin')
ok(ide.project_kind({'native-lib.cpp': ''}) == 'ndk', '.cpp → ndk')
ok(ide.project_kind({'main.py': ''}) == 'python', '.py → python (Chaquopy)')
ok(ide.project_kind({'notes.txt': ''}) == 'other', 'file មិនស្គាល់ → other (មិនបដិសេធ)')
shim = ide.ensure_index_html({'site/home.html': '<h1>x</h1>'}, 'My App')
ok('site/home.html' in shim['index.html'], 'បង្កើត index.html ជា shim ទៅ page ដែលមាន')
ok('index.html' in ide.ensure_index_html({'main.py': 'x'}, 'Py'), 'គ្មាន HTML → index.html អប្បបរមា')

print('== import ZIP រក្សា path ពិត ==')

def _zip(entries):
    buf = io.BytesIO()
    with zipfile.ZipFile(buf, 'w') as zf:
        for name, data in entries.items():
            zf.writestr(name, data)
    return buf.getvalue()


src_only = ide.import_zip(_zip({'src/main/AndroidManifest.xml': '<manifest/>',
                                'src/main/java/A.kt': 'package a\n'}))
ok('src/main/AndroidManifest.xml' in src_only,
   'folder src/ មិនត្រូវដកចេញ (path ពិតរបស់ project)')
ok(ide.project_kind(src_only) == 'android', 'project ដែលមានតែ src/ → android')
ok('src/main/AndroidManifest.xml' in ide.prepare_android_project(src_only, 'A'),
   'wrap មិនប្តូរ path របស់ source')
wrapped_zip = ide.import_zip(_zip({'MyApp/index.html': '<h1>x</h1>', 'MyApp/app.js': ''}))
ok(sorted(wrapped_zip) == ['app.js', 'index.html'], 'top folder ជា wrapper → ដកចេញ')

print('== dotfile config មិនត្រូវបាត់ពេល import ==')
_dot = ide.import_zip(_zip({'index.html': '<h1>x</h1>', '.env.example': 'API_KEY=\n',
                            '.editorconfig': 'root = true\n'}))
ok('.env.example' in _dot, 'import ZIP រក្សា .env.example (Gradle អានវា)')
ok('.editorconfig' in _dot, 'import ZIP រក្សា .editorconfig')
eq(ide.decode_files({'.env.example': 'A=1\n'}), {'.env.example': 'A=1\n'},
   'decode_files យល់ព្រម .env.example')

print('== resource ដែល Manifest យោង តែគ្មាន ==')
_nores = {
    'settings.gradle.kts': SETTINGS,
    'build.gradle.kts': ROOT_BUILD,
    'app/build.gradle.kts': APP_BUILD,
    'app/src/main/AndroidManifest.xml': (
        '<manifest xmlns:android="http://schemas.android.com/apk/res/android" '
        'package="com.example.demo">\n'
        '  <application android:icon="@mipmap/ic_launcher" '
        'android:roundIcon="@mipmap/ic_launcher_round" '
        'android:label="@string/app_name" android:theme="@style/AppTheme" />\n'
        '</manifest>'),
    'app/src/main/java/com/example/demo/MainActivity.kt': 'package com.example.demo\n',
}
_fixed = ide.ensure_android_resources(_nores, 'Pool Mod')
for _dens in ('mdpi', 'hdpi', 'xhdpi', 'xxhdpi', 'xxxhdpi'):
    ok(isinstance(_fixed.get('app/src/main/res/mipmap-%s/ic_launcher.png' % _dens), bytes),
       'បង្កើត ic_launcher.png (%s)' % _dens)
ok('app/src/main/res/mipmap-xxxhdpi/ic_launcher_round.png' in _fixed,
   'បង្កើត ic_launcher_round.png')
ok('<string name="app_name">' in _fixed.get('app/src/main/res/values/strings.xml', ''),
   'បង្កើត @string/app_name')
ok('<style name="AppTheme"' in _fixed.get('app/src/main/res/values/styles.xml', ''),
   'បង្កើត @style/AppTheme')
for _p in ('app/src/main/res/values/strings.xml', 'app/src/main/res/values/styles.xml'):
    ET.fromstring(_fixed[_p])
ok(True, 'XML ដែលបង្កើត parse បាន')
_kept = ide.ensure_android_resources(dict(_fixed, **{
    'app/src/main/res/values/strings.xml': '<resources><string name="app_name">Mine</string></resources>'}),
    'Pool Mod')
ok(_kept['app/src/main/res/values/strings.xml'].count('app_name') == 1,
   'resource ដែលមានស្រាប់មិនត្រូវសរសេរជំនួស')
ok(not any('res/' in n for n in ide.ensure_android_resources(
    dict(_nores, **{'app/src/main/AndroidManifest.xml': MANIFEST}), 'A')),
   'project ដែល Manifest មិនយោង resource → មិនបន្ថែមអ្វី')

print('== កែកំហុស Kotlin ដែលបញ្ឈប់ build ==')
_kt = {'A.kt': 'class A {\n    const val K = 1\n    fun f() {\n        const val r = 22f\n    }\n}\n'}
_fx = ide.repair_android_sources(_kt)['A.kt']
ok('    const val K = 1' in _fx, 'const ក្នុង class នៅដើម')
ok('        val r = 22f' in _fx, 'const នៅ local ត្រូវដកចេញ')
ok(ide.repair_android_sources({'a.java': 'class A {}'})['a.java'] == 'class A {}',
   'file មិនមែន Kotlin មិនត្រូវប៉ះ')

print('== workflow សម្រាប់ ZIP ==')
wf = open(os.path.join(ROOT, '.github/workflows/build-zip-apk.yml'), encoding='utf-8').read()
ok('assembleDebug' in wf, 'workflow រត់ assembleDebug')
ok('setup-java' in wf and 'setup-android' in wf, 'workflow ដំឡើង JDK + Android SDK')
ok('build.log' in wf, 'workflow ផ្សព្វផ្សាយ build.log')
ok('out/app.apk' in wf, 'workflow ផ្សព្វផ្សាយ app.apk')
ok('${{ inputs.tag }}' in wf, 'workflow ប្រើ tag ពី dispatch')
ok("could not be found" in wf and '.env.example' in wf,
   'workflow បង្កើត dotfile ទទេ ពេល Gradle អាន file ដែល ZIP មិនមាន')
ok('storeFile' in wf and 'keytool' in wf,
   'workflow បង្កើត keystore តាម path ដែល signingConfig យោង')

print('== project ដើមគ្រប់ mode (IDE) build បាន ==')
import androidproject  # noqa: E402
import re as _re  # noqa: E402

_samples = {
    'webview': {'index.html': '<!doctype html><h1>x</h1>'},
    'kotlin': {},
    'java': {},
    'ndk': {},
    'python': {'main.py': 'def main():\n    return "hi"\n'},
}
for _mode, _files in _samples.items():
    _pkg = 'org.pyapp.qa' + _mode
    try:
        _proj = androidproject.android_project_files(
            'QA ' + _mode, _pkg, _mode, dict(_files))
        _err = ''
    except Exception as _exc:  # noqa: BLE001
        _proj, _err = {}, str(_exc)
    ok(_err == '', 'mode %s → បង្កើត project បាន %s' % (_mode, _err))
    if not _proj:
        continue
    for _need in ('app/build.gradle.kts', 'settings.gradle.kts',
                  'app/src/main/AndroidManifest.xml'):
        ok(_need in _proj, 'mode %s មាន %s' % (_mode, _need))
    try:
        ET.fromstring(_proj['app/src/main/AndroidManifest.xml'])
        ok(True, 'mode %s manifest ជា XML ត្រឹមត្រូវ' % _mode)
    except ET.ParseError as _exc:
        ok(False, 'mode %s manifest XML: %s' % (_mode, _exc))
    _srcs = {n: c for n, c in _proj.items()
             if isinstance(c, str) and n.endswith(('.kt', '.java'))}
    ok(bool(_srcs), 'mode %s មាន source ដើម' % _mode)
    for _name, _code in _srcs.items():
        if not _name.endswith('.kt'):
            continue
        ok(_code.count('{') == _code.count('}'),
           'mode %s %s braces balance' % (_mode, _name.rsplit('/', 1)[-1]))
        # local `val X` ក្នុង scope ជាមួយ `apply { X = ... }` → Kotlin error ពិត
        for _var in _re.findall(r'\bval\s+(\w+)\s*=', _code):
            if _re.search(r'^\s{8,}' + _var + r'\s*=\s', _code, _re.M):
                ok(False, 'mode %s: local val %s ត្រូវ property ក្នុង apply '
                          '(Val cannot be reassigned)' % (_mode, _var))
                break
    if _mode == 'python':
        ok('app/src/main/python/main.py' in _proj, 'python mode ដាក់ main.py')
        ok('com.chaquo.python' in _proj.get('build.gradle.kts', ''),
           'python mode ប្រកាស Chaquopy plugin ក្នុង root gradle')
        ok('chaquopy {' in _proj.get('app/build.gradle.kts', ''),
           'python mode មាន chaquopy block ក្នុង app gradle')
    else:
        ok('com.chaquo.python' not in _proj.get('build.gradle.kts', ''),
           'mode %s មិនបញ្ចូល Chaquopy' % _mode)
    ok('hint' not in _re.findall(r'\bval\s+(\w+)\s*=\s*TextView',
                                 _proj.get('app/src/main/java/org/pyapp/qa'
                                           + _mode + '/MainActivity.kt', '')),
       'mode %s មិនមាន local val hint (shadow EditText.hint)' % _mode)

print('== Java mode: multi-catch ជាប់ subclass → កែមុន compile ==')
_jp = androidproject.android_project_files('M', 'org.pyapp.qajm', 'java', {
    'MainActivity.java': (
        'package org.pyapp.qajm;\nimport java.io.*;\n'
        'public class MainActivity extends android.app.Activity {\n'
        '  void g() { }\n'
        '  void f() { try { g(); } '
        'catch (EOFException | IOException e) { } }\n'
        '}\n'),
})
_jc = _jp['app/src/main/java/org/pyapp/qajm/MainActivity.java']
ok('catch (IOException e)' in _jc, 'java mode → multi-catch កែរួច')
ok('EOFException' not in _jc.split('catch (', 1)[1].split(')', 1)[0],
   'java mode → គ្មាន subclass ក្នុង catch')

print('== parse_problems: Gradle script error ==')
_gradle_log = (
    "FAILURE: Build failed with an exception.\n\n"
    "* Where:\n"
    "Settings file '/home/runner/work/x/x/settings.gradle' line: 9\n\n"
    "* What went wrong:\n"
    "A problem occurred evaluating settings 'x'.\n"
    "> No such property: FAIL_ON_PROJECT_REPOSISORIES for class: "
    "org.gradle.api.initialization.resolve.RepositoriesMode\n\n"
    "* Try:\n"
    "> Run with --info or --debug option\n")
_probs = ide.parse_problems(_gradle_log)
ok(len(_probs) == 1, 'gradle script error → 1 problem (%d)' % len(_probs))
if _probs:
    ok('FAIL_ON_PROJECT_REPOSISORIES' in _probs[0]['message'],
       'problem រក្សាសារ Gradle ពិត')
    eq(_probs[0]['file'], 'settings.gradle', 'problem ចង្អុល settings.gradle')
    eq(_probs[0]['line'], 9, 'problem ចង្អុលបន្ទាត់ 9')
ok(ide.parse_problems('no failure here') == [], 'log ធម្មតា → គ្មាន problem')
ok(ide.parse_problems('') == [], 'log ទទេ → គ្មាន problem')

print('== problems: log ព្រុសរបស់ workflow មិនក្លាយជា error ==')
_noisy_log = "\n".join([
    '2026-12-03T17:02:12.9029080Z ##[group]Run touch build.log',
    '2026-12-03T17:02:12.9125097Z 29:FAILURE: Build failed with an exception.',
    '2026-12-03T17:02:12.9125343Z 31:* What went wrong:',
    '===== 33_Collect artifacts.txt =====',
    '2026-12-03T17:02:12.9144047Z ##[group]Run touch build.log',
    '2026-12-03T17:02:12.9250071Z build log lines: 516',
    '2026-12-03T17:02:12.9307134Z ##[error]Process completed with exit code 1.',
])
eq(ide.parse_problems(_noisy_log), [],
   'grep «What went wrong» + header log មិនបង្កើត problem ក្លែងក្លាយ')
eq(ide.parse_problems('error: ===== 33_Collect artifacts.txt ====='), [],
   'បន្ទាត់ error ដែលមាន header log → មិនបង្កើត problem')
eq(ide.visible_problems(
    [{'file': '', 'line': 0, 'severity': 'error',
      'message': '===== 33_Collect artifacts.txt ====='}], False), [],
   'visible_problems ត្រង log dump ចេញជាន់ទី២')
_dup_log = ('* What went wrong:\n> Could not find com.x:y:1.\n\n'
            '* What went wrong:\n> Could not find com.x:y:1.\n'
            '  Searched in: https://repo\n\n')
_dup = ide.parse_problems(_dup_log)
eq(len(_dup), 1, 'សារ Gradle ស្ទួន → បង្ហាញតែមួយ (%d)' % len(_dup))
ok('Searched in' in _dup[0]['message'] if _dup else False,
   'ទុកសារវែងជាង (មានទីតាំងស្វែងរក)')
_ansi_log = (
    '\x1b[31m* What went wrong:\x1b[0m\n'
    '\x1b[31m> Configuration `:app:debugRuntimeClasspath` contains AndroidX '
    'dependencies, but the `android.useAndroidX` property is not enabled\x1b[0m\n'
    '\x1b[31m  Set `android.useAndroidX=true` in the `gradle.properties` file '
    'and retry.\x1b[0m\n'
    '\n')
_ansi_probs = ide.parse_problems(_ansi_log)
eq(len(_ansi_probs), 1, 'Gradle error ដែលមាន ANSI → 1 problem')
if _ansi_probs:
    ok('\x1b' not in _ansi_probs[0]['message'], 'ANSI color ត្រូវដកចេញពីសារ')
    ok('android.useAndroidX' in _ansi_probs[0]['message'],
       'problem រក្សាមូលហេតុ Gradle ពិត')

print('== Gradle version-check ដែល pipeline ដោះរួច → មិនបង្ហាញជា error ==')
_stale_log = (
    'FAILURE: Build failed with an exception.\n\n'
    '* What went wrong:\n'
    "Failed to apply plugin 'com.android.internal.version-check'.\n"
    '> Minimum supported Gradle version is 9.3.1. Current version is 8.14.3.\n\n'
    '* Try:\n')
eq(len(ide.parse_problems(_stale_log)), 1,
   'គ្មានការព្យាយាមថ្មី → error version-check នៅតែបង្ហាញ')
eq(ide.parse_problems(_stale_log + 'Welcome to Gradle 9.3.1!\n'), [],
   'Gradle 9.3.1 ដំណើរការរួច → សារ version-check មិនបង្ហាញទៀត')

print('== Gradle error ដែលលាក់មូលហេតុជាន់ក្រោយ → បង្ហាញមូលហេតុពិត ==')
_nested_log = (
    '* What went wrong:\n'
    "Could not resolve all artifacts for configuration 'classpath'.\n"
    '> Could not resolve org.jetbrains.kotlin:kotlin-stdlib:2.2.21.\n'
    "   Required by: buildscript of root project 'g'\n"
    '   > Repository MavenRepo is disabled due to earlier error below:\n'
    '      > Could not resolve org.ow2.asm:asm:9.9.\n'
    '         > Could not get resource '
    "'https://repo.maven.apache.org/maven2/org/ow2/asm/asm/9.9/asm-9.9.pom'.\n"
    '            > Could not GET '
    "'https://repo.maven.apache.org/maven2/org/ow2/asm/asm/9.9/asm-9.9.pom'. "
    'Received status code 429 from server: Too Many Requests\n\n'
    '* Try:\n')
_nested = ide.parse_problems(_nested_log)
eq(len(_nested), 1, 'nested cause → 1 problem (%d)' % len(_nested))
ok(bool(_nested) and '429' in _nested[0]['message'],
   'សារ Gradle រួមមូលហេតុពិត (429) មិនកាត់ត្រឹម «disabled due to earlier error»')

print('== AGP → Gradle អប្បបរមា (ជ្រើស Gradle មុន build) ==')
import pathlib
import subprocess
import tempfile


def _agp_need(files):
    with tempfile.TemporaryDirectory() as tmp:
        for name, body in files.items():
            path = pathlib.Path(tmp, name)
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_text(body, encoding='utf-8')
        done = subprocess.run(
            [sys.executable, os.path.join(ROOT, 'agp_gradle.py')],
            cwd=tmp, capture_output=True, text=True)
        return done.stdout.strip()


eq(_agp_need({'build.gradle.kts': ROOT_BUILD}), '8.7',
   'AGP 8.5.2 → Gradle 8.7')
eq(_agp_need({'build.gradle.kts': 'plugins { id("com.android.application") '
                               'version "9.1.1" apply false }'}), '9.3.1',
   'AGP 9.1.1 → Gradle 9.3.1')
eq(_agp_need({'app/build.gradle.kts': 'buildscript { classpath('
                                    '"com.android.tools.build:gradle:9.1.0") }'}),
   '9.3.1', 'buildscript classpath AGP → Gradle ត្រូវ')
eq(_agp_need({'build.gradle': 'plugins { id "org.jetbrains.kotlin.jvm" version "1.9.0" }'}),
   '', 'គ្មាន AGP → គ្មានតម្រូវការ Gradle')

print('== gradle.properties: androidx ត្រូវ useAndroidX=true ==')
_gp = ide.repair_gradle_properties({
    'gradle.properties': 'org.gradle.jvmargs=-Xmx2g\n# keep me\n',
    'app/build.gradle.kts': 'dependencies { implementation("androidx.appcompat:appcompat:1.7.0") }',
})
ok('android.useAndroidX=true' in _gp['gradle.properties'],
   'ខ្វះ useAndroidX → បន្ថែម (កាត់បញ្ហា AndroidX មុន compile)')
ok('# keep me' in _gp['gradle.properties'], 'បន្ទាត់ដើមរក្សាដូចដើម')
_eq_gp = ide.repair_gradle_properties({
    'gradle.properties': 'android.useAndroidX=false\n',
    'build.gradle': 'implementation "androidx.core:core:1.13.0"',
})
ok('android.useAndroidX=true' in _eq_gp['gradle.properties'],
   'useAndroidX=false + androidx → កែជា true')
_plain_gp = ide.repair_gradle_properties({
    'gradle.properties': 'org.gradle.jvmargs=-Xmx1g\n',
    'build.gradle': 'implementation "com.squareup.okhttp3:okhttp:4.12.0"',
})
eq(_plain_gp['gradle.properties'], 'org.gradle.jvmargs=-Xmx1g\n',
   'គ្មាន androidx → មិនប៉ះ gradle.properties')

print('== problems ពេល build ជោគជ័យ ==')
_ok_probs = [
    {'file': 'app/build.gradle.kts', 'line': 3, 'severity': 'error',
     'message': 'Minimum supported Gradle version is 9.3.1'},
    {'file': 'app/src/main/java/X.kt', 'line': 7, 'severity': 'warning',
     'message': 'unused variable'},
]
eq([p['severity'] for p in ide.visible_problems(_ok_probs, True)], ['warning'],
   'build ជោគជ័យ → បង្ហាញតែ warning (គ្មាន error ក្លែងក្លាយ)')
eq(ide.visible_problems(_ok_probs, False), _ok_probs,
   'build បរាជ័យ → បង្ហាញ error ទាំងអស់ដូចដើម')

print('== គ្រប់ភាសា file → បង្កើត project បាន (គ្មាន error) ==')
_matrix = {
    'MainActivity.kt': 'kotlin', 'Main.java': 'java', 'native-lib.cpp': 'ndk',
    'main.py': 'python', 'index.html': 'webview', 'app.js': 'webview',
    'style.css': 'webview',
}
for _name, _want in _matrix.items():
    eq(ide.project_kind({_name: ''}), _want, '%s → %s' % (_name, _want))
# ភាសាដែល Android មិន compile ផ្ទាល់ (Dart, Rust, Go, C#, Ruby, PHP, Lua, Swift,
# shell, SQL…) → មិនបដិសេធ: build ជា WebView app ដែលបើកបានជានិច្ច
for _name in ('main.rs', 'main.go', 'Program.cs', 'main.rb',
              'index.php', 'init.lua', 'app.swift', 'run.sh', 'query.sql',
              'notes.txt', 'app.ts', 'app.vue'):
    _kind = ide.project_kind({_name: ''})
    ok(_kind in ('webview', 'other'),
       '%s → %s (build បាន មិនបដិសេធ)' % (_name, _kind))
    _mode = _kind if _kind in androidproject.MODES else 'webview'
    try:
        _files = ide.ensure_index_html({_name: 'x'}, 'M')
        _p = androidproject.android_project_files('M', 'org.pyapp.qam', _mode, _files)
        ET.fromstring(_p['app/src/main/AndroidManifest.xml'])
        ok(True, '%s → project ពេញលេញ (%s)' % (_name, _mode))
    except Exception as _exc:  # noqa: BLE001
        ok(False, '%s → %s' % (_name, _exc))
ok(ide.project_kind({'main.py': '', 'index.html': ''}) == 'python',
   'Python + HTML → python (code ពិតមិនបាត់)')

print('== Flutter / React Native project (SDK ពិត) ==')
import json as _json  # noqa: E402
import mobileproject  # noqa: E402

_fl = mobileproject.flutter_project_files('Todo Flutter', 'org.pyapp.todo', {
    'lib/main.dart': 'void main() => runApp(const App());\n',
    'lib/screens/home.dart': 'class Home {}\n',
    'pubspec.yaml': 'name: todo\n',
    'logo.png': b'\x89PNG',
}, version='2.1', build='7')
ok('pubspec.yaml' in _fl, 'flutter → pubspec.yaml')
ok(_fl['lib/main.dart'] == 'void main() => runApp(const App());\n',
   'flutter រក្សា main.dart របស់អ្នកប្រើ')
ok('lib/screens/home.dart' in _fl, 'flutter រក្សា path ក្រោម lib/')
ok('environment:' in _fl['pubspec.yaml'], 'pubspec មាន environment (ខ្វះ → pub get បរាជ័យ)')
ok('2.1.0+7' in _fl['pubspec.yaml'], 'version/build ចូល pubspec')
_fmark = _json.loads(_fl['.pyapp-build.json'])
eq(_fmark['type'], 'flutter', 'marker type=flutter')
eq(_fmark['package'], 'org.pyapp.todo', 'marker package')
eq(_fmark['org'], 'org.pyapp', 'marker org (flutter create --org)')
eq(_fmark['name'], 'todo_flutter', 'marker name (project-name)')
ok(not any(n.endswith('.png') for n in _fl), 'binary មិនបំផ្លាញ project')
ok('void main(' in mobileproject.flutter_project_files(
    'App 2', 'org.pyapp.a2', {'notes.txt': 'x'})['lib/main.dart'],
   'គ្មាន main() → runner ដើម (compile បាន)')

_rn = mobileproject.reactnative_project_files('Chat', 'org.pyapp.chat', {
    'src/chat.js': 'export const x = 1;\n',
    'package.json': '{"dependencies": {"react-native-vector-icons": "^10.0.0"}}',
})
_rpkg = _json.loads(_rn['package.json'])
ok('expo' in _rpkg['dependencies'] and 'react-native' in _rpkg['dependencies'],
   'RN package.json មាន expo + react-native')
ok('react-native-vector-icons' in _rpkg['dependencies'],
   'dependency របស់អ្នកប្រើ រួមបញ្ចូល (កុំខូច app)')
ok('registerRootComponent' in _rn['index.js'], 'index.js registerRootComponent')
ok('src/chat.js' in _rn, 'RN រក្សា source របស់អ្នកប្រើ')
ok('org.pyapp.chat' in _rn['app.json'], 'app.json android.package')
eq(_json.loads(_rn['.pyapp-build.json'])['type'], 'reactnative', 'marker type=reactnative')

print('== app type detection (Flutter/RN មិនធ្លាក់ទៅ WebView) ==')
eq(ide.project_kind({'pubspec.yaml': 'name: x', 'lib/main.dart': ''}), 'flutter',
   'pubspec.yaml → flutter')
eq(ide.project_kind({'lib/main.dart': 'void main() {}'}), 'flutter', 'main.dart → flutter')
eq(ide.project_kind({'package.json': '{"dependencies":{"expo":"~51.0.0"}}',
                     'App.js': ''}), 'reactnative', 'expo dep → reactnative')
eq(ide.project_kind({'package.json': '{"dependencies":{"react":"18"}}',
                     'index.html': ''}), 'webview', 'web ធម្មតា → webview')
ok('flutter' in ide.BUILD_MODES and 'reactnative' in ide.BUILD_MODES,
   'BUILD_MODES មាន flutter/reactnative')

print('== repair settings.gradle (build error ពិតពី CI) ==')
_bad = {'settings.gradle': (
    'pluginManagement {\n    repositories {\n        google()\n    }\n}\n\n'
    'dependencyResolutionManagement {\n'
    '    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOSISORIES)\n'
    '    repositories {\n        google()\n    }\n}\n'
    'rootProject.name = "pool"\ninclude(":app")\n')}
_fixed = ide.repair_gradle_scripts(_bad)['settings.gradle']
ok('FAIL_ON_PROJECT_REPOSISORIES' not in _fixed, 'typo ត្រូវកែ')
ok('RepositoriesMode.FAIL_ON_PROJECT_REPOS' in _fixed,
   'constant ត្រូវ FAIL_ON_PROJECT_REPOS (Gradle មិនបរាជ័យ)')
ok('FAIL_ON_PROJECT_REPOSITORIES' not in _fixed, 'គ្មានឈ្មោះប្រឌិត ..._REPOSITORIES')
ok('import org.gradle.api.initialization.resolve.RepositoriesMode' in _fixed,
   'import បន្ថែម')
ok('rootProject.name = "pool"' in _fixed, 'បន្ទាត់ផ្សេងរក្សាដើម')
_clean_settings = {'settings.gradle': 'rootProject.name = "a"\n'}
eq(ide.repair_gradle_scripts(_clean_settings), _clean_settings,
   'settings ត្រឹមត្រូវមិនប៉ះ')
eq(ide.repair_gradle_scripts({'MainActivity.kt': 'class A {}'}),
   {'MainActivity.kt': 'class A {}'}, 'file មិនមែន settings មិនប៉ះ')

print('== workflow គាំទ្រ Android + Flutter + React Native ==')
wf_sdk = open(os.path.join(ROOT, '.github/workflows/build-zip-apk.yml'),
              encoding='utf-8').read()
for _need in ('subosito/flutter-action', 'flutter build apk', 'flutter build appbundle',
              'expo prebuild', 'assembleDebug', 'bundleRelease', '.pyapp-build.json',
              'Detect project type', 'buildozer -v android debug',
              'Fix permissions from ZIP', 'Run custom build command',
              'gradle_task'):
    ok(_need in wf_sdk, 'workflow មាន %s' % _need)
_tpl = open(os.path.join(ROOT, 'templates/ide.html'), encoding='utf-8').read()
ok('value="flutter"' in _tpl and 'value="reactnative"' in _tpl,
   'dropdown មាន Flutter + React Native')

print('== game engine + Web/HTML5 (game គ្រប់ប្រភេទ) ==')
_gw = make_zip({'index.html': '<canvas id="g"></canvas>',
                'game.js': 'const THREE = window.THREE;',
                'assets/tex.png': b'\x89PNG'})
_gi = zipbuild.inspect_zip(_gw)
eq(_gi['kind'], zipbuild.KIND_WEB, 'HTML5 game → web')
eq(_gi['problems'], [], 'web game គ្មាន problem (build បាន)')
ok('three.js' in _gi['summary']['engine'], 'engine three.js (game ត្រូវស្គាល់)')
ok('Web / HTML5' in _gi['summary']['kind'], 'kind label បញ្ជាក់ Web/HTML5')

_gdir = zipbuild.inspect_zip(make_zip({'my-game/index.html': '<h1>g</h1>',
                                       'my-game/game.js': 'x'}))
eq(_gdir['root'], 'my-game', 'game ក្នុង folder មួយ → root ត្រូវរកឃើញ')
eq(_gdir['kind'], zipbuild.KIND_WEB, 'root folder + index.html → web')

# web game → Android WebView project ពិត (server បង្កើត មិនបានបដិសេធ)
_wp = web.webview_project_files('Game', 'org.pyapp.game', _gi['files'])
ok('app/src/main/assets/www/index.html' in _wp, 'web → assets/www/index.html')
ok('app/src/main/assets/www/game.js' in _wp, 'web → assets/www/game.js')
ok('app/src/main/assets/www/assets/tex.png' in _wp, 'រូប game ចូល APK (bytes)')
ok('app/src/main/assets/www/appforge-bridge.js' in _wp, 'JS bridge បន្ថែម')
ok('WebView' in _wp["app/src/main/java/org/pyapp/game/MainActivity.kt"],
   'MainActivity ជា WebView native')
ET.fromstring(_wp['app/src/main/AndroidManifest.xml'])
ok(True, 'manifest web game parse បាន')
_pub = web.webview_project_files('Game', 'org.pyapp.game',
                                 {'public/index.html': '<b>x</b>'})
ok('app/src/main/assets/www/index.html' in _pub, 'public/index.html → root')
_gozip = make_zip({
    'project.godot': 'config_version=5\n\n[application]\nconfig/name="Demo"\n'
                     'config/features=PackedStringArray("4.3", "GL Compatibility")\n',
    'main.tscn': '[gd_scene format=3]\n'})
_go = zipbuild.inspect_zip(_gozip)
eq(_go['kind'], zipbuild.KIND_GODOT, 'project.godot → godot')
eq(_go['problems'], [], 'Godot project ត្រឹមត្រូវ → build បាន')
eq(_go['summary']['engine'], 'Godot Engine', 'engine Godot')
_go_bad = zipbuild.inspect_zip(make_zip({'project.godot': 'config_version=5\n'}))
ok(any('scene' in p for p in _go_bad['problems']), 'Godot គ្មាន scene → ប្រាប់ច្បាស់')
_go_android = zipbuild.inspect_zip(make_zip({
    'game/project.godot': 'config_version=5\n'
                          'config/features=PackedStringArray("4.3")\n',
    'game/main.tscn': '[gd_scene format=3]\n',
    'game/android/build/settings.gradle': 'rootProject.name = "android"\n',
    'game/android/build/build.gradle': ''}))
eq(_go_android['kind'], zipbuild.KIND_GODOT,
   'Godot មាន android/build/settings.gradle → នៅតែ godot (មិនធ្លាក់ android)')
eq(_go_android['root'], 'game', 'root ជា folder មាន project.godot')

_un = zipbuild.inspect_zip(make_zip({
    'ProjectSettings/ProjectVersion.txt': 'm_EditorVersion: 2022.3.10f1\n',
    'Assets/Scenes/Main.unity': '%YAML 1.1\n' + '--- !u!1 &1\n'}))
eq(_un['kind'], zipbuild.KIND_UNITY, 'ProjectSettings → unity')
eq(_un['problems'], [], 'Unity project ត្រឹមត្រូវ')
_ue = zipbuild.inspect_zip(make_zip({'Game.uproject': '{}',
                                     'Content/x.uasset': b'\x00'}))
eq(_ue['kind'], zipbuild.KIND_UNREAL, '.uproject → unreal')
ok(any('Unreal Engine' in p for p in _ue['problems']),
   'Unreal → ពន្យល់ច្បាស់ថាត្រូវការ Unreal Engine')

eq(ide.project_kind({'project.godot': '',
                     'android/build/AndroidManifest.xml': ''}), 'godot',
   'IDE: Godot → godot (មិន WebView)')
eq(ide.project_kind({'ProjectSettings/ProjectVersion.txt': '',
                     'Assets/Scenes/Main.unity': ''}), 'unity',
   'IDE: Unity → unity (មិន WebView)')
ok(set(web._builder_tools()) == {'.pyapp-tools/androidproject.py',
                                  '.pyapp-tools/androidutil.py',
                                  '.pyapp-tools/agp_gradle.py'},
   'CI tools (.pyapp-tools) រួមបញ្ចូល (រួម agp_gradle.py)')
ok(web._builder_tools()['.pyapp-tools/agp_gradle.py']
   == pathlib.Path(ROOT, '.pyapp-tools', 'agp_gradle.py').read_text(encoding='utf-8'),
   'agp_gradle.py នៅ root ↔ .pyapp-tools ដូចគ្នា')
_rg = client.post('/api/zip/inspect',
                  data={'zip': (io.BytesIO(_gozip), 'godot-game.zip')},
                  content_type='multipart/form-data')
eq(_rg.status_code, 200, 'Godot ZIP → inspect 200 (មិនបដិសេធ)')
eq(((_rg.get_json() or {}).get('info') or {}).get('kind_id'), 'godot',
   'inspect បញ្ជាក់ kind godot')

_r = client.post('/api/zip/inspect',
                 data={'zip': (io.BytesIO(_gw), 'my-game.zip')},
                 content_type='multipart/form-data')
eq(_r.status_code, 200, 'web game ZIP → inspect 200 (មិនបដិសេធ)')
_rj = _r.get_json() or {}
eq((_rj.get('info') or {}).get('kind_id'), 'web', 'inspect បញ្ជាក់ kind web')
ok(bool(_rj.get('upload_id')), 'web game → upload_id សម្រាប់ build ក្រោយ')

print('== IDE: file engine (tscn/unity/uasset) មិនត្រូវបដិសេធ ==')
for _n in ('game/project.godot', 'game/main.tscn', 'game/player.gd',
           'export_presets.cfg', 'Assets/Scenes/Main.unity',
           'Assets/Prefabs/Player.prefab', 'Assets/Materials/Sky.mat',
           'Assets/A.unity.meta', 'Assets/Models/Hero.fbx',
           'Content/Hero.uasset', 'Game.uproject'):
    try:
        eq(ide.validate_path(_n), _n, 'យល់ព្រម %s' % _n)
    except Exception as _exc:  # noqa: BLE001
        ok(False, '%s → %s' % (_n, _exc))
_gf = ide.decode_files({'project.godot': 'config_version=5\n',
                        'main.tscn': '[gd_scene format=3]\n',
                        'player.gd': 'extends Node\n'})
eq(len(_gf), 3, 'decode_files យល់ព្រម Godot files')
eq(ide.project_kind(_gf), 'godot', 'Godot files → godot (IDE build បាន)')
_uz = ide.import_zip(_zip({
    'Game/ProjectSettings/ProjectVersion.txt': 'm_EditorVersion: 2022.3.10f1\n',
    'Game/Assets/Scenes/Main.unity': '%YAML 1.1\n',
    'Game/Assets/Scenes/Main.unity.meta': 'fileFormatVersion: 2\n'}))
ok('Assets/Scenes/Main.unity' in _uz, 'import ZIP រក្សា .unity scene')
ok('Assets/Scenes/Main.unity.meta' in _uz, 'import ZIP រក្សា .unity.meta')
eq(ide.project_kind(_uz), 'unity', 'import Unity ZIP → unity (IDE build បាន)')
ok('tscn' in ide.ALLOWED_EXT and 'unity' in ide.ALLOWED_EXT
   and 'uasset' in ide.ALLOWED_EXT, 'ALLOWED_EXT មាន game engine formats')

print('== workflow គាំទ្រហ្គេម (Godot/Unity/Web) ==')
wf_game = open(os.path.join(ROOT, '.github/workflows/build-zip-apk.yml'),
               encoding='utf-8').read()
for _need in ('project.godot', 'Godot — export APK', 'Godot — install engine',
              'export_presets.cfg', 'game-ci/unity-builder', 'UNITY_LICENSE',
              'Unity — collect APK', 'Web/HTML5 needs WebView wrapper',
              'Unreal Engine is not buildable here', 'architectures/arm64-v8a',
              '.pyapp-tools'):
    ok(_need in wf_game, 'workflow ហ្គេម មាន %s' % _need)
ok('sys.path.insert(0, ".pyapp-tools")' in wf_game,
   'CI ប្រើ androidproject ពី .pyapp-tools')

print('== Problems ពី log ពិត (មាន timestamp របស់ Actions) ==')
_ts_log = "\n".join([
    '2026-12-01T18:22:54.8382754Z e: file:///home/runner/work/app/app/app/src/main/'
    'java/com/x/MainActivity.kt:42:15 Unresolved reference: mediaProjection',
    '2026-12-01T18:22:54.8382900Z e: file:///home/runner/work/app/app/app/src/main/'
    'java/com/x/Capture.java:9:8 error: cannot find symbol',
    '2026-12-01T18:22:54.8384435Z > Compilation error. See log for more details',
])
_pr = ide.parse_problems(_ts_log)
ok(len(_pr) == 2, 'timestamp ដើមបន្ទាត់ត្រូវដកចេញ → parse បាន %d error' % len(_pr))
eq(_pr[0]['file'] if _pr else '', 'app/src/main/java/com/x/MainActivity.kt',
   'problem បង្ហាញផ្លូវពេញក្នុង project (រក file ងាយ)')
eq(_pr[0]['line'] if _pr else 0, 42, 'problem line')
eq(_pr[0]['message'] if _pr else '', 'Unresolved reference: mediaProjection',
   'problem message គ្មាន col/«error:» ស្ទួន')
ok(all('Compilation error' not in p['message'] for p in _pr),
   'សារសង្ខេប «Compilation error» មិនបាំង error ពិត')
_rel = ide.parse_problems('java/com/x/MainActivity.kt:7: error: cannot find symbol')
eq(_rel[0]['file'] if _rel else '', 'java/com/x/MainActivity.kt',
   'ផ្លូវ relative រក្សាដូចដើម (មិនកាត់ខ្លី)')
_long = ide.parse_problems(
    'e: file:///home/runner/.gradle/caches/8.7/transforms/' + 'a' * 40 +
    '/kotlin/SomeGeneratedFile.kt:5:1 error: boom')
ok(_long and len(_long[0]['file']) <= 80 and _long[0]['file'].endswith('SomeGeneratedFile.kt'),
   'ផ្លូវវែងពិតៗ (ក្រៅ project) → កាត់ខ្លីតែពេលវែង')

print('')
if fails:
    print('FAILED %d checks' % fails)
    sys.exit(1)
print('ALL ZIP-BUILD CHECKS PASSED')
