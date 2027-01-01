"""Rehearse both skill builds in an active synthetic duo session. Retain receipts as well as frames."""

import argparse
import itertools
import json
import math
import runpy
import shutil
import statistics
import subprocess
import time
from pathlib import Path

import scene_setup as scene

ROOT = Path(__file__).resolve().parents[2]
SKILLS = {
    item["id"]: item
    for file in scene.SKILLS.glob("*.json")
    for item in json.loads(file.read_text(encoding="utf-8")).get("skills", [])
}
ROSTER = sorted({s["role"] for s in SKILLS.values()})
FIELDS = [
    "character",
    "mainItem",
    "level",
    "skills",
    "mana",
    "cooldowns",
    "x",
    "y",
    "z",
    "yaw",
    "pitch",
    "camera",
    "clientTick",
    "worldTick",
    "fps",
    "heldInputs",
    "nativeKeyEvents",
    "placementType",
    "twin",
    "wheelOpen",
    "wheelKey",
    "guiWidth",
    "guiHeight",
    "screen",
]
COLUMNS = [
    "ms",
    "world",
    "started",
    "life",
    "owner",
    "theme",
    "variant",
    "kind",
    "angle",
    "instance",
    "age",
    "quads",
    "material",
    "u",
    "v",
    "fps",
    "x",
    "z",
    "yaw",
    "sprint",
    "camera",
    "personal", "radius", "alpha", "anchorOffset", "firstVertexRadius",
]


def compact(s):
    return {k: s.get(k) for k in FIELDS if k in s}


def key(name, ticks=2):
    return scene.native(p, kind="key", key="key." + name, holdTicks=ticks)


def camera(view):
    for _ in range(3):
        if p.state()["camera"] == view:
            return
        key("togglePerspective")
        time.sleep(0.17)
    raise RuntimeError("Camera change failed")


def pose(distance=3, pitch=10):
    scene.pose(o, command, 0.5 + distance, 180, 9)
    scene.pose(p, command, 0.5, 0, pitch)


def setup(hero, build):
    selected = [build, 2, 3, 4 + build, 6 + build]
    ids = [next(k for k, v in SKILLS.items() if v["role"] == hero and v["index"] == i) for i in selected]
    scene.prepare(p, hero, ids, command, dev["click_lobby_action"])
    pose()
    time.sleep(0.25)
    assert all(p.state()["skills"].get(k) for k in ids), ids


def sample(c, **kw):
    data = c.rpc("myriad.meshSamples", kw)
    if data["dropped"]:
        raise RuntimeError("Overflow in mesh sampling")
    return data["rows"]


def capture(c, n, interval):
    c.ensure_active()
    return c.rpc("myriad.capture", {"captureFrames": n, "intervalTicks": interval})["captureId"]


def export(c, cap, path):
    deadline = time.monotonic() + 10
    while time.monotonic() < deadline:
        data = c.rpc("myriad.captureStatus", {"captureId": cap})
        if data["complete"]:
            if data.get("error"):
                raise RuntimeError(data["error"])
            frames = []
            path.mkdir(parents=True, exist_ok=True)
            for i, f in enumerate(data["frames"]):
                src = Path(f["path"])
                name = f"{i:02}.png"
                shutil.copyfile(src, path / name)
                frames.append({**compact(f), "file": name})
            return frames
        time.sleep(0.15)
    raise TimeoutError(cap)


def trial(tag, slot, *, n=7, movement="still", duo=False, wait=0.72):
    for c in (p, o):
        c.ensure_active()
    path = out / tag
    path.mkdir(parents=True, exist_ok=True)
    info = {"source": source, "before": compact(p.state()), "columns": COLUMNS}
    cursors = {c: c.rpc("myriad.presentation")["lastSequence"] for c in (p, o)}
    for c in (p, o):
        sample(c, start=1)
    if movement == "walk":
        key("right", 15)
        time.sleep(0.07)
    caps = {c: capture(c, n, 2 if slot == "r" else 1) for c in ((o, p) if duo else (p,))} if n else {}
    if slot == "basic":
        scene.native(
            p,
            kind="mouse",
            button=1 if info["before"]["character"] in ("yunsheng", "xuanchen", "hanze", "qingluo") else 0,
            holdTicks=20 if info["before"]["character"] == "luoxia" else 3,
        )
    else:
        key("myriad.skill_" + slot, 3)
    time.sleep(0.14)
    if p.state()["placementType"]:
        scene.native(p, kind="mouse", button=0)
    time.sleep(wait)
    for c in (p, o):
        data = c.rpc("myriad.presentation")
        info[c.role] = {
            "rows": sample(c),
            "events": [
                e for e in data["events"] if e["sequence"] > cursors[c] and e["type"] == "ability_vfx"
            ],
        }
        if c in caps:
            info[c.role]["frames"] = export(c, caps[c], path / c.role)
    info["after"] = compact(p.state())
    (path / "samples.json").write_text(json.dumps(info))
    print(tag, info["after"]["cooldowns"], "meshes", *(len(info[c.role]["rows"]) for c in (p, o)), flush=True)
    if info["after"]["placementType"]:
        scene.native(p, kind="mouse", button=1)
    scene.close(p)


def audit(hero, build, view):
    camera(view)
    setup(hero, build)
    twins = hero == "huzuo"
    if twins and p.state()["twin"]["body"] == 1:
        key("myriad.skill_f")
        time.sleep(0.65)
    for body in ["zuo", "wei"] if twins else [hero]:
        if body == "wei":
            key("myriad.skill_f")
            scene.wait_state(p, lambda s: s.get("twin", {}).get("body") == 1, "Hu Wei", 4)
        for slot in ("basic", "q", "w", "e", "r"):
            if body == "wei" and slot == "r":
                continue
            pose(2.35 if body == "wei" else 3.2, 12)
            name = f"{body}-{build}-{view.lower()}-{slot}"
            trial(
                name,
                slot,
                n=(16 if slot == "r" else 10) if twins or hero == "yinzhe" else 7,
                duo=twins,
                wait=1.72 if slot == "r" else 0.82,
            )
            if twins and slot == "q" and body == "zuo":
                trial(name + "-pull", "q", duo=True)


def motion_pairs():
    """Compare the same rank and state. Relearn Q to reset each cooldown, stance and recast."""
    camera("THIRD_PERSON_BACK")
    for c in (p, o):
        sample(c, fps=60)
    for hero in ROSTER:
        skill = next(k for k, v in SKILLS.items() if v["role"] == hero and v["index"] == 2)
        for motion in ("still", "walk"):
            scene.prepare(p, hero, [skill], command, dev["click_lobby_action"])
            pose(3.0, 10)
            before = p.state()
            assert before["level"] == 20 and before["skills"][skill] == 1
            trial(f"{hero}-q-{motion}", "q", n=9, movement=motion, wait=1.08)
        if hero == "luoxia":
            scene.prepare(p, hero, [], command, dev["click_lobby_action"])
            camera("FIRST_PERSON")
            pose(6, 6)
            trial("luoxia-draw", "basic", n=25, wait=1.6)
            camera("THIRD_PERSON_BACK")


def measure(rows, hero):
    """Phase advances in game ticks. Calculate from actual extraction timestamps on this client."""
    signature = (9, 3, 5) if hero == "yunsheng" else (2, 7, 7)
    trace = [r for r in rows if tuple(r[5:8]) == signature]
    if len(trace) < 2 or trace[-1][0] <= trace[0][0]:
        return None
    ms = trace[-1][0] - trace[0][0]
    phase = [r[2] + r[10] for r in trace]
    errors = [t * 50 - r[0] for t, r in zip(phase, trace, strict=True)]
    return {
        "sampleCount": len(trace),
        "medianFps": statistics.median(r[15] for r in trace),
        "elapsedMs": ms,
        "ticksPerSecond": (phase[-1] - phase[0]) * 1000 / ms,
        "maxStepErrorMs": max(abs(b - a) for a, b in itertools.pairwise(errors)),
    }


def timing_run(hero, fps, view, motion, slot):
    # Request one fresh skill build so that heat, contract source, cooldown and shield are comparable.
    skill = "g1_fenjue_ub" if hero == "fenjue" else "g2_yunsheng_n2"
    scene.prepare(p, hero, [skill], command, dev["click_lobby_action"])
    pose(5.25, 8)
    before = compact(p.state())
    assert before["level"] == 20 and before["skills"][skill] == 1
    assert before["camera"] == view and before["cooldowns"]["qwer".index(slot)] == 0
    for c in (p, o):
        c.ensure_active()
    scene.native(p, kind="look", dx=0, dy=0)
    if motion in ("speed", "slowness"):
        command("effect give MyriadPilot minecraft:" + motion + " 4 1 true")
    try:
        # Movement starts just after acquisition, so even a sprint cannot change the target.
        tag = f"{hero}-{fps}-{view.lower()}-{motion}"
        path = out / tag
        path.mkdir(parents=True, exist_ok=True)
        info = {"source": source, "before": before, "columns": COLUMNS, "motion": motion, "cap": fps}
        cursors = {c: c.rpc("myriad.presentation")["lastSequence"] for c in (p, o)}
        for c in (p, o):
            sample(c, start=1)
        key("myriad.skill_" + slot)
        scene.wait_state(p, lambda state: state["cooldowns"]["qwer".index(slot)] > 0, "confirm activation", 2)
        if motion == "sprint":
            key("sprint", 20)
            key("forward", 18)
        elif motion == "turn":
            for _ in range(6):
                scene.native(p, kind="look", dx=14, dy=0)
                time.sleep(0.08)
        elif motion != "still":
            key("right", 18)
        time.sleep(1.36 if motion == "turn" else 1.97)
        for c in (p, o):
            data = c.rpc("myriad.presentation")
            info[c.role] = {
                "rows": sample(c),
                "events": [
                    e for e in data["events"] if e["sequence"] > cursors[c] and e["type"] == "ability_vfx"
                ],
            }
        info["after"] = compact(p.state())
        for role in ("pilot", "observer"):
            info[role]["phase"] = measure(info[role]["rows"], hero)
        (path / "samples.json").write_text(json.dumps(info))
        print(
            tag,
            *(len(info[c.role]["rows"]) for c in (p, o)),
            info["after"]["fps"],
            *(round(info["after"][k], 2) for k in ("x", "z", "yaw")),
            flush=True,
        )
    finally:
        if motion in ("speed", "slowness"):
            command("effect clear MyriadPilot minecraft:" + motion)


def ground_timing(hero, view, motion, fps):
    """Separate the private aiming loop from the committed R-A and field lifetime."""
    skill = "g1_fenjue_ua" if hero == "fenjue" else f"g2_{hero}_ua"
    scene.prepare(p, hero, [skill], command, dev["click_lobby_action"])
    camera(view)
    pose(11, 19)
    scene.native(p, kind="look", dx=0, dy=0)
    path = out / f"{hero}-ground-{view.lower()}-{motion}-{fps}"
    path.mkdir()
    report = dict(source=source, columns=COLUMNS, cap=fps, before=compact(p.state()))
    clients = (p, o)
    for client in clients:
        sample(client, fps=fps, start=1)
    key("myriad.skill_r")
    scene.wait_state(p, lambda s: s["placementType"] == 106, "R-A aiming")
    time.sleep(1.2)
    for client in clients:
        report[client.role] = {"aim": sample(client, start=1)}
    scene.native(p, kind="mouse", button=0)
    scene.wait_state(p, lambda s: s["cooldowns"][3] > 0, "R-A confirmed")
    if hero == "fenjue":
        time.sleep(1.05)  # 18-tick leap. Select the field by kind and life, not elapsed wall time.
    captures = {c: capture(c, 30, 2) for c in clients}
    time.sleep(.18)
    if motion == "turn":
        for _ in range(8):
            scene.native(p, kind="look", dx=40, dy=0)
            time.sleep(.12)
    elif motion in ("walk", "sprint"):
        for _ in range(2):
            key("forward" if motion == "sprint" else "right", 19)
            if motion == "sprint":
                key("sprint", 18)
            scene.wait_state(p, lambda s: not s["heldInputs"], "movement key released", 3)
    for c in clients:
        report[c.role]["frames"] = export(c, captures[c], path / c.role)
    for c in clients:
        report[c.role]["rows"] = sample(c)
    (path / "samples.json").write_text(json.dumps(report))
    if hero == "fenjue":
        for c in clients:
            rows = [r for r in report[c.role]["rows"] if r[5:8] == [2, 6, 2] and r[3] == 80]
            assert len(rows) >= 2 and len({r[2] for r in rows}) == 1, "Missing or restarted fire field"
            assert all(int(r[13]*4) + int(r[14]*2)*4 == int((r[2]+r[10])//2)%8 for r in rows)
    print(path.name, flush=True)


def ground_timings():
    try:
        for view, motion, fps in (("FIRST_PERSON", "still", 30), ("FIRST_PERSON", "walk", 30),
                                  ("THIRD_PERSON_BACK", "sprint", 60), ("THIRD_PERSON_BACK", "turn", 60)):
            ground_timing("fenjue", view, motion, fps)
        for hero in ("hanze", "yunsheng"):
            ground_timing(hero, "FIRST_PERSON", "still", 60)
    finally:
        for c in (p, o):
            c.release_inputs()
            sample(c, fps=60)


def timings(hero):
    for fps in (30, 60):
        for c in (p, o):
            sample(c, fps=fps)
        for view in ("FIRST_PERSON", "THIRD_PERSON_BACK"):
            camera(view)
            for motion in ("still", "walk", "sprint", "turn", "speed", "slowness"):
                timing_run(hero, fps, view, motion, "r" if hero == "fenjue" else "w")


def connect(folder):
    global dev, p, o, command, out, source
    dev = runpy.run_path(str(Path(__file__).with_name("dev-session.py")))
    state = dev["load_state"]()
    if state.get("mode") != "duo":
        raise SystemExit("Start the synthetic duo fixture first")
    p, o = [dev["BridgeClient"](role) for role in ("pilot", "observer")]
    for c in (p, o):
        c.ensure_active()
        s = c.state()
        assert s["freeCursor"] and not s["relativeMouse"] and not s["paused"]
        print(c.role, compact(s), flush=True)
    command = dev["RconClient"]("127.0.0.1", state["rconPort"], state["rconPassword"]).command
    if Path(folder).name != folder or folder in ("", ".", ".."):
        raise ValueError("Supply a run name, not a path")
    out = ROOT / "outputs" / "vfx533" / folder
    source = subprocess.check_output(["git", "rev-parse", "HEAD"], cwd=ROOT, text=True).strip()


def exercise(report, name, sector, scale=3, cancel=None, walk=False):
    sample(p, scale=scale)
    time.sleep(0.22)
    # Minecraft ignores the first mouse move after a GUI resize.
    scene.native(p, kind="look", dx=0, dy=0)
    prev = compact(p.state())
    if walk:
        key("right", 18)
    key("myriad.skill_f", 20)
    time.sleep(0.44)
    if sector != -1:
        a = 2 * math.pi * sector / 5
        distance = scale * 66
        scene.native(p, kind="look", dx=math.sin(a) * distance, dy=-math.cos(a) * distance)
    time.sleep(0.08)
    mid = compact(p.state())
    cap = capture(p, 1, 1)
    time.sleep(0.09)
    if cancel == "esc":
        key("keyboard.escape")
    elif cancel == "right":
        scene.native(p, kind="mouse", button=1)
    elif cancel == "center":
        scene.native(p, kind="look", dx=-math.sin(a) * distance, dy=math.cos(a) * distance)
    export(p, cap, out / name)
    time.sleep(0.59)
    after = compact(p.state())
    report.append({"name": name, "before": prev, "mid": mid, "after": after})
    print(
        name,
        prev.get("twin", {}).get("mode"),
        mid.get("wheelOpen"),
        mid.get("wheelKey"),
        mid.get("twin", {}).get("orderMask"),
        after.get("twin", {}).get("mode"),
        after["screen"],
        after.get("heldInputs"),
        round(after["x"] - prev["x"], 2),
        round(after["yaw"] - prev["yaw"], 2),
        flush=True,
    )
    expected = {"stay": 1, "follow": 0, "stop": 1, "retreat": 3, "go": 2, "follow_again": 0, "wei": 0}
    assert mid.get("wheelOpen") and after["screen"] == "none" and not after["heldInputs"], name
    assert after["twin"]["mode"] == expected.get(name, prev["twin"]["mode"]), name
    assert after["twin"]["body"] == prev["twin"]["body"] and not after["wheelOpen"]
    assert abs(after["yaw"] - prev["yaw"]) < 0.1
    if walk:
        assert abs(after["x"] - prev["x"]) > 0.5


def controls():
    report = []
    try:
        sample(p, scale=3, fps=60)
        camera("FIRST_PERSON")
        setup("huzuo", 0)
        exercise(report, "stay", 4, 2, walk=True)
        exercise(report, "follow", 0, 3)
        exercise(report, "center", -1, 4)
        exercise(report, "esc", 4, 3, "esc")
        exercise(report, "right", 4, 3, "right")
        exercise(report, "recenter", 4, 3, "center")
        pose(3, -65)
        exercise(report, "invalid", 1, 3)
        assert report[-1]["mid"]["wheelKey"] == 11
        pose()
        exercise(report, "go", 1, 3)
        exercise(report, "stop", 3, 3)
        exercise(report, "retreat", 2, 3)
        pose()
        exercise(report, "follow_again", 0, 3)
        time.sleep(0.8)
        pre = compact(p.state())
        key("myriad.skill_f", 2)
        time.sleep(0.65)
        post = compact(p.state())
        print("tap", pre["twin"]["body"], post["twin"]["body"], post["heldInputs"], flush=True)
        assert pre["twin"]["body"] != post["twin"]["body"] and not post["heldInputs"]
        report.append({"name": "tap", "before": pre, "after": post})
        exercise(report, "wei", 0, 3)
    finally:
        p.release_inputs()
        sample(p, scale=3)
        (out / "controls.json").write_text(json.dumps(report, ensure_ascii=False, indent=2))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("run", help="New directory under outputs/vfx533")
    parser.add_argument(
        "jobs", nargs="+", choices=ROSTER + ["all", "wheel", "pairs", "time-yunsheng", "time-fenjue", "time-ground"]
    )
    args = parser.parse_args()
    connect(args.run)
    out.mkdir(parents=True, exist_ok=False)
    try:
        scene.prepare(o, "shuo", [], command, dev["click_lobby_action"])
        for hero in args.jobs:
            if hero == "wheel":
                controls()
            elif hero == "pairs":
                motion_pairs()
            elif hero == "time-ground":
                ground_timings()
            elif hero.startswith("time-"):
                timings(hero[5:])
            else:
                for role in ROSTER if hero == "all" else [hero]:
                    views = (
                        ["FIRST_PERSON", "THIRD_PERSON_BACK"]
                        if role in ("huzuo", "yinzhe")
                        else ["THIRD_PERSON_BACK"]
                    )
                    for view in views:
                        for build in range(2):
                            audit(role, build, view)
    finally:
        for c in (p, o):
            c.release_inputs()


if __name__ == "__main__":
    main()
