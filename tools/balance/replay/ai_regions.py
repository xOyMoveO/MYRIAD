"""Fixed-region comparisons for the two Cherry V3 garden layouts. See AI_MATCHES.md."""
import argparse
import hashlib
import json
import math
from collections import Counter, defaultdict
from pathlib import Path

if __package__:
    from . import ai_coordination as coordination
else:
    import ai_coordination as coordination

require = coordination.require
# Keep the reference bands fixed across both releases. Moving a spawn must
# not itself convert a crossing from a lane sample into a jungle sample.
MID = [(-114, 38), (-104, 41), (-42, 41), (-33, 31), (-16, 14), (0, 0),
       (16, -14), (33, -31), (42, -41), (104, -41), (114, -38)]
BASES = [(-138, 35), (138, -35)]
CRAB = (29, 46)


def segment(x, z, a, b):
    dx, dz = b[0] - a[0], b[1] - a[1]
    t = max(0, min(1, ((x-a[0])*dx + (z-a[1])*dz) / (dx*dx + dz*dz)))
    return math.hypot(x-a[0]-t*dx, z-a[1]-t*dz)


def region(x, z):
    x, z = x - .5, z - .5
    if min(math.dist((x, z), p) for p in BASES) < 23:
        return "base"
    if min(segment(x, z, a, b) for a, b in zip(MID, MID[1:])) <= 15:
        return "lane"
    if math.dist((x, z), CRAB) <= 26:
        return "crab"
    side = "west" if x < 0 else "east"
    if abs(x) >= 45 and (z > 41 if x < 0 else z < -41):
        return side + "Industry"
    if abs(x) >= 68:
        return side + "Grove"
    if abs(x) >= 36:
        return side + "Garden"
    return side + "Crossing"


def cell(x, z):
    return f"{math.floor(x / 4)},{math.floor(z / 4)}"


def aggregate(data, frames):
    counters = defaultdict(Counter)
    cells = defaultdict(Counter)
    for frame in frames[:-1]:  # exclude partial last interval and the terminal snapshot
        if frame["elapsedSec"] < 20:
            continue
        alive = [h for h in frame["heroes"] if h["alive"]]
        for h in alive:
            area = region(h["x"], h["z"])
            key = cell(h["x"], h["z"])
            counters["alive"][area] += 1
            cells["alive"][key] += 1
            if any(e["faction"] != h["faction"] and coordination.close(h, e, 20) for e in alive):
                counters["near"][area] += 1
                cells["near"][key] += 1
    counts = Counter()
    recorded = ["heroDamageCells" in s for s in data["seats"]]
    require(all(recorded) or not any(recorded), "partial_damage_coverage")
    for seat in data["seats"]:
        if all(recorded):
            damage = seat["heroDamageCells"]
            for key, amount in damage.items():
                x, z = (int(i)*4 + 2 for i in key.split(","))
                require(key == cell(x, z) and math.isfinite(amount) and amount > 0, "invalid_damage_cell")
                counters["damage"][region(x, z)] += amount
                cells["damage"][key] += amount
            require(abs(sum(damage.values()) - seat["heroDamage"]) <= .501, "hero_damage_mismatch")
        for name in ("brushEntries", "brushInsideTicks", "brushHoldTicks", "raidStarts", "raidConfirmations",
                     "raidHits", "raidKills", "wingHits", "aliveTicks"):
            counts[name] += seat[name]
        if seat["hero"] in ("qingluo", "yunsheng"):
            counts["supports"] += 1
            counts["supportFarmTicks"] += seat["directiveTicks"].get("CLEAR_WING_CAMP", 0)
            counts["supportHits"] += seat["wingHits"]
            if all(recorded):
                counts["supportAimTicks"] += seat["campAimTicks"]
        for event in seat["wingEvents"]:
            home = "west_" if seat["faction"] == "guardian" else "east_"
            name = "own" if event["point"].startswith(home) else "enemy"
            counters["receipts"][event["point"]] += 1
            counts[name] += 1
            counts[name + "Lane"] += int(event["outcome"] == "lane")
    return {"areas": dict(counters), "cells": dict(cells), "counts": counts,
            "damageRecorded": all(recorded), "seconds": data["durationSeconds"], "winner": data["winner"]}


def check_geometry(arena):
    def pos(coord):
        return coord["x"], coord["z"]
    require(arena["tempoProfile"]["value"] == "CHERRY_V3"
            and [pos(arena["fountains"][f]["value"]) for f in ("guardian", "destruction")] == BASES
            and pos(arena["camps"]["boss_island_rift_crab"]["position"]["value"]) == CRAB
            and [pos(arena["towers"][f + "/mid/1"]["position"]["value"])
                 for f in ("guardian", "destruction")] == [(-46, 35), (46, -35)], "unknown_layout")


def batch(paths):
    games, excluded = coordination.load(paths, "all")
    require(games and not excluded, f"invalid_batch: {excluded}")
    by_case = {g["case"]: g for g in games}
    require(len(by_case) == len(games), "duplicate_plan")
    for folder in paths:
        snapshot = json.loads((folder / "balance-snapshot.json").read_bytes())
        check_geometry(snapshot["rules"]["battlefield"]["maps"]["3v3"])
        for case in json.loads((folder / "manifest.json").read_bytes())["cases"]:
            name = case["name"]
            game = by_case[name]
            require(game["mapSha256"] and game["condition"][0][0] == "3v3", "expected_imported_arena")
            raw = (folder / "summaries" / (name + ".json")).read_bytes()
            require(hashlib.sha256(raw).hexdigest() == game["sha256"], "summary_changed")
            data = json.loads(raw)
            frames = (folder / "runs" / name / "timeline.jsonl").read_bytes()
            require(hashlib.sha256(frames).hexdigest() == game["timelineSha256"], "timeline_changed")
            game.update(aggregate(data, [json.loads(row) for row in frames.splitlines()]))
    require(len({g["damageRecorded"] for g in games}) == 1, "mixed_damage_coverage")
    return by_case


def compare(before, after):
    require(before.keys() == after.keys(), "unpaired_cases")
    for key, game in before.items():
        other = after[key]
        require(game["matchId"] != other["matchId"] and game["forcedBuilds"] == other["forcedBuilds"],
                "reused_game_or_different_build_policy")
    return {"before": before, "after": after}


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ("before", "after"):
        parser.add_argument("--" + name, type=Path, nargs="+", required=True)
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()
    report = compare(batch(args.before), batch(args.after))
    with args.output.open("x", encoding="utf-8") as output:
        json.dump(report, output, ensure_ascii=False, sort_keys=True)
