"""A separate transfer experiment. Do not change archived model coefficients."""

from dataclasses import replace
from math import dist

from calibrated import level
from model import MONSTERS, STEP, Camp
from placement import relocate
from replication import ARCHETYPES, NORMAL
from transfer import Dispatch


class Generation(Camp):
    """Base health by generation. Only the crab announces later spawns to both teams."""

    def observe(self, side, t, visible):
        if visible or self.site.kind == "crab":
            super().observe(side, t, visible)

    def clear(self, side, t):
        prior = self.known[1 - side]
        super().clear(side, t)
        if self.site.kind != "crab":
            self.known[1 - side] = prior

    def maximum(self):
        if self.site.kind == "crab":
            return self.mob.life + 500 * self.clears
        return self.mob.life * (1 + 0.25 * max(0, self.clears - 2))

    def tick(self, t):
        if not self.hp and t >= self.ready:
            self.hp = self.maximum()
            self.count += 1
            self.reset()
        if self.hp and t - max(self.hits) > 8:
            self.hp = self.maximum()


class Timed(Dispatch):
    def __init__(self, *args, **kwargs):
        super().__init__(*args, **kwargs)
        self.base = {h: h.pve for h in self.all}
        self.pursue = False
        self.personal = False
        self.duration_scale = 1

    def field(self):
        # Coarse hit cadence including ability cooldowns and repositioning.
        # ~40 DPS on a 395 HP opener, then ~70 DPS in early mid-game.
        for h, power in self.base.items():
            h.pve = (
                power * min(0.54, 0.34 + 0.045 * (level(h) - 1)) * self.duration_scale
            )

    def restore(self):
        for h, power in self.base.items():
            h.pve = power

    def move(self):
        self.field()
        # Actual payment and combat remain unchanged. Older controllers estimate
        # ordinary camps from the type, and cannot value unfamiliar objectives.
        rules = self.rules
        market = {}
        if self.personal and not self.adaptive:
            self.rules = replace(rules, bounty=1.0, supply=0)
            for c in self.camps:
                if c.site.kind in ("forge", "spring"):
                    market[c] = c.mob
                    c.mob = MONSTERS["jade" if c.site.kind == "forge" else "walker"]
        try:
            super().move()
        finally:
            self.rules = rules
            for c, mob in market.items():
                c.mob = mob
            self.restore()

    def cover_value(self, h, assigned, pressure, pushing, attackers):
        normal = super().cover_value(h, assigned, pressure, pushing, attackers)
        if not self.personal or not self.rules.pool or assigned < 2:
            return normal
        # A split pot has zero marginal team payout for a third collector, but a
        # player still risks their personal share. Discount that risk only with
        # two observed, healthy substitutes already in range.
        cover = sum(
            a != h
            and not a.dead
            and not a.returning
            and a.hp >= 0.62 * a.maxhp
            and dist(a.pos, self.board.nodes[self.front[h.side]]) <= 24
            for a in self.teams[h.side]
        )
        cycle = (115 + 380 * 0.44) * (1 + min(1, self.t / 1200)) / self.rules.wave
        return normal + 0.57 * cycle * (0.5 if self.adaptive and cover >= 2 else 1)

    def jungle(self, damage, occupied):
        self.field()
        try:
            super().jungle(damage, occupied)
        finally:
            self.restore()

    def feasible(self, h, c, heroes, known, walk, pressure, hazard, attackers, allies):
        if (
            self.pursue
            and not h.heal
            and not pressure
            and not hazard
            and not allies
            and h.hp >= h.maxhp * 0.53
        ):
            close = dist(h.pos, c.pos) <= min(12, self.rules.vision)
            chain = self.partners.get(h.job) is c and self.t - h.last_camp_pay <= STEP
            active = h.job >= 0 and self.camps[h.job] is c
            if (
                (
                    (active or chain)
                    and close
                    and c.site.side == h.side
                    and c.hp > 0
                    and c.mob.first == 20
                )
                and (self.t <= 45 or c.hp <= 0.65 * c.mob.life)
                and any(
                    a != h
                    and a.hp >= 0.48 * a.maxhp
                    and a.distance(self.board, self.front[h.side]) < 45
                    for a in heroes
                )
            ):
                return True
        return super().feasible(
            h, c, heroes, known, walk, pressure, hazard, attackers, allies
        )

    def opportunity(self, h, c, assigned, work, back, allies):
        if (
            self.pursue
            and not allies
            and h.job >= 0
            and self.partners.get(h.job) is c
            and self.t - h.last_camp_pay <= STEP
        ):
            # The first leg has been paid. Compare against returning now.
            saved = min(back, h.distance(self.board, self.front[h.side]) / h.speed)
            return (work + back + 5) / (work + back - saved + 5)
        return super().opportunity(h, c, assigned, work, back, allies)


def configure(game, adaptive, eco):
    game.adaptive = adaptive
    if game.rules.layout == "fork":
        relocate(game, "jade")
    for i, c in enumerate(game.camps):
        site = c.site
        if not eco and site.kind in ("spring", "forge"):
            site = replace(site, kind="walker" if site.kind == "spring" else "jade")
        unit = Generation(site, game.board)
        if site.kind == "crab":
            unit.mob = replace(unit.mob, life=2500)
        if site.kind == "forge":
            unit.mob = replace(unit.mob, gold=115, xp=295)
        game.camps[i] = unit
        for key, partner in list(game.partners.items()):
            if partner is c:
                game.partners[key] = unit
    return game


def create(config, variant, case, offset):
    _, rules, adaptive, eco = config
    ids, seed, blue, red, *reverse = case.split("-")
    lineup = [ARCHETYPES[k] for k in ids.split(",")]
    teams = [lineup[:3], lineup[3:]]
    game = Timed(
        rules,
        ("balanced", "balanced"),
        teams[::-1] if reverse else teams,
        int(seed) + offset,
        bool(reverse),
        profile=NORMAL,
        tiers=(blue, red),
    )
    game.pursue = variant in ("pair", "personal")
    game.personal = variant == "personal"
    return configure(game, adaptive, eco)
