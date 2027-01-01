"""Replay-only camp-life accounting, pressure windows and paired economic checkpoints."""
import argparse
import hashlib
import json
import math
from collections import Counter, defaultdict
from pathlib import Path
from statistics import mean

if __package__:
    from .review import compare, read
else:
    from review import compare, read


def distance(a, b):
    return math.hypot(a["x"] - b["x"], a["z"] - b["z"])


def owner(site):
    if site.startswith(("west_", "w_")):
        return "guardian"
    if site.startswith(("east_", "e_")):
        return "destruction"
    raise ValueError("unclassified fixed site " + site)


def camp_lives(audit, seats):
    lives = defaultdict(list)
    for e in audit["lives"]:
        lives[e["point"]].append(dict(e, home=owner(e["point"]), raids=[]))
    for rows in lives.values():
        for n, life in enumerate(rows):
            if n and life["tick"] <= rows[n - 1]["tick"]:
                raise ValueError("non-monotonic spawn")
            life["respawn"] = n > 0
    for number, s in seats.items():
        for kill in s["wingEvents"]:
            if kill["point"] not in lives:
                raise ValueError("missing spawn")
            life = next(e for e in reversed(lives[kill["point"]]) if e["tick"] <= kill["tick"])
            if "paid" in life:
                raise ValueError("two payouts for one spawn")
            life.update(paid=kill["tick"], killer=number, team=s["faction"], gold=kill["gold"], xp=kill["xp"])
    for hit in audit["hits"]:
        if "point" in hit:
            k = hit["point"]
            if seats[hit["actor"]]["faction"] != owner(k):
                life = next(e for e in reversed(lives[k]) if e["tick"] <= hit["tick"])
                life["raids"].append(hit)
    return [life for site in lives.values() for life in site]


def utilization(lives, side, until):
    counts = Counter()
    for life in lives:
        if life["home"] != side or life["tick"] > until:
            continue
        counts["spawn"] += 1
        if life.get("paid", math.inf) <= until:
            counts["home" if life["team"] == side else "lost"] += 1
            if life["team"] == side:
                counts["gold"] += life["gold"]
                counts["xp"] += life["xp"]
        # Do not count a new monster without the full 45 seconds to take it.
        if life["tick"] + 900 <= until:
            counts["eligible"] += 1
            if life["respawn"]:
                counts["respawnEligible"] += 1
            if life.get("paid", math.inf) <= life["tick"] + 900:
                counts["home45" if life["team"] == side else "lost45"] += 1
                if life["respawn"] and life["team"] == side:
                    counts["respawnHome45"] += 1
        counts["stockTicks"] += min(life.get("paid", until), until) - life["tick"]
    return counts


def episodes(lives, attacker, until):
    """One visit may threaten adjacent camps. Merge attempts separated by <= 8 s."""
    hits = sorted((h["tick"], h["point"]) for life in lives for h in life["raids"]
                  if h["actor"] == attacker and h["tick"] <= until)
    visits = []
    for tick, point in hits:
        if not visits or tick > visits[-1]["last"] + 160:
            visits.append(dict(first=tick, last=tick, sites=[]))
        visit = visits[-1]
        visit["last"] = tick
        if point not in visit["sites"]:
            visit["sites"].append(point)
    return visits


def reactions(lives, audit, attacker, defenders, until, frames):
    marks = {e["point"]: e for e in lives}
    results = []
    for v in episodes(lives, attacker, until):
        start, end = v["first"], min(v["last"] + 80, until)
        # Allow four seconds for a released reaction, not an unrelated chase across the map.
        present, seen, ordered, arrived, preparing = set(), set(), set(), set(), set()
        executed = set()
        for tick in range(start // 20 * 20, end + 1, 20):
            for i in defenders:
                h = frames[tick].get(i)
                if not h or not h["alive"]:
                    continue
                if h["visible"] & (1 << attacker):
                    seen.add(i)
                near = any(distance(marks[k], h) <= 16 for k in v["sites"])
                if near:
                    present.add(i)
                if h.get("site") in v["sites"] and h["job"] == "CAMP":
                    preparing.add(i)
                if h["job"] == "SECURE" and h["focus"] == attacker:
                    ordered.add(i)
                    if h["reason"] in ("defend_camp", "secure_last_hit"):
                        executed.add(i)
                        if near:
                            arrived.add(i)
        fought = set()
        contested = set()
        for h in audit["hits"]:
            if h["actor"] not in defenders or not start <= h["tick"] <= end:
                continue
            if h["victim"] == attacker:
                pos = frames[h["tick"] // 20 * 20].get(attacker)
                if pos and any(distance(pos, marks[k]) <= 25 for k in v["sites"]):
                    fought.add(h["actor"])
            if h.get("point") in v["sites"]:
                contested.add(h["actor"])
        credits = Counter()
        for life in lives:
            if not start <= life.get("paid", math.inf) <= end:
                continue
            if life["killer"] == attacker and life["point"] in v["sites"]:
                group = "stolen"
            elif life["killer"] not in defenders:
                continue
            elif life["point"] in v["sites"]:
                group = "secured"
            else:
                group = "parallel" if life["team"] == life["home"] else "counter"
            credits[group] += 1
            for name in ("gold", "xp"):
                credits[group + "_" + name] += life[name]
        results.append(dict(**v, seen=len(seen), ordered=len(ordered), present=len(present),
                            preparing=len(preparing), executed=len(executed), arrived=len(arrived), fought=len(fought),
                            contested=len(contested), credits=credits))
    return results


def opening_routes(lives, audit, team, members, frames):
    """Find duplicate approaches, separately from successful shared work.

    One pair-second is two seats executing CAMP for this side on nearby
    markers before first spawn. Actual hits can extend past spawn.
    """
    markers = {e["point"]: e for e in lives if e["home"] == team}
    if not markers:
        return []
    opening = min(e["tick"] for e in lives)
    records = []
    active = {}
    for tick in range(0, opening, 20):
        claims = {}
        for i in members:
            h = frames.get(tick, {}).get(i)
            if h and h["alive"] and h["job"] == "CAMP" and h.get("site") in markers:
                claims[i] = h
        pairings = set()
        for i, first in claims.items():
            for k, second in claims.items():
                if i >= k or distance(markers[first["site"]], markers[second["site"]]) > 13:
                    continue
                key = (i, k)
                pairings.add(key)
                if key not in active or distance(markers[active[key]["sites"][0]], markers[first["site"]]) > 13:
                    active[key] = dict(seats=key, start=tick, sites=[first["site"], second["site"]])
                    records.append(active[key])
                active[key]["end"] = tick
        active = {k: v for k, v in active.items() if k in pairings}
    for r in records:
        start, end = r["start"], r["end"]
        r["seconds"] = 1 + (end - start) // 20
        area = {site for site, marker in markers.items()
                if any(distance(marker, markers[key]) <= 13 for key in r["sites"])}
        struck = {e["actor"] for e in audit["hits"] if e.get("point") in area and start <= e["tick"] <= opening + 600}
        r["hitters"] = sorted(struck.intersection(r["seats"]))
        # Count only approaches which shortened the distance by 8 blocks
        # over at least two consecutive samples, without a hit on the pack.
        r["unpaidApproaches"] = []
        for i, site in zip(r["seats"], r["sites"]):
            before = distance(frames[start][i], markers[site])
            after = distance(frames[end][i], markers[site])
            if r["seconds"] >= 2 and before - after >= 8 and i not in struck:
                r["unpaidApproaches"].append(i)
    return records


def pressure_timing(lives, frames, attacker, defenders, until):
    """The data below are retrospective checks, never available to the policy."""
    counts = Counter()
    for life in lives:
        strikes = [e["tick"] for e in life["raids"] if e["actor"] == attacker]
        if not strikes or life.get("killer") != attacker or life["paid"] > until:
            continue
        first = min(strikes)
        counts["stolen"] += 1
        counts["within2s"] += int(life["paid"] - first <= 40)
        counts["within4s"] += int(life["paid"] - first <= 80)
        counts["fresh"] += int(first - life["tick"] <= 600)
        started = arrived = False
        # Only samples strictly before the first strike, never after it.
        for t in range((first - 1) // 20 * 20, max(-1, first - 161), -20):
            for i in defenders:
                h = frames.get(t, {}).get(i)
                if not h or not h["alive"]:
                    continue
                if h["job"] == "CAMP" and h.get("site") == life["point"] or (
                    h["job"] == "SECURE" and h.get("focus") == attacker
                    and h["reason"] in ("defend_camp", "secure_last_hit")
                ):
                    started = True
                    arrived |= distance(h, life) <= 16
        counts["preparing"] += int(started)
        counts["presentEarly"] += int(arrived)
    return counts


def conversion(timeline, team):
    """A team with an income lead can still fail to make structure progress."""
    counts = Counter()
    for start, end in zip(timeline, timeline[1:]):
        if start["elapsedSec"] < 240 or abs(end["elapsedSec"] - start["elapsedSec"] - 10) > .01:
            continue
        lead = sum(h["totalGold"] * (1 if h["faction"] == team else -1) for h in start["heroes"])
        def remaining(frame):
            return sum(s["hp"] for s in frame["structures"] if s["faction"] != team)
        damage = max(0, remaining(start) - remaining(end))
        pushing = any(h["alive"] and h["faction"] == team and h.get("assignment") == "PUSH"
                      for h in start["heroes"])
        for label, include in (("ahead", lead >= 300), ("pushing", pushing)):
            if include:
                counts[label] += 1
                counts[label + "Progress"] += int(damage > 0)
                counts[label + "Damage"] += damage
    return counts


def check_record(manifest, data, digest):
    case, = manifest["cases"]
    if (case["status"] != "passed" or not case.get("matchId") or case["matchId"] != data.get("matchId")
            or digest != case.get("sha256") or data.get("rulesSha256") != case.get("rulesSha256")
            or data.get("sourceId") != manifest.get("sourceId")):
        raise ValueError("mismatched match receipt")
    if "raider" not in manifest or manifest["raider"] != data.get("jungle", {}).get("opponent"):
        raise ValueError("missing or mismatched pressure profile")
    if data["endReason"] != "crystal" or not data["final"] or data["crystalTick"] <= 0:
        raise ValueError("unfinished match")


def summarize(folder):
    f, = folder.glob("summaries/*.json")
    raw = f.read_bytes()
    data = json.loads(raw)
    check_record(read(folder / "manifest.json"), data, hashlib.sha256(raw).hexdigest())
    audit = data["jungle"]
    seats = {s["seatIndex"]: s for s in data["seats"]}
    attacker = next((i for i, s in seats.items() if s["hero"] == audit["opponent"]), None)
    if len(seats) != 6 or audit["opponent"] and attacker is None:
        raise ValueError("invalid lineup")
    frames = defaultdict(dict)
    for h in audit["samples"]:
        if h["seat"] in frames[h["tick"]]:
            raise ValueError("duplicate economic snapshot")
        frames[h["tick"]][h["seat"]] = h
    expected = {attacker} if attacker is not None else set()
    actual = {s["seat"] for s in audit["samples"] if s["reason"].startswith("script_")}
    if actual != expected:
        raise ValueError("the actual independent controller does not match the manifest")
    timeline = [json.loads(line) for line in (folder / "runs" / f.stem / "timeline.jsonl").read_text().splitlines()]
    lives = camp_lives(audit, seats)
    end = data["elapsedTicks"]
    sides = {}
    for team in ("guardian", "destruction"):
        members = [i for i, s in seats.items() if s["faction"] == team]
        economy = {}
        for second in (240, 300, 480, 600, 900, 1200):
            if second * 20 > end:
                continue
            frame = frames[second * 20]
            if len(frame) != 6:
                raise ValueError("missing one second sample")
            row = dict(home=utilization(lives, team, second * 20))
            for name in ("gold", "xp", "level"):
                row[name] = [frame[i][name] for i in members]
                if attacker is not None:
                    row["gap_" + name] = round(frame[attacker][name] - mean(row[name]), 1)
            economy[second] = row
        towers = {}
        for tier in (1, 3):
            key = "outer" if tier == 1 else "inner"
            for state in timeline:
                if state["elapsedSec"] < 10:
                    continue
                hp = next((s["hp"] for s in state["structures"]
                           if s["faction"] == team and s["kind"] == "TOWER" and s["tier"] == tier), 0)
                if hp <= 0:
                    towers[key] = state["elapsedSec"]
                    break
        counters = Counter()
        for i in members:
            counters.update(audit["choices"].get(str(i), {}))
        for h in audit["samples"]:
            if h["seat"] in members and h["alive"] and h["reason"] == "resource_exchange":
                counters["exchangeSeconds"] += 1
        for life in lives:
            if life.get("team") != team or life["home"] == team:
                continue
            # Count each actual payout once. A coincidental kill does not prove
            # a cross-map exchange was ordered or carried out.
            for tick in range(life["paid"] // 20 * 20, max(-1, life["paid"] - 61), -20):
                seat = frames[tick].get(life["killer"], {})
                if seat.get("site") == life["point"] and seat.get("reason") == "resource_exchange":
                    counters["exchangePaid"] += 1
                    counters["exchangeGold"] += life["gold"]
                    break
        sides[team] = dict(opening=opening_routes(lives, audit, team, members, frames),
                           conversion=conversion(timeline, team), economy=economy, towerLossBy=towers, counts=utilization(lives, team, end),
                           reasons=counters, heroes=[seats[i]["hero"] for i in members])
        if attacker is not None and attacker not in members:
            visits = reactions(lives, audit, attacker, members, end, frames)
            summary = Counter()
            for visit in visits:
                summary["visits"] += 1
                summary.update({k: 1 for k in ("ordered", "seen", "present", "preparing", "executed", "arrived",
                                               "fought", "contested") if visit[k]})
                summary["foughtOrContested"] += int(bool(visit["fought"] or visit["contested"]))
                summary["respondedWhenSeen"] += int(bool(visit["seen"] and
                                                          (visit["fought"] or visit["contested"] or visit["executed"])))
                summary.update(visit["credits"])
            sides[team].update(visits=visits, totals=summary,
                               pressure10=pressure_timing(lives, frames, attacker, members, min(end, 12000)))
    return dict(seconds=data["durationSeconds"], winner=data["winner"], opponent=audit["opponent"], sides=sides)


def pair(before, after):
    left, right = (read(p / "manifest.json") for p in (before, after))
    if left["cases"][0]["matchId"] == right["cases"][0]["matchId"]:
        raise ValueError("cannot compare a match to itself")
    if left.get("forcedBuilds") != right.get("forcedBuilds"):
        raise ValueError("different build selection methods")
    compare(before, after)
    old, new = summarize(before), summarize(after)
    if old["opponent"] != new["opponent"]:
        raise ValueError("different opponent scripts")
    return dict(before=old, after=new)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("before", type=Path)
    parser.add_argument("after", type=Path)
    args = parser.parse_args()
    print(json.dumps(pair(args.before, args.after), ensure_ascii=False, indent=2))
