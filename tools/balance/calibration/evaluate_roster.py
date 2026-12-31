"""Snapshot-driven 3v3 roster evaluation. Planning warnings never reject a candidate."""

import argparse
import csv
from hashlib import sha256
import json
from math import isfinite
from pathlib import Path
from statistics import median
import sys

if __package__:
    sys.path.insert(0, str(Path(__file__).resolve().parent))

from combo_calibration import (
    SCENARIOS, attribute_at_level, case_report, load, multi_target, named, purchase_cost, verify_combinations,
)
from formation_calibration import multi_target_formation
from replay_registry import ROSTER, replay_type


METRICS = {
    "burstHp": ("1.5 秒有效伤害", "HP"),
    "sustainedHpPerSecond": ("6 秒均伤", "HP/s"),
    "damageHp": ("6 秒有效伤害", "HP"),
    "controlActionSeconds": ("净行动损失", "秒"),
    "effectiveSupportHp": ("有效盾疗及减伤", "HP"),
    "actualHealingHp": ("有效治疗", "HP"),
    "actualAbsorbedHp": ("实际吸盾", "HP"),
    "newShieldHp": ("累计新增护盾", "HP"),
    "overhealHp": ("溢出治疗", "HP"),
    "guardContributionHp": ("减伤避免损失", "HP"),
    "ehpMixed": ("混合有效生命", "HP"),
    "mobilityBlocks": ("技能位移路程", "格"),
    "firstLethalTick": ("首次致死", "刻"),
    "followDamageHp": ("近战追身对照伤害", "HP"),
}
AXES = ("burstHp", "sustainedHpPerSecond", "controlActionSeconds", "effectiveSupportHp")
COMPARE_AXES = (
    ("burstHp", "1.5 秒爆发", "HP", "budgetPct", "%脆皮血"),
    ("sustainedHpPerSecond", "6 秒均伤", "HP/s", "sustainedPct", "%脆皮血/6s"),
    ("controlActionSeconds", "净控制", "秒", "controlActionSeconds", "秒"),
    ("effectiveSupportHp", "有效支援", "HP", "supportPct", "%脆皮血"),
    ("ehpMixed", "混合生存", "HP", "survivalRatio", "×脆皮EHP"),
    ("mobilityBlocks", "技能位移", "格", "mobilityBlocks", "格"),
)
MODELS = Path(__file__).resolve().parent
PROFILES = ("zero", "budget")
SCHEMA = 1
# Exported roles without a validated event model remain visible in the coverage report.
UNMODELED = {}


def digest_rules(rules):
    raw = json.dumps(rules, ensure_ascii=False, sort_keys=True, separators=(",", ":"), allow_nan=False)
    return sha256(raw.encode()).hexdigest()


def snapshot(path):
    data = load(path)
    if data["formatVersion"] != 3:
        raise ValueError(f"{path.name}: requires formatVersion 3 with level curves")
    if data["rulesSha256"] != digest_rules(data["rules"]):
        raise ValueError(f"{path.name}: rulesSha256 mismatch")
    ids = [role["id"] for role in data["rules"]["roles"]]
    if len(ids) != len(set(ids)):
        raise ValueError(f"{path.name}: duplicate hero id")
    unexpected = (set(ids) - UNMODELED.keys()) ^ ROSTER.keys()
    if unexpected:
        raise ValueError(f"{path.name}: missing or unregistered heroes {unexpected}")
    seen = set()
    for spec in data["rules"]["roles"]:
        for field in ("health", "mana", "physicalDefense", "magicResistance", "attackSpeed", "spellPower",
                      "physicalAttack", "healthRegen", "manaRegen"):
            levels = spec["attributes"][field]["value"]
            if not isinstance(levels, list) or len(levels) != 20:
                raise ValueError(f"{path.name}: incomplete level curve {spec['id']}.{field}")
        for skill in spec["skills"]:
            if skill["id"] in seen:
                raise ValueError(f"{path.name}: repeated skill {skill['id']}")
            seen.add(skill["id"])
    info = {key: data[key] for key in ("formatVersion", "rulesSha256", "sourceSha", "sourceDirty")}
    info.update(file=path.name, sha256=sha256(path.read_bytes()).hexdigest())
    info["unmodeledRoles"] = [role for role in ids if role in UNMODELED]
    return data["rules"], info


def scenario_digest():
    # Dates, absolute paths, report files and the optional UI are deliberately excluded.
    files = [SCENARIOS / f"{name}.json" for name in
             (*ROSTER, "_defaults", "roster-114-stages", "multi-target", "multi-target-113")]
    files += [Path(__file__), MODELS / "replay_registry.py"]
    files += [p for p in MODELS.glob("*_calibration.py") if p.name != "roster_calibration.py"]
    identity = sha256()
    for file in sorted(files, key=lambda path: path.name):
        identity.update(file.name.encode() + b"\0" + sha256(file.read_bytes()).digest())
    return identity.hexdigest()


def mixed_ehp(stats):
    """Raw 50:50 physical/magic damage to remove HP, without penetration or temporary buffs."""
    rate = sum(50 / (100 + max(0, stats[k])) for k in ("physicalDefense", "magicDefense"))
    return stats["health"] / rate


def level_stats(role, level):
    def value(key):
        return attribute_at_level(role["attributes"], key, level)

    stats = {"level": level, "health": value("health"), "physicalDefense": value("physicalDefense"),
             "magicDefense": value("magicResistance"), "physicalAttack": value("physicalAttack"),
             "spellPower": value("spellPower"), "attackSpeed": value("attackSpeed"),
             "moveSpeed": value("movementSpeed"), "mana": value("mana")}
    stats["ehpMixed"] = mixed_ehp(stats)
    return stats


def build_id(role, combination):
    legal = role["legalBranches"]["exclusive"]
    return "".join("AB"[legal[slot].index(combination[i])] for i, slot in ((0, "passive"), (3, "e"), (4, "r")))


def buying_plan(pricing, stage, focus, loadout):
    """Replay the identical order at the candidate's actual quotes, stopping when unaffordable."""
    purchases = {}
    budget = stage["budgetGold"] if loadout == "budget" else 0
    buying = [focus] * stage["attackInvestment"] + ["defense"] * stage["defense"]
    for attribute in buying:
        candidate = {**purchases, attribute: purchases.get(attribute, 0) + 1}
        if purchase_cost(pricing, candidate) > budget:
            break
        purchases = candidate
    spent = purchase_cost(pricing, purchases)
    next_point = buying[sum(purchases.values())] if sum(purchases.values()) < len(buying) else focus
    quote = purchase_cost(pricing, {**purchases, next_point: purchases.get(next_point, 0) + 1}) - spent
    return purchases, spent, budget, {"attribute": next_point, "price": quote, "shortfall": max(0, spent + quote - budget)}


def conditions(pricing, stage, stages, focus, loadout, distance):
    purchases, spent, budget, quote = buying_plan(pricing, stage, focus, loadout)
    defense = {"defense": purchases["defense"]} if purchases.get("defense") else {}
    start = {"heroLevel": stage["heroLevel"], "budgetGold": budget, "skillRanks": stage["skillRanks"],
             "purchases": purchases, "targetRole": stages["targetRole"], "targetPurchases": defense,
             "casterIncoming": stages["casterIncoming"]}
    if distance is not None:
        start["distance"] = distance
    return start, {"stage": stage["id"], "level": stage["heroLevel"], "loadout": loadout, "budgetGold": budget,
                   "purchases": purchases, "spentGold": spent, "unspentGold": budget - spent, "nextPurchase": quote,
                   "targetPurchases": defense, "specializations": {}}


def replay_cases(rules, role, config, defaults, stages, distance, include_events):
    key = role["id"]
    pricing = rules["attributePurchases"]["pricing"]["value"]
    suggested = config["startState"]["purchases"]
    focus = max(("strength", "wisdom"), key=lambda attr: suggested.get(attr, 0))
    combinations = verify_combinations(role)
    if (config["role"] != key or len(role["skills"]) != 8
            or set(named(role["skills"])) != set().union(*combinations)):
        raise ValueError(f"{key}: unexpected skills or scenario")
    for stage in stages["stages"]:
        for profile in PROFILES:
            start, standard = conditions(pricing, stage, stages, focus, profile, distance)
            script = {"execution": config["execution"], "startState": start}
            for combo in combinations:
                branch = build_id(role, combo)
                for opponent in defaults["opponents"]:
                    for delay in defaults["delayProfiles"]:
                        raw = case_report(rules, defaults, config, combo, opponent, delay,
                                          script=script, replay_type=replay_type(key))
                        # A retreating target can walk out of melee reach even though an ordinary
                        # player could follow. Preserve the stationary trace and measure the difference.
                        follow_damage = None
                        if role["basicAttack"]["id"] == "vanilla_melee":
                            follow = {**script, "startState": {**start, "approachPerTick": 0.10}}
                            trial = case_report(rules, defaults, config, combo, opponent, delay,
                                                script=follow, replay_type=replay_type(key))
                            follow_damage = trial["targetStats"]["health"] - trial["targetHpAfter"]
                        recipient = raw.get("supportReference", "self")
                        support = [e for e in raw["events"] if e.get("target") == recipient]
                        result = {**standard, "branch": branch, "combination": combo, "opponent": opponent,
                                  "delay": delay, "skillRanks": raw["ranks"], "distance": raw["initial"]["distance"],
                                  "actorHp": raw["actorStats"]["health"], "targetHp": raw["targetStats"]["health"],
                                  "actorStats": raw["actorStats"], "targetStats": raw["targetStats"],
                                  "supportReference": recipient, "followDamageHp": follow_damage,
                                  "newShieldHp": sum(e.get("newShieldHp", 0) for e in support),
                                  "overhealHp": sum(e.get("overhealHp", 0) for e in support),
                                  "damageHp": raw["targetStats"]["health"] - raw["targetHpAfter"],
                                  "ehpMixed": mixed_ehp(raw["actorStats"]), "delta": None,
                                  "guardContributionHp": raw.get("guardContributionHp", 0),
                                  "gaps": [f"{gap} · {value['reason']}" for gap, value in raw["coverageGaps"].items()]}
                        if include_events:
                            result["timeline"] = raw["events"]
                        for metric in METRICS:
                            if metric in raw:
                                result[metric] = raw[metric]
                            if result[metric] is not None:
                                if not isfinite(result[metric]):
                                    raise ValueError(f"Non-finite {key} {branch} {metric}")
                                result[metric] = round(result[metric], 5)
                        yield result


def key_of(case):
    return tuple(case[k] for k in ("stage", "loadout", "branch", "opponent", "delay"))


def delta_values(row, base):
    return {key: None if row[key] is None or base[key] is None else round(row[key] - base[key], 5)
            for key in METRICS}


def focus_cases(role):
    return [c for c in role["cases"] if (c["stage"], c["loadout"], c["opponent"], c["delay"])
            == ("terminal", "budget", "solo", "human_default")]


def summarize(role):
    entries = focus_cases(role)
    role["extremes"] = {}
    for metric in AXES:
        cases = [c for c in entries if c[metric] is not None]
        if not cases:
            role["extremes"][metric] = None
            continue
        lo, hi = min(c[metric] for c in cases), max(c[metric] for c in cases)
        low = [c["branch"] for c in cases if c[metric] == lo]
        high = [c["branch"] for c in cases if c[metric] == hi]
        role["extremes"][metric] = {"min": lo, "minBranches": low, "max": hi, "maxBranches": high,
                                     "median": median(c[metric] for c in cases)}
        if hi - lo > 0.5 * hi and hi >= (0.5 if metric == "controlActionSeconds" else 50):
            role["warnings"].append(f"三级 · {METRICS[metric][0]}的分支差超过最高读数的一半，需核对触发条件。")
    if any(c["firstLethalTick"] is not None for c in entries):
        role["warnings"].append("三级 · 部分分支提前击杀，6 秒有效伤害受目标生命上限截断。")
    if not any(c["damageHp"] for c in entries):
        role["warnings"].append("三级 · 终局常规轨未命中，请核对施法距离与动作条件。")
    if any(c["followDamageHp"] is not None and c["followDamageHp"] - c["damageHp"] > c["targetHp"] * .20
           for c in entries):
        role["warnings"].append("三级 · 允许直线追身后有分支多造成超过目标 20% 生命的伤害，站位对结论影响较大。")


def percentile_rank(value, pool):
    if value is None or not pool:
        return None
    less = sum(1 for item in pool if item < value)
    equal = sum(1 for item in pool if item == value)
    if len(pool) == 1:
        return 100.0
    return round(100.0 * (less + 0.5 * (equal - 1)) / (len(pool) - 1), 1)


def cross_archetype_summary(rules, roles, stages):
    """Cross-archetype six-dimension snapshot (damage, sustained, control, support, survival, mobility)."""
    target_id = stages["targetRole"]
    target_spec = named(rules["roles"])[target_id]
    terminal = next(s for s in stages["stages"] if s["id"] == "terminal")
    ref_stats = level_stats(target_spec, terminal["heroLevel"])
    ref_hp = ref_stats["health"]
    ref_ehp = ref_stats["ehpMixed"]

    def normalized(raw_map):
        return {
            "burstPct": round(100.0 * raw_map["burstHp"] / ref_hp, 2) if raw_map["burstHp"] is not None else None,
            "sustainedPct": round(100.0 * (raw_map["sustainedHpPerSecond"] * 6.0) / ref_hp, 2)
            if raw_map["sustainedHpPerSecond"] is not None else None,
            "controlActionSeconds": raw_map["controlActionSeconds"],
            "supportPct": round(100.0 * raw_map["effectiveSupportHp"] / ref_hp, 2)
            if raw_map["effectiveSupportHp"] is not None else None,
            "survivalRatio": round(raw_map["ehpMixed"] / ref_ehp, 3) if raw_map["ehpMixed"] is not None else None,
            "mobilityBlocks": raw_map["mobilityBlocks"],
        }

    role_rows = {}
    pools = {axis[0]: [] for axis in COMPARE_AXES}
    for role_id, role in roles.items():
        entries = focus_cases(role)
        raw_med = {}
        for key, *_ in COMPARE_AXES:
            vals = [c[key] for c in entries if c.get(key) is not None]
            raw_med[key] = round(median(vals), 3) if vals else None
            if raw_med[key] is not None:
                pools[key].append(raw_med[key])
        role_rows[role_id] = {
            "role": role_id,
            "name": role["name"],
            "archetype": role["archetype"],
            "distance": entries[0]["distance"] if entries else None,
            "raw": raw_med,
            "budget": normalized(raw_med),
        }

    roster_medians = {key: round(median(vals), 3) if vals else None for key, vals in pools.items()}
    for row in role_rows.values():
        pcts = {}
        deltas = {}
        strengths = []
        for key, label_name, *_ in COMPARE_AXES:
            val = row["raw"][key]
            pct = percentile_rank(val, pools[key])
            pcts[key] = pct
            deltas[key] = round(val - roster_medians[key], 3) if val is not None and roster_medians[key] is not None else None
            if pct is not None and pct >= 75.0 and val is not None and val > 0:
                strengths.append(label_name)
        row["percentiles"] = pcts
        row["deltaFromRoster"] = deltas
        row["strengths"] = strengths

    by_arch = {}
    for row in role_rows.values():
        by_arch.setdefault(row["archetype"], []).append(row)
    archetypes = []
    for arch, members in sorted(by_arch.items()):
        med_map = {}
        range_map = {}
        for key, *_ in COMPARE_AXES:
            vals = [m["raw"][key] for m in members if m["raw"][key] is not None]
            med_map[key] = round(median(vals), 3) if vals else None
            range_map[key] = [round(min(vals), 3), round(max(vals), 3)] if vals else None
        archetypes.append({
            "archetype": arch,
            "count": len(members),
            "roles": [m["name"] for m in sorted(members, key=lambda m: m["name"])],
            "median": med_map,
            "range": range_map,
            "budgetMedian": normalized(med_map),
        })

    return {
        "basis": "终局（Lv20）同金预算、独自出手、默认反应，八套终局分支中位数；按 ADR 0011 折算参考脆皮最大生命预算点与混合有效生命倍率，不合并为单一战力总分。",
        "reference": {
            "role": target_id,
            "name": roles[target_id]["name"] if target_id in roles else target_id,
            "level": terminal["heroLevel"],
            "health": round(ref_hp, 2),
            "ehpMixed": round(ref_ehp, 2),
        },
        "axes": [
            {"key": k, "label": lbl, "unit": unit, "budgetKey": bkey, "budgetUnit": bunit}
            for k, lbl, unit, bkey, bunit in COMPARE_AXES
        ],
        "rosterMedians": roster_medians,
        "archetypes": archetypes,
        "roles": role_rows,
    }


def condition_probes(rules, defaults, configs):
    """Run the versioned exceptions separately. Never pool them with the unprepared APL."""
    scripts = []
    for hero, spec in named(rules["roles"]).items():
        if hero in UNMODELED:
            continue
        config = configs[hero]
        for scenario in config["scripted"]:
            combination = next(row for row in verify_combinations(spec)
                               if set(scenario["applicableBuilds"]).issubset(row))
            for delay in defaults["delayProfiles"]:
                raw = case_report(rules, defaults, config, combination, scenario["opponentCondition"], delay,
                                  script=scenario, replay_type=replay_type(hero))
                scripts.append({"role": hero, "branch": build_id(spec, combination), "scenario": scenario, **raw})

    shared = load(SCENARIOS / "multi-target.json")
    fields = {**shared, **load(SCENARIOS / "multi-target-113.json")}
    probes = multi_target(rules, defaults, configs, shared)
    probes += multi_target_formation(rules, defaults, configs, fields, {key: replay_type(key) for key in configs})
    # The raw rows are direct with/without differences for the same initial state.
    # Do not present assumed conditional hit rates as measured probabilities.
    multi = [{"role": row["role"], "skill": row["skill"], "scene": row["scene"],
              "combination": row["combination"], "outcomes": [
                  {"affected": effect["affected"], **effect["raw"],
                   "committed": any(e["event"] == "committed" and e.get("skill") == row["skill"]
                                    for e in effect["withSkill"])}
                  for effect in row["outcomes"]]} for row in probes]
    return {"scripts": scripts, "multiTarget": multi, "scenes": shared["scenes"],
            "definitions": shared["probes"] + fields["probes"]}


def evaluate(snapshot_path, baseline_path=None, distance=None):
    rules, identity = snapshot(snapshot_path)
    base, old = snapshot(baseline_path) if baseline_path is not None else (None, None)
    defaults = load(SCENARIOS / "_defaults.json")
    stages = load(SCENARIOS / "roster-114-stages.json")
    base_roles = named(base["roles"]) if base is not None else {}
    names = load(MODELS.parents[2] / "src/main/resources/assets/myriad/lang/zh_cn.json")
    roles = {}
    configs = {hero: load(SCENARIOS / f"{hero}.json") for hero in ROSTER}
    for spec in rules["roles"]:
        key = spec["id"]
        if key in UNMODELED:
            continue
        config = configs[key]
        name, archetype, model = ROSTER[key]
        cases = list(replay_cases(rules, spec, config, defaults, stages, distance, True))
        baseline_gaps = []
        if base is not None:
            same_inputs = (base_roles[key] == spec and base_roles[stages["targetRole"]] == named(rules["roles"])[stages["targetRole"]]
                           and base["attributePurchases"] == rules["attributePurchases"]
                           and base["skillRules"] == rules["skillRules"]
                           and base["battlefield"]["controls"] == rules["battlefield"]["controls"])
            previous = cases if same_inputs else list(
                replay_cases(base, base_roles[key], config, defaults, stages, distance, False))
            lookup = {key_of(c): c for c in previous}
            baseline_gaps = sorted({gap for case in previous for gap in case["gaps"] if "旧快照缺字段" in gap})
            for case in cases:
                prior = lookup[key_of(case)]
                if prior["combination"] != case["combination"]:
                    raise ValueError(f"{key}: branch changed, cannot calculate paired differences")
                case["delta"] = delta_values(case, prior)
        role = {"name": name, "archetype": archetype, "model": model.__name__,
                "skillNames": {s["id"]: names.get(f"skill.myriad.{s['id']}", s["id"]) for s in spec["skills"]},
                "scenario": config["scenarioId"], "scenarioVersion": config["scenarioVersion"],
                "cases": cases, "levelStats": [level_stats(spec, n) for n in range(1, 21)],
                "gaps": sorted({gap for case in cases for gap in case["gaps"]}), "baselineGaps": baseline_gaps,
                "warnings": []}
        summarize(role)
        roles[key] = role
    missing = [UNMODELED[key] for key in identity["unmodeledRoles"]]
    notes = ["未纳入 L3 连招对照的角色为" + "、".join(missing) + "，缺少已验证的逐刻模型。"] if missing else []
    return {
        "formatVersion": SCHEMA, "snapshot": identity, "baseline": old, "scenarioSha256": scenario_digest(),
        "stages": stages["stages"], "basis": "L1 静态属性、冻结购点报价、L3 合成逐刻对照",
        "assumptions": {"distance": distance, "targetRole": stages["targetRole"],
                        "meleeFollowSensitivity": {"approachPerTick": .10, "stopDistance": 2.4},
                        "casterIncoming": stages["casterIncoming"], "windows": defaults["windows"],
                        "delayProfiles": defaults["delayProfiles"], "opponents": defaults["opponents"],
                        "supportTemplates": defaults["supportTemplates"]},
        "metrics": {k: {"label": v[0], "unit": v[1]} for k, v in METRICS.items()}, "roles": roles,
        "crossArchetype": cross_archetype_summary(rules, roles, stages),
        "conditionProbes": condition_probes(rules, defaults, configs),
        "warnings": notes + ["三级 · 仅作离线对照。全部读数受动作优先级、直线撤步与模型覆盖限制，尚需引擎和真人实战复核。",
                     "近战追身单独重放。仅在未施法、未位移且未选点的空闲刻朝目标移动最多 0.1 格，至相距 2.4 格停止。远程不适用。",
                     "新增护盾累计每次实际增加量，计入支援的只有消耗量。受援人按场景选自己或首名队友。"],
    }


def csv_rows(report):
    for role_id, role in report["roles"].items():
        for row in role["cases"]:
            cells = {"role": role_id, "name": role["name"], "archetype": role["archetype"]}
            for key, value in row.items():
                if key not in ("delta", "gaps", "timeline", "actorStats", "targetStats"):
                    cells[key] = json.dumps(value, ensure_ascii=False, separators=(",", ":")) if isinstance(value, (dict, list)) else value
            cells["gapCount"] = len(row["gaps"])
            cells["gaps"] = " / ".join(row["gaps"])
            cells.update({f"delta_{key}": (row["delta"] or {}).get(key) for key in METRICS})
            yield cells


def extrema_text(series):
    if not series:
        return "缺输入"
    if series["min"] == series["max"]:
        return f'{series["min"]:.2f}（同值）'
    return (f'{series["min"]:.2f} {"、".join(series["minBranches"])} → '
            f'{series["max"]:.2f} {"、".join(series["maxBranches"])}')


def condition_text(probes):
    labels = {
        "rivet.anchor_hold_outside_zone": "铆钉 · 有锚，阵外",
        "rivet.anchor_hold_inside_zone": "铆钉 · 有锚，阵内",
        "shuo.guard_from_rear": "朔 · 背面来伤",
        "shuo.guard_whiff": "朔 · 格挡，反击落空",
        "shuo.guard_contact": "朔 · 格挡，反击命中",
        "shuo.guard_perfect": "朔 · 完美格挡，反击命中",
    }
    lookup = {probe["scenario"]["scenarioId"]: probe for probe in probes["scripts"]
              if probe["delay"] == "human_default"}
    lines = ["", "## 特定条件下的收益", "",
             "以下仅取本次快照的独立脚本，沿用脚本各自的配点、来伤和距离，不并入前面的零预置极值。"
             "铆钉在无锚条件下不能发动固守协议。下表固定自锚有效，只切换阵内外。"
             "朔前两种正面来伤均在第 4 刻，完美格挡将首击改为第 1 刻，后续来伤保持不变。", "",
             "| 脚本 | 对敌总伤 | 自身损血 | 格挡或减伤 | 实际吸盾 |",
             "| --- | ---: | ---: | ---: | ---: |"]
    for key, label in labels.items():
        row = lookup[key]
        damage = row["targetStats"]["health"] - row["targetHpAfter"]
        lines.append(f'| {label} | {damage:.2f} | {row["incomingHealthLostHp"]:.2f} | '
                     f'{row["guardContributionHp"]:.2f} | {row["actualAbsorbedHp"]:.2f} |')
    skills = {p["skill"] for p in probes["multiTarget"]}
    lines.extend(["", f'JSON 的 `conditionProbes` 单列 {len(lookup)} 个情境脚本、两种延迟。'
                  f'另有 {len(skills)} 项技能的 {len(probes["multiTarget"])} 组多目标探针。'
                  "每组按 1、2、3 人改变受影响人数，比较相同初态下有无该技能的净增量。"
                  "留场时间与站位为场景假设。未发动的技能在对应行注明，不能按实战零收益解读。", ""])
    return lines


def markdown(report):
    roles = report["roles"]
    n = sum(len(role["cases"]) for role in roles.values())
    lines = ["# 樱隙前线 3v3 角色对照", "",
             f"共 {len(roles)} 位角色、每人 8 套分支、{n} 条合成轨迹。"
             "分支码三位依次表示被动、主要技能和终极技能，字母顺序按快照中的互斥组。", ""]
    for label, info in (("本次", report["snapshot"]), ("对照", report["baseline"])):
        if info:
            dirty = "（含未提交更改）" if info["sourceDirty"] else ""
            lines.append(f"- {label}源码 `{info['sourceSha']}`{dirty}，规则 `{info['rulesSha256']}`。")
    lines.extend([f"- 场景与离线模型摘要 `{report['scenarioSha256']}`。", "",
                  "## 如何读表", "",
                  "按相同等级的落霞作为目标，满血满蓝、正向起手、无预置层数、直线撤步。"
                  "独自出手与队友先控 20 刻分别回放，净控制扣除先控重叠部分。常规额外延迟为选点 4 刻、判断 2 刻。"
                  "伤害限于目标实际生命，提前击杀会截断 6 秒均伤。有效支援只计非溢出治疗、实际消耗护盾及已建模减伤。"
                  "混合有效生命按物理和法术各半、无穿透、无临时增益折算。位移为窗口内已建模技能的逐刻路程。", "",
                  "等级、价格与购点来自同一份快照。预算对照先购买场景指定的主攻属性，再买防御，"
                  "保留余额，未选专精。目标仅买同档防御。预算是冻结试算条件，实际收入及购买时点另核。"
                  "每一案的时点、起始距离、加点及未建模条件见 JSON。数值 0 表示本轨未产生相应贡献，"
                  "首次致死为空表示窗口内未击杀。", ""])
    distance = report["assumptions"]["distance"]
    if distance is None:
        lines.append("起始距离按角色原有连招场景设置，各角色距离不同。统一起距可另用 `--distance 2.4` 复跑。")
    else:
        lines.append(f"本组统一使用 {distance:g} 格起始距离。")
    lines.extend(["", "## 终局同金、独自出手、常规延迟", "",
                  "各指标独立列出本次脚本触及的低值和高值，保留并列分支。", "",
                  "| 角色 | 距离（格） | 1.5 秒伤害 | 6 秒均伤 | 净控制（秒） | 有效支援（HP） | 混合有效生命 |",
                  "| --- | ---: | --- | --- | --- | --- | ---: |"])
    for role in roles.values():
        sample = focus_cases(role)[0]
        cells = [role["name"], f'{sample["distance"]:g}']
        cells.extend(extrema_text(role["extremes"][metric]) for metric in AXES)
        cells.append(f'{sample["ehpMixed"]:.1f}')
        lines.append("| " + " | ".join(cells) + " |")
    cross = report.get("crossArchetype")
    if cross:
        ref = cross["reference"]
        lines.extend([
            "", "## 跨定位横向总览（六类子原型）", "",
            f'{cross["basis"]} 参考脆皮为 {ref["name"]}（Lv{ref["level"]} 零购 {ref["health"]:.0f} HP / {ref["ehpMixed"]:.0f} 混合 EHP）。',
            "",
            "| 定位 | 人数 | 1.5 秒爆发（HP） | 6 秒均伤（HP/s） | 净控制（秒） | 有效支援（HP） | 混合生存（HP / 倍率） | 技能位移（格） |",
            "| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: |",
        ])
        for item in cross["archetypes"]:
            m = item["median"]
            b = item["budgetMedian"]
            lines.append(
                f'| {item["archetype"]} | {item["count"]} | {m["burstHp"]:.1f} | {m["sustainedHpPerSecond"]:.1f} | '
                f'{m["controlActionSeconds"]:.2f} | {m["effectiveSupportHp"]:.1f} | '
                f'{m["ehpMixed"]:.0f} ({b["survivalRatio"]:.2f}×) | {m["mobilityBlocks"]:.1f} |'
            )
        lines.extend([
            "", "## 全阵容跨定位六维对照（八分支中位数）", "",
            "数值格式为原始读数（括号内为全阵容百分位 0–100%）。各维度独立并列，便于跨定位核对强项与代价。", "",
            "| 角色 | 定位 | 爆发（%脆皮血） | 6 秒输出（%脆皮血） | 净控制（秒） | 有效支援（%脆皮血） | 混合生存（×脆皮EHP） | 位移（格） | 前 25% 强项 |",
            "| --- | --- | ---: | ---: | ---: | ---: | ---: | ---: | --- |",
        ])
        for row in sorted(cross["roles"].values(), key=lambda r: (r["archetype"], r["name"])):
            raw, b, p = row["raw"], row["budget"], row["percentiles"]
            tags = "、".join(row["strengths"]) if row["strengths"] else "均衡"
            lines.append(
                f'| {row["name"]} | {row["archetype"]} | '
                f'{raw["burstHp"]:.0f} ({b["burstPct"]:.0f}%, P{p["burstHp"]:.0f}) | '
                f'{raw["sustainedHpPerSecond"]:.1f} ({b["sustainedPct"]:.0f}%, P{p["sustainedHpPerSecond"]:.0f}) | '
                f'{raw["controlActionSeconds"]:.2f} (P{p["controlActionSeconds"]:.0f}) | '
                f'{raw["effectiveSupportHp"]:.0f} ({b["supportPct"]:.0f}%, P{p["effectiveSupportHp"]:.0f}) | '
                f'{raw["ehpMixed"]:.0f} ({b["survivalRatio"]:.2f}×, P{p["ehpMixed"]:.0f}) | '
                f'{raw["mobilityBlocks"]:.1f} (P{p["mobilityBlocks"]:.0f}) | {tags} |'
            )
    lines.extend(["", "## 近战追身敏感度", "",
                  "终局同金、独自出手、常规延迟。各列为八套分支中位数。只改变普通移动，"
                  "每个空闲刻最多前进 0.1 格，至相距 2.4 格停止。此处不含地形、避让与玩家反应。", "",
                  "| 角色 | 原轨 6 秒伤害 | 追身 6 秒伤害 | 逐分支差值中位数 |",
                  "| --- | ---: | ---: | ---: |"])
    for role in roles.values():
        cases = [c for c in focus_cases(role) if c["followDamageHp"] is not None]
        if cases:
            lines.append(f'| {role["name"]} | {median(c["damageHp"] for c in cases):.2f} | '
                         f'{median(c["followDamageHp"] for c in cases):.2f} | '
                         f'{median(c["followDamageHp"] - c["damageHp"] for c in cases):+.2f} |')
    lines.extend(["", "## 三阶段同金与零购买", "",
                  "取独自出手、常规延迟下八套分支的 6 秒均伤中位数（HP/s）。每格依次列零购买和预算购点。", "",
                  "| 角色 | " + " | ".join(f'Lv{s["heroLevel"]} · {s["budgetGold"]} 金' for s in report["stages"]) + " |",
                  "| --- | ---: | ---: | ---: |"])
    for role in roles.values():
        cells = [role["name"]]
        for stage in report["stages"]:
            rows = [row for row in role["cases"] if row["stage"] == stage["id"]
                    and row["opponent"] == "solo" and row["delay"] == "human_default"]
            values = [median(r["sustainedHpPerSecond"] for r in rows if r["loadout"] == profile)
                      for profile in PROFILES]
            cells.append(" → ".join(f"{value:.2f}" for value in values))
        lines.append("| " + " | ".join(cells) + " |")
    if report["baseline"]:
        lines.extend(["", "## 同输入变化", "",
                      "各项为全部配对场景中绝对变化最大的一项，保留增减方向。变化量为本次减去基线。", "",
                      "| 角色 | 1.5 秒伤害 | 6 秒均伤 | 净控制（秒） | 有效支援（HP） | 新增护盾（HP） | 混合有效生命 |",
                      "| --- | ---: | ---: | ---: | ---: | ---: | ---: |"])
        for role in roles.values():
            cells = [role["name"]]
            for key in (*AXES, "newShieldHp", "ehpMixed"):
                values = [r["delta"][key] for r in role["cases"] if r["delta"][key] is not None]
                cells.append(f"{max(values, key=abs):+.2f}" if values else "缺输入")
            lines.append("| " + " | ".join(cells) + " |")
    lines.extend(condition_text(report["conditionProbes"]))
    lines.extend(["", "## 覆盖与复核线索", "", *report["warnings"], "",
                  "下列提醒不阻断保存、构建、试玩、合并或发布。", ""])
    for role in roles.values():
        lines.extend([f'### {role["name"]}', "", *[f"- {text}" for text in (*role["warnings"], *role["gaps"])], ""])
        if role["baselineGaps"]:
            lines.extend(["对照版本的补充假设", "", *[f"- {text}" for text in role["baselineGaps"]], ""])
    return "\n".join(lines)


def write_reports(report, out):
    from roster_view import render

    out.mkdir(parents=True, exist_ok=True)
    (out / "roster.json").write_text(json.dumps(report, ensure_ascii=False, separators=(",", ":"), allow_nan=False)
                                     + "\n", encoding="utf-8")
    (out / "roster.md").write_text(markdown(report), encoding="utf-8")
    with (out / "roster.csv").open("w", encoding="utf-8-sig", newline="") as file:
        writer = csv.DictWriter(file, fieldnames=next(csv_rows(report)).keys())
        writer.writeheader()
        writer.writerows(csv_rows(report))
    (out / "roster.html").write_text(render(report), encoding="utf-8")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--snapshot", type=Path, required=True)
    parser.add_argument("--baseline", type=Path, help="Optional paired source snapshot")
    parser.add_argument("--out", type=Path, default=Path("build/balance/roster"))
    parser.add_argument("--distance", type=float, help="Override all role start distances in blocks")
    args = parser.parse_args()
    if args.distance is not None and not (isfinite(args.distance) and args.distance >= 0):
        parser.error("distance must be finite and nonnegative")
    report = evaluate(args.snapshot, args.baseline, args.distance)
    write_reports(report, args.out)
    count = sum(len(role["cases"]) for role in report["roles"].values())
    print(f'{len(report["roles"])} heroes, {count} replay cases, {report["snapshot"]["rulesSha256"]}, {args.out}')


if __name__ == "__main__":
    main()
