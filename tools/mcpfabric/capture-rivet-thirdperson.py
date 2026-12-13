#!/usr/bin/env python3
"""One-click real-client third-person screenshot & video recorder for Rivet (#213).

Starts an isolated local loopback Fabric 26.3 server + pilot client (avoiding MC 26.3's
singleplayer experimental-dimension BackupConfirmScreen), enters the training ground as
Rivet, and captures:
  - Third-person front & back idle stills
  - Third-person front sprint burst (contact sheet + mp4)
  - Third-person front & back full 3-hit combo bursts (contact sheets + mp4s)

Examples:
  python3 tools/mcpfabric/capture-rivet-thirdperson.py
  python3 tools/mcpfabric/capture-rivet-thirdperson.py --keep-open
  python3 tools/mcpfabric/capture-rivet-thirdperson.py --reuse --keep-open
  python3 tools/mcpfabric/capture-rivet-thirdperson.py --views front,back --no-sprint
"""
from __future__ import annotations

import argparse
import importlib.util
import json
import secrets
import shutil
import subprocess
import sys
import time
from datetime import datetime
from pathlib import Path

TOOLS_DIR = Path(__file__).resolve().parent
ROOT = TOOLS_DIR.parents[1]
PILOT = "MyriadPilot"


def _load_dev_session():
    spec = importlib.util.spec_from_file_location("dev_session", TOOLS_DIR / "dev-session.py")
    mod = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(mod)
    return mod


def wait_for(desc: str, pred, timeout: float = 45.0, interval: float = 0.12):
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        val = pred()
        if val:
            return val
        time.sleep(interval)
    raise RuntimeError(f"Timed out waiting for {desc}")


class SessionRunner:
    def __init__(self, dev, client, rcon=None):
        self.dev = dev
        self.client = client
        self.rcon = rcon

    def cmd(self, command: str) -> None:
        full = f"execute as {PILOT} at @s run {command}"
        if self.rcon is not None:
            self.rcon.command(full)
        else:
            self.client.ensure_active()
            self.client.rpc("command.run", {"command": full})

    def raw_cmd(self, command: str) -> None:
        if self.rcon is not None:
            self.rcon.command(command)
        else:
            self.client.ensure_active()
            self.client.rpc("command.run", {"command": command})


def set_camera(client, target: str) -> None:
    for _ in range(4):
        st = client.state()
        if st.get("camera") == target:
            return
        client.ensure_active()
        client.rpc("myriad.input", {"kind": "key", "key": "key.togglePerspective", "holdTicks": 1})
        wait_for(
            f"camera change from {st.get('camera')}",
            lambda prev=st.get("camera"): client.state().get("camera") != prev,
            timeout=5.0,
            interval=0.05,
        )
        time.sleep(0.12)
    raise RuntimeError(f"Failed to switch camera to {target}; current={client.state().get('camera')}")


def capture_burst(client, count: int, interval_ticks: int = 1, on_started=None) -> list[dict]:
    client.ensure_active()
    started = client.rpc("myriad.capture", {"captureFrames": count, "intervalTicks": interval_ticks})
    capture_id = started["captureId"]
    if on_started:
        on_started()

    def done():
        client.ensure_active()
        res = client.rpc("myriad.captureStatus", {"captureId": capture_id})
        return res if res.get("complete") else None

    result = wait_for(f"capture {capture_id} ({count} frames)", done, timeout=45.0, interval=0.1)
    if result.get("error"):
        raise RuntimeError(f"Capture {capture_id} failed: {result['error']}")
    return result["frames"]


def copy_frames(frames: list[dict], dest_dir: Path, start_index: int = 0) -> list[Path]:
    dest_dir.mkdir(parents=True, exist_ok=True)
    saved: list[Path] = []
    for i, frame in enumerate(frames):
        src = Path(frame["path"]).resolve()
        dst = dest_dir / f"frame_{start_index + i:03d}.png"
        shutil.copy2(src, dst)
        saved.append(dst)
    return saved


def build_contact_sheet(
    frame_paths: list[Path],
    frame_meta: list[dict],
    out_path: Path,
    *,
    cols: int = 6,
    step: int = 1,
    crop_center: bool = True,
) -> None:
    try:
        from PIL import Image, ImageDraw
    except ImportError:
        print("PIL not installed; skipping contact sheet", out_path, file=sys.stderr)
        return
    selected = [(frame_paths[i], frame_meta[i], i) for i in range(0, len(frame_paths), max(1, step))]
    if not selected:
        return
    im0 = Image.open(selected[0][0])
    w, h = im0.size
    if crop_center:
        x0, y0, x1, y1 = int(w * 0.24), int(h * 0.14), int(w * 0.76), int(h * 0.92)
    else:
        x0, y0, x1, y1 = 0, 0, w, h
    tw = 320
    th = max(1, int((y1 - y0) * (tw / (x1 - x0))))
    rows = (len(selected) + cols - 1) // cols
    sheet = Image.new("RGB", (tw * cols, th * rows), (18, 20, 24))
    draw = ImageDraw.Draw(sheet)
    t0 = selected[0][1].get("clientTick", 0)
    for idx, (path, meta, orig_i) in enumerate(selected):
        im = Image.open(path).crop((x0, y0, x1, y1)).resize((tw, th), Image.Resampling.LANCZOS)
        r, c = divmod(idx, cols)
        sheet.paste(im, (c * tw, r * th))
        dt = meta.get("clientTick", 0) - t0
        label = f"f{orig_i:02d} +{dt}t"
        if meta.get("beatLabel"):
            label += f" [{meta['beatLabel']}]"
        draw.rectangle([c * tw + 2, r * th + 2, c * tw + 150, r * th + 18], fill=(0, 0, 0))
        draw.text((c * tw + 6, r * th + 4), label, fill=(255, 224, 96))
    sheet.save(out_path)


def build_mp4(frames_dir: Path, out_mp4: Path, fps: int = 20) -> bool:
    ffmpeg = shutil.which("ffmpeg")
    if not ffmpeg:
        print("ffmpeg not found; skipping video", out_mp4, file=sys.stderr)
        return False
    cmd = [
        ffmpeg, "-y", "-loglevel", "error",
        "-framerate", str(fps),
        "-i", str(frames_dir / "frame_%03d.png"),
        "-vf", "scale=trunc(iw/2)*2:trunc(ih/2)*2",
        "-c:v", "libx264", "-pix_fmt", "yuv420p", "-crf", "18",
        str(out_mp4),
    ]
    subprocess.run(cmd, check=True)
    return True


def record_combo(runner: SessionRunner, camera: str, label: str, out_dir: Path, cadence_sec: float = 1.48) -> dict:
    """Record 3 consecutive Rivet basic attacks (Cut 0, Cut 1, Cut 2) as one unbroken combo chain."""
    import threading

    client = runner.client
    set_camera(client, camera)
    runner.cmd("tp @s 0.5 65 0.5 0 0")
    time.sleep(0.35)

    frames_dir = out_dir / f"{label}_frames"
    all_paths: list[Path] = []
    all_meta: list[dict] = []
    click_ticks: list[int] = []
    click_errors: list[Exception] = []
    t_start = time.monotonic()

    def click_scheduler():
        # Fire 3 attacks at Rivet's real ~1.48s cadence so Cut 0 -> Cut 1 -> Cut 2 chain seamlessly.
        offsets = [0.22, 0.22 + cadence_sec, 0.22 + cadence_sec * 2]
        for target_t in offsets:
            remain = target_t - (time.monotonic() - t_start)
            if remain > 0:
                time.sleep(remain)
            try:
                res = client.rpc("myriad.input", {"kind": "mouse", "button": 0, "holdTicks": 1})
                click_ticks.append(int(res.get("clientTick", 0)))
            except Exception as exc:
                click_errors.append(exc)
                return

    worker = threading.Thread(target=click_scheduler, daemon=True)
    worker.start()
    try:
        # Two consecutive 40-frame bursts capture ~5.5-6.5s continuously across all 3 hits + recovery.
        for _ in range(2):
            frames = capture_burst(client, 40, interval_ticks=1)
            saved = copy_frames(frames, frames_dir, start_index=len(all_paths))
            all_paths.extend(saved)
            all_meta.extend(frames)
    finally:
        worker.join(timeout=10.0)
    if click_errors:
        raise RuntimeError(f"Combo click failed: {click_errors[0]}")

    # Tag each frame by which combo beat had started at that clientTick.
    beat_names = ["cut0_R2L", "cut1_L2R", "cut2_SLAM"]
    for f in all_meta:
        tk = int(f.get("clientTick", 0))
        tag = "pre"
        for idx, ct in enumerate(click_ticks):
            if tk >= ct:
                tag = beat_names[min(idx, len(beat_names) - 1)]
        f["beatLabel"] = tag

    sheet_path = out_dir / f"{label}_sheet.png"
    build_contact_sheet(all_paths, all_meta, sheet_path, cols=6, step=2, crop_center=True)
    mp4_path = out_dir / f"{label}.mp4"
    has_mp4 = build_mp4(frames_dir, mp4_path, fps=16)
    return {
        "frames": len(all_paths),
        "clickTicks": click_ticks,
        "sheet": str(sheet_path),
        "mp4": str(mp4_path) if has_mp4 else None,
    }


def record_sprint(runner: SessionRunner, camera: str, label: str, out_dir: Path) -> dict:
    client = runner.client
    set_camera(client, camera)
    runner.cmd("tp @s 0.5 65 0.5 0 0")
    time.sleep(0.25)

    def start_sprint():
        client.ensure_active()
        client.rpc("myriad.input", {"kind": "key", "key": "key.sprint", "holdTicks": 20})
        client.rpc("myriad.input", {"kind": "key", "key": "key.forward", "holdTicks": 20})

    frames = capture_burst(client, 22, interval_ticks=1, on_started=start_sprint)
    client.release_inputs()
    runner.cmd("tp @s 0.5 65 0.5 0 0")
    time.sleep(0.25)

    frames_dir = out_dir / f"{label}_frames"
    paths = copy_frames(frames, frames_dir)
    for f in frames:
        f["beatLabel"] = "sprint"
    sheet_path = out_dir / f"{label}_sheet.png"
    build_contact_sheet(paths, frames, sheet_path, cols=6, step=2, crop_center=True)
    mp4_path = out_dir / f"{label}.mp4"
    has_mp4 = build_mp4(frames_dir, mp4_path, fps=20)
    return {
        "frames": len(paths),
        "sheet": str(sheet_path),
        "mp4": str(mp4_path) if has_mp4 else None,
    }


def start_server_and_pilot(dev, bridge_jar: Path, port: int, rcon_port: int):
    """Start loopback dedicated server + pilot client (2 JVMs, no BackupConfirmScreen)."""
    dev.cmd_down(argparse.Namespace())
    subprocess.run([sys.executable, str(TOOLS_DIR / "prepare-assets.py")], cwd=ROOT, check=True)
    subprocess.run(["bash", str(TOOLS_DIR / "build-fabric-adapter.sh"), str(bridge_jar)], cwd=ROOT, check=True)
    dev.STATE_DIR.mkdir(parents=True, exist_ok=True)

    server_dir = ROOT / "run-fabric-server"
    eula_file = server_dir / "eula.txt"
    if not eula_file.exists() or "eula=true" not in eula_file.read_text(encoding="utf-8", errors="ignore").lower():
        raise SystemExit(f"Missing accepted {eula_file} (expected eula=true)")

    rcon_password = secrets.token_hex(16)
    dev.upsert_properties(
        server_dir / "server.properties",
        {
            "online-mode": "false",
            "server-ip": "127.0.0.1",
            "server-port": str(port),
            "enable-rcon": "true",
            "rcon.port": str(rcon_port),
            "rcon.password": rcon_password,
            "spawn-protection": "0",
            "enforce-secure-profile": "false",
        },
    )
    dev.prepare_client("pilot", bridge_jar, server_port=port)

    srv_log = dev.STATE_DIR / "server.log"
    plt_log = dev.STATE_DIR / "pilot.log"
    srv_pid = dev.spawn_gradle_daemon("runServer", srv_log)
    plt_pid = dev.spawn_gradle_daemon("runClient", plt_log)
    pids = {"server": srv_pid, "pilot": plt_pid}
    procs = {"server": (srv_pid, srv_log), "pilot": (plt_pid, plt_log)}
    dev.save_state({
        "mode": "duo",
        "arena": "3v3",
        "port": port,
        "rconPort": rcon_port,
        "rconPassword": rcon_password,
        "pids": pids,
    })
    print(f"Started runServer (pid {srv_pid}) + runClient (pid {plt_pid}), waiting for readiness...", flush=True)

    rcon = dev.RconClient("127.0.0.1", rcon_port, rcon_password)
    pilot = dev.BridgeClient("pilot")
    dev.wait_for("dedicated server RCON", rcon.ping, timeout=150.0, interval=1.0, procs=procs)
    dev.wait_bridge_ready(pilot, procs)
    for c in ["op MyriadPilot", "myriad mod on", "time set noon", "weather clear", "gamerule minecraft:advance_time false"]:
        rcon.command(c)
    worlds = pilot.rpc("session.worlds")
    mp_entries = [e["worldId"] if isinstance(e, dict) else str(e) for e in (worlds.get("multiplayer") or [])]
    if not mp_entries:
        raise RuntimeError(f"No multiplayer entries found in session.worlds: {worlds}")
    # Try newest entry first (prepare_client appends new entries to servers.dat) and fall back cleanly.
    connected = False
    for mp_id in reversed(mp_entries):
        pilot.ensure_active()
        pilot.rpc("session.join", {"worldId": mp_id})
        deadline = time.monotonic() + 25.0
        while time.monotonic() < deadline:
            scr = pilot.rpc("screen.get")
            if scr.get("inWorld") and scr.get("screen") not in ("loading", "connecting"):
                connected = True
                break
            if scr.get("screen") == "disconnected":
                break
            time.sleep(0.35)
        if connected:
            break
    if not connected:
        raise RuntimeError(f"Could not connect pilot to any multiplayer entry in {mp_entries}")
    if pilot.state().get("screen") != "none":
        try:
            pilot.rpc("screen.close")
        except Exception:
            pass
    pilot.release_inputs()
    return pilot, rcon


def main() -> int:
    parser = argparse.ArgumentParser(description="One-click Rivet third-person screenshot & video capture")
    parser.add_argument("--out", default=None, help="Output directory (default: outputs/rivet-thirdperson/<timestamp>)")
    parser.add_argument("--reuse", action="store_true", help="Reuse an already running dev-session (single or duo/server)")
    parser.add_argument("--keep-open", action="store_true", help="Leave the Minecraft processes running after capture")
    parser.add_argument("--views", default="front,back", help="Comma-separated camera views: front,back")
    parser.add_argument("--no-sprint", action="store_true", help="Skip sprint clip")
    parser.add_argument("--port", type=int, default=25643, help="Loopback dedicated server port")
    parser.add_argument("--rcon-port", type=int, default=25675, help="Loopback RCON port")
    parser.add_argument("--bridge-jar", default=None, help="Optional explicit path to mcpfabric JAR")
    args = parser.parse_args()

    views = [v.strip().lower() for v in args.views.split(",") if v.strip()]
    out_dir = Path(args.out) if args.out else ROOT / "outputs" / "rivet-thirdperson" / datetime.now().strftime("%Y%m%d-%H%M%S")
    out_dir.mkdir(parents=True, exist_ok=True)

    dev = _load_dev_session()
    started_here = False
    client = None
    try:
        if args.reuse:
            state = dev.load_state()
            client = dev.BridgeClient("pilot")
            rcon = (
                dev.RconClient("127.0.0.1", int(state["rconPort"]), str(state["rconPassword"]))
                if state.get("mode") == "duo" and state.get("rconPort")
                else None
            )
        else:
            bridge_jar = dev.find_bridge_jar(args.bridge_jar)
            client, rcon = start_server_and_pilot(dev, bridge_jar, args.port, args.rcon_port)
            started_here = True

        runner = SessionRunner(dev, client, rcon)
        client.ensure_active()

        runner.raw_cmd("myriad mod on")
        wait_for("mod enabled", lambda: client.state().get("modEnabled") is True, timeout=15.0)
        if not client.state().get("training"):
            runner.cmd("myriad train enter")
            wait_for("training dimension", lambda: client.state().get("training") is True, timeout=30.0)
        wait_for(
            "world loaded",
            lambda: client.rpc("screen.get").get("inWorld")
            and client.rpc("screen.get").get("screen") not in ("loading", "connecting"),
            timeout=60.0,
        )
        if client.state().get("screen") != "none":
            client.rpc("screen.close")

        runner.raw_cmd("gamerule minecraft:send_command_feedback false")
        runner.raw_cmd("gamerule minecraft:advance_time false")
        runner.raw_cmd("weather clear")
        runner.raw_cmd("time set noon")
        runner.cmd("myriad char rivet")
        wait_for("character rivet", lambda: client.state().get("character") == "rivet", timeout=15.0)
        if client.state().get("screen") != "none":
            client.rpc("screen.close")
        runner.cmd("tp @s 0.5 65 0.5 0 0")
        time.sleep(2.2)

        summary: dict = {"outputDir": str(out_dir), "captures": {}}

        if "front" in views:
            set_camera(client, "THIRD_PERSON_FRONT")
            time.sleep(0.25)
            idle_f = capture_burst(client, 1)[0]
            dst = out_dir / "idle_front.png"
            shutil.copy2(idle_f["path"], dst)
            summary["captures"]["idle_front"] = str(dst)

        if "back" in views:
            set_camera(client, "THIRD_PERSON_BACK")
            time.sleep(0.25)
            idle_b = capture_burst(client, 1)[0]
            dst = out_dir / "idle_back.png"
            shutil.copy2(idle_b["path"], dst)
            summary["captures"]["idle_back"] = str(dst)

        if not args.no_sprint and "front" in views:
            summary["captures"]["sprint_front"] = record_sprint(runner, "THIRD_PERSON_FRONT", "sprint_front", out_dir)
            time.sleep(0.4)

        if "front" in views:
            summary["captures"]["combo_front"] = record_combo(runner, "THIRD_PERSON_FRONT", "combo_front", out_dir)
            time.sleep(0.8)

        if "back" in views:
            summary["captures"]["combo_back"] = record_combo(runner, "THIRD_PERSON_BACK", "combo_back", out_dir)

        set_camera(client, "FIRST_PERSON")
        summary_path = out_dir / "summary.json"
        summary_path.write_text(json.dumps(summary, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
        print(json.dumps(summary, ensure_ascii=False, indent=2))
        return 0
    finally:
        if client is not None:
            client.release_inputs()
        if started_here and not args.keep_open:
            dev.cmd_down(argparse.Namespace())


if __name__ == "__main__":
    raise SystemExit(main())
