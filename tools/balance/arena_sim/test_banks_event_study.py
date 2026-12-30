"""Counterexamples for mirror sites, exclusive deadlines and pulse-only scouting."""

import unittest
from itertools import pairwise, permutations
from math import dist

from banks_event_study import (
    CARDS,
    PATROL,
    SUPPLY,
    brushes,
    crossings,
    double_claims,
    lamps,
    patrols,
    reveals,
    snapshot,
    supplies,
    travel,
)
from banks_passes import geometry, phase


class PublicEvents(unittest.TestCase):
    def test_no_draw_until_revealed_and_no_hidden_suffix(self):
        self.assertEqual(list(reveals(349.99, self.fail)), [])
        seen = set()
        for ordering in permutations(CARDS):
            deck = iter(ordering)
            rows = list(reveals(950, lambda pool, deck=deck: next(deck)))
            self.assertEqual([r["start"] for r in rows], [365, 565, 765, 965])
            self.assertEqual([r["chance"] for r in rows], [1 / 4, 1 / 3, 1 / 2, 1])
            self.assertEqual(rows[-1]["remaining"], tuple(CARDS))
            # Replaying a shorter prefix cannot depend on any future draw.
            prefix = iter(ordering[:2])
            self.assertEqual(
                list(reveals(749, lambda pool, prefix=prefix: next(prefix))), rows[:2]
            )
            seen.add(tuple(r["card"] for r in rows))
        self.assertEqual(len(seen), 24)

    def test_intervention_exchange_and_delayed_departure(self):
        rows = list(supplies())
        self.assertEqual(
            {r["roads"] for r in rows},
            {phase(t, b) for b in ("north", "south") for t in (365, 565)},
        )
        pairs = {}
        for r in rows:
            key = tuple(
                r[k] for k in ("bank", "roads", "origin", "mode", "speed", "reaction")
            )
            if r["side"]:
                left = pairs.pop(key)
                for field in (
                    "ownBlocks",
                    "rivalBlocks",
                    "ownAt",
                    "rivalAt",
                    "swap",
                    "contest",
                ):
                    self.assertAlmostEqual(r[field], left[field])
            else:
                pairs[key] = r
            if r["origin"] == "flank" and r["reaction"] == 3:
                self.assertEqual((r["swap"], r["vsStaged"]), (1, 1))
            if r["mode"] == "jump" and r["reaction"] == 15:
                self.assertEqual(r["vsStaged"], 0)
            if r["origin"] == "tower" and r["speed"] == 4.2 and r["reaction"] == 3:
                self.assertEqual((r["swap"], r["contest"]), (1, 0))
        self.assertFalse(pairs)

    def test_prestaging_and_sprint_jump_do_not_guarantee_a_sweep(self):
        for item in double_claims():
            self.assertEqual(item["gap"], 32)
            self.assertFalse(item["rollingPossible"] or item["possible"])
            self.assertLessEqual(item["rollingSeconds"], item["seconds"])
        # A constant speed of eight ties the deadline and earns nothing on
        # the second disc. A faster burst could break the ordinary limit.
        channel = SUPPLY["channel"] * 2
        self.assertEqual(channel + travel(32, "walk", 8), SUPPLY["duration"])
        self.assertLess(channel + travel(32, "walk", 8.2), SUPPLY["duration"])

    def test_both_patrols_and_mirrored_brush(self):
        b, _ = geometry("closed")
        for bank, path in PATROL["east"].items():
            for p, q in pairwise(path):
                self.assertIn(
                    b.nodes.index(tuple(q)), dict(b.links[b.nodes.index(tuple(p))])
                )
            cells = list(brushes(bank))
            self.assertEqual(len(cells), 60)
            for pulse in PATROL["pulses"]:
                for _, (x, z) in cells:
                    self.assertEqual(
                        bool(snapshot(bank, pulse, (x, z))),
                        bool(snapshot(bank, pulse, (-x, z))),
                    )
        table = {(r["bank"], r["pulse"]): r for r in patrols()}
        self.assertEqual(
            [table[b, 0]["outerCells"] for b in ("north", "south")], [30, 24]
        )
        self.assertEqual(
            [table[b, 15]["innerCells"] for b in ("north", "south")], [30, 30]
        )
        self.assertAlmostEqual(table["south", 5]["x"], 38.00699, places=5)

    def test_a_pulse_is_not_a_tracking_marker(self):
        pos = [0, -30]
        self.assertEqual(*lamps("north", 20))
        marker = snapshot("north", 20, pos)
        pos[0] = 8
        self.assertEqual(marker, ((0, -30), 22))
        for flag in PATROL["exclude"]:
            self.assertIsNone(snapshot("north", 20, pos, [flag]))
        self.assertIsNone(snapshot("north", 19.99, pos))

    def test_opposite_movement_crosses_the_beam_between_pulses(self):
        for bank in PATROL["east"]:
            rows = [r for r in crossings() if r["bank"] == bank]
            self.assertEqual(sum(r["detected"] for r in rows), 0)
            a, b = rows[:2]
            self.assertLess(a["x"], lamps(bank, 0)[1][0])
            self.assertGreater(b["x"], lamps(bank, 5)[1][0])
            self.assertLessEqual(dist((a["x"], a["z"]), (b["x"], b["z"])), 5 * 4.2)
