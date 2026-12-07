import os
import zipfile
import hashlib
import shutil
import json
import re
from pathlib import Path
from flask import Flask, request, render_template, send_file, jsonify
from werkzeug.utils import secure_filename

app = Flask(__name__)
BASE_DIR = Path(__file__).resolve().parent
UPLOAD_DIR = BASE_DIR / "uploads"
EXTRACT_DIR = BASE_DIR / "extracted"
UPLOAD_DIR.mkdir(exist_ok=True)
EXTRACT_DIR.mkdir(exist_ok=True)

app.config["MAX_CONTENT_LENGTH"] = 512 * 1024 * 1024  # 512 MB max

def sha256_bytes(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()

def analyze_apk(apk_path: Path, job_id: str) -> dict:
    out_dir = EXTRACT_DIR / job_id
    if out_dir.exists():
        shutil.rmtree(out_dir)
    out_dir.mkdir(parents=True)

    native_libs = []
    dex_files = []
    assets_configs = []
    suspicious_strings = []
    engine_type = "Unknown / Custom Native"

    with zipfile.ZipFile(apk_path, "r") as zf:
        all_names = zf.namelist()
        for name in all_names:
            info = zf.getinfo(name)
            if info.is_dir():
                continue

            # Identify Native .so libraries
            if name.startswith("lib/") and name.endswith(".so"):
                data = zf.read(name)
                is_elf = data[:4] == b"\x7fELF"
                native_libs.append({
                    "path": name,
                    "size": len(data),
                    "sha256": sha256_bytes(data)[:16] + "...",
                    "valid_elf_header": is_elf,
                    "packed_or_encrypted": not is_elf
                })
                dest = out_dir / name
                dest.parent.mkdir(parents=True, exist_ok=True)
                dest.write_bytes(data)

            # Identify DEX files
            elif name.endswith(".dex"):
                data = zf.read(name)
                dex_files.append({
                    "path": name,
                    "size": len(data),
                    "sha256": sha256_bytes(data)[:16] + "..."
                })
                dest = out_dir / name
                dest.parent.mkdir(parents=True, exist_ok=True)
                dest.write_bytes(data)

            # Identify interesting assets/configs
            elif name.startswith("assets/") or name.endswith((".json", ".xml", ".dat", ".bin", ".lua", ".dll")):
                if info.file_size < 25 * 1024 * 1024:  # extract files < 25MB
                    data = zf.read(name)
                    assets_configs.append({
                        "path": name,
                        "size": len(data)
                    })
                    dest = out_dir / name
                    dest.parent.mkdir(parents=True, exist_ok=True)
                    dest.write_bytes(data)

                    # Quick scan for URLs/endpoints in text-like configs
                    if name.endswith((".json", ".xml", ".txt", ".cfg", ".ini")):
                        urls = re.findall(r"https?://[\w\-\.\:/\?\=\&]+", data.decode("utf-8", errors="ignore"))
                        for u in set(urls):
                            suspicious_strings.append({"file": name, "match": u})

        # Detect Engine Type
        if any("libil2cpp.so" in x["path"] for x in native_libs):
            engine_type = "Unity (IL2CPP)"
        elif any("libmono" in x["path"] for x in native_libs):
            engine_type = "Unity (Mono)"
        elif any("libUE4.so" in x["path"] or "libUnreal.so" in x["path"] for x in native_libs):
            engine_type = "Unreal Engine"
        elif any("libcocos" in x["path"] for x in native_libs):
            engine_type = "Cocos2d-x"
        elif any("libgame-" in x["path"] for x in native_libs):
            engine_type = "Custom Native C++ Engine (e.g., Miniclip BPM)"

    # Create bundle zip of important extracted files
    bundle_path = EXTRACT_DIR / f"{job_id}_important_files.zip"
    with zipfile.ZipFile(bundle_path, "w", zipfile.ZIP_DEFLATED) as bzf:
        for p in out_dir.rglob("*"):
            if p.is_file():
                bzf.write(p, arcname=str(p.relative_to(out_dir)))

    report = {
        "job_id": job_id,
        "apk_name": apk_path.name,
        "engine_type": engine_type,
        "total_files_in_apk": len(all_names),
        "native_libs": sorted(native_libs, key=lambda x: x["size"], reverse=True),
        "dex_files": dex_files,
        "assets_configs_count": len(assets_configs),
        "assets_configs_sample": assets_configs[:50],
        "endpoints_found": suspicious_strings[:30],
        "bundle_zip": bundle_path.name
    }
    (out_dir / "analysis_report.json").write_text(json.dumps(report, indent=2), encoding="utf-8")
    return report

@app.route("/", methods=["GET"])
def index():
    return render_template("index.html")

@app.route("/upload", methods=["POST"])
def upload():
    if "apk_file" not in request.files:
        return jsonify({"error": "No file uploaded"}), 400
    f = request.files["apk_file"]
    if not f.filename:
        return jsonify({"error": "Empty filename"}), 400

    filename = secure_filename(f.filename)
    job_id = hashlib.md5(f"{filename}_{os.urandom(8).hex()}".encode()).hexdigest()[:12]
    saved_path = UPLOAD_DIR / f"{job_id}_{filename}"
    f.save(saved_path)

    try:
        report = analyze_apk(saved_path, job_id)
        return jsonify(report)
    except zipfile.BadZipFile:
        return jsonify({"error": "Invalid APK/ZIP file"}), 400
    except Exception as e:
        return jsonify({"error": str(e)}), 500

@app.route("/download/<bundle_name>", methods=["GET"])
def download(bundle_name):
    safe_name = secure_filename(bundle_name)
    target = EXTRACT_DIR / safe_name
    if not target.exists():
        return "File not found", 404
    return send_file(target, as_attachment=True)

if __name__ == "__main__":
    app.run(host="0.0.0.0", port=5000, debug=True)
