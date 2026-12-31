"""Compare natural paired runs using map geometry and settlement, never the online value model."""
import argparse
import collections
import json
import math
from pathlib import Path

ROOT = Path(__file__).resolve().parents[3]


def read(p):
    return json.loads(p.read_text(encoding="utf8"))


def positions(tempo):
    if tempo == "CLOUDFORGE_V1":
        data = read(ROOT / "maps/cloudforge/contract.json")
    elif tempo == "CHERRY_V3":
        root = ROOT / "maps/cherry-rift-frontline/3v3-frontline/myriad_arenas/3v3"
        data = {f.stem: read(f) for f in root.glob("*.json")}
    else:
        raise ValueError(tempo)
    lane = data["myriad_lane_layout"]
    camps = data["myriad_monster_spawns"]["points"]

    def point(p):
        return p["x"] + .5, p["z"] + .5

    return ([point(p) for p in lane["paths"]["mid"]],
            [point(p) for p in lane["fountains"]],
            next(point(p) for p in camps if p["type"] == "cherry_rift_crab"))


def distance(point, a, b):
    x, z = point
    dx, dz = b[0] - a[0], b[1] - a[1]
    k = ((x - a[0]) * dx + (z - a[1]) * dz) / max(.001, dx * dx + dz * dz)
    k = min(1., max(0., k))
    return math.hypot(x - a[0] - k * dx, z - a[1] - k * dz)


def classify(h, geometry, width):
    path, bases, crab = geometry
    pos = (h["x"], h["z"])
    if min(math.dist(pos, b) for b in bases) < 23:
        return "base"
    if math.dist(pos, crab) <= 18:
        return "pit"
    if min(distance(pos, a, b) for a, b in zip(path, path[1:])) <= width:
        return "lane"
    return "side"


def summarize(folder, width):
    files = list(folder.glob("summaries/*.json"))
    if len(files) != 1:
        raise ValueError(f"expected one run in {folder}")
    summary = read(files[0])
    if not summary["final"] or summary["crystalTick"] <= 0 or summary["endReason"] != "crystal":
        raise ValueError(f"non-crystal ending in {folder}")
    timeline = folder / "runs" / files[0].stem / "timeline.jsonl"
    frames = [json.loads(line) for line in timeline.read_text().splitlines()]
    seats = summary["seats"]
    if len(seats) != 6 or len(frames) < 4 or any(len(f["heroes"]) != 6 for f in frames):
        raise ValueError(f"incomplete six-seat timeline in {folder}")
    geom = positions(summary["tempo"])
    counts = collections.defaultdict(collections.Counter)
    exposed = []
    for prev, nxt in zip(frames, frames[1:]):
        start = prev["elapsedSec"]
        span = nxt["elapsedSec"] - start
        if start < 20 or abs(span - 10) > .01:
            continue
        phase = "0-4" if start < 240 else "4-10" if start < 600 else "10+"
        eligible = [h for h in prev["heroes"] if h["alive"]]
        other = {h["seat"]: h for h in nxt["heroes"]}
        areas = {h["seat"]: classify(h, geom, width) for h in eligible}
        hp = {(s["faction"], s["kind"], s["tier"]): s["hp"] for s in nxt["structures"]}
        damage = collections.Counter()
        for s in prev["structures"]:
            key = s["faction"], s["kind"], s["tier"]
            damage[s["faction"]] += max(0, s["hp"] - hp.get(key, 0))

        def acted(h):
            end = other[h["seat"]]
            return (any(end[k] > h[k] for k in ("dmg", "taken", "heal", "lv"))
                    or end["totalGold"] - h["totalGold"] > 28)

        for key in [phase, "all"]:
            c = counts[key]
            c.update(areas.values())

            for h in eligible:
                if areas[h["seat"]] == "side" and acted(h):
                    c["sideAction"] += 1
                if areas[h["seat"]] != "base" and acted(h):
                    c["active"] += 1
            for side in ("guardian", "destruction"):
                team = [h for h in eligible if h["faction"] == side]
                off = [h for h in team if areas[h["seat"]] == "side"]
                if off:
                    c["withSide"] += 1
                    c["exposedWhileSide"] += int(damage[side] > 0)
                    c["lostHpWhileSide"] += damage[side]
                    if any(h["directive"] == "CLEAR_WING_CAMP" for h in off):
                        c["withFarm"] += 1
                        c["exposedWhileFarm"] += int(damage[side] > 0)
                        c["lostHpWhileFarm"] += damage[side]
                    if key == "all" and damage[side] > 0:
                        farm = [other[h["seat"]] for h in off if h["directive"] == "CLEAR_WING_CAMP"]
                        if any(h["alive"] and (h.get("assignment") == "DEFEND" or h["directive"] == "DEFEND_BASE")
                               for h in farm):
                            c["defendingNext"] += 1
                        exposed.append(dict(second=start, faction=side, lost=damage[side],
                                            off=[(h["hero"], h["directive"]) for h in off],
                                            nextFarmers=[(h["hero"], h["alive"], h.get("assignment"), h["directive"])
                                                         for h in farm]))
                if len(team) != 3:
                    continue
                c["threeAlive"] += 1
                region = areas[team[0]["seat"]]
                if region not in {"lane", "pit"} or any(areas[h["seat"]] != region for h in team):
                    continue
                c["threeTogether"] += 1
                if all(math.hypot(x["x"] - y["x"], x["z"] - y["z"]) <= 24 for x in team for y in team):
                    c["cluster24"] += 1
                if any(not acted(h) and other[h["seat"]]["alive"] for h in team):
                    c["quietMember"] += 1
                # Conservative diagnostic only. This cannot distinguish necessary zoning from wasted time.
                if prev["structures"] != nxt["structures"]:
                    continue
                if any(math.hypot(h["x"] - e["x"], h["z"] - e["z"]) <= 24
                       for h in team for e in eligible if e["faction"] != side):
                    continue
                if all(other[h["seat"]]["alive"] and not acted(h) for h in team):
                    c["quietTogether"] += 1
    events = [e for s in seats for e in s["wingEvents"]]
    minutes = summary["durationSeconds"] / 60
    # These estimates can be audited against actual value receipts. Never pass them to the game.
    for e in events:
        sec = e["tick"] / 20
        for k in ["all", "0-4" if sec < 240 else "4-10" if sec < 600 else "10+"]:
            counts[k]["campReceipts"] += 1
            counts[k]["campGold"] += e["gold"]
            if e["outcome"] == "lane":
                counts[k]["laneReturns"] += 1
                counts[k]["ticksToLane"] += e["outcomeTick"] - e["tick"]
    return dict(tempo=summary["tempo"], scenario=summary["scenarioId"], rules=summary["rulesSha256"], seed=summary["seed"], source=summary["sourceId"],
                roster=[(s["hero"], s["faction"], s["difficulty"], s["assistPercent"], s["buildName"]) for s in seats],
                seconds=summary["durationSeconds"], winner=summary["winner"], tower=summary["firstTowerTick"],
                crab=summary["crabKills"], camps=len(events), campsPer10=round(len(events)*10/minutes, 2),
                uniqueSites=len(set(e["point"] for e in events)),
                campGold=sum(s["wingGold"] for s in seats), returnToLane=sum(e["outcome"] == "lane" for e in events),
                unproductiveTicks=sum(s["stationaryNoCombatTicks"] for s in seats),
                aliveTicks=sum(s["aliveTicks"] for s in seats),
                raidKills=sum(s["raidKills"] for s in seats), xp=sum(s["wingXp"] for s in seats),
                supplyTicks=sum(s["directiveTicks"].get("TAKE_SUPPLY", 0) for s in seats),
                macros=sum(s["macroEvaluations"] for s in seats),
                deferred=sum(s["deferredMacros"] for s in seats),
                p95=summary["matchAiPerf"]["p95Ms"],
                exposure=exposed, phases=dict(counts))


def compare(before, after, width=12):
    base, candidate = (summarize(d, width) for d in (before, after))
    for k in ("tempo", "scenario", "rules", "seed", "roster"):
        if base[k] != candidate[k]:
            raise ValueError("pair mismatch " + k)
    if read(before / "manifest.json")["mapSha256"] != read(after / "manifest.json")["mapSha256"]:
        raise ValueError("different map fingerprints")
    return {"before": base, "after": candidate}


if __name__ == "__main__":
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("before", type=Path)
    cli.add_argument("after", type=Path)
    cli.add_argument("--width", type=int, choices=(8, 12, 16), default=12)
    args = cli.parse_args()
    print(json.dumps(compare(args.before, args.after, args.width), ensure_ascii=False, indent=2))
