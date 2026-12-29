"""Integration tests against disposable repositories. Never clean the developer checkout."""
from __future__ import annotations

import json
import os
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest
from unittest.mock import patch

import task_tree

SCRIPT = Path(__file__).resolve().with_name("task_tree.py")


class TemporaryTrees(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name).resolve()
        self.main, self.tree = self.root / "main", self.root / "trial tree"
        self.main.mkdir()
        self.env = {k: v for k, v in os.environ.items() if not k.startswith(("GIT_", "CODEX_", "MYRIAD_"))}
        self.env.update(GIT_CONFIG_GLOBAL=os.devnull, GIT_CONFIG_NOSYSTEM="1",
                        MYRIAD_CAPACITY_DIR=str(self.root / "capacity"))
        self.git("init", "-q")
        self.git("config", "user.email", "test@example.org")
        self.git("config", "user.name", "Demo")
        (self.main / ".gitignore").write_text("build/\noutputs/\n.env\n.gradle/\nrun-fabric-*/\nlogs/\n")
        self.git("add", ".gitignore")
        self.git("commit", "-qm", "fixture")

    def git(self, *args, cwd=None):
        return subprocess.check_output(["git", *args], cwd=cwd or self.main, env=self.env, text=True).strip()

    def invoke(self, *args, cwd=None, owner="a", ok=True):
        proc = subprocess.run([sys.executable, str(SCRIPT), "--owner", owner, *map(str, args)],
                              cwd=cwd or self.main, env=self.env, capture_output=True, text=True)
        self.assertEqual(proc.returncode == 0, ok, (args, proc.stdout, proc.stderr))
        return proc.stdout + proc.stderr

    def add(self, *args):
        self.invoke("add", "--purpose", "test", *args, self.tree)

    def test_reclaim_only_own_unused_tree(self):
        other = self.root / "other"
        self.git("worktree", "add", "-q", "--detach", str(other))
        self.add("--branch", "task")
        self.assertIn("unmanaged", self.invoke("list"))
        self.invoke("finish", self.main, other, ok=False)
        self.invoke("finish", self.tree, owner="b", ok=False)
        self.invoke("release", self.tree, owner="b", ok=False)
        self.invoke("borrow", self.tree, owner="b")
        self.invoke("borrow", self.tree, owner="b", ok=False)
        self.assertIn("borrowed", self.invoke("finish", self.tree, ok=False))
        self.invoke("release", self.tree, owner="b")
        self.assertIn("current directory", self.invoke("finish", self.tree, cwd=self.tree, ok=False))
        self.git("worktree", "lock", str(self.tree))
        self.assertIn("locked", self.invoke("finish", self.tree, ok=False))
        self.git("worktree", "unlock", str(self.tree))
        self.assertIn("eligible", self.invoke("finish", self.tree, "--dry-run"))
        self.assertTrue(self.tree.exists())
        self.assertIn("removed", self.invoke("finish", self.tree))
        self.assertFalse(self.tree.exists())
        self.assertTrue(other.exists())
        self.git("rev-parse", "--verify", "refs/heads/task")

    def test_dirty_or_unreachable_detached_commit_stays(self):
        self.add()
        (self.tree / "draft").write_text("unfinished")
        self.assertIn("untracked", self.invoke("finish", self.tree, ok=False))
        self.git("add", "draft", cwd=self.tree)
        self.invoke("finish", self.tree, ok=False)
        self.git("commit", "-qm", "keep", cwd=self.tree)
        self.assertIn("unreferenced", self.invoke("finish", self.tree, ok=False))
        self.assertTrue((self.tree / "draft").exists())

    def test_interrupted_task_and_path_reuse(self):
        self.add()
        self.assertTrue(self.tree.exists())
        self.invoke("finish", self.tree, owner="new", ok=False)
        self.assertTrue(self.tree.exists())
        self.git("worktree", "remove", str(self.tree))
        self.git("worktree", "add", "-q", "--detach", str(self.tree))
        self.invoke("finish", self.tree, ok=False)
        self.assertTrue(self.tree.exists())

    def test_run_cleans_up_success_and_error(self):
        for code in (0, 7):
            output = self.invoke("run", "--purpose", "short", self.tree, "--",
                                 sys.executable, "-c", f"raise SystemExit({code})", ok=not code)
            self.assertIn("removed", output)
            self.assertFalse(self.tree.exists())

    def test_immutable_bundle_and_relative_dependencies(self):
        self.add()
        run = self.tree / "outputs/scenes/one"
        run.mkdir(parents=True)
        (run / "report.md").write_text("[play](player.html)\n![image](<frame 1.png>)")
        (run / "player.html").write_text('<img src="frame%201.png"><audio src="audio.ogg"></audio>')
        (run / "evidence.json").write_text(json.dumps({"records": [{"artifacts": ["outputs/scenes/one/report.md"]}]}))
        (run / "frame 1.png").write_bytes(b"png")
        bundle = self.root / "delivery"
        export = ("deliver", self.tree, "--out", bundle, "--include", "outputs/scenes/one")
        self.assertIn("dependency", self.invoke(*export, ok=False))
        self.assertFalse(bundle.exists())
        self.assertIn("ignored files", self.invoke("finish", self.tree, ok=False))
        self.assertIn("outputs/scenes/one", self.invoke("inventory", cwd=self.tree))
        (run / "audio.ogg").write_bytes(b"voice")
        self.invoke(*export)
        self.invoke(*export, ok=False)
        self.invoke("verify", bundle)
        (run / "audio.ogg").write_bytes(b"updated")
        self.invoke("finish", self.tree, ok=False)
        (run / "audio.ogg").write_bytes(b"voice")
        copied = bundle / "outputs/scenes/one/audio.ogg"
        copied.write_bytes(b"changed")
        self.invoke("finish", self.tree, ok=False)
        copied.write_bytes(b"voice")
        self.invoke("finish", self.tree)
        self.assertFalse(self.tree.exists())
        self.invoke("verify", bundle)

    def test_credentials_and_unselected_ignored_files_block_discard(self):
        self.add()
        build = self.tree / "build"
        build.mkdir()
        (build / "scratch").write_bytes(b"test")
        (self.tree / ".env").write_text("local")
        self.invoke("deliver", self.tree, "--out", self.root / "outside", "--include", ".env", ok=False)
        self.invoke("finish", self.tree, "--discard", ".env", ok=False)
        self.invoke("finish", self.tree, "--discard", "build", ok=False)
        (self.tree / ".env").unlink()
        self.invoke("finish", self.tree, "--discard", "build")
        self.assertFalse(self.tree.exists())

    def test_hidden_changes_and_private_gradle_files_stay(self):
        self.add()
        self.invoke("finish", ok=False)
        for flag in ("assume-unchanged", "skip-worktree"):
            self.git("update-index", "--" + flag, ".gitignore", cwd=self.tree)
            self.assertIn("hidden", self.invoke("finish", self.tree, ok=False))
            self.git("update-index", "--no-" + flag, ".gitignore", cwd=self.tree)
        private = self.tree / ".gradle/loom-cache/.env"
        private.parent.mkdir(parents=True)
        private.write_text("local")
        self.invoke("finish", self.tree, ok=False)
        self.assertTrue(private.exists())

    def test_test_settings_must_belong_to_a_reserved_root(self):
        for opt_in in (False, True):
            tree = "run-fabric-client-render-smoke"
            self.add(*(["--test-runs"] if opt_in else []))
            world = self.tree / tree / "saves/New World"
            world.mkdir(parents=True)
            (world / "level.dat").write_text("synthetic")
            (world.parent.parent / "options.txt").write_text("test")
            (world.parent.parent / "usercache.json").write_text("[]")
            (self.tree / "logs").mkdir()
            rotated = "logs/2026-11-12-2.log.gz"
            (self.tree / rotated).touch()
            self.invoke("finish", self.tree, "--discard", tree, "--discard", "logs", ok=False)
            self.invoke("finish", self.tree, "--discard", tree, "--discard", rotated, ok=opt_in)
            if not opt_in:
                self.assertTrue(world.exists())
                self.git("worktree", "remove", str(self.tree))
                self.tree = self.root / "trial 2"

    def test_simultaneous_finish_and_borrow(self):
        self.add()
        commands = [("a", "finish"), ("b", "borrow")]
        children = [subprocess.Popen([sys.executable, str(SCRIPT), "--owner", owner, action, str(self.tree)],
                                     cwd=self.main, env=self.env, stdout=subprocess.PIPE, stderr=subprocess.PIPE)
                    for owner, action in commands]
        for child in children:
            child.communicate(timeout=20)
        self.assertEqual(sorted(child.returncode for child in children), [0, 1])
        self.assertEqual(self.tree.exists(), children[1].returncode == 0)
        if self.tree.exists():
            self.assertIn("borrowed", self.invoke("finish", self.tree, ok=False))

    def test_evidence_uses_literal_paths_and_static_links_require_files(self):
        self.add()
        folder = self.tree / "outputs"
        folder.mkdir()
        data = folder / "evidence.json"
        data.write_text(json.dumps({"records": [{"artifacts": ["outputs\\#file.txt"]}]}))
        args = ("deliver", self.tree, "--include", "outputs", "--out", self.root / "deliver")
        (folder / "other.txt").touch()
        self.invoke(*args, ok=False)
        (folder / "#file.txt").touch()
        html = folder / "index.html"
        html.write_text('<img src="images">')
        (folder / "images").mkdir()
        (folder / "images/a.png").touch()
        self.invoke(*args, ok=False)
        html.write_text('<img src="images/a.png">')
        self.invoke(*args)

    @unittest.skipIf(os.name == "nt", "POSIX process scan")
    def test_lsof_precedes_restricted_proc_and_keeps_uncertain_trees(self):
        with patch.object(task_tree.shutil, "which", return_value="/bin/lsof"), \
                patch.object(Path, "is_dir", return_value=True), \
                patch.object(Path, "glob", side_effect=PermissionError), \
                patch.object(task_tree.session_capacity, "status", return_value={}), \
                patch.object(task_tree.subprocess, "run") as scan:
            scan.return_value = subprocess.CompletedProcess([], 1, b"", b"")
            self.assertIsNone(task_tree.active(self.tree))
            self.assertEqual(scan.call_args.args[0][-2:], ["+D", str(self.tree)])
            scan.return_value = subprocess.CompletedProcess([], 1, b"", b"cannot inspect directory")
            self.assertIn("inconclusive", task_tree.active(self.tree))
            scan.return_value = subprocess.CompletedProcess([], 0, b"p1234", b"")
            self.assertIn("open files", task_tree.active(self.tree))

    @unittest.skipIf(os.name == "nt", "POSIX cwd check")
    def test_open_process_in_subdirectory_stays(self):
        self.add()
        (self.tree / "empty").mkdir()
        child = subprocess.Popen([sys.executable, "-c", "import time;time.sleep(25)"],
                                 cwd=self.tree / "empty", env=self.env)
        try:
            self.assertIn("open files", self.invoke("finish", self.tree, ok=False))
        finally:
            child.terminate()
            child.wait(timeout=10)

    @unittest.skipIf(os.name == "nt", "creating symlinks requires privileges on Windows")
    def test_link_to_shared_store_is_never_followed(self):
        self.add()
        (self.tree / "outputs").symlink_to(self.main, target_is_directory=True)
        self.invoke("deliver", self.tree, "--out", self.root / "outside", "--include", "outputs/.gitignore", ok=False)
        self.invoke("finish", self.tree, ok=False)
        self.assertTrue(self.tree.exists())
        self.assertTrue((self.main / ".gitignore").exists())


if __name__ == "__main__":
    unittest.main()
