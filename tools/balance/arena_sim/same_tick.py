"""Simultaneous economic samples and matched route ties for new offline trials."""

from copy import copy
from functools import lru_cache
from math import dist

from long_check import Full
from model import STEP


@lru_cache(maxsize=6)
def opposite_routes(b):
    # Physical node IDs do not change. When two routes cost the same,
    # consider neighbours in the same order relative to the home base.
    flip = {i: b.nodes.index((-x, z)) for i, (x, z) in enumerate(b.nodes)}
    for i, j in b.edges:
        if (flip[i], flip[j]) not in b.edges and (flip[j], flip[i]) not in b.edges:
            raise ValueError("asymmetric route graph")
    alt = copy(b)
    alt.links = [[(flip[n], d) for n, d in b.links[flip[i]]] for i in flip]
    alt.routes = [
        [
            (b.cost[i][j], tuple(flip[n] for n in b.routes[flip[i]][flip[j]][1]))
            for j in flip
        ]
        for i in flip
    ]
    if any(
        abs(b.cost[i][j] - b.cost[flip[i]][flip[j]]) > 1e-7 for i in flip for j in flip
    ):
        raise ValueError("unequal distances")
    return alt, flip


class SameTick(Full):
    snapshot_at = None

    def prepare_routes(self, swap):
        if self.t or any(h.job >= 0 for h in self.all):
            raise ValueError("configure before choosing a task")
        self.east = self.board
        if self.board.layout != "fork":
            return
        original = self.board
        self.east, flip = opposite_routes(original)

        # On a lane segment midpoint the old path rounded toward positive X.
        # Resolve halfway cases in the same home-relative direction.
        def nearest(x):
            if x <= original.length / 2:
                return original.nearest(x)
            return flip[original.nearest(original.length - x)]

        self.board = copy(original)
        self.board.nearest = nearest
        self.east = copy(self.east)
        self.east.nearest = nearest
        if not swap:
            return
        # The auction consumes a draw per eligible site. Keep that order
        # attached to the same reflected camp when the rosters swap.
        targets = {c.site.node: i for i, c in enumerate(self.camps)}
        indices = [targets[flip[c.site.node]] for c in self.camps]
        if any(self.camps[i].mob != self.camps[j].mob for i, j in enumerate(indices)):
            raise ValueError("unequal mirrored camps")
        self.camps = [self.camps[i] for i in indices]
        self.partners = {indices[i]: c for i, c in self.partners.items()}
        self.gates = [indices[i] for i in self.gates]

    def towers_and_waves(self):
        # Compute both catch-up factors before anyone receives this tick's income.
        self.payouts = []
        for side in (0, 1):
            super().prepare_pay(side)
            self.payouts.append(self.purse)
        self.paying = None
        super().towers_and_waves()
        # Distances are measured from each spawn. Near the exact 10-block
        # engagement boundary, opposite directions must agree on the same step.
        for side, group in enumerate(self.waves):
            for wave in group:
                start = side * self.board.length
                offset = round((wave.s - start) * 1024) / 1024
                wave.s = start + offset

    def prepare_pay(self, side):
        self.paying = side
        self.purse = self.payouts[side]

    def travel(self, h, dest, budget):
        # The first seat starts moving only after both teams chose tasks.
        # Capture the already published positions and contemporaneous health.
        if self.snapshot_at != self.t:
            self.snapshot_at = self.t
            self.actors = [
                [(a, copy(a), pos) for a, pos in group] for group in self.visible
            ]
        self.visible = [
            [(h if a is h else frozen, pos) for a, frozen, pos in group]
            for group in self.actors
        ]
        orig = self.board
        if h.side == 1:
            self.board = self.east
        try:
            super().travel(h, dest, budget)
        finally:
            self.board = orig

    def jungle(self, damage, occupied):
        # Process simultaneous fights by camp, so a player's damage draw
        # is unchanged when an opposing squad attacks one of their targets.
        seats = self.all
        self.all = sorted(seats, key=lambda hero: hero.job)
        try:
            super().jungle(damage, occupied)
        finally:
            self.all = seats

    def fight(self):
        # Resolve all healing before either team's target selection. Skip
        # just the interleaved heals in the legacy fight implementation.
        medics = {}
        try:
            for h in self.all:
                if h.dead or h.returning or not h.heal:
                    continue
                ally = min(
                    (
                        a
                        for a in self.teams[h.side]
                        if not a.dead and dist(h.pos, a.pos) < 16
                    ),
                    key=lambda a: a.hp / a.maxhp,
                )
                heal = min(ally.maxhp - ally.hp, h.heal * STEP)
                ally.hp += heal
                if heal > 0 and ally != h:
                    h.active = True
                    self.log[h.zone + "_assists"] += STEP
                    self.contribution(h)
                    self.protect(h, ally)
                medics[h] = h.heal
                h.heal = 0
            return super().fight()
        finally:
            for hero, rate in medics.items():
                hero.heal = rate
