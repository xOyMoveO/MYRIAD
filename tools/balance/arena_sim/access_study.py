"""Inspect each pair of mirror routes with the original and responsive policies."""

import json
import sys
from hashlib import sha256
from itertools import product
from pathlib import Path
from statistics import mean

from access import equip
from audit import csvfile
from choice_study import inspect
from experiment import PILOT, cases
from relay import build
from relay_study import signature
from replication import ROOT


def run(out):
    out.mkdir(exist_ok=False, parents=True)
    rows = []
    failed = []
    arms = list(product(("fork", "bridge", "sides", "both"), (False, True)))
    schedule = list(cases(PILOT, range(4), (58313, 59243)))
    for i, r in enumerate(schedule):
        group = []
        for name, responsive in arms:
            g = equip(
                build(
                    r,
                    "fork",
                    entry=responsive,
                    keep=responsive,
                    screen=responsive,
                    life=550,
                ),
                name,
            )
            result = inspect(g)
            if result is None:
                failed.append([i, name, responsive])
                continue
            for j in g.gates:
                c = g.camps[j]
                area = "north" if c.pos[1] < 0 else "south"
                result[area + "Clears"] = c.clears
                result[area + "Combat"] = sum(
                    "combat" in ev for (loc, _), ev in g.claims.items() if loc == j
                )
            group.append(
                {
                    "case": i,
                    "name": name,
                    "ai": int(responsive),
                    "seed": r[3],
                    "swap": int(r[4]),
                    "draft": r[2],
                    "roster": "-".join(r[0]),
                    **result,
                }
            )
        if len(group) == len(arms):
            rows.extend(group)
    csvfile(out / "pairs.csv", rows)
    summary = []
    for name, ai in arms:
        group = [r for r in rows if r["name"] == name and r["ai"] == ai]
        summary.append(
            {
                "name": name,
                "ai": int(ai),
                "n": len(group),
                **{
                    k: mean(v[k] for v in group if v[k] is not None)
                    for k in list(group[0])[7:]
                },
            }
        )
    csvfile(out / "summary.csv", summary)
    (out / "plan.json").write_text(
        json.dumps(
            {
                "groups": len(schedule),
                "early": failed,
                "sources": signature()
                | {
                    k: sha256((ROOT / k).read_bytes()).hexdigest()
                    for k in ("access.py", "access_study.py")
                },
            },
            indent=2,
        )
    )


if __name__ == "__main__":
    run(Path(sys.argv[1]))
