"""Standalone math checks and, when exported, the exact 20-hero snapshot replay."""

import csv
from itertools import product
import json
import math
import os
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest

if __package__:
    from . import evaluate_roster as roster
else:
    import evaluate_roster as roster
from combo_calibration import Combatant, Replay, case_report, load, named, purchase_cost, replay_rules, run_role
from replay_registry import ROSTER, replay_type


EXPORT = Path(os.environ.get("MYRIAD_BALANCE_SNAPSHOT", "build/balance/balance-snapshot.json"))
PRICES = {"startingGold": 360, "stepNumerator": 6, "stepDenominator": 5, "movementSpeedGold": 600}


class RosterMathTest(unittest.TestCase):
    def test_damage_timers_and_real_support(self):
        # Match the independent same_tick_contacts GameTest: two equal, ordinary
        # same-source hits, one shield layer and a separate true-damage packet.
        combat = Replay.__new__(Replay)
        combat.events = []
        combat.tick = 4
        combat.guard_hp = 0.0
        combat.hit_labels = {}
        combat.marks = {}
        combat.selected = {"passive": "unused"}
        combat.omitted_slot = None
        stats = {"physicalDefense": 45, "magicDefense": 45, "health": 600}
        target = Combatant(stats, 600)
        combat.enemies = [target]
        for _ in range(2):
            self.assertTrue(combat.damage(target, 40, "physical", "probe"))
        self.assertAlmostEqual(target.hp, 600 - 2 * (4000 / 145))
        self.assertEqual(len(target.damage), 2)
        combat.caster = Combatant(stats, 600)
        combat.allies = []
        combat.shield(combat.caster, 57.5, 60, "probe")
        combat.shield(combat.caster, 25, 60, "probe")
        self.assertEqual(combat.events[-1]["newShieldHp"], 0)
        for kind, raw in (("physical", 40), ("magic", 40), ("true", 30)):
            combat.incoming(combat.caster, kind, raw)
        self.assertAlmostEqual(combat.caster.absorbed, 57.5)
        self.assertAlmostEqual(combat.caster.hp, 600 - 2 * (4000 / 145) - 30 + 57.5)
        combat.heal(combat.caster, 80, "probe")
        self.assertAlmostEqual(combat.caster.hp, 600)
        self.assertAlmostEqual(combat.caster.healed + combat.events[-1]["overhealHp"], 80)

    def test_ehp_is_not_mean_defense(self):
        self.assertAlmostEqual(roster.mixed_ehp({"physicalDefense": 0, "magicDefense": 100, "health": 600}), 800)

    def test_prices_follow_the_attribute_and_the_wallet(self):
        self.assertEqual(purchase_cost(PRICES, {"strength": 4, "defense": 1, "movement_speed": 2}),
                         360 + 432 + 518 + 622 + 360 + 1200)
        stage = {"budgetGold": 791, "attackInvestment": 2, "defense": 1}
        plan, spent, _, quote = roster.buying_plan(PRICES, stage, "strength", "budget")
        self.assertEqual((plan, spent, quote), ({"strength": 1}, 360, {"attribute": "strength", "price": 432, "shortfall": 1}))
        self.assertEqual(roster.buying_plan(PRICES, stage, "strength", "zero")[:3], ({}, 0, 0))
        with self.assertRaises(ValueError):
            purchase_cost(PRICES, {"strength": -1})

    def test_corrupt_snapshot_is_not_a_balance_warning(self):
        with TemporaryDirectory() as temp:
            file = Path(temp) / "broken.json"
            file.write_text('{"formatVersion":3,"rules":{},"rulesSha256":"bad"}')
            with self.assertRaisesRegex(ValueError, "rulesSha256"):
                roster.snapshot(file)


@unittest.skipUnless(EXPORT.is_file(), "Export a snapshot or set MYRIAD_BALANCE_SNAPSHOT for integration checks")
class SnapshotReplayTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.rules, _ = roster.snapshot(EXPORT)
        cls.defaults = load(roster.SCENARIOS / "_defaults.json")
        cls.report = roster.evaluate(EXPORT, EXPORT)

    def test_stage_matrix_and_effect_attribution(self):
        expected = set(product(("early", "middle", "terminal"), ("zero", "budget"),
                               ("".join(code) for code in product("AB", repeat=3)),
                               ("solo", "ally_cc"), ("human_default", "zero_extra_delay")))
        self.assertEqual(len(ROSTER), 20)
        self.assertEqual(set(self.report["roles"]), set(ROSTER))
        self.assertEqual(self.report["snapshot"]["unmodeledRoles"], [])
        for hero, role in self.report["roles"].items():
            with self.subTest(hero=hero):
                self.assertEqual(len(role["levelStats"]), 20)
                self.assertEqual(len(role["skillNames"]), 8)
                self.assertEqual(len(role["cases"]), 192)
                self.assertEqual({roster.key_of(c) for c in role["cases"]}, expected)
                for c in role["cases"]:
                    self.assertLessEqual(c["spentGold"], c["budgetGold"])
                    self.assertEqual(c["unspentGold"], c["budgetGold"] - c["spentGold"])
                    self.assertLessEqual(c["burstHp"], c["damageHp"] + .0001)
                    self.assertLessEqual(c["damageHp"], c["targetHp"] + .0001)
                    self.assertAlmostEqual(c["sustainedHpPerSecond"] * 6, c["damageHp"], delta=.001)
                    self.assertTrue(0 <= c["controlActionSeconds"] <= 6)
                    self.assertAlmostEqual(c["effectiveSupportHp"], c["actualAbsorbedHp"] + c["actualHealingHp"]
                                           + c["guardContributionHp"], delta=.001)
                    self.assertTrue(all(n is None or (math.isfinite(n) and n >= 0)
                                        for n in (c[k] for k in roster.METRICS)))
                    self.assertTrue(all(v in (0, None) for v in c["delta"].values()))
                    self.assertEqual(c["delta"]["firstLethalTick"] is None, c["firstLethalTick"] is None)
                    self.assertTrue(c["timeline"])

    def test_defense_health_and_linear_shield_use_the_paired_rules(self):
        role = named(self.rules["roles"])["chixiao"]
        config = load(roster.SCENARIOS / "chixiao.json")
        combo = next(c for c in role["legalBranches"]["terminalCombinations"] if "g2_chixiao_ma" in c)
        trial = replay_type("chixiao")(self.rules, self.defaults, config, combo, "solo", "human_default",
                                       script={"startState": {"purchases": {"defense": 1}},
                                               "execution": config["execution"]})
        gains = self.rules["attributePurchases"]["permanentGain"]["value"]
        self.assertEqual(trial.caster.stats["health"], role["attributes"]["health"]["value"][trial.level - 1]
                         + gains.get("healthPerDefense", 0))
        trial.apply("g2_chixiao_ma", {"kind": "brace_end"}, 0, 0, "brace")
        amount, end = trial.caster.shields["g2_chixiao_ma"]
        trial.tick += 1
        trial.advance()
        has_decay = "g2_chixiao_ma.shield_linear_decay" in named(trial.skills["g2_chixiao_ma"]["effects"])
        self.assertAlmostEqual(trial.caster.shields["g2_chixiao_ma"][0], amount * (1 - int(has_decay) / end))

    def test_role_scripts_and_legacy_multi_target(self):
        for hero in ROSTER:
            definition = named(self.rules["roles"])[hero]
            with self.subTest(hero=hero):
                config = load(roster.SCENARIOS / f"{hero}.json")
                outcome = run_role(self.rules, self.defaults, config, definition, replay_type(hero))
                self.assertEqual(len(outcome["cases"]), 32)
                self.assertEqual(len(outcome["scripted"]), len(config["scripted"]))
                self.assertTrue(all(c["sustainedHpPerSecond"] > 0 for c in outcome["cases"]))
        self.assertEqual(len(replay_rules({"rules": self.rules})["multiTarget"]["observations"]), 15)

    def test_unaffordable_or_illegal_inputs_do_not_run(self):
        role = named(self.rules["roles"])["chixiao"]
        config = load(roster.SCENARIOS / "chixiao.json")
        combination = role["legalBranches"]["terminalCombinations"][0]
        for field, value in (("heroLevel", 1), ("budgetGold", 0)):
            script = {"startState": {field: value}, "execution": config["execution"]}
            with self.assertRaises(ValueError):
                case_report(self.rules, self.defaults, config, combination, "solo", "human_default", script)

    def test_twin_relay_consumes_once_and_preserves_the_next_mark(self):
        role = named(self.rules["roles"])["huzuo"]
        config = load(roster.SCENARIOS / "huzuo.json")
        for passive in ("huzuo_duet", "huzuo_trick"):
            combo = next(c for c in role["legalBranches"]["terminalCombinations"] if passive in c)
            trial = replay_type("huzuo")(self.rules, self.defaults, config, combo, "solo", "human_default")
            enemy = trial.enemies[0]
            trial.swap_ready = 40
            self.assertFalse(trial.try_relay(enemy, False, True))
            self.assertTrue(trial.try_relay(enemy, True, True))
            self.assertIsNone(trial.mark_owner)
            self.assertEqual(trial.swap_ready, 10 if passive == "huzuo_duet" else 20)
            trial.tick = 1
            self.assertFalse(trial.try_relay(enemy, True, True))
            trial.tick = 49
            self.assertFalse(trial.try_relay(enemy, False, True))
            self.assertIs(trial.mark_owner, True)
            trial.tick = 50
            self.assertTrue(trial.try_relay(enemy, False, False))
            first, repeat = (damage for _, damage in enemy.damage)
            self.assertAlmostEqual(repeat, first * (1.17 if passive == "huzuo_duet" else 1))

    def test_twin_manual_landing_and_fixed_stage(self):
        role = named(self.rules["roles"])["huzuo"]
        config = load(roster.SCENARIOS / "huzuo.json")
        combo = next(c for c in role["legalBranches"]["terminalCombinations"]
                     if "huzuo_masks" in c and "huzuo_curtain" in c)
        for escape in (False, True):
            trial = replay_type("huzuo")(self.rules, self.defaults, config, combo, "solo", "human_default")
            enemy = trial.enemies[0]
            trial.cast_body_skill("huzuo_double", False)
            self.assertEqual(len(enemy.damage), 0)
            trial.tick = trial.action_progress = 10
            self.assertTrue(trial.execute({"action": "recast", "skill": "w"}))
            self.assertFalse(trial.execute({"action": "recast", "skill": "w"}))
            self.assertEqual(len(enemy.damage), 1)
            trial.cast_body_skill("huzuo_masks", False)
            self.assertTrue(any(row[2] == "silence" for row in enemy.controls))
            trial.apply("huzuo_curtain", {"kind": "huzuo_curtain"}, None, 0, None)
            if escape:
                enemy.position += 5
            trial.tick += 20
            trial.process_events()
            self.assertEqual(any(row[2] == "root" for row in enemy.controls), not escape)

    def test_jie_hunt_and_seam_damage(self):
        role = named(self.rules["roles"])["jie"]
        config = load(roster.SCENARIOS / "jie.json")

        def trial(major):
            combo = next(c for c in role["legalBranches"]["terminalCombinations"]
                         if major in c and "jie_liubai" in c and "jie_hefeng" in c)
            replay = replay_type("jie")(self.rules, self.defaults, config, combo, "solo", "human_default")
            replay.ranks[major] = 1
            replay.stats["bonus_physical"] = 0
            return replay

        hunt = trial("jie_tanyue")
        enemy = hunt.enemies[0]
        hunt.resolve_hunt(1)
        self.assertFalse(hunt.execute({"action": "recast", "skill": "e"}))
        hunt.tick = 1
        self.assertTrue(hunt.execute({"action": "recast", "skill": "e"}))
        self.assertAlmostEqual(hunt.distance(), .9)
        for tick in range(2, 9):
            hunt.tick = tick
            hunt.advance()
            hunt.process_events()
            if tick == 4:
                self.assertTrue(hunt.execute({"action": "cast", "skill": "e"}))
        for (_, actual), raw in zip(enemy.damage, (54, 36, 180), strict=True):
            self.assertAlmostEqual(actual, raw * enemy.mitigation("physical"))

        combo = next(c for c in role["legalBranches"]["terminalCombinations"]
                     if "jie_hengguan" in c and "jie_hefeng" in c)
        report = case_report(self.rules, self.defaults, config, combo, "solo", "human_default")
        labels = [e.get("label") for e in report["events"] if e["event"] == "hit"]
        self.assertEqual(labels.count("crack_detonate"), 1)
        self.assertLess(labels.index("wave"), labels.index("fold_slash"))

        wave = trial("jie_hengguan")
        enemy = wave.enemies[0]
        wave.barrier_until = 100
        wave.basic_release(None, False, False)
        self.assertAlmostEqual(enemy.damage[0][1], 70 * enemy.mitigation("physical"))
        wave.slam(enemy, 1)
        wave.slam(enemy, 1)
        self.assertEqual(sum(hit.get("label") == "crack_detonate" for hit in wave.events), 1)
        wave.basic_release(None, False, False)
        wave.tick = 50
        wave.slam(enemy, 1)
        self.assertEqual(sum(hit.get("label") == "crack_detonate" for hit in wave.events), 1)

    def test_current_mechanics_are_active_not_just_parseable(self):
        def scripted(hero, name):
            role = named(self.rules["roles"])[hero]
            config = load(roster.SCENARIOS / f"{hero}.json")
            script = next(s for s in config["scripted"] if s["scenarioId"] == f"{hero}.{name}")
            combination = next(combo for combo in role["legalBranches"]["terminalCombinations"]
                               if set(script["applicableBuilds"]).issubset(combo))
            return case_report(self.rules, self.defaults, config, combination,
                               script["opponentCondition"], "human_default", script)["events"]

        contact = scripted("chixiao", "brace_contact")
        whiff = scripted("chixiao", "brace_no_contact")
        self.assertTrue(any(e["event"] == "shield" for e in whiff))
        self.assertFalse(any(e["event"] == "control" for e in whiff))
        self.assertTrue(any(e.get("control") == "stun" for e in contact))
        self.assertGreater(next(e["newShieldHp"] for e in contact if e["event"] == "shield"),
                           next(e["newShieldHp"] for e in whiff if e["event"] == "shield"))
        yike = scripted("yike", "w_during_unpaid_q")
        request = next(e["tick"] for e in yike if e["event"] == "point_requested")
        self.assertGreater(next(e["tick"] for e in yike if e["event"] == "muzzle"), request)
        self.assertTrue(any(e["event"] == "released" and e["skill"] == "yike_refraction_denial" for e in yike))

        def trace(hero):
            return roster.focus_cases(self.report["roles"][hero])[0]["timeline"]

        self.assertEqual([e["remaining"] for e in trace("cendu") if e["event"] == "charges"][:2], [1, 0])
        self.assertTrue(any(e.get("skill") == "thunder_circuit" and e["event"] == "hit" for e in trace("tianxing")))
        self.assertTrue(any(e["event"] == "wind_eye" for e in trace("sulan")))
        self.assertTrue(any(e["event"] == "position" for e in trace("luoxia")))
        self.assertTrue(any(c["mobilityBlocks"] > 0 for c in roster.focus_cases(self.report["roles"]["rivet"])))
        # Verify the four newly modeled roles trigger their signature combo mechanics.
        self.assertTrue(any(e.get("skill") == "jie_gouyue" and e["event"] == "recast" for e in trace("jie")))
        self.assertTrue(any(c["effectiveSupportHp"] > 0 for c in roster.focus_cases(self.report["roles"]["qinuo"])))
        self.assertTrue(any(e.get("skill") == "yinzhe_shigu" and e["event"] == "hit" for e in trace("yinzhe")))
        self.assertTrue(any(e.get("skill") == "huzuo_duet" and e["event"] == "hit" for e in trace("huzuo")))
        # Verify cross-archetype summary covers all 6 archetypes and all 20 roles.
        cross = self.report["crossArchetype"]
        self.assertEqual(len(cross["roles"]), 20)
        self.assertEqual(len(cross["archetypes"]), 6)
        self.assertTrue(all(item["count"] >= 2 for item in cross["archetypes"]))
        for row in cross["roles"].values():
            for axis in cross["axes"]:
                pct = row["percentiles"][axis["key"]]
                self.assertTrue(0.0 <= pct <= 100.0)

    def test_conditional_payoffs_stay_out_of_the_unprepared_envelope(self):
        probes = self.report["conditionProbes"]
        given = {item["scenario"]["scenarioId"]: item for item in probes["scripts"]
                 if item["delay"] == "human_default"}
        outside = given["rivet.anchor_hold_outside_zone"]
        inside = given["rivet.anchor_hold_inside_zone"]
        self.assertEqual(inside["combination"], outside["combination"])
        self.assertEqual(inside["initialGoldSpent"], outside["initialGoldSpent"])
        self.assertEqual(outside["actualAbsorbedHp"], 0)
        self.assertGreater(inside["actualAbsorbedHp"], 0)
        self.assertGreater(inside["guardContributionHp"], 0)
        ordinary, perfect = given["shuo.guard_contact"], given["shuo.guard_perfect"]
        self.assertEqual(ordinary["actualAbsorbedHp"], perfect["actualAbsorbedHp"])
        self.assertGreater(perfect["burstHp"], ordinary["burstHp"])
        self.assertGreater(given["shuo.guard_whiff"]["guardContributionHp"], 0)
        self.assertEqual(given["shuo.guard_whiff"]["actualAbsorbedHp"], 0)
        self.assertEqual(given["shuo.guard_from_rear"]["guardContributionHp"], 0)
        self.assertEqual(len(probes["multiTarget"]), 207)
        for probe in probes["multiTarget"]:
            self.assertEqual([v["affected"] for v in probe["outcomes"]], [1, 2, 3])
            self.assertTrue(all(v["committed"] for v in probe["outcomes"]))

    def test_ally_targeting_does_not_use_enemy_distance(self):
        role = named(self.rules["roles"])["qingluo"]
        config = load(roster.SCENARIOS / "qingluo.json")
        combo = role["legalBranches"]["terminalCombinations"][0]
        script = {"startState": {"distance": 25}, "execution": config["execution"]}
        result = case_report(self.rules, self.defaults, config, combo, "solo", "human_default", script)
        self.assertGreater(result["effectiveSupportHp"], 0)
        self.assertTrue(any(e.get("skill") == "g2_qingluo_n1" and e["event"] == "committed"
                            for e in result["events"]))

    def test_reports_keep_nulls_and_are_portable(self):
        with TemporaryDirectory() as temp:
            path = Path(temp)
            roster.write_reports(self.report, path)
            with (path / "roster.csv").open(encoding="utf-8-sig") as file:
                count = sum(1 for _ in csv.DictReader(file))
            self.assertEqual(count, 3840)
            self.assertEqual(json.loads((path / "roster.json").read_text(encoding="utf-8"))["scenarioSha256"],
                             roster.scenario_digest())
            md = (path / "roster.md").read_text(encoding="utf-8")
            self.assertIn("终局", md)
            self.assertIn("跨定位横向总览", md)
            self.assertIn('id="report"', (path / "roster.html").read_text(encoding="utf-8"))


if __name__ == "__main__":
    unittest.main()
