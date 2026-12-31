"""Geometry and public information contracts for the two possible pass orders."""

import unittest
from itertools import pairwise
from math import dist, hypot

from access import geometry as initial_geometry
from banks_passes import CLOCK, PASSES, RULES, STATES, forecast, geometry, phase, rows


class MountainPasses(unittest.TestCase):
    def test_only_the_announcement_distinguishes_draws(self):
        self.assertEqual(CLOCK["draw"], {"north": 0.5, "south": 0.5})
        self.assertEqual(CLOCK["openTogether"], ["west", "east"])
        self.assertFalse(CLOCK["closeDuringMatch"])
        for first, second in (("north", "south"), ("south", "north")):
            for t in (0, 139.99):
                self.assertEqual(forecast(t, first), ("closed", None, None))
                self.assertEqual(forecast(t, first), forecast(t))
            for t in (140, 154.99):
                self.assertEqual(forecast(t, first), ("closed", first, 155))
            for t in (155, 419.99):
                self.assertEqual(forecast(t, first), (first, None, None))
            for t in (420, 434.99):
                self.assertEqual(forecast(t, first), (first, second, 435))
            self.assertEqual(forecast(435, first), ("both", None, None))
            self.assertEqual(phase(2100, first), "both")

    def test_no_road_or_retreat_disappears(self):
        original, _ = initial_geometry("both")
        for first in PASSES:
            before = original
            for t, count in ((140, 60), (155, 62), (420, 62), (435, 64)):
                board, spec = geometry(phase(t, first))
                self.assertEqual(len(board.nodes), 37)
                self.assertEqual(len(board.edges), count)
                self.assertEqual(spec["edges"], board.edges)
                self.assertEqual(before.nodes, board.nodes)
                self.assertTrue(set(before.edges) <= set(board.edges))
                for i, j in before.edges:
                    self.assertIn(i, dict(board.links[j]))
                    self.assertIn(j, dict(board.links[i]))
                for old, new in zip(before.cost, board.cost, strict=True):
                    self.assertTrue(
                        all(b <= a + 1e-8 for a, b in zip(old, new, strict=True))
                    )
                before = board
        self.assertEqual(len(initial_geometry("both")[0].edges), 60)

    def test_mirror_and_original_entry_costs(self):
        closed, spec = geometry("closed")
        for state in STATES:
            board, _ = geometry(state)
            flip = [board.nodes.index((-x, z)) for x, z in board.nodes]
            for i, opposite in enumerate(flip):
                for j, other in enumerate(flip):
                    self.assertAlmostEqual(
                        board.cost[i][j], board.cost[opposite][other]
                    )
            # No change in access from centre, the previous flank or the tower.
            for i in [spec["middle"], *spec["flank"], *spec["tower"]]:
                for j in (*spec["sites"], spec["crab"]):
                    self.assertAlmostEqual(board.cost[i][j], closed.cost[i][j])

    def test_straight_crossings_clear_the_tower_outside_the_lane(self):
        board, spec = geometry("both")
        for paths in PASSES.values():
            for side, (start, wall, end) in enumerate(paths):
                a, b = board.nodes.index(start), board.nodes.index(end)
                self.assertEqual(board.routes[a][b][1], (b,))
                self.assertAlmostEqual(board.cost[a][b], dist(start, end))
                # At the edge of the 14-block lane the tower-side shoulder of a
                # 6-block road is closest to the tower. The road then moves away.
                slope = (abs(start[0]) - abs(end[0])) / abs(end[1])
                axis = abs(start[0]) - slope * abs(wall[1])
                self.assertLess(abs(axis - abs(wall[0])), 1)
                edge = abs(start[0]) - 7 * slope + 3 * hypot(1, slope)
                tower_x = abs(board.nodes[spec["tower"][side]][0])
                self.assertGreater(
                    hypot(tower_x - edge, 7), RULES["structures"]["attackRange"]
                )

    def test_a_shortcut_for_the_nearby_player_not_the_whole_side(self):
        savings = {}
        for r in rows():
            points = r["points"]
            self.assertAlmostEqual(
                sum(dist(a, b) for a, b in pairwise(points)), r["blocks"]
            )
            if r["origin"] == "mouth":
                savings[r["state"], r["target"]] = r["savedBlocks"]
        self.assertAlmostEqual(savings["north", "north_junction"], 19.43, places=2)
        self.assertAlmostEqual(savings["north", "crab"], 12.29, places=2)
        self.assertAlmostEqual(savings["south", "south_hare"], 18.32, places=2)
        self.assertAlmostEqual(savings["south", "south"], 2.69, places=2)
        for state, target in (
            ("north", "south"),
            ("south", "crab"),
            ("both", "north"),
            ("both", "jade"),
        ):
            self.assertEqual(savings[state, target], 0)


if __name__ == "__main__":
    unittest.main()
