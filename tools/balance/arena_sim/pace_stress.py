"""Repeat the economic policy contrast under different lane movement assumptions."""

import json
import sys
from hashlib import sha256
from pathlib import Path
from statistics import mean, median

from audit import csvfile, ratio
from experiment import cases
from long_check import STYLES
from pace_test import Engagement
from relay import build
from relay_study import signature
from replication import ROOT


def run(out):
    out.mkdir(exist_ok=False, parents=True)
    panel = list(cases(STYLES, range(4), (82339, 85411)))
    modes = ("sight", "direct", "escort")
    all_rows = []
    with (out / "raw.jsonl").open("x") as f:
        for i, spec in enumerate(panel):
            for mode in modes:
                for changed in (0, 1):
                    g = build(spec, life=825, screen=True, factory=Engagement)
                    g.policy = mode
                    g.controlled = (0, 1) if changed else ()
                    g.prepare_routes(spec[-1])
                    stats = g.run()
                    c = g.log
                    v = sum(c[k] for k in ("lane", "north", "south", "crab"))
                    row = {
                        "case": i,
                        "mode": mode,
                        "new": changed,
                        "seed": spec[3],
                        "draft": spec[2],
                        "swap": int(spec[4]),
                        "style": "-".join(spec[0]),
                        "time": stats["seconds"],
                        "unresolved": int(stats["winner"] < 0),
                        "wing": ratio(c["north"] + c["south"], v),
                        "hit": ratio(c["off_hit"], v),
                        "pvp": ratio(
                            c["north_pvp"] + c["south_pvp"],
                            sum(
                                c[z + "_pvp"]
                                for z in ("north", "south", "lane", "crab", "base")
                            ),
                        ),
                        "loss": ratio(
                            sum(t["lost"] for t in g.sides),
                            sum(t["wave"] for t in g.sides),
                        ),
                        "raid10": sum(p.stolen for p in g.camps)
                        * 600
                        / stats["seconds"],
                        "deaths10": c["deaths"] * 600 / stats["seconds"],
                        "privateEmpty": 50 * sum(not t["jungle"] for t in g.sides),
                        "guardSolo": c["guard_last_hit"],
                    }
                    all_rows.append(row)
                    print(json.dumps(row), file=f, flush=True)
            if (i + 1) % 8 == 0:
                print(i + 1, len(panel), flush=True)
    csvfile(out / "pairs.csv", all_rows)
    summary = []
    for mode in modes:
        for changed in (0, 1):
            rows = [r for r in all_rows if r["mode"] == mode and r["new"] == changed]
            summary.append(
                {
                    "mode": mode,
                    "new": changed,
                    "n": len(rows),
                    **{
                        k: (
                            median
                            if k == "time"
                            else sum
                            if k == "unresolved"
                            else mean
                        )(r[k] for r in rows if r[k] is not None)
                        for k in list(rows[0])[7:]
                    },
                }
            )
    csvfile(out / "summary.csv", summary)
    (out / "plan.json").write_text(
        json.dumps(
            {
                "groups": len(panel),
                "sources": signature()
                | {
                    k: sha256((ROOT / k).read_bytes()).hexdigest()
                    for k in (
                        "long_check.py",
                        "same_tick.py",
                        "pace_test.py",
                        "pace_stress.py",
                    )
                },
            },
            indent=2,
        )
    )


if __name__ == "__main__":
    run(Path(sys.argv[1]))
