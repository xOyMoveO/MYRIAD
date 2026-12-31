"""Checks on geometric opportunities only."""

import unittest
from collections import Counter
from itertools import product

from banks_encounters import (
    DPS,
    DUST,
    SPOTS,
    STYLES,
    TIMES,
    frames,
    intercept,
    observe,
    weighted,
)
from banks_impact import blocked


class Encounters(unittest.TestCase):
    def test_exceptions_agree_with_area_rules(self):
        for bank, pair in DUST["sites"].items():
            x, z = pair[0]
            for a, b, expected in (
                ((x - 5, z), (x + 5, z), True),
                ((x - 5, z + 4), (x + 5, z + 4), False),
                ((x - 4, z), (x + 4, z), False),
                ((x - 5, z), (x - 2, z), False),
            ):
                self.assertEqual(intercept(a, b, pair), expected)
                self.assertEqual(intercept(a, b, pair), blocked(bank, a, b, 0))

    def test_crossing_cutoff_and_union(self):
        pair = SPOTS["x10"]["north"]
        s, e = (0, "hunter"), (1, "guard")
        history = {
            -1: {s: (-15, -25)},
            0: {s: (-10, -25)},
            1: {s: (-5, -25)},
            159: {s: (-15, -25), e: (-5, -25), (0, "guard"): (-15, -25)},
            160: {s: (-15, -25), e: (-5, -25)},
        }
        counts = dict(observe(history, 0, "north", pair, {(159, s), (159, e)}))
        self.assertEqual(counts[8]["cross"], 1)
        self.assertEqual(counts[8]["maskedTicks"], 1)
        self.assertEqual(counts[8]["maskedBothReturningTicks"], 1)
        self.assertEqual(counts[12]["maskedTicks"], 2)

    def test_no_bookings_no_sightings(self):
        self.assertFalse(dict(observe({}, 365, "south", SPOTS["x10"]["south"]))[8])
        self.assertEqual(
            weighted(("jump", 1, "cover", 60, "scheduled"), Counter(n=6, patrol=4))[
                "oldPatrol"
            ],
            1,
        )

    def test_original_windows_with_held_jump(self):
        total = Counter()
        for style, dps in product(STYLES, DPS):
            returning, acting = set(), set()
            history = frames(style, dps, "jump", 1, "north", returning, acting)
            for t, bank in product(TIMES, SPOTS["x10"]):
                total.update(
                    dict(
                        observe(history, t, bank, SPOTS["x10"][bank], returning, acting)
                    )[8]
                )
                self.assertFalse(
                    dict(observe(history, t, bank, SPOTS["x18"][bank]))[8]["masked"]
                )
        self.assertEqual(
            (total["cross"], total["masked"], total["masked15Ticks"]), (6, 2, 8)
        )
        self.assertEqual(total["maskedTicks"], total["maskedBothReturningTicks"])
        self.assertEqual(total["maskedAtTask"], 0)
        self.assertEqual(total["patrol"], 30)


if __name__ == "__main__":
    unittest.main()
