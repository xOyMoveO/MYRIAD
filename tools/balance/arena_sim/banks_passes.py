"""Public mountain pass timetable and static distances on the Banks graph.

Enumerate the two equally likely draws. Only the announcement reveals which
one occurred. A route row holds the current roads fixed for an entire trip.
"""

import json
import sys
from copy import deepcopy
from pathlib import Path

from access import geometry as initial_geometry
from audit import csvfile

RULES = json.loads(Path(__file__).with_name("banks_rules.json").read_bytes())
CLOCK = RULES["passes"]
DRAW, FIRST = CLOCK["reveal"], CLOCK["open"]
REMINDER, SECOND = CLOCK["secondReveal"], CLOCK["secondOpen"]
STATES = ("closed", "north", "south", "both")

# (lane endpoint, wall centre for drawing, field endpoint). The wall footprint
# narrows the passage but is not a bend or an extra node in the road graph.
PASSES = {
    bank: tuple(((s * 34, 0), (s * 32, z), (s * x, end)) for s in (-1, 1))
    for bank, z, x, end in (("north", -13, 30, -30), ("south", 13, 28, 31))
}


def forecast(t, first=None):
    """Return (roads in service, bank on notice, absolute opening second)."""
    if t < DRAW:
        return "closed", None, None
    if t >= SECOND:
        return "both", None, None
    if first not in PASSES:
        raise ValueError("the announced bank is required after the draw")
    if t < FIRST:
        return "closed", first, FIRST
    if t < REMINDER:
        return first, None, None
    return first, ("south" if first == "north" else "north"), SECOND


def phase(t, first=None):
    return forecast(t, first)[0]


def passages(state):
    """List open passages, west then east within each bank."""
    if state not in STATES:
        raise ValueError(state)
    return [path for bank in PASSES if state in (bank, "both") for path in PASSES[bank]]


def geometry(state):
    # Do not modify access.links' cached network or reuse any previous opening.
    board, spec = deepcopy(initial_geometry(RULES["geometry"]))
    spec["passes"] = state
    for start, _, end in passages(state):
        board.path([start, end])
    if state != "closed":
        board.routes = [board.shortest(i) for i in range(len(board.nodes))]
        board.cost = [[distance for distance, _ in row] for row in board.routes]
    return board, spec


def rows():
    """Point-to-point routes. West and east are two checks, not independent trials."""
    base, spec = geometry("closed")
    for state in STATES:
        board, _ = geometry(state)
        for side, sign in enumerate((-1, 1)):
            origin = {
                "mouth": board.nodes.index(PASSES["north"][side][0]),
                "middle": spec["middle"],
                "flank": spec["flank"][side],
                "tower": spec["tower"][side],
            }
            targets = {
                "north_junction": board.nodes.index(PASSES["north"][side][2]),
                "south_hare": board.nodes.index(PASSES["south"][side][2]),
                "north": spec["sites"][0],
                "south": spec["sites"][1],
                "crab": spec["crab"],
                "jade": board.nodes.index((sign * 55, -30)),
            }
            for start, a in origin.items():
                for target, b in targets.items():
                    blocks, path = board.routes[a][b]
                    saved = base.cost[a][b] - blocks
                    yield {
                        "state": state,
                        "side": side,
                        "origin": start,
                        "target": target,
                        "points": [board.nodes[node] for node in (a, *path)],
                        "closedBlocks": base.cost[a][b],
                        "blocks": blocks,
                        "savedBlocks": saved,
                        "savedSecondsAt4.2": saved / 4.2,
                        "savedSecondsAt5.4": saved / 5.4,
                    }


if __name__ == "__main__":
    out = Path(sys.argv[1])
    out.mkdir(parents=True, exist_ok=True)
    csvfile(out / "passes.csv", rows())
