#!/usr/bin/env python
"""Generate high-detail MYRIAD tactical supply 3D handheld/ground item models,
256x256 pixel-art material atlas, and MC 26.3 display_context item definitions.

All 5 models closely match the approved 3D turnaround concept sheets with:
- True 8-sided octagonal bronze astrolabe rings (instead of coarse square frames)
- Stepped multi-layer spheres, bipyramid crystals, articulated snare claws,
  and three-layer (bronze-slate-bronze) true-sight ring inlays
- Zero coplanar Z-fighting (verified by tools/model-check/check_coplanar.py)

Outputs:
- src/main/resources/assets/myriad/textures/item/supply_3d_atlas.png
- src/main/resources/assets/myriad/models/item/<id>_3d.json
- src/main/resources/assets/myriad/items/<id>.json
"""
from __future__ import annotations

import base64
import io
import json
import math
import subprocess
import sys
from pathlib import Path
from PIL import Image

ROOT = Path(__file__).resolve().parents[3]
GENERATOR = ROOT / ".agents/skills/minecraft-ai-generate-bbmodel/scripts/generate_bbmodel.py"
ART_DIR = ROOT / "art_source/supplies"
ASSETS = ROOT / "src/main/resources/assets/myriad"
TEX_OUT = ASSETS / "textures/item/supply_3d_atlas.png"
MODELS_DIR = ASSETS / "models/item"
ITEMS_DIR = ASSETS / "items"

ATLAS_W = 256
ATLAS_H = 64
TILE_PX = 32  # 8x2 grid of 32x32 pixel-art material tiles -> 2x8 in MC 0..16 UV units

TILES: dict[str, tuple[int, int]] = {
    "stone": (0, 0),
    "stone_dark": (1, 0),
    "stone_rune": (2, 0),
    "stone_top": (3, 0),
    "bronze": (4, 0),
    "bronze_dark": (5, 0),
    "bronze_rune": (6, 0),
    "cork": (7, 0),
    "glass": (0, 1),
    "red_liquid": (1, 1),
    "red_core": (2, 1),
    "blue_liquid": (3, 1),
    "blue_core": (4, 1),
    "snare_core": (5, 1),
    "totem_core": (6, 1),
    "eye_core": (7, 1),
}


def tile_uv(name: str, inset: float = 0.06) -> list[float]:
    gx, gy = TILES[name]
    u_step = 16.0 * TILE_PX / ATLAS_W
    v_step = 16.0 * TILE_PX / ATLAS_H
    v_inset = inset * (ATLAS_W / ATLAS_H)
    u0 = gx * u_step + inset
    v0 = gy * v_step + v_inset
    u1 = (gx + 1) * u_step - inset
    v1 = (gy + 1) * v_step - v_inset
    return [round(u0, 3), round(v0, 3), round(u1, 3), round(v1, 3)]


def paint_atlas() -> Image.Image:
    img = Image.new("RGBA", (ATLAS_W, ATLAS_H), (0, 0, 0, 0))
    px = img.load()

    def fill_tile(name: str, fn) -> None:
        gx, gy = TILES[name]
        ox, oy = gx * TILE_PX, gy * TILE_PX
        for y in range(TILE_PX):
            for x in range(TILE_PX):
                px[ox + x, oy + y] = fn(x, y)

    def hash2(x: int, y: int, seed: int) -> int:
        v = (x * 374761393 + y * 668265263 + seed * 1442695041) & 0xFFFFFFFF
        v = ((v ^ (v >> 13)) * 1274126177) & 0xFFFFFFFF
        return (v ^ (v >> 16)) & 0xFF

    def clamp_rgba(r: float, g: float, b: float, a: int = 255) -> tuple[int, int, int, int]:
        return (
            max(0, min(255, int(r))),
            max(0, min(255, int(g))),
            max(0, min(255, int(b))),
            max(0, min(255, int(a))),
        )

    # Ink-teal slate stone with carved bevels & arcane glyphs
    def stone_fn(x: int, y: int, base=(56, 76, 86), seed=11, rune=False, top=False):
        n = (hash2(x // 2, y // 2, seed) / 255.0 - 0.5) * 16.0 + (hash2(x, y, seed + 3) / 255.0 - 0.5) * 8.0
        border = 0
        if x in (0, 31) or y in (0, 31):
            border = -22
        elif x in (1, 30) or y in (1, 30):
            border = -10
        elif x == 2 or y == 2:
            border = 12
        r, g, b = base[0] + n + border, base[1] + n + border, base[2] + n + border
        if rune:
            cx, cy = abs(x - 15.5), y
            if (cx < 1.3 and 6 <= cy <= 25) or (abs(cy - 12) < 1.3 and cx <= 6) or (abs(cy - 19) < 1.3 and cx <= 4.5) or (abs(math.hypot(x - 15.5, y - 10) - 4.2) < 1.0):
                r, g, b = 28, 42, 50
            elif (cx < 2.2 and 6 <= cy <= 25) and x > 15:
                r, g, b = r + 10, g + 12, b + 14
        if top:
            d = math.hypot(x - 15.5, y - 15.5)
            if abs(d - 10.5) < 1.1 or abs(d - 6.2) < 0.9 or (abs(x - 15.5) < 0.9 and d > 6.5) or (abs(y - 15.5) < 0.9 and d > 6.5):
                r, g, b = 30, 44, 52
            elif abs(d - 11.4) < 0.9:
                r, g, b = r + 12, g + 14, b + 14
        return clamp_rgba(r, g, b)

    fill_tile("stone", lambda x, y: stone_fn(x, y, (58, 80, 88), 11))
    fill_tile("stone_dark", lambda x, y: stone_fn(x, y, (38, 54, 62), 17))
    fill_tile("stone_rune", lambda x, y: stone_fn(x, y, (54, 74, 82), 23, rune=True))
    fill_tile("stone_top", lambda x, y: stone_fn(x, y, (62, 84, 92), 29, top=True))

    # Antique bronze with warm specular banding & engraved astrolabe ticks
    def bronze_fn(x: int, y: int, base=(176, 128, 70), seed=31, rune=False):
        n = (hash2(x // 2, y // 2, seed) / 255.0 - 0.5) * 14.0
        sheen = 22.0 * math.sin((x + y * 0.7) * 0.22)
        edge = 0
        if x in (0, 31) or y in (0, 31):
            edge = -30
        elif x in (1, 30) or y in (1, 30):
            edge = -14
        elif x == 2 or y == 2:
            edge = 18
        r = base[0] + n + sheen + edge
        g = base[1] + n + sheen * 0.82 + edge * 0.85
        b = base[2] + n + sheen * 0.55 + edge * 0.7
        if rune:
            if y in (14, 15, 16, 17) and ((x % 8) in (2, 3, 4)):
                r, g, b = r - 42, g - 34, b - 24
            elif y in (6, 25) and (x % 6 == 3):
                r, g, b = r + 24, g + 20, b + 14  # tiny rivets
        return clamp_rgba(r, g, b)

    fill_tile("bronze", lambda x, y: bronze_fn(x, y, (180, 132, 72), 31))
    fill_tile("bronze_dark", lambda x, y: bronze_fn(x, y, (128, 88, 48), 37))
    fill_tile("bronze_rune", lambda x, y: bronze_fn(x, y, (172, 124, 66), 41, rune=True))

    # Cork stopper with organic pores
    def cork_fn(x: int, y: int):
        h = hash2(x // 2, y // 2, 53)
        speck = -40 if h < 34 else (16 if h > 224 else (h / 255.0 - 0.5) * 18)
        edge = -24 if (x in (0, 31) or y in (0, 31)) else (10 if (x == 2 or y == 2) else 0)
        return clamp_rgba(168 + speck + edge, 126 + speck * 0.85 + edge, 84 + speck * 0.7 + edge)

    fill_tile("cork", cork_fn)

    # Translucent icy crystal glass with sharp specular highlights
    def glass_fn(x: int, y: int):
        if x in (0, 31) or y in (0, 31):
            return (174, 212, 232, 195)
        if x in (1, 30) or y in (1, 30):
            return (206, 234, 248, 135)
        if (x in (4, 5) and 4 <= y <= 22) or (y in (4, 5) and 4 <= x <= 12):
            return (246, 253, 255, 205)
        return (176, 214, 236, 68)

    fill_tile("glass", glass_fn)

    # Rich glowing elixirs and faceted crystal cores
    def radial_glow(x: int, y: int, inner, mid, outer, alpha=255, seed=71, swirl=False, facets=False):
        dx, dy = (x - 15.5) / 15.5, (y - 15.5) / 15.5
        d = min(1.0, math.hypot(dx, dy))
        n = (hash2(x // 2, y // 2, seed) / 255.0 - 0.5) * 14.0
        if swirl:
            ang = math.atan2(dy, dx)
            s = math.sin(ang * 2.0 + d * 6.0) * 18.0
            n += s
        if facets:
            # Diamond facet highlight lines
            f = abs(abs(dx) + abs(dy) - 0.65)
            if f < 0.08 or abs(dx) < 0.06:
                n += 28.0
            elif dx > 0 and dy > 0:
                n -= 18.0
        if d < 0.45:
            t = d / 0.45
            c = [inner[i] * (1 - t) + mid[i] * t + n for i in range(3)]
        else:
            t = (d - 0.45) / 0.55
            c = [mid[i] * (1 - t) + outer[i] * t + n for i in range(3)]
        if x in (0, 31) or y in (0, 31):
            c = [v * 0.78 for v in c]
        elif (x in (3, 4) and 5 <= y <= 14):
            c = [min(255, v + 38) for v in c]
        return clamp_rgba(c[0], c[1], c[2], alpha)

    fill_tile("red_liquid", lambda x, y: radial_glow(x, y, (255, 148, 66), (226, 48, 36), (138, 18, 26), 245, 61, swirl=True))
    fill_tile("red_core", lambda x, y: radial_glow(x, y, (255, 240, 186), (255, 86, 82), (192, 24, 46), 255, 67, facets=True))
    fill_tile("blue_liquid", lambda x, y: radial_glow(x, y, (148, 244, 255), (44, 158, 240), (24, 68, 164), 242, 73, swirl=True))
    fill_tile("blue_core", lambda x, y: radial_glow(x, y, (242, 254, 255), (104, 232, 255), (42, 148, 238), 255, 79, facets=True))
    fill_tile("snare_core", lambda x, y: radial_glow(x, y, (255, 246, 188), (244, 140, 212), (134, 58, 174), 255, 83, facets=True))
    fill_tile("totem_core", lambda x, y: radial_glow(x, y, (255, 252, 206), (110, 242, 224), (36, 158, 172), 255, 89, facets=True))
    fill_tile("eye_core", lambda x, y: radial_glow(x, y, (255, 255, 242), (255, 224, 124), (198, 148, 58), 255, 97, facets=True))

    return img


def box(
    x0: float, y0: float, z0: float,
    x1: float, y1: float, z1: float,
    tile: str,
    rot: tuple[float, str, tuple[float, float, float]] | None = None,
    shade: bool = True,
    faces_override: dict[str, str] | None = None,
) -> dict:
    uv_default = tile_uv(tile)
    faces = {}
    for face in ("north", "south", "east", "west", "up", "down"):
        tname = faces_override.get(face, tile) if faces_override else tile
        faces[face] = {"uv": tile_uv(tname) if faces_override else uv_default, "texture": "#0"}
    el: dict = {
        "from": [round(x0, 3), round(y0, 3), round(z0, 3)],
        "to": [round(x1, 3), round(y1, 3), round(z1, 3)],
        "faces": faces,
    }
    if not shade:
        el["shade"] = False
    if rot is not None:
        angle, axis, origin = rot
        el["rotation"] = {
            "angle": round(angle, 3),
            "axis": axis,
            "origin": [round(origin[0], 3), round(origin[1], 3), round(origin[2], 3)],
        }
    return el


def add_octa_layer(
    elements: list[dict],
    cx: float, y0: float, y1: float, cz: float,
    r: float,
    tile: str,
    shade: bool = True,
    top_tile: str | None = None,
) -> None:
    """Crisp non-coplanar octagonal prism from 2 crossed cuboids (0 deg and 45 deg around Y)."""
    flat = r * 0.4142  # tan(22.5 deg) -> regular octagon side half-length
    ov = {"up": top_tile, "down": tile} if top_tile else None
    elements.append(box(cx - r, y0, cz - flat, cx + r, y1, cz + flat, tile, shade=shade, faces_override=ov))
    elements.append(box(cx - flat, y0 + 0.015, cz - r, cx + flat, y1 - 0.015, cz + r, tile, shade=shade, faces_override=ov))
    elements.append(box(cx - r * 0.992, y0 + 0.03, cz - flat * 0.992, cx + r * 0.992, y1 - 0.03, cz + flat * 0.992,
                        tile, rot=(45.0, "y", (cx, (y0 + y1) / 2, cz)), shade=shade, faces_override=ov))
    elements.append(box(cx - flat * 0.992, y0 + 0.045, cz - r * 0.992, cx + flat * 0.992, y1 - 0.045, cz + r * 0.992,
                        tile, rot=(45.0, "y", (cx, (y0 + y1) / 2, cz)), shade=shade, faces_override=ov))


def add_octa_ring_xz(
    elements: list[dict],
    cx: float, cy: float, cz: float,
    r: float, thick: float, height: float,
    tile: str,
    tilt: tuple[float, str] | None = None,
) -> None:
    """Hollow 8-segment octagonal ring in the XZ plane (optionally tilted around X or Z)."""
    # Build 8 segments around Y using 0/45 deg rotations; if tilted, use a 2-tier approximation:
    # Note MC item model supports single-axis rotation per element.
    # For flat XZ ring (tilt is None): full 8 segments around Y.
    # For tilted ring around Z or X: build 8 segments by placing pre-angled chord bars in XY/YZ or clean 8-point octagonal ring.
    side_half = r * 0.425
    ht = thick / 2.0
    hh = height / 2.0
    if tilt is None:
        # 4 cardinal bars (N, S, E, W)
        elements.append(box(cx - side_half, cy - hh, cz - r - ht, cx + side_half, cy + hh, cz - r + ht, tile))
        elements.append(box(cx - side_half, cy - hh, cz + r - ht, cx + side_half, cy + hh, cz + r + ht, tile))
        elements.append(box(cx - r - ht, cy - hh + 0.02, cz - side_half, cx - r + ht, cy + hh - 0.02, cz + side_half, tile))
        elements.append(box(cx + r - ht, cy - hh + 0.02, cz - side_half, cx + r + ht, cy + hh - 0.02, cz + side_half, tile))
        # 4 diagonal bars rotated 45 deg around Y
        ori = (cx, cy, cz)
        elements.append(box(cx - side_half, cy - hh + 0.04, cz - r - ht, cx + side_half, cy + hh - 0.04, cz - r + ht, tile, rot=(45.0, "y", ori)))
        elements.append(box(cx - side_half, cy - hh + 0.04, cz + r - ht, cx + side_half, cy + hh - 0.04, cz + r + ht, tile, rot=(45.0, "y", ori)))
        elements.append(box(cx - r - ht, cy - hh + 0.06, cz - side_half, cx - r + ht, cy + hh - 0.06, cz + side_half, tile, rot=(45.0, "y", ori)))
        elements.append(box(cx + r - ht, cy - hh + 0.06, cz - side_half, cx + r + ht, cy + hh - 0.06, cz + side_half, tile, rot=(45.0, "y", ori)))
    else:
        # Tilted octagonal ring around Z or X using 8 stepped segments along the ring circumference
        angle_deg, axis = tilt
        ori = (cx, cy, cz)
        r_mid = r
        # 4 cardinal sides + 4 corner bevel pieces, all sharing the single tilt axis rotation
        s = r_mid * 0.44
        elements.append(box(cx - s, cy - hh, cz - r_mid - ht, cx + s, cy + hh, cz - r_mid + ht, tile, rot=(angle_deg, axis, ori)))
        elements.append(box(cx - s, cy - hh, cz + r_mid - ht, cx + s, cy + hh, cz + r_mid + ht, tile, rot=(angle_deg, axis, ori)))
        elements.append(box(cx - r_mid - ht, cy - hh + 0.02, cz - s, cx - r_mid + ht, cy + hh - 0.02, cz + s, tile, rot=(angle_deg, axis, ori)))
        elements.append(box(cx + r_mid - ht, cy - hh + 0.02, cz - s, cx + r_mid + ht, cy + hh - 0.02, cz + s, tile, rot=(angle_deg, axis, ori)))
        # 4 chamfered corner connectors bridging cardinal bars into a smooth octagon
        d = r_mid * 0.72
        cw = r_mid * 0.28
        for idx, (sx, sz) in enumerate(((-1, -1), (1, -1), (-1, 1), (1, 1))):
            eps = 0.04 + idx * 0.005
            elements.append(box(cx + sx * d - cw, cy - hh + eps, cz + sz * d - cw,
                                cx + sx * d + cw, cy + hh - eps, cz + sz * d + cw,
                                tile, rot=(angle_deg, axis, ori)))


def add_octa_ring_vertical(
    elements: list[dict],
    cx: float, cy: float, cz: float,
    r: float, thick: float, depth: float,
    tile: str,
    plane: str = "xy",  # "xy" (around Z) or "yz" (around X)
    tilt_y: float = 0.0,
) -> None:
    """Hollow 8-segment octagonal ring in a vertical plane (XY or YZ)."""
    side_half = r * 0.435
    ht = thick / 2.0
    hd = depth / 2.0
    if plane == "xy":
        # Top, Bottom, Left, Right
        elements.append(box(cx - side_half, cy + r - ht, cz - hd, cx + side_half, cy + r + ht, cz + hd, tile))
        elements.append(box(cx - side_half, cy - r - ht, cz - hd, cx + side_half, cy - r + ht, cz + hd, tile))
        elements.append(box(cx - r - ht, cy - side_half, cz - hd + 0.02, cx - r + ht, cy + side_half, cz + hd - 0.02, tile))
        elements.append(box(cx + r - ht, cy - side_half, cz - hd + 0.02, cx + r + ht, cy + side_half, cz + hd - 0.02, tile))
        # 4 diagonal segments rotated 45 deg around Z
        ori = (cx, cy, cz)
        elements.append(box(cx - side_half, cy + r - ht, cz - hd + 0.04, cx + side_half, cy + r + ht, cz + hd - 0.04, tile, rot=(45.0, "z", ori)))
        elements.append(box(cx - side_half, cy - r - ht, cz - hd + 0.04, cx + side_half, cy - r + ht, cz + hd - 0.04, tile, rot=(45.0, "z", ori)))
        elements.append(box(cx - r - ht, cy - side_half, cz - hd + 0.06, cx - r + ht, cy + side_half, cz + hd - 0.06, tile, rot=(45.0, "z", ori)))
        elements.append(box(cx + r - ht, cy - side_half, cz - hd + 0.06, cx + r + ht, cy + side_half, cz + hd - 0.06, tile, rot=(45.0, "z", ori)))
    else:
        # YZ plane: Front/Back along Z, Top/Bottom along Y
        elements.append(box(cx - hd, cy + r - ht, cz - side_half, cx + hd, cy + r + ht, cz + side_half, tile))
        elements.append(box(cx - hd, cy - r - ht, cz - side_half, cx + hd, cy - r + ht, cz + side_half, tile))
        elements.append(box(cx - hd + 0.02, cy - side_half, cz - r - ht, cx + hd - 0.02, cy + side_half, cz - r + ht, tile))
        elements.append(box(cx - hd + 0.02, cy - side_half, cz + r - ht, cx + hd - 0.02, cy + side_half, cz + r + ht, tile))
        ori = (cx, cy, cz)
        elements.append(box(cx - hd + 0.04, cy + r - ht, cz - side_half, cx + hd - 0.04, cy + r + ht, cz + side_half, tile, rot=(45.0, "x", ori)))
        elements.append(box(cx - hd + 0.04, cy - r - ht, cz - side_half, cx + hd - 0.04, cy - r + ht, cz + side_half, tile, rot=(45.0, "x", ori)))
        elements.append(box(cx - hd + 0.06, cy - side_half, cz - r - ht, cx + hd - 0.06, cy + side_half, cz - r + ht, tile, rot=(45.0, "x", ori)))
        elements.append(box(cx - hd + 0.06, cy - side_half, cz + r - ht, cx + hd - 0.06, cy + side_half, cz + r + ht, tile, rot=(45.0, "x", ori)))


def add_bipyramid(elements: list[dict], cx: float, cy: float, cz: float, rx: float, ry: float, rz: float, tile: str) -> None:
    """5-tier crisp faceted bipyramid crystal."""
    tiers = [
        (1.00, 0.24, 0.0),
        (0.82, 0.46, 45.0),
        (0.60, 0.68, 0.0),
        (0.38, 0.86, 45.0),
        (0.19, 1.00, 0.0),
    ]
    for idx, (sr, sy, ang) in enumerate(tiers):
        dx = rx * sr
        dz = rz * sr
        dy = ry * sy
        rot = (ang, "y", (cx, cy, cz)) if ang != 0.0 else None
        # Slight horizontal shrink per tier to prevent coplanar faces
        eps = idx * 0.015
        elements.append(box(cx - dx + eps, cy - dy, cz - dz + eps, cx + dx - eps, cy + dy, cz + dz - eps,
                            tile, rot=rot, shade=False))


def build_blood_pill() -> list[dict]:
    """回春丹: 7段圆润赤红晶瓶 + 精雕八角四爪墨青石座 + 贴合八角古铜束腰星环与弧形纵带 + 软木塞."""
    els: list[dict] = []
    # 2-tier carved octagonal slate base + 4 stepped corner stone claws
    add_octa_layer(els, 8, 0.0, 1.25, 8, 4.25, "stone_dark")
    add_octa_layer(els, 8, 1.3, 2.4, 8, 3.65, "stone_rune")
    for sx in (-1, 1):
        for sz in (-1, 1):
            # Lower claw block
            els.append(box(8 + sx * 2.65 - 0.8, 0.08, 8 + sz * 2.65 - 0.8,
                           8 + sx * 2.65 + 0.8, 2.55, 8 + sz * 2.65 + 0.8, "stone"))
            # Upper tapered claw tip gripping lower glass belly
            els.append(box(8 + sx * 2.45 - 0.55, 2.6, 8 + sz * 2.45 - 0.55,
                           8 + sx * 2.45 + 0.55, 3.45, 8 + sz * 2.45 + 0.55, "stone_rune"))

    # Multi-tier spherical vivid crimson elixir lower belly + tilted ruby crystal core
    add_octa_layer(els, 8, 2.5, 3.35, 8, 3.35, "red_liquid", shade=False)
    add_octa_layer(els, 8, 3.4, 4.45, 8, 4.05, "red_liquid", shade=False)
    add_octa_layer(els, 8, 4.5, 6.85, 8, 4.42, "red_liquid", shade=False)
    add_octa_layer(els, 8, 6.9, 7.65, 8, 4.18, "red_liquid", shade=False)
    # Floating tilted ruby crystal pill core inside
    els.append(box(7.05, 4.35, 7.05, 8.95, 7.15, 8.95, "red_core", rot=(22.5, "z", (8, 5.75, 8)), shade=False))

    # Clear crystal glass upper dome curving smoothly into neck
    add_octa_layer(els, 8, 7.7, 8.55, 8, 3.82, "glass")
    add_octa_layer(els, 8, 8.6, 9.45, 8, 3.15, "glass")
    add_octa_layer(els, 8, 9.5, 10.3, 8, 2.25, "glass")

    # Bottle neck, flared glass lip & tapered cork stopper
    els.append(box(6.75, 10.35, 6.75, 9.25, 12.45, 9.25, "glass"))
    els.append(box(6.15, 12.5, 6.15, 9.85, 13.3, 9.85, "glass"))
    els.append(box(6.95, 12.8, 6.95, 9.05, 13.85, 9.05, "cork"))
    els.append(box(6.7, 13.9, 6.7, 9.3, 15.0, 9.3, "cork"))

    # True 8-sided octagonal antique bronze waist ring snugly hugging the spherical belly
    add_octa_ring_xz(els, 8.0, 5.85, 8.0, r=4.68, thick=0.68, height=1.1, tile="bronze_rune")

    # Neck collar bronze ring
    add_octa_ring_xz(els, 8.0, 10.74, 8.0, r=1.65, thick=0.52, height=0.70, tile="bronze")

    # Curved 4-segment bronze meridian strap along +X side + layered diamond rivet emblem
    els.append(box(11.35, 2.55, 7.45, 12.35, 4.15, 8.55, "bronze", rot=(-22.5, "z", (11.85, 3.35, 8))))
    els.append(box(12.25, 4.1, 7.4, 13.05, 7.45, 8.6, "bronze_rune"))
    els.append(box(11.45, 7.35, 7.45, 12.4, 9.2, 8.55, "bronze", rot=(22.5, "z", (11.9, 8.3, 8))))
    els.append(box(9.65, 9.05, 7.5, 11.45, 10.55, 8.5, "bronze", rot=(45.0, "z", (10.55, 9.8, 8))))
    # Diamond astrolabe rivet boss on +X waist junction
    els.append(box(12.45, 5.05, 7.15, 13.35, 6.65, 8.85, "bronze_dark", rot=(45.0, "x", (12.9, 5.85, 8))))
    els.append(box(12.85, 5.4, 7.55, 13.6, 6.3, 8.45, "bronze"))

    return els


def build_mana_pill() -> list[dict]:
    """回灵丹: 修长八角湛蓝棱柱瓶 + 阶梯八角石座 + 瓶肩双层交叉八角古铜星环 + 悬浮星青菱晶."""
    els: list[dict] = []
    # Carved 2-tier octagonal slate base
    add_octa_layer(els, 8, 0.0, 1.3, 8, 3.45, "stone_dark")
    add_octa_layer(els, 8, 1.35, 2.4, 8, 3.0, "stone_rune")

    # Vivid tall octagonal azure elixir column + floating faceted cyan crystal core
    add_octa_layer(els, 8, 2.45, 9.35, 8, 2.42, "blue_liquid", shade=False)
    add_bipyramid(els, 8.0, 5.9, 8.0, rx=0.95, ry=1.55, rz=0.95, tile="blue_core")

    # 4 vertical crystalline glass corner ribs framing the prismatic elixir column
    for sx in (-1, 1):
        for sz in (-1, 1):
            els.append(box(8 + sx * 1.95 - 0.32, 2.5, 8 + sz * 1.95 - 0.32,
                           8 + sx * 1.95 + 0.32, 9.4, 8 + sz * 1.95 + 0.32, "glass"))

    # Upper clear glass chamber & tapered shoulder + neck + lip + cork
    add_octa_layer(els, 8, 9.45, 10.45, 8, 2.55, "glass")
    add_octa_layer(els, 8, 10.5, 11.45, 8, 2.0, "glass")
    els.append(box(6.9, 11.5, 6.9, 9.1, 13.4, 9.1, "glass"))
    els.append(box(6.35, 13.45, 6.35, 9.65, 14.15, 9.65, "glass"))
    els.append(box(7.05, 13.7, 7.05, 8.95, 14.6, 8.95, "cork"))
    els.append(box(6.85, 14.65, 6.85, 9.15, 15.65, 9.15, "cork"))

    # Bronze neck collar
    add_octa_ring_xz(els, 8.0, 11.85, 8.0, r=1.45, thick=0.45, height=0.65, tile="bronze")

    # Twin intersecting tilted 8-sided octagonal bronze astrolabe rings around bottle shoulder
    add_octa_ring_xz(els, 8.0, 10.15, 8.0, r=3.75, thick=0.62, height=0.68, tile="bronze_rune", tilt=(22.5, "z"))
    add_octa_ring_xz(els, 8.0, 10.22, 8.0, r=3.95, thick=0.62, height=0.68, tile="bronze", tilt=(-22.5, "z"))

    return els


def build_spirit_snare() -> list[dict]:
    """缚灵陷阱: 精雕双层八角墨青星阵盘 + 四角多段铰链古铜锁爪 + 中央多面琥珀紫金晶核."""
    els: list[dict] = []
    # Crisp 2-tier octagonal slate disc with engraved rune top face
    add_octa_layer(els, 8, 0.0, 1.35, 8, 6.55, "stone_dark")
    add_octa_layer(els, 8, 1.4, 2.45, 8, 5.9, "stone_top", top_tile="stone_top")

    # Inner recessed circular stone socket rim
    add_octa_ring_xz(els, 8.0, 2.68, 8.0, r=2.45, thick=0.72, height=0.45, tile="stone_dark")

    # Central multi-faceted glowing amber-violet crystal core
    add_bipyramid(els, 8.0, 3.05, 8.0, rx=1.75, ry=1.25, rz=1.75, tile="snare_core")

    # 4 articulated antique bronze locking claws at 45 deg diagonals
    for angle in (45.0, -45.0):
        ori = (8.0, 2.6, 8.0)
        for sign in (-1, 1):
            # 1. Outer gripping bracket wrapping over the octagonal edge
            edge_z = 8 + sign * 5.95
            els.append(box(6.85, 0.25, edge_z - 0.85, 9.15, 3.65, edge_z + 0.85, "bronze_dark", rot=(angle, "y", ori)))
            # 2. Raised cylindrical hinge knuckle
            kn_z = 8 + sign * 5.15
            els.append(box(6.65, 2.55, kn_z - 0.78, 9.35, 4.35, kn_z + 0.78, "bronze", rot=(angle, "y", ori)))
            # 3. Mid clamping arm reaching inward
            a0, a1 = sorted((8 + sign * 4.5, 8 + sign * 2.55))
            els.append(box(7.15, 2.62, a0, 8.85, 3.82, a1, "bronze_rune", rot=(angle, "y", ori)))
            # 4. Tapered pointed claw jaw aimed at crystal core
            tip_z = 8 + sign * 2.1
            els.append(box(7.42, 2.82, tip_z - 0.58, 8.58, 3.55, tip_z + 0.58, "bronze", rot=(angle, "y", ori)))

    return els


def build_scout_totem() -> list[dict]:
    """侦灵图腾: 三层阶梯底座 + 五段渐细符文方尖碑 + 顶端交叉双八角古铜星环 + 五层悬浮青金菱晶."""
    els: list[dict] = []
    # 3-tier stepped carved slate pedestal
    els.append(box(4.4, 0.0, 4.4, 11.6, 1.05, 11.6, "stone_dark"))
    els.append(box(5.0, 1.1, 5.0, 11.0, 2.05, 11.0, "stone"))
    els.append(box(5.55, 2.1, 5.55, 10.45, 2.9, 10.45, "stone_dark"))

    # 5-stage finely tapered rune obelisk pillar
    els.append(box(5.85, 2.95, 5.85, 10.15, 5.1, 10.15, "stone_rune"))
    els.append(box(6.1, 5.15, 6.1, 9.9, 7.25, 9.9, "stone_rune"))
    els.append(box(6.38, 7.3, 6.38, 9.62, 9.1, 9.62, "stone_rune"))
    els.append(box(6.72, 9.15, 6.72, 9.28, 9.95, 9.28, "stone"))
    els.append(box(7.15, 10.0, 7.15, 8.85, 10.55, 8.85, "stone_dark"))

    # Center levitating radiant cyan-gold bipyramid crystal
    cy = 13.05
    add_bipyramid(els, 8.0, cy, 8.0, rx=1.18, ry=2.45, rz=1.18, tile="totem_core")

    # Two intersecting true 8-sided octagonal bronze astrolabe rings crowning the totem
    # Ring 1 in XY plane (r=3.15), Ring 2 in YZ plane (r=3.38) so they interlock cleanly with zero coplanar overlap
    add_octa_ring_vertical(els, 8.0, cy, 8.0, r=3.15, thick=0.68, depth=0.72, tile="bronze_rune", plane="xy")
    add_octa_ring_vertical(els, 8.0, cy, 8.0, r=3.42, thick=0.68, depth=0.72, tile="bronze", plane="yz")

    return els


def build_true_sight_charm() -> list[dict]:
    """真视灵佩: 外铜-中墨青石-内铜三层精雕八角星盘环 + 中空顶挂扣 + 底部三段石坠 + 五层竖瞳金白菱晶."""
    els: list[dict] = []
    cy = 8.45

    # Outer bronze rim (r=5.25), middle inlaid ink-teal slate ring (r=4.72), inner bronze bezel (r=4.22)
    add_octa_ring_vertical(els, 8.0, cy, 8.0, r=5.32, thick=0.52, depth=1.18, tile="bronze_rune", plane="xy")
    add_octa_ring_vertical(els, 8.0, cy, 8.0, r=4.75, thick=0.62, depth=0.88, tile="stone_rune", plane="xy")
    add_octa_ring_vertical(els, 8.0, cy, 8.0, r=4.18, thick=0.48, depth=1.12, tile="bronze", plane="xy")

    # 4 cardinal carved bronze clasps framing the ring
    for dx, dy in ((0, 4.78), (0, -4.78), (-4.78, 0), (4.78, 0)):
        els.append(box(8 + dx - 0.72, cy + dy - 0.72, 7.25, 8 + dx + 0.72, cy + dy + 0.72, 8.75, "bronze_dark"))
        els.append(box(8 + dx - 0.42, cy + dy - 0.42, 7.12, 8 + dx + 0.42, cy + dy + 0.42, 8.88, "bronze"))

    # Hollow top bronze bail loop (4 fine bars forming a real aperture)
    els.append(box(7.1, cy + 5.55, 7.55, 8.9, cy + 6.05, 8.45, "bronze_dark"))
    els.append(box(7.15, cy + 6.08, 7.68, 7.6, cy + 7.15, 8.32, "bronze"))
    els.append(box(8.4, cy + 6.08, 7.68, 8.85, cy + 7.15, 8.32, "bronze"))
    els.append(box(7.35, cy + 7.18, 7.65, 8.65, cy + 7.55, 8.35, "bronze_rune"))

    # Bottom stone drop pendant (bronze collar + bronze cap + 3-tier teardrop slate stone)
    els.append(box(7.55, cy - 6.1, 7.65, 8.45, cy - 5.55, 8.35, "bronze"))
    els.append(box(7.25, cy - 6.65, 7.35, 8.75, cy - 6.12, 8.65, "bronze_dark"))
    els.append(box(7.1, cy - 7.55, 7.2, 8.9, cy - 6.68, 8.8, "stone_rune"))
    els.append(box(7.35, cy - 8.05, 7.45, 8.65, cy - 7.58, 8.55, "stone"))
    els.append(box(7.65, cy - 8.4, 7.7, 8.35, cy - 8.08, 8.3, "stone_dark"))

    # Central levitating vertical slit-eye radiant golden-white bipyramid crystal
    add_bipyramid(els, 8.0, cy, 8.0, rx=1.42, ry=3.05, rz=0.95, tile="eye_core")

    return els


DISPLAY_PRESETS: dict[str, dict] = {
    "blood_pill": {
        "thirdperson_righthand": {"rotation": [8, 20, 0], "translation": [0, 2.2, 0.6], "scale": [0.55, 0.55, 0.55]},
        "thirdperson_lefthand": {"rotation": [8, 20, 0], "translation": [0, 2.2, 0.6], "scale": [0.55, 0.55, 0.55]},
        "firstperson_righthand": {"rotation": [0, 18, 0], "translation": [0, 1.5, 0], "scale": [0.55, 0.55, 0.55]},
        "firstperson_lefthand": {"rotation": [0, 18, 0], "translation": [0, 1.5, 0], "scale": [0.55, 0.55, 0.55]},
        "ground": {"translation": [0, 2.0, 0], "scale": [0.5, 0.5, 0.5]},
        "fixed": {"translation": [0, 0, 0], "scale": [0.75, 0.75, 0.75]},
    },
    "mana_pill": {
        "thirdperson_righthand": {"rotation": [8, 15, 0], "translation": [0, 2.2, 0.6], "scale": [0.55, 0.55, 0.55]},
        "thirdperson_lefthand": {"rotation": [8, 15, 0], "translation": [0, 2.2, 0.6], "scale": [0.55, 0.55, 0.55]},
        "firstperson_righthand": {"rotation": [0, 15, 0], "translation": [0, 1.5, 0], "scale": [0.55, 0.55, 0.55]},
        "firstperson_lefthand": {"rotation": [0, 15, 0], "translation": [0, 1.5, 0], "scale": [0.55, 0.55, 0.55]},
        "ground": {"translation": [0, 2.0, 0], "scale": [0.5, 0.5, 0.5]},
        "fixed": {"translation": [0, 0, 0], "scale": [0.75, 0.75, 0.75]},
    },
    "spirit_snare": {
        "thirdperson_righthand": {"rotation": [12, 0, 0], "translation": [0, 2.5, 1.0], "scale": [0.55, 0.55, 0.55]},
        "thirdperson_lefthand": {"rotation": [12, 0, 0], "translation": [0, 2.5, 1.0], "scale": [0.55, 0.55, 0.55]},
        "firstperson_righthand": {"rotation": [18, 20, 0], "translation": [0, 2.2, 0], "scale": [0.55, 0.55, 0.55]},
        "firstperson_lefthand": {"rotation": [18, 20, 0], "translation": [0, 2.2, 0], "scale": [0.55, 0.55, 0.55]},
        "ground": {"translation": [0, 2.0, 0], "scale": [0.55, 0.55, 0.55]},
        "fixed": {"translation": [0, 0, 0], "scale": [1.0, 1.0, 1.0]},
    },
    "scout_totem": {
        "thirdperson_righthand": {"rotation": [6, 0, 0], "translation": [0, 2.0, 0.5], "scale": [0.6, 0.6, 0.6]},
        "thirdperson_lefthand": {"rotation": [6, 0, 0], "translation": [0, 2.0, 0.5], "scale": [0.6, 0.6, 0.6]},
        "firstperson_righthand": {"rotation": [0, 20, 0], "translation": [0, 1.0, 0], "scale": [0.58, 0.58, 0.58]},
        "firstperson_lefthand": {"rotation": [0, 20, 0], "translation": [0, 1.0, 0], "scale": [0.58, 0.58, 0.58]},
        "ground": {"translation": [0, 2.0, 0], "scale": [0.55, 0.55, 0.55]},
        "fixed": {"translation": [0, 0, 0], "scale": [1.0, 1.0, 1.0]},
    },
    "true_sight_charm": {
        "thirdperson_righthand": {"rotation": [0, 0, 0], "translation": [0, 2.0, 0.6], "scale": [0.55, 0.55, 0.55]},
        "thirdperson_lefthand": {"rotation": [0, 0, 0], "translation": [0, 2.0, 0.6], "scale": [0.55, 0.55, 0.55]},
        "firstperson_righthand": {"rotation": [0, 16, 0], "translation": [0, 1.0, 0], "scale": [0.55, 0.55, 0.55]},
        "firstperson_lefthand": {"rotation": [0, 16, 0], "translation": [0, 1.0, 0], "scale": [0.55, 0.55, 0.55]},
        "ground": {"translation": [0, 2.0, 0], "scale": [0.55, 0.55, 0.55]},
        "fixed": {"translation": [0, 0, 0], "scale": [0.85, 0.85, 0.85]},
    },
}

BUILDERS = {
    "blood_pill": build_blood_pill,
    "mana_pill": build_mana_pill,
    "spirit_snare": build_spirit_snare,
    "scout_totem": build_scout_totem,
    "true_sight_charm": build_true_sight_charm,
}


def write_item_def(item_id: str) -> None:
    item_def = {
        "model": {
            "type": "minecraft:select",
            "property": "minecraft:display_context",
            "cases": [
                {
                    "when": ["gui"],
                    "model": {
                        "type": "minecraft:model",
                        "model": f"myriad:item/{item_id}",
                    },
                }
            ],
            "fallback": {
                "type": "minecraft:model",
                "model": f"myriad:item/{item_id}_3d",
            },
        }
    }
    (ITEMS_DIR / f"{item_id}.json").write_text(json.dumps(item_def, indent=2) + "\n", encoding="utf-8")


def export_spec_and_bbmodel(item_id: str, elements: list[dict], atlas_png_b64: str) -> None:
    """Author a schema-valid asset_spec, run generate_bbmodel.py, and embed the 256x256 pixel atlas."""
    ART_DIR.mkdir(parents=True, exist_ok=True)
    parts = []
    for idx, el in enumerate(elements):
        fx, fy, fz = el["from"]
        tx, ty, tz = el["to"]
        size = [round(tx - fx, 3), round(ty - fy, 3), round(tz - fz, 3)]
        pos = [round(fx - 8.0, 3), round(fy, 3), round(fz - 8.0, 3)]
        faces_px = {}
        for fname, fdata in el["faces"].items():
            # Convert MC 0..16 UV to 0..ATLAS_W/H pixel UV for Blockbench
            faces_px[fname] = {
                "uv": [
                    round(v * ((ATLAS_W if i % 2 == 0 else ATLAS_H) / 16.0), 3)
                    for i, v in enumerate(fdata["uv"])
                ]
            }
        part: dict = {
            "id": f"part_{idx:02d}",
            "size": size,
            "pos": pos,
            "uv_mode": "per_face",
            "faces": faces_px,
            "preserve_subgrid": True,
        }
        if "rotation" in el:
            rot = el["rotation"]
            ax = rot["axis"]
            ang = rot["angle"]
            ox, oy, oz = rot["origin"]
            part["pivot"] = [round(ox - 8.0, 3), round(oy, 3), round(oz - 8.0, 3)]
            part["rot"] = [
                ang if ax == "x" else 0.0,
                ang if ax == "y" else 0.0,
                ang if ax == "z" else 0.0,
            ]
        parts.append(part)

    spec = {
        "meta": {"name": item_id},
        "target": "item",
        "atlas": {"width": ATLAS_W, "height": ATLAS_H},
        "parts": parts,
    }
    spec_path = ART_DIR / f"{item_id}.spec.json"
    bb_path = ART_DIR / f"{item_id}.bbmodel"
    spec_path.write_text(json.dumps(spec, indent=2) + "\n", encoding="utf-8")

    subprocess.run(
        [sys.executable, str(GENERATOR), str(spec_path), "-o", str(bb_path), "--preserve-subgrid", "--no-texture"],
        check=True,
    )

    # Embed our deterministic 256x256 pixel-art atlas into the generated .bbmodel
    bb = json.loads(bb_path.read_text(encoding="utf-8"))
    bb["textures"] = [
        {
            "id": "0",
            "name": "supply_3d_atlas.png",
            "folder": "",
            "namespace": "myriad",
            "mode": "bitmap",
            "saved": False,
            "internal": True,
            "width": ATLAS_W,
            "height": ATLAS_H,
            "uv_width": ATLAS_W,
            "uv_height": ATLAS_H,
            "source": f"data:image/png;base64,{atlas_png_b64}",
        }
    ]
    for elem in bb.get("elements", []):
        for fdata in elem.get("faces", {}).values():
            fdata["texture"] = 0
    bb_path.write_text(json.dumps(bb, indent=2) + "\n", encoding="utf-8")


def main() -> None:
    atlas = paint_atlas()
    atlas.save(TEX_OUT)
    buf = io.BytesIO()
    atlas.save(buf, format="PNG")
    atlas_b64 = base64.b64encode(buf.getvalue()).decode("ascii")
    print(f"Saved atlas {TEX_OUT} ({atlas.size})")

    for item_id, builder in BUILDERS.items():
        elements = builder()
        export_spec_and_bbmodel(item_id, elements, atlas_b64)
        model = {
            "texture_size": [ATLAS_W, ATLAS_H],
            "textures": {
                "0": "myriad:item/supply_3d_atlas",
                "particle": f"myriad:item/{item_id}",
            },
            "elements": elements,
            "display": DISPLAY_PRESETS[item_id],
        }
        model_path = MODELS_DIR / f"{item_id}_3d.json"
        model_path.write_text(json.dumps(model, indent=2) + "\n", encoding="utf-8")
        write_item_def(item_id)
        print(f"Generated art_source/supplies/{item_id}.bbmodel + {model_path.name} ({len(elements)} elements) + items/{item_id}.json")


if __name__ == "__main__":
    main()
