"""Run against dev-session up --mode duo. Exercise native inputs in the isolated training arena."""
import json
from pathlib import Path
import runpy
import time

import scene_setup as scene

TOOLS = Path(__file__).resolve().parent
ROOT = TOOLS.parents[1]


def main():
    dev = runpy.run_path(str(TOOLS / "dev-session.py"))
    session = dev["load_state"]()
    if session.get("mode") != "duo":
        raise SystemExit("Start an isolated duo dev-session first")
    command = dev["RconClient"]("127.0.0.1", session["rconPort"], session["rconPassword"]).command
    p, o = (dev["BridgeClient"](role) for role in ("pilot", "observer"))
    output = ROOT / "outputs" / "jie-rift" / time.strftime("%Y%m%d-%H%M%S")
    output.mkdir(parents=True)
    records = {}

    def frame(label):
        for client in (p, o):
            client.ensure_active()
            result = client.rpc("myriad.capture", {"captureFrames": 1, "intervalTicks": 1})
            records[f"{label}-{client.role}"] = (client, result["captureId"], client.state())

    try:
        for client, role in ((p, "jie"), (o, "shuo")):
            scene.prepare(client, role, [], command, dev["click_lobby_action"], 20)
        scene.pose(p, command, .5, 0, 0)
        scene.pose(o, command, 4.5, 180, 18)
        time.sleep(.5)
        frame("before")
        scene.key(p, "myriad.skill_w")
        scene.wait_state(p, lambda s: s["mana"] < 1076, "W payment")
        time.sleep(.5)
        frame("hidden")
        scene.native(o, kind="key", key="key.keyboard.a", holdTicks=9)
        time.sleep(.35)
        frame("step")
        time.sleep(.45)
        scene.pose(o, command, 4.5, 180, 18)
        scene.key(p, "myriad.skill_w")
        time.sleep(.12)
        frame("warning")
        scene.wait_state(p, lambda s: s["cooldowns"][1] > 0, "W exit")
        time.sleep(.2)
        frame("returned")
        scene.native(p, kind="mouse", button=0)
        time.sleep(.32)
        scene.key(p, "myriad.skill_q")
        scene.wait_state(o, lambda s: abs(s["z"]-3) < .1, "Q pulls to 2.5 blocks")
        frame("hook")
        time.sleep(.5)
        report = {}
        for key, (client, capture_id, state) in records.items():
            source = client.run_dir / "screenshots" / "myriad" / capture_id / "frame-000.png"
            (output / (key + ".png")).write_bytes(source.read_bytes())
            report[key] = {k: state[k] for k in ("character", "x", "y", "z", "mana", "cooldowns",
                                                "heldInputs", "clientTick", "worldTick", "mainItem")}
        (output / "states.json").write_text(json.dumps(report, indent=2), encoding="utf-8")
        assert report["hidden-pilot"]["cooldowns"][1] == 0
        assert report["returned-pilot"]["cooldowns"][1] > 0
        assert report["hook-pilot"]["cooldowns"][0] > 0
        print(output)
    finally:
        for client in (p, o):
            client.release_inputs()


if __name__ == "__main__":
    main()
