"""Ablate local pursuit without changing lane speed, penalties or rewards."""

import json
import sys
from hashlib import sha256
from math import dist
from pathlib import Path
from statistics import mean, median

from audit import csvfile, ratio
from relay import build
from relay_study import signature
from replication import ROOT, history
from same_tick import SameTick


class Engagement(SameTick):
    policy = "recent"

    def __init__(self, *a, **kw):
        super().__init__(*a, **kw)
        self.duel_at = {}
        self.local = 0

    def contact(self, h, v):
        self.duel_at[h] = self.duel_at[v] = self.t
        super().contact(h, v)

    def approach(self, h, dest, budget):
        if self.policy == "direct":
            return dest
        if self.policy == "recent" and self.t - self.duel_at.get(h, -100) > 6:
            return dest
        if self.policy == "threat" and not any(
            dist(h.pos, p) <= max(h.reach, e.reach) for e, p in self.visible[1 - h.side]
        ):
            return dest
        if self.policy == "escort" and (
            self.crab[h.side] > self.t
            or any(
                abs(w.s - self.board.towers[1 - h.side][self.tier[1 - h.side]]) <= 54
                for w in self.waves[h.side]
            )
        ):
            return dest
        picked = super().approach(h, dest, budget)
        self.local += picked != dest
        return picked


def run(out):
    out.mkdir(parents=True, exist_ok=False)
    variants = ("sight", "direct", "threat", "recent", "escort")
    rows = []
    for mode in variants:
        for duel, teams, idx, seed, swap, tiers in history():
            g = build((duel, teams, idx, seed, swap), factory=Engagement, native=True)
            g.tiers = tiers
            g.controlled = ()
            g.policy = mode
            g.prepare_routes(swap)
            stat = g.run()
            n = g.metrics["valid"] * 2
            rows.append(
                {
                    "mode": mode,
                    "case": idx,
                    "seed": seed,
                    "time": stat["seconds"],
                    "first": stat["first"],
                    "timeout": int(stat["winner"] < 0),
                    "wing": ratio(g.log["north"] + g.log["south"], n),
                    "near": ratio(g.log["screen_contact"], n),
                    "hit": ratio(g.log["off_hit"], n),
                    "deaths": g.log["deaths"],
                    "reroutes10": g.local * 600 / stat["seconds"],
                    "empty": ratio(g.log["empty_packs"], g.log["resolved_packs"]),
                }
            )
        print(mode, flush=True)
    csvfile(out / "trials.csv", rows)
    results = []
    for mode in variants:
        group = [r for r in rows if r["mode"] == mode]
        results.append(
            {
                "mode": mode,
                "n": len(group),
                **{
                    k: (
                        median
                        if k in ("time", "first")
                        else sum
                        if k == "timeout"
                        else mean
                    )(r[k] for r in group if r[k] is not None)
                    for k in list(group[0])[3:]
                },
            }
        )
    csvfile(out / "summary.csv", results)
    (out / "plan.json").write_text(
        json.dumps(
            {
                "sources": signature()
                | {
                    k: sha256((ROOT / k).read_bytes()).hexdigest()
                    for k in (
                        "long_check.py",
                        "same_tick.py",
                        "pace_test.py",
                        "reference.csv",
                    )
                }
            },
            indent=2,
        )
    )


if __name__ == "__main__":
    run(Path(sys.argv[1]))
