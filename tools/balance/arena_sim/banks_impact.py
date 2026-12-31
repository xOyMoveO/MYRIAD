"""Offline meteor counterexamples. Positions are horizontal feet and paths are centrelines."""

import json
import sys
from copy import deepcopy
from hashlib import sha256
from itertools import islice, pairwise, product
from math import ceil, dist, hypot
from pathlib import Path

from audit import csvfile
from banks_movement import JUMP_SPEED, steps, travel_time
from banks_passes import PASSES, geometry
from terrain import along, segment
from wing_options import span

ROOT = Path(__file__).parent
EVENTS = json.loads((ROOT / "banks_starfall.json").read_bytes())
M = EVENTS["meteor"]
TPS = EVENTS["clock"]["ticksPerSecond"]
SLOPE = {"north": [(-40, -17), (40, -17)], "south": [(-39, 17), (39, 17)]}
CANDIDATES = {
    "inner10": M["sites"],
    "near": EVENTS["supply"]["sites"],
    "inner9": {"north": [(-9, -25), (9, -25)], "south": [(-9, 25), (9, 25)]},
    "slope": SLOPE,
}
SPEEDS = (JUMP_SPEED, 4.2, 2.94, 2.1, 1.26)
EPS = 1e-8


def blocked(bank, a, b, elapsed, action="sight"):
    """Only an additional denial. Evaluate original eligibility separately."""
    if action not in ("sight", "lock") or not 0 <= elapsed < M["duration"]:
        return False
    if dist(a, b) <= M["closeRange"] + EPS:
        return False
    r = M["radius"]
    for center in M["sites"][bank]:
        if max(dist(a, center), dist(b, center)) <= r + EPS:
            continue
        if segment(center, a, b) < r - EPS:
            return True
    return False


def ray(bank, side, offset, across=0):
    """Parallel to the existing branch, through the impact centre."""
    x, z = M["sites"][bank][side]
    dx, dz = 15, (9 if bank == "north" else -10)
    length = hypot(dx, dz)
    sign = 1 if side else -1
    return x + sign * (dx * offset - dz * across) / length, z + (
        dz * offset + dx * across
    ) / length


def views():
    for bank, side in product(M["sites"], (0, 1)):
        sign = 1 if side else -1
        wing = 1 if bank == "south" else -1

        def at(d, w=0, bank=bank, side=side):
            return ray(bank, side, d, w)

        near, far = at(-6), at(6)
        x, z = M["sites"][bank][side]
        # Axis-aligned so even the five-decimal CSV retains exact tangency.
        edge = x - sign * M["radius"]
        cases = [
            ("through", "sight", near, far, 1),
            ("shooter", "lock", near, far, 1),
            ("spotter", "sight", at(5), far, 1),
            ("one_in", "lock", near, at(0), 1),
            ("both_in", "lock", at(-3), at(3), 1),
            ("close", "lock", at(3), far, 1),
            ("clear", "lock", at(-5), at(-8.5), 1),
            ("tangent", "sight", (edge, z - wing), (edge, z + 3 * wing), 1),
            ("wall", "sight", (0, 15 * wing), (15 * sign, 21 * wing), 0),
            ("brush", "lock", (17 * sign, 14 * wing), (14 * sign, 19 * wing), 0),
            ("invisible", "lock", at(-3), at(3), 0),
        ]
        cases.extend(
            (kind, kind, near, far, 1)
            for kind in (
                "ally",
                "heal",
                "blind",
                "projectile",
                "channel",
                "tower",
                "camp",
                "minion",
            )
        )
        for case, action, a, b, base in cases:
            deny = blocked(bank, a, b, 0, action)
            yield {
                "bank": bank,
                "side": side,
                "case": case,
                "action": action,
                "ax": a[0],
                "az": a[1],
                "bx": b[0],
                "bz": b[1],
                "distance": dist(a, b),
                "base": base,
                "blocked": int(deny),
                "allowed": int(base and not deny),
            }


def sections(board, sites):
    # Only the optional bypass calculation removes segments. The game always
    # keeps both the original walk and every already opened mountain pass.
    result = {}
    for i, j in board.edges:
        a, b = board.nodes[i], board.nodes[j]
        for p in sites:
            overlap = span(a, b, [(p, M["radius"])])
            if overlap:
                lo, hi = overlap
                if hi - lo > EPS:
                    result[i, j] = lo, hi
                    result[j, i] = dist(a, b) - hi, dist(a, b) - lo
    return result


def routes():
    for roads in ("north", "south", "both"):
        board, spec = geometry(roads)
        for label, bank in product(CANDIDATES, M["sites"]):
            sites = CANDIDATES[label][bank]
            covered = sections(board, sites)
            bypass = deepcopy(board)
            bypass.links = [
                [(j, d) for j, d in row if (i, j) not in covered]
                for i, row in enumerate(board.links)
            ]
            north = bank == "north"
            objectives = {"gate": spec["sites"][0 if north else 1]}
            if north:
                objectives["crab"] = spec["crab"]
            for side, sign in enumerate((-1, 1)):
                starts = {
                    "middle": spec["middle"],
                    "flank": spec["flank"][side],
                    "mouth": board.nodes.index(PASSES[bank][side][0]),
                    "tower": spec["tower"][side],
                    "camp": board.nodes.index(
                        (55 * sign, -30) if north else (53 * sign, 30)
                    ),
                }
                for origin, i in starts.items():
                    alternative = bypass.shortest(i)
                    for target, j in objectives.items():
                        d, path = board.routes[i][j]
                        bypass_length, avoid = alternative[j]
                        passed = 0
                        entry = exit_at = None
                        for a, b in pairwise((i, *path)):
                            if (a, b) in covered:
                                if entry is not None:
                                    raise ValueError("expected at most one crossing")
                                lo, hi = covered[a, b]
                                entry, exit_at = passed + lo, passed + hi
                            passed += dist(board.nodes[a], board.nodes[b])
                        yield {
                            "candidate": label,
                            "bank": bank,
                            "roads": roads,
                            "side": side,
                            "origin": origin,
                            "target": target,
                            "blocks": d,
                            "entryBlocks": entry,
                            "exitBlocks": exit_at,
                            "insideBlocks": exit_at - entry if entry is not None else 0,
                            "bypassBlocks": bypass_length,
                            "extraBlocks": bypass_length - d,
                            "points": json.dumps([board.nodes[n] for n in (i, *path)]),
                            "bypassPoints": json.dumps(
                                [board.nodes[n] for n in (i, *avoid)]
                            ),
                        }


def move(blocks, speed):
    return (
        travel_time(blocks)
        if speed == JUMP_SPEED
        else ceil(TPS * blocks / speed - EPS) / TPS
    )


def arrivals(paths):
    # Reaching a route during an event does not mean entering active smoke.
    for row in paths:
        if (
            row["candidate"],
            row["origin"],
            row["target"],
            row["roads"],
            row["side"],
        ) != ("inner10", "flank", "gate", "both", 1):
            continue
        for speed, cue in product(
            SPEEDS, (-EVENTS["clock"]["notice"], -M["approach"], 0)
        ):
            start = cue + 1.5
            enter, exit_at = (
                start + move(row[k], speed) for k in ("entryBlocks", "exitBlocks")
            )
            yield {
                "bank": row["bank"],
                "speed": speed,
                "cue": cue,
                "depart": start,
                "enter": enter,
                "exit": exit_at,
                "overlap": max(0, min(exit_at, M["duration"]) - max(enter, 0)),
            }


def replies():
    # The pursuer closes nine of twelve blocks. Both endpoints start outside.
    for speed, arrival, reaction in product(SPEEDS, (0, 5), (0.5, 1.5)):
        chase = arrival + reaction + move(12 - M["closeRange"], speed)
        yield {
            "speed": speed,
            "arrival": arrival,
            "reaction": reaction,
            "closeAt": chase,
            "waitUntil": M["duration"],
            "earlier": int(chase < M["duration"]),
            "savedSeconds": max(0, M["duration"] - chase),
        }


def retreats(paths):
    # Leave north toward the east flank. Inspect only the first 16 clear
    # blocks, before the tactical brush. Each tick is a potential new lock.
    route = next(
        r
        for r in paths
        if (r["candidate"], r["bank"], r["roads"], r["side"], r["origin"], r["target"])
        == ("inner10", "north", "both", 1, "flank", "gate")
    )
    jump = [0] + [s.blocks for s in islice(steps(), 8 * TPS)]

    def position(speed, tick):
        t = max(0, tick)
        return jump[t] if speed == JUMP_SPEED else speed * t / TPS

    pairs = [
        (4.2, 0),
        (4.2, 4.2),
        (4.2, JUMP_SPEED),
        (JUMP_SPEED, 4.2),
        (JUMP_SPEED, JUMP_SPEED),
        (2.1, 4.2),
    ]
    for mode, (runner, pursuer), start in product(
        ("points", "bypassPoints"), pairs, (0, 6)
    ):
        source, turn, *_ = reversed(json.loads(route[mode]))
        length = route["blocks" if mode == "points" else "bypassBlocks"]
        eligible = hidden = close = 0
        for k in range(8 * TPS):
            lead = position(runner, k)
            if lead >= 16:
                break
            follow = min(lead, position(pursuer, k - TPS // 2) - 4)
            a = along(source, turn, lead)
            b = along(source, turn, follow) if follow >= 0 else (follow, source[1])
            if dist(a, b) <= 12:
                eligible += 1
                hidden += blocked("north", a, b, start + k / TPS, "lock")
                close += dist(a, b) <= M["closeRange"]
        yield {
            "route": "branch" if mode == "points" else "middle",
            "runner": runner,
            "pursuer": pursuer,
            "start": start,
            "blocks": length,
            "travel": move(length, runner),
            "inRange": eligible / TPS,
            "denied": hidden / TPS,
            "close": close / TPS,
        }


def escapes():
    # Rejected alternative: one 4.5-block impact with half a block of clearance.
    for speed, reaction, held in product(SPEEDS, (0.5, 1.5, 2.5), (0, 2, 5)):
        leave = move(5, speed)
        yield {
            "speed": speed,
            "reaction": reaction,
            "held": held,
            "leave": leave,
            "cross": move(10, speed),
            "margin": M["approach"] - reaction - held - leave,
        }


def run(out):
    out.mkdir(exist_ok=True, parents=True)
    outputs = {}
    paths = list(routes())
    for name, rows in (
        ("routes", lambda: paths),
        ("arrival", lambda: arrivals(paths)),
        ("retreat", lambda: retreats(paths)),
        ("sight", views),
        ("reply", replies),
        ("escape", escapes),
    ):
        path = out / f"impact-{name}.csv"
        csvfile(path, rows())
        outputs[path.name] = sha256(path.read_bytes()).hexdigest()
    plan = {
        "sources": {
            k: sha256((ROOT / k).read_bytes()).hexdigest()
            for k in (
                "banks_starfall.json",
                "banks_impact.py",
                "banks_movement.py",
                "banks_passes.py",
                "banks_rules.json",
                "terrain.py",
                "access.py",
                "audit.py",
                "wing_options.py",
            )
        },
        "outputs": outputs,
        "candidates": CANDIDATES,
        "adopted": "inner10",
        "radius": M["radius"],
        "timing": "Impact at zero, smoke active until 8s exclusive. Arrival follows a 1.5s reaction at the 15s notice, 6s local cue or impact. Overlap measures presence only, not interrupted locks.",
        "routes": "Same start, centreline distance to target. Bypass deliberately avoids both discs, never required. No tower collision, lane width, jumps across terrain or combat.",
        "sight": "Conditional rays. Base is prior eligibility, not a line-of-sight engine. Only enemy hero sight and new locks test smoke. Shared vision cannot supply an individual's lock.",
        "retreat": "Runner leaves (0,-30) toward (17,0). Pursuer starts at (-4,-30) and follows via the gate after 0.5s, or stands still. First 16 clear blocks only. Denied is within 12-block targeting range. Travel estimates the whole path with no penalty for turns. No actual damage or interrupts.",
        "reply": "An otherwise legal lock across the full diameter. Target stands still 12 blocks from pursuer. Reaction after arrival, then approach to 3 blocks or wait. A moving target can escape.",
        "speed": "7.127 nominal jump from rest at base .10, no departure boost. 4.2 constant walk plus synthetic 30%, 50%, 70% slows on walk speed. Times rounded up to ticks.",
        "escape": "Rejected damage case only. From centre move 5 blocks to exit a radius of 4.5 plus 0.5 safety. Delay and immobilisation are consecutive. Margin relative to final on-site warning.",
    }
    (out / "impact-plan.json").write_text(json.dumps(plan, indent=2) + "\n")


if __name__ == "__main__":
    run(Path(sys.argv[1]))
