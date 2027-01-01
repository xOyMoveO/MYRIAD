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


class ArenaTests(unittest.TestCase):
    def test_roster_exact_pairs(self):
        batch = exp.arena.duels(exp.seat, "chixiao", "hanze", 371, True)
        exp.validate(batch)
        self.assertEqual(len(batch["cases"]), 380)
        pairs = set()
        for left, right in zip(batch["cases"][::2], batch["cases"][1::2]):
            self.assertEqual(right, dict(left, swap=True))
            roles = frozenset(a["hero"] for a in left["seats"])
            self.assertEqual(len(roles), 2)
            pairs.add(roles)
        self.assertEqual(len(pairs), 190)

    def test_contrast(self):
        from copy import deepcopy

        terrain = {"tempo": "CHERRY_V3", "mapSha256": "A"}
        with patch.object(exp.runner, "prepare_map", return_value=terrain):
            plan = exp.arena.team(exp.seat, exp.runner.ROSTER[0], 371, None)
        exp.validate(plan)
        base, swap, build, _, strategy, _, auto, _ = plan["cases"]
        r = {
            "rows": {a["hero"]: {"actual": {"choices": [1, 0]}} for a in base["seats"]}
        }

        def compare(case, actual=r):
            return exp.arena.contrast(base, r, case, actual)

        self.assertEqual(compare(build), "构筑对照")
        self.assertEqual(compare(strategy), "策略对照")
        self.assertEqual(compare(auto), "自主观察")
        for mismatch in [
            swap,
            dict(build, terrain={"tempo": "CLOUDFORGE_V1"}),
            dict(build, seed=372),
        ]:
            self.assertIn("失配", compare(mismatch))
        changed = deepcopy(r)
        changed["rows"]["yike"]["actual"]["choices"][0] = 2
        self.assertIn("失配", compare(build, changed))
        mixed = deepcopy(build)
        mixed["seats"][-1]["strategy"] = "poke"
        self.assertIn("失配", compare(mixed))

    def test_incomplete_duel(self):
        c = exp.arena.duels(exp.seat, "chixiao", "hanze", 371)["cases"][0]
        with self.assertRaisesRegex(ValueError, "incomplete"):
            exp.arena.validate_duel(c, {"rounds": [], "bouts": []})

    def test_missing_case_or_wrong_gate(self):
        for i in (0, 1):
            c = exp.arena.duels(exp.seat, "chixiao", "hanze", 371)["cases"][i]
            exp.arena.validate_case("duel", c)
            with self.assertRaisesRegex(ValueError, "bad match"):
                exp.arena.validate_case("duel", dict(c, seats=c["seats"][:1]))

    def test_actual_duel_bill(self):
        if __package__:
            from . import check_experiments as check
        else:
            import check_experiments as check
        sample = {
            "encoding": "chixiao:042634044001010010000",
            "belt": [1, 0, 0, 0, 0],
            "actual": {
                "hero": "chixiao",
                "gold": 644,
                "attributes": [4, 0, 4, 4, 0, 0],
                "choices": [1, 0, 1, 0, 0, 0],
            },
        }
        check.audit_draft(sample)
        for drift in [
            dict(sample, belt=[0, 1, 0, 0, 0]),
            dict(sample, actual=dict(sample["actual"], gold=-1)),
            dict(sample, actual=dict(sample["actual"], hero="shuo")),
        ]:
            with self.assertRaises(ValueError):
                check.audit_draft(drift)
