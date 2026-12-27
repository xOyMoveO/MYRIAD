"""Validate and pair L4 server trials. No dependencies outside the standard library."""

import argparse
import csv
import hashlib
import json
from collections import Counter, defaultdict
from math import isclose, isfinite
from pathlib import Path
from statistics import median


STAGES = {4: (2, 1, 1, 1, 1), 12: (4, 3, 3, 4, 2), 20: (5, 5, 5, 7, 3)}
NAMES = dict(yingxiao="夜影", tianxing="天刑", fenjue="焚诀", xuanchen="墨尘", sulan="素岚",
             lingyuan="凌渊", hanze="寒泽", qingluo="青萝", chixiao="赤霄", yunsheng="云笙",
             shuo="朔", keheng="刻衡", yike="伊珂", rivet="铆钉", luoxia="落霞", cendu="岑渡", jie="界",
             qinuo="奇诺", yinzhe="殷蛰", huzuo="诡戏双生")
KEY = ("role", "level", "branch", "specialization", "points", "distance")
METRICS = ("hpLoss30", "hpLoss120", "controlTicks", "actionDelay", "selfAbsorb", "allyAbsorb",
           "selfPeakShield", "allyPeakShield", "selfMaxHp", "selfRecovered", "allyRecovered",
           "selfHpSpent", "allyHpSpent", "selfEndPct", "allyEndPct", "manaUsedPct",
           "displacement", "finalMana", "basicStarts", "sweetReleases", "targetTravel")
CHOICES = {"pursuit": "armor_pierce", "blessing": "magic_pierce", "lightfoot": "flurry",
           "spirit_armor": "steelbone", "breath": "combo"}
EXPERIMENTS = {"strafe": "range", "late": "strafe", "basic": "candidate", "burst": "candidate"}
RESULTS = {"started", "unconfirmed", "RECOVERING", "COOLDOWN", "MANA", "UNLEARNED", "POINT",
           "ATTACK_TARGET", "TARGET", "LINK", "CHANNEL", "STUN", "ROOT", "SILENCE"}


def require(ok, message):
    if not ok:
        raise ValueError(message)


def valid(value):
    return type(value) in (float, int) and isfinite(value) and value >= 0


def digest(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def parse_snapshot(path):
    if path is None:
        return None, None
    snap = json.loads(path.read_text(encoding="utf-8"))
    require(snap.get("formatVersion") == 3, "expected a version 3 snapshot")
    rules = snap["rules"]
    compact = json.dumps(rules, ensure_ascii=False, sort_keys=True, separators=(",", ":"), allow_nan=False)
    require(hashlib.sha256(compact.encode()).hexdigest() == snap["rulesSha256"], "snapshot digest mismatch")
    meta = {k: snap[k] for k in ("sourceSha", "sourceDirty", "rulesSha256", "formatVersion")}
    meta.update(file=path.name, sha256=digest(path))
    return rules, meta


def blocked_speed_point(rules, attributes, level, option, points):
    """Match buy(): select after the unlock purchase, then compare capped values at each paid rank."""
    purchases = rules["attributePurchases"]
    gains = purchases["permanentGain"]["value"]
    specs = purchases["specializations"]["value"]
    choice = specs["options"][option]
    if choice["attribute"] != "speed":
        return None
    base = attributes["attackSpeed"]["value"][level - 1]

    def speed(rank, selected):
        bonus = choice["improved" if rank >= specs["upgradeRank"] else "initial"] if selected else 0
        return min(gains["attackSpeedMax"], base + rank * gains["attackSpeedPerPoint"] + bonus)

    for paid in range(points):
        selected = option == "flurry" and paid >= specs["unlockRank"]
        if speed(paid + 1, selected) == speed(paid, selected):
            return paid + 1
    return None


def index_trials(header, rules=None):
    profile = header["profile"]
    require(header["event"] == "begin" and header["format"] == 2, "unsupported trial format")
    require(profile in {"smoke", "core", "range", "full", *EXPERIMENTS}, "unknown experiment profile")
    burst, moving = profile == "burst", profile in ("strafe", "late")
    require(header["window"] == 120 and header["burstWindow"] == 30
            and header["pressureInterval"] == (40 if burst else 20)
            and header.get("hitsPerPulse", 1) == (2 if burst else 1)
            and header.get("aimDelay", 0) == (5 if moving else 0)
            and header.get("sweetDelay", 0) == (8 if profile == "late" else 0)
            and header.get("movingTarget", False) == moving
            and header["pressureRawFraction"] == .15 and header["ally"] == header["target"] == "luoxia",
            "changed protocol needs its own analysis")
    roles = header["roles"]
    specs = header["specializations"]
    require(roles and len(roles) == len(set(roles)) and len(specs) == len(set(specs)), "duplicate role or choice")
    expected = set()
    for level in ([12] if profile == "smoke" else STAGES):
        for role in roles:
            for branch in ((0, 7) if profile == "smoke" else range(8)):
                expected.add((role, level, branch, "none", 0, 7.5 if moving or profile == "range" else 2.5))
                if level >= 12 and profile == "full":
                    for spec in specs:
                        expected.add((role, level, branch, spec, 4 if level == 12 else 8, 2.5))
    exclusions = header.get("exclusions", [])
    require(isinstance(exclusions, list) and (not exclusions or profile == "full"), "invalid exclusions")
    blocked = {}
    for entry in exclusions:
        require(isinstance(entry, dict) and entry.get("reason") == "attack_speed_cap"
                and all(k in entry for k in KEY), "invalid exclusion record")
        key = tuple(entry[k] for k in KEY)
        point = entry.get("blockedPoint")
        require(type(entry["branch"]) is int and key in expected and key not in blocked
                and entry["specialization"] in ("flurry", "lightfoot")
                and type(point) is int and 1 <= point <= entry["points"], "invalid or duplicate speed exclusion")
        blocked[key] = point
    for (role, level, _, spec, points, distance), point in blocked.items():
        require(all(blocked.get((role, level, b, spec, points, distance)) == point for b in range(8)),
                "speed exclusions must agree across all eight branches")
    if rules and profile == "full":
        attributes = {r["id"]: r["attributes"] for r in rules["roles"]}
        predicted = {}
        for key in expected:
            role, level, _, spec, points, _ = key
            if points:
                point = blocked_speed_point(rules, attributes[role], level, spec, points)
                if point is not None:
                    predicted[key] = point
        require(blocked == predicted, "attack speed exclusions differ from the snapshot")
    expected.difference_update(blocked)
    require(header["count"] == len(expected), "header count does not reflect the experiment design")
    return expected


def check_against_snapshot(row, rules):
    roles = {r["id"]: r for r in rules["roles"]}
    role = roles[row["role"]]
    branch, level = row["branch"], row["level"]
    indices = [branch & 1, 2, 3, 4 + (branch >> 1 & 1), 6 + (branch >> 2 & 1)]
    ranks = {role["skills"][i]["id"]: n for i, n in zip(indices, STAGES[level])}
    require(ranks == row["skills"], "skill selection or ranks differ from the snapshot")
    target = roles["luoxia"]["attributes"]
    for key, attr in (("targetHp", "health"), ("targetArmor", "physicalDefense"), ("targetResistance", "magicResistance")):
        require(isclose(row[key], target[attr]["value"][level - 1], abs_tol=.01), "target stats do not match")
    stats = role["attributes"]
    quoted = rules["attributePurchases"]
    pricing = quoted["pricing"]["value"]
    price = pricing["startingGold"]
    spent = 0
    for _ in range(row["points"]):
        spent += price
        den = pricing["stepDenominator"]
        price = (price * pricing["stepNumerator"] + den // 2) // den
    require(row["goldSpent"] == spent, "bad price")
    gains = quoted["permanentGain"]["value"]
    specs = quoted["specializations"]["value"]
    choice = row["specialization"]
    points = row["points"]
    spec = specs["options"].get(choice)
    track = spec["attribute"] if spec else None
    bonus = 0 if not spec else spec["improved" if points >= specs["upgradeRank"] else "initial"]
    attr_map = {"physical": "physicalAttack", "spell": "spellPower", "hp": "health", "mana": "mana",
                "armor": "physicalDefense", "resistance": "magicResistance", "attacksPerSecond": "attackSpeed"}
    expected = {k: stats[attr]["value"][level - 1] for k, attr in attr_map.items()}
    if track == "strength":
        expected["physical"] += points * gains["physicalAttackPerStrength"]
    if track == "wisdom":
        expected["spell"] += points * gains["spellPowerPerWisdom"]
    if track == "defense":
        # The two bodies receive a fraction of purchased HP, with the same defense per point.
        hp_scale = role["basicAttack"]["forms"]["value"]["hpGain"] if role["id"] == "huzuo" else 1
        expected["hp"] += points * gains.get("healthPerDefense", 0) * hp_scale
        expected["armor"] += points * gains["defensePerPoint"] + (bonus if choice == "steelbone" else 0)
        expected["resistance"] += points * gains["defensePerPoint"] + (bonus if choice == "spirit_armor" else 0)
    if track == "speed":
        speed = expected["attacksPerSecond"] + points * gains["attackSpeedPerPoint"]
        expected["attacksPerSecond"] = min(gains["attackSpeedMax"], speed + (bonus if choice == "flurry" else 0))
    for k, expected_value in expected.items():
        require(isclose(row["opening"][k], expected_value, abs_tol=.001), "opening " + k + " differs from snapshot")


def validate_trial(row, profile):
    require(row["event"] == "trial", "unexpected record")
    ticks = row["observedTicks"]
    death = row["lethalTick"]
    require(type(ticks) is int and 0 < ticks <= 120
            and (death == ticks or death is None and ticks == 120), "unexplained truncation")
    require((death is None) == (row["remainingHp"] > 0), "lethal marker and HP disagree")
    require(all(valid(row["opening"][k]) and row["opening"][k] > 0 for k in ("hp", "mana")),
            "missing opening HP or mana")
    require(valid(row["goldSpent"]) and bool(row["points"]) == bool(row["goldSpent"]), "invalid spend")
    require(row["inputs"] and all(0 < event["tick"] <= ticks for event in row["inputs"]), "input timing")
    require(all(isinstance(event[k], str) and event[k] for event in row["inputs"] for k in ("action", "result")),
            "unknown input record")
    normal_inputs = {"bow_press", "bow_release"} if row["role"] == "luoxia" else {"basic"}
    allowed = normal_inputs if profile == "basic" else normal_inputs | row["skills"].keys()
    require(all(event["action"] in allowed and event["result"] in RESULTS for event in row["inputs"]),
            "illegal action or receipt for selected branch")
    require(len(row["skills"]) == 5 and sum(row["skills"].values()) == sum(STAGES[row["level"]]),
            "skill budget")
    require(all(valid(row[k]) for k in ("goldSpent", "remainingHp", "displacement", "targetArmor",
                                        "targetResistance", "hpLoss30", "hpLoss120", "finalMana")), "invalid stat")
    require(row["finalMana"] <= row["opening"]["mana"] + .02, "mana exceeds opening maximum")
    expected = "" if profile == "basic" else "RRRQEW" if row["role"] == "shuo" and row["branch"] & 4 else "QWER"
    require(isinstance(row["rotation"], str) and sorted(row["rotation"]) == sorted(expected), "unknown rotation")
    hits = row["hpLossEvents"]
    if profile in EXPERIMENTS or "targetTravel" in row or "sweetReleases" in row:
        require(valid(row["targetTravel"]) and type(row["sweetReleases"]) is int
                and 0 <= row["sweetReleases"] <= sum(e["action"] == "bow_release" and e["result"] == "started"
                                                     for e in row["inputs"]), "invalid movement or sweet-spot data")
    require(all(0 < hit["tick"] <= ticks and valid(hit["loss"]) and isinstance(hit["skill"], str)
                for hit in hits), "invalid hit")
    for end in (30, 120):
        observed = sum(h["loss"] for h in hits if h["tick"] <= end)
        require(isclose(observed, row[f"hpLoss{end}"], abs_tol=.02), "hit tape drift")
    require(valid(row["targetHp"]) and row["targetHp"] > 0
            and row["remainingHp"] <= row["targetHp"] <= row["remainingHp"] + row["hpLoss120"] + .02,
            "invalid HP accounting")
    control = row["control"]
    require(all(valid(control[k]) and control[k] <= ticks for k in ("stun", "root", "silence", "any", "actionDelay"))
            and max(control["stun"], control["root"], control["silence"]) <= control["any"]
            <= control["stun"] + control["root"] + control["silence"], "invalid overlap")
    for pool in ("own", "ally"):
        values = row[pool]
        expected_start = .8 * row["opening"]["hp"] if pool == "own" else .65 * row["targetHp"]
        require(isclose(values["startHp"], expected_start, abs_tol=.002), "wrong starting pressure state")
        require(all(valid(values[k]) for k in ("startHp", "endHp", "hpSpent", "hpRecoveredIncludingRegen",
                                               "shieldAbsorbed", "peakShield", "pressureCount")), "invalid pressure pool")
        count = values["pressureCount"]
        require(type(count) is int and 0 <= count <= 6 and (death is not None or count == 6),
                "missing pressure hit")
        maximum = row["opening"]["hp"] if pool == "own" else row["targetHp"]
        require(values["endHp"] <= maximum + .02 and isclose(
            values["startHp"] + values["hpRecoveredIncludingRegen"] - values["hpSpent"],
            values["endHp"], abs_tol=.02), "inconsistent recipient HP")
        # This fixture uses an unskilled pressure source, without vulnerability or damage modifiers.
        require(values["hpSpent"] + values["shieldAbsorbed"] <= count * .15 * row["targetHp"] + .02,
                "damage received exceeds the scripted pressure")
    require(row["own"]["pressureCount"] == row["ally"]["pressureCount"], "unequal pressure counts")
    if death is None:
        require(sum(row[k]["hpSpent"] + row[k]["shieldAbsorbed"] for k in ("own", "ally")) > 0,
                "no pressure response")


def load_trials(path, snapshot=None):
    rules, identity = parse_snapshot(snapshot)
    lines = path.read_text(encoding="utf-8").splitlines()
    require(lines, "empty trial file")
    header = json.loads(lines[0])
    declared = header.get("rulesSha256")
    if declared is not None:
        require(isinstance(declared, str) and len(declared) == 64
                and set(declared) <= set("0123456789abcdef"), "malformed rulesSha256")
        if identity:
            require(declared == identity["rulesSha256"], "rulesSha256 mismatch with supplied snapshot")
    if rules:
        require(set(header["roles"]) == {r["id"] for r in rules["roles"]}, "roster changed")
        options = rules["attributePurchases"]["specializations"]["value"]["options"]
        require(set(header["specializations"]) == set(options), "specializations changed")
    expected = index_trials(header, rules)
    rows, invalid, seen = {}, [], set()
    ended = False
    for number, line in enumerate(lines[1:], 2):
        try:
            record = json.loads(line)
            if record["event"] == "end":
                require(number == len(lines) and record["count"] == len(expected), "end marker mismatch")
                ended = True
                continue
            key = tuple(record[k] for k in KEY)
            require(key in expected, "unexpected case")
            if key in seen:
                rows.pop(key, None)
                raise ValueError("duplicate case")
            seen.add(key)
            validate_trial(record, header["profile"])
            if rules:
                check_against_snapshot(record, rules)
            rows[key] = record
        except (IndexError, KeyError, ValueError, TypeError, AttributeError) as exc:
            invalid.append({"line": number, "reason": str(exc)})
    missing = sorted(expected - rows.keys())
    unverified = bool(header.get("exclusions")) and not (declared and identity)
    return rows, {"file": path.name, "sha256": digest(path), "snapshot": identity, "protocol": header,
                  "rulesVerified": bool(declared and identity),
                  "unverifiedExclusions": unverified,
                  "complete": ended and not invalid and not missing and not unverified,
                  "endSeen": ended, "acceptedRows": len(rows),
                  "invalid": invalid, "missing": missing}


def branch_id(n):
    return "".join("AB"[n >> bit & 1] for bit in range(3))


def flatten(row):
    own, ally = row["own"], row["ally"]
    started = [e for e in row["inputs"] if e["result"] == "started"]
    measured = bool(started or row["hpLossEvents"])
    return {**{k: row[k] for k in KEY}, "build": branch_id(row["branch"]), "goldSpent": row["goldSpent"],
            "selfMaxHp": row["opening"]["hp"],
            "selfPeakShield": own["peakShield"], "allyPeakShield": ally["peakShield"],
            "selfEndPct": own["endHp"] * 100 / row["opening"]["hp"],
            "allyEndPct": ally["endHp"] * 100 / row["targetHp"],
            "manaUsedPct": 100 * (1 - row["finalMana"] / row["opening"]["mana"]),
            "inputs": len(row["inputs"]), "started": len(started), "rotation": row["rotation"],
            "activationFailures": ",".join(e["action"] + "=" + e["result"]
                                           for e in row["inputs"] if e["result"] != "started"),
            "unattributedHp": sum(hit["loss"] for hit in row["hpLossEvents"] if not hit["skill"]),
            "basicStarts": sum(e["action"] in ("basic", "bow_release") for e in started),
            "sweetReleases": row.get("sweetReleases"), "targetTravel": row.get("targetTravel"),
            "observedTicks": row["observedTicks"], "lethalTick": row["lethalTick"], "targetHp": row["targetHp"],
            "hpLoss30": row["hpLoss30"] if measured else None, "hpLoss120": row["hpLoss120"] if measured else None,
            "controlTicks": row["control"]["any"], "actionDelay": row["control"]["actionDelay"],
            "rootTicks": row["control"]["root"], "silenceTicks": row["control"]["silence"],
            "stunTicks": row["control"]["stun"], "selfAbsorb": own["shieldAbsorbed"],
            "allyAbsorb": ally["shieldAbsorbed"], "selfRecovered": own["hpRecoveredIncludingRegen"],
            "allyRecovered": ally["hpRecoveredIncludingRegen"], "selfHpSpent": own["hpSpent"],
            "allyHpSpent": ally["hpSpent"], "pressureCount": own["pressureCount"],
            "displacement": row["displacement"], "finalMana": row["finalMana"]}


def coverage(rows):
    counts = defaultdict(Counter)
    for row in rows.values():
        for action in row["skills"]:
            counts[(row["role"], action)]["equipped"] += 1
        for event in row["inputs"]:
            entry = counts[(row["role"], event["action"])]
            entry["attempts"] += 1
            entry["started" if event["result"] == "started" else "other"] += 1
        for event in row["hpLossEvents"]:
            entry = counts[(row["role"], event["skill"] or "unattributed")]
            entry["lossEvents"] += 1
            entry["observedLoss"] += event["loss"]
    for (role, action), counter in sorted(counts.items()):
        yield dict(role=role, action=action, equippedTrials=counter["equipped"], attempts=counter["attempts"],
                   started=counter["started"], other=counter["other"], hpLossEvents=counter["lossEvents"],
                   attributedHp=counter.get("observedLoss"))


def paired(current, other, comparison, excluded=None, unavailable=()):
    for key, new in sorted(current.items()):
        hero, level, branch, option, points, distance = key
        if comparison == "specialization":
            if not points:
                continue
            lookup = hero, level, branch, "none", 0, distance
        elif comparison == "choice":
            if option not in CHOICES:
                continue
            lookup = hero, level, branch, CHOICES[option], points, distance
            if lookup in unavailable:
                continue  # The alternative is legal but has no same-budget first option at the cap.
        elif comparison == "range":
            if points or distance != 7.5:
                continue
            lookup = hero, level, branch, option, points, 2.5
        else:
            lookup = key
        old = other.get(lookup)
        reason = None
        if old is None:
            reason = "no_reference"
        elif comparison != "basic" and new["rotation"] != old["rotation"]:
            reason = "different_rotation"
        elif new["skills"] != old["skills"]:
            reason = "different_skills"
        elif comparison != "specialization" and new["goldSpent"] != old["goldSpent"]:
            reason = "different_gold"
        if reason:
            if excluded is not None:
                excluded.append({"comparison": comparison, "case": key, "reason": reason})
            continue
        after, before = flatten(new), flatten(old)
        result = {**{k: new[k] for k in KEY}, "comparison": comparison, "build": branch_id(branch),
                  "beforeChoice": old["specialization"], "beforeDistance": old["distance"],
                  "beforeGold": old["goldSpent"], "afterGold": new["goldSpent"],
                  "beforeLethal": old["lethalTick"], "afterLethal": new["lethalTick"],
                  "equalPressure": (before["pressureCount"] == after["pressureCount"]
                                    and before["targetHp"] == after["targetHp"]),
                  "samePressureTiming": comparison != "burst",
                  "equalTarget": all(old[k] == new[k] for k in ("targetHp", "targetArmor", "targetResistance")),
                  "fullWindows": before["observedTicks"] == after["observedTicks"] == 120}
        for metric in METRICS:
            a, b = after[metric], before[metric]
            result["delta_" + metric] = a - b if valid(a) and valid(b) else None
        yield result


def mid(items):
    values = [v for v in items if v is not None]
    return round(median(values), 3) if values else None


def grouped(flat_rows):
    groups = defaultdict(list)
    for row in flat_rows:
        groups[(row["role"], row["level"], row["specialization"], row["points"], row["distance"])].append(row)
    for (who, level, choice, rank, distance), rows in sorted(groups.items()):
        uncensored = [r for r in rows if r["observedTicks"] == 120]
        result = dict(role=who, level=level, specialization=choice, points=rank, distance=distance,
                      goldSpent=rows[0]["goldSpent"], sampleCount=len(rows), fullWindows=len(uncensored),
                      firstLifeKills=sum(r["lethalTick"] is not None for r in rows),
                      medianLethalTickIfKilled=mid(r["lethalTick"] for r in rows))
        for metric in METRICS:
            pool = rows if metric.startswith("hpLoss") else uncensored
            result[metric] = mid(r[metric] for r in pool)
        yield result


def write_table(path, records):
    with path.open("w", encoding="utf-8-sig", newline="") as stream:
        if records:
            writer = csv.DictWriter(stream, fieldnames=list(records[0]))
            writer.writeheader()
            writer.writerows(records)


def summary_text(info, groups, comparisons, evidence, excluded):
    data = info["candidate"]
    protocol = data["protocol"]
    accepted = data["acceptedRows"]
    status = "完整" if not excluded and all(sample["complete"] for sample in info.values()) else "部分"
    lines = [
        "# 全阵容受压试验",
        "",
        f"**{status}样本**　{protocol['profile']} · {accepted} / {protocol['count']} 组可用，"
        f"{len(data['invalid'])} 条异常记录，{len(data['missing'])} 个缺失组合。",
        "",
        "以下为 Fabric 服务器 L4 实测。固定输入脚本按实际分支施法，目标与受援队友为同级零购落霞。"
        "起手后允许技能位移，近战完成首轮输入后可步行靠近。测试只追踪目标第一条生命，"
        "前 30 刻和 120 刻的损血累计均封顶于实际致死时刻，包含目标曾恢复的生命。"
        "射程不足、顺序冲突与场景未满足会影响结果。",
        "",
        "## 零购对照",
        "",
        "同一角色各合法分支取中位数。控制为眩晕、沉默与禁锢的并集，缓时损失单列。"
        "控制和护盾只对观察满 120 刻的分支汇总，空白表示没有可比样本。",
        "",
        "| 等级 | 角色 | 组数 | 满窗 | 30 刻损血 | 首命累计损血 | 终结数 | 控制刻 | 缓时损失刻 | 自身吸盾 | 队友吸盾 |",
        "|---:|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|",
    ]

    def n(v):
        return f"{v:.1f}" if v is not None else ""

    for row in sorted(groups, key=lambda r: (r["level"], r["role"])):
        if row["points"]:
            continue
        who = NAMES.get(row["role"], row["role"])
        lines.append(f"| {row['level']} | {who} | {row['sampleCount']} | {row['fullWindows']} | "
                     f"{n(row['hpLoss30'])} | {n(row['hpLoss120'])} | {row['firstLifeKills']} | "
                     f"{n(row['controlTicks'])} | {n(row['actionDelay'])} | {n(row['selfAbsorb'])} | "
                     f"{n(row['allyAbsorb'])} |")
    lines += ["", "## 配对变化", ""]
    labels = {"revision": "候选减基线", "revision_range": "远距候选减远距基线", "range": "7.5 格减 2.5 格",
              "strafe": "横移加五刻观测延迟减远档静止", "late": "横移下延后放箭减首次观测甜区放箭",
              "basic": "只用普攻减完整轮转", "burst": "集中压力减均匀压力",
              "specialization": "单项购点并选专精减同分支零购", "choice": "同金同属性第二项专精减第一项"}
    for kind, text in labels.items():
        deltas = [r for r in comparisons if r["comparison"] == kind]
        if not deltas:
            continue
        lines.append(f"- {text}共 {len(deltas)} 对，双方都观察满 120 刻的有 "
                     f"{sum(r['fullWindows'] for r in deltas)} 对。")
    if not comparisons:
        lines.append("本轮没有满足同一角色、等级、分支和脚本条件的配对。")
    if excluded:
        lines += ["", f"有 {len(excluded)} 条记录未配对，原因和组合见 `summary.json` 的 `unpaired`。"]
    controls = [r for r in comparisons if r["comparison"] == "late" and r["role"] != "luoxia"
                and r["delta_hpLoss120"] is not None]
    if controls:
        drift = [r for r in controls if abs(r["delta_hpLoss120"]) > .01]
        lines += ["", "## 横移阴性对照", "",
                  f"除落霞外，{len(controls)} 对中有 {len(drift)} 对的损血差大于 0.01。"
                  "两轮在这些角色上采用相同脚本，出现波动时请复测后再归因。"]
        for r in sorted(drift, key=lambda x: -abs(x["delta_hpLoss120"]))[:10]:
            who = NAMES.get(r["role"], r["role"])
            lines.append(f"- {who} {r['level']} 级 {r['build']}，首命累计损血差 {r['delta_hpLoss120']:+.2f}。")
    lines += [
        "", "## 实验边界", "",
        "- `trials.csv` 保留原始窗口长度及外压次数。`pairs.csv` 中伤害差保留首次致死截断，"
        "`equalPressure` 只检查累计外压量，`samePressureTiming` 区分集中与均匀。"
        "控制、回复与护盾差以 `fullWindows` 为准。单专精行含该属性全部购点收益。",
        "- `actions.csv` 的起手只代表有服务端输入回执。实际损血以目标生命变化为准，"
        "事件来源可受同刻嵌套效果影响，未归属记录单列。只有护盾实际挡住外压才计入吸收值。"
        "回复包含自然恢复。技能未触发、非伤害技能及条件未满足时不补记推算值。",
        "- 近战与远程使用共同起始距离。横移组模拟了固定换向与瞄准滞后，"
        "其他条件中目标只受技能和物理作用影响。未覆盖主动规避、多人集火或全部特殊形态。"
        "这些结果不能单独推断胜率或决定平衡改动。",
        "- 指定快照时核对开场属性、购点与技能分支能否对应。未随运行记录规则摘要的历史样本"
        "只能说明开场条件相容，不能据此证明所有技能结算同版。",
        "", "## 来源", "",
    ]
    for label, dataset in info.items():
        if dataset is None:
            continue
        lines.append(f"- {label}　`{dataset['file']}`　{dataset['acceptedRows']} 组合　"
                     f"SHA-256 `{dataset['sha256']}`")
        if blocked := dataset["protocol"].get("exclusions"):
            check = "缺少配对快照，排除条件未核实。" if dataset["unverifiedExclusions"] else "已按配对快照逐点核验。"
            lines.append(f"  - 攻速达到上限，排除 {len(blocked)} 个无法购满的组合。{check}"
                         "具体分支与受阻点见 `protocol.exclusions`，不计入同预算专精配对。")
        if dataset.get("snapshot"):
            snap = dataset["snapshot"]
            verification = "已核验运行规则摘要。" if dataset["rulesVerified"] else "历史样本仅核对属性、购点和技能分支相容性。"
            lines.append(f"  - 指定快照 `{snap['file']}`，源码 `{snap['sourceSha']}`，"
                         f"规则 `{snap['rulesSha256']}`。{verification}")
    lines += ["", f"共 {sum(e['attempts'] for e in evidence)} 次输入，其中 "
              f"{sum(e['started'] for e in evidence)} 次获得起手回执。"
              "结果文件按样本内容校验，独立测试是否通过应再核对对应 GameTest XML。", ""]
    return "\n".join(lines)


def report(candidate, output, snapshot=None, baseline=None, baseline_snapshot=None, distant=None,
           baseline_distant=None, strafe=None, late=None, basic=None, burst=None):
    rows, main = load_trials(candidate, snapshot)
    require(main["protocol"]["profile"] in ("smoke", "core", "full"),
            "a report requires a near-distance rotation as the primary input")
    info = {"candidate": main}
    excluded = []
    unavailable = {tuple(entry[k] for k in KEY) for entry in main["protocol"].get("exclusions", [])}
    checks = [item for kind in ("specialization", "choice")
              for item in paired(rows, rows, kind, excluded, unavailable)]
    require(not baseline_distant or baseline and distant, "range baseline needs both baseline and range inputs")
    require(not baseline_snapshot or baseline, "baseline snapshot needs a baseline")
    if baseline is not None:
        before, info["baseline"] = load_trials(baseline, baseline_snapshot)
        require(main["protocol"]["profile"] == info["baseline"]["protocol"]["profile"]
                or {main["protocol"]["profile"], info["baseline"]["protocol"]["profile"]} == {"core", "full"},
                "incompatible profiles for revision comparison")
        checks.extend(paired(rows, before, "revision", excluded))
    if distant is not None:
        require(main["protocol"]["profile"] != "range", "compare a near run with the range run")
        long_rows, info["range"] = load_trials(distant, snapshot)
        require(info["range"]["protocol"]["profile"] == "range", "expected --range to use the range profile")
        require(main["protocol"].get("sourceId") == info["range"]["protocol"].get("sourceId"),
                "candidate and range come from different source identifiers")
        require(main["protocol"].get("rulesSha256") == info["range"]["protocol"].get("rulesSha256"),
                "candidate and range have different rulesSha256")
        checks.extend(paired(long_rows, rows, "range", excluded))
        if baseline_distant is not None:
            old_long, info["baselineRange"] = load_trials(baseline_distant, baseline_snapshot)
            old_header = info["baselineRange"]["protocol"]
            require(old_header["profile"] == "range"
                    and all(old_header.get(k) == info["baseline"]["protocol"].get(k)
                            for k in ("sourceId", "rulesSha256")), "invalid range baseline")
            checks.extend(paired(long_rows, old_long, "revision_range", excluded))
    reference = {"candidate": rows}
    if distant:
        reference["range"] = long_rows
    for name, path in (("strafe", strafe), ("late", late), ("basic", basic), ("burst", burst)):
        if path is None:
            continue
        source = EXPERIMENTS[name]
        require(source in reference, f"{name} requires {source}")
        samples, info[name] = load_trials(path, snapshot)
        require(info[name]["protocol"]["profile"] == name, "wrong sensitivity profile")
        require(info[name]["protocol"].get("sourceId") == main["protocol"].get("sourceId"),
                "sensitivity and candidate have different source identifiers")
        require(info[name]["protocol"].get("rulesSha256") == main["protocol"].get("rulesSha256"),
                "sensitivity and candidate have different rulesSha256")
        checks.extend(paired(samples, reference[source], name, excluded))
        reference[name] = samples
    trials = [flatten(r) for _, r in sorted(rows.items())]
    groups = list(grouped(trials))
    evidence = list(coverage(rows))
    counts = dict(Counter(c["comparison"] for c in checks))
    result = {"formatVersion": 1, "evidence": "L4", "datasets": info, "pairs": counts,
              "complete": not excluded and all(i["complete"] for i in info.values()), "groups": groups,
              "unpaired": excluded, "unpairedReasons": dict(Counter(e["reason"] for e in excluded))}
    output.mkdir(parents=True, exist_ok=True)
    write_table(output / "trials.csv", trials)
    write_table(output / "groups.csv", groups)
    write_table(output / "actions.csv", evidence)
    write_table(output / "pairs.csv", checks)
    write_table(output / "conditions.csv", [
        {"profile": name, **flatten(r)} for name, dataset in reference.items() if name != "candidate"
        for _, r in sorted(dataset.items())])
    (output / "summary.json").write_text(json.dumps(result, ensure_ascii=False, indent=2,
                                                   allow_nan=False) + "\n", encoding="utf-8")
    (output / "report.md").write_text(summary_text(info, groups, checks, evidence, excluded), encoding="utf-8")
    return result


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("candidate", type=Path)
    parser.add_argument("--snapshot", type=Path, help="check opening values against a supplied export")
    parser.add_argument("--baseline", type=Path)
    parser.add_argument("--baseline-snapshot", type=Path)
    parser.add_argument("--range", dest="distant", type=Path)
    parser.add_argument("--baseline-range", dest="baseline_distant", type=Path)
    for name in EXPERIMENTS:
        parser.add_argument("--" + name, type=Path)
    parser.add_argument("--output", type=Path, default=Path("build/reports/roster-pressure"))
    args = parser.parse_args()
    if args.baseline_snapshot and not args.baseline:
        parser.error("--baseline-snapshot needs --baseline")
    result = report(**vars(args))
    print(json.dumps({"complete": result["complete"], "pairs": result["pairs"], "datasets": {
        k: (v["acceptedRows"], v["protocol"]["count"]) for k, v in result["datasets"].items()}}))


if __name__ == "__main__":
    main()
