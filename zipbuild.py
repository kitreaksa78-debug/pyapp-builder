"""ZIP → APK — ពិនិត្យ project ZIP (app ឬ game) មុនបញ្ជូនទៅ cloud build។

ស្គាល់ប្រភេទដោយស្វ័យប្រវត្តិ៖ Android/Gradle, Flutter, React Native,
Python (buildozer), Web/HTML5 game (→ WebView APK), Godot, Unity និង custom
build_command — គ្មាន simulation: server ពិនិត្យតែ structure។ APK ពិតកើតចេញ
ពី GitHub Actions (JDK + Android SDK + Gradle/Flutter/Node/buildozer/Godot/Unity)
ហើយ build log ពិតត្រូវបានផ្សព្វផ្សាយជា release asset។
"""
from __future__ import annotations

import io
import json
import os
import re
import shutil
import tempfile
import time
import uuid
import zipfile
from pathlib import Path

from androidutil import fix_java_files

MAX_ZIP_BYTES = 200 * 1024 * 1024         # file .zip ដែល upload
MAX_UNZIPPED_BYTES = 250 * 1024 * 1024    # ទំហំសរុបពេលពន្លា
MAX_FILES = 4000
LIST_LIMIT = 2000                          # file ដែលបង្ហាញក្នុងផ្ទាំង (អ្នកប្រើពិនិត្យមុន build)

# ZIP ដែលពិនិត្យរួច រក្សាទុកបណ្តោះអាសន្ន ដើម្បីកុំឲ្យអ្នកប្រើ upload ម្តងទៀតពេលចុច Build
UPLOAD_DIR = Path(tempfile.gettempdir()) / "pyapp-zipbuild"
UPLOAD_TTL = 30 * 60
_TOKEN_RE = re.compile(r"^[a-f0-9]{16}$")

# folder ទាំងនេះមិនចាំបាច់សម្រាប់ build — កាត់ចេញដើម្បីរហ័ស និងសុវត្ថិភាព
SKIP_DIRS = {".git", ".gradle", ".idea", "build", "out", "node_modules",
             ".cxx", ".kotlin", ".externalNativeBuild"}
SKIP_NAMES = {".DS_Store", "Thumbs.db"}

_SETTINGS = ("settings.gradle", "settings.gradle.kts")
_BUILD = ("build.gradle", "build.gradle.kts")
_SOURCE_EXTS = (".kt", ".java", ".c", ".cc", ".cpp", ".cxx")
_GRADLE_TEXTS = (".gradle", ".gradle.kts")
_MARKER = ".pyapp-build.json"

# ប្រភេទ project ដែល build បាន — CI ជ្រើស toolchain តាម kind
KIND_ANDROID = "android"       # Gradle (Java/Kotlin/C/C++, NDK, Chaquopy)
KIND_FLUTTER = "flutter"       # pubspec.yaml + Dart
KIND_RN = "reactnative"        # package.json + react-native/expo
KIND_PYTHON = "python"         # buildozer.spec ឬ main.py (Kivy / pygame)
KIND_WEB = "web"               # HTML5 / Canvas / WebGL game ឬ app → WebView APK
KIND_GODOT = "godot"           # project.godot (Godot Engine) → export Android
KIND_UNITY = "unity"           # ProjectSettings/ProjectVersion.txt → Unity CI
KIND_UNREAL = "unreal"         # *.uproject → ត្រូវការ Unreal Engine (មិនគាំទ្រ cloud)
KIND_CUSTOM = "custom"         # .pyapp-build.json → build_command
KIND_UNKNOWN = "unknown"
KIND_LABELS = {
    KIND_ANDROID: "Android / Gradle",
    KIND_FLUTTER: "Flutter (Dart)",
    KIND_RN: "React Native (Expo)",
    KIND_PYTHON: "Python (Kivy / buildozer)",
    KIND_WEB: "Web / HTML5 (game ឬ app) → WebView APK",
    KIND_GODOT: "Godot Engine (game) → export Android",
    KIND_UNITY: "Unity Engine (game) → Unity CI",
    KIND_UNREAL: "Unreal Engine — ត្រូវការ Unreal Engine (មិនគាំទ្រ cloud)",
    KIND_CUSTOM: "Custom command",
    KIND_UNKNOWN: "មិនស្គាល់",
}

# engine សម្រាប់ Web/HTML5 game — សម្រាប់បង្ហាញថា «game មួយណា»
_WEB_ENGINES = (
    ("three", "three.js"), ("phaser", "Phaser"), ("babylon", "Babylon.js"),
    ("pixi", "PixiJS"), ("playcanvas", "PlayCanvas"), ("excalibur", "Excalibur"),
    ("kaboom", "Kaboom"), ("melonjs", "melonJS"), ("unity", "Unity WebGL"),
    ("godot", "Godot HTML5"), ("cocos", "Cocos"), ("impact", "ImpactJS"),
)


class ZipError(ValueError):
    """ZIP មិនត្រឹមត្រូវ — សារជាភាសាខ្មែរ សម្រាប់បង្ហាញដល់អ្នកប្រើ។"""


def _parts(name: str) -> list[str]:
    raw = name.replace("\\", "/")
    if raw.startswith("/") or re.match(r"^[A-Za-z]:", raw):
        raise ZipError(f"ZIP មាន path មិនត្រឹមត្រូវ: {name}")
    parts = [p for p in raw.split("/") if p not in ("", ".")]
    if ".." in parts:
        raise ZipError(f"ZIP មាន path មិនត្រឹមត្រូវ (..): {name}")
    return parts


def _zip_source(source):
    """bytes → BytesIO; path ឬ file object → ប្រើដូចដើម (មិន copy 200MB ចូល RAM)។"""
    if isinstance(source, (bytes, bytearray, memoryview)):
        return io.BytesIO(source)
    return source


def extract(source) -> dict[str, bytes]:
    """ពន្លា ZIP ជា {path: bytes} ដោយការពារ zip-slip, zip-bomb និង file ច្រើនពេក។

    `source` អាចជា bytes ឬ path/file object នៃ ZIP លើ disk (សម្រាប់ ZIP ធំ)។
    """
    if isinstance(source, (bytes, bytearray, memoryview)):
        if not source:
            raise ZipError("File ZIP ទទេ")
    elif isinstance(source, (str, os.PathLike)):
        if not os.path.isfile(source):
            raise ZipError("File ZIP ទទេ")
    elif source is None:
        raise ZipError("File ZIP ទទេ")
    try:
        zf = zipfile.ZipFile(_zip_source(source))
    except zipfile.BadZipFile:
        raise ZipError("File នេះមិនមែន ZIP ត្រឹមត្រូវទេ")
    files: dict[str, bytes] = {}
    total = 0
    try:
        with zf:
            for info in zf.infolist():
                if info.is_dir():
                    continue
                parts = _parts(info.filename)
                if not parts:
                    continue
                if parts[-1] in SKIP_NAMES or parts[-1].endswith(".iml"):
                    continue
                if any(p in SKIP_DIRS for p in parts[:-1]):
                    continue
                total += max(0, info.file_size)
                if total > MAX_UNZIPPED_BYTES:
                    raise ZipError("ZIP ធំពេកពេលពន្លា (អតិបរមា %d MB)"
                                   % (MAX_UNZIPPED_BYTES // (1024 * 1024)))
                if len(files) >= MAX_FILES:
                    raise ZipError("ZIP មាន file ច្រើនពេក (អតិបរមា %d)" % MAX_FILES)
                try:
                    with zf.open(info) as fh:
                        blob = fh.read(info.file_size + 1)
                except RuntimeError:
                    raise ZipError("ZIP មាន file ដែលពាក់ password — ដោះសិនរួច upload ម្តងទៀត")
                if len(blob) > max(0, info.file_size):
                    raise ZipError("ZIP មានទិន្នន័យខុសប្រក្រតី (file ធំជាងដែលបានប្រកាស)")
                files["/".join(parts)] = blob
    except zipfile.BadZipFile:
        raise ZipError("ZIP ខូច — សាកបង្កើត ZIP ឡើងវិញ")
    if not files:
        raise ZipError("ZIP គ្មាន file ណាមួយ")
    return files


def _under(path: str, root: str) -> bool:
    return path == root or path.startswith(root + "/") if root else True


# ឯកសារសម្គាល់ root របស់ project គ្រប់ប្រភេទ (app និង game engine)
_ROOT_MARKERS = set(_SETTINGS) | set(_BUILD) | {
    "pubspec.yaml", "pubspec.yml", "package.json", "buildozer.spec",
    "project.godot", _MARKER}
# marker ខ្សោយ — game Web មួយ folder ក្រោម (my-game/index.html) ត្រូវរក root បាន
_WEAK_MARKERS = {"index.html"}

# marker តាមប្រភេទ — root របស់ Godot ជា folder មាន project.godot (មិនមែន android/),  ។ល។
_KIND_MARKERS = {
    KIND_ANDROID: _SETTINGS + _BUILD,
    KIND_FLUTTER: ("pubspec.yaml", "pubspec.yml"),
    KIND_RN: ("package.json",),
    KIND_PYTHON: ("buildozer.spec", "main.py"),
    KIND_GODOT: ("project.godot",),
    KIND_UNITY: ("ProjectSettings/ProjectVersion.txt",),
    KIND_UNREAL: (".uproject",),
    KIND_WEB: ("index.html",),
    KIND_CUSTOM: (_MARKER,),
}


def find_root(files: dict, kind: str = "") -> str:
    """Folder ជា root របស់ project ("" ឬ top folder មួយ) — តាមប្រភេទ project។"""
    keys = _KIND_MARKERS.get(kind) or ()
    marks: dict[str, int] = {}
    for path in files:
        low = path.lower()
        for key in keys:
            if key == ".uproject":
                if low.endswith(key):
                    d = path.rsplit("/", 1)[0] if "/" in path else ""
                    marks[d] = marks.get(d, 0) + 2
                continue
            if not (low == key or low.endswith("/" + key)):
                continue
            d = path[:len(path) - len(key)].rstrip("/")
            weight = 3 if "/" in key else 2
            marks[d] = marks.get(d, 0) + weight
    if marks:
        return sorted(marks, key=lambda d: (-marks[d], d.count("/"), len(d)))[0]
    dirs = {}
    for path in files:
        d, _, base = path.rpartition("/")
        if base in _SETTINGS:
            dirs[d] = dirs.get(d, 0) + 3
        elif base in _BUILD:
            dirs[d] = dirs.get(d, 0) + 1
        elif base in _ROOT_MARKERS:
            dirs[d] = dirs.get(d, 0) + 2
        elif base in _WEAK_MARKERS:
            dirs[d] = dirs.get(d, 0) + 1
    if not dirs:
        # គ្មាន marker ទាល់តែសោះ → បើ ZIP មាន top folder តែមួយ នោះជា root
        tops = {p.split("/", 1)[0] for p in files if "/" in p}
        return next(iter(tops)) if len(tops) == 1 else ""
    # marker ខ្លាំងជាង; បន្ទាប់មក root ខ្លីបំផុត
    best = sorted(dirs, key=lambda d: (-dirs[d], d.count("/"), len(d)))[0]
    return best


def _marker(files: dict) -> dict:
    """`.pyapp-build.json` របស់ project ({} បើគ្មាន/ខូច)។"""
    for path, blob in files.items():
        if path.rsplit("/", 1)[-1] != _MARKER:
            continue
        try:
            data = json.loads(blob.decode("utf-8", "replace"))
        except ValueError:
            return {}
        return data if isinstance(data, dict) else {}
    return {}


def _package_json(files: dict) -> str:
    """អត្ថបទ package.json នៅ root (សម្រាប់រក React Native/Expo)។"""
    blob = files.get("package.json")
    return blob.decode("utf-8", "replace") if blob else ""


def detect_kind(files: dict) -> str:
    """ប្រភេទ project ពី file សំគាល់ — app, game engine ឬ Web/HTML5។

    លំដាប់សំខាន់៖ game engine មុន Gradle ព្រោះ Godot/Unity project
    អាចមាន folder `android/` ជាមួយ `settings.gradle` ដែរ។ ហើយ Web/HTML5
    (game សរសេរដោយ JS/Canvas/WebGL) ក៏មិនត្រូវបដិសេធដែរ។"""
    paths = set(files)
    bases = {p.rsplit("/", 1)[-1] for p in paths}
    marker = _marker(files)
    declared = str(marker.get("type") or "").strip().lower()
    if declared in (KIND_ANDROID, KIND_FLUTTER, KIND_RN, KIND_PYTHON,
                    KIND_WEB, KIND_GODOT, KIND_UNITY, KIND_CUSTOM):
        return declared
    if "project.godot" in bases:
        return KIND_GODOT
    if any(p.lower().endswith(".uproject") for p in paths):
        return KIND_UNREAL
    if "ProjectVersion.txt" in bases and any(
            p.startswith("ProjectSettings/") for p in paths):
        return KIND_UNITY
    if "pubspec.yaml" in bases or "pubspec.yml" in bases or any(
            p.lower().endswith(".dart") for p in paths):
        return KIND_FLUTTER
    if "package.json" in bases and re.search(
            r'"(react-native|expo)"', _package_json(files)):
        return KIND_RN
    if {"settings.gradle", "settings.gradle.kts", "build.gradle",
            "build.gradle.kts"} & bases:
        return KIND_ANDROID
    html = any(p.lower().endswith((".html", ".htm")) for p in paths)
    if "buildozer.spec" in bases or ("main.py" in bases and not html):
        return KIND_PYTHON
    if str(marker.get("build_command") or "").strip():
        return KIND_CUSTOM
    if html:
        return KIND_WEB
    return KIND_UNKNOWN


def _text(files: dict) -> str:
    return "\n".join(blob.decode("utf-8", "replace")
                     for path, blob in files.items() if path.endswith(_GRADLE_TEXTS))


def _first(text: str, patterns) -> str:
    for pat in patterns:
        m = re.search(pat, text)
        if m:
            return m.group(1).strip()
    return ""


def _engine(kind: str, files: dict) -> str:
    """ឈ្មោះ engine/បច្ចេកវិទ្យា — បង្ហាញថា game ត្រូវ build ដោយអ្វី។"""
    if kind == KIND_GODOT:
        return "Godot Engine"
    if kind == KIND_UNITY:
        return "Unity Engine"
    if kind == KIND_UNREAL:
        return "Unreal Engine"
    if kind == KIND_WEB:
        text = ""
        for name, blob in files.items():
            if len(text) > 6000:
                break
            if name.lower().endswith((".js", ".mjs", ".html", ".htm",
                                      "package.json")):
                text += blob.decode("utf-8", "replace")[:4000]
        low = text.lower()
        for token, label in _WEB_ENGINES:
            if token in low:
                return "HTML5 · " + label
        return "HTML5 / Canvas"
    return ""


def inspect_zip(source) -> dict:
    """ពន្លា + ពិនិត្យ: ត្រឡប់ {files, package, summary, problems, root}។"""
    all_files = extract(source)
    # root តាមប្រភេទ project (Godot project មាន android/ ជាមួយ settings.gradle ដែរ)
    root = find_root(all_files, detect_kind(all_files))
    files = {p[len(root) + 1:]: c for p, c in all_files.items()
             if root and p.startswith(root + "/")}
    if not files:
        files = all_files
    # javac បដិសេធ `catch (A | B e)` បើ A/B ជា subclass គ្នា (Java error ពិត) —
    # កែជា catch របស់ parent មួយសិន ដើម្បីកុំឲ្យ build ធ្លាក់ទាំងស្រុង
    files, java_fixes = fix_java_files(files)
    problems: list[str] = []
    names = set(files)
    kind = detect_kind(files)
    marker = _marker(files)
    manifests = [n for n in files if n.rsplit("/", 1)[-1] == "AndroidManifest.xml"]
    sources = [n for n in files if n.endswith(_SOURCE_EXTS)]
    dart = [n for n in files if n.lower().endswith(".dart")]
    js = [n for n in files if n.lower().endswith(
        (".js", ".jsx", ".ts", ".tsx"))]
    py = [n for n in files if n.lower().endswith(".py")]

    if kind == KIND_ANDROID:
        if not any(n in names for n in _SETTINGS):
            problems.append("រកមិនឃើញ settings.gradle(.kts) នៅ root របស់ project")
        if not any(n in names for n in _BUILD):
            problems.append("រកមិនឃើញ build.gradle(.kts) នៅ root របស់ project")
        if not manifests:
            problems.append("រកមិនឃើញ AndroidManifest.xml — មិនមែន Android project ទេ")
        if not sources:
            problems.append("រកមិនឃើញ source .kt/.java/.cpp — គ្មានកូដឲ្យ compile")
    elif kind == KIND_FLUTTER:
        if "pubspec.yaml" not in names and "pubspec.yml" not in names:
            problems.append("Flutter project ត្រូវមាន pubspec.yaml នៅ root")
        if not dart:
            problems.append("Flutter project គ្មាន file .dart (lib/main.dart) ឲ្យ compile")
    elif kind == KIND_RN:
        if "package.json" not in names:
            problems.append("React Native project ត្រូវមាន package.json នៅ root")
        if not js:
            problems.append("React Native project គ្មាន source .js/.tsx ឲ្យ bundle")
    elif kind == KIND_PYTHON:
        if not py:
            problems.append("Python project គ្មាន file .py (main.py) ឲ្យ build")
    elif kind == KIND_WEB:
        if not any(n.lower().endswith(("index.html", "index.htm")) for n in names):
            problems.append("Web/HTML5 project ត្រូវមាន index.html នៅ root "
                            "(game/app ចាប់ផ្តើមពី file នេះ)")
    elif kind == KIND_GODOT:
        if "project.godot" not in names:
            problems.append("Godot project ត្រូវមាន project.godot នៅ root")
        if not any(n.lower().endswith((".tscn", ".scn", ".gd", ".cs"))
                   for n in names):
            problems.append("Godot project គ្មាន scene (.tscn) ឬ script (.gd/.cs) "
                            "ឲ្យ export")
    elif kind == KIND_UNITY:
        if "ProjectSettings/ProjectVersion.txt" not in names:
            problems.append("Unity project ត្រូវមាន ProjectSettings/ProjectVersion.txt")
        if not any(n.startswith("Assets/") for n in names):
            problems.append("Unity project ត្រូវមាន folder Assets/ (scene + asset)")
    elif kind == KIND_UNREAL:
        problems.append(
            "Unreal Engine (.uproject) — build APK ក្នុង cloud នេះមិនគាំទ្រទេ "
            "(ត្រូវការ Unreal Engine + Epic account, ធំជាង 50 GB)។ "
            "បើមាន APK ស្រាប់ ឬ build command ផ្សេង → ដាក់ build_command "
            "ក្នុង .pyapp-build.json ដើម្បីប្រើ custom build។")
    elif kind == KIND_CUSTOM:
        if not str(marker.get("build_command") or "").strip():
            problems.append("Custom project ត្រូវមាន build_command ក្នុង .pyapp-build.json")
    else:
        problems.append(
            "មិនស្គាល់ប្រភេទ project — គាំទ្រ Android/Gradle, Flutter, "
            "React Native, Python (buildozer), Godot, Unity, Web/HTML5 (game) "
            "និង custom build_command។ មើល README ផ្នែក «ប្រភេទ project»។")

    text = _text(files)
    app_id = str(marker.get("package") or "") or _first(text, [
        r"""applicationId\s*=?\s*["']([A-Za-z0-9_.]+)""",
        r"""namespace\s*=?\s*["']([A-Za-z0-9_.]+)""",
    ])
    compile_sdk = _first(text, [r"compileSdk(?:Version)?\s*=?\s*(\d+)",
                                r"compileSdkVersion\s+(\d+)"])
    min_sdk = _first(text, [r"minSdk(?:Version)?\s*=?\s*(\d+)",
                            r"minSdkVersion\s+(\d+)"])
    wrapper = ""
    prop = files.get("gradle/wrapper/gradle-wrapper.properties")
    if prop:
        m = re.search(rb"gradle-([0-9.]+)-(?:all|bin)\.zip", prop or b"")
        wrapper = m.group(1).decode() if m else ""

    summary = {
        "root": root or "(zip root)",
        "kind": KIND_LABELS.get(kind, kind),
        "kind_id": kind,
        "engine": _engine(kind, files),
        "files": len(files),
        "sources": len(sources) + len(dart) + len(js) + len(py),
        "manifests": len(manifests),
        "app_id": app_id or "—",
        "compile_sdk": compile_sdk or "—",
        "min_sdk": min_sdk or "—",
        "gradlew": "gradlew" in names,
        "wrapper": wrapper or "—",
    }
    package = app_id if re.match(r"^[a-z][a-z0-9_]{1,30}(\.[a-z][a-z0-9_]{1,30}){1,3}$",
                                 app_id or "") else "org.pyapp.zipbuild"
    listing = sorted(({"path": p, "size": len(c)} for p, c in files.items()),
                     key=lambda e: e["path"])
    return {"files": files, "package": package, "summary": summary,
            "problems": problems, "root": root, "kind": kind,
            "fixes": java_fixes,
            "list": listing[:LIST_LIMIT], "list_total": len(listing)}


# ---------------------------------------------------------------- upload cache
def _cleanup() -> None:
    """លុប ZIP ដែលផុតកំណត់ (មិនទុក file អ្នកប្រើយូរពេក)។"""
    now = time.time()
    try:
        for entry in UPLOAD_DIR.glob("*"):
            try:
                if now - entry.stat().st_mtime > UPLOAD_TTL:
                    entry.unlink()
            except OSError:
                pass
    except OSError:
        pass


def stage_upload(stream) -> Path:
    """សរសេរ ZIP ពី request ចូល disk បន្តិចម្តងៗ — 200MB មិនកាន់ក្នុង RAM។

    ZipError បើធំជាង MAX_ZIP_BYTES ឬទទេ។
    """
    _cleanup()
    UPLOAD_DIR.mkdir(parents=True, exist_ok=True)
    dst = UPLOAD_DIR / (uuid.uuid4().hex[:16] + ".part")
    total = 0
    try:
        with open(dst, "wb") as fh:
            while True:
                chunk = stream.read(1024 * 1024)
                if not chunk:
                    break
                total += len(chunk)
                if total > MAX_ZIP_BYTES:
                    raise ZipError("ZIP ធំពេក (អតិបរមា %d MB)"
                                   % (MAX_ZIP_BYTES // (1024 * 1024)))
                fh.write(chunk)
    except BaseException:
        dst.unlink(missing_ok=True)
        raise
    if not total:
        dst.unlink(missing_ok=True)
        raise ZipError("File ZIP ទទេ")
    return dst


def save_upload_path(src, name: str = "") -> str:
    """ZIP ដែលនៅលើ disk រួច → token សម្រាប់ build ក្រោយ (គ្មាន upload ទីពីរ)។"""
    _cleanup()
    UPLOAD_DIR.mkdir(parents=True, exist_ok=True)
    token = uuid.uuid4().hex[:16]
    src = Path(src)
    dst = UPLOAD_DIR / (token + ".zip")
    try:
        os.replace(src, dst)          # disk តែមួយ → គ្មាន copy 200MB
    except OSError:
        shutil.copyfile(src, dst)
        src.unlink(missing_ok=True)
    (UPLOAD_DIR / (token + ".json")).write_text(
        json.dumps({"name": name or "app.zip", "size": dst.stat().st_size,
                    "time": time.time()}), encoding="utf-8")
    return token


def save_upload(data: bytes, name: str = "") -> str:
    """រក្សា ZIP (bytes) ពេលពិនិត្យរួច → token សម្រាប់ build ក្រោយ។"""
    return _save_bytes(data, name)


def _save_bytes(data: bytes, name: str = "") -> str:
    _cleanup()
    UPLOAD_DIR.mkdir(parents=True, exist_ok=True)
    token = uuid.uuid4().hex[:16]
    (UPLOAD_DIR / (token + ".json")).write_text(
        json.dumps({"name": name or "app.zip", "size": len(data),
                    "time": time.time()}), encoding="utf-8")
    (UPLOAD_DIR / (token + ".zip")).write_bytes(data)
    return token


def upload_file(token: str) -> tuple[Path, str]:
    """(path, filename) ពី token — ZipError បើផុតកំណត់ ឬបាត់។"""
    token = (token or "").strip()
    if not _TOKEN_RE.match(token):
        raise ZipError("upload មិនត្រឹមត្រូវ — សូម upload ZIP ម្តងទៀត")
    zpath = UPLOAD_DIR / (token + ".zip")
    jpath = UPLOAD_DIR / (token + ".json")
    if not zpath.is_file():
        raise ZipError("ZIP ដែល upload ផុតកំណត់ — សូម upload ម្តងទៀត")
    try:
        if time.time() - zpath.stat().st_mtime > UPLOAD_TTL:
            zpath.unlink(missing_ok=True)
            jpath.unlink(missing_ok=True)
            raise ZipError("ZIP ដែល upload ផុតកំណត់ — សូម upload ម្តងទៀត")
    except OSError:
        pass
    name = "app.zip"
    try:
        name = json.loads(jpath.read_text(encoding="utf-8")).get("name") or name
    except (OSError, ValueError):
        pass
    return zpath, name


def load_upload(token: str) -> tuple[bytes, str]:
    """(data, filename) ពី token — ZipError បើផុតកំណត់ ឬបាត់។"""
    zpath, name = upload_file(token)
    return zpath.read_bytes(), name
