"""Offline regression tests for code-nav, even without uv or tree-sitter."""
import io
import os
from contextlib import redirect_stderr, redirect_stdout
from pathlib import Path
import runpy
import subprocess
import sys
import tempfile
import unittest
import zipfile
from unittest.mock import Mock, patch


SCRIPT = Path(__file__).with_name("code-nav.py").resolve()
NAV = runpy.run_path(str(SCRIPT))


class NavigationTests(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name).resolve()
        self.source = self.make_file("main/Example.java")
        self.left = self.make_file("main/Duplicate.java")
        self.right = self.make_file("gametest/Duplicate.java")
        self.addCleanup(NAV["java_paths"].cache_clear)

    def make_file(self, rel):
        path = self.root / "src" / rel
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(f"class {path.stem} {{\n  void run() {{}}\n}}\n", encoding="utf-8")
        return path

    def command(self, *args):
        stdout, stderr = io.StringIO(), io.StringIO()
        with patch.dict(NAV["resolve_java_file"].__globals__, repo_root=lambda: self.root), \
                redirect_stdout(stdout), redirect_stderr(stderr):
            parsed = NAV["build_parser"]().parse_args(args)
            status = parsed.func(parsed)
        return status, stdout.getvalue(), stderr.getvalue()

    def test_explicit_paths_and_unique_name(self):
        # Duplicate filenames are allowed when the caller gives a path.
        rel = os.path.relpath(SCRIPT.parents[2] / "src/main/java/com/myriad/game/GameManager.java")
        status, output, error = self.command("locate", "Example", str(self.left), rel)
        self.assertEqual((status, error), (0, ""))
        self.assertEqual([Path(line).resolve() for line in output.splitlines()],
                         [self.source, self.left, Path(rel).resolve()])

    def test_all_ast_commands_read_the_same_unique_file(self):
        # Stop at file access so that this test also runs in a clean Python install.

        for args in (("outline", "Example"), ("symbol", "Example", "run"), ("batch", "Example#run")):
            with self.subTest(args=args):
                reader = Mock(side_effect=PermissionError)
                with patch.dict(NAV["cmd_outline"].__globals__, read_bytes=reader):
                    with self.assertRaises(PermissionError):
                        self.command(*args)
                reader.assert_called_once_with(self.source)

    def test_ambiguity_and_misses_before_ast(self):
        for name in ("Duplicate", "Missing"):
            for args in (("outline", name), ("symbol", name, "run"), ("batch", name + "#run")):
                with self.subTest(args=args):
                    status, output, error = self.command(*args)
                    self.assertEqual((status, output), (1, ""))
                    if name == "Duplicate":
                        self.assertIn("[ambiguous]", error)
                        for path in (self.left, self.right):
                            self.assertIn(str(path.relative_to(self.root)), error)
                    else:
                        self.assertIn("git grep", error)

    def test_tool_sources_and_exact_inner_classes(self):
        source = self.root / "tools/balance/java/p/Example.java"
        source.parent.mkdir(parents=True)
        source.write_text("package p; class Example { class Nested {} }")
        for name in ("balance:Example", "p.Example", "Example$Nested", "Nested"):
            status, output, error = self.command("locate", name)
            self.assertEqual((status, output.strip(), error), (0, str(source), ""))
        jar = self.root / "game.jar"
        with zipfile.ZipFile(jar, "w") as archive:
            for name in ("Outer", "Outer$Tracked", "Outer$1"):
                archive.writestr(f"p/{name}.class", b"")
        self.assertEqual(NAV["list_jar_classes"](jar, "Outer"), ["p.Outer"])
        self.assertEqual(NAV["list_jar_classes"](jar, "Tracked"), ["p.Outer$Tracked"])
        self.assertEqual(NAV["list_jar_classes"](jar, "Outer$Tracked"), ["p.Outer$Tracked"])

    def test_partial_results_and_literal_matches(self):
        status, output, error = self.command("locate", "Example", "Missing")
        self.assertEqual(status, 1)
        self.assertIn("Example.java", output)
        self.assertIn("Missing", error)
        status, output, error = self.command("text", "Example", "run()")
        self.assertEqual((status, error), (0, ""))
        self.assertIn("Example.java:2: void run()", output)
        self.assertEqual(self.command("text", "Example", "other")[0], 1)

    def test_read_only_without_uv_or_site_packages(self):
        # A file in place of the cache directory makes any attempted writes fail even as root.
        env = dict(os.environ, UV_CACHE_DIR=str(self.source), PYTHONPATH="", PATH="", PYTHONUTF8="1")
        for command, status, needle in (
            (["locate", "GameManager"], 0, "GameManager.java"),
            (["text", "GameManager", "rosterView"], 0, "rosterView"),
            (["hero", "sulan"], 0, "SulanRework.java"),
            (["outline", "GameManager"], 1, "tree-sitter-java"),
        ):
            with self.subTest(command=command):
                result = subprocess.run([sys.executable, "-B", "-S", str(SCRIPT), *command], env=env,
                                        cwd=self.root, text=True, encoding="utf-8", capture_output=True)
                self.assertEqual(result.returncode, status, result.stderr)
                self.assertIn(needle, result.stdout + result.stderr)
                if status:
                    self.assertIn("code-nav.py text", result.stderr)
                    self.assertNotIn("Traceback", result.stderr)


if __name__ == "__main__":
    unittest.main()
