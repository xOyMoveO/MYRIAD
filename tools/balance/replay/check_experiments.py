"""Audit an archived AI batch without launching Java or reading the current checkout's rules."""

import argparse
import json
from collections import Counter
from pathlib import Path

if __package__:
    from . import experiments as exp
else:
    import experiments as exp


def audit_draft(sample):
    """Decode the actual submitted DuelBuild independently of the budget UI."""
    name, payload = sample["encoding"].split(":")
    exp.require(
        len(payload) == 21 and payload[0] in "01234567", "invalid duel encoding"
    )
    digits = [int(v, 16) for v in payload]
    actual = sample["actual"]
    exp.require(
        name == actual["hero"]
        and sum(digits[1:5]) == 15
        and digits[5:11] == actual["attributes"]
        and digits[11:16] == actual["choices"][:5]
        and digits[16:] == sample["belt"]
        and 0 <= actual["gold"] <= 6500,
        "duel purchases differ from submitted draft",
    )


def review_team(out, rows):
    lines = [
        "# 双边构筑与策略复核",
        "",
        (
            "同一地图、种子、阵营和难度内只换第一席。先比对另外五席的实际分支、路线和共同到达的专精，再列出终局投入差异。"
            "经济与局长会改变可达节点。终局不同的场次只说明固定方案下的整局表现，不能据此分离同投入的单角色强度。"
        ),
        "",
        "|场|侧|对照|第一席|接战改写 / 调用|实际扣血 / 承伤|治疗 / 吸盾|建筑伤害|其余五席终局投入差异|",
        "|---|---|---|---|---|---|---|---|---|",
    ]
    bases = {}
    attrs = ("strength", "wisdom", "speed", "defense", "cooldown", "movement_speed")
    details = []
    for i, row in enumerate(rows, 1):
        c = row["case"]
        r = row["result"]
        directory = out / row["attempts"][-1]["dir"]
        data = json.loads((directory / "summary.json").read_text(encoding="utf-8"))
        seats = {s["hero"]: s for s in data["seats"]}
        ids = [s["hero"] for s in c["seats"]]
        h = ids[0]
        actor = seats[h]
        x = r["rows"][h]
        a = x["actions"]
        b = x["contribution"]
        inputs = {
            hero: (
                seats[hero]["skillsLearned"],
                seats[hero]["attributes"],
                r["rows"][hero]["actual"]["choices"],
            )
            for hero in ids
        }
        group = (c["seed"], c["swap"], c.get("repeat"))
        if group in bases:
            ref, ref_result, ref_inputs = bases[group]
            label = exp.arena.contrast(ref, ref_result, c, r)
            changes = [other for other in ids[1:] if inputs[other] != ref_inputs[other]]
            if (
                label == "策略对照"
                and not a["changedCalls"]
                and not ref_result["rows"][h]["actions"]["changedCalls"]
            ):
                label = "未触发策略差异"
        else:
            bases[group] = (c, r, inputs)
            label = "基线"
            changes = []
        lines.append(
            f"|{i}|{actor['faction']}|{label}|{h}|{a['changedCalls']} / {a['engageCalls']}|"
            f"{actor['heroDamage']} / {actor['damageTaken']}|{b['healing']} / {b['shielding']}|{b['building']}|"
            f"{'、'.join(changes) or '无'}|"
        )
        for name in ids:
            seat = seats[name]
            sample = r["rows"][name]
            path = sample.get("path")
            reason = "自主或原有模板，按实际投入复核"
            if path:
                missing = sample.get("unpurchased", "")
                price = sample.get("nextPrice")
                if not missing:
                    reason = "无未达记录"
                else:
                    cause = (
                        "余额不足"
                        if seat["gold"] < price
                        else "余额足够，复核上限与购买时机"
                    )
                    reason = f"下一项 {attrs[int(missing[0])]}，报价 {price}，{cause}"
            details.append(
                f"|{i}|{name}|{seat['level']}|{seat['gold']}|{sample.get('unlearned', '') or '—'}|{reason}|"
            )
    return lines + [
        "",
        "## 未达节点",
        "",
        "终局技能和购点读正式结算。逐点计划只列剩余等级的预期技能。空白或自主方案查原始记录。",
        "",
        "|场|角色|等级|剩余金|剩余等级技能|下一属性节点|",
        "|---|---|---|---|---|---|",
        *details,
    ]


def audited_rows(out):
    out = out.resolve()
    m = json.loads((out / "manifest.json").read_text(encoding="utf-8"))
    plan = m["plan"]
    exp.validate(plan)
    exp.require(
        m["format"] == 1 and m["assist"] == exp.runner.stats.ASSIST,
        "unknown experiment conditions",
    )
    exp.require(
        plan == json.loads((out / "plan.json").read_text(encoding="utf-8")),
        "plan changed",
    )
    exp.require(len(m["samples"]) == len(plan["cases"]), "missing or extra cases")
    if "snapshot" in m:
        b = m["snapshot"]
        raw = (out / exp.runner.SNAPSHOT.name).read_bytes()
        snap = json.loads(raw)
        rules = json.dumps(
            snap["rules"],
            ensure_ascii=False,
            sort_keys=True,
            separators=(",", ":"),
            allow_nan=False,
        )
        exp.require(
            exp.digest(raw) == b["sha256"]
            and exp.digest(rules.encode()) == b["rulesSha256"] == snap["rulesSha256"],
            "snapshot mismatch",
        )
    seen = set()
    for idx, row in enumerate(m["samples"], 1):
        expected = exp.key([m["source"], plan["kind"], plan["cases"][idx - 1]])
        exp.require(
            row["case"] == plan["cases"][idx - 1] and row["id"] == expected,
            "case identity mismatch",
        )
        attempts = row["attempts"]
        complete = row["status"] == "valid"
        exp.require(
            row["status"] == (attempts[-1]["status"] if attempts else "pending")
            and sum(t["status"] == "valid" for t in attempts) == int(complete),
            "inconsistent attempts",
        )
        if complete:
            trial = attempts[-1]
            directory = out / "runs" / f"{idx:04}-{len(attempts)}"
            exp.require(
                trial["dir"] == directory.relative_to(out).as_posix()
                and directory.resolve() == directory
                and not any(f.is_symlink() for f in directory.iterdir()),
                "unexpected evidence path",
            )
            exp.require(
                trial["files"] == exp.files(directory)
                and trial["resultHash"] == exp.key(row["result"]),
                "changed artifacts",
            )
            request = json.loads((directory / "case.json").read_text(encoding="utf-8"))
            exp.require(
                request == dict(row["case"], caseId=expected), "unexpected input"
            )
            marks = [
                json.loads(line.split("[ai-experiment] ", 1)[1])
                for line in (directory / "game.log")
                .read_text(encoding="utf-8", errors="replace")
                .splitlines()
                if "[ai-experiment] " in line
            ]
            exp.require(
                len(marks) == 1
                and marks[0]["caseId"] == expected
                and marks[0]["rulesSha256"] == m["snapshot"]["rulesSha256"]
                and marks[0]["result"] == row["result"],
                "mismatched runtime output",
            )
            if plan["kind"] == "duel":
                exp.arena.validate_duel(row["case"], row["result"])
                for samples in row["result"]["rounds"]:
                    for sample in samples:
                        audit_draft(sample)
            if plan["kind"] == "team":
                c = row["case"]
                data, _ = exp.arena.team_details(directory, c, row["result"])
                arena = json.loads((directory / "terrain.json").read_text())
                exp.require(
                    all(arena[k] == v for k, v in c["terrain"].items()),
                    "changed map metadata",
                )
                a, b = c["seats"][0]["tier"], c["seats"][3]["tier"]
                job = exp.runner.Case(
                    ",".join(s["hero"] for s in c["seats"]),
                    c["seed"],
                    b if c["swap"] else a,
                    a if c["swap"] else b,
                    c["swap"],
                )
                _, actual, _ = exp.runner.read_case(
                    job, arena["scenarioId"], expected, directory, None, arena=arena
                )
                exp.require(
                    actual == data
                    and actual["rulesSha256"] == m["snapshot"]["rulesSha256"],
                    "runtime mismatch",
                )
            uid = row["result"].get("matchId", expected)
            exp.require(uid not in seen, "duplicate match")
            seen.add(uid)
        yield row


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("directory", type=Path)
    p.add_argument(
        "--team-review",
        type=Path,
        help="Write the six-seat comparison to a new Markdown file",
    )
    args = p.parse_args()
    rows = list(audited_rows(args.directory))
    stats = Counter(r["status"] for r in rows)
    print(
        json.dumps(
            {
                "cases": len(rows),
                "status": stats,
                "attempts": sum(len(r["attempts"]) for r in rows),
            }
        )
    )
    if stats["valid"] != len(rows):
        raise SystemExit("Incomplete batch")
    if args.team_review:
        exp.require(
            all("terrain" in r["case"] for r in rows), "requires a completed team batch"
        )
        content = review_team(args.directory, rows)
        with args.team_review.open("x", encoding="utf-8") as stream:
            stream.write("\n".join(content) + "\n")


if __name__ == "__main__":
    main()
