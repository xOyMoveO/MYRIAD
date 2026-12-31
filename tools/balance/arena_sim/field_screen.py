"""Compare activity after a camp assignment with contacts during other lane duties."""

import json
import sys
from collections import Counter, defaultdict
from hashlib import sha256
from math import dist
from pathlib import Path

from field_windows import cases, write_input
from terrain import terrain


def screen(game, new):
    board = terrain("fork" if new else "garden", new, new)
    frames = defaultdict(dict)
    for raw in game["fieldTrace"]:
        event, t, *values = raw.split(",")
        if event != "pos" or int(t) >= 420 * 20:
            continue
        seat, x, z, job = values[:4]
        p = float(x) - 0.5, float(z) - 0.5
        frames[int(t)][int(seat)] = (p, board.zone(p), job)
    last = {}
    result = Counter()
    for t, frame in sorted(frames.items()):
        for seat, (pt, area, job) in frame.items():
            if job in ("CLEAR_WING_CAMP", "CONTEST_CRAB"):
                last[seat] = (t, job)
            if t < 400 or area == "base":
                continue
            result["valid"] += 1
            if job not in ("HOLD_MID_LANE", "SCREEN_ALLY") or area not in (
                "north",
                "south",
            ):
                continue
            stamp, reason = last.get(seat, (-999, None))
            if t - stamp <= 240:
                result["camp" if reason == "CLEAR_WING_CAMP" else "crab"] += 1
            elif any(
                i // 3 != seat // 3 and dist(pt, p) < 20
                for i, (p, _, _) in frame.items()
            ):
                result["near"] += 1
            else:
                result["rest"] += 1
    return {k: result[k] for k in ("valid", "camp", "crab", "near", "rest")}


def extract(root, out):
    archive = {r["summary"]: r for r in cases()}
    rows = []
    for f in root.rglob("summaries/*.json"):
        raw = f.read_bytes()
        info = archive.pop(sha256(raw).hexdigest(), None)
        if info is None:
            continue
        rows.append(
            {k: info[k] for k in ("panel", "group", "cell")}
            | screen(json.loads(raw), info["cell"][0] == "1")
        )
    if archive:
        raise ValueError("missing inputs")
    write_input(out, sorted(rows, key=lambda x: (x["panel"], x["cell"], x["group"])))


if __name__ == "__main__":
    extract(Path(sys.argv[1]), Path(sys.argv[2]))
