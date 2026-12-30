"""Read isolated six-seat runs, requiring one matched set of all eight treatments."""

import argparse
import csv
import hashlib
import json
from collections import Counter, defaultdict
from itertools import product
from math import dist
from pathlib import Path
from statistics import mean, median

if __package__:
    from . import ai_coordination as checks
    from . import ai_regions as reference
else:
    import ai_coordination as checks
    import ai_regions as reference

CELLS = tuple("".join(bits) for bits in product("01", repeat=3))
SUPPORT = {"qingluo", "yunsheng"}


def zone(x, z, new):
    if not new:
        base = reference.region(x, z)
        if base in ("lane", "base", "crab"):
            return base
    else:
        if dist((abs(x - 0.5), z - 0.5), (130, 0)) < 23:
            return "base"
        if dist((max(0, abs(x - 0.5) - 112), z - 0.5), (0, 0)) <= 15:
            return "lane"
        if dist((x - 0.5, z - 0.5), (0, -58)) <= 26:
            return "crab"
    return "north" if z < 0.5 else "south"


def percent(n, d):
    return 100 * n / d if d else None


def trips(samples, hits, combat):
    # A directive can end because of a rescue, not just a failed approach.
    c = Counter()
    for seat, stream in samples.items():
        current = []
        for t, z, job, why in stream:
            if current and (t != current[-1][0] + 10 or job != "CLEAR_WING_CAMP"):
                start, end = current[0][0], current[-1][0]
                if (
                    start >= 700
                    and end + 10 == t
                    and not any("invade" in r[1] for r in current)
                ):
                    c["trips"] += 1
                    touched = any(start - 10 <= v <= end + 10 for v in hits[seat])
                    if not touched:
                        c["no_hit"] += 1
                        c["short"] += end - start + 10 <= 40
                        c["lost_to_line"] += why in ("lane_pressure", "team_regroup")
                        c["ally_hit"] += any(
                            end - 20 <= tick <= end + 100
                            and i != seat
                            and i // 3 == seat // 3
                            for tick, i in combat
                        )
                current = []
            if job == "CLEAR_WING_CAMP":
                current.append((t, why))
    return c


def metrics(data, arena, new):
    count = Counter()
    logged = defaultdict(list)
    segments = defaultdict(Counter)
    details = {}
    cells = defaultdict(Counter)
    seen = set()
    fights = []
    hits = defaultdict(list)
    active = set()
    waves = defaultdict(list)
    cycles = defaultdict(list)
    sites = {}
    for key, camp in arena["camps"].items():
        p = camp["position"]["value"]
        sites[key] = (p["x"] + 0.5, p["z"] + 0.5)
    positions = {}
    for event in data["fieldTrace"]:
        kind, t, *args = event.split(",")
        t = int(t)
        if kind == "pos":
            seat, x, z, job, why, brush = args
            seat = int(seat)
            checks.require(
                0 <= seat < 6 and t % 10 == 0 and (seat, t) not in seen,
                "bad position sample",
            )
            seen.add((seat, t))
            where = zone(float(x), float(z), new)
            logged[seat].append((t, where, job, why))
            if t < 400 or where == "base":
                continue
            stage = "20-300" if t < 6000 else "300-600" if t < 12000 else "600+"
            tile = (int(float(x) // 5), int(float(z) // 5))
            details[seat, t] = stage, tile
            cells[tile]["samples"] += 1
            record = segments[seat, stage]
            record["samples"] += 1
            record[where] += 1
            if where in ("north", "south"):
                record["brush"] += brush != "-"
                record["farm"] += job == "CLEAR_WING_CAMP"
                record["cover"] += job in ("HOLD_MID_LANE", "SCREEN_ALLY")
                record["ambush"] += job == "BRUSH_AMBUSH"
                record["toCrab"] += job == "CONTEST_CRAB"
            positions[seat, t] = where
            count["samples"] += 1
            count[where] += 1
            if where in ("north", "south"):
                count["wing"] += 1
                if job == "CLEAR_WING_CAMP":
                    count["farm"] += 1
                if job == "SCREEN_ALLY":
                    count["screen"] += 1
        elif kind == "fight":
            attacker, victim, x, z, x2, z2, damage = args
            attacker, victim = int(attacker), int(victim)
            place = zone(float(x2), float(z2), new)
            checks.require(
                0 <= attacker < 6 and 0 <= victim < 6 and attacker // 3 != victim // 3,
                "invalid PvP seats",
            )
            count["pvp"] += float(damage)
            if place in ("north", "south"):
                count["wing_pvp"] += float(damage)
                if zone(float(x), float(z), new) == place:
                    count["local_pvp"] += float(damage)
            fights.append((t, victim))
            active.add((attacker, 10 * ((t + 5) // 10)))
        elif kind == "minion":
            side, wave, _, _, paid = args
            waves[side, wave].append(int(paid))
            count["units"] += 1
            count["unpaid"] += int(paid) == 0
        else:
            site, who, _ = args
            who = int(who)
            if site not in sites:
                raise ValueError(site)
            if kind == "spawn":
                checks.require(
                    not cycles[site] or cycles[site][-1]["death"] is not None,
                    "live respawn",
                )
                cycles[site].append(
                    {"born": t, "last": [-999, -999], "death": None, "duel": False}
                )
                continue
            checks.require(
                kind in ("hit", "death")
                and cycles[site]
                and cycles[site][-1]["death"] is None,
                "unexpected camp event",
            )
            life = cycles[site][-1]
            if kind == "death":
                checks.require(life["death"] is None, "duplicate clear")
                life["death"] = t
                if who >= 0 and site.startswith("east_" if who < 3 else "west_"):
                    count["stolen"] += 1
            elif kind == "hit" and who >= 0:
                if "crab" not in site:
                    hits[who].append(t)
                active.add((who, 10 * ((t + 5) // 10)))
                life["last"][who // 3] = t
                if abs(life["last"][0] - life["last"][1]) <= 200:
                    life["duel"] = True
    checks.require(
        len(logged) == 6
        and count["samples"] > 0
        and count["units"] > 0
        and count["pvp"] > 0,
        "missing field observations",
    )
    for key in active:
        where = positions.get(key)
        if where in ("north", "south"):
            stage, tile = details[key]
            segments[key[0], stage][where + "Hit"] += 1
            cells[tile]["active"] += 1
            count["wing_hit"] += 1
            count[where + "_hit"] += 1
    for w in waves.values():
        checks.require(len(w) <= 4, "large wave")
        if len(w) == 4:
            count["packs"] += 1
            count["empty"] += sum(w) == 0
    count.update(trips(logged, hits, fights))
    for seat in data["seats"]:
        if seat["hero"] in SUPPORT:
            count["orders"] += seat["directiveTicks"].get("CLEAR_WING_CAMP", 0)
            count["aim"] += seat["campAimTicks"]
            count["support_revenue"] += len(seat["wingEvents"])
            count["support_gold"] += seat["totalGoldEarned"] - 500
            count["support_sec"] += data["durationSeconds"]
        if seat["wingEvents"]:
            count["with_receipt_" + str(seat["seatIndex"] // 3)] += len(
                seat["wingEvents"]
            )
    count["no_field"] = sum(not count["with_receipt_" + str(i)] for i in (0, 1))
    for site, gens in cycles.items():
        z = zone(*sites[site], new)
        if z in ("north", "south"):
            count["spawns"] += len(gens)
            count["clears"] += sum(x["death"] is not None for x in gens)
            count["duels"] += sum(x["duel"] for x in gens)
    count["seconds"] = data["durationSeconds"]
    count["first"] = data["firstTowerTick"] / 20
    count["deaths"] = sum(h["deaths"] for h in data["seats"])
    count["crabs"] = data["crabKills"]
    count["west"] = int(data["winner"] == "guardian")
    seats = {s["seatIndex"]: s for s in data["seats"]}
    records = [
        {
            "seat": i,
            "hero": seats[i]["hero"],
            "stage": stage,
            **{
                k: q[k]
                for k in (
                    "samples",
                    "lane",
                    "crab",
                    "north",
                    "south",
                    "northHit",
                    "southHit",
                    "farm",
                    "cover",
                    "ambush",
                    "brush",
                    "toCrab",
                )
            },
        }
        for (i, stage), q in sorted(segments.items())
    ]
    return count, cycles, records, cells


def income_while_behind(frames, new):
    result = Counter()
    for f in frames[:-1]:
        if f["elapsedSec"] < 20:
            continue
        towers = Counter(
            b["faction"]
            for b in f["structures"]
            if b["kind"] == "TOWER" and b["hp"] > 0
        )
        for h in f["heroes"]:
            if not h["alive"] or 2 * towers[h["faction"]] >= sum(towers.values()):
                continue
            where = zone(h["x"], h["z"], new)
            if where != "base":
                result["behind"] += 1
                result["behind_wing"] += where in ("north", "south")
                result["behind_farm"] += h["directive"] == "CLEAR_WING_CAMP"
    return result


def summarize(rows):
    c = sum(rows, Counter())
    n = len(rows)

    def pct(k, d="samples"):
        return percent(c[k], c[d])

    return {
        "n": n,
        "time": median(row["seconds"] for row in rows),
        "first": median(row["first"] for row in rows),
        "lane": pct("lane"),
        "crab": pct("crab"),
        "other": pct("wing"),
        "farm": pct("farm"),
        "active": pct("wing_hit"),
        "northHit": pct("north_hit"),
        "southHit": pct("south_hit"),
        "wingDmg": pct("wing_pvp", "pvp"),
        "localDmg": pct("local_pvp", "pvp"),
        "unpaid": pct("unpaid", "units"),
        "lost": pct("empty", "packs"),
        "clear": pct("clears", "spawns"),
        "dispute": pct("duels", "spawns"),
        "steals10": 600 * c["stolen"] / c["seconds"],
        "trips": c["trips"],
        "noHit": pct("no_hit", "trips"),
        "short": pct("short", "trips"),
        "leftNearHurt": pct("ally_hit", "no_hit"),
        "without": c["no_field"],
        "supportOrders": c["orders"],
        "supportAim": c["aim"],
        "supportIncome": 60 * c["support_gold"] / c["support_sec"]
        if c["support_sec"]
        else None,
        "supportPaid": c["support_revenue"],
        "deaths": c["deaths"] / n,
        "bosses": c["crabs"] / n,
        "westWins": c["west"],
        "samples": c["samples"],
        "behindSamples": c["behind"],
        "behindWing": pct("behind_wing", "behind"),
        "behindFarm": pct("behind_farm", "behind"),
        "bothScouts": c["pair"],
        "bothFirstMinute": c["opening_pair"],
        "jade": c["jade"],
        "shortNoHits": c["short"],
        "noHits": c["no_hit"],
        "toLane": c["lost_to_line"],
        "nearHurt": c["ally_hit"],
    }


def load(folder, cell):
    manifest = json.loads((folder / "manifest.json").read_bytes())
    checks.check_batch(folder, manifest)
    (case,) = manifest["cases"]
    checks.require(case["status"] == "passed", "incomplete case")
    game = checks.load_game(folder, manifest, case, "all")
    raw = (folder / "summaries" / (case["name"] + ".json")).read_bytes()
    data = json.loads(raw)
    battle = json.loads((folder / "balance-snapshot.json").read_bytes())["rules"][
        "battlefield"
    ]
    new, eco, policy = (v == "1" for v in cell)
    checks.require(
        bool("isolatedFieldTrial" in battle) == eco == data["trialEconomy"]
        and policy == data["trialRotations"],
        "wrong flags",
    )
    checks.require(hashlib.sha256(raw).hexdigest() == game["sha256"], "summary hash")
    arena = battle["maps"]["3v3"]
    if new:
        checks.require(
            "junction_spring" in arena["camps"]
            and arena["fountains"]["guardian"]["value"]["x"] == -130,
            "wrong junction",
        )
    else:
        reference.check_geometry(arena)
    proof = folder / "execution.txt"
    if not proof.exists():
        proof = folder / "runs" / case["name"] / "game.log"
    log = proof.read_text()
    profile = "junction" if new else "frontline"
    checks.require(
        f"[balance-map] profile=3v3-{profile} mapSha256={game['mapSha256']}" in log
        and f"[field-study] economy={str(eco).lower()} rotations={str(policy).lower()} trace=true"
        in log
        and f"[ai-map] scenario={manifest['scenarioId']} tempo=CHERRY_V3 mapSha256={game['mapSha256']}"
        in log
        and f"round={game['matchId']} players=6 outcome=crystal" in log
        and "BUILD SUCCESSFUL" in log
        and "All 1 required tests passed" in log,
        "missing execution evidence",
    )
    c, cycles, segments, tiles = metrics(data, arena, new)
    trace = folder / "runs" / case["name"] / "timeline.jsonl"
    c.update(
        income_while_behind(
            [json.loads(line) for line in trace.read_bytes().splitlines()], new
        )
    )
    for side in ("west", "east"):
        cleared = [cycles[f"{side}_industry_scout_{i}"][0]["death"] for i in (1, 2)]
        c["pair"] += all(t is not None for t in cleared)
        c["opening_pair"] += all(t is not None and t <= 1200 for t in cleared)
        c["jade"] += cycles[f"{side}_garden_jade_beast"][0]["death"] is not None
    game["targets"] = Counter()
    for h in data["seats"]:
        for name, actions in h["campActivity"].items():
            for key in ("trips", "hits", "receipts"):
                game["targets"][name, key] += actions[key]
    return game, c, cycles, data["rotationChecks"], segments, tiles


def write(path, rows):
    with path.open("w", encoding="utf-8-sig", newline="") as f:
        writer = csv.DictWriter(f, fieldnames=rows[0])
        writer.writeheader()
        for row in rows:
            writer.writerow(
                {k: round(v, 5) if isinstance(v, float) else v for k, v in row.items()}
            )


def analyze(root, out, indices):
    """Input tree is [treatment]/[replicate]/manifest.json plus the recorded files."""
    groups = defaultdict(list)
    comparisons = []
    splits = []
    hits = []
    generations = []
    goals = []
    phases = []
    bins = []
    scenarios = {}
    hashes = {}
    matches = set()
    sources = set()
    for i in indices:
        by = {}
        lineup = None
        for cell in CELLS:
            folder = root / cell / str(i)
            game, c, cycles, decisions, segments, tiles = load(folder, cell)
            phases.extend({"cell": cell, "group": i, **segment} for segment in segments)
            bins.extend(
                {
                    "cell": cell,
                    "group": i,
                    "x": x * 5,
                    "z": z * 5,
                    "samples": n["samples"],
                    "active": n["active"],
                }
                for (x, z), n in sorted(tiles.items())
            )
            checks.require(game["matchId"] not in matches, "duplicate match")
            matches.add(game["matchId"])
            sources.add(game["sourceFingerprint"])
            scenario = scenarios.setdefault(cell[0], game["mapSha256"])
            rules = hashes.setdefault(cell[:2], game["rulesSha256"])
            checks.require(
                scenario == game["mapSha256"] and rules == game["rulesSha256"],
                "mixed treatment",
            )
            if len(by) > 0:
                checks.require(
                    (game["case"], game["builds"], game["forcedBuilds"]) == lineup,
                    "unpaired lineup",
                )
            lineup = (game["case"], game["builds"], game["forcedBuilds"])
            groups[cell].append(c)
            row = summarize([c])
            by[cell] = row
            comparisons.append(
                {
                    "cell": cell,
                    "group": i,
                    "case": game["case"],
                    "match": game["matchId"],
                    **row,
                }
            )
            for label, n in decisions.items():
                goals.append({"cell": cell, "group": i, "label": label, "checks": n})
            for point, records in cycles.items():
                generations.append(
                    {
                        "cell": cell,
                        "group": i,
                        "site": point,
                        "spawns": len(records),
                        "orders": game["targets"][point, "trips"],
                        "hits": game["targets"][point, "hits"],
                        "receipts": game["targets"][point, "receipts"],
                        "first": records[0]["born"] / 20,
                        "clears": sum(r["death"] is not None for r in records),
                        "both": sum(r["duel"] for r in records),
                        "eligible30": sum(
                            r["born"] + 600 <= 20 * c["seconds"] for r in records
                        ),
                        "cleared30": sum(
                            r["born"] + 600 <= 20 * c["seconds"]
                            and r["death"] is not None
                            and r["death"] - r["born"] <= 600
                            for r in records
                        ),
                        "quick": sum(
                            r["death"] is not None and r["death"] - r["born"] <= 600
                            for r in records
                        ),
                    }
                )
        for cell in CELLS:
            if cell[2] == "0":
                later = cell[:2] + "1"
                splits.append(
                    {
                        "group": i,
                        "map": cell[0],
                        "economy": cell[1],
                        **{
                            k: by[later][k] - by[cell][k]
                            for k in (
                                "lane",
                                "other",
                                "active",
                                "wingDmg",
                                "time",
                                "unpaid",
                                "lost",
                                "deaths",
                            )
                        },
                    }
                )
        for mask in range(1, 8):
            levels = [a for a, m in enumerate(f"{mask:03b}") if m == "1"]
            name = " × ".join(("map", "economy", "ai")[j] for j in levels)
            coef = {
                cell: (-1) ** sum(cell[j] == "0" for j in levels)
                / 2 ** (3 - len(levels))
                for cell in CELLS
            }
            hits.append(
                {
                    "group": i,
                    "factor": name,
                    **{
                        k: sum(coef[cell] * by[cell][k] for cell in CELLS)
                        for k in (
                            "lane",
                            "other",
                            "active",
                            "wingDmg",
                            "first",
                            "time",
                            "unpaid",
                            "lost",
                            "deaths",
                        )
                    },
                }
            )
    checks.require(
        len(sources) == 1
        and len(set(scenarios.values())) == 2
        and len(set(hashes.values())) == 4,
        "not one complete factorial",
    )
    out.mkdir(parents=True, exist_ok=True)
    write(out / "cases.csv", comparisons)
    write(out / "policy.csv", splits)
    write(out / "effects.csv", hits)
    write(out / "camps.csv", generations)
    write(out / "decisions.csv", goals)
    write(out / "seats.csv", phases)
    write(out / "tiles.csv", bins)
    totals = [{"cell": cell, **summarize(groups[cell])} for cell in CELLS]
    write(out / "metrics.csv", totals)
    result = []
    for name in dict.fromkeys(r["factor"] for r in hits):
        items = [e for e in hits if e["factor"] == name]
        result.append(
            {
                "factor": name,
                **{
                    k: mean(x[k] for x in items)
                    for k in items[0]
                    if k not in ("group", "factor")
                },
            }
        )
    write(out / "averages.csv", result)
    (out / "conditions.json").write_text(
        json.dumps(
            {
                "hashes": hashes,
                "source": next(iter(sources)),
                "maps": scenarios,
                "blocks": list(indices),
            },
            indent=2,
        )
    )
    return totals


if __name__ == "__main__":
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("input", type=Path)
    cli.add_argument("out", type=Path)
    cli.add_argument("blocks", nargs="+", type=int)
    args = cli.parse_args()
    analyze(args.input, args.out, args.blocks)
