import json
import tempfile
import unittest
from collections import Counter
from math import dist
from pathlib import Path

from audit import load, summary
from choose import choose
from engine import Game
from experiment import DRAFTS, execute
from model import STEP, Hero, Wave, lane_margin, lane_money, wave
from terrain import Rules, terrain


def game(**settings):
    return Game(
        Rules(layout="braid", **settings), ("balanced", "balanced"), DRAFTS[0], 101
    )


def place(h, p):
    h.pos = p
    h.zone = "south"


class Space(unittest.TestCase):
    def test_routes(self):
        for layout in ("garden", "rings", "braid", "delta"):
            b = terrain(layout, False)
            for c in b.sites:
                self.assertNotEqual(b.zone(b.nodes[c.node]), "lane")
            for i in range(len(b.nodes)):
                for j in range(len(b.nodes)):
                    self.assertAlmostEqual(b.cost[i][j], b.cost[j][i])
                    self.assertGreaterEqual(
                        b.cost[i][j] + 1e-6, dist(b.nodes[i], b.nodes[j])
                    )
            for home in b.home:
                self.assertEqual(b.zone(b.nodes[home]), "base")

    def test_mirror_and_exit(self):
        for layout in ("braid", "delta"):
            b = terrain(layout, True, True)
            cut = terrain(layout, True, True, False)
            for c in b.sites:
                if c.side == -1:
                    self.assertAlmostEqual(*(b.cost[h][c.node] for h in b.home))
            self.assertGreater(
                cut.cost[cut.nearest(cut.length / 2)][cut.node(cut.crab)],
                b.cost[b.nearest(b.length / 2)][b.node(b.crab)],
            )

    def test_no_jump_on_turn(self):
        b = terrain("garden", False)
        h = Hero(0, 0, "guard", b)
        h.move(b, b.home[1], 7)
        self.assertAlmostEqual(h.distance(b, b.home[0]), 7)
        h.move(b, b.home[0], 3)
        self.assertAlmostEqual(h.distance(b, b.home[0]), 4)

    def test_zone_exclusivity(self):
        b = terrain("braid", False)
        for z, expected in ((15, "lane"), (16, "south"), (-32, "crab"), (-31, "north")):
            self.assertEqual(b.zone((0, z)), expected)


class RulesTest(unittest.TestCase):
    def test_pool(self):
        for k in (1, 2, 3):
            self.assertEqual(k * lane_money(k, True), 1)
            self.assertEqual(k * lane_money(k, False), k)
        self.assertEqual(lane_margin(2, True), 0)
        self.assertGreater(lane_margin(2, False), 0)

    def test_wave_payment_without_hero_finisher(self):
        g = game(pool=True)
        s = g.board.towers[0][0]
        # Within share range but out of attack range.
        for h in g.teams[0]:
            place(h, (-51, 22))
        g.waves[1].append(Wave(s, 1, 0, 100, 100))
        g.lane(Counter(), set())
        self.assertAlmostEqual(sum(h.xp for h in g.teams[0]), 80)
        self.assertAlmostEqual(sum(h.gold - 500 for h in g.teams[0]), 25)

    def test_pool_with_finisher(self):
        g = game(pool=True)
        for h in g.teams[0]:
            place(h, (0, 0))
        g.waves[1].append(Wave(g.board.length / 2, 1, 0, 100, 100))
        g.lane(Counter(), set())
        self.assertEqual(sum(h.xp for h in g.teams[0]), 180)
        self.assertEqual(sum(h.gold - 500 for h in g.teams[0]), 125)

    def test_waves_and_siege(self):
        g = game(forge=True)
        g.forge[0] = 2
        for t in range(0, 121, STEP):
            g.t = t
            g.towers_and_waves()
        self.assertEqual([w.empowered for w in g.waves[0]], [True, True, False])
        self.assertGreater(
            wave(0, 0, 1, 100, False, True).hp, wave(0, 0, 1, 100, False, False).hp
        )

    def test_incremental_damage_bounded_by_structure_hp(self):
        g = game(forge=True)
        s = g.board.towers[0][0]
        g.waves[1].append(Wave(s, 2000, 100, 0, 0, True))
        g.health[0] = 100
        g.lane(Counter(), set())
        self.assertEqual(g.log["forge_push"], 0)
        self.assertEqual(g.tier[0], 1)

    def test_fog(self):
        a, b = game(), game()
        a.t = b.t = 300
        for c in b.camps:
            if c.site.side == 1:
                c.ready = 999
        choose(a, 0)
        choose(b, 0)
        self.assertEqual([h.job for h in a.teams[0]], [h.job for h in b.teams[0]])
        c = b.camps[-1]
        b.watch[0] = 301
        self.assertTrue(b.ward_sees(0, b.ward_posts[0]))
        b.t = 301
        self.assertFalse(b.ward_sees(0, c.pos))

    def test_contest_and_reset(self):
        g = game()
        c = g.camps[0]
        g.t = 40
        c.tick(g.t)
        for s in (0, 1):
            h = g.teams[s][0]
            place(h, c.pos)
            h.job = 0
        g.fight()
        self.assertFalse(c.contest)
        g.jungle(Counter(), set())
        self.assertTrue(c.contest)
        c.challenge()
        self.assertEqual(c.fights, 1)
        c.clear(0, 40)
        c.tick(139)
        self.assertEqual(c.hp, 0)
        c.tick(140)
        self.assertFalse(c.contest)
        self.assertEqual(c.count, 2)

    def test_no_pay_for_passer_or_guard_farm(self):
        g = game(escort=0.55)
        c = g.camps[0]
        g.t = 50
        c.tick(50)
        c.hp = 1
        a, _, guard = g.teams[0]
        for h in (a, guard):
            place(h, c.pos)
            h.job = 0
        g.jungle(Counter(), {a})
        self.assertEqual(c.hp, 1)
        g.jungle(Counter(), set())
        self.assertEqual(guard.xp, 0)
        self.assertGreater(a.xp, 0)

    def test_recovery_counts_as_escort(self):
        g = game(escort=0.55)
        c = g.camps[0]
        g.t = 50
        c.tick(50)
        a, _, guard = g.teams[0]
        for h in (a, guard):
            place(h, c.pos)
            h.job = 0
        a.hp -= 100
        g.fight()
        c.hp = 1
        g.jungle(Counter(), set())
        self.assertAlmostEqual(guard.xp, 0.55 * c.mob.xp)

    def test_separate_hurt_and_action(self):
        g = game()
        g.t = 20
        for h in g.all:
            h.hurt = False
        h = g.all[0]
        h.hurt = True
        h.zone = "north"
        g.measure()
        self.assertEqual(g.log["north_hurt_only"], STEP)
        self.assertEqual(g.log["north_active"], 0)

    def test_crab_pays_once_and_buffs_allies(self):
        g = game()
        i = next(i for i, c in enumerate(g.camps) if c.site.kind == "crab")
        c = g.camps[i]
        h = g.teams[0][0]
        g.t = 240
        c.tick(240)
        c.hp = 1
        place(h, c.pos)
        h.job = i
        g.jungle(Counter(), set())
        self.assertEqual([a.gold for a in g.teams[0]], [864, 500, 500])
        self.assertEqual(g.crab, [330, 0])

    def test_access_cost(self):
        costs = []
        for layout in ("braid", "fork"):
            b = terrain(layout, True, True)
            spring = next(c for c in b.sites if c.kind == "spring")
            costs.append(b.cost[b.nearest(b.length / 2)][spring.node])
        self.assertAlmostEqual(costs[1], 30)
        self.assertGreater(costs[0], 75)

    def test_fights_unrelated_to_the_resource(self):
        g = game()
        c = g.camps[0]
        g.t = 40
        c.tick(40)
        for s in (0, 1):
            place(g.teams[s][0], c.pos)
        for _ in range(15):
            g.fight()
        self.assertFalse(c.contest)
        self.assertGreater(g.log["south_pvp"], 0)

    def test_relief_only_rewards_an_active_non_finisher(self):
        g = game(pool=True, relief=True)
        f, m, guard = g.teams[0]
        g.t = 100
        guard.contributed = 69
        m.contributed = 70
        v = Wave(0, 1, 0, 100, 100)
        g.relief(0, f, v)
        self.assertEqual((f.xp, m.xp, guard.xp), (0, 80, 0))
        g.relief(0, None, v)
        self.assertEqual(m.xp, 80)
        guard.active = True
        g.relief(0, f, v)
        self.assertEqual(guard.xp, 80)

    def test_full_pool_never_exceeds_original_trio(self):
        g = game(pool=True, relief=True)
        for h in g.teams[0]:
            place(h, (0, 0))
        g.waves[1].append(Wave(g.board.length / 2, 1, 0, 100, 100))
        g.lane(Counter(), set())
        self.assertEqual(sum(h.xp for h in g.teams[0]), 260)
        self.assertEqual(sum(h.gold - 500 for h in g.teams[0]), 150)

    def test_saturation_and_single_wave(self):
        g = game(forge=True, supply=3, siege_wave=2)
        h = g.all[0]
        g.t = 40
        for i, c in enumerate(g.camps):
            if c.site.kind not in ("forge", "jade"):
                continue
            c.tick(40)
            c.hp = 1
            h.job = i
            place(h, c.pos)
            g.jungle(Counter(), set())
        self.assertEqual(g.forge[0], 5)
        g.towers_and_waves()
        self.assertEqual(g.forge[0], 2)
        g.t = 80
        g.towers_and_waves()
        self.assertFalse(g.waves[0][-1].empowered)

    def test_retaliation_redirects_only_one_shot(self):
        g = game()
        hero = g.teams[1][0]
        place(hero, g.post[0])
        g.t = 100
        g.lock[0] = hero
        g.waves[1].append(Wave(g.board.towers[0][0], 300, 0, 0, 0))
        damage = Counter()
        g.lane(damage, set())
        self.assertGreater(damage[hero], 0)
        self.assertEqual(g.waves[1][0].hp, 300)
        place(hero, (0, 0))
        g.lane(Counter(), set())
        self.assertIsNone(g.lock[0])
        self.assertLess(g.waves[1][0].hp, 300)

    def test_relocation_does_not_mutate_cached_map(self):
        from placement import SELECTED, relocate

        def match():
            return Game(SELECTED, ("balanced", "balanced"), DRAFTS[0], 101)

        a, b = match(), match()
        locate = lambda g: {c.site.key: c.pos for c in g.camps}
        original = locate(a)
        relocate(a, "hare")
        self.assertEqual(locate(b), original)
        self.assertEqual(locate(a)["e_hare_2"], (30, -30))
        self.assertEqual(sum(v != original[k] for k, v in locate(a).items()), 2)

    def test_reference_and_opening(self):
        from report import horizon, reference

        measured = reference()
        self.assertEqual(measured["after"]["valid"], 5259)
        self.assertAlmostEqual(measured["after"]["other"], 9.58357, places=4)
        x = {"seconds": 700, "early_north": 4, "early_lane": 6, "late_lane": 100}
        y = {"seconds": 510, "early_lane": 99}
        sets = horizon({"a": [x, x], "b": [x, y]})
        complete = [r for r in sets if r["cohort"] == "complete"]
        self.assertEqual([r["cases"] for r in complete], [1, 1])
        self.assertEqual(complete[0]["other"], 40)

    def test_no_hidden_foe_bonus(self):
        a, b = game(), game()
        a.t = b.t = 300
        for e in b.teams[1]:
            e.pos = (0, 30)
        choose(a, 0)
        choose(b, 0)
        self.assertEqual([h.job for h in a.teams[0]], [h.job for h in b.teams[0]])

    def test_relocated_graph(self):
        from dataclasses import asdict

        from experiment import SELECTED
        from report import graph

        data = graph(asdict(SELECTED), "jade")
        points = {name: data["points"][idx] for name, _, idx in data["camps"]}
        self.assertEqual(points["w_jade"], (-55, -30))
        self.assertEqual(points["w_hare"], (-53, 30))


class Experiment(unittest.TestCase):
    def test_reproducible(self):
        self.assertEqual(game().run(), game().run())

    def test_accounting_and_fingerprint(self):
        with tempfile.TemporaryDirectory() as tmp:
            p = Path(tmp) / "trial"
            execute("smoke", p)
            for games in load(p).values():
                r = summary(games)
                self.assertAlmostEqual(
                    sum(r[k] for k in ("lane", "crab", "other")), 100
                )
                self.assertLessEqual(r["action"], r["other"])
            (p / "games.jsonl").write_text(json.dumps({}))
            with self.assertRaises(ValueError):
                load(p)


if __name__ == "__main__":
    unittest.main()
