#!/usr/bin/env python
"""Generate the central MYRIAD lobby '万象枢' (Lobby Astrolabe) Blockbench model,
pixel-art texture atlas, MC 26.3 item model JSON, and MC 26.3 item definition.

Reproducible pipeline:
1. Build art_source/lobby/lobby_astrolabe.spec.json (validated against asset_spec.schema.json)
2. Invoke .agents/skills/minecraft-ai-generate-bbmodel/scripts/generate_bbmodel.py
3. Paint deterministic shaded 64x64 pixel-art atlas and embed it into the .bbmodel
4. Export src/main/resources/assets/myriad/models/item/lobby_astrolabe.json
   and src/main/resources/assets/myriad/items/lobby_astrolabe.json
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
ART_DIR = ROOT / "art_source/lobby"
ASSETS = ROOT / "src/main/resources/assets/myriad"

SPEC_PATH = ART_DIR / "lobby_astrolabe.spec.json"
BBMODEL_PATH = ART_DIR / "lobby_astrolabe.bbmodel"
TEX_PATH = ASSETS / "textures/item/lobby_astrolabe.png"
MODEL_PATH = ASSETS / "models/item/lobby_astrolabe.json"
ITEM_DEF_PATH = ASSETS / "items/lobby_astrolabe.json"

ATLAS_W = 64
ATLAS_H = 64
CENTER = [0.0, 8.0, 0.0]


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
    """Decompose R = Rz(z) * Ry(y) * Rx(x) into [x_deg, y_deg, z_deg]."""
    sy = max(-1.0, min(1.0, -m[2][0]))
    y = math.asin(sy)
    if abs(math.cos(y)) > 1e-6:
        x = math.atan2(m[2][1], m[2][2])
        z = math.atan2(m[1][0], m[0][0])
    else:
        x = math.atan2(-m[1][2], m[1][1])
        z = 0.0
    return [round(math.degrees(x), 3), round(math.degrees(y), 3), round(math.degrees(z), 3)]


def face_map(u1: int, v1: int, u2: int, v2: int) -> dict[str, dict[str, list[int]]]:
    uv = [u1, v1, u2, v2]
    return {d: {"uv": uv} for d in ("north", "south", "east", "west", "up", "down")}


def face_map_crystal(
    side_uv: list[int],
    cap_uv: list[int],
    alt_side_uv: list[int] | None = None,
) -> dict[str, dict[str, list[int]]]:
    alt = alt_side_uv or side_uv
    return {
        "north": {"uv": side_uv},
        "south": {"uv": side_uv},
        "east": {"uv": alt},
        "west": {"uv": alt},
        "up": {"uv": cap_uv},
        "down": {"uv": cap_uv},
    }


def add_part(
    parts: list[dict],
    emissive_map: dict[str, int],
    part_id: str,
    pos: list[float],
    size: list[float],
    faces: dict[str, dict[str, list[int]]],
    *,
    parent: str | None = None,
    pivot: list[float] | None = None,
    rot: list[float] | None = None,
    light_emission: int = 12,
) -> None:
    part: dict = {
        "id": part_id,
        "pos": [round(v, 3) for v in pos],
        "size": [round(v, 3) for v in size],
        "uv_mode": "per_face",
        "faces": faces,
    }
    if parent:
        part["parent"] = parent
    if pivot is not None:
        part["pivot"] = [round(v, 3) for v in pivot]
    if rot is not None and any(abs(a) > 1e-4 for a in rot):
        part["rot"] = [round(a, 3) for a in rot]
    parts.append(part)
    emissive_map[part_id] = light_emission


def build_spec() -> tuple[dict, dict[str, int]]:
    parts: list[dict] = []
    emissive: dict[str, int] = {}

    # UV regions in 64x64 atlas:
    # [0,0,16,16]   : Golden-amber luminous crystal heart
    # [16,0,16,16]  : Icy pale-blue & crystal-white main facets
    # [32,0,16,16]  : Deep sapphire-cyan shadowed facets
    # [48,0,16,16]  : Luminous crystal-white specular tips & edges
    # [0,16,32,16]  : Outer antique bronze-gold ring with engraved runes
    # [32,16,32,16] : Inner burnished bronze-gold ring with degree ticks
    # [0,32,16,16]  : Ornate gilded spear finials & compass nodes
    # [16,32,16,16] : Luminous teal-gold ring core accents
    uv_heart = [0, 0, 16, 16]
    uv_ice = [16, 0, 32, 16]
    uv_deep = [32, 0, 48, 16]
    uv_tip = [48, 0, 64, 16]
    uv_ring_outer = [0, 16, 32, 32]
    uv_ring_inner = [32, 16, 64, 32]
    uv_finial = [0, 32, 16, 48]
    uv_accent = [16, 32, 32, 48]

    # ------------------------------------------------------------------
    # 1. Luminous Golden-Amber Iridescent Heart (center (0, 8, 0))
    #    Two intersecting rotated octahedron cores so warm sunlit gold
    #    shines prominently right out of the crystal center!
    # ------------------------------------------------------------------
    add_part(
        parts, emissive, "crystal_heart_a",
        pos=[-2.5, 5.5, -2.5], size=[5.0, 5.0, 5.0],
        faces=face_map(*uv_heart),
        pivot=CENTER, rot=[45.0, 0.0, 45.0],
        light_emission=15,
    )
    add_part(
        parts, emissive, "crystal_heart_b",
        pos=[-2.5, 5.5, -2.5], size=[5.0, 5.0, 5.0],
        faces=face_map(*uv_heart),
        parent="crystal_heart_a",
        pivot=CENTER, rot=[0.0, 45.0, 0.0],
        light_emission=15,
    )

    # ------------------------------------------------------------------
    # 2. Vertical Diamond Crystal Axis (Sleek Tall Bipyramid, Y=-0.5..16.5)
    #    Tapers cleanly to razor-sharp icy crystal tips above & below.
    # ------------------------------------------------------------------
    vertical_tiers = [
        # (name, y_lo, y_hi, half_w, uv_main, uv_alt, rot_y_deg)
        ("spire_mid",     5.0, 11.0, 2.0, uv_heart, uv_ice,  0.0),
        ("spire_up_1",   10.0, 12.0, 2.0, uv_ice,   uv_deep, 45.0),
        ("spire_up_2",   11.5, 13.5, 1.5, uv_ice,   uv_tip,  0.0),
        ("spire_up_3",   13.0, 15.0, 1.0, uv_tip,   uv_ice,  45.0),
        ("spire_up_tip", 14.5, 16.5, 0.5, uv_tip,   uv_tip,  0.0),
        ("spire_dn_1",    4.0,  6.0, 2.0, uv_ice,   uv_deep, 45.0),
        ("spire_dn_2",    2.5,  4.5, 1.5, uv_ice,   uv_tip,  0.0),
        ("spire_dn_3",    1.0,  3.0, 1.0, uv_tip,   uv_ice,  45.0),
        ("spire_dn_tip", -0.5,  1.5, 0.5, uv_tip,   uv_tip,  0.0),
    ]
    for name, y0, y1, hw, u1, u2, ry in vertical_tiers:
        add_part(
            parts, emissive, name,
            pos=[-hw, y0, -hw], size=[hw * 2.0, y1 - y0, hw * 2.0],
            faces=face_map_crystal(u1, uv_tip, u2),
            parent="crystal_heart_a",
            pivot=CENTER, rot=[0.0, ry, 0.0],
            light_emission=15,
        )

    # ------------------------------------------------------------------
    # 3. Stellated Octahedron / Merkaba Star-Prism Diagonal Blades!
    #    Sharp slender icy-blue/crystal-white blades radiating from the
    #    warm golden heart like the concept art's iconic star crystal.
    # ------------------------------------------------------------------
    star_axes = [
        ("star_a", [54.0, 18.0, 35.0]),
        ("star_b", [-54.0, -18.0, 35.0]),
        ("star_c", [54.0, -18.0, -35.0]),
        ("star_d", [-54.0, 18.0, -35.0]),
        ("star_eq_x", [0.0, 0.0, 90.0]),
        ("star_eq_z", [90.0, 0.0, 0.0]),
    ]
    for prefix, axis_rot in star_axes:
        is_eq = prefix.startswith("star_eq")
        tiers = (
            [
                ("body", 4.5, 11.5, 1.0, uv_ice, uv_deep),
                ("up1", 11.0, 13.5, 0.5, uv_tip, uv_ice),
                ("dn1",  2.5,  5.0, 0.5, uv_tip, uv_ice),
            ]
            if is_eq
            else [
                ("body", 4.0, 12.0, 1.5, uv_ice, uv_deep),
                ("up1", 11.5, 13.5, 1.0, uv_ice, uv_tip),
                ("up2", 13.0, 15.0, 0.5, uv_tip, uv_tip),
                ("dn1",  2.5,  4.5, 1.0, uv_ice, uv_tip),
                ("dn2",  1.0,  3.0, 0.5, uv_tip, uv_tip),
            ]
        )
        for suffix, y0, y1, hw, u1, u2 in tiers:
            add_part(
                parts, emissive, f"{prefix}_{suffix}",
                pos=[-hw, y0, -hw], size=[hw * 2.0, y1 - y0, hw * 2.0],
                faces=face_map_crystal(u1, uv_tip, u2),
                parent="crystal_heart_a",
                pivot=CENTER, rot=axis_rot,
                light_emission=15,
            )

    # ------------------------------------------------------------------
    # 4. Two Intersecting Tilted Ornate Antique Bronze-Gold Astrolabe Rings
    #    16-segment seamless circular rings rotated around exact CENTER.
    # ------------------------------------------------------------------
    def add_astrolabe_ring(
        ring_name: str,
        radius: float,
        thickness: float,
        band_height: float,
        segments: int,
        tilt_x: float,
        tilt_y: float,
        tilt_z: float,
        ring_uv: list[int],
        with_finials: bool,
    ) -> None:
        m_tilt = mat_mul(rot_z(tilt_z), mat_mul(rot_y(tilt_y), rot_x(tilt_x)))
        # Chord length with slight overlap so segments join seamlessly
        chord = 2.0 * radius * math.tan(math.pi / segments) + 0.5
        chord_snapped = round(chord * 2.0) / 2.0
        half_c = chord_snapped / 2.0
        r_in = round((radius - thickness / 2.0) * 2.0) / 2.0
        y_lo = round((8.0 - band_height / 2.0) * 2.0) / 2.0

        for i in range(segments):
            theta = (360.0 * i) / segments
            m_seg = mat_mul(m_tilt, rot_y(theta))
            euler = euler_zyx_deg(m_seg)
            add_part(
                parts, emissive, f"{ring_name}_seg_{i:02d}",
                pos=[r_in, y_lo, -half_c],
                size=[thickness, band_height, chord_snapped],
                faces=face_map_crystal(ring_uv, uv_finial, ring_uv),
                parent="crystal_heart_a",
                pivot=CENTER,
                rot=euler,
                light_emission=11,
            )
            # Subtle cardinal antique gold rune clips every 4 segments
            if i % 4 == 0:
                add_part(
                    parts, emissive, f"{ring_name}_node_{i:02d}",
                    pos=[r_in - 0.25, y_lo - 0.25, -0.5],
                    size=[thickness + 0.5, band_height + 0.5, 1.0],
                    faces=face_map_crystal(uv_finial, uv_accent, uv_finial),
                    parent="crystal_heart_a",
                    pivot=CENTER,
                    rot=euler,
                    light_emission=13,
                )

        if with_finials:
            # Iconic pointed astrolabe spear finial at upper crest & opposing counterbalance
            for fname, theta, length_scale in (("spear_top", 215.0, 1.0), ("spear_bot", 35.0, 0.7)):
                m_fin = mat_mul(m_tilt, rot_y(theta))
                euler = euler_zyx_deg(m_fin)
                base_x = r_in + thickness
                # Finial ornate collar
                add_part(
                    parts, emissive, f"{ring_name}_{fname}_collar",
                    pos=[base_x, 7.5, -1.0],
                    size=[1.0, 1.0, 2.0],
                    faces=face_map(*uv_finial),
                    parent="crystal_heart_a",
                    pivot=CENTER,
                    rot=euler,
                    light_emission=13,
                )
                # Finial mid lance
                mid_len = round(2.0 * length_scale * 2.0) / 2.0
                add_part(
                    parts, emissive, f"{ring_name}_{fname}_mid",
                    pos=[base_x + 1.0, 7.5, -0.5],
                    size=[mid_len, 1.0, 1.0],
                    faces=face_map(*uv_finial),
                    parent="crystal_heart_a",
                    pivot=CENTER,
                    rot=euler,
                    light_emission=14,
                )
                # Finial sharp tapered spear needle
                tip_len = round(2.0 * length_scale * 2.0) / 2.0
                add_part(
                    parts, emissive, f"{ring_name}_{fname}_tip",
                    pos=[base_x + 1.0 + mid_len, 7.75, -0.25],
                    size=[tip_len, 0.5, 0.5],
                    faces=face_map(*uv_finial),
                    parent="crystal_heart_a",
                    pivot=CENTER,
                    rot=euler,
                    light_emission=15,
                )

    # Outer grand astrolabe ring (wide graceful halo framing the star crystal!)
    add_astrolabe_ring(
        ring_name="outer_ring",
        radius=9.0,
        thickness=1.0,
        band_height=1.0,
        segments=16,
        tilt_x=26.0,
        tilt_y=12.0,
        tilt_z=52.0,
        ring_uv=uv_ring_outer,
        with_finials=True,
    )

    # Inner intersecting ornate bronze-gold astrolabe ring
    add_astrolabe_ring(
        ring_name="inner_ring",
        radius=7.0,
        thickness=0.5,
        band_height=1.0,
        segments=16,
        tilt_x=-38.0,
        tilt_y=-18.0,
        tilt_z=-42.0,
        ring_uv=uv_ring_inner,
        with_finials=False,
    )

    # Face details checklist (binding key visual motifs to concrete parts)
    face_details = [
        {
            "id": "golden_core_heart",
            "part": "crystal_heart_a",
            "kind": "texture",
            "face": "north",
            "uv": [4, 4, 8, 8],
            "color": "#fff5c2",
            "note": "Iridescent warm golden-amber glowing heart at center of crystal",
        },
        {
            "id": "outer_ring_runes",
            "part": "outer_ring_seg_00",
            "kind": "texture",
            "face": "east",
            "uv": [4, 21, 24, 6],
            "color": "#f4d882",
            "note": "Engraved antique gold astrolabe glyph band",
        },
        {
            "id": "outer_spear_finial",
            "part": "outer_ring_spear_top_tip",
            "kind": "geometry",
            "note": "Pointed gilded astrolabe spear finial protruding from outer ring",
        },
        {
            "id": "lower_crystal_tip",
            "part": "spire_dn_tip",
            "kind": "geometry",
            "note": "Sharp lower crystal point hovering cleanly above glowing teal well",
        },
    ]

    spec = {
        "meta": {
            "name": "lobby_astrolabe",
            "schema_version": 1,
            "description": "Central MYRIAD lobby astrolabe centerpiece: faceted star-prism crystal with warm golden heart encircled by two intersecting tilted antique bronze-gold rings.",
        },
        "target": "item",
        "atlas": {
            "width": ATLAS_W,
            "height": ATLAS_H,
            "regions": [
                {
                    "id": "crystal_heart",
                    "rect": [0, 0, 16, 16],
                    "fill": "#ffd468",
                    "palette": ["#fff7d0", "#ffe082", "#f7b23b", "#e69428"],
                    "noise": 0.35,
                },
                {
                    "id": "crystal_ice_facet",
                    "rect": [16, 0, 16, 16],
                    "fill": "#9be0ff",
                    "palette": ["#eefaff", "#c2eeff", "#7cccf8", "#56aee8"],
                    "noise": 0.35,
                },
                {
                    "id": "crystal_deep_facet",
                    "rect": [32, 0, 16, 16],
                    "fill": "#3e7ec9",
                    "palette": ["#6fb8f2", "#3e7ec9", "#285399", "#4bb8d9"],
                    "noise": 0.35,
                },
                {
                    "id": "crystal_tip",
                    "rect": [48, 0, 16, 16],
                    "fill": "#e6faff",
                    "palette": ["#ffffff", "#d8f6ff", "#9ee6ff"],
                    "noise": 0.25,
                },
                {
                    "id": "outer_ring_bronze",
                    "rect": [0, 16, 32, 16],
                    "fill": "#b58d46",
                    "palette": ["#4d3820", "#8c6931", "#c9a252", "#ebd082"],
                    "noise": 0.3,
                },
                {
                    "id": "inner_ring_bronze",
                    "rect": [32, 16, 32, 16],
                    "fill": "#9e7538",
                    "palette": ["#402d18", "#7d5928", "#b98f44", "#e3c16e"],
                    "noise": 0.3,
                },
                {
                    "id": "ornate_finial",
                    "rect": [0, 32, 16, 16],
                    "fill": "#d4ad58",
                    "palette": ["#fff0b8", "#e8c46a", "#a87e34", "#543c1e"],
                    "noise": 0.25,
                },
                {
                    "id": "cosmic_accent",
                    "rect": [16, 32, 16, 16],
                    "fill": "#72e6ff",
                    "palette": ["#dffcff", "#72e6ff", "#ffd97d", "#c8a04c"],
                    "noise": 0.25,
                },
            ],
        },
        "parts": parts,
        "face_details": face_details,
    }
    return spec, emissive


def _lerp_rgb(c1: tuple[int, int, int], c2: tuple[int, int, int], t: float) -> tuple[int, int, int]:
    t = max(0.0, min(1.0, t))
    return (
        int(round(c1[0] + (c2[0] - c1[0]) * t)),
        int(round(c1[1] + (c2[1] - c1[1]) * t)),
        int(round(c1[2] + (c2[2] - c1[2]) * t)),
    )


def paint_shaded_atlas() -> bytes:
    """Deterministic hand-crafted 64x64 pixel-art atlas for the astrolabe centerpiece."""
    img = Image.new("RGBA", (ATLAS_W, ATLAS_H), (12, 22, 38, 255))
    px = img.load()

    # 1. [0,0,16,16] Warm luminous golden-amber iridescent crystal heart
    for y in range(16):
        for x in range(16):
            dx = (x - 7.5) / 7.5
            dy = (y - 7.5) / 7.5
            d = math.hypot(dx, dy)
            if d < 0.38:
                col = _lerp_rgb((255, 253, 232), (255, 228, 132), d / 0.38)
            elif d < 0.78:
                col = _lerp_rgb((255, 220, 108), (242, 164, 52), (d - 0.38) / 0.40)
            else:
                # Cool iridescent icy-cyan rim catching the warm core
                col = _lerp_rgb((232, 154, 62), (146, 212, 255), min(1.0, (d - 0.78) / 0.45))
            if abs(x - y) <= 1 and d < 0.7:
                col = _lerp_rgb(col, (255, 255, 245), 0.38)
            px[x, y] = (*col, 255)

    # 2. [16,0,16,16] Icy pale-blue & crystal-white main facets with golden heart reflection
    for y in range(16):
        for x in range(16):
            u, v = x / 15.0, y / 15.0
            edge = min(x, 15 - x, y, 15 - y)
            if edge == 0:
                col = (232, 249, 255)
            elif edge == 1:
                col = (182, 232, 255)
            else:
                diag = (u * 0.65 + (1.0 - v) * 0.35)
                col = _lerp_rgb((78, 162, 236), (222, 246, 255), diag)
                # Subtle warm golden bounce near lower-center facet
                glow = max(0.0, 1.0 - math.hypot(u - 0.5, v - 0.65) * 1.9)
                col = _lerp_rgb(col, (255, 222, 138), glow * 0.42)
                # Crisp diagonal specular streak
                if abs((x - 15) + y) <= 1:
                    col = _lerp_rgb(col, (255, 255, 255), 0.48)
            px[16 + x, y] = (*col, 255)

    # 3. [32,0,16,16] Deep cosmic sapphire-cyan shadowed facets
    for y in range(16):
        for x in range(16):
            u, v = x / 15.0, y / 15.0
            edge = min(x, 15 - x, y, 15 - y)
            if edge == 0:
                col = (158, 224, 255)
            elif edge == 1:
                col = (94, 164, 230)
            else:
                col = _lerp_rgb((36, 76, 146), (92, 184, 236), (u * 0.5 + (1.0 - v) * 0.5))
                if (x + y) % 5 == 0 and edge >= 3:
                    col = _lerp_rgb(col, (140, 225, 255), 0.22)
            px[32 + x, y] = (*col, 255)

    # 4. [48,0,16,16] Pure bright crystal-white & luminous cyan tips
    for y in range(16):
        for x in range(16):
            edge = min(x, 15 - x, y, 15 - y)
            if edge == 0:
                col = (255, 255, 255)
            else:
                t = (x + y) / 30.0
                col = _lerp_rgb((248, 254, 255), (156, 232, 255), t * 0.85)
            px[48 + x, y] = (*col, 255)

    # 5. [0,16,32,16] Outer antique bronze-gold astrolabe ring with dark bevels & engraved runes
    for y in range(16):
        for x in range(32):
            if y in (0, 15):
                col = (54, 39, 22)
            elif y in (1, 14):
                col = (108, 80, 38)
            elif y in (2, 13):
                col = (232, 198, 114)
            else:
                # Recessed antique bronze-gold band with fine grain
                shade = 0.5 + 0.5 * math.sin(x * 0.75 + y * 0.4)
                col = _lerp_rgb((136, 102, 48), (194, 154, 78), shade * 0.65)
                # Engraved geometric astrolabe rune marks along center channel
                if 5 <= y <= 10:
                    cell = x % 8
                    is_glyph = (
                        (cell in (2, 5) and y in (6, 7, 8, 9))
                        or (cell in (3, 4) and y in (5, 10))
                        or (cell == 3 and y == 7)
                    )
                    if is_glyph:
                        col = (248, 226, 148) if (x // 8) % 2 == 0 else (154, 238, 255)
                    elif cell == 0 and y in (6, 9):
                        col = (74, 54, 28)
            px[x, 16 + y] = (*col, 255)

    # 6. [32,16,32,16] Inner burnished bronze-gold astrolabe ring with degree notches
    for y in range(16):
        for x in range(32):
            if y in (0, 15):
                col = (46, 32, 18)
            elif y in (1, 14):
                col = (94, 68, 32)
            elif y in (2, 13):
                col = (218, 182, 98)
            else:
                shade = 0.5 + 0.5 * math.cos(x * 0.6 - y * 0.5)
                col = _lerp_rgb((118, 86, 40), (176, 136, 66), shade * 0.6)
                if 4 <= y <= 11 and x % 4 == 0:
                    col = (242, 214, 132) if y in (6, 7, 8, 9) else (78, 56, 26)
                elif y in (7, 8) and x % 4 == 2:
                    col = (146, 232, 248)
            px[32 + x, 16 + y] = (*col, 255)

    # 7. [0,32,16,16] Ornate gilded spear finials & studs
    for y in range(16):
        for x in range(16):
            edge = min(x, 15 - x, y, 15 - y)
            if edge == 0:
                col = (74, 52, 24)
            elif edge == 1:
                col = (164, 124, 56)
            elif abs(y - 7.5) <= 2.0:
                col = _lerp_rgb((255, 244, 188), (236, 198, 102), x / 15.0)
            else:
                col = _lerp_rgb((218, 178, 88), (144, 104, 44), abs(y - 7.5) / 7.5)
            px[x, 32 + y] = (*col, 255)

    # 8. [16,32,16,16] Luminous teal-cyan & gold energy node accents
    for y in range(16):
        for x in range(16):
            d = math.hypot((x - 7.5) / 7.5, (y - 7.5) / 7.5)
            if d < 0.45:
                col = _lerp_rgb((242, 255, 255), (122, 238, 255), d / 0.45)
            elif d < 0.8:
                col = _lerp_rgb((82, 206, 238), (224, 188, 104), (d - 0.45) / 0.35)
            else:
                col = (94, 70, 34)
            px[16 + x, 32 + y] = (*col, 255)

    buf = io.BytesIO()
    img.save(buf, format="PNG", optimize=False)
    return buf.getvalue()


def export_mc_item_model(bbmodel: dict, emissive_map: dict[str, int]) -> dict:
    w = bbmodel["resolution"]["width"]
    h = bbmodel["resolution"]["height"]
    elements = []
    for cube in bbmodel["elements"]:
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
                "texture": "#0",
            }
        elem: dict = {
            "name": cube["name"],
            "from": [round(cube["from"][0] + 8.0, 4), round(cube["from"][1], 4), round(cube["from"][2] + 8.0, 4)],
            "to": [round(cube["to"][0] + 8.0, 4), round(cube["to"][1], 4), round(cube["to"][2] + 8.0, 4)],
            "faces": faces,
        }
        rot = cube.get("rotation", [0.0, 0.0, 0.0])
        if any(abs(a) > 1e-4 for a in rot):
            orig = cube.get("origin", [0.0, 8.0, 0.0])
            elem["rotation"] = {
                "origin": [round(orig[0] + 8.0, 4), round(orig[1], 4), round(orig[2] + 8.0, 4)],
                "x": round(rot[0], 3),
                "y": round(rot[1], 3),
                "z": round(rot[2], 3),
            }
        light = emissive_map.get(cube["name"], 12)
        if light > 0:
            elem["light_emission"] = light
        elements.append(elem)

    return {
        "format_version": "1.21.11",
        "credit": "Generated from art_source/lobby/lobby_astrolabe.spec.json via tools/assets/models/build_lobby_astrolabe.py",
        "ambientocclusion": False,
        "textures": {
            "0": "myriad:item/lobby_astrolabe",
            "particle": "myriad:item/lobby_astrolabe",
        },
        "elements": elements,
    }


def main() -> int:
    ART_DIR.mkdir(parents=True, exist_ok=True)
    TEX_PATH.parent.mkdir(parents=True, exist_ok=True)
    MODEL_PATH.parent.mkdir(parents=True, exist_ok=True)
    ITEM_DEF_PATH.parent.mkdir(parents=True, exist_ok=True)

    spec, emissive_map = build_spec()
    SPEC_PATH.write_text(json.dumps(spec, indent=2) + "\n", encoding="utf-8")

    # Run the official validated Blockbench generator pipeline
    subprocess.run(
        [sys.executable, str(GENERATOR), str(SPEC_PATH), "-o", str(BBMODEL_PATH), "--png", str(TEX_PATH), "--preserve-subgrid"],
        check=True,
    )

    # Paint refined deterministic pixel-art atlas and embed it into the .bbmodel
    atlas_bytes = paint_shaded_atlas()
    TEX_PATH.write_bytes(atlas_bytes)

    bbmodel = json.loads(BBMODEL_PATH.read_text(encoding="utf-8"))
    b64 = base64.b64encode(atlas_bytes).decode("ascii")
    if bbmodel.get("textures"):
        bbmodel["textures"][0]["source"] = f"data:image/png;base64,{b64}"
        bbmodel["textures"][0]["name"] = "lobby_astrolabe"
    BBMODEL_PATH.write_text(json.dumps(bbmodel, indent=2) + "\n", encoding="utf-8")

    mc_model = export_mc_item_model(bbmodel, emissive_map)
    MODEL_PATH.write_text(json.dumps(mc_model, indent=2) + "\n", encoding="utf-8")

    item_def = {
        "model": {
            "type": "minecraft:model",
            "model": "myriad:item/lobby_astrolabe",
        }
    }
    ITEM_DEF_PATH.write_text(json.dumps(item_def, indent=2) + "\n", encoding="utf-8")

    # Sanity-check bounds for Minecraft item model space [-16, 32]
    for el in mc_model["elements"]:
        for key in ("from", "to"):
            for coord in el[key]:
                assert -16.0 <= coord <= 32.0, f"Element {el['name']} {key} out of MC bounds: {el[key]}"

    print(
        f"Generated lobby_astrolabe: {len(mc_model['elements'])} elements -> "
        f"{BBMODEL_PATH.relative_to(ROOT)}, {MODEL_PATH.relative_to(ROOT)}, {TEX_PATH.relative_to(ROOT)}"
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
