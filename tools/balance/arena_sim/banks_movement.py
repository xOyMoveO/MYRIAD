"""Straight flat travel with forward input held. No client, server or AI execution."""

import argparse
import json
from hashlib import sha256
from math import hypot, isfinite
from pathlib import Path
from typing import NamedTuple

from audit import csvfile

TPS = 20
BASE = 0.10
HASTE = 2.8
AI_SWITCH = 0.1357
MODES = ("walk", "sprint", "jump", "auto")


class Step(NamedTuple):
    tick: int
    blocks: float
    height: float
    launch: bool
    haste: bool


def steps(mode="jump", ms=BASE, departure=False):
    """One full tick per step. Auto approximates the AI speed check on a clear straight."""
    if mode not in MODES or ms <= 0 or not isfinite(ms):
        raise ValueError("invalid movement profile")
    x = y = vx = vy = 0.0
    tick = cooldown = 0
    exit_tick = None
    sprint = mode != "walk"
    while True:
        haste = exit_tick is not None and tick - exit_tick < 100
        speed = ms * (HASTE if haste else 1)
        ground = y == 0
        cooldown = max(0, cooldown - 1)
        pressing = mode == "jump" or (mode == "auto" and speed < AI_SWITCH)
        if not pressing:
            cooldown = 0
        launch = pressing and ground and not cooldown
        if launch:
            cooldown = 10
            vy = 0.42
            vx += 0.2
        # The takeoff tick uses ground acceleration and drag. Touchdown
        # uses air acceleration and drag, with the next launch one tick later.
        accel = speed * (1.3 if sprint else 1) if ground else 0.026
        vx += 0.98 * accel
        x += vx
        y = max(0.0, y + vy)
        vx *= 0.91 * (0.6 if ground else 1)
        vy = (vy - 0.08) * 0.98 if y else 0.0
        tick += 1
        if departure and exit_tick is None and hypot(x, y) > 10:
            exit_tick = tick
        yield Step(tick, x, y, launch, haste)


def arrival_ticks(blocks, mode="jump", ms=BASE, departure=False, require_landing=False):
    """First crossing, optionally delayed to touchdown. Overshoot is possible."""
    if not isfinite(blocks) or blocks < 0:
        raise ValueError("distance must be finite and nonnegative")
    if not blocks:
        return 0
    for step in steps(mode, ms, departure):
        if step.blocks >= blocks and (not require_landing or not step.height):
            return step.tick


def travel_time(blocks, mode="jump", ms=BASE, departure=False, require_landing=False):
    return arrival_ticks(blocks, mode, ms, departure, require_landing) / TPS


def steady_speed(mode="jump", ms=BASE):
    """Mean blocks per second over one settled twelve-tick cycle."""
    path = steps(mode, ms)
    for _ in range(480):
        start = next(path)
    for _ in range(12):
        end = next(path)
    return (end.blocks - start.blocks) * TPS / 12


JUMP_SPEED = steady_speed()


def crossover():
    # On this surface both steady speeds are affine in the movement attribute.
    def gap(ms):
        return steady_speed("jump", ms) - steady_speed("sprint", ms)

    return 0.10 + 0.05 * gap(0.10) / (gap(0.10) - gap(0.15))


def profiles():
    for label, speed in (
        ("base", BASE),
        ("one_point_before_6m", BASE + 0.0025),
        ("one_point_from_6m", BASE + 0.005),
        ("lightfoot_rank4", BASE + 0.003),
        ("lightfoot_rank8", BASE + 0.005),
        ("test_fixture", 0.12),
        ("below", 0.135),
        ("navigation_switch", AI_SWITCH),
        ("above", 0.136),
        ("haste_while_active", BASE * HASTE),
    ):
        for mode in MODES:
            path = steps(mode, speed)
            samples = [next(path) for _ in range(96)]
            yield {
                "case": label,
                "attribute": speed,
                "mode": mode,
                "steady": steady_speed(mode, speed),
                "first12": samples[11].blocks * TPS / 12,
                "first96": samples[95].blocks * TPS / 96,
                "distance96": samples[95].blocks,
                "jumps96": sum(s.launch for s in samples),
            }


ROOT = Path(__file__).resolve().parents[3]
CLIENT_SHA256 = "4508d006323f24fa02876310c192d739af56516eb259000ac50f0909a68c9a2d"


def sources():
    # Leave the vanilla JAR out of the export. These are the local inputs
    # to the derivation, including the existing server-side regression.
    java = "src/main/java/com/myriad/"
    for name in (
        "character/FirstGroupSkills",
        "character/FirstGroupGrowth",
        "character/AttributeSpecializations",
        "character/CharacterType",
        "player/LevelSystem",
        "player/PlayerTickSystem",
        "game/BaseRules",
        "combat/DamageEventSystem",
        "game/ai/AiMotionController",
        "game/ai/engine/AiNavigator",
    ):
        yield java + name + ".java"
    yield "src/gametest/java/com/myriad/game/match/AiFairVisionAndMicroChecks.java"
    yield "tools/balance/arena_sim/banks_movement.py"
    yield "tools/balance/arena_sim/audit.py"


def export(out, client=None):
    if client is not None and sha256(client.read_bytes()).hexdigest() != CLIENT_SHA256:
        raise ValueError("unexpected Minecraft 26.3 client JAR")
    out.mkdir(exist_ok=True, parents=True)
    csvfile(out / "movement.csv", profiles())
    plan = {
        "scope": "Straight, unobstructed, dry, default-friction blocks at 20 TPS. Forward only. No items, other effects or combat. Decimal coefficients, not a frame capture.",
        "minecraft": "26.3",
        "clientSha256": CLIENT_SHA256,
        "verifiedLocalJar": client is not None,
        "referenceLines": {
            "KeyboardInput.tick": "24-37",
            "LocalPlayer.applyInput, modifyInput, modifyInputSpeedForSquareMovement": "719-731,743-770",
            "Player.getSpeed, getFlyingSpeed": "1501,2042-2045",
            "LivingEntity.setSprinting, jumpFromGround, travelInAir": "2348-2355,2426-2443,2514-2542",
            "LivingEntity.handleRelativeFrictionAndCalculateMovement, getFrictionInfluencedSpeed, aiStep": "2761-2770,2806-2814,3141-3272",
            "Entity.moveRelative, getInputVector": "1951-1967",
            "Attributes static defaults": "14-53",
            "BlockBehaviour.Properties default surface": "433-482",
        },
        "sources": {
            name: sha256((ROOT / name).read_bytes()).hexdigest() for name in sources()
        },
        "movementCsvSha256": sha256((out / "movement.csv").read_bytes()).hexdigest(),
        "speedUnit": "blocks per second",
        "crossing": "First full tick crossing the requested distance, with optional landing. Turning and stopping excluded.",
        "baseAttribute": BASE,
        "steadyJump": JUMP_SPEED,
        "steadySprint": steady_speed("sprint"),
        "physicalCrossover": crossover(),
        "aiThreshold": AI_SWITCH,
        "auto": "Only the AI's speed threshold, assuming all other jump conditions remain satisfied.",
        "departure": "Trigger on first exit beyond radius 10 from the respawn point. Multiply by 2.8 for 100 ticks starting next step. Actual combat cancels the effect. The CSV uses fixed attribute profiles.",
    }
    (out / "movement-plan.json").write_text(json.dumps(plan, indent=2) + "\n")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("output", type=Path)
    parser.add_argument(
        "--client",
        type=Path,
        help="Optional local MC 26.3 client JAR to verify against the inspected binary",
    )
    args = parser.parse_args()
    export(args.output, args.client)
