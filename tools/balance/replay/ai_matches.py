"""Describe completed six-AI matches and compare like-for-like fixture conditions.

Only Python's standard library is required. See AI_MATCHES.md for denominators and exclusions.
"""
import argparse
from collections import Counter, defaultdict
import glob
import hashlib
import json
import math
from pathlib import Path
import re
from statistics import fmean, median
from statistics import NormalDist

SIDES = ("guardian", "destruction")
TIERS = ("easy", "normal", "hard")
HERO_NAMES = dict(chixiao="赤霄", fenjue="焚诀", hanze="寒泽", luoxia="落霞", qingluo="青萝", tianxing="天刑",
                  rivet="铆钉", keheng="刻衡", yunsheng="云笙", cendu="岑渡", yike="伊珂", lingyuan="凌渊",
                  yingxiao="夜影", sulan="素岚", xuanchen="墨尘", shuo="朔", yinzhe="殷蛰", qinuo="奇诺",
                  jie="界", huzuo="胡作、胡为")
NAMES = dict(HERO_NAMES, guardian="守护", destruction="毁灭", easy="简单", normal="普通", hard="困难")
LEGACY_ASSIST = {"damage": 100, "tank": 100, "income": 100}
ASSIST = {**LEGACY_ASSIST, "xp": 100}
RESULT = re.compile(r'\[ai-full\] winner="?(guardian|destruction)"? crystal=(\d+) report=([^\r\n]+)')
CONDITIONS = ("arenaId", "scenarioId", "tempo", "seed")
SOURCES = ("sourceId", "sourceSha", "rulesSha256")
# AiFullMatchChecks.HEROES order. Each pair follows AiProgressionManager.buildFor(false/true).
HERO_BUILDS = {
    "chixiao": ("chixiao_parry_tank", "chixiao_reaper"),
    "hanze": ("hanze_freeze_cc", "hanze_lance_bastion"),
    "qingluo": ("qingluo_ward_spring", "qingluo_silk_borrowed_life"),
    "fenjue": ("fenjue_cage_sea", "fenjue_burst_armor"),
    "luoxia": ("luoxia_chase_feathers", "luoxia_steady_last_sun"),
    "tianxing": ("tianxing_ward_nine_heavens", "tianxing_resonance_verdict"),
}


def require(ok, reason):
    if not ok:
        raise ValueError(reason)


def number(value):
    return type(value) in (float, int) and math.isfinite(value) and value >= 0


def validate(data, assume_default_assist=False, *, budget_profile=None):
    """Return True iff the old format needed an explicit assumption on all six seats."""
    require(isinstance(data, dict), "invalid_object")
    if budget_profile is None:
        require("budgetProfile" not in data, "synthetic_budget_experiment")
    else:
        require(data.get("budgetProfile") == budget_profile, "mismatched_budget_profile")
    require(data.get("final") is True and data.get("endReason") == "crystal", "not_crystal_finish")
    require(data.get("winner") in SIDES, "invalid_winner")
    require(isinstance(data.get("matchId"), str) and data["matchId"].strip(), "missing_match_id")
    require(isinstance(data.get("tempo"), str) and data["tempo"].strip(), "missing_tempo")
    for k in (*SOURCES, "arenaId", "scenarioId"):
        require(data.get(k) is None or isinstance(data[k], str) and data[k].strip(), "invalid_" + k)
    require(data.get("seed") is None or type(data["seed"]) is int, "invalid_seed")
    ticks = data.get("elapsedTicks")
    require(all(type(data.get(k)) is int for k in ("elapsedTicks", "firstTowerTick", "crystalTick"))
            and 0 < data["firstTowerTick"] < data["crystalTick"] == ticks
            and number(data.get("durationSeconds")) and abs(data["durationSeconds"] * 20 - ticks) < .01,
            "inconsistent_match_clock")
    seats = data.get("seats")
    require(isinstance(seats, list) and len(seats) == 6 and all(isinstance(s, dict) for s in seats),
            "not_six_ai_seats")
    require(all(type(s.get("seatIndex")) is int and s.get("faction") in SIDES and s.get("difficulty") in TIERS
                and s.get("type", "AI") == "AI" and isinstance(s.get("hero"), str)
                and re.fullmatch("[a-z][a-z0-9_]*", s["hero"]) for s in seats), "invalid_seat")
    require({s["seatIndex"] for s in seats} == set(range(6)) and len({s["hero"] for s in seats}) == 6
            and sum(s["faction"] == SIDES[0] for s in seats) == 3, "invalid_roster")
    actual = {s["hero"]: s.get("buildName") for s in seats}
    options = HERO_BUILDS
    if "buildOptions" in data:
        # The running JVM exports [hero, A, B] in draft order. Numeric archives retain their fixed order.
        rows = data["buildOptions"]
        require(isinstance(rows, list) and len(rows) == 6
                and all(isinstance(row, list) and len(row) == 3 and row[1] != row[2]
                        and all(isinstance(v, str) and v.strip() for v in row) for row in rows),
                "invalid_build_options")
        options = {hero: (a, b) for hero, a, b in rows}
        # Contextual picks keep the attribute template plus the actual passive/E/R suffix.
        # Forced A/B comparisons below still require an exact template match.
        require(options.keys() == actual.keys() and all(
            actual[h] in pair or isinstance(actual[h], str) and actual[h][:-4] in pair
            and re.fullmatch(r"_[AB]{3}", actual[h][-4:]) for h, pair in options.items()),
            "mismatched_build_options")
    if "forcedBuilds" in data:
        code = data["forcedBuilds"]
        require(isinstance(code, str) and re.fullmatch("[AB]{6}", code), "invalid_forced_builds")
        require(all(actual.get(hero) == names[flag == "B"] for (hero, names), flag in zip(options.items(), code)),
                "mismatched_forced_builds")
    assumed = all("assistPercent" not in s for s in seats)
    if assumed:
        require(assume_default_assist, "unverified_assist")
    else:
        # XP used to share the income multiplier. Never mix schemas within a single match.
        require(any(all(s.get("assistPercent") == expected for s in seats)
                    for expected in (ASSIST, LEGACY_ASSIST)), "assisted_or_partial_assist")
    for s in seats:
        require(s.get("buildName") is None or isinstance(s.get("buildName"), str), "invalid_build")
        require(type(s.get("level")) is int and 1 <= s["level"] <= 20 and number(s.get("totalGoldEarned")),
                "invalid_progression")
        # The final tick can be recorded before or after the server dispatches the summary.
        require(all(type(s.get(k)) is int and s[k] >= 0 for k in ("aliveTicks", "deadTicks"))
                and s["aliveTicks"] > 0 and abs(s["aliveTicks"] + s["deadTicks"] - ticks) <= 1,
                "incomplete_seat_clock")
    return assumed


def legacy_context(path, data, fixture):
    """Only use the neighboring GameTest log. Never read a path embedded in an input file."""
    text = path.with_suffix(".log").read_text(encoding="utf-8")
    seeds = re.findall(r"\[ai-full\] seed=(-?\d+)\b", text)
    results = RESULT.findall(text)
    require(len(seeds) == len(results) == 1 and "BUILD SUCCESSFUL" in text, "missing_fixture_result")
    winner, tick, report = results[0]
    require(winner == data["winner"] and int(tick) == data["crystalTick"]
            and report.strip().endswith("-" + data["matchId"][:8] + "-summary.json"), "fixture_log_mismatch")
    return dict(arenaId=fixture[0], scenarioId=fixture[1], seed=int(seeds[0]))


def seat_metrics(seat, duration):
    """Normalize each seat before grouping, preserving unavailable metrics as null."""
    def get(k):
        v = seat.get(k)
        return v if number(v) else None

    def rate(value, denominator, scale=1):
        return value * scale / denominator if value is not None and denominator else None

    def accepted(action):
        ok, no = seat.get(action + "Accepted"), seat.get(action + "Rejected")
        if action == "skill":
            ok, no = (sum(a) if isinstance(a, list) and len(a) == 4 and all(map(number, a)) else None
                      for a in (ok, no))
        total = ok + no if number(ok) and number(no) else None
        return {action + "PerMin": rate(ok, duration, 60) if number(ok) else None,
                action + "RejectedPct": rate(no, total, 100) if total else None}

    alive = seat["aliveTicks"]
    combat, returned, idle = (get(k) for k in ("lowMotionCombatTicks", "lowMotionReturnTicks", "stationaryNoCombatTicks"))
    longest = get("longestStationaryNoCombatTicks")
    if None in (combat, returned, idle) or combat + returned + idle != get("lowMotionAliveTicks"):
        combat = returned = idle = longest = None
    elif longest is not None and longest > idle:
        longest = None
    stances = seat.get("stanceTicks")
    retreat = stances.get("RETREAT", 0) if isinstance(stances, dict) and stances else None
    stuck = (get("stuckStage2Ticks") + get("stuckStage3Ticks")
             if get("stuckStage2Ticks") is not None and get("stuckStage3Ticks") is not None else None)
    return {
        **{k: get(k) for k in ("level", "totalGoldEarned", "gold", "attributesBought", "kills",
                               "deaths", "assists", "observationAgeTicks", "recallCompleted")},
        **{k + "PerMin": rate(get(k), duration, 60)
           for k in ("heroDamage", "damageTaken", "healingReceived", "totalGoldEarned", "deaths", "distanceTraveled")},
        **accepted("basic"), **accepted("skill"),
        "deadPct": rate(seat["deadTicks"], alive + seat["deadTicks"], 100),
        "retreatPct": rate(retreat, alive, 100) if number(retreat) else None,
        "fountainPct": rate(get("inFountainTicks"), alive, 100),
        "lowMotionPct": rate(get("lowMotionAliveTicks"), alive, 100),
        "lowMotionCombatPct": rate(combat, alive, 100),
        "lowMotionReturnPct": rate(returned, alive, 100),
        "stationaryNoCombatPct": rate(idle, alive, 100),
        "longestStationaryNoCombatSeconds": rate(longest, 20),
        "stuckPct": rate(stuck, alive, 100),
        "stanceChangesPerAliveMin": rate(get("stanceTransitions"), alive, 1200),
        "rapidReversalsPerAliveMin": rate(get("rapidStanceReversals"), alive, 1200),
        "switchesPerFocusMin": rate(get("targetSwitches"), get("visibleFocusTicks"), 1200),
    }


def means(rows):
    return {k: fmean(valid) if (valid := [row[k] for row in rows if row[k] is not None]) else None
            for k in rows[0]} if rows else {}


def longest_quiet(seats):
    values = [s["metrics"]["longestStationaryNoCombatSeconds"] for s in seats]
    return max((v for v in values if v is not None), default=None)


def summary(rows):
    """One numeric vector per game, or per matched condition. Report the actual denominator."""
    out = {}
    if rows:
        for key in rows[0]:
            values = [r[key] for r in rows if r[key] is not None]
            out[key] = {"n": len(values), "mean": fmean(values) if values else None,
                        "median": median(values) if values else None}
    return out


def wins(flags):
    """Wilson score interval with one binary result per game (or per non-tied comparison)."""
    n, count = len(flags), sum(flags)
    if not n:
        return {"n": 0, "wins": 0, "rate": None, "wilson95": None}
    z = NormalDist().inv_cdf(.975)
    center = (count + z * z / 2) / (n + z * z)
    margin = z * math.sqrt(count * (1 - count / n) + z * z / 4) / (n + z * z)
    return {"n": n, "wins": count, "rate": count / n,
            "wilson95": [0 if count == 0 else center - margin, 1 if count == n else center + margin]}


def build_profile(data):
    """Keep pair keys independent of which team was listed first or which side it played."""
    profile = {"forcedBuilds": data["forcedBuilds"]} if "forcedBuilds" in data else {}
    if "buildOptions" in data:
        options = {h: (a, b) for h, a, b in data["buildOptions"]}
        order = HERO_BUILDS if options.keys() == HERO_BUILDS.keys() else sorted(options)
        profile["buildOptions"] = {h: options[h] for h in order}
        if "forcedBuilds" in data:
            flags = dict(zip(options, data["forcedBuilds"]))
            profile["forcedBuilds"] = "".join(flags[h] for h in order)
    return profile


def seat_actions(seat):
    def count(n):
        return type(n) is int and n >= 0

    def slots(key):
        values = seat.get(key)
        return values if isinstance(values, list) and len(values) == 4 and all(map(count, values)) else None

    directives = seat.get("directiveTicks")
    return {"basicAccepted": seat.get("basicAccepted") if count(seat.get("basicAccepted")) else None,
            "skillAccepted": slots("skillAccepted"), "skillRejected": slots("skillRejected"),
            "directiveTicks": directives if isinstance(directives, dict) and all(map(count, directives.values())) else None}


def match(path, raw, assumed, data, legacy):
    seats = [{"index": s["seatIndex"], "hero": s["hero"], "side": s["faction"], "tier": s["difficulty"],
              "build": s.get("buildName"), "stationaryStances": s.get("stationaryStances"),
              **seat_actions(s), "metrics": seat_metrics(s, data["durationSeconds"])}
             for s in sorted(data["seats"], key=lambda r: r["seatIndex"])]
    perf = data.get("matchAiPerf")
    if not isinstance(perf, dict) or not number(perf.get("samples")) or abs(perf["samples"] - data["elapsedTicks"]) > 1:
        perf = {}
    metrics = {"durationSeconds": data["durationSeconds"], "firstTowerSeconds": data["firstTowerTick"] / 20,
               "crabKills": data.get("crabKills") if number(data.get("crabKills")) else None,
               **{k: perf[k] if number(perf.get(k)) else None for k in ("p95Ms", "p99Ms", "maxMs")},
               **means([s["metrics"] for s in seats])}
    return {"matchId": data["matchId"], "file": path.name, "sha256": hashlib.sha256(raw).hexdigest(),
            **build_profile(data),
            **{k: data.get(k) for k in (*CONDITIONS, *SOURCES)}, "legacyFixture": legacy,
            "assumedAssist": assumed, "winner": data["winner"], "seats": seats, "metrics": metrics}


def load(patterns, assume, fixture, expected=None):
    paths, rejected = [], []
    for pattern in patterns:
        hits = sorted(glob.glob(str(pattern), recursive=True)) if not Path(pattern).is_file() else [str(pattern)]
        if not hits:
            rejected.append({"file": Path(pattern).name, "reason": "no_match"})
        paths.extend(map(Path, hits))
    groups = defaultdict(list)
    for path in paths:
        try:
            raw = path.read_bytes()
            data = json.loads(raw)
            assumed = validate(data, assume)
            if expected and data.get("rulesSha256"):
                require(data["rulesSha256"] == expected, "rules_mismatch")
            legacy = fixture is not None and all(data.get(k) is None for k in ("arenaId", "scenarioId", "seed"))
            if legacy:
                data.update(legacy_context(path, data, fixture))
            m = match(path, raw, assumed, data, legacy)
            # Ignore display names, log locations and irrelevant JSON whitespace when deduplicating.
            grouped = {k: v for k, v in m.items() if k not in ("file", "sha256")}
            groups[m["matchId"]].append((m, grouped))
        except (OSError, UnicodeError, json.JSONDecodeError, TypeError, OverflowError, RecursionError):
            rejected.append({"file": path.name, "reason": "unreadable_input_or_log"})
        except ValueError as error:
            rejected.append({"file": path.name, "reason": str(error)})
    matches = []
    for group in groups.values():
        conflict = any(view != group[0][1] for _, view in group[1:])
        if not conflict:
            matches.append(group[0][0])
        for m, _ in group[0 if conflict else 1:]:
            rejected.append({"file": m["file"], "reason": "conflicting_match_id" if conflict else "duplicate"})
    return sorted(matches, key=lambda m: m["matchId"]), rejected


def bucket(items, key):
    grouped = defaultdict(list)
    for item in items:
        grouped[key(item)].append(item)
    return grouped


def sides(m, tiers=True):
    return tuple(tuple((s["hero"], s["tier"]) if tiers else s["hero"] for s in m["seats"] if s["side"] == side)
                 for side in SIDES)


def complete(m):
    return all(m[k] not in (None, "", "unknown") for k in CONDITIONS)


def context(m):
    return tuple(m[k] for k in CONDITIONS)


def condition(m):
    return context(m), tuple((s["index"], s["side"], s["hero"], s["tier"]) for s in m["seats"])


def crossed(matches, mode):
    """Within one version change one axis at a time, matching seed and all other conditions."""
    blocks = defaultdict(lambda: defaultdict(list))
    for m in matches:
        if not complete(m):
            continue
        source = tuple(m[k] for k in SOURCES), m.get("forcedBuilds")
        if mode == "difficulty":
            tier = [set(t for _, t in team) for team in sides(m)]
            if any(len(t) != 1 for t in tier) or tier[0] == tier[1]:
                continue
            pair = tuple(sorted(tier[0] | tier[1], key=TIERS.index))
            teams = tuple((s["index"], s["side"], s["hero"]) for s in m["seats"])
            blocks[source, context(m), teams, pair][pair[1] in tier[0]].append(m)
        else:
            teams = sides(m)
            order = tuple(sorted(teams))
            blocks[source, context(m), order, ()][teams == order].append(m)
    rows = []
    for (_, _, _, pair), group in blocks.items():
        if len(group) != 2:
            continue
        # Each orientation gets equal weight even if one has extra trials.
        orientation = [fmean(m["winner"] == SIDES[0] for m in group[b]) for b in (True, False)]
        result = {"ids": [[m["matchId"] for m in group[b]] for b in (True, False)],
                  "forcedBuilds": group[True][0].get("forcedBuilds"),
                  **{k: group[True][0][k] for k in (*CONDITIONS, *SOURCES)}}
        if mode == "difficulty":
            # Both sides change tier at once. Compare the same heroes on the same sides,
            # first averaging repeated runs within each orientation.
            def exposure(tier):
                return means([means([means([s["metrics"] for s in m["seats"] if s["tier"] == tier])
                                     for m in games]) for games in group.values()])
            result.update(low=pair[0], high=pair[1], highWinRate=(1 + orientation[0] - orientation[1]) / 2,
                          highMinusLow=difference(exposure(pair[1]), exposure(pair[0])))
        else:
            result.update(guardianWinRate=fmean(orientation),
                          firstLineupWinRate=(1 + orientation[0] - orientation[1]) / 2)
        rows.append(result)
    return rows


def crossover_effects(rows):
    result = []
    for (arena, scenario, tempo, low, high, builds), cells in bucket(
            rows, lambda r: (*context(r)[:3], r["low"], r["high"], r.get("forcedBuilds"))).items():
        # Ties include conditions in which one lineup won both orientations.
        effects = [r["highWinRate"] - .5 for r in cells]
        decided = [d > 0 for d in effects if not math.isclose(d, 0, abs_tol=1e-12)]
        result.append({"arenaId": arena, "scenarioId": scenario, "tempo": tempo, "low": low, "high": high,
                       "forcedBuilds": builds,
                       "conditions": len(cells), "tied": len(cells) - len(decided),
                       "positiveAmongDecided": wins(decided), "highWinRate": .5 + fmean(effects),
                       "highMinusLow": summary([r["highMinusLow"] for r in cells])})
    return result


def strata(matches, kind):
    grouped = defaultdict(list)
    for m in matches:
        groups = bucket(m["seats"], lambda s: (s["hero"], s["tier"]) if kind == "hero" else (s["tier"],))
        for key, seats in groups.items():
            grouped[key].append((m, seats))
    rows = []
    for key, cells in sorted(grouped.items()):
        # A tier represented on both sides has no binary win/loss outcome.
        outcomes = [ss[0]["side"] == m["winner"] for m, ss in cells
                    if kind == "hero" or len(ss) == 3 and len({s["side"] for s in ss}) == 1
                    and len({s["tier"] for s in m["seats"]}) == 2]
        rows.append({"difficulty": key[-1], **({"hero": key[0]} if kind == "hero" else {}),
                     "games": len(cells), "win": wins(outcomes),
                     "longestQuietSeconds": longest_quiet(s for _, seats in cells for s in seats),
                     "lineupCount": len({tuple(sorted(s["hero"] for s in m["seats"] if s["side"] == ss[0]["side"]))
                                         for m, ss in cells}) if kind == "hero" else None,
                     "metrics": summary([means([s["metrics"] for s in ss]) for m, ss in cells])})
    return rows


def build_contrasts(matches):
    """Compare A/B packages of one hero without changing the other five or the RNG seed."""
    blocks = defaultdict(lambda: [[], []])
    for m in matches:
        if not complete(m) or not m["rulesSha256"] or not (m["sourceId"] or m["sourceSha"]):
            continue
        actual = {s["hero"]: s["build"] for s in m["seats"]}
        options = m.get("buildOptions", HERO_BUILDS)
        if any(actual.get(h) not in names for h, names in options.items()):
            continue
        code = "".join("AB"[names.index(actual[h])] for h, names in options.items())
        for i, hero in enumerate(options):
            other = code[:i] + "*" + code[i+1:]
            key = condition(m), tuple(m[k] for k in SOURCES), hero, other
            blocks[key][code[i] == "B"].append(m)
    rows = []
    for (_, _, hero, other), groups in blocks.items():
        if not all(groups) or not any("forcedBuilds" in m for games in groups for m in games):
            continue
        def average(games):
            return means([s["metrics"] for m in games for s in m["seats"] if s["hero"] == hero])
        a, b = groups
        rows.append({"hero": hero, "otherBuilds": other, "heroOrder": list(a[0].get("buildOptions", HERO_BUILDS)),
                     **{k:a[0][k] for k in (*CONDITIONS, *SOURCES)},
                     "a": [m["matchId"] for m in a], "b": [m["matchId"] for m in b],
                     "bMinusA": difference(average(b), average(a))})
    return rows


def describe(matches, rejected):
    coverage = {"inputs": len(matches) + len(rejected), "accepted": len(matches), "excluded": rejected,
                "assumedAssist": sum(m["assumedAssist"] for m in matches),
                "declaredFixtures": sum(m["legacyFixture"] for m in matches),
                "missingConditions": sum(not complete(m) for m in matches),
                "missingRules": sum(not m["rulesSha256"] for m in matches),
                "missingVersion": sum(not m["sourceId"] and not m["sourceSha"] for m in matches),
                "versions": [{k: value for k, value in zip(SOURCES, key)}
                             for key in bucket(matches, lambda m: tuple(m[k] for k in SOURCES))],
                "seeds": sorted({m["seed"] for m in matches if m["seed"] is not None}),
                "heroes": sorted({s["hero"] for m in matches for s in m["seats"]}),
                "difficulties": sorted({s["tier"] for m in matches for s in m["seats"]}, key=TIERS.index)}
    lineups = []
    for key, group in bucket(matches, lambda m: (context(m)[:3], sides(m), m.get("forcedBuilds"))).items():
        lineups.append({"arenaId": key[0][0], "scenarioId": key[0][1], "tempo": key[0][2], "teams": key[1],
                        "forcedBuilds": key[2],
                        "guardianWin": wins([m["winner"] == SIDES[0] for m in group]),
                        "metrics": summary([m["metrics"] for m in group])})
    maps = []
    for key, group in bucket(matches, lambda m: context(m)[:3]).items():
        maps.append({"arenaId": key[0], "scenarioId": key[1], "tempo": key[2],
                     "guardianWin": wins([m["winner"] == SIDES[0] for m in group]),
                     "metrics": summary([m["metrics"] for m in group])})
    swaps = crossed(matches, "difficulty")
    return {"coverage": coverage, "overall": {"guardianWin": wins([m["winner"] == SIDES[0] for m in matches]),
                                              "metrics": summary([m["metrics"] for m in matches])},
            "matches": matches, "byMap": maps, "byLineup": lineups, "byHero": strata(matches, "hero"),
            "byDifficulty": strata(matches, "difficulty"), "difficultyCrossovers": swaps,
            "difficultyEffects": crossover_effects(swaps),
            "sideCrossovers": crossed(matches, "side"), "buildContrasts": build_contrasts(matches)}


def difference(a, b):
    return {k: a[k] - b[k] if a[k] is not None and b[k] is not None else None for k in a}


def compare(candidate, baseline):
    # Keep historical seeded games comparable across releases with renamed build labels.
    groups = [bucket([m for m in cohort if complete(m)], lambda m: (condition(m), m.get("forcedBuilds")))
              for cohort in (candidate, baseline)]
    rows, heroes = [], defaultdict(list)
    mixed = 0
    for key, current in groups[0].items():
        old = groups[1].get(key)
        if not old:
            continue
        if any(len({tuple(m[k] for k in SOURCES) for m in cohort}) > 1 for cohort in (old, current)):
            mixed += 1
            continue
        delta = difference(*(means([m["metrics"] for m in cohort]) for cohort in (current, old)))
        rows.append({"candidate": [m["matchId"] for m in current], "baseline": [m["matchId"] for m in old],
                     "guardianWinDelta": fmean(m["winner"] == SIDES[0] for m in current)
                     - fmean(m["winner"] == SIDES[0] for m in old), "delta": delta})
        for seat in current[0]["seats"]:
            def average(cohort):
                return means([m["seats"][seat["index"]]["metrics"] for m in cohort])
            heroes[seat["hero"], seat["tier"]].append(difference(average(current), average(old)))
    return {"conditions": len(rows), "mixedVersionConditionsExcluded": mixed, "candidateGames": sum(len(r["candidate"]) for r in rows),
            "baselineGames": sum(len(r["baseline"]) for r in rows), "pairs": rows,
            "metrics": summary([r["delta"] for r in rows]),
            "byHero": [{"hero": hero, "difficulty": tier, "metrics": summary(data)}
                       for (hero, tier), data in sorted(heroes.items())]}


def build(inputs, baseline=None, *, assume_default_assist=False, legacy_fixture=None,
          rules_sha256=None, baseline_rules_sha256=None):
    teams, excluded = load(inputs, assume_default_assist, legacy_fixture, rules_sha256)
    old, old_excluded = load(baseline or [], assume_default_assist, legacy_fixture, baseline_rules_sha256)
    shared = {m["matchId"] for m in teams} & {m["matchId"] for m in old}
    for cohort, rejected in ((teams, excluded), (old, old_excluded)):
        rejected.extend({"file": m["file"], "reason": "both_cohorts"} for m in cohort if m["matchId"] in shared)
        cohort[:] = [m for m in cohort if m["matchId"] not in shared]
    return {"formatVersion": 1, "basis": "L4 · 3v3 AI 整局观测", "candidate": describe(teams, excluded),
            "baseline": describe(old, old_excluded) if baseline else None,
            "comparison": compare(teams, old) if baseline else None,
            "limitations": [
                "每场先在相关席位内求均值，再逐场等权。胜率区间为 95% Wilson 参考区间，重复种子、阵容和共享策略会降低独立性。",
                "角色胜率描述该角色所在阵容的战果。队友、克制、构筑和 AI 熟练度共同影响结果，不能单独识别角色强度。",
                "同场地换边用于观察阵营与出生侧影响。只有一种地图条件时无法比较不同地图。",
                "同种子仅配对 AI 决策初态，世界随机过程仍独立。不同版本的差值可同时包含 AI 逻辑和规则变化。",
                "旧报告未知字段保留为空。缺少任何配对条件的场次只进入描述统计。真人体验、六人真人平衡须单独验收。"
            ]}


def fmt(value, digits=1):
    return "—" if value is None else f"{value:.{digits}f}"


def win_text(w):
    if not w["n"]:
        return "—"
    lo, hi = w["wilson95"]
    return f'{w["wins"]}/{w["n"]} 〔{lo:.0%}–{hi:.0%}〕'


def label(value):
    return NAMES.get(value, value or "未标注").replace("|", "／").replace("\n", " ")


def table(lines, columns, rows):
    def render(values):
        return "| " + " | ".join(map(str, values)) + " |"
    lines += [render(columns), render(["---"] * len(columns))]
    lines.extend(render(row) for row in rows)
    lines.append("")


def roster_details(lines, matches):
    def main_order(seat):
        ticks = seat["directiveTicks"]
        return label(max(ticks, key=ticks.get)) if ticks and any(ticks.values()) else "—"

    def slots(values):
        return "/".join(map(str, values)) if values is not None else "—"

    games = [m for m in matches if "buildOptions" in m]
    if not games:
        return
    lines += ["### 自选阵容逐局与逐席记录", "", "只列按 ID 选角的自然完局。普攻和技能按服务端接受次数统计，"
              "不代表命中次数。主要指令取累计时间最长的一项，完整分布见 JSON。", ""]
    table(lines, ["局号", "种子", "拆晶方", "首塔秒", "完局秒", "AI P95 毫秒", "AI P99 毫秒"],
          ([m["matchId"][:8], m["seed"], label(m["winner"]),
            *[fmt(m["metrics"][k], 2) for k in ("firstTowerSeconds", "durationSeconds", "p95Ms", "p99Ms")]]
           for m in games))
    table(lines, ["局号／席", "阵营", "角色", "难度", "构筑", "普攻", "Q/W/E/R", "技能拒绝", "英雄伤害／分",
                  "等级", "累计金币", "主要指令", "撤退 %", "卡住 %"],
          ([f'{m["matchId"][:8]}／{s["index"]}', *[label(s[k]) for k in ("side", "hero", "tier", "build")],
            fmt(s["basicAccepted"], 0), slots(s["skillAccepted"]), slots(s["skillRejected"]),
            fmt(s["metrics"]["heroDamagePerMin"]), s["metrics"]["level"], s["metrics"]["totalGoldEarned"],
            main_order(s), fmt(s["metrics"]["retreatPct"], 2), fmt(s["metrics"]["stuckPct"], 2)]
           for m in games for s in m["seats"]))


def markdown(report):
    lines = ["# AI 补位对局 · 整局比较", "", "样本仅含双方各三名 AI、正常拆毁水晶的对局。"
             "每场只算一次，难度与数值辅助分开。所有提醒供平衡评审参考。", ""]
    batch = report.get("batch", {})
    if batch.get("mapSha256"):
        lines += [f'本批使用独立导入的三人地图 `{batch["scenarioId"]}`，节奏为 `{batch["tempo"]}`，'
                  f'共 {batch["chunkCount"]} 个地形区块。地图 SHA-256 为 `{batch["mapSha256"]}`。', ""]
    for key, title in (("candidate", "候选"), ("baseline", "基线")):
        data = report[key]
        if not data:
            continue
        c = data["coverage"]
        lines += [f'## {title} · 从 {c["inputs"]} 项输入中纳入 {c["accepted"]} 场', "",
                  f'旧局假定各项辅助均为 100% 的有 {c["assumedAssist"]} 场，'
                  f'外部声明夹具且经日志核对种子的有 {c["declaredFixtures"]} 场。'
                  f'缺失配对条件 {c["missingConditions"]} 场，未标识源码版本 {c["missingVersion"]} 场，'
                  f'未提供规则摘要 {c["missingRules"]} 场。', ""]
        if c["excluded"]:
            lines += ["排除项按原因汇总为 " + "、".join(f"{k} × {n}" for k, n in
                      Counter(rej["reason"] for rej in c["excluded"]).items()) + "。文件清单见 JSON。", ""]
        if not c["accepted"]:
            lines += ["没有可用的完整局。", ""]
            continue
        versions = [v["sourceId"] or v["sourceSha"] for v in c["versions"] if v["sourceId"] or v["sourceSha"]]
        if versions:
            lines += ["源码标识为 " + "、".join(label(v) for v in versions) + "。", ""]
        forced = Counter(m.get("forcedBuilds", "按种子") for m in data["matches"])
        if set(forced) != {"按种子"}:
            lines += ["构筑选择为 " + "、".join(f"{code} × {n}" for code, n in forced.items()) +
                      "。下方全局、角色和难度汇总含不同构筑，单英雄差值另列。", ""]
        roster_details(lines, data["matches"])
        if data["buildContrasts"]:
            lines += ["### 单英雄构筑对照", "",
                      "同一版本、种子、场景、双方阵容和难度，另五人实际构筑相同。星号为改变的英雄。"
                      "差值为该英雄 B 套减 A 套。角色、队友和对手之间的互动仍会影响结果。", ""]
            table(lines, ["角色", "种子", "构筑", "A / B 局数", "英雄伤害/分差", "阵亡/分差", "金币/分差"],
                  ([label(r["hero"]), r["seed"], r["otherBuilds"], f'{len(r["a"])} / {len(r["b"])}',
                    *[fmt(r["bMinusA"][k], 2) for k in ("heroDamagePerMin", "deathsPerMin", "totalGoldEarnedPerMin")]]
                   for r in data["buildContrasts"]))
        lines += ["### 场地与推进", "", "胜负列为胜局数／计入局数及 95% Wilson 区间。"
                  "时间按场取中位数，AI 开销取各场全程 P95 的中位数。", ""]
        table(lines, ["场地／场景／节奏", "守护胜", "首塔秒", "完局秒", "击杀裂隙蟹", "AI P95 毫秒"],
              ([" / ".join(label(row[k]) for k in CONDITIONS[:3]), win_text(row["guardianWin"]),
                *[fmt(row["metrics"][k]["median"], 2) for k in
                  ("firstTowerSeconds", "durationSeconds", "crabKills", "p95Ms")]] for row in data["byMap"]))
        lines += ["### 难度与操作", "", "胜负仅统计双方各自统一且不同档的对局。"
                  "行为列包含同档局，先算同局该档各席均值再跨局平均。", ""]
        table(lines, ["难度", "行为场次", "异档胜", "观测延迟刻", "普攻／分", "技能／分", "普攻拒绝 %", "撤退 %",
                      "卡住 %", "短回摆／存活分", "换目标／瞄准分"],
              ([label(row["difficulty"]), row["games"], win_text(row["win"]),
                *[fmt(row["metrics"][k]["mean"], 2) for k in ("observationAgeTicks", "basicPerMin", "skillPerMin",
                  "basicRejectedPct", "retreatPct", "stuckPct", "rapidReversalsPerAliveMin", "switchesPerFocusMin")]]
               for row in sorted(data["byDifficulty"], key=lambda v: TIERS.index(v["difficulty"]))))
        lines += ["### 低位移拆分", "", "每 20 刻净位移小于 0.2 格时，将该窗按优先顺序分为出手、折返、无出手停留。"
                  "前三项均按存活时间计，最长连续停留取该档各席最大值。守线和等待刷新也会停留，需结合指令与附近敌情核实。", ""]
        table(lines, ["档位", "拆分有效局", "低位移 %", "出手 %", "折返 %", "无出手停留 %", "最长连续停留秒"],
              ([label(row["difficulty"]), row["metrics"]["stationaryNoCombatPct"]["n"],
                *[fmt(row["metrics"][k]["mean"], 2) for k in
                  ("lowMotionPct", "lowMotionCombatPct", "lowMotionReturnPct", "stationaryNoCombatPct")],
                fmt(row["longestQuietSeconds"])] for row in sorted(data["byDifficulty"],
                                                                   key=lambda v: TIERS.index(v["difficulty"]))))
        lines += ["### 同条件交换", "", "固定阵容、阵营、种子与地图后互换档位。"
                  "每个条件两种分配等权，再将条件等权。", ""]
        if data["difficultyEffects"]:
            table(lines, ["场景", "较高档与较低档", "配对条件", "高档胜率均值", "高档占优／平分／低档占优",
                          "对英雄伤害／分差", "普攻拒绝百分点差", "撤退百分点差"],
                  ([label(row["scenarioId"]) + (" · " + row["forcedBuilds"] if row.get("forcedBuilds") else ""),
                    label(row["high"]) + " 对 " + label(row["low"]),
                    row["conditions"], fmt(row["highWinRate"] * 100) + "%",
                    f'{row["positiveAmongDecided"]["wins"]} / {row["tied"]} / '
                    f'{row["positiveAmongDecided"]["n"] - row["positiveAmongDecided"]["wins"]}',
                    *[fmt(row["highMinusLow"][k]["mean"], 2) for k in
                      ("heroDamagePerMin", "basicRejectedPct", "retreatPct")]] for row in data["difficultyEffects"]))
        else:
            lines += ["未找到成对的档位互换。", ""]
        swaps = data["sideCrossovers"]
        if swaps:
            lines += [f'阵容连同档位一起换边的条件有 {len(swaps)} 组，'
                      f'守护胜率均值 {fmean(r["guardianWinRate"] for r in swaps):.1%}。', ""]
        else:
            lines += ["未找到保持阵容与档位的完整换边。", ""]
        lines += ["### 阵容对位", "", "每个角色后的字为该席档位。仅同场地、同侧、同档和同阵容的样本合并。", ""]
        def team(names):
            return "、".join(label(h) + "·" + label(t)[0] for h, t in names)
        table(lines, ["场景／节奏", "守护", "毁灭", "守护胜", "完局秒中位"],
              ([label(row["scenarioId"]) + " / " + label(row["tempo"]) +
                (" · " + row["forcedBuilds"] if row.get("forcedBuilds") else ""), *map(team, row["teams"]),
                win_text(row["guardianWin"]), fmt(row["metrics"]["durationSeconds"]["median"])]
               for row in data["byLineup"]))
        lines += ["### 角色所在队的结果与个人发育", "", "角色胜负同时受队友、对手和操作策略影响。"
                  "等级、购点与未花金币取终局值。金币／分含初始金，受疗包含泉水等来源。", ""]
        table(lines, ["角色", "档位", "所在队胜", "队友组合", "等级", "购点", "未花金币", "金币／分",
                      "对英雄伤害／分", "受疗／分", "阵亡／分", "撤退 %"],
              ([label(row["hero"]), label(row["difficulty"]), win_text(row["win"]), row["lineupCount"],
                *[fmt(row["metrics"][k]["mean"], 2) for k in ("level", "attributesBought", "gold",
                  "totalGoldEarnedPerMin", "heroDamagePerMin", "healingReceivedPerMin", "deathsPerMin", "retreatPct")]]
               for row in data["byHero"]))
    comp = report["comparison"]
    if comp is not None:
        lines += ["## 条件配对差值", "", f'共 {comp["conditions"]} 组同场地、同场景、同节奏、同种子、'
                  f'同双方逐席阵容及档位的条件，含候选 {comp["candidateGames"]} 局、基线 {comp["baselineGames"]} 局。'
                  "先取各条件内候选均值减基线均值，再跨条件汇总。"
                  f'因同一组内混用版本而排除 {comp["mixedVersionConditionsExcluded"]} 组。', ""]
        if comp["conditions"]:
            labels = {"durationSeconds": "完局秒", "firstTowerSeconds": "首塔秒", "crabKills": "裂隙蟹",
                      "level": "终局等级", "attributesBought": "终局购点", "heroDamagePerMin": "对英雄伤害／分",
                      "basicPerMin": "普攻／分", "skillPerMin": "技能／分", "basicRejectedPct": "普攻拒绝百分点",
                      "retreatPct": "撤退百分点", "stuckPct": "卡住百分点", "lowMotionPct": "低位移百分点",
                      "lowMotionCombatPct": "低位移出手百分点", "lowMotionReturnPct": "低位移折返百分点",
                      "stationaryNoCombatPct": "无出手停留百分点",
                      "longestStationaryNoCombatSeconds": "各席最长连续停留的均值秒",
                      "stanceChangesPerAliveMin": "姿态切换／存活分", "rapidReversalsPerAliveMin": "短回摆／存活分",
                      "p95Ms": "全程 AI P95 毫秒"}
            table(lines, ["指标", "有效条件", "平均差", "差值中位"],
                  ([labels[k], m["n"], fmt(m["mean"], 3), fmt(m["median"], 3)]
                   for k, m in comp["metrics"].items() if k in labels))
    lines += ["## 证据边界", "", *("- " + note for note in report["limitations"]),
              "- 破折号表示未测或分母为零。逐局文件摘要、每项有效分母、配对标识与角色分层差值见同目录 JSON。", ""]
    return "\n".join(lines)


def write(report, output):
    output.mkdir(parents=True, exist_ok=True)
    (output / "ai-matches.json").write_text(json.dumps(report, ensure_ascii=False, allow_nan=False,
                                                      separators=(",", ":")) + "\n", encoding="utf-8")
    (output / "ai-matches.md").write_text(markdown(report), encoding="utf-8")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--inputs", nargs="+", required=True, help="Candidate match summaries or globs")
    parser.add_argument("--baseline", nargs="+", help="Reference match summaries or globs")
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--assume-default-assist", action="store_true",
                        help="Explicitly allow legacy summaries that omit all six assist snapshots")
    parser.add_argument("--legacy-fixture", nargs=2, metavar=("ARENA", "SCENARIO"),
                        help="Declare context for legacy GameTests with matching sibling logs")
    args = parser.parse_args()
    report = build(args.inputs, args.baseline, assume_default_assist=args.assume_default_assist,
                   legacy_fixture=args.legacy_fixture)
    write(report, args.output)
    print(f'{report["candidate"]["coverage"]["accepted"]} candidate matches, '
          f'{(report["comparison"] or {}).get("conditions", 0)} matched conditions')


if __name__ == "__main__":
    main()
