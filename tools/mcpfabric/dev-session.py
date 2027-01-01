#!/usr/bin/env python3
"""One-stop launcher & orchestrator for isolated MYRIAD Fabric 26.3 test sessions.

Supports two workflows:
  1) --mode single : 1 JVM (integrated server in run-fabric-client) for fast model/UI/preview checks.
  2) --mode duo    : 3 JVMs (dedicated run-fabric-server + pilot + observer) for real multiplayer/match checks.

Subcommands:
  up          Launch a hidden test session. Use --visible to see it, --grab-mouse to play.
  check       Run title-screen assertions and exit.
  smoke       Render test frames in each dimension and exit.
  capture-*   Run a scene, first-person or lobby capture and exit.
  capture-match Record a real-time 1v1 in a running synthetic duo, including the result transition.
  start-match Drive H-lobby queue -> 1v1 proposal -> PLAYING (and optional --wave N) on a duo session.
  cmd         Run a server command (via loopback RCON in duo mode, or command.run in single mode).
  shot        Capture a raw PNG via myriad.capture and copy it to --out.
  status      Report process/bridge/game state for the current session.
  down        Release held inputs and cleanly stop processes started by this tool.
"""
from __future__ import annotations

import argparse
import json
import os
import secrets
import shutil
import signal
import socket
import struct
import subprocess
import sys
import time
from pathlib import Path
from urllib.error import URLError
from urllib.request import Request, urlopen

TOOLS_DIR = Path(__file__).resolve().parent
ROOT = TOOLS_DIR.parents[1]
STATE_DIR = ROOT / "outputs" / "dev-session"
STATE_FILE = STATE_DIR / "state.json"

sys.path.insert(0, str(TOOLS_DIR))
import importlib.util
import session_panel
import session_capacity
from session_control import (adapter_command, gradle_command, launch_env, owned_processes,
                             pid_alive, process_options, reserve, stop_owned)

_prep_spec = importlib.util.spec_from_file_location("prepare_fabric_client", TOOLS_DIR / "prepare-fabric-client.py")
_prep_mod = importlib.util.module_from_spec(_prep_spec)
_prep_spec.loader.exec_module(_prep_mod)
prepare_client = _prep_mod.prepare_client
DEFAULT_SERVER_PORT = _prep_mod.DEFAULT_SERVER_PORT


# ---------------------------------------------------------------------------
# Pure-stdlib Source RCON client (loopback only, for dedicated runServer)
# ---------------------------------------------------------------------------
class RconClient:
    AUTH = 3
    EXEC = 2
    RESPONSE = 0

    def __init__(self, host: str, port: int, password: str, timeout: float = 10.0) -> None:
        self.host = host
        self.port = port
        self.password = password
        self.timeout = timeout

    @staticmethod
    def _pack(req_id: int, pkt_type: int, payload: str) -> bytes:
        body = payload.encode("utf-8") + b"\x00\x00"
        return struct.pack("<iii", len(body) + 8, req_id, pkt_type) + body

    @staticmethod
    def _recv_exact(sock: socket.socket, n: int) -> bytes:
        buf = bytearray()
        while len(buf) < n:
            chunk = sock.recv(n - len(buf))
            if not chunk:
                raise ConnectionError("RCON socket closed unexpectedly")
            buf.extend(chunk)
        return bytes(buf)

    def _read_packet(self, sock: socket.socket) -> tuple[int, int, str]:
        (length,) = struct.unpack("<i", self._recv_exact(sock, 4))
        raw = self._recv_exact(sock, length)
        req_id, pkt_type = struct.unpack("<ii", raw[:8])
        payload = raw[8:-2].decode("utf-8", errors="replace")
        return req_id, pkt_type, payload

    def command(self, cmd: str) -> str:
        with socket.create_connection((self.host, self.port), timeout=self.timeout) as sock:
            sock.settimeout(self.timeout)
            sock.sendall(self._pack(1, self.AUTH, self.password))
            req_id, _, _ = self._read_packet(sock)
            if req_id == -1:
                raise RuntimeError("RCON authentication failed")
            sock.sendall(self._pack(2, self.EXEC, cmd))
            _, _, body = self._read_packet(sock)
            return body

    def ping(self) -> bool:
        try:
            self.command("list")
            return True
        except Exception:
            return False


# ---------------------------------------------------------------------------
# MCPFabric RPC helper
# ---------------------------------------------------------------------------
class BridgeClient:
    def __init__(self, role: str) -> None:
        self.role = role
        self.run_dir = ROOT / ("run-fabric-client" if role == "pilot" else "run-fabric-observer")
        cfg_path = self.run_dir / "config" / "mcpfabric.config.json"
        if not cfg_path.exists():
            raise RuntimeError(f"Missing MCPFabric config for {role}: {cfg_path}")
        cfg = json.loads(cfg_path.read_text(encoding="utf-8"))
        if cfg.get("host") != "127.0.0.1" or cfg.get("requireAuth") is not True:
            raise RuntimeError(f"Refusing non-loopback or unauthenticated bridge config: {cfg_path}")
        self.port = int(cfg["port"])
        self._token = str(cfg["token"])

    def rpc(self, method: str, params: dict | None = None, timeout: float = 20.0) -> dict:
        req = Request(
            f"http://127.0.0.1:{self.port}/rpc",
            data=json.dumps({"method": method, "params": params or {}}).encode("utf-8"),
            headers={"Authorization": "Bearer " + self._token, "Content-Type": "application/json"},
        )
        with urlopen(req, timeout=timeout) as resp:
            payload = json.load(resp)
        if not payload.get("ok"):
            raise RuntimeError(f"{self.role} {method} failed: {payload.get('error')}")
        return payload["result"]

    def try_status(self) -> dict | None:
        try:
            return self.rpc("info.status", timeout=3.0)
        except Exception:
            return None

    def ensure_active(self) -> None:
        st = self.rpc("info.status")
        if st.get("aiPaused"):
            raise RuntimeError(f"{self.role} has aiPaused=true; stopping test input")

    def state(self) -> dict:
        return self.rpc("myriad.state")

    def release_inputs(self) -> int:
        try:
            res = self.rpc("myriad.release", timeout=5.0)
            return int(res.get("heldInputs", 0))
        except Exception:
            return -1


# ---------------------------------------------------------------------------
# Process & State Helpers
# ---------------------------------------------------------------------------
def load_state() -> dict:
    try:
        return json.loads(STATE_FILE.read_text(encoding="utf-8"))
    except FileNotFoundError:
        return {}


def save_state(state: dict) -> None:
    STATE_DIR.mkdir(parents=True, exist_ok=True)
    with session_panel.lifecycle_lock(STATE_DIR):
        write_current(state)


def write_current(state):
    if load_state().get("sessionId") != state["sessionId"]:
        raise RuntimeError("Session cancelled or replaced")
    tmp = STATE_FILE.with_suffix(f".{os.getpid()}.tmp")
    reserve(tmp, json.dumps(state, ensure_ascii=False, indent=2) + "\n")
    try:
        # A concurrent Windows reader can briefly prevent replacing the file.
        for attempt in range(10):
            try:
                tmp.replace(STATE_FILE)
                break
            except PermissionError:
                if os.name != "nt" or attempt == 9:
                    raise
                time.sleep(.05)
    finally:
        tmp.unlink(missing_ok=True)


def wait_for(description: str, predicate, timeout: float = 120.0, interval: float = 0.5, procs: dict[str, tuple[int, Path]] | None = None):
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        if procs:
            for label, (pid, log_path) in procs.items():
                if not pid_alive(pid):
                    tail = ""
                    if log_path.exists():
                        lines = log_path.read_text(encoding="utf-8", errors="replace").splitlines()
                        tail = "\n".join(lines[-25:])
                    raise RuntimeError(f"Process '{label}' (pid {pid}) exited early while waiting for {description}.\nLog tail ({log_path}):\n{tail}")
        value = predicate()
        if value:
            return value
        time.sleep(interval)
    raise RuntimeError(f"Timed out after {timeout:.0f}s waiting for {description}")


def find_bridge_jar(explicit: str | None) -> Path:
    candidates = []
    if explicit:
        candidates.append(Path(explicit))
    candidates.extend([
        ROOT / "run-fabric-client/mods/mcpfabric-0.10.0+26.3.jar",
        ROOT / "run-fabric-observer/mods/mcpfabric-0.10.0+26.3.jar",
    ])
    for cand in candidates:
        if cand.is_file():
            return cand.resolve()
    raise SystemExit(
        "Missing verified mcpfabric-0.10.0+26.3.jar. Pass --bridge-jar <path> or check tools/mcpfabric/installation.json"
    )


def require_session(sid):
    state = load_state()
    if state.get("sessionId") != sid or state.get("checkout", str(ROOT)) != str(ROOT):
        raise RuntimeError("Session cancelled or replaced")
    return state


def stage(sid, message):
    with session_panel.lifecycle_lock(STATE_DIR):
        write_current(dict(require_session(sid), stage=message))


def spawn_gradle_task(sid, task, log_path, *flags):
    with session_panel.lifecycle_lock(STATE_DIR):
        state = require_session(sid)
        state["stage"] = task
        return launch_task(state, task, log_path, *flags)


def launch_task(state, task, log_path, *flags):
    log_path.parent.mkdir(parents=True, exist_ok=True)
    log_fh = log_path.open("w", encoding="utf-8")
    cmd = gradle_command("--offline", "-x", "downloadAssets", task)
    cmd.extend([*flags, f"-PmyriadRun={state['sessionId']}"])
    kwargs: dict = {
        "cwd": ROOT,
        "env": launch_env(state["sessionId"], state["hidden"]),
        "stdin": subprocess.DEVNULL,
        "stdout": log_fh,
        "stderr": subprocess.STDOUT,
    }
    kwargs.update(process_options(detach=True))
    proc = subprocess.Popen(cmd, **kwargs)
    log_fh.close()
    label = {"runClient": "pilot", "runObserver": "observer", "runServer": "server"}[task]
    state["pids"][label] = proc.pid
    try:
        write_current(state)
    except BaseException:
        proc.terminate()
        raise
    return proc.pid


def read_properties(path: Path) -> dict[str, str]:
    props: dict[str, str] = {}
    if not path.exists():
        return props
    for line in path.read_text(encoding="utf-8").splitlines():
        s = line.strip()
        if not s or s.startswith("#") or "=" not in s:
            continue
        k, v = s.split("=", 1)
        props[k.strip()] = v.strip()
    return props


def upsert_properties(path: Path, updates: dict[str, str]) -> None:
    lines = path.read_text(encoding="utf-8").splitlines() if path.exists() else []
    seen: set[str] = set()
    out: list[str] = []
    for line in lines:
        if "=" in line and not line.lstrip().startswith("#"):
            k, _ = line.split("=", 1)
            key = k.strip()
            if key in updates:
                if key not in seen:
                    out.append(f"{key}={updates[key]}")
                    seen.add(key)
                continue
        out.append(line)
    for k, v in updates.items():
        if k not in seen:
            out.append(f"{k}={v}")
    path.write_text("\n".join(out) + "\n", encoding="utf-8")


def prepare_singleplayer_world(run_dir: Path, world_name: str, fresh: bool) -> None:
    if not world_name or world_name in {".", ".."} or "/" in world_name or "\\" in world_name:
        raise SystemExit("Expected one synthetic world folder name")
    save = run_dir / "saves" / world_name
    fixture_dir = ROOT / "src/gametest/resources/arena-fixture"
    marker = save / ".myriad-test-fixture"
    if save.is_symlink() or save.parent.is_symlink():
        raise SystemExit(f"Refusing linked save: {save}")
    if save.exists():
        # Older fixtures predate the marker. Require an exact match of the bundled arena inputs.
        legacy = list(fixture_dir.glob("*.json"))
        if not marker.is_file() and not (legacy and all(
            (save / f.name).is_file() and (save / f.name).read_bytes() == f.read_bytes() for f in legacy
        )):
            raise SystemExit(f"Unverified save {save}. Use --world with a new synthetic world name.")
        if not fresh:
            return
        shutil.rmtree(save)
    seed_dir = TOOLS_DIR / "firstperson" / "seed"
    shutil.copytree(seed_dir, save)
    shutil.copytree(fixture_dir, save, dirs_exist_ok=True)
    marker.touch()


def resolve_preview_viewpoint(save_dir: Path, arena: str) -> tuple[float, float, float, float, float]:
    """Compute an elevated mid-lane vantage point from the active arena's lane layout."""
    candidates = [
        save_dir / "myriad_arenas" / arena / "myriad_lane_layout.json",
        save_dir / "myriad_lane_layout.json",
    ]
    mid_x, mid_y, mid_z = (336.0, 64.0, 64.0) if arena == "3v3" else (80.0, 64.0, 64.0)
    for path in candidates:
        if not path.is_file():
            continue
        try:
            data = json.loads(path.read_text(encoding="utf-8"))
        except (OSError, json.JSONDecodeError):
            continue
        towers = data.get("towers")
        if not isinstance(towers, list) or not towers:
            continue
        chosen = [t for t in towers if t.get("lane") == "mid" and t.get("tier") == 1]
        if not chosen:
            chosen = [t for t in towers if t.get("lane") == "mid"]
        if not chosen:
            chosen = towers
        mid_x = sum(float(t["x"]) for t in chosen) / len(chosen)
        mid_y = sum(float(t["y"]) for t in chosen) / len(chosen)
        mid_z = sum(float(t["z"]) for t in chosen) / len(chosen)
        break
    return (mid_x, mid_y + 3.0, mid_z + 16.0, 180.0, 12.0)


def scan_log_health(log_path: Path) -> dict:
    """Summarize ERROR / missing-model lines in a session log without dumping full logs."""
    if not log_path.is_file():
        return {"errors": 0, "missingModels": 0, "samples": []}
    errors = 0
    missing = 0
    samples: list[str] = []
    try:
        lines = log_path.read_text(encoding="utf-8", errors="replace").splitlines()
    except OSError:
        return {"errors": 0, "missingModels": 0, "samples": []}
    for line in lines:
        is_missing = ("Unable to load model" in line) or ("Missing model" in line)
        is_err = ("/ERROR]" in line) or ("MixinApplyError" in line)
        if is_missing:
            missing += 1
        if is_err:
            errors += 1
        if (is_missing or is_err) and len(samples) < 3:
            samples.append(line[-180:])
    return {"errors": errors, "missingModels": missing, "samples": samples}


def prepare_dedicated_server(port: int, fresh: bool, accept_eula: bool) -> tuple[int, str]:
    server_dir = ROOT / "run-fabric-server"
    eula_path = server_dir / "eula.txt"
    existing_eula: str | None = None
    if eula_path.exists():
        existing_eula = eula_path.read_text(encoding="utf-8")
    elif (ROOT / "run-fabric-arena-fixture/eula.txt").exists():
        existing_eula = (ROOT / "run-fabric-arena-fixture/eula.txt").read_text(encoding="utf-8")
    elif accept_eula:
        existing_eula = "eula=true\n"

    if not existing_eula or "eula=true" not in existing_eula.lower():
        raise SystemExit(
            "Dedicated server requires an accepted Minecraft EULA in run-fabric-server/eula.txt "
            "(or pass --accept-eula to acknowledge explicitly)."
        )

    if fresh and server_dir.exists():
        shutil.rmtree(server_dir)

    if not (server_dir / "server.properties").exists():
        if server_dir.exists() and any(server_dir.iterdir()):
            shutil.rmtree(server_dir)
        subprocess.run(
            [sys.executable, str(ROOT / "tools/fabric/create-arena-fixture.py"), "--server-dir", str(server_dir), "--port", str(port)],
            cwd=ROOT,
            check=True,
        )

    eula_path.write_text(existing_eula, encoding="utf-8")
    props_path = server_dir / "server.properties"
    props = read_properties(props_path)
    rcon_port = port + 1
    rcon_password = props.get("rcon.password") or secrets.token_hex(16)
    upsert_properties(
        props_path,
        {
            "server-ip": "127.0.0.1",
            "server-port": str(port),
            "enable-rcon": "true",
            "rcon.port": str(rcon_port),
            "rcon.password": rcon_password,
        },
    )
    return rcon_port, rcon_password


def extract_mp_world_id(worlds_result: dict) -> str:
    mp_list = worlds_result.get("multiplayer") or []
    if not mp_list:
        raise RuntimeError(f"No multiplayer entries found in session.worlds: {worlds_result}")
    first = mp_list[0]
    if isinstance(first, str):
        return first
    if isinstance(first, dict) and first.get("worldId"):
        return str(first["worldId"])
    raise RuntimeError(f"Unexpected multiplayer world entry format: {first!r}")


def checkout_id() -> str:
    def git(*args):
        return subprocess.check_output(["git", *args], cwd=ROOT, text=True).strip()
    if not (ROOT / ".git").exists():
        return "source archive"
    dirty = " (dirty)" if git("status", "--porcelain") else ""
    return f"{git('rev-parse', '--abbrev-ref', 'HEAD')}@{git('rev-parse', '--short', 'HEAD')}{dirty}"


def check_runtime(client: BridgeClient, show_hints: bool, grab_mouse: bool) -> None:
    st = client.state()
    installation = json.loads((TOOLS_DIR / "installation.json").read_text(encoding="utf-8"))
    adapter = json.loads((TOOLS_DIR / "client-adapter/resources/fabric.mod.json").read_text(encoding="utf-8"))
    expected = {"acceptance": True, "adapterVersion": 4, "adapterModVersion": adapter["version"],
                "bridgeVersion": installation["mod_version"],
                "myriadVersion": read_properties(ROOT / "gradle.properties")["mod_version"],
                "freeCursor": not grab_mouse, "captureHintsHidden": not show_hints, "pauseOnLostFocus": False, "tutorialStep": "none"}
    state = load_state()
    expected.update(sessionId=state["sessionId"], windowHidden=state["hidden"], windowOnTop=False)
    if state["hidden"]:
        expected["windowFocused"] = False
    wrong = {k: (st.get(k), v) for k, v in expected.items() if st.get(k) != v}
    if wrong:
        raise RuntimeError(f"{client.role} runtime mismatch (actual, expected): {wrong}. Use up --restart.")
    expected.pop("sessionId")
    print(f"{client.role} verified: {expected}", flush=True)


def wait_bridge_ready(client: BridgeClient, procs: dict[str, tuple[int, Path]], timeout: float = 150.0) -> None:
    def ready() -> bool:
        st = client.try_status()
        if not st:
            return False
        if st.get("aiPaused"):
            raise RuntimeError(f"{client.role} has aiPaused=true")
        methods = st.get("methods") or []
        if "myriad.state" not in methods:
            return False
        scr = client.rpc("screen.get")
        return bool(scr.get("canJoin") or scr.get("inWorld"))

    wait_for(f"{client.role} MCPFabric bridge", ready, timeout=timeout, interval=0.8, procs=procs)


def join_and_wait_world(client: BridgeClient, world_id: str, procs: dict[str, tuple[int, Path]], timeout: float = 90.0) -> None:
    scr = client.rpc("screen.get")
    if not scr.get("inWorld"):
        client.ensure_active()
        client.rpc("session.join", {"worldId": world_id})

    def in_world() -> bool:
        client.ensure_active()
        s = client.rpc("screen.get")
        screen = client.state().get("screen")
        if screen in {"BackupConfirmScreen", "ConfirmScreen", "DatapackLoadFailureScreen", "AlertScreen", "DisconnectedScreen"}:
            raise RuntimeError(f"{client.role}: {screen} while entering {world_id}. Inspect the client before continuing.")
        return bool(s.get("inWorld") and screen in ("none", "PauseScreen")
                    and s.get("screen") not in ("loading", "connecting"))

    wait_for(f"{client.role} to enter {world_id}", in_world, timeout=timeout, interval=0.5, procs=procs)
    state = client.state()
    if state.get("freeCursor") and state.get("relativeMouse"):
        raise RuntimeError(f"{client.role}: unexpected SDL mouse capture")
    if state.get("screen") == "PauseScreen":
        client.ensure_active()
        client.rpc("screen.close")


def lobby_button_coords(gui_w: int, gui_h: int, index: int) -> tuple[float, float]:
    """Exact button center coordinates matching com.myriad.client.gui.lobby.LobbyScreen.init()."""
    wide = gui_w >= 340
    panel_w = min(436, gui_w - 36) if wide else max(180, min(310, gui_w - 24))
    left = (gui_w - panel_w) // 2
    panel_h = min(244, max(150, gui_h - 24))
    top = (gui_h - panel_h) // 2
    action_w = min(156, (panel_w - 36) * 40 // 100) if wide else panel_w - 24
    return (left + 12 + action_w / 2.0, top + 34 + index * 25 + 10.0)


def open_lobby_screen(client: BridgeClient) -> dict:
    st = client.state()
    if st.get("screen") != "LobbyScreen":
        if st.get("screen") != "none":
            client.rpc("screen.close")
            time.sleep(0.2)
        client.ensure_active()
        client.rpc("myriad.input", {"kind": "key", "key": "key.myriad.lobby", "holdTicks": 2})
        wait_for(f"{client.role} LobbyScreen", lambda: client.state().get("screen") == "LobbyScreen", timeout=10.0, interval=0.2)
    return client.state()


def click_lobby_action(client: BridgeClient, button_index: int) -> None:
    st = open_lobby_screen(client)
    if "uiButtons" in st:
        from scene_setup import click_widget
        if button_index == 0:
            keys = ("lobby.myriad.join", "lobby.myriad.results.requeue")
        elif (st.get("lobby") or {}).get("training"):
            keys = ("lobby.myriad.training_controls",)
        else:
            keys = ("lobby.myriad.propose",)
        click_widget(client, *keys)
        return
    x, y = lobby_button_coords(int(st["guiWidth"]), int(st["guiHeight"]), button_index)
    client.ensure_active()
    client.rpc("myriad.input", {"kind": "mouse", "button": 0, "x": x, "y": y, "holdTicks": 2})
    time.sleep(0.35)


# ---------------------------------------------------------------------------
# Subcommand implementations
# ---------------------------------------------------------------------------
def duo_launch_flags(build: Path) -> tuple[str, ...]:
    """All three detached JVMs must consume the same completed compile, never compete for its output."""
    resources, classes = build / "resources/main", build / "classes/java/main"
    config = json.loads((resources / "myriad.mixins.json").read_text(encoding="utf-8"))
    names = ["com.myriad.Myriad", "com.myriad.MyriadClient"]
    names.extend(config["package"] + "." + name for side in ("mixins", "client", "server")
                 for name in config.get(side, []))
    files = [resources / "fabric.mod.json", *(classes / (name.replace(".", "/") + ".class") for name in names)]
    missing = [str(f.relative_to(build)) for f in files if not f.is_file() or f.stat().st_size == 0]
    if missing:
        raise RuntimeError("Incomplete duo classes/resources. Finish other builds first: " + ", ".join(missing))
    # The exclusions apply only to these three run tasks, after classes succeeded in this invocation.
    return "-x", "compileJava", "-x", "processResources"


def cmd_up(args: argparse.Namespace) -> int:
    state = require_session(args.sid)

    revision = checkout_id()
    print(f"Acceptance checkout: {revision}", flush=True)
    if state and (state.get("mode") != args.mode or state.get("revision") != revision
                  or (args.fresh and not state.get("starting")) or (args.mode == "single" and state.get("world") != args.world)
                  or (args.mode == "duo" and state.get("port") != args.port)):
        raise SystemExit("Previous session differs. Use up --restart.")
    flags = ["-PmyriadAcceptance"]
    if args.grab_mouse:
        flags.append("-PmyriadGrabMouse")
    if args.show_hints:
        flags.append("-PmyriadShowHints")
    for role in ("pilot", "observer") if args.mode == "duo" else ("pilot",):
        run = ROOT / ("run-fabric-client" if role == "pilot" else "run-fabric-observer")
        if (run / "config/mcpfabric.config.json").exists() and BridgeClient(role).try_status():
            if state.get("pids", {}).get(role) not in owned_processes(state["sessionId"]):
                raise SystemExit(f"{role}: running bridge belongs to another session. Close it before launch.")
    bridge_jar = find_bridge_jar(args.bridge_jar)
    if not args.skip_prepare:
        stage(args.sid, "verify assets")
        subprocess.run([sys.executable, str(TOOLS_DIR / "prepare-assets.py")], cwd=ROOT, check=True)
        stage(args.sid, "build adapter")
        run_bound(args.sid, [*adapter_command(bridge_jar), f"-PmyriadRun={args.sid}"], launch_env(args.sid, args.hidden), check=True)
    stage(args.sid, "prepare fixture")

    STATE_DIR.mkdir(parents=True, exist_ok=True)
    launched_procs: dict[str, tuple[int, Path]] = {}

    if args.mode == "single":
        prepare_client("pilot", bridge_jar, server_port=args.port, bridge_port=state.get("ports", {}).get("pilot"))
        prepare_singleplayer_world(ROOT / "run-fabric-client", args.world, args.fresh)
        flags.append(f"-PmyriadFixture={args.world}")
        pilot = BridgeClient("pilot")
        pilot_pid = state.get("pids", {}).get("pilot")
        if pilot.try_status() is None:
            log = STATE_DIR / "pilot.log"
            pilot_pid = spawn_gradle_task(args.sid, "runClient", log, *flags)
            launched_procs["pilot"] = (pilot_pid, log)
            print(f"Started runClient (pid {pilot_pid}), waiting for MCPFabric bridge...", flush=True)

        stage(args.sid, "join single")
        wait_bridge_ready(pilot, launched_procs)
        check_runtime(pilot, args.show_hints, args.grab_mouse)
        join_and_wait_world(pilot, f"sp:{args.world}", launched_procs)

        setup_cmds = [
            "myriad mod on",
            f"myriad arena {args.arena}",
            "time set noon",
            "weather clear",
            "gamerule minecraft:advance_time false",
        ]
        if args.preview:
            scene = args.preview
            if scene in ("lane", "lane:live", "lane:static", "lane:tower"):
                variant = scene.split(":", 1)[1] if ":" in scene else "live"
                vx, vy, vz, vyaw, vpitch = resolve_preview_viewpoint(
                    ROOT / "run-fabric-client" / "saves" / args.world,
                    args.arena,
                )
                preview_cmd = "myriad preview lane" if variant == "live" else f"myriad preview lane {variant}"
                setup_cmds.extend([
                    "gamemode creative MyriadPilot",
                    f"tp MyriadPilot {vx:.1f} {vy:.1f} {vz:.1f} {vyaw:.1f} {vpitch:.1f}",
                    preview_cmd,
                ])
            elif scene == "mobs":
                setup_cmds.extend([
                    "gamemode creative MyriadPilot",
                    "myriad preview mobs",
                ])
            elif scene == "supplies":
                setup_cmds.extend([
                    "gamemode survival MyriadPilot",
                    "myriad train enter",
                    "myriad preview supplies",
                ])
        for c in setup_cmds:
            pilot.ensure_active()
            player_command = c.startswith(("myriad train ", "myriad preview "))
            if c == "myriad train enter" and pilot.state().get("training"):
                continue
            command = f"execute as MyriadPilot at @s run {c}" if player_command else c
            result = pilot.rpc("command.run", {"command": command})
            if player_command and not result.get("success"):
                raise RuntimeError(f"Preview setup failed: {command}: {result.get('output')}")
            if c == "myriad train enter":
                wait_for("training world", lambda: pilot.state().get("training") and
                         pilot.state().get("screen") == "none", timeout=30, procs=launched_procs)
            time.sleep(0.15)
        pilot.release_inputs()

        st = pilot.state()
        print(json.dumps({
            "mode": "single",
            "world": args.world,
            "arena": args.arena,
            "preview": args.preview,
            "dimension": st.get("dimension"),
            "phase": st.get("phase"),
            "modEnabled": st.get("modEnabled"),
            "reducedMotion": st.get("reducedMotion"),
            "pos": [st.get("x"), st.get("y"), st.get("z")],
            "rot": [st.get("yaw"), st.get("pitch")],
            "heldInputs": st.get("heldInputs"),
            "logHealth": scan_log_health(STATE_DIR / "pilot.log"),
        }, ensure_ascii=False, indent=2))
        return 0

    # mode == "duo". myriadAdapter depends on classes. --skip-prepare only skips asset/adapter work.
    if args.skip_prepare:
        stage(args.sid, "build shared duo classes")
        run_bound(args.sid, gradle_command("--offline", "classes", f"-PmyriadRun={args.sid}"),
                  launch_env(args.sid, args.hidden), check=True)
    shared = duo_launch_flags(ROOT / "build")
    rcon_port, rcon_password = prepare_dedicated_server(args.port, args.fresh, args.accept_eula)
    test_run = os.environ.get("MYRIAD_REALMFALL_DUO")
    server_flags = []
    client_port = args.port
    if test_run:
        manifest = ROOT / "run-fabric-server" / "arena-map.json"
        if (len(test_run) != 12 or any(c not in "0123456789abcdef" for c in test_run)
                or args.arena != "3v3" or not manifest.is_file()
                or json.loads(manifest.read_bytes()).get("runId") != test_run):
            raise SystemExit("Expected the new imported Realmfall duo arena")
        server_flags = ["-PmyriadGameTests", f"-PmyriadRealmDuo={test_run}"]
        client_port = int(os.environ.get("MYRIAD_REALMFALL_LINK", args.port))
        if not 1024 <= client_port <= 65535:
            raise SystemExit("Expected a local test port")
    prepare_client("pilot", bridge_jar, server_port=client_port, bridge_port=state.get("ports", {}).get("pilot"))
    prepare_client("observer", bridge_jar, server_port=client_port, bridge_port=state.get("ports", {}).get("observer"))

    rcon = RconClient("127.0.0.1", rcon_port, rcon_password)
    pilot = BridgeClient("pilot")
    observer = BridgeClient("observer")

    save_state(dict(require_session(args.sid), rconPort=rcon_port, rconPassword=rcon_password))
    pids = dict(state.get("pids", {}))
    if rcon.ping() and not pid_alive(pids.get("server")):
        raise SystemExit("An unmanaged server is already using the configured test port.")
    if not pid_alive(pids.get("server")):
        log = STATE_DIR / "server.log"
        pids["server"] = spawn_gradle_task(args.sid, "runServer", log, *shared, *server_flags)
        launched_procs["server"] = (pids["server"], log)
        print(f"Started runServer on 127.0.0.1:{args.port} (pid {pids['server']})", flush=True)
    if pilot.try_status() is None:
        log = STATE_DIR / "pilot.log"
        pids["pilot"] = spawn_gradle_task(args.sid, "runClient", log, *shared, *flags)
        launched_procs["pilot"] = (pids["pilot"], log)
        print(f"Started runClient (pid {pids['pilot']})", flush=True)
    if observer.try_status() is None:
        log = STATE_DIR / "observer.log"
        pids["observer"] = spawn_gradle_task(args.sid, "runObserver", log, *shared, *flags)
        launched_procs["observer"] = (pids["observer"], log)
        print(f"Started runObserver (pid {pids['observer']})", flush=True)

    stage(args.sid, "join duo")
    wait_for("dedicated server RCON", rcon.ping, timeout=150.0, interval=1.0, procs=launched_procs)
    wait_bridge_ready(pilot, launched_procs)
    wait_bridge_ready(observer, launched_procs)
    for client in (pilot, observer):
        check_runtime(client, args.show_hints, args.grab_mouse)

    for c in [
        "op MyriadPilot",
        "op MyriadObserver",
        "myriad mod on",
        f"myriad arena {args.arena}",
        "time set noon",
        "weather clear",
        "gamerule minecraft:advance_time false",
    ]:
        rcon.command(c)

    for client in (pilot, observer):
        worlds = client.rpc("session.worlds")
        mp_id = extract_mp_world_id(worlds)
        join_and_wait_world(client, mp_id, launched_procs)
        client.release_inputs()

    st_p = pilot.state()
    st_o = observer.state()
    print(json.dumps({
        "mode": "duo",
        "server": f"127.0.0.1:{args.port}",
        "arena": args.arena,
        "pilot": {"dimension": st_p.get("dimension"), "phase": st_p.get("phase"), "heldInputs": st_p.get("heldInputs")},
        "observer": {"dimension": st_o.get("dimension"), "phase": st_o.get("phase"), "heldInputs": st_o.get("heldInputs")},
    }, ensure_ascii=False, indent=2))
    return 0


def cmd_capture_match(args: argparse.Namespace) -> int:
    import capture_match
    state = load_state()
    if state.get("mode") != "duo" or state.get("arena") != "3v3" or state.get("starting"):
        raise SystemExit("capture-match requires an active synthetic duo in 3v3")
    require_session(state["sessionId"])
    clients = {role: BridgeClient(role) for role in ("pilot", "observer")}
    rcon = RconClient("127.0.0.1", int(state["rconPort"]), str(state["rconPassword"]))
    return capture_match.run(ROOT, state, clients, rcon.command, open_lobby_screen,
                             lambda: require_session(state["sessionId"]), args.ending_only, args.png_only, args.party)


def cmd_start_match(args: argparse.Namespace) -> int:
    state = load_state()
    if state.get("mode") != "duo":
        raise SystemExit("start-match requires an active duo session (run `dev-session.py up --mode duo` first)")
    rcon = RconClient("127.0.0.1", int(state["rconPort"]), str(state["rconPassword"]))
    pilot = BridgeClient("pilot")
    observer = BridgeClient("observer")

    arena = args.arena or state.get("arena", "3v3")
    if arena != "3v3":
        raise SystemExit("2-client start-match only supports 3v3 (1v1 early proposal); 5v5 requires 10 players.")

    rcon.command("myriad mod on")
    rcon.command("myriad arena 3v3")
    time.sleep(0.3)

    # Queue both clients via native LobbyScreen click.
    for client in (pilot, observer):
        if int((client.state().get("lobby") or {}).get("position", 0)) == 0:
            click_lobby_action(client, 0)
            wait_for(
                f"{client.role} to join queue",
                lambda c=client: int((c.state().get("lobby") or {}).get("position", 0)) > 0,
                timeout=15.0,
                interval=0.3,
            )

    # Wait until early 1v1 proposal becomes available, then propose on pilot.
    wait_for(
        "1v1 proposal availability",
        lambda: bool((pilot.state().get("lobby") or {}).get("canPropose")) or pilot.state().get("phase") != "WAITING",
        timeout=15.0,
        interval=0.3,
    )
    if pilot.state().get("phase") == "WAITING":
        lobby = pilot.state().get("lobby") or {}
        if int(lobby.get("voteSeconds", -1)) < 0:
            # Action index 1 is "propose" (index 0 is "leave" while queued, assuming no remake offer).
            propose_idx = 2 if lobby.get("remakeOfferId") else 1
            click_lobby_action(pilot, propose_idx)
            wait_for(
                "1v1 proposal countdown",
                lambda: int((pilot.state().get("lobby") or {}).get("voteSeconds", -1)) >= 0
                or pilot.state().get("phase") != "WAITING",
                timeout=10.0,
                interval=0.25,
            )

    # Sprint through proposal countdown + draft auto-pick + 200-tick preparation until PLAYING.
    for _ in range(4):
        if pilot.state().get("phase") == "PLAYING":
            break
        rcon.command("tick sprint 1600")
        try:
            wait_for("PLAYING phase", lambda: pilot.state().get("phase") == "PLAYING", timeout=20.0, interval=0.5)
            break
        except RuntimeError:
            continue

    if pilot.state().get("phase") != "PLAYING":
        raise RuntimeError(f"Match did not reach PLAYING phase; current phase={pilot.state().get('phase')}")

    if args.wave > 0:
        # First wave at 70s (1400 ticks), each subsequent wave every 40s (800 ticks), + 200 ticks march time.
        sprint_ticks = 1400 + max(0, args.wave - 1) * 800 + 200
        rcon.command(f"tick sprint {sprint_ticks}")
        time.sleep(min(8.0, max(2.0, sprint_ticks / 800.0)))

    for client in (pilot, observer):
        if client.state().get("screen") != "none":
            try:
                client.rpc("screen.close")
            except Exception:
                pass
        client.release_inputs()

    st = pilot.state()
    print(json.dumps({
        "phase": st.get("phase"),
        "character": st.get("character"),
        "dimension": st.get("dimension"),
        "x": st.get("x"),
        "y": st.get("y"),
        "z": st.get("z"),
        "heldInputs": st.get("heldInputs"),
    }, ensure_ascii=False, indent=2))
    return 0


def cmd_exec(args: argparse.Namespace) -> int:
    state = load_state()
    command = " ".join(args.command).lstrip("/")
    if state.get("mode") == "duo":
        rcon = RconClient("127.0.0.1", int(state["rconPort"]), str(state["rconPassword"]))
        out = rcon.command(command)
        if out:
            print(out)
        return 0
    pilot = BridgeClient("pilot")
    pilot.ensure_active()
    res = pilot.rpc("command.run", {"command": command})
    print(json.dumps(res, ensure_ascii=False, indent=2))
    return 0


def cmd_shot(args: argparse.Namespace) -> int:
    client = BridgeClient(args.role)
    client.ensure_active()
    started = client.rpc("myriad.capture", {"captureFrames": 1, "intervalTicks": 1})
    capture_id = started["captureId"]

    def done():
        client.ensure_active()
        res = client.rpc("myriad.captureStatus", {"captureId": capture_id})
        return res if res.get("complete") else None

    result = wait_for("screenshot capture", done, timeout=30.0, interval=0.2)
    if result.get("error") or not result.get("frames"):
        raise RuntimeError(f"Screenshot failed: {result}")
    frame = result["frames"][0]
    src = Path(frame["path"]).resolve()
    dest = Path(args.out).resolve()
    dest.parent.mkdir(parents=True, exist_ok=True)
    shutil.copy2(src, dest)
    held = client.release_inputs()
    print(json.dumps({
        "saved": str(dest),
        "role": args.role,
        "dimension": frame.get("dimension"),
        "phase": frame.get("phase"),
        "x": frame.get("x"),
        "y": frame.get("y"),
        "z": frame.get("z"),
        "yaw": frame.get("yaw"),
        "pitch": frame.get("pitch"),
        "screen": frame.get("screen"),
        "clientTick": frame.get("clientTick"),
        "heldInputs": held,
    }, ensure_ascii=False, indent=2))
    return 0


def cmd_status(_args: argparse.Namespace) -> int:
    state = load_state()
    if _args.passive:
        report = session_panel.snapshot(state, STATE_FILE, BridgeClient)
        report["validation"] = session_capacity.status()
        print(json.dumps(report, ensure_ascii=False, indent=2))
        return 0
    report = {key: state.get(key) for key in ("hidden", "idleSeconds", "revision")}
    report.update(mode=state.get("mode", "none"), pids=state.get("pids", {}), validation=session_capacity.status(),
                  ownedPids=sorted(owned_processes(state.get("sessionId"))))
    if state.get("mode") == "duo" and state.get("rconPort"):
        rcon = RconClient("127.0.0.1", int(state["rconPort"]), str(state["rconPassword"]))
        report["serverRconAlive"] = rcon.ping()
    for role in ("pilot", "observer"):
        try:
            client = BridgeClient(role)
            st = client.try_status()
            if st is None:
                report[role] = {"alive": False}
            else:
                ms = client.state()
                report[role] = {
                    "alive": True,
                    **{key: ms.get(key) for key in ("adapterVersion", "myriadVersion", "bridgeVersion",
                       "captureHintsHidden", "tutorialStep", "pauseOnLostFocus", "gameFocused", "paused", "worldTick",
                       "freeCursor", "relativeMouse", "logicalMouseGrab", "windowHidden", "windowFocused", "windowOnTop")},
                    "aiPaused": st.get("aiPaused"),
                    "phase": ms.get("phase"),
                    "dimension": ms.get("dimension"),
                    "screen": ms.get("screen"),
                    "reducedMotion": ms.get("reducedMotion"),
                    "pos": [ms.get("x"), ms.get("y"), ms.get("z")],
                    "rot": [ms.get("yaw"), ms.get("pitch")],
                    "heldInputs": ms.get("heldInputs"),
                    "logHealth": scan_log_health(STATE_DIR / f"{role}.log"),
                }
        except Exception:
            report[role] = {"alive": False}
    print(json.dumps(report, ensure_ascii=False, indent=2))
    return 0


def cmd_down(args):
    return stop_session(args.session or load_state().get("sessionId"))


def stop_session(expected):
    with session_panel.lifecycle_lock(STATE_DIR):
        state = load_state()
        if state.get("sessionId") != expected or state.get("checkout", str(ROOT)) != str(ROOT):
            print("Session changed. No processes stopped.")
            return 0
        return shutdown(state)


def shutdown(state):
    if not state:
        return 0
    sid = state.get("sessionId")
    if not sid:
        if any(pid_alive(p) for p in state.get("pids", {}).values()):
            raise SystemExit("Legacy session has no ownership ID. Refusing to stop unverified processes.")
        STATE_FILE.unlink(missing_ok=True)
        return 0
    owned = owned_processes(sid)
    for role in ("pilot", "observer"):
        if role not in state["pids"] or not owned:
            continue
        try:
            client = BridgeClient(role)
            if client.try_status() and client.state().get("sessionId") == sid:
                print(f"{role}: released inputs, heldInputs={client.release_inputs()}", flush=True)
        except (OSError, RuntimeError):
            pass
    if state.get("pids", {}).get("server") in owned and state.get("rconPort"):
        try:
            server = RconClient("127.0.0.1", int(state["rconPort"]), state["rconPassword"], timeout=5)
            server.command("save-all flush")
            server.command("stop")
            deadline = time.monotonic() + 10
            while pid_alive(state["pids"]["server"]) and time.monotonic() < deadline:
                time.sleep(.25)
        except (OSError, RuntimeError):
            pass
    stop_owned(sid)
    if load_state().get("sessionId") == sid:
        for role, port in state.get("previousBridgePorts", {}).items():
            run = ROOT / ("run-fabric-client" if role == "pilot" else "run-fabric-observer")
            try:
                _prep_mod.set_bridge_port(run, port, expected=state["ports"][role])
            except (OSError, ValueError, RuntimeError) as exc:
                print(f"Could not restore the {role} bridge port: {exc}", file=sys.stderr)
        session_capacity.release(ROOT, sid)
        STATE_FILE.unlink(missing_ok=True)
    print("Dev session stopped. No tagged processes remain.", flush=True)
    return 0


def active_bridge(state, idle):
    # Direct MCP calls may be the only activity after 'up' returns.
    for role in ("pilot", "observer"):
        if role not in state["pids"]:
            continue
        try:
            lease = BridgeClient(role).rpc("myriad.sessionIdle", timeout=3)
            if lease.get("sessionId") == state["sessionId"] and lease["seconds"] < idle:
                return True
        except (OSError, RuntimeError, KeyError):
            pass
    return False


def watch_session(sid):
    """Reclaim an abandoned startup, a partially crashed duo or an idle hidden session."""
    state = load_state()
    window = session_panel.launch() if state.get("sessionId") == sid and state.get("panel") else None
    try:
        return watch_loop(sid, window)
    finally:
        if window:
            window.stdin.close()
            window.wait(timeout=15)


def watch_loop(sid, window):
    while True:
        if window and window.poll() is None:
            try:
                window.wait(timeout=1)
            except subprocess.TimeoutExpired:
                pass
        elif not window:
            time.sleep(2)
        if window and window.poll() is not None:
            if window.returncode == 42:
                return stop_session(sid)
            print("Stop window unavailable. Use dev-session.py down.", flush=True)
            window = None
        state = load_state()
        if state.get("sessionId") != sid:
            return 0
        if state.get("starting"):
            if pid_alive(state["starting"]):
                continue
        else:
            try:
                last = max(STATE_FILE.stat().st_mtime, state.get("startedAt", 0))
            except FileNotFoundError:
                return 0
            idle = state.get("idleSeconds", 0)
            if all(pid_alive(p) for p in state["pids"].values()):
                if not idle or time.time() - last < idle or active_bridge(state, idle):
                    continue
        if load_state().get("sessionId") == sid:
            return stop_session(sid)
        return 0


def run_bound(sid, cmd, env, check=False):
    with session_panel.lifecycle_lock(STATE_DIR):
        require_session(sid)
        proc = subprocess.Popen(cmd, cwd=ROOT, env=env, **process_options())
    code = proc.wait()
    if code and check:
        raise subprocess.CalledProcessError(code, cmd)
    return code


def reserve_job(args, state):
    """Do not hold the checkout lock while waiting for another tree to finish."""
    mode = state["mode"]
    bridges = {}
    roles = {"single": ("pilot",), "duo": ("pilot", "observer")}
    for role in roles.get(mode, ()):
        default = _prep_mod.BRIDGE_PORTS[role]
        run = ROOT / ("run-fabric-client" if role == "pilot" else "run-fabric-observer")
        bridges[role] = BridgeClient(role).port if (run / "config/mcpfabric.config.json").exists() else default
    explicit = getattr(args, "port", None) is not None
    server = (args.port if explicit else DEFAULT_SERVER_PORT) if mode == "duo" else None
    task = f"up-{mode}" if args.subcommand == "up" else args.subcommand
    ports = session_capacity.acquire(ROOT, task, state["sessionId"], bridges=bridges, server=server, explicit=explicit)
    try:
        if bridges:
            args.port = ports.get("server", args.port if explicit else DEFAULT_SERVER_PORT)
            state.update(arena=args.arena, world=args.world, port=args.port, ports=ports,
                         previousBridgePorts={k: v for k, v in bridges.items() if ports[k] != v})
        with session_panel.lifecycle_lock(STATE_DIR):
            reserve(STATE_FILE, json.dumps(state))
    except BaseException:
        session_capacity.release(ROOT, state["sessionId"])
        raise


def run_managed(args):
    """One owner for interactive sessions and finite, hidden client checks."""
    existing = load_state()
    persistent = args.subcommand == "up"
    scene = args.subcommand == "capture-scene"
    if existing and getattr(args, "restart", False):
        stop_session(existing.get("sessionId"))
        existing = {}
    if existing:
        if not persistent or existing.get("starting") or not existing.get("sessionId"):
            raise SystemExit("A managed session exists. Inspect status or run down first.")
        if existing.get("hidden") != args.hidden:
            raise SystemExit("Window mode changed. Use up --restart.")
        args.sid = existing["sessionId"]
        if args.port is None:
            args.port = existing.get("port", DEFAULT_SERVER_PORT)
        result = cmd_up(args)
        stage(args.sid, "ready")
        return result
    sid = secrets.token_hex(16)
    args.sid = sid
    state = {"sessionId": sid, "checkout": str(ROOT), "created": time.time(),
             "starting": os.getpid(), "hidden": args.hidden, "pids": {},
             "mode": args.mode if persistent or scene else args.subcommand, "revision": checkout_id(),
             "idleSeconds": args.idle_seconds if persistent and args.hidden else 0}
    state["panel"] = args.panel if args.panel is not None else persistent and args.hidden
    reserve_job(args, state)
    keep = False
    try:
        with (STATE_DIR / "watch.log").open("w", encoding="utf-8") as log:
            watcher = subprocess.Popen([sys.executable, str(Path(__file__).resolve()), "_watch", sid],
                                       stdin=subprocess.DEVNULL, stdout=log, stderr=subprocess.STDOUT,
                                       **process_options(detach=True))
        if scene:
            import capture_scene
            cmd_up(args)
            state = require_session(sid)
            server = RconClient("127.0.0.1", state["rconPort"], state["rconPassword"])
            clients = {role: BridgeClient(role) for role in capture_scene.VIEWS}
            return capture_scene.run(args.config, args.performance, state, clients, server.command,
                                     click_lobby_action, lambda text: stage(sid, text), ROOT / "outputs/scenes")
        if persistent:
            result = cmd_up(args)
            state = load_state()
            if state.get("sessionId") != sid:
                raise RuntimeError("Startup cancelled")
            state.pop("starting", None)
            state["startedAt"] = time.time()
            state["stage"] = "ready"
            with session_panel.lifecycle_lock(STATE_DIR):
                write_current(state)
                if watcher.poll() is not None:
                    raise RuntimeError("Dev session watcher exited before handoff")
                session_capacity.handoff(ROOT, sid, watcher.pid)
                keep = True
            return result
        env = launch_env(sid, args.hidden)
        if args.subcommand in ("check", "smoke"):
            subprocess.run([sys.executable, str(TOOLS_DIR / "prepare-assets.py")], cwd=ROOT, check=True)
            task = "runGameTestClient" if args.subcommand == "check" else "runClientRenderSmoke"
            cmd = gradle_command("--offline", "-x", "downloadAssets", task, "-PmyriadGameTests",
                                 f"-PmyriadRun={sid}")
            if task == "runGameTestClient":
                cmd.append("-PmyriadClientChecksOnly")
        else:
            cmd = [sys.executable, str(TOOLS_DIR / f"{args.subcommand}.py"), *args.options]
        stage(sid, args.subcommand)
        return run_bound(sid, cmd, env)
    finally:
        if not keep and load_state().get("sessionId") == sid:
            stop_session(sid)


def build_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = parser.add_subparsers(dest="subcommand", required=True)

    p_up = sub.add_parser("up", help="Prepare, launch, wait for readiness, and join test world/server")
    p_up.add_argument("--mode", choices=("single", "duo"), default="single")
    p_up.add_argument("--arena", choices=("3v3", "5v5"), default="3v3")
    p_up.add_argument("--port", type=int, help=f"Require a server/RCON port pair (automatic from {DEFAULT_SERVER_PORT})")
    p_up.add_argument("--world", default="dev-sandbox", help="Singleplayer save name under run-fabric-client/saves/")
    p_up.add_argument("--bridge-jar", help="Path to verified mcpfabric-0.10.0+26.3.jar")
    p_up.add_argument("--fresh", action="store_true", help="Recreate clean synthetic world/server fixture")
    p_up.add_argument("--restart", action="store_true", help="Stop any previous dev-session processes before starting")
    p_up.add_argument("--grab-mouse", action="store_true", help="Use native mouse capture for manual play")
    p_up.add_argument("--show-hints", action="store_true", help="Keep the MYRIAD key hint overlay visible")
    p_up.add_argument("--skip-prepare", action="store_true", help="Skip asset verification and adapter rebuild")
    p_up.add_argument("--accept-eula", action="store_true", help="Explicitly write eula=true for a brand-new synthetic server")
    p_up.add_argument(
        "--preview",
        choices=("lane", "lane:live", "lane:static", "lane:tower", "mobs", "supplies"),
        default=None,
        help="(single mode) Launch directly into a `/myriad preview <scene>` test scene",
    )
    p_up.add_argument("--visible", action="store_true", help="Show the test window (default: hidden)")
    p_up.add_argument("--idle-seconds", type=int, default=1800, help="Reclaim idle hidden sessions (default 1800s)")
    p_up.set_defaults(func=run_managed)
    for name in ("check", "smoke"):
        p = sub.add_parser(name, help="Run isolated client checks or render smoke and exit")
        p.add_argument("--visible", action="store_true")
        p.set_defaults(func=run_managed)
    for name in ("capture-firstperson", "capture-lobby"):
        p = sub.add_parser(name, help="Run the isolated capture script and exit")
        p.add_argument("options", nargs=argparse.REMAINDER)
        p.set_defaults(func=run_managed)

    p_scene = sub.add_parser("capture-scene", help="Record a two-client scenario in outputs/scenes")
    selector = p_scene.add_mutually_exclusive_group(required=True)
    selector.add_argument("preset", nargs="?", help="chixiao-q, chixiao-wave, chixiao-locked or lingyuan-fusion")
    selector.add_argument("--file", type=Path, help="Short JSON preset configuration")
    p_scene.add_argument("--case", help="Run one case only, e.g. blocked")
    p_scene.add_argument("--performance", action="store_true", help="Separate frame time sampling, no PNG/MP4")
    p_scene.add_argument("--accept-eula", action="store_true")
    p_scene.add_argument("--port", type=int, help="Require a server/RCON port pair")
    p_scene.set_defaults(func=run_managed, mode="duo", arena="3v3", world=None,
                         bridge_jar=None, fresh=False, skip_prepare=False, show_hints=False, grab_mouse=False)
    for entry in (p_up, p_scene, *(sub.choices[name] for name in ("check", "smoke", "capture-firstperson", "capture-lobby"))):
        entry.add_argument("--panel", action=argparse.BooleanOptionalAction, help="One-click stop window (default: hidden up only)")
    p_duo = sub.add_parser("capture-match", help="Record an existing synthetic duo without starting or stopping JVMs")
    p_duo.add_argument("--ending-only", action="store_true", help="Resume at PLAYING on the active synthetic match")
    p_duo.add_argument("--party", action="store_true", help="After results, check invitations, ready, group queue and withdrawal")
    p_duo.add_argument("--png-only", action="store_true", help="Skip the optional silent ffmpeg pair")
    p_duo.set_defaults(func=cmd_capture_match)
    p_match = sub.add_parser("start-match", help="Queue both clients, propose 1v1, and sprint into PLAYING (duo mode)")
    p_match.add_argument("--arena", choices=("3v3", "5v5"), default="3v3")
    p_match.add_argument("--wave", type=int, default=0, help="Optional wave number to sprint to after PLAYING (e.g. 3)")
    p_match.set_defaults(func=cmd_start_match)

    p_cmd = sub.add_parser("cmd", help="Run a server command on the active session")
    p_cmd.add_argument("command", nargs="+")
    p_cmd.set_defaults(func=cmd_exec)

    p_shot = sub.add_parser("shot", help="Capture a raw PNG screenshot and copy to --out")
    p_shot.add_argument("--out", required=True, help="Output PNG file path")
    p_shot.add_argument("--role", choices=("pilot", "observer"), default="pilot")
    p_shot.set_defaults(func=cmd_shot)

    p_status = sub.add_parser("status", help="Inspect current session liveness and game state")
    p_status.add_argument("--passive", action="store_true", help="Read only, without renewing the idle timer")
    p_status.set_defaults(func=cmd_status)

    p_down = sub.add_parser("down", help="Release held inputs and stop processes launched by dev-session.py")
    p_down.add_argument("--session", help="Only stop this session ID")
    p_down.set_defaults(func=cmd_down)

    return parser


def main() -> int:
    if len(sys.argv) == 3 and sys.argv[1] == "_watch":
        return watch_session(sys.argv[2])
    parser = build_parser()
    if sys.argv[1:2] in (["capture-firstperson"], ["capture-lobby"]):
        if any(arg in ("-h", "--help") for arg in sys.argv[2:]):
            print("Manager flags: --panel / --no-panel", flush=True)
            return subprocess.call([sys.executable, str(TOOLS_DIR / f"{sys.argv[1]}.py"), "--help"],
                                   env=dict(os.environ, MYRIAD_SESSION_ID="help"))
        flags = ("--panel", "--no-panel")
        args = parser.parse_args([sys.argv[1], *(a for a in sys.argv[2:] if a in flags)])
        args.options = [a for a in sys.argv[2:] if a not in flags]
    else:
        args = parser.parse_args()
    if args.subcommand == "capture-scene":
        import capture_scene
        try:
            raw = json.loads(args.file.read_text(encoding="utf-8-sig")) if args.file else {"preset": args.preset}
            args.config = capture_scene.configuration(raw, args.case)
        except (OSError, ValueError) as exc:
            parser.error(str(exc))
    if getattr(args, "idle_seconds", 1) < 1:
        parser.error("idle-seconds must be positive")
    args.hidden = not (getattr(args, "visible", False) or getattr(args, "grab_mouse", False))
    if args.func == run_managed:
        def interrupted(signum, frame):
            raise SystemExit(128 + signum)
        signal.signal(signal.SIGTERM, interrupted)
    elif args.subcommand in ("shot", "start-match", "capture-match", "cmd"):
        try:
            os.utime(STATE_FILE)
        except FileNotFoundError:
            pass
    return args.func(args)


if __name__ == "__main__":
    raise SystemExit(main())
