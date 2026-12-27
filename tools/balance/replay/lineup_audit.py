"""List paired rosters or summarize completed six-seat games. Never launches a server."""
import argparse
from collections import defaultdict
import hashlib
from itertools import combinations
import json
from pathlib import Path
import re
from statistics import fmean

if __package__:
    from . import ai_coordination as coordination, ai_matches as stats, run_ai_matches as runner
else:
    import ai_coordination as coordination
    import ai_matches as stats
    import run_ai_matches as runner


# One canonical team contains hero 0. The opposite leg exchanges sides, not positions within a team.
TEAMS = {"0" + "".join(p): "".join(c for c in "12345" if c not in p)
         for p in combinations("12345", 2)}
HERO = {h: str(i) for i, h in enumerate(runner.HEROES)}
RANGED = {HERO[h] for h in ("hanze", "qingluo", "luoxia")}
COHORTS = [(h, stats.NAMES[h] + "方", lambda team, code=code: code in team) for h, code in HERO.items()] + [
    ("twoRanged", "两远程对一远程", lambda t: len(RANGED.intersection(t)) == 2),
    ("threeRanged", "三远程对零远程", lambda t: set(t) == RANGED),
    ("frontPair", "赤霄与焚诀同队", lambda t: "0" in t and "3" in t),
    ("qingVsTian", "青萝方对天刑方", lambda t: "2" in t and "5" not in t),
    ("qingOnlyRanged", "青萝单远程", lambda t: RANGED.intersection(t) == {"2"}),
]


def plan(seed, tier, builds, output, world=None):
    """Generate argument vectors for the existing single-match runner."""
    rows = []
    for left, right in TEAMS.items():
        for swap in (False, True):
            case = runner.Case(left + right, seed, tier, tier, swap)
            dest = output / ("robin-" + left + ("-s" if swap else ""))
            cmd = ["python", "tools/balance/replay/run_ai_matches.py", "--panel", "single", "--lineup",
                   case.lineup, "--seed", str(seed), "--blue", tier, "--red", tier, "--builds", builds]
            if swap:
                cmd.append("--swap")
            if world:
                cmd.extend(["--world", str(world)])
            rows.append({"case": case.name, "argv": [*cmd, "--output", str(dest)]})
    return rows


def observe(folder, manifest, case):
    stats.require(isinstance(case["lineup"], str) and "," not in case["lineup"], "requires_legacy_lineup")
    game = coordination.load_game(folder, manifest, case, "all")
    stats.require(game["sourceId"] and game["sourceFingerprint"], "missing_source")
    stats.require(case["blue"] == case["red"], "mixed_difficulty")
    stats.require(case["snapshotSha256"] == manifest["snapshot"]["sha256"], "case_snapshot_mismatch")
    name = game["case"]
    directory = folder / "runs" / name
    raw = (folder / "summaries" / (name + ".json")).read_bytes()
    trace = (directory / "timeline.jsonl").read_bytes()
    stats.require(hashlib.sha256(raw).hexdigest() == game["sha256"]
                  and hashlib.sha256(trace).hexdigest() == game["timelineSha256"], "input_changed")
    data = json.loads(raw)
    if game.get("forcedBuilds"):
        runtime = (directory / "runtime-summary.json").read_bytes()
        stats.require(hashlib.sha256(runtime).hexdigest() == case["runtimeSha256"]
                      and json.loads(runtime) == {k: v for k, v in data.items() if k != "forcedBuilds"},
                      "runtime_mismatch")
    seats = sorted(data["seats"], key=lambda s: s["seatIndex"])
    actual = {s["hero"]: s["buildName"] for s in seats}
    stats.require(all(actual[h] in names for h, names in stats.HERO_BUILDS.items()), "unknown_build")
    code = "".join("AB"[names.index(actual[h])] for h, names in stats.HERO_BUILDS.items())
    profile = {k: game[k] for k in ("sourceId", "sourceFingerprint", "rulesSha256", "mapSha256")}
    profile.update(scenarioId=data["scenarioId"], tempo=data["tempo"], tier=case["blue"],
                   seed=case["seed"], builds=code, forcedBuilds=game.get("forcedBuilds"))

    frames = [json.loads(line) for line in trace.splitlines()]
    side = next(s["faction"] for s in seats if s["hero"] == runner.HEROES[0])
    order = ["".join(HERO[s["hero"]] for s in seats if s["faction"] == team)
             for team in (side, next(t for t in stats.SIDES if t != side))]
    left = "".join(sorted(order[0]))
    score = next((f for f in frames if f["phase"] == "PLAYING" and f["elapsedSec"] == 180), None)

    def gap(k):
        if not score or not all(stats.number(h.get(k)) for h in score["heroes"]):
            return None
        return sum(h[k] * (1 if h["faction"] == side else -1) for h in score["heroes"])

    def towers(frame, faction):
        return sum(o["kind"] == "TOWER" and o["faction"] == faction for o in frame["structures"])

    first = next(f for f in frames[1:] if sum(towers(f, team) for team in stats.SIDES) < 4)
    intact = [team for team in stats.SIDES if towers(first, team) == 2]
    camps = {h["faction"] for f in frames if 10 <= f["elapsedSec"] <= 70 and f["phase"] == "PLAYING"
             for h in f["heroes"] if h["alive"] and h["directive"] == "CLEAR_WING_CAMP"}
    return dict(profile=profile, case=name, matchId=game["matchId"], sha256=game["sha256"],
                timelineSha256=game["timelineSha256"], left=left, side=side, order=order,
                winner=data["winner"], firstTower=intact[0] if len(intact) == 1 else None,
                earlyCamp=sorted(camps), gold180=gap("totalGold"), level180=gap("lv"),
                loserNoTower=towers(frames[-1], data["winner"]) == 2)


def collect(inputs):
    matches, issues = defaultdict(list), []
    for folder in map(Path, inputs):
        try:
            manifest = json.loads((folder / "manifest.json").read_bytes())
            coordination.check_batch(folder, manifest)
        except (OSError, ValueError, TypeError, KeyError, AttributeError) as exc:
            issues.append([folder.name, coordination.reason(exc)])
            continue
        for case in manifest["cases"]:
            label = folder.name + "/" + str(case.get("name", "?"))
            if case["status"] != "passed":
                issues.append([label, case["status"], case.get("reason")])
                continue
            try:
                row = observe(folder, manifest, case)
                matches[row["matchId"]].append(row)
            except (OSError, ValueError, KeyError, TypeError, IndexError, OverflowError, AttributeError) as exc:
                issues.append([label, coordination.reason(exc)])
    unique = []
    for records in matches.values():
        if all(r == records[0] for r in records):
            unique.append(records.pop())
        issues.extend([r["case"], "duplicate_or_conflicting_match"] for r in records)
    return unique, issues


def pair(left, legs):
    def mean(k):
        return fmean(m[k] for m in legs) if all(m[k] is not None for m in legs) else None

    return dict(key=left + "|" + TEAMS[left], matches=legs,
                wins=sum(m["winner"] == m["side"] for m in legs),
                blueWins=sum(m["winner"] == stats.SIDES[0] for m in legs),
                firstTower=sum(m["firstTower"] == m["side"] for m in legs),
                firstTowerKnown=sum(m["firstTower"] is not None for m in legs),
                earlyCamp=sum(m["side"] in m["earlyCamp"] for m in legs),
                opponentEarlyCamp=sum(any(t != m["side"] for t in m["earlyCamp"]) for m in legs),
                loserNoTower=sum(m["loserNoTower"] for m in legs),
                gold180=mean("gold180"), level180=mean("level180"))


def cohort(rows, code, label, include):
    selected = []
    for row in rows:
        first, other = row["key"].split("|")
        if include(first) or include(other):
            selected.append((row, 1 if include(first) else -1))

    def aligned(key, total):
        return sum(r[key] if sign == 1 else total(r) - r[key] for r, sign in selected)

    wins = [r["wins"] if sign == 1 else 2 - r["wins"] for r, sign in selected]
    result = dict(id=code, label=label, pairs=len(wins), wins=sum(wins), sweeps=wins.count(2),
                  split=wins.count(1), losses=wins.count(0),
                  firstTower=aligned("firstTower", lambda r: r["firstTowerKnown"]),
                  firstTowerKnown=sum(r["firstTowerKnown"] for r, _ in selected),
                  earlyCamp=sum(r["earlyCamp" if s == 1 else "opponentEarlyCamp"] for r, s in selected),
                  opponentEarlyCamp=sum(r["opponentEarlyCamp" if s == 1 else "earlyCamp"] for r, s in selected))
    for k in ("gold180", "level180"):
        values = [sign*r[k] for r, sign in selected if r[k] is not None]
        result[k] = fmean(values) if values else None
        result[k + "Pairs"] = len(values)
    return result


def build(inputs):
    games, issues = collect(inputs)
    profile = games[0]["profile"] if games else {}
    if any(g["profile"] != profile for g in games):
        issues.extend([g["case"], "mixed_conditions"] for g in games)
        games, profile = [], {}
    slots = defaultdict(list)
    for game in games:
        slots[game["left"], game["side"]].append(game)
    rows, missing = [], []
    for left in TEAMS:
        legs = []
        for side in stats.SIDES:
            possible = slots[left, side]
            if len(possible) == 1:
                legs.append(possible[0])
            else:
                missing.append([left, side, "ambiguous" if possible else "absent"])
                issues.extend([g["case"], "ambiguous_orientation"] for g in possible)
        if len(legs) != 2 or legs[0]["order"] != legs[1]["order"]:
            issues.extend([g["case"], "seat_order_mismatch" if len(legs) == 2 else "unpaired"] for g in legs)
            continue
        rows.append(pair(left, legs))
    summary = dict(guardianWins=sum(r["blueWins"] for r in rows),
                   compositionSweeps=sum(r["wins"] != 1 for r in rows),
                   splitPairs=sum(r["wins"] == 1 for r in rows),
                   loserNoTower=sum(r["loserNoTower"] for r in rows),
                   earlyCampMatches=sum(bool(m["earlyCamp"]) for r in rows for m in r["matches"]))
    return dict(formatVersion=1, **profile, groups=len(rows), matches=len(rows)*2, rows=rows,
                summary=summary, cohorts=[cohort(rows, *spec) for spec in COHORTS],
                missing=missing, excluded=issues)


def render(result):
    def value(x):
        return "—" if x is None else f"{x:+.1f}"

    def fraction(wins, n):
        return f"{wins}/{n}" if n else "—"

    n, m, counts = result["groups"], result["matches"], result["summary"]
    lines = ["# 六席 AI 对阵与换边", "", f"已配成 {n}/10 组，共 {m} 局。"
             f"守护胜 {counts['guardianWins']} 局，同一组合两边都赢 {counts['compositionSweeps']} 组，"
             f"各赢一局 {counts['splitPairs']} 组。败方未拆塔 {counts['loserNoTower']} 局。",
             "", "每组从左侧三人组看。组内两场等权，180 秒指标仅在两场均有记录时计算。",
             "、".join(HERO[h] + " " + stats.NAMES[h] for h in runner.HEROES) + "。",
             "", "| 对阵 | 左方胜局 | 守护胜局 | 左方首塔 | 180 秒总金差 | 等级和差 | 左右清野局 |",
             "|---|---:|---:|---:|---:|---:|---:|"]
    if n:
        lines[4:4] = [f"场景 `{result['scenarioId']}`，节奏 `{result['tempo']}`，种子 {result['seed']}，"
                      f"{stats.NAMES[result['tier']]}同档，实际构筑 `{result['builds']}`。", ""]
    for row in result["rows"]:
        lines.append(f"| {row['key'].replace('|', ' 对 ')} | {row['wins']}/2 | {row['blueWins']}/2 | "
                     f"{fraction(row['firstTower'], row['firstTowerKnown'])} | {value(row['gold180'])} | "
                     f"{value(row['level180'])} | {row['earlyCamp']} / {row['opponentEarlyCamp']} |")
    lines.extend(["", "| 同队条件 | 胜局 | 两胜 / 各胜 / 两负（组） | 180 秒总金差（组） |",
                  "|---|---:|---:|---:|"])
    for row in result["cohorts"]:
        lines.append(f"| {row['label']} | {fraction(row['wins'], row['pairs']*2)} | "
                     f"{row['sweeps']} / {row['split']} / {row['losses']} | "
                     f"{value(row['gold180'])}（{row['gold180Pairs']}） |")
    lines.extend(["", "各行可能重复包含同一对阵。英雄、构筑、队友和对手共同影响结果，不能据此推断单独强度。"
                  "清野局只表示第 10–70 秒的采样中见到清营任务。"])
    if result["missing"] or result["excluded"]:
        lines.extend(["", "## 缺失和未纳入", ""])
        lines.extend("- " + " · ".join(map(str, row)) for row in result["missing"] + result["excluded"])
    return "\n".join(lines) + "\n"


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    mode = parser.add_mutually_exclusive_group(required=True)
    mode.add_argument("--inputs", type=Path, nargs="+")
    mode.add_argument("--plan", action="store_true")
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--seed", type=int)
    parser.add_argument("--tier", choices=stats.TIERS)
    parser.add_argument("--builds")
    parser.add_argument("--world", type=Path)
    args = parser.parse_args(argv)
    if args.plan:
        if args.seed is None or not -(2**63) <= args.seed < 2**63 or not re.fullmatch("[AB]{6}", args.builds or ""):
            parser.error("--plan requires a signed 64-bit --seed and six A/B letters in --builds")
        print(json.dumps(plan(args.seed, args.tier or "normal", args.builds, args.output, args.world),
                         ensure_ascii=False, indent=2))
        return 0
    if args.world or args.builds or args.seed is not None or args.tier:
        parser.error("Only --plan accepts --world, --builds, --seed and --tier")
    result = build(args.inputs)
    args.output.mkdir(parents=True, exist_ok=True)
    (args.output / "lineup-audit.md").write_text(render(result), encoding="utf-8")
    (args.output / "lineup-audit.json").write_text(json.dumps(result, ensure_ascii=False, indent=2, allow_nan=False)
                                                   + "\n", encoding="utf-8")
    print(f"{result['groups']}/10 pairs, {len(result['excluded'])} exclusions")
    return 0 if result["groups"] == len(TEAMS) and not result["excluded"] else 2


if __name__ == "__main__":
    raise SystemExit(main())
