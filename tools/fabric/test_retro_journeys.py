"""Offline checks for journey selection and evidence. No Gradle or client is started."""
import contextlib
import io
import json
import os
from pathlib import Path
import subprocess
import tempfile
import unittest
from unittest.mock import patch

import journeys


class JourneyTests(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name).resolve()

    def test_entry_points(self):
        for path, expected in (
                ("client/firstperson/hand/SpiritBellPoseTracker.java", ["client"]),
                ("client/render/HeroGarbMotion.java", ["client"]),
                ("client/gui/lobby/AiLobbyScreen.java", ["editor"]),
                ("client/gui/lobby/SkillDiagram.java", ["client", "archive"]),
                ("client/gui/polish/PolishButton.java", ["client", "editor", "archive"]),
                ("game/ai/engine/AiNavigator.java", ["ai"]),
                ("client/TowerHudCapture.java", ["spawn"])):
            with self.subTest(path=path):
                name = "src/main/java/com/myriad/" + path
                plan = journeys.select([name, name.replace("/", "\\")])
                self.assertEqual(list(plan), expected)
        self.assertEqual(list(journeys.select(["maps/cherry-rift-frontline/3v3-frontline/release.json"])),
                         ["ai", "spawn"])
        self.assertFalse(journeys.select(["docs/README.md"]))

    def test_diff_includes_new_files_and_both_ends_of_rename(self):
        def git(*args):
            subprocess.run(["git", *args], cwd=self.root, capture_output=True, check=True)

        git("init")
        old = "src/client/gui/lobby/AiLobbyScreen.java"
        new = "src/client/gui/lobby/HeroArchiveScreen.java"
        other = "src/client/gui/lobby/LobbyScreen.java"
        (self.root / old).parent.mkdir(parents=True)
        (self.root / old).write_text("version")
        git("add", old)
        git("-c", "user.name=Test", "-c", "user.email=test@example.invalid", "-c", "commit.gpgsign=false",
            "commit", "-m", "initial")
        git("mv", old, new)
        (self.root / other).write_text("untracked")
        self.assertEqual(journeys.changed_files("HEAD", self.root), sorted([old, new, other]))

    def test_plan_only(self):
        with patch.object(journeys, "run") as launch, contextlib.redirect_stdout(io.StringIO()):
            self.assertEqual(journeys.main(["--case", "spawn", "--allow-release"]), 0)
            launch.assert_not_called()

    def test_evidence_must_be_ordered_and_complete(self):
        for name in ("editor", "archive", "spawn"):
            with self.subTest(name=name):
                markers = journeys.CASES[name].markers
                journeys.verify(name, "\n".join(markers), self.root)
                for missing in (markers[1:], reversed(markers), markers[:-1]):
                    with self.assertRaises(ValueError):
                        journeys.verify(name, "\n".join(missing), self.root)

    def test_ai_logs_and_xml_results_must_match_the_same_run(self):
        log = """[1/1] myriad:ai_fair_vision_micro
  PASS 8.74s  build/reports/fabric-ci/ai_fair_vision_micro/stdout.txt
[1/1] myriad:ai_frontline
  PASS 6.14s  build/reports/fabric-ci/ai_frontline/stdout.txt
Fabric isolated GameTests: 2/2 passed. Reports: build/reports/fabric-ci (run archive: build/reports/fabric-ci/runs/trial)
"""
        rows = [{"run_id": "trial", "filter": "myriad:" + name, "passed": True, "xml_testcases": 1}
                for name in ("ai_fair_vision_micro", "ai_frontline")]
        path = self.root / "ai.json"
        path.write_text(json.dumps(rows))
        journeys.verify("ai", log, self.root)
        journeys.verify("ai", log.replace("runs/trial", r"runs\trial"), self.root)
        for invalid in ({"run_id": "stale"}, {"filter": "another"}, {"passed": False}, {"xml_testcases": 0}):
            path.write_text(json.dumps([rows[0], {**rows[1], **invalid}]))
            with self.assertRaises(ValueError):
                journeys.verify("ai", log, self.root)

    def test_motion_checks_cannot_silently_disappear(self):
        checks = {name: {"passed": True, "assertions": 1} for name in journeys.CLIENT_CHECKS}
        log = "[MYRIAD-CLIENT-CHECKS] PASS: 50 assertions"
        path = self.root / "client.json"
        path.write_text(json.dumps({"passed": True, "checks": checks}))
        journeys.verify("client", log, self.root)
        del checks["hero_garbs"]
        path.write_text(json.dumps({"passed": True, "checks": checks}))
        with self.assertRaisesRegex(ValueError, "hero_garbs"):
            journeys.verify("client", log, self.root)

    def run_cases(self, names, log="", exit_code=0):
        def fake(cmd, *, cwd, env, stdout, stderr):
            self.assertNotIn("MYRIAD_TOWER_CAPTURE", env)
            self.assertEqual(env["MYRIAD_CAPACITY_WAIT"], "60")
            self.assertEqual(env["MYRIAD_AI_EDITOR"], "1")
            stdout.write(log.encode())
            return subprocess.CompletedProcess(cmd, exit_code)

        ambient = {"MYRIAD_TOWER_CAPTURE": "frontline", "MYRIAD_CAPACITY_WAIT": "60"}
        with patch.object(journeys, "ROOT", self.root), patch.dict(os.environ, ambient), \
                patch.object(journeys.evidence, "collect_provenance", return_value={"commit": "fixture"}), \
                patch.object(journeys.subprocess, "run", side_effect=fake) as launch, \
                contextlib.redirect_stdout(io.StringIO()), contextlib.redirect_stderr(io.StringIO()):
            status = journeys.run({name: [] for name in names}, False)
        report = next(self.root.rglob("journeys.json"))
        return status, launch.call_count, json.loads(report.read_text())["journeys"]

    def test_no_implicit_map_and_no_leaked_flags(self):
        log = "\n".join(journeys.CASES["editor"].markers)
        status, count, rows = self.run_cases(["editor", "spawn"], log)
        self.assertEqual((status, count), (2, 1))
        self.assertEqual(rows["spawn"]["status"], "deferred")
        self.assertEqual(rows["editor"]["status"], "passed")

    def test_wrong_smoke_branch_is_a_failure_and_is_retained(self):
        status, count, rows = self.run_cases(["editor", "archive"], "unrelated smoke PASS")
        self.assertEqual((status, count), (1, 1))
        self.assertEqual(rows["editor"]["status"], "failed")
        self.assertEqual(rows["archive"]["status"], "pending")
        self.assertEqual(next(self.root.rglob("editor.log")).read_text(), "unrelated smoke PASS")

    def test_failure_after_pass_marker(self):
        status, _, rows = self.run_cases(["editor"], "\n".join(journeys.CASES["editor"].markers), 1)
        self.assertEqual((status, rows["editor"]["status"]), (1, "failed"))


if __name__ == "__main__":
    unittest.main()
