"""Offline lifecycle checks with an isolated state directory and no real processes."""
import io
import json
import os
from pathlib import Path
import runpy
import tempfile
import time
import unittest
from unittest.mock import Mock, patch

import session_control
import session_panel

session = runpy.run_path(str(Path(__file__).with_name("dev-session.py")))
globals_ = session["stop_session"].__globals__


class LifecycleTests(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        directory = Path(tmp.name)
        self.path = directory / "state.json"
        self.stop = Mock()
        self.enterContext(patch.dict(globals_, STATE_DIR=directory, STATE_FILE=self.path,
                                    stop_owned=self.stop, owned_processes=lambda sid: set()))
        self.enterContext(patch("sys.stdout", io.StringIO()))
        self.state = dict(sessionId="a"*32, mode="single", pids={}, idleSeconds=10,
                          checkout=str(session["ROOT"]), rconPassword="never print this")
        self.path.write_text(json.dumps(self.state))

    def test_duo_requires_both_entrypoints_and_mixins(self):
        root = self.path.parent
        resources = root / "resources/main"
        main = root / "classes/java/main/com/myriad"
        resources.mkdir(parents=True)
        main.mkdir(parents=True)
        (resources / "fabric.mod.json").write_text("{}")
        (resources / "myriad.mixins.json").write_text(json.dumps(dict(
            package="com.myriad", mixins=["ServerTest"], client=["ClientTest"])))
        for name in ("Myriad", "MyriadClient", "ServerTest"):
            (main / (name + ".class")).write_bytes(b"class")
        with self.assertRaisesRegex(RuntimeError, "ClientTest"):
            session["duo_launch_flags"](root)
        (main / "ClientTest.class").write_bytes(b"class")
        self.assertEqual(session["duo_launch_flags"](root), ("-x", "compileJava", "-x", "processResources"))

    def test_stale_window_and_wrong_checkout(self):
        session["stop_session"]("b"*32)
        with patch.dict(globals_, ROOT=self.path.parent):
            session["stop_session"](self.state["sessionId"])
        self.stop.assert_not_called()
        self.assertTrue(self.path.exists())

    def test_cancel_start_and_double_stop(self):
        sid = self.state["sessionId"]
        session["stop_session"](sid)
        session["stop_session"](sid)
        self.stop.assert_called_once_with(sid)
        with patch("subprocess.Popen") as spawn, self.assertRaises(RuntimeError):
            session["spawn_gradle_task"](sid, "runClient", self.path.parent / "log")
        spawn.assert_not_called()
        with self.assertRaises(RuntimeError):
            session["save_state"](self.state)
        self.assertFalse(self.path.exists())

    def test_passive_and_idle(self):
        self.state["pids"]["pilot"] = os.getpid()
        self.path.write_text(json.dumps(self.state))
        old = time.time() - 15
        os.utime(self.path, (old, old))
        before = self.path.stat().st_mtime_ns
        client = Mock()
        lease = dict(sessionId=self.state["sessionId"], seconds=3)
        client.return_value.rpc.return_value = lease
        data = session_panel.snapshot(self.state, self.path, client)
        self.assertEqual(data["idleRemaining"], 7)
        self.assertNotIn("never print", json.dumps(data))
        self.assertEqual(self.path.stat().st_mtime_ns, before)
        client.return_value.rpc.assert_called_once_with("myriad.sessionIdle", timeout=.8)
        lease["seconds"] = 20
        with patch.dict(globals_, BridgeClient=client), patch("time.sleep"):
            session["watch_session"](self.state["sessionId"])
        self.stop.assert_called_once_with(self.state["sessionId"])

    def test_windows_window_is_one_background_process(self):
        with patch.object(session_control, "WINDOWS", True), patch("sys.platform", "win32"), \
                patch.object(session_panel, "__file__", str(self.path.parent / "万象 工具/session_panel.py")), \
                patch("subprocess.Popen") as spawn:
            session_panel.launch()
        spawn.assert_called_once()
        cmd = spawn.call_args.args[0]
        self.assertEqual(cmd[-1], str(self.path.parent / "万象 工具/StopGame.java"))
        self.assertEqual(cmd[0], "java")
        self.assertEqual(spawn.call_args.kwargs["creationflags"], 0x08000000)

    def test_windows_command_line_isolation(self):
        sid = self.state["sessionId"]
        listing = f'12 cmd.exe /c ".\\gradlew.bat runServer -PmyriadRun={sid}"\n' + (
            f'13 "C:\\Program Files\\Java\\java.exe" "-Dmyriad.sessionId={sid}" player\n'
            f'14 java -Dmyriad.sessionId={sid}0 game\n15 java MineCraft')
        with patch.object(session_control, "WINDOWS", True), patch("subprocess.check_output", return_value=listing):
            self.assertEqual(session_control.owned_processes(sid), {12, 13})

    def test_button_or_close_requests_stop_once(self):
        window = Mock(returncode=42)
        window.poll.return_value = 42
        session["watch_loop"](self.state["sessionId"], window)
        self.stop.assert_called_once_with(self.state["sessionId"])

    def test_window_failure_does_not_stop_game(self):
        window = Mock(returncode=1)
        window.poll.return_value = 1
        with patch("time.sleep", side_effect=InterruptedError), self.assertRaises(InterruptedError):
            session["watch_loop"](self.state["sessionId"], window)
        self.stop.assert_not_called()


if __name__ == "__main__":
    unittest.main()
