"""Player-facing geometry checks. No data from simulated choices is used to build the graph."""

import json
import sys
from copy import deepcopy
from functools import lru_cache
from hashlib import sha256
from pathlib import Path

from audit import csvfile
from experiment import PILOT, cases
from relay import build
from replication import ROOT

NAMES = {
    "garden": "八草斜线",
    "fork": "双翼原图",
    "bridge": "南岸直连",
    "sides": "塔侧支路",
    "both": "直连与支路",
}


@lru_cache(maxsize=6)
def links(base, bridge, sides):
    if not bridge and not sides:
        return base
    if base.layout != "fork":
        raise ValueError("fork geometry required")
    b = deepcopy(base)
    if bridge:
        b.path([(0, 0), (0, 31)])
    if sides:
        for s in (-1, 1):
            b.path([(51 * s, 0), (30 * s, -30)])
            b.path([(51 * s, 0), (28 * s, 31)])
            b.path([(17 * s, 0), (15 * s, -21), (0, -30)])
            b.path([(17 * s, 0), (15 * s, 21), (0, 31)])
    b.routes = [b.shortest(i) for i in range(len(b.nodes))]
    b.cost = [[x[0] for x in a] for a in b.routes]
    return b


def equip(game, name):
    if name == "garden":
        if game.board.layout != "garden":
            raise ValueError("garden expected")
    elif name in NAMES:
        game.board = links(
            game.board, name in ("bridge", "both"), name in ("sides", "both")
        )
    else:
        raise ValueError(name)
    return game


def route(b, a, c):
    length, rest = b.routes[a][c]
    return {"from": a, "to": c, "blocks": length, "points": [a, *rest]}


def geometry(name):
    row = next(cases(PILOT, [0], [0]))
    g = equip(build(row, "garden" if name == "garden" else "fork"), name)
    b = g.board
    sites = sorted([g.camps[i].site.node for i in g.gates], key=lambda i: b.nodes[i][1])
    mid = b.nearest(b.length / 2)
    outer = [b.nearest(b.towers[i][0]) for i in (0, 1)]
    inner = [b.nearest(b.towers[i][1]) for i in (0, 1)]
    entries = [b.nearest(b.length / 2 + x) for x in (-18, 18)]
    return b, {
        "id": name,
        "name": NAMES[name],
        "nodes": b.nodes,
        "edges": b.edges,
        "path": b.lane,
        "bases": b.home,
        "middle": mid,
        "tower": outer,
        "inner": inner,
        "flank": entries,
        "sites": sites,
        "crab": b.nodes.index(b.crab),
        "camps": [
            {"node": c.site.node, "kind": c.site.kind}
            for i, c in enumerate(g.camps)
            if i not in g.gates and c.site.kind != "crab"
        ],
    }


def rows():
    for name in NAMES:
        b, f = geometry(name)
        for origin in ("middle", "flank", "tower", "inner", "bases"):
            starts = f[origin] if origin != "middle" else [f[origin]]
            for side, start in enumerate(starts):
                for direction, target in zip(
                    ("north", "south"), f["sites"], strict=True
                ):
                    d = route(b, start, target)["blocks"]
                    # A neutral, deliberately simple walk. Neither sight nor
                    # an ability activation is assumed until an explicit cue.
                    yield {
                        "map": name,
                        "origin": origin,
                        "side": side,
                        "gate": direction,
                        "blocks": d,
                        "arrival": 1.5 + d / 5.4,
                        "margin": 550 / 60 - 1.5 - d / 5.4,
                        "opposite": b.cost[target][
                            f["sites"][int(direction == "north")]
                        ],
                    }


def export(out):
    out.mkdir(exist_ok=False, parents=True)
    csvfile(out / "routes.csv", rows())
    layouts = [geometry(n)[1] for n in NAMES]
    tpl = (ROOT / "access.html").read_text(encoding="utf8")
    (out / "index.html").write_text(
        tpl.replace("__LAYOUTS__", json.dumps(layouts, ensure_ascii=False)),
        encoding="utf8",
    )
    (out / "sources.json").write_text(
        json.dumps(
            {
                k: sha256((ROOT / k).read_bytes()).hexdigest()
                for k in (
                    "access.py",
                    "access.html",
                    "terrain.py",
                    "relay.py",
                    "entrances.py",
                    "placement.py",
                    "calibrated.py",
                )
            },
            indent=2,
        )
    )


if __name__ == "__main__":
    export(Path(sys.argv[1]))
