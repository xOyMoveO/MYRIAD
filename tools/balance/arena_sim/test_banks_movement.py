"""Straight-line movement estimates, without game or network access."""

import unittest
from itertools import islice

from banks_movement import (
    AI_SWITCH,
    JUMP_SPEED,
    arrival_ticks,
    crossover,
    steady_speed,
    steps,
    travel_time,
)


class MovementTests(unittest.TestCase):
    def test_forward_and_held_jump(self):
        self.assertAlmostEqual(
            steady_speed("sprint"), 20 * 0.98 * 0.13 / (1 - 0.6 * 0.91)
        )
        self.assertAlmostEqual(JUMP_SPEED, 7.1267654)
        first = list(islice(steps(), 96))
        self.assertAlmostEqual(first[0].blocks, 0.2 + 0.98 * 0.13)
        self.assertAlmostEqual(first[11].blocks / 0.6, 4.793048, places=6)
        self.assertAlmostEqual(first[-1].blocks / 4.8, 6.765068, places=6)
        self.assertTrue(all(s.height == 0 for s in first[11::12]))

    def test_reference_navigation_fixture(self):
        held = list(islice(steps("jump", 0.12), 96))
        self.assertEqual([s.tick for s in held if s.launch], list(range(1, 97, 12)))
        self.assertEqual(held, list(islice(steps("auto", 0.12), 96)))
        self.assertLess(0.135, crossover())
        self.assertLess(crossover(), AI_SWITCH)
        self.assertLess(AI_SWITCH, 0.136)
        self.assertAlmostEqual(
            steady_speed("sprint", crossover()), steady_speed("jump", crossover())
        )
        self.assertEqual(steady_speed("auto", 0.136), steady_speed("sprint", 0.136))

    def test_fountain_interval_and_airborne_momentum(self):
        auto = list(islice(steps("auto", departure=True), 165))
        self.assertEqual(sum(s.haste for s in auto), 100)
        self.assertFalse(any(s.haste and s.launch for s in auto))
        self.assertTrue(auto[32].height > 0 and auto[33].haste)
        self.assertTrue(auto[133].launch and not auto[133].haste)
        self.assertGreater(steady_speed("sprint", 0.28), steady_speed("jump", 0.28))
        self.assertLess(
            travel_time(68, "auto", departure=True),
            travel_time(68, "jump", departure=True),
        )

    def test_landing_and_first_crossing_are_distinct(self):
        self.assertEqual(arrival_ticks(0), 0)
        self.assertEqual(arrival_ticks(0.3), 1)
        self.assertEqual(arrival_ticks(0.3, require_landing=True), 12)
        self.assertGreaterEqual(travel_time(38), 38 / JUMP_SPEED)
        with self.assertRaises(ValueError):
            travel_time(-1)
