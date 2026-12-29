"""Offline regression tests for the skill copy and roster checks."""
import json
import unittest

from check_retired_roster import (
    EMBEDDED_PNG, RETIRED_IDS, ROSTER_CHECKS, audit_graphs, check_registration, retired_tokens,
)
from hero_index import ROOT, roster
from skill_text import audit_skill_text


def read(path):
    return json.loads(path.read_text(encoding="utf-8"))


class RegistrationTests(unittest.TestCase):
    def test_protected_and_retired_ids(self):
        fixture = (ROOT / ROSTER_CHECKS).read_text(encoding="utf-8")
        current = set(roster())
        self.assertFalse(check_registration(current, fixture))
        self.assertTrue(check_registration(current - {"huzuo"}, fixture))
        self.assertTrue(check_registration(current | {RETIRED_IDS[0]}, fixture))
        self.assertTrue(check_registration(current, ""))

    def test_new_registration_and_duplicate_graph(self):
        graph = {"skills": [{"role": "new", "id": f"candidate_{i}"} for i in range(8)]}
        self.assertFalse(audit_graphs("source", [graph], {"new"}))
        self.assertTrue(audit_graphs("source", [graph], {"old"}))
        graph["skills"][1]["id"] = graph["skills"][0]["id"]
        self.assertTrue(any("duplicate" in e for e in audit_graphs("JAR", [graph], {"new"})))

    def test_only_embedded_image_is_exempt(self):
        old = RETIRED_IDS[0]
        data = {"source": "data:image/png;base64,iVBORw0KGgo" + old + "A"}
        self.assertFalse(retired_tokens(EMBEDDED_PNG.sub("", json.dumps(data))))
        data["name"] = old
        self.assertEqual(retired_tokens(EMBEDDED_PNG.sub("", json.dumps(data))), {old})


class SkillTextTests(unittest.TestCase):
    def test_real_graph_and_locales(self):
        languages = {p.stem: read(p) for p in (ROOT / "src/main/resources/assets/myriad/lang").glob("*.json")}
        errors = []
        result = audit_skill_text(ROOT, languages, read, errors)
        self.assertEqual(errors, [])
        self.assertEqual(result["candidates"], 8 * len(roster()))
        self.assertGreater(result["named_keys"], 0)

    def test_legal_asymmetry_is_advisory(self):
        key = "skill.myriad.g2_qingluo_ub.desc"
        errors = []
        report = audit_skill_text(ROOT, {"zh_cn": {key: "{support0}"},
                                         "en_us": {key: "{support1} {support0} {support0}"}}, read, errors)
        self.assertEqual(errors, [])
        self.assertEqual(report["review_differences"], {key: {"en_us": ["support1"]}})

    def test_key_specific_resolvers_and_malformed_tokens(self):
        examples = {
            "g2_qingluo_ub.desc": "{support2}",
            "g2_qingluo_ub.hover.limit": "{support0}",
            "g1_yingxiao_pa.hover.summary": "{icdSeconds}",
            "g1_yingxiao_pa.hover.fields": "{trigger_marks}",
            "yike_rainbow_shell.hover.artillery": "{refraction_haste_seconds}",
            "yike_rainbow_mark.desc": "Unclosed {trigger_marks",
            "yike_rainbow_shell.desc": "Extra {range_blocks}}",
        }
        errors = []
        audit_skill_text(ROOT, {"en_us": {"skill.myriad." + key: value for key, value in examples.items()}},
                         read, errors)
        for key in examples:
            self.assertTrue(any("en_us:skill.myriad." + key + ":" in err for err in errors), key)

    def test_invalid_default_description(self):
        def changed(path):
            data = read(path)
            if path.stem == "first_group":
                data["skills"][0]["description"] += " {unbound}"
            return data

        errors = []
        audit_skill_text(ROOT, {}, changed, errors)
        self.assertTrue(any("role_rework:" in e and "unbound" in e for e in errors))


if __name__ == "__main__":
    unittest.main()
