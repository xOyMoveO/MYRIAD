"""Reference cuts and counterfactuals for the Banks event clock."""

import unittest
from itertools import product
from statistics import mean

import banks_cadence as c


class Cadence(unittest.TestCase):
    def test_regular_and_trial_decks_use_separate_contracts(self):
        self.assertNotIn("meteor", c.EVENTS)
        self.assertCountEqual(
            c.LEGACY, ("north_supply", "south_supply", "north_patrol", "south_patrol")
        )
        self.assertCountEqual(
            c.STARFALL["draw"]["cards"],
            ("north_supply", "south_supply", "patrol", "meteor"),
        )
        self.assertCountEqual(c.ASSIGN["paired"], ("patrol", "meteor"))
        for key in ("clock", "supply", "patrol"):
            self.assertEqual(c.EVENTS[key], c.STARFALL[key])
        regular = c.summary("legacy", 1200 * c.TPS)
        self.assertEqual((regular["meteorS"], regular["markerS"]), (0, 25))

    def test_cards_and_banks(self):
        self.assertEqual(len(set(c.orders("legacy"))), 24)
        self.assertEqual(len(set(c.orders("free"))), 48)
        self.assertEqual(len(set(c.orders("by3"))), 36)
        for mode in ("free", "by3"):
            for cards in c.orders(mode):
                self.assertEqual(sum(k.startswith("north") for k in cards), 2)
                self.assertIn("north_supply", cards)
                self.assertIn("south_supply", cards)
            chances = [
                sum(o[i].endswith("meteor") for o in c.orders(mode)) for i in range(4)
            ]
            self.assertEqual(
                chances, [12, 12, 12, 12] if mode == "free" else [12, 12, 24, 0]
            )

    def test_tick_edges_and_terminal_cuts(self):
        impact = 365 * c.TPS
        self.assertEqual(c.summary("free", impact)["anyMeteor"], 0)
        first = c.summary("free", impact + 1)
        self.assertEqual(
            (first["anyMeteor"], first["anyComplete"], first["outlineS"]),
            (0.25, 0, 1.5),
        )
        self.assertAlmostEqual(first["meteorS"], 0.25 / c.TPS)
        self.assertEqual(c.summary("free", 370 * c.TPS)["goldCap"], 0)
        self.assertEqual(c.summary("free", 370 * c.TPS + 1)["goldCap"], 84)
        cut = c.summary("free", round(773.25 * c.TPS))
        self.assertEqual((cut["anyMeteor"], cut["anyComplete"]), (0.75, 0.75))
        self.assertEqual(cut["supplyS"], 0.5 * (14 + 14 + 8.25))

    def test_five_slots_and_one_possible_extra(self):
        for mode in c.MODES:
            r = c.summary(mode, 1200 * c.TPS)
            self.assertEqual(
                (r["waveCount"], r["noticeS"]), (30, 90 if mode == "extra" else 75)
            )
            self.assertEqual(
                (r["goldMean"], r["goldCap"], r["xpMean"], r["xpCap"]),
                (210, 252, 420, 504),
            )
        free = c.summary("free", 1200 * c.TPS)
        self.assertEqual(
            (free["outlineS"], free["meteorS"], free["markerS"]), (7.5, 10, 12.5)
        )
        self.assertEqual(c.summary("extra", 1200 * c.TPS)["meteorS"], 8)
        self.assertEqual(c.summary("by3", 900 * c.TPS)["goldMean"], 112)

    def test_spawns_are_not_simultaneous_forever(self):
        end = 1200 * c.TPS
        normal = c.clock_row(end, (275, 275, 500))
        self.assertEqual(
            (normal["gates"], normal["adults"], normal["starts"]), (18, 6, 22)
        )
        self.assertEqual(
            (normal["noticeS"], normal["multipleS"], normal["tripleS"]),
            (261.25, 35, 3.75),
        )
        slow = c.clock_row(end, (None, None, None))
        self.assertEqual(
            (slow["gates"], slow["adults"], slow["buffS"], slow["noticeS"]),
            (2, 1, 0, 155),
        )
        self.assertAlmostEqual(c.clock_row(end, (184, 367, 1200))["noticeS"], 357.65)

    def test_card_odds_and_overlaps_remain_separate(self):
        grid = product(c.GATE_LAGS, c.GATE_LAGS, c.CRAB_LAGS)
        first, extra, *later = list(c.overlaps(1200 * c.TPS, grid))
        self.assertEqual((extra["cases"], extra["effectVsAnyLive"]), (48, 46))
        self.assertEqual((first["free"], later[2]["free"]), (0.25, 0.25))
        self.assertEqual(later[2]["by3"], 0)
        self.assertAlmostEqual(
            mean(r["sameBankLive"] for r in [first, *later[:3]]), 132 / 384
        )


if __name__ == "__main__":
    unittest.main()
