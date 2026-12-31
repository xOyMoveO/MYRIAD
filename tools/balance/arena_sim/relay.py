"""Counterfactual public objectives on identical resource budgets. No changes to the server."""

from dataclasses import replace
from math import dist

from calibrated import Calibrated
from commitments import Commitments
from contest import Notice
from entrances import shortcuts
from replication import NORMAL
from terrain import Rules
from timed_camps import configure


class Gate(Notice):
    def install(self, partial, purpose, life, first):
        self.normal = replace(
            self.mob,
            life=life,
            gold=115,
            xp=295,
            first=first,
            delay=110,
            hit=24,
            objective=0,
        )
        self.mob = self.normal
        self.ready = first
        self.known = [first, first]
        self.partial = partial
        self.purpose = purpose
        self.owner = None
        self.divided = 0
        self.owners = []

    def tick(self, t):
        fresh = not self.hp and t >= self.ready
        if fresh:
            self.mob = self.normal
            self.owner = None
        super().tick(t)
        if self.owner is not None:
            self.hp = min(self.hp, self.maximum() * 0.5)

    def next_claim(self, work, payment, visible, h, travel):
        # No reduction in work unless bidding for only the first share.
        # Use the same round trip for either choice. Do not count the
        # healing effect before the final kill.
        if self.purpose == "relief":
            payment += 70 * min(1, (1 - h.hp / h.maxhp) * 2)
        if not self.partial or self.owner is not None:
            return work, payment
        fraction = 0.5
        if visible and self.hp > 0:
            fraction = max(0, 1 - 0.5 * self.maximum() / self.hp)
        first = work * fraction
        value = 57 + 0.44 * 147 + 55 / 3
        if value * (travel + work) > payment * (travel + first):
            return first, value
        return work, payment

    def supply(self):
        return (3 if self.purpose == "push" else 1) - int(self.owner is not None)

    def milestone(self, g, who):
        if self.partial and self.owner is None and self.hp <= 0.5 * self.maximum():
            self.owner = who.side
            self.owners.append((self.count, who.side, g.t))
            g.forge[who.side] = min(g.rules.supply + 2, g.forge[who.side] + 1)
            # Same nominal pot. Catch-up still depends on the actual recipient.
            g.paying = None
            Calibrated.farm_pay(g, who, 57, 147)
            self.mob = replace(
                self.mob, gold=self.normal.gold - 57, xp=self.normal.xp - 147
            )
        if self.hp <= 0:
            self.divided += self.owner is not None and self.owner != who.side
            if self.purpose == "relief":
                for a in g.teams[who.side]:
                    if not a.dead and dist(a.pos, self.pos) <= 18:
                        amount = min(a.maxhp - a.hp, a.maxhp * 0.24)
                        g.log["spring_heal"] += amount
                        a.hp += amount


class Team(Commitments):
    screen = False

    def __init__(self, *args, **kwargs):
        super().__init__(*args, **kwargs)
        self.screens = 0

    def travel(self, h, dest, budget):
        if (
            self.screen
            and h.side in self.controlled
            and h.heal
            and h.job < 0
            and not h.returning
            and h.hp >= 0.6 * h.maxhp
            and not self.danger[h.side]
        ):
            others = [(a, p) for a, p in self.visible[h.side] if a != h]
            for ally, at in others:
                if (
                    ally.job < 0
                    or ally.returning
                    or self.camps[ally.job].site.kind == "crab"
                ):
                    continue
                c = self.camps[ally.job]
                if dist(at, c.pos) > 16:
                    continue
                cover = next(
                    (
                        p
                        for a, p in others
                        if a != ally
                        and a.job < 0
                        and a.hp > 0.6 * a.maxhp
                        and not a.returning
                    ),
                    None,
                )
                if cover is None or dist(cover, self.board.nodes[dest]) > 24:
                    continue
                threats = [
                    p
                    for _, p in self.visible[1 - h.side]
                    if dist(p, at) < min(19, self.rules.vision)
                ]
                if len(threats) != 1:
                    continue
                route = h.distance(self.board, c.site.node)
                if route <= h.reach + 6 * h.speed and dist(h.pos, at) > 12:
                    # Only move to trade range. No camp order or attack for a protector.
                    self.screens += 1
                    return super().travel(h, c.site.node, budget)
        return super().travel(h, dest, budget)


def build(
    row,
    layout="garden",
    entry=True,
    keep=True,
    partial=False,
    purpose="push",
    life=825,
    first=100,
    screen=False,
    pace=1,
    factory=Team,
    native=False,
):
    duel, teams, _, seed, swap = row
    rule = Rules(
        layout=layout,
        forge=layout != "garden",
        crossing=layout != "garden",
        supply=0 if native else 3,
        siege_wave=1.45,
    )
    g = factory(
        rule,
        duel[::-1] if swap else duel,
        teams[::-1] if swap else teams,
        seed,
        swap,
        profile=NORMAL,
    )
    if layout == "garden" and not native:
        g.board = shortcuts(g.board)
    configure(g, True, True)
    g.trade = g.personal = g.pursue = g.steer = True
    g.enter = entry
    g.persist = keep
    g.screen = screen
    g.duration_scale = pace
    g.prior = {}
    g.struck = set()
    g.claims = {}
    g.gates = []
    for i, c in enumerate(g.camps):
        if c.site.kind not in ("fox", "forge", "spring"):
            continue
        if native:
            g.gates.append(i)
            continue
        if c in g.partners.values() or i in g.partners:
            raise ValueError("paired gate")
        gate = Gate(replace(c.site, side=-1, kind="forge"), g.board)
        gate.install(partial, purpose, life, first)
        g.camps[i] = gate
        g.gates.append(i)
    if len(g.gates) != 2:
        raise ValueError("expected two gates")
    return g
