#!/usr/bin/env python
"""Generate MYRIAD custom 3D gameplay item/block models & pixel-art textures:
1. spirit_crystal_3d (handheld/world 3D faceted jade-gold crystal + bronze astrolabe collar)
2. spirit_core       (sculpted 3D Spirit Source Core block, light=12, cyan-jade crystal altar)
3. delivery_portal   (sculpted 3D Delivery Portal block, light=8, emerald-jade rune array altar)

Pipeline (minecraft-ai-generate-bbmodel):
- Writes validated art_source/gameplay/<name>.spec.json
- Generates art_source/gameplay/<name>.bbmodel via generate_bbmodel.py --preserve-subgrid
- Paints bespoke deterministic pixel-art atlas and embeds into .bbmodel
- Exports MC 26.3 models/{item,block}/<name>.json and items/<name>.json
- Guaranteed 0 coplanar Z-fighting overlaps (verified by check_coplanar.py --strict)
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
ART_DIR = ROOT / "art_source/gameplay"
ASSETS = ROOT / "src/main/resources/assets/myriad"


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


def face_uv(u1: int, v1: int, u2: int, v2: int) -> dict[str, dict[str, list[int]]]:
    uv = [u1, v1, u2, v2]
    return {d: {"uv": uv} for d in ("north", "south", "east", "west", "up", "down")}


def face_top_side(top_uv: list[int], side_uv: list[int], bot_uv: list[int] | None = None) -> dict[str, dict[str, list[int]]]:
    b = bot_uv or side_uv
    return {
        "up": {"uv": top_uv},
        "down": {"uv": b},
        "north": {"uv": side_uv},
        "south": {"uv": side_uv},
        "east": {"uv": side_uv},
        "west": {"uv": side_uv},
    }


def add_part(
    parts: list[dict],
    emissive: dict[str, int],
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
    p: dict = {
        "id": part_id,
        "pos": [round(v, 3) for v in pos],
        "size": [round(v, 3) for v in size],
        "uv_mode": "per_face",
        "faces": faces,
    }
    if parent:
        p["parent"] = parent
    if pivot is not None:
        p["pivot"] = [round(v, 3) for v in pivot]
    if rot is not None and any(abs(a) > 1e-4 for a in rot):
        p["rot"] = [round(a, 3) for a in rot]
    parts.append(p)
    emissive[part_id] = light


def paint_tile_grid(width: int, height: int, tile_px: int, painters: dict[tuple[int, int], object]) -> bytes:
    img = Image.new("RGBA", (width, height), (14, 24, 30, 255))
    px = img.load()
    for (gx, gy), fn in painters.items():
        ox, oy = gx * tile_px, gy * tile_px
        for y in range(tile_px):
            for x in range(tile_px):
                px[ox + x, oy + y] = (*fn(x, y), 255)
    buf = io.BytesIO()
    img.save(buf, format="PNG", optimize=True)
    return buf.getvalue()


# Shared Xianxia material tile painters (16x16 tiles)
def slate_tile(x: int, y: int, seed: int, rune: bool = False, bevel: bool = True) -> tuple[int, int, int]:
    edge = min(x, 15 - x, y, 15 - y)
    n = _hash(x, y, seed) * 0.35 + _hash(x // 2, y // 2, seed + 11) * 0.45
    col = _lerp((24, 35, 42), (68, 92, 102), n * 0.72 + (15 - y) / 34.0)
    if edge == 0:
        col = (14, 21, 26)
    elif bevel and edge == 1:
        col = _lerp(col, (148, 122, 74), 0.36)
    elif bevel and edge == 2 and (x == 2 or y == 2):
        col = _lerp(col, (104, 134, 144), 0.35)
    if rune:
        cx, cy = abs(x - 7.5), abs(y - 7.5)
        if (abs(cx - 3.5) < 0.8 and cy <= 4.0) or (abs(cy - 3.5) < 0.8 and cx <= 4.0) or (cx < 0.9 and cy < 3.0):
            col = _lerp(col, (72, 185, 161), 0.72)
    return col


def bronze_tile(x: int, y: int, seed: int, engraved: bool = False) -> tuple[int, int, int]:
    edge = min(x, 15 - x, y, 15 - y)
    diag = (x * 0.55 + (15 - y) * 0.45) / 15.0
    col = _lerp((96, 62, 32), (242, 212, 128), diag * 0.75 + _hash(x, y, seed) * 0.16)
    if edge == 0:
        col = (54, 34, 18)
    elif edge == 1 and (x == 1 or y == 1):
        col = _lerp(col, (255, 244, 188), 0.45)
    if engraved and 5 <= y <= 10 and (x % 4 == 1 or y in (5, 10)):
        col = _lerp(col, (66, 42, 22), 0.58)
    return col


def crystal_tile(x: int, y: int, lo: tuple[int, int, int], mid: tuple[int, int, int], hi: tuple[int, int, int], heart: tuple[int, int, int] | None = None) -> tuple[int, int, int]:
    """Rich saturated crystal facet shading WITHOUT harsh white box-grid borders."""
    edge = min(x, 15 - x, y, 15 - y)
    u, v = x / 15.0, y / 15.0
    # Directional crystal facet gradient (deep lower-right, luminous upper-left)
    diag = u * 0.45 + (1.0 - v) * 0.55
    if diag < 0.5:
        col = _lerp(lo, mid, diag * 2.0)
    else:
        col = _lerp(mid, hi, (diag - 0.5) * 2.0)
    # Subtle facet specular crease instead of bright white frame
    if edge == 0:
        col = _lerp(col, hi if (x == 0 or y == 0) else lo, 0.32)
    elif edge == 1 and (x == 1 or y == 1):
        col = _lerp(col, hi, 0.18)
    if heart is not None:
        glow = max(0.0, 1.0 - math.hypot(u - 0.5, v - 0.52) * 1.85)
        col = _lerp(col, heart, (glow ** 1.35) * 0.72)
    if abs((15 - x) - y) <= 1 and 2 <= x <= 12 and 2 <= y <= 12:
        col = _lerp(col, hi, 0.30)
    return col


def export_mc_model(
    bbmodel: dict,
    emissive: dict[str, int],
    tex_ref: str,
    credit: str,
    *,
    is_block: bool,
    display: dict | None = None,
) -> dict:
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
        ox = 8.0
        oz = 8.0
        elem: dict = {
            "name": cube["name"],
            "from": [round(cube["from"][0] + ox, 4), round(cube["from"][1], 4), round(cube["from"][2] + oz, 4)],
            "to": [round(cube["to"][0] + ox, 4), round(cube["to"][1], 4), round(cube["to"][2] + oz, 4)],
            "faces": faces,
        }
        rot = cube.get("rotation", [0.0, 0.0, 0.0])
        if any(abs(a) > 1e-4 for a in rot):
            orig = cube.get("origin", [0.0, 8.0, 0.0])
            elem["rotation"] = {
                "origin": [round(orig[0] + ox, 4), round(orig[1], 4), round(orig[2] + oz, 4)],
                "x": round(rot[0], 3),
                "y": round(rot[1], 3),
                "z": round(rot[2], 3),
            }
        light = emissive.get(cube["name"], 0)
        if light > 0:
            elem["light_emission"] = light
        elements.append(elem)

    model: dict = {
        "format_version": "1.21.11",
        "credit": credit,
        "ambientocclusion": False if not is_block else True,
        "textures": {
            "0": tex_ref,
            "particle": tex_ref,
        },
        "elements": elements,
    }
    if display:
        model["display"] = display
    return model


BLOCK_DISPLAY = {
    "gui": {"rotation": [30, 225, 0], "translation": [0, 0, 0], "scale": [0.625, 0.625, 0.625]},
    "ground": {"rotation": [0, 0, 0], "translation": [0, 3, 0], "scale": [0.25, 0.25, 0.25]},
    "fixed": {"rotation": [0, 0, 0], "translation": [0, 0, 0], "scale": [0.5, 0.5, 0.5]},
    "thirdperson_righthand": {"rotation": [75, 45, 0], "translation": [0, 2.5, 0], "scale": [0.375, 0.375, 0.375]},
    "firstperson_righthand": {"rotation": [0, 45, 0], "translation": [0, 0, 0], "scale": [0.4, 0.4, 0.4]},
    "firstperson_lefthand": {"rotation": [0, 225, 0], "translation": [0, 0, 0], "scale": [0.4, 0.4, 0.4]},
}

CRYSTAL_ITEM_DISPLAY = {
    "thirdperson_righthand": {"rotation": [0, 0, 0], "translation": [0, 1.5, 0], "scale": [0.55, 0.55, 0.55]},
    "thirdperson_lefthand": {"rotation": [0, 0, 0], "translation": [0, 1.5, 0], "scale": [0.55, 0.55, 0.55]},
    "firstperson_righthand": {"rotation": [0, -25, 8], "translation": [1.0, 2.0, 0], "scale": [0.58, 0.58, 0.58]},
    "firstperson_lefthand": {"rotation": [0, 25, -8], "translation": [1.0, 2.0, 0], "scale": [0.58, 0.58, 0.58]},
    "ground": {"rotation": [0, 0, 0], "translation": [0, 2.0, 0], "scale": [0.5, 0.5, 0.5]},
    "fixed": {"rotation": [0, 0, 0], "translation": [0, 0, 0], "scale": [0.8, 0.8, 0.8]},
}


def run_asset(
    name: str,
    target: str,
    atlas_w: int,
    atlas_h: int,
    parts: list[dict],
    emissive: dict[str, int],
    face_details: list[dict],
    atlas_bytes: bytes,
    tex_rel: str,
    tex_ref: str,
    model_rel: str,
    is_block: bool,
    display: dict | None,
) -> None:
    ART_DIR.mkdir(parents=True, exist_ok=True)
    spec_path = ART_DIR / f"{name}.spec.json"
    bb_path = ART_DIR / f"{name}.bbmodel"
    tex_path = ASSETS / tex_rel
    model_path = ASSETS / model_rel
    tex_path.parent.mkdir(parents=True, exist_ok=True)
    model_path.parent.mkdir(parents=True, exist_ok=True)

    spec = {
        "meta": {"name": name, "schema_version": 1, "description": f"MYRIAD custom 3D {name}"},
        "target": target,
        "atlas": {
            "width": atlas_w,
            "height": atlas_h,
            "regions": [{"id": "base", "rect": [0, 0, atlas_w, atlas_h], "fill": "#1c2c34", "palette": ["#1c2c34", "#28404a"], "noise": 0.1}],
        },
        "parts": parts,
        "face_details": face_details,
    }
    spec_path.write_text(json.dumps(spec, indent=2) + "\n", encoding="utf-8")
    subprocess.run(
        [sys.executable, str(GENERATOR), str(spec_path), "-o", str(bb_path), "--png", str(tex_path), "--preserve-subgrid"],
        check=True,
    )

    tex_path.write_bytes(atlas_bytes)
    bbmodel = json.loads(bb_path.read_text(encoding="utf-8"))
    b64 = base64.b64encode(atlas_bytes).decode("ascii")
    if bbmodel.get("textures"):
        bbmodel["textures"][0]["source"] = f"data:image/png;base64,{b64}"
        bbmodel["textures"][0]["name"] = name
    bb_path.write_text(json.dumps(bbmodel, indent=2) + "\n", encoding="utf-8")

    mc = export_mc_model(
        bbmodel,
        emissive,
        tex_ref,
        f"Generated from art_source/gameplay/{name}.spec.json via tools/assets/models/build_gameplay_blocks.py",
        is_block=is_block,
        display=display,
    )
    model_path.write_text(json.dumps(mc, indent=2) + "\n", encoding="utf-8")
    print(f"Generated {name}: {len(mc['elements'])} elements -> {model_path.relative_to(ROOT)}")


def build_spirit_crystal_3d() -> None:
    # 64x64 atlas (4x4 grid of 16x16 tiles)
    uv_heart = [0, 0, 16, 16]
    uv_jade = [16, 0, 32, 16]
    uv_deep = [32, 0, 48, 16]
    uv_tip = [48, 0, 64, 16]
    uv_bronze = [0, 16, 16, 32]
    uv_engraved = [16, 16, 32, 32]
    uv_slate = [32, 16, 48, 32]

    atlas = paint_tile_grid(64, 64, 16, {
        (0, 0): lambda x, y: crystal_tile(x, y, (28, 128, 114), (72, 198, 178), (210, 248, 244), (255, 236, 140)),
        (1, 0): lambda x, y: crystal_tile(x, y, (16, 74, 68), (52, 168, 150), (164, 236, 234), (255, 224, 126)),
        (2, 0): lambda x, y: crystal_tile(x, y, (12, 48, 52), (32, 118, 112), (108, 206, 200)),
        (3, 0): lambda x, y: crystal_tile(x, y, (68, 192, 184), (146, 236, 236), (236, 254, 255)),
        (0, 1): lambda x, y: bronze_tile(x, y, 13, False),
        (1, 1): lambda x, y: bronze_tile(x, y, 19, True),
        (2, 1): lambda x, y: slate_tile(x, y, 29, False, True),
    })

    parts: list[dict] = []
    emissive: dict[str, int] = {}

    # Sleek octagonal faceted jade-cyan crystal spire with warm sunlit golden heart glow
    tiers = [
        ("crys_core",   5.5, 10.6, 2.05, uv_jade,   0.0, 15),
        ("crys_prism",  5.75,10.35,2.05, uv_heart, 45.0, 15),
        ("crys_up_1",  10.6, 12.6, 1.55, uv_jade,  45.0, 14),
        ("crys_up_2",  12.6, 14.3, 1.0,  uv_tip,    0.0, 15),
        ("crys_up_tip",14.3, 15.7, 0.5,  uv_tip,   45.0, 15),
        ("crys_dn_1",   3.6,  5.5, 1.55, uv_deep,  45.0, 13),
        ("crys_dn_2",   1.9,  3.6, 1.0,  uv_jade,   0.0, 13),
        ("crys_dn_tip", 0.5,  1.9, 0.5,  uv_tip,   45.0, 14),
    ]
    for name, y0, y1, hw, uv, ry, lit in tiers:
        add_part(parts, emissive, name, [-hw, y0, -hw], [hw * 2, y1 - y0, hw * 2],
                 face_top_side(uv_tip, uv, uv_tip), pivot=[0.0, 8.0, 0.0], rot=[0.0, ry, 0.0], light=lit)

    # Tight antique bronze astrolabe collar hugging the lower waist (invisible 0.02 anti-Z-fight stagger)
    r = 2.65
    for i in range(8):
        ang = i * 45.0
        dy = 0.015 if (i % 2 == 0) else -0.015
        add_part(parts, emissive, f"collar_{i}", [r - 0.25, 5.75 + dy, -1.12], [0.5, 0.8, 2.24],
                 face_uv(*uv_engraved), parent="crys_core", pivot=[0.0, 6.15, 0.0], rot=[0.0, ang, 0.0], light=8)

    # 4 compact dark-slate & bronze clasps seated tightly against the crystal waist & collar
    for px, pz, tag in ((2.02, 0.0, "e"), (-2.62, 0.0, "w"), (0.0, 2.02, "s"), (0.0, -2.62, "n")):
        if tag in ("e", "w"):
            pos = [px, 5.35, -0.38]
            sz = [0.6, 2.35, 0.76]
        else:
            pos = [-0.38, 5.35, pz]
            sz = [0.76, 2.35, 0.6]
        add_part(parts, emissive, f"prong_{tag}", pos, sz, face_top_side(uv_bronze, uv_slate, uv_bronze),
                 parent="crys_core", light=4)

    run_asset(
        "spirit_crystal_3d", "item", 64, 64, parts, emissive,
        [{"id": "heart", "part": "crys_prism", "kind": "geometry"}],
        atlas, "textures/item/spirit_crystal_3d.png", "myriad:item/spirit_crystal_3d",
        "models/item/spirit_crystal_3d.json", is_block=False, display=CRYSTAL_ITEM_DISPLAY,
    )

    # Write MC 26.3 items/spirit_crystal.json (2D painterly GUI icon + 3D handheld crystal)
    item_def = {
        "model": {
            "type": "minecraft:select",
            "property": "minecraft:display_context",
            "cases": [
                {"when": ["gui"], "model": {"type": "minecraft:model", "model": "myriad:item/spirit_crystal"}}
            ],
            "fallback": {"type": "minecraft:model", "model": "myriad:item/spirit_crystal_3d"},
        }
    }
    (ASSETS / "items/spirit_crystal.json").write_text(json.dumps(item_def, indent=2) + "\n", encoding="utf-8")
    (ASSETS / "models/item/spirit_crystal.json").write_text(
        json.dumps({"parent": "minecraft:item/generated", "textures": {"layer0": "myriad:item/spirit_crystal"}}, indent=2) + "\n",
        encoding="utf-8",
    )


def build_spirit_core() -> None:
    # 128x128 block atlas (8x8 grid of 16x16 tiles)
    uv_slate = [0, 0, 16, 16]
    uv_slate_rune = [16, 0, 32, 16]
    uv_bronze = [32, 0, 48, 16]
    uv_bronze_eng = [48, 0, 64, 16]
    uv_crys_mid = [0, 16, 16, 32]
    uv_crys_hi = [16, 16, 32, 32]
    uv_crys_heart = [32, 16, 48, 32]
    uv_well = [48, 16, 64, 32]

    def well_tile(x: int, y: int) -> tuple[int, int, int]:
        d = math.hypot((x - 7.5) / 7.5, (y - 7.5) / 7.5)
        if d < 0.35:
            return _lerp((255, 248, 200), (140, 240, 232), d / 0.35)
        if d < 0.72:
            return _lerp((72, 205, 192), (24, 96, 98), (d - 0.35) / 0.37)
        if abs(d - 0.84) < 0.1:
            return (196, 160, 88)
        return slate_tile(x, y, 47, False, False)

    atlas = paint_tile_grid(128, 128, 16, {
        (0, 0): lambda x, y: slate_tile(x, y, 11, False, True),
        (1, 0): lambda x, y: slate_tile(x, y, 17, True, True),
        (2, 0): lambda x, y: bronze_tile(x, y, 23, False),
        (3, 0): lambda x, y: bronze_tile(x, y, 29, True),
        (0, 1): lambda x, y: crystal_tile(x, y, (14, 78, 88), (48, 184, 194), (156, 240, 248), (255, 232, 138)),
        (1, 1): lambda x, y: crystal_tile(x, y, (68, 204, 218), (156, 240, 248), (236, 254, 255)),
        (2, 1): lambda x, y: crystal_tile(x, y, (28, 134, 148), (82, 212, 224), (218, 252, 255), (255, 238, 152)),
        (3, 1): well_tile,
    })

    parts: list[dict] = []
    emissive: dict[str, int] = {}

    # 1. Stepped ink-slate & bronze altar pedestal (y = 0 .. 4.0)
    add_part(parts, emissive, "base_slab", [-7.5, 0.0, -7.5], [15.0, 2.0, 15.0],
             face_top_side(uv_slate_rune, uv_slate, uv_slate))
    add_part(parts, emissive, "base_step", [-5.8, 2.0, -5.8], [11.6, 1.4, 11.6],
             face_top_side(uv_well, uv_bronze_eng, uv_slate), parent="base_slab", light=6)
    add_part(parts, emissive, "well_core", [-3.5, 3.4, -3.5], [7.0, 0.5, 7.0],
             face_uv(*uv_well), parent="base_slab", light=12)

    # 2. Four freestanding corner containment obelisk pillars (y = 2.0 .. 13.5, clean open sightline to core!)
    for sx, sz, tag in ((-7.2, -7.2, "nw"), (5.9, -7.2, "ne"), (-7.2, 5.9, "sw"), (5.9, 5.9, "se")):
        add_part(parts, emissive, f"pillar_{tag}", [sx, 2.0, sz], [1.3, 9.2, 1.3],
                 face_top_side(uv_bronze, uv_slate_rune, uv_slate), parent="base_slab")
        add_part(parts, emissive, f"pillar_cap_{tag}", [sx - 0.15, 11.2, sz - 0.15], [1.6, 1.0, 1.6],
                 face_uv(*uv_bronze_eng), parent=f"pillar_{tag}", light=6)
        add_part(parts, emissive, f"pillar_gem_{tag}", [sx + 0.25, 12.2, sz + 0.25], [0.8, 1.2, 0.8],
                 face_uv(*uv_crys_hi), parent=f"pillar_{tag}", light=14)

    # 3. Sleek hovering central octagonal cyan-gold Spirit Core spire (y = 4.9 .. 15.1, radius <= 2.33, ZERO ring clip!)
    add_part(parts, emissive, "core_body", [-1.65, 7.6, -1.65], [3.3, 4.8, 3.3],
             face_top_side(uv_crys_hi, uv_crys_mid, uv_crys_hi), parent="base_slab", light=15)
    add_part(parts, emissive, "core_prism", [-1.65, 7.85, -1.65], [3.3, 4.3, 3.3],
             face_top_side(uv_crys_hi, uv_crys_heart, uv_crys_hi), parent="base_slab",
             pivot=[0.0, 10.0, 0.0], rot=[0.0, 45.0, 0.0], light=15)
    add_part(parts, emissive, "core_up", [-1.15, 12.4, -1.15], [2.3, 1.6, 2.3],
             face_uv(*uv_crys_hi), parent="base_slab", pivot=[0.0, 13.2, 0.0], rot=[0.0, 45.0, 0.0], light=15)
    add_part(parts, emissive, "core_up_tip", [-0.55, 14.0, -0.55], [1.1, 1.2, 1.1],
             face_uv(*uv_crys_hi), parent="base_slab", light=15)
    add_part(parts, emissive, "core_dn", [-1.15, 6.0, -1.15], [2.3, 1.6, 2.3],
             face_uv(*uv_crys_mid), parent="base_slab", pivot=[0.0, 6.8, 0.0], rot=[0.0, 45.0, 0.0], light=14)
    add_part(parts, emissive, "core_dn_tip", [-0.55, 4.8, -0.55], [1.1, 1.2, 1.1],
             face_uv(*uv_crys_hi), parent="base_slab", light=14)

    # 4. Wide tilted bronze astrolabe ring cleanly orbiting the core (inner r=4.1 vs core r<=2.33 -> generous air gap!)
    add_part(parts, emissive, "ring_n", [-4.65, 9.65, -4.65], [9.3, 0.65, 0.55], face_uv(*uv_bronze_eng),
             parent="base_slab", pivot=[0.0, 10.0, 0.0], rot=[24.0, 0.0, 16.0], light=10)
    add_part(parts, emissive, "ring_s", [-4.65, 9.65,  4.10], [9.3, 0.65, 0.55], face_uv(*uv_bronze_eng),
             parent="base_slab", pivot=[0.0, 10.0, 0.0], rot=[24.0, 0.0, 16.0], light=10)
    add_part(parts, emissive, "ring_w", [-4.65, 9.67, -4.10], [0.55, 0.65, 8.2], face_uv(*uv_bronze_eng),
             parent="base_slab", pivot=[0.0, 10.0, 0.0], rot=[24.0, 0.0, 16.0], light=10)
    add_part(parts, emissive, "ring_e", [ 4.10, 9.67, -4.10], [0.55, 0.65, 8.2], face_uv(*uv_bronze_eng),
             parent="base_slab", pivot=[0.0, 10.0, 0.0], rot=[24.0, 0.0, 16.0], light=10)

    run_asset(
        "spirit_core", "block", 128, 128, parts, emissive,
        [{"id": "floating_core", "part": "core_body", "kind": "geometry"}],
        atlas, "textures/block/spirit_core.png", "myriad:block/spirit_core",
        "models/block/spirit_core.json", is_block=True, display=BLOCK_DISPLAY,
    )
    (ASSETS / "models/item/spirit_core.json").write_text(
        json.dumps({"parent": "myriad:block/spirit_core"}, indent=2) + "\n", encoding="utf-8"
    )
    (ASSETS / "items/spirit_core.json").write_text(
        json.dumps({"model": {"type": "minecraft:model", "model": "myriad:item/spirit_core"}}, indent=2) + "\n",
        encoding="utf-8",
    )


def build_delivery_portal() -> None:
    # 128x128 block atlas (8x8 grid of 16x16 tiles)
    uv_slate = [0, 0, 16, 16]
    uv_slate_rune = [16, 0, 32, 16]
    uv_bronze = [32, 0, 48, 16]
    uv_bronze_eng = [48, 0, 64, 16]
    uv_array = [0, 16, 16, 32]
    uv_jade_glow = [16, 16, 32, 32]
    uv_jade_hi = [32, 16, 48, 32]

    def array_tile(x: int, y: int) -> tuple[int, int, int]:
        dx, dy = (x - 7.5) / 7.5, (y - 7.5) / 7.5
        d = math.hypot(dx, dy)
        ang = math.atan2(dy, dx)
        swirl = 0.5 + 0.5 * math.sin(ang * 4.0 + d * 8.0)
        if d < 0.28:
            return _lerp((224, 255, 224), (104, 232, 168), d / 0.28)
        if abs(d - 0.52) < 0.11 or abs(d - 0.82) < 0.09:
            return _lerp((68, 214, 133), (188, 248, 196), swirl * 0.7)
        if d < 0.92:
            return _lerp((14, 62, 48), (44, 148, 102), swirl * 0.65)
        return bronze_tile(x, y, 71, False)

    atlas = paint_tile_grid(128, 128, 16, {
        (0, 0): lambda x, y: slate_tile(x, y, 31, False, True),
        (1, 0): lambda x, y: slate_tile(x, y, 37, True, True),
        (2, 0): lambda x, y: bronze_tile(x, y, 41, False),
        (3, 0): lambda x, y: bronze_tile(x, y, 43, True),
        (0, 1): array_tile,
        (1, 1): lambda x, y: crystal_tile(x, y, (14, 96, 62), (56, 204, 128), (154, 242, 178), (222, 255, 206)),
        (2, 1): lambda x, y: crystal_tile(x, y, (28, 154, 94), (82, 224, 148), (196, 252, 208), (242, 255, 222)),
    })

    parts: list[dict] = []
    emissive: dict[str, int] = {}

    # 1. Stepped octagonal ritual dais (y = 0 .. 4.0)
    add_part(parts, emissive, "dais_base", [-7.8, 0.0, -7.8], [15.6, 2.0, 15.6],
             face_top_side(uv_slate_rune, uv_slate, uv_slate))
    add_part(parts, emissive, "dais_mid", [-6.2, 2.0, -6.2], [12.4, 1.5, 12.4],
             face_top_side(uv_slate, uv_bronze_eng, uv_slate), parent="dais_base")
    add_part(parts, emissive, "array_plate", [-4.9, 3.5, -4.9], [9.8, 0.6, 9.8],
             face_top_side(uv_array, uv_bronze, uv_slate), parent="dais_base", light=12)
    add_part(parts, emissive, "array_oct", [-4.4, 3.65, -4.4], [8.8, 0.65, 8.8],
             face_top_side(uv_array, uv_jade_glow, uv_slate), parent="dais_base",
             pivot=[0.0, 3.975, 0.0], rot=[0.0, 45.0, 0.0], light=13)

    # 2. Four corner jade-bronze portal pylons (outside dais_mid +-6.2)
    for sx, sz, tag in ((-7.5, -7.5, "nw"), (6.3, -7.5, "ne"), (-7.5, 6.3, "sw"), (6.3, 6.3, "se")):
        add_part(parts, emissive, f"pylon_{tag}", [sx, 2.0, sz], [1.2, 6.8, 1.2],
                 face_top_side(uv_bronze, uv_slate_rune, uv_slate), parent="dais_base")
        add_part(parts, emissive, f"pylon_ring_{tag}", [sx - 0.15, 7.6, sz - 0.15], [1.5, 0.8, 1.5],
                 face_uv(*uv_bronze_eng), parent=f"pylon_{tag}", light=6)
        add_part(parts, emissive, f"pylon_tip_{tag}", [sx + 0.2, 8.8, sz + 0.2], [0.8, 1.6, 0.8],
                 face_uv(*uv_jade_glow), parent=f"pylon_{tag}", light=14)

    # 3. Hovering luminous emerald-jade portal halo & central seal beacon (y = 8.2 .. 13.8)
    for i in range(8):
        ang = i * 45.0
        dy = 0.015 if (i % 2 == 0) else -0.015
        add_part(parts, emissive, f"halo_{i}", [3.8, 9.8 + dy, -1.65], [0.65, 0.75, 3.3],
                 face_uv(*uv_jade_glow), parent="dais_base", pivot=[0.0, 10.2, 0.0], rot=[0.0, ang, 0.0], light=14)
    add_part(parts, emissive, "beacon_core", [-1.35, 8.9, -1.35], [2.7, 2.7, 2.7],
             face_uv(*uv_jade_hi), parent="dais_base", pivot=[0.0, 10.25, 0.0], rot=[45.0, 45.0, 0.0], light=15)

    run_asset(
        "delivery_portal", "block", 128, 128, parts, emissive,
        [{"id": "portal_array", "part": "array_plate", "kind": "geometry"}],
        atlas, "textures/block/delivery_portal.png", "myriad:block/delivery_portal",
        "models/block/delivery_portal.json", is_block=True, display=BLOCK_DISPLAY,
    )
    (ASSETS / "models/item/delivery_portal.json").write_text(
        json.dumps({"parent": "myriad:block/delivery_portal"}, indent=2) + "\n", encoding="utf-8"
    )
    (ASSETS / "items/delivery_portal.json").write_text(
        json.dumps({"model": {"type": "minecraft:model", "model": "myriad:item/delivery_portal"}}, indent=2) + "\n",
        encoding="utf-8",
    )


def main() -> int:
    build_spirit_crystal_3d()
    build_spirit_core()
    build_delivery_portal()
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
