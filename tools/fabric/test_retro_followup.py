"""Offline regression for PR drift, phase-specific evidence and historical selection gaps."""
import json
from pathlib import Path
import tempfile
from types import SimpleNamespace
import unittest
from unittest.mock import patch

import doc_scope
import journeys
import phase_checks
import pr_guard
import sync_progress


class GuardTests(unittest.TestCase):
    def test_state_or_revision_drift_prevents_write(self):
        pin = dict(number=603, state="open", draft=True, branch="feature", target="main",
                   head="1" * 40, base="2" * 40, source=pr_guard.REPO)
        with tempfile.TemporaryDirectory() as folder:
            file = Path(folder) / "snapshot"
            file.write_text(json.dumps(dict(remote=pin, local=pin["head"])))
            args = SimpleNamespace(number=603, file=file, action="edit", body=file, title="new")
            for key, value in (("state", "merged"), ("draft", False), ("branch", "other"),
                               ("target", "parent"), ("head", "3" * 40), ("base", "4" * 40)):
                with self.subTest(field=key), patch.object(pr_guard, "git", return_value=pin["head"].encode()), \
                        patch.object(pr_guard, "current", side_effect=[pin, dict(pin, **{key: value})]), \
                        patch.object(pr_guard.subprocess, "run") as write, self.assertRaises(ValueError):
                    pr_guard.execute(args)
                write.assert_not_called()


class PhaseTests(unittest.TestCase):
    def test_early_activation_and_variant(self):
        key = "P1.open.强化.cherry"
        trace = "[realmfall-live] activated Sky City match=id cherry=true strong=true at=4166 buildTicks=86"
        self.assertEqual(phase_checks.activation_ticks(trace + "\n" + trace.replace("4166", "4200")), {key: 4166})
        self.assertEqual(phase_checks.activation_ticks("[realm-match] scene=sky strong=false cherry=false activation=4191"),
                         {"P1.open.常规.cloudforge": 4191})
        item = dict(test_id=key, kind="automated", status="current", result="passed", evidence_commit="abcdef12",
                    artifacts=["trial.log"], run_id="trial", observation={"actual": "open", "first_open_tick": 4166})
        rules = [dict(match="首次开放", evidence_ids=[key])]
        issue = dict(number=564, body="- [ ] 首次开放")
        for tick in (4166, 4191, 4200, 5999, 6000):
            item["observation"]["first_open_tick"] = tick
            change = sync_progress._evaluate_checkbox_updates(issue, {"sections": {"automated": [item]}}, rules)
            self.assertEqual(change["changed"], tick >= 6000)
        rows = phase_checks.matrix(564, {"P1.ramps.强化.cherry": item})
        states = {r["id"]: r["status"] for r in rows}
        self.assertEqual(states["P1.ramps.强化.cherry"], "current")
        for missing in ["P1.ramps.强化.cloudforge", "P1.islands.强化.cherry", "P1.statue.强化.cherry"]:
            self.assertEqual(states[missing], "missing")

    def test_first_batch_uses_armed_variant_only(self):
        arm = "[realmfall-live] armed Sky City match=id cherry=true strong=true"
        start = "[realmfall-live] activated GARDENS match=id cherry=true strong=false at=6014"
        other = start.replace("GARDENS", "TEMPLE").replace("6014", "12049")
        self.assertEqual(phase_checks.activation_ticks(start), {})
        self.assertEqual(phase_checks.activation_ticks(arm+"\n"+other), {})
        self.assertEqual(phase_checks.activation_ticks(arm+"\n"+start+"\n"+other), {"P1.open.强化.cherry": 6014})

    def test_manual_or_skipped_not_eligible(self):
        for row in phase_checks.matrix(564, {}):
            self.assertEqual(phase_checks.evaluate(row, {"status": "skipped", "result": "skipped"}), "skipped")
            if row["category"] == "手感":
                self.assertEqual(phase_checks.evaluate(row, dict(status="current", result="passed",
                                 evidence_commit="abc", artifacts=["report"], run_id="id")), "pending_manual")


class SelectionTests(unittest.TestCase):
    def test_direct_file_selection(self):
        for path, case in (("network/RoomProtocol", "room"), ("client/gui/lobby/RoomScreen", "room"),
                           ("network/payload/MatchReportPayload", "results"), ("game/realm/SkyLiveSession", "realm"),
                           ("character/skills/jie/JieWallPhase", "hero-jie")):
            self.assertIn(case, journeys.select(["src/main/java/com/myriad/" + path + ".java"]))
        for name in ("RoomScreen", "QueueLobby", "WaitingRoom", "MatchControl"):
            self.assertIn("editor", journeys.select([f"src/main/java/com/myriad/game/{name}.java"]))
        self.assertTrue({"jie_arts", "jie_rift"}.issubset(journeys.FILTERS["hero-jie"]))
        for tests in journeys.FILTERS.values():
            self.assertTrue(set(tests).issubset(journeys.AVAILABLE))

    def test_doc_scope(self):
        for path, term, created in (("game/arena/MatchArena", "房间席位", False),
                                    ("character/skills/jie/JieBlade", "普攻命中容错", False),
                                    ("game/realm/new_trial/Start", "诸界降临", True)):
            terms, adrs, notes = doc_scope.scope(["src/main/java/com/myriad/" + path + ".java"])
            self.assertIn(term, terms)
            self.assertTrue(adrs)
            self.assertEqual(any("新增目录" in n for n in notes), created)
            self.assertTrue(list(doc_scope.definitions(terms)))


if __name__ == "__main__":
    unittest.main()
