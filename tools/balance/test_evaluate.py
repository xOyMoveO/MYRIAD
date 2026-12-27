"""Regression checks for the offline evaluation index and evidence separation."""

from contextlib import redirect_stderr, redirect_stdout
from hashlib import sha256
from html.parser import HTMLParser
from io import StringIO
import json
import os
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest

if __package__:
    from . import evaluate
    from .replay.test_ai_matches import sample
else:
    import evaluate
    from test_ai_matches import sample


EXPORT = Path(os.environ.get("MYRIAD_BALANCE_SNAPSHOT", "build/balance/balance-snapshot.json"))


class Links(HTMLParser):
    def __init__(self):
        super().__init__()
        self.paths = []

    def handle_starttag(self, tag, attrs):
        if tag == "a":
            self.paths.append(dict(attrs)["href"])


class EvidenceIndexTests(unittest.TestCase):
    def setUp(self):
        temporary = TemporaryDirectory()
        self.addCleanup(temporary.cleanup)
        self.folder = Path(temporary.name)

    def args(self, *extras):
        return evaluate.parse_args(["--snapshot", str(EXPORT), "--out", str(self.folder), *extras])

    def test_missing_and_malformed_evidence(self):
        args = self.args()
        self.assertEqual(evaluate.human_section(args, None)["state"], "pending")
        self.assertEqual(evaluate.match_section(args, None, None)["state"], "not_provided")
        self.assertEqual(evaluate.pressure_section(args)["state"], "not_provided")
        self.assertEqual(evaluate.combat_section(args)["state"], "not_provided")
        args.combat_logs = self.folder / "missing"
        invalid = evaluate.optional_section(evaluate.combat_section, args)
        self.assertEqual(invalid["state"], "invalid")
        self.assertFalse(invalid["links"])
        with redirect_stderr(StringIO()), self.assertRaises(SystemExit):
            self.args("--pressure-late", "late.jsonl")
        with redirect_stderr(StringIO()), self.assertRaises(SystemExit):
            self.args("--ai", "new.json", "--ai-baseline-snapshot", str(EXPORT))

    def test_rule_pairing_before_aggregation(self):
        def store(uid, **extra):
            path = self.folder / f"{uid}.json"
            path.write_text(json.dumps(sample(uid, **extra)), encoding="utf-8")
            return str(path)
        left = store(1, rulesSha256="a" * 64)
        right = store(2, rulesSha256="b" * 64)
        legacy = store(3)
        group = evaluate.match_section(self.args("--ai", left, right, "--ai-baseline", right), "a" * 64, "b" * 64)
        self.assertEqual(group["datasets"]["candidate"]["accepted"], 1)
        self.assertTrue(group["datasets"]["candidate"]["rulesVerified"])
        self.assertEqual(group["datasets"]["baseline"]["accepted"], 1)
        self.assertEqual(group["pairedConditions"], 1)
        old = evaluate.match_section(self.args("--ai", legacy), "a" * 64, None)
        self.assertFalse(old["datasets"]["candidate"]["rulesVerified"])
        self.assertTrue(any("相容性" in note for note in old["notes"]))
        empty = evaluate.match_section(self.args("--ai", right), "a" * 64, None)
        self.assertEqual(empty["state"], "empty")

    def test_html_escapes_input_text(self):
        attack = "<script>alert(1)</script>"
        data = {"snapshot": {"file": attack, "sourceSha": "abc", "sourceDirty": True, "rulesSha256": "sha"},
                "baseline": None, "sections": {"roster": {"summary": attack, "state": "invalid", "links": []}}}
        result = evaluate.render(data)
        self.assertNotIn(attack, result)
        self.assertIn("&lt;script&gt;", result)
        self.assertIn('href="data:,"', result)

    @unittest.skipUnless(EXPORT.is_file(), "Export a snapshot or set MYRIAD_BALANCE_SNAPSHOT")
    def test_frozen_ai_baseline_uses_its_own_rules_on_the_same_map(self):
        identity = evaluate.evaluate_roster.snapshot(EXPORT)[1]
        current = identity["rulesSha256"]
        previous = "0" * 64
        def store(uid, scenario, rules=current):
            path = self.folder / f"match-{uid}.json"
            data = sample(uid, sourceId=f"version-{uid}", rulesSha256=rules, tempo="CHERRY_V3", scenarioId=scenario)
            path.write_text(json.dumps(data), encoding="utf-8")
            return str(path)
        scenario = "imported-3v3-1234567890abcdef"
        args = self.args("--ai", store(1, scenario), "--ai-baseline", store(2, scenario),
                         store(3, "imported-3v3-fedcba0987654321"), store(4, scenario, previous),
                         "--ai-baseline-snapshot", str(EXPORT))
        result = evaluate.match_section(args, current, previous)
        baseline = result["datasets"]["baseline"]
        self.assertEqual(result["baselineSnapshotOverride"], identity)
        self.assertEqual(baseline["accepted"], 2)
        self.assertTrue(baseline["rulesVerified"])
        self.assertEqual([row["reason"] for row in baseline["excluded"]], ["rules_mismatch"])
        self.assertEqual(result["pairedConditions"], 1)
        html = evaluate.render({"snapshot": identity, "baseline": None, "sections": {"matches": result}})
        self.assertIn("AI 对局基线", html)
        self.assertNotIn(str(EXPORT.resolve()), html)
        tampered = json.loads(EXPORT.read_bytes())
        tampered["rulesSha256"] = previous
        args.ai_baseline_snapshot = self.folder / "invalid.json"
        args.ai_baseline_snapshot.write_text(json.dumps(tampered), encoding="utf-8")
        failed = evaluate.optional_section(evaluate.match_section, args, current, previous)
        self.assertEqual(failed["state"], "invalid")
        self.assertIn("rulesSha256 mismatch", failed["summary"])

    def test_external_world_cannot_receive_roster_or_index_outputs(self):
        world = self.folder / "input"
        with redirect_stderr(StringIO()), self.assertRaises(SystemExit):
            self.args("--arena-3v3", str(world / "myriad_arenas/3v3"), "--out", str(world / "reports"))
        self.assertFalse(world.exists())

    @unittest.skipUnless(EXPORT.is_file(), "Export a snapshot or set MYRIAD_BALANCE_SNAPSHOT")
    def test_map_override_is_scoped_to_three_player_income(self):
        supplied = self.folder / "input" / "myriad_arenas" / "3v3"
        supplied.mkdir(parents=True)
        reference = Path(__file__).resolve().parents[2] / "maps/cherry-rift-frontline/3v3-flat/myriad_arenas/3v3"
        for key in evaluate.economy_audit.MAP_CONFIGS:
            name = f"myriad_{key}.json"
            raw = (reference / name).read_bytes()
            if key == "match_tempo":
                raw = b'{"profile":"cherry_v3"}'
            (supplied / name).write_bytes(raw)
        args = self.args("--arena-3v3", str(supplied), "--baseline", str(EXPORT))
        result = evaluate.economy_section(args)
        self.assertEqual(result["tempo"], {"3v3": "CHERRY_V3", "5v5": "RIFT_V1"})
        self.assertEqual(result["arena3v3"]["xpPercent"], {"lane": 360, "camp": 320})
        self.assertEqual(result["arena3v3"]["configSha256"],
                         {p.name: sha256(p.read_bytes()).hexdigest() for p in supplied.glob("*.json")})
        self.assertNotIn(str(supplied), json.dumps(result))
        data = json.loads((args.out / "economy/economics.json").read_text(encoding="utf-8"))
        self.assertEqual(data["candidate"]["profiles"]["3v3"], data["baseline"]["profiles"]["3v3"])
        standard = evaluate.economy_audit.audit(EXPORT)
        self.assertEqual(data["candidate"]["identity"], standard["identity"])
        # The on-disk ledger has JSON string keys for integer purchase ranks.
        self.assertEqual(data["candidate"]["profiles"]["5v5"], json.loads(json.dumps(standard["profiles"]["5v5"])))
        self.assertIsNone(args.distance)
        self.assertIsNone(args.ai)
        self.assertIsNone(args.pressure)
        args.arena_3v3 = self.folder
        self.assertEqual(evaluate.optional_section(evaluate.economy_section, args)["state"], "invalid")

    @unittest.skipUnless(EXPORT.is_file(), "Export a snapshot or set MYRIAD_BALANCE_SNAPSHOT")
    def test_snapshot_only_generates_versioned_local_reports(self):
        with redirect_stdout(StringIO()):
            status = evaluate.main(["--snapshot", str(EXPORT), "--out", str(self.folder)])
        self.assertEqual(status, 0)
        manifest = json.loads((self.folder / "manifest.json").read_text(encoding="utf-8"))
        self.assertIsNone(manifest["baseline"])
        self.assertFalse(manifest["settings"]["externalArena3v3"])
        self.assertIsNone(manifest["sections"]["economy"]["arena3v3"])
        roster = manifest["sections"]["roster"]
        self.assertEqual(roster["coverage"]["cases"], 3072)
        unmodeled = [r["id"] for r in json.loads(EXPORT.read_bytes())["rules"]["roles"] if r["id"] in {"jie", "qinuo", "yinzhe", "huzuo"}]
        self.assertEqual(roster["coverage"]["unmodeledRoles"], unmodeled)
        self.assertEqual(roster["state"], "partial" if unmodeled else "available")
        self.assertEqual(set(manifest["sections"]["economy"]["coverage"]), {"3v3", "5v5"})
        self.assertEqual(manifest["sections"]["human"]["state"], "pending")
        paths = Links()
        paths.feed((self.folder / "index.html").read_text(encoding="utf-8"))
        expected = {"manifest.json"}
        for section in manifest["sections"].values():
            for item in section["links"]:
                data = (self.folder / item["path"]).read_bytes()
                self.assertEqual(item["sha256"], sha256(data).hexdigest())
                expected.add(item["path"])
        self.assertEqual(set(paths.paths), expected)


if __name__ == "__main__":
    unittest.main()
