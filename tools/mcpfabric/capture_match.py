"""Record the natural two-part clock and forced ending of an existing synthetic 1v1."""
import json
import math
import os
from pathlib import Path
import re
import shutil
import subprocess
import time
from uuid import uuid4

from capture_scene import evidence
import scene_setup as controls

ROLES = {"pilot": "MyriadPilot", "observer": "MyriadObserver"}
FIELDS = ("clientTick worldTick dimension guiWidth guiHeight screen scene sceneBackdrop sceneTicks scenePacket scenePacketTick "
          "scenePacketRemaining phase quick character factionId gold skills skillPoints mana cooldowns shopAttributes "
          "shopSupplies acceptedProgress rejectedProgress nativeKeyEvents nativeMouseEvents heldInputs "
          "resultCount resultWinner x y z yaw pitch camera fov viewX viewY viewZ viewFov viewYaw viewPitch "
          "fps frameTimeNs").split()


def require(ok, message):
    if not ok:
        raise RuntimeError(message)


def fixture(root, state):
    server = root / "run-fabric-server"
    manifest = json.loads((server / "arena-fixture-manifest.json").read_text(encoding="utf-8"))
    require(manifest.get("kind") == "synthetic-only" and manifest["port"] == state["port"]
            and manifest["dimension"] == "minecraft:overworld", "Require the managed loopback arena fixture")
    path = "myriad_arenas/3v3/myriad_lane_layout.json"
    layout = json.loads((root / "src/gametest/resources/arena-fixture" / path).read_text(encoding="utf-8"))
    require(json.loads((server / "world" / path).read_text(encoding="utf-8")) == layout,
            "Synthetic server layout differs from bundled coordinates")
    return layout


def snapshot(st):
    sample = {k: st[k] for k in FIELDS if k in st}
    lobby = st.get("lobby") or {}
    sample["queue"] = {k: lobby[k] for k in ("position", "count", "canPropose", "voteSeconds") if k in lobby}
    return sample


def verify_ticks(track, first, second):
    def edge(stage, start):
        for i, s in enumerate(track[start:], start):
            if s["scenePacket"] == stage:
                return i, s["scenePacketTick"] + s["scenePacketRemaining"]
        raise RuntimeError(f"no {stage} server sample")
    # Each resync includes the actual server tick and remaining interval, including after reconnects.
    position, end = edge(first, 0)
    transition = edge(second, position + 1)[1] - (100 if second == "PREPARATION" else 0)
    require(end == transition, f"{first} deadline {end}, {second} observed at {transition}")
    return end


def make_video(folder, label, tracks, anchors):
    """Hold only recorded frames. Use client tick times, synced to the first observed transition."""
    offsets = {role: [(f["clientTick"] - anchors[role], f["path"]) for f in tracks[role]] for role in ROLES}
    start = max(rows[0][0] for rows in offsets.values())
    end = min(rows[-1][0] for rows in offsets.values())
    require(-200 <= start < end <= 800, "No common recording interval")
    inputs = []
    for role, rows in offsets.items():
        playlist = folder / f"{label}-{role}.txt"
        paths = [next(p for at, p in reversed(rows) if at <= t) for t in range(start, end + 1)]
        playlist.write_text("".join(f"file '{p}'\nduration 0.05\n" for p in paths), encoding="utf-8")
        inputs += ["-f", "concat", "-safe", "1", "-i", playlist.name]
    subprocess.run(["ffmpeg", "-nostdin", "-loglevel", "error", *inputs, "-filter_complex_threads", "1", "-filter_complex",
                    "[0:v]fps=20,scale=-2:540[a];[1:v]fps=20,scale=-2:540[b];[a][b]hstack=shortest=1",
                    "-an", "-c:v", "libx264", "-threads", "2", "-pix_fmt", "yuv420p", "-preset", "veryfast",
                    "-crf", "18", f"{label}.mp4"], cwd=folder, check=True, timeout=120)


class MatchCapture:
    def __init__(self, state, clients, command, lobby, check_session, folder, report):
        self.state, self.clients = state, clients
        self.command, self.lobby, self.check_session = command, lobby, check_session
        self.folder, self.report = folder, report
        self.captures = {}

    def read(self, client):
        st = client.state()
        require(st.get("sessionId") == self.state["sessionId"] and st.get("acceptance") is True
                and st.get("name") == ROLES[client.role] and "scenePacket" in st,
                f"{client.role}: wrong session, player, or adapter")
        samples = self.report["samples"][client.role]
        sample = snapshot(st)
        if not samples or samples[-1] != sample:
            samples.append(sample)
        return st

    def both(self):
        self.check_session()
        for c in self.clients.values():
            c.ensure_active()
        return {role: self.read(client) for role, client in self.clients.items()}

    def until(self, message, predicate, timeout=10):
        print(message, flush=True)
        stop = time.monotonic() + timeout
        while True:
            states = self.both()
            if all(predicate(st) for st in states.values()):
                return states
            if time.monotonic() >= stop:
                raise RuntimeError(f"timeout: {message}: " + str({r: snapshot(s) for r, s in states.items()}))
            time.sleep(.06)

    def server(self, cmd):
        self.both()
        out = self.command(cmd)
        self.report["commands"].append({"command": cmd, "reply": out})
        return out

    def capture(self, label, count, interval):
        for role, client in self.clients.items():
            client.ensure_active()
            capture = client.rpc("myriad.capture", {"captureFrames": count, "intervalTicks": interval})
            self.captures[role] = label, capture["captureId"]

    def collect(self, wait=True):
        deadline = time.monotonic() + 38
        while self.captures:
            for role, (label, cid) in list(self.captures.items()):
                client = self.clients[role]
                data = client.rpc("myriad.captureStatus", {"captureId": cid})
                if not data["complete"] and wait and time.monotonic() < deadline:
                    continue
                frames = self.report["frames"].setdefault(label, {}).setdefault(role, [])
                for i, raw in enumerate(data["frames"]):
                    source = Path(raw["path"]).resolve()
                    require(source.is_relative_to((client.run_dir / "screenshots/myriad").resolve()), "wrong capture path")
                    dest = self.folder / role / f"{label}-{i:03}.png"
                    dest.parent.mkdir(exist_ok=True)
                    shutil.copyfile(source, dest)
                    frames.append(dict(snapshot(raw), path=dest.relative_to(self.folder).as_posix()))
                del self.captures[role]
                if wait:
                    require(not data.get("error") and len(frames) == data["requestedFrames"],
                            f"{role} incomplete {label} capture: {data.get('error')}")
            if self.captures:
                self.both()
                time.sleep(.35)

    def draft(self):
        pilot = self.clients["pilot"]
        for client in self.clients.values():
            self.lobby(client)
            if self.read(client)["lobby"]["position"] == 0:
                controls.click_widget(client, "lobby.myriad.join", "lobby.myriad.results.requeue")
            controls.wait_state(client, lambda s: s["lobby"]["position"] > 0, "queue receipt")
        self.until("1v1 proposal available", lambda s: s["lobby"]["canPropose"])
        controls.click_widget(pilot, "duel.myriad.ui.lane", "lobby.myriad.propose")
        self.until("1v1 offer", lambda s: s["lobby"]["voteSeconds"] >= 0)
        self.capture("proposal", 1, 1)
        self.collect()
        for client in self.clients.values():
            if self.read(client)["screen"] == "MatchOfferScreen":
                controls.click_widget(client, "archive.myriad.stay")
        self.until("draft", lambda s: s["screen"] == "DraftScreen", 30)
        selected = []
        for turn in range(2):
            pair = self.both()
            picker = next(self.clients[r] for r, st in pair.items() if st["lobby"]["picker"] == st["uuid"])
            st = controls.wait_state(picker, lambda s: any(b["active"] and b["key"].startswith("character.myriad.")
                                                           for b in s.get("uiButtons", [])), "available role")
            key = next(b["key"] for b in st["uiButtons"] if b["active"]
                       and b["key"].startswith("character.myriad.") and b["key"] not in selected)
            selected.append(key)
            controls.click_widget(picker, key)
            controls.wait_state(picker, lambda s: s["lobby"]["preselected"] == key.split(".")[-1], "preselect")
            if turn:
                self.capture("opening", 40, 6)
            else:
                self.capture("draft", 1, 1)
                self.collect()
            controls.click_widget(picker, "lobby.myriad.draft.lock")
            if not turn:
                controls.wait_state(picker, lambda s: s["lobby"]["picker"] != st["uuid"], "next seat")
                self.until("both clients observe next seat", lambda s: s["lobby"]["picker"] != st["uuid"])

    def pilot_position(self):
        pos = self.server("data get entity MyriadPilot Pos")
        xyz = [float(n) for n in re.findall(r"(-?\d+(?:\.\d+)?)[dD]", pos)]
        require(len(xyz) == 3, f"unknown player position: {pos}")
        return xyz

    def opening(self, layout):
        before = self.until("opening camera", lambda s: s["scene"] == "OPENING" and s["screen"] == "none", 20)
        pilot = self.clients["pilot"]
        for st in before.values():
            require(not st["shopAttributes"] and not st["shopSupplies"], "shop available before 5s")
        # The server holds the player one block above the pad. Even idle gravity must stay frozen.
        anchor = self.pilot_position()
        controls.native(pilot, kind="key", key="key.forward", holdTicks=12)
        for _ in range(8):
            time.sleep(.09)
            locked = self.read(pilot)
            require(locked["scene"] == "OPENING" and math.dist(anchor, [locked[k] for k in "xyz"]) < .001,
                    f"client drifted during opening: {locked['x']}, {locked['y']}, {locked['z']}")
        require(math.dist(anchor, self.pilot_position()) < .001, "server opening anchor moved")
        shop = self.until("quick hub on both clients", lambda s: s["scene"] == "PREPARATION"
                          and s.get("quick") and s["shopAttributes"] and s["shopSupplies"] and s["gold"] == 500)
        st = shop["pilot"]
        count = st["acceptedProgress"]
        controls.click(pilot, *st["nexus"]["q"])
        learned = controls.wait_state(pilot, lambda s: s["acceptedProgress"] == count + 1
                                      and s["skillPoints"] == 0 and bool(s["skills"]), "skill receipt", 2)
        time.sleep(.18)
        controls.click(pilot, *st["nexus"]["strength"])
        paid = controls.wait_state(pilot, lambda s: s["acceptedProgress"] == count + 2 and s["gold"] < 500,
                                   "attribute receipt", 2)
        self.report["receipts"] = [snapshot(learned), snapshot(paid)]
        time.sleep(.2)
        controls.click(pilot, *st["nexus"]["full"])
        controls.wait_state(pilot, lambda s: s["screen"] == "FirstGroupScreen" and not s.get("quick"),
                            "open detailed hub", 1)
        time.sleep(.48)
        self.both()
        controls.key(pilot, "keyboard.escape")
        controls.wait_state(pilot, lambda s: s["screen"] == "none", "close quick hub", 1)
        controls.key(pilot, "myriad.skill_q")
        # The first client PREPARATION sample may still be one block above the ground.
        # Compare server positions on both sides of the attempted escape and check the authored spawn.
        home = {1: {"guardian", "xuanxiao"}, 2: {"destruction", "youming"}}.get(st["factionId"])
        require(home, "missing preparation faction")
        fountain = next(p for p in layout["fountains"] if p["faction"] in home)
        center = [fountain[k] + .5 for k in "xyz"]

        def server_position():
            xyz = self.pilot_position()
            require(math.dist(xyz, center) <= 6, f"outside own fountain: {xyz}")
            return xyz

        origin = server_position()
        self.server("execute as MyriadPilot at @s run tp @s ~20 ~ ~")
        time.sleep(.3)
        require(math.dist(server_position(), origin) < 1, "server fountain restriction failed")
        probe = self.read(pilot)
        require(probe["scene"] == "PREPARATION" and probe["mana"] == paid["mana"]
                and probe["cooldowns"][0] == 0, "early skill changed cooldown or mana")
        controls.key(pilot, "myriad.info")
        controls.wait_state(pilot, lambda s: s.get("quick"), "reopen quick hub", 2)
        live = self.until("battle signal", lambda s: s["phase"] == "PLAYING" and s["screen"] == "none")
        require(live["pilot"]["gold"] == paid["gold"], "purse changed at the boundary")
        self.collect()
        for role, track in self.report["samples"].items():
            verify_ticks(track, "OPENING", "PREPARATION")
            verify_ticks(track, "PREPARATION", "LIVE")
            require(live[role]["camera"] == before[role]["camera"], "camera mode changed during intro")

    def pause(self):
        pilot = self.clients["pilot"]
        controls.key(pilot, "keyboard.escape")
        controls.wait_state(pilot, lambda s: s["screen"] == "PauseScreen", "open pause during combat")
        self.until("server still playing", lambda s: s["phase"] == "PLAYING")
        self.capture("match-pause", 4, 5)
        self.collect()
        controls.key(pilot, "keyboard.escape")
        controls.wait_state(pilot, lambda s: s["screen"] == "none", "resume combat")

    def browse(self, queued):
        pilot, observer = self.clients["pilot"], self.clients["observer"]
        controls.click_widget(pilot, "archive.myriad.settings")
        controls.click_widget(observer, "lobby.myriad.guide")
        for label, screen in [("queued-browser", "ClientOptionsScreen"), ("queued-theme", "ThemeScreen")]:
            if screen == "ThemeScreen":
                controls.click_widget(pilot, "myriad.options.theme")
            for role, client in self.clients.items():
                expect = screen if role == "pilot" else "HeroArchiveScreen"
                controls.wait_state(client, lambda s: s["screen"] == expect
                                    and controls.button_center(s, "lobby.myriad.queue_strip"), "queue in " + expect)
                require(self.read(client)["lobby"]["position"] == queued[role]["lobby"]["position"],
                        f"{role} lost queue position in {expect}")
            self.capture(label, 1, 1)
            self.collect()

    def party(self):
        pilot, observer = self.clients["pilot"], self.clients["observer"]
        for c in self.clients.values():
            if controls.button_center(self.read(c), "screen.myriad.report.skip"):
                controls.click_widget(c, "screen.myriad.report.skip")
            controls.click_widget(c, "lobby.myriad.results.lobby")
        self.until("return to lobby panels", lambda s: s["screen"] == "LobbyScreen")
        controls.click_widget(pilot, "archive.myriad.party")
        self.both()
        field = next(w for w in pilot.rpc("ui.widgets")["widgets"] if w["type"] == "text_field")
        pilot.rpc("ui.setText", {"widget": field["id"], "text": ROLES["observer"]})
        controls.click_widget(pilot, "archive.myriad.invite")
        controls.click_widget(observer, "archive.myriad.pendingInvite")
        self.capture("invitation", 1, 1)
        self.collect()
        controls.click_widget(observer, "archive.myriad.accept")
        controls.click_widget(observer, "archive.myriad.ready")
        controls.wait_state(observer, lambda s: controls.button_center(s, "archive.myriad.unready"), "ready receipt")
        self.capture("ready", 1, 1)
        self.collect()
        for c in self.clients.values():
            controls.click_widget(c, "archive.myriad.back")
        controls.click_widget(pilot, "lobby.myriad.join")
        queued = self.until("party queued intact", lambda s: s["lobby"]["count"] == 2
                            and not s["lobby"]["canPropose"] and s["lobby"]["position"] > 0)
        require({s["lobby"]["position"] for s in queued.values()} == {1, 2}, "duplicate party position")
        self.capture("party", 1, 1)
        self.collect()
        browse = self.report.get("closeout")
        if browse:
            self.browse(queued)
        leave = "lobby.myriad.queue_strip" if browse else "lobby.myriad.leave"
        controls.click_widget(observer, leave)
        retained = self.until("one member leaves", lambda s: s["lobby"]["count"] == 1)
        require(retained["pilot"]["lobby"]["position"] == 1 and retained["observer"]["lobby"]["position"] == 0,
                "withdrawal changed the remaining member's place")
        if browse:
            controls.wait_state(observer, lambda s: s["screen"] == "HeroArchiveScreen"
                                and not controls.button_center(s, leave), "hide acknowledged withdrawal")
        self.capture("withdrawal", 1, 1)
        self.collect()
        controls.click_widget(pilot, leave)
        self.until("empty queue", lambda s: s["lobby"]["count"] == 0)

    def ending(self, layout):
        both = self.until("live match", lambda s: s["phase"] == "PLAYING" and s["dimension"] == "minecraft:overworld")
        faction = {1: "guardian", 2: "destruction"}.get(both["pilot"].get("factionId"))
        require(faction in {"guardian", "destruction"}, "missing attacking faction")
        targets = {"youming", "destruction"} if faction == "guardian" else {"xuanxiao", "guardian"}
        towers = sorted((p for p in layout["towers"] if p["faction"] in targets), key=lambda p: p["tier"])
        crystal = next(p for p in layout["crystals"] if p["faction"] in targets)
        require(len(towers) == 2, "unexpected tower layout")
        for p in [*towers, crystal]:
            kind = "base_crystal" if p is crystal else "defense_tower"
            if p is crystal:
                self.capture("ending", 32, 4)
            # Only fixture buildings at authored coordinates. Preserve vulnerability gates, attribution and win logic.
            self.server(f'execute in minecraft:overworld positioned {p["x"]+.5} {p["y"]} {p["z"]+.5} run '
                        f'damage @e[type=myriad:{kind},distance=..5,sort=nearest,limit=1] 5000000 minecraft:generic by MyriadPilot')
            if p is not crystal:
                time.sleep(.25)
        result = self.until("frozen result", lambda s: s["phase"] == "ENDED" and s["scene"] in {"VICTORY", "DEFEAT"}, 5)
        require(result["pilot"]["scene"] == "VICTORY" and result["observer"]["scene"] == "DEFEAT",
                "result perspective mismatch")
        returned = self.until("results after return", lambda s: s["phase"] == "WAITING" and s["scene"] == "CLEAR"
                              and s["screen"] == "MatchResultsScreen" and s.get("resultCount") == 2, 18)
        self.collect()
        for role, st in returned.items():
            track = self.report["samples"][role]
            verify_ticks(track, result[role]["scene"], "CLEAR")
            require(st["resultWinner"] == faction and st["camera"] == both[role]["camera"], "winner or camera mismatch")
            require(len({s["gold"] for s in track if s["phase"] == "ENDED"}) == 1, "ending changed the wallet")


def run(root, state, clients, command, lobby, check_session, ending_only=False, png_only=False, party=False):
    layout = fixture(root, state)
    run_id = time.strftime("%Y%m%d-%H%M%S") + "-" + uuid4().hex[:8]
    folder = root / "outputs/matches" / run_id
    folder.mkdir(parents=True)
    print("Capture:", folder, flush=True)
    prov = evidence.collect_provenance()
    report = dict(run_id=run_id, revision=state["revision"], provenance=prov, status="incomplete",
                  samples={r: [] for r in ROLES}, frames={}, commands=[], human="pending",
                  closeout=os.environ.get("MYRIAD_INTERFACE_FINISH") == "1",
                  setup="synthetic 1v1, server damage commands for the two towers and crystal", endingOnly=ending_only, party=party)
    task = MatchCapture(state, clients, command, lobby, check_session, folder, report)
    try:
        start = task.both()
        require(all(s["modEnabled"] and not s["training"] and not s["heldInputs"] for s in start.values()),
                "not a fresh mod-enabled fixture")
        if not ending_only:
            require(all(s["phase"] == "WAITING" and not s["lobby"]["participant"] for s in start.values()),
                    "expected an idle match")
            task.draft()
            task.opening(layout)
            if report["closeout"]:
                task.pause()
        task.ending(layout)
        if party:
            task.party()
        report["status"] = "passed"
    except Exception as exc:
        report["status"] = "failed"
        report["error"] = str(exc)
        print(str(exc), flush=True)
    finally:
        try:
            task.collect(wait=False)
        except Exception as exc:
            report["partialCapture"] = str(exc)
        report["released"] = {role: c.release_inputs() for role, c in clients.items()
                              if report["samples"][role]}
        if report["released"] != {r: 0 for r in ROLES}:
            report["status"] = "failed"
        if not png_only and shutil.which("ffmpeg"):
            for label in ("opening", "ending"):
                try:
                    if label not in report["frames"]:
                        continue
                    anchors = {r: next(st["clientTick"] for st in rows if st["scene"] in
                               ({"OPENING"} if label == "opening" else {"VICTORY", "DEFEAT"}))
                               for r, rows in report["samples"].items()}
                    make_video(folder, label, report["frames"][label], anchors)
                except Exception as exc:
                    report.setdefault("mediaErrors", {})[label] = str(exc)
                    report["status"] = "failed"
        (folder / "report.json").write_text(json.dumps(report, indent=2, ensure_ascii=False), encoding="utf-8")
        scene = "match-clock" + ("-ending" if ending_only else "") + ("-party" if party else "")
        rec = evidence.make_record(kind="live", run_id=run_id, provenance=prov, hero="",
                                   build="duo-1v1", scene=scene, views=ROLES, test_id="scene:" + scene,
                                   audio_source="silent", result=report["status"], reason=report.get("error", ""),
                                   artifacts=[p.relative_to(root).as_posix() for p in sorted(folder.rglob("*"))
                                              if p.suffix in {".json", ".mp4", ".png"}])
        (folder / "evidence.json").write_text(json.dumps(dict(schema=evidence.SCHEMA, run_id=run_id,
                          provenance=prov, records=[rec]), indent=2, ensure_ascii=False), encoding="utf-8")
    return int(report["status"] != "passed")
