"""Short checks of the matched opening study, with no full-match panel runs."""

import unittest
from unittest.mock import patch

from allocation_study import guard_watch, one, switches
from experiment import cases
from long_check import outcome
from relay import build
from team_plan import Allocation


class AllocationStudyTests(unittest.TestCase):
    def setUp(self):
        self.spec = list(cases([("protect", "siege")], [2], [217]))[-1]

    def test_assignment_follows_swapped_style(self):
        for swap in (True, False):
            for arm, slot in (("new-left", 0), ("new-right", 1)):
                target = (slot ^ int(swap),)
                self.assertEqual(switches(arm, swap), (target, target))

    @patch("engine.LIMIT", 422)
    def test_passive_recording(self):
        spec = self.spec
        original = build(spec, life=825, screen=True, factory=Allocation)
        original.pricing = original.planning = (0, 1)
        original.policy = "sight"
        original.prepare_routes(spec[-1])
        stats = original.run()
        record = one(spec, "both", "garden", "sight", Allocation)
        for k, v in outcome(original, stats, "both", spec).items():
            self.assertEqual(record["metrics"][k], v)
        self.assertEqual(original.opening, record["opening"])
        self.assertEqual(record["counts"], stats["sites"])
        self.assertEqual(len(record["clears"]), sum(c.clears for c in original.camps))

    def test_guard_death_right_endpoint(self):
        game = build(self.spec, factory=Allocation)
        game.measure = lambda: None
        watch = guard_watch(game)
        h = next(h for h in game.teams[0] if h.heal)
        h.pos = game.board.nodes[game.front[0]]
        for enemy in game.teams[1][:2]:
            enemy.pos = h.pos
        game.t = 88
        game.measure()
        h.dead = 100
        game.t = 90
        game.measure()
        game.t = 92
        game.measure()
        self.assertEqual(watch[0], {"exposed": [88], "deaths": [88]})


if __name__ == "__main__":
    unittest.main()
