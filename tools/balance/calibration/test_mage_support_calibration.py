"""Compare support and field timing against the controlled server trials."""
from copy import deepcopy
import os
from pathlib import Path
import sys
import unittest

if __package__:
    sys.path.insert(0, str(Path(__file__).resolve().parent))
from combo_calibration import SCENARIOS, load, named, amount, effect
from replay_registry import replay_type


EXPORT = Path(os.getenv("MYRIAD_BALANCE_SNAPSHOT",
                         Path(__file__).resolve().parents[3] / "build/balance/balance-snapshot.json"))


@unittest.skipUnless(EXPORT.is_file(), "Export the current balance snapshot")
class SupportReplayChecks(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.rules = load(EXPORT)["rules"]
        cls.defaults = load(SCENARIOS / "_defaults.json")

    def one_skill(self, role, skill, *, distance=18, ally=2, friendly=False, defaults=None,
                  extra=None, rules=None):
        rules = rules or self.rules
        config = load(SCENARIOS / f"{role}.json")
        config["startState"].update(distance=distance, allyPositions=[ally, 3], aimFriendlyCrane=friendly)
        config["startState"].update(extra or {})
        branches = named(rules["roles"])[role]["legalBranches"]["terminalCombinations"]
        combination = next(b for b in branches if skill in b)
        return replay_type(role)(rules, defaults or self.defaults, config, combination, "solo", "human_default",
                                 omitted_slot="passive", probe={"skill": skill, "beneficiaries": "both",
                                 "fieldStayTicks": [120] * 3}).run()

    def test_support_range_and_enemy_range_are_independent(self):
        for name in ("g2_qingluo_ma", "g2_qingluo_mb", "g2_qingluo_ua", "g2_qingluo_n1", "g2_yunsheng_n1"):
            role = name.split("_")[1]
            near = self.one_skill(role, name, distance=7, friendly=True)
            for distance in (15, 18):
                far = self.one_skill(role, name, distance=distance, friendly=True)
                self.assertGreater(far.result()["effectiveSupportHp"], 0, name)
                self.assertAlmostEqual(far.result()["effectiveSupportHp"], near.result()["effectiveSupportHp"])
        gated = self.one_skill("qingluo", "g2_qingluo_ma", distance=2, ally=16)
        self.assertFalse(any(e["event"] == "committed" for e in gated.events))
        for role, name in (("qingluo", "g2_qingluo_n2"), ("yunsheng", "g2_yunsheng_n1")):
            self.assertFalse(self.one_skill(role, name).enemies[0].damage)

    def test_array_pressure_matches_current_and_previous_refresh_rules(self):
        # Same mixed pressure as QingluoShieldBudgetChecks, Lv20/rank 7+4 Wisdom.
        defaults = deepcopy(self.defaults)
        hits = [440, 1600, 440, 1600, 440]
        defaults["supportTemplates"]["primary"] = {"hpRatio": 1, "incoming": [
            [14 + 20 * i, "physical", raw] for i, raw in enumerate(hits)]}  # 4-tick placement delay
        extra = {"targetRole": "chixiao", "targetPurchases": {}, "purchases": {"wisdom": 4}}
        rules = deepcopy(self.rules)
        skill = named(named(rules["roles"])["qingluo"]["skills"])["g2_qingluo_ma"]
        for old in (False, True):
            if old:
                skill["effects"] = [e for e in skill["effects"] if ".refresh_" not in e["id"]]
            trial = self.one_skill("qingluo", "g2_qingluo_ma", defaults=defaults, extra=extra, rules=rules)
            shields = [e for e in trial.events if e["event"] == "shield" and e["target"] == "primary"]
            self.assertEqual([s["tick"] for s in shields], [4, 24, 44, 64, 84])
            full = amount(effect(skill, "shield"), 7, trial.stats)
            left = total = 0
            for i, hit in enumerate(hits):
                shield = max(left, full if old or not i else full * effect(skill, "refresh_ratio"))
                self.assertAlmostEqual(shields[i]["activeShieldHp"], shield)
                absorbed = min(shield, hit / 3.35)
                left = shield - absorbed
                total += absorbed
            self.assertAlmostEqual(trial.result()["actualAbsorbedHp"], total)
            self.assertEqual(bool(trial.fallbacks), old)

    def test_dual_chorus_pulse_and_single_overlap_resonance(self):
        trial = self.one_skill("yunsheng", "g2_yunsheng_ua", distance=3)
        pulses = [e for e in trial.events if e["event"] == "heal" and e["target"] == "primary"]
        self.assertEqual([e["tick"] for e in pulses], [40, 60, 80, 100])  # 4-tick point + 16-tick windup
        for e in pulses:
            skill = trial.skills["g2_yunsheng_ua"]
            self.assertAlmostEqual(e["nominalHp"], amount(effect(skill, "heal"), trial.ranks["g2_yunsheng_ua"], trial.stats) * (1 + effect(skill, "overlap_bonus")))
        self.assertEqual(sum(e.get("label") == "dual_resonance" for e in trial.events), 1)

    def test_ink_volley_and_passage_are_separate(self):
        trial = self.one_skill("xuanchen", "g1_xuanchen_ma", distance=4)
        hits = [e["effectiveHp"] for e in trial.events if e["event"] == "hit"]
        self.assertEqual(len(hits), 3)
        self.assertAlmostEqual(hits[1], hits[0] * .65)
        self.assertAlmostEqual(hits[2], hits[0] * .65)
        portal = self.one_skill("xuanchen", "g1_xuanchen_n2", distance=4)
        self.assertEqual(sum(e["event"] == "portal_ready" for e in portal.events), 1)
        self.assertFalse(any(e["event"] == "shield" for e in portal.events))


if __name__ == "__main__":
    unittest.main()
