#!/usr/bin/env python3
"""Validates game.json: provenance rules and value formats. Exit 0 = valid (UNSET fields are allowed)."""
import json
import math
import re
import sys

UNSET = "UNSET"
INT = r"-?(0x[0-9a-fA-F]+|\d+)"
CHAIN = re.compile(rf"^(0x[0-9a-fA-F]+|[1-9]\d*)(:{INT}(,{INT})*)?$")
ENUMS = {
    "balls_count_kind": {"i32", "u32", "end_ptr"},
    "balls_present_mode": {"nonzero_on_table", "zero_on_table"},
    "balls_coord_type": {"f32", "f64"},
    "aim_kind": {"dir_xy", "angle_rad"},
    "aim_value_type": {"f32", "f64"},
}
KINDS = {"string", "game_units", "int", "chain", "bool", "enum", "size", "offset", "rva"}


def as_int(v):
    if isinstance(v, bool):
        return None
    if isinstance(v, int):
        return v
    if isinstance(v, str) and re.fullmatch(INT, v):
        return int(v, 0)
    return None


def check_value(key, e):
    kind, v = e["kind"], e["value"]
    if kind == "string":
        return None if isinstance(v, str) and v else "must be a non-empty string"
    if kind == "game_units":
        return None if isinstance(v, (int, float)) and not isinstance(v, bool) and math.isfinite(v) else "must be a finite number"
    if kind == "int":
        return None if as_int(v) is not None else "must be an integer"
    if kind in ("size", "rva"):
        n = as_int(v)
        return None if n is not None and n > 0 else "must be an integer > 0 (zero is not allowed here)"
    if kind == "offset":
        n = as_int(v)
        return None if n is not None and n >= 0 else "must be an integer >= 0"
    if kind == "chain":
        return None if isinstance(v, str) and CHAIN.match(v) else 'must look like "0x1234" or "0x1234:0x10,0x28" (rva > 0)'
    if kind == "bool":
        return None if isinstance(v, bool) else "must be true or false"
    if kind == "enum":
        return None if v in ENUMS.get(key, set()) else f"must be one of {sorted(ENUMS.get(key, set()))}"
    return f"unknown kind {kind!r}"


def main(path):
    with open(path, encoding="utf-8") as f:
        cfg = json.load(f)
    errors, unset, setcount = [], [], 0
    values = {}
    for section in ("build", "live"):
        for key, e in cfg[section].items():
            for need in ("value", "source", "build", "kind"):
                if need not in e:
                    errors.append(f"{section}.{key}: missing '{need}'")
            if any(n not in e for n in ("value", "source", "build", "kind")):
                continue
            if e["kind"] not in KINDS:
                errors.append(f"{section}.{key}: unknown kind {e['kind']!r}")
                continue
            values[key] = e["value"]
            if e["value"] == UNSET:
                unset.append(key)
                if e["source"] != UNSET or e["build"] != UNSET:
                    errors.append(f"{section}.{key}: value is UNSET but provenance is filled in")
                continue
            setcount += 1
            if e["source"] == UNSET or e["build"] == UNSET:
                errors.append(f"{section}.{key}: value set without source and build")
            problem = check_value(key, e)
            if problem:
                errors.append(f"{section}.{key}: {problem}")

    if all(isinstance(values.get(k), (int, float)) for k in ("table_min_x", "table_max_x")) and values["table_min_x"] >= values["table_max_x"]:
        errors.append("live.table_min_x must be below table_max_x")
    if all(isinstance(values.get(k), (int, float)) for k in ("table_min_y", "table_max_y")) and values["table_min_y"] >= values["table_max_y"]:
        errors.append("live.table_min_y must be below table_max_y")
    if isinstance(values.get("ball_radius"), (int, float)) and values["ball_radius"] <= 0:
        errors.append("live.ball_radius must be > 0")

    if errors:
        print("CONFIG INVALID:")
        for e in errors:
            print(" -", e)
        return 1
    optional = {"aim_b_off"} if values.get("aim_kind") == "angle_rad" else set()
    blocking = [k for k in unset if k not in optional]
    print(f"CONFIG OK: {setcount} fields set, {len(unset)} UNSET")
    if blocking:
        print(f"overlay stays blocked until these are measured ({len(blocking)}): " + ", ".join(blocking))
    else:
        print("all required fields are set")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1] if len(sys.argv) > 1 else "app/src/main/assets/game.json"))
