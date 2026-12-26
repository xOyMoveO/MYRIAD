"""Offline comparison of anonymous 3v3 scoreboard transcriptions with validated AI summaries."""

import argparse
import csv
import json
import re
from collections import Counter, defaultdict
from pathlib import Path
from statistics import median

if __package__:
    from . import ai_matches
    from .roster_pressure import NAMES
    from .run_ai_matches import FIXTURES
else:
    import ai_matches
    from roster_pressure import NAMES
    from run_ai_matches import FIXTURES


GAME = ("game", "sourceId", "rulesSha256", "mapKind", "scenarioId", "tempo", "endReason", "winner", "durationSeconds")
SEAT = ("ai", "faction", "character", "level", "kills", "deaths", "assists", "gold", "heroDamage",
        "damageTaken", "healingReceived")
FIELDS = GAME + SEAT
METRICS = ("level", "totalGoldEarnedPerMin", "heroDamagePerMin", "deathsPerMin", "killsPerMin", "assistsPerMin",
           "damageTakenPerMin", "healingReceivedPerMin")
VERSION = re.compile(r"[A-Za-z0-9][A-Za-z0-9._-]{0,95}\Z")
SHA = re.compile(r"[0-9a-fA-F]{64}\Z")
IMPORTED = re.compile(r"imported-3v3-[0-9a-f]{16}\Z")
SIDES = ai_matches.SIDES


def require(ok, reason):
    if not ok:
        raise ValueError(reason)


def integer(value, field):
    require(isinstance(value, str) and re.fullmatch(r"[0-9]{1,10}", value)
            and int(value) <= 2_147_483_647, "invalid_" + field)
    return int(value)


def version(source, digest):
    """No substitution of a missing hash when only one side supplies one."""
    if not source and not digest:
        return None
    if source and (not VERSION.fullmatch(source) or source.lower() == "unknown"):
        return None
    if digest and not SHA.fullmatch(digest):
        return None
    return source or "", (digest or "").lower()


def scenario_kind(scenario):
    """A live map label alone cannot identify the imported terrain or a fixture."""
    if scenario in FIXTURES:
        return "fixture"
    if isinstance(scenario, str) and IMPORTED.fullmatch(scenario):
        return "imported"
    return None


def parse_game(rows):
    require(len(rows) == 6, "not_six_seats")
    first = rows[0]
    require(all(all(row[key] == first[key] for key in GAME) for row in rows), "inconsistent_game_data")
    require(all(row["ai"].lower() == "false" for row in rows), "not_six_declared_humans")
    require(first["endReason"] == "crystal" and first["winner"] in SIDES, "not_crystal_win")
    seconds = integer(first["durationSeconds"], "duration")
    require(seconds > 0, "zero_duration")
    require(VERSION.fullmatch(first["scenarioId"])
            and first["scenarioId"].lower() not in ("live", "unknown"), "missing_map_identity")
    require(first["mapKind"] == (scenario_kind(first["scenarioId"]) or "real"), "map_kind_mismatch")
    require(VERSION.fullmatch(first["tempo"]) and first["tempo"].lower() != "unknown", "missing_tempo")
    identity = version(first["sourceId"], first["rulesSha256"])
    require(identity is not None, "missing_or_invalid_version")
    seats = {}
    for row in rows:
        side, hero = row["faction"], row["character"]
        require(side in SIDES and hero in NAMES, "invalid_side_or_hero")
        require(hero not in seats, "duplicate_character")
        values = {key: integer(row[key], key) for key in SEAT[3:]}
        require(1 <= values["level"] <= 20 and values["gold"] >= 500, "invalid_level_or_total_gold")
        seats[hero] = {"side": side, **values}
    require(sum(s["side"] == SIDES[0] for s in seats.values()) == 3, "not_three_per_side")
    for side in SIDES:
        kills = sum(s["kills"] for s in seats.values() if s["side"] == side)
        enemy_deaths = sum(s["deaths"] for s in seats.values() if s["side"] != side)
        require(kills <= enemy_deaths, "kills_exceed_opposing_deaths")
    # MatchResultEntry.gold carries match gold earned, never the remaining wallet balance.
    for s in seats.values():
        for key in SEAT[4:]:
            name = "totalGoldEarned" if key == "gold" else key
            s[name + "PerMin"] = s[key] * 60 / seconds
    return dict(version=identity, mapKind=first["mapKind"], scenarioId=first["scenarioId"],
                tempo=first["tempo"], durationSeconds=seconds, winner=first["winner"], seats=seats)


def read_humans(path):
    if path is None:
        return [], {}
    groups = defaultdict(list)
    try:
        with path.open(encoding="utf-8-sig", newline="") as stream:
            reader = csv.DictReader(stream, strict=True)
            # Reject the entire source if it contains extra columns such as a name or UUID.
            if not reader.fieldnames or sorted(reader.fieldnames) != sorted(FIELDS):
                return [], {"unexpected_csv_header": 1}
            for row in reader:
                if None in row or None in row.values():
                    return [], {"malformed_csv_row": 1}
                row = {key: value.strip() for key, value in row.items()}
                number = integer(row["game"], "game")
                require(number > 0, "invalid_game")
                groups[number].append(row)
    except (UnicodeError, OSError, csv.Error, ValueError):
        return [], {"unreadable_or_unkeyed_csv": 1}
    rejected = Counter()
    games = []
    for rows in groups.values():
        try:
            game = parse_game(rows)
            if game in games:
                rejected["duplicate_transcription"] += 1
            else:
                games.append(game)
        except ValueError as error:
            rejected[str(error)] += 1
    return games, dict(rejected)


def read_ai(paths, rules_sha256=None):
    # Do not enable either inferred fixture labels or inferred assistance for a human comparison.
    validated, excluded = ai_matches.load(paths or [], False, None, expected=rules_sha256)
    rejected = Counter(e["reason"] for e in excluded)
    games = []
    for match in validated:
        identity = version(match.get("sourceId"), match.get("rulesSha256"))
        kind = scenario_kind(match.get("scenarioId"))
        if match.get("arenaId") != "3v3" or kind is None:
            rejected["ai_no_verified_map"] += 1
            continue
        if not identity or not VERSION.fullmatch(match["tempo"]) or match["tempo"].lower() == "unknown":
            rejected["ai_no_version_or_tempo"] += 1
            continue
        if not all(s["hero"] in NAMES for s in match["seats"]):
            rejected["ai_unrecognized_hero"] += 1
            continue
        duration = match["metrics"]["durationSeconds"]
        seats = {}
        for s in match["seats"]:
            values = {k: s["metrics"].get(k) for k in METRICS}
            for k in ("kills", "assists"):
                n = s["metrics"].get(k)
                values[k + "PerMin"] = n * 60 / duration if ai_matches.number(n) else None
            seats[s["hero"]] = dict(side=s["side"], **values)
        tiers = tuple(sorted((s["hero"], s["tier"]) for s in match["seats"]))
        games.append(dict(version=identity, mapKind=kind, scenarioId=match["scenarioId"],
                          tempo=match["tempo"], durationSeconds=duration, winner=match["winner"],
                          seats=seats, tiers=tiers))
    return games, dict(rejected)


def key(game, width):
    sides = tuple(tuple(sorted(hero for hero, s in game["seats"].items() if s["side"] == team)) for team in SIDES)
    return (game["version"], game["mapKind"], game["scenarioId"], game["tempo"], sides,
            int(game["durationSeconds"] // width) * width)


def conditions(k, width):
    ver, kind, scenario, tempo, teams, start = k
    return {"sourceId": ver[0] or None, "rulesSha256": ver[1] or None, "mapKind": kind,
            "scenarioId": scenario, "tempo": tempo, "teams": dict(zip(SIDES, teams)),
            "secondsFrom": start, "secondsUntilExclusive": start + width}


def describe(games):
    # Hero uniqueness gives exactly one observation per game for that hero.
    heroes = {}
    for hero in sorted(games[0]["seats"]):
        stats = {}
        for metric in METRICS:
            values = [g["seats"][hero][metric] for g in games if g["seats"][hero][metric] is not None]
            stats[metric] = {"n": len(values), "median": median(values) if values else None}
        heroes[hero] = stats
    return {"games": len(games), "durationMedian": median(g["durationSeconds"] for g in games),
            "guardianWins": sum(g["winner"] == "guardian" for g in games), "heroes": heroes}


def differences(humans, bots):
    result = {}
    for hero, stats in humans["heroes"].items():
        result[hero] = {}
        for metric, values in stats.items():
            h, b = values["median"], bots["heroes"][hero][metric]["median"]
            result[hero][metric] = b - h if b is not None and h is not None else None
    return result


def unmatched_reason(k, ai_keys):
    if not ai_keys:
        return "no_eligible_ai"
    remaining = list(ai_keys)
    for i, label in enumerate(("version", "map_kind", "scenario", "tempo", "lineup", "duration")):
        remaining = [other for other in remaining if other[i] == k[i]]
        if not remaining:
            return "different_" + label
    return None


def compare(human_games, ai_games, seconds):
    require(type(seconds) is int and seconds > 0, "duration band must be a positive number of seconds")
    human = ai_matches.bucket(human_games, lambda g: key(g, seconds))
    robot = ai_matches.bucket(ai_games, lambda g: key(g, seconds))
    rows = []
    matches = 0
    matched_humans = 0
    for k in sorted(set(human) | set(robot)):
        h, b = human.get(k, []), robot.get(k, [])
        reference = describe(h) if h else None
        tiers = []
        if h and b:
            matched_humans += len(h)
        for labels, samples in sorted(ai_matches.bucket(b, lambda g: g["tiers"]).items()):
            stats = describe(samples)
            tiers.append({"difficulties": dict(labels), "ai": stats,
                          "aiMinusHuman": differences(reference, stats) if h else None})
            if h:
                matches += 1
        rows.append({"conditions": conditions(k, seconds), "human": reference, "aiGroups": tiers,
                     "unmatched": None if h and b else unmatched_reason(k, robot) if h else "no_human_in_cell"})
    return rows, matches, matched_humans


def render(data):
    lines = ["# 真人结算对照", "", data["summary"], "",
             "同一条件下按角色取每局每分钟读数的中位数。总经济含初始金，受疗指该角色收到的治疗。"
             "每个 AI 难度组合独立比较，同一组真人对照可复用。空白代表缺少观测，实测零值保留。",
             "", "只有同版本、场地类别与布局、节奏、两侧阵容和时长区间都一致时才给出差值。"
             "本表无法衡量操作延迟、走位自然度或实际游玩感受。"]
    if data["missingAiSeatMetrics"]:
        lines.append("AI 摘要有缺失的结算读数，详见 JSON 中各指标的有效样本量。")
    if any(row["conditions"]["mapKind"] == "imported" for row in data["groups"]):
        lines.append("导入场地按场景标识中的 16 位地图摘要分组，完整地图摘要需由记录者与批次清单核对。")
    for row in data["groups"]:
        if not row["human"]:
            continue
        group = row["conditions"]
        title = f"{group['mapKind']} / {group['scenarioId']} · {group['tempo']} · " \
                f"[{group['secondsFrom']}, {group['secondsUntilExclusive']}) 秒"
        label = f"版本 `{group['sourceId'] or '未标记'}`"
        rules = f"规则 `{group['rulesSha256']}`" if group["rulesSha256"] else "未附规则摘要，按声明版本分组"
        lines.extend(["", f"## {title}", "", f"{label}，{rules}，真人 {row['human']['games']} 局。"])
        if row["unmatched"]:
            lines.append(f"缺少可比 AI 样本，原因见 `{row['unmatched']}`。")
        for section in ([None] + row["aiGroups"]):
            if section:
                lines.extend(["", f"AI 共 {section['ai']['games']} 局。各项为 AI 中位数减真人中位数。"])
            lines.extend(["", "| 阵营 | 角色 | 组别 | 总经济/分 | 英雄伤害/分 | 阵亡/分 | 抗伤/分 | 受疗/分 |",
                          "|---|---|---|---:|---:|---:|---:|---:|"])
            for side in SIDES:
                for hero in group["teams"][side]:
                    tier = ai_matches.NAMES[section["difficulties"][hero]] if section else "真人"
                    values = []
                    for metric in ("totalGoldEarnedPerMin", "heroDamagePerMin", "deathsPerMin",
                                   "damageTakenPerMin", "healingReceivedPerMin"):
                        v = section["aiMinusHuman"][hero][metric] if section else row["human"]["heroes"][hero][metric]["median"]
                        values.append("" if v is None else f"{v:+.3f}" if section else f"{v:.3f}")
                    lines.append(f"| {ai_matches.NAMES[side]} | {NAMES[hero]} | {tier} | " + " | ".join(values) + " |")
    lines.extend(["", "JSON 中保留各条件的分母、缺测字段、未配对原因和排除计数。"
                  "只凭结算面板无法核验玩家身份或是否中途离线，须由记录者确认。", ""])
    return "\n".join(lines)


def report(human, ai, output, duration_band=120, *, rules_sha256=None):
    humans, human_rejected = read_humans(human)
    robots, robot_rejected = read_ai(ai, rules_sha256)
    groups, matches, paired_humans = compare(humans, robots, duration_band)
    missing = Counter(k for g in robots for s in g["seats"].values() for k in METRICS if s[k] is None)
    declared_only = sum(1 for g in humans + robots if not g["version"][1])
    if not humans:
        state = "pending" if not human_rejected else "partial"
        summary = "未收录有效的六人纯真人结算，真人表现尚未验证。"
    else:
        complete = matches and paired_humans == len(humans) and not (human_rejected or robot_rejected or missing)
        state = "available" if complete else "partial"
        summary = f"收录真人 {len(humans)} 局，其中 {paired_humans} 局有同条件 AI 参照，形成 {matches} 个按难度分开的对照组。"
    summary += f"可用 AI 摘要 {len(robots)} 局。"
    if declared_only:
        summary += f"真人与 AI 样本中，有 {declared_only} 局只声明了版本标识，未附规则摘要。"
    result = dict(formatVersion=1, state=state, summary=summary, durationBand=duration_band,
                  acceptedHuman=len(humans), acceptedAi=len(robots), matchedHuman=paired_humans, matchedPairs=matches,
                  missingAiSeatMetrics=dict(missing),
                  gamesWithoutRulesDigest=declared_only,
                  excluded={"human": human_rejected, "ai": robot_rejected}, groups=groups)
    output.mkdir(parents=True, exist_ok=True)
    (output / "human-reference.json").write_text(json.dumps(result, ensure_ascii=False, indent=2,
                                                            allow_nan=False) + "\n", encoding="utf-8")
    (output / "human-reference.md").write_text(render(result), encoding="utf-8")
    return result


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--human", type=Path, help="Anonymous UTF-8 CSV, one row per seat")
    parser.add_argument("--ai", nargs="*", default=[], help="AI summaries or quoted glob patterns")
    parser.add_argument("--output", type=Path, default=Path("build/reports/human-reference"))
    parser.add_argument("--duration-band", type=int, default=120, help="Length of duration strata in seconds")
    parser.add_argument("--template", type=Path, help="Create only an empty CSV header, never replace existing data")
    args = parser.parse_args()
    if args.template:
        args.template.parent.mkdir(parents=True, exist_ok=True)
        with args.template.open("x", encoding="utf-8-sig", newline="") as stream:
            csv.writer(stream).writerow(FIELDS)
        return
    print(report(args.human, args.ai, args.output, args.duration_band)["summary"])


if __name__ == "__main__":
    main()
