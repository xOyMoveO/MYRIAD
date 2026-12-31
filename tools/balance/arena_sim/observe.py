"""Reduce previously recorded field traces without importing the Minecraft test harness."""

import csv
import itertools
import json
import sys
from collections import Counter
from hashlib import sha256
from math import dist
from pathlib import Path
from zipfile import ZipFile

from audit import csvfile
from terrain import segment, terrain


def measure(m, layout):
    b = terrain(layout, False)
    # The simulator projects the outer post onto a ring path. Use the actual
    # published polyline for measured positions instead of the extra waypoint.
    points = [p for p in b.mid if layout != "rings" or abs(p[0]) != 49]
    fields = Counter()
    paid_by = {}
    strikes = {}
    for h in m["seats"]:
        role = "guard" if h["hero"] in {"qingluo", "yunsheng"} else "others"
        fields[role + "_net"] += h["totalGoldEarned"] - 500
        fields[role + "_seconds"] += m["durationSeconds"]
        for trip in h["wingEvents"]:
            if trip["outcome"] == "lane":
                key = h["seatIndex"], trip["outcomeTick"]
                paid_by[key] = max(trip["tick"], paid_by.get(key, 0))
    for event in m["fieldTrace"]:
        tag, t, *data = event.split(",")
        t = int(t)
        if tag == "hit":
            site = data[0]
            if "industry_scout" in site:
                strikes.setdefault(site.split("_")[0], t)
            continue
        if tag != "pos" or t < 400:
            continue
        _seat, x, z, order = data[:4]
        pos = float(x) - 0.5, float(z) - 0.5
        if any(dist(pos, b.nodes[home]) < 23 for home in b.home):
            continue
        fields["valid"] += 1
        if any(segment(pos, a, c) <= 15 for a, c in itertools.pairwise(points)):
            fields["lane"] += 1
        elif dist(pos, b.crab) <= 26:
            fields["crab"] += 1
        else:
            fields["other"] += 1
            if order in ("SCREEN_ALLY", "HOLD_MID_LANE"):
                fields["line"] += 1
            elif order == "CONTEST_CRAB":
                fields["boss"] += 1
            elif order == "CLEAR_WING_CAMP":
                fields["camp"] += 1
            else:
                fields["misc"] += 1
    if fields["valid"] != fields["lane"] + fields["crab"] + fields["other"]:
        raise ValueError("area mismatch")
    return {
        k: fields[k]
        for k in (
            "valid",
            "lane",
            "crab",
            "other",
            "line",
            "boss",
            "camp",
            "misc",
            "guard_net",
            "guard_seconds",
            "others_net",
            "others_seconds",
        )
    } | {
        "west_hit": strikes.get("west", -1) / 20,
        "east_hit": strikes.get("east", -1) / 20,
        "joined_returns": len(paid_by),
    }


def collect(root):
    with Path(__file__).with_name("reference.csv").open(encoding="utf8") as f:
        keys = {(r["cohort"], int(r["case"])): r for r in csv.DictReader(f)}
    for layout, source, name in (
        ("garden", "sample", "evidence"),
        ("rings", "rings", "rings-evidence"),
    ):
        with ZipFile(root / (name + ".zip")) as raw:
            for i in range(1, 10):
                key = keys[source, i]
                buf = raw.read(
                    f"sample/{i}/summaries/" + key["lineup_seed_tiers"] + ".json"
                )
                if sha256(buf).hexdigest() != key["summarySha256"]:
                    raise ValueError("summary mismatch")
                game = json.loads(buf)
                values = measure(game, layout)
                snap = (
                    f"sample/{i}/runs/" + key["lineup_seed_tiers"] + "/timeline.jsonl"
                )
                counters = Counter()
                for rec in map(json.loads, raw.read(snap).splitlines()):
                    if rec["elapsedSec"] not in (240, 600):
                        continue
                    for h in rec["heroes"]:
                        role = (
                            "guard"
                            if h["hero"] in ("qingluo", "yunsheng")
                            else "others"
                        )
                        stem = f"at{int(rec['elapsedSec'])}_{role}_"
                        counters[stem + "gold"] += h["totalGold"] - 500
                        counters[stem + "level"] += h["lv"]
                        counters[stem + "n"] += 1
                values.update(
                    {
                        f"at{t}_{role}_{k}": counters[f"at{t}_{role}_{k}"]
                        for t in (240, 600)
                        for role in ("guard", "others")
                        for k in ("gold", "level", "n")
                    }
                )
                yield {"layout": layout, "case": i, **values}


if __name__ == "__main__":
    csvfile(Path(sys.argv[2]), collect(Path(sys.argv[1])))
