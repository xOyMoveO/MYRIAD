"""Screen two forms of payout on three completely different route graphs."""

import json
import sys
from collections import defaultdict
from hashlib import sha256
from itertools import product
from pathlib import Path
from statistics import mean

from audit import csvfile
from choice_study import inspect
from crossover import identity
from experiment import PILOT, cases
from relay import build
from replication import ROOT


def signature():
    return identity() | {
        k: sha256((ROOT / k).read_bytes()).hexdigest()
        for k in (
            "relay_study.py",
            "relay.py",
            "commitments.py",
            "choice_study.py",
            "approaches.py",
            "entrances.py",
            "contest.py",
            "transfer.py",
            "field_choice.py",
            "timed_camps.py",
            "audit.py",
        )
    }


def run(out):
    out.mkdir(parents=True, exist_ok=False)
    panel = list(cases(PILOT, range(4), (39427,)))
    interventions = list(
        product(
            ("garden", "fork", "delta"), (False, True), ("push", "relief"), (550, 825)
        )
    )
    rows = []
    failed = []
    for i, row in enumerate(panel):
        group = []
        for layout, partial, purpose, life in interventions:
            game = build(
                row, layout, partial=partial, purpose=purpose, life=life, screen=True
            )
            result = inspect(game)
            if result is None:
                failed.append([i, layout, partial, purpose, life])
                continue
            gates = [game.camps[j] for j in game.gates]
            group.append(
                {
                    "case": i,
                    "layout": layout,
                    "split": int(partial),
                    "pay": purpose,
                    "hp": life,
                    "screens": game.screens,
                    "stages": sum(len(c.owners) for c in gates),
                    "divided": sum(c.divided for c in gates),
                    "healing": game.log["spring_heal"],
                    **result,
                }
            )
        if len(group) == len(interventions):
            rows.extend(group)
    csvfile(out / "runs.csv", rows)
    grouped = defaultdict(list)
    for r in rows:
        grouped[r["layout"], r["split"], r["pay"], r["hp"]].append(r)
    csvfile(
        out / "summary.csv",
        (
            {
                "layout": layout,
                "split": split,
                "pay": purpose,
                "hp": life,
                "n": len(v),
                **{
                    k: mean(a[k] for a in v if a[k] is not None) for k in list(v[0])[5:]
                },
            }
            for (layout, split, purpose, life), v in grouped.items()
        ),
    )
    (out / "plan.json").write_text(
        json.dumps(
            {"sources": signature(), "early": failed, "groups": len(panel)}, indent=2
        )
    )


if __name__ == "__main__":
    run(Path(sys.argv[1]))
