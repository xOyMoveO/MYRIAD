"""Paired route and risk counterfactuals in the first seven minutes."""

import json
import sys
from collections import defaultdict
from copy import copy, deepcopy
from dataclasses import replace
from functools import lru_cache
from hashlib import sha256
from math import dist
from pathlib import Path
from statistics import mean

from audit import csvfile, ratio
from calibrated import level
from crossover import identity
from experiment import PILOT, cases
from model import STEP
from replication import CANDIDATE, NORMAL, ROOT
from terrain import Rules
from timed_camps import Timed, configure

LAYOUTS = ("garden", "fork", "delta", "crossing")
END = 420


class Approach(Timed):
    trade = False
    steer = False

    def move(self):
        if self.steer:
            self.visible = [
                [(h, h.pos) for h in team if not h.dead] for team in self.teams
            ]
        super().move()

    def travel(self, h, dest, budget):
        if self.steer and not h.returning and h.job < 0 and self.t >= 35:
            dest = self.approach(h, dest, budget)
        super().travel(h, dest, budget)

    def approach(self, h, dest, budget):
        b = self.board
        own = self.visible[h.side]
        opponents = [
            (e, pos)
            for e, pos in self.visible[1 - h.side]
            if dist(h.pos, pos) <= self.rules.vision
        ]
        if not opponents or self.danger[h.side] or self.danger[1 - h.side]:
            return dest
        partner = [(a, pos) for a, pos in own if h != a and dist(h.pos, pos) <= 24]
        enemy, at = min(
            opponents, key=lambda e: dist(h.pos, e[1]) + 8 * e[0].hp / e[0].maxhp
        )
        # Attack range, return to the receiving point and focus-fire risk.
        # Use neither a designated flank nor any metric derived from zone labels.
        point = b.nodes[dest]
        if dist(h.pos, point) > 35:
            return dest

        def cost(p):
            reach = dist(p, at)
            loss = max(0, reach - h.reach) * 1.2
            # Ranged seats leave reaction space. Frontliners can hold contact.
            spacing = min(h.reach * 0.8, enemy.reach + 2)
            loss += max(0, spacing - reach) * (1.6 if h.reach >= 12 else 0.55)
            loss += dist(p, point) * 0.35
            loss += sum(max(0, 6 - dist(p, q)) for _, q in partner)
            loss += (
                sum(max(0, e.reach - dist(p, q)) for e, q in opponents if e != enemy)
                * 0.65
            )
            if h.heal and partner:
                buddy = min(partner, key=lambda a: a[0].hp / a[0].maxhp)[1]
                loss += max(0, dist(p, buddy) - 11)
            if dist(p, self.post[1 - h.side]) < 16:
                loss += 32
            return loss

        candidates = [dest, h.node, h.next]
        for i in (h.node, h.next):
            candidates.extend(n for n, _ in b.links[i])
        best = dest
        score = float("inf")
        for node in dict.fromkeys(candidates):
            preview = copy(h)
            super().travel(preview, node, budget)
            value = cost(preview.pos) + (0 if node == dest else 0.75)
            if value < score:
                best = node
                score = value
        return best

    def feasible(self, h, c, heroes, known, walk, pressure, hazard, attackers, allies):
        if super().feasible(
            h, c, heroes, known, walk, pressure, hazard, attackers, allies
        ):
            return True
        # Conditional counter-bid. Do not let a known enemy always veto an
        # attempt at a visible monster. The actual combat step can still engage.
        if (
            not self.trade
            or pressure
            or h.heal
            or allies
            or c.site.kind == "crab"
            or self.t < 35
            or level(h) < 4
            or h.hp < 0.72 * h.maxhp
            or len(heroes) < 3
            or walk > 45
            or hazard != 1
            or not any(dist(a.pos, c.pos) < self.rules.vision for a in heroes)
            or c.hp <= 0
        ):
            return False
        rival = next(e for e in known if dist(e.pos, c.pos) < 23)
        if rival.hp * rival.power > h.hp * h.power:
            return False
        front = self.board.nodes[self.front[h.side]]
        if not any(
            a != h
            and a.hp >= 0.62 * a.maxhp
            and dist(a.pos, front) <= 24
            and sum(dist(a.pos, e.pos) < 18 for e in known) <= 1
            for a in heroes
        ):
            return False
        return not any(
            a != h and a.job >= 0 and dist(a.pos, self.camps[a.job].pos) <= 16
            for a in heroes
        )

    def touch(self, c, hitters):
        super().touch(c, hitters)
        self.struck.update(hitters)

    def contact(self, h, victim):
        super().contact(h, victim)
        self.struck.add(h)

    def measure(self):
        super().measure()
        for h in self.all:
            if h.dead:
                self.prior.pop(h, None)
                continue
            if h.job >= 0:
                self.prior[h] = self.t
            if self.t < 20 or h.zone not in ("north", "south"):
                continue
            self.log["off_hit"] += STEP * (h in self.struck)
            if h.job < 0 and not h.returning and self.t - self.prior.get(h, -100) > 12:
                near = any(
                    not e.dead and dist(h.pos, e.pos) < 20
                    for e in self.teams[1 - h.side]
                )
                self.log["screen_contact"] += STEP * near
                self.log["screen_hit"] += STEP * (h in self.struck)
        self.struck.clear()
        if self.t + STEP == END:
            raise Complete


class Complete(Exception):
    pass


@lru_cache(maxsize=4)
def cross(board):
    # The two post exits lead into the existing south route. Minions,
    # camp locations and measurement bands remain identical to delta.
    b = deepcopy(board)
    for sign in (-1, 1):
        b.path([(50 * sign, 23), (29 * sign, 34)])
    b.routes = [b.shortest(i) for i in range(len(b.nodes))]
    b.cost = [[cell[0] for cell in route] for route in b.routes]
    return b


def prepare(layout, trade, row, eco=False, pace=1):
    duel, teams, _, seed, swap = row
    config = "delta" if layout == "crossing" else layout
    r = replace(
        CANDIDATE if eco else Rules(),
        layout=config,
        forge=config != "garden",
        crossing=config != "garden",
    )
    game = Approach(
        r,
        duel[::-1] if swap else duel,
        teams[::-1] if swap else teams,
        seed,
        swap,
        profile=NORMAL,
    )
    if layout == "crossing":
        game.board = cross(game.board)
    configure(game, True, eco)
    game.duration_scale = pace
    game.pursue = True
    game.personal = True
    game.trade = trade
    game.prior = {}
    game.struck = set()
    return game


def evaluate(game):
    try:
        game.run()
    except Complete:
        pass
    else:
        return None
    c = game.log
    valid = sum(c[z] for z in ("north", "south", "lane", "crab"))
    camps = [p for p in game.camps if p.site.kind != "crab"]
    agents = [h for h in game.all if h.heal]
    if c["guard_last_hit"]:
        raise ValueError("support farmed")
    return {
        "lane": ratio(c["lane"], valid),
        "crab": ratio(c["crab"], valid),
        "wing": ratio(c["north"] + c["south"], valid),
        "hit": ratio(c["off_hit"], valid),
        "near": ratio(c["screen_contact"], valid),
        "coverHit": ratio(c["screen_hit"], valid),
        "north": ratio(c["north_active"], valid),
        "south": ratio(c["south_active"], valid),
        "pvp": ratio(
            c["north_pvp"] + c["south_pvp"],
            sum(c[z + "_pvp"] for z in ("lane", "north", "south", "crab", "base")),
        )
        or 0,
        "clear": ratio(sum(p.clears for p in camps), sum(p.count for p in camps)),
        "duel": ratio(sum(p.fights for p in camps), sum(p.count for p in camps)),
        "raid": sum(p.stolen for p in camps),
        "loss": ratio(
            sum(t["lost"] for t in game.sides), sum(t["wave"] for t in game.sides)
        ),
        "whole": ratio(c["empty_packs"], c["resolved_packs"]),
        "both": 50 * sum(s["early_scouts"] == 2 for s in game.sides),
        "zero": 50 * sum(not s["field"] for s in game.sides),
        "support": mean(h.gold - 500 for h in agents) * 60 / END if agents else None,
        "first": 100 * int(game.first is not None),
        "deaths": c["deaths"],
    }


def run(out):
    out.mkdir(exist_ok=False, parents=True)
    panel = list(cases(PILOT, range(4), (27011, 27103)))

    def interact():
        for layout in LAYOUTS:
            for trade, steer in ((False, False), (False, True), (True, True)):
                yield layout, trade, steer

    rows = []
    skipped = []
    for i, r in enumerate(panel):
        group = []
        for layout, trade, steer in interact():
            game = prepare(layout, trade, r)
            game.steer = steer
            q = evaluate(game)
            if q is None:
                skipped.append([i, layout, trade, steer])
                continue
            group.append(
                {
                    "group": i,
                    "draft": r[2],
                    "swap": r[-1],
                    "seed": r[3],
                    "duelStyle": "-".join(r[0]),
                    "layout": layout,
                    "trade": int(trade),
                    "steer": int(steer),
                    **q,
                }
            )
        if len(group) == len(LAYOUTS) * 3:
            rows.extend(group)
    csvfile(out / "pairs.csv", rows)
    csvfile(out / "summary.csv", aggregate(rows))
    (out / "plan.json").write_text(
        json.dumps(
            {
                "end": END,
                "blocks": len(panel),
                "early": skipped,
                "sources": identity()
                | {
                    k: sha256((ROOT / k).read_bytes()).hexdigest()
                    for k in (
                        "approaches.py",
                        "transfer.py",
                        "timed_camps.py",
                        "audit.py",
                    )
                },
            },
            indent=2,
        )
    )


def aggregate(rows):
    groups = defaultdict(list)
    for row in rows:
        groups[row["layout"], row["trade"], row["steer"]].append(row)
    for (layout, trade, steer), values in groups.items():
        yield {
            "layout": layout,
            "trade": trade,
            "steer": steer,
            "n": len(values),
            **{
                k: mean(r[k] for r in values if r[k] is not None)
                for k in list(values[0])[8:]
            },
        }


if __name__ == "__main__":
    run(Path(sys.argv[1]))
