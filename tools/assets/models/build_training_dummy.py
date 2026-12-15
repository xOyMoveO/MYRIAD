#!/usr/bin/env python
"""Generate the MYRIAD Xianxia Training Dummy ('玄玉机关灵偶') 3D models:
- training_dummy          (Enemy target: charred ironwood, antique bronze, crimson-gold core)
- training_dummy_friendly (Allied target: warm cedar, burnished pale-gold, jade-emerald core)

Reproducible pipeline (minecraft-ai-generate-bbmodel):
1. Build validated art_source/training/<name>.spec.json
2. Invoke .agents/skills/minecraft-ai-generate-bbmodel/scripts/generate_bbmodel.py --preserve-subgrid
3. Paint deterministic 128x128 pixel-art material atlas and embed into .bbmodel
4. Export MC 26.3 models/item/<name>.json and items/<name>.json
5. Render isometric & front preview sheets via tools/assets/models/render_bbmodel.py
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
ART_DIR = ROOT / "art_source/training"
ASSETS = ROOT / "src/main/resources/assets/myriad"

ATLAS_W = 128
ATLAS_H = 128
TILE = 16  # 8x8 grid of 16x16 pixel-art material tiles

TILES = {
    "wood_dark": (0, 0),
    "wood_mid": (1, 0),
    "wood_grain": (2, 0),
    "stone_slate": (3, 0),
    "stone_bevel": (4, 0),
    "metal_bronze": (5, 0),
    "metal_trim": (6, 0),
    "wrap_pad": (7, 0),
    "sash_cloth": (0, 1),
    "sash_rune": (1, 1),
    "core_glow": (2, 1),
    "core_bright": (3, 1),
    "visor_glow": (4, 1),
    "face_mask": (5, 1),
    "charm_glow": (6, 1),
    "breast_rune": (7, 1),
}


def tile_uv(name: str) -> list[int]:
    cx, cy = TILES[name]
    return [cx * TILE, cy * TILE, (cx + 1) * TILE, (cy + 1) * TILE]


def face_all(tile: str) -> dict[str, dict[str, list[int]]]:
    uv = tile_uv(tile)
    return {d: {"uv": uv} for d in ("north", "south", "east", "west", "up", "down")}


def face_front_side(front: str, side: str, top: str | None = None, back: str | None = None) -> dict[str, dict[str, list[int]]]:
    f = tile_uv(front)
    s = tile_uv(side)
    t = tile_uv(top or side)
    b = tile_uv(back or side)
    # Entity yaw=0 faces +Z (south in MC model space)
    return {
        "south": {"uv": f},
        "north": {"uv": b},
        "east": {"uv": s},
        "west": {"uv": s},
        "up": {"uv": t},
        "down": {"uv": t},
    }


def _lerp(c1: tuple[int, int, int], c2: tuple[int, int, int], t: float) -> tuple[int, int, int]:
    t = max(0.0, min(1.0, t))
    return (
        int(round(c1[0] + (c2[0] - c1[0]) * t)),
        int(round(c1[1] + (c2[1] - c1[1]) * t)),
        int(round(c1[2] + (c2[2] - c1[2]) * t)),
    )


def _hash(x: int, y: int, seed: int) -> float:
    v = (x * 374761393 + y * 668265263 + seed * 1442695041) & 0xFFFFFFFF
    v = ((v ^ (v >> 13)) * 1274126177) & 0xFFFFFFFF
    return ((v ^ (v >> 16)) & 0xFF) / 255.0


PALETTES = {
    "enemy": {
        "wood_lo": (44, 27, 22),
        "wood_mid": (74, 46, 35),
        "wood_hi": (108, 70, 50),
        "slate_lo": (22, 31, 39),
        "slate_mid": (40, 54, 65),
        "slate_hi": (66, 86, 98),
        "metal_lo": (82, 56, 24),
        "metal_mid": (176, 132, 58),
        "metal_hi": (244, 214, 130),
        "sash_lo": (92, 22, 26),
        "sash_mid": (164, 40, 38),
        "sash_hi": (218, 78, 56),
        "core_edge": (166, 30, 26),
        "core_mid": (244, 102, 46),
        "core_hi": (255, 236, 168),
        "pad_lo": (72, 56, 44),
        "pad_hi": (128, 104, 82),
    },
    "friendly": {
        "wood_lo": (56, 46, 34),
        "wood_mid": (94, 78, 56),
        "wood_hi": (132, 112, 82),
        "slate_lo": (22, 42, 46),
        "slate_mid": (38, 72, 76),
        "slate_hi": (66, 110, 112),
        "metal_lo": (78, 74, 52),
        "metal_mid": (174, 164, 114),
        "metal_hi": (238, 234, 188),
        "sash_lo": (22, 74, 66),
        "sash_mid": (46, 136, 118),
        "sash_hi": (118, 212, 186),
        "core_edge": (24, 124, 104),
        "core_mid": (74, 218, 178),
        "core_hi": (224, 255, 244),
        "pad_lo": (62, 72, 64),
        "pad_hi": (118, 134, 120),
    },
}


def paint_atlas(variant: str) -> bytes:
    p = PALETTES[variant]
    img = Image.new("RGBA", (ATLAS_W, ATLAS_H), (16, 22, 28, 255))
    px = img.load()

    def fill(name: str, fn) -> None:
        cx, cy = TILES[name]
        ox, oy = cx * TILE, cy * TILE
        for y in range(TILE):
            for x in range(TILE):
                px[ox + x, oy + y] = (*fn(x, y), 255)

    # Wood tiles with vertical timber grain & warm bevels
    def wood_fn(x: int, y: int, bright: float, seed: int) -> tuple[int, int, int]:
        edge = min(x, 15 - x, y, 15 - y)
        grain = 0.5 + 0.5 * math.sin(x * 1.35 + _hash(x // 2, y // 4, seed) * 2.2)
        t = max(0.0, min(1.0, grain * 0.55 + bright * 0.45 + (_hash(x, y, seed + 5) - 0.5) * 0.16))
        col = _lerp(p["wood_lo"], p["wood_hi"], t)
        if edge == 0:
            col = _lerp(col, (14, 10, 10), 0.42)
        elif edge == 1 and (y == 1 or x == 1):
            col = _lerp(col, p["wood_hi"], 0.25)
        return col

    fill("wood_dark", lambda x, y: wood_fn(x, y, 0.15, 11))
    fill("wood_mid", lambda x, y: wood_fn(x, y, 0.52, 17))
    fill("wood_grain", lambda x, y: wood_fn(x, y, 0.72, 23))

    # Ink-slate stone base & armor trim
    def slate_fn(x: int, y: int, bevel: bool, seed: int) -> tuple[int, int, int]:
        edge = min(x, 15 - x, y, 15 - y)
        n = _hash(x, y, seed) * 0.35 + _hash(x // 2, y // 2, seed + 7) * 0.45
        col = _lerp(p["slate_lo"], p["slate_hi"], n * 0.75 + (15 - y) / 30.0)
        if edge == 0:
            col = _lerp(col, (10, 14, 18), 0.5)
        elif bevel and edge == 1:
            col = _lerp(col, p["metal_mid"], 0.45)
        elif bevel and edge == 2 and (x == 2 or y == 2):
            col = _lerp(col, p["slate_hi"], 0.4)
        return col

    fill("stone_slate", lambda x, y: slate_fn(x, y, False, 31))
    fill("stone_bevel", lambda x, y: slate_fn(x, y, True, 37))

    # Antique bronze metal & engraved trim
    def metal_fn(x: int, y: int, engraved: bool) -> tuple[int, int, int]:
        edge = min(x, 15 - x, y, 15 - y)
        diag = (x * 0.55 + (15 - y) * 0.45) / 15.0
        col = _lerp(p["metal_lo"], p["metal_hi"], diag * 0.78 + _hash(x, y, 41) * 0.14)
        if edge == 0:
            col = _lerp(p["metal_lo"], (24, 18, 12), 0.45)
        elif edge == 1 and (x == 1 or y == 1):
            col = _lerp(col, p["metal_hi"], 0.42)
        if engraved and 5 <= y <= 10 and (x % 4 == 1 or y in (5, 10)):
            col = _lerp(col, p["metal_lo"], 0.55)
        return col

    fill("metal_bronze", lambda x, y: metal_fn(x, y, False))
    fill("metal_trim", lambda x, y: metal_fn(x, y, True))

    # Padded linen/leather strike wrap on cross-arms
    def wrap_fn(x: int, y: int) -> tuple[int, int, int]:
        stripe = ((x + y) % 4) in (0, 1)
        base = p["pad_hi"] if stripe else p["pad_lo"]
        n = (_hash(x, y, 53) - 0.5) * 0.2
        col = _lerp(base, p["pad_hi"] if n > 0 else (24, 18, 14), abs(n))
        if y in (0, 15) or x in (0, 15):
            col = _lerp(col, p["metal_lo"], 0.55)
        return col

    fill("wrap_pad", wrap_fn)

    # Martial waist sash & hanging rune banner
    def sash_fn(x: int, y: int, rune: bool) -> tuple[int, int, int]:
        fold = 0.5 + 0.5 * math.sin(x * 0.85)
        col = _lerp(p["sash_lo"], p["sash_hi"], fold * 0.65 + (15 - y) / 40.0)
        if x in (0, 15) or y == 15:
            col = p["metal_mid"]
        elif x in (1, 14) or y == 14:
            col = p["metal_hi"]
        elif rune:
            # Centered golden Xianxia talisman sigil
            cx = abs(x - 7.5)
            if (cx < 1.2 and 3 <= y <= 11) or (abs(y - 5.5) < 1.1 and cx <= 3.6) or (abs(y - 9.5) < 1.1 and cx <= 2.6):
                col = p["metal_hi"]
        return col

    fill("sash_cloth", lambda x, y: sash_fn(x, y, False))
    fill("sash_rune", lambda x, y: sash_fn(x, y, True))

    # Luminous spirit core bullseye & bright crystal
    def core_fn(x: int, y: int, bright: bool) -> tuple[int, int, int]:
        d = math.hypot((x - 7.5) / 7.5, (y - 7.5) / 7.5)
        if d < (0.48 if bright else 0.34):
            col = _lerp(p["core_hi"], p["core_mid"], d / 0.48)
        elif d < 0.82:
            col = _lerp(p["core_mid"], p["core_edge"], (d - 0.34) / 0.48)
        else:
            col = _lerp(p["core_edge"], p["metal_lo"], min(1.0, (d - 0.82) / 0.35))
        if abs(x - y) <= 1 and d < 0.72:
            col = _lerp(col, (255, 255, 250), 0.32)
        return col

    fill("core_glow", lambda x, y: core_fn(x, y, False))
    fill("core_bright", lambda x, y: core_fn(x, y, True))

    # Visor luminous rune slit
    def visor_fn(x: int, y: int) -> tuple[int, int, int]:
        if y in (0, 1, 14, 15) or x in (0, 15):
            return p["metal_lo"]
        dx = abs(x - 7.5) / 7.5
        dy = abs(y - 7.5) / 5.5
        glow = max(0.0, 1.0 - (dx * 0.45 + dy * 0.85))
        return _lerp(p["core_edge"], p["core_hi"], glow)

    fill("visor_glow", visor_fn)

    # Carved wooden/slate face mask with subtle vertical centerline & bronze cheekbones
    def mask_fn(x: int, y: int) -> tuple[int, int, int]:
        col = slate_fn(x, y, True, 61)
        if abs(x - 7.5) <= 0.8 and 3 <= y <= 12:
            col = _lerp(col, p["metal_mid"], 0.65)
        if y in (11, 12) and 4 <= x <= 11:
            col = _lerp(col, p["metal_hi"], 0.4)
        return col

    fill("face_mask", mask_fn)

    # Dangling talisman charm
    def charm_fn(x: int, y: int) -> tuple[int, int, int]:
        if x in (0, 15) or y in (0, 15):
            return p["metal_mid"]
        d = abs(x - 7.5) / 6.5
        return _lerp(p["core_hi"], p["core_mid"], min(1.0, d * 0.8 + y / 20.0))

    fill("charm_glow", charm_fn)

    # Breastplate carved slate with bronze concentric frame & target lines
    def breast_fn(x: int, y: int) -> tuple[int, int, int]:
        col = slate_fn(x, y, True, 73)
        d = math.hypot(x - 7.5, y - 7.5)
        if abs(d - 5.4) < 0.9:
            col = p["metal_mid"]
        elif abs(x - 7.5) < 0.7 or abs(y - 7.5) < 0.7:
            if d > 3.2:
                col = _lerp(col, p["metal_lo"], 0.55)
        return col

    fill("breast_rune", breast_fn)

    buf = io.BytesIO()
    img.save(buf, format="PNG", optimize=True)
    return buf.getvalue()


def build_spec(variant: str) -> tuple[dict, dict[str, int]]:
    name = "training_dummy" if variant == "enemy" else "training_dummy_friendly"
    parts: list[dict] = []
    emissive: dict[str, int] = {}

    def add(
        part_id: str,
        pos: list[float],
        size: list[float],
        faces: dict[str, dict[str, list[int]]],
        *,
        parent: str | None = None,
        pivot: list[float] | None = None,
        rot: list[float] | None = None,
        light: int = 0,
    ) -> None:
        entry: dict = {
            "id": part_id,
            "pos": [round(v, 3) for v in pos],
            "size": [round(v, 3) for v in size],
            "uv_mode": "per_face",
            "faces": faces,
        }
        if parent:
            entry["parent"] = parent
        if pivot is not None:
            entry["pivot"] = [round(v, 3) for v in pivot]
        if rot is not None and any(abs(a) > 1e-4 for a in rot):
            entry["rot"] = [round(a, 3) for a in rot]
        parts.append(entry)
        emissive[part_id] = light

    # 1. Weighted Octagonal Stone Pedestal (y = 0 .. 3.7)
    add("base_slab", [-5.0, 0.0, -5.0], [10.0, 1.5, 10.0], face_all("stone_bevel"))
    add("base_slab_oct", [-4.75, 0.15, -4.75], [9.5, 1.2, 9.5], face_all("stone_slate"),
        parent="base_slab", pivot=[0.0, 0.75, 0.0], rot=[0.0, 45.0, 0.0])
    add("base_plinth", [-3.25, 1.5, -3.25], [6.5, 1.2, 6.5], face_all("stone_bevel"), parent="base_slab")
    add("base_collar", [-2.25, 2.7, -2.25], [4.5, 1.0, 4.5], face_all("metal_trim"), parent="base_slab")
    for sx, sz, tag in ((-4.6, -4.6, "nw"), (3.4, -4.6, "ne"), (-4.6, 3.4, "sw"), (3.4, 3.4, "se")):
        add(f"base_stud_{tag}", [sx, 1.5, sz], [1.2, 0.65, 1.2], face_all("metal_bronze"), parent="base_slab")

    # 2. Central Ironwood Spine Post & Martial Sash (y = 3.7 .. 10.2)
    add("post_shaft", [-1.5, 3.7, -1.5], [3.0, 6.5, 3.0], face_all("wood_mid"), parent="base_slab")
    add("post_ring_lo", [-1.85, 5.1, -1.85], [3.7, 0.8, 3.7], face_all("metal_trim"), parent="post_shaft")
    add("post_ring_hi", [-1.85, 7.6, -1.85], [3.7, 0.8, 3.7], face_all("metal_trim"), parent="post_shaft")
    add("sash_belt", [-2.6, 8.75, -2.1], [5.2, 1.25, 4.2], face_all("sash_cloth"), parent="post_shaft")
    add("sash_front", [-1.25, 4.2, 2.1], [2.5, 4.55, 0.55],
        face_front_side("sash_rune", "sash_cloth", "metal_bronze", "sash_cloth"), parent="sash_belt")
    add("sash_back", [-1.25, 4.7, -2.65], [2.5, 4.05, 0.55],
        face_front_side("sash_cloth", "sash_cloth", "metal_bronze", "sash_rune"), parent="sash_belt")

    # 3. Layered Armored Torso & Glowing Spirit Core Target (y = 10.2 .. 17.4)
    add("torso_core", [-3.7, 10.2, -2.3], [7.4, 7.0, 4.6], face_all("wood_dark"), parent="post_shaft")
    add("torso_breastplate", [-3.1, 10.8, -2.65], [6.2, 5.5, 5.3],
        face_front_side("breast_rune", "stone_bevel", "stone_slate", "breast_rune"), parent="torso_core")
    add("torso_yoke", [-4.3, 15.85, -2.5], [8.6, 1.55, 5.0], face_all("metal_trim"), parent="torso_core")

    # Angled martial pauldrons (strictly disjoint from torso_yoke & arms)
    add("pauldron_l", [4.35, 14.9, -2.75], [2.5, 2.2, 5.5], face_all("stone_bevel"),
        parent="torso_core", pivot=[4.35, 17.1, 0.0], rot=[0.0, 0.0, -14.0])
    add("pauldron_r", [-6.85, 14.9, -2.75], [2.5, 2.2, 5.5], face_all("stone_bevel"),
        parent="torso_core", pivot=[-4.35, 17.1, 0.0], rot=[0.0, 0.0, 14.0])

    # Luminous chest bullseye (+Z front) & rear node (-Z back)
    add("core_bezel_f", [-1.85, 11.75, 2.65], [3.7, 3.7, 0.55], face_all("metal_bronze"), parent="torso_core")
    add("core_bezel_f2", [-1.55, 12.05, 2.8], [3.1, 3.1, 0.55], face_all("metal_trim"),
        parent="torso_core", pivot=[0.0, 13.6, 3.075], rot=[0.0, 0.0, 45.0])
    add("core_gem_f", [-1.1, 12.5, 3.15], [2.2, 2.2, 0.55], face_all("core_bright"),
        parent="torso_core", pivot=[0.0, 13.6, 3.425], rot=[0.0, 0.0, 45.0], light=15)
    add("core_gem_b", [-0.95, 12.65, -3.25], [1.9, 1.9, 0.6], face_all("core_glow"),
        parent="torso_core", pivot=[0.0, 13.6, -2.95], rot=[0.0, 0.0, 45.0], light=13)

    # 4. Outstretched Martial Sparring Cross-Arms & Dangling Spirit Charms (y = 10.6 .. 15.0)
    add("arm_beam_l", [3.7, 13.2, -0.8], [5.1, 1.5, 1.6], face_all("wood_grain"), parent="torso_core")
    add("arm_wrap_l", [6.1, 12.95, -1.05], [2.1, 2.0, 2.1], face_all("wrap_pad"), parent="arm_beam_l")
    add("arm_cap_l", [8.8, 13.35, -0.65], [0.65, 1.2, 1.3], face_all("metal_bronze"), parent="arm_beam_l")
    add("arm_charm_l", [7.1, 10.65, -0.4], [0.8, 2.3, 0.8], face_all("charm_glow"), parent="arm_beam_l", light=12)

    add("arm_beam_r", [-8.8, 13.2, -0.8], [5.1, 1.5, 1.6], face_all("wood_grain"), parent="torso_core")
    add("arm_wrap_r", [-8.2, 12.95, -1.05], [2.1, 2.0, 2.1], face_all("wrap_pad"), parent="arm_beam_r")
    add("arm_cap_r", [-9.45, 13.35, -0.65], [0.65, 1.2, 1.3], face_all("metal_bronze"), parent="arm_beam_r")
    add("arm_charm_r", [-7.9, 10.65, -0.4], [0.8, 2.3, 0.8], face_all("charm_glow"), parent="arm_beam_r", light=12)

    # 5. Carved Spirit-Mask Helm Head & Finial Crown (y = 17.4 .. 25.0)
    add("neck_collar", [-1.5, 17.4, -1.5], [3.0, 1.0, 3.0], face_all("metal_bronze"), parent="torso_core")
    add("head_main", [-2.4, 18.4, -2.35], [4.8, 4.4, 4.7],
        face_front_side("face_mask", "wood_mid", "stone_slate", "wood_dark"), parent="neck_collar")
    add("head_visor", [-2.0, 19.95, 2.35], [4.0, 1.0, 0.45], face_all("visor_glow"), parent="head_main", light=14)
    add("head_crown_rim", [-2.75, 21.85, -2.65], [5.5, 1.15, 5.3], face_all("metal_trim"), parent="head_main")
    add("head_crest", [-0.7, 21.95, 2.65], [1.4, 1.05, 0.45], face_all("core_bright"), parent="head_main", light=14)
    add("head_crown_top", [-1.85, 23.0, -1.85], [3.7, 0.85, 3.7], face_all("stone_bevel"), parent="head_main")
    add("head_finial", [-0.55, 23.85, -0.55], [1.1, 1.15, 1.1], face_all("core_bright"),
        parent="head_main", pivot=[0.0, 24.425, 0.0], rot=[0.0, 45.0, 0.0], light=14)

    face_details = [
        {
            "id": "chest_spirit_bullseye",
            "part": "core_gem_f",
            "kind": "geometry",
            "note": "Glowing diamond spirit core target centered on the chest breastplate",
        },
        {
            "id": "head_rune_visor",
            "part": "head_visor",
            "kind": "geometry",
            "note": "Luminous martial puppet eye visor facing +Z",
        },
        {
            "id": "sparring_cross_arms",
            "part": "arm_wrap_l",
            "kind": "geometry",
            "note": "Outstretched wooden Wing-Chun style sparring cross-arms with padded wraps",
        },
    ]

    spec = {
        "meta": {
            "name": name,
            "schema_version": 1,
            "description": f"MYRIAD Xianxia martial training dummy ({variant} variant): octagonal slate pedestal, turned hardwood spine, layered breastplate with glowing spirit core bullseye, sparring cross-arms, and carved spirit-helm head.",
        },
        "target": "item",
        "atlas": {
            "width": ATLAS_W,
            "height": ATLAS_H,
            "regions": [
                {"id": "base_fill", "rect": [0, 0, ATLAS_W, ATLAS_H], "fill": "#22303a", "palette": ["#22303a", "#304452"], "noise": 0.1},
            ],
        },
        "parts": parts,
        "face_details": face_details,
    }
    return spec, emissive


def export_mc_model(bbmodel: dict, emissive_map: dict[str, int], tex_ref: str, name: str) -> dict:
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
        light = emissive_map.get(cube["name"], 0)
        if light > 0:
            elem["light_emission"] = light
        elements.append(elem)

    return {
        "format_version": "1.21.11",
        "credit": f"Generated from art_source/training/{name}.spec.json via tools/assets/models/build_training_dummy.py",
        "ambientocclusion": False,
        "textures": {
            "0": tex_ref,
            "particle": tex_ref,
        },
        "elements": elements,
    }


def build_variant(variant: str) -> None:
    name = "training_dummy" if variant == "enemy" else "training_dummy_friendly"
    ART_DIR.mkdir(parents=True, exist_ok=True)
    spec_path = ART_DIR / f"{name}.spec.json"
    bb_path = ART_DIR / f"{name}.bbmodel"
    tex_path = ASSETS / f"textures/item/{name}.png"
    model_path = ASSETS / f"models/item/{name}.json"
    item_def_path = ASSETS / f"items/{name}.json"

    spec, emissive_map = build_spec(variant)
    spec_path.write_text(json.dumps(spec, indent=2) + "\n", encoding="utf-8")

    subprocess.run(
        [sys.executable, str(GENERATOR), str(spec_path), "-o", str(bb_path), "--png", str(tex_path), "--preserve-subgrid"],
        check=True,
    )

    atlas_bytes = paint_atlas(variant)
    tex_path.write_bytes(atlas_bytes)

    bbmodel = json.loads(bb_path.read_text(encoding="utf-8"))
    b64 = base64.b64encode(atlas_bytes).decode("ascii")
    if bbmodel.get("textures"):
        bbmodel["textures"][0]["source"] = f"data:image/png;base64,{b64}"
        bbmodel["textures"][0]["name"] = name
    bb_path.write_text(json.dumps(bbmodel, indent=2) + "\n", encoding="utf-8")

    mc_model = export_mc_model(bbmodel, emissive_map, f"myriad:item/{name}", name)
    for el in mc_model["elements"]:
        for key in ("from", "to"):
            for coord in el[key]:
                assert -16.0 <= coord <= 32.0, f"{name}/{el['name']} {key} out of MC bounds: {el[key]}"
    model_path.write_text(json.dumps(mc_model, indent=2) + "\n", encoding="utf-8")

    item_def = {"model": {"type": "minecraft:model", "model": f"myriad:item/{name}"}}
    item_def_path.write_text(json.dumps(item_def, indent=2) + "\n", encoding="utf-8")
    print(f"Generated {name}: {len(mc_model['elements'])} elements -> {model_path.relative_to(ROOT)}")


def main() -> int:
    build_variant("enemy")
    build_variant("friendly")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
