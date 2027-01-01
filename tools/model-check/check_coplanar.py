#!/usr/bin/env python3
"""Deterministic coplanar Z-fighting detector for Minecraft JSON cuboid models.

Modes:
  1) Default (repo audit, used by verify-fast.py):
     Scans cuboid models and baked VFX meshes in assets/myriad.
     - Any new model not listed in coplanar-baseline.json must have 0 coplanar face overlaps.
     - Any legacy model listed in coplanar-baseline.json must not exceed its baseline count.
  2) Strict mode (--strict [paths...]):
     Fails if any inspected model has > 0 coplanar face overlaps.
  3) Baseline update (--write-baseline):
     Rewrites tools/model-check/coplanar-baseline.json from the current working tree.
"""
from __future__ import annotations

from itertools import product
import argparse
import json
import math
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
MODELS_ROOT = ROOT / "src/main/resources/assets/myriad/models"
BASELINE_PATH = Path(__file__).resolve().parent / "coplanar-baseline.json"

# (axis_index, is_max_side, face_name)
FACES = (
    (0, False, "west"),
    (0, True, "east"),
    (1, False, "down"),
    (1, True, "up"),
    (2, False, "north"),
    (2, True, "south"),
)


def _dot(a, b):
    return a[0]*b[0] + a[1]*b[1] + a[2]*b[2]


def _sub(a, b):
    return tuple(x-y for x, y in zip(a, b))


def _cross(a, b):
    x, y, z = a
    u, v, w = b
    return (y*w-z*v, z*u-x*w, x*v-y*u)


def _unit(v):
    length = math.hypot(*v)
    if length < 1e-10:
        raise ValueError("Degenerate model face")
    return tuple(x/length for x in v)


def _cuboid_faces(idx, element):
    lo, hi = element["from"], element["to"]
    rot = element.get("rotation") or {}
    angles = [rot.get("angle", 0) if a == rot.get("axis") else rot.get(a, 0) for a in "xyz"]
    origin = rot.get("origin", (0, 0, 0))
    # MC 26.3 CuboidRotation.EulerXYZRotation uses JOML rotationZYX (X applied first).
    x, y, z = map(math.radians, angles)
    cx, cy, cz = map(math.cos, (x, y, z))
    sx, sy, sz = map(math.sin, (x, y, z))
    axes = ((cz*cy, sz*cy, -sy),
            (cz*sy*sx-sz*cx, sz*sy*sx+cz*cx, cy*sx),
            (cz*sy*cx+sz*sx, sz*sy*cx-cz*sx, cy*cx))
    if rot.get("rescale") and rot.get("angle"):
        scale = 1 / math.cos(math.radians(abs(rot["angle"])))
        axes = tuple(v if a == rot["axis"] else tuple(t*scale for t in v)
                     for a, v in zip("xyz", axes))
    cols = tuple(zip(*axes))
    points = {}
    for corner in product((0, 1), repeat=3):
        local = tuple((lo, hi)[side][i] - origin[i] for i, side in enumerate(corner))
        points[corner] = tuple(origin[i]+_dot(col, local) for i, col in enumerate(cols))
    for axis, high, name in FACES:
        if "faces" in element and name not in element["faces"]:
            continue
        quad = []
        for u, v in ((0, 0), (1, 0), (1, 1), (0, 1)):
            corner = [0, 0, 0]
            corner[axis] = high
            corner[(axis+1)%3] = u
            corner[(axis+2)%3] = v
            quad.append(points[tuple(corner)])
        yield idx, name, quad if high else quad[::-1]


def _overlap(a, b, normal, eps):
    # Separating axes in the shared plane. Touching edges have zero area.
    for quad in (a, b):
        for i in (1, 3):
            axis = _unit(_cross(normal, _sub(quad[i], quad[0])))
            p = [_dot(axis, point) for point in a]
            q = [_dot(axis, point) for point in b]
            if min(max(p), max(q)) - max(min(p), min(q)) <= eps:
                return False
    return True


def face_normal(quad):
    return _unit(_cross(_sub(quad[1], quad[0]), _sub(quad[3], quad[0])))


def face_overlaps(faces, eps=1e-4):
    """Sweep by signed plane distance, checking both orientation and plane membership."""
    planes = []
    for idx, name, quad in faces:
        normal = face_normal(quad)
        planes.append((_dot(normal, quad[0]), idx, name, quad, normal))
    planes.sort(key=lambda face: face[0])
    for pos, (depth, i, a, first, normal) in enumerate(planes):
        for jpos in range(pos+1, len(planes)):
            other, j, b, second, direction = planes[jpos]
            if other-depth > eps:
                break
            if i == j or _dot(normal, direction) < 1 - 1e-10:
                continue
            if any(abs(_dot(normal, point)-depth) > eps for point in second):
                continue
            if _overlap(first, second, normal, eps):
                yield (i, j, a, b) if i < j else (j, i, b, a)


def mesh_faces(rows):
    """Each baked VFX row stores four xyz corners, then UV bounds and shade."""
    for i, row in enumerate(rows):
        yield i, "quad", [tuple(row[k:k+3]) for k in range(0, 12, 3)]


def find_coplanar_overlaps(elements: list[dict], eps: float = 1e-4) -> list[tuple[int, int, str]]:
    """Return each overlapping pair and the later element's local face to separate."""
    faces = (face for i, el in enumerate(elements) for face in _cuboid_faces(i, el))
    return sorted((i, j, b) for i, j, a, b in face_overlaps(faces, eps))


def scan_paths(paths: list[Path]) -> dict[str, list[tuple[int, int, str]]]:
    results: dict[str, list[tuple[int, int, str]]] = {}
    files: list[Path] = []
    for p in paths:
        if p.is_dir():
            files.extend(sorted(p.rglob("*.json")))
        elif p.is_file():
            files.append(p)
    for fp in files:
        data = json.loads(fp.read_text(encoding="utf-8"))
        els = data.get("elements")
        try:
            key = fp.resolve().relative_to(MODELS_ROOT.resolve()).as_posix()
        except ValueError:
            key = fp.as_posix()
        if els:
            results[key] = find_coplanar_overlaps(els)
        for name, mesh in data.get("meshes", {}).items():
            hits = face_overlaps(mesh_faces(mesh["faces"]))
            results[f"{fp.name}/{name}"] = [(i, j, b) for i, j, a, b in hits]
    return results


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("paths", nargs="*", type=Path, help="Optional model files or directories (defaults to all MYRIAD models)")
    parser.add_argument("--strict", action="store_true", help="Fail on any model with > 0 coplanar overlaps (ignores baseline)")
    parser.add_argument("--write-baseline", action="store_true", help="Update coplanar-baseline.json from current models")
    args = parser.parse_args()

    targets = args.paths if args.paths else [MODELS_ROOT, MODELS_ROOT.parent / "vfx"]
    scanned = scan_paths(targets)

    if args.write_baseline:
        baseline = {k: len(v) for k, v in sorted(scanned.items()) if v}
        BASELINE_PATH.write_text(json.dumps(baseline, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
        print(f"Wrote {len(baseline)} legacy baseline entries to {BASELINE_PATH}")
        return 0

    if args.strict or args.paths:
        failures = {k: v for k, v in scanned.items() if v}
        if failures:
            for rel, hits in sorted(failures.items()):
                sample = ", ".join(f"({i},{j}:{face})" for i, j, face in hits[:5])
                print(f"[FAIL] {rel}: {len(hits)} coplanar overlap(s) e.g. {sample}")
            return 1
        print(f"OK: {len(scanned)} model(s) checked with 0 coplanar Z-fighting overlaps.")
        return 0

    baseline: dict[str, int] = {}
    if BASELINE_PATH.is_file():
        baseline = json.loads(BASELINE_PATH.read_text(encoding="utf-8"))

    errors: list[str] = []
    improved: list[str] = []
    for rel, hits in sorted(scanned.items()):
        count = len(hits)
        allowed = int(baseline.get(rel, 0))
        if count > allowed:
            sample = ", ".join(f"({i},{j}:{face})" for i, j, face in hits[:5])
            if allowed == 0:
                errors.append(f"{rel}: {count} coplanar Z-fighting overlap(s) (new/clean model must be 0) e.g. {sample}")
            else:
                errors.append(f"{rel}: regressed from baseline {allowed} to {count} coplanar overlap(s) e.g. {sample}")
        elif count < allowed:
            improved.append(f"{rel}: improved {allowed} -> {count}")

    if errors:
        for err in errors:
            print(f"[FAIL] {err}")
        return 1

    print(f"OK: {len(scanned)} models checked against coplanar baseline ({len(baseline)} legacy entries).")
    if improved:
        print(f"Note: {len(improved)} legacy model(s) improved below baseline; run --write-baseline to ratchet down.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
