"""Fault injection against the experiment ledger, no client or server required."""

import json
import subprocess
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

if __package__:
    from . import experiments as exp
else:
    import experiments as exp


class LedgerTests(unittest.TestCase):
    def setUp(self):
        self.plan = exp.windows("qingluo", "chixiao", 371, False)
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.out = Path(tmp.name)

    def test_screen(self):
        plan = exp.windows("hanze", "luoxia", 22, True)
        exp.validate(plan)
        self.assertEqual(len(plan["cases"]), 240)
        self.assertEqual(
            {c["actor"]["mask"] for c in plan["cases"] if "mask" in c["actor"]},
            set(range(8)),
        )
        self.assertEqual({c["level"] for c in plan["cases"]}, {4, 12, 15, 20})

    def test_budget_holdout_and_duplicates(self):
        exp.validate(dict(self.plan, initial=4))
        for bad in (
            dict(self.plan, initial=3),
            dict(self.plan, holdout=[{"seed": 371}]),
            dict(self.plan, cases=self.plan["cases"] * 2),
        ):
            with self.assertRaises(ValueError):
                exp.validate(bad)

    @patch.object(exp, "report")
    @patch.object(exp, "source", return_value={"commit": "baseline"})
    @patch.object(exp, "execute")
    def test_resume(self, execute, source, report):
        result = ({"damage": 0}, {"file": "rules", "sha256": exp.digest(b"{}")})

        def run():
            exp.run(self.plan, self.out, 10, 2)

        def read():
            return json.loads((self.out / "manifest.json").read_text())

        execute.side_effect = [
            result,
            KeyboardInterrupt(),
            subprocess.TimeoutExpired("server", 1),
            result,
            result,
        ]
        with self.assertRaises(KeyboardInterrupt):
            run()
        self.assertEqual(read()["samples"][1]["status"], "interrupted")
        (self.out / "rules").write_bytes(b"{}")
        with self.assertRaises(subprocess.TimeoutExpired):
            run()
        run()
        rows = read()["samples"]
        self.assertEqual([len(r["attempts"]) for r in rows[:4]], [1, 3, 1, 0])
        self.assertEqual(
            [t["status"] for t in rows[1]["attempts"]],
            ["interrupted", "timeout", "valid"],
        )
        source.return_value = {"commit": "drift"}
        with self.assertRaisesRegex(ValueError, "source"):
            run()
        source.return_value = {"commit": "baseline"}
        self.plan["cases"][0]["seed"] += 2
        with self.assertRaisesRegex(ValueError, "conditions"):
            run()
        self.plan["cases"][0]["seed"] -= 2
        (self.out / "runs/0001-1/added").touch()
        with self.assertRaisesRegex(ValueError, "evidence"):
            run()
        self.assertEqual(execute.call_count, 5)

    def test_require_exact_test(self):
        for xml in [
            "<testsuite/>",
            '<testsuite><testcase name="myriad:ai_candidates"><failure/></testcase></testsuite>',
        ]:
            (self.out / "report.xml").write_text(xml)
            with self.assertRaises(ValueError):
                exp.verify(self.out, "ai_candidates", "uid")

    def test_rank_within_stratum(self):
        metrics = {
            "branches": 1,
            "visibleTicks": 80,
            "damageTicks": 3,
            "damage": 0,
            "pressureLoss": 0,
            "absorbed": 25,
            "hpRestored": 0,
            "controlledTicks": 0,
            "manaLeft": 560,
            "alive": True,
        }
        cases = self.plan["cases"]
        lines = exp.window_report(
            [
                (cases[0], metrics),
                (cases[1], dict(metrics, absorbed=15)),
                (cases[2], dict(metrics, damage=800)),
                (cases[3], metrics),
            ]
        )
        self.assertEqual(sum("暂不入围" in line for line in lines), 1)
        self.assertIn("starter", next(line for line in lines if "暂不入围" in line))
        self.assertEqual(sum("没有可比候选" in line for line in lines), 2)
