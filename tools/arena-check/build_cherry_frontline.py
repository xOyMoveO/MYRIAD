"""Build a clean staging world for Cherry Frontline from the V3 scaled arena.

Coordinates use X/Z block centres. Surface at Y80, feet at Y81. No input is
modified or launched. Use package_cherry_scaled --frontline for distribution.
"""

import argparse
import itertools
import json
from math import ceil, floor, hypot, sin
from pathlib import Path
from shutil import copyfile

from cherry_terrain import ArenaEditor
from package_cherry_scaled import (
    ARENA,
    BACKDROP,
    CONFIG_FILES,
    WORLD_ASSETS,
    clean_level,
)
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
                t = ((x - a) * dx + (z - b) * dz) / (dx * dx + dz * dz or 1)
                t = min(1, max(0, t))
                d = hypot(x - (a + dx * t), z - (b + dz * t))
                if d <= r and d < pts.get((x, z), r + 1):
                    pts[x, z] = d
    return pts


def trails(area):
    """Blend adjacent forks before grading, so one branch never repaints another's verge."""
    distances = {}
    for key in ("fast", "shallow", "deep", "spur", "saddle", "cross", "toBig", "back"):
        if key not in area:
            continue
        line = area[key]
        # Cut corners twice, retaining the two connection points.
        for _ in range(2):
            rounded = [line[0]]
            for (x, z), (u, v) in itertools.pairwise(line):
                for t in (.22, .78):
                    rounded.append((x + t * (u - x), z + t * (v - z)))
            line = rounded + [line[-1]]
        for point, d in stroke(line, 8).items():
            if point in distances:
                old = distances[point]
                d = min(old, d) - max(0, 2.8 - abs(old - d)) ** 2 / 11.2
            distances[point] = d
    return distances


def trail_width(x, z, style):
    # Several blocks share a bend in the worn edge. Only individual stones
    # use the full resolution noise.
    if style == "grove":
        return 1.55 + (noise(x // 4, z // 4, 13) % 8) * .10
    return 1.85 if style == "foundry" else 2.6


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


def lane_paving():
    # The eleven movement nodes only describe the minion track. Protect the
    # full plaza, coloured inlays and stone curbs on both sides of that track.
    half = polygon(PLAN["lanePaving"])
    return set(disk((0, 0), 27.5)) | half | {(-x, -z) for x, z in half}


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
        self.lane = set(stroke([(p["x"], p["z"]) for p in lanes["paths"]["mid"]], 6))
        self.paving = lane_paving()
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

    def pave_lane(self):
        # Use the original dry floor only. Fountains, raised planters, tower
        # foundations and the coloured borders of the two straightaways stay put.
        field = {"polished_diorite", "smooth_stone", "smooth_sandstone", "light_gray_concrete",
                 "light_gray_terracotta", "calcite", "waxed_exposed_cut_copper", "coarse_dirt",
                 "moss_block", "grass_block"}
        for x, z in self.paving:
            old = self.get(x, 80, z)
            r = hypot(x, z)
            if r <= 27.5:
                # Two concentric stone bands around a single central lozenge.
                if r == 0:
                    continue
                if abs(x) + abs(z) == 5:
                    tile = "polished_andesite"
                elif 8.4 <= r < 9.6 or 24.5 <= r < 25.6:
                    tile = "smooth_stone"
                elif r >= 26.5:
                    tile = "polished_tuff" if abs(x + z) >= 9 else "polished_diorite"
                else:
                    tile = "polished_diorite"
            elif old in ("cyan_concrete", "red_terracotta") and 43 <= abs(x) <= 112 and 27 < abs(z) < 43:
                tile = "polished_diorite"
            elif old in field:
                if abs(z) in (25, 45) and 43 <= abs(x) <= 112:
                    tile = "polished_tuff"
                elif abs(z) in (28, 42) and 42 <= abs(x) <= 112:
                    tile = "smooth_stone"
                else:
                    tile = "polished_diorite"
            else:
                continue
            self.put(x, 80, z, tile)

        # Four old banner poles and their overhanging flags broke the
        # outline of the stripes from above and narrowed two lane entrances.
        for side in (-1, 1):
            for a, b in ((48, 43), (106, 28)):
                self.clear(side * a, -side * b, 81, 89)
                for x in range(a - 5, a):
                    for z in range(b - 2, b + 2):
                        self.clear(side * x, -side * z, 84, 87)

        # Blend the last pieces of the obsolete sand trail into the grass verge.
        for x, z in disk((-26, -24), 8):
            if (x, z) not in self.paving and self.get(x, 80, z) == "smooth_sandstone":
                self.put(x, 80, z, "grass_block")

    def garden_flanks(self):
        # Only the short return from base to the rise is useful on this
        # shoulder. Erase the disused white ruins and side tracks, keeping
        # the belt of trees along the lane and the ledge above the camp.
        for side in (-1, 1):
            for u in range(72, 129):
                for v in range(-18, 23):
                    x, z = u * side, v * side
                    if self.get(x, 80, z) == AIR:
                        continue
                    if self.get(x, 80, z) in ("polished_diorite", "smooth_stone", "coarse_dirt",
                                              "packed_mud", "rooted_dirt", "smooth_sandstone"):
                        self.put(x, 80, z, "grass_block" if noise(x, z) % 4 else "moss_block")
                    for h in range(81, 100):
                        block = self.get(x, h, z)
                        if "quartz" in block or "diorite" in block or block in (
                            "smooth_stone", "calcite", "lantern", "waxed_oxidized_cut_copper", "prismarine_bricks"
                        ):
                            self.clear(x, z, h, h)

    def sky_islands(self):
        # These high outliers have no bridges, spawns or tactical brush.
        # The asymmetric skirt hangs below a shelf of moss and exposed basalt.
        for island in PLAN["skyIslands"]:
            a, y, b = island["center"]
            rx, rz = island["radii"]
            cells = set()
            for x in range(a - rx - 2, a + rx + 3):
                for z in range(b - rz - 2, b + rz + 3):
                    u, v = x - a, z - b
                    d = hypot((u + .29 * v) / rx, v / rz)
                    if d < .97 + .09 * sin(u * .6 + v * .29) + (noise(x // 2, z // 2) % 5 - 2) * .025:
                        cells.add((x, z))
            for (x, z), depth in outline_depth(cells).items():
                n = noise(x, z, y)
                size = min(y - 87, 3 + depth * 2 + noise(x // 2, z // 2) % 4)
                for k in range(1, size):
                    if k == 1:
                        block = "dirt"
                    elif k >= size - 3:
                        block = "cobbled_deepslate"
                    elif k >= 6 and noise(x // 3, z // 3) % 7 == 0:
                        block = "amethyst_block"
                    else:
                        block = ROCK[noise(x, z, k) % 5]
                    self.put(x, y - k, z, block)
                if depth == 1 and n % 3:
                    self.put(x, y, z, ROCK[n % len(ROCK)])
                else:
                    self.put(x, y, z, "grass_block" if n % 3 else "moss_block")
                    if n % 6 == 0:
                        self.put(x, y + 1, z, "fern")
                if depth == 1 and n % 3 == 0:
                    self.tendril(x, y, z, cells)

            for dx, dz in island.get("trees", []):
                self.cherry(a + dx, b + dz, y)
            for dx, dz, height in island.get("spires", []):
                for (x, z), d in disk((a + dx, b + dz), 2.3).items():
                    if (x, z) not in cells:
                        continue
                    h = max(1, height - ceil(d * 2.4) - noise(x, z) % 2)
                    for k in range(1, h + 1):
                        block = "amethyst_block" if k >= h - 1 and h >= 3 else "basalt"
                        self.put(x, y + k, z, block)
                self.put(a + dx, y + height, b + dz, "amethyst_block")
            if "spring" in island:
                spring = [(a + dx, b + dz) for dx, dz in island["spring"]]
                for x, z in stroke(spring, 4.4):
                    if any(q not in cells for q in ((x-1,z), (x+1,z), (x,z-1), (x,z+1))):
                        raise ValueError("Spring on uncontained cliff")
                    self.put(x, y - 1, z, "prismarine")
                    self.put(x, y, z, "water", level="0")
                    self.put(x, y + 1, z, "lily_pad" if noise(x, z, 9) % 11 == 1 else AIR)

    def tendril(self, x, y, z, cells):
        # One or two drooping sprays over the lip. Persistent leaves avoid
        # random-tick growth and use the same lighting as the nearby foliage.
        for dx, dz in ((-1, 0), (1, 0), (0, -1), (0, 1)):
            if (x + dx, z + dz) in cells or self.get(x + dx, y, z + dz) != AIR:
                continue
            for k in range(2 + noise(x, z) % 5):
                if self.get(x + dx, y - k, z + dz) != AIR:
                    break
                self.put(x + dx, y - k, z + dz, "azalea_leaves", persistent="true", distance="7", waterlogged="false")
            break

    def finish_scenery(self):
        # Suspend timbers and recessed lights from the deck. Keep every
        # walking surface and the view over the bridge unchanged.
        for (a, b), (u, v) in PLAN["bridges"]:
            for z in range(b + 2, v, 4):
                x = round(a + (u - a) * (z - b) / (v - b))
                for dx in range(-4, 5):
                    if (x + dx, z) in self.island or self.get(x + dx, 80, z) == "grass_block":
                        continue
                    self.put(x + dx, 78, z, "stripped_spruce_log", axis="x")
                    if abs(dx) == 4:
                        self.put(x + dx, 77, z, "lantern", hanging="true", waterlogged="false")
        for (x, z), depth in outline_depth(self.island).items():
            if depth == 1 and noise(x, z) % 3 == 0 and self.get(x, 80, z) in ROCK:
                self.tendril(x, 79, z, self.island)
            if z >= 54 and self.get(x, 80, z) == "water" and noise(x, z, 36) % 9 == 0:
                self.put(x, 81, z, "lily_pad")

        # Break up the back of each machine bay with stepped copper vents
        # on top of the existing wall, not freestanding obstacles.
        for side in (-1, 1):
            for v in (72, 81):
                for step in range(-2, 3):
                    x, z = side * 81, -side * (v + step)
                    self.put(x, 84, z, "polished_blackstone_bricks")
                    if abs(step) < 2:
                        self.put(x, 85, z, "waxed_weathered_copper_grate" if step else LIGHT)
                        self.put(x, 86, z, COPPER)
                    if step == 0:
                        self.put(x, 87, z, "polished_deepslate_slab", type="bottom", waterlogged="false")

        # Low flowers belong to the raised planter beds, never the field of play.
        for center in ((0, 17), (0, -17), (-17, 0), (17, 0)):
            for (x, z), d in disk(center, 6.5).items():
                if d < 2 or self.get(x, 81, z) not in ("grass_block", "moss_block") or self.get(x, 82, z) != AIR:
                    continue
                if noise(x // 2, z // 2) % 3 == 0:
                    self.put(x, 82, z, "pink_petals", facing="north", flower_amount="3")
                elif noise(x, z, 11) % 5 == 0:
                    self.put(x, 82, z, "white_tulip")

    def garden_banks(self):
        # Cut the obsolete shrine platforms right through the floating rock,
        # then taper the new edge. Leave the canopy intact away from the cut.
        for line in PLAN["banks"]:
            outward = 112 if line[0][0] > 0 else -112
            removed = polygon(line + [[line[-1][0], outward], [line[0][0], outward]])
            for x, z in removed:
                self.clear(x, z, 0, 112)
            for (x, z), d in stroke(line, 18).items():
                if (x, z) in removed or self.get(x, 79, z) == AIR:
                    continue
                n = noise(x, z)
                depth = int(8 + 3.6 * d) + noise(x // 3, z // 3) % 6
                self.clear(x, z, 0, 79 - depth)
                for y in range(80 - depth, 80):
                    self.put(x, y, z, ROCK[noise(x, z, y) % 5] if y > 72 else "cobbled_deepslate")
                if d < 5.5:
                    self.clear(x, z, 81, 107)
                    height = max(0, int(2.6 - d * .63 + noise(x // 4, z // 4) % 4 * .65))
                    for k in range(height):
                        self.put(x, 80 + k, z, ROCK[(n + k) % len(ROCK)])
                    cap = "moss_block" if n % 3 else "grass_block"
                    self.put(x, 80 + height, z, cap if d > 1.5 else ROCK[n % 5])
                    if n % 7 == 0 and d > 1.5:
                        self.put(x, 81 + height, z, "fern")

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
            # A broken rock shelf gives way to moss, then pale sand. Keep both
            # landings and the sweep around the crab completely level.
            band = r + noise(x // 3, z // 3, 11) % 3
            if band <= 3:
                tile = ROCK[n % len(ROCK)]
            elif band <= 6 and z >= 54:
                tile = ("moss_block", "grass_block", "moss_block", "gravel")[n % 4]
            elif band <= 5:
                tile = ("gravel", "sandstone", "tuff")[n % 3]
            else:
                tile = "sandstone" if noise(x // 4, z // 3) % 3 or n % 4 == 0 else "smooth_sandstone"
            self.put(x, 80, z, tile)

        cx, cz = PLAN["crab"]
        apron = {}
        for line in PLAN["shoulder"]:
            apron.update(stroke(line, 6))
        if not disk((cx, cz), 10.3).keys() <= self.island:
            raise ValueError("Crab arena cut off by shore")
        # Wind-blown sand fades into the landing, leaving an open beach.
        for (x, z), d in apron.items():
            if (x, z) in self.island and d < 2.5:
                self.put(x, 80, z, "sandstone" if noise(x, z) % 4 else "smooth_sandstone")

        for line in PLAN["outcrops"]:
            for (x, z), d in stroke(line, 5).items():
                if (x, z) not in self.island or (x, z) in apron or hypot(x - cx, z - cz) <= 10.3:
                    continue
                n = noise(x, z)
                height = int(3.4 - d + noise(x // 3, z // 3) % 3 * .65)
                for k in range(1, height + 1):
                    top = k == height and n % 3
                    self.put(x, 80 + k, z, "moss_block" if top else ROCK[(n + k) % len(ROCK)])
                if n % 4 == 1 and n % 3 and height:
                    self.put(x, 81 + height, z, "fern")

    def bridges(self):
        for line, shoulder in zip(PLAN["bridges"], PLAN["shoulder"], strict=True):
            (a, b), (u, v) = line
            exit_path = stroke(shoulder, 3.5)
            for (x, z), d in stroke(line, 7).items():
                self.clear(x, z)
                end = min(hypot(x - a, z - b), hypot(x - u, z - v))
                tile = "stripped_spruce_wood" if z % 5 == 0 else "spruce_planks"
                if d > 2.35:
                    tile = "stripped_spruce_wood"
                self.put(x, 80, z, tile)
                for k in range(1, 3 + max(0, 4 - int(end))):
                    self.put(x, 80 - k, z, "tuff_bricks" if k == 1 else "polished_tuff")
                if end <= 4.3 and d > 2.35 and b <= z <= v and (x, z) not in exit_path:
                    self.put(x, 81, z, "polished_tuff")
                    if z in (b + 1, v - 1):
                        self.put(x, 82, z, "waxed_cut_copper")
                        self.put(x, 83, z, LIGHT)

    def path(self, distances, style):
        for (x, z), distance in distances.items():
            if (x, z) in self.lane or (x, z) in self.island:
                continue
            n = noise(x, z)
            width = trail_width(x, z, style)
            edge = distance > width
            if distance > width + .75:
                if style == "grove" and self.get(x, 80, z) in ("grass_block", "moss_block") and self.get(x, 81, z) == AIR:
                    if n % 11 == 0:
                        self.petals(x, z)
                    elif n % 7 == 0:
                        self.put(x, 81, z, "short_grass")
                continue
            if style == "pier":
                tile = "chiseled_tuff" if edge else ("polished_tuff", "tuff_bricks", "tuff_bricks")[n % 3]
            elif style == "foundry":
                tile = (
                    "deepslate_bricks" if edge else ("smooth_stone", "polished_andesite", "andesite")[n % 3]
                )
            elif edge:
                tile = ("grass_block", "moss_block", "rooted_dirt")[n % 3]
            else:
                tile = "packed_mud" if distance < .95 and n % 3 else "coarse_dirt"
            self.clear(x, z)
            if (x, z) in self.paving:
                continue
            if (x, z) not in self.road or not edge:
                self.ground(x, z, tile, 8 + n % 7)
            self.road.add((x, z))

    def camp(self, points, radius, style):
        # The existing substrate continues through the clearing. Worn soil
        # fans out near the trees and concrete blends into the factory yard.
        line = points if len(points) > 1 else points * 2
        for (x, z), distance in stroke(line, 2 * radius).items():
            rim = radius - distance
            n = noise(x, z)
            if (x, z) in self.paving or (rim < .8 and n % 3 == 0):
                continue
            self.clear(x, z, 81, 86)
            patch = noise(x // 3, z // 3, 5) % 4
            if style == "foundry":
                tile = "andesite"
            elif rim < .9 + patch * .38 and (x, z) not in self.road:
                tile = "moss_block" if patch == 0 else "grass_block"
                if n % 4 == 0:
                    self.petals(x, z)
            else:
                tile = ("rooted_dirt", "coarse_dirt", "packed_mud", "coarse_dirt")[patch if n % 4 else 1]
            self.ground(x, z, tile)

    def jungle(self):
        # Remove painted chevrons, including the isolated square backplates.
        for side in (-1, 1):
            for x0, z0, x1, z1, tile in ((54, 77, 58, 81, "andesite"), (80, 51, 89, 55, "grass_block"),
                                        (107, 83, 118, 86, TILE)):
                for u in range(x0, x1 + 1):
                    for v in range(z0, z1 + 1):
                        x, z = side * u, -side * v
                        if self.get(x, 80, z) in ("yellow_concrete", TILE):
                            self.put(x, 80, z, tile)
        # Return obsolete camps to the local ground, including the old factory yards.
        for pad in ((-69, -62), (72, 46), (-100, -58), (98, 45), (-100, 72), (100, -72), (-76, 78), (76, -78)):
            factory = abs(pad[1]) >= 70
            for x, z in disk(pad, 13):
                if self.get(x, 80, z) in ("sand", "sandstone", "smooth_sandstone", "cut_sandstone"):
                    if factory:
                        tile = "polished_andesite" if noise(x // 3, z // 3) % 3 else "andesite"
                    else:
                        tile = ("moss_block", "grass_block", "grass_block", "rooted_dirt")[noise(x, z) % 4]
                    self.put(x, 80, z, tile)

        # The scaled map leaves a slit right through the west garden. Stitch
        # the broken ledge back to the cliff before grading the entrance trail.
        for x, z in polygon([[-43, -28], [-38, -28], [-33, -22], [-33, -17], [-40, -16], [-43, -22]]):
            self.ground(x, z, "grass_block" if noise(x, z) % 3 else "moss_block", 11 + noise(x, z) % 5)

        # Two legacy flower beds straddled the team stripes beside the inner trail mouths.
        for side in (-1, 1):
            for x in range(65, 80):
                for z in range(26, 32):
                    self.clear(side * x, -side * z)
        # One trail serves both the east grove and the dock. Open the two
        # plaza exits through the curb without adding a parallel paved road.
        for x, z in stroke([(16, -14), (25, -13), (30, -9)], 6):
            if (x, z) not in self.lane:
                self.clear(x, z)
        for line in PLAN["approach"]:
            self.path(stroke(line, 7), "pier")
        for kind, style in (("gardens", "grove"), ("industry", "foundry")):
            for area in PLAN[kind]:
                self.path(trails(area), style)
                self.camp(area["small"], 4.6, style)
                self.camp([area["med"]], 6, style)
        # Both service roads flare into the full loading bays. Stop the
        # curbs at the entrance, and use rougher stone at the worn edges.
        for outline in PLAN["yards"]:
            for (u, v), depth in outline_depth(polygon(outline)).items():
                for side in (-1, 1):
                    x, z = side * u, -side * v
                    if self.get(x, 81, z) not in (AIR, "short_grass", "fern"):
                        continue
                    worn = depth <= 1 + noise(u // 3, v // 3) % 2
                    self.put(x, 80, z, "andesite" if worn and (x, z) not in self.road else "polished_andesite")
        for center in PLAN["gates"]:
            self.camp([center], 4.5, "grove")
        # Paired gate lintels are high enough for the largest normal hero.
        for x, z, wood in ((-86, -33, True), (87, 32, False)):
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

    def petals(self, x, z):
        self.put(x, 81, z, "pink_petals", facing="north", flower_amount=str(1 + noise(x, z) % 4))

    def pools(self):
        # Sink each spring one block into the bedrock. The continuous dry lip
        # keeps water off the path and out of the void, even after a block tick.
        for line in PLAN["pools"]:
            for (x, z), d in stroke(line, 8).items():
                n = noise(x, z)
                if (x, z) in self.road or self.get(x, 80, z) == AIR:
                    continue
                if d <= 2 + noise(x // 2, z // 2) % 3 * .3:
                    self.clear(x, z)
                    self.put(x, 79, z, "prismarine")
                    self.put(x, 80, z, "water", level="0")
                elif self.get(x, 81, z) == AIR:
                    self.put(x, 80, z, "moss_block" if n % 3 else "mossy_cobblestone")
                    if n % 5 == 1:
                        self.put(x, 81, z, "mossy_cobblestone" if n % 3 == 0 else "fern")

    def cherry(self, a, b, base=80):
        # A short windward fork and a longer bough lean over the clearing.
        # The trunk grows out of the existing bank, above any solid cover.
        y = base + 1
        while y <= base + 5 and self.get(a, y, b) not in (AIR, "fern", "short_grass", "pink_petals"):
            y += 1
        if (a, b) in self.road or self.get(a, base, b) in (AIR, "water") or y > base + 5:
            raise ValueError(f"Invalid tree footing at {(a, b)}, Y={y}")
        sign = 1 if a < 0 else -1
        ht = y + 5 + noise(a, b) % 3
        for h in range(y, ht + 1):
            self.put(a, h, b, "cherry_log", axis="y")
        for side, length, rise in ((sign, 3, -1), (-sign, 2, 0)):
            for i in range(1, length + 1):
                self.put(a + i * side, ht + rise, b, "cherry_wood", axis="x")
        for dx, dz, dy, radius in ((3 * sign, -1, -1, 3), (sign, 2, 0, 2.7), (-2 * sign, 0, 0, 3), (0, -1, 2, 2.6)):
            for (x, z), d in disk((a + dx, b + dz), radius + .5).items():
                for lift in (-1, 0, 1, 2):
                    h = ht + dy + lift
                    if d + abs(lift - .4) * .8 < radius + noise(x, z, h) % 4 * .24 and self.get(x, h, z) == AIR:
                        self.put(x, h, z, "cherry_leaves", persistent="true", distance="7", waterlogged="false")
        if base != 80:
            return
        for (x, z), d in disk((a, b), 6).items():
            if (x, z) in self.road or self.get(x, 81, z) != AIR:
                continue
            if self.get(x, 80, z) in ("grass_block", "moss_block", "rooted_dirt") and noise(x, z) % 8 < 6 - d:
                self.petals(x, z)

    def screens(self):
        # The lip between bridges and the far side of the east pier block different rays.
        for line in PLAN["cover"] + [[[38, 25], [41, 27], [45, 30]], PLAN["ridge"]]:
            machinery = abs(line[0][1]) >= 60
            lip = line == PLAN["ridge"]
            for x, z in stroke(line, 1.45 if lip else 2.2):
                n = noise(x, z)
                if (x, z) in self.lane or (x, z) in self.paving:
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
                        self.put(x, 82, z, "chiseled_tuff")

    def grass(self):
        for x, z in PLAN["brush"]:
            for i in range(-3, 4):
                for j in range(-2, 3):
                    u, v = x + i, z + j
                    if abs(i) == 3 or abs(j) == 2:
                        if (u, v) not in self.road and (u, v) not in self.paving and self.get(u, 80, v) not in (AIR, "water"):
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
            data["backdrop"] = BACKDROP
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
    edit.garden_flanks()
    edit.garden_banks()
    edit.sea()
    edit.jungle()
    edit.screens()
    edit.terraces()
    edit.bridges()
    edit.prune()
    edit.pools()
    for point in PLAN["cherries"]:
        edit.cherry(*point)
    edit.grass()
    edit.pave_lane()
    plaza(edit.get, edit.put)
    edit.sky_islands()
    edit.finish_scenery()
    print("Changed chunks:", edit.save(dest))
    print(prepare(dest, inspect=True))


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("source", type=Path)
    parser.add_argument("destination", type=Path)
    args = parser.parse_args()
    build(args.source.resolve(strict=True), args.destination.resolve())
