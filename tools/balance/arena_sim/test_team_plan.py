"""Opening decisions, including the untouched archived path."""

import json
import unittest
from hashlib import sha256
from itertools import product
from unittest.mock import patch

from experiment import PILOT, cases
from pace_test import Engagement
from relay import build
from team_plan import Allocation, Bid, Target, joint, sequential


def game(layout="garden", swap=False, factory=Allocation):
    row = next(cases(PILOT, (0,), (32113,)))
    g = build((*row[:-1], swap), layout, life=825, screen=True, factory=factory)
    g.policy = "escort"
    g.prepare_routes(swap)
    return g


def first(g):
    g.towers_and_waves()
    g.move()
    return g.opening


class Opening(unittest.TestCase):
    def test_archived_auction(self):
        # Unmodified Engagement at ab5f28a9, including all sites and payouts.
        result = game(factory=Engagement).run()
        digest = sha256(json.dumps(result, sort_keys=True).encode()).hexdigest()
        self.assertEqual(
            digest, "08e3e8016d35107ca942f0fc319f591c2b8681b85e549033342420447e470cc6"
        )

    def test_joint_prices_another_receiver_without_a_farm_quota(self):
        heroes = game().teams[0]
        a, b, guard = heroes
        lanes = {h: [Bid(10), Bid(2), Bid(1)] for h in heroes}
        lanes[guard][0] = Bid(7)
        bids = {a: [Bid(9, 1, 2)], b: [Bid(4, 2)], guard: []}
        self.assertEqual(sequential(heroes, lanes, bids)[a][0].job, -1)
        plan = joint(heroes, lanes, bids)
        self.assertEqual(plan, joint(heroes[::-1], lanes, bids))
        self.assertEqual([plan[h][0].job for h in heroes], [1, -1, -1])
        bids = {a: [Bid(1, 1)], b: [Bid(1, 2)], guard: []}
        plan = joint(heroes, lanes, bids)
        self.assertTrue(all(plan[h][0].job == -1 for h in heroes))

    def test_independent_switches_and_unilateral_assignment(self):
        cells, noise = {}, []
        for pricing, planning in product(((), (0, 1)), repeat=2):
            g = game()
            g.pricing, g.planning = pricing, planning
            state = [rng.getstate() for rng in g.policy_rng]
            noise.append([g.roll(h, i) for h in g.all for i in (-1, 1, 2, 4, 5)])
            cells[bool(pricing), bool(planning)] = first(g)
            self.assertEqual(state, [rng.getstate() for rng in g.policy_rng])
        self.assertTrue(all(row == noise[0] for row in noise))
        self.assertNotEqual(noise[0][1], noise[0][2])
        self.assertEqual(
            len({tuple(r["job"] for r in cell) for cell in cells.values()}), 4
        )
        g = game()
        g.pricing = g.planning = (1,)
        split = first(g)
        for s in (0, 1):
            self.assertEqual(
                [r for r in split if r["side"] == s],
                [r for r in cells[s, s] if r["side"] == s],
            )

    def test_quote_uses_two_clears_second_return_and_known_time(self):
        g = game()
        h = g.teams[0][0]
        g.field()
        a = Target(1, g.camps[1], False, 0.03, 150, 0)
        b = Target(2, g.camps[2], False, 0.03, 150, 0)
        self.assertGreater(h.distance(g.board, a.camp.site.node) / h.speed, 20)
        self.assertEqual([q.partner for q in g.trips(h, a, b)], [-1])
        g.pricing = (0,)
        single, pair = g.trips(h, a, b)
        self.assertEqual((single.partner, pair.partner), (-1, 2))
        leg = g.board.cost[a.camp.site.node][b.camp.site.node] / h.speed
        self.assertAlmostEqual(pair.work, single.work + leg + b.work(h))
        self.assertAlmostEqual(
            pair.back, g.board.cost[b.camp.site.node][g.front[0]] / h.speed
        )
        self.assertNotEqual(pair.back, single.back)
        # A later known timer adds waiting, then makes only that leg ineligible.
        b.camp.known[0] = pair.ready + single.work + leg + 4
        self.assertAlmostEqual(list(g.trips(h, a, b))[1].work, pair.work + 4)
        b.camp.known[0] += 10
        self.assertEqual(list(g.trips(h, a, b)), [single])
        b.camp.known[0] = 20
        g.t = 12
        self.assertAlmostEqual(list(g.trips(h, a, b))[1].work, pair.work)
        g.pricing = ()
        (legacy,) = g.trips(h, a, b)
        self.assertEqual(legacy.work, single.work + 3)

    def test_hidden_changes_do_not_alter_either_quote(self):
        a, b = game(), game()
        for g in (a, b):
            g.planning = g.pricing = (0, 1)
        for c in b.camps:
            if c.site.side >= 0:
                c.hp, c.ready, c.count = 1, 555, 10
        self.assertEqual(first(a), first(b))
        # Knowledge from a previous sighting, however, rules out the empty site.
        g = game()
        g.planning = g.pricing = (0,)
        g.camps[2].known[0] = 95
        self.assertFalse(any(2 in (r["job"], r["partner"]) for r in first(g)))

    def test_both_boards_rethink_and_swap(self):
        for layout in ("garden", "fork"):
            orders = []
            for swap in (False, True):
                g = game(layout, swap)
                g.planning = g.pricing = (0, 1)
                with patch("engine.LIMIT", 62):
                    self.assertEqual(g.run()["guard_last_hit"], 0)
                claims, team = set(), []
                for row in g.opening:
                    t, s, seat = row["t"], row["side"], row["seat"]
                    self.assertLess(t, 35)
                    if g.teams[s][seat].heal:
                        self.assertEqual(row["job"], -1)
                    for i in (row["job"], row["partner"]):
                        if i >= 0:
                            self.assertEqual(g.camps[i].site.side, s)
                            self.assertEqual(g.camps[i].mob.first, 20)
                            self.assertNotIn((t, s, i), claims)
                            claims.add((t, s, i))
                    if not t and s == int(swap):
                        team.append(
                            (
                                seat,
                                [
                                    g.camps[i].site.key[2:]
                                    for i in (row["job"], row["partner"])
                                    if i >= 0
                                ],
                            )
                        )
                self.assertGreater(len(claims), 2)
                orders.append(team)
            self.assertEqual(*orders)
