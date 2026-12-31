import unittest
from math import dist

from calibrated import Calibrated, Profile, routes
from check_study import extra, observations
from experiment import DRAFTS
from last_hits import Races
from model import Wave
from replication import BASES, CANDIDATE, history, panel, run_game
from terrain import terrain


def create(profile=None, layout="rings"):
    return Calibrated(
        BASES[layout],
        ("balanced", "balanced"),
        DRAFTS[0],
        119,
        profile=profile or Profile(),
    )


class Movement(unittest.TestCase):
    def test_approaches(self):
        b = terrain("garden", False)
        alt = routes("garden", False, False, True)
        i = next(c.node for c in b.sites if c.key == "w_scout")
        self.assertIsNot(b, alt)
        self.assertLess(alt.cost[alt.home[0]][i], b.cost[b.home[0]][i])
        self.assertEqual(b.nodes, alt.nodes[: len(b.nodes)])

    def test_accelerated_departure_and_interruption(self):
        g = create()
        h = g.all[0]
        dest = g.front[0]
        home = h.pos
        g.travel(h, dest, 8)
        self.assertAlmostEqual(dist(home, h.pos), 8)
        g.t += 2
        g.travel(h, dest, 8)
        self.assertGreater(h.haste, 0)
        self.assertGreater(dist(home, h.pos), 16)
        h.combat = g.t
        g.t += 2
        g.travel(h, dest, 8)
        self.assertEqual(h.haste, 0)

    def test_watch_has_no_blind_opening(self):
        g = create()
        h = g.all[0]
        c = next(c for c in g.camps if c.site.kind == "watch")
        h.pos = c.pos
        self.assertFalse(g.feasible(h, c, g.teams[0], [], 0, False, 0, 0, 0))
        h.xp = 1400
        g.teams[0][1].pos = (0, 0)
        self.assertTrue(g.feasible(h, c, g.teams[0], [], 0, False, 0, 0, 0))
        self.assertFalse(g.feasible(h, c, g.teams[0], [], 0, True, 0, 0, 0))

    def test_escort_requires_nearby_hero(self):
        g = create()
        g.crab[0] = 90
        w = Wave(g.board.length / 2, 10, 10, 10, 10)
        self.assertEqual(g.tower_vs_wave(1, w), 1.45)
        g.teams[0][0].pos = (0, 0)
        self.assertAlmostEqual(g.tower_vs_wave(1, w), 1.45 * 0.7)
        g.t = 90
        self.assertEqual(g.tower_vs_wave(1, w), 1.45)


class Payments(unittest.TestCase):
    def test_pack_keeps_first_contact(self):
        g = create()
        h = g.all[0]
        w = Wave(10, 45, 0, 100, 200)
        w.hp_before = 100
        ledger = []
        g.settle_wave(0, w, (0, 0), [], ledger)
        self.assertEqual(len(ledger), 2)
        w.hp = -50
        g.settle_wave(0, w, (0, 0), [], ledger)
        self.assertEqual(sum(x[1].xp for x in ledger), 200)
        self.assertEqual([x[-1] for x in ledger], [False] * 3 + [True])
        for i, (_, unit, _, _, final) in enumerate(ledger):
            g.record_coverage(0, unit, [h] if not i else [], final)
        self.assertEqual(g.log["resolved_packs"], 1)
        self.assertEqual(g.log["empty_packs"], 0)
        self.assertEqual(g.log["unit_misses"], 3)

    def test_return_after_clearing(self):
        g = create()
        h = g.all[0]
        h.job = 0
        h.zone = "north"
        h.pos = g.camps[0].pos
        for a in g.all:
            a.hurt = False
        g.t = 40
        g.measure()
        h.job = -1
        g.measure()
        self.assertTrue(h.outing)
        h.zone = "lane"
        g.measure()
        self.assertFalse(h.outing)

    def test_late_helpers_excluded(self):
        g = create()
        killer, guard, absent = g.teams[0]
        victim = g.teams[1][0]
        g.protect(absent, killer)
        g.t = 10
        g.contact(guard, victim)
        g.t = 16
        g.takedown(killer, victim)
        self.assertEqual(absent.gold, 500)
        self.assertEqual(guard.gold, 651)

    def test_net_gpm_and_pack_accounting(self):
        g = create()
        r = g.run()
        s = extra([r])
        self.assertGreater(s["income"], s["net"])
        self.assertLessEqual(r["empty_packs"], r["resolved_packs"])
        self.assertGreaterEqual(r["unit_misses"], 4 * r["empty_packs"])

    def test_neutral_race_cannot_invent_hero_finisher(self):
        g = Races(CANDIDATE, ("balanced", "balanced"), DRAFTS[0], 201, False)
        w = Wave(100, 0, 0, 100, 240)
        w.hp_before = 100
        ledger = []
        g.settle_wave(0, w, (0, 0), [], ledger)
        self.assertTrue(all(not row[3] for row in ledger))

    def test_control_manifests(self):
        self.assertEqual(len(list(history())), 36)
        self.assertEqual(observations()["rings"]["other"], 100 * 7010 / 114844)
        variants, rows = panel("confirm")
        self.assertEqual(len(rows), 600)
        m = run_game(variants["candidate"], rows[0])
        self.assertEqual(m, run_game(variants["candidate"], rows[0]))
        self.assertFalse(m["guard_last_hit"])

    def test_factor_axes_and_interaction(self):
        from check_study import contrasts
        from crossover import definitions

        groups = {}
        for key, r, adaptive, eco in definitions():
            self.assertEqual(
                (r.layout == "fork", eco, adaptive), tuple(bit == "1" for bit in key)
            )
            wing = (
                10
                + 5 * int(key[0])
                + 7 * adaptive
                + 2 * eco
                + 4 * int(key[0]) * adaptive
            )
            groups[key] = [
                {
                    "lane": 100 - wing,
                    "north": wing,
                    "resolved_packs": 10,
                    "seconds": 120,
                }
            ]
        effects = {r["contrast"]: r["wing_pp"] for r in contrasts(groups)}
        self.assertEqual(effects["policy"], 9)
        self.assertEqual(effects["map × policy"], 4)
        self.assertEqual(effects["economy × policy"], 0)
        self.assertEqual(effects["map × economy × policy"], 0)

    def test_ordinary_control_does_not_capture_forge(self):
        from crossover import definitions, matchup
        from experiment import cases

        _key, r, adaptive, eco = next(v for v in definitions() if v[0] == "100")
        m = matchup(
            r, adaptive, eco, next(cases([("balanced", "balanced")], [1], [23]))
        )
        self.assertEqual(m["powered"], 0)
        self.assertNotIn("spring_heal", m)
