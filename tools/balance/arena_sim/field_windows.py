"""Read archived anonymous observations in common windows, without launching the game."""

import csv
import json
import sys
from collections import Counter, defaultdict
from hashlib import sha256
from pathlib import Path

from terrain import terrain

ROOT = Path(__file__).parent
HORIZONS = (240, 420, 600)
OBS = (
    "valid",
    "lane",
    "crab",
    "north",
    "south",
    "camp",
    "hit",
    "cover",
    "units",
    "unpaid",
    "spawns",
    "clears",
    "duels",
    "pair",
    "jade",
)


def write_input(out, rows):
    with out.open("w", encoding="utf-8-sig", newline="") as f:
        writer = csv.DictWriter(f, fieldnames=list(rows[0]), lineterminator="\n")
        writer.writeheader()
        writer.writerows(rows)


def reduce_game(game, new):
    if game["durationSeconds"] < max(HORIZONS):
        raise ValueError("censored control")
    board = terrain("fork" if new else "garden", new, new)
    intervals = defaultdict(set)
    actors = defaultdict(dict)
    waves = []
    lives = defaultdict(list)
    for row in game["fieldTrace"]:
        kind, t, *arg = row.split(",")
        t = int(t)
        if t >= max(HORIZONS) * 20:
            continue
        if kind == "pos":
            if t % 40 or t < 400:
                continue
            seat, x, z, job = arg[:4]
            layer = board.zone((float(x) - 0.5, float(z) - 0.5))
            if layer != "base":
                if seat in actors[t]:
                    raise ValueError("duplicate seat")
                actors[t][seat] = layer, job
        elif kind == "fight":
            intervals[t // 40 * 40].add(arg[0])
        elif kind == "minion":
            waves.append((t, int(arg[-1])))
        elif kind in ("spawn", "hit", "death"):
            name, seat, _ = arg
            if kind == "hit":
                intervals[t // 40 * 40].add(seat)
            if "crab" in name:
                continue
            if kind == "spawn":
                lives[name].append(
                    {"spawn": t, "death": None, "duel": None, "last": [-999, -999]}
                )
            else:
                c = lives[name][-1]
                if c["death"] is not None:
                    raise ValueError("inactive camp")
                if kind == "death":
                    c["death"] = t
                elif int(seat) >= 0:
                    c["last"][int(seat) // 3] = t
                    if c["duel"] is None and abs(c["last"][0] - c["last"][1]) <= 200:
                        c["duel"] = t
        else:
            raise ValueError(kind)
    for end in HORIZONS:
        n = Counter()
        for tick, group in actors.items():
            if tick >= end * 20:
                continue
            for actor, (area, job) in group.items():
                n["valid"] += 1
                n[area] += 1
                if area in ("north", "south"):
                    n["hit"] += actor in intervals[tick]
                    n["camp"] += job == "CLEAR_WING_CAMP"
                    n["cover"] += job in ("HOLD_MID_LANE", "SCREEN_ALLY")
        for t, paid in waves:
            if t < end * 20:
                n["units"] += 1
                n["unpaid"] += not paid
        for site in lives.values():
            for life in site:
                n["spawns"] += life["spawn"] < end * 20
                n["clears"] += life["death"] is not None and life["death"] < end * 20
                n["duels"] += life["duel"] is not None and life["duel"] < end * 20
        for flank in ["west", "east"]:

            def cleared(point, deadline, side=flank):
                death = lives[side + "_" + point][0]["death"]
                return death is not None and death < deadline * 20

            n["pair"] += all(cleared("industry_scout_" + i, 60) for i in ("1", "2"))
            n["jade"] += cleared("garden_jade_beast", end)
        yield {"end": end, **{k: n[k] for k in OBS}}


def cases():
    with (ROOT / "field_worlds.csv").open(encoding="utf-8-sig") as f:
        data = list(csv.DictReader(f))
    if len(data) != 42 or len({row["summary"] for row in data}) != 42:
        raise ValueError("invalid provenance")
    return data


def extract(root, out):
    archive = {r["summary"]: r for r in cases()}
    rows = []
    for f in root.rglob("summaries/*.json"):
        raw = f.read_bytes()
        digest = sha256(raw).hexdigest()
        if digest not in archive:
            continue
        r = archive.pop(digest)
        for m in reduce_game(json.loads(raw), r["cell"][0] == "1"):
            rows.append({k: r[k] for k in ("panel", "cell", "group")} | m)
    if archive:
        raise ValueError("missing source summaries")
    return write_input(
        out, sorted(rows, key=lambda r: (r["panel"], r["cell"], r["group"], r["end"]))
    )


if __name__ == "__main__":
    extract(Path(sys.argv[1]), Path(sys.argv[2]))
