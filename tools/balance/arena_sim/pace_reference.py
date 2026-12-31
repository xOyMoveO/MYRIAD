"""Historical pace diagnostic. No fitting, no contaminated greybox sessions."""

import csv
import json
import sys
from hashlib import sha256
from pathlib import Path
from statistics import median

from audit import csvfile
from relay import build
from relay_study import signature
from replication import ROOT, history
from same_tick import SameTick


def run(out):
    out.mkdir(exist_ok=False, parents=True)
    with (ROOT / "reference.csv").open(encoding="utf-8-sig") as f:
        prior = {
            int(r["case"]): r for r in csv.DictReader(f) if r["cohort"] == "sample"
        }
    rows = []
    for duel, teams, idx, seed, swap, tiers in history():
        g = build((duel, teams, idx, seed, swap), factory=SameTick, native=True)
        g.tiers = tiers
        g.controlled = ()
        g.prepare_routes(swap)
        result = g.run()
        rows.append(
            {
                "case": idx,
                "seed": seed,
                "swap": int(swap),
                "seconds": result["seconds"],
                "first": result["first"],
                "timeout": int(result["winner"] < 0),
                "observed": float(prior[idx]["seconds"]),
                "firstObserved": float(prior[idx]["firstTowerSec"]),
            }
        )
    csvfile(out / "pace.csv", rows)
    (out / "plan.json").write_text(
        json.dumps(
            {
                "sources": signature()
                | {
                    k: sha256((ROOT / k).read_bytes()).hexdigest()
                    for k in (
                        "same_tick.py",
                        "long_check.py",
                        "pace_reference.py",
                        "reference.csv",
                    )
                },
                "observed": len(prior),
                "cases": len(rows),
                "reference": median(float(r["seconds"]) for r in prior.values()),
                "estimated": median(r["seconds"] for r in rows),
                "unresolved": sum(r["timeout"] for r in rows),
                "first": median(r["first"] for r in rows if r["first"] is not None),
            },
            indent=2,
        )
    )


if __name__ == "__main__":
    run(Path(sys.argv[1]))
