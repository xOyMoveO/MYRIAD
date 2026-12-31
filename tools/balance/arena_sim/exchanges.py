"""Observe swaps around crab takedowns without exposing future information to a controller."""

import json
import sys
from collections import Counter
from hashlib import sha256
from pathlib import Path
from statistics import mean, median

from access import equip
from audit import csvfile, ratio
from experiment import PLAY, cases
from long_check import Full
from relay import build
from relay_study import signature
from replication import ROOT

MODES = ("push", "north-heal", "south-heal", "south-stage")


class Trades(Full):
    def __init__(self, *args, **kwargs):
        super().__init__(*args, **kwargs)
        self.taken = []
        self.open_at = {}

    def move(self):
        for i in self.gates:
            c = self.camps[i]
            self.open_at[self.t, c.pos[1] > 0] = c.hp > 0
        super().move()

    def farm_pay(self, h, gold, xp):
        if self.settling:
            c = self.camps[h.job]
            if c.site.kind == "crab" or h.job in self.gates:
                name = (
                    "crab"
                    if c.site.kind == "crab"
                    else "south"
                    if c.pos[1] > 0
                    else "north"
                )
                self.taken.append((self.t, name, h.side))
        super().farm_pay(h, gold, xp)


def accounting(events, opened, stop):
    # At least 30 s on either side. End-of-game windows stay censored.
    counts = Counter()
    for tick, kind, side in events:
        if kind != "crab" or tick < 30 or tick + 30 >= stop:
            continue
        counts["boss"] += 1
        won = set()
        for wing in ("north", "south"):
            eligible = opened[tick, wing == "south"]
            counts[wing + "Open"] += eligible
            for t, k, team in events:
                if k != wing or abs(t - tick) > 30:
                    continue
                tag = "Same" if team == side else "Other"
                won.add(wing + tag)
                if t >= tick and eligible:
                    won.add(wing + "After" + tag)
        counts.update(won)
        counts["sweep"] += all(k + "Same" in won for k in ("north", "south"))
    return counts


def play(row, mode):
    g = equip(build(row, "fork", screen=True, factory=Trades), "both")
    for i in g.gates:
        c = g.camps[i]
        south = c.pos[1] > 0
        if mode == "south-stage" and south:
            c.partial = True
        if (mode == "south-heal" and south) or (
            mode in ("north-heal", "south-stage") and not south
        ):
            c.purpose = "relief"
    stats = g.run()
    outcomes = accounting(g.taken, g.open_at, g.t)
    total = g.metrics["valid"] * 2
    result = {
        "firstOther": 0,
        "firstSame": 0,
        "time": stats["seconds"],
        "timeout": int(stats["winner"] < 0),
        "wing": ratio(g.log["north"] + g.log["south"], total),
        "hits": ratio(g.log["off_hit"], total),
        "miss": ratio(sum(s["lost"] for s in g.sides), sum(s["wave"] for s in g.sides)),
        "privateEmpty": 50 * sum(not a["jungle"] for a in g.sides),
        "actualHeal": g.log["spring_heal"],
        "goldGap": abs(g.advantages[420]) if 420 in g.advantages else None,
        **{
            k: outcomes[k]
            for k in (
                "boss",
                "sweep",
                "northOpen",
                "southOpen",
                "northSame",
                "northOther",
                "southSame",
                "southOther",
                "southAfterSame",
                "southAfterOther",
            )
        },
    }
    for i in g.gates:
        c = g.camps[i]
        prefix = "south" if c.pos[1] > 0 else "north"
        result[prefix + "Spawn"] = c.count
        result[prefix + "Clear"] = c.clears
        result[prefix + "First"] = len(c.owners)
        result[prefix + "Divided"] = c.divided
        result[prefix + "Contest"] = c.fights
        if prefix == "south" and c.partial:
            for seq, side, at in c.owners:
                found = next(
                    (
                        (t, f)
                        for t, s, f in g.taken
                        if s == "crab"
                        and t >= 30
                        and t + 30 < g.t
                        and abs(t - at) <= 30
                    ),
                    None,
                )
                if found:
                    result["firstOther" if side != found[1] else "firstSame"] += 1
    return result


def run(out):
    out.mkdir(parents=True, exist_ok=False)
    styles = list(zip(PLAY, PLAY[1:] + PLAY[:1], strict=True))
    schedule = list(cases(styles, range(4), (70139, 71867)))
    rows = []
    with (out / "raw.jsonl").open("x") as f:
        for i, r in enumerate(schedule):
            for mode in MODES:
                v = {
                    "case": i,
                    "mode": mode,
                    "roster": r[2],
                    "style": "-".join(r[0]),
                    "seed": r[3],
                    "swap": int(r[4]),
                    **play(r, mode),
                }
                rows.append(v)
                print(json.dumps(v), file=f, flush=True)
            if (i + 1) % 16 == 0:
                print(i + 1, len(schedule), flush=True)
    csvfile(out / "pairs.csv", rows)
    summary = []
    for mode in MODES:
        group = [r for r in rows if r["mode"] == mode]
        summary.append(
            {
                "mode": mode,
                "n": len(group),
                **{
                    k: (
                        median
                        if k == "time"
                        else mean
                        if k
                        in (
                            "wing",
                            "hits",
                            "miss",
                            "privateEmpty",
                            "goldGap",
                            "actualHeal",
                        )
                        else sum
                    )(r[k] for r in group if r[k] is not None)
                    for k in list(rows[0])[6:]
                },
            }
        )
    csvfile(out / "summary.csv", summary)
    (out / "plan.json").write_text(
        json.dumps(
            {
                "groups": len(schedule),
                "sources": signature()
                | {
                    k: sha256((ROOT / k).read_bytes()).hexdigest()
                    for k in ("access.py", "long_check.py", "exchanges.py")
                },
            },
            indent=2,
        )
    )


if __name__ == "__main__":
    run(Path(sys.argv[1]))
