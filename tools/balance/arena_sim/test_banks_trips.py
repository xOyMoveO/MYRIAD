"""Geometric invariants and event timing in the Banks route sheet."""

import unittest
from itertools import pairwise
from math import dist

from banks_passes import STATES, geometry
from banks_trips import BOARD, FIELD, aid, mirrored, next_wave, rows


class BanksTrips(unittest.TestCase):
    def test_wave_must_follow_kill(self):
        self.assertEqual(next_wave(114.999), 115)
        self.assertEqual(next_wave(115), 155)
        approaches = {
            r["dps"]: r
            for r in rows(1)
            if r["speed"] == 4.2 and r["target"] == "south" and r["origin"] == "notice"
        }
        self.assertAlmostEqual(approaches[60]["untilWave115"], 0.26839, places=5)
        self.assertEqual(approaches[60]["buffWave"], 115)
        self.assertEqual(approaches[45]["buffWave"], 155)

    def test_mirror_and_retreat_route(self):
        self.assertEqual(len(mirrored(rows)), 444)
        support = mirrored(aid)
        self.assertEqual(len(support), 6)
        for r in support:
            walk = sum(dist(a, b) for a, b in pairwise(r["points"]))
            self.assertAlmostEqual(walk, r["blocks"])
            self.assertAlmostEqual(walk / 5.4, r["secondsAt5.4"])
        self.assertEqual(support[-1]["points"], [(0, 38), (28, 31), (51, 0), (68, 0)])

    def test_open_passes_preserve_first_crab_and_aid_distances(self):
        for state in STATES:
            board, _ = geometry(state)
            for start in [FIELD["middle"], *FIELD["flank"], *FIELD["tower"]]:
                for end in [FIELD["crab"], *FIELD["sites"]]:
                    self.assertAlmostEqual(
                        BOARD.cost[start][end], board.cost[start][end]
                    )
            self.assertEqual(min(board.cost[FIELD["crab"]][n] for n in board.lane), 58)
        young = [r for r in rows(0) if r["target"] == "juvenile"]
        self.assertTrue(
            all(r["killAt"] < 240 and (r["gold"], r["xp"]) == (126, 301) for r in young)
        )

    def test_window_includes_return_and_spawn_wait(self):
        for r in rows(1):
            if r["origin"] == "fountain":
                self.assertIsNone(r["spare40"])
                self.assertAlmostEqual(r["wait"] + r["outBlocks"] / r["speed"], 20)
                if r["target"] == "opening2":
                    self.assertEqual((r["gold"], r["xp"]), (96, 404))
            else:
                self.assertAlmostEqual(r["backAt"] - r["start"] + r["spare40"], 40)
                if r["target"] == "crab":
                    self.assertLess(r["spare40"], 0)
            self.assertAlmostEqual(
                r["exitAt"] - r["start"] - r["directToExit"], r["detourToExit"]
            )


if __name__ == "__main__":
    unittest.main()
