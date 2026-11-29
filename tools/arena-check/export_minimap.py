"""Export a static orthographic minimap from a Fabric 26.3 arena save."""

import argparse
from functools import lru_cache
import json
from math import floor, hypot
from pathlib import Path

from PIL import Image

from package_cherry_flat import Terrain

HIDDEN = {
    "air", "cave_air", "void_air", "pink_petals", "short_grass", "tall_grass",
    "moss_carpet", "leaf_litter", "fern", "allium", "poppy", "azure_bluet", "vine",
    "dandelion", "white_tulip", "lily_of_the_valley", "dead_bush", "short_dry_grass",
}
COLORS = {
    "water": (45, 75, 97), "grass_block": (77, 101, 67), "moss_block": (82, 105, 72),
    "polished_diorite": (143, 145, 142), "smooth_stone": (129, 134, 137),
    "light_gray_concrete": (124, 129, 131), "calcite": (156, 153, 142),
    "smooth_sandstone": (151, 144, 121), "polished_tuff": (97, 103, 99),
    "packed_mud": (100, 91, 75), "coarse_dirt": (104, 94, 77),
    "blue_terracotta": (88, 101, 125), "cyan_terracotta": (93, 115, 118),
    "cyan_concrete": (85, 122, 128), "red_terracotta": (137, 95, 86),
    "cherry_leaves": (141, 100, 119), "birch_leaves": (131, 96, 106),
    "deepslate_tiles": (76, 83, 90), "bedrock": (65, 68, 75),
}
VOID = (27, 36, 48)


class Surface(Terrain):
    def __init__(self, world, min_surface_y):
        super().__init__(world)
        self.min_surface_y = min_surface_y

    @staticmethod
    def block_name(entry):
        if hasattr(entry, "get"):
            entry = entry.get("id", entry.get("", entry.get("Name")))
        return str(entry).removeprefix("minecraft:")

    @lru_cache(None)
    def surface_sections(self, cx, cz):
        active = []
        for sy, section in sorted(self.sections(cx, cz).items(), reverse=True):
            states = section.get("block_states")
            if states:
                palette = tuple(map(self.block_name, states["palette"]))
                if any(block not in HIDDEN for block in palette):
                    active.append((sy, palette, states.get("data")))
        return active

    @staticmethod
    def cell(palette, data, x, y, z):
        index = 0
        if len(palette) > 1:
            bits = max(4, (len(palette) - 1).bit_length())
            slots = 64 // bits
            cell = ((y % 16) * 16 + z % 16) * 16 + x % 16
            index = (int(data[cell // slots]) >> ((cell % slots) * bits)) & ((1 << bits) - 1)
        return palette[index]

    @lru_cache(None)
    def column(self, x, z):
        for sy, palette, data in self.surface_sections(x // 16, z // 16):
            for y in range(sy * 16 + 15, sy * 16 - 1, -1):
                block = self.cell(palette, data, x, y, z)
                if block not in HIDDEN:
                    return block, y
        return None, 0

    def color(self, x, z):
        block, height = self.column(x, z)
        if block is None or height < self.min_surface_y:
            return VOID
        color = COLORS.get(block)
        if color is None:
            if block.endswith("_leaves") or block in {"azalea", "flowering_azalea", "bamboo"}:
                color = (80, 109, 74)
            elif block.endswith(("_log", "_wood", "_planks")):
                color = (101, 86, 77)
            elif "deepslate" in block or "blackstone" in block:
                color = (70, 76, 82)
            else:
                color = (105, 110, 105)
        north = self.column(x, z - 1)[1]
        shade = 0 if not north else min(9, max(-9, (height - north) * 3))
        return tuple(channel + shade for channel in color)


def export(world, calibration, output, long_edge, min_surface_y):
    corners = sorted(json.loads(calibration.read_text(encoding="utf-8"))["corners"], key=lambda row: row["slot"])
    if [row["slot"] for row in corners] != [1, 2, 3, 4]:
        raise ValueError("Expected exactly slots 1, 2, 3, 4")
    points = [(row["x"] + .5, row["z"] + .5) for row in corners]
    first, second, third, fourth = points
    ux, uz = ((second[axis] - first[axis] + third[axis] - fourth[axis]) * .5 for axis in range(2))
    vx, vz = ((fourth[axis] - first[axis] + third[axis] - second[axis]) * .5 for axis in range(2))
    length, depth = hypot(ux, uz), hypot(vx, vz)
    if abs(ux * vz - uz * vx) < 1:
        raise ValueError("Degenerate minimap projection")
    if not (world / "dimensions/minecraft/overworld/region").is_dir():
        raise ValueError("Expected an unpacked Fabric arena save")
    width, height = (max(1, round(long_edge * extent / max(length, depth))) for extent in (length, depth))
    terrain = Surface(world, min_surface_y)
    pixels = bytearray()
    cached_color = lru_cache(None)(terrain.color)
    for py in range(height):
        v = (py + .5) / height
        for px in range(width):
            u = (px + .5) / width
            pixels.extend(cached_color(floor(first[0] + u * ux + v * vx), floor(first[1] + u * uz + v * vz)))
    if pixels == bytes(VOID) * (width * height):
        raise ValueError("Calibration contains no terrain")
    image = Image.frombytes("RGB", (width, height), pixels)
    output.parent.mkdir(parents=True, exist_ok=True)
    image.save(output, optimize=True)
    print(f"{width} x {height}: {output} (world read only)")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("world", type=Path)
    parser.add_argument("calibration", type=Path)
    parser.add_argument("output", type=Path)
    parser.add_argument("--long-edge", type=int, default=1024)
    parser.add_argument("--min-surface-y", type=int, default=-64, help="Mask columns below this elevation")
    args = parser.parse_args()
    if args.long_edge < 2:
        parser.error("--long-edge must be at least 2")
    export(args.world, args.calibration, args.output, args.long_edge, args.min_surface_y)
