"""L1 purchase deltas and L2 scripted map income. No game launches or balance gates.

python tools/balance/replay/economy_audit.py --snapshot build/balance/balance-snapshot.json \
    --baseline before.json --out build/balance/economy-audit

Add --arena-3v3 <world>/myriad_arenas/3v3 to replay a Cherry map's declared tempo
and camp coordinates. Reads configuration only, never the save or any player data.
"""
from __future__ import annotations

import argparse
import hashlib
import json
import sys
from collections import Counter
from importlib import import_module
from math import dist
from pathlib import Path
from statistics import median

# Historical paired-release tools retain their command-line filenames.
if __package__:
    sys.path.insert(0, str(Path(__file__).resolve().parent))
from roster_pressure import parse_snapshot, digest

ledger = import_module("replay-economy")
rift = import_module("replay-mode-economy")
cherry = import_module("replay-cherry-114")
value = ledger.value
TICKS = ledger.TICKS
SCENARIOS = Path(__file__).resolve().parents[1] / "scenarios"
SCRIPTS = ("economy-cherry-v2.json", "economy-cherry-114.json", "economy-rift-v1.json")
CASES = ("S0", "S1", "S2", "S3")
# Freeze the inputs that used to require a particular archived #109 server log.
CAMP_SECONDS = {"small": 12, "medium": 19, "large_boss": 33}
TOWER_SECONDS = {1: 480, 3: 780}
MAP_CONFIGS = ("lane_layout", "monster_spawns", "match_tempo", "vein_spawns", "brush_zones", "minimap")


def check_output(directory: Path | None, output: Path):
    """Keep reports outside a supplied world, including when the output path is a symlink."""
    if directory is None:
        return
    source = directory.resolve()
    if source.name == "3v3" and source.parent.name == "myriad_arenas":
        source = source.parent.parent
    if output.resolve().is_relative_to(source):
        raise ValueError("Choose an output directory outside the supplied 3v3 world")


def read_arena(directory):
    """Only these six map files, with hashes of the exact bytes used by both runs."""
    if directory.is_symlink() or (directory.parent.name == "myriad_arenas" and directory.parent.is_symlink()):
        raise ValueError("Choose the actual 3v3 configuration directory")
    docs, hashes = {}, {}
    for key in MAP_CONFIGS:
        file = directory / f"myriad_{key}.json"
        if file.is_symlink():
            raise ValueError(f"Expected a regular 3v3 configuration file: {file.name}")
        if key == "match_tempo" and not file.exists():
            docs[key], hashes[file.name] = {}, None  # MatchArena.Profile.read makes this file optional.
            continue
        if not file.is_file():
            raise ValueError(f"Missing 3v3 configuration file: {file.name}")
        data = file.read_bytes()
        docs[key], hashes[file.name] = json.loads(data), hashlib.sha256(data).hexdigest()
    return docs, hashes


def mapped_cherry(raw, arena):
    """Make a separate ledger input. The snapshot, its hash and its 5v5 map stay untouched."""
    docs, hashes = arena
    battlefield = raw["battlefield"]
    reference = battlefield["maps"]["3v3"]
    lane = docs["lane_layout"]
    if (lane["enabledLanes"] != ["mid"] or lane["manualPaths"] != ["mid"]
            or sorted(lane["towerTiers"]) != [1, 3] or docs["vein_spawns"]["enabled"] is not False):
        raise ValueError("Cherry scenarios require a manual mid lane, tiers 1/3 and no veins")

    def indexed(rows, key, expected, label):
        result = {key(r): r for r in rows}
        if len(result) != len(rows) or set(result) != set(expected):
            raise ValueError(f"Duplicate or unsupported {label} in 3v3 map")
        for row in rows:
            if any(type(row.get(axis)) is not int for axis in "xyz"):
                raise ValueError(f"Invalid block position in {label}")
        return result

    path = lane["paths"]["mid"]
    ordered = indexed(path, lambda p: p["slot"], range(1, len(path) + 1), "mid path")
    points = [(ordered[k]["x"], ordered[k]["z"]) for k in sorted(ordered)]
    if len(points) < 2 or (0, 0) not in points:
        raise ValueError("The scripted raid route requires a lane meeting point at (0, 0)")
    for kind in ("crystals", "fountains"):
        indexed(lane[kind], lambda p: p["faction"], ledger.TEAMS, kind)
    towers = indexed(lane["towers"], lambda p: f"{p['faction']}/{p['lane']}/{p['tier']}", reference["towers"], "towers")
    # Match the two published point sets in either direction. The extra
    # sites reuse an existing monster, never infer its payout from a file.
    gates = {"west_gate_fox", "east_gate_fox"}
    rows = docs["monster_spawns"]["points"]
    types = {k: value(v, "type") for k, v in reference["camps"].items() if k not in gates}
    if any(p["id"] in gates for p in rows):
        types.update(dict.fromkeys(gates, "cherry_dusk_fox"))
    camps = indexed(rows, lambda p: p["id"], types, "camp IDs")
    indexed(docs["minimap"]["corners"], lambda p: p["slot"], range(1, 5), "minimap corners")
    for key, point in camps.items():
        if point["type"] != types[key] or point.get("largeRandom"):
            raise ValueError(f"Unscripted monster type at {key}")

    declared = docs["match_tempo"].get("profile", "cherry_v4")
    if declared not in ("cherry_v3", "cherry_v4"):
        raise ValueError(f"Unsupported 3v3 profile {declared}")
    tempo = declared.upper()
    profile = raw["modeProfiles"]["cherry_3v3"]
    source = "snapshot.modeProfiles.cherry_3v3"
    if tempo != value(profile, "profile"):
        # The current exporter only includes V4 in modeProfiles. V3 still has
        # its own byTempo lane samples and fixedCampTiming in the same snapshot.
        if tempo != "CHERRY_V3":
            raise ValueError("Cherry V4 requires its own modeProfile in the snapshot")
        source = "src/main/java/com/myriad/game/arena/MatchTempo.java#CHERRY_V3"
        profile = {"firstWaveTicks": {"value": 35 * TICKS}, "laneExperiencePercent": {"value": 360},
                   "campExperiencePercent": {"value": 320}}
    elif tempo == "CHERRY_V3" and "firstWaveTicks" not in profile:
        # Original V3 exports kept the first wave solely in the battlefield map.
        if value(reference, "tempoProfile") != tempo:
            raise ValueError("Missing V3 first wave in the snapshot")
        profile = {**profile, "firstWaveTicks": reference["firstWave"]}
        source += " + snapshot.battlefield.maps.3v3.firstWave"
    mapped = {"tempoProfile": {"value": tempo}, "firstWave": profile["firstWaveTicks"], "towers": towers,
              "camps": {k: {"type": {"value": p["type"]}, "position": {"value": {a: p[a] for a in "xyz"}}}
                        for k, p in camps.items()}}
    inputs = {**raw, "battlefield": {**battlefield, "maps": {"3v3": mapped}},
              "modeProfiles": {"cherry_3v3": profile}}
    rules = ledger.Rules({"rules": inputs}, "candidate", tempo, current=True)
    catalog = {}
    for unit, count in sorted(Counter(p["type"] for p in camps.values()).items()):
        monster = rules.monsters[unit]
        timing = monster["fixedCampTiming"][tempo]
        catalog[unit] = {"count": count, "size": value(monster, "sizeClass"),
                         "firstTicks": value(timing, "firstSpawn"), "respawnTicks": value(timing, "respawnDelay"),
                         "goldBeforeCatchUp": rules.gold(value(monster, "baseGold")),
                         "xpBeforeCatchUp": rules.farm_experience(value(monster, "baseExperience"), "camp")}
    return rules, {"configSha256": hashes, "snapshotMapProfile": value(reference, "tempoProfile"),
                   "tempoSource": source, "defaultTempo": "profile" not in docs["match_tempo"],
                   "lanePoints": len(points), "lanePathBlocks": sum(map(dist, points, points[1:])),
                   "towerSlots": sorted(towers), "campTypes": catalog, "veins": False,
                   "brushCount": len(docs["brush_zones"]["brushes"]), "backdrop": docs["minimap"].get("backdrop"),
                   "xpPercent": rules.farm_xp_percent, "nearbyXpPercent": rules.nearby_xp,
                   "sharesNearbyTeammateGold": rules.same_team_gold,
                   "supplyPrices": {k: value(v, "price") for k, v in rules.offers.items()}}


def cherry_inputs(rules):
    scenario, routes = (ledger.load(SCENARIOS / name) for name in SCRIPTS[:2])
    scenario["map"] = rules.tempo
    scenario["seconds"] = sorted({*routes["checkpointsSeconds"], 0, 900})
    types = {value(point, "type") for point in rules.map["camps"].values()}
    scenario["campFightTicks"] = {k: TICKS * CAMP_SECONDS[value(rules.monsters[k], "sizeClass")] for k in types}
    scenario["towerPressure"] = {}
    for events in scenario["eventGroups"].values():
        for event in events:
            if event.get("type") == "tower":
                if event["tower"] not in rules.map["towers"]:
                    raise ValueError(f"Missing scripted tower {event['tower']}")
                event["at"] = TOWER_SECONDS[event["tier"]]
                # Fixed break, one assumed successful wave. This is not a damage simulation.
                scenario["towerPressure"][event["id"]] = {
                    "from": event["at"], "waveSpacing": value(rules.catalog, "waveInterval") / TICKS,
                    "count": 1, "rawHealthFraction": 1, "requiresTower": event.get("requiresTower")}
            if "secondsAfterTower" in event:
                event["at"] = scenario["towerPressure"][event["requiresTower"]]["from"] + event["secondsAfterTower"]
    return scenario, routes["route"]


def gross_sources(sources):
    """Only actual income. Combine the base and adjustment for each source."""
    return {key: sources.get(key, 0) + sources.get(key + "Adjustment", 0)
            for key in ("opening", "wage", "lane", "camp", "tower", "kill", "assist", "vein")}


def purchases(rules, spec):
    first, second = spec["unlockRank"], spec["upgradeRank"]
    if not 0 < first < second or rules.pricing["rounding"] != "nearest_gold_each_step":
        raise ValueError("Unsupported specialization rank or pricing rules")
    quotes = [rules.price(i) for i in range(second + 1)]
    if min(quotes) <= 0 or rules.pricing["movementSpeedGold"] <= 0:
        raise ValueError("Prices must be positive")
    milestones = {"firstPoint": quotes[0], "firstMoveSpeed": rules.pricing["movementSpeedGold"],
                  "unlock": sum(quotes[:first]), "twoUnlocks": 2 * sum(quotes[:first]),
                  "upgrade": sum(quotes[:second])}
    return {"nextPointGold": quotes, "milestoneGold": milestones, "unlock": first, "upgrade": second}


def seat_stats(replay, result, key, goals):
    seat = replay.seats[key]
    sources = gross_sources(seat.income)
    xp_sources = gross_sources(seat.experience)
    spent = -seat.income.get("supply", 0)
    if (sum(sources.values()) != seat.earned or sum(xp_sources.values()) != seat.total_xp
            or seat.wallet + seat.attribute_spend + spent != seat.earned or seat.wallet < 0):
        raise ValueError(f"Unbalanced ledger for {key}")
    # Independent budgets: no prior spending, then reserve all supplies taken in the
    # scripted run up front. Reserving makes this second timeline conservative but
    # feasible, even if an actual supply purchase occurs after a milestone.
    income = [(r["tick"], r["earned"]) for r in result["trace"] if r["event"] == "income" and r["player"] == key]

    def timeline(reserve):
        return {goal: {"tick": next((t for t, earned in income if earned >= cost + reserve), None),
                       "gapAtEnd": max(0, cost + reserve - seat.earned)} for goal, cost in goals.items()}

    counts, first_by_rank = Counter(), {}
    for tick, attribute, price, _ in seat.buy:
        if replay.rules.price(counts[attribute]) != price:
            raise ValueError(f"Stale quote in {key}/{attribute}")
        counts[attribute] += 1
        first_by_rank.setdefault(counts[attribute], tick)
    return {"seat": key, "team": seat.config["team"], "route": seat.config["position"],
            "income": sources, "experience": xp_sources, "gold": seat.earned, "xp": seat.total_xp,
            "level": seat.level, "wallet": seat.wallet, "suppliesPaid": spent, "attributeSpend": seat.attribute_spend,
            "points": seat.points, "rankByTrack": seat.ranks, "paidPurchases": seat.buy,
            "firstReachedByAnyPurchasedTrack": first_by_rank,
            "activeGoldShare": ledger.active_share(seat.income, seat.earned),
            "noOtherSpend": timeline(0), "reservingSupplies": timeline(spent)}


def summarize(replay, goals, veins=None, *, arena=None):
    result = replay.run()
    seats = [seat_stats(replay, result, key, goals) for key in replay.seats]
    frames = []
    for tick, states in sorted(result["checkpoints"].items()):
        players = list(states.values())
        frames.append({"tick": tick, "levelMedian": median(s["level"] for s in players),
                       "goldMedian": median(s["earned"] for s in players),
                       "pointsMedian": median(s["points"] for s in players),
                       "accessCount": {k: sum(s["earned"] >= gold for s in players) for k, gold in goals.items()}})

    def ranges(k):
        ticks = [s["noOtherSpend"][k]["tick"] for s in seats]
        reached = [t for t in ticks if t is not None]
        return {"count": len(reached), "first": min(reached, default=None),
                "medianAmongReached": median(reached) if reached else None, "last": max(reached, default=None)}

    observed = {}
    if arena is not None:
        camps = [r for r in result["trace"] if r["event"] == "camp"]
        observed = {"campKills": dict(Counter(r["camp"] for r in camps if "skip" not in r)),
                    "campSkips": dict(Counter(r["skip"] for r in camps if "skip" in r)),
                    "campKillsBySize": dict(Counter(arena["campTypes"][r["unit"]]["size"]
                                                    for r in camps if "skip" not in r))}
    return {"scenario": replay.case, "veins": veins, "seats": seats, "frames": frames, **observed,
            "milestoneTicks": {k: ranges(k) for k in goals},
            "events": dict(Counter(x["kind"] for x in result["objectives"])),
            "supplyRequests": dict(Counter(r["result"] for r in result["trace"] if r["event"] == "supply"))}


def cooldown(base, points, haste, bonus=0):
    if base <= 0:
        return 0
    d = haste["denominatorBase"]
    return max(haste["minPositiveTicks"], int(base * d / (d + points * haste["perPurchase"] + bonus)))


def specializations(rules, spec, gains):
    """One choice at a time. No stacking mutually exclusive options."""
    options = spec["options"]
    haste = value(rules["skillRules"], "skillHaste")
    rows = []
    roles = {role["id"]: role for role in rules["roles"]}
    for mode, points in (("initial", spec["unlockRank"]), ("improved", spec["upgradeRank"])):
        bonus = {name: opt[mode] for name, opt in options.items()}
        for level in (4, 12, 20):
            def attr(role, key):
                return value(roles[role]["attributes"], key)[level - 1]

            def mitigation(defense):
                return 100 / (100 + max(0, defense))

            def pierce(defense, flat):
                return 100 * (mitigation(defense - flat) - mitigation(defense))

            armor, resistance = (attr("luoxia", k) for k in ("physicalDefense", "magicResistance"))
            impact = {}
            for role, definition in roles.items():
                base = attr(role, "attackSpeed")
                uncapped = base + points * gains["attackSpeedPerPoint"]
                cap = gains["attackSpeedMax"]
                defense = points * gains["defensePerPoint"]
                defense_hp = attr(role, "health") + points * gains.get("healthPerDefense", 0)
                # Only the initial form's ordinary positive cooldowns, without resets/extra charges.
                spells = {}
                for spell in definition["skills"]:
                    first = next(r for r in spell["ranks"] if r["rank"] == 1)
                    ticks = value(first, "cooldown")
                    if ticks and ticks > 0:
                        ordinary = cooldown(ticks, points, haste)
                        combo = cooldown(ticks, points, haste, bonus["combo"])
                        spells[spell["id"]] = {"base": ticks, "ordinary": ordinary, "combo": combo}
                impact[role] = {
                    "flurryExtraAttacksPerSecond": min(cap, uncapped + bonus["flurry"]) - min(cap, uncapped),
                    "flurryCappedLoss": max(0, uncapped + bonus["flurry"] - cap) - max(0, uncapped - cap),
                    "steelboneExtraRawPhysicalCapacity": defense_hp * bonus["steelbone"] / 100,
                    "spiritArmorExtraRawMagicCapacity": defense_hp * bonus["spirit_armor"] / 100,
                    "physicalCapacityAfterDefensePoints": defense_hp * (1 + (attr(role, "physicalDefense") + defense) / 100),
                    "magicCapacityAfterDefensePoints": defense_hp * (1 + (attr(role, "magicResistance") + defense) / 100),
                    "rankOneCooldownTicks": spells}
            rows.append({"level": level, "points": points, "targets": "luoxia", "perRole": impact,
                         "strengthPhysical": points * gains["physicalAttackPerStrength"],
                         "wisdomSpell": points * gains["spellPowerPerWisdom"], "dualDefense": points * gains["defensePerPoint"],
                         "haste": points * haste["perPurchase"], "attackSpeedBeforeCap": points * gains["attackSpeedPerPoint"],
                         "armorPierceExtraPer100": pierce(armor, bonus["armor_pierce"]),
                         "magicPierceExtraPer100": pierce(resistance, bonus["magic_pierce"]),
                         "pursuitAfterResistancePerProc": bonus["pursuit"] * mitigation(armor),
                         "blessingExtraPer100NominalAllyOnly": bonus["blessing"], "lightfootExtraMovement": bonus["lightfoot"],
                         "breathExtraManaPerSecond": bonus["breath"], "comboExtraHaste": bonus["combo"]})
    return rows


def audit(path, arena=None):
    raw, identity = parse_snapshot(path)
    snapshot = {"rules": raw}
    tracks = raw["attributePurchases"]
    spec, gains = value(tracks, "specializations"), value(tracks, "permanentGain")
    if arena is not None:
        three, arena = mapped_cherry(raw, arena)
        tempo = three.tempo
    else:
        tempo = value(raw["battlefield"]["maps"]["3v3"], "tempoProfile")
        if tempo not in ("CHERRY_V4", "CHERRY_V3"):
            raise ValueError("Use a Cherry V3 or V4 + Rift V1 rules snapshot")
        three = ledger.Rules(snapshot, "candidate", tempo, current=True)
    five = rift.RiftRules(snapshot, "candidate")
    if five.profile != "RIFT_V1":
        raise ValueError("Rift income requires the RIFT_V1 rules snapshot")
    prices = purchases(three, spec)
    goals = prices["milestoneGold"]
    scenario, route = cherry_inputs(three)
    modes = {}
    for mode, rules in (("3v3", three), ("5v5", five)):
        cases = []
        if mode == "3v3":
            for name in CASES:
                events = ledger.expanded_events(scenario["eventGroups"], scenario["fullCases"][name].get("events"))
                cases.append(summarize(cherry.RouteReplay(scenario, rules, name, events, None, None, route), goals,
                                       arena=arena))
        else:
            scripted = ledger.load(rift.DEFAULT_SCENARIO)
            for name in CASES:
                for amount in (rift.VEIN_CASES if name == "S0" else (1.5,)):
                    cases.append(summarize(rift.RiftReplay(scripted, rules, name, amount), goals, amount))
        modes[mode] = {"profile": tempo if mode == "3v3" else rules.profile,
                       "wagePerInterval": rules.gold(rules.wage), "wageTicks": rules.wage_ticks,
                       "firstWaveTicks": value(rules.map, "firstWave") if mode == "3v3" else rules.first_wave,
                       "waveIntervalTicks": value(rules.catalog, "waveInterval") if mode == "3v3" else rules.wave_interval,
                       "laneSamplesChecked": sum(len(d["byTempo"][tempo]["timelineBeforeCatchUpAndGlobalGold"])
                           for d in rules.catalog["types"].values()) if mode == "3v3" else rules.checked_lane_samples,
                       "cases": cases}
    if arena is not None:
        modes["3v3"]["arena"] = {**arena, "route": route,
                                 "waveDeathAfterSpawnSeconds": scenario["waveDeathAfterSpawnSeconds"]}
    return {"identity": identity, "profiles": modes, "prices": prices, "gain": gains, "specializationRules": spec,
            "killModel": three.kill_reward.__name__, "assistPool": three.assist_pool,
            "specializations": specializations(raw, spec, gains),
            "roleCount": len(raw["roles"])}


def compare(before, after):
    pairs = {}
    for mode, profile in after["profiles"].items():
        prior = before["profiles"][mode]
        rows = []
        for old, new in zip(prior["cases"], profile["cases"], strict=True):
            if (old["scenario"], old["veins"]) != (new["scenario"], new["veins"]):
                raise ValueError("Scenario pairing changed")
            diffs = {}
            for a, b in zip(old["seats"], new["seats"], strict=True):
                if a["seat"] != b["seat"]:
                    raise ValueError("Seat pairing changed")
                diffs[b["seat"]] = {k: b[k] - a[k] for k in ("gold", "xp", "level", "points", "suppliesPaid")}
            rows.append({"scenario": new["scenario"], "veins": new["veins"], "perSeatDelta": diffs})
        pairs[mode] = rows
    return {"cases": pairs, "pricingChanged": before["prices"] != after["prices"],
            "gainsChanged": before["gain"] != after["gain"],
            "specializationsChanged": before["specializationRules"] != after["specializationRules"],
            "projectedEffectsChanged": before["specializations"] != after["specializations"]}


def minute(tick):
    if tick is None:
        return "未达到"
    seconds = tick // TICKS
    return f"{int(seconds//60)}:{int(seconds%60):02d}"


def markdown(report):
    after = report["candidate"]
    prices, spec, gain = after["prices"], after["specializationRules"], after["gain"]
    lines = ["# 购点、专精与对局收入", "", "## 证据范围", "",
             f"当前快照 `{after['identity']['rulesSha256']}`。L1 枚举 {after['roleCount']} 名角色在 4、12、20 级的面板。"
             "L2 按脚本模拟 3v3 及 5v5。此表不判定真人平衡，未达到的里程碑在 JSON 中记为 null。",
             "", "## 同条件收入", "",
             "S0、S1、S2、S3 分别为均势、受压防守、反打、单边。首个四阶和八阶按只购买一个递增属性计，"
             "展示达成人数及已达到席位的中位时刻。五项均摊购点另按当时钱包和预定回泉补给结算，移速独立计价。", "",
             "| 模式 | 场景 | 终点 | 中位等级 | 中位累计金 | 中位分散购点 | 四阶 | 八阶 |",
             "| --- | --- | --- | ---: | ---: | ---: | --- | --- |"]
    for mode, profile in after["profiles"].items():
        for case in profile["cases"]:
            frame = case["frames"][-1]
            vein = "" if case["veins"] is None else f"（灵脉 {case['veins']}）"
            access = []
            for key in ("unlock", "upgrade"):
                m = case["milestoneTicks"][key]
                access.append(f"{m['count']}/{len(case['seats'])}，{minute(m['medianAmongReached'])}")
            lines.append(f"| {mode} | {case['scenario']}{vein} | {minute(frame['tick'])} | {frame['levelMedian']:g} | "
                         f"{frame['goldMedian']:g} | {frame['pointsMedian']:g} | " + " | ".join(access) + " |")
    three = after["profiles"]["3v3"]
    if arena := three.get("arena"):
        source = "文件未指定，默认" if arena["defaultTempo"] else "地图声明"
        lines += ["", "## 本次 3v3 地图", "",
                  f"快照自带地图为 `{arena['snapshotMapProfile']}`。本次按{source} `{three['profile']}` 复演，"
                  f"首波 {three['firstWaveTicks']/TICKS:g} 秒，间隔 {three['waveIntervalTicks']/TICKS:g} 秒。"
                  f"兵线和野区经验倍率分别为 {arena['xpPercent']['lane']}% 和 {arena['xpPercent']['camp']}%，"
                  f"队友补刀时{'分享' if arena['sharesNearbyTeammateGold'] else '不分享'}附近金币。"
                  f"倍率及首波来自 `{arena['tempoSource']}`，各版兵线奖励样本和固定营地计时来自原快照。",
                  "", f"中路 {arena['lanePoints']} 个路点，水平折线 {arena['lanePathBlocks']:.1f} 格，"
                  f"双方共 {len(arena['towerSlots'])} 座塔，无灵脉。野区路线按配置坐标估算。"
                  f"沿用脚本的出兵后 {arena['waveDeathAfterSpawnSeconds']} 秒结算兵线和定时破塔，"
                  "未模拟实际兵线行进、地形绕行、回泉和战斗。下表为单只野怪的追赶前收益。", "",
                  "| 类型 | 点位 | 首刷秒 | 击杀后刷新秒 | 金币 | 经验 |",
                  "| --- | ---: | ---: | ---: | ---: | ---: |"]
        for name, unit in arena["campTypes"].items():
            lines.append(f"| {name} | {unit['count']} | {unit['firstTicks']/TICKS:g} | "
                         f"{unit['respawnTicks']/TICKS:g} | {unit['goldBeforeCatchUp']} | {unit['xpBeforeCatchUp']} |")
        lines += ["", "各场景脚本实际结算的小野、中野与首领次数如下。"]
        for case in three["cases"]:
            counts = case["campKillsBySize"]
            lines.append(f"- {case['scenario']} 为 " + "、".join(str(counts.get(k, 0)) for k in CAMP_SECONDS) + " 次。")
    lines += ["", "3v3 固定沿用 6 席补刀轮换与游走脚本，清小营地/中营地/首领分别假设 12/19/33 秒，外塔和高地破塔事件"
              "如有安排则取 8/13 分钟。5v5 使用合成三路配置，1.5 脉指两队交替拥有第三脉，3 脉由守护独占。"
              "没有测量真实路径和击杀机会。两种模式中各席的金币和经验来源、两个属性各购四点及预留补给的可达时刻见 JSON。",
              "", "## 集中购点和分散购点的差别", "",
              "下表按均势脚本截取中途时点。集中购点按当时总收入只投一项，预留补给列先扣掉整场已买补给的总价。"
              "分散购点按每次可负担的最低报价成交，同价按脚本顺序选择。均以席位数表示。",
              "", "| 模式 | 时点 | 集中四阶 | 集中八阶 | 预留补给后八阶 | 分散至少一项四阶 | 分散至少一项八阶 |",
              "| --- | --- | ---: | ---: | ---: | ---: | ---: |"]
    for mode, profile in after["profiles"].items():
        case = next(c for c in profile["cases"] if c["scenario"] == "S0" and c["veins"] in (None, 1.5))
        seats = case["seats"]
        for second in ((480, 900, 1200) if mode == "3v3" else (480, 1440, 1680)):
            tick = second * TICKS
            frame = next(r for r in case["frames"] if r["tick"] == tick)
            reserved = sum(t is not None and t <= tick for t in
                           (s["reservingSupplies"]["upgrade"]["tick"] for s in seats))
            actual = [sum(s["firstReachedByAnyPurchasedTrack"].get(k, tick + 1) <= tick for s in seats)
                      for k in (prices["unlock"], prices["upgrade"])]
            lines.append(f"| {mode} | {minute(tick)} | {frame['accessCount']['unlock']} | "
                         f"{frame['accessCount']['upgrade']} | {reserved} | {actual[0]} | {actual[1]} |")
    lines += [
              "", "## 均势场景的每席平均金币来源", "",
              "| 模式 | 开局 | 工资 | 兵线 | 野区 | 塔赏 | 灵脉 | 购入补给 |",
              "| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: |"]
    for mode, profile in after["profiles"].items():
        seats = next(c["seats"] for c in profile["cases"] if c["scenario"] == "S0" and c["veins"] in (None, 1.5))
        values = [sum(s["income"][key] for s in seats) / len(seats) for key in ("opening", "wage", "lane", "camp", "tower", "vein")]
        values.append(sum(s["suppliesPaid"] for s in seats) / len(seats))
        lines.append(f"| {mode} | " + " | ".join(f"{x:.1f}" for x in values) + " |")
    lines += ["", "## 报价和专精", "",
              "力量、智慧、攻速、防御、急速逐档报价为 " + "、".join(map(str, prices["nextPointGold"])) + " 金。"
              f"单项四阶累计 {prices['milestoneGold']['unlock']} 金，八阶 {prices['milestoneGold']['upgrade']} 金，"
              f"移速每点固定 {prices['milestoneGold']['firstMoveSpeed']} 金，{minute(gain['movementSpeedUpgradeTick'])} 自动提档。",
              "", "以同级零购落霞为目标，穿透列为每 100 点原伤多扣的生命，追击按同目标满足"
              f" {spec['pursuitHits']} 次普攻后单次触发计，内置冷却 {spec['pursuitCooldownTicks']/TICKS:g} 秒。", "",
              "| 等级 | 档位 | 物穿 | 法穿 | 追击伤害 | 每 100 点队友盾疗额外名义值 | 额外急速 | 每秒额外回蓝 |",
              "| ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |"]
    for row in after["specializations"]:
        vals = [row[key] for key in ("armorPierceExtraPer100", "magicPierceExtraPer100", "pursuitAfterResistancePerProc",
                                    "blessingExtraPer100NominalAllyOnly", "comboExtraHaste", "breathExtraManaPerSecond")]
        lines.append(f"| {row['level']} | {row['points']} | " + " | ".join(f"{v:.2f}" for v in vals) + " |")
    capped = [(key, row["level"], row["points"], v["flurryCappedLoss"]) for row in after["specializations"]
              for key, v in row["perRole"].items() if v["flurryCappedLoss"] > 1e-7]
    if capped:
        lines += ["", "攻速上限截去的专精增量如下。"]
        lines += [f"- {k} 在 {lv} 级、攻速 {n} 点时，损失 {lost:.3f} 次/秒。" for k, lv, n, lost in capped]
    lines += ["", "攻速封顶、额外移速、双抗和技能一阶常态冷却在 JSON 中逐角色列出。加速后的走位、实际命中、"
              "过量治疗、护盾到期、追击兑现、缺蓝时点与充能/重置技能的真实轮转未估值。"
              "低等级高购点是固定预算压力输入，不能代表该等级在本局已攒到相应金币。"]
    if report["baseline"]:
        delta = report["comparison"]
        lines += ["", "## 两版对照", "", f"基线快照 `{report['baseline']['identity']['rulesSha256']}`。"]
        for key, name in (("pricingChanged", "报价"), ("gainsChanged", "基础购点收益"),
                          ("specializationsChanged", "专精设置"), ("projectedEffectsChanged", "角色面板和常态冷却折算")):
            lines.append(f"- {name}{'有变化' if delta[key] else '相同'}。")
        for mode, group in delta["cases"].items():
            rows = [seat for case in group for seat in case["perSeatDelta"].values()]
            lines.append(f"- {mode} 的 {len(rows)} 组席位比较中，累计金币最大绝对差 {max(abs(r['gold']) for r in rows)}，"
                         f"等级最大绝对差 {max(abs(r['level']) for r in rows)}。")
    return "\n".join(lines) + "\n"


def report(snapshot: Path, output: Path, baseline: Path | None = None, *, arena_3v3: Path | None = None) -> dict:
    check_output(arena_3v3, output)
    arena = read_arena(arena_3v3) if arena_3v3 else None
    candidate = audit(snapshot, arena)
    before = audit(baseline, arena) if baseline else None
    data = {"version": 1, "scenarioSha256": {k: digest(SCENARIOS / k) for k in SCRIPTS},
            "campSeconds": CAMP_SECONDS, "fixedTowerSeconds": TOWER_SECONDS,
            "baseline": before, "candidate": candidate, "comparison": compare(before, candidate) if before else None}
    output.mkdir(parents=True, exist_ok=True)
    (output / "economics.json").write_text(json.dumps(data, ensure_ascii=False, indent=2, allow_nan=False) + "\n", encoding="utf-8")
    (output / "economics.md").write_text(markdown(data), encoding="utf-8")
    return data


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--snapshot", type=Path, required=True)
    parser.add_argument("--baseline", type=Path)
    parser.add_argument("--arena-3v3", type=Path, help="Cherry map's myriad_arenas/3v3 configuration directory")
    parser.add_argument("--out", type=Path, required=True)
    args = parser.parse_args()
    try:
        candidate = report(args.snapshot, args.out, args.baseline, arena_3v3=args.arena_3v3)["candidate"]
    except (OSError, KeyError, TypeError, ValueError) as error:
        parser.error(str(error))
    print(f"Wrote {args.out} | {candidate['roleCount']} roles | "
          f"{sum(len(p['cases']) for p in candidate['profiles'].values())} income scenarios")


if __name__ == "__main__":
    main()
