"""Full-duration simulated checks, separate from all control archives and tuning seeds."""

import json
from collections import Counter, defaultdict
from hashlib import sha256
from pathlib import Path
from statistics import mean, median

from approaches import Complete
from audit import csvfile, ratio
from experiment import PLAY, cases
from model import STEP
from relay import Team, build
from relay_study import signature
from replication import ROOT

STYLES = (
    *zip(PLAY, PLAY[2:] + PLAY[:2], strict=True),
    ("lane_only", "balanced"),
    ("ordinary", "raid"),
)
ARMS = ("native", "825-old", "825-new", "550-old", "550-new", "new-left", "new-right")


class Full(Team):
    def __init__(self, *args, **kwargs):
        super().__init__(*args, **kwargs)
        self.metrics = Counter()
        self.advantages = {}
        self.early = None

    def measure(self):
        try:
            super().measure()
        except Complete:
            # The short screen stops here. Continue the very same clock.
            self.early = dict(self.log)
        if self.t in (240, 420, 600):
            self.advantages[self.t] = sum(
                h.gold if h.side == 0 else -h.gold for h in self.all
            )
        if self.t < 20:
            return
        if self.tier[0] != self.tier[1]:
            behind = int(self.tier[1] > self.tier[0])
            for h in self.teams[behind]:
                if h.dead or h.zone == "base":
                    continue
                self.metrics["behind"] += 1
                self.metrics["behind_field"] += h.zone in ("north", "south")
        for h in self.all:
            if h.dead or h.zone == "base":
                continue
            self.metrics["valid"] += 1
            if h.zone in ("north", "south"):
                self.metrics["wing"] += 1
        if self.t >= 600:
            self.metrics["late"] += sum(
                not h.dead and h.zone != "base" for h in self.all
            )
            self.metrics["late_out"] += sum(
                not h.dead and h.zone in ("north", "south") for h in self.all
            )


def trial(arm, row, simultaneous=False):
    if simultaneous:
        from same_tick import SameTick
    g = build(
        row,
        life=825 if arm.startswith("825") else 550,
        native=arm == "native",
        factory=SameTick if simultaneous else Full,
        screen=True,
    )
    g.controlled = (
        ()
        if arm == "native" or arm.endswith("old")
        else (int(row[-1]) ^ int(arm == "new-right"),)
        if arm.startswith("new-")
        else (0, 1)
    )
    if simultaneous:
        g.prepare_routes(row[-1])
    stats = g.run()
    return outcome(g, stats, arm, row)


def outcome(g, stats, arm, row):
    if stats.get("guard_last_hit", 0):
        raise ValueError("support farm")
    c = g.metrics
    early = g.early or stats
    if c["valid"] * STEP != sum(
        stats.get(k, 0) for k in ("lane", "crab", "north", "south")
    ):
        raise ValueError("bad denominator")
    win = stats["winner"]
    claim = [g.camps[i] for i in g.gates]
    heroes = [h for h in g.all if h.heal]
    start = g.advantages.get(420)
    down = stats["first_loser"]
    credit = 0.5 if win < 0 else float(win == int(row[-1]))
    return {
        "arm": arm,
        "time": stats["seconds"],
        "winner": win,
        "leftStyleScore": credit,
        "first": stats["first"],
        "firstBehindWon": int(down == win) if down is not None and win >= 0 else None,
        "goldGap420": abs(start) if start is not None else None,
        "leadWon": int(win == int(start < 0)) if start and win >= 0 else None,
        "lane": ratio(g.log["lane"], c["valid"] * STEP),
        "crab": ratio(g.log["crab"], c["valid"] * STEP),
        "wing": ratio(c["wing"], c["valid"]),
        "lateWing": ratio(c["late_out"], c["late"]),
        "behindWing": ratio(c["behind_field"], c["behind"]),
        "hit": ratio(g.log["off_hit"], c["valid"] * STEP),
        "earlyHit": ratio(
            early.get("off_hit", 0),
            sum(early.get(k, 0) for k in ("lane", "crab", "north", "south")),
        ),
        "north": ratio(g.log["north_active"], c["valid"] * STEP),
        "south": ratio(g.log["south_active"], c["valid"] * STEP),
        "pvp": ratio(
            sum(g.log[z + "_pvp"] for z in ("north", "south")),
            sum(g.log[z + "_pvp"] for z in ("lane", "north", "south", "crab", "base")),
        ),
        "raid10": sum(p.stolen for p in g.camps) * 600 / stats["seconds"],
        "pair": 50 * sum(s["early_scouts"] == 2 for s in g.sides),
        "empty": 50 * sum(not s["field"] for s in g.sides),
        "privateEmpty": 50 * sum(not s["jungle"] for s in g.sides),
        "support": mean(h.gold - 500 for h in heroes) * 60 / stats["seconds"]
        if heroes
        else None,
        "deaths10": g.log["deaths"] * 600 / stats["seconds"],
        "loss": ratio(sum(t["lost"] for t in g.sides), sum(t["wave"] for t in g.sides)),
        "whole": ratio(g.log["empty_packs"], g.log["resolved_packs"]),
        "gateSpawn": sum(q.count for q in claim),
        "gateClear": sum(q.clears for q in claim),
        "gateDuel": sum(q.fights for q in claim),
        "jade": sum(p.clears for p in g.camps if p.site.kind == "jade")
        * 600
        / stats["seconds"],
        "returns": len(g.return_gap),
        "slack": median(g.return_gap) if g.return_gap else None,
        "late": sum(x < 0 for x in g.return_gap),
        "cancelled": sum(g.failed),
        "open": len(g.due),
    }


def aggregate(rows):
    for name in ARMS:
        obs = [r for r in rows if r["arm"] == name]
        if not obs:
            continue
        yield {
            "arm": name,
            "n": len(obs),
            "timeouts": sum(r["winner"] < 0 for r in obs),
            **{
                key: (median(v) if key in ("time", "first") else mean(v))
                if (v := [r[key] for r in obs if r[key] is not None])
                else None
                for key in list(obs[0])[7:]
                if key not in ("winner", "arm")
            },
        }


def run(out, simultaneous=False):
    out.mkdir(exist_ok=False, parents=True)
    schedule = list(cases(STYLES, range(4), (47021, 48312)))
    rows = []
    with (out / "raw.jsonl").open("x") as f:
        for i, r in enumerate(schedule):
            for arm in ARMS:
                left, right = r[0]
                row = {
                    "case": i,
                    "left": left,
                    "right": right,
                    "draft": r[2],
                    "seed": r[3],
                    "swap": int(r[4]),
                    **trial(arm, r, simultaneous),
                }
                rows.append(row)
                print(json.dumps(row), file=f, flush=True)
            if (i + 1) % 8 == 0:
                print(i + 1, "/", len(schedule), flush=True)
    csvfile(out / "pairs.csv", rows)
    csvfile(out / "summary.csv", aggregate(rows))
    groups = defaultdict(list)
    for row in rows:
        name = row["arm"]
        if name.startswith("new-"):
            groups["new vs old", row["left"] + " vs " + row["right"]].append(
                row["leftStyleScore"]
                if name == "new-left"
                else 1 - row["leftStyleScore"]
            )
        else:
            groups[name, row["left"]].append(row["leftStyleScore"])
            groups[name, row["right"]].append(1 - row["leftStyleScore"])
    csvfile(
        out / "strategies.csv",
        (
            {"arm": a, "opponents": b, "n": len(values), "score": mean(values)}
            for (a, b), values in groups.items()
        ),
    )
    (out / "plan.json").write_text(
        json.dumps(
            {
                "simultaneous": simultaneous,
                "sources": signature()
                | {
                    k: sha256((ROOT / k).read_bytes()).hexdigest()
                    for k in (
                        ["long_check.py", "same_tick.py"]
                        if simultaneous
                        else ["long_check.py"]
                    )
                },
                "groups": len(schedule),
                "arms": ARMS,
                "raw": sha256((out / "raw.jsonl").read_bytes()).hexdigest(),
            },
            indent=2,
        )
    )


if __name__ == "__main__":
    import argparse

    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("output", type=Path)
    parser.add_argument("--simultaneous", action="store_true")
    args = parser.parse_args()
    run(args.output, args.simultaneous)
