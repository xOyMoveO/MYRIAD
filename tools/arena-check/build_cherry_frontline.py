"""Build a clean staging world for Cherry Frontline from the V3 scaled arena.

Coordinates use X/Z block centres. Surface at Y80, feet at Y81. No input is
modified or launched. Use package_cherry_scaled --frontline for distribution.
"""

import argparse
import itertools
import json
from math import ceil, floor, hypot
from pathlib import Path
from shutil import copyfile

from cherry_terrain import ArenaEditor
from package_cherry_scaled import ARENA, CONFIG_FILES, WORLD_ASSETS, clean_level
from prepare_ai_map import prepare

PLAN = json.loads(Path(__file__).with_name("cherry_frontline.json").read_text())
BASES = {
    "0663aed148f3f65afb3d7384972a731eba6bc04578d501150119f5eb2a41be66",
    "96916e95fdce8290001c764a83b98401c7cfa7b8b6c77bf532d544d196d379ad",
}
ROCK = ("tuff", "andesite", "tuff", "cobbled_deepslate", "stone", "mossy_cobblestone")
COPPER = "waxed_weathered_cut_copper"
TILE = "deepslate_tiles"
LIGHT = "ochre_froglight"
AIR = "air"
BRUSH = ("west_fork", "east_fork", "west_foundry", "east_foundry", "west_grove", "east_grove", "west_gate", "east_gate")


def noise(x, z, salt=0):
    n = (x * 17837 + z * 25117 + salt * 20063) & 0xFFFFFFFF
    n = ((n ^ (n >> 15)) * 2246822519) & 0xFFFFFFFF
    return n ^ (n >> 16)


def stroke(line, width):
    """Rasterize round-ended paths, including the nearest centreline distance."""
    pts = {}
    r = width / 2
    for (a, b), (u, v) in itertools.pairwise(line):
        dx, dz = u - a, v - b
        for x in range(ceil(min(a, u) - r), floor(max(a, u) + r) + 1):
            for z in range(ceil(min(b, v) - r), floor(max(b, v) + r) + 1):
                t = ((x - a) * dx + (z - b) * dz) / max(1, dx * dx + dz * dz)
                t = min(1, max(0, t))
                d = hypot(x - (a + dx * t), z - (b + dz * t))
                if d <= r and d < pts.get((x, z), r + 1):
                    pts[x, z] = d
    return pts


def polygon(outline):
    points = set(stroke(outline + outline[:1], 0.1))
    for z in range(min(p[1] for p in outline), max(p[1] for p in outline)):
        edges = sorted(
            x + (u - x) * (z - b) / (v - b)
            for (x, b), (u, v) in zip(outline, outline[1:] + outline[:1])
            if min(b, v) <= z < max(b, v)
        )
        for a, b in zip(edges[::2], edges[1::2]):
            points.update((x, z) for x in range(ceil(a), floor(b) + 1))
    return points


def disk(p, radius):
    return stroke([p, p], radius * 2)


def outline_depth(points):
    cells = set(points)
    depth = {}
    for ring in range(1, 24):
        border = {
            p
            for p in cells
            if any((p[0] + dx, p[1] + dz) not in cells for dx, dz in ((1, 0), (-1, 0), (0, 1), (0, -1)))
        }
        if not border:
            break
        depth.update(dict.fromkeys(border, ring))
        cells -= border
    return depth


class Frontline(ArenaEditor):
    def __init__(self, world):
        super().__init__(world)
        lanes = json.loads((world / ARENA / "myriad_lane_layout.json").read_text())
        self.lane = stroke([(p["x"], p["z"]) for p in lanes["paths"]["mid"]], 6)
        self.lane.update(disk((0, 0), 25))
        for p in lanes["towers"]:
            self.lane.update(disk((p["x"], p["z"]), 4))
        self.road = set()
        self.island = polygon(PLAN["island"])
        self.trim = set()
        self.cuts = set()

    def clear(self, x, z, first=81, last=85):
        for y in range(first, last + 1):
            block = self.get(x, y, z)
            if block.endswith(("_log", "_wood")):
                self.trim.add((x, z))
            if block != AIR:
                if y >= 81:
                    self.cuts.add((x, y, z))
                self.put(x, y, z, AIR)

    def ground(self, x, z, surface, depth=6):
        if self.get(x, 79, z) in (AIR, "water"):
            for k in range(1, depth + 1):
                self.put(x, 80 - k, z, ROCK[noise(x, z, k) % len(ROCK)])
        self.put(x, 80, z, surface)

    def sea(self):
        bank = polygon(PLAN["shore"]) | self.island
        for x, z in bank:
            self.clear(x, z, -16, 108)
        # Shape a tapering underside with exposed amethyst seams and dark keel.
        depth = outline_depth(self.island)
        for (x, z), r in depth.items():
            n = noise(x, z)
            size = 5 + 2 * r + n % 4 + (noise(x // 3, z // 3) % 5)
            for k in range(1, size):
                rock = ROCK[noise(x, z, k) % 5] if k < size * 0.65 else "cobbled_deepslate"
                if k in (10, 11) and noise(x // 4, z // 4) % 3 == 0:
                    rock = "amethyst_block" if n % 6 == 0 else "crying_obsidian"
                self.put(x, 80 - k, z, rock)
            tile = ("sandstone", "smooth_sandstone", "smooth_sandstone", "cut_sandstone")[n % 4]
            if r <= 2:
                tile = ROCK[n % len(ROCK)]
            elif r <= 4 and n % 3 == 1:
                tile = "gravel"
            self.put(x, 80, z, tile)
            if r == 1 and n % 5 == 0 and z >= 56:
                self.put(x, 81, z, "chiseled_tuff")
        # A circular shore mosaic and two copper pincers mark the objective.
        for (x, z), r in disk(PLAN["crab"], 10.3).items():
            self.clear(x, z)
            if 8.5 < r <= 9.7 or 3.5 < r <= 4.2:
                self.put(x, 80, z, "prismarine_bricks" if r > 6 else "waxed_cut_copper")
            if x == 29 and z in (37, 55) or z == 46 and x in (20, 38):
                self.put(x, 80, z, "sea_lantern")
        for side in (-1, 1):
            claw = [(29 + side * a, 46 + b) for a, b in ((3, 2), (6, 0), (6, -4), (4, -5))]
            for x, z in stroke(claw, 1.7):
                self.put(x, 80, z, COPPER)
            self.put(29 + side * 5, 80, 43, "waxed_cut_copper")

    def bridges(self):
        for line in PLAN["bridges"]:
            (a, b), (u, v) = line
            for (x, z), d in stroke(line, 7).items():
                self.clear(x, z)
                end = min(hypot(x - a, z - b), hypot(x - u, z - v))
                tile = "stripped_spruce_wood" if z % 5 == 0 else "spruce_planks"
                if d > 2.35:
                    tile = COPPER if z % 4 else LIGHT
                self.put(x, 80, z, tile)
                for k in range(1, 3 + max(0, 4 - int(end))):
                    self.put(x, 80 - k, z, "tuff_bricks" if k == 1 else "polished_tuff")
                if end <= 4.3 and d > 2.35 and b <= z <= v:
                    self.put(x, 81, z, "polished_tuff")
                    if z in (b + 1, v - 1):
                        self.put(x, 82, z, "waxed_cut_copper")
                        self.put(x, 83, z, LIGHT)
            for bx, bz in line:
                for dx, dz in ((-2, -1), (2, -1), (-1, 0), (1, 0), (0, 1)):
                    self.put(bx + dx, 80, bz + dz, "waxed_cut_copper")

    def path(self, line, style):
        for (x, z), distance in stroke(line, 7 if style == "pier" else 5).items():
            if (x, z) in self.lane or (x, z) in self.island:
                continue
            n = noise(x, z)
            edge = distance > (2.6 if style == "pier" else 1.75)
            if style == "pier":
                tile = "chiseled_tuff" if edge else ("polished_tuff", "tuff_bricks", "tuff_bricks")[n % 3]
                if edge and n % 3 == 0:
                    tile = COPPER
            elif style == "foundry":
                tile = (
                    "deepslate_bricks" if edge else ("smooth_stone", "polished_andesite", "andesite")[n % 3]
                )
                if edge and (x + z) % 4 == 0:
                    tile = "waxed_exposed_cut_copper"
            else:
                tile = (
                    ("grass_block", "moss_block", "rooted_dirt")[n % 3]
                    if edge
                    else ("mud_bricks", "coarse_dirt", "rooted_dirt", "packed_mud", "packed_mud")[n % 5]
                )
            self.clear(x, z)
            if (x, z) not in self.road or not edge:
                self.ground(x, z, tile, 8 + n % 7)
            self.road.add((x, z))

    def jungle(self):
        # Return the two disused small camp pads to the surrounding gardens.
        for pad in ((-69, -62), (72, 46), (-100, -58), (98, 45)):
            for x, z in disk(pad, 12):
                if self.get(x, 80, z) in ("sand", "sandstone", "smooth_sandstone", "cut_sandstone"):
                    self.put(
                        x, 80, z, ("moss_block", "grass_block", "grass_block", "rooted_dirt")[noise(x, z) % 4]
                    )
        for line in PLAN["approach"]:
            self.path(line, "pier")
        for kind, style in (("gardens", "grove"), ("industry", "foundry")):
            for area in PLAN[kind]:
                for key in ("fast", "shallow", "deep", "cross", "toBig", "back"):
                    if key in area:
                        self.path(area[key], style)
                for points, size in ((area["small"], 4.4), ([area["med"]], 6)):
                    for p in points:
                        for (x, z), r in disk(p, size).items():
                            self.clear(x, z, 81, 86)
                            n = noise(x, z)
                            tile = "smooth_sandstone" if n % 5 else "sandstone"
                            if r > size - 0.75 and n % 3:
                                tile = "cut_sandstone" if kind == "gardens" else "waxed_exposed_cut_copper"
                            if (x, z) == tuple(p):
                                tile = "chiseled_sandstone"
                            self.ground(x, z, tile)
        # The two exposed single camps sit on the garden lips. Keep the
        # outer paths and both crab landings open, with no direct line to the back camp.
        for center in PLAN["gates"]:
            for (x, z), r in disk(center, 3.5).items():
                self.clear(x, z, 81, 86)
                tile = "cut_sandstone" if r > 2.8 else "smooth_sandstone"
                self.ground(x, z, "chiseled_sandstone" if (x, z) == tuple(center) else tile)
        # Paired gate lintels are high enough for the largest normal hero.
        for x, z, wood in ((-85, -33, True), (95, 17, False)):
            for i in range(-4, 5):
                self.clear(x + i, z, 81, 86)
                self.put(x + i, 86, z, "dark_oak_planks" if wood else "polished_tuff")
                if abs(i) == 3:
                    self.ground(x + i, z, "tuff_bricks")
                    for y in range(81, 86):
                        self.put(x + i, y, z, "stripped_spruce_log" if wood else "mossy_stone_bricks")
                    self.put(x + i, 84, z, LIGHT)
                if abs(i) <= 2:
                    for j in range(-2, 3):
                        self.clear(x + i, z + j, 81, 85)
                        self.ground(x + i, z + j, "spruce_planks" if wood else "stone_bricks")
            self.put(x, 85, z, "chiseled_tuff")
            for i in range(-3, 4):
                self.put(x + i, 87, z, COPPER if wood else "moss_block")

    def screens(self):
        # The lip between bridges and the far side of the east pier block different rays.
        for line in PLAN["cover"] + [[[38, 25], [41, 27], [45, 30]], PLAN["ridge"]]:
            machinery = abs(line[0][1]) >= 60
            lip = line == PLAN["ridge"]
            for x, z in stroke(line, 1.45 if lip else 2.2):
                n = noise(x, z)
                if (x, z) in self.lane:
                    continue
                self.clear(x, z)
                self.ground(x, z, "polished_deepslate" if machinery else "tuff", 9 + n % 7)
                if machinery:
                    brace = (x + z) % 5 == 0
                    self.put(x, 81, z, "polished_blackstone_bricks" if brace else TILE)
                    self.put(x, 82, z, LIGHT if brace else "waxed_exposed_cut_copper")
                    self.put(x, 83, z, COPPER if brace else "deepslate_bricks")
                    if brace:
                        self.put(x, 84, z, "chiseled_polished_blackstone")
                else:
                    self.put(x, 81, z, ROCK[n % 4])
                    self.put(x, 82, z, ROCK[(n // 7) % 6])
                    if n % 4:
                        self.put(x, 83, z, "moss_block" if n % 2 else "mossy_cobblestone")
                    if n % 9 == 1 and n % 4:
                        self.put(
                            x, 84, z, "azalea_leaves", persistent="true", distance="7", waterlogged="false"
                        )

    def terraces(self):
        for a, b in PLAN["rises"]:
            for i in range(-2, 3):
                for j in range(-5, 6):
                    if abs(j) > 2 and abs(i) > 1:
                        continue
                    x, z = a + i, b + j
                    self.clear(x, z, 81, 87)
                    self.ground(x, z, "tuff_bricks")
                    for k in range(1, min(2, 4 - abs(j)) + 1):
                        self.put(x, 80 + k, z, "polished_tuff")
                    if abs(i) == 2 and abs(j) <= 2:
                        self.put(x, 82, z, COPPER if abs(j) == 2 else "chiseled_tuff")
                    if abs(j) == 2 and abs(i) == 1:
                        self.put(x, 82, z, LIGHT)

    def grass(self):
        for x, z in PLAN["brush"]:
            for i in range(-3, 4):
                for j in range(-2, 3):
                    u, v = x + i, z + j
                    if abs(i) == 3 or abs(j) == 2:
                        if (u, v) not in self.road and self.get(u, 80, v) not in (AIR, "water"):
                            self.put(u, 80, v, "rooted_dirt" if (i + j) % 2 else "coarse_dirt")
                        continue
                    self.clear(u, v, 81, 85)
                    self.ground(u, v, "moss_block")
                    self.put(u, 81, v, "fern" if (i - j) % 3 else "short_grass")

    def prune(self):
        # Only examine components touched by the cut. Preserve neighbouring trees,
        # arches and intentionally floating details elsewhere on the original map.
        for x, z in self.trim:
            for y in range(86, 102):
                if self.get(x, y, z).endswith(("_log", "_wood", "_leaves")):
                    self.cuts.add((x, y, z))
                    self.put(x, y, z, AIR)
        visited = set()

        def adjacent(x, y, z):
            return ((x + 1, y, z), (x - 1, y, z), (x, y + 1, z), (x, y - 1, z), (x, y, z + 1), (x, y, z - 1))

        for cut in self.cuts:
            for origin in adjacent(*cut):
                if origin in visited or origin[1] <= 81 or self.get(*origin) == AIR:
                    continue
                queue, group, anchored = [origin], set(), False
                while queue:
                    cell = queue.pop()
                    if cell in visited or self.get(*cell) == AIR:
                        continue
                    visited.add(cell)
                    if cell[1] == 81:
                        anchored = True
                    group.add(cell)
                    queue.extend(n for n in adjacent(*cell) if n[1] >= 81)
                if not anchored:
                    for cell in group:
                        self.put(*cell, AIR)


def configure(source, dest):
    directory = dest / ARENA
    directory.mkdir(parents=True)
    west, east = PLAN["gardens"]
    sw, ne = PLAN["industry"]
    spawns = (
        *west["small"],
        west["med"],
        sw["med"],
        *sw["small"],
        *ne["small"],
        ne["med"],
        *east["small"],
        east["med"],
        PLAN["crab"],
    )
    for filename in CONFIG_FILES:
        data = json.loads((source / ARENA / filename).read_text("utf-8"))
        if filename == "myriad_minimap.json":
            data["backdrop"] = "myriad:minimap/maps/cherry_rift_frontline_3v3_gates"
        elif filename == "myriad_monster_spawns.json":
            for p, (x, z) in zip(data["points"], spawns, strict=True):
                p.update(x=x, y=81, z=z)
            for side, (x, z) in zip(("west", "east"), PLAN["gates"], strict=True):
                data["points"].append({"id": f"{side}_gate_fox", "type": "cherry_dusk_fox", "x": x, "y": 81, "z": z})
        elif filename == "myriad_brush_zones.json":
            data["brushes"] = [
                {"id": key, "x1": x - 2, "y1": 81, "z1": z - 1, "x2": x + 2, "y2": 83, "z2": z + 1}
                for key, (x, z) in zip(BRUSH, PLAN["brush"], strict=True)
            ]
        (directory / filename).write_text(json.dumps(data, indent=2, ensure_ascii=False) + "\n", "utf-8")
    (dest / "myriad_arena_selection.json").write_text('{"mode":"3v3"}\n', "utf-8")
    (dest / "level.dat").write_bytes(clean_level(source, frontline=True))
    for filename in WORLD_ASSETS:
        (dest / filename).parent.mkdir(parents=True, exist_ok=True)
        copyfile(source / filename, dest / filename)


def build(source, dest):
    from cherry_plaza import build as plaza

    if dest.is_relative_to(source) or source.is_relative_to(dest):
        raise ValueError("Use a separate new output directory")
    info = prepare(source, inspect=True)
    if info["mapSha256"] not in BASES or info["tempo"] != "CHERRY_V3":
        raise ValueError("Expected the supported V3 scaled terrain and its six original configs")
    dest.mkdir(parents=True, exist_ok=False)
    configure(source, dest)
    edit = Frontline(source)
    edit.sea()
    edit.jungle()
    edit.screens()
    edit.terraces()
    edit.bridges()
    edit.grass()
    edit.prune()
    plaza(edit.get, edit.put)
    print("Changed chunks:", edit.save(dest))
    print(prepare(dest, inspect=True))


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("source", type=Path)
    parser.add_argument("destination", type=Path)
    args = parser.parse_args()
    build(args.source.resolve(strict=True), args.destination.resolve())
