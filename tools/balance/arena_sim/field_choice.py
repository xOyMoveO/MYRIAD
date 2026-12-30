"""Follow each team and gate generation through offers, travel, contact and payout."""

from collections import Counter, defaultdict
from dataclasses import dataclass, field
from math import dist

from calibrated import level
from contest import Conflicts


@dataclass
class Offer:
    seat: int
    utility: float
    lane: float
    approach: float
    clear: float
    return_time: float
    income: float
    enemies: int
    assigned: int
    slack: float


@dataclass
class Attempt:
    moments: dict = field(default_factory=dict)
    refusals: Counter = field(default_factory=Counter)
    exits: Counter = field(default_factory=Counter)
    best: Offer | None = None
    interrupted: Counter = field(default_factory=Counter)
    alternative: str = ""

    def mark(self, stage, t):
        self.moments.setdefault(stage, t)

    def reason(self):
        if "safe" not in self.moments:
            if self.refusals:
                return self.refusals.most_common(1)[0][0]
            return "no roster or notice"
        if "bid" not in self.moments:
            return "wait or caution"
        if "order" not in self.moments:
            return "lane" if "over_lane" not in self.moments else "other objective"
        if "strike" not in self.moments:
            if self.exits:
                return self.exits.most_common(1)[0][0]
            return "expired in transit" if "arrive" not in self.moments else "no strike"
        return "secured" if "paid" in self.moments else "hit without payout"


class Funnel:
    """Read-only logger. Group by actual generation *after* plans; no feedback to decisions."""

    def __init__(self, game):
        self.game = game
        self.rows = defaultdict(Attempt)
        self.birth = {}
        self.pending = {}

    def point(self, side, i):
        c = self.game.camps[i]
        return self.rows[i, c.count + int(not c.hp), side]

    def listed(self, side, i, visible, hazard):
        if i in self.game.gates:
            p = self.point(side, i)
            p.mark("listed", self.game.t)
            if visible and self.game.camps[i].hp:
                p.mark("seen", self.game.t)

    def safe(self, h, i):
        if i in self.game.gates:
            self.point(h.side, i).mark("safe", self.game.t)

    def bid(self, h, i, utility, lane, ready, work, back, payment, hazard, assigned):
        g = self.game
        if i not in g.gates:
            return
        p = self.point(h.side, i)
        p.mark("bid", g.t)
        if utility > lane:
            p.mark("over_lane", g.t)
        offer = Offer(
            h.seat,
            utility,
            lane,
            ready,
            work,
            back,
            payment,
            hazard,
            assigned,
            g.arrivals[h.side] - ready - work - back,
        )
        if p.best is None or utility - lane > p.best.utility - p.best.lane:
            p.best = offer
            self.pending.setdefault(h, []).append(p)

    def outcome(self, h, job):
        for p in self.pending.pop(h, []):
            p.alternative = "lane" if job < 0 else self.game.camps[job].site.key

    def reject(self, h, c, heroes, known, walk, pressure, hazard, allies):
        g = self.game
        i = g.camps.index(c)
        if i not in g.gates or h.heal:
            return
        ongoing = h.job == i
        if hazard:
            why = "enemy at site"
        elif allies:
            why = "already assigned"
        elif g.t < 35 or not ongoing and c.mob.first >= 40 and level(h) < 4:
            why = "opening or level"
        elif h.hp < h.maxhp * (0.4 if ongoing else 0.72):
            why = "low health"
        elif not ongoing and any(dist(e.pos, h.pos) < 15 for e in known):
            why = "engaged"
        elif not ongoing and walk > 110:
            why = "distance"
        elif not ongoing and any(
            a != h and a.job >= 0 and dist(a.pos, g.camps[a.job].pos) < 16
            for a in heroes
        ):
            why = "other duty"
        elif pressure:
            why = "tower"
        else:
            why = "cover or rescue"
        self.point(h.side, i).refusals[why] += 1

    def start(self):
        self.pending.clear()
        g = self.game
        self.before = {h: (h.job, h.pos) for h in g.all}
        for i in g.gates:
            c = g.camps[i]
            if c.hp:
                self.birth.setdefault((i, c.count), g.t)
                for hero in g.all:
                    if not hero.dead and dist(hero.pos, c.pos) < g.rules.vision:
                        self.point(hero.side, i).mark("seen", g.t)

    def moved(self):
        g = self.game
        for h in g.all:
            prev, pos = self.before[h]
            if prev in g.gates and (h.dead or h.returning or prev != h.job):
                c = g.camps[prev]
                if c.hp:
                    p = self.point(h.side, prev)
                    if "order" in p.moments:
                        if "strike" in p.moments:
                            near = sum(
                                dist(e.pos, c.pos) < 23
                                for e in g.teams[1 - h.side]
                                if not e.dead
                            )
                            p.interrupted[
                                "dead"
                                if h.dead
                                else "recall"
                                if h.returning
                                else "contest"
                                if near
                                else "tower"
                                if g.danger[h.side]
                                else "other job"
                                if h.job >= 0
                                else "lane"
                            ] += 1
                        p.exits[
                            "dead"
                            if h.dead
                            else "recall"
                            if h.returning
                            else "lane return"
                            if h.job < 0
                            else "switch"
                        ] += 1
            if h.dead or h.returning or h.job not in g.gates:
                continue
            i = h.job
            c = g.camps[i]
            p = self.point(h.side, i)
            p.mark("order", g.t)
            if dist(pos, h.pos) > 0.01 or dist(h.pos, c.pos) <= min(10, h.reach):
                p.mark("move", g.t)
            if dist(h.pos, c.pos) <= min(10, h.reach):
                p.mark("arrive", g.t)

    def strike(self, c, hitters):
        i = self.game.camps.index(c)
        if i in self.game.gates:
            for h in hitters:
                self.point(h.side, i).mark("strike", self.game.t)

    def report(self, until):
        for (i, life), born in sorted(self.birth.items()):
            for side in (0, 1):
                p = self.rows[i, life, side]
                yield {
                    "site": i,
                    "life": life,
                    "born": born,
                    "side": side,
                    "window30": int(born + 30 <= until),
                    **{
                        k: p.moments.get(k)
                        for k in (
                            "listed",
                            "seen",
                            "safe",
                            "bid",
                            "over_lane",
                            "order",
                            "move",
                            "arrive",
                            "strike",
                            "paid",
                        )
                    },
                    **{k: getattr(p.best, k, None) for k in Offer.__annotations__},
                    "reason": p.reason(),
                    "alternative": p.alternative,
                    "after_contact": p.interrupted.most_common(1)[0][0]
                    if p.interrupted
                    else "",
                    "credited": int("paid" in self.rows[i, life, 1 - side].moments),
                }


class Tracked(Conflicts):
    def __init__(self, *args, **kwargs):
        super().__init__(*args, **kwargs)
        self.decisions = Funnel(self)
        self.settling = False

    def feasible(self, h, c, heroes, known, walk, pressure, hazard, attackers, allies):
        ok = super().feasible(
            h, c, heroes, known, walk, pressure, hazard, attackers, allies
        )
        if not ok:
            self.decisions.reject(h, c, heroes, known, walk, pressure, hazard, allies)
        return ok

    def move(self):
        self.decisions.start()
        super().move()
        self.decisions.moved()

    def touch(self, c, hitters):
        self.decisions.strike(c, hitters)
        super().touch(c, hitters)

    def farm_pay(self, h, gold, xp):
        # During jungle settlement c.clear has just completed, before lane pays.
        if self.settling and h.job in self.gates:
            c = self.camps[h.job]
            self.decisions.rows[h.job, c.count, h.side].mark("paid", self.t)
        super().farm_pay(h, gold, xp)

    def jungle(self, damage, occupied):
        self.settling = True
        try:
            super().jungle(damage, occupied)
        finally:
            self.settling = False
