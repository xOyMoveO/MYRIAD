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
import play_protocol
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
        qingluo = index.test_reasons("qingluo", available)
        self.assertEqual(qingluo["roster_a"], "跨角色回归")
        self.assertEqual(qingluo["damage_growth"], "跨角色回归")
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


class EvidenceBatchTests(unittest.TestCase):
    @staticmethod
    def record(name, result="passed", run="a", iteration=1, repeat=1, commit="HEAD"):
        return evidence.make_record(kind="automated", run_id=run, provenance={"commit": commit}, hero="shared",
                                    build="gametest", scene=name, views=["server"], test_id="myriad:" + name,
                                    audio_source="n/a", result=result, extra={"iteration": iteration, "repeat": repeat})

    def test_iterations_and_retest(self):
        for order in (("failed", "passed"), ("passed", "failed"), ("passed", "passed"), ("passed",)):
            batch = [self.record("rivet", result, iteration=i, repeat=2) for i, result in enumerate(order, 1)]
            diff = evidence.compare_evidence(batch, changed_override=[])
            row = diff["sections"]["automated"][0]
            self.assertEqual(len(row["rounds"]), len(order))
            self.assertEqual(row["status"], "failed" if "failed" in order else "current" if len(order) == 2 else "missing")
            self.assertEqual(bool(diff["rerun"]["gametests"]), row["status"] != "current")
            import sync_progress
            preview = sync_progress._evaluate_checkbox_updates(
                {"number": 1, "body": "- [ ] 回归通过"},
                diff, [{"match": "回归通过", "evidence_ids": ["myriad:rivet"]}])
            self.assertEqual(preview["changed"], order == ("passed", "passed"))
            self.assertEqual(evidence.completed_rounds(batch, 2), preview["changed"])
            diff = evidence.compare_evidence(batch + [self.record("rivet", run="b")], changed_override=[])
            self.assertFalse(diff["rerun"]["gametests"])

    def test_interrupted_manifest(self):
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / "evidence.json"
            data = dict(schema=evidence.SCHEMA, run_id="a", provenance={"commit": "HEAD"}, repeat=2,
                        planned_tests=["myriad:rivet", "myriad:keheng"], records=[self.record("rivet", "failed", repeat=2)])
            path.write_text(json.dumps(data))
            diff = evidence.compare_evidence(evidence.load_records([path]), changed_override=[])
            self.assertEqual(diff["rerun"]["gametests"], ["rivet", "keheng"])

    def test_invert_discovery(self):
        available = index.instances()
        self.assertFalse(set(available) - index.checks().keys())
        self.assertIn("yinzhe", index.test_heroes("ai_special_policies"))
        self.assertEqual(len(index.test_heroes("first_group")), 6)
        for hero in index.roster():
            self.assertEqual(set(index.hero_tests(hero, available)), {t for t in available if hero in index.test_heroes(t)})
        record = dict(self.record("balance_roster_sword_frost"), hero="lingyuan,hanze")
        for hero in ("hanze", "rivet"):
            diff = evidence.compare_evidence([record], changed_override=[f"src/main/java/com/myriad/character/skills/{hero}/Change.java"])
            self.assertEqual(bool(diff["rerun"]["gametests"]), hero == "hanze")

    def test_ai_runtime_changes_invalidate_old_passes_and_block_progress(self):
        import sync_progress
        names = ["ai_perception", "ai_full_match", "ai_strategy"]
        records = [self.record(name) for name in names + ["rivet"]]
        for path in ("game/ai/engine/AiPerceptionBuilder.java", "game/ai/tactics/NewPolicy.java",
                     "game/ai/AiMatchRuntime.java", "game/lobby/AiLobbyManager.java"):
            changed = "src/main/java/com/myriad/" + path
            report = evidence.compare_evidence(records, changed_override=[changed, "README.md"])
            self.assertEqual(report["rerun"]["gametests"], names)
            for row in report["sections"]["automated"][:-1]:
                self.assertEqual(row["status"], "stale")
                self.assertEqual(row["affected_files"], [changed])
            self.assertEqual(report["sections"]["automated"][-1]["status"], "current")
            preview = sync_progress._evaluate_checkbox_updates(
                {"number": 1, "body": "- [ ] AI 回归"},
                report, [{"match": "AI 回归", "evidence_ids": ["myriad:ai_perception"]}])
            self.assertFalse(preview["changed"])
            self.assertIn("stale", preview["held_back"][0]["reason"])
        report = evidence.compare_evidence(records, changed_override=["tools/arena-check/prepare_ai_map.py"])
        self.assertEqual(report["rerun"]["gametests"], ["ai_full_match"])
        report = evidence.compare_evidence(records, changed_override=["docs/fabric/README.md"])
        self.assertFalse(report["rerun"]["gametests"])
        pressure = self.record("roster_pressure")
        motion = "src/main/java/com/myriad/game/ai/AiMotionController.java"
        self.assertEqual(evidence._matches_record(pressure, [motion]), [motion])
        self.assertFalse(evidence._matches_record(pressure, ["src/main/java/com/myriad/game/ai/tactics/NewPolicy.java"]))


class ProtocolTests(unittest.TestCase):
    def test_registered_codecs(self):
        files = [(p, s) for p, s in play_protocol.sources(ROOT)
                 if "CustomPacketPayload" in s or "PayloadTypeRegistry" in s]
        registered = play_protocol.inventory(files)
        self.assertIn(("clientbound", "Praise"), registered)
        self.assertIn(("serverbound", "Praise"), registered)
        for name in ("MapSignalRequest", "HurtFeedbackPayload", "Receipt", "Praise", "HitFeedbackPayload"):
            path = next(v[name][0] for k, v in registered.items() if k[1] == name)
            def mutate(p, s):
                if p != path:
                    return s
                i = s.index("record " + name)
                return s[:i] + s[i:].replace(".write", ".writeNew", 1)
            changed = play_protocol.changes(files, [(p, mutate(p, s)) for p, s in files])
            self.assertEqual(changed, {f"{d}:{n}": [path] for d, n in registered if n == name})
        markers = [(p, s.replace("buf.writeByte(marker.heading())", "buf.writeInt(marker.heading())")) for p, s in files]
        self.assertIn("clientbound:MinimapSnapshotPayload", play_protocol.changes(files, markers))
        moved = [("New.java" if p.endswith("ProgressAction.java") else p,
                  s.replace("handleAndReport(player);", "other(player);")) for p, s in files]
        self.assertFalse(play_protocol.changes(files, moved))

    def test_protocol_guard(self):
        guard = runpy.run_path(str(ROOT / "tools/fabric/verify-fast.py"))["check_protocol_bump"]
        version = "static final int VERSION = 73;"
        original = [("Send.java", """
            record Send(long id) implements CustomPacketPayload {
                static final Type<Send> TYPE = type("send");
                static final StreamCodec<FriendlyByteBuf,Send> CODEC = StreamCodec.ofMember(
                    (p,b) -> b.writeVarLong(p.id), b -> new Send(b.readVarLong()));
            }
            PayloadTypeRegistry.serverboundPlay().register(Send.TYPE, Send.CODEC);""")]
        changed = [("New.java", original[0][1].replace("writeVarLong", "writeLong"))]
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            proto = root / play_protocol.JAVA / "network/NetworkProtocol.java"
            proto.parent.mkdir(parents=True)
            with patch.dict(guard.__globals__, ROOT=root, _resolve_protocol_base=lambda _: "base",
                            _git_stdout=lambda _: version):
                for value, passed in ((73, False), (74, True)):
                    proto.write_text(version.replace("73", str(value)))
                    with patch.object(play_protocol, "sources", side_effect=[original, changed]):
                        report = guard(None)
                        self.assertEqual(report["passed"], passed)
                        self.assertEqual(report["changed_codecs"], {"serverbound:Send": ["New.java"]})

    def test_exact_candidate_and_missing_base(self):
        # Reproduce #380 in a shallow checkout. A new registration at the same
        # version must fail even if the local working tree has a higher version.
        guard = runpy.run_path(str(ROOT / "tools/fabric/verify-fast.py"))["check_protocol_bump"]
        payload = """
            record Snapshot(int id) implements CustomPacketPayload {
                static final StreamCodec<FriendlyByteBuf,Snapshot> CODEC = makeCodec();
            }
            PayloadTypeRegistry.clientboundPlay().register(Snapshot.TYPE, Snapshot.CODEC);"""
        before = [("Snapshot.java", payload)]
        after = before + [("ShadowClonesPayload.java", payload.replace("Snapshot", "ShadowClonesPayload"))]
        sources = {"base": before, "merge": after}
        versions = {"base": 55, "merge": 55}

        def git(args):
            if args[0] == "rev-parse":
                return {"target": "base", "HEAD": "merge"}.get(args[-1].split("^")[0])
            self.assertEqual(args[0], "show")
            return f"static final int VERSION = {versions[args[1].split(':')[0]]};"

        with patch.dict(guard.__globals__, _git_stdout=git), \
                patch.object(play_protocol, "sources", side_effect=lambda root, ref: sources[ref]):
            self.assertFalse(guard("missing", "HEAD")["passed"])
            self.assertFalse(guard("target", "missing")["passed"])
            report = guard("target", "HEAD")
            self.assertFalse(report["passed"])
            self.assertEqual(report["changed_codecs"], {"clientbound:ShadowClonesPayload": ["ShadowClonesPayload.java"]})
            versions["merge"] = 56
            self.assertTrue(guard("target", "HEAD")["passed"])


class HistoryTests(unittest.TestCase):
    """Run with full local history. CI exercises equivalent changes without fetching old media."""
    def test_historical_protocol_changes(self):
        guard = runpy.run_path(str(ROOT / "tools/fabric/verify-fast.py"))["check_protocol_bump"]
        for commit, expected, passed in (("38306f6f", "NetworkSetup.java", True),
                                         ("29d18f2c", "ShadowClonesPayload.java", False)):
            report = guard(commit + "^1", commit)
            self.assertEqual(report["passed"], passed, report)
            self.assertTrue(any(path.endswith(expected) for path in report["wire_changed_payloads"]), report)

    def test_historical_evidence(self):
        for base, tip, tests in (("4795efc4", "8758db3b", ["balance_roster_sword_frost"]),
                                 ("cc2992c9", "22acd880", ["ai_caster_policies", "ai_special_policies"]),
                                 ("b502eb4e^", "b502eb4e", ["ai_perception", "ai_full_match", "ai_strategy"])):
            records = [EvidenceBatchTests.record(name, commit=base) for name in tests]
            diff = evidence.compare_evidence(records, target_rev=tip, include_worktree=False)
            self.assertEqual(diff["rerun"]["gametests"], tests)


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
            self.assertIn("guiScale:3", options.read_text())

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


class MockGitHubBackend:
    """In-memory GitHub backend with fault injection and operation log for Issue #310 #9 tests."""

    def __init__(self, issues, sub_issues=None, blocked_by=None, prs=None):
        self.issues = {int(k): json.loads(json.dumps(v)) for k, v in issues.items()}
        self.sub_issues = {int(k): list(v) for k, v in (sub_issues or {}).items()}
        self.blocked_by = {int(k): list(v) for k, v in (blocked_by or {}).items()}
        self.prs = list(prs or [])
        self.ops = []
        self.fail_once = set()  # set of (op_name, issue_number)

    def _maybe_fail(self, op, number):
        key = (op, int(number))
        if key in self.fail_once:
            self.fail_once.remove(key)
            raise RuntimeError(f"Injected transient error on {op} #{number}")

    def get_issue(self, repo, number):
        return json.loads(json.dumps(self.issues[int(number)]))

    def get_sub_issues(self, repo, number):
        return json.loads(json.dumps(self.sub_issues.get(int(number), [])))

    def get_blocked_by(self, repo, number):
        return json.loads(json.dumps(self.blocked_by.get(int(number), [])))

    def list_related_prs(self, repo, issue_numbers):
        return json.loads(json.dumps(self.prs))

    def edit_issue_body(self, repo, number, body):
        self._maybe_fail("edit", number)
        self.ops.append(("edit", int(number)))
        iss = self.issues[int(number)]
        iss["body"] = body
        iss["updated_at"] = f"2026-12-21T05:00:{len(self.ops):02d}Z"

    def comment_issue(self, repo, number, body):
        self._maybe_fail("comment", number)
        self.ops.append(("comment", int(number)))
        iss = self.issues[int(number)]
        c = {"id": f"c{len(iss['comments']) + 1}", "body": body, "updated_at": f"2026-12-21T05:01:{len(self.ops):02d}Z"}
        iss["comments"].append(c)
        return c

    def close_issue(self, repo, number):
        self._maybe_fail("close", number)
        self.ops.append(("close", int(number)))
        iss = self.issues[int(number)]
        iss["state"] = "CLOSED"
        iss["updated_at"] = f"2026-12-21T05:02:{len(self.ops):02d}Z"


class ProgressSyncTests(unittest.TestCase):
    def _sample_fixture(self):
        import sync_progress

        issues = {
            310: {
                "number": 310,
                "title": "父票：角色精修工具",
                "state": "OPEN",
                "updated_at": "2026-12-21T04:00:00Z",
                "body": (
                    "## 人工手写备注\n"
                    "请保留这段人工编辑的说明与链接。\n\n"
                    "- [ ] 自动化回归通过\n"
                    "- [ ] 跳过项示例\n"
                    "- [ ] 人工确认手感与听感\n"
                    "- [ ] 版本过旧待复测项\n"
                ),
                "comments": [],
            },
            311: {
                "number": 311,
                "title": "子票：长场景稳定性",
                "state": "OPEN",
                "updated_at": "2026-12-21T04:05:00Z",
                "body": "Part of #310\n\n- [ ] 天刑与寒泽重复验证\n",
                "comments": [],
            },
        }
        sub_issues = {
            310: [{"number": 311, "title": "子票：长场景稳定性", "state": "OPEN", "blocked_by_open": 0}],
        }
        blocked_by = {
            310: [{"number": 300, "title": "前置基础设施", "state": "CLOSED"}],
            311: [{"number": 309, "title": "寒泽重做 PR 依赖", "state": "OPEN"}],
        }
        prs = [
            {
                "number": 320,
                "title": "feat: refinement tools",
                "state": "OPEN",
                "head": "feat/310-refinement-tools",
                "base": "main",
                "url": "https://github.com/xOyMoveO/MYRIAD/pull/320",
                "is_pr": True,
            }
        ]
        diff_report = {
            "schema": "myriad.evidence.v1",
            "target_commit": "4117df92",
            "sections": {
                "automated": [
                    {
                        "test_id": "myriad:tianxing_circuit",
                        "hero": "tianxing",
                        "evidence_commit": "4117df92",
                        "status": "current",
                        "result": "passed",
                        "advice": "",
                    },
                    {
                        "test_id": "myriad:chixiao_valor",
                        "hero": "chixiao",
                        "evidence_commit": "20350992",
                        "status": "stale",
                        "result": "passed",
                        "advice": "受源码变更影响，建议复测",
                    },
                ],
                "offline": [],
                "live": [],
                "skipped": [
                    {
                        "test_id": "scene:windows-panel",
                        "hero": "",
                        "evidence_commit": "4117df92",
                        "status": "skipped",
                        "result": "skipped",
                        "advice": "当前为 macOS 环境，按要求跳过",
                    }
                ],
                "manual": [
                    {
                        "test_id": "manual:feel-audio",
                        "hero": "chixiao",
                        "evidence_commit": "4117df92",
                        "status": "pending_manual",
                        "result": "pending_manual",
                        "advice": "待人工确认手感与听感",
                    }
                ],
            },
            "rerun": {"gametests": ["chixiao_valor"], "scenes": []},
        }
        rules = [
            {"issue": 310, "match": "自动化回归通过", "evidence_ids": ["myriad:tianxing_circuit"]},
            {"issue": 310, "match": "跳过项示例", "evidence_ids": ["scene:windows-panel"]},
            {"issue": 310, "match": "人工确认手感与听感", "evidence_ids": ["manual:feel-audio"]},
            {"issue": 310, "match": "版本过旧待复测项", "evidence_ids": ["myriad:chixiao_valor"]},
            {"issue": 311, "match": "天刑与寒泽重复验证", "evidence_ids": ["myriad:tianxing_circuit"]},
        ]
        backend = MockGitHubBackend(issues, sub_issues, blocked_by, prs)
        return sync_progress, backend, diff_report, rules

    def test_preview_only_and_guards_skipped_manual_stale(self):
        sync_progress, backend, diff_report, rules = self._sample_fixture()
        plan = sync_progress.build_plan(
            backend, repo="xOyMoveO/MYRIAD", parent_issue=310, diff_report=diff_report, rules=rules
        )
        # Default preview must perform zero writes.
        self.assertEqual(backend.ops, [])
        preview = sync_progress.render_preview(plan)
        self.assertIn("仅预览", preview)
        self.assertIn("PR `#320`", preview)
        self.assertIn("未关闭阻塞：#309", preview)
        self.assertIn("未关闭阻塞：无", preview)

        # Only the current passed automated item is checked; skipped, manual, and stale stay unchecked.
        p310 = plan["issues"]["310"]
        self.assertEqual(len(p310["checkbox_changes"]), 1)
        self.assertIn("- [x] 自动化回归通过", p310["proposed_body"])
        self.assertIn("- [ ] 跳过项示例", p310["proposed_body"])
        self.assertIn("- [ ] 人工确认手感与听感", p310["proposed_body"])
        self.assertIn("- [ ] 版本过旧待复测项", p310["proposed_body"])
        self.assertIn("请保留这段人工编辑的说明与链接。", p310["proposed_body"])
        held_reasons = " | ".join(h["reason"] for h in p310["held_back"])
        self.assertIn("skipped", held_reasons)
        self.assertIn("manual", held_reasons)
        self.assertIn("stale", held_reasons)

    def test_idempotent_repeat_publish_and_explicit_target_scope(self):
        sync_progress, backend, diff_report, rules = self._sample_fixture()
        plan = sync_progress.build_plan(
            backend, repo="xOyMoveO/MYRIAD", parent_issue=310, diff_report=diff_report, rules=rules
        )
        with tempfile.TemporaryDirectory() as tmp:
            state_path = Path(tmp) / "state.json"
            # Publish only #310; #311 must remain untouched.
            res1 = sync_progress.publish_plan(backend, plan, targets=[310], state_file=state_path)
            self.assertTrue(res1["ok"])
            self.assertEqual(res1["results"][0]["body"], "updated_and_verified")
            self.assertEqual(res1["results"][0]["comment"], "posted_and_verified")
            self.assertEqual(backend.issues[311]["comments"], [])
            self.assertIn("- [ ] 天刑与寒泽重复验证", backend.issues[311]["body"])
            self.assertEqual(len(backend.issues[310]["comments"]), 1)

            # Re-run publish (even with a fresh plan and no state file): zero duplicate comments.
            plan2 = sync_progress.build_plan(
                backend, repo="xOyMoveO/MYRIAD", parent_issue=310, diff_report=diff_report, rules=rules
            )
            res2 = sync_progress.publish_plan(backend, plan2, targets=[310])
            self.assertTrue(res2["ok"])
            self.assertEqual(res2["results"][0]["body"], "noop")
            self.assertEqual(res2["results"][0]["comment"], "skipped_duplicate")
            self.assertEqual(len(backend.issues[310]["comments"]), 1)

            # Attempting to publish to a PR number is rejected by PR body policy.
            res_pr = sync_progress.publish_plan(backend, plan, targets=[320])
            self.assertFalse(res_pr["ok"])
            self.assertEqual(res_pr["results"][0]["status"], "rejected_pr_body_policy")

    def test_concurrent_remote_edit_is_never_overwritten(self):
        sync_progress, backend, diff_report, rules = self._sample_fixture()
        plan = sync_progress.build_plan(
            backend, repo="xOyMoveO/MYRIAD", parent_issue=310, diff_report=diff_report, rules=rules
        )
        # Simulate concurrent human edit after preview was built.
        backend.issues[310]["body"] += "\n人工刚刚补充的新结论。\n"
        backend.issues[310]["updated_at"] = "2026-12-21T04:59:59Z"

        res = sync_progress.publish_plan(backend, plan, targets=[310])
        self.assertFalse(res["ok"])
        self.assertEqual(res["results"][0]["status"], "conflict")
        self.assertEqual(backend.ops, [])
        self.assertIn("人工刚刚补充的新结论。", backend.issues[310]["body"])
        self.assertIn("- [ ] 自动化回归通过", backend.issues[310]["body"])

    def test_partial_failure_recovery_and_standalone_close_comment(self):
        sync_progress, backend, diff_report, rules = self._sample_fixture()
        plan = sync_progress.build_plan(
            backend,
            repo="xOyMoveO/MYRIAD",
            parent_issue=310,
            diff_report=diff_report,
            rules=rules,
            close_issues=[311],
            close_reason="子任务全部自动验证通过，按规范先独立说明后关闭。",
        )
        # Inject transient failure on #311 comment; #310 succeeds while #311 fails before close.
        backend.fail_once.add(("comment", 311))
        with tempfile.TemporaryDirectory() as tmp:
            state_path = Path(tmp) / "resume.json"
            res1 = sync_progress.publish_plan(backend, plan, targets=[310, 311], state_file=state_path)
            self.assertFalse(res1["ok"])
            self.assertEqual(res1["results"][0]["status"], "ok")
            self.assertEqual(res1["results"][1]["status"], "failed")
            self.assertEqual(backend.issues[311]["state"], "OPEN")  # Must NOT close when standalone comment failed!

            # Resume same plan with same state file: #310 skipped cleanly, #311 finishes comment -> close in order.
            ops_before = len(backend.ops)
            res2 = sync_progress.publish_plan(backend, plan, targets=[310, 311], state_file=state_path)
            self.assertTrue(res2["ok"])
            self.assertEqual(res2["results"][0]["body"], "resumed_already_done")
            self.assertEqual(res2["results"][0]["comment"], "skipped_duplicate")
            self.assertEqual(res2["results"][1]["body"], "resumed_already_done")
            self.assertEqual(res2["results"][1]["comment"], "posted_and_verified")
            self.assertEqual(res2["results"][1]["close"], "closed_and_verified")
            self.assertEqual(backend.issues[311]["state"], "CLOSED")
            self.assertEqual(len(backend.issues[310]["comments"]), 1)
            self.assertEqual(len(backend.issues[311]["comments"]), 1)
            # Standalone comment precedes close_issue.
            self.assertEqual(backend.ops[ops_before:], [("comment", 311), ("close", 311)])


if __name__ == "__main__":
    unittest.main()
