import unittest

from event_routes import (
    MODES,
    SEEDS,
    counter_wait,
    egress,
    forecast,
    geography,
    probe,
    public_wait,
    resolve,
    route,
    schedule,
)


class EventRoutes(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.paths, cls.retreat = geography()
        cls.intervals = schedule("alert", SEEDS[0])

    def test_identical_histories_give_identical_choices_until_announcement(self):
        a, b = ((12, 42),), ((20, 50),)
        self.assertEqual(forecast(a, "alert", 1), forecast(b, "alert", 1))
        self.assertNotEqual(forecast(a, "alert", 2), forecast(b, "alert", 2))
        self.assertEqual(forecast(a, "blind", 11), forecast(b, "blind", 11))
        self.assertNotEqual(forecast(a, "fixed", 0), forecast(b, "fixed", 0))
        # A shared current open state hides a closure even if it could
        # influence a later wait. The attacker cannot read later signals.
        for times in (((0, 11),), ((0, 30),)):
            cue = forecast(times, "alert", 0)
            self.assertEqual(counter_wait(self.paths["pit"], cue, 18, 3, 5.4), 0)

    def test_public_timing_needs_no_private_enemy_state(self):
        for origin in self.paths:
            r = probe(self.intervals, "alert", 30, origin, self.paths, 60, 1.5, 4.2)
            self.assertEqual(r["publicWaitS"], 2)
        self.assertEqual(public_wait(((0, 7.5),), 18.3), 0)
        self.assertEqual(forecast(self.intervals, "memory", 1), ())
        self.assertEqual(forecast(self.intervals, "memory", 2), ((0, 30),))

    def test_duty_and_common_random_numbers(self):
        self.assertEqual(schedule("fixed", SEEDS[1])[1], (15, 45))
        for seed in SEEDS:
            times = schedule("alert", seed)
            self.assertEqual(times, schedule("blind", seed))
            for mode in ("fixed", "alert", "blind", "memory"):
                states = [forecast(schedule(mode, seed), mode, t) for t in range(60)]
                self.assertEqual(sum(bool(s and s[0][0] == 0) for s in states), 30)

    def test_no_stranding_and_no_late_entry(self):
        for speed in (4.2, 5.4):
            # Closing 0.1s after entry never truncates the crossing.
            _, _, duration = resolve(
                ((0, 10),), "alert", 9.9, "middle", self.paths, speed
            )
            self.assertAlmostEqual(duration, 31 / speed)
            self.assertEqual(
                resolve(((0, 10),), "alert", 10, "middle", self.paths, speed)[0], "side"
            )
            for t in range(63):
                reverse, onward = egress(t / 2, speed)
                self.assertAlmostEqual(reverse + onward, 31 / speed)
                self.assertLessEqual(min(reverse, onward), 15.5 / speed)
        self.assertLess(
            (self.retreat["closedToMiddle"] - self.retreat["openToMiddle"]) / 4.2, 6
        )

    def test_lateral_route_stays_faster_from_either_flank(self):
        for mode in MODES:
            for t in range(60):
                signal = forecast(schedule(mode, SEEDS[0]), mode, t)
                self.assertEqual(route(self.paths["flank"], signal, 5.4)[0], "side")

    def test_wait_can_help_either_side_and_costs_elapsed_time(self):
        def case(mode, phase):
            return probe(
                self.intervals, mode, phase, "middle", self.paths, 60, 1.5, 4.2
            )

        self.assertEqual(case("alert", 0)["waitGain"], 1)
        self.assertEqual(case("blind", 0)["action"], 0)
        self.assertAlmostEqual(case("alert", 0)["arrivalS"], 2 + 31 / 4.2)
        r = case("alert", 30)
        self.assertEqual((r["action"], r["counterAction"]), (1, 0))
        self.assertEqual(r["counterWaitS"], 2)
        self.assertEqual(r["counterFinishS"], 15.75)
        self.assertEqual(case("blind", 30)["counterWaitS"], 0)

    def test_pit_blind_diversion_is_not_free(self):
        safe = resolve(self.intervals, "alert", 28, "pit", self.paths, 4.2)
        wrong = resolve(self.intervals, "blind", 28, "pit", self.paths, 4.2)
        self.assertEqual((safe[0], wrong[0]), ("side", "divert"))
        self.assertGreater(wrong[2] - safe[2], 2)


if __name__ == "__main__":
    unittest.main()
