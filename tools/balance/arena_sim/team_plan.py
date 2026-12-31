"""Opening auction only. Compare a joint allocation and two-leg pricing independently."""

from dataclasses import dataclass, replace
from hashlib import blake2s
from itertools import permutations, product

from choose import value
from model import Camp
from pace_test import Engagement


@dataclass(frozen=True)
class Bid:
    utility: float
    job: int = -1
    partner: int = -1
    ready: float | None = None
    work: float | None = None
    back: float | None = None

    def claims(self):
        return (self.job, self.partner) if self.partner >= 0 else (self.job,)


def sequential(heroes, lanes, bids):
    """The same seat order and lane margins as choose. Reserve both quoted legs."""
    chosen, taken = {}, set()
    assigned = 0
    for h in heroes:
        best = lane = lanes[h][assigned]
        for bid in bids[h]:
            if bid.utility > best.utility and taken.isdisjoint(bid.claims()):
                best = bid
        chosen[h] = (best, lane.utility)
        if best.job < 0:
            assigned += 1
        else:
            taken.update(best.claims())
    return chosen


def joint(heroes, lanes, bids):
    """At most three seats. Include every lane order and disjoint set of trips."""
    heroes = sorted(heroes, key=lambda h: h.seat)
    high, chosen = -1, {}
    # Try staying first so an equal bid alone cannot trigger a trip.
    for count in range(len(heroes), -1, -1):
        for order in permutations(heroes, count):
            cover = {h: lanes[h][k] for k, h in enumerate(order)}
            others = [h for h in heroes if h not in cover]
            lane_total = sum(b.utility for b in cover.values())
            for trips in product(*(bids[h] for h in others)):
                claims = [i for bid in trips for i in bid.claims()]
                if len(set(claims)) != len(claims):
                    continue
                score = lane_total + sum(b.utility for b in trips)
                if score > high:
                    high = score
                    chosen = {h: (b, b.utility) for h, b in cover.items()}
                    for h, b in zip(others, trips, strict=True):
                        chosen[h] = (b, lanes[h][count].utility)
    return chosen


@dataclass(frozen=True)
class Target:
    index: int
    camp: Camp
    visible: bool
    threat: float
    payment: float
    hazard: int

    def work(self, h):
        life = self.camp.hp if self.visible and self.camp.hp else self.camp.mob.life
        return life / (h.pve * h.power)


class Allocation(Engagement):
    planning = ()
    pricing = ()

    def __init__(self, rules, styles, lineup, seed, swap, **kwargs):
        super().__init__(rules, styles, lineup, seed, swap, **kwargs)
        self.opening = []
        self.seed = seed
        self.swap = swap

    def roll(self, h, job):
        # Relative camp names follow a team through a side swap. Neither the
        # number of possible assignments nor skipped bids consume random draws.
        task = "lane" if job < 0 else self.camps[job].site.key.split("_", 1)[1]
        key = f"{self.seed}:{h.side ^ self.swap}:{self.t}:{h.seat}:{task}"
        return (
            int.from_bytes(blake2s(key.encode(), digest_size=4).digest(), "big") / 2**32
        )

    def choose_opening(self, side, heroes, known, camps, lane_bid, attackers):
        # Dispatch admits only one's own small camps before the first wave.
        # A protector stays on lane duty and can respond via Team.travel.
        targets = {
            c: Target(i, c, visible, threat, payment, hazard)
            for i, c, visible, _, threat, payment, _, hazard in camps
            if c.site.side == side and c.mob.first == 20
        }
        lanes, bids = {}, {}
        for h in heroes:
            roll = self.roll(h, -1)
            lanes[h] = [Bid(lane_bid(h, k, roll)) for k in range(len(heroes))]
            bids[h] = []
            if h.heal or not self.styles[side].farm or h.hp < h.maxhp * 0.55:
                continue
            eligible = {
                c: target
                for c, target in targets.items()
                if self.feasible(
                    h,
                    c,
                    heroes,
                    known,
                    h.distance(self.board, c.site.node),
                    self.danger[side],
                    target.hazard,
                    attackers,
                    0,
                )
            }
            for target in eligible.values():
                partner = eligible.get(self.partners.get(target.index))
                bids[h].extend(self.trips(h, target, partner))
        decide = joint if side in self.planning else sequential
        chosen = decide(heroes, lanes, bids)
        for h in heroes:
            bid, lane = chosen[h]
            self.opening.append(
                dict(t=self.t, side=side, seat=h.seat, lane=lane, **vars(bid))
            )
            # Only the first leg is ordered. Re-evaluate on sight or clear.
            h.job, h.aid = bid.job, False

    def trips(self, h, target, partner):
        s, r, b = h.side, self.rules, self.board
        style, c = self.styles[s], target.camp
        speed = h.speed * r.mobility
        walk = h.distance(b, c.site.node)
        travel = walk / speed
        if h.haste:
            travel = max(travel / 2.8, travel - 1.8 * h.haste)
        ready = max(travel, c.known[s] - self.t)
        if ready > travel + 9:
            return
        work = target.work(h)
        noise = 0.93 + 0.14 * self.roll(h, target.index)

        def offer(last, duration, payment, damage):
            back = b.cost[last.camp.site.node][self.front[s]] / speed
            risk = max(target.threat, last.threat) * style.risk + damage / h.hp
            utility = payment / ((ready + duration + back * r.caution + 5) * (1 + risk))
            # Before the first wave home_risk is zero regardless of lane order.
            utility *= style.farm * self.opportunity(h, c, 0, ready + duration, back, 0)
            if target.index == h.job:
                utility *= 1.32
            other = last.index if last != target else -1
            return Bid(utility * noise, target.index, other, ready, duration, back)

        damage = work * c.mob.hit
        if partner:
            mob = partner.camp.mob
            # Isolate timing from economy. Keep the original discount and count
            # only the first camp's stock towards a fortified wave.
            payment = target.payment + 0.68 * value(mob.gold, mob.xp) * r.bounty
        if s not in self.pricing and partner and partner.camp.known[s] <= self.t + 9:
            # Legacy estimate, including its fixed three-second allowance.
            old = offer(target, work + 3, payment, (work + 3) * c.mob.hit)
            yield replace(old, partner=partner.index)
            return
        if not style.avoid_contact or walk <= 76:
            yield offer(target, work, target.payment, damage)
        if s not in self.pricing or partner is None:
            return
        second = partner.camp
        leg = b.cost[c.site.node][second.site.node] / speed
        arrival = ready + work + leg
        wait = max(0, second.known[s] - self.t - arrival)
        if wait > 9:
            return
        finish = partner.work(h)
        yield offer(
            partner,
            work + leg + wait + finish,
            payment,
            damage + finish * second.mob.hit,
        )
