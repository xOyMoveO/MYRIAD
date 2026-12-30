import unittest

from crossover import definitions
from model import MONSTERS
from transfer import Scouted, panel, setup


class Transfer(unittest.TestCase):
    def setUp(self):
        self.config = {c[0]: c for c in definitions()}
        self.case = panel()[1]["1"]

    def game(self, cell="111", variant="dispatch"):
        return setup(self.config[cell], variant, self.case, 0)

    def test_dispatch_preserves_neutral_markers_and_ordinary_control(self):
        control = self.game("101")
        normal = next(c for c in control.camps if c.site.key == "neutral_forge")
        self.assertIsInstance(normal, Scouted)
        self.assertEqual(normal.mob, MONSTERS["jade"])
        self.assertEqual(normal.site.side, -1)
        actual = next(c for c in self.game().camps if c.site.key == "neutral_forge")
        self.assertEqual((actual.mob.gold, actual.mob.xp), (115, 295))
        original = next(
            c
            for c in self.game(variant="vision").camps
            if c.site.key == "neutral_forge"
        )
        self.assertEqual((original.mob.gold, original.mob.xp), (154, 448))

    def test_unseen_kill_and_public_boss(self):
        g = self.game()
        for c in g.camps:
            if c.site.side >= 0:
                continue
            t = c.ready
            c.tick(t)
            c.observe(1, t, True)
            c.clear(0, t + 4)
            c.observe(1, t + 8, False)
            self.assertEqual(c.known[0], c.ready)
            self.assertEqual(c.known[1], c.ready if c.site.kind == "crab" else t)
            c.observe(1, t + 10, True)
            self.assertEqual(c.known[1], c.ready)

    def test_public_marker_requires_level_and_cover(self):
        g = self.game()
        g.t = 60
        c = next(c for c in g.camps if c.site.kind == "spring")
        guard, h, other = g.teams[0]

        def valid():
            return g.feasible(h, c, g.teams[0], [], 30, False, 0, 0, 0)

        g.front[0] = g.board.lane[5]
        for ally in [other, guard]:
            ally.node = ally.next = g.front[0]
            ally.pos = g.board.nodes[ally.node]
        self.assertFalse(valid())
        h.xp = 1035
        self.assertTrue(valid())
        guard.hp = other.hp = 0.3 * guard.maxhp
        self.assertFalse(valid())
        guard.xp = 1035
        self.assertFalse(g.feasible(guard, c, g.teams[0], [], 30, False, 0, 0, 0))

    def test_fog_does_not_change_garden(self):
        plain = self.game("000", "proxy").run()
        self.assertEqual(plain, self.game("000", "vision").run())


class Accounting(unittest.TestCase):
    def test_archive_risk(self):
        from field_windows import cases
        from window_study import controls

        recorded = cases()
        self.assertEqual(len(controls()[1]), 126)
        for cell, games, unpaid in [("0", 0, 3), ("1", 16, 146)]:
            sample = [
                r for r in recorded if r["panel"] == "control" and r["cell"][0] == cell
            ]
            self.assertEqual(sum(int(r["hostile"]) > 0 for r in sample), games)
            self.assertEqual(sum(int(r["uncredited"]) for r in sample), unpaid)
            self.assertTrue(
                all(
                    int(r["deaths"]) - int(r["kills"]) == int(r["uncredited"])
                    for r in sample
                )
            )

    def test_shortcut_changes_cost_not_sites_or_side(self):
        from calibrated import routes
        from entrances import shortcuts

        b = routes("garden", False, False, True)
        e = shortcuts(b)
        self.assertEqual((e.s, e.mid, e.home, e.sites), (b.s, b.mid, b.home, b.sites))
        self.assertEqual(len(e.edges), len(b.edges) + 10)
        for sign in [-1, 1]:
            a = b.nodes.index((-16 * sign, 14 * sign))
            c = b.nodes.index((25 * sign, 16 * sign))
            self.assertLess(e.cost[a][c], b.cost[a][c])
            self.assertEqual(e.cost[a][c], e.cost[c][a])

    def test_camp_generation_and_private_timer(self):
        from timed_camps import create

        game = create(list(definitions())[-1], "personal", panel()[1]["1"], 0)
        c = next(c for c in game.camps if c.site.kind == "crab")
        for expected in [2500, 3000, 3500]:
            c.tick(c.ready)
            self.assertEqual(c.hp, expected)
            c.clear(0, c.ready + 2)
            self.assertEqual(c.known[1], c.ready)
        s = next(c for c in game.camps if c.site.kind == "scout")
        for scale in (1, 1, 1, 1.25):
            s.tick(s.ready)
            self.assertEqual(s.hp, 395 * scale)
            s.clear(0, s.ready + 2)
            self.assertLess(s.known[1], s.ready)
        self.assertTrue(
            all(partner in game.camps for partner in game.partners.values())
        )

    def test_public_timer_changes_knowledge_only(self):
        from contest import setup as trial
        from experiment import PILOT, cases

        case = next(cases(PILOT, [0], [51]))
        hidden, announced = [trial(case, k) for k in ("101", "111")]
        for i in hidden.gates:
            a, b = hidden.camps[i], announced.camps[i]
            self.assertEqual(a.mob, b.mob)
            for c in (a, b):
                c.tick(c.ready)
                c.clear(0, c.ready + 5)
                c.observe(1, c.ready - 10, False)
            self.assertEqual(a.ready, b.ready)
            self.assertNotEqual(a.known[1], b.known[1])
            self.assertEqual(b.known[1], b.ready)

    def test_window_strikes_are_deduplicated(self):
        from field_windows import reduce_game

        events = [
            "pos,400,1,55,30,HOLD_MID_LANE,lane_pressure,-",
            "pos,410,2,55,30,HOLD_MID_LANE,lane_pressure,-",
            "pos,400,3,130,0,HOLD_MID_LANE,lane_pressure,-",
            "fight,401,1,5,55,30,58,31,2",
            "fight,416,1,5,55,30,58,31,3",
            "minion,1230,guardian,1,0,0,0",
        ]
        for side in ("east", "west"):
            for point in ("industry_scout_1", "industry_scout_2", "garden_jade_beast"):
                events.append(f"spawn,400,{side}_{point},-1,0")
        row = next(reduce_game({"durationSeconds": 900, "fieldTrace": events}, True))
        self.assertEqual(
            (row["valid"], row["hit"], row["cover"], row["unpaid"]), (1, 1, 1, 1)
        )
