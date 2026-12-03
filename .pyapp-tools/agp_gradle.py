#!/usr/bin/env python3
"""AGP → Gradle អប្បបរមា សម្រាប់ workflow។

បោះពុម្ព version Gradle អប្បបរមាដែល Android Gradle Plugin (AGP) តម្រូវ (ឧ. AGP 9.1 →
9.3.1) ឬ string ទទេ បើរក version AGP មិនឃើញ។ បើជ្រើស Gradle ចាស់ជាងនេះ build ឈប់
ភ្លាមមុន compile ដោយ «Minimum supported Gradle version is 9.3.1» ទោះកូដល្អ។
"""
import pathlib
import re

try:  # Python < 3.11 មិនមាន tomllib
    import tomllib
except ImportError:  # pragma: no cover
    tomllib = None

# Gradle អប្បបរមាដែល AGP តម្រូវ: (major, minor) → version
MIN = {
    (7, 0): "7.0", (7, 1): "7.2", (7, 2): "7.3.3", (7, 3): "7.4", (7, 4): "7.5",
    (8, 0): "8.0", (8, 1): "8.0", (8, 2): "8.2", (8, 3): "8.4", (8, 4): "8.6",
    (8, 5): "8.7", (8, 6): "8.7", (8, 7): "8.9", (8, 8): "8.10.2",
    (8, 9): "8.11.1", (8, 10): "8.11.1", (8, 11): "8.13", (8, 12): "8.13",
    (8, 13): "8.13", (9, 0): "9.0", (9, 1): "9.3.1",
}
_VERSION = re.compile(r"^\d+\.\d+(?:\.\d+)?$")


def _source_files(pattern):
    for path in pathlib.Path(".").rglob(pattern):
        parts = set(path.parts)
        if parts & {".git", ".gradle", "build"}:
            continue
        yield path


def agp_version():
    # 1) version catalog (gradle/libs.versions.toml): plugin com.android.application
    if tomllib:
        for path in _source_files("libs.versions.toml"):
            try:
                data = tomllib.loads(path.read_text(encoding="utf-8", errors="replace"))
            except Exception:  # noqa: BLE001 — TOML ខូច → បន្តរកកន្លែងផ្សេង
                continue
            versions = data.get("versions") or {}
            for entry in (data.get("plugins") or {}).values():
                if isinstance(entry, dict) and entry.get("id") == "com.android.application":
                    ref = entry.get("version")
                    ref = versions.get(ref, ref) if isinstance(ref, str) else ref
                    if isinstance(ref, str) and _VERSION.match(ref.strip()):
                        return ref.strip()
            for name, value in versions.items():
                if (isinstance(value, str) and "agp" in name.lower()
                        and _VERSION.match(value.strip())):
                    return value.strip()
    # 2) plugins { id("com.android.application") version "9.1.1" }
    # 3) buildscript { classpath("com.android.tools.build:gradle:9.1.1") }
    for pattern in ("build.gradle", "build.gradle.kts"):
        for path in _source_files(pattern):
            try:
                text = path.read_text(encoding="utf-8", errors="replace")
            except OSError:
                continue
            match = re.search(
                r"com\.android\.(?:application|library)[\s\S]{0,80}?version\s*[\"']"
                r"([0-9][0-9.]*)[\"']", text)
            if match:
                return match.group(1)
            match = re.search(r"com\.android\.tools\.build:gradle:([0-9][0-9.]*)", text)
            if match:
                return match.group(1)
    return ""


def main():
    agp = agp_version()
    if not agp:
        return
    key = tuple(int(n) for n in re.findall(r"\d+", agp)[:2])
    print(MIN.get(key, ""))


if __name__ == "__main__":
    main()
