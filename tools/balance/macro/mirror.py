"""Score paired uniform-seat trials separately from natural matches."""
import argparse
import hashlib
import json
from collections import defaultdict
from pathlib import Path
from statistics import mean
from xml.etree import ElementTree as ET

if __package__:
    from . import jungle
else:
    import jungle


def require(condition, message):
    if not condition:
        raise ValueError(message)


def trial(folder):
    meta = jungle.read(folder / "mirror.json")
    for name in ("summary.json", "timeline.jsonl", "report.xml", "balance-snapshot.json"):
        expected = meta["snapshot"]["sha256"] if name == "balance-snapshot.json" else meta["hashes"][name]
        require(hashlib.sha256((folder / name).read_bytes()).hexdigest() == expected, "changed " + name)
    test, = ET.parse(folder / "report.xml").findall(".//testcase")
    require(not list(test) and test.get("name") == "myriad:ai_full_match", "missing mirror pass")
    end = meta.get("seconds", 600) * 20
    level = meta.get("level", 8)
    require((end, level) in [(1400, 1), (12000, 8)], "invalid observation window")
    data = jungle.read(folder / "summary.json")
    require(data["endReason"] == "mirror_window" and not data["winner"] and data["elapsedTicks"] == end + 1
            and data["sourceId"] == meta["source"] and data["matchId"] == meta["matchId"]
            and data["rulesSha256"] == meta["snapshot"]["rulesSha256"] and data["seed"] == meta["seed"]
            and data["scenarioId"] == meta["scenarioId"], "inconsistent mirror trial")
    require(data["jungle"].get("opponent") == (meta["role"] if meta["raiderSeat"] >= 0 else ""),
            "wrong independent controller")
    seats = {s["seatIndex"]: s for s in data["seats"]}
    require(set(seats) == set(range(6)) and len(data["seats"]) == 6
            and all(s["hero"] == meta["role"] and s["level"] == level and s["buildName"] == meta["build"]
                    and s["difficulty"] == meta["tier"] and not s["attributesBought"] and not s["suppliesBought"]
                    and set(s["assistPercent"].values()) == {100}
                    for s in seats.values()), "asymmetric lineup")
    audit = data["jungle"]
    raider = meta["raiderSeat"]
    scripted = {s["seat"] for s in audit["samples"] if s["reason"].startswith("script_")}
    require(scripted == (set() if raider == -1 else {raider}), "wrong raider seat")
    frames = defaultdict(dict)
    for h in audit["samples"]:
        frame = frames[h["tick"]]
        require(h["level"] == level and h["seat"] not in frame, "level change or duplicate sample")
        frame[h["seat"]] = h
    require(all(len(frames[t]) == 6 for t in range(0, end + 1, 20)), "incomplete economy window")
    lives = jungle.camp_lives(audit, seats)
    timeline = [json.loads(line) for line in (folder / "timeline.jsonl").read_text().splitlines()]
    sides = {}
    for team in ("guardian", "destruction"):
        members = [i for i in seats if seats[i]["faction"] == team]
        require(len(members) == 3, "unbalanced sides")
        row = dict(home=jungle.utilization(lives, team, end),
                   opening=jungle.opening_routes(lives, audit, team, members, frames),
                   conversion=jungle.conversion(timeline, team),
                   deaths=sum(seats[i]["deaths"] for i in members))
        for name in ("gold", "xp"):
            # Subtract the identical opening purse and the XP implicit in the initial level.
            row[name] = sum(frames[end][i][name] - frames[0][i][name] for i in members)
            if raider >= 0 and raider not in members:
                row["gap_" + name] = round(frames[end][raider][name]
                                           - mean(frames[end][i][name] for i in members), 1)
        if raider >= 0 and raider not in members:
            row["visits"] = jungle.reactions(lives, audit, raider, members, end, frames)
        sides[team] = row
    return dict(metadata=meta, sides=sides)


def signature(meta):
    # Map iteration order can change across GameTest JVMs.
    stats, ranks = meta["equality"].split(" attributes=", 1)[1].split(" skills=", 1)
    return json.loads(stats), sorted(ranks.strip("{}").split(", "))


def validate_pair(left, right):
    require(left["matchId"] != right["matchId"], "duplicate game")
    require((left.get("seconds", 600), left.get("level", 8)) ==
            (right.get("seconds", 600), right.get("level", 8)), "different observation windows")
    for key in ("mapSha256", "scenarioId", "seed", "role", "build", "tier", "raiderSeat"):
        require(left[key] == right[key], "mismatch in " + key)
    require(signature(left) == signature(right), "different opening attributes or skill ranks")
    require(left["snapshot"]["rulesSha256"] == right["snapshot"]["rulesSha256"], "different rules")


def pair(before, after):
    a, b = trial(before), trial(after)
    validate_pair(a["metadata"], b["metadata"])
    return dict(before=a, after=b)


if __name__ == "__main__":
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("before", type=Path)
    cli.add_argument("after", type=Path)
    args = cli.parse_args()
    print(json.dumps(pair(args.before, args.after), ensure_ascii=False, indent=2))
