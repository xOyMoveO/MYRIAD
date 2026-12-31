"""Optional sight at the first hostile strike, and an independent intercept response."""

import json
import sys
from collections import Counter
from hashlib import sha256
from math import dist
from pathlib import Path
from statistics import mean

from audit import csvfile, ratio
from calibrated import level
from experiment import cases
from long_check import STYLES, Full
from relay import build
from relay_study import signature
from replication import ROOT


class Interception(Full):
    broadcast = False
    intercept = False

    def __init__(self, *args, **kwargs):
        super().__init__(*args, **kwargs)
        self.light = {}
        self.roles = {}
        self.started = {}
        self.shipped = Counter()

    def touch(self, c, hitters):
        super().touch(c, hitters)
        if c not in [self.camps[i] for i in self.gates]:
            return
        # Flash at the site only once per life. Only the opposing side gets
        # this proposed sight window. No tracking beyond its radius.
        key = c, c.count
        if key not in self.light:
            self.light[key] = (self.t + 10, {1 - h.side for h in hitters})

    def ward_sees(self, side, pos):
        if self.broadcast:
            for i in self.gates:
                c = self.camps[i]
                until, teams = self.light.get((c, c.count), (0, ()))
                if side in teams and until > self.t and dist(pos, c.pos) <= 16:
                    return True
        return super().ward_sees(side, pos)

    def action(self, side):
        style = self.styles[side]
        if (
            not self.intercept
            or not style.farm
            or style.avoid_contact
            or style.targets
            or self.danger[side]
        ):
            return None
        own = [a for a in self.teams[side] if not a.dead and not a.returning]
        if len(own) < 2:
            return None
        front = self.board.nodes[self.front[side]]

        def observable(p):
            return any(
                dist(a.pos, p) <= self.rules.vision for a in own
            ) or self.ward_sees(side, p)

        visible = [e for e in self.teams[1 - side] if not e.dead and observable(e.pos)]
        best = None
        for rival in visible:
            # Look for a visible wounded objective and rival in range. Do
            # not consult the opponent's plan, damage history or timers.
            for i in self.gates:
                c = self.camps[i]
                if (
                    not observable(c.pos)
                    or dist(rival.pos, c.pos) > 12
                    or c.hp <= 0
                    or c.hp >= c.maximum()
                    or sum(dist(e.pos, c.pos) < 20 for e in visible) > 1
                ):
                    continue
                self.shipped["opportunities"] += 1
                defenders = sum(dist(a.pos, c.pos) < 16 for a in own)
                for h in own:
                    if h.job >= 0 or h.heal or h.hp < 0.66 * h.maxhp or level(h) < 3:
                        continue
                    if any(e != rival and dist(e.pos, h.pos) <= 15 for e in visible):
                        continue
                    if not any(
                        a != h
                        and a.job < 0
                        and a.hp >= 0.58 * a.maxhp
                        and dist(a.pos, front) <= 24
                        for a in own
                    ):
                        continue
                    eta = (
                        max(0, h.distance(self.board, c.site.node) - h.reach) / h.speed
                    )
                    finish = c.hp / (rival.pve * (1 + 0.1 * level(rival)) * 0.54)
                    if eta > min(9, finish + 2):
                        continue
                    if h.hp * (1 + 0.1 * level(h)) < (
                        1.05 - 0.3 * min(1, defenders)
                    ) * rival.hp * (1 + 0.1 * level(rival)):
                        continue
                    # Relative reward denied versus time outside the share radius.
                    back = (
                        max(0, self.board.cost[c.site.node][self.front[side]] - 24)
                        / h.speed
                    )
                    margin = (
                        style.denial
                        * (c.mob.gold + 0.44 * c.mob.xp)
                        * max(0, 1 - eta / (finish + 3))
                    )
                    cost = (
                        (eta + back + 4)
                        * (115 + 0.44 * 380)
                        / self.rules.wave
                        * style.pressure
                    )
                    if margin <= cost:
                        continue
                    if best is None or margin - cost > best[0]:
                        best = (margin - cost, h, i, rival)
        return best

    def move(self):
        self.roles = {}
        if self.intercept:
            for side in (0, 1):
                pick = self.action(side)
                if pick:
                    _, hero, i, rival = pick
                    self.roles[hero] = i, rival
        super().move()

    def travel(self, h, dest, budget):
        if h in self.roles and h.job < 0 and not h.returning and not h.dead:
            i, rival = self.roles[h]
            c = self.camps[i]
            self.started[h] = (self.t, c, rival)
            self.shipped["pursuitTicks"] += 1
            if dist(h.pos, c.pos) > h.reach:
                return super().travel(h, c.site.node, budget)
            # Already in reach. Local combat and healing retain priority.
            return
        super().travel(h, dest, budget)

    def contact(self, h, victim):
        super().contact(h, victim)
        for a, b in ((h, victim), (victim, h)):
            if a in self.started:
                t, c, rival = self.started[a]
                if (
                    b == rival
                    and self.t - t <= 6
                    and max(dist(a.pos, c.pos), dist(b.pos, c.pos)) <= 16
                ):
                    self.shipped["contact"] += 1
                    self.started.pop(a)


def assess(row, key):
    g = build(row, life=550, screen=True, factory=Interception)
    g.broadcast, g.intercept = (bit == "1" for bit in key)
    game = g.run()
    c = g.metrics
    gates = [g.camps[i] for i in g.gates]
    alive = sum(g.log[k] for k in ("lane", "crab", "north", "south"))
    encounters = sum(
        "combat" in records for (i, _), records in g.claims.items() if i in g.gates
    )
    return {
        "wing": ratio(c["wing"], c["valid"]),
        "hit": ratio(g.log["off_hit"], alive),
        "pvp": ratio(
            g.log["north_pvp"] + g.log["south_pvp"],
            sum(g.log[z + "_pvp"] for z in ("lane", "north", "south", "base", "crab")),
        ),
        "duel": sum(x.fights for x in gates),
        "clears": sum(x.clears for x in gates),
        "spawns": sum(x.count for x in gates),
        "gateCombat": encounters,
        "contact": g.shipped["contact"],
        "pursuitSeconds": 2 * g.shipped["pursuitTicks"],
        "loss": ratio(sum(t["lost"] for t in g.sides), sum(t["wave"] for t in g.sides)),
        "deaths10": g.log["deaths"] * 600 / game["seconds"],
        "time": game["seconds"],
        "timeout": int(game["winner"] < 0),
    }


def run(out):
    out.mkdir(exist_ok=False, parents=True)
    rows = []
    combinations = list(cases(STYLES[:5], range(4), (54149, 55663)))
    for i, r in enumerate(combinations):
        for key in ("00", "01", "10", "11"):
            rows.append(
                {
                    "case": i,
                    "cell": key,
                    "swap": int(r[-1]),
                    "draft": r[2],
                    "seed": r[3],
                    "style": "-".join(r[0]),
                    **assess(r, key),
                }
            )
        if (i + 1) % 16 == 0:
            print(i + 1, len(combinations), flush=True)
    csvfile(out / "pairs.csv", rows)
    summary = []
    for key in ("00", "01", "10", "11"):
        group = [r for r in rows if r["cell"] == key]
        summary.append(
            {
                "cell": key,
                "n": len(group),
                **{k: mean(x[k] for x in group) for k in list(rows[0])[6:]},
            }
        )
    csvfile(out / "summary.csv", summary)
    (out / "plan.json").write_text(
        json.dumps(
            {
                "groups": len(combinations),
                "sources": signature()
                | {
                    k: sha256((ROOT / k).read_bytes()).hexdigest()
                    for k in ("interception.py", "long_check.py")
                },
            },
            indent=2,
        )
    )


if __name__ == "__main__":
    run(Path(sys.argv[1]))
