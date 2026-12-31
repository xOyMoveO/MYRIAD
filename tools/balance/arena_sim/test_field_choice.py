"""Keep the observer passive, the payouts bounded and tactical knowledge local."""

import unittest

from contest import measure, setup
from entrances import PILOT, cases
from field_choice import Tracked
from long_check import trial
from relay import build


def row():
    return next(cases(PILOT, range(4), (32113,)))


class DecisionTest(unittest.TestCase):
    def test_passive_audit(self):
        original = setup(row(), "111")
        observed = setup(row(), "111", factory=Tracked)
        self.assertEqual(measure(original), measure(observed))
        self.assertEqual(original.claims, observed.claims)
        for item in observed.decisions.report(420):
            steps = [
                "listed",
                "safe",
                "bid",
                "order",
                "move",
                "arrive",
                "strike",
                "paid",
            ]
            yes = [item[k] is not None for k in steps]
            self.assertEqual(yes, sorted(yes, reverse=True))

    def test_wounded_gate_without_a_sighting_is_not_a_confirmed_finish(self):
        g = build(row(), life=825)
        h = g.teams[0][1]
        h.xp = 3500
        h.hp = h.maxhp * 0.5
        gate = g.camps[g.gates[0]]
        gate.tick(100)
        gate.hp = 1
        h.pve = 50
        self.assertFalse(g.trip(h, gate, [h], [], 4, True))
        h.pos = gate.pos
        self.assertTrue(g.trip(h, gate, [h], [], 4, True))
        self.assertFalse(g.trip(h, gate, [h], [], 4, False))

    def test_support_cannot_initiate_a_clear(self):
        g = build(row(), screen=True)
        g.t = 140
        h = next(a for a in g.teams[0] if a.heal)
        h.xp = 3000
        c = g.camps[g.gates[0]]
        self.assertFalse(g.feasible(h, c, g.teams[0], [], 2, False, 0, 0, 0))

    def test_two_teams_can_finish_each_others_progress_without_double_payout(self):
        g = build(row(), partial=True)
        c = g.camps[g.gates[0]]
        a, b = g.teams[0][0], g.teams[1][0]
        g.t = 102
        c.tick(g.t)
        c.hp = 0.5 * c.maximum()
        c.milestone(g, a)
        self.assertEqual(g.forge, [1, 0])
        self.assertEqual((c.mob.gold, c.mob.xp, c.supply()), (58, 148, 2))
        paid = a.gold
        c.tick(g.t + 30)
        self.assertEqual(c.hp, c.maximum() * 0.5)
        c.milestone(g, a)
        self.assertEqual(a.gold, paid)
        c.hp = 0
        c.milestone(g, b)
        c.clear(1, g.t + 40)
        self.assertEqual((c.divided, c.supply()), (1, 2))
        c.tick(c.ready)
        self.assertEqual(
            (c.count, c.owner, c.supply(), c.mob.gold, c.mob.xp), (2, None, 3, 115, 295)
        )

    def test_enemy_count_and_timing_precede_choice(self):
        g = build(row())
        c = g.camps[g.gates[0]]
        h = g.teams[0][0]
        h.pos = c.pos
        h.hp = h.maxhp * 0.5
        h.pve = 80
        c.tick(100)
        c.hp = 320
        e = g.teams[1][1]
        e.pos = c.pos
        self.assertFalse(g.trip(h, c, [h], [e], 0, True))
        self.assertTrue(g.trip(h, c, [h], [], 0, True))
        h.job = g.gates[0]
        h.xp = 1800
        g.controlled = ()
        expected = g.opportunity(h, c, 1, 8, 6, 0)
        g.controlled = (1,)
        self.assertEqual(g.opportunity(h, c, 1, 8, 6, 0), expected)

    def test_full_game_preserves_denominators(self):
        r = trial("550-new", row())
        self.assertAlmostEqual(r["lane"] + r["crab"] + r["wing"], 100)
        self.assertLessEqual(r["hit"], r["wing"])
        self.assertLessEqual(r["gateDuel"], r["gateSpawn"])
        self.assertLessEqual(r["late"], r["returns"])


class PlayerRoutes(unittest.TestCase):
    def test_shorter_connection_does_not_move_objectives_or_change_minion_path(self):
        from access import geometry

        original, reference = geometry("fork")
        for name in ("bridge", "sides", "both"):
            alt, state = geometry(name)
            for key in ("sites", "camps", "path", "bases", "tower", "inner", "crab"):
                self.assertEqual(reference[key], state[key])
            self.assertEqual(original.mid, alt.mid)
            for site in state["sites"]:
                a, b = state["tower"]
                self.assertAlmostEqual(alt.cost[a][site], alt.cost[b][site])
        self.assertEqual(geometry("fork")[0].edges, original.edges)

    def test_walk_budget_matches_known_graph_positions(self):
        from access import rows

        by = {(r["map"], r["origin"], r["side"], r["gate"]): r for r in rows()}
        south = "middle", 0, "south"
        self.assertAlmostEqual(by["fork", *south]["blocks"], 78.76, places=2)
        self.assertAlmostEqual(by["bridge", *south]["blocks"], 38)
        self.assertLess(by["fork", *south]["margin"], 0)
        self.assertGreater(by["bridge", *south]["margin"], 0)
        self.assertLess(by["both", "tower", 0, "south"]["margin"], 0)

    def test_local_sight_is_temporary_and_does_not_reveal_a_retreating_player(self):
        from interception import Interception

        g = build(row(), life=550, factory=Interception)
        g.t = 100
        c = g.camps[g.gates[0]]
        c.tick(g.t)
        g.touch(c, [g.teams[0][0]])
        self.assertFalse(g.ward_sees(1, c.pos))
        g.broadcast = True
        self.assertTrue(g.ward_sees(1, c.pos))
        self.assertFalse(g.ward_sees(0, c.pos))
        self.assertFalse(g.ward_sees(1, (c.pos[0] + 17, c.pos[1])))
        g.t += 10
        g.touch(c, [g.teams[0][0]])
        self.assertFalse(g.ward_sees(1, c.pos))


class SideSwap(unittest.TestCase):
    def test_equal_cost_route_is_resolved_from_the_same_side(self):
        from access import equip
        from same_tick import SameTick

        g = equip(build(row(), "fork", factory=SameTick), "both")
        g.prepare_routes(False)
        b = g.board
        for p in [0, 8.5, 69.5, 112, 121, 171.5, 224]:
            x, z = b.nodes[b.nearest(p)]
            self.assertEqual((-x, z), b.nodes[b.nearest(b.length - p)])
        self.assertEqual(g.east.cost, b.cost)

    def test_same_time_payments(self):
        from same_tick import SameTick

        g = build(row(), factory=SameTick)
        g.prepare_routes(False)
        g.towers_and_waves()
        a, b = g.teams[0][0], g.teams[1][0]
        g.farm_pay(a, 150, 325)
        g.farm_pay(b, 150, 325)
        self.assertEqual((a.gold, a.xp), (b.gold, b.xp))

    def test_equivalent_opposite_matches(self):
        from experiment import PLAY
        from mirror_study import check

        specs = [
            r
            for r in cases(
                zip(PLAY, PLAY[3:] + PLAY[:3], strict=True), range(4), (61397, 63907)
            )
            if not r[-1]
        ]
        for i, key, hp in [(2, "fork", 550), (10, "both", 550), (22, "fork", 825)]:
            r = specs[i]
            pace = 0.8 if ((r[3] == 61397) ^ (r[2] % 2 == 0)) else 1.2
            divergence, _, _ = check(r, key, hp, pace)
            self.assertIsNone(divergence)

    def test_crab_trade_uses_complete_windows(self):
        from exchanges import accounting

        log = [
            (0, "crab", 0),
            (45, "south", 1),
            (60, "crab", 0),
            (65, "north", 0),
            (92, "south", 0),
            (130, "crab", 1),
        ]
        tally = accounting(log, {(60, True): True, (60, False): True}, 150)
        self.assertEqual(
            (tally["boss"], tally["northSame"], tally["southOther"]), (1, 1, 1)
        )
        self.assertEqual((tally["sweep"], tally["southAfterOther"]), (0, 0))
