"""Offline regression checks for MYRIAD developer tools. No Minecraft installation required."""
from contextlib import redirect_stdout
import io
from pathlib import Path
import runpy
import sys
import tempfile
import unittest
from unittest.mock import patch

import hero_index as index

ROOT = index.ROOT
runner = runpy.run_path(str(ROOT / "tools/fabric/run-ci-gametests.py"))
session = runpy.run_path(str(ROOT / "tools/mcpfabric/dev-session.py"))
docs = runpy.run_path(str(ROOT / ".agents/skills/myriad-docs/scripts/validate_docs.py"))


class DiscoveryTests(unittest.TestCase):
    def test_all_roster_bindings(self):
        self.assertTrue(index.roster())
        for hero in index.roster():
            with self.subTest(hero=hero), redirect_stdout(io.StringIO()) as out:
                index.describe(hero)
                text = out.getvalue()
                self.assertNotIn("查 bind()", text)
                self.assertEqual(len([s for s in text.splitlines() if s.startswith("  ") and s[2].isdigit()]), 8)
                self.assertTrue(index.hero_tests(hero, index.instances()))

    def test_dynamic_registry(self):
        with tempfile.TemporaryDirectory() as tmp, patch.object(index, "INSTANCES", Path(tmp)):
            for name in ("sulan_new", "wind_cast_animation", "unrelated"):
                (Path(tmp) / f"{name}.json").write_text("{}")
            self.assertEqual(index.hero_tests("sulan", index.instances()), ["sulan_new", "wind_cast_animation"])

    def test_shared_filters(self):
        available = index.instances()
        for hero in ("lingyuan", "hanze"):
            reasons = index.test_reasons(hero, available * 2)
            self.assertEqual(reasons["balance_roster_sword_frost"], "跨角色回归")
            self.assertEqual(reasons["roster_b"], "跨角色回归")
        self.assertEqual(reasons["staff_first_person"], "历史别名")
        lingyuan = index.test_reasons("lingyuan", available)
        self.assertEqual(lingyuan["first_group"], "跨角色回归")
        self.assertEqual(lingyuan["lingyuan_swords"], "同名专项")
        with patch.object(sys, "argv", ["runner", "--list", "--hero", "lingyuan", "--hero", "hanze",
                                       "first_group"]), redirect_stdout(io.StringIO()) as output:
            self.assertEqual(runner["main"](), 0)
            ids = [line.split()[0] for line in output.getvalue().splitlines()]
            self.assertCountEqual(ids, set(reasons) | set(lingyuan))
        for args in (["--hero", "unknown"], ["unknown"], ["first_group,lingyuan_swords"]):
            with patch.object(sys, "argv", ["runner", "--list", *args]), patch.object(sys, "stderr", io.StringIO()):
                with self.assertRaises(SystemExit) as failure:
                    runner["main"]()
                self.assertEqual(failure.exception.code, 2)

    def test_xml_must_match_one_completed_test(self):
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / "result.xml"
            check = runner["check_xml"]
            self.assertTrue(check(path, "rivet")[1])
            case = '<testcase name="myriad:rivet"/>'
            for content in ("", case * 2, case.replace("rivet", "other"), case + "<skipped/>",
                            case + "<error/>", case + "<failure/>"):
                path.write_text(f"<testsuite>{content}</testsuite>")
                count, errors = check(path, "rivet")
                self.assertEqual(count, content.count("<testcase"))
                self.assertTrue(errors)
            path.write_text(f"<testsuite>{case}</testsuite>")
            self.assertEqual(check(path, "rivet"), (1, []))


class WorkflowTests(unittest.TestCase):
    def test_silent_timeout(self):
        with tempfile.TemporaryDirectory() as tmp:
            code = runner["run"]([sys.executable, "-c", "import time; time.sleep(20)"], Path(tmp) / "log", 1)
            self.assertIsNone(code)

    def test_unrecognized_saves_are_preserved(self):
        prepare = session["prepare_singleplayer_world"]
        with tempfile.TemporaryDirectory() as tmp:
            run = Path(tmp)
            existing = run / "saves" / "personal"
            existing.mkdir(parents=True)
            for name in ("personal", "../outside", ".", ""):
                with self.assertRaises(SystemExit):
                    prepare(run, name, True)
            self.assertTrue(existing.is_dir())
            prepare(run, "test", False)
            prepare(run, "test", False)
            self.assertTrue((run / "saves/test/.myriad-test-fixture").is_file())

    def test_server_order_and_preferences(self):
        prep = session["_prep_mod"]
        with tempfile.TemporaryDirectory() as tmp:
            run = Path(tmp)
            for port in (25643, 25655, 25643):
                prep.ensure_local_server_entry(run, port)
            servers, _ = prep._read_payload(10, (run / "servers.dat").read_bytes(), 3)
            self.assertEqual([s["ip"][1] for s in servers["servers"][1][1]],
                             ["127.0.0.1:25643", "127.0.0.1:25655"])
            options = run / "options.txt"
            options.write_text("pauseOnLostFocus:true\ntutorialStep:movement\nkey_key.myriad.skill_q:key.keyboard.z\n")
            prep.ensure_client_options(run)
            self.assertIn("key_key.myriad.skill_q:key.keyboard.z", options.read_text())
            self.assertIn("pauseOnLostFocus:false", options.read_text())
            self.assertIn("tutorialStep:none", options.read_text())

    def test_game_sessions_do_not_leave_reusable_gradle_daemons(self):
        import session_control as control
        for windows in (False, True):
            with patch.object(control, "WINDOWS", windows):
                for task in ("runClient", "runObserver", "runServer", "myriadAdapter"):
                    with self.subTest(windows=windows, task=task):
                        cmd = (control.adapter_command(Path("bridge.jar")) if task == "myriadAdapter"
                               else control.gradle_command("--offline", task))
                        self.assertIn("--no-daemon", cmd)
                        self.assertNotIn("--daemon", cmd)


    def test_windows_background_commands(self):
        import session_control as control
        with patch.object(control, "WINDOWS", True):
            jar = Path("测试 目录") / "MCP Bridge.jar"
            cmd = control.adapter_command(jar)
            self.assertEqual(cmd[0], ".\\gradlew.bat")
            self.assertIn(f"-PmyriadBridgeJar={jar.resolve()}", cmd)
            self.assertNotIn("bash", cmd)
            self.assertTrue(control.process_options(detach=True)["creationflags"] & 0x08000000)
            self.assertEqual(control.launch_env("test", True)["SDL_WINDOW_ACTIVATE_WHEN_SHOWN"], "0")

    def test_windows_pid_probe_is_read_only(self):
        import session_control as control
        with patch.object(control, "WINDOWS", True), patch("ctypes.WinDLL", create=True) as lib, \
                patch("os.kill") as kill:
            api = lib.return_value
            api.OpenProcess.return_value = 123
            api.WaitForSingleObject.side_effect = [258, 0]
            self.assertTrue(control.pid_alive(5678))
            self.assertFalse(control.pid_alive(5678))
            api.CloseHandle.assert_called_with(123)
            kill.assert_not_called()

    def test_cleanup_filters_foreign_jvms(self):
        import session_control as control
        sid = "a" * 32
        listing = (f'42 "C:\\Program Files\\java.exe" "-Dmyriad.sessionId={sid}" game\n'
                   f'43 cmd.exe /c gradlew.bat -PmyriadRun={sid}\n'
                   f'44 java -Dmyriad.sessionId={sid}b game\n45 java game\n')
        with patch.object(control, "WINDOWS", True), patch("subprocess.check_output", return_value=listing):
            self.assertEqual(control.owned_processes(sid), {42, 43})
            self.assertFalse(control.owned_processes(""))
        with patch.object(control, "WINDOWS", True), patch.object(control, "owned_processes", side_effect=[{42}, set()]), \
                patch("subprocess.run") as run, patch("time.sleep"):
            control.stop_owned(sid)
            self.assertEqual(run.call_args.args[0], ["taskkill", "/PID", "42", "/T"])

    def test_windows_assets_reuse(self):
        import hashlib
        assets = runpy.run_path(str(ROOT / "tools/mcpfabric/prepare-assets.py"))
        with tempfile.TemporaryDirectory() as tmp, patch.dict("os.environ", {"APPDATA": tmp, "MYRIAD_ASSETS_DIR": ""}):
            link = Path(tmp) / "Gradle Home" / "assets"
            store = Path(tmp) / ".minecraft/assets"
            (store / "indexes").mkdir(parents=True)
            (store / "indexes/34.json").write_bytes(b"fixture")
            installation = {"asset_index": "34", "loom_asset_index": "26.3-34",
                            "asset_index_sha1": hashlib.sha1(b"fixture").hexdigest()}
            self.assertEqual(assets["resource_store"](link, installation, True), store)
            link.mkdir(parents=True)
            with self.assertRaises(RuntimeError):
                assets["attach_store"](link, store)

    def test_document_drift(self):
        original = Path.read_text
        def stale(path, *args, **kwargs):
            text = original(path, *args, **kwargs)
            if path == ROOT / "README.md":
                return text.replace("网络协议为 ", "网络协议为 999").replace("Fabric ID `", "Fabric ID `wrong_")
            return text
        errors = []
        with patch.object(Path, "read_text", stale):
            docs["check_runtime_identity"](errors)
        self.assertEqual(len(errors), 2, errors)


if __name__ == "__main__":
    unittest.main()
