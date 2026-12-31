"""Reproducible horizontal rays, reachable examples and timing counterexamples."""

import json
import unittest
from itertools import pairwise, product
from math import dist, hypot

from banks import footprints
from banks_impact import (
    CANDIDATES,
    JUMP_SPEED,
    M,
    arrivals,
    blocked,
    escapes,
    ray,
    replies,
    retreats,
    routes,
    views,
)
from terrain import along, segment


class Meteor(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.paths = list(routes())

    def test_contact_boundaries_and_original_visibility(self):
        for bank, side in product(M["sites"], (0, 1)):
            a, b = ray(bank, side, -6), ray(bank, side, 6)
            self.assertAlmostEqual(dist(a, b), 12)
            for t in (-15, -6, -0.05, 8):
                self.assertFalse(blocked(bank, a, b, t))
            self.assertTrue(blocked(bank, a, b, 0))
            self.assertTrue(blocked(bank, b, a, 7.95, "lock"))
            self.assertFalse(blocked(bank, ray(bank, side, -4), ray(bank, side, 4), 0))
            self.assertFalse(blocked(bank, a, ray(bank, side, -3), 0))
            self.assertTrue(blocked(bank, a, ray(bank, side, -2.99), 0))
            self.assertTrue(
                blocked(
                    bank, ray(bank, side, -3.99, -1.6), ray(bank, side, -3.99, 1.6), 0
                )
            )
        for row in views():
            a, b = (
                (round(row[k + "x"], 5), round(row[k + "z"], 5)) for k in ("a", "b")
            )
            self.assertEqual(
                row["blocked"], blocked(row["bank"], a, b, 0, row["action"])
            )
            # A teammate who is already on the target's side sees it. That
            # does not restore a shooter's lock across the cloud.
            self.assertEqual(
                bool(row["blocked"]), row["case"] in ("through", "shooter", "one_in")
            )
            if row["case"] in ("wall", "brush", "invisible"):
                self.assertFalse(row["allowed"])
            if row["case"] in (
                "spotter",
                "ally",
                "heal",
                "blind",
                "projectile",
                "channel",
                "tower",
                "camp",
                "minion",
            ):
                self.assertTrue(row["allowed"])

    def assert_clear(self, a, b):
        # A separating axis for each rectangular brush/cover footprint.
        for kind, x, z, w, d in footprints():
            if kind in ("brush", "cover"):
                self.assertTrue(
                    any(
                        max(p[i] for p in (a, b)) < c - half
                        or min(p[i] for p in (a, b)) > c + half
                        for i, c, half in ((0, x, w / 2), (1, z, d / 2))
                    )
                )

    def test_players_can_reproduce_the_rays_without_entering_brush(self):
        for bank, side in product(M["sites"], (0, 1)):
            start = (0, -30 if bank == "north" else 31)
            end = (15 if side else -15, -21 if bank == "north" else 21)
            a, b = ray(bank, side, -6), ray(bank, side, 6)
            self.assertLess(max(segment(p, start, end) for p in (a, b)), 0.86)
            self.assert_clear(a, b)
            center = M["sites"][bank][side]
            self.assertGreater(abs(center[0]) - M["radius"], 4)
            gate = (0, -30 if bank == "north" else 38)
            self.assertGreater(dist(center, gate), M["radius"] + 7)
            for kind, x, z, w, d in footprints():
                if kind == "brush":
                    self.assertGreater(
                        hypot(
                            max(0, abs(center[0] - x) - w / 2),
                            max(0, abs(center[1] - z) - d / 2),
                        ),
                        M["radius"],
                    )
        self.assertLess(dist(CANDIDATES["inner9"]["north"][1], (0, -30)), 11)

    def test_optional_bypass_is_mirrored_and_clear(self):
        pairs = {}
        for row in self.paths:
            sites = CANDIDATES[row["candidate"]][row["bank"]]
            bypass = json.loads(row["bypassPoints"])
            for a, b in pairwise(bypass):
                self.assertTrue(
                    all(segment(p, a, b) >= M["radius"] - 1e-8 for p in sites)
                )
            key = tuple(
                row[k] for k in ("candidate", "bank", "roads", "origin", "target")
            )
            if row["side"] == 0:
                pairs[key] = row
            else:
                other = pairs.pop(key)
                for k in ("blocks", "insideBlocks", "bypassBlocks"):
                    self.assertAlmostEqual(row[k], other[k])
            if row["candidate"] == "inner10" and row["origin"] in ("middle", "tower"):
                self.assertEqual(row["insideBlocks"], 0)
            if row["origin"] == "flank" and row["target"] == "gate":
                self.assertEqual(
                    row["insideBlocks"] > 0, row["candidate"] in ("inner10", "inner9")
                )
        self.assertFalse(pairs)

    def test_timing_not_merely_route_overlap(self):
        samples = {(r["bank"], r["speed"], r["cue"]): r for r in arrivals(self.paths)}
        self.assertEqual(samples["north", 4.2, -15]["overlap"], 0)
        self.assertAlmostEqual(samples["north", 4.2, -6]["overlap"], 1.85)
        self.assertEqual(samples["north", 2.1, 0]["overlap"], 0)
        close = {(r["speed"], r["arrival"], r["reaction"]): r for r in replies()}
        self.assertEqual(close[JUMP_SPEED, 5, 1.5]["savedSeconds"], 0)
        self.assertAlmostEqual(close[4.2, 0, 0.5]["closeAt"], 2.65)

    def test_retreat_and_counter_rush(self):
        for turn in ((15, -21), (0, 0)):
            self.assert_clear((-4, -30), along((0, -30), turn, 16))
        samples = {
            (r["route"], r["runner"], r["pursuer"], r["start"]): r
            for r in retreats(self.paths)
        }
        even = samples["branch", 4.2, 4.2, 0]
        self.assertAlmostEqual(even["denied"], 1.7)
        self.assertGreater(even["denied"], samples["branch", 4.2, 4.2, 6]["denied"])
        self.assertGreater(
            even["denied"], samples["branch", 4.2, JUMP_SPEED, 0]["denied"]
        )
        self.assertEqual(samples["branch", 2.1, 4.2, 0]["denied"], 0)
        self.assertEqual(samples["middle", 4.2, 4.2, 0]["denied"], 0)

    def test_immobilisation_exposes_the_damage_alternative(self):
        margins = {
            (r["speed"], r["reaction"], r["held"]): r["margin"] for r in escapes()
        }
        self.assertAlmostEqual(margins[2.1, 1.5, 2], 0.1)
        self.assertLess(margins[1.26, 1.5, 2], 0)
        self.assertLess(margins[JUMP_SPEED, 1.5, 5], 0)
        self.assertFalse(M["damage"] or M["control"] or M["blocksMovement"])
