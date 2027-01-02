"""Isolated capacity, process and loopback tests, without launching Minecraft or Gradle."""
import io
import json
import os
from pathlib import Path
import runpy
import socket
import subprocess
import sys
import tempfile
import unittest
import uuid
from unittest.mock import Mock, patch

import session_capacity as capacity

TOOLS = Path(__file__).resolve().parent
DEV = runpy.run_path(str(TOOLS / "dev-session.py"))
GLOBALS = DEV["run_managed"].__globals__


class CapacityTests(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name).resolve()
        self.tree = self.root / "tree-a"
        self.other = self.root / "tree-b"
        self.tree.mkdir()
        self.other.mkdir()
        self.sid = "a" * 32
        self.enterContext(patch.dict(os.environ, MYRIAD_CAPACITY_DIR=str(self.root / "shared"),
                                     MYRIAD_CAPACITY_WAIT="0"))
        os.environ.pop("MYRIAD_CAPACITY_ID", None)
        self.enterContext(patch("sys.stdout", io.StringIO()))
        directory = self.tree / "outputs/dev-session"
        self.enterContext(patch.dict(GLOBALS, ROOT=self.tree, STATE_DIR=directory,
                                    STATE_FILE=directory / "state.json", owned_processes=lambda _: set(),
                                    stop_owned=Mock()))

    def occupied(self):
        sock = self.enterContext(socket.socket())
        sock.bind(("127.0.0.1", 0))
        sock.listen()
        return sock.getsockname()[1]

    def test_bridge_avoidance_rcon_and_explicit_port(self):
        busy = self.occupied()
        while busy > 65530:
            busy = self.occupied()
        ports = capacity.select_ports({"pilot": busy, "observer": busy}, busy - 1)
        self.assertEqual(len(set(ports.values())), 4)
        self.assertNotIn(busy, ports.values())
        self.assertEqual(ports["rcon"], ports["server"] + 1)
        for port in (busy, busy - 1, 0, 65535):
            with self.subTest(port=port), self.assertRaises(SystemExit):
                capacity.select_ports({}, port, explicit=True)

    def test_cross_checkout_exclusion_and_queued_recovery(self):
        capacity.acquire(self.tree, "smoke", self.sid)
        cmd = ("from pathlib import Path; import session_capacity as c; "
               f"root = Path({str(self.other)!r}); "
               "c.acquire(root, 'duo', 'b'*32); print('acquired'); c.release(root, 'b'*32)")
        with subprocess.Popen([sys.executable, "-B", "-c", cmd], cwd=TOOLS, text=True,
                              stdout=subprocess.PIPE, stderr=subprocess.PIPE,
                              env=dict(os.environ, MYRIAD_CAPACITY_WAIT="8")) as other:
            self.assertIn("tree-a", other.stderr.readline())
            self.assertFalse(capacity.release(self.other, self.sid))
            self.assertFalse(capacity.release(self.tree, "b" * 32))
            self.assertEqual(capacity.status()["sessionId"], self.sid)
            self.assertTrue(capacity.release(self.tree, self.sid))
            out, err = other.communicate(timeout=12)
            self.assertEqual(other.returncode, 0, err)
            self.assertEqual(out.strip(), "acquired")
        self.assertEqual(capacity.status(), {})

    def test_dead_owner_does_not_reclaim_live_jvms(self):
        cmd = ("from pathlib import Path; import session_capacity as c, os; "
               f"c.acquire(Path({str(self.tree)!r}), 'smoke', 'c'*32); os._exit(9)")
        result = subprocess.run([sys.executable, "-B", "-c", cmd], cwd=TOOLS)
        self.assertEqual(result.returncode, 9)
        with patch.object(capacity, "owned_processes", return_value={234}):
            with self.assertRaisesRegex(SystemExit, "validation busy"):
                capacity.acquire(self.other, "budget", self.sid)
        with patch.object(capacity, "owned_processes", return_value=set()):
            capacity.acquire(self.other, "budget", self.sid)
        self.assertEqual(capacity.status()["task"], "budget")

    def test_interrupted_batch_stays_reserved_while_java_exits(self):
        with patch.object(capacity, "owned_processes", return_value={234}) as tagged:
            with capacity.batch(self.tree, "gametests"):
                sid = capacity.status()["sessionId"]
            self.assertEqual(capacity.status()["pid"], 0)
            tagged.assert_called_with(sid)
            with self.assertRaisesRegex(SystemExit, "validation busy"):
                capacity.acquire(self.other, "smoke", self.sid)
        with patch.object(capacity, "owned_processes", return_value=set()):
            self.assertEqual(capacity.status(), {})

    def test_nested_batch_keeps_parent_and_releases_on_error(self):
        with self.assertRaisesRegex(RuntimeError, "fake"):
            with capacity.batch(self.tree, "ai-budget"):
                owner = capacity.status()
                with capacity.batch(self.tree, "nested"):
                    self.assertEqual(capacity.status(), owner)
                with self.assertRaisesRegex(SystemExit, "validation busy"):
                    with capacity.batch(self.other, "gametests"):
                        self.fail("different checkout admitted")
                self.assertEqual(capacity.status(), owner)
                raise RuntimeError("fake")
        self.assertEqual(capacity.status(), {})
        self.assertNotIn("MYRIAD_CAPACITY_ID", os.environ)

    def test_duo_handoff_reuse_and_safe_restore(self):
        cfg = self.tree / "run-fabric-client/config/mcpfabric.config.json"
        cfg.parent.mkdir(parents=True)
        original = dict(host="127.0.0.1", requireAuth=True, token="bridge-secret", port=self.occupied())
        cfg.write_text(json.dumps(original), encoding="utf-8")
        watcher = Mock(pid=os.getpid())
        watcher.poll.return_value = None
        def fake_up(args):
            state = DEV["load_state"]()
            self.assertEqual(state["ports"]["server"], args.port)
            DEV["_prep_mod"].set_bridge_port(cfg.parents[1], state["ports"]["pilot"])
            return 0
        with patch.dict(GLOBALS, cmd_up=fake_up), patch("subprocess.Popen", return_value=watcher) as popen:
            for _ in range(2):
                args = DEV["build_parser"]().parse_args(["up", "--mode", "duo"])
                args.hidden = True
                DEV["run_managed"](args)
            popen.assert_called_once()
        row = capacity.status()
        self.assertEqual(row["sessionId"], args.sid)
        self.assertNotIn("bridge-secret", json.dumps(row))
        self.assertNotEqual(row["ports"]["pilot"], original["port"])
        self.assertEqual(json.loads(cfg.read_text())["token"], original["token"])
        DEV["stop_session"](self.sid)
        self.assertEqual(capacity.status(), row)
        DEV["stop_session"](args.sid)
        self.assertEqual(json.loads(cfg.read_text()), original)
        self.assertEqual(capacity.status(), {})

    def test_launch_failure_releases_own_slot(self):
        args = DEV["build_parser"]().parse_args(["smoke"])
        args.hidden = True
        with patch("subprocess.Popen", side_effect=OSError("test")), self.assertRaises(OSError):
            DEV["run_managed"](args)
        self.assertEqual(DEV["load_state"](), {})
        self.assertEqual(capacity.status(), {})

    def test_repository_entrypoints_enforce_busy_slot(self):
        capacity.acquire(self.tree, "duo", self.sid)
        for script, args, execution in (
            ("fabric/run-ci-gametests.py", ["ai_perception"], "run_selected"),
            ("balance/replay/run_ai_matches.py", ["--output", str(self.other)], "run"),
        ):
            path = TOOLS.parent / script
            with self.subTest(script=script), patch.object(sys, "argv", [str(path), *args]), \
                    patch.object(sys, "path", [str(path.parent), *sys.path]):
                main = runpy.run_path(str(path))["main"]
                entry = Mock()
                with patch.dict(main.__globals__, {execution: entry}), self.assertRaisesRegex(SystemExit, "busy"):
                    main()
                entry.assert_not_called()
        self.assertEqual(capacity.status()["sessionId"], self.sid)

    def test_lightweight_queries_while_busy(self):
        capacity.acquire(self.tree, "duo", self.sid)
        for script, args in (("fabric/run-ci-gametests.py", ["--list", "ai_perception"]),
                             ("balance/replay/run_ai_matches.py", ["--dry-run", "--output", str(self.other)])):
            result = subprocess.run([sys.executable, "-B", str(TOOLS.parent / script), *args], timeout=10,
                                    cwd=self.other, text=True, capture_output=True)
            self.assertEqual(result.returncode, 0, result.stderr)
        self.assertFalse(list(self.other.iterdir()))
        self.assertEqual(capacity.status()["sessionId"], self.sid)




class QueueTests(unittest.TestCase):
    def test_fifo_cancel_and_revision(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp).resolve()
            env = dict(MYRIAD_CAPACITY_DIR=str(root / "slots"), MYRIAD_CAPACITY_WAIT="20",
                       CODEX_THREAD_ID="test-thread", MYRIAD_TASK_OWNER="a")
            self.enterContext(patch.dict(os.environ, env))
            code = ("import session_capacity as c,sys; from pathlib import Path; "
                    "r=Path(sys.argv[1]); c.acquire(r, 'queued', sys.argv[2]); "
                    "(r/'order').open('a').write(sys.argv[2][0]); c.release(r,sys.argv[2])")
            capacity.acquire(root, "hold", "0" * 32)
            children = []
            try:
                for letter in "abc":
                    child = subprocess.Popen([sys.executable, "-B", "-c", code, str(root), letter * 32],
                                             cwd=TOOLS, text=True, stderr=subprocess.PIPE)
                    children.append(child)
                    self.assertIn("position=", child.stderr.readline())
                rows = capacity.queue_status()["waiting"]
                self.assertEqual(len(rows), 3)
                with patch.dict(os.environ, MYRIAD_TASK_OWNER="b"), self.assertRaises(SystemExit):
                    capacity.queue_status(rows[1]["ticket"])
                capacity.queue_status(rows[1]["ticket"])
                capacity.release(root, "0" * 32)
                for index, child in enumerate(children):
                    _, err = child.communicate(timeout=10)
                    if index == 1:
                        self.assertIn("not started", err)
                    else:
                        self.assertEqual(child.returncode, 0, err)
                self.assertEqual((root / "order").read_text(), "ac")
                self.assertFalse(capacity.queue_status()["waiting"])
            finally:
                for child in children:
                    if child.poll() is None:
                        child.terminate()
                        child.wait(timeout=5)

    def test_changed_plan_cannot_start(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp).resolve()
            with patch.dict(os.environ, MYRIAD_CAPACITY_DIR=str(root / "shared")), \
                    patch.object(capacity, "_inputs", side_effect=["old", "new"]), \
                    patch.object(capacity.time, "sleep", side_effect=lambda _: capacity.release(root, "a"*32)):
                path = capacity._record()
                path.parent.mkdir()
                capacity._write(path, dict(pid=os.getppid(), sessionId="a"*32, task="busy", checkout=str(root)))
                with self.assertRaisesRegex(SystemExit, "plan changed"):
                    capacity.acquire(root, "new", "b"*32)
                self.assertEqual(capacity.status(), {})


class RetentionTests(unittest.TestCase):
    def test_retain_baseline_failures_and_reference(self):
        import retention
        with tempfile.TemporaryDirectory() as tmp, patch.dict(os.environ, MYRIAD_KEEP_RAW="0"):
            root = Path(tmp).resolve()
            for status, keep in (("passed", "1"), ("failed", "0"), ("passed", "0")):
                cid = str(uuid.uuid4())
                folder = root / "outputs" / cid
                src = root / "screenshots/myriad" / cid / "frame-000.png"
                dst = folder / "copy.png"
                src.parent.mkdir(parents=True)
                folder.mkdir(parents=True)
                src.write_bytes(b"frame")
                dst.write_bytes(b"frame")
                (folder / "index.html").write_text('<img src="copy.png">')
                with patch.dict(os.environ, MYRIAD_KEEP_RAW=keep):
                    result = retention.finish(folder, "test", status, [(src, dst, root, cid)], references=["index.html"])
                self.assertEqual(src.exists(), keep == "1" or status == "failed")
                self.assertEqual(result["reclaimed"], 0 if src.exists() else 5)
                self.assertEqual(dst.read_bytes(), b"frame")
                self.assertTrue((folder / "index.html").is_file())


if __name__ == "__main__":
    unittest.main()
