"""Stop window and passive CLI status for a single checkout and session."""
from contextlib import contextmanager
import json
import errno
import os
from pathlib import Path
import subprocess
import sys
import time

from session_control import pid_alive, process_options


@contextmanager
def lifecycle_lock(directory):
    """Serialize compare-and-replace, spawning and teardown, including on Windows."""
    directory.mkdir(parents=True, exist_ok=True)
    with (directory / "lifecycle.lock").open("a+b") as f:
        if os.name == "nt":
            import msvcrt
            f.seek(0)
            while True:
                try:
                    msvcrt.locking(f.fileno(), msvcrt.LK_NBLCK, 1)
                    break
                except OSError as exc:
                    if exc.errno not in (errno.EACCES, errno.EAGAIN):
                        raise
                    time.sleep(.1)
        else:
            import fcntl
            fcntl.flock(f, fcntl.LOCK_EX)
        yield  # Closing the file releases the lock even after process failure.


def launch():
    cmd = ["java", "-Xmx48m"]
    if sys.platform == "darwin":
        cmd.append("-Dapple.awt.UIElement=true")
    cmd.append(str(Path(__file__).with_name("StopGame.java")))
    try:
        return subprocess.Popen(cmd, stdin=subprocess.PIPE, **process_options())
    except OSError:
        print("Stop window unavailable. Use dev-session.py down.", flush=True)
        return None


def snapshot(state, path, client):
    if not state:
        return {"mode": "none"}
    now = time.time()
    try:
        last = path.stat().st_mtime
    except FileNotFoundError:
        return {"mode": "none"}
    age = max(0, now - last)
    roles = {}
    for role, pid in state["pids"].items():
        if not pid_alive(pid):
            roles[role] = "exited"
            continue
        roles[role] = "running"
        if role == "server":
            continue
        try:
            lease = client(role).rpc("myriad.sessionIdle", timeout=.8)
            if lease.get("sessionId") == state["sessionId"]:
                age = min(age, lease["seconds"])
                roles[role] = "connected " + lease.get("capture", "")
            else:
                roles[role] = "foreign"
        except (OSError, ValueError, RuntimeError, KeyError):
            roles[role] = "waiting for bridge"
    idle = state.get("idleSeconds")
    return dict(mode=state["mode"], revision=state.get("revision"), roles=roles,
                stage=state.get("stage", "starting" if state.get("starting") else "ready"),
                elapsed=int(now - state.get("created", last)),
                idleRemaining=max(0, int(idle - age)) if idle and not state.get("starting") else None)


def spawn_capture(root, command, **kwargs):
    """Do not launch a late client after a finite task was cancelled during build."""
    directory = root / "outputs/dev-session"
    with lifecycle_lock(directory):
        state = json.loads((directory / "state.json").read_text(encoding="utf-8"))
        if state["sessionId"] != os.environ["MYRIAD_SESSION_ID"]:
            raise RuntimeError("Session replaced")
        marker = "-Dmyriad.sessionId=" + state["sessionId"]
        if marker not in command:
            command.insert(1, marker)
        return subprocess.Popen(command, **kwargs)
