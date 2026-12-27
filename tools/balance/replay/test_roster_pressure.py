"""Small synthetic tapes exercising pressure evidence handling, without launching a game."""

import json
import tempfile
import unittest
from pathlib import Path

if __package__:
    from . import roster_pressure as rp
else:
    import roster_pressure as rp


def header(profile="smoke"):
    moving = profile in {"strafe", "late"}
    return dict(event="begin", format=2, profile=profile, roles=["luoxia"], specializations=[],
                target="luoxia", ally="luoxia", count=2 if profile == "smoke" else 24,
                window=120, burstWindow=30, pressureInterval=40 if profile == "burst" else 20,
                hitsPerPulse=2 if profile == "burst" else 1, pressureRawFraction=.15, sourceId="test",
                movingTarget=moving, aimDelay=5 if moving else 0, sweetDelay=8 if profile == "late" else 0)


def trial(branch=0):
    def pool(start):
        return dict(startHp=start, endHp=start - 5, pressureCount=6, hpSpent=10,
                    hpRecoveredIncludingRegen=5, peakShield=25, shieldAbsorbed=12)
    return dict(event="trial", role="luoxia", level=12, branch=branch, distance=2.5, specialization="none",
                points=0, goldSpent=0, rotation="QWER", skills=dict(passive=4, q=3, w=3, e=4, r=2),
                targetHp=100, targetArmor=80, targetResistance=70, remainingHp=85,
                inputs=[dict(tick=1, action="q", result="started")],
                hpLossEvents=[dict(tick=6, loss=10, skill="q"), dict(tick=55, loss=5, skill="")],
                hpLoss30=10, hpLoss120=15, lethalTick=None, observedTicks=120,
                control=dict(stun=10, root=8, silence=0, any=12, actionDelay=3.5),
                own=pool(80), ally=pool(65), displacement=2, opening=dict(hp=100, mana=80), finalMana=50,
                targetTravel=0, sweetReleases=0)


def index(rows):
    return {tuple(row[k] for k in rp.KEY): row for row in rows}


class PressureTests(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.folder = Path(folder.name)

    def write(self, *rows, top=None, end=True):
        path = self.folder / "test.jsonl"
        meta = top or header()
        records = [meta, *rows]
        if end:
            records.append(dict(event="end", count=meta["count"]))
        path.write_text("".join(json.dumps(r) + "\n" for r in records), encoding="utf-8")
        return path

    def test_full_design_covers_all_hero_build_and_option_pairs(self):
        meta = header("full")
        heroes = len(rp.NAMES)
        self.assertIn("qinuo", rp.NAMES)
        self.assertIn("huzuo", rp.NAMES)
        self.assertIn("yinzhe", rp.NAMES)
        meta.update(roles=list(rp.NAMES), specializations=[*rp.CHOICES, *rp.CHOICES.values()], count=184 * heroes)
        keys = rp.index_trials(meta)
        self.assertEqual(sum(key[4] == 0 for key in keys), 24 * heroes)
        self.assertEqual(sum(key[4] == 4 for key in keys), 80 * heroes)
        self.assertEqual(sum(key[4] == 8 for key in keys), 80 * heroes)
        self.assertEqual(rp.branch_id(6), "ABB")

    def test_loss_control_and_absorbed_not_nominal_shield(self):
        sample = self.write(trial(), trial(7))
        result = rp.report(sample, self.folder / "result")
        self.assertTrue(result["complete"])
        group = result["groups"][0]
        self.assertEqual(group["hpLoss120"], 15)
        self.assertEqual(group["controlTicks"], 12)
        self.assertEqual(group["actionDelay"], 3.5)
        self.assertEqual(group["allyAbsorb"], 12)
        self.assertEqual(group["allyPeakShield"], 25)
        self.assertEqual(group["allyEndPct"], 60)

    def test_censored_kill_excluded_from_long_window_support(self):
        a = trial()
        a.update(lethalTick=6, remainingHp=0, observedTicks=6, hpLoss120=100, hpLoss30=100,
                 hpLossEvents=[dict(tick=6, skill="q", loss=100)],
                 control=dict(stun=0, root=0, silence=0, any=0, actionDelay=0))
        for pool in ("own", "ally"):
            a[pool].update(pressureCount=0, shieldAbsorbed=0, hpSpent=0, hpRecoveredIncludingRegen=0,
                           endHp=a[pool]["startHp"])
        rows, metadata = rp.load_trials(self.write(a, trial(7)))
        self.assertTrue(metadata["complete"])
        group = next(rp.grouped([rp.flatten(x) for x in rows.values()]))
        self.assertEqual(group["fullWindows"], 1)
        self.assertEqual(group["firstLifeKills"], 1)
        self.assertEqual(group["allyAbsorb"], 12)

    def test_zero_not_missing(self):
        row = trial()
        row.update(hpLossEvents=[], hpLoss30=0, hpLoss120=0, remainingHp=100)
        self.assertEqual(rp.flatten(row)["hpLoss120"], 0)
        row["inputs"][0]["result"] = "TARGET"
        self.assertIsNone(rp.flatten(row)["hpLoss120"])

    def test_duplicate_cannot_overwrite_a_sample(self):
        accepted, metadata = rp.load_trials(self.write(trial(), trial(), trial(7)))
        self.assertFalse(metadata["complete"])
        self.assertEqual(len(metadata["invalid"]), 1)
        self.assertEqual(len(metadata["missing"]), 1)
        self.assertEqual([r["branch"] for r in accepted.values()], [7])

    def test_partial_tape_and_bad_values_are_visible(self):
        bad = trial()
        bad["control"]["any"] = 45
        path = self.write(bad, trial(7), end=False)
        with path.open("a", encoding="utf-8") as stream:
            stream.write('{"event":')
        rows, metadata = rp.load_trials(path)
        self.assertFalse(metadata["complete"])
        self.assertFalse(metadata["endSeen"])
        self.assertEqual(len(rows), 1)
        self.assertEqual(len(metadata["invalid"]), 2)

    def test_invalid_measurements_do_not_become_zero(self):
        for key, value in (("lethalTick", 50), ("hpLoss120", 9), ("hpLoss30", float("nan")),
                           ("observedTicks", 119), ("inputs", []), ("opening", {})):
            row = trial()
            row[key] = value
            rows, metadata = rp.load_trials(self.write(row, trial(7)))
            self.assertEqual(len(rows), 1, key)
            self.assertFalse(metadata["complete"])

    def test_specialization_options_and_sunk_cost_are_separate(self):
        a, b = trial(), trial()
        a.update(specialization="armor_pierce", points=4, goldSpent=1932)
        b.update(specialization="pursuit", points=4, goldSpent=1932)
        all_rows = index([trial(), a, b])
        self.assertEqual(len(list(rp.paired(all_rows, all_rows, "specialization"))), 2)
        self.assertEqual(len(list(rp.paired(all_rows, all_rows, "choice"))), 1)
        b["goldSpent"] += 1
        self.assertFalse(list(rp.paired(all_rows, all_rows, "choice")))

    def test_out_of_budget_hits_and_unknown_skill(self):
        for field, name in (("own", "endHp"), ("ally", "shieldAbsorbed"), ("own", "hpSpent")):
            row = trial()
            row[field][name] = 90000
            with self.assertRaises(ValueError):
                rp.validate_trial(row, "smoke")
        row = trial()
        row["inputs"][0]["action"] = "foreign_skill"
        with self.assertRaises(ValueError):
            rp.validate_trial(row, "smoke")
        row = trial()
        row["finalMana"] = 9999
        with self.assertRaises(ValueError):
            rp.validate_trial(row, "smoke")

    def test_mismatched_rotation_is_explained(self):
        near = self.write(trial(), trial(7)).rename(self.folder / "near")
        previous = trial()
        previous["rotation"] = "RWQE"
        baseline = self.write(previous, trial(7))
        result = rp.report(near, self.folder / "out", baseline=baseline)
        self.assertFalse(result["complete"])
        self.assertEqual(result["unpairedReasons"], {"different_rotation": 1})
        self.assertEqual(result["pairs"]["revision"], 1)

    def test_distance_can_change_without_changing_loadout(self):
        near, far = trial(), trial()
        far.update(distance=7.5)
        self.assertFalse(list(rp.paired(index([far]), index([near]), "revision")))
        self.assertEqual(len(list(rp.paired(index([far]), index([near]), "range"))), 1)
        far.update(rotation="RWQE")
        self.assertFalse(list(rp.paired(index([far]), index([near]), "range")))

    def test_protocol_and_source_guards(self):
        meta = header("late")
        meta["sweetDelay"] = 0
        with self.assertRaisesRegex(ValueError, "changed protocol"):
            rp.index_trials(meta)
        near = self.write(trial(), trial(7)).rename(self.folder / "near.jsonl")
        meta = header("range")
        meta["sourceId"] = "another build"
        far = self.write(top=meta)
        with self.assertRaisesRegex(ValueError, "source identifiers"):
            rp.report(near, self.folder / "report", distant=far)

    def test_bad_receipt_extra_cast_and_wrong_primary_excluded(self):
        row = trial()
        row["inputs"][0]["result"] = "edited"
        for bad in (row, dict(trial(), rotation="QWERQ"), dict(trial(), targetTravel="unknown")):
            with self.assertRaises(ValueError):
                rp.validate_trial(bad, "smoke")
        basic = self.write(top=header("basic"))
        with self.assertRaisesRegex(ValueError, "primary input"):
            rp.report(basic, self.folder / "out", basic=basic)

    def test_twins_use_exported_defense_purchase_health_scale(self):
        attributes = {attr: {"value": [v] * 20} for attr, v in (
            ("health", 100), ("mana", 80), ("physicalDefense", 80), ("magicResistance", 70),
            ("physicalAttack", 65), ("spellPower", 30), ("attackSpeed", .8))}
        role = dict(id="huzuo", attributes=attributes, skills=[{"id": k} for k in (
            "passive", "passive", "q", "w", "e", "e", "r", "r")],
                    basicAttack={"forms": {"value": {"hpGain": .68}}})
        rules = dict(roles=[role, dict(id="luoxia", attributes=attributes)], attributePurchases={
            "pricing": {"value": {"startingGold": 360, "stepNumerator": 6, "stepDenominator": 5}},
            "permanentGain": {"value": {"healthPerDefense": 45, "defensePerPoint": 10}},
            "specializations": {"value": {"upgradeRank": 8, "options": {
                "steelbone": {"attribute": "defense", "initial": 5}}}}})
        row = dict(trial(), role="huzuo", specialization="steelbone", points=4, goldSpent=1932)
        row["opening"].update(hp=222.4, armor=125, resistance=110, physical=65, spell=30, attacksPerSecond=.8)
        rp.check_against_snapshot(row, rules)
        row["opening"]["hp"] = 280
        with self.assertRaisesRegex(ValueError, "opening hp"):
            rp.check_against_snapshot(row, rules)

    def test_rules_binding_and_legacy_compatibility(self):
        attributes = {attr: {"value": [v] * 20} for attr, v in (
            ("health", 100), ("mana", 80), ("physicalDefense", 80), ("magicResistance", 70),
            ("physicalAttack", 65), ("spellPower", 30), ("attackSpeed", .8))}
        role = dict(id="luoxia", attributes=attributes, skills=[{"id": k} for k in (
            "passive", "passive", "q", "w", "e", "e", "r", "r")])
        rules = dict(roles=[role], attributePurchases=dict(pricing={"value": {"startingGold": 360}},
                     permanentGain={"value": {}}, specializations={"value": {"options": {}}}))
        import hashlib
        sha = hashlib.sha256(json.dumps(rules, sort_keys=True, separators=(",", ":")).encode()).hexdigest()
        snap = self.folder / "snapshot.json"
        snap.write_text(json.dumps(dict(formatVersion=3, sourceSha="synthetic", sourceDirty=True,
                                       rules=rules, rulesSha256=sha)), encoding="utf-8")
        a, b = trial(), trial(7)
        for r in (a, b):
            r["opening"].update(armor=80, resistance=70, physical=65, spell=30, attacksPerSecond=.8)
        _, historical = rp.load_trials(self.write(a, b), snap)
        self.assertTrue(historical["complete"])
        self.assertFalse(historical["rulesVerified"])
        _, bound = rp.load_trials(self.write(a, b, top=dict(header(), rulesSha256=sha)), snap)
        self.assertTrue(bound["rulesVerified"])
        with self.assertRaisesRegex(ValueError, "rulesSha256 mismatch"):
            rp.load_trials(self.write(a, b, top=dict(header(), rulesSha256="a" * 64)), snap)


if __name__ == "__main__":
    unittest.main()
