#!/usr/bin/env python3
"""តេស្តជំហាន build (ផ្ទាំង Build): បង្ហាញតែជំហានរបស់ប្រភេទ project ហើយជាភាសាខ្មែរ។

រត់: /tmp/tv/bin/python tests/test_progress.py
"""
import os
import pathlib
import re
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
sys.path.insert(0, ROOT)
import app  # noqa: E402

fails = 0


def ok(cond, label):
    global fails
    if cond:
        print('  ok   ' + label)
    else:
        fails += 1
        print('  FAIL ' + label)


ALL_STEPS = [
    "Set up job", "Checkout", "Set up JDK 17", "Android SDK",
    "Fix permissions from ZIP", "Hoist nested project root", "Detect project type",
    "Web/HTML5 needs WebView wrapper", "Unreal Engine is not buildable here",
    "Set up Gradle 8.14.3", "Read app metadata", "Validate project files",
    "Align Kotlin JVM target", "Pick gradle command", "Match gradle to AGP",
    "Prepare debug keystore",
    "Build APK", "Align and sign APK", "Set up Flutter",
    "Generate Flutter android shell", "Build Flutter artifacts",
    "Set up Node 20", "Build React Native artifacts",
    "Godot — install engine + export templates", "Godot — configure Android export",
    "Godot — export APK", "Unity — check license", "Unity — build APK",
    "Unity — collect APK", "Set up Python buildozer",
    "Build Python artifacts (buildozer)", "Run custom build command",
    "Summarize build errors", "Collect artifacts", "Upload artifact",
    "Publish release", "Complete job",
]


class FakeGitHub(app.GitHub):
    """run_progress ប្រើតែ call() — ត្រឡប់ជំហានសាកល្បង (គ្មាន network)។"""

    def __init__(self, steps):
        self._steps = steps
        super().__init__("owner/repo", "token")

    def call(self, path, method="GET", payload=None):
        return {"jobs": [{"steps": self._steps}]}


def progress(project_type, current="", done_names=(), skipped=(), failed_name=""):
    steps = []
    for name in ALL_STEPS:
        entry = {"name": name, "status": "queued", "conclusion": None}
        if name in done_names:
            entry["status"] = "completed"
            entry["conclusion"] = "success"
        if name == failed_name:
            entry["status"] = "completed"
            entry["conclusion"] = "failure"
        if name in skipped:
            entry["status"] = "completed"
            entry["conclusion"] = "skipped"
        if name == current:
            entry["status"] = "in_progress"
            entry["started_at"] = "2026-12-03T00:00:00Z"
        steps.append(entry)
    run = {"id": 1, "status": "in_progress"}
    return FakeGitHub(steps).run_progress(run, project_type)


def names(p):
    return [s["name"] for s in p["steps"]]


print("== Android project")
base = ("Set up job", "Checkout", "Set up JDK 17", "Android SDK")
_p = progress("android", "Fix permissions from ZIP", base)
_n = names(_p)
ok("ដំឡើង Flutter SDK" not in _n, "មិនបង្ហាញជំហាន Flutter")
ok("Build APK (Flutter)" not in _n, "មិនបង្ហាញ Build Flutter")
ok("ដំឡើង Node 20" not in _n, "មិនបង្ហាញជំហាន React Native")
ok("Godot — export APK" not in _n, "មិនបង្ហាញជំហាន Godot")
ok("Unity — build APK" not in _n, "មិនបង្ហាញជំហាន Unity")
ok("Build APK (buildozer)" not in _n, "មិនបង្ហាញជំហាន Python")
ok("ពិនិត្យ file project" in _n, "បង្ហាញជំហាន Android")
ok("Build APK (compile)" in _n, "បង្ហាញ Build APK")
ok("អាន metadata របស់ app" not in _n, "មិនបង្ហាញ Read app metadata")
ok(_p["step"] == "កែសិទ្ធិ file ពី ZIP", "ជំហានបច្ចុប្បន្នជាខ្មែរ")
ok("សរុប error ពី build" not in _n, "មិនបង្ហាញ «សរុប error» ពេល build មិនបរាជ័យ")
_pf = progress("android", "Build APK (compile)", base, failed_name="Build APK")
ok("សរុប error ពី build" in names(_pf), "បង្ហាញ «សរុប error» ពេល build បរាជ័យ")
ok(0 < _p["percent"] < 50, "គណនាតែជំហានពាក់ព័ន្ធ (បាន {}%)".format(_p["percent"]))

print("== Flutter project")
_p = progress("flutter", "Set up Flutter", base)
_n = names(_p)
ok("ដំឡើង Flutter SDK" in _n, "បង្ហាញជំហាន Flutter")
ok("Build APK (Flutter)" in _n, "បង្ហាញ Build Flutter")
ok("ពិនិត្យ file project" not in _n, "មិនបង្ហាញជំហាន Gradle")
ok("អាន metadata របស់ app" in _n, "បង្ហាញ Read app metadata")

print("== Godot project")
_p = progress("godot", "Godot — install engine + export templates", base)
_n = names(_p)
ok("Godot — export APK" in _n, "បង្ហាញ Godot export")
ok("Unity — build APK" not in _n, "មិនបង្ហាញ Unity")
ok("ពិនិត្យ file project" not in _n, "មិនបង្ហាញជំហាន Gradle")

print("== មិនដឹងប្រភេទ (មិនបដិសេធ — បង្ហាញទាំងអស់)")
_p = progress("", "", ())
_n = names(_p)
_shown_all = [s for s in ALL_STEPS
              if s not in ("Complete job", "Summarize build errors")]
ok(len(_n) == len(_shown_all), "បង្ហាញជំហានទាំងអស់ (%d)" % len(_n))
ok("Set up job" not in _n, "ឈ្មោះទាំងអស់ជាខ្មែរ")

print("== ជំហាន skipped មិនបង្ហាញ")
_p = progress("", "Checkout", ("Set up job",),
               ("Set up Flutter", "Build Python artifacts (buildozer)"))
_n = names(_p)
ok("ដំឡើង Flutter SDK" not in _n, "លាក់ជំហាន skipped")
ok("Build APK (buildozer)" not in _n, "លាក់ជំហាន skipped ទីពីរ")

print("== បកប្រែគ្រប់ជំហានក្នុង workflow")
for _wf in ("build-zip-apk.yml", "build-kotlin-apk.yml"):
    _yml = (pathlib.Path(ROOT) / ".github" / "workflows" / _wf).read_text(
        encoding="utf-8")
    _step_names = [s.strip() for s in re.findall(r"^ {6}- name: (.+)$", _yml, re.M)]
    ok(bool(_step_names), "អានជំហានពី %s បាន (%d)" % (_wf, len(_step_names)))
    _missing = [s for s in _step_names if s not in app.STEP_KH]
    ok(not _missing, "គ្រប់ជំហានមានឈ្មោះខ្មែរ (%s)" % _wf
       + (": %r" % _missing if _missing else ""))

print()
if fails:
    print("FAILED: %d" % fails)
    sys.exit(1)
print("ALL PASS")
