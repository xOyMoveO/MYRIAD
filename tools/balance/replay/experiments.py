"""Reproducible, resumable single-server AI experiments. No client or production hooks."""

import argparse
import hashlib
import json
import subprocess
import time
import xml.etree.ElementTree as ET
from pathlib import Path

if __package__:
    from . import arena_experiments as arena
    from . import run_ai_matches as runner
else:
    import arena_experiments as arena
    import run_ai_matches as runner

ROOT = runner.ROOT
require = runner.stats.require
TESTS = {
    "window": "ai_candidates",
    "duel": "ai_duel_experiment",
    "team": "ai_full_match",
}


def digest(data):
    return hashlib.sha256(data).hexdigest()


def key(value):
    return digest(json.dumps(value, sort_keys=True, allow_nan=False).encode())


def write(path, value):
    tmp = path.with_suffix(".tmp")
    tmp.write_text(
        json.dumps(value, ensure_ascii=False, indent=2, allow_nan=False) + "\n",
        encoding="utf-8",
    )
    tmp.replace(path)


def source():
    def git(*args):
        return subprocess.check_output(["git", *args], cwd=ROOT, text=True).strip()

    return {
        "commit": git("rev-parse", "HEAD"),
        "dirty": bool(git("status", "--porcelain")),
        "fingerprint": runner.fingerprint(),
        "driver": key(
            [
                digest(Path(f).read_bytes())
                for f in (
                    __file__,
                    arena.__file__,
                    runner.__file__,
                    runner.stats.__file__,
                )
            ]
        ),
    }


def seat(hero, build="auto", tier="hard", strategy="policy", **options):
    return dict(hero=hero, build=build, tier=tier, strategy=strategy, **options)


def windows(hero, opponent, seed, screen):
    """One JVM per sample avoids leaking summoned actors, effects or clocks across builds."""
    cases = []
    for scene in ("fixed", "moving", "pressure", "ally"):
        for level, gold in (
            [(4, 1700), (12, 5200), (20, 11000), (15, 6500)] if screen else [(12, 5200)]
        ):
            actors = [
                seat(hero, "main"),
                seat(hero, "starter"),
                seat(hero, "main", strategy="poke"),
            ]
            if screen:
                actors += [seat(hero, b) for b in ("A", "B", "auto", "signature")]
                actors += [seat(hero, "main", mask=m) for m in range(8)]
            for actor in actors:
                cases.append(
                    {
                        "actor": actor,
                        "opponent": opponent,
                        "seed": seed,
                        "scene": scene,
                        "distance": 3.5,
                        "ticks": 80,
                        "level": level,
                        "gold": gold,
                    }
                )
    return {
        "kind": "window",
        "initial": len(cases),
        "cases": cases,
        "holdout": [
            {
                "seed": seed + 1,
                "opponent": next(
                    h for h in runner.stats.HERO_NAMES if h not in (hero, opponent)
                ),
            }
        ],
    }


def validate(plan):
    cases = plan["cases"]
    require(
        plan["kind"] in TESTS
        and cases
        and type(plan["initial"]) is int
        and 0 < plan["initial"] <= len(cases) <= 3 * plan["initial"],
        "invalid initial or added budget",
    )
    require(
        len({key(c) for c in cases}) == len(cases),
        "duplicate cases: vary seed or explicit repeat",
    )
    for c in cases:
        if plan["kind"] != "window":
            arena.validate_case(plan["kind"], c)
        if plan["kind"] == "team":
            require(c["terrain"] == cases[0]["terrain"], "one map per batch")
        require(
            type(c["seed"]) is int
            and -(2**63) <= c["seed"] < 2**63
            and "caseId" not in c,
            "invalid seed or reserved field",
        )
        require(
            not any(
                all(c.get(k) == v for k, v in h.items())
                for h in plan.get("holdout", [])
            ),
            "holdout leaked into search",
        )


def verify(directory, test, case_id):
    root = ET.parse(directory / "report.xml").getroot()
    require(
        [n.get("name") for n in root.iter("testcase")] == ["myriad:" + test]
        and not any(
            n.tag in ("error", "failure", "skipped")
            or any(int(n.get(k, 0)) for k in ("errors", "failures", "skipped"))
            for n in root.iter()
        ),
        "wrong or failed GameTest",
    )
    log = (directory / "game.log").read_text(encoding="utf-8", errors="replace")
    records = [
        json.loads(line.split("[ai-experiment] ", 1)[1])
        for line in log.splitlines()
        if "[ai-experiment] " in line
    ]
    require(
        len(records) == 1 and records[0]["caseId"] == case_id,
        "missing or mismatched result",
    )
    raw, binding = runner.paired_snapshot(records[0])
    snapshot = directory.parent.parent / binding["file"]
    if not snapshot.exists():
        snapshot.write_bytes(raw)
    require(digest(snapshot.read_bytes()) == binding["sha256"], "snapshot drift")
    return records[0]["result"], binding


def execute(kind, case, directory, timeout, world):
    test = TESTS[kind]
    request = directory / "case.json"
    write(request, case)
    if kind == "team":
        arena.run_team(case, directory, timeout, world)
        result, binding = verify(directory, test, case["caseId"])
        arena.team_details(directory, case, result)
        return result, binding
    cmd = runner.command(
        runner.Case("012345", case["seed"], "hard", "hard", False),
        "fixture-v1",
        case["caseId"],
        directory / "report.xml",
    )
    cmd = [arg for arg in cmd if not arg.startswith(("-Pai", "-PgameTestFilter"))]
    cmd += ["-PgameTestFilter=myriad:" + test, "-PaiExperiment=" + str(request)]
    require(
        runner.launch(cmd, directory / "game.log", timeout) == 0,
        "GameTest failed, see game.log",
    )
    result, binding = verify(directory, test, case["caseId"])
    if kind == "duel":
        arena.validate_duel(case, result)
    return result, binding


def window_report(rows):
    lines = [
        "## 受控交锋",
        "",
        "血量回升含自然回复，吸盾只计外压当刻。扣血刻按目标生命净减少计，同刻多击合并。对照限同场景同条件。",
        "",
        "|场景|等级|方案 / 策略|分支|可见刻|扣血刻|扣血|受压掉血|吸盾|血量回升|控制刻|剩余法力|",
        "|---|---|---|---|---|---|---|---|---|---|---|---|",
    ]
    groups = {}
    for c, r in rows:
        a = c["actor"]
        lines.append(
            f"|{c['scene']}|{c['level']}|{a['hero']} {a['build']} / {a['strategy']}|{r['branches']}|"
            f"{r['visibleTicks']}|{r['damageTicks']}|{r['damage']:.1f}|{r['pressureLoss']:.1f}|"
            f"{r['absorbed']:.1f}|{r['hpRestored']:.1f}|{r['controlledTicks']}|{r['manaLeft']:.1f}|"
        )
        cond = {k: v for k, v in c.items() if k != "actor"}
        groups.setdefault(key([cond, a["hero"], a["tier"], a["strategy"]]), []).append(
            (a, r, c)
        )
    lines += [
        "",
        "## 候选初筛",
        "",
        (
            "仅按同条件内扣血、吸盾、血量回升、控制、生存、剩余法力和受压损失做非支配筛选。"
            "新手复核失误代价，主流复核跨场景稳定性，特色复核优势条件，自主方案单列观察。入围仅表示值得复验。"
        ),
        "",
    ]
    for group in groups.values():

        def values(r):
            return [
                r[k]
                for k in (
                    "damage",
                    "absorbed",
                    "hpRestored",
                    "controlledTicks",
                    "alive",
                    "manaLeft",
                )
            ] + [-r["pressureLoss"]]

        for a, r, c in group:
            name = f"{c['scene']} L{c['level']} {a['hero']} {a['build']} {r['branches']} {a['strategy']} {key(a)[:8]}"
            rivals = [(b, s) for b, s, _ in group if b["build"] != "auto" and b != a]
            better = [
                b
                for b, s in rivals
                if all(x >= y for x, y in zip(values(s), values(r)))
                and values(s) != values(r)
            ]
            if a["build"] == "auto" or not rivals:
                why = "自主观察或没有可比候选"
            elif better:
                why = "暂不入围，同条件各项均不优于 " + key(better[0])[:8]
            else:
                why = "入围，未发现全面占优的替代方案"
            lines.append(f"- {name} · {why}")
    return lines


def report(out, manifest):
    records = manifest["samples"]
    plan = manifest["plan"]
    rows = [(r["case"], r["result"]) for r in records if r["status"] == "valid"]
    elapsed = sum(
        t["seconds"] for r in records for t in r["attempts"] if "seconds" in t
    )
    lines = [
        "# AI 实验记录",
        "",
        (
            f"初始 {plan['initial']}，追加 {len(records) - plan['initial']}，"
            f"有效 {len(rows)}/{len(records)}，已计时 {elapsed:.1f} 秒。未完成项不计胜负。"
        ),
        "",
        "复验保留条件 " + json.dumps(plan.get("holdout", []), ensure_ascii=False),
        "",
    ]
    for row in records:
        for t in row["attempts"]:
            if t["status"] != "valid":
                lines.append(f"- {t['dir']} · {t['status']} · {t.get('reason', '')}")
    if rows:
        kind = plan["kind"]
        if kind == "window":
            lines.extend(window_report(rows))
        elif kind == "duel":
            lines.extend(arena.duel_report(rows))
        else:
            lines.extend(arena.team_report(rows, out, records))
    (out / "report.md").write_text("\n".join(lines) + "\n", encoding="utf-8")


def files(path):
    return {p.name: digest(p.read_bytes()) for p in path.iterdir() if p.is_file()}


def run(plan, out, timeout, limit=None, world=None):
    validate(plan)
    out = out.resolve()
    if plan["kind"] == "team":
        require(
            world and not out.is_relative_to(world.resolve()),
            "supply --world; output must be outside the world",
        )
        require(
            runner.prepare_map(world, inspect=True) == plan["cases"][0]["terrain"],
            "map mismatch",
        )
    out.mkdir(parents=True, exist_ok=True)
    ledger = out / "manifest.json"
    stamp = source()
    if ledger.exists():
        m = json.loads(ledger.read_text())
        old = m["plan"]
        require(
            m["source"] == stamp
            and {**old, "cases": plan["cases"]} == plan
            and old["cases"] == plan["cases"][: len(old["cases"])],
            "source or conditions changed",
        )
        if "snapshot" in m:
            snap = m["snapshot"]
            require(
                digest((out / snap["file"]).read_bytes()) == snap["sha256"],
                "snapshot corrupted",
            )
    else:
        require(not any(out.iterdir()), "use empty directory")
        m = {"format": 1, "source": stamp, "assist": runner.stats.ASSIST, "samples": []}
    m["plan"] = plan
    for c in plan["cases"][len(m["samples"]) :]:
        m["samples"].append(
            {
                "case": c,
                "id": key([stamp, plan["kind"], c]),
                "status": "pending",
                "attempts": [],
            }
        )

    write(out / "plan.json", plan)
    m["replay"] = (
        "python tools/balance/replay/experiments.py --plan plan.json --output NEW_DIRECTORY"
    )

    if plan["kind"] == "team":
        m["replay"] += " --world SAME_MAP"
    seen = set()

    def save():
        write(ledger, m)
        report(out, m)

    save()
    done = 0
    for idx, row in enumerate(m["samples"], 1):
        require(
            row["case"] == plan["cases"][idx - 1]
            and row["id"] == key([stamp, plan["kind"], row["case"]]),
            "manifest drift",
        )
        if row["status"] == "valid":
            uid = row["result"].get("matchId", row["id"])
            require(uid not in seen, "duplicate match")
            seen.add(uid)
            last = row["attempts"][-1]
            require(
                last["files"] == files(out / last["dir"])
                and last["resultHash"] == key(row["result"]),
                "accepted evidence changed",
            )
            continue
        if limit and done >= limit:
            break
        if row["status"] == "running":
            row["attempts"][-1].update(
                status="interrupted", reason="previous process exited"
            )
        directory = out / "runs" / f"{idx:04}-{len(row['attempts']) + 1}"
        directory.mkdir(parents=True)
        print(f"{idx}/{len(m['samples'])} {directory.name}", flush=True)
        trial = {"dir": str(directory.relative_to(out)), "status": "running"}
        row["attempts"].append(trial)
        row["status"] = "running"
        save()
        start = time.monotonic()
        try:
            result, binding = execute(
                plan["kind"],
                dict(row["case"], caseId=row["id"]),
                directory,
                timeout,
                world,
            )
            require(source() == stamp, "source changed during trial")
            require(
                m.setdefault("snapshot", binding) == binding, "rule binding changed"
            )
            uid = result.get("matchId", row["id"])
            require(uid not in seen, "duplicate match")
            seen.add(uid)
            row.update(status="valid", result=result)
            trial.update(status="valid", files=files(directory), resultHash=key(result))
        except (Exception, KeyboardInterrupt) as exc:
            state = (
                "interrupted"
                if isinstance(exc, KeyboardInterrupt)
                else "timeout"
                if isinstance(exc, subprocess.TimeoutExpired)
                else "failed"
            )
            row["status"] = state
            reason = (
                f"超过 {timeout} 秒，未计入有效场次"
                if state == "timeout"
                else str(exc) or "运行中断"
            )
            trial.update(status=state, reason=reason)
            raise
        finally:
            trial["seconds"] = round(time.monotonic() - start, 3)
            save()
        done += 1


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--plan", type=Path, required=True)
    p.add_argument("--output", type=Path)
    p.add_argument("--generate", choices=["smoke", "screen", "duel", "roster", "team"])
    p.add_argument("--world", type=Path)
    p.add_argument("--lineup", default="chixiao,luoxia,qingluo,hanze,fenjue,yingxiao")
    p.add_argument("--hero", default="qingluo")
    p.add_argument("--opponent", default="chixiao")
    p.add_argument("--seed", type=int, default=371)
    p.add_argument("--timeout", type=int, default=600)
    p.add_argument("--limit", type=int)
    a = p.parse_args()
    if a.timeout < 1 or a.limit is not None and a.limit < 1:
        p.error("timeout and limit must be positive")
    if a.generate:
        a.plan.parent.mkdir(parents=True, exist_ok=True)
        if a.plan.exists():
            p.error("choose a new plan file")
        if a.generate in ("duel", "roster"):
            plan = arena.duels(seat, a.hero, a.opponent, a.seed, a.generate == "roster")
        elif a.generate == "team":
            if not a.world:
                p.error("team requires --world")
            plan = arena.team(seat, a.lineup, a.seed, a.world)
        else:
            plan = windows(a.hero, a.opponent, a.seed, a.generate == "screen")
        validate(plan)
        write(a.plan, plan)
    else:
        plan = json.loads(a.plan.read_text(encoding="utf-8"))
        validate(plan)
    print(plan["kind"], len(plan["cases"]), flush=True)
    if a.output:
        with runner.session_capacity.batch(ROOT, "ai-experiments"):
            run(plan, a.output, a.timeout, a.limit, a.world)


if __name__ == "__main__":
    main()
