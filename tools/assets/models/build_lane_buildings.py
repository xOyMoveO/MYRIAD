#!/usr/bin/env python
"""Generate the reworked MYRIAD 'Astrolabe Boundary-Stone' (星枢界石构装) defense towers
(Tiers 1-3 x Guardian/Destruction) and Base Crystals (Guardian/Destruction):

Reproducible pipeline per asset:
1. Build validated art_source/lane_rework/models/<name>.spec.json
2. Run .agents/skills/minecraft-ai-generate-bbmodel/scripts/generate_bbmodel.py
3. Paint deterministic 128x128 pixel-art material atlas and embed into .bbmodel
4. Export MC 26.3 item model JSON (EulerXYZRotation + light_emission) and item definition
5. Render isometric comparison previews for visual verification
"""
from __future__ import annotations

import base64
import io
import json
import math
import random
import subprocess
import sys
from pathlib import Path
from PIL import Image

ROOT = Path(__file__).resolve().parents[3]
GENERATOR = ROOT / ".agents/skills/minecraft-ai-generate-bbmodel/scripts/generate_bbmodel.py"
ART_DIR = ROOT / "art_source/lane_rework/models"
PREVIEW_DIR = ROOT / "art_source/lane_rework/previews"
ASSETS = ROOT / "src/main/resources/assets/myriad"

ATLAS_W = 128
ATLAS_H = 128


# ---------------------------------------------------------------------------
# 3x3 Rotation helpers matching JOML Matrix4f.rotationZYX(rz, ry, rx)
# = Rz(z) * Ry(y) * Rx(x), identical in MC 26.3 EulerXYZRotation & Blockbench.
# ---------------------------------------------------------------------------
def mat_mul(a: list[list[float]], b: list[list[float]]) -> list[list[float]]:
    return [
        [sum(a[i][k] * b[k][j] for k in range(3)) for j in range(3)]
        for i in range(3)
    ]


def rot_x(deg: float) -> list[list[float]]:
    r = math.radians(deg)
    c, s = math.cos(r), math.sin(r)
    return [[1.0, 0.0, 0.0], [0.0, c, -s], [0.0, s, c]]


def rot_y(deg: float) -> list[list[float]]:
    r = math.radians(deg)
    c, s = math.cos(r), math.sin(r)
    return [[c, 0.0, s], [0.0, 1.0, 0.0], [-s, 0.0, c]]


def rot_z(deg: float) -> list[list[float]]:
    r = math.radians(deg)
    c, s = math.cos(r), math.sin(r)
    return [[c, -s, 0.0], [s, c, 0.0], [0.0, 0.0, 1.0]]


def euler_zyx_deg(m: list[list[float]]) -> list[float]:
    sy = max(-1.0, min(1.0, -m[2][0]))
    y = math.asin(sy)
    if abs(math.cos(y)) > 1e-6:
        x = math.atan2(m[2][1], m[2][2])
        z = math.atan2(m[1][0], m[0][0])
    else:
        x = math.atan2(-m[1][2], m[1][1])
        z = 0.0
    return [round(math.degrees(x), 3), round(math.degrees(y), 3), round(math.degrees(z), 3)]


def mat_vec(m: list[list[float]], v: tuple[float, float, float]) -> tuple[float, float, float]:
    return (
        m[0][0] * v[0] + m[0][1] * v[1] + m[0][2] * v[2],
        m[1][0] * v[0] + m[1][1] * v[1] + m[1][2] * v[2],
        m[2][0] * v[0] + m[2][1] * v[1] + m[2][2] * v[2],
    )


# ---------------------------------------------------------------------------
# Atlas tiles (128x128 = 8x8 grid of 16x16 pixel-art material tiles)
# ---------------------------------------------------------------------------
TILES = {
    "stone_base": (0, 0),
    "stone_pillar": (1, 0),
    "stone_dark": (2, 0),
    "stone_deck": (3, 0),
    "stone_deck_dual": (4, 0),
    "stone_claw": (5, 0),
    "stone_wing": (6, 0),
    "stone_cracked": (7, 0),
    "metal_band": (0, 1),
    "metal_ring": (1, 1),
    "metal_cap": (2, 1),
    "metal_sovereign": (3, 1),
    "metal_node": (4, 1),
    "crystal_bright": (0, 2),
    "crystal_mid": (1, 2),
    "crystal_deep": (2, 2),
    "crystal_core": (3, 2),
    "crystal_well": (4, 2),
}


def tile_uv(name: str) -> list[int]:
    col, row = TILES[name]
    return [col * 16, row * 16, col * 16 + 16, row * 16 + 16]


def face_uniform(tile: str) -> dict[str, dict[str, list[int]]]:
    uv = tile_uv(tile)
    return {d: {"uv": uv} for d in ("north", "south", "east", "west", "up", "down")}


def face_top_side(top_tile: str, side_tile: str, bottom_tile: str | None = None) -> dict[str, dict[str, list[int]]]:
    t = tile_uv(top_tile)
    s = tile_uv(side_tile)
    b = tile_uv(bottom_tile or side_tile)
    return {
        "north": {"uv": s},
        "south": {"uv": s},
        "east": {"uv": s},
        "west": {"uv": s},
        "up": {"uv": t},
        "down": {"uv": b},
    }


def face_crystal() -> dict[str, dict[str, list[int]]]:
    b = tile_uv("crystal_bright")
    m = tile_uv("crystal_mid")
    d = tile_uv("crystal_deep")
    return {
        "north": {"uv": b},
        "east": {"uv": m},
        "south": {"uv": m},
        "west": {"uv": d},
        "up": {"uv": b},
        "down": {"uv": d},
    }


# ---------------------------------------------------------------------------
# Deterministic 128x128 pixel-art atlas painter
# ---------------------------------------------------------------------------
def _lerp(c1: tuple[int, int, int], c2: tuple[int, int, int], t: float) -> tuple[int, int, int]:
    t = max(0.0, min(1.0, t))
    return (
        int(round(c1[0] + (c2[0] - c1[0]) * t)),
        int(round(c1[1] + (c2[1] - c1[1]) * t)),
        int(round(c1[2] + (c2[2] - c1[2]) * t)),
    )


PALETTES = {
    "blue": {
        "stone_shadow": (22, 33, 44),
        "stone_dark": (30, 44, 57),
        "stone_mid": (43, 62, 78),
        "stone_light": (62, 87, 106),
        "stone_hi": (86, 117, 138),
        "metal_shadow": (86, 61, 26),
        "metal_dark": (132, 95, 39),
        "metal_mid": (184, 139, 58),
        "metal_light": (228, 186, 86),
        "metal_hi": (255, 240, 178),
        "sov_mid": (212, 166, 64),
        "sov_hi": (255, 247, 198),
        "crys_deep": (28, 102, 162),
        "crys_mid": (62, 164, 224),
        "crys_bright": (136, 222, 255),
        "crys_hi": (235, 253, 255),
        "fissure": (72, 198, 242),
    },
    "red": {
        "stone_shadow": (21, 16, 28),
        "stone_dark": (34, 27, 43),
        "stone_mid": (49, 40, 61),
        "stone_light": (68, 56, 83),
        "stone_hi": (92, 77, 109),
        "metal_shadow": (38, 28, 35),
        "metal_dark": (74, 46, 44),
        "metal_mid": (122, 66, 48),
        "metal_light": (168, 92, 60),
        "metal_hi": (216, 136, 86),
        "sov_mid": (144, 76, 52),
        "sov_hi": (234, 154, 96),
        "crys_deep": (134, 22, 24),
        "crys_mid": (214, 44, 34),
        "crys_bright": (255, 114, 58),
        "crys_hi": (255, 238, 178),
        "fissure": (255, 92, 44),
    },
}


def paint_building_atlas(faction: str) -> bytes:
    p = PALETTES[faction]
    is_red = faction == "red"
    rng = random.Random(4207 if not is_red else 9133)
    img = Image.new("RGBA", (ATLAS_W, ATLAS_H), (*p["stone_dark"], 255))
    px = img.load()

    def put_tile(name: str, fn):
        col, row = TILES[name]
        ox, oy = col * 16, row * 16
        for y in range(16):
            for x in range(16):
                px[ox + x, oy + y] = (*fn(x, y), 255)

    # Pre-baked deterministic noise tables
    noise = [[rng.random() for _ in range(16)] for _ in range(16)]

    # 1. stone_base: stepped masonry slab with crisp bevel + optional glowing ember crack on red
    def f_stone_base(x: int, y: int):
        edge = min(x, 15 - x, y, 15 - y)
        if edge == 0:
            return p["stone_shadow"]
        if edge == 1:
            return p["stone_hi"] if (y == 1 or x == 1) else p["stone_dark"]
        n = noise[y][x]
        base = _lerp(p["stone_dark"], p["stone_mid"], 0.45 + 0.45 * n)
        if y in (7, 8) and x % 8 == 0:
            base = p["stone_shadow"]
        if is_red and ((x == 4 and 4 <= y <= 10) or (y == 10 and 4 <= x <= 8) or (x == 11 and 3 <= y <= 7)):
            return p["fissure"] if (x + y) % 2 == 0 else p["crys_deep"]
        if not is_red and (y == 7 and 3 <= x <= 12):
            return p["stone_light"]
        return base

    # 2. stone_pillar: vertical fluted ink-stone column
    def f_stone_pillar(x: int, y: int):
        if x in (0, 15) or y in (0, 15):
            return p["stone_shadow"]
        if x in (1, 14):
            return p["stone_hi"] if x == 1 else p["stone_light"]
        if x in (5, 10):
            return p["stone_dark"]
        if 6 <= x <= 9:
            return _lerp(p["stone_mid"], p["stone_light"], 0.35 + 0.35 * noise[y][x])
        if is_red and ((x == 3 and 5 <= y <= 11) or (x == 12 and 3 <= y <= 8)):
            return p["fissure"]
        return _lerp(p["stone_dark"], p["stone_mid"], 0.4 + 0.4 * noise[y][x])

    # 3. stone_dark: deep recessed structural stone
    def f_stone_dark(x: int, y: int):
        edge = min(x, 15 - x, y, 15 - y)
        if edge == 0:
            return p["stone_shadow"]
        return _lerp(p["stone_shadow"], p["stone_dark"], 0.4 + 0.5 * noise[y][x])

    # 4. stone_deck: dark stone deck with crisp inlaid glowing geometric circuit line
    def f_stone_deck(x: int, y: int):
        edge = min(x, 15 - x, y, 15 - y)
        if edge == 0:
            return p["stone_shadow"]
        if edge == 1:
            return p["stone_light"]
        # Geometric octagonal/square glowing circuit groove
        if (edge == 3 and 3 <= x <= 12 and 3 <= y <= 12) or (x in (7, 8) and edge <= 5) or (y in (7, 8) and edge <= 5):
            if edge == 3 and (x in (3, 12) and y in (3, 12)):
                return p["crys_hi"]
            return p["crys_bright"] if (x + y) % 3 != 0 else p["crys_mid"]
        if edge == 4:
            return p["stone_shadow"]
        return _lerp(p["stone_dark"], p["stone_mid"], 0.4 + 0.35 * noise[y][x])

    # 5. stone_deck_dual: dual concentric glowing circuit deck (Tier 3 & Base Crystal)
    def f_stone_deck_dual(x: int, y: int):
        edge = min(x, 15 - x, y, 15 - y)
        if edge == 0:
            return p["stone_shadow"]
        if edge == 1:
            return p["stone_hi"]
        if edge in (2, 5):
            return p["crys_bright"] if (x + y) % 2 == 0 else p["crys_mid"]
        if edge in (3, 6):
            return p["stone_shadow"]
        if (x in (7, 8) or y in (7, 8)) and edge >= 2:
            return p["crys_hi"] if edge == 5 else p["crys_mid"]
        return _lerp(p["stone_dark"], p["stone_mid"], 0.35 + 0.35 * noise[y][x])

    # 6. stone_claw: dark stone claw with beveled bright edge and inner luminous channel
    def f_stone_claw(x: int, y: int):
        if x in (0, 15) or y in (0, 15):
            return p["stone_shadow"]
        if x == 1 or y == 1:
            return p["stone_hi"]
        if x == 14:
            return p["metal_light"]
        if x in (7, 8) and 2 <= y <= 13:
            return p["crys_mid"] if not is_red else p["fissure"]
        return _lerp(p["stone_dark"], p["stone_mid"], 0.4 + 0.4 * noise[y][x])

    # 7. stone_wing: floating wing blade with carved bevel & bronze-gold outer edge
    def f_stone_wing(x: int, y: int):
        if x in (0, 15) or y in (0, 15):
            return p["stone_shadow"]
        if x in (1, 2):
            return p["metal_light"] if x == 1 else p["metal_mid"]
        if x == 14:
            return p["stone_hi"]
        if x == 6 and 2 <= y <= 13:
            return p["crys_bright"]
        return _lerp(p["stone_dark"], p["stone_mid"], 0.35 + 0.45 * noise[y][x])

    # 8. stone_cracked: deep volcanic slate with restrained glowing ember veins (not loud stripes)
    def f_stone_cracked(x: int, y: int):
        if x in (0, 15) or y in (0, 15):
            return p["stone_shadow"]
        if x in (1, 14):
            return p["stone_hi"] if x == 1 else p["stone_light"]
        if is_red:
            # Fine jagged magma fissures confined to small sections of the pillar
            if (x == 4 and 4 <= y <= 7) or (x == 5 and 7 <= y <= 9) or (x == 11 and 9 <= y <= 12) or (x == 10 and 12 <= y <= 13):
                return p["fissure"] if (x + y) % 2 == 0 else p["crys_mid"]
            if (x == 5 and y == 6) or (x == 10 and y == 11):
                return p["crys_deep"]
        else:
            if x in (7, 8) and 3 <= y <= 12:
                return p["stone_light"]
        return _lerp(p["stone_dark"], p["stone_mid"], 0.35 + 0.42 * noise[y][x])

    # 9. metal_band: antique bronze / scorched dark-copper clamp band with bevel & rivets
    def f_metal_band(x: int, y: int):
        if y in (0, 15) or x in (0, 15):
            return p["metal_shadow"]
        if y in (1, 14):
            return p["metal_hi"] if y == 1 else p["metal_dark"]
        if y in (7, 8):
            return p["metal_light"] if x % 4 != 0 else p["metal_hi"]
        if y in (4, 11) and x in (3, 7, 11):
            return p["metal_shadow"]
        return _lerp(p["metal_dark"], p["metal_mid"], 0.4 + 0.4 * noise[y][x])

    # 10. metal_ring: sleek astrolabe ring bar with engraved tick marks
    def f_metal_ring(x: int, y: int):
        if y in (0, 15):
            return p["metal_shadow"]
        if y in (1, 2):
            return p["metal_hi"] if y == 2 else p["metal_light"]
        if y in (13, 14):
            return p["metal_dark"]
        if x % 4 == 0 and 5 <= y <= 10:
            return p["metal_shadow"]
        return _lerp(p["metal_mid"], p["metal_light"], 0.45 + 0.35 * math.sin(x * 0.5))

    # 11. metal_cap: bright metallic cap/finial plate
    def f_metal_cap(x: int, y: int):
        edge = min(x, 15 - x, y, 15 - y)
        if edge == 0:
            return p["metal_shadow"]
        if edge == 1:
            return p["metal_hi"] if (x == 1 or y == 1) else p["metal_dark"]
        return _lerp(p["metal_mid"], p["metal_hi"], 0.35 + 0.45 * (1.0 - (x + y) / 30.0))

    # 12. metal_sovereign: high-prestige sovereign gold / bright forged copper
    def f_metal_sovereign(x: int, y: int):
        edge = min(x, 15 - x, y, 15 - y)
        if edge == 0:
            return p["metal_shadow"]
        if edge == 1:
            return p["sov_hi"]
        if y in (7, 8) and x % 4 == 2:
            return p["sov_hi"]
        return _lerp(p["sov_mid"], p["sov_hi"], 0.3 + 0.4 * (1.0 - abs(y - 7.5) / 7.5))

    # 13. metal_node: metallic collar studded with luminous crystal node
    def f_metal_node(x: int, y: int):
        d = math.hypot(x - 7.5, y - 7.5)
        if d <= 2.4:
            return p["crys_hi"]
        if d <= 4.2:
            return p["crys_bright"]
        if d <= 5.4:
            return p["metal_shadow"]
        return f_metal_band(x, y)

    # 14-16. crystal facets (bright / mid / deep) with crisp diagonal crystalline sheen
    def f_crystal_bright(x: int, y: int):
        edge = min(x, 15 - x, y, 15 - y)
        if edge == 0:
            return p["crys_mid"]
        diag = abs((x - y) - 1)
        if diag <= 1:
            return p["crys_hi"]
        return _lerp(p["crys_bright"], p["crys_hi"], 0.25 + 0.4 * (1.0 - y / 15.0))

    def f_crystal_mid(x: int, y: int):
        edge = min(x, 15 - x, y, 15 - y)
        if edge == 0:
            return p["crys_deep"]
        if edge == 1 and (x == 1 or y == 1):
            return p["crys_bright"]
        return _lerp(p["crys_mid"], p["crys_bright"], 0.25 + 0.45 * noise[y][x])

    def f_crystal_deep(x: int, y: int):
        edge = min(x, 15 - x, y, 15 - y)
        if edge == 0:
            return p["crys_deep"]
        return _lerp(p["crys_deep"], p["crys_mid"], 0.25 + 0.4 * (1.0 - y / 15.0))

    # 17. crystal_core: vertical high-energy core column with white-hot center beam
    def f_crystal_core(x: int, y: int):
        dx = abs(x - 7.5) / 7.5
        if dx < 0.28:
            return p["crys_hi"]
        if dx < 0.62:
            return _lerp(p["crys_bright"], p["crys_hi"], 0.35 * math.sin(y * 0.7) + 0.35)
        return _lerp(p["crys_mid"], p["crys_bright"], 0.5)

    # 18. crystal_well: concentric glowing octagonal energy sanctuary well
    def f_crystal_well(x: int, y: int):
        d = max(abs(x - 7.5), abs(y - 7.5)) * 0.72 + (abs(x - 7.5) + abs(y - 7.5)) * 0.28
        if d < 2.2:
            return p["crys_hi"]
        if d < 3.4:
            return p["crys_bright"]
        if d < 4.5:
            return p["stone_dark"]
        if d < 5.6:
            return p["crys_mid"]
        if d < 6.8:
            return p["stone_shadow"]
        return p["metal_light"]

    for name, fn in [
        ("stone_base", f_stone_base),
        ("stone_pillar", f_stone_pillar),
        ("stone_dark", f_stone_dark),
        ("stone_deck", f_stone_deck),
        ("stone_deck_dual", f_stone_deck_dual),
        ("stone_claw", f_stone_claw),
        ("stone_wing", f_stone_wing),
        ("stone_cracked", f_stone_cracked),
        ("metal_band", f_metal_band),
        ("metal_ring", f_metal_ring),
        ("metal_cap", f_metal_cap),
        ("metal_sovereign", f_metal_sovereign),
        ("metal_node", f_metal_node),
        ("crystal_bright", f_crystal_bright),
        ("crystal_mid", f_crystal_mid),
        ("crystal_deep", f_crystal_deep),
        ("crystal_core", f_crystal_core),
        ("crystal_well", f_crystal_well),
    ]:
        put_tile(name, fn)

    buf = io.BytesIO()
    img.save(buf, format="PNG", optimize=False)
    return buf.getvalue()


# ---------------------------------------------------------------------------
# Geometry builder helpers (centered X,Z around 0; exact Y)
# ---------------------------------------------------------------------------
class ModelBuilder:
    def __init__(self, name: str, description: str):
        self.name = name
        self.description = description
        self.parts: list[dict] = []
        self.emissive: dict[str, int] = {}
        self._seen: set[str] = set()

    def add_box(
        self,
        pid: str,
        center: tuple[float, float, float],
        size: tuple[float, float, float],
        faces: dict,
        rot: list[float] | None = None,
        pivot: tuple[float, float, float] | None = None,
        light: int = 0,
    ):
        assert pid not in self._seen, f"Duplicate part id: {pid}"
        self._seen.add(pid)
        cx, cy, cz = center
        sx, sy, sz = size
        pos = [round(cx - sx / 2.0, 4), round(cy - sy / 2.0, 4), round(cz - sz / 2.0, 4)]
        part: dict = {
            "id": pid,
            "size": [round(sx, 4), round(sy, 4), round(sz, 4)],
            "pos": pos,
            "uv_mode": "per_face",
            "faces": faces,
        }
        if rot and any(abs(a) > 1e-4 for a in rot):
            p = pivot if pivot is not None else center
            part["pivot"] = [round(p[0], 4), round(p[1], 4), round(p[2], 4)]
            part["rot"] = [round(a, 3) for a in rot]
        self.parts.append(part)
        if light > 0:
            self.emissive[pid] = light

    def add_oct_slab(
        self,
        prefix: str,
        y_bottom: float,
        height: float,
        span: float,
        top_tile: str,
        side_tile: str,
        light: int = 0,
    ):
        """Crisp axis-aligned beveled octagonal voxel slab with real vertical separation (zero Z-fighting)."""
        yc = y_bottom + height / 2.0
        mid = round(span * 0.80 * 2) / 2.0
        bar = round(span * 0.52 * 2) / 2.0
        self.add_box(
            f"{prefix}_c",
            (0.0, yc, 0.0),
            (mid, height, mid),
            face_top_side(top_tile, side_tile),
            light=light,
        )
        self.add_box(
            f"{prefix}_x",
            (0.0, yc, 0.0),
            (span, height - 0.08, bar),
            face_top_side(top_tile, side_tile),
            light=light,
        )
        self.add_box(
            f"{prefix}_z",
            (0.0, yc, 0.0),
            (bar, height - 0.16, span),
            face_top_side(top_tile, side_tile),
            light=light,
        )

    def add_astrolabe_ring(
        self,
        prefix: str,
        center: tuple[float, float, float],
        radius: float,
        thickness: float,
        depth: float,
        tilt_xyz: tuple[float, float, float],
        tile: str = "metal_ring",
        segments: int = 8,
        light: int = 0,
        node_every: int = 0,
    ):
        """Tilted blocky octagonal astrolabe ring using exact ZYX Euler decomposition."""
        tx, ty, tz = tilt_xyz
        ring_m = mat_mul(rot_z(tz), mat_mul(rot_y(ty), rot_x(tx)))
        seg_len = 2.0 * radius * math.tan(math.pi / segments) + thickness * 0.72
        cx, cy, cz = center
        for i in range(segments):
            ang = i * (360.0 / segments)
            rad = math.radians(ang)
            local_pos = (radius * math.cos(rad), 0.0, radius * math.sin(rad))
            wx, wy, wz = mat_vec(ring_m, local_pos)
            seg_m = mat_mul(ring_m, rot_y(-ang))
            euler = euler_zyx_deg(seg_m)
            use_node = node_every > 0 and (i % node_every == 0)
            seg_tile = "metal_node" if use_node else tile
            seg_light = max(light, 11) if use_node else light
            seg_depth = depth if i % 2 == 0 else round(depth - 0.05, 4)
            self.add_box(
                f"{prefix}_s{i}",
                (cx + wx, cy + wy, cz + wz),
                (thickness, seg_depth, seg_len),
                face_uniform(seg_tile),
                rot=euler,
                pivot=(cx + wx, cy + wy, cz + wz),
                light=seg_light,
            )

    def add_faceted_prism(
        self,
        prefix: str,
        center: tuple[float, float, float],
        width: float,
        height: float,
        star_layer: bool = False,
        light: int = 15,
    ):
        """Razor-sharp multi-stepped faceted vertical diamond-prism crystal."""
        cx, cy, cz = center
        # Equator diamond rotated 45 deg around Y
        self.add_box(
            f"{prefix}_eq",
            (cx, cy, cz),
            (width * 0.78, height * 0.28, width * 0.78),
            face_crystal(),
            rot=[0.0, 45.0, 0.0],
            light=light,
        )
        # Inner rotated octahedron facets for diagonal crystalline edges
        core_d = min(width * 0.66, height * 0.42)
        self.add_box(
            f"{prefix}_oct",
            (cx, cy, cz),
            (core_d, core_d, core_d),
            face_crystal(),
            rot=[45.0, 0.0, 45.0],
            light=light,
        )
        # Tapered 3-step upper and lower pyramid spires to a crisp needle tip
        tiers = [
            (0.20, 0.58, 0.22, 45.0),
            (0.35, 0.36, 0.18, 45.0),
            (0.45, 0.18, 0.14, 0.0),
        ]
        for sign, tag in [(1.0, "up"), (-1.0, "dn")]:
            for idx, (y_frac, w_frac, h_frac, ry) in enumerate(tiers):
                w_step = max(0.5, width * w_frac)
                h_step = max(0.5, height * h_frac)
                self.add_box(
                    f"{prefix}_{tag}{idx}",
                    (cx, cy + sign * height * y_frac, cz),
                    (w_step, h_step, w_step),
                    face_crystal(),
                    rot=[0.0, ry, 0.0] if ry else None,
                    light=light,
                )
        if star_layer:
            self.add_box(
                f"{prefix}_star_x",
                (cx, cy, cz),
                (width * 1.15, width * 0.38, width * 0.38),
                face_crystal(),
                rot=[45.0, 0.0, 0.0],
                light=light,
            )
            self.add_box(
                f"{prefix}_star_z",
                (cx, cy, cz),
                (width * 0.38, width * 0.38, width * 1.15),
                face_crystal(),
                rot=[0.0, 0.0, 45.0],
                light=light,
            )

    def to_spec(self) -> dict:
        return {
            "meta": {
                "name": self.name,
                "schema_version": 1,
                "description": self.description,
            },
            "target": "item",
            "atlas": {"width": ATLAS_W, "height": ATLAS_H, "regions": []},
            "parts": self.parts,
        }


# ---------------------------------------------------------------------------
# Defense Tower Builder (Tiers 1, 2, 3) — 3x8x3 world blocks
# Model Y spans [-13.333 .. +29.333], beam muzzle Y_world=7.0 -> y=24.0
# ---------------------------------------------------------------------------
def build_tower(name: str, tier: int, faction: str) -> tuple[dict, dict[str, int]]:
    mb = ModelBuilder(
        name,
        f"MYRIAD Tier {tier} {faction} Astrolabe Boundary-Stone Defense Tower (3x8x3 blocks, Y=7 beam muzzle).",
    )
    deck_tile = "stone_deck_dual" if tier == 3 else "stone_deck"
    ring_tile = "metal_sovereign" if tier == 3 else "metal_ring"
    cap_tile = "metal_sovereign" if tier == 3 else "metal_cap"
    pillar_tile = "stone_cracked" if faction == "red" and tier >= 2 else "stone_pillar"

    # ---- 1. BASE PEDESTAL (y = -13.333 .. -3.6) ----
    base_span = 12.6 if tier == 1 else (13.2 if tier == 2 else 14.0)
    mb.add_oct_slab("base_lower", -13.333, 2.5, base_span, deck_tile, "stone_base")
    mb.add_oct_slab("base_mid", -10.833, 2.3, base_span - 2.2, deck_tile, "stone_base")
    # Glowing inlaid ground trim ring on lower pedestal
    mb.add_box("base_glow_rim", (0.0, -10.75, 0.0), (base_span - 1.2, 0.28, base_span - 1.2), face_uniform("crystal_mid"), rot=[0.0, 45.0, 0.0], light=11)
    # Central pedestal plinth & collar
    plinth_w = 7.6 if tier < 3 else 8.4
    mb.add_box("base_plinth", (0.0, -6.5, 0.0), (plinth_w, 4.1, plinth_w), face_top_side("stone_dark", "stone_base"))
    mb.add_box("base_collar", (0.0, -4.0, 0.0), (plinth_w + 0.9, 1.1, plinth_w + 0.9), face_uniform("metal_band"))

    if tier == 2:
        # Four short corner plinth pillars capped in bronze (matches concept T2)
        for idx, (sx, sz) in enumerate([(-1, -1), (1, -1), (1, 1), (-1, 1)]):
            px, pz = sx * 4.5, sz * 4.5
            mb.add_box(f"t2_post_{idx}", (px, -7.8, pz), (1.7, 5.6, 1.7), face_top_side("stone_dark", "stone_pillar"))
            mb.add_box(f"t2_post_cap_{idx}", (px, -4.75, pz), (2.0, 0.75, 2.0), face_uniform("metal_cap"))
    elif tier == 3:
        # Four heavy angled citadel buttress fins on the cardinal sides (matches concept T3)
        for idx, ang in enumerate([0.0, 90.0, 180.0, 270.0]):
            rad = math.radians(ang)
            fx, fz = math.cos(rad) * 4.6, math.sin(rad) * 4.6
            m = mat_mul(rot_y(-ang), rot_z(18.0))
            mb.add_box(
                f"t3_buttress_{idx}",
                (fx, -7.6, fz),
                (2.4, 9.4, 2.1),
                face_top_side(cap_tile, "stone_wing"),
                rot=euler_zyx_deg(m),
            )
            mb.add_box(
                f"t3_buttress_foot_{idx}",
                (math.cos(rad) * 5.8, -11.4, math.sin(rad) * 5.8),
                (2.2, 3.6, 2.4),
                face_top_side("metal_cap", "stone_base"),
                rot=[0.0, -ang, 0.0],
            )

    # ---- 2. CENTRAL SHAFT (y = -3.45 .. +16.4) ----
    # Inner glowing crystal energy column visible through the four side slits
    core_w = 2.7 if tier == 1 else (3.0 if tier == 2 else 3.8)
    mb.add_box("shaft_energy_core", (0.0, 6.2, 0.0), (core_w, 19.2, core_w), face_uniform("crystal_core"), light=14 if tier < 3 else 15)
    # Recessed dark backing column
    mb.add_box("shaft_inner_spine", (0.0, 6.2, 0.0), (core_w - 0.6, 18.8, core_w - 0.6), face_uniform("stone_dark"))

    # Four corner boundary-stone pillars (leaving glowing vertical slits on N/S/E/W)
    p_off = 2.15 if tier < 3 else 2.45
    p_w = 2.05 if tier < 3 else 2.2
    for idx, (sx, sz) in enumerate([(-1, -1), (1, -1), (1, 1), (-1, 1)]):
        mb.add_box(
            f"shaft_pillar_{idx}",
            (sx * p_off, 6.0, sz * p_off),
            (p_w, 18.9, p_w),
            face_top_side("stone_dark", pillar_tile),
        )

    if tier == 1:
        # Mid-shaft metallic clamp band
        mb.add_box("shaft_mid_clamp", (0.0, 6.0, 0.0), (6.9, 1.5, 6.9), face_uniform("metal_band"))
    elif tier == 2:
        # Floating horizontal octagonal bronze astrolabe halo ring around mid-shaft
        mb.add_astrolabe_ring(
            "shaft_halo",
            (0.0, 6.2, 0.0),
            radius=5.25,
            thickness=1.05,
            depth=1.1,
            tilt_xyz=(0.0, 0.0, 0.0),
            tile="metal_ring",
            segments=8,
            node_every=2,
        )
    elif tier == 3:
        # Four sleek vertical boundary-stone wing blades flanking the 4 corners + bright inner core
        for idx, (sx, sz) in enumerate([(-1, -1), (1, -1), (1, 1), (-1, 1)]):
            ang = math.degrees(math.atan2(sz, sx))
            mb.add_box(
                f"t3_wing_{idx}",
                (sx * 3.85, 6.2, sz * 3.85),
                (1.15, 14.2, 2.15),
                face_top_side(cap_tile, "stone_wing"),
                rot=[0.0, -ang, 0.0],
            )
            mb.add_box(
                f"t3_wing_trim_{idx}",
                (sx * 4.45, 6.2, sz * 4.45),
                (0.45, 13.0, 0.8),
                face_uniform(cap_tile),
                rot=[0.0, -ang, 0.0],
            )

    # Upper neck cornice & luminous horizontal seam right beneath the open crown
    neck_w = 7.4 if tier < 3 else 8.2
    mb.add_box("neck_band_low", (0.0, 15.2, 0.0), (neck_w, 1.1, neck_w), face_uniform(cap_tile if tier == 3 else "metal_band"))
    mb.add_box("neck_glow_seam", (0.0, 16.0, 0.0), (neck_w - 0.5, 0.55, neck_w - 0.5), face_uniform("crystal_bright"), light=13)
    mb.add_box("neck_band_hi", (0.0, 16.7, 0.0), (neck_w + 0.5, 1.0, neck_w + 0.5), face_uniform(cap_tile if tier == 3 else "metal_band"))

    # ---- 3. OPEN CROWN & FLOATING PRISM CORE (y = 17.2 .. 29.2, core center at y = 24.0) ----
    # Open stone cradle floor
    mb.add_oct_slab("crown_cradle", 17.1, 1.2, 7.2 if tier < 3 else 7.8, "stone_dark", "stone_base")

    # Four upward-reaching stone-and-metal claw prongs on the 4 diagonals (45, 135, 225, 315)
    prong_r = 4.65 if tier < 3 else 5.05
    prong_top = 28.4 if tier < 3 else 29.1
    for idx, ang in enumerate([45.0, 135.0, 225.0, 315.0]):
        rad = math.radians(ang)
        cx_in, cz_in = math.cos(rad) * 3.55, math.sin(rad) * 3.55
        cx_out, cz_out = math.cos(rad) * prong_r, math.sin(rad) * prong_r
        # Elbow flaring outward
        m_elbow = mat_mul(rot_y(-ang), rot_z(-34.0))
        mb.add_box(
            f"prong_elbow_{idx}",
            (cx_in + math.cos(rad) * 0.5, 18.9, cz_in + math.sin(rad) * 0.5),
            (1.65, 3.3, 1.85),
            face_uniform("stone_claw"),
            rot=euler_zyx_deg(m_elbow),
        )
        # Main vertical claw blade
        blade_h = 6.9 if tier < 3 else 7.4
        mb.add_box(
            f"prong_arm_{idx}",
            (cx_out, 20.1 + blade_h / 2.0, cz_out),
            (1.55, blade_h, 1.85),
            face_top_side(cap_tile, "stone_claw"),
            rot=[0.0, -ang, 0.0],
        )
        # Inner metallic accent edge facing the floating crystal
        mb.add_box(
            f"prong_trim_{idx}",
            (math.cos(rad) * (prong_r - 0.85), 20.34 + blade_h / 2.0, math.sin(rad) * (prong_r - 0.85)),
            (0.45, blade_h - 0.6, 1.15),
            face_uniform(cap_tile),
            rot=[0.0, -ang, 0.0],
        )
        # Inward-tapering metallic finial tip (open sky above center!)
        m_tip = mat_mul(rot_y(-ang), rot_z(24.0))
        mb.add_box(
            f"prong_tip_{idx}",
            (math.cos(rad) * (prong_r - 0.45), prong_top - 0.7, math.sin(rad) * (prong_r - 0.45)),
            (1.15, 2.3, 1.35),
            face_uniform(cap_tile),
            rot=euler_zyx_deg(m_tip),
        )

    # Floating Faceted Prism Core centered EXACTLY at y = 24.0 (Y_world = 7.0 beam muzzle!)
    core_center = (0.0, 24.0, 0.0)
    if tier == 1:
        mb.add_faceted_prism("prism", core_center, width=3.1, height=5.0, star_layer=False, light=15)
        mb.add_astrolabe_ring("ring_a", core_center, radius=3.35, thickness=0.58, depth=0.58, tilt_xyz=(28.0, 12.0, 26.0), tile=ring_tile)
        mb.add_astrolabe_ring("ring_b", core_center, radius=3.55, thickness=0.55, depth=0.55, tilt_xyz=(-26.0, -32.0, -24.0), tile=ring_tile)
    elif tier == 2:
        mb.add_faceted_prism("prism", core_center, width=3.4, height=5.4, star_layer=False, light=15)
        mb.add_astrolabe_ring("ring_a", core_center, radius=3.55, thickness=0.60, depth=0.60, tilt_xyz=(30.0, 15.0, 28.0), tile=ring_tile)
        mb.add_astrolabe_ring("ring_b", core_center, radius=3.75, thickness=0.56, depth=0.56, tilt_xyz=(-28.0, -35.0, -24.0), tile=ring_tile)
        # 4 orbiting micro-crystal shards around the crown
        for idx, (ang, dy) in enumerate([(0.0, 1.6), (90.0, -1.3), (180.0, 1.4), (270.0, -1.5)]):
            rad = math.radians(ang)
            mb.add_box(
                f"shard_{idx}",
                (math.cos(rad) * 4.15, 24.0 + dy, math.sin(rad) * 4.15),
                (0.72, 1.15, 0.72),
                face_crystal(),
                rot=[25.0, ang, 30.0],
                light=14,
            )
    else:  # Tier 3 sovereign crystal + triple astrolabe rings
        mb.add_faceted_prism("prism", core_center, width=3.65, height=5.7, star_layer=True, light=15)
        mb.add_astrolabe_ring("ring_a", core_center, radius=3.75, thickness=0.62, depth=0.62, tilt_xyz=(32.0, 10.0, 26.0), tile=ring_tile)
        mb.add_astrolabe_ring("ring_b", core_center, radius=3.95, thickness=0.58, depth=0.58, tilt_xyz=(-30.0, -40.0, -24.0), tile=ring_tile)
        mb.add_astrolabe_ring("ring_c", core_center, radius=4.15, thickness=0.54, depth=0.54, tilt_xyz=(64.0, 28.0, -18.0), tile=ring_tile)

    return mb.to_spec(), mb.emissive


# ---------------------------------------------------------------------------
# Base Crystal Builder — 4x5x4 world blocks
# Model Y spans [-2.0 .. +18.0], X,Z span [-7.8 .. +7.8]
# ---------------------------------------------------------------------------
def build_base_crystal(name: str, faction: str) -> tuple[dict, dict[str, int]]:
    mb = ModelBuilder(
        name,
        f"MYRIAD {faction} Astrolabe Boundary-Stone Base Crystal Sanctuary (4x5x4 blocks).",
    )
    pillar_tile = "stone_cracked" if faction == "red" else "stone_pillar"

    # ---- 1. BROAD OCTAGONAL SANCTUARY ALTAR BASE (y = -2.0 .. +3.4) ----
    mb.add_oct_slab("altar_step1", -2.0, 1.8, 15.0, "stone_deck", "stone_base")
    mb.add_oct_slab("altar_step2", -0.2, 1.8, 13.0, "stone_deck_dual", "stone_base")
    mb.add_oct_slab("altar_deck", 1.6, 1.4, 11.0, "stone_deck_dual", "metal_band")
    # Glowing central sanctuary energy well (visibly proud above deck, framed by 4 non-overlapping golden bars)
    mb.add_box("altar_well", (0.0, 3.22, 0.0), (6.5, 0.44, 6.5), face_uniform("crystal_well"), light=14)
    for tag, (bx, bz, bw, bd) in [
        ("n", (0.0, -3.52, 7.6, 0.5)),
        ("s", (0.0, 3.52, 7.6, 0.5)),
        ("e", (3.52, 0.0, 0.5, 6.46)),
        ("w", (-3.52, 0.0, 0.5, 6.46)),
    ]:
        mb.add_box(f"altar_well_trim_{tag}", (bx, 3.28, bz), (bw, 0.52, bd), face_uniform("metal_sovereign"))

    # ---- 2. FOUR AXIS-ALIGNED CARDINAL GUARD PILLARS WITH MINI HOVERING CRYSTALS ----
    cardinals = [
        ("n", 0.0, -6.0, 0.0, -1.0),
        ("s", 0.0, 6.0, 0.0, 1.0),
        ("e", 6.0, 0.0, 1.0, 0.0),
        ("w", -6.0, 0.0, -1.0, 0.0),
    ]
    for tag, px, pz, nx, nz in cardinals:
        mb.add_box(f"guard_base_{tag}", (px, 0.45, pz), (2.6, 4.78, 2.6), face_top_side("metal_cap", "stone_base"))
        mb.add_box(f"guard_shaft_{tag}", (px, 4.75, pz), (2.0, 4.5, 2.0), face_top_side("stone_dark", pillar_tile))
        mb.add_box(f"guard_collar_{tag}", (px, 6.82, pz), (2.56, 0.78, 2.56), face_uniform("metal_sovereign"))
        # Cleanly protruding vertical glowing conduit on outward face of pillar (0.16 proud -> zero Z-fighting!)
        gx, gz = px + nx * 1.08, pz + nz * 1.08
        gw, gd = (0.32, 0.58) if abs(nx) > 0.5 else (0.58, 0.32)
        mb.add_box(f"guard_glow_{tag}", (gx, 4.75, gz), (gw, 3.4, gd), face_uniform("crystal_core"), light=14)
        # Mini sharp floating diamond crystal above each guard pillar
        mb.add_faceted_prism(f"guard_crystal_{tag}", (px, 9.0, pz), width=1.1, height=2.2, star_layer=False, light=14)

    # ---- 3. GIANT SUSPENDED NEXUS MONOLITH & GRAND ASTROLABE RINGS ----
    nexus_center = (0.0, 11.2, 0.0)
    mb.add_faceted_prism("nexus_monolith", nexus_center, width=5.2, height=12.4, star_layer=False, light=15)
    # Two grand intersecting tilted octagonal astrolabe rings
    mb.add_astrolabe_ring(
        "nexus_ring_a",
        nexus_center,
        radius=5.45,
        thickness=0.80,
        depth=0.78,
        tilt_xyz=(32.0, 18.0, 26.0),
        tile="metal_sovereign",
        segments=8,
    )
    mb.add_astrolabe_ring(
        "nexus_ring_b",
        nexus_center,
        radius=5.75,
        thickness=0.78,
        depth=0.76,
        tilt_xyz=(-30.0, -28.0, -24.0),
        tile="metal_sovereign",
        segments=8,
    )

    return mb.to_spec(), mb.emissive


# ---------------------------------------------------------------------------
# Export to MC 26.3 Item Model JSON + .bbmodel + preview
# ---------------------------------------------------------------------------
def restore_exact_geometry_and_resolve_zfighting(bbmodel: dict, spec: dict) -> None:
    """Restore exact un-snapped float geometry from spec (undoing generate_bbmodel.py's 0.5 snap)
    and deterministically resolve any remaining coplanar overlapping faces between boxes."""
    spec_by_id = {p["id"]: p for p in spec["parts"]}
    for el in bbmodel["elements"]:
        sp = spec_by_id.get(el["name"])
        if not sp:
            continue
        x, y, z = sp["pos"]
        sx, sy, sz = sp["size"]
        el["from"] = [round(x, 4), round(y, 4), round(z, 4)]
        el["to"] = [round(x + sx, 4), round(y + sy, 4), round(z + sz, 4)]
        if "pivot" in sp:
            el["origin"] = [round(v, 4) for v in sp["pivot"]]
        if "rot" in sp:
            el["rotation"] = [round(v, 3) for v in sp["rot"]]

    # Iterative coplanar face resolver for all pairs sharing the same rotation (including unrotated)
    els = bbmodel["elements"]
    eps = 0.035
    for _ in range(12):
        fixed = 0
        for i in range(len(els)):
            a = els[i]
            ra = tuple(round(v, 2) for v in a.get("rotation", [0.0, 0.0, 0.0]))
            af, at = a["from"], a["to"]
            for j in range(i + 1, len(els)):
                b = els[j]
                rb = tuple(round(v, 2) for v in b.get("rotation", [0.0, 0.0, 0.0]))
                if ra != rb:
                    continue
                if any(abs(v) > 1e-3 for v in ra) and a.get("origin") != b.get("origin"):
                    continue
                bf, bt = b["from"], b["to"]
                for axis in range(3):
                    o1, o2 = [k for k in range(3) if k != axis]
                    ov1 = min(at[o1], bt[o1]) - max(af[o1], bf[o1])
                    ov2 = min(at[o2], bt[o2]) - max(af[o2], bf[o2])
                    if ov1 > 0.005 and ov2 > 0.005:
                        if abs(af[axis] - bf[axis]) < 0.02:
                            bf[axis] = round(bf[axis] + eps, 4)
                            fixed += 1
                        if abs(at[axis] - bt[axis]) < 0.02:
                            bt[axis] = round(bt[axis] - eps, 4)
                            fixed += 1
        if fixed == 0:
            break

    # Hard assert: zero coplanar overlaps remain on axis-aligned boxes
    for i in range(len(els)):
        a = els[i]
        if any(abs(v) > 1e-3 for v in a.get("rotation", [0.0, 0.0, 0.0])):
            continue
        af, at = a["from"], a["to"]
        for j in range(i + 1, len(els)):
            b = els[j]
            if any(abs(v) > 1e-3 for v in b.get("rotation", [0.0, 0.0, 0.0])):
                continue
            bf, bt = b["from"], b["to"]
            for axis in range(3):
                o1, o2 = [k for k in range(3) if k != axis]
                ov1 = min(at[o1], bt[o1]) - max(af[o1], bf[o1])
                ov2 = min(at[o2], bt[o2]) - max(af[o2], bf[o2])
                if ov1 > 0.005 and ov2 > 0.005:
                    assert abs(af[axis] - bf[axis]) >= 0.02, f"Coplanar min {a['name']} vs {b['name']} axis={axis}"
                    assert abs(at[axis] - bt[axis]) >= 0.02, f"Coplanar max {a['name']} vs {b['name']} axis={axis}"


def export_mc_item_model(
    bbmodel: dict,
    emissive_map: dict[str, int],
    tex_rel: str,
    cubes: list[dict] | None = None,
    pivot_bb: tuple[float, float, float] | None = None,
) -> dict:
    w = bbmodel["resolution"]["width"]
    h = bbmodel["resolution"]["height"]
    dx, dy, dz = (8.0, 0.0, 8.0) if pivot_bb is None else (8.0 - pivot_bb[0], 8.0 - pivot_bb[1], 8.0 - pivot_bb[2])
    elements = []
    for cube in (bbmodel["elements"] if cubes is None else cubes):
        faces = {}
        for face, data in cube["faces"].items():
            u1, v1, u2, v2 = data["uv"]
            faces[face] = {
                "uv": [
                    round(u1 * 16.0 / w, 4),
                    round(v1 * 16.0 / h, 4),
                    round(u2 * 16.0 / w, 4),
                    round(v2 * 16.0 / h, 4),
                ],
                "texture": "#building",
            }
        elem: dict = {
            "name": cube["name"],
            "from": [round(cube["from"][0] + dx, 4), round(cube["from"][1] + dy, 4), round(cube["from"][2] + dz, 4)],
            "to": [round(cube["to"][0] + dx, 4), round(cube["to"][1] + dy, 4), round(cube["to"][2] + dz, 4)],
            "faces": faces,
        }
        rot = cube.get("rotation", [0.0, 0.0, 0.0])
        if any(abs(a) > 1e-4 for a in rot):
            orig = cube.get("origin", [0.0, 8.0, 0.0])
            elem["rotation"] = {
                "origin": [round(orig[0] + dx, 4), round(orig[1] + dy, 4), round(orig[2] + dz, 4)],
                "x": round(rot[0], 3),
                "y": round(rot[1], 3),
                "z": round(rot[2], 3),
            }
        light = emissive_map.get(cube["name"], 0)
        if light > 0:
            elem["light_emission"] = light
        elements.append(elem)

    # Hard check MC [-16, 32] bounds
    for el in elements:
        for key in ("from", "to"):
            for coord in el[key]:
                assert -16.0 <= coord <= 32.0, f"Element {el['name']} {key} out of MC bounds: {el[key]}"

    return {
        "format_version": "1.21.11",
        "credit": "Generated via tools/assets/models/build_lane_buildings.py",
        "ambientocclusion": True,
        "textures": {
            "building": tex_rel,
            "particle": "#building",
        },
        "elements": elements,
    }


def export_building_anim_layers(
    item_name: str,
    tier: int,
    bbmodel: dict,
    emissive_map: dict[str, int],
    tex_rel: str,
) -> list[str]:
    """Export static base + pivot-centered animated sub-models for client-side layered rendering."""
    all_cubes = bbmodel["elements"]
    if tier == 0:
        specs: list[tuple[str, tuple[float, float, float] | None, object]] = [
            ("core", (0.0, 11.2, 0.0), lambda n: n.startswith("nexus_monolith_")),
            ("ring_a", (0.0, 11.2, 0.0), lambda n: n.startswith("nexus_ring_a_")),
            ("ring_b", (0.0, 11.2, 0.0), lambda n: n.startswith("nexus_ring_b_")),
            ("guard_gem", (0.0, 9.0, -6.0), lambda n: n.startswith("guard_crystal_n_")),
        ]
        skip_from_base = lambda n: n.startswith("guard_crystal_")
    elif tier == 1:
        specs = [
            ("core", (0.0, 24.0, 0.0), lambda n: n.startswith("prism_")),
            ("ring_a", (0.0, 24.0, 0.0), lambda n: n.startswith("ring_a_")),
            ("ring_b", (0.0, 24.0, 0.0), lambda n: n.startswith("ring_b_")),
        ]
        skip_from_base = lambda n: False
    elif tier == 2:
        specs = [
            ("core", (0.0, 24.0, 0.0), lambda n: n.startswith("prism_")),
            ("ring_a", (0.0, 24.0, 0.0), lambda n: n.startswith("ring_a_")),
            ("ring_b", (0.0, 24.0, 0.0), lambda n: n.startswith("ring_b_")),
            ("mid_halo", (0.0, 6.2, 0.0), lambda n: n.startswith("shaft_halo_")),
            ("shards", (0.0, 24.0, 0.0), lambda n: n.startswith("shard_")),
        ]
        skip_from_base = lambda n: False
    else:
        specs = [
            ("core", (0.0, 24.0, 0.0), lambda n: n.startswith("prism_")),
            ("ring_a", (0.0, 24.0, 0.0), lambda n: n.startswith("ring_a_")),
            ("ring_b", (0.0, 24.0, 0.0), lambda n: n.startswith("ring_b_")),
            ("ring_c", (0.0, 24.0, 0.0), lambda n: n.startswith("ring_c_")),
            ("wings", (0.0, 6.2, 0.0), lambda n: n.startswith("t3_wing_")),
        ]
        skip_from_base = lambda n: False

    model_dir = ASSETS / "models/item/building_anim" / item_name
    item_dir = ASSETS / "items/building_anim" / item_name
    model_dir.mkdir(parents=True, exist_ok=True)
    item_dir.mkdir(parents=True, exist_ok=True)

    claimed: set[str] = set()
    written: list[str] = []
    for layer_name, pivot_bb, matcher in specs:
        layer_cubes = [c for c in all_cubes if matcher(c["name"])]
        assert layer_cubes, f"Empty animation layer {item_name}/{layer_name}"
        for c in layer_cubes:
            assert c["name"] not in claimed, f"Duplicate cube {c['name']} in {item_name}/{layer_name}"
            claimed.add(c["name"])
        sub_model = export_mc_item_model(bbmodel, emissive_map, tex_rel, cubes=layer_cubes, pivot_bb=pivot_bb)
        (model_dir / f"{layer_name}.json").write_text(json.dumps(sub_model, indent=2) + "\n", encoding="utf-8")
        (item_dir / f"{layer_name}.json").write_text(
            json.dumps({"model": {"type": "minecraft:model", "model": f"myriad:item/building_anim/{item_name}/{layer_name}"}}, indent=2) + "\n",
            encoding="utf-8",
        )
        written.append(layer_name)

    base_cubes = [c for c in all_cubes if c["name"] not in claimed and not skip_from_base(c["name"])]
    assert base_cubes, f"Empty base layer for {item_name}"
    base_model = export_mc_item_model(bbmodel, emissive_map, tex_rel, cubes=base_cubes, pivot_bb=None)
    (model_dir / "base.json").write_text(json.dumps(base_model, indent=2) + "\n", encoding="utf-8")
    (item_dir / "base.json").write_text(
        json.dumps({"model": {"type": "minecraft:model", "model": f"myriad:item/building_anim/{item_name}/base"}}, indent=2) + "\n",
        encoding="utf-8",
    )
    written.insert(0, "base")
    return written


def main() -> int:
    ART_DIR.mkdir(parents=True, exist_ok=True)
    PREVIEW_DIR.mkdir(parents=True, exist_ok=True)
    (ASSETS / "textures/item/building").mkdir(parents=True, exist_ok=True)
    (ASSETS / "models/item").mkdir(parents=True, exist_ok=True)
    (ASSETS / "items").mkdir(parents=True, exist_ok=True)

    atlas_cache = {
        "blue": paint_building_atlas("blue"),
        "red": paint_building_atlas("red"),
    }

    jobs: list[tuple[str, str, int]] = [
        ("tower_01_qingque", "blue", 1),
        ("tower_01_qingque_red", "red", 1),
        ("tower_02_yunlei", "blue", 2),
        ("tower_02_yunlei_red", "red", 2),
        ("tower_03_tianque", "blue", 3),
        ("tower_03_tianque_red", "red", 3),
        ("crystal_lingyuan", "blue", 0),
        ("crystal_lingyuan_red", "red", 0),
    ]

    for faction, atlas_bytes in atlas_cache.items():
        (ASSETS / "textures/item/building" / f"faction_{faction}.png").write_bytes(atlas_bytes)

    for item_name, faction, tier in jobs:
        spec, emissive = build_base_crystal(item_name, faction) if tier == 0 else build_tower(item_name, tier, faction)
        spec_path = ART_DIR / f"{item_name}.spec.json"
        bb_path = ART_DIR / f"{item_name}.bbmodel"
        model_path = ASSETS / "models/item" / f"{item_name}.json"
        item_def_path = ASSETS / "items" / f"{item_name}.json"

        spec_path.write_text(json.dumps(spec, indent=2) + "\n", encoding="utf-8")
        subprocess.run(
            [sys.executable, str(GENERATOR), str(spec_path), "-o", str(bb_path)],
            check=True,
        )

        # Write refined deterministic pixel-art atlas, restore exact anti-Z-fighting geometry, and embed into .bbmodel
        atlas_bytes = atlas_cache[faction]
        bbmodel = json.loads(bb_path.read_text(encoding="utf-8"))
        restore_exact_geometry_and_resolve_zfighting(bbmodel, spec)
        b64 = base64.b64encode(atlas_bytes).decode("ascii")
        if bbmodel.get("textures"):
            bbmodel["textures"][0]["source"] = f"data:image/png;base64,{b64}"
            bbmodel["textures"][0]["name"] = item_name
        bb_path.write_text(json.dumps(bbmodel, indent=2) + "\n", encoding="utf-8")

        shared_tex = f"myriad:item/building/faction_{faction}"
        mc_model = export_mc_item_model(bbmodel, emissive, shared_tex)
        model_path.write_text(json.dumps(mc_model, indent=2) + "\n", encoding="utf-8")
        item_def_path.write_text(
            json.dumps({"model": {"type": "minecraft:model", "model": f"myriad:item/{item_name}"}}, indent=2) + "\n",
            encoding="utf-8",
        )
        anim_layers = export_building_anim_layers(item_name, tier, bbmodel, emissive, shared_tex)
        print(f"Built {item_name}: {len(mc_model['elements'])} elements, anim layers={anim_layers}")

    # Render composite visual verification previews using tools/assets/models/render_bbmodel.py
    sys.path.insert(0, str(ROOT / "tools/assets/models"))
    import render_bbmodel

    # Sheet 1: Blue T1, T2, T3 + Red T1, T2, T3 (2x3 or 1x6 -> let's do 2 rows x 3 cols!)
    cell_w, cell_h = 360, 560
    sheet_towers = Image.new("RGBA", (cell_w * 3, cell_h * 2), (17, 25, 35, 255))
    tower_grid = [
        ("tower_01_qingque", 0, 0),
        ("tower_02_yunlei", 1, 0),
        ("tower_03_tianque", 2, 0),
        ("tower_01_qingque_red", 0, 1),
        ("tower_02_yunlei_red", 1, 1),
        ("tower_03_tianque_red", 2, 1),
    ]
    for name, c, r in tower_grid:
        im = render_bbmodel.render(ART_DIR / f"{name}.bbmodel", view="isometric", size=(cell_w, cell_h), background="#111923")
        sheet_towers.paste(im, (c * cell_w, r * cell_h))
    sheet_towers.save(PREVIEW_DIR / "towers_preview.png")

    # Sheet 2: Blue Crystal vs Red Crystal
    c_w, c_h = 540, 540
    sheet_crystals = Image.new("RGBA", (c_w * 2, c_h), (17, 25, 35, 255))
    for idx, name in enumerate(["crystal_lingyuan", "crystal_lingyuan_red"]):
        im = render_bbmodel.render(ART_DIR / f"{name}.bbmodel", view="isometric", size=(c_w, c_h), background="#111923")
        sheet_crystals.paste(im, (idx * c_w, 0))
    sheet_crystals.save(PREVIEW_DIR / "crystals_preview.png")
    print(f"Rendered previews -> {PREVIEW_DIR.relative_to(ROOT)}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
