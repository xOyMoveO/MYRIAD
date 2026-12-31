"""Test timing and classification without launching any full games."""

import unittest
from collections import Counter

from calibration_probe import Recovery, dwell, phases
from model import STEP, wave
from relay import build
from replication import history


def setup():
    g = build(next(history())[:-1], native=True, factory=Recovery)
    g.prepare_routes(False)
    g.wait = True
    h = g.teams[0][1]
    h.hp = 0.25 * h.maxhp
    return g, h


class RecoveryChecks(unittest.TestCase):
    def test_pulses_round_up_to_the_next_clock_step(self):
        self.assertEqual(
            [dwell(x) for x in (0.10, 0.25, 0.35, 0.85, 1)], [8, 6, 6, 0, 0]
        )

    def test_recall_cannot_depart_or_bid_while_recovering(self):
        g, h = setup()
        for t in range(0, 6, STEP):
            g.t = t
            g.towers_and_waves()
            g.move()
            self.assertEqual(
                (h.pos, h.job, h.zone), (g.board.nodes[h.home], -1, "base")
            )
            self.assertTrue(h.returning)
            self.assertFalse(h.dead)
        g.t = 6
        g.towers_and_waves()
        g.move()
        self.assertNotIn(h, g.release)
        self.assertNotEqual(h.pos, g.board.nodes[h.home])
        self.assertEqual((g.log["recalls"], g.log["wait_seconds"]), (1, 6))

    def test_walking_back_and_respawn_are_distinct(self):
        g, h = setup()
        h.move(g.board, g.board.lane[0], 2)
        h.last_hit = 0
        revived = g.teams[1][0]
        revived.dead = STEP
        g.t = STEP
        g.towers_and_waves()
        g.move()
        self.assertEqual((g.log["walks"], g.log["recalls"]), (1, 0))
        self.assertEqual(g.release, {h: g.t + STEP + 6})
        self.assertNotEqual(revived.pos, g.board.nodes[revived.home])
        self.assertEqual(revived.hp, revived.maxhp)

    def test_wave_occupying_the_tower_counts_once(self):
        g, h = setup()
        g.tier[1] = 1
        target = g.board.towers[1][1]
        g.post[1] = h.pos = g.board.point(target)
        for side in (0, 1):
            w = wave(50, side, 1, g.board.length, False, False)
            w.s = target
            w.issued = 50
            g.waves[side].append(w)
        h.hp = h.maxhp
        for t in (90, 92):
            g.t = t
            g.towers_and_waves()
            g.lane(Counter(), set())
        self.assertEqual(g.approaches, {(1, 50): 90})
        self.assertEqual((g.log["options"], g.log["spent"]), (2, 2))

    def test_no_second_transition_after_cutoff(self):
        self.assertEqual(
            phases(2100, 470, None), {"first": 470, "inner": 1630, "final": 0}
        )
        self.assertEqual(sum(phases(2100, 470, 1202).values()), 2100)
        with self.assertRaises(ValueError):
            phases(2100, 470, 450)


if __name__ == "__main__":
    unittest.main()
