"""Point-contact, first-generation walking times for the Banks design. No matches."""

import argparse
import json
from hashlib import sha256
from itertools import pairwise, product
from math import dist, isclose
from pathlib import Path

from access import geometry
from audit import csvfile

ROOT = Path(__file__).parent
RULES = json.loads((ROOT / "banks_rules.json").read_bytes())
BOARD, FIELD = geometry(RULES["geometry"])
LANE, GATES = RULES["lane"], RULES["gates"]
TYPES = RULES["ordinary"] | {
    "north": GATES,
    "south": GATES,
    "crab": RULES["crab"],
    "juvenile": RULES["juvenile"],
}
SPEEDS, DPS = (4.2, 5.4), (45, 60, 90)


def next_wave(t):
    """The boost applies to the first wave strictly after the finishing hit."""
    first, period = LANE["first"], LANE["interval"]
    return first + period * max(0, 1 + (t - first) // period)


def nearest(node):
    return min(BOARD.lane, key=BOARD.cost[node].__getitem__)


def trips(side):
    def index(x, z):
        return BOARD.nodes.index((x if side else -x, z))

    camps = {
        k: [index(*p) for p in spec["east"]] for k, spec in RULES["ordinary"].items()
    }
    expected = {(c["node"], c["kind"]) for c in FIELD["camps"]}
    if any((i, k) not in expected for k, ns in camps.items() for i in ns):
        raise ValueError("ordinary camp outside the selected layout")
    camps.update(
        north=[FIELD["sites"][0]],
        south=[FIELD["sites"][1]],
        crab=[FIELD["crab"]],
        juvenile=[FIELD["crab"]],
    )
    for name, nodes in camps.items():
        yield name, [(name, n) for n in nodes]
    for n, suffix in zip(camps["hare"], ("tower", "river"), strict=True):
        yield "hare_" + suffix, [("hare", n)]
    chain = [(k, n) for k in ("scout", "hare") for n in camps[k]]
    for count in (2, 3, 4):
        yield f"opening{count}", chain[:count]


def origins(side, name, targets):
    if name.startswith("opening"):
        yield "fountain", FIELD["bases"][side], 0
        return
    first = TYPES[targets[0][0]]["first"]
    flank = FIELD["flank"][side]
    close = min(BOARD.lane, key=lambda i: min(BOARD.cost[i][n] for _, n in targets))
    yield "nearest", close, first
    yield "flank", flank, first
    yield "middle", FIELD["middle"], first
    if name in ("north", "south", "crab", "juvenile"):
        yield "notice", flank, first - TYPES[name]["publicCountdown"]


def journey(side, name, targets, origin, speed, dps):
    label, start, t = origin
    # Fountain starts follow the south path. Other trips enter the nearer end first.
    if label != "fountain":
        targets = sorted(targets, key=lambda item: BOARD.cost[start][item[1]])
    here, wait, fight, elapsed = start, 0, 0, 0
    for kind, node in targets:
        elapsed += BOARD.cost[here][node] / speed
        delay = max(0, TYPES[kind]["first"] - t - elapsed)
        duration = TYPES[kind]["hp"] / dps
        elapsed += delay + duration
        wait += delay
        fight += duration
        here = node
    cost = BOARD.cost[here]
    finish, exit_node = t + elapsed, nearest(here)
    back, leave = cost[start] / speed, cost[exit_node] / speed
    direct = BOARD.cost[start][exit_node] / speed
    deadline = next_wave(GATES["first"])
    period = LANE["interval"]
    return {
        "side": side,
        "target": name,
        "origin": label,
        "speed": speed,
        "dps": dps,
        "startX": BOARD.nodes[start][0],
        "exitX": BOARD.nodes[exit_node][0],
        "start": t,
        "outBlocks": BOARD.cost[start][targets[0][1]],
        "betweenBlocks": sum(BOARD.cost[i][j] for (_, i), (_, j) in pairwise(targets)),
        "wait": wait,
        "fight": fight,
        "killAt": finish,
        "backSeconds": back,
        "backAt": finish + back,
        f"spare{period}": period - elapsed - back if label != "fountain" else None,
        "exitSeconds": leave,
        "exitAt": finish + leave,
        "directToExit": direct,
        "detourToExit": elapsed + leave - direct,
        "flankAt": finish + cost[FIELD["flank"][side]] / speed,
        "midAt": finish + cost[FIELD["middle"]] / speed,
        "buffWave": next_wave(finish) if name == "south" else None,
        f"untilWave{deadline}": deadline - finish if name == "south" else None,
        "gold": sum(TYPES[k]["gold"] for k, _ in targets),
        "xp": sum(TYPES[k]["xp"] for k, _ in targets),
    }


def rows(side):
    for name, targets in trips(side):
        for params in product(origins(side, name, targets), SPEEDS, DPS):
            yield journey(side, name, targets, *params)


def aid(side):
    tower = FIELD["tower"][side]
    # The next lane node toward home supplies a concrete retreat endpoint.
    rear = BOARD.routes[tower][FIELD["bases"][side]][1][0]
    north, south = FIELD["sites"]
    for name, a, b in (
        ("tower_north", tower, north),
        ("tower_south", tower, south),
        ("south_rear", south, rear),
    ):
        length, rest = BOARD.routes[a][b]
        points = [BOARD.nodes[n] for n in (a, *rest)]
        yield {
            "side": side,
            "route": name,
            "points": points,
            "directBlocks": dist(points[0], points[-1]),
            "blocks": length,
            **{f"secondsAt{speed}": length / speed for speed in SPEEDS},
        }


def mirrored(make_rows):
    west, east = list(make_rows(0)), list(make_rows(1))
    for a, b in zip(west, east, strict=True):
        expected = dict(b, side=0)
        for k in ("startX", "exitX"):
            if k in b:
                expected[k] = -b[k]
        if "points" in b:
            expected["points"] = [(-x, z) for x, z in b["points"]]
        for k, v in a.items():
            if v == expected[k] or isinstance(v, float) and isclose(v, expected[k]):
                continue
            raise ValueError(f"mirror mismatch in {k}: {a}, {b}")
    return west + east


def export(out):
    journeys, support = mirrored(rows), mirrored(aid)
    out.mkdir(exist_ok=True, parents=True)
    csvfile(out / "trips.csv", journeys)
    csvfile(out / "aid.csv", support)

    def hashes(base, files):
        return {name: sha256((base / name).read_bytes()).hexdigest() for name in files}

    plan = {
        "sources": hashes(
            ROOT,
            (
                "banks_trips.py",
                "banks_rules.json",
                "access.py",
                "terrain.py",
                "relay.py",
                "placement.py",
                "calibrated.py",
                "timed_camps.py",
                "audit.py",
            ),
        ),
        "geometry": sha256(json.dumps(FIELD, sort_keys=True).encode()).hexdigest(),
        "outputs": hashes(out, ("trips.csv", "aid.csv")),
        "roads": "First trips use the initial roads. The tower and crab distances in this sheet are unchanged by either pass.",
        "tripPairs": len(journeys) // 2,
        "aidPairs": len(support) // 2,
        "speeds": SPEEDS,
        "effectiveDps": DPS,
        "window": LANE["interval"],
        "assumptions": "First spawn, continuous solo damage at node, uncontested last hits, no catch-up or combat delays.",
    }
    (out / "trips-plan.json").write_text(json.dumps(plan, indent=2) + "\n")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("output", type=Path)
    export(parser.parse_args().output)
