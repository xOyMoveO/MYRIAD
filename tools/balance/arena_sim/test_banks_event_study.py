"""Counterexamples for mirror sites, exclusive deadlines and pulse-only scouting."""

import json
import unittest
from itertools import pairwise, permutations
from math import dist, prod

from banks_event_study import (
    CARDS,
    PATROL,
    SUPPLY,
    brushes,
    clock_rows,
    crossings,
    double_claims,
    lamps,
    patrols,
    reveals,
    snapshot,
    standard_rows,
    supplies,
    travel,
)
from banks_passes import geometry, phase


class PublicEvents(unittest.TestCase):
    def test_legacy_stream_is_reproducible_and_timing_matches(self):
        rows = list(standard_rows(1200, 29417))
        self.assertEqual(
            [r["card"] for r in rows],
            [
                "north_supply",
                "north_patrol",
                "south_supply",
                "south_patrol",
                "north_supply",
            ],
        )
        self.assertEqual(
            rows[3]["remaining"],
            ("north_supply", "south_supply", "north_patrol", "south_patrol"),
        )
        self.assertEqual(list(standard_rows(749.99, 29417)), rows[:2])
        for standard, alternate in zip(rows, clock_rows(1200, 29417), strict=True):
            for key in ("start", "reveal", "chance"):
                self.assertEqual(standard[key], alternate[key])

    def test_no_draw_until_revealed_and_no_hidden_suffix(self):
        self.assertEqual(list(reveals(349.99, self.fail, self.fail)), [])
        seen = set()
        for ordering in permutations(CARDS):
            for bank in ("north", "south"):

                def replay(n, order=ordering, bank=bank):
                    picks = iter(order[:n])
                    paired = any(c in ("patrol", "meteor") for c in order[:n])
                    shores = iter([bank] if paired else [])

                    def allocate(pool):
                        self.assertEqual(pool, ("north", "south"))
                        return next(shores)

                    return list(
                        reveals(349.99 + n * 200, lambda _: next(picks), allocate)
                    )

                rows = replay(4)
                self.assertEqual([r["start"] for r in rows], [365, 565, 765, 965])
                self.assertEqual([r["chance"] for r in rows], [1 / 4, 1 / 3, 1 / 2, 1])
                self.assertAlmostEqual(prod(r["jointChance"] for r in rows), 1 / 48)
                self.assertEqual(rows[-1]["remaining"], tuple(CARDS))
                self.assertEqual(rows[-1]["assigned"], {})
                self.assertCountEqual([r["bank"] for r in rows], ["north", "south"] * 2)
                picked = [r for r in rows if r["card"] in ("patrol", "meteor")]
                self.assertEqual([r["bankChance"] for r in picked], [0.5, 1])
                self.assertEqual(picked[0]["bank"], bank)
                self.assertNotEqual(picked[0]["bank"], picked[1]["bank"])
                for i, row in enumerate(rows):
                    self.assertEqual(replay(i), rows[:i])
                    if i < 3:
                        self.assertEqual(
                            row["remaining"],
                            tuple(c for c in CARDS if c not in ordering[: i + 1]),
                        )
                        known = (
                            {r["card"]: r["bank"] for r in picked}
                            if picked[0]["reveal"] <= row["reveal"]
                            else {}
                        )
                        self.assertEqual(row["assigned"], known)
                seen.add(tuple((r["card"], r["bank"]) for r in rows))
        self.assertEqual(len(seen), 48)

    def test_published_example_does_not_include_the_rng(self):
        rows = list(clock_rows(1200, 29417))
        self.assertEqual(
            [(r["card"], r["bank"]) for r in rows],
            [
                ("south_supply", "south"),
                ("patrol", "north"),
                ("north_supply", "north"),
                ("meteor", "south"),
                ("meteor", "south"),
            ],
        )
        self.assertEqual([r["jointChance"] for r in rows], [0.25, 1 / 6, 0.5, 1, 0.125])
        self.assertEqual(json.loads(rows[0]["assigned"]), {})
        self.assertEqual(
            json.loads(rows[1]["assigned"]), {"patrol": "north", "meteor": "south"}
        )
        self.assertEqual(json.loads(rows[3]["remaining"]), CARDS)
        self.assertEqual(json.loads(rows[3]["assigned"]), {})
        self.assertFalse(any("seed" in k or "private" in k for k in rows[0]))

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
