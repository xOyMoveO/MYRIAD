"""Rehearse #382 with real key events on the isolated duo fixture."""
from pathlib import Path
import json
import runpy
import time

import scene_setup as scene


def main():
    dev = runpy.run_path(str(Path(__file__).with_name("dev-session.py")))
    state = dev["load_state"]()
    if state.get("mode") != "duo":
        raise SystemExit("Start the hidden duo fixture first")
    p, o = [dev["BridgeClient"](role) for role in ("pilot", "observer")]
    command = dev["RconClient"]("127.0.0.1", state["rconPort"], state["rconPassword"]).command
    out = Path(__file__).resolve().parents[2] / "outputs/yinzhe-382" / time.strftime("%Y%m%d-%H%M%S")
    out.mkdir(parents=True)
    report, frames = {}, {}

    def take(tag):
        for client in (p, o):
            client.ensure_active()
            name = tag + "-" + client.role
            cap = client.rpc("myriad.capture", {"captureFrames": 1, "intervalTicks": 1})["captureId"]
            frames[name] = client.run_dir / "screenshots/myriad" / cap / "frame-000.png"
            live = client.state()
            report[name] = {k: live[k] for k in ("character", "mainItem", "level", "skills", "x", "y", "z",
                                                "mana", "cooldowns", "worldTick", "nativeKeyEvents")}
        return report[tag+"-pilot"]

    def prepare(branches):
        scene.prepare(p, "yinzhe", ["yinzhe_"+skill for skill in branches.split()], command, dev["click_lobby_action"])
        scene.pose(p, command, .5, 0, 6)
        scene.pose(o, command, 3.6, 180, 10)
        time.sleep(.5)

    def key(slot, ticks=2):
        scene.native(p, kind="key", key="key.myriad.skill_"+slot, holdTicks=ticks)

    def stack():
        key("q")
        time.sleep(.5)
        for _ in range(8):
            scene.native(p, kind="mouse", button=0)
            time.sleep(.84)

    try:
        scene.prepare(o, "shuo", [], command, dev["click_lobby_action"])
        prepare("zimu shisui yugu tuike chaozong")
        assert take("ready")["mainItem"] == "myriad:qianya"
        scene.native(p, kind="key", key="key.myriad.inspect", holdTicks=2)
        time.sleep(1.1)
        take("inspect")
        key("q")
        time.sleep(.34)
        take("sweep")
        time.sleep(.28)
        key("w", 1)
        time.sleep(.22)
        assert take("drain")["cooldowns"][1] > 0, "Quick W should commit"
        time.sleep(.35)
        key("e")
        time.sleep(.42)
        assert take("shell")["cooldowns"][2] > 0
        key("e")
        time.sleep(.45)
        key("r")
        time.sleep(.75)
        assert take("hive")["cooldowns"][3] > 0
        time.sleep(5.8)
        take("rest")
        scene.train(o, dev["click_lobby_action"], 20)
        prepare("shigu shisui yugu guxing shixin")
        stack()
        take("mother")
        before = o.state()["z"]
        key("w", 11)
        time.sleep(.58)
        assert take("hook")["cooldowns"][1] > 0
        time.sleep(.45)
        assert o.state()["z"] < before - .1, "Host must move toward Yinzhe"
        key("e")
        time.sleep(.22)
        assert take("pounce")["cooldowns"][2] > 0
        time.sleep(.32)
        key("r")
        time.sleep(.62)
        assert take("devour")["cooldowns"][3] > 0, "Devour must acquire host after pounce"
    finally:
        for client in (p, o):
            client.release_inputs()
        time.sleep(.3)
        for name, path in frames.items():
            if path.exists():
                (out/(name+".png")).write_bytes(path.read_bytes())
        (out/"states.json").write_text(json.dumps(report, indent=2), encoding="utf8")
        print(out)


if __name__ == "__main__":
    main()
