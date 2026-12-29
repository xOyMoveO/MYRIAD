"""Offline PR stack regression tests. All Git objects are local to a temporary repository."""
from contextlib import redirect_stderr, redirect_stdout
import io
import json
import os
from pathlib import Path
import subprocess
import tempfile
import unittest
from unittest.mock import patch

import pr_stack as audit


def green():
    return [{"name": name, "status": "COMPLETED", "conclusion": "SUCCESS"} for name in audit.REQUIRED]


def pr(number, base, head, merged, branch="main"):
    return dict(number=number, state="MERGED", headRefName=f"feature-{number}", headRefOid=head,
                baseRefName=branch, baseRefOid=base, mergeCommit={"oid": merged},
                mergedAt="2026-01-01T00:00:10Z", statusCheckRollup=green())


class StackTests(unittest.TestCase):
    def setUp(self):
        work = tempfile.TemporaryDirectory()
        self.addCleanup(work.cleanup)
        self.replace(audit, "ROOT", Path(work.name))
        self.env = {"PATH": os.environ["PATH"], "HOME": work.name, "GIT_CONFIG_NOSYSTEM": "1",
                    "GIT_AUTHOR_NAME": "test", "GIT_COMMITTER_NAME": "test",
                    "GIT_AUTHOR_EMAIL": "test@example.org", "GIT_COMMITTER_EMAIL": "test@example.org"}
        self.git("init", "--quiet")
        self.base = self.commit({"old": "deleted", "registry": "A"})
        self.files = {"module": "feature", "registry": "A\nregister(B)"}
        self.head = self.commit(self.files, self.base)
        self.merged = self.commit(self.files, self.base)
        self.first = pr(1, self.base, self.head, self.merged)
        self.stack = {1: self.first}
        self.info = self.replace(audit, "pr_info", side_effect=self.stack.get)
        self.tip = self.replace(audit, "main_tip", return_value=self.merged)
        self.ci = self.replace(audit, "main_checks", return_value=audit.checks(green()))
        self.assertions = {1: [("module", None), ("registry", "register(B)"), ("old", None)]}

    def replace(self, obj, name, *args, **kwargs):
        edit = patch.object(obj, name, *args, **kwargs)
        self.addCleanup(edit.stop)
        return edit.start()

    def git(self, *args, data=""):
        return subprocess.check_output(["git", *args], cwd=audit.ROOT, input=data, env=self.env, text=True).strip()

    def commit(self, files, *ancestors):
        self.count = getattr(self, "count", 0) + 1
        entries = []
        for path, text in files.items():
            blob = self.git("hash-object", "-w", "--stdin", data=text)
            entries.append(f"100644 blob {blob}\t{path}\n")
        tree = self.git("mktree", data="".join(entries))
        parents = [arg for ref in ancestors for arg in ("-p", ref)]
        return self.git("commit-tree", tree, *parents, "-m", f"step {self.count}")

    def report(self):
        return audit.audit(list(self.stack), self.assertions)

    def test_squash_and_delete_are_proved_by_content(self):
        self.assertNotEqual(self.head, self.merged)
        self.assertTrue(self.report()["verified"])
        self.tip.return_value = self.commit(dict(self.files, old="back"), self.merged)
        result = self.report()
        self.assertFalse(result["verified"])
        self.assertEqual(result["prs"][0]["different"], ["old"])

    def test_cross_merge_checks_each_best_ancestor(self):
        left = self.commit({"left": "a"}, self.base)
        right = self.commit({"right": "b"}, self.base)
        files = {"left": "a", "right": "b"}
        base = self.commit(files, left, right)
        head = self.commit(dict(files, item="c"), right, left)
        merged = self.commit(dict(files, item="c"), base, head)
        self.stack[1] = pr(1, base, head, merged)
        self.tip.return_value = merged
        self.assertions.clear()
        report = self.report()
        self.assertTrue(report["verified"])
        self.assertCountEqual(report["prs"][0]["mergeBases"], [left, right])
        self.assertEqual(report["prs"][0]["paths"], ["item", "left", "right"])

    def test_regression_on_main_despite_merge_ancestry(self):
        self.tip.return_value = self.commit(dict(self.files, registry="A"), self.merged)
        report = self.report()
        self.assertFalse(report["verified"])
        row = report["prs"][0]
        self.assertEqual(row["route"], "main")
        self.assertEqual(row["atMergeDifferent"], [])
        self.assertEqual(row["different"], ["registry"])
        self.assertEqual(row["assertions"][1]["result"], "text missing in main")

    def test_reject_typo_or_unrelated_registration(self):
        self.assertions[1] = [("typo", None), ("registry", "register(C)")]
        report = self.report()
        self.assertFalse(report["verified"])
        self.assertEqual([item["result"] for item in report["prs"][0]["assertions"]],
                         ["outside PR diff", "text missing in head"])

    def test_child_merged_after_squashed_parent_then_recovered(self):
        # Parent already integrated. The child's merge went to a retired feature branch.
        combined = dict(self.files, child="extra", registry="A\nregister(B)\nregister(C)")
        head = self.commit(combined, self.head)
        merged = self.commit(combined, self.head)
        child = pr(2, self.head, head, merged, "feature-1")
        child["mergedAt"] = "2026-01-01T00:00:31Z"
        self.stack[2] = child
        self.assertions[2] = [("child", None), ("registry", "register(C)")]
        report = self.report()
        self.assertFalse(report["verified"])
        row = report["prs"][1]
        self.assertEqual(row["route"], "merged after parent #1")
        self.assertEqual(row["different"], ["child", "registry"])
        self.tip.return_value = self.commit(combined, self.merged)
        row = self.report()["prs"][1]
        self.assertEqual(row["route"], "merged after parent #1")
        self.assertEqual(row["different"], [])

    def test_valid_intermediate_base_requires_parent_containing_child(self):
        child = pr(2, self.base, self.head, self.merged, "feature-1")
        self.stack[2] = child
        self.assertIn("not in parent", self.report()["prs"][1]["route"])
        self.first["headRefOid"] = self.merged
        self.first["mergeCommit"] = {"oid": self.head}
        self.tip.return_value = self.head
        report = self.report()
        self.assertTrue(report["verified"])
        self.assertEqual(report["prs"][1]["chain"], [2, 1])

    def test_open_retarget_pending_missing_failed_checks(self):
        self.first.update(state="OPEN", baseRefName="parent", mergeCommit=None, mergedAt=None)
        self.assertIn("base is not main", self.report()["prs"][0]["review"])
        self.first["baseRefName"] = "main"
        self.assertIn("base moved", self.report()["prs"][0]["review"])
        self.first.update(state="MERGED", mergeCommit={"oid": self.merged})
        for runs in ([], green()[:1], green() + [{"state": "PENDING", "context": "x"}],
                     green() + [{"name": "y", "status": "COMPLETED", "conclusion": "FAILURE"}]):
            self.first["statusCheckRollup"] = runs
            self.assertFalse(self.report()["verified"])
        self.first["statusCheckRollup"] = green()
        self.ci.return_value = audit.checks([])
        self.assertFalse(self.report()["verified"])

    def test_target_or_pull_changed_during_read(self):
        self.info.side_effect = [self.first, dict(self.first, baseRefName="other")]
        self.tip.side_effect = [self.merged, self.head]
        report = self.report()
        self.assertFalse(report["verified"])
        self.assertIn("PR changed", report["prs"][0]["review"][0])
        self.assertIn("main moved", report["review"][0])

    def test_no_fallback_to_worktree_when_git_object_missing(self):
        self.first["headRefOid"] = "0" * 40
        report = self.report()
        self.assertFalse(report["verified"])
        self.assertIn("cannot compare objects", report["prs"][0]["review"][0])

    def test_missing_at_integration_then_reintroduced(self):
        dropped = self.commit({"registry": "A"}, self.base)
        self.first["mergeCommit"] = {"oid": dropped}
        self.tip.return_value = self.commit(self.files, dropped)
        report = self.report()
        self.assertFalse(report["verified"])
        self.assertEqual(report["prs"][0]["different"], [])
        self.assertEqual(report["prs"][0]["atMergeDifferent"], ["module", "registry"])

    def test_cli_assertions_and_json(self):
        with redirect_stdout(io.StringIO()) as output:
            code = audit.main(["1", "--contains", "1:registry=register(B)", "--path", "1:old", "--json"])
        self.assertEqual(code, 0)
        row = json.loads(output.getvalue())["prs"][0]
        self.assertEqual([item["result"] for item in row["assertions"]], ["match", "match"])
        self.assertEqual(row["paths"], ["module", "old", "registry"])

    def test_cli_does_not_skip_bad_arguments(self):
        for value in ("2:registry=text", "1:module=", "1:=text"):
            with redirect_stderr(io.StringIO()), self.assertRaises(SystemExit):
                audit.main(["1", "--contains", value])


if __name__ == "__main__":
    unittest.main()
