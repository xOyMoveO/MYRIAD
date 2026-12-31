"""Replay the exact public-timer arm, reconciling trial-by-trial with archived counts."""

import csv
import json
import sys
from collections import Counter
from hashlib import sha256
from pathlib import Path

from approaches import END
from audit import csvfile
from contest import measure, setup
from crossover import identity
from experiment import PLAY, cases
from field_choice import Tracked
from replication import ROOT


def repeat(out, prior=None):
    out.mkdir(exist_ok=False, parents=True)
    styles = list(zip(PLAY, PLAY[1:] + PLAY[:1], strict=True))
    rows = []
    metrics = []
    if prior:
        with prior.open(encoding="utf-8-sig") as f:
            baseline = {
                (int(r["case"]), float(r["speed"])): r
                for r in csv.DictReader(f)
                if r["cell"] == "111"
            }
    for i, r in enumerate(cases(styles, range(4), (35753, 36217))):
        for speed in (0.8, 1, 1.2):
            g = setup(r, "111", speed, Tracked)
            result = measure(g)
            if result is None:
                raise ValueError("early end")
            if prior:
                ref = baseline[i, speed]
                for k, n in result.items():
                    if n is None and not ref[k]:
                        continue
                    if abs(float(ref[k]) - n) > 0.000006:
                        raise ValueError((k, n, ref[k]))
            metrics.append({"case": i, "speed": speed, **result})
            part = list(g.decisions.report(END))
            if (
                len(part) != 2 * result["gate_spawns"]
                or sum(x["paid"] is not None for x in part) != result["gate_clears"]
            ):
                raise ValueError("unbalanced generations")
            rows.extend({"case": i, "speed": speed, **x} for x in part)
    csvfile(out / "runs.csv", metrics)
    csvfile(out / "attempts.csv", rows)
    stages = ["listed", "safe", "bid", "order", "move", "arrive", "strike", "paid"]
    for r in rows:
        mark = [int(r[k] is not None) for k in stages]
        if mark != sorted(mark, reverse=True):
            raise ValueError(r)
    counts = []
    for scope, group in [("all", rows), ("mature", [x for x in rows if x["window30"]])]:
        pair = list(zip(group[::2], group[1::2], strict=True))
        for k in (*stages, "seen", "over_lane"):
            n = lambda p, stage=k: p[stage] is not None
            counts.append(
                {
                    "scope": scope,
                    "stage": k,
                    "teams": sum(map(n, group)),
                    "oneOrMore": sum(n(x) or n(y) for x, y in pair),
                    "both": sum(n(x) and n(y) for x, y in pair),
                }
            )
        print(scope, len(group), Counter(x["reason"] for x in group))
    csvfile(out / "stages.csv", counts)
    (out / "plan.json").write_text(
        json.dumps(
            {
                "matches": len(metrics),
                "prior": sha256(prior.read_bytes()).hexdigest() if prior else None,
                "sources": identity()
                | {
                    k: sha256((ROOT / k).read_bytes()).hexdigest()
                    for k in (
                        "replay_gates.py",
                        "field_choice.py",
                        "contest.py",
                        "approaches.py",
                        "entrances.py",
                        "transfer.py",
                        "timed_camps.py",
                        "audit.py",
                    )
                },
            },
            indent=2,
        )
    )


if __name__ == "__main__":
    repeat(Path(sys.argv[1]), Path(sys.argv[2]) if len(sys.argv) > 2 else None)
