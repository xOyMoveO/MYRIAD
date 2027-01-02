# /// script
# requires-python = ">=3.12"
# dependencies = ["imagequant>=1.0.5", "nbtlib==2.0.4", "numpy>=2", "pillow==13.0.0", "pyoxipng>=9.0"]
# ///
"""Cartographic relief of the playable Cherry Frontline. Reads only blocks and public layout files."""

import argparse
import json
from pathlib import Path

import numpy as np
from build_cherry_frontline import (
    PLAN,
    lane_paving,
    noise,
    polygon,
    stroke,
    trail_width,
    trails,
)
from export_minimap import HIDDEN, Surface
from package_cherry_flat import ROOT
from package_cherry_scaled import ARENA, BACKDROP, FRONTLINE, MAP, validate
from PIL import Image, ImageChops, ImageColor, ImageDraw, ImageFilter
from prepare_ai_map import prepare

PROFILE = FRONTLINE / ARENA
NAME = BACKDROP.split("/")[-1]
OUTPUT = ROOT / f"src/main/resources/assets/myriad/textures/gui/minimap/maps/{NAME}.png"
# World block centre (x+.5,z+.5) maps to ((x-X)/292,(z-Z)/223), including the two end half-tiles.
X, Z, DX, DZ = -146, -113, 292, 223
UNIT = 8
SIZE = DX * UNIT, DZ * UNIT
AIR = HIDDEN | {"bamboo", "azalea", "flowering_azalea", "lantern"}
COLORS = {
    "lawn": "#517b57",
    "moss": "#648751",
    "tree": "#23604e",
    "blossom": "#d7879f",
    "garden": "#c19563",
    "industrial": "#98a4a1",
    "road": "#c9cbd0",
    "trim": "#a1acb9",
    "inlay": "#798591",
    "quay": "#91b2a6",
    "shore": "#cdaf75",
    "sand": "#ceae79",
    "water": "#329ba1",
    "amethyst": "#a886c7",
    "cliff": "#53636a",
    "rock": "#384a51",
    "ridge": "#35454a",
    "foundry": "#384253",
    "metal": "#ba8053",
    "jade": "#3d9180",
    "support": "#80593f",
    "timber": "#d69e56",
    "meadow": "#97795e",
    "blue": "#389cba",
    "red": "#c16c56",
    "light": "#e1cd8c",
    "step": "#879b95",
    "walk": "#7b8785",
    "glyph": "#7e616b",
}
RGB = {k: ImageColor.getrgb(v) for k, v in COLORS.items()}


def calibration(world):
    data = json.loads((PROFILE / MAP).read_text(encoding="utf-8"))
    corners = sorted((p["slot"], p["x"], p["z"]) for p in data["corners"])
    if data["backdrop"] != BACKDROP or corners != [
        (1, X, Z),
        (2, X + DX, Z),
        (3, X + DX, Z + DZ),
        (4, X, Z + DZ),
    ]:
        raise ValueError(
            "Frontline requires the calibrated cove backdrop and four matching corner slots"
        )
    # Use the packaging rules for the six configuration files, physical bridge decks, camps and brush.
    validate(world, data, frontline=True)
    brushes = json.loads(
        (PROFILE / "myriad_brush_zones.json").read_text(encoding="utf-8")
    )["brushes"]
    boxes = []
    for b in brushes:
        x, u = sorted((b["x1"], b["x2"]))
        z, v = sorted((b["z1"], b["z2"]))
        boxes.append((x, z, u, v))
    return boxes


def paths():
    routes = {}
    for group, style, ink in (("gardens", "grove", "garden"), ("industry", "foundry", "industrial")):
        for side in PLAN[group]:
            for point, d in trails(side).items():
                if d <= trail_width(*point, style):
                    routes[point] = ink
    for line in PLAN["approach"]:
        for point in stroke(line, 5):
            routes.setdefault(point, "quay")
    for point in lane_paving():
        routes.pop(point, None)
    for line in PLAN["bridges"]:
        routes.update(dict.fromkeys(stroke(line, 7), "timber"))
    for x, z in PLAN["rises"]:
        routes.update(dict.fromkeys(stroke([(x, z - 3), (x, z + 3)], 4), "step"))
    return routes


def material(block, height, route, island, wall):
    if height < 78:
        return "void"
    if wall and height >= 82:
        return "foundry" if "blackstone" in block or "deepslate" in block else "ridge"
    if block in ("cherry_leaves", "birch_leaves"):
        return "blossom"
    if block.endswith("_leaves"):
        return "tree"
    if "sand" in block:
        return "shore" if island else "sand"
    if route == "timber" and block == "stripped_spruce_wood":
        return "support"
    if block in (
        "ochre_froglight",
        "sea_lantern",
        "pearlescent_froglight",
        "yellow_concrete",
    ):
        return "light"
    if "weathered" in block or "oxidized" in block or "prismarine" in block:
        return "jade"
    if "copper" in block:
        return "metal"
    # A clearing and a path made of the same soil read as one surface.
    # Do not paint a line down the route centre or across a camp.
    if height == 80 and block == "polished_andesite" and not island:
        return "industrial"
    if height == 80 and route == "garden" and block in ("packed_mud", "coarse_dirt", "rooted_dirt"):
        return "garden"
    if route in ("timber", "step", "quay", "industrial") and height <= 82 and not (route == "quay" and "diorite" in block):
        return route
    if block == "water":
        return "water"
    if block == "lily_pad":
        return "moss"
    if block == "amethyst_block":
        return "amethyst"
    if block == "basalt":
        return "rock"
    if "cyan" in block or "light_blue" in block:
        return "blue"
    if block.startswith("red_"):
        return "red"
    if block in ("purple_terracotta", "blue_terracotta"):
        return "glyph"
    if block in ("moss_block", "grass_block"):
        return "moss" if block == "moss_block" else "lawn"
    if block in (
        "mud_bricks",
        "coarse_dirt",
        "rooted_dirt",
        "packed_mud",
    ) or block.endswith(("_wood", "_planks", "_log")):
        return "meadow"
    if "deepslate" in block or "blackstone" in block:
        return "foundry"
    if "diorite" in block or block in (
        "smooth_stone",
        "light_gray_concrete",
        "calcite",
        "smooth_quartz",
    ):
        return "road"
    if "tuff" in block or "stone" in block:
        return "rock" if height > 81 else "cliff"
    return "walk"


def survey(world):
    terrain = Surface(world, 78)
    routes = paths()
    walls = set()
    for line in [*PLAN["cover"], PLAN["ridge"]]:
        walls.update(stroke(line, 2.2))
    island = polygon(PLAN["island"])
    paving = lane_paving()
    labels = np.empty((DZ + 1, DX + 1), dtype=object)
    heights = np.zeros(labels.shape, dtype=np.int16)
    for iz, z in enumerate(range(Z, Z + DZ + 1)):
        for ix, x in enumerate(range(X, X + DX + 1)):
            key = x, z
            block, y = terrain.column(x, z)
            # Show roads, terraces and solid cover under tree crowns and walk-through lintels.
            if key in routes or key in walls or block in AIR:
                for h in range(84, 77, -1):
                    b = terrain.block(x, h, z)
                    if b not in AIR and not b.endswith("_leaves"):
                        block, y = b, h
                        break
                else:
                    y = 0
            if key in paving and y == 80 and block in ("smooth_stone", "polished_andesite"):
                labels[iz, ix] = "trim" if block == "smooth_stone" else "inlay"
            else:
                labels[iz, ix] = material(block, y, routes.get(key), key in island, key in walls)
            heights[iz, ix] = y
    return labels, heights


def raster(values):
    source = Image.fromarray(values)
    u = UNIT // 2
    return source.resize(
        (SIZE[0] + UNIT, SIZE[1] + UNIT), Image.Resampling.NEAREST
    ).crop((u, u, SIZE[0] + u, SIZE[1] + u))


def shift(mask, x, y):
    moved = Image.new("L", mask.size)
    moved.paste(mask, (x, y))
    return moved


def relief(labels, height):
    land = labels != "void"
    grid = np.zeros(land.shape + (3,), dtype=np.int16)
    for key, color in RGB.items():
        grid[labels == key] = color
    slope = np.clip(height, 79, 91)
    light = np.clip(
        (slope - np.roll(slope, 1, axis=0)) * 5
        + (slope - np.roll(slope, 1, axis=1)) * 3,
        -17,
        19,
    )
    grain = np.array(
        [[noise(x, z) % 11 - 5 for x in range(DX + 1)] for z in range(DZ + 1)]
    )
    grid += (light + grain + (slope - 80) * 2)[:, :, None].astype(np.int16)
    # Push the high sky scenery back into the haze. The walkable arena
    # stays at full contrast even at the smallest HUD size.
    distant = height >= min(site["center"][1] for site in PLAN["skyIslands"])
    grid[distant] = (grid[distant] * 6 + np.array([14, 30, 51]) * 4) // 10
    base = raster(grid.clip(0, 255).astype(np.uint8))
    mask = raster(land.astype(np.uint8) * 255)
    # A dark ink wash and a small relief under the coast keep floating cliffs apart from traversable land.
    paper = Image.new("RGB", SIZE, "#0c1a2a")
    pen = ImageDraw.Draw(paper)
    for r in range(-200, 400, 16):
        pen.line((r * UNIT, 0, (r + DZ) * UNIT, SIZE[1]), "#102031")
        pen.line((r * UNIT, 0, (r - DZ) * UNIT, SIZE[1]), "#102031")
    paper.paste("#1e4350", mask=mask.filter(ImageFilter.GaussianBlur(34)))
    for dx, dz, color in (
        (4, 18, "#081622"),
        (2, 13, "#263544"),
        (1, 7, "#3b4952"),
        (0, 2, "#111f2b"),
    ):
        paper.paste(color, mask=shift(mask, dx, dz))
    # Contact shadows and sunlit western lips are derived from geometry, never from unit locations.
    for groups, span, outline in [
        (
            ("garden", "industrial", "quay", "road", "sand", "shore", "timber"),
            2,
            "#e8d5ad",
        ),
        (("rock", "ridge", "foundry", "cliff"), 5, "#98a69a"),
        (("tree", "blossom"), 10, "#ecdab1"),
    ]:
        area = raster(np.isin(labels, groups).astype(np.uint8) * 255)
        shadow = ImageChops.subtract(shift(area, span // 2, span), area).filter(
            ImageFilter.GaussianBlur(2)
        )
        base.paste("#122639", mask=shadow.point(lambda c: c // 2))
        edge = ImageChops.subtract(area, shift(area, 1, 2))
        base.paste(outline, mask=edge.point(lambda c: c // 2))
    rim = ImageChops.subtract(mask, shift(mask, 0, 2))
    base.paste("#ccd9b1", mask=rim.point(lambda c: c // 2))
    paper.paste(base, mask=mask)
    return paper


def details(image, labels, boxes):
    pen = ImageDraw.Draw(image, "RGBA")
    for iz, ix in np.argwhere(
        np.isin(
            labels,
            ("tree", "blossom", "lawn", "moss", "step", "ridge", "timber", "road"),
        )
    ):
        i, j = int(ix), int(iz)
        x, y = i * UNIT, j * UNIT
        kind = labels[j, i]
        h = noise(i, j, 19)
        if kind in ("tree", "blossom"):
            if h % 4:
                continue
            size = 3 + h % 7
            pink = kind == "blossom"
            pen.ellipse(
                (x - size, y - size // 2, x + size, y + size),
                (54, 22, 45, 72) if pink else (6, 32, 19, 76),
            )
            pen.ellipse(
                (x - size, y - size, x + size - 1, y + size // 2),
                (251, 167, 193, 170) if pink else (64, 134, 95, 168),
            )
            pen.line(
                (x - size // 2, y - size // 2, x, y - size // 2 - 2),
                (255, 224, 215, 172) if pink else (161, 192, 117, 145),
                2,
            )
        elif kind in ("step", "timber", "road"):
            pen.line((x - 4, y + 3, x + 3, y + 3), (56, 42, 41, 42))
            if kind != "timber":
                pen.line((x - 4, y - 4, x - 4, y + 3), (56, 42, 41, 36))
        elif h % 3 == 0:
            pen.line((x - 2, y + 2, x, y - 1, x + 2, y), (192, 210, 126, 76), 1)
    # Highlight actual terrace lips. The open ends are the two walkable steps, never a raised ring.
    for x, z in PLAN["rises"]:
        cx, cy = (x - X) * UNIT, (z - Z) * UNIT
        for side in (-1, 1):
            pen.line((cx + side * 18, cy - 18, cx + side * 18, cy + 18), "#284153", 5)
            pen.line((cx + side * 15, cy - 17, cx + side * 15, cy + 17), "#bcd4cb", 2)
            for step in (19, 26, 33):
                pen.line(
                    (cx - 10, cy + side * step, cx + 10, cy + side * step), "#415661", 4
                )
                pen.line(
                    (cx - 10, cy + side * step - 2, cx + 10, cy + side * step - 2),
                    "#ddcb9b",
                    2,
                )
    for x, z, u, v in boxes:
        x0, y0 = (x - X) * UNIT - 4, (z - Z) * UNIT - 4
        x1, y1 = (u - X) * UNIT + 3, (v - Z) * UNIT + 3
        pen.rounded_rectangle((x0 - 3, y0 - 3, x1 + 3, y1 + 3), 5, "#143633")
        pen.rounded_rectangle((x0, y0, x1, y1), 3, "#8ae963", "#d3ffa0", width=2)
        for k in range(x0 + 5, x1 - 3, 7):
            pen.polygon(
                [(k - 3, y0 + 7), (k, y1 - 3), (k + 4, y0 + 4), (k + 3, y1 - 4)],
                "#26915b",
            )
    return image.resize((DX * 7, DZ * 7), Image.Resampling.LANCZOS)


def build(world):
    boxes = calibration(world)
    labels, heights = survey(world)
    return details(relief(labels, heights), labels, boxes)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument(
        "--world", type=Path, required=True, help="Unpacked Frontline arena (read only)"
    )
    parser.add_argument("--output", type=Path, default=OUTPUT)
    parser.add_argument(
        "--check",
        action="store_true",
        help="Fail on any decoded pixel difference; do not write",
    )
    args = parser.parse_args()
    if args.output.resolve().is_relative_to(args.world.resolve()):
        parser.error("Choose a PNG outside the read-only world")
    if args.check:
        release = json.loads((FRONTLINE / "release.json").read_text(encoding="utf-8"))
        identity = prepare(args.world, inspect=True)
        if (
            release["mapSha256"] != identity["mapSha256"]
            or release["backdrop"] != BACKDROP
        ):
            parser.error("Release fingerprint or backdrop differs from this world")
        print(f"Map: {identity['mapSha256']}")
    image = build(args.world)
    import io
    import sys

    sys.path.insert(0, str(ROOT / "tools/fabric"))
    import mod_size

    buf = io.BytesIO()
    image.save(buf, format="PNG", optimize=True)
    policy = mod_size.load_policy()
    rule = mod_size.select_png_rule(f"gui/minimap/maps/{NAME}.png", policy)
    expected_bytes, _ = mod_size.optimize_png_bytes(buf.getvalue(), rule, policy)
    if args.check:
        with Image.open(args.output) as actual, Image.open(io.BytesIO(expected_bytes)) as expected:
            opaque = actual.mode == "RGB" or (actual.mode == "P" and actual.convert("RGBA").getchannel("A").getextrema() == (255, 255))
            if (
                actual.format != "PNG"
                or not opaque
                or actual.size != expected.size
                or ImageChops.difference(actual.convert("RGB"), expected.convert("RGB")).getbbox()
            ):
                parser.error(f"Outdated or invalid minimap: {args.output}")
    else:
        args.output.parent.mkdir(parents=True, exist_ok=True)
        args.output.write_bytes(expected_bytes)
    print(f"{'Checked' if args.check else 'Generated'} {args.output} {image.size}")


if __name__ == "__main__":
    main()
