"""Checks for the itinerary ledger only. No AI or server runs."""

import unittest
from collections import defaultdict
from itertools import pairwise, product

from banks_budget import DPS, END, FIELD, STYLES, Ledger, partition


class BanksBudget(unittest.TestCase):
    def test_exact_crab_rings_on_central_approach(self):
        centre, spring, crab = FIELD["middle"], FIELD["sites"][0], FIELD["crab"]
        lengths = defaultdict(float)
        for i, j, width in ((centre, spring, 30), (spring, crab, 28)):
            for a, b, zone, inner in partition(i, j):
                lengths[zone] += (b - a) * width
                if inner:
                    lengths["inner"] += (b - a) * width
        for zone, distance in (
            ("lane", 15),
            ("other", 17),
            ("crab", 26),
            ("inner", 18),
        ):
            self.assertAlmostEqual(lengths[zone], distance)
        self.assertEqual(partition(spring, spring), [(0, 1, "other", False)])

    def test_one_clock_per_seat_both_windows(self):
        for clock, first, style, dps, flex in product(
            ("current", "legacy"), ("north", "south"), STYLES, DPS, (False, True)
        ):
            ledger = Ledger(first, style, dps)
            r, seats = ledger.run(clock, flex)
            self.assertEqual(len(seats), 6)
            self.assertAlmostEqual(r["valid"] + r["base"], 6 * END)
            self.assertAlmostEqual(r["lane"] + r["crab"] + r["other"], 100)
            self.assertAlmostEqual(r["lane"] + r["crab18"] + r["other18"], 100)
            self.assertLessEqual(r["crab18"], r["crab"])
            self.assertLessEqual(r["ordinaryClears"], r["ordinarySpawns"])
            self.assertTrue(all(t <= END for _, _, t in ledger.receipts))
            for seat in seats:
                self.assertAlmostEqual(
                    sum(seat[k] for k in ("lane", "crab", "other", "base", "idle")), END
                )
                ordered = sorted(
                    ledger.slots[seat["side"], seat["role"]], key=lambda a: a.start
                )
                self.assertTrue(all(a.t <= b.start for a, b in pairwise(ordered)))
            for item in ledger.log:
                booked = item["status"] in ("booked", "cut")
                expected = min(END, item["returnAt"]) - item["start"] if booked else 0
                self.assertAlmostEqual(
                    sum(item[k] for k in ("base", "lane", "crab", "other")), expected
                )
                self.assertAlmostEqual(
                    sum(item[k] for k in ("walk", "work", "contact", "wait")), expected
                )
            for line in ledger.options:
                if line["nodes"]:
                    self.assertGreater(line["routeRate"], line["laneRate"])
                    self.assertLessEqual(line["backAt"], line["deadline"])

    def test_scheduled_outings_survive_local_replanning(self):
        main, flex = Ledger("north", "cover", 60), Ledger("north", "cover", 60)
        old, _ = main.run("current")
        new, _ = flex.run("current", True)
        self.assertEqual(main.windows, flex.windows)
        self.assertEqual(old["crabSeconds"], new["crabSeconds"])
        self.assertEqual((old["ordinaryClears"], old["ordinarySpawns"]), (18, 28))
        self.assertEqual((new["ordinaryClears"], new["ordinarySpawns"]), (38, 48))
        self.assertEqual((new["single"], new["pair"], new["chain"]), (8, 5, 4))
        self.assertAlmostEqual(new["valid"], 5369.57672, places=5)
        self.assertAlmostEqual(new["laneExcess"], 123.57608, places=5)

    def test_only_complete_boss_clears_advance_the_count(self):
        sample = Ledger("north", "trade", 60)
        report, _ = sample.run("current")
        self.assertEqual((report["bossSpawns"], report["bossClears"]), (5, 4))
        self.assertGreater(sample.windows[-1][-1], END)
        self.assertTrue(any(e["status"] == "late" for e in sample.log))
