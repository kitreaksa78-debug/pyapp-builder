#!/usr/bin/env python3
"""Helper សម្រាប់ project Android (Kotlin) ដែល PyApp Builder បង្កើត។

- `xml_escape` — escape អត្ថបទសម្រាប់ XML resource
- `launcher_icons` — កាត់/resize រូប logo ជា mipmap គ្រប់ density
"""
from __future__ import annotations

import io
import re

ICON_SIZES = {"mdpi": 48, "hdpi": 72, "xhdpi": 96, "xxhdpi": 144, "xxxhdpi": 192}
MAX_ICON_BYTES = 5 * 1024 * 1024


def xml_escape(text: str) -> str:
    return (str(text).replace("&", "&amp;").replace("<", "&lt;")
            .replace(">", "&gt;").replace('"', "&quot;"))


def launcher_icons(data: bytes) -> dict:
    """បម្លែងរូបភាព (PNG/JPG/WebP) ទៅ mipmap គ្រប់ density → {path: bytes}។

    រូបត្រូវកាត់ជាការ៉េ (center crop) ហើយ resize ជា PNG តម្លាភាព។
    """
    from PIL import Image, UnidentifiedImageError

    if not data:
        raise ValueError("គ្មានរូបភាព logo")
    if len(data) > MAX_ICON_BYTES:
        raise ValueError("រូប logo ធំពេក (អតិបរមា 5 MB)")
    try:
        img = Image.open(io.BytesIO(data))
        img.load()
    except (UnidentifiedImageError, OSError) as exc:
        raise ValueError("អានរូប logo មិនបាន — សូមប្រើ PNG ឬ JPG") from exc

    img = img.convert("RGBA")
    width, height = img.size
    side = min(width, height)
    left = (width - side) // 2
    top = (height - side) // 2
    img = img.crop((left, top, left + side, top + side))

    icons = {}
    for density, px in ICON_SIZES.items():
        resized = img.resize((px, px), Image.LANCZOS)
        buf = io.BytesIO()
        resized.save(buf, format="PNG", optimize=True)
        blob = buf.getvalue()
        icons[f"app/src/main/res/mipmap-{density}/ic_launcher.png"] = blob
        icons[f"app/src/main/res/mipmap-{density}/ic_launcher_round.png"] = blob
    return icons


# ---------------------------------------------------------------- Java source
# javac បដិសេធ multi-catch ដែលមាន type ជា subclass នៃ type ផ្សេងក្នុង catch តែមួយ៖
#   catch (IOException | FileNotFoundException e)
#   → error: Alternatives in a multi-catch statement cannot be related by subclassing
# ការទុកតែ parent គឺស្មើន័យ (parent ចាប់ subclass ដែរ) ដូច្នេះ build ជាប់ដោយមិនប្តូរ behavior។
_JAVA_EXC_PARENT = {
    "Error": "Throwable",
    "Exception": "Throwable",
    "RuntimeException": "Exception",
    "IOException": "Exception",
    "ReflectiveOperationException": "Exception",
    "InterruptedException": "Exception",
    "CloneNotSupportedException": "Exception",
    "TimeoutException": "Exception",
    "ExecutionException": "Exception",
    "GeneralSecurityException": "Exception",
    "ParseException": "Exception",
    "SQLException": "Exception",
    "ClassNotFoundException": "ReflectiveOperationException",
    "NoSuchMethodException": "ReflectiveOperationException",
    "NoSuchFieldException": "ReflectiveOperationException",
    "IllegalAccessException": "ReflectiveOperationException",
    "InstantiationException": "ReflectiveOperationException",
    "SecurityException": "RuntimeException",
    "IllegalArgumentException": "RuntimeException",
    "NumberFormatException": "IllegalArgumentException",
    "IllegalStateException": "RuntimeException",
    "UnsupportedOperationException": "RuntimeException",
    "IndexOutOfBoundsException": "RuntimeException",
    "ArrayIndexOutOfBoundsException": "IndexOutOfBoundsException",
    "StringIndexOutOfBoundsException": "IndexOutOfBoundsException",
    "NullPointerException": "RuntimeException",
    "ClassCastException": "RuntimeException",
    "ArithmeticException": "RuntimeException",
    "ArrayStoreException": "RuntimeException",
    "NegativeArraySizeException": "RuntimeException",
    "ConcurrentModificationException": "RuntimeException",
    "NoSuchElementException": "RuntimeException",
    "UncheckedIOException": "RuntimeException",
    "TypeNotPresentException": "RuntimeException",
    "FileNotFoundException": "IOException",
    "EOFException": "IOException",
    "MalformedURLException": "IOException",
    "SocketException": "IOException",
    "InterruptedIOException": "IOException",
    "SocketTimeoutException": "InterruptedIOException",
    "UnknownHostException": "IOException",
    "SSLException": "IOException",
    "VirtualMachineError": "Error",
    "OutOfMemoryError": "VirtualMachineError",
    "StackOverflowError": "VirtualMachineError",
    "AssertionError": "Error",
    "LinkageError": "Error",
    "NoClassDefFoundError": "LinkageError",
    "ExceptionInInitializerError": "LinkageError",
}

_CATCH_RE = re.compile(r"catch\s*\(([^()]*)\)")
_ANNOT_RE = re.compile(r"@[\w.]+(?:\s*\([^)]*\))?\s*")
_FINAL_RE = re.compile(r"^final\s+")


def _java_ancestors(name: str) -> set:
    """type មេទាំងអស់របស់ exception ស្តង់ដារ Java (ឈ្មោះខ្លី)។"""
    seen: set = set()
    cur = name
    while cur in _JAVA_EXC_PARENT:
        cur = _JAVA_EXC_PARENT[cur]
        if cur in seen:
            break
        seen.add(cur)
    return seen


def _java_type(text: str) -> str:
    text = _ANNOT_RE.sub("", text).strip()
    return _FINAL_RE.sub("", text).strip()


def fix_java_multicatch(source: str) -> tuple[str, list[str]]:
    """កែ `catch (A | B e)` ដែល A/B ជា subclass គ្នា → `catch (parent e)`។

    ត្រឡប់ (កូដថ្មី, បញ្ជីកំហុសដែលបានកែ)។ type ដែលមិនស្គាល់ (class របស់
    អ្នកប្រើ) ត្រូវទុកដើម — មិនទាយ hierarchy ជំនួស javac ទេ។
    """
    if not source or "|" not in source:
        return source, []
    fixes: list[str] = []

    def repl(match: re.Match) -> str:
        parts = [p.strip() for p in match.group(1).split("|")]
        if len(parts) < 2:
            return match.group(0)
        last = _java_type(parts[-1]).split()
        if len(last) < 2:                      # គ្មានឈ្មោះ variable → ទុកដើម
            return match.group(0)
        var = last[-1]
        types = [_java_type(p) for p in parts[:-1]] + [" ".join(last[:-1])]
        types = [t for t in types if t]
        if len(types) < 2:
            return match.group(0)
        kept: list[str] = []
        for name in types:
            parents = _java_ancestors(name)
            if any(k == name or k in parents for k in kept):
                continue                       # parent មួយក្នុង kept ចាប់រួច
            kept = [k for k in kept if not (name == k or name in _java_ancestors(k))]
            kept.append(name)
        if kept == types:
            return match.group(0)
        line = source.count("\n", 0, match.start()) + 1
        fixes.append("បន្ទាត់ %d: catch (%s) → catch (%s)"
                     % (line, " | ".join(types), " | ".join(kept)))
        return "catch (" + " | ".join(kept) + " " + var + ")"

    return _CATCH_RE.sub(repl, source), fixes


def fix_java_files(files: dict) -> tuple[dict, list[str]]:
    """កែ multi-catch ក្នុង `.java` ទាំងអស់ → (files ថ្មី, បញ្ជីកែ)។

    ZIP រក្សា file ជា bytes ដូច្នេះ decode UTF-8 សិន; file ដែលបានកែ
    ត្រឡប់ជា str (ដើម្បីកុំ encode ខុស) — create_job សរសេរ str បានធម្មតា។
    """
    out = dict(files)
    fixes: list[str] = []
    for name, content in files.items():
        if not name.lower().endswith(".java"):
            continue
        if isinstance(content, (bytes, bytearray)):
            text = bytes(content).decode("utf-8", "replace")
        elif isinstance(content, str):
            text = content
        else:
            continue
        fixed, notes = fix_java_multicatch(text)
        if notes:
            out[name] = fixed
            fixes.extend(name + " — " + note for note in notes)
    return out, fixes
