"""Plans, checks and report views for real duels and imported six-seat matches."""

import itertools
import json
import time

if __package__:
    from . import run_ai_matches as runner
else:
    import run_ai_matches as runner

require = runner.stats.require


def duels(seat, hero, foe, seed, roster=False):
    if roster:
        pairs = [
            (seat(a), seat(b))
            for a, b in itertools.combinations(runner.stats.HERO_NAMES, 2)
        ]
    else:
        pairs = [
            (seat(hero, "main"), seat(foe)),
            (seat(hero, "main", "easy"), seat(hero, "main", "normal")),
            (seat(hero, "main", "normal"), seat(hero, "main", "hard")),
            (seat(hero, "starter"), seat(foe)),
            (seat(hero, "main", strategy="poke"), seat(foe)),
            (seat(hero), seat(foe)),
        ]
    cases = [
        {"seed": seed, "seats": [a, b], "swap": swap}
        for a, b in pairs
        for swap in (False, True)
    ]
    return {"kind": "duel", "initial": len(cases), "cases": cases}


def team(seat, lineup, seed, world):
    ids = runner.parse_lineup(lineup)
    require("," in lineup, "use six comma-separated hero IDs")
    terrain = runner.prepare_map(world, inspect=True)
    focus = ids[0]
    # The other five plans stay fixed across all four arms and both sides.
    fixed = [seat(h, "main") for h in ids[1:]]
    candidates = [
        seat(focus, "main"),
        seat(focus, "starter"),
        seat(focus, "main", strategy="poke"),
        seat(focus),
    ]
    cases = [
        {"terrain": terrain, "seed": seed, "seats": [candidate, *fixed], "swap": swap}
        for candidate in candidates
        for swap in (False, True)
    ]
    return {"kind": "team", "initial": len(cases), "cases": cases}


def validate_case(kind, c):
    seats = c["seats"]
    require(
        type(c["swap"]) is bool and len(seats) == (2 if kind == "duel" else 6),
        "bad match size or swap",
    )
    for a in seats:
        require(
            a["hero"] in runner.stats.HERO_NAMES
            and a["tier"] in runner.stats.TIERS
            and a["strategy"] in ("poke", "policy")
            and a["build"] in ("A", "B", "main", "starter", "signature", "auto"),
            "invalid arena seat",
        )
    if kind == "team":
        runner.parse_lineup(",".join(a["hero"] for a in seats))
        for side in (seats[:3], seats[3:]):
            require(
                len({a["tier"] for a in side}) == 1,
                "team tier must be consistent on each side",
            )
        require(
            c["terrain"]["tempo"] in ("CHERRY_V3", "CHERRY_V4", "CLOUDFORGE_V1"),
            "unsupported terrain",
        )


def validate_duel(c, r):
    seats = c["seats"][::-1] if c["swap"] else c["seats"]
    require(
        len(r["rounds"]) == len(r["bouts"]) and 2 <= len(r["rounds"]) <= 4,
        "incomplete duel",
    )
    wins = [0, 0]
    draws = 0
    for i, (rounds, bout) in enumerate(zip(r["rounds"], r["bouts"])):
        require(
            max(wins) < 2
            and draws < 2
            and len(rounds) == len(bout["stats"]) == 2
            and bout["winner"] in (-1, 0, 1),
            "invalid bout",
        )
        if bout["winner"] == -1:
            draws += 1
        else:
            wins[bout["winner"]] += 1
        for j, (sample, seat) in enumerate(zip(rounds, seats)):
            require(
                sample["actual"]["hero"] == seat["hero"]
                and sample["actual"]["level"] == 15
                and sample["encoding"] == bout["stats"][j]["build"]
                and sample["side"] == ("blue" if (i + j) % 2 == 0 else "red")
                and sample["actions"]["strategy"] == seat["strategy"],
                "duel seat or bill mismatch",
            )
    require(
        wins == r["wins"]
        and (draws == 2 or max(wins) == 2)
        and r["winner"] == (-1 if draws == 2 else wins.index(2)),
        "incomplete series",
    )


def duel_report(rows):
    lines = [
        "## 星穹斗场",
        "",
        "整场胜负按原始输入席位 1、2 标记，平局另列。下方每行是一名角色的一个小回合。",
        "",
        "|场 / 局|出生侧|角色 / 难度 / 构筑 / 策略|小局结果|可见刻|实伤|控制起效段|反锋受击 / 架势窗|连放 / 撤退 / 起手窗|反击 / 受击窗|拒绝动作|剩余法力|",
        "|---|---|---|---|---|---|---|---|---|---|---|---|",
    ]
    outcomes = []
    for k, (c, r) in enumerate(rows, 1):
        seats = c["seats"][::-1] if c["swap"] else c["seats"]
        wins = r["wins"][::-1] if c["swap"] else r["wins"]
        outcomes.append(
            f"{k} · {wins[0]} 比 {wins[1]}" + ("（平局）" if r["winner"] < 0 else "")
        )
        for i, (samples, b) in enumerate(zip(r["rounds"], r["bouts"]), 1):
            for j, (s, a) in enumerate(zip(samples, seats)):
                mechanisms = s.get("mechanisms", {})
                brace = (
                    f"{mechanisms.get('braceHits', 0)} / {mechanisms['braceWindows']}"
                    if "braceWindows" in mechanisms
                    else "—"
                )
                outcome = (
                    "平" if b["winner"] < 0 else ("胜" if b["winner"] == j else "负")
                )
                lines.append(
                    f"|{k} / {i}|{s['side']}|{a['hero']} / {a['tier']} / {a['build']} / {a['strategy']}|{outcome}|"
                    f"{s['visibleTicks']}|{b['stats'][j]['dealt']}|{s['controlHits']}|{brace}|{s['followUps']} / {s['exits']} / {s['comboWindows']}|"
                    f"{s['responses']} / {s['receivedWindows']}|{sum(s['actions']['rejected'].values())}|{s['manaLeft']:.1f}|"
                )
    return lines + [
        "",
        "整场结果（按上表场号）",
        "",
        *outcomes,
        "",
        "连放指一次获准技能后 20 刻内再次出手，撤退只计该窗口切换撤退。反击按受伤起 20 刻内产生实伤统计。动作拒绝不等同于战术失误。",
    ]


def run_team(case, directory, timeout, world):
    info = runner.prepare_map(world)
    require(all(info[k] == v for k, v in case["terrain"].items()), "terrain changed")
    (directory / "terrain.json").write_text(json.dumps(info))
    ids = ",".join(s["hero"] for s in case["seats"])
    a, b = case["seats"][0]["tier"], case["seats"][3]["tier"]
    swap = case["swap"]
    job = runner.Case(ids, case["seed"], b if swap else a, a if swap else b, swap)
    cmd = runner.command(
        job, info["scenarioId"], case["caseId"], directory / "report.xml", info["runId"]
    )
    cmd.append("-PaiExperiment=" + str(directory / "case.json"))
    start = time.time_ns()
    require(
        runner.launch(cmd, directory / "game.log", timeout) == 0, "team GameTest failed"
    )
    raw, _, _, _ = runner.verify(
        job, info["scenarioId"], case["caseId"], directory, start, arena=info
    )
    (directory / "summary.json").write_bytes(raw)


def team_details(directory, case, result):
    data = json.loads((directory / "summary.json").read_bytes())
    require(
        result["matchId"] == data["matchId"]
        and data["endReason"] == "crystal"
        and data["final"]
        and data["scenarioId"] == case["terrain"]["scenarioId"]
        and data["tempo"] == case["terrain"]["tempo"],
        "not a paired natural finish",
    )
    timings = [
        json.loads(line.split("[ai-server-work] ", 1)[1])
        for line in (directory / "game.log").read_text(errors="replace").splitlines()
        if "[ai-server-work] " in line
    ]
    require(
        {t["phase"] for t in timings} == {"opening", "sustained"},
        "missing server performance",
    )
    for a in case["seats"]:
        h = a["hero"]
        row = result["rows"][h]
        actual = next(s for s in data["seats"] if s["hero"] == h)
        require(
            row["route"] == actual["buildName"]
            and row["actions"]["strategy"] == a["strategy"]
            and a.get("mask", row["branches"]) == row["branches"]
            and actual["difficulty"] == a["tier"]
            and actual["assistPercent"] == runner.stats.ASSIST,
            "seat or assist mismatch",
        )
    return data, timings


def contrast(c1, r1, c2, r2):
    if any(c1.get(k) != c2.get(k) for k in ("terrain", "seed", "swap", "repeat")):
        return "场景、种子或阵营失配"
    if c1["seats"][1:] != c2["seats"][1:]:
        return "其他席请求失配"
    for seat in c1["seats"][1:]:
        h = seat["hero"]
        x, y = r1["rows"][h], r2["rows"][h]
        if any(x.get(k) != y.get(k) for k in ("route", "branches", "path")):
            return "其他席路线失配 " + h
        for u, v in zip(x["actual"]["choices"], y["actual"]["choices"]):
            if u and v and u != v:
                return "其他席专精失配 " + h
    a, b = c1["seats"][0], c2["seats"][0]
    if any(a[k] != b[k] for k in ("hero", "tier")):
        return "目标席角色或难度失配"
    if "auto" in (a["build"], b["build"]):
        return "自主观察"
    if a["strategy"] == b["strategy"]:
        return "构筑对照" if a != b else "重复"
    return "策略对照" if dict(a, strategy=b["strategy"]) == b else "同时改变打法与构筑"


def team_report(rows, out, records):
    lines = [
        "## 六席自然拆晶",
        "",
        "按输入首席对照。低血回复计本人从低于 30% 回到高于 50% 的存活窗口，不能直接归功于友军救援。",
        "",
        "|场|角色 / 侧|实际路线 / 策略|等级 / 收入|伤害 / 承伤|有效治疗 / 吸盾|控制 / 建筑|低血回复 / 危险窗|阵亡 / 卡住刻|",
        "|---|---|---|---|---|---|---|---|---|",
    ]
    summary = []
    valid = [r for r in records if r["status"] == "valid"]
    for ix, (c, r) in enumerate(rows):
        directory = out / valid[ix]["attempts"][-1]["dir"]
        data, timings = team_details(directory, c, r)
        server = next(v for v in timings if v["phase"] == "sustained")
        base = next(
            (
                (n, cb, rb)
                for n, (cb, rb) in enumerate(rows[:ix])
                if cb["swap"] == c["swap"] and cb["seed"] == c["seed"]
            ),
            None,
        )
        group = (
            f"对照第 {base[0] + 1} 场 · " + contrast(base[1], base[2], c, r)
            if base
            else "基线"
        )
        summary.append(
            f"- 第 {ix + 1} 场 · {group} · {data['tempo']} · {data['winner']} 胜 · 首塔 / 拆晶 {data['firstTowerTick']} / {data['crystalTick']} 刻 · 全局 AI / 稳态整服 P95 {data['matchAiPerf']['p95Ms']:.2f} / {server['p95Ns'] / 1e6:.2f} ms"
        )
        for s in data["seats"]:
            h = s["hero"]
            x = r["rows"][h]
            m = x["contribution"]
            lines.append(
                f"|{ix + 1}|{h} / {s['faction']}|{x['branches']} / {x['actions']['strategy']}|{s['level']} / {s['totalGoldEarned']}|"
                f"{s['heroDamage']} / {s['damageTaken']}|{m['healing']} / {m['shielding']}|{m['control']} / {m['building']}|"
                f"{x['recovered']} / {x['dangerWindows']}|{s['deaths']} / {s['stuckStage2Ticks'] + s['stuckStage3Ticks']}|"
            )
    return lines + ["", *summary]
