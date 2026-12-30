"""Record Qinuo with native controls in an existing isolated duo dev-session."""
import argparse
import json
from pathlib import Path
import runpy
import shutil
import time

import scene_media
import scene_setup as scene

TOOLS = Path(__file__).resolve().parent
ROOT = TOOLS.parents[1]


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--case", choices=("armor", "fort", "counter", "pilot"))
    args = parser.parse_args()
    dev = runpy.run_path(str(TOOLS / "dev-session.py"))
    session = dev["load_state"]()
    if session.get("mode") != "duo":
        raise SystemExit("Start dev-session.py up --mode duo --arena 3v3 first")
    pilot, observer = (dev["BridgeClient"](role) for role in ("pilot", "observer"))
    clients = (pilot, observer)
    command = dev["RconClient"]("127.0.0.1", session["rconPort"], session["rconPassword"]).command
    output = ROOT / "outputs/qinuo-383" / time.strftime("%Y%m%d-%H%M%S")
    output.mkdir(parents=True)
    print(session["revision"], output, flush=True)

    def view():
        return pilot.state()["qinuo"]

    def key(slot):
        return scene.native(pilot, kind="key", key="key.myriad.skill_" + slot, holdTicks=2)

    def setup(armor, counter=False):
        scene.prepare(observer, "yike" if counter else "shuo", [], command, dev["click_lobby_action"])
        skills = ["resonance" if armor else "matrix", "authorize", "formation", "link", "armor" if armor else "fort"]
        scene.prepare(pilot, "qinuo", ["qinuo_" + s for s in skills], command, dev["click_lobby_action"])
        scene.pose(observer, command, 12 if armor else 16, 180, 1)
        scene.pose(pilot, command, .5 if armor else 7.5, 0, 1)
        scene.wait_state(pilot, lambda st: st.get("qinuo", {}).get("mode") == 0, "rifle controls")

    def deploy(z):
        for yaw, expected in [(-36, 1), (36, 3)]:
            scene.pose(pilot, command, z, yaw, 15)
            time.sleep(.18)
            key("w")
            scene.wait_state(pilot, lambda st: st["qinuo"]["gun"] == expected, "emplace drone", 2)
            time.sleep(.35)

    def take(name, action, count=26):
        folder = output / name
        folder.mkdir()
        captures, report = {}, dict(revision=session["revision"], frames={}, anchor={})
        for client in clients:
            client.ensure_active()
            captures[client] = client.rpc("myriad.capture", {"captureFrames": count, "intervalTicks": 1})["captureId"]
        time.sleep(.23)
        for client in clients:
            report["anchor"][client.role] = {"worldTick": client.state()["worldTick"]}
        action()
        for client in clients:
            end = time.monotonic() + 30
            while time.monotonic() < end:
                status = client.rpc("myriad.captureStatus", {"captureId": captures[client]})
                if status.get("error"):
                    raise RuntimeError(status["error"])
                if status["complete"]:
                    break
                time.sleep(.16)
            track = report["frames"][client.role] = []
            (folder / client.role).mkdir()
            for index, frame in enumerate(status["frames"]):
                path = f"{client.role}/{index:02}.png"
                shutil.copyfile(frame["path"], folder / path)
                track.append(dict(path=path, **{k: frame.get(k) for k in (
                    "worldTick", "clientTick", "qinuo", "level", "fps", "frameTimeNs", "observedPlayers",
                    "skills", "cooldowns", "x", "y", "z", "camera", "viewX", "viewY", "viewZ", "viewYaw", "viewPitch", "yaw", "pitch", "nativeMouseEvents", "nativeKeyEvents")}))
            if len(track) != count:
                raise RuntimeError(f"{client.role} captured {len(track)} of {count}")
        (folder / "states.json").write_text(json.dumps(report, indent=2), encoding="utf8")
        print(name, view(), flush=True)
        return [f["qinuo"] for f in report["frames"]["pilot"]]

    def focus():
        scene.native(pilot, kind="mouse", button=0, holdTicks=17)
        time.sleep(.24)
        key("q")

    def counter():
        scene.native(observer, kind="mouse", button=0)
        time.sleep(1.35)
        scene.pose(observer, command, 3.2, 0, 1)
        time.sleep(.20)
        scene.native(observer, kind="mouse", button=0)

    def dismantle():
        for _ in range(4):
            scene.native(observer,kind="mouse",button=0)
            time.sleep(1.22)

    def pilot_check():
        setup(True)
        deploy(.5)
        scene.pose(observer, command, 4.5, 180, 8)
        scene.pose(pilot, command, .5, 36, 6)
        time.sleep(.25)
        key("e")
        start = scene.wait_state(pilot, lambda st: st["qinuo"]["mode"] == 2, "Chongming takeover")
        print("takeover", start["camera"], start["qinuo"], flush=True)

        def control():
            scene.native(pilot, kind="look", dx=0, dy=0)
            time.sleep(.10)
            scene.native(pilot, kind="look", dx=1200, dy=-40)
            scene.native(pilot, kind="key", key="key.forward", holdTicks=14)
            time.sleep(.46)
            scene.key(pilot, "keyboard.f5")
            time.sleep(.34)
            scene.native(pilot, kind="key", key="key.left", holdTicks=2)
            time.sleep(.20)
            scene.native(pilot, kind="key", key="key.left", holdTicks=2)
            scene.native(pilot, kind="mouse", button=0, holdTicks=3)
            time.sleep(.24)
            key("q")

        take("pilot", control, 30)
        frames = json.loads((output / "pilot/states.json").read_text())["frames"]["pilot"]
        key("e")
        end = scene.wait_state(pilot, lambda st: st["qinuo"]["mode"] == 0, "release")
        print("release", end["camera"], end["yaw"], end["pitch"], flush=True)
        assert end["camera"] == start["camera"] == "FIRST_PERSON"
        for f in frames:
            assert f["qinuo"]["mode"] == 2
            assert all(abs(f[k] - start[k]) < .001 for k in ("x", "y", "z", "yaw", "pitch")), f
        for camera, expected in (("FIRST_PERSON", 0), ("THIRD_PERSON_BACK", 4)):
            shots = [f for f in frames if f["camera"] == camera and abs(f["viewYaw"] - start["yaw"]) > 120]
            assert len(shots) >= 2, camera
            distances = [sum((f["view"+k] - f["qinuo"]["eye"+k])**2 for k in "XYZ")**.5 for f in shots]
            print(camera, len(shots), min(distances), max(distances), flush=True)
            assert any(abs(d - expected) < .01 for d in distances)
        assert any(f["qinuo"]["q"] > 0 for f in frames)
        for f in json.loads((output / "pilot/states.json").read_text())["frames"]["observer"]:
            body = next(p for p in f["observedPlayers"] if p["name"] == "MyriadPilot")
            assert not body["invisible"] and all(abs(body[k] - start[k]) < .001 for k in ("x", "y", "z"))
        assert all(abs(end[k] - start[k]) < .001 for k in ("x", "y", "z", "yaw", "pitch"))
        print("PASS: remote pilot, stationary operator, Q and release", flush=True)

    try:
        if args.case == "pilot":
            pilot_check()
        if args.case in (None, "armor"):
            setup(True)
            take("focus", focus)
            deploy(.5)
            scene.pose(pilot, command, .5, 36, 6)
            key("e")
            scene.wait_state(pilot, lambda st: st["qinuo"]["mode"] == 2, "Chongming takeover")
            # The first event after leaving a screen can be consumed by MouseHandler.ignoreFirstMove.
            scene.native(pilot, kind="look", dx=0, dy=0)
            time.sleep(.10)
            scene.native(pilot, kind="look", dx=-433, dy=-60)
            scene.wait_state(pilot, lambda st: abs(st["viewYaw"] + 29) < 2, "turn turret toward target")
            sniper = take("sniper", lambda: key("q"))
            assert any(f["mode"] == 2 and f["q"] > 0 for f in sniper)
            armor = take("armor", lambda: key("r"), 34)
            assert any(f["assembly"] for f in armor) and any(f["mode"] == 3 for f in armor)
            scene.pose(pilot, command, .5, 0, 0)
            take("finish", lambda: key("r"))
            assert view()["mode"] == 0
        for case in ("fort", "counter"):
            if args.case not in (None, case):
                continue
            setup(False, case == "counter")
            deploy(7.5)
            scene.pose(pilot, command, 7.5, 0, 1)
            time.sleep(.20)
            key("r")
            scene.wait_state(pilot, lambda st: st["qinuo"]["core"] > 0, "fortress core", 2)
            if case == "fort":
                scene.pose(pilot, command, 10.7, 0, 8)
                time.sleep(.20)
                key("r")
                scene.wait_state(pilot, lambda st: st["qinuo"]["mode"] == 4, "fortress control")
                take("salvo", lambda: key("r"))
                assert view()["mode"] == 0 and view()["core"] == 0
            else:
                wall = take("flank", counter, 38)
                assert any(f["wall"] == 3 for f in wall)
                scene.wait_state(pilot, lambda st: st["qinuo"]["core"] == 0, "fortress expiry", 12)
                scene.pose(observer, command, 18, 148, 5)
                scene.pose(pilot, command, 7.5, 36, 6)
                take("dismantle", dismantle, 40)
                assert view()["right"] == 40
    finally:
        for client in clients:
            client.release_inputs()
        if args.case != "pilot":
            for path in sorted(output.glob("*/states.json")):
                scene_media.export(path.parent, json.loads(path.read_text(encoding="utf8")), {"formats": ["mp4"]})


if __name__ == "__main__":
    main()
