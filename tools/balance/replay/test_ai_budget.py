"""Synthetic full-match fixtures only. No Gradle, world or real server is involved."""
from contextlib import redirect_stderr, redirect_stdout
from copy import deepcopy
import io
import json
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch

if __package__:
    from . import ai_budget, ai_matches as stats, run_ai_matches as runner
    from .test_ai_coordination import example, sha
    from .test_ai_matches import arena_info, log_text
else:
    import ai_budget
    import ai_matches as stats
    import run_ai_matches as runner
    from test_ai_coordination import example, sha
    from test_ai_matches import arena_info, log_text


def fixture(uid, profile):
    game, frames = example(uid, source=sha(b"source"))
    # Keep the first tower and crystal at the same events, ten seconds later than the short fixture.
    frames.insert(1, deepcopy(frames[1]))
    for i, frame in enumerate(frames):
        n = i * 200 + 1
        normal, busy, level, changes = n, 0, 0, 0
        if profile != "control" and i:
            normal, busy, level, changes = 7, 8, 2, 2
            if profile == "recovery" and n > 2440:
                normal, busy, level, changes = 7 + n - 2439, 28, 0, 4
        heavy = profile == "sustained" or profile == "recovery" and n <= 2400
        frame.update(tick=n+199, elapsedSec=i*10, budgetProfile=profile,
                     aiBudget=dict(serverSamples=n, normalTicks=normal, busyTicks=busy, criticalTicks=n-normal-busy,
                                   pressureLevel=level, transitions=changes, effectiveTickBudgetNanos=1500000-level*500000,
                                   lastWorkNanos=60_000_000 if heavy else 20_000_000,
                                   targetNanos=50_000_000, planningDeferrals=0, fairGrants=0))
    for s in game["seats"]:
        s.update(aliveTicks=s["aliveTicks"] + 200, buildName=stats.HERO_BUILDS[s["hero"]][1])
    game.update(budgetProfile=profile, aiBudget=frames[-1]["aiBudget"], elapsedTicks=2600, durationSeconds=130,
                firstTowerTick=1800, crystalTick=2600, matchAiPerf=dict(samples=2601, degradedCalls=0))
    return game, frames


class Budget(unittest.TestCase):
    def setUp(self):
        root = Path(self.enterContext(tempfile.TemporaryDirectory()))
        # Fake launchers have no JVMs. Do not inspect live sessions or reserve their slot.
        self.enterContext(patch.object(runner.session_capacity, "owned_processes", return_value=set()))
        self.enterContext(patch.object(runner.session_capacity, "_record", return_value=root / "slot.json"))

    def test_profiles_only_offered_in_budget_panel(self):
        ids = runner.ROSTER[2]
        with redirect_stdout(io.StringIO()) as output:
            runner.main(["--panel", "budget", "--budget-profile", "recovery", "--heroes", ids, "--swap",
                         "--seed", "-9", "--builds", "BAABAB", "--dry-run", "--output", "unused"])
        plan, = json.loads(output.getvalue())["cases"]
        self.assertEqual(plan, runner.Case(ids, -9, "normal", "normal", True, profile="recovery").record())
        with self.assertRaises(SystemExit), redirect_stderr(io.StringIO()):
            runner.main(["--panel", "single", "--budget-profile", "control", "--dry-run", "--output", "unused"])

    def test_observed_load_and_recovery_are_required(self):
        for profile in runner.BUDGET_PROFILES:
            game, frames = fixture(1, profile)
            with self.assertRaisesRegex(ValueError, "mismatched_budget_profile"):
                stats.validate(game, budget_profile="unrequested")
            frames[2]["budgetProfile"] = "other"
            with self.assertRaisesRegex(ValueError, "inconsistent_budget_trace"):
                ai_budget.measure(game, frames)
        game, frames = fixture(1, "recovery")
        frames[-1]["aiBudget"]["pressureLevel"] = 1
        with self.assertRaisesRegex(ValueError, "missing_recovery"):
            ai_budget.measure(game, frames)
        game, frames = fixture(1, "sustained")
        frames[3]["aiBudget"]["pressureLevel"] = 0
        with self.assertRaisesRegex(ValueError, "missing_sustained_pressure"):
            ai_budget.measure(game, frames)
        game, frames = fixture(1, "control")
        frames[2]["aiBudget"]["lastWorkNanos"] = 1_665_709
        with self.assertRaisesRegex(ValueError, "mismatched_budget_input"):
            ai_budget.measure(game, frames)

    def test_map_roundtrip_quarantine_and_tamper_detection(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        root, out = Path(tmp.name), Path(tmp.name) / "batch"
        snapshot = root / "balance-snapshot.json"
        snapshot.write_text(json.dumps({"rules": {}, "rulesSha256": sha(b"{}")}))
        arenas = [arena_info(f"{i:012x}") for i in (1, 2, 3)]

        def launch(cmd, log, timeout):
            profile = next(a.split("=")[1] for a in cmd if a.startswith("-PaiBudgetProfile="))
            i = runner.BUDGET_PROFILES.index(profile)
            info = arenas[i]
            self.assertIn("-PaiMapRun=" + info["runId"], cmd)
            game, frames = fixture(i+1, profile)
            game.update(scenarioId=info["scenarioId"], tempo=info["tempo"])
            directory = root / info["runDir"] / "outputs" / "ai-telemetry"
            directory.mkdir(parents=True)
            path = directory / f"match-{i+1:08x}-summary.json"
            path.write_text(json.dumps(game))
            path.with_name(f"match-{i+1:08x}-timeline.jsonl").write_text("".join(json.dumps(f)+"\n" for f in frames))
            log.write_text(f'[ai-map] scenario={info["scenarioId"]} tempo=CHERRY_V3 mapSha256={info["mapSha256"]} '
                           f'chunks=374 probes=32\n[ai-full-builds] builds=BBBBBB\n[ai-full-budget] profile={profile} '
                           f'samples=2601 heavySamples={(0,2601,2400)[i]} workMs=20/60 targetMs=50\n'
                           + log_text(path).replace("crystal=2400", "crystal=2600"))
            (log.parent/"report.xml").write_text('<testsuite><testcase name="myriad:ai_full_match"/></testsuite>')
            return 0

        with patch.object(runner, "ROOT", root), patch.object(runner, "SNAPSHOT", snapshot), \
                patch.object(runner, "launch", launch), patch.object(runner, "prepare_map", side_effect=arenas), \
                patch.object(runner, "fingerprint", return_value=sha(b"source")), redirect_stdout(io.StringIO()):
            result = runner.main(["--panel", "budget", "--output", str(out), "--world", str(root/"world"),
                                  "--builds", "BBBBBB"])
        self.assertEqual(result, 0)
        self.assertFalse((out/"ai-matches.json").exists())
        self.assertFalse((out/"summaries").exists())
        report = ai_budget.audit(out)
        self.assertEqual(report, json.loads((out/"ai-budget.json").read_bytes()))
        self.assertEqual(report["matches"][2]["firstNormalObservationAfterRelease"], 2600)
        coverage = stats.build([out/"budget-summaries/*.json", out/"runs/*/runtime-summary.json"])["candidate"]["coverage"]
        self.assertEqual(coverage["accepted"], 0)
        self.assertEqual([row["reason"] for row in coverage["excluded"]], ["synthetic_budget_experiment"]*6)
        for name, old, new in (("game.log", "heavySamples=2400", "heavySamples=0"),
                               ("timeline.jsonl", "recovery", "control"), ("report.xml", "ai_full_match", "other")):
            path = next(out.glob("runs/*recovery/" + name))
            original = path.read_text()
            path.write_text(original.replace(old, new))
            with self.assertRaises(ValueError):
                ai_budget.audit(out)
            path.write_text(original)


if __name__ == "__main__":
    unittest.main()
