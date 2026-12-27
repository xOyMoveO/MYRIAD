#!/usr/bin/env python
"""Build the current MYRIAD jar, launch an isolated Fabric 26.3 client into myriad:lobby,
verify live HUD/interaction/reduced-motion states via MCPFabric (enableWorldWrite=false),
and capture multi-angle raw screenshots for manual acceptance.
"""
import argparse
import hashlib
import json
import math
import os
import secrets
import shutil
import socket
import subprocess
import sys
import tempfile
import time
from datetime import datetime, timezone
from pathlib import Path
from urllib.error import URLError
from urllib.request import Request, urlopen

from scene_setup import button_center
from session_panel import spawn_capture
from session_control import adapter_command, gradle_command, process_options

TOOLS = Path(__file__).resolve().parent
ROOT = TOOLS.parents[1]
SUPPORT = TOOLS / "firstperson"
WORLD = "lobby-acceptance"
PILOT = "MyriadPilot"

# Canonical myriad:lobby coordinates mirrored from com.myriad.game.lobby.LobbyMap
SPAWN_POS = (0.5, 65.0, 13.5)
ASTROLABE_VISUAL = (0.5, 68.8, 0.5)
ASTROLABE_HITBOX = (0.5, 66.5, 0.5)
COMPENDIUM_HITBOX = (21.5, 66.5, 21.5)
TRAINING_HITBOX = (-20.5, 66.5, 21.5)
RIFT_XIANXIA = (-42.5, 72.0, 0.5)
RIFT_STEAMPUNK = (32.5, 73.0, -31.5)
RIFT_SCIFI = (43.5, 73.0, 0.5)


def save_json(file, value):
    file.write_text(json.dumps(value, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")


def digest(file):
    with file.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


def run(args, **kwargs):
    return subprocess.run(args, cwd=ROOT, check=True, **kwargs)


def wait_for(description, predicate, timeout=30):
    end = time.monotonic() + timeout
    while time.monotonic() < end:
        result = predicate()
        if result:
            return result
        time.sleep(0.15)
    raise RuntimeError(f"Timed out waiting for {description}")


def is_aimed_interaction(st, anchor):
    if st.get("aimedTargetType") != "minecraft:interaction":
        return False
    return (
        math.isclose(st.get("aimedTargetX", 9999), anchor[0], abs_tol=0.25)
        and math.isclose(st.get("aimedTargetY", 9999), anchor[1], abs_tol=0.25)
        and math.isclose(st.get("aimedTargetZ", 9999), anchor[2], abs_tol=0.25)
    )


def wait_for_state(client, description, predicate, timeout=15):
    def check():
        st = client.state()
        return st if predicate(st) else None
    return wait_for(description, check, timeout)


def look_at(cam, target):
    """Return (yaw, pitch) in Minecraft degrees looking from cam(x,y,z) to target(x,y,z)."""
    dx = target[0] - cam[0]
    dy = target[1] - cam[1]
    dz = target[2] - cam[2]
    horiz = math.hypot(dx, dz)
    yaw = math.degrees(math.atan2(-dx, dz))
    pitch = math.degrees(-math.atan2(dy, horiz))
    return yaw, pitch


def lobby_screen_coords(gui_w, gui_h):
    """Exact button center coordinates matching com.myriad.client.gui.lobby.LobbyScreen.init()."""
    panel_w = max(120, min(660, gui_w - 20))
    left = (gui_w - panel_w) // 2
    panel_h = min(235, gui_h - 12)
    top = (gui_h - panel_h) // 2
    wide = gui_w >= 310
    action_w = min(198, panel_w * 36 // 100) if wide else panel_w - 24
    footer_y = top + panel_h - 26
    motion_w = min(137, (panel_w - 28) // 2)
    return {
        "main_action": (left + 12 + action_w / 2.0, top + 32 + 11.0),
        "motion_toggle": (left + 12 + motion_w / 2.0, footer_y + 9.5),
    }


def prepare(run_dir, bridge):
    run([sys.executable, TOOLS / "prepare-assets.py"])
    run(adapter_command(bridge), **process_options())
    launch_file = run_dir / "launch.json"
    run(gradle_command("--offline", "--console=plain", "-x", "downloadAssets",
         "-I", SUPPORT / "launch.gradle", f"-PmyriadCaptureLaunch={launch_file}", "jar", "runClient"), **process_options())
    launch = json.loads(launch_file.read_text(encoding="utf-8"))
    mods = run_dir / "mods"
    mods.mkdir()
    jar = Path(shutil.copy2(launch["jar"], mods))
    shutil.copy2(bridge, mods)
    shutil.copy2(ROOT / "build/mcpfabric-adapter/myriad-acceptance-fabric26.3.jar", mods)

    # Copy only the clean 26.3 seed world (no myriad_lobby.json override!) so myriad:lobby is active.
    save = run_dir / "saves" / WORLD
    shutil.copytree(SUPPORT / "seed", save)
    (run_dir / "options.txt").write_text(
        "lang:zh_cn\nonboardAccessibility:false\nfov:0.0\nmainHand:\"right\"\nguiScale:2\n"
        "fullscreen:false\nrenderDistance:10\nsimulationDistance:8\nchatVisibility:2\n"
        "maxFps:60\npauseOnLostFocus:false\ntutorialStep:none\ngamma:0.5\nparticles:0\n",
        encoding="utf-8",
    )

    config = next(arg.split("=", 1)[1] for arg in launch["jvm"] if arg.startswith("-Dfabric.dli.config="))
    isolated_config = run_dir / "launch.cfg"
    isolated_config.write_text(
        "\n".join(line for line in Path(config).read_text(encoding="utf-8").splitlines()
                  if "fabric.classPathGroups=" not in line) + "\n",
        encoding="utf-8",
    )
    jvm = [f"-Dfabric.dli.config={isolated_config}" if arg.startswith("-Dfabric.dli.config=") else arg
           for arg in launch["jvm"]]
    jvm.extend(["-Dmyriad.freeCursor=true", "-Dmyriad.acceptance=true", f"-Dmyriad.fixture={WORLD}"])
    cp_file = run_dir / "classpath.args"
    cp_file.write_text('-classpath\n"' + os.pathsep.join(launch["cp"]).replace("\\", "/").replace('"', '\\"') + '"\n', encoding="utf-8")
    command = [launch["java"], "-Xmx2048m", *jvm, f"@{cp_file}", launch["main"],
               "--username", PILOT, "--width", "1280", "--height", "720"]
    return command, jar


class Client:
    def __init__(self, run_dir, output, manifest):
        self.run_dir, self.output, self.manifest = run_dir, output, manifest
        with socket.socket() as sock:
            sock.bind(("127.0.0.1", 0))
            self.port = sock.getsockname()[1]
        self.token = secrets.token_hex(32)
        cfg = run_dir / "config" / "mcpfabric.config.json"
        cfg.parent.mkdir()
        save_json(cfg, dict(
            host="127.0.0.1",
            port=self.port,
            requireAuth=True,
            token=self.token,
            readToken=secrets.token_hex(32),
            worldIdKey=secrets.token_hex(32),
            writeDiscoveryFile=False,
            auditLog=True,
            enableWorldWrite=False,
            enableCommands=True,
            enablePlayerControl=True,
            enableVision=True,
            enableUiControl=True,
            enableSupervisedControl=False,
            requireApproval=[],
        ))
        cfg.chmod(0o600)
        self.process = None

    def rpc(self, method, **params):
        if self.process.poll() is not None:
            raise RuntimeError(f"Client exited ({self.process.returncode}). See {self.output / 'client.log'}")
        request = Request(
            f"http://127.0.0.1:{self.port}/rpc",
            data=json.dumps({"method": method, "params": params}).encode(),
            headers={"Authorization": "Bearer " + self.token, "Content-Type": "application/json"},
        )
        with urlopen(request, timeout=15) as response:
            answer = json.load(response)
        if not answer["ok"]:
            raise RuntimeError(f"{method}: {answer.get('error')}")
        return answer["result"]

    def active(self):
        if self.rpc("info.status")["aiPaused"]:
            raise RuntimeError("The player paused test control")

    def state(self):
        return self.rpc("myriad.state")

    def action(self, method, **params):
        self.active()
        return self.rpc(method, **params)

    def command(self, command):
        return self.action("command.run", command=f"execute as {PILOT} at @s run {command}")

    def enter_lobby(self):
        def ready():
            try:
                status = self.rpc("info.status")
            except (ConnectionError, URLError):
                return False
            if status.get("aiPaused"):
                raise RuntimeError("The player paused test control")
            return "myriad.state" in status["methods"] and self.rpc("screen.get").get("canJoin")

        wait_for("MCPFabric bridge and title screen", ready, 180)
        self.rpc("info.capabilities")
        self.action("session.join", worldId="sp:" + WORLD)
        wait_for(PILOT, lambda: self.state().get("name") == PILOT, 120)

        self.set_gamemode("adventure")
        self.command("myriad mod on")
        wait_for("mod enabled", lambda: self.state().get("modEnabled"), 20)
        wait_for("myriad:lobby dimension", lambda: self.state().get("dimension") == "myriad:lobby", 40)

        def world_visible():
            screen = self.rpc("screen.get")
            return screen.get("inWorld") and screen.get("screen") not in ("loading", "connecting")

        wait_for("lobby world to finish loading", world_visible, 90)
        if self.state()["screen"] != "none":
            self.action("screen.close")
        self.command("gamerule minecraft:advance_time false")
        self.command("weather clear")
        # Allow chunks, Blockbench astrolabe ItemDisplay, TextDisplay holograms, and particles to settle.
        time.sleep(5.0)

    def set_gamemode(self, mode):
        self.command(f"gamemode {mode} @s")
        time.sleep(0.25)

    def move_camera(self, x, y, z, yaw, pitch, *, settle=1.0):
        self.command(f"tp @s {x:.3f} {y:.3f} {z:.3f} {yaw:.2f} {pitch:.2f}")

        def aligned():
            s = self.state()
            dyaw = abs(((s["yaw"] - yaw + 180.0) % 360.0) - 180.0)
            return (
                math.isclose(s["x"], x, abs_tol=0.05)
                and math.isclose(s["y"], y, abs_tol=0.05)
                and math.isclose(s["z"], z, abs_tol=0.05)
                and dyaw < 1.5
                and math.isclose(s["pitch"], pitch, abs_tol=1.5)
            )

        wait_for(f"camera align ({x:.1f}, {y:.1f}, {z:.1f})", aligned, 15)
        time.sleep(settle)

    def capture_raw(self, filename, description):
        self.active()
        capture_id = self.rpc("myriad.capture", captureFrames=1, intervalTicks=1)["captureId"]

        def done():
            self.active()
            result = self.rpc("myriad.captureStatus", captureId=capture_id)
            return result if result["complete"] else None

        result = wait_for(filename, done, 30)
        if result.get("error") or len(result["frames"]) != 1:
            raise RuntimeError(f"{filename}: capture error {result.get('error')}")
        frame = result["frames"][0]
        original = Path(frame["path"]).resolve()
        if not original.is_relative_to(self.run_dir / "screenshots" / "myriad" / capture_id):
            raise RuntimeError(f"Unexpected capture file: {original}")
        dest = self.output / filename
        shutil.copy2(original, dest)
        record = {
            "file": filename,
            "description": description,
            "dimension": frame.get("dimension"),
            "x": frame.get("x"),
            "y": frame.get("y"),
            "z": frame.get("z"),
            "yaw": frame.get("yaw"),
            "pitch": frame.get("pitch"),
            "camera": frame.get("camera"),
            "fov": frame.get("fov"),
            "screen": frame.get("screen"),
            "reducedMotion": frame.get("reducedMotion"),
            "combatHudHidden": frame.get("combatHudHidden"),
            "vanillaStatusSuppressed": frame.get("vanillaStatusSuppressed"),
            "combatHudActive": frame.get("combatHudActive"),
            "lobbyNotice": frame.get("lobbyNotice"),
            "clientTick": frame.get("clientTick"),
            "sha256": digest(dest),
        }
        self.manifest["screenshots"].append(record)
        save_json(self.output / "manifest.json", self.manifest)
        print(f"Captured {filename}: {description}", flush=True)
        return record

    def capture_views(self):
        # 1. Spawn panoramic vista (Adventure mode, exact spawn pose facing North yaw=180)
        self.set_gamemode("adventure")
        self.move_camera(SPAWN_POS[0], SPAWN_POS[1], SPAWN_POS[2], 180.0, -5.0, settle=1.2)
        self.capture_raw(
            "01_spawn_panoramic_vista.png",
            "出生点正北第一眼全景（Adventure 模式，坐标 (0.5, 65.0, 13.5)，yaw=180°）",
        )

        # 2. High-altitude diagonal overview (Spectator mode)
        self.set_gamemode("spectator")
        cam_hi = (-16.0, 95.0, 52.0)
        yaw_hi, pitch_hi = look_at(cam_hi, (2.0, 65.0, -4.0))
        self.move_camera(*cam_hi, yaw_hi, pitch_hi, settle=1.5)
        self.capture_raw(
            "02_high_altitude_overview.png",
            "高空斜向俯瞰全景（完整主岛、四角浅水池、四向断桥与三道远景裂隙）",
        )

        # 3. Central Astrolabe close-up (including hologram & custom Blockbench crystal)
        cam_astro = (4.8, 68.5, 5.6)
        yaw_astro, pitch_astro = look_at(cam_astro, (0.5, 69.2, 0.5))
        self.move_camera(*cam_astro, yaw_astro, pitch_astro, settle=1.2)
        self.capture_raw(
            "03_astrolabe_closeup.png",
            "中央万象枢星盘晶体模型与全息信息牌近景特写",
        )

        # 4. West Xianxia rift view
        cam_xianxia = (-9.0, 69.0, 0.5)
        yaw_x, pitch_x = look_at(cam_xianxia, RIFT_XIANXIA)
        self.move_camera(*cam_xianxia, yaw_x, pitch_x, settle=1.2)
        self.capture_raw(
            "04_rift_xianxia_west.png",
            "西侧仙侠裂隙视角（金辉云巅、翠峰与飞檐楼阁）",
        )

        # 5. NE Steampunk rift view
        cam_steam = (10.5, 70.0, -10.5)
        yaw_s, pitch_s = look_at(cam_steam, RIFT_STEAMPUNK)
        self.move_camera(*cam_steam, yaw_s, pitch_s, settle=1.2)
        self.capture_raw(
            "05_rift_steampunk_ne.png",
            "东北侧蒸汽朋克裂隙视角（巨型啮合铜齿轮与工业栈桥）",
        )

        # 6. East Sci-Fi neon rift view
        cam_scifi = (9.0, 69.0, 0.5)
        yaw_sf, pitch_sf = look_at(cam_scifi, RIFT_SCIFI)
        self.move_camera(*cam_scifi, yaw_sf, pitch_sf, settle=1.2)
        self.capture_raw(
            "06_rift_scifi_east.png",
            "东侧紫白霓虹科幻裂隙视角（高耸尖塔与全息能量环）",
        )

        # 7. South underside cone & hanging banner view
        cam_south = (0.5, 50.0, 34.0)
        yaw_so, pitch_so = look_at(cam_south, (0.5, 58.0, 8.0))
        self.move_camera(*cam_south, yaw_so, pitch_so, settle=1.2)
        self.capture_raw(
            "07_south_banner_underside.png",
            "浮岛底部倒锥岩体与南向垂挂旗帜视角",
        )

    def verify_reduced_motion_and_interactions(self):
        checks = {}
        self.set_gamemode("adventure")

        # --- Check A: HUD suppression in myriad:lobby ---
        self.move_camera(SPAWN_POS[0], SPAWN_POS[1], SPAWN_POS[2], 180.0, -4.0, settle=0.8)
        s_lobby = self.state()
        assert_true(s_lobby["dimension"] == "myriad:lobby", "player in myriad:lobby")
        assert_true(s_lobby["combatHudHidden"] is True, "combatHudHidden == true in lobby")
        assert_true(s_lobby["vanillaStatusSuppressed"] is True, "vanillaStatusSuppressed == true in lobby")
        assert_true(s_lobby["combatHudActive"] is False, "combatHudActive == false in lobby")
        checks["lobby_hud_suppression"] = {
            "passed": True,
            "dimension": s_lobby["dimension"],
            "combatHudHidden": s_lobby["combatHudHidden"],
            "vanillaStatusSuppressed": s_lobby["vanillaStatusSuppressed"],
            "combatHudActive": s_lobby["combatHudActive"],
        }

        # --- Check B: Astrolabe right-click opens LobbyScreen ---
        # Stand at (0.5, 65.0, 3.0) facing North toward ASTROLABE_HITBOX (0.5, 66.5, 0.5)
        yaw_a, pitch_a = look_at((0.5, 65.0 + 1.62, 3.0), ASTROLABE_HITBOX)
        self.move_camera(0.5, 65.0, 3.0, yaw_a, pitch_a, settle=0.6)
        aimed_astro = wait_for_state(
            self,
            "crosshair targeting astrolabe Interaction",
            lambda st: is_aimed_interaction(st, (0.5, 65.0, 0.5)),
            10,
        )
        self.action("myriad.input", kind="mouse", button=1)
        opened_lobby = wait_for_state(
            self,
            "LobbyScreen after right-clicking Astrolabe",
            lambda st: st.get("screen") == "LobbyScreen",
            10,
        )
        time.sleep(0.4)
        self.capture_raw("08_astrolabe_lobby_screen.png", "右键万象枢打开 2D 大厅面板（LobbyScreen）")

        # --- Check C: Join queue via LobbyScreen & verify top-center queue HUD banner ---
        coords = lobby_screen_coords(opened_lobby["guiWidth"], opened_lobby["guiHeight"])
        mx, my = button_center(self.state(), "lobby.myriad.join") or coords["main_action"]
        self.action("myriad.input", kind="mouse", button=0, x=mx, y=my)
        queued_state = wait_for_state(
            self,
            "queue position >= 1 after clicking Join",
            lambda st: (st.get("lobby") or {}).get("position", 0) >= 1,
            10,
        )
        self.action("screen.close")
        wait_for("screen closed after joining queue", lambda: self.state().get("screen") == "none", 10)
        time.sleep(0.4)
        hud_queued = self.state()
        assert_true(bool(hud_queued.get("lobbyNotice")), "lobbyNotice banner text is non-empty while queued")
        assert_true(hud_queued["combatHudHidden"] is True and hud_queued["vanillaStatusSuppressed"] is True,
                    "combat & vanilla bars stay hidden while queue banner is shown")
        self.capture_raw("09_lobby_queue_hud_banner.png", "大厅队列中实机 HUD（顶部队列提示条可见，战斗与原版状态栏隐藏）")

        checks["astrolabe_and_queue_banner"] = {
            "passed": True,
            "aimedTargetType": aimed_astro.get("aimedTargetType"),
            "aimedTargetPos": [aimed_astro.get("aimedTargetX"), aimed_astro.get("aimedTargetY"), aimed_astro.get("aimedTargetZ")],
            "openedScreen": opened_lobby.get("screen"),
            "queuePosition": queued_state["lobby"]["position"],
            "queueCount": queued_state["lobby"]["count"],
            "queueCapacity": queued_state["lobby"]["capacity"],
            "lobbyNotice": hud_queued.get("lobbyNotice"),
            "combatHudHidden": hud_queued["combatHudHidden"],
            "vanillaStatusSuppressed": hud_queued["vanillaStatusSuppressed"],
        }

        # Leave queue via LobbyScreen so state is clean before reduced-motion & portal tests
        self.action("myriad.input", kind="key", key="key.myriad.lobby")
        wait_for("LobbyScreen reopen to leave queue", lambda: self.state().get("screen") == "LobbyScreen", 10)
        mx, my = button_center(self.state(), "lobby.myriad.leave") or (mx, my)
        self.action("myriad.input", kind="mouse", button=0, x=mx, y=my)
        wait_for(
            "queue left",
            lambda: (self.state().get("lobby") or {}).get("position", 0) == 0,
            10,
        )
        self.action("screen.close")
        wait_for("screen closed", lambda: self.state().get("screen") == "none", 10)

        # --- Check D: Reduced motion before & after (screenshots + objective telemetry) ---
        self.set_gamemode("spectator")
        cam_rm = (4.8, 68.5, 5.6)
        yaw_rm, pitch_rm = look_at(cam_rm, (0.5, 69.2, 0.5))
        self.move_camera(*cam_rm, yaw_rm, pitch_rm, settle=0.8)

        rm_before_t0 = self.state()
        assert_true(rm_before_t0["reducedMotion"] is False, "reducedMotion starts false")
        time.sleep(0.8)
        rm_before_t1 = self.state()
        yaw_delta_before = abs(rm_before_t1["astrolabeYawRad"] - rm_before_t0["astrolabeYawRad"])
        drift_delta_before = abs(rm_before_t1["nebulaDriftRad"] - rm_before_t0["nebulaDriftRad"])
        assert_true(yaw_delta_before > 0.0 and drift_delta_before > 0.0,
                    f"normal motion advances astrolabe ({yaw_delta_before}) and nebula ({drift_delta_before})")
        self.capture_raw("10_reduced_motion_before.png", "关闭减少动效（正常动效）实机视角与粒子/星盘状态")

        # Open LobbyScreen and click "界面动效" button via real GUI mouse input
        self.action("myriad.input", kind="key", key="key.myriad.lobby")
        s_panel = wait_for_state(
            self,
            "LobbyScreen for motion toggle",
            lambda st: st.get("screen") == "LobbyScreen",
            10,
        )
        tx, ty = (button_center(s_panel, "lobby.myriad.motion")
                  or lobby_screen_coords(s_panel["guiWidth"], s_panel["guiHeight"])["motion_toggle"])
        self.action("myriad.input", kind="mouse", button=0, x=tx, y=ty)
        wait_for("reducedMotion == True", lambda: self.state().get("reducedMotion") is True, 10)
        self.action("screen.close")
        wait_for("screen closed after enabling reduced motion", lambda: self.state().get("screen") == "none", 10)

        time.sleep(0.5)
        rm_after_t0 = self.state()
        time.sleep(0.8)
        rm_after_t1 = self.state()
        yaw_delta_after = abs(rm_after_t1["astrolabeYawRad"] - rm_after_t0["astrolabeYawRad"])
        drift_delta_after = abs(rm_after_t1["nebulaDriftRad"] - rm_after_t0["nebulaDriftRad"])
        assert_true(rm_after_t1["astrolabeSpinRadPerTick"] == 0.0 and rm_after_t1["nebulaDriftRadPerTick"] == 0.0,
                    "reduced motion zeroes spin and drift rates")
        assert_true(rm_after_t1["particleDensityScale"] <= 0.20, "reduced motion scales particles down >=80%")
        assert_true(yaw_delta_after == 0.0 and drift_delta_after == 0.0,
                    f"reduced motion freezes astrolabe ({yaw_delta_after}) and nebula ({drift_delta_after})")
        self.capture_raw("11_reduced_motion_after.png", "开启减少动效后实机视角（星盘与星云旋转冻结，粒子密度降至 15%）")

        # Restore reducedMotion back to False so options stay clean
        self.action("myriad.input", kind="key", key="key.myriad.lobby")
        wait_for("LobbyScreen to restore motion", lambda: self.state().get("screen") == "LobbyScreen", 10)
        self.action("myriad.input", kind="mouse", button=0, x=tx, y=ty)
        wait_for("reducedMotion restored to False", lambda: self.state().get("reducedMotion") is False, 10)
        self.action("screen.close")

        checks["reduced_motion"] = {
            "passed": True,
            "before": {
                "reducedMotion": rm_before_t1["reducedMotion"],
                "astrolabeSpinRadPerTick": rm_before_t1["astrolabeSpinRadPerTick"],
                "nebulaDriftRadPerTick": rm_before_t1["nebulaDriftRadPerTick"],
                "particleDensityScale": rm_before_t1["particleDensityScale"],
                "observedYawDelta": yaw_delta_before,
                "observedDriftDelta": drift_delta_before,
            },
            "after": {
                "reducedMotion": rm_after_t1["reducedMotion"],
                "astrolabeSpinRadPerTick": rm_after_t1["astrolabeSpinRadPerTick"],
                "nebulaDriftRadPerTick": rm_after_t1["nebulaDriftRadPerTick"],
                "particleDensityScale": rm_after_t1["particleDensityScale"],
                "observedYawDelta": yaw_delta_after,
                "observedDriftDelta": drift_delta_after,
            },
        }

        # --- Check E: SE Character Compendium anchor right-click -> hero archive ---
        self.set_gamemode("adventure")
        cam_comp = (19.0, 65.0, 19.0)
        yaw_c, pitch_c = look_at((19.0, 65.0 + 1.62, 19.0), COMPENDIUM_HITBOX)
        self.move_camera(*cam_comp, yaw_c, pitch_c, settle=0.6)
        aimed_comp = wait_for_state(
            self,
            "crosshair targeting compendium Interaction",
            lambda st: is_aimed_interaction(st, (21.5, 65.0, 21.5)),
            10,
        )
        self.action("myriad.input", kind="mouse", button=1)
        opened_comp = wait_for_state(
            self,
            "Hero archive after right-clicking Compendium anchor",
            lambda st: st.get("screen") in {"HeroArchiveScreen", "CharacterSelectScreen"},
            10,
        )
        time.sleep(0.4)
        self.capture_raw("12_compendium_browse_screen.png", "右键东南角角色图鉴入口打开浏览模式")
        self.action("screen.close")
        wait_for("screen closed after compendium", lambda: self.state().get("screen") == "none", 10)
        checks["compendium_anchor"] = {
            "passed": True,
            "aimedTargetType": aimed_comp.get("aimedTargetType"),
            "aimedTargetPos": [aimed_comp.get("aimedTargetX"), aimed_comp.get("aimedTargetY"), aimed_comp.get("aimedTargetZ")],
            "openedScreen": opened_comp.get("screen"),
        }

        # --- Check F: SW Training Ground anchor enters myriad:training_ground cleanly ---
        # Stand 3.25 blocks away (> 2.0 aura radius) so we explicitly test the interaction hitbox click.
        cam_train = (-18.2, 65.0, 19.2)
        yaw_t, pitch_t = look_at((-18.2, 65.0 + 1.62, 19.2), TRAINING_HITBOX)
        self.move_camera(*cam_train, yaw_t, pitch_t, settle=0.6)
        aimed_train = wait_for_state(
            self,
            "crosshair targeting training Interaction",
            lambda st: is_aimed_interaction(st, (-20.5, 65.0, 21.5)),
            10,
        )
        self.action("myriad.input", kind="mouse", button=1)
        entered_train = wait_for_state(
            self,
            "transition into myriad:training_ground",
            lambda st: st.get("dimension") == "myriad:training_ground" and st.get("training"),
            20,
        )
        wait_for(
            "training world visible",
            lambda: (sc := self.rpc("screen.get")) and sc.get("inWorld") and sc.get("screen") not in ("loading", "connecting"),
            30,
        )
        time.sleep(1.0)
        train_state = self.state()
        assert_true(train_state["combatHudHidden"] is False, "combatHudHidden becomes false outside lobby")
        self.capture_raw("13_training_ground_arrival.png", "经西南训练场入口直达 myriad:training_ground 实机画面")

        # Return cleanly to myriad:lobby via /myriad train leave
        self.command("myriad train leave")
        returned_lobby = wait_for_state(
            self,
            "return to myriad:lobby",
            lambda st: st.get("dimension") == "myriad:lobby" and not st.get("training"),
            20,
        )
        checks["training_ground_entry"] = {
            "passed": True,
            "aimedTargetType": aimed_train.get("aimedTargetType"),
            "aimedTargetPos": [aimed_train.get("aimedTargetX"), aimed_train.get("aimedTargetY"), aimed_train.get("aimedTargetZ")],
            "enteredDimension": entered_train.get("dimension"),
            "trainingFlag": entered_train.get("training"),
            "combatHudHiddenInTraining": train_state.get("combatHudHidden"),
            "returnedDimension": returned_lobby.get("dimension"),
        }

        self.manifest["objectiveChecks"] = checks
        save_json(self.output / "manifest.json", self.manifest)


def assert_true(cond, message):
    if not cond:
        raise AssertionError(f"Assertion failed: {message}")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--output", type=Path, default=ROOT / "outputs/lobby-acceptance",
                        help="parent directory for timestamped capture runs (or pass --flat-dir)")
    parser.add_argument("--flat-dir", type=Path,
                        help="write directly into this directory instead of creating a timestamped subdirectory")
    parser.add_argument("--bridge-jar", type=Path, help="verified MCPFabric 0.10.0+26.3 test mod JAR")
    args = parser.parse_args()

    version = json.loads((TOOLS / "installation.json").read_text(encoding="utf-8"))
    bridge = (args.bridge_jar
              or ROOT / "run-fabric-client/mods" / f"mcpfabric-{version['mod_version']}.jar")
    if not bridge.is_file():
        parser.error(f"verified test mod not found at {bridge}; use --bridge-jar (see tools/mcpfabric/installation.json)")

    output = (args.flat_dir.resolve()
              if args.flat_dir
              else args.output.resolve() / datetime.now().astimezone().strftime("%Y%m%d-%H%M%S"))
    output.mkdir(parents=True, exist_ok=True)
    print(f"Evidence output: {output}", flush=True)

    manifest = dict(
        status="running",
        started=datetime.now(timezone.utc).isoformat(),
        gitHead=run(["git", "rev-parse", "HEAD"], capture_output=True, text=True).stdout.strip(),
        minecraft=version["minecraft"],
        mcpfabric=version["mod_version"],
        enableWorldWrite=False,
        screenshots=[],
        objectiveChecks={},
    )
    save_json(output / "manifest.json", manifest)

    try:
        with tempfile.TemporaryDirectory(prefix="myriad-lobby-") as temp:
            run_dir = Path(temp).resolve()
            command, jar = prepare(run_dir, bridge.resolve())
            manifest["jarSha256"] = digest(jar)
            save_json(output / "manifest.json", manifest)

            client = Client(run_dir, output, manifest)
            with (output / "client.log").open("w", encoding="utf-8") as log:
                client.process = spawn_capture(ROOT, command, cwd=run_dir, stdout=log, stderr=subprocess.STDOUT, **process_options())
                try:
                    client.enter_lobby()
                    client.capture_views()
                    client.verify_reduced_motion_and_interactions()
                    released = client.rpc("myriad.release")
                    if released["heldInputs"] != 0:
                        raise RuntimeError(f"Test inputs remained held: {released}")
                finally:
                    if client.process.poll() is None:
                        try:
                            client.rpc("myriad.release")
                        except (OSError, RuntimeError):
                            pass
                        client.process.terminate()
                        try:
                            client.process.wait(timeout=25)
                        except subprocess.TimeoutExpired:
                            client.process.kill()
                            client.process.wait()
        manifest["status"] = "complete"
    except BaseException as exc:
        manifest.update(status="incomplete", error=str(exc) or type(exc).__name__)
        raise
    finally:
        manifest["finished"] = datetime.now(timezone.utc).isoformat()
        save_json(output / "manifest.json", manifest)

    print(f"Finished: {output}", flush=True)


if __name__ == "__main__":
    # Preserve existing CLI usage while keeping one owner for hidden sessions.
    if not os.environ.get("MYRIAD_SESSION_ID"):
        os.execv(sys.executable, [sys.executable, str(TOOLS / "dev-session.py"), Path(__file__).stem, *sys.argv[1:]])
    try:
        main()
    except (OSError, ValueError, RuntimeError, AssertionError, subprocess.CalledProcessError, TimeoutError) as error:
        sys.exit(str(error))
