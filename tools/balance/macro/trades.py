"""Postgame diagnostics for high-threat contact, successive losses and recovery. Never online inputs."""
import argparse
import json
import math
from collections import Counter
from pathlib import Path

if __package__:
    from .review import compare, read
else:
    from review import compare, read


def close(a, b, reach):
    return math.hypot(a["x"] - b["x"], a["z"] - b["z"]) <= reach


def threatens(enemy, hero):
    lead = enemy["k"] - enemy["d"]
    gap = enemy["lv"] - hero["lv"]
    return gap >= 2 or lead >= 4 and gap >= -1 or lead >= 2 and gap >= 1


def windows(frames, side):
    result = Counter()
    last_victims = set()
    for start, end in zip(frames, frames[1:]):
        if start["elapsedSec"] < 20 or abs(end["elapsedSec"] - start["elapsedSec"] - 10) > .01:
            last_victims.clear()
            continue
        team = [h for h in start["heroes"] if h["faction"] == side]
        enemies = [h for h in start["heroes"] if h["faction"] != side and h["alive"]]
        later = {h["seat"]: h for h in end["heroes"]}
        victims = set()
        retaliation = False
        for h in team:
            after = later[h["seat"]]
            if after["k"] > h["k"]:
                retaliation = True
            died = after["d"] > h["d"]
            if died:
                victims.add(h["seat"])
            if not h["alive"]:
                continue
            result["alive"] += 1
            if any(e["lv"] >= h["lv"] + 2 for e in enemies):
                result["behind"] += 1
                result["incomeBehind"] += after["totalGold"] - h["totalGold"]
                result["lossBehind"] += int(died)
            threats = [e for e in enemies if close(h, e, 16) and threatens(e, h)]
            if not threats:
                continue
            result["nearLeader"] += 1
            result["lossNearLeader"] += int(died)
            target = min(threats, key=lambda e: math.hypot(e["x"] - h["x"], e["z"] - h["z"]))
            if any(m["seat"] != h["seat"] and m["alive"] and close(m, target, 16) for m in team):
                continue
            result["alone"] += 1
            result["lossAlone"] += int(died)
        # Two different allies die in adjacent intervals with no kill in either one.
        # Count only the latter interval. This is not attribution to a particular killer.
        if not retaliation and last_victims and any(v not in last_victims for v in victims):
            result["successive"] += 1
        last_victims = set() if retaliation else victims
    return result


def audit(folder):
    file, = folder.glob("summaries/*.json")
    summary = read(file)
    timeline = folder / "runs" / file.stem / "timeline.jsonl"
    frames = [json.loads(line) for line in timeline.read_text().splitlines()]
    results = {}
    for team in ("guardian", "destruction"):
        seats = [s for s in summary["seats"] if s["faction"] == team]
        figures = windows(frames, team)
        for field in ("kills", "deaths", "assists", "heroDamage", "wingGold"):
            figures[field] = sum(s[field] for s in seats)
        figures.update(games=1, seconds=summary["durationSeconds"], wins=int(summary["winner"] == team))
        results[team] = dict(difficulties=[s["difficulty"] for s in seats], counts=figures)
    return results


def paired(root, before, after, keys):
    games = {}
    total = {before: Counter(), after: Counter()}
    for key in keys:
        folders = {v: root / (v + "-" + key) for v in total}
        compare(folders[before], folders[after])
        games[key] = {}
        for v, folder in folders.items():
            report = audit(folder)
            games[key][v] = report
            for row in report.values():
                if row["difficulties"] == ["hard"] * 3:
                    total[v].update(row["counts"])
    return dict(games=games, allHardTeams=total)


if __name__ == "__main__":
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("folder", type=Path)
    cli.add_argument("--before", default="before")
    cli.add_argument("--after", default="after")
    cli.add_argument("--keys", nargs="+", default=["ch", "cf", "ch2", "cf2"])
    args = cli.parse_args()
    print(json.dumps(paired(args.folder, args.before, args.after, args.keys), indent=2))
