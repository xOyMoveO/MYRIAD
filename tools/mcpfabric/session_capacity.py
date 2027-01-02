"""One heavy validation job per user across checkouts. Never signal another job."""
from contextlib import contextmanager
import json
import math
import os
from pathlib import Path
import secrets
import socket
import subprocess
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


def _owner():
    return os.getenv("CODEX_THREAD_ID", "") + ":" + os.getenv("MYRIAD_TASK_OWNER", "")


def _inputs(root, plan):
    """Detect ref, source, fixture and command changes while waiting."""
    import hashlib
    digest = hashlib.sha256(json.dumps(plan, sort_keys=True).encode())
    if (root / ".git").exists():
        def git(*args):
            return subprocess.check_output(["git", *args], cwd=root)
        digest.update(git("rev-parse", "HEAD"))
        digest.update(git("diff", "--no-ext-diff", "--binary", "HEAD", "--"))
        for name in git("ls-files", "--others", "--exclude-standard", "-z").split(b"\0"):
            if name:
                file = root / os.fsdecode(name)
                digest.update(name)
                if file.is_file() and not file.is_symlink():
                    digest.update(file.read_bytes())
    return digest.hexdigest()


def _waiting(path):
    return [r for r in _read(path).get("waiting", []) if pid_alive(r["pid"])
            and time.time() - r["heartbeat"] < 90]


def queue_status(cancel=None):
    path = _record()
    queue = path.with_name("queue.json")
    with lifecycle_lock(path.parent / "guard"):
        rows = _waiting(queue)
        if cancel:
            item = next((r for r in rows if r["ticket"] == cancel), None)
            if not item or _owner() == ":" or item["owner"] != _owner():
                raise SystemExit("No matching waiting ticket owned by this task")
            rows.remove(item)
            _write(queue, {"waiting": rows})
        active = _read(path)
        return {"active": active if _active(active) else {}, "waiting": rows,
                "next": rows[0]["ticket"] if rows else None}


def acquire(root, task, sid, *, bridges=None, server=None, explicit=False, plan=None):
    path = _record()
    queue = path.with_name("queue.json")
    try:
        wait = float(os.environ.get("MYRIAD_CAPACITY_WAIT", "120"))
        if not math.isfinite(wait) or wait < 0:
            raise ValueError
    except ValueError:
        raise SystemExit("MYRIAD_CAPACITY_WAIT must be a nonnegative number of seconds")
    deadline = time.monotonic() + wait
    ticket = secrets.token_hex(10)

    def fingerprint():
        try:
            value = plan() if callable(plan) else plan
            return _inputs(root, [task, value, bridges, server, explicit, sys.argv[1:]])
        except (OSError, ValueError, subprocess.SubprocessError) as exc:
            raise SystemExit(f"MYRIAD not started: cannot check queued inputs: {exc}") from exc

    request = dict(ticket=ticket, owner=_owner(), task=task, checkout=str(root.resolve()),
                   pid=os.getpid(), submitted=time.time())
    previous = None
    try:
        while True:
            with lifecycle_lock(path.parent / "guard"):
                owner = _read(path)
                rows = _waiting(queue)
                ids = [r["ticket"] for r in rows]
                if previous is not None and ticket not in ids:
                    raise SystemExit(f"MYRIAD not started: ticket {ticket} cancelled or expired")
                if ticket not in ids:
                    rows.append(request)
                pos = next(i for i, r in enumerate(rows) if r["ticket"] == ticket)
                rows[pos]["heartbeat"] = time.time()
                occupied = _active(owner)
                if not occupied and pos == 0:
                    if previous is not None and request["inputs"] != fingerprint():
                        raise SystemExit("MYRIAD not started: checkout or plan changed while queued")
                    ports = select_ports(bridges or {}, server, explicit)
                    _write(path, dict(request, sessionId=sid, started=time.time(), ports=ports))
                    _write(queue, {"waiting": rows[1:]})
                    return ports
                if previous is None:
                    request["inputs"] = fingerprint()
                _write(queue, {"waiting": rows})
                holder = owner if occupied else rows[0]
                message = (f"MYRIAD validation busy: {holder['task']} at {holder['checkout']} "
                           f"(pid {holder['pid']}); ticket={ticket} position={pos + 1}")
                if (holder.get("sessionId") in (os.environ.get("MYRIAD_CAPACITY_ID", ""),
                                               os.environ.get("MYRIAD_SESSION_ID", ""))
                        or holder["pid"] == os.getpid() or time.monotonic() >= deadline):
                    raise SystemExit(f"MYRIAD not started: {message}")
                if previous != message:
                    print(f"{message}. Waiting up to {wait:g}s.", file=sys.stderr, flush=True)
                    previous = message
            time.sleep(min(.5, max(0, deadline - time.monotonic())))
    finally:
        with lifecycle_lock(path.parent / "guard"):
            rows = _waiting(queue)
            if any(r["ticket"] == ticket for r in rows):
                _write(queue, {"waiting": [r for r in rows if r["ticket"] != ticket]})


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
def batch(root, task, *, plan=None):
    """Hold the whole comparison batch, including inter-run gaps and result archival."""
    parent = os.environ.get("MYRIAD_CAPACITY_ID")
    if parent:
        row = status()
        if row.get("sessionId") == parent and row.get("checkout") == str(root.resolve()):
            yield  # Synchronous nested command. Only its parent may release the slot.
            return
    sid = secrets.token_hex(16)
    acquire(root, task, sid, plan=plan)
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

if __name__ == "__main__":
    import argparse
    parser = argparse.ArgumentParser(description="Show FIFO queue or cancel a waiting ticket of this task")
    parser.add_argument("--cancel")
    print(json.dumps(queue_status(parser.parse_args().cancel), ensure_ascii=False, indent=2))
