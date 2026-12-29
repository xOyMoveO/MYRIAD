"""Check editor conversion without starting a server or requiring a browser."""

import json
import os
from pathlib import Path
import unittest
from unittest.mock import patch

if __package__:
    from . import build_role_editor as editor
else:
    import build_role_editor as editor


EXPORT = Path(os.environ.get("MYRIAD_BALANCE_SNAPSHOT", editor.SNAPSHOT))


class EditorChecks(unittest.TestCase):
    def test_invalid_snapshot_rejected(self):
        for version in (3, 99):
            with self.assertRaises(ValueError):
                editor.editor_data({"formatVersion": version, "rules": {}, "rulesSha256": "bad"}, {})

    def test_linear_growth_only(self):
        self.assertEqual(editor.attribute({"value": .1}), {"base": .1, "growth": 0, "fixed": True})
        curve = [.5 + .015 * i for i in range(20)]
        self.assertEqual(editor.attribute({"value": curve})["growth"], .015)
        curve[19] = .9
        with self.assertRaises(ValueError):
            editor.attribute({"value": curve, "source": "test"})

    def test_scythe_uses_first_outer_edge_hit(self):
        role = {"id": "jie", "attributes": {"physicalAttack": {"value": [65 + i for i in range(20)]},
                                              "spellPower": {"value": 30}},
                "basicAttack": {"id": "scythe", "rawDamage": {"value": 65},
                                "edge": {"value": {"handle": .6, "third": 1.15, "rift": 1.3}}},
                "skills": []}
        result = editor.role_data(role, {"character.myriad.jie": "听虚·界"})
        self.assertEqual(result["basicAttack"], {"id": "scythe", "spellScaling": None, "physicalScaling": 1})
        role["basicAttack"]["rawDamage"]["value"] = 65 * .6
        with self.assertRaises(ValueError):
            editor.role_data(role, {"character.myriad.jie": "听虚·界"})

    def test_render_and_data_escaping(self):
        template = '<script>\nconst DATA = {};\n</script>'
        data = {"name": "</script><test>\u2028\u2029"}
        html = editor.render(template, data)
        self.assertEqual(html.count("</script>"), 1)
        self.assertEqual(json.loads(editor.PAYLOAD.search(html).group(1)), data)
        self.assertEqual(editor.render(html, data), html)
        with self.assertRaises(ValueError):
            editor.render(template + template, data)

    def test_weight_affects_every_term_once(self):
        raw = dict(kind="physical", base=30, rankGrowth=10, scale=.5, scaleGrowth=.25,
                   scaling="bonus_physical", weight=.4, maxHitsPerTarget=3)
        f = editor.formula("test", dict(type="damage", rule=dict(value=raw, condition="test")), {})
        self.assertEqual(f["maxHits"], 3)
        self.assertFalse(f["byLevel"])
        # Rank three, 25 bonus AD, one hit.
        self.assertAlmostEqual(f["base"] + 2 * f["rankGrowth"] + (f["scale"] + 2 * f["scaleGrowth"]) * 25, 30)

    def test_clock_domain_and_zero(self):
        rules = {"unit": "ticks", "condition": "test", "clock": "action_tick"}
        self.assertEqual(editor.parameter("windup", 17, rules)["unit"], "action_seconds")
        self.assertEqual(editor.parameter("windup", 17, rules)["value"], .85)
        cases = [dict(rules, value=0, status="zero", rank=1), dict(rules, value=20, status="defined", rank=2)]
        self.assertEqual([(p["id"], p["value"]) for p in editor.parameters("recast", cases, {})],
                         [("recast.r1", 0), ("recast.r2", 1)])


@unittest.skipUnless(EXPORT.is_file(), "Run exportBalanceSnapshot for full editor coverage")
class EditorSnapshotChecks(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.snapshot = json.loads(EXPORT.read_bytes())
        cls.data = editor.editor_data(cls.snapshot, json.loads(editor.LANGUAGE.read_bytes()))
        cls.roles = {r["id"]: r for r in cls.data["roles"]}
        cls.skills = {s["id"]: s for r in cls.roles.values() for s in r["skills"]}

    def test_each_exported_role_and_skill(self):
        for role in self.snapshot["rules"]["roles"]:
            output = self.roles[role["id"]]
            for name, raw in role["attributes"].items():
                field = output["attrs"][name]
                for i, expected in enumerate(raw["value"] if isinstance(raw["value"], list) else [raw["value"]]):
                    self.assertAlmostEqual(field["base"] + field["growth"] * i, expected)
            for skill in role["skills"]:
                data = self.skills[skill["id"]]
                self.assertNotIn("{", data["description"])
                keys = [p["id"] for p in data["params"]]
                self.assertEqual(len(keys), len(set(keys)))
                for effect in skill["effects"]:
                    key = effect["id"].removeprefix(skill["id"] + ".")
                    if effect["rule"]["status"] == "missing_input":
                        self.assertIn(key, data["missing"])
                    elif effect["rule"]["status"] in {"defined", "zero"}:
                        self.assertTrue(any(p == key or p.startswith(key + ".") for p in keys)
                                        or any(f["id"] == key for f in data["formulas"]), effect["id"])

    def test_first_hit_and_ranked_parameters(self):
        for hero, scale, skill, keys in (
                ("huzuo", .8, "huzuo_duet", {"twins.r1.interval", "twins.r5.interval"}),
                ("qinuo", .15, "qinuo_authorize", {"orbit.r1.flat", "orbit.r5.flat"})):
            self.assertAlmostEqual(self.roles[hero]["basicAttack"]["physicalScaling"], scale)
            self.assertTrue(keys.issubset(p["id"] for p in self.skills[skill]["params"]))

        exit_rule = next(p for p in self.skills["qinuo_armor"]["params"] if p["id"] == "orbit.r1.exitOnShieldLoss")
        self.assertEqual((exit_rule["type"], exit_rule["value"]), ("text", "true"))

    def test_stack_and_array_units(self):
        def params(skill):
            return {p["id"]: p for p in self.skills[skill]["params"]}
        for skill, field in (("g2_chixiao_ma", "shield_max_hp_per_valor"), ("g2_qingluo_ma", "refresh_ratio"),
                             ("g2_hanze_ma", "splash_limit"), ("g2_hanze_pa", "refund_interval")):
            raw = next(e["rule"] for role in self.snapshot["rules"]["roles"]
                       for s in role["skills"] for e in s["effects"] if e["id"] == f"{skill}.{field}")
            actual = params(skill)[field]
            self.assertEqual(actual["value"] * (20 if raw["unit"] == "ticks" else 1), raw["value"])
        self.assertTrue(self.skills["rivet_tactical_anchor"]["zeroRank"])
        self.assertTrue(any(f["byLevel"] for f in self.skills["g2_qingluo_n2"]["formulas"]))

    def test_historical_rules_do_not_inherit_current_skill_text(self):
        with patch.object(editor, "SNAPSHOT", Path("missing-local-export.json")):
            page = editor.paired_editor(EXPORT)
        self.assertEqual(self.data["rulesSha256"], page["rulesSha256"])
        self.assertTrue(all("已隐藏" in sk["description"] for role in page["roles"] for sk in role["skills"]))


if __name__ == "__main__":
    unittest.main()
