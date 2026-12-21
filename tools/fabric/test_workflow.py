"""Offline regression checks for MYRIAD developer tools. No Minecraft installation required."""
from contextlib import redirect_stdout
import io
import json
from pathlib import Path
import runpy
import sys
import tempfile
import unittest
from unittest.mock import patch

import evidence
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
        self.assertEqual(lingyuan["vfx_lifecycle_visibility"], "跨角色回归")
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
            options.write_text("pauseOnLostFocus:true\ntutorialStep:movement\nguiScale:4\nkey_key.myriad.skill_q:key.keyboard.z\n")
            prep.ensure_client_options(run)
            self.assertIn("key_key.myriad.skill_q:key.keyboard.z", options.read_text())
            self.assertIn("pauseOnLostFocus:false", options.read_text())
            self.assertIn("tutorialStep:none", options.read_text())
            self.assertIn("guiScale:2", options.read_text())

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

    def test_evidence_diff_historical_279_and_284(self):
        # Verify real historical early-sampling vs follow-up-rework commits from #279 (Lingyuan) and #284 (Chixiao).
        prov_279 = {"commit": "3fca8552", "short_commit": "3fca8552", "dirty": False,
                    "dirty_files": [], "build_id": "1.0+3fca8552", "recorded_at": "2026-12-19T00:00:00Z"}
        recs_279 = [
            evidence.make_record(kind="automated", run_id="r279-1", provenance=prov_279, hero="lingyuan",
                                 build="8-build-matrix", scene="myriad:lingyuan_builds", views=["server"],
                                 test_id="myriad:lingyuan_builds", audio_source="n/a", result="passed"),
            evidence.make_record(kind="automated", run_id="r279-1", provenance=prov_279, hero="keheng",
                                 build="gametest", scene="myriad:keheng", views=["server"],
                                 test_id="myriad:keheng", audio_source="n/a", result="passed"),
            evidence.make_record(kind="offline", run_id="r279-off", provenance=prov_279, hero="lingyuan",
                                 build="fp-preview", scene="lingyuan-hand-preview", views=["pilot"],
                                 test_id="offline:lingyuan:hand", audio_source="silent", result="passed"),
            evidence.make_record(kind="live", run_id="r279-live", provenance=prov_279, hero="lingyuan",
                                 build="preset:lingyuan-fusion", scene="lingyuan-fusion/fusion",
                                 views=["pilot", "observer"], test_id="scene:lingyuan-fusion:fusion",
                                 audio_source="events_only", result="passed"),
            evidence.make_record(kind="skipped", run_id="r279-skip", provenance=prov_279, hero="lingyuan",
                                 build="3v3-human", scene="human-3v3", views=["pilot", "observer"],
                                 test_id="skip:279:3v3", audio_source="n/a", result="skipped",
                                 reason="按 #279 跳过真人 3v3 对局，不计通过"),
            evidence.make_record(kind="manual", run_id="r279-man", provenance=prov_279, hero="lingyuan",
                                 build="8-build-matrix", scene="human-visual-audio", views=["pilot", "observer"],
                                 test_id="manual:279:signoff", audio_source="events_only", result="pending_manual",
                                 reason="待人工观感与听感签收"),
        ]
        diff_279 = evidence.compare_evidence(recs_279, target_rev="97405680", include_worktree=False)
        auto_279 = {item["test_id"]: item for item in diff_279["sections"]["automated"]}
        # 3fca8552..97405680 touched shared AbilityRuntime/AbilityMeshParticle, so both Lingyuan and shared checks go stale.
        self.assertEqual(auto_279["myriad:lingyuan_builds"]["status"], "stale")
        self.assertTrue(any("lingyuan" in p.lower() for p in auto_279["myriad:lingyuan_builds"]["affected_files"]))
        self.assertEqual(auto_279["myriad:keheng"]["status"], "stale")
        self.assertEqual(diff_279["sections"]["live"][0]["status"], "stale")
        self.assertEqual(diff_279["sections"]["skipped"][0]["status"], "skipped")
        self.assertEqual(diff_279["sections"]["manual"][0]["status"], "pending_manual")
        self.assertIn("lingyuan_builds", diff_279["rerun"]["gametests"])
        self.assertEqual(diff_279["rerun"]["scenes"], ["scene:lingyuan-fusion:fusion"])
        md_279 = evidence.render_markdown(diff_279)
        for heading in ("自动化验证", "离线材料", "实机证据", "已跳过", "人工确认"):
            self.assertIn(heading, md_279)

        # Role-scoped rework (576528ef..97405680 only changed LingyuanBuildChecks) keeps unrelated Keheng current.
        prov_279_late = dict(prov_279, commit="576528ef", short_commit="576528ef")
        recs_279_late = [dict(r, provenance=prov_279_late) for r in recs_279]
        diff_279_scoped = evidence.compare_evidence(recs_279_late, target_rev="97405680", include_worktree=False)
        auto_279_scoped = {item["test_id"]: item for item in diff_279_scoped["sections"]["automated"]}
        self.assertEqual(auto_279_scoped["myriad:lingyuan_builds"]["status"], "stale")
        self.assertEqual(auto_279_scoped["myriad:keheng"]["status"], "current")
        self.assertEqual(diff_279_scoped["rerun"]["gametests"], ["lingyuan_builds"])

        prov_284 = {"commit": "be0ddf6b", "short_commit": "be0ddf6b", "dirty": False,
                    "dirty_files": [], "build_id": "1.0+be0ddf6b", "recorded_at": "2026-12-20T00:00:00Z"}
        recs_284 = [
            evidence.make_record(kind="automated", run_id="r284-1", provenance=prov_284, hero="chixiao",
                                 build="8-build-matrix", scene="myriad:chixiao_valor", views=["server"],
                                 test_id="myriad:chixiao_valor", audio_source="n/a", result="passed"),
            evidence.make_record(kind="automated", run_id="r284-1", provenance=prov_284, hero="luoxia",
                                 build="gametest", scene="myriad:luoxia", views=["server"],
                                 test_id="myriad:luoxia", audio_source="n/a", result="passed"),
            evidence.make_record(kind="live", run_id="r284-live", provenance=prov_284, hero="chixiao",
                                 build="preset:chixiao-wave", scene="chixiao-wave/blocked",
                                 views=["pilot", "observer"], test_id="scene:chixiao-wave:blocked",
                                 audio_source="events_only", result="passed"),
        ]
        expected_284 = [
            {"kind": "live", "hero": "chixiao", "build": "preset:chixiao-q",
             "scene": "chixiao-q/miss", "test_id": "scene:chixiao-q:miss", "views": ["pilot", "observer"]},
        ]
        diff_284 = evidence.compare_evidence(recs_284, target_rev="b97829ca",
                                             expected=expected_284, include_worktree=False)
        auto_284 = {item["test_id"]: item for item in diff_284["sections"]["automated"]}
        live_284 = {item["test_id"]: item for item in diff_284["sections"]["live"]}
        self.assertEqual(auto_284["myriad:chixiao_valor"]["status"], "stale")
        self.assertTrue(any("chixiao" in p.lower() for p in auto_284["myriad:chixiao_valor"]["affected_files"]))
        self.assertEqual(live_284["scene:chixiao-wave:blocked"]["status"], "stale")
        self.assertEqual(live_284["scene:chixiao-q:miss"]["status"], "missing")
        self.assertIn("chixiao_valor", diff_284["rerun"]["gametests"])
        self.assertEqual(diff_284["rerun"]["scenes"], ["scene:chixiao-wave:blocked", "scene:chixiao-q:miss"])

        # Role-scoped Chixiao rework (20350992..e909dd85) leaves unrelated Luoxia current.
        prov_284_scoped = dict(prov_284, commit="20350992", short_commit="20350992")
        recs_284_scoped = [dict(r, provenance=prov_284_scoped) for r in recs_284]
        diff_284_scoped = evidence.compare_evidence(recs_284_scoped, target_rev="e909dd85",
                                                    expected=expected_284, include_worktree=False)
        auto_284_scoped = {item["test_id"]: item for item in diff_284_scoped["sections"]["automated"]}
        self.assertEqual(auto_284_scoped["myriad:chixiao_valor"]["status"], "stale")
        self.assertEqual(auto_284_scoped["myriad:luoxia"]["status"], "current")
        self.assertEqual(diff_284_scoped["rerun"]["gametests"], ["chixiao_valor"])
        rc, cmds = evidence.execute_rerun(diff_284_scoped, dry_run=True)
        self.assertEqual(rc, 0)
        self.assertEqual(len(cmds), 3)

        # Ensure history manifest file on disk is untouched by diff/rerun inspection.
        with tempfile.TemporaryDirectory() as tmp:
            manifest_path = Path(tmp) / "history.json"
            payload = {"schema": evidence.SCHEMA, "run_id": "r284-1", "provenance": prov_284, "records": recs_284}
            raw = json.dumps(payload, indent=2)
            manifest_path.write_text(raw, encoding="utf-8")
            loaded = evidence.load_records([manifest_path])
            self.assertEqual(len(loaded), 3)
            self.assertEqual(manifest_path.read_text(encoding="utf-8"), raw)

        # Porcelain leading space on first modified line must never truncate filename first character.
        self.assertEqual(
            evidence._parse_porcelain(" M CODING_STANDARDS.md\n?? tools/fabric/evidence.py\nR  old.md -> new.md"),
            ["CODING_STANDARDS.md", "tools/fabric/evidence.py", "new.md"],
        )


if __name__ == "__main__":
    unittest.main()
