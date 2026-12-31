"""Timing and ledger invariants for Banks' movement sensitivity."""

import unittest
from itertools import pairwise, product

import banks_budget as budget
from banks_movement import travel_time
from banks_sprint import (
    DPS,
    FIELD,
    STARTS,
    Ledger,
    aid,
    legs,
    routes,
    scenario,
    shortcuts,
)
from banks_trips import mirrored


class BanksSprint(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.rows = [r for r in mirrored(routes) if not r["side"]]

    def trip(self, target, origin, mode="jump", departure=0, dps=60):
        return next(
            r
            for r in self.rows
            if (r["target"], r["origin"], r["mode"], r["departure"], r["dps"])
            == (target, origin, mode, departure, dps)
        )

    def test_starts_and_landings_are_not_full_speed(self):
        self.assertTrue(mirrored(aid))
        for kind, out, round_trip in (
            ("north", 4.45, 22.65),
            ("south", 5.55, 24.85),
            ("crab", 8.4, 58.46666667),
        ):
            r = self.trip(kind, "middle")
            self.assertAlmostEqual(r["outSeconds"], out)
            self.assertAlmostEqual(r["elapsedReturn"], round_trip)
            self.assertLess(r["steadySeconds"], out)
            self.assertGreaterEqual(r["landingSeconds"], out)
        self.assertEqual(self.trip("south", "middle")["landingSeconds"], 6)

    def test_fountain_boost_changes_arrival_but_not_scout_spawn(self):
        normal = self.trip("opening2", "fountain")
        boosted = self.trip("opening2", "fountain", departure=1)
        auto = self.trip("opening2", "fountain", "auto", 1)
        self.assertEqual(
            [r["outSeconds"] for r in (normal, boosted, auto)], [9.8, 8.05, 5.45]
        )
        for r in (boosted, auto):
            self.assertAlmostEqual(r["outSeconds"] + r["wait"], 20)
            self.assertAlmostEqual(r["killAt"], normal["killAt"])
            self.assertAlmostEqual(r["midAt"], normal["midAt"])

    def test_south_spawn_and_strict_wave_deadline(self):
        r = self.trip("south", "notice")
        self.assertEqual(
            (r["start"], r["outSeconds"], r["landingSeconds"]), (90, 6.7, 7.2)
        )
        self.assertAlmostEqual(r["killAt"], 113.75)
        self.assertEqual(r["buffWave"], 115)
        self.assertEqual(self.trip("south", "flank")["buffWave"], 155)
        self.assertEqual(self.trip("south", "notice", dps=45)["buffWave"], 155)
        self.assertEqual(self.trip("south", "flank", dps=90)["buffWave"], 155)

    def test_routes_and_mountain_savings(self):
        for row in shortcuts():
            if row["origin"] == "middle" and row["target"] in (
                "north",
                "south",
                "crab",
            ):
                self.assertEqual(row["savedSeconds"], 0)
            if (
                row["state"] == "both"
                and row["mode"] == "jump"
                and row["origin"] == "mouth"
            ) and row["target"] in ("north_junction", "south_hare"):
                self.assertAlmostEqual(
                    row["savedSeconds"],
                    2.75 if row["target"] == "north_junction" else 2.55,
                )

    def test_no_restart_at_internal_nodes_and_no_negative_segments(self):
        a = FIELD["bases"][0]
        for b, (mode, boost) in product([FIELD["middle"], *FIELD["sites"]], STARTS):
            parts = legs("closed", a, b, mode, boost)
            self.assertTrue(all(p[0] <= p[1] for p in parts))
            self.assertTrue(all(p[1] == q[0] for p, q in pairwise(parts)))
            distance = budget.ROADS("closed").cost[a][b]
            self.assertEqual(parts[-1][1], travel_time(distance, mode, departure=boost))

    def test_paired_ledgers_conserve_time_and_do_not_change_reference(self):
        self.assertIsNot(Ledger, budget.Ledger)
        for style, first, dps, flex in product(
            budget.STYLES, ("north", "south"), DPS, (0, 1)
        ):
            r, seats = scenario("current", style, first, dps, flex, "jump", 1)
            self.assertEqual(len(seats), 6)
            self.assertAlmostEqual(r["valid"] + r["base"], 6 * budget.END)
            self.assertAlmostEqual(r["lane"] + r["other"] + r["crab"], 100)
            self.assertAlmostEqual(r["lane"] + r["other18"] + r["crab18"], 100)
            self.assertLessEqual(r["ordinaryClears"], r["ordinarySpawns"])
        old, _ = budget.Ledger("north", "cover", 60).run("current", True)
        self.assertEqual((old["ordinaryClears"], old["ordinarySpawns"]), (38, 48))


if __name__ == "__main__":
    unittest.main()
