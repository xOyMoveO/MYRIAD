# /// script
# requires-python = ">=3.11"
# dependencies = ["nbtlib==2.0.4", "numpy>=2", "pillow==13.0.0"]
# ///
"""Generate a new, isolated 3v3 world from the lane graph. No imported terrain."""

import argparse
import json
from collections import defaultdict, deque
from itertools import pairwise
from math import ceil, dist
from pathlib import Path

import nbtlib as nbt
import numpy as np
from build_cherry_frontline import disk, stroke
from cherry_terrain import pack
from duel_terrain import VERSION
from package_cherry_flat import EMPTY, WIDTHS, Terrain
from package_cherry_scaled import ARENA, OVERWORLD
from prepare_ai_map import CONFIGS, bounds, encoded, prepare, region_file

DEFINITION = (
    Path(__file__).resolve().parents[2] / "maps/cherry-rift-frontline/3v3-junction"
)
TEAM = ("guardian", "destruction")
PAD = 81
BASE = (130, 0)
CORE = (112, 5)
TOWERS = [(51, 5), (91, 5)]
MID = [(112, 0), (91, 0), (68, 0), (51, 0), (34, 0), (17, 0), (0, 0)]
NORTH = [(91, 0), (82, -28), (55, -30), (30, -30), (0, -58)]
SOUTH = [(91, 0), (89, 29), (81, 28), (53, 30), (28, 31), (0, 38)]
BUSHES = [(68, -29), (37, -30), (26, -17), (50, 18), (67, 29), (16, 31)]
WIDTH = {"lane": 15, "base": 18, "wing": 10, "pass": 9}
X, Z, W, H = -146, -74, 292, 134


def reflect(p, sign):
    return p[0] * sign, p[1]


def mirror(line):
    return [reflect(p, -1) for p in line] + line[-2::-1]


def routes():
    yield "lane", mirror(MID)
    for sign in (-1, 1):
        yield "base", [reflect(p, sign) for p in (BASE, MID[0])]
        for path in (NORTH, SOUTH):
            yield "wing", [reflect(p, sign) for p in path]
            for link in (
                (MID[3], path[-3]),
                (MID[5], path[-2]),
                (path[-2], (0, path[-2][1]), path[-1]),
            ):
                yield "pass", [reflect(p, sign) for p in link]
    yield "pass", [(0, 0), (0, -30)]


def camps():
    per_team = [
        ("industry_walker", "heavy_walker", NORTH[1]),
        ("garden_jade_beast", "jade_beast", NORTH[2]),
        ("industry_scout_1", "scout_bot", SOUTH[1]),
        ("industry_scout_2", "scout_bot", SOUTH[2]),
        ("garden_hare_1", "frost_hare", SOUTH[3]),
        ("garden_hare_2", "frost_hare", SOUTH[4]),
    ]
    for side, sign in (("west", -1), ("east", 1)):
        for key, kind, p in per_team:
            yield side + "_" + key, kind, reflect(p, sign)
    yield "boss_island_rift_crab", "rift_crab", NORTH[-1]
    yield "junction_spring", "heavy_walker", (0, -30)
    yield "junction_forge", "jade_beast", SOUTH[-1]


def cell(p):
    return {"x": p[0], "y": PAD, "z": p[1]}


def layout():
    lane = {
        "enabledLanes": ["mid"],
        "towerTiers": [1, 3],
        "manualPaths": ["mid"],
        "paths": {
            "mid": [dict(slot=i, **cell(p)) for i, p in enumerate(mirror(MID), 1)]
        },
        "laneCorners": {},
        "towers": [],
        "fountains": [],
        "crystals": [],
    }
    bushes = []
    for name, side, sign in zip(TEAM, ("west", "east"), (-1, 1)):
        for tier, p in zip((1, 3), TOWERS):
            lane["towers"].append(
                dict(
                    faction=name,
                    lane="mid",
                    tier=tier,
                    **cell(reflect(p, sign)),
                    minionPlatformRadius=5.0,
                )
            )
        lane["fountains"].append(dict(faction=name, **cell(reflect(BASE, sign))))
        lane["crystals"].append(
            dict(faction=name, **cell(reflect(CORE, sign)), minionPlatformRadius=7.9)
        )
        for kind, p in zip(
            ("ridge", "ford", "gate", "orchard", "quarry", "watch"), BUSHES, strict=True
        ):
            x, z = reflect(p, sign)
            bushes.append(
                {
                    "id": side + "_" + kind,
                    "x1": x - 2,
                    "y1": 81,
                    "z1": z - 1,
                    "x2": x + 2,
                    "y2": 83,
                    "z2": z + 1,
                }
            )
    corners = [(X, Z), (X + W, Z), (X + W, Z + H), (X, Z + H)]
    return {
        "myriad_lane_layout": lane,
        "myriad_match_tempo": {"profile": "cherry_v3"},
        "myriad_brush_zones": {"brushes": bushes},
        "myriad_monster_spawns": {
            "points": [
                dict(id=k, type="cherry_" + kind, **cell(p)) for k, kind, p in camps()
            ]
        },
        "myriad_minimap": {
            "backdrop": "myriad:minimap/maps/junction_gray",
            "corners": [dict(slot=i, **cell(p)) for i, p in enumerate(corners, 1)],
        },
        "myriad_vein_spawns": {"enabled": False, "attribute": {}, "large": {}},
    }


def write_config(dest):
    (dest / ARENA).mkdir(parents=True, exist_ok=True)
    for name, doc in layout().items():
        (dest / ARENA / (name + ".json")).write_text(
            json.dumps(doc, indent=2, ensure_ascii=False) + "\n", encoding="utf-8"
        )
    (dest / "myriad_arena_selection.json").write_text(
        '{"mode":"3v3"}\n', encoding="utf-8"
    )


def playable():
    roads = {}
    for kind, line in routes():
        for p, d in stroke(line, WIDTH[kind]).items():
            if p not in roads or d < roads[p][1]:
                roads[p] = (kind, d)
    for s in (-1, 1):
        for p in TOWERS + [CORE, BASE]:
            for q, d in disk(reflect(p, s), 10 if p in (BASE, CORE) else 6).items():
                roads[q] = ("platform", d)
    for _, kind, p in camps():
        for q, d in disk(
            p,
            12
            if kind == "rift_crab"
            else 8
            if kind in ("jade_beast", "heavy_walker")
            else 6,
        ).items():
            roads[q] = ("camp", d)
    for q, d in disk((0, 0), 12).items():
        roads[q] = ("centre", d)
    return roads


class Field:
    def __init__(self):
        self.roads = playable()
        self.blocks = {}

    def put(self, x, y, z, name, **props):
        self.blocks[x, y, z] = (name, tuple(sorted(props.items())))

    def box(self):
        for (x, z), (kind, d) in self.roads.items():
            self.put(
                x,
                80,
                z,
                "smooth_stone"
                if kind in ("lane", "platform", "centre")
                else "andesite",
            )
        # Massing only. Give every corridor a full-height sight screen.
        for x, z in self.roads:
            for dx, dz in ((0, 1), (0, -1), (1, 0), (-1, 0)):
                if (x + dx, z + dz) not in self.roads:
                    for y in range(80, 85):
                        self.put(x + dx, y, z + dz, "stone_bricks")

    def grass(self):
        for b in layout()["myriad_brush_zones"]["brushes"]:
            for x in range(b["x1"], b["x2"] + 1):
                for z in range(b["z1"], b["z2"] + 1):
                    assert (x, z) in self.roads
                    self.put(x, 80, z, "moss_block")
                    self.put(x, 81, z, "fern" if (abs(x) + z) % 3 else "short_grass")

    def write(self, dest):
        chunks = defaultdict(lambda: defaultdict(list))
        for (x, y, z), state in self.blocks.items():
            chunks[x // 16, z // 16][y // 16].append(
                ((y % 16 * 16 + z % 16) * 16 + x % 16, state)
            )
        groups = defaultdict(list)
        xs, zs, _ = bounds(layout())
        for cx in xs:
            for cz in zs:
                column = chunks[cx, cz]
                sections = nbt.List[nbt.Compound]()
                for cy in range(-4, 20):
                    palette = {("air", ()): 0}
                    cells = np.zeros(4096, dtype=np.uint16)
                    for index, state in column.get(cy, ()):
                        cells[index] = palette.setdefault(state, len(palette))
                    biome = nbt.Compound(
                        {"palette": nbt.List[nbt.String](["minecraft:plains"])}
                    )
                    sections.append(
                        nbt.Compound(
                            {
                                "Y": nbt.Byte(cy),
                                "block_states": pack(list(palette), cells),
                                "biomes": biome,
                            }
                        )
                    )
                chunk = nbt.File(
                    {
                        "DataVersion": nbt.Int(VERSION),
                        "Status": nbt.String("minecraft:full"),
                        "xPos": nbt.Int(cx),
                        "yPos": nbt.Int(-4),
                        "zPos": nbt.Int(cz),
                        "sections": sections,
                    }
                )
                groups[cx // 32, cz // 32].append(
                    (cz % 32 * 32 + cx % 32, encoded(chunk))
                )
        folder = dest / OVERWORLD / "region"
        folder.mkdir(parents=True, exist_ok=False)
        for (x, z), data in groups.items():
            (folder / f"r.{x}.{z}.mca").write_bytes(region_file(data))


def check_terrain(world):
    for name in (ARENA / f"{stem}.json" for stem in CONFIGS):
        if (world / name).read_bytes() != (DEFINITION / name).read_bytes():
            raise ValueError(f"Configuration mismatch at {name}")
    ground = Terrain(world)
    samples = []
    for a, b in pairwise(mirror(MID)):
        steps = ceil(dist(a, b) * 4)
        for step in range(steps + 1):
            x, z = (u + 0.5 + (v - u) * step / steps for u, v in zip(a, b))
            ground.check_clear("lane", x, PAD, z, 0.76, 3)
            samples.append((x, z))
    for name, kind, (x, z) in camps():
        ground.check_clear(
            name, x + 0.5, PAD, z + 0.5, WIDTHS["cherry_" + kind] / 2 + 0.02, 3
        )
    lane = layout()["myriad_lane_layout"]
    for row in lane["fountains"] + lane["crystals"] + lane["towers"]:
        x, z = row["x"] + 0.5, row["z"] + 0.5
        ground.check_clear("objective", x, PAD, z, 0.49, 3)
        if "minionPlatformRadius" in row:
            target = (x, PAD + 0.78 * (8 if "tier" in row else 5), z)
            if not any(
                dist((a, b), (x, z)) <= row["minionPlatformRadius"] + 1.8
                and ground.sight((a, PAD + 1.33, b), target)
                for a, b in samples
            ):
                raise ValueError(f"No minion attack angle at {row}")
    heights = {}
    for x, z in playable():
        height = next(
            (
                h
                for h in range(PAD + 2, PAD - 1, -1)
                if ground.block(x, h - 1, z) not in EMPTY
            ),
            None,
        )
        if height is None:
            raise ValueError(f"Missing floor at {(x, z)}")
        ground.check_clear("corridor", x + 0.5, height, z + 0.5, 0.4, 2)
        heights[x, z] = height
    if any(heights.get((-x, z)) != h for (x, z), h in heights.items()):
        raise ValueError("Unbalanced paths")
    for row in layout()["myriad_brush_zones"]["brushes"]:
        for x in range(row["x1"], row["x2"] + 1):
            for z in range(row["z1"], row["z2"] + 1):
                if ground.block(x, PAD - 1, z) != "moss_block" or ground.block(
                    x, PAD, z
                ) not in ("fern", "short_grass"):
                    raise ValueError("Brush does not match cover")
    # Cardinal steps only. Do not accept a connection through diagonal corners.
    todo = deque([(0, 0)])
    seen = set(todo)
    while todo:
        x, z = todo.popleft()
        for point in ((x - 1, z), (x + 1, z), (x, z - 1), (x, z + 1)):
            if (
                point not in seen
                and point in heights
                and abs(heights[point] - heights[x, z]) <= 1
            ):
                seen.add(point)
                todo.append(point)
    if seen != heights.keys() or any(
        p not in seen for _, path in routes() for p in path
    ):
        raise ValueError("Disconnected road")
    return len(samples)


if __name__ == "__main__":
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("world", type=Path)
    args = cli.parse_args()
    args.world.mkdir(parents=True, exist_ok=False)
    write_config(args.world)
    field = Field()
    field.box()
    field.grass()
    field.write(args.world)
    print("lane probes", check_terrain(args.world))
    print(prepare(args.world, inspect=True))
