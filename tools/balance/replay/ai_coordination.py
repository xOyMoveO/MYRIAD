"""Compare team coordination in complete six-AI batches. See AI_MATCHES.md."""
import argparse
from collections import Counter
import hashlib
from itertools import combinations
import json
import math
from pathlib import Path
import re
from statistics import fmean

if __package__:
    from . import ai_matches as stats, run_ai_matches as runner
else:
    import ai_matches as stats
    import run_ai_matches as runner


RATES = {
    "shortHanded": "不足两人存活 / 全部队帧",
    "contact": "有人近两敌 / 全部队帧",
    "unsupported": "有队友存活且有人脱节近两敌 / 全部队帧",
    "isolatedContact": "脱节 / 有队友存活的近两敌英雄帧",
    "multiPush": "多人推进 / 至少两人存活的队帧",
    "splitPush": "没有相邻推进者 / 多人推进队帧",
    "pushDamage20": "20 秒内敌建筑掉血 / 多人推进段首",
    "advantageDamage20": "20 秒内敌建筑掉血 / 新人数优势",
    "advantageDamage30": "30 秒内敌建筑掉血 / 新人数优势",
    "advantageBreak20": "20 秒内敌建筑减少 / 新人数优势",
}
ACTIVITY = {"heroDamagePerMin": "每席每分钟英雄伤害", "basicPerMin": "每席每分钟接受普攻",
            "skillPerMin": "每席每分钟接受技能", "stationaryNoCombatPct": "每席无战斗停留占存活时间 (%)"}
LABELS = {**RATES, **ACTIVITY}
require = stats.require


def close(a, b, radius):
    return math.hypot(a["x"] - b["x"], a["z"] - b["z"]) <= radius


def check_timeline(frames, data):
    """Require consecutive 200-tick snapshots and the matching terminal state."""
    require(len(frames) >= 2, "empty_timeline")
    seats = {s["seatIndex"]: s for s in data["seats"]}
    previous, first_loss = {}, None
    for i, frame in enumerate(frames):
        end = i == len(frames) - 1
        tick = frame["tick"] - frames[0]["tick"]
        require(type(tick) is int and frame["phase"] == ("ENDED" if end else "PLAYING")
                and tick == (data["elapsedTicks"] if end else 200*i)
                and frame["elapsedSec"] == tick / 20
                and (not end or 0 <= tick - 200*(i-1) <= 200), "timeline_clock")
        heroes = frame["heroes"]
        require(len(heroes) == 6 and {h["seat"] for h in heroes} == set(seats), "timeline_seats")
        for h in heroes:
            s = seats[h["seat"]]
            require(h["hero"] == s["hero"] and h["faction"] == s["faction"] and type(h["alive"]) is bool
                    and all(type(h[k]) in (int, float) and math.isfinite(h[k]) for k in ("x", "z"))
                    and type(h["lv"]) is int and 1 <= h["lv"] <= 20
                    and isinstance(h["directive"], str) and h["directive"], "timeline_hero")
            if end:
                require((h["k"], h["d"], h["a"], h["dmg"]) ==
                        (s["kills"], s["deaths"], s["assists"], s["heroDamage"]), "timeline_result")
        # The engine first publishes buildings after the zero-time snapshot.
        if not i:
            continue
        hp = {}
        for s in frame["structures"]:
            key = s["faction"], s["kind"], s["tier"]
            require(key not in hp and key[0] in stats.SIDES and key[1] in ("CRYSTAL", "TOWER")
                    and stats.number(s["hp"]) and stats.number(s["maxHp"]) and s["hp"] <= s["maxHp"]
                    and (i == 1 or s["hp"] <= previous.get(key, -1)), "timeline_building")
            hp[key] = s["hp"]
        crystals = [side for side, kind, _ in hp if kind == "CRYSTAL"]
        expected = [data["winner"]] if end else stats.SIDES
        require(sorted(crystals) == sorted(expected), "timeline_crystal")
        if first_loss is None and len(hp) - len(crystals) < 4:
            first_loss = tick
        previous = hp
    require(first_loss is not None and 0 <= first_loss - data["firstTowerTick"] <= 200, "timeline_first_tower")
    require(previous == {(s["faction"], s["kind"], s["tier"]): s["hp"] for s in data["structures"]},
            "timeline_last_buildings")


def measure(frames, scope):
    hits, totals = Counter(), Counter()

    def record(key, hit):
        hits[key] += int(hit)
        totals[key] += 1

    for side in stats.SIDES:
        in_push = advantage = False
        enemy = [[s for s in f["structures"] if s["faction"] != side] for f in frames]
        hp = [sum(s["hp"] for s in buildings) for buildings in enemy]
        for i, frame in enumerate(frames[:-1]):
            own = [h for h in frame["heroes"] if h["faction"] == side and h["alive"]]
            foes = [h for h in frame["heroes"] if h["faction"] != side and h["alive"]]
            push = [h for h in own if h["directive"] in ("PUSH_TOWER", "PUSH_CRYSTAL")]
            # Update edges even outside the selected scope. Filtering must not invent a new order.
            was_pushing, had_advantage = in_push, advantage
            in_push, advantage = len(push) >= 2, len(own) >= 2 and len(foes) <= 1
            if frame["elapsedSec"] < 30:
                continue
            if scope == "even":
                gap = sum(h["lv"] * (1 if h["faction"] == side else -1) for h in frame["heroes"])
                if abs(gap) > 3 or len(enemy[i])*2 != len(frame["structures"]):
                    continue
            contacts = [h for h in own if sum(close(h, f, 16) for f in foes) >= 2]
            isolated = 0
            if len(own) >= 2:
                for h in contacts:
                    alone = not any(a is not h and close(a, h, 18) for a in own)
                    record("isolatedContact", alone)
                    isolated += alone
                record("multiPush", in_push)
            record("shortHanded", len(own) < 2)
            record("contact", bool(contacts))
            record("unsupported", isolated > 0)
            # Ended is absorbing for building HP. Never create extra opportunities after it.
            after = min(i + 2, len(hp) - 1)
            if in_push:
                record("splitPush", not any(close(a, b, 18) for a, b in combinations(push, 2)))
                if not was_pushing:
                    record("pushDamage20", hp[after] < hp[i])
            if advantage and not had_advantage:
                record("advantageDamage20", hp[after] < hp[i])
                record("advantageDamage30", hp[min(i + 3, len(hp) - 1)] < hp[i])
                record("advantageBreak20", len(enemy[after]) < len(enemy[i]))
    return {k: {"hits": hits[k], "opportunities": totals[k]} for k in RATES}


def load_game(folder, manifest, case, scope):
    plan = runner.Case(*(case[k] for k in ("lineup", "seed", "blue", "red", "swap")), builds=case.get("builds"))
    ids = runner.parse_lineup(plan.lineup)
    require(type(plan.seed) is int and type(plan.swap) is bool
            and (plan.builds is None or "," in plan.lineup and isinstance(plan.builds, str)
                 and re.fullmatch("[AB]{6}", plan.builds))
            and plan.blue in stats.TIERS and plan.red in stats.TIERS and case["name"] == plan.name, "invalid_plan")
    path = folder / "summaries" / (plan.name + ".json")
    raw = path.read_bytes()
    data = json.loads(raw)
    stats.validate(data)
    require(manifest.get("forcedBuilds", plan.builds) == data.get("forcedBuilds")
            and (plan.builds is None or plan.builds == data.get("forcedBuilds")), "manifest_build_mismatch")
    require(("," in plan.lineup) == ("buildOptions" in data), "manifest_roster_mismatch")
    if "buildOptions" in data:
        require(tuple(row[0] for row in data["buildOptions"]) == ids, "mismatched_build_order")
        original = (folder / "runs" / plan.name / "runtime-summary.json").read_bytes()
        require(hashlib.sha256(original).hexdigest() == case["runtimeSha256"]
                and json.loads(original) == {k: v for k, v in data.items() if k not in ("buildOptions", "forcedBuilds")},
                "runtime_mismatch")
    game = stats.match(path, raw, False, data, False)
    require(case["exitCode"] == 0 and game["sha256"] == case["sha256"] and game["matchId"] == case["matchId"]
            and game["seed"] == plan.seed and game["arenaId"] == "3v3"
            and all(game[k] == manifest[k] for k in ("scenarioId", "tempo", "sourceId"))
            and game["rulesSha256"] == case["rulesSha256"] == manifest["snapshot"]["rulesSha256"],
            "manifest_mismatch")
    for i, seat in enumerate(game["seats"]):
        hero = ids[(i + 3*plan.swap) % 6]
        require(seat["hero"] == hero and seat["side"] == stats.SIDES[i//3] and seat["build"]
                and seat["tier"] == (plan.blue if i < 3 else plan.red), "lineup_or_build")
    trace = (folder / "runs" / plan.name / "timeline.jsonl").read_bytes()
    frames = [json.loads(line) for line in trace.splitlines()]
    check_timeline(frames, data)
    counts = measure(frames, scope)
    metrics = {k: 100*c["hits"]/c["opportunities"] if c["opportunities"] else None for k, c in counts.items()}
    for k in ACTIVITY:
        values = [s["metrics"][k] for s in game["seats"]]
        metrics[k] = fmean(values) if None not in values else None
    return {"case": plan.name, "matchId": game["matchId"], "sha256": game["sha256"],
            "timelineSha256": hashlib.sha256(trace).hexdigest(), "sourceId": game["sourceId"],
            "sourceFingerprint": manifest["sourceFingerprint"], "mapSha256": manifest.get("mapSha256"),
            "condition": stats.condition(game), "builds": tuple(s["build"] for s in game["seats"]),
            "forcedBuilds": game.get("forcedBuilds"),
            "rulesSha256": game["rulesSha256"], "counts": counts, "metrics": metrics}


def check_batch(folder, manifest):
    require(manifest["formatVersion"] == 1 and isinstance(manifest["cases"], list) and manifest["cases"],
            "empty_or_invalid_batch")
    require(all(isinstance(c, dict) and isinstance(c.get("status"), str) for c in manifest["cases"]),
            "malformed_cases")
    require(re.fullmatch("[0-9a-f]{64}", manifest["sourceFingerprint"]), "missing_fingerprint")
    if not any(c["status"] == "passed" for c in manifest["cases"]):
        return
    scenario = manifest["scenarioId"]
    if scenario.startswith("imported-3v3-"):
        sha = manifest["mapSha256"]
        require(re.fullmatch("[0-9a-f]{64}", sha) and scenario == "imported-3v3-" + sha[:16], "invalid_map")
    else:
        require(scenario in runner.FIXTURES and manifest.get("mapSha256") is None, "unknown_fixture")
    raw = (folder / "balance-snapshot.json").read_bytes()
    snapshot = json.loads(raw)
    rules = json.dumps(snapshot["rules"], sort_keys=True, ensure_ascii=False, separators=(",", ":"), allow_nan=False)
    require(isinstance(snapshot["rules"], dict) and hashlib.sha256(raw).hexdigest() == manifest["snapshot"]["sha256"]
            and hashlib.sha256(rules.encode()).hexdigest() == snapshot["rulesSha256"] == manifest["snapshot"]["rulesSha256"],
            "snapshot_mismatch")


def load(folders, scope):
    games, excluded = [], []
    for folder in map(Path, folders):
        name = folder.name
        try:
            manifest = json.loads((folder/"manifest.json").read_bytes())
            check_batch(folder, manifest)
        except (OSError, TypeError, KeyError, AttributeError, ValueError) as exc:
            excluded.append([name, reason(exc)])
            continue
        for case in manifest["cases"]:
            label = name + "/" + str(case.get("name", "?"))
            try:
                if case["status"] != "passed":
                    excluded.append([label, case["status"]])
                    continue
                games.append(load_game(folder, manifest, case, scope))
            except (OSError, KeyError, TypeError, ValueError, IndexError, OverflowError) as exc:
                excluded.append([label, reason(exc)])
    accepted = []
    for group in stats.bucket(games, lambda m: m["matchId"]).values():
        if all(g == group[0] for g in group):
            accepted.append(group.pop())
        excluded.extend([g["case"], "duplicate_or_conflicting_match"] for g in group)
    profiles = {(m["sourceFingerprint"], m["rulesSha256"], m["mapSha256"], m["condition"][0][:3]) for m in accepted}
    if len(profiles) > 1:
        excluded.extend([g["case"], "mixed_source_rules_or_map"] for g in accepted)
        accepted = []
    return accepted, excluded


def reason(error):
    if isinstance(error, OSError):
        return "missing_or_unreadable_" + (Path(error.filename).name if error.filename else "file")
    if type(error) is ValueError:
        return str(error)
    return "malformed_input"


def build(inputs, baseline=None, scope="all"):
    current, excluded = load(inputs, scope)
    reference, omitted = load(baseline or [], scope)
    shared = {m["matchId"] for m in current} & {m["matchId"] for m in reference}
    for games, problems in ((current, excluded), (reference, omitted)):
        problems.extend([g["case"], "both_cohorts"] for g in games if g["matchId"] in shared)
        games[:] = [g for g in games if g["matchId"] not in shared]
    rows = []
    if baseline:
        def condition(g):
            return g["condition"], g["builds"], g["mapSha256"], g["rulesSha256"], g["forcedBuilds"]
        a, b = (stats.bucket(games, condition) for games in (current, reference))
        for key in dict.fromkeys([*a, *b]):
            new, old = a.get(key, []), b.get(key, [])
            if len(new) != 1 or len(old) != 1:
                issue = "unpaired" if not new or not old else "ambiguous_pair"
                excluded.extend([g["case"], issue] for g in new)
                omitted.extend([g["case"], issue] for g in old)
                continue
            rows.append([new[0], old[0]])
    else:
        rows = [[g] for g in current]
    metrics = {}
    for key in LABELS:
        valid = [row for row in rows if all(m["metrics"][key] is not None for m in row)]
        means = [fmean(m["metrics"][key] for m in group) for group in zip(*valid)]
        item = {"n": len(valid), "candidate": means[0] if means else None}
        if baseline:
            delta = [a["metrics"][key]-b["metrics"][key] for a, b in valid]
            item.update(baseline=means[1] if means else None, change=fmean(delta) if delta else None,
                        up=sum(d > 0 for d in delta), down=sum(d < 0 for d in delta))
        metrics[key] = item
    return {"formatVersion": 1, "scope": scope, "compared": bool(baseline), "games": len(rows),
            "excluded": {"candidate": excluded, "baseline": omitted}, "metrics": metrics, "rows": rows}


def write(report, out):
    out.mkdir(parents=True, exist_ok=True)
    lines = ["# 六席 AI 团队表现", "", f"有效局或配对数为 {report['games']}，窗口筛选为 `{report['scope']}`。",
             "比例列为百分数，差值为候选减基线。各局等权。括号为可比局的累计分子和分母，逐局值见同名 JSON。", "",
             "| 指标 | 有效局 | 候选 | 基线 | 差值 | 升 / 降 |", "|---|---:|---:|---:|---:|---:|"]
    for key, label in LABELS.items():
        m = report["metrics"][key]
        cells = ["—" if m.get(k) is None else f"{m[k]:.2f}" for k in ("candidate","baseline","change")]
        if key in RATES and m["n"]:
            valid = [row for row in report["rows"] if all(g["metrics"][key] is not None for g in row)]
            for i, group in enumerate(zip(*valid)):
                counts = [g["counts"][key] for g in group]
                cells[i] += f" ({sum(c['hits'] for c in counts)}/{sum(c['opportunities'] for c in counts)})"
        trend = f"{m['up']} / {m['down']}" if m["n"] and report["compared"] else "—"
        lines.append(f"| {label} | {m['n']} | {' | '.join(cells)} | {trend} |")
    lines.extend(["", "推进指令也可能代表清线或护送。建筑掉血包含兵线输出。十秒记录无法还原进攻时兵线或视野。"])
    for side, label in (("candidate", "候选"), ("baseline", "基线")):
        if report["excluded"][side]:
            lines.extend(["", "## "+label+"未纳入", ""])
            lines.extend(f"- `{name}` · `{why}`" for name, why in report["excluded"][side])
    (out/"ai-coordination.md").write_text("\n".join(lines)+"\n", encoding="utf-8")
    (out/"ai-coordination.json").write_text(json.dumps(report, ensure_ascii=False, allow_nan=False, indent=2)+"\n",
                                            encoding="utf-8")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--inputs", type=Path, nargs="+", required=True, help="candidate batch folders")
    parser.add_argument("--baseline", type=Path, nargs="+", help="reference batch folders")
    parser.add_argument("--scope", choices=("all", "even"), default="all")
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()
    report = build(args.inputs, args.baseline, args.scope)
    write(report, args.output)
    print(f"{report['games']} games or pairs, {sum(map(len, report['excluded'].values()))} exclusions")
    return 0 if report["games"] else 2


if __name__ == "__main__":
    raise SystemExit(main())
