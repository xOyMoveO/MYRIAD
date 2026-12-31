"""Check Hanze's collapse against the server fixtures and pre-batch snapshots."""
import os
from pathlib import Path
import sys
import unittest

if __package__:
    sys.path.insert(0, str(Path(__file__).resolve().parent))
from combo_calibration import SCENARIOS, load, named
from replay_registry import replay_type
from sword_frost_calibration import EXPANSE, WALL


EXPORT = Path(os.getenv("MYRIAD_BALANCE_SNAPSHOT",
                         Path(__file__).resolve().parents[3] / "build/balance/balance-snapshot.json"))


@unittest.skipUnless(EXPORT.is_file(), "Export the current balance snapshot")
class FrozenExpanseChecks(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.rules = load(EXPORT)["rules"]
        cls.defaults = load(SCENARIOS / "_defaults.json")
        cls.config = load(SCENARIOS / "hanze.json")
        builds = named(cls.rules["roles"])["hanze"]["legalBranches"]["terminalCombinations"]
        cls.build = next(b for b in builds if EXPANSE in b)

    def collapse(self, initial, *, wall=False, legacy=False):
        trial = replay_type("hanze")(self.rules, self.defaults, self.config, self.build, "solo", "human_default",
                                     omitted_slot="passive", probe={"fieldStayTicks": [120] * len(initial)},
                                     affected=len(initial))
        if legacy:
            skill = trial.skills[EXPANSE]
            trial.skills[EXPANSE] = {**skill, "effects": [e for e in skill["effects"]
                                                         if not e["id"].endswith(".collapse_order")]}
        center = trial.enemies[0].position
        if wall:
            trial.barriers[WALL] = (center + 2, 90)
        for enemy, stacks in zip(trial.enemies, initial, strict=True):
            trial.add_frost(enemy, stacks)
        trial.blast(EXPANSE, center, 30, (EXPANSE, 0), None)
        # Express each hit in multiples of one primary to isolate the ordering from level and resistance.
        result = []
        for enemy in trial.enemies:
            base = trial.shatter_amount() * enemy.mitigation("magic")
            hits = [round(value / base, 4) for _, value in enemy.damage]
            frost = trial.frost[enemy]
            result.append((hits, frost.stacks, frost.brittle > trial.tick))
        return result

    def test_threshold_in_both_orders_and_historical_rules(self):
        expected = [([1], 0, False), ([.45], 0, True)]
        self.assertEqual(self.collapse([3, 2]), expected)
        self.assertEqual(self.collapse([2, 3]), expected[::-1])
        self.assertEqual(self.collapse([3, 2], legacy=True), [([1, .1575], 1, False), ([.45, .35], 0, False)])
        self.assertEqual(self.collapse([2, 3], legacy=True), expected[::-1])

    def test_wall_counts_before_every_primary_and_splash(self):
        self.assertEqual(self.collapse([1], wall=True), [([1, .35], 0, False)])
        self.assertEqual(self.collapse([3]), [([1], 0, False)])
        self.assertEqual(self.collapse([3, 3]), [([1, .1575], 1, False)] * 2)
        self.assertEqual(self.collapse([3, 3, 3]), [([1, .1575, .1575], 2, False)] * 3)
        self.assertEqual(self.collapse([1, 1, 1], wall=True), [([1, .35, .1575, .1575], 2, False)] * 3)


if __name__ == "__main__":
    unittest.main()
