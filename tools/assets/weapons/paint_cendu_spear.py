"""Paint Tide Gauge's UV islands at the same physical grain scale."""

from io import BytesIO
from math import cos, floor, sin

from PIL import Image, ImageColor


TEXELS_PER_UNIT = 7
PADDING = 2
FACE_AXES = {
    "north": (0, 1), "south": (0, 1), "west": (2, 1), "east": (2, 1),
    "up": (0, 2), "down": (0, 2),
}
WRAP_SIDE = {"north": 0, "west": 1, "south": 2, "east": 3}


def point_on_face(part, face, u, v):
    x, y, z = part["pos"]
    width, height, depth = part["size"]
    if face == "north":
        return x + (1 - u) * width, y + (1 - v) * height, z
    if face == "south":
        return x + u * width, y + (1 - v) * height, z + depth
    if face == "east":
        return x + width, y + (1 - v) * height, z + (1 - u) * depth
    if face == "west":
        return x, y + (1 - v) * height, z + u * depth
    return x + u * width, y + (height if face == "up" else 0), z + (v if face == "up" else 1 - v) * depth


def mix(base, accent, strength):
    return tuple(round(a + (b - a) * strength) for a, b in zip(base, accent))


def paint_texel(part, face, material, base, u, v):
    x, y, z = point_on_face(part, face, u, v)
    across = x if face in ("north", "south", "up", "down") else z
    edge = min(u, 1 - u)
    grain = sin(floor(across * 14) * 1.72 + floor(y * 3) * .28)

    if part["id"].startswith(("bevel_", "tip_")):
        return mix((204, 227, 237), (255, 255, 255), .8 if edge < .3 else .3)
    if part["id"] == "grip" and 6 < y < 8.5 and grain > .45:
        base = mix(base, (129, 163, 136), .32)
    if material.startswith("wood_"):
        if face in ("up", "down"):
            rings = cos(27 * ((x - 8) ** 2 + (z - 8) ** 2))
            return mix(base, (137, 90, 57), .19 + .11 * rings)
        streak = cos(floor(across * 8) * 1.6 + y * .15)
        return mix(base, (136, 92, 67), .10 + .09 * streak + .045 * grain)

    if part["id"] in ("grip", "forewrap") and face in WRAP_SIDE:
        teal = part["id"] == "grip"
        period = .87 if teal else .55
        turn = ((y - part["pos"][1]) / period + (WRAP_SIDE[face] + u) / 4) % 1
        if turn < .16:
            return mix(base, (7, 16, 23), .49)
        highlight = (105, 173, 163) if teal else (194, 93, 91)
        ridge = max(0, 1 - abs(turn - .26) * 3.0)
        return mix(base, highlight, .13 + ridge * .42 + .045 * grain)

    if material.startswith("bronze_"):
        if face == "down":
            return mix(base, (55, 66, 56), .20 + .10 * grain)
        if material == "bronze_side" and sin(4.6 * y + 4.0 * across) < -.56:
            return mix(base, (63, 103, 87), .44 + .08 * grain)
        glint = .35 if edge < .24 or face == "up" else .13
        burnished = mix(base, (255, 215, 135), glint + .075 * cos(y * 2.1) + .055 * grain)
        if face in ("north", "south"):
            radial = abs(x - 8)
            if part["id"] == "crown" and .34 < radial < .91 and abs(y - 17.85 - radial * .45) < .09:
                return mix(burnished, (66, 80, 68), .57)
            if part["id"].startswith("wave_") and sin(y * 3.2 + radial * 5.1) < -.72:
                return mix(burnished, (102, 81, 58), .24)
        return burnished

    if material.startswith("steel_"):
        if face in ("north", "south"):
            radial = abs(x - 8)
            line = sin(radial * 5.2 - y * .19)
            brushed = mix(base, (116, 159, 190), .15 + .085 * line + .06 * grain)
            # Graduations sit next to the spine, with uninterrupted brush direction across the steps.
            if part["id"].startswith("blade_panel_") and .64 < radial < 1.08 and (y * 1.40) % 1 > .78:
                return mix(brushed, (129, 186, 191), .46)
            return brushed
        return mix(base, (98, 140, 165), .13 + .09 * grain)

    if material.startswith("glass_"):
        core = max(0, 1 - abs(u - .44) * 3.2)
        if face in ("north", "south", "up"):
            return mix(base, (190, 255, 232), .19 + .58 * core)
        return mix(base, (109, 218, 220), .12 + .36 * core)

    return mix(base, (169, 197, 185), .11 + .055 * grain)


def paint_atlas(spec, width, height):
    atlas = Image.new("RGBA", (width, height))
    regions = {entry["id"]: entry for entry in spec["atlas"]["regions"]}
    drawn = set()
    for part in spec["parts"]:
        for direction, face in part["faces"].items():
            region = face["region"]
            left, top, right, bottom = face["uv"]
            w, h = right - left, bottom - top
            size = tuple(max(1, round(part["size"][axis] * TEXELS_PER_UNIT)) for axis in FACE_AXES[direction])
            bounds = (left - PADDING, top - PADDING, right + PADDING, bottom + PADDING)
            x, y, x2, y2 = bounds
            if size != (w, h) or regions[region]["rect"] != [x, y, x2 - x, y2 - y]:
                raise ValueError(f"Repack the UVs of {part['id']}.{direction} for its current surface dimensions")
            if x < 0 or y < 0 or x2 > width or y2 > height:
                raise ValueError(f"UV padding outside the atlas for {region}")
            if region in drawn:
                continue
            drawn.add(region)
            if atlas.crop(bounds).getbbox():
                raise ValueError(f"Overlapping atlas islands at {region}")
            material = region.split("__", maxsplit=1)[0]
            color = ImageColor.getrgb(regions[region]["fill"])
            tile = Image.new("RGBA", (w + 2 * PADDING, h + 2 * PADDING))
            pixels = tile.load()
            for row in range(tile.height):
                v = (min(h - 1, max(0, row - PADDING)) + .5) / h
                for col in range(tile.width):
                    u = (min(w - 1, max(0, col - PADDING)) + .5) / w
                    pixels[col, row] = (*paint_texel(part, direction, material, color, u, v), 174 if material.startswith("glass_") else 255)
            atlas.paste(tile, (x, y))
    buf = BytesIO()
    atlas.save(buf, format="PNG")
    return buf.getvalue()
