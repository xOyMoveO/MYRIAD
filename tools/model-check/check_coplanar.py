#!/usr/bin/env python3
"""Deterministic coplanar Z-fighting detector for Minecraft JSON cuboid models.

Modes:
  1) Default (repo audit, used by verify-fast.py):
     Scans all models under src/main/resources/assets/myriad/models/.
     - Any new model not listed in coplanar-baseline.json must have 0 coplanar face overlaps.
     - Any legacy model listed in coplanar-baseline.json must not exceed its baseline count.
  2) Strict mode (--strict [paths...]):
     Fails if any inspected model has > 0 coplanar face overlaps.
  3) Baseline update (--write-baseline):
     Rewrites tools/model-check/coplanar-baseline.json from the current working tree.
"""
from __future__ import annotations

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


def _norm_rotation(rot: dict | None) -> tuple | None:
    if not rot:
        return None
    origin = tuple(round(float(v), 4) for v in rot.get("origin", (0.0, 0.0, 0.0)))
    if "angle" in rot:
        angle = float(rot.get("angle", 0.0))
        if abs(angle) <= 1e-6:
            return None
        return ("axis", rot.get("axis"), round(angle, 4), origin, bool(rot.get("rescale", False)))
    rx = round(float(rot.get("x", 0.0)), 4)
    ry = round(float(rot.get("y", 0.0)), 4)
    rz = round(float(rot.get("z", 0.0)), 4)
    if abs(rx) <= 1e-6 and abs(ry) <= 1e-6 and abs(rz) <= 1e-6:
        return None
    return ("euler", rx, ry, rz, origin, bool(rot.get("rescale", False)))


def _y_only_angle(rot: tuple | None) -> tuple[bool, float, tuple[float, float]]:
    """Return (is_y_only, angle_deg, (ox, oz)) for rotations that leave horizontal Y planes intact."""
    if rot is None:
        return (True, 0.0, (0.0, 0.0))
    if rot[0] == "axis" and rot[1] == "y" and not rot[4]:
        return (True, float(rot[2]), (rot[3][0], rot[3][2]))
    if rot[0] == "euler" and abs(rot[1]) <= 1e-6 and abs(rot[3]) <= 1e-6 and not rot[5]:
        return (True, float(rot[2]), (rot[4][0], rot[4][2]))
    return (False, 0.0, (0.0, 0.0))


def _rotated_xz_quad(fa: list[float], ta: list[float], deg: float, ox: float, oz: float) -> list[tuple[float, float]]:
    rad = math.radians(deg)
    c, s = math.cos(rad), math.sin(rad)
    corners = ((fa[0], fa[2]), (ta[0], fa[2]), (ta[0], ta[2]), (fa[0], ta[2]))
    out = []
    for x, z in corners:
        dx, dz = x - ox, z - oz
        out.append((ox + dx * c + dz * s, oz - dx * s + dz * c))
    return out


def _quads_overlap_2d(q1: list[tuple[float, float]], q2: list[tuple[float, float]], eps: float = 1e-4) -> bool:
    """Separating Axis Theorem test for positive-area 2D convex quad overlap."""
    for quad in (q1, q2):
        for i in range(4):
            x1, y1 = quad[i]
            x2, y2 = quad[(i + 1) % 4]
            nx, ny = -(y2 - y1), (x2 - x1)
            length = math.hypot(nx, ny)
            if length <= 1e-9:
                return False
            nx /= length
            ny /= length
            p1 = [px * nx + py * ny for px, py in q1]
            p2 = [px * nx + py * ny for px, py in q2]
            if min(max(p1), max(p2)) - max(min(p1), min(p2)) <= eps:
                return False
    return True


def _has_face(elem: dict, face_name: str) -> bool:
    faces = elem.get("faces")
    if faces is None:
        return True
    return face_name in faces


def find_coplanar_overlaps(elements: list[dict], eps: float = 1e-4) -> list[tuple[int, int, str]]:
    """Return list of (elem_i, elem_j, face_name) pairs sharing a same-normal coplanar overlapping face."""
    hits: list[tuple[int, int, str]] = []
    parsed = []
    for idx, el in enumerate(elements):
        f = el.get("from")
        t = el.get("to")
        if not (isinstance(f, list) and isinstance(t, list) and len(f) == 3 and len(t) == 3):
            continue
        fa = [min(float(f[k]), float(t[k])) for k in range(3)]
        ta = [max(float(f[k]), float(t[k])) for k in range(3)]
        parsed.append((idx, fa, ta, _norm_rotation(el.get("rotation")), el))

    for a_pos in range(len(parsed)):
        idx_a, fa, ta, rot_a, el_a = parsed[a_pos]
        y_only_a, ang_a, orig_a = _y_only_angle(rot_a)
        for b_pos in range(a_pos + 1, len(parsed)):
            idx_b, fb, tb, rot_b, el_b = parsed[b_pos]
            if rot_a == rot_b:
                for axis, is_max, face_name in FACES:
                    if not (_has_face(el_a, face_name) and _has_face(el_b, face_name)):
                        continue
                    coord_a = ta[axis] if is_max else fa[axis]
                    coord_b = tb[axis] if is_max else fb[axis]
                    if abs(coord_a - coord_b) > eps:
                        continue
                    o1, o2 = (axis + 1) % 3, (axis + 2) % 3
                    ov1 = min(ta[o1], tb[o1]) - max(fa[o1], fb[o1])
                    ov2 = min(ta[o2], tb[o2]) - max(fa[o2], fb[o2])
                    if ov1 > eps and ov2 > eps:
                        hits.append((idx_a, idx_b, face_name))
                        break
            elif y_only_a:
                y_only_b, ang_b, orig_b = _y_only_angle(rot_b)
                if not y_only_b:
                    continue
                for is_max, face_name in ((False, "down"), (True, "up")):
                    if not (_has_face(el_a, face_name) and _has_face(el_b, face_name)):
                        continue
                    coord_a = ta[1] if is_max else fa[1]
                    coord_b = tb[1] if is_max else fb[1]
                    if abs(coord_a - coord_b) > eps:
                        continue
                    q1 = _rotated_xz_quad(fa, ta, ang_a, orig_a[0], orig_a[1])
                    q2 = _rotated_xz_quad(fb, tb, ang_b, orig_b[0], orig_b[1])
                    if _quads_overlap_2d(q1, q2, eps):
                        hits.append((idx_a, idx_b, face_name))
                        break
    return hits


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
        if not isinstance(els, list) or not els:
            continue
        try:
            key = fp.resolve().relative_to(MODELS_ROOT.resolve()).as_posix()
        except ValueError:
            key = fp.as_posix()
        results[key] = find_coplanar_overlaps(els)
    return results


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("paths", nargs="*", type=Path, help="Optional model files or directories (defaults to all MYRIAD models)")
    parser.add_argument("--strict", action="store_true", help="Fail on any model with > 0 coplanar overlaps (ignores baseline)")
    parser.add_argument("--write-baseline", action="store_true", help="Update coplanar-baseline.json from current models")
    args = parser.parse_args()

    targets = args.paths if args.paths else [MODELS_ROOT]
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
