"""Second-round hypotheses. Keep the first model available as a paired control."""

from bisect import bisect_right
from dataclasses import dataclass, replace
from functools import lru_cache
from itertools import accumulate
from math import dist
from random import Random

from engine import Game
from model import STEP
from terrain import Map, segment

LEVELS = tuple(accumulate(300 + 45 * i for i in range(19)))


def level(h):
    return 1 + bisect_right(LEVELS, h.xp)


@dataclass(frozen=True)
class Profile:
    lanes: bool = True
    contacts: bool = True
    coverage: float = 1.0
    assist: float = 0.55
    haste: bool = True
    pace: float = 0.82
    spread: float = 0.65
    surge: float = 0.9
    farm_catchup: bool = True
    sprint: float = 1.24
    advance: float = 5.6
    watch_limit: int = 1
    range_pad: float = 6.0
    focus: bool = True
    retreat: float = 0.4
    resist: float = 1.4
    late: float = 1.12
    siege: float = 1.18
    safety: bool = True


@lru_cache(maxsize=12)
def routes(layout, forge, crossing, inner_exit):
    """Only add traversable approaches, independent of how we measure a zone."""
    b = Map(layout, forge, crossing, inner_exit)
    for sign in (-1, 1):
        if layout == "garden":
            # Compact the two garden paths, foundry rim and cross-routes in
            # cherry_frontline.json. Mirror the navigation roles east/west.
            paths = [
                [(91, -41), (85, -63), (62, -63), (67, -75)],
                [(85, -63), (110, -70)],
                [(66, -41), (53, -51), (62, -63)],
                [(33, -31), (32, -6), (25, 16)],
                [(66, -41), (70, -7), (72, -6)],
                [(70, -7), (32, -6), (0, 0)],
                [(91, -41), (67, -25), (32, -6)],
                [(67, -25), (70, -7)],
                [(25, 16), (46, 23)],
                [(66, -41), (67, -25)],
            ]
            for line in paths:
                b.path([(sign * x, sign * z) for x, z in line])
        elif layout == "rings":
            # North and south passes in the two-ring prototype. The diagonal
            # return from an inner tower stays on the central terrace.
            for line in [
                [(80, 0), (0, 0)],
                [(16, -8), (14, -20), (19, -32)],
                [(14, -20), (0, -24), (0, -43)],
                [(14, 26), (0, 21), (0, 34)],
            ]:
                b.path([(sign * x, z) for x, z in line])
    b.routes = [b.shortest(i) for i in range(len(b.nodes))]
    b.cost = [[r[0] for r in row] for row in b.routes]
    return b


class Calibrated(Game):
    def __init__(self, *args, profile=Profile(), tiers=("hard", "hard"), **kwargs):
        super().__init__(*args, **kwargs)
        self.profile = profile
        r = self.rules
        if profile.lanes:
            self.board = routes(r.layout, r.forge, r.crossing, r.inner_exit)
        self.tiers = tiers
        self.pause = [0, 0]
        self.arrivals = [0, 0]
        self.home_risk = [0.0, 0.0]
        self.press_rng = [Random(self.policy_rng[s].getrandbits(32)) for s in (0, 1)]
        self.think_rng = [Random(r.getrandbits(32)) for r in self.press_rng]
        self.burst = [0, 0]
        self.damage_sample = [6000, 6000]
        self.lasttier = [0, 0]
        self.paying = None
        self.purse = {}
        self.scout_hits = set()
        for h in self.all:
            h.haste = 0
            h.outing = False
            h.contacts = {}
            h.help = {}
            h.combat = -100
            h.in_base = True

    def travel(self, h, dest, budget):
        # BaseRules leaves the 10-block spawn at normal speed, then has a
        # five-second +180% burst. Split the departure step at the boundary.
        home = self.board.nodes[h.home]
        if self.t < self.pause[h.side] and not h.returning:
            return
        if h.pos == home:
            h.outing = False
            h.in_base = True
            h.haste = 0
        if h.combat == self.t - STEP or h.last_hit == self.t - STEP:
            h.haste = 0
        step = STEP
        if not h.in_base and h.haste <= 0:
            gap = dist(h.pos, self.board.nodes[dest])
            budget *= self.profile.sprint if gap > 16 else 0.8
        if h.in_base and dist(h.pos, home) < 10:
            v = budget / STEP
            boundary = min(10 - dist(h.pos, home), budget)
            h.move(self.board, dest, boundary)
            budget -= boundary
            step -= boundary / v
            if dist(h.pos, home) >= 9.95:
                h.in_base = False
                if self.profile.haste and self.t - max(h.combat, h.last_hit) >= 5:
                    h.haste = 5.0
        boost = min(h.haste, step)
        h.haste -= boost
        # On a covered approach a ranged seat can stop short of the attacking
        # node. No teleport when an assignment changes.
        remaining = budget + boost * 1.8 * h.speed * self.rules.mobility
        if (
            h.job < 0
            and not h.returning
            and h.node == h.next
            and h.node in self.board.lane
            and dest in self.board.lane
            and not h.heal
        ):
            b = self.board
            a, end = b.s[b.lane.index(h.node)], b.s[b.lane.index(dest)]
            if abs(end - a) > 44:
                following = b.nearest(a + (32 if end > a else -32))
                if segment(b.nodes[following], h.pos, b.nodes[dest]) >= 6:
                    dest = following
        if h.job < 0 and not h.returning and self.profile.spread:
            target = self.board.nodes[dest]
            reach = h.reach * 0.64 * self.profile.spread
            if dist(target, h.pos) < remaining + reach:
                remaining = min(remaining, max(0, h.distance(self.board, dest) - reach))
        h.move(self.board, dest, remaining)

    def feasible(self, h, c, heroes, known, walk, pressure, hazard, attackers, allies):
        # Enemy proximity is based exclusively on team observations.
        if not self.profile.contacts:
            return True
        hp = h.hp / h.maxhp
        nearby = sum(dist(h.pos, e.pos) < 15 for e in known)
        if c.site.kind == "watch":
            # Legacy ward play requires a healthy team, cover and a way out.
            # Public time does not imply a safe contest. See AiRingTactics.watch.
            if len(heroes) < 3 or any(a.hp < a.maxhp * 0.5 for a in heroes):
                return False
            if (
                dist(c.pos, h.pos) > 54
                or hp < (0.6 if h.job >= 0 and self.camps[h.job] == c else 0.72)
                or h.xp < 300
                or hazard > 1
                or nearby
                or pressure
            ):
                return False
            if not any(
                a != h
                and a.hp / a.maxhp >= 0.67
                and dist(a.pos, self.board.nodes[self.front[h.side]]) < 32
                and sum(dist(a.pos, e.pos) < 21 for e in known)
                <= self.profile.watch_limit
                for a in heroes
            ):
                return False
            if h.xp < 1035 and not any(
                a != h and dist(c.pos, a.pos) < 42 for a in heroes
            ):
                return False
        if c.site.side >= 0 and self.t >= 35 and self.profile.safety:
            if walk > 96 or hp < 0.62:
                return False
            if not allies and (nearby >= 2 or (pressure and nearby)):
                return False
            if hazard and not allies and hp < 0.74:
                return False
        return True

    def towers_and_waves(self):
        for side in (0, 1):
            if (
                self.t >= self.rethink[side]
                and self.think_rng[side].random()
                < {"easy": 0.25, "normal": 0.1, "hard": 0.0}[self.tiers[side]]
            ):
                self.pause[side] = self.t + STEP
        for h in self.all:
            if not h.dead and not h.returning and h.hp < h.maxhp * self.profile.retreat:
                h.returning = True
                h.job = -1
        if self.t >= self.next_wave:
            self.burst = [
                rng.uniform(-self.profile.surge, self.profile.surge)
                for rng in self.press_rng
            ]
        incoming = self.t >= self.next_wave
        super().towers_and_waves()
        if incoming:
            for group in self.waves:
                w = group[-1]
                w.hp *= self.profile.resist

        for s in (0, 1):
            waves = self.waves[1 - s]
            b = self.board
            post = b.towers[s][self.tier[s]]
            # A wave can be stopped by another wave, never assume it will die.
            if waves:
                eta = max(0, abs(waves[0].s - post) - 16) / self.profile.advance
                tied = bool(
                    self.waves[s] and abs(self.waves[s][0].s - waves[0].s) <= 10
                )
                self.arrivals[s] = eta + (8 if tied else 0)
            else:
                self.arrivals[s] = (
                    self.next_wave
                    - self.t
                    + (abs((1 - s) * b.length - post) - 16) / self.profile.advance
                )
            if self.profile.focus and self.waves[s] and not self.danger[s]:
                wave = self.waves[s][0]
                objective = b.towers[1 - s][self.tier[1 - s]]
                if abs(wave.s - objective) < 36 and (
                    not waves or abs(waves[0].s - objective) > 27
                ):
                    self.front[s] = b.nearest(objective)
            self.home_risk[s] = max(0, 1 - self.arrivals[s] / 20)
            if self.health[s] < 2000:
                self.home_risk[s] *= 1.35
            if waves and self.danger[s]:
                self.log["under_pressure"] += STEP
                if self.tier[s] > self.tier[1 - s]:
                    self.log["trailing_alarm"] += STEP
                if not any(
                    not a.dead and dist(a.pos, self.post[s]) <= 24
                    for a in self.teams[s]
                ):
                    self.log["empty_post"] += STEP
                    if self.tier[s] > self.tier[1 - s]:
                        self.log["trailing_empty"] += STEP

    def cover_value(self, h, assigned, pressure, pushing, attackers):
        # First arrival is worth more on a wave that reaches the post before
        # a detour could finish. The second earns its keep against a siege.
        if assigned > 1:
            return 0.0
        return (
            self.profile.coverage
            * self.home_risk[h.side]
            * (7 + 2 * attackers)
            / (1 + assigned * 2)
        )

    def opportunity(self, h, c, assigned, work, back, allies):
        # Nearby paired targets share the same return leg. The estimate is
        # discounted only while the second target is actually observable.
        if (
            not allies
            and self.partners.get(h.job) is c
            and dist(h.pos, c.pos) <= min(14, self.rules.vision)
            and c.hp > 0
            and not self.danger[h.side]
        ):
            return (work + back + 5) / (work + back * 0.65 + 5)
        if not assigned and self.arrivals[h.side] < work + back:
            return 1 / (1 + 0.9 * self.profile.coverage * self.home_risk[h.side])
        return 1.0

    def push(self, h):
        # Alternate strong and weak clears as cooldowns and action windows vary.
        return self.profile.pace * (1 + self.burst[h.side])

    def contact_factor(self, h, opp):
        if dist(self.post[opp], h.pos) > h.reach + 3:
            return 0.40 if self.tier[opp] < 2 else 0.7
        return 1.0

    def structure_scale(self, side, escorted, helped):
        return (self.profile.siege if escorted else 1.0) * (
            1 if self.tier[1 - side] == 0 else self.profile.late
        )

    def prepare_pay(self, side):
        self.paying = side
        own = self.teams[side]
        op = self.teams[1 - side]
        enemy = sum(a.gold for a in op) / 3
        gap = max(0, enemy - sum(a.gold for a in own) / 3)
        catch = min(0.45, 0.9 * gap / max(500, enemy))
        avg = sum(level(a) for a in op) / 3
        self.purse = {
            h: (1 + catch, 1 + min(0.45, max(0, avg - level(h)) * 0.15)) for h in own
        }

    def farm_pay(self, h, gold, xp):
        if self.profile.farm_catchup:
            if self.paying != h.side:
                self.prepare_pay(h.side)
            a, b = self.purse[h]
            gold, xp = gold * a, xp * b
        h.payment(gold, xp)

    def touch(self, c, hitters):
        self.paying = None
        for h in hitters:
            if (
                h.side == c.site.side
                and c.site.kind == "scout"
                and h.side not in self.scout_hits
            ):
                self.scout_hits.add(h.side)
                self.log["scout_t" + str(h.side)] = self.t

    def contact(self, h, victim):
        victim.contacts[h] = self.t

    def protect(self, h, ally):
        h.help[ally] = self.t

    def takedown(self, killer, victim):
        killer.payment(
            (120 + 60 * min(1, self.t / 600)) * 1.4, 100 + 140 * min(1, self.t / 720)
        )
        helpers = [
            a
            for a in self.teams[killer.side]
            if a != killer
            and (
                self.t - victim.contacts.get(a, -100) <= 10
                or self.t - a.help.get(killer, -100) <= 6
            )
        ]
        for a in helpers:
            a.payment(151 / len(helpers), 121 / len(helpers))
            self.log[a.role + "_assists_count"] += 1
        victim.contacts.clear()

    def escorted(self, s, waves):
        return any(
            not a.dead and dist(a.pos, self.board.point(w.s)) <= 12
            for w in waves
            for a in self.teams[s]
        )

    def tower_vs_wave(self, s, wave):
        return 1.45 * (
            0.7 if self.crab[1 - s] > self.t and self.escorted(1 - s, [wave]) else 1
        )

    def settle_wave(self, side, w, pos, hitters, payments):
        # Resolve a pack as four consecutive deaths. Distances to the moving
        # front are rechecked for each award and not just on the last hit.
        if not hasattr(w, "remaining"):
            w.remaining = 4
            w.initial = w.hp_before
            w.touched = False
        while w.remaining and w.hp <= (w.remaining - 1) * w.initial / 4:
            w.remaining -= 1
            portion = replace(w, xp=w.xp / 4, gold=w.gold / 4)
            portion.source = w
            payments.append((side, portion, pos, hitters, w.remaining == 0))

    def lane(self, damage, occupied):
        for group in self.waves:
            if group and not hasattr(group[0], "remaining"):
                group[0].hp_before = group[0].hp
        super().lane(damage, occupied)

    def record_coverage(self, side, v, nearby, remove):
        w = v.source
        for h in self.teams[side]:
            if not h.dead and h.outing and h not in nearby:
                self.log["out_missed"] += 1
                if h.job < 0:
                    self.log["back_missed"] += 1
        if not nearby:
            self.log["unit_misses"] += 1
        w.touched |= bool(nearby)
        if remove:
            self.log["resolved_packs"] += 1
            self.log["empty_packs"] += not w.touched
            self.log["late_arrivals"] += w.touched and not nearby
            if self.tier[side] > self.tier[1 - side]:
                self.log["behind_packs"] += 1
                self.log["behind_lost"] += not w.touched

    def relief(self, side, finisher, v):
        if self.rules.relief and finisher:
            super().relief(
                side,
                finisher,
                replace(
                    v, gold=v.gold * self.profile.assist, xp=v.xp * self.profile.assist
                ),
            )

    def run(self):
        m = super().run()
        for h in self.all:
            role = "guard" if h.heal else "others"
            m[role + "_net"] = m.get(role + "_net", 0) + h.gold - 500
            m[role + "_duration"] = m.get(role + "_duration", 0) + m["seconds"]
        m["tower_gap"] = (
            m["seconds"] - m["first"] if m["first"] and m["winner"] >= 0 else None
        )
        return m

    def measure(self):
        for h in self.all:
            if h.active or h.hurt:
                h.combat = self.t
            if h.dead or (h.zone == "lane" and h.job < 0):
                h.outing = False
            elif h.job >= 0 and h.zone in ("north", "south"):
                h.outing = True
        super().measure()
        if self.t < 20:
            return
        if self.t in (240, 600):
            for h in self.all:
                prefix = f"at{self.t}_" + ("guard" if h.heal else "others")
                self.log[prefix + "_gold"] += h.gold - 500
                self.log[prefix + "_level"] += level(h)
                self.log[prefix + "_n"] += 1
        if self.t % 10 == 0:
            for s in (0, 1):
                next_post = self.tier[s] != self.lasttier[s]
                hp = self.damage_sample[s]
                key = "outer" if self.lasttier[s] == 0 else "inner"
                amount = hp if next_post else hp - self.health[s]
                if amount > 0:
                    self.log[key + "_impacts"] += 1
                    self.log[key + "_loss"] += amount
                self.lasttier[s] = self.tier[s]
                self.damage_sample[s] = self.health[s]
        for h in self.all:
            if h.dead or h.zone not in ("north", "south"):
                continue
            group = (
                "recover"
                if h.returning
                else "line"
                if h.job < 0
                else "boss"
                if self.camps[h.job].site.kind == "crab"
                else "camp"
            )
            self.log[group + "_outside"] += STEP
