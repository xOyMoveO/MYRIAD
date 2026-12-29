"""One heavy validation job per user across checkouts. Never signal another job."""
from contextlib import contextmanager
import json
import math
import os
from pathlib import Path
import secrets
import socket
import sys
import time

from session_control import owned_processes, pid_alive, reserve
from session_panel import lifecycle_lock


def _record():
    home = Path(os.environ.get("MYRIAD_CAPACITY_DIR") or Path.home() / ".cache/myriad/validation")
    if not home.is_absolute():
        raise SystemExit("MYRIAD_CAPACITY_DIR must be absolute across checkouts")
    return home / "active.json"


def _read(path):
    try:
        return json.loads(path.read_text(encoding="utf-8"))
    except FileNotFoundError:
        return {}


def _write(path, row):
    tmp = path.with_suffix(f".{secrets.token_hex(8)}.tmp")
    try:
        reserve(tmp, json.dumps(row))
        tmp.replace(path)
    finally:
        tmp.unlink(missing_ok=True)


def _active(row):
    # Even a killed manager can leave detached, tagged launchers or JVMs alive.
    return bool(row and (pid_alive(row["pid"]) or owned_processes(row["sessionId"])))


def status():
    path = _record()
    if not path.exists():
        return {}
    with lifecycle_lock(path.parent / "guard"):
        row = _read(path)
        return row if _active(row) else {}


def _available(port, assigned):
    if port in assigned.values() or not 1 <= port <= 65535:
        return False
    with socket.socket() as sock:
        if hasattr(socket, "SO_EXCLUSIVEADDRUSE"):
            sock.setsockopt(socket.SOL_SOCKET, socket.SO_EXCLUSIVEADDRUSE, 1)
        try:
            sock.bind(("127.0.0.1", port))
        except OSError:
            return False
    return True


def select_ports(bridges, server=None, explicit=False):
    """Reserve the set together in the registry. The JVM must still bind each socket."""
    ports = {}
    if server is not None:
        if not 1 <= server <= 65534:
            raise SystemExit("Server port must be 1–65534 to leave room for RCON")
        for candidate in range(server, min(65535, server + (1 if explicit else 128))):
            if _available(candidate, ports) and _available(candidate + 1, ports):
                ports.update(server=candidate, rcon=candidate + 1)
                break
        else:
            raise SystemExit(f"Server/RCON port pair unavailable at {server}/{server + 1}. Choose --port.")
    for role, preferred in bridges.items():
        for port in (preferred, *range(25599, 25727)):
            if _available(port, ports):
                ports[role] = port
                break
        else:
            raise SystemExit(f"No free loopback port for {role}")
    return ports


def acquire(root, task, sid, *, bridges=None, server=None, explicit=False):
    path = _record()
    try:
        wait = float(os.environ.get("MYRIAD_CAPACITY_WAIT", "120"))
        if not math.isfinite(wait) or wait < 0:
            raise ValueError
    except ValueError:
        raise SystemExit("MYRIAD_CAPACITY_WAIT must be a nonnegative number of seconds")
    deadline = time.monotonic() + wait
    previous = None
    while True:
        with lifecycle_lock(path.parent / "guard"):
            owner = _read(path)
            if not _active(owner):
                ports = select_ports(bridges or {}, server, explicit)
                _write(path, dict(task=task, sessionId=sid, checkout=str(root.resolve()),
                                  started=time.time(), pid=os.getpid(), ports=ports))
                return ports
        message = (f"MYRIAD validation busy: {owner['task']} at {owner['checkout']} "
                   f"(pid {owner['pid']}, session {owner['sessionId']}, ports {owner['ports']})")
        if (owner["sessionId"] in (os.environ.get("MYRIAD_CAPACITY_ID"), os.environ.get("MYRIAD_SESSION_ID"))
                or owner["pid"] == os.getpid() or time.monotonic() >= deadline):
            raise SystemExit(message)
        if previous != owner["sessionId"]:
            print(f"{message}. Waiting up to {wait:g}s.", file=sys.stderr, flush=True)
            previous = owner["sessionId"]
        time.sleep(min(1, max(0, deadline - time.monotonic())))


def _change(root, sid, watcher_pid):
    path = _record()
    if path.exists():
        with lifecycle_lock(path.parent / "guard"):
            row = _read(path)
            if row.get("sessionId") == sid and row.get("checkout") == str(root.resolve()):
                if watcher_pid is not None:
                    _write(path, dict(row, pid=watcher_pid))
                else:
                    path.unlink()
                return True
    return False


def handoff(root, sid, watcher_pid):
    if not _change(root, sid, watcher_pid):
        raise RuntimeError("Validation reservation changed during startup")


def release(root, sid):
    return _change(root, sid, None)


@contextmanager
def batch(root, task):
    """Hold the whole comparison batch, including inter-run gaps and result archival."""
    parent = os.environ.get("MYRIAD_CAPACITY_ID")
    if parent:
        row = status()
        if row.get("sessionId") == parent and row.get("checkout") == str(root.resolve()):
            yield  # Synchronous nested command. Only its parent may release the slot.
            return
    sid = secrets.token_hex(16)
    acquire(root, task, sid)
    os.environ["MYRIAD_CAPACITY_ID"] = sid
    try:
        yield
    finally:
        if parent is not None:
            os.environ["MYRIAD_CAPACITY_ID"] = parent
        else:
            os.environ.pop("MYRIAD_CAPACITY_ID", None)
        # Timeout or interruption can outlive the wrapper. PID 0 leaves the
        # reservation tied solely to its tagged JVMs until the last one exits.
        if owned_processes(sid):
            _change(root, sid, 0)
        else:
            release(root, sid)
