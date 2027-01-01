"""Native controls for the two-player training fixture. No direct skill execution."""
import json
import time
from pathlib import Path

GROUND = "myriad:training_ground"
SKILLS = Path(__file__).resolve().parents[2] / "src/main/resources/data/myriad/role_rework"
SLOTS = {"n1": "q", "n2": "w", "ma": "e", "mb": "e", "ua": "r", "ub": "r"}


def definition(skill):
    role = skill.split("_", 1)[0]
    if not role.isidentifier():
        raise ValueError("Invalid skill prefix")
    file = {"g1": "first_group.json", "g2": "second_group.json"}.get(role, f"{role}.json")
    source = json.loads((SKILLS / file).read_text(encoding="utf-8"))
    return next(item for item in source["skills"] if item["id"] == skill)


class LockedUltimate(ValueError):
    pass


def ready(state, skill):
    spec = definition(skill)
    if spec["index"] < 2:
        raise ValueError("A passive cannot be cast")
    slot = "qweerr"[spec["index"] - 2]
    if state["character"] != spec["role"] or state["dimension"] != GROUND or not state["lobby"]["sparring"]:
        raise ValueError("Wrong character, training world or sparring state")
    if state["screen"] != "none" or state["heldInputs"] or state["placementType"]:
        raise ValueError("UI, input or placement still active")
    if slot == "r" and state["level"] < 4:
        raise LockedUltimate(f"{skill}: ultimate locked at level {state['level']}")
    if not state["skills"].get(skill):
        raise ValueError(f"{skill}: not learned")
    if state["noMana"] or state["noCooldown"]:
        raise ValueError("Turn off free mana and no-cooldown training options")
    if state["mana"] < spec["mana"]:
        raise ValueError(f"{skill}: insufficient mana {state['mana']} < {spec['mana']}")
    if state["cooldowns"]["qwer".index(slot)]:
        raise ValueError(f"{skill}: cooldown active")
    return slot


def wait_state(client, predicate, description, timeout=6):
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        st = client.state()
        if predicate(st):
            return st
        time.sleep(.1)
    raise RuntimeError(f"{client.role}: {description} (screen={st['screen']}, level={st.get('level')}, skills={st.get('skills')})")


def native(client, **params):
    client.ensure_active()
    return client.rpc("myriad.input", params)


def key(client, name):
    return native(client, kind="key", key="key." + name)


def click(client, x, y):
    native(client, kind="mouse", button=0, x=x, y=y)
    time.sleep(.18)


def close(client):
    for _ in range(3):
        if client.state()["screen"] == "none":
            return
        key(client, "keyboard.escape")
        time.sleep(.2)
    wait_state(client, lambda s: s["screen"] == "none", "close UI")


def button_center(state, *keys):
    """Use actual laid-out native widget bounds, including the user's current GUI scale."""
    for key in keys:
        for button in state.get("uiButtons", ()):
            if button["key"] == key and button["active"]:
                return button["x"], button["y"]
    return None


def click_widget(client, *keys):
    state = wait_state(client, lambda s: button_center(s, *keys), "enabled " + "/".join(keys))
    click(client, *button_center(state, *keys))


def ready_room(pilot, observer, lobby):
    """Create a 1+1 lane room, using native widgets and waiting for authoritative receipts."""
    for client in (pilot, observer):
        lobby(client)
    click_widget(pilot, "room.myriad.create")
    wait_state(pilot, lambda s: s["screen"] == "RoomScreen", "open room")
    if button_center(pilot.state(), "room.myriad.participate"):
        click_widget(pilot, "room.myriad.participate")
    wait_state(pilot, lambda s: (s.get("room") or {}).get("host"), "host receipt")
    click_widget(pilot, "room.myriad.size")
    click_widget(pilot, "room.myriad.perSide")
    click_widget(pilot, "room.myriad.confirm")
    wait_state(observer, lambda s: len(s["room"]["seats"]) == 2, "one seat per side")
    click_widget(observer, "room.myriad.join")
    click_widget(observer, "room.myriad.quick")
    click_widget(observer, "room.myriad.ready")
    wait_state(pilot, lambda s: button_center(s, "room.myriad.start"), "ready receipt")


def train(client, lobby_action, level):
    lobby_action(client, 2)  # Select the training widget on the lobby rail.
    current = wait_state(client, lambda s: s["screen"] in ("TrainingConsole", "TrainScreen"), "admitted to training")
    if current["screen"] == "TrainingConsole":
        click_widget(client, "myriad.lab.more")
    st = wait_state(client, lambda s: s["screen"] == "TrainScreen", "open training controls")
    # TrainLayout: 24px rows at 28px intervals, independent of GUI scale.
    w, h = st["guiWidth"], st["guiHeight"]
    if w < 380 or h < 240:
        raise ValueError(f"Training UI too small: {w}x{h}")
    width, height = min(416, w - 24), min(352, h - 20)
    right = (w - width) // 2 + width - 21
    y = (h - height) // 2 + 58
    if st["level"] != level:
        click(client, right - 88, y + 28)  # toggles between levels 1 and 20
        click(client, right - 16, y + 28)
    wait_state(client, lambda s: s["level"] == level, f"apply level {level}")
    click_widget(client, "screen.myriad.train.reset")
    if client.state()["screen"] == "Review":
        click_widget(client, "myriad.lab.reset_skills")
        wait_state(client, lambda s: s["screen"] == "TrainScreen", "confirm skill reset")
    for row in (3, 4):  # refresh, heal
        click(client, right - 68, y + row * 28)
    # Scroll just far enough to expose mana (12) through sparring (15).
    native(client, kind="scroll", x=w // 2, y=h // 2, amount=-12)
    time.sleep(.2)
    # Read back the visible controls after the reset dialog has closed.
    sparring = "screen.myriad.train.sparring"
    if not button_center(client.state(), sparring):
        native(client, kind="scroll", x=w // 2, y=h // 2, amount=-12)
    visible = wait_state(client, lambda s: button_center(s, sparring), "show sparring control")
    if not visible["lobby"]["sparring"]:
        click_widget(client, sparring)
    mana = button_center(visible, "screen.myriad.train.execute")
    if mana:
        click(client, *mana)
    wait_state(client, lambda s: s["lobby"]["sparring"] and not s["skills"], "enable sparring and reset skills")
    close(client)


def learn(client, skills):
    if not skills:
        return
    key(client, "myriad.info")
    st = wait_state(client, lambda s: s["screen"] == "FirstGroupScreen", "open skills")
    if targets := st.get("nexus"):
        click(client, *targets["skills"])
        for skill in skills:
            old_rank = client.state()["skills"].get(skill, 0)
            click(client, *targets["skill" + str(definition(skill)["index"])])
            click(client, *targets["confirm"])
            if client.state()["screen"] == "HubOrder":
                click_widget(client, "myriad.order.confirm")
            wait_state(client, lambda s: s["skills"].get(skill, 0) > old_rank, f"learn {skill}")
        close(client)
        return
    # Legacy/vanilla fallback. Aim inside the cards, away from their tooltip and +/- boundaries.
    width, height = st["guiWidth"], st["guiHeight"]
    w = min(640, width - 24, max(360, round(width * .86)))
    h = min(440, height - 12)
    top, right = (height - h) // 2 + 57, (width - w) // 2 + w - 14
    row = min(64, max(34, (h - 88) // 4))
    view = w - 36 - max(52, min(64, w // 8))
    for skill in skills:
        index = definition(skill)["index"]
        old_rank = client.state()["skills"].get(skill, 0)
        x = right - 8 - int(view * (.19 if index % 2 else .56))
        y = top + row * (0, 2, 1, 3)[index // 2] + row // 2
        click(client, x, y)
        click(client, right - 50, top + h - 74)
        wait_state(client, lambda s: s["skills"].get(skill, 0) > old_rank, f"learn {skill}")
    close(client)


def prepare(client, hero, skills, command, lobby_action, level=20):
    client.ensure_active()
    close(client)
    name = {"pilot": "MyriadPilot", "observer": "MyriadObserver"}[client.role]
    prefix = f"execute as {name} at @s run "
    if client.state()["dimension"] != GROUND:
        command(prefix + "myriad train enter")
        wait_state(client, lambda s: s.get("dimension") == GROUND and s["screen"] == "none", "enter training", 20)
    if client.state()["character"] != hero:
        command(prefix + "myriad char " + hero)
        wait_state(client, lambda s: s["character"] == hero, "switch to " + hero)
    train(client, lobby_action, level)
    learn(client, skills)


def pose(client, command, z, yaw, pitch):
    name = {"pilot": "MyriadPilot", "observer": "MyriadObserver"}[client.role]
    command(f"execute in {GROUND} run tp {name} 4.5 65 {z:.3f} {yaw} {pitch}")
    wait_state(client, lambda s: abs(s["z"] - z) < .1 and abs(s["x"] - 4.5) < .1
               and abs(s["y"] - 65) < .1 and abs(s["pitch"] - pitch) < .5
               and abs((s["yaw"] - yaw + 180) % 360 - 180) < .5, "verify position and aim")
