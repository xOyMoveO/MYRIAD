"""Alternative bids on observable information. Keep the original auction as a control."""

from math import dist

from calibrated import level
from field_choice import Tracked


class Commitments(Tracked):
    controlled = (0, 1)
    enter = False
    persist = False

    def __init__(self, *args, **kwargs):
        super().__init__(*args, **kwargs)
        self.clear_at = [0, 0]
        self.return_gap = []
        self.due = {}
        self.failed = [0, 0]

    def record_coverage(self, side, v, nearby, remove):
        super().record_coverage(side, v, nearby, remove)
        if remove and nearby:
            # Estimate the next wave at this collection point from the wave
            # that was seen dying. No inspection of remote enemy minions.
            crossed = abs(v.s - (1 - side) * self.board.length)
            born = v.source.issued
            self.clear_at[side] = (
                born + self.rules.wave + max(0, crossed - 24) / self.profile.advance
            )

    def towers_and_waves(self):
        super().towers_and_waves()
        for group in self.waves:
            for w in group:
                if not hasattr(w, "issued"):
                    w.issued = self.t

    def lane_cover(self, h, heroes, known):
        front = self.board.nodes[self.front[h.side]]
        ready = 0
        for a in heroes:
            if a == h:
                continue
            enemies = sum(dist(a.pos, e.pos) < 18 for e in known)
            if enemies >= 3 or enemies and a.hp < 0.5 * a.maxhp:
                return False
            if a.hp >= 0.48 * a.maxhp and a.job < 0 and dist(a.pos, front) < 32:
                ready += 1
        return ready >= max(1, sum(dist(e.pos, front) < 20 for e in known))

    def feasible(self, h, c, heroes, known, walk, pressure, hazard, attackers, allies):
        staying = h.job >= 0 and self.camps[h.job] is c
        investigate = self.persist if staying else self.enter
        if (
            h.side not in self.controlled
            or not investigate
            or c.site.kind == "crab"
            or self.t < 35
        ):
            return super().feasible(
                h, c, heroes, known, walk, pressure, hazard, attackers, allies
            )
        if (
            not h.heal
            and not allies
            and not pressure
            and hazard <= 1
            and self.lane_cover(h, heroes, known)
        ):
            safe = self.trip(h, c, heroes, known, walk, staying)
            if safe:
                return True
        return super().feasible(
            h, c, heroes, known, walk, pressure, hazard, attackers, allies
        )

    def trip(self, h, c, heroes, known, walk, staying):
        # A stale marker is not a live target. Check what the seat could
        # finish and survive, even when the other player has more total HP.
        visible = any(dist(a.pos, c.pos) < self.rules.vision for a in heroes)
        if not staying and (
            level(h) < 4
            and c.mob.first >= 40
            or h.hp < 0.68 * h.maxhp
            or walk > 64
            or any(dist(h.pos, e.pos) < 15 for e in known)
            or any(a != h and a.job >= 0 and not a.heal for a in heroes)
        ):
            return False
        if (
            h.hp < 0.48 * h.maxhp
            or not visible
            and not staying
            and c.site.side == 1 - h.side
        ):
            return False
        # If the team actually sees an empty camp, follow the timer instead.
        if visible and not c.hp:
            return False
        clear = (c.hp if visible else c.mob.life) / (h.pve * h.power)
        if hasattr(c, "next_claim"):
            clear, _ = c.next_claim(
                clear, c.mob.gold + 0.44 * c.mob.xp + 55 * c.supply() / 3, visible, h, 0
            )
        approach = max(0, walk - (min(10, h.reach) if visible else 0)) / h.speed
        route = self.board.cost[c.site.node][self.front[h.side]]
        back = max(0, route - 20) / h.speed
        if not staying and approach + clear + back > self.rules.wave:
            return False
        if staying and walk > 30:
            return False
        risk = c.mob.hit * clear
        for enemy in known:
            # Opponents can close on the camp while the collector walks.
            eta = max(0, dist(c.pos, enemy.pos) - enemy.reach) / (enemy.speed * 1.24)
            if eta > approach + clear + min(4, back):
                continue
            risk += (
                max(0, approach + clear + min(4, back) - eta)
                * enemy.dps
                * (1 + 0.12 * level(enemy))
            )
        return h.hp - risk > 0.38 * h.maxhp

    def opportunity(self, h, c, assigned, work, back, allies):
        original = super().opportunity(h, c, assigned, work, back, allies)
        if (
            self.t < 35
            or h.heal
            or allies
            or c.site.kind == "crab"
            or self.danger[h.side]
        ):
            return original
        staying = h.job >= 0 and self.camps[h.job] is c
        if h.side not in self.controlled or not (
            self.persist if staying else self.enter
        ):
            return original
        # Price time lost relative to rejoining the same receiving point now.
        # The leading bidder still has to beat all other camp and lane offers.
        home = max(0, h.distance(self.board, self.front[h.side]) - 20) / h.speed
        exit_time = max(0, back - 20 / h.speed)
        new_cost = work + exit_time
        direct = min(home, new_cost)
        idle = max(0, self.clear_at[h.side] - self.t - direct)
        spare = min(idle, max(0, new_cost - direct))
        at_risk = max(0, new_cost - direct - spare) + 5
        total = work + back * self.rules.caution + 5
        # Waiting time is free of missed minions, never free of combat exposure.
        return max(original, total / max(at_risk, total * 0.50))

    def move(self):
        before = {h: h.job for h in self.all}
        super().move()
        for h, old in before.items():
            if h.job < 0 <= old and not h.dead and not h.returning:
                end = self.arrivals[h.side] + self.t
                self.due[h] = end
            if h in self.due:
                if h.dead or h.returning or h.job >= 0:
                    self.failed[h.side] += 1
                    del self.due[h]
                elif dist(h.pos, self.board.nodes[self.front[h.side]]) <= 24:
                    self.return_gap.append(self.due.pop(h) - self.t)
