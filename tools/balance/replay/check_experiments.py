"""Audit an archived AI batch without launching Java or reading the current checkout's rules."""

import argparse
import json
from collections import Counter
from pathlib import Path

if __package__:
    from . import experiments as exp
else:
    import experiments as exp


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
            uid = row["result"].get("matchId", expected)
            exp.require(uid not in seen, "duplicate match")
            seen.add(uid)
        yield row


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("directory", type=Path)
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


if __name__ == "__main__":
    main()
