"""Private lifecycle helpers for dev-session.py. No game launch entry point here."""
import os
import re
import signal
import subprocess
import time
from pathlib import Path


WINDOWS = os.name == "nt"


def gradle_command(*args):
    # cwd is the repository root. Keep user-provided paths as single argv entries.
    wrapper = [".\\gradlew.bat"] if WINDOWS else ["bash", "./gradlew"]
    return [*wrapper, "--no-daemon", *args]


def adapter_command(bridge):
    return gradle_command("--offline", "--console=plain", f"-PmyriadBridgeJar={bridge.resolve()}", "myriadAdapter")


def process_options(detach=False):
    if WINDOWS:
        # CREATE_NO_WINDOW, optionally CREATE_NEW_PROCESS_GROUP.
        return {"creationflags": 0x08000000 | (0x00000200 if detach else 0)}
    return {"start_new_session": True} if detach else {}


def pid_alive(pid):
    if not pid or pid <= 0:
        return False
    if WINDOWS:
        # os.kill(pid, 0) can terminate the process on Windows. Query a read-only handle.
        import ctypes
        from ctypes import wintypes
        api = ctypes.WinDLL("kernel32", use_last_error=True)
        api.OpenProcess.argtypes = (wintypes.DWORD, wintypes.BOOL, wintypes.DWORD)
        api.OpenProcess.restype = wintypes.HANDLE
        api.WaitForSingleObject.argtypes = (wintypes.HANDLE, wintypes.DWORD)
        api.CloseHandle.argtypes = (wintypes.HANDLE,)
        handle = api.OpenProcess(0x00100000, False, pid)  # SYNCHRONIZE
        if not handle:
            return ctypes.get_last_error() == 5
        try:
            return api.WaitForSingleObject(handle, 0) == 258  # WAIT_TIMEOUT
        finally:
            api.CloseHandle(handle)
    try:
        os.kill(pid, 0)
        return True
    except OSError:
        return False


def launch_env(session_id, hidden):
    env = dict(os.environ, MYRIAD_SESSION_ID=session_id, MYRIAD_BACKGROUND="1" if hidden else "0")
    if hidden:
        env.update(SDL_MAC_BACKGROUND_APP="1", SDL_WINDOW_ACTIVATE_WHEN_SHOWN="0",
                   SDL_WINDOW_ACTIVATE_WHEN_RAISED="0", SDL_FORCE_RAISEWINDOW="0")
    return env


def owned_processes(session_id):
    """Match both wrapper and JVM by exact random tag. Loom may launch Java in a different group."""
    if not re.fullmatch("[0-9a-f]{32}", session_id or ""):
        return set()
    if WINDOWS:
        command = ["powershell.exe", "-NoLogo", "-NonInteractive", "-NoProfile", "-Command",
                   '$ErrorActionPreference="Stop"; Get-CimInstance Win32_Process | ForEach-Object { "$($_.ProcessId) $($_.CommandLine)" }']
    else:
        command = ["ps", "-axww", "-o", "pid=,command="]
    rows = subprocess.check_output(command, text=True, errors="replace", **process_options()).splitlines()
    marker = re.compile(r'(?:^|[\s"])-(?:PmyriadRun|Dmyriad\.sessionId)=' + session_id + r'(?:[\s"]|$)')
    return {int(parts[0]) for row in rows if len(parts := row.split(None, 1)) == 2 and parts[0].isdigit() and marker.search(parts[1])}


def stop_owned(session_id):
    """Recheck ownership before escalation. Never signal a PID from a stale state file."""
    for seconds, force in ((10, False), (4, True)):
        deadline = time.monotonic() + seconds
        sent = set()
        while True:
            current = owned_processes(session_id)
            if not current:
                return
            for pid in current - sent:
                try:
                    if WINDOWS:
                        subprocess.run(["taskkill", "/PID", str(pid), "/T", *(["/F"] if force else [])],
                                       check=False, **process_options())
                    else:
                        os.kill(pid, signal.SIGKILL if force else signal.SIGTERM)
                except ProcessLookupError:
                    pass
                sent.add(pid)
            if time.monotonic() >= deadline:
                break
            time.sleep(.3)
    if remaining := owned_processes(session_id):
        raise RuntimeError(f"Session processes still running: {sorted(remaining)}. State retained for down.")


def reserve(path: Path, state: str):
    path.parent.mkdir(parents=True, exist_ok=True)
    with os.fdopen(os.open(path, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600), "w", encoding="utf-8") as f:
        f.write(state)
