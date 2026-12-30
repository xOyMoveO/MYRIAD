"""The public objective probe observes orders but cannot steer them."""

import unittest

from counterplay import Probe, finish_steps, summary
from experiment import cases
from long_check import STYLES
from pace_test import Engagement
from relay import build


def game(factory=Probe):
    spec = next(cases(STYLES, range(4), (82339,)))
    g = build(spec, life=825, screen=True, factory=factory)
    g.policy = "sight"
    g.prepare_routes(False)
    return g


class PublicRaces(unittest.TestCase):
    def test_continuous_sight_required(self):
        g = game()
        h, ally, _ = g.teams[0]
        i = g.gates[0]
        c = g.camps[i]
        g.t = 300
        c.tick(g.t)
        g.previous[h.side, i] = 525
        c.hp = 150
        h.job = i
        before = vars(h).copy()
        g.decisions.outcome(h, i)
        self.assertIsNone(g.orders[-1]["visibleHp"])
        self.assertFalse(g.orders[-1]["late"])
        ally.pos = c.pos
        g.decisions.outcome(h, i)
        self.assertTrue(g.orders[-1]["late"])
        self.assertTrue(g.orders[-1]["repeat"])
        self.assertEqual(g.orders[-1]["ally16"], 1)
        self.assertEqual(vars(h), before)
        self.assertIsNone(finish_steps(None, 150))
        self.assertIsNone(finish_steps(150, 150))
        self.assertIsNone(finish_steps(150, 525))
        self.assertEqual(finish_steps(525, 150), 1)

    def test_same_step_arrival_precedes_closure(self):
        g = game()
        h = g.teams[0][0]
        h.job = i = g.gates[0]
        g.withdrawn = set()
        g.winners = {i: 1}
        g.decisions.outcome(h, i)
        row = g.orders[-1]
        self.assertFalse(g.follow_order(h, row))
        self.assertEqual(row["result"], "lost")
        h.pos = g.camps[i].pos
        self.assertFalse(g.follow_order(h, row))
        self.assertEqual(row["result"], "arrived")
        for field, result in (("returning", "recall"), ("dead", "dead")):
            setattr(h, field, True)
            self.assertEqual(g.stop(h, row), result)
            setattr(h, field, False)

    def test_post_loss_travel_excludes_pauses_contact_and_in_range(self):
        g = game()
        h = g.teams[0][0]
        i = h.job = g.gates[0]
        g.t = 300
        g.threats = g.withdrawn = set()
        row = {
            "target": i,
            "t": 298,
            "heldSteps": 0,
            "travelSteps": 0,
            "combatSteps": 0,
            "inRange": 0,
        }
        g.decisions.before = {h: (i, h.pos)}
        g.follow_expiry(h, row)
        h.pos = g.camps[i].pos
        g.duel_at[h] = g.t
        g.follow_expiry(h, row)
        g.decisions.before[h] = (i, h.pos)
        h.pos = (h.pos[0] + 1, h.pos[1])
        g.follow_expiry(h, row)
        self.assertEqual(row["heldSteps"], 3)
        self.assertEqual(row["travelSteps"], 1)
        self.assertEqual(summary([], [row], 1)["quietTravelSeconds"], 0)

    def test_stage_four_outcomes_and_observations_unchanged(self):
        base, probe = game(Engagement), game()
        self.assertEqual(base.run(), probe.run())
        self.assertEqual(base.metrics, probe.metrics)
        self.assertEqual(base.claims, probe.claims)
        self.assertEqual(base.return_gap, probe.return_gap)
        self.assertEqual(
            list(base.decisions.report(base.t)), list(probe.decisions.report(probe.t))
        )
        self.assertTrue(probe.orders)
        self.assertTrue(probe.clears["crab"])


if __name__ == "__main__":
    unittest.main()
