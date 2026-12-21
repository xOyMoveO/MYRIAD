"""Detached, passive terminal for a single checkout and session."""
from contextlib import contextmanager
import json
import errno
import os
import shlex
import subprocess
import sys
import time

from session_control import pid_alive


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


def launch(script, directory, sid):
    cmd = [sys.executable, str(script), "panel", "--session", sid]
    try:
        if sys.platform == "darwin":
            entry = directory / f"{sid}.command"
            entry.write_text("#!/bin/sh\nexec " + shlex.join(cmd) + "\n", encoding="utf-8")
            entry.chmod(0o700)
            subprocess.run(["open", "-g", "-a", "Terminal", str(entry)], check=True, timeout=5)
        elif os.name == "nt":
            info = subprocess.STARTUPINFO()
            info.dwFlags |= subprocess.STARTF_USESHOWWINDOW
            info.wShowWindow = 4  # SW_SHOWNOACTIVATE
            subprocess.Popen(cmd, startupinfo=info, creationflags=subprocess.CREATE_NEW_CONSOLE)
        elif os.environ.get("DISPLAY"):
            subprocess.Popen(["xterm", "-xrm", "XTerm*focusOnMap: false", "-e", *cmd], start_new_session=True)
        else:
            raise OSError("No desktop")
    except (OSError, subprocess.SubprocessError):
        print("Terminal unavailable. Run python tools/mcpfabric/dev-session.py panel or down.", flush=True)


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


@contextmanager
def keyboard():
    if os.name == "nt":
        import msvcrt
        def read():
            for _ in range(10):
                if msvcrt.kbhit():
                    return msvcrt.getwch()
                time.sleep(.1)
            return ""
        yield read
    else:
        import select
        import tty
        import termios
        original = termios.tcgetattr(sys.stdin)
        tty.setcbreak(sys.stdin)
        try:
            yield lambda: os.read(sys.stdin.fileno(), 1).decode("ascii", errors="ignore") if select.select([sys.stdin], [], [], 1)[0] else ""
        finally:
            termios.tcsetattr(sys.stdin, termios.TCSADRAIN, original)


def log_summary(path):
    # Only display known progress markers, never arbitrary log lines or arguments.
    import re
    with path.open("rb") as f:
        f.seek(max(0, path.stat().st_size - 32768))
        lines = f.read().decode("utf-8", errors="replace")
    return re.findall(r"> Task :[\w:]+|BUILD (?:SUCCESSFUL|FAILED)|\[(?:WARN|ERROR)\]|Done \([\d.]+s\)", lines)[-6:]


def monitor(sid, path, load, client, stop):
    if not sys.stdin.isatty():
        raise SystemExit("Run panel in a terminal. For non-interactive use: status --passive")
    logs = False
    error = ""
    with keyboard() as read:
        while True:
            state = load()
            if state.get("sessionId") != sid:
                print("Session ended or replaced.")
                return 0
            data = snapshot(state, path, client)
            print("\033[2J\033[HMYRIAD  ", path.parents[2], " ", sid[:8])
            print(json.dumps(data, ensure_ascii=False, indent=2))
            if logs:
                for role in state["pids"]:
                    log = path.parent / f"{role}.log"
                    if log.is_file():
                        print(log, *log_summary(log))
            print(error, "\n[S] stop session  [D] detach  [L] toggle log highlights", flush=True)
            key = read().lower()
            if key == "d":
                return 0
            if key == "l":
                logs = not logs
            if key == "s":
                print("Stopping ...", flush=True)
                try:
                    return stop(sid)
                except (RuntimeError, OSError, subprocess.SubprocessError) as exc:
                    error = f"{exc}. Retry S or run dev-session.py down --session {sid}"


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
