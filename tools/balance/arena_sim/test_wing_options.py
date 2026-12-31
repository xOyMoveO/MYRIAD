import unittest

from wing_options import (
    DESIGNS,
    layout,
    options,
    overlaps,
    paths,
    road_points,
    summarize,
)


class WingOptions(unittest.TestCase):
    def test_elbows_changes_one_road_and_preserves_cached_sides(self):
        base, old = layout("sides")
        edge = (old["middle"], old["sites"][0])
        board, new = layout("elbows")
        self.assertEqual(set(new["edges"]), set(old["edges"]) - {edge})
        self.assertEqual(new["nodes"], old["nodes"])
        i, j = edge
        self.assertGreater(board.cost[i][j], base.cost[i][j])
        self.assertAlmostEqual(board.cost[i][j], board.cost[j][i])
        self.assertEqual(layout("sides")[0].cost[i][j], 30)

    def test_straight_bridges_have_a_closed_form(self):
        board, spec = layout("both")
        cost, zones = road_points(board, spec)
        ranged = paths(cost, spec, zones)
        point = paths(cost, spec, [zones[0], [spec["sites"][0]], [spec["sites"][1]]])
        # Straight approaches 30 and 38. The north 10-block firing area
        # overlaps a 24-block payout while the south still costs four blocks.
        self.assertAlmostEqual(point["sweep"], 136)
        self.assertAlmostEqual(point["share"], 6 + 68 + 14)
        self.assertAlmostEqual(ranged["sweep"], 20 + 48 + 28)
        self.assertAlmostEqual(ranged["share"], 0 + 48 + 4)
        self.assertAlmostEqual(ranged["pair"], 20 + 48)
        self.assertEqual(len(board.nodes), len(spec["nodes"]))
        for i, row in enumerate(board.cost):
            for j, d in enumerate(row):
                self.assertAlmostEqual(cost[i][j], d)

    def test_independent_reach_cannot_substitute_for_back_to_back_actions(self):
        summary = summarize(list(options(*layout("both"), 825)))
        self.assertEqual((summary["n"], summary["routes"]), (12, 48))
        self.assertEqual(summary["rangeSweep40"], 1 / 6)
        self.assertEqual(summary["rangeShare40"], 4 / 6)
        self.assertEqual(summary["rangeBothReach"], 11 / 12)
        self.assertEqual(summary["rangeBothAction"], 9 / 12)
        self.assertEqual(summary["rangePairReach"], 3 / 12)
        self.assertEqual(summary["rangePairAction"], 1 / 12)

    def test_staging_buys_a_rendezvous_but_not_a_guaranteed_exit(self):
        row = next(
            r
            for r in options(*layout("both"), 825)
            if (r["team"], r["first"], r["dps"], r["speed"], r["notice"])
            == (0, "north", 60, 5.4, 1.5)
        )
        self.assertGreater(row["stageCoverS"], 0)
        self.assertLess(row["rotateCoverS"], 0)
        self.assertLess(row["stageExitS"], 0)
        self.assertAlmostEqual(row["stageCoverS"] - row["rotateCoverS"], row["setupS"])
        # Breaking costs the first target. Point contact loses the race
        # but firing from the near edges allows one full attack interval.
        self.assertAlmostEqual(row["stageBreakCost"], 1 - 3 / 13.75)
        self.assertGreater(row["stageBreakClaimS"], 0)
        self.assertAlmostEqual(row["stageBreakActionS"], 13.75 - 1.5 - 48 / 5.4 - 2)

    def test_occupying_a_firing_point_may_lose_the_moving_share(self):
        rows = {(r["wing"], r["offset"]): r for r in overlaps(*layout("both"))}
        self.assertAlmostEqual(rows["north", 0]["staticRoad"], 4)
        self.assertAlmostEqual(
            rows["north", 0]["movingRoad"], (24**2 - 5.6**2) ** 0.5 - 20
        )
        self.assertGreater(rows["north", 8]["staticRoad"], 0)
        self.assertEqual(rows["north", 8]["movingRoad"], 0)
        self.assertTrue(
            all(rows[w, x]["staticRoad"] == 0 for w, x in rows if w == "south")
        )
        self.assertGreater(rows["north", 16]["spareS"], 0)
        self.assertLess(rows["north", 20]["spareS"], 0)

    def test_bounds_and_reflections(self):
        for name in DESIGNS:
            board, spec = layout(name)
            for hp in (550, 825):
                rows = list(options(board, spec, hp))
                for r in rows:
                    self.assertLessEqual(r["rangeShareS"], r["rangeSweepS"] + 1e-8)
                    self.assertLessEqual(r["rangeShareS"], r["shareS"] + 1e-8)
                    self.assertLessEqual(r["rangePairAction"], r["rangePairReach"])
                    self.assertLessEqual(r["rangePairAction"], r["rangeBothAction"])
                    self.assertLessEqual(r["stageBreakExitS"], r["stageExitS"] + 1e-8)
                if name != "garden":
                    for left, right in zip(rows[0::4], rows[2::4], strict=True):
                        for key in ("stageExitS", "rotateCoverS", "flankReach"):
                            self.assertAlmostEqual(left[key], right[key], msg=name)


if __name__ == "__main__":
    unittest.main()
