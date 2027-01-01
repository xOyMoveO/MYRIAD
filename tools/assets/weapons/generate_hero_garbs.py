"""Generate dynamic third-person cosmetics for MYRIAD heroes.

Outputs editable .spec.json + .bbmodel under art_source/<hero>-garb/ and exports
per-bone Minecraft item models, item definitions, and 64x16 palette atlases under
src/main/resources/assets/myriad/.
"""
from __future__ import annotations

from itertools import count
import json
from pathlib import Path
import sys
from uuid import NAMESPACE_URL, uuid5

ROOT = Path(__file__).resolve().parents[3]
ASSETS = ROOT / "src/main/resources/assets/myriad"

sys.path.insert(0, str(ROOT / ".agents/skills/minecraft-ai-generate-bbmodel/scripts"))
import generate_bbmodel as compiler


def make_builder(palette: dict[str, str]):
    regions = [{"id": k, "rect": [i * 4, 0, 4, 4], "fill": c} for i, (k, c) in enumerate(palette.items())]
    keys = list(palette.keys())
    parts: list[dict] = []

    def box(group: str, mat: str, x: float, y: float, z: float, w: float, h: float, d: float):
        u = keys.index(mat) * 4
        face = {"region": mat, "uv": [u + 1, 1, u + 3, 3]}
        parts.append({
            "id": f"{group}_{mat}_{len(parts)}",
            "pos": [8 + x - w / 2, 8 - y - h, 8 - z - d / 2],
            "size": [w, h, d],
            "uv_mode": "per_face",
            "faces": {s: face for s in ("north", "south", "east", "west", "up", "down")},
        })

    return regions, parts, box


# ---------------------------------------------------------------------------
# 1. CHIXIAO (破军·赤霄) — Tight red topknot & copper crown, hematite lamellar armor,
#    raised asymmetric crimson-gold war banner (NO flames/lava)
# ---------------------------------------------------------------------------
def spec_chixiao() -> tuple[dict, dict[str, tuple[float, float, float]]]:
    palette = {
        "iron_dark": "#242026",
        "iron_mid": "#3B3640",
        "iron_hi": "#595261",
        "lacquer_dark": "#5A1419",
        "lacquer_mid": "#891E23",
        "lacquer_hi": "#B82D30",
        "copper_dark": "#6E4A2C",
        "copper_mid": "#A4713E",
        "copper_hi": "#D49E5A",
        "gold_inlay": "#F2C96B",
        "hair_red": "#7A241E",
        "hair_hi": "#A3362B",
    }
    pivots = {
        "topknot": (0.0, -7.75, 0.5),
        "banner": (0.0, 2.5, 2.5),
        "shoulder_l": (6.0, 1.0, 0.0),
        "shoulder_r": (-6.0, 1.0, 0.0),
        "tassets": (0.0, 9.75, 0.0),
    }
    regions, parts, box = make_builder(palette)

    # 1. Tight red topknot + fitted copper battle crown strictly on top of head (zero face/brow obstruction)
    box("topknot", "copper_dark", 0.0, -8.5, 0.5, 3.0, 0.5, 3.0)
    box("topknot", "copper_mid", 0.0, -9.375, 0.5, 2.5, 0.875, 2.5)
    box("topknot", "gold_inlay", 0.0, -9.25, -0.875, 1.125, 0.625, 0.25)
    box("topknot", "lacquer_hi", 0.0, -9.125, -1.0625, 0.5, 0.375, 0.125)
    box("topknot", "hair_red", 0.0, -11.125, 0.5, 2.125, 1.75, 2.125)
    box("topknot", "hair_hi", 0.0, -11.625, 0.5, 1.375, 0.5, 1.375)
    box("topknot", "copper_hi", 0.0, -9.875, 0.5, 4.0, 0.25, 0.25)
    # Short rear lacquer crown ribbon knot flush against upper rear crown
    box("topknot", "copper_dark", 0.0, -8.375, 2.1875, 1.25, 0.5, 0.375)
    box("topknot", "lacquer_mid", -0.5, -7.875, 2.3125, 0.5, 1.25, 0.25)
    box("topknot", "lacquer_mid", 0.5, -7.875, 2.3125, 0.5, 1.5, 0.25)

    # 2. Back-mounted War Banner (靠旗) & Hematite Spine Rack (raised clear of left pauldron, 0 coplanar faces)
    box("banner", "iron_dark", 0.0, 0.75, 2.375, 5.75, 7.25, 0.625)
    box("banner", "iron_mid", 0.0, 1.25, 2.875, 4.25, 6.0, 0.375)
    box("banner", "copper_dark", 0.0, 0.5, 3.0625, 5.25, 0.75, 0.75)
    box("banner", "copper_dark", 0.0, 7.25, 3.0625, 5.25, 0.75, 0.75)
    # Four matte copper spine lock studs (valor glow overlays align just behind z=3.375)
    for sy in (1.75, 3.125, 4.5, 5.875):
        box("banner", "copper_mid", 0.0, sy, 3.1875, 1.25, 0.875, 0.25)
    # Tall forged banner pole behind upper-left spine, stepped back cleanly at z=4.25
    px = 1.5
    box("banner", "copper_dark", px, 0.25, 3.9375, 1.0, 6.75, 0.875)
    box("banner", "iron_mid", px, -13.25, 4.25, 0.625, 13.5, 0.625)
    box("banner", "copper_hi", px, -14.0, 4.25, 1.0, 0.75, 1.0)
    box("banner", "iron_hi", px, -16.0, 4.25, 0.75, 2.0, 0.5)
    box("banner", "gold_inlay", px, -16.75, 4.25, 0.375, 0.75, 0.375)
    # Crossbar & raised crimson-gold war pennant cleanly clearing shoulder_l (zero coplanar overlaps)
    box("banner", "copper_mid", px + 2.4375, -13.125, 4.375, 4.25, 0.5, 0.5)
    box("banner", "gold_inlay", px + 4.8125, -13.25, 4.375, 0.5, 0.75, 0.625)
    box("banner", "lacquer_dark", px + 2.3125, -12.625, 4.5, 3.5, 2.0, 0.5)
    box("banner", "lacquer_mid", px + 2.375, -10.625, 4.625, 3.375, 4.25, 0.5)
    box("banner", "gold_inlay", px + 2.375, -9.875, 5.0, 1.375, 2.375, 0.25)
    box("banner", "lacquer_hi", px + 2.375, -6.375, 4.75, 3.125, 1.375, 0.5)
    box("banner", "copper_hi", px + 2.375, -5.0, 4.75, 3.125, 0.375, 0.75)
    # Crisp serrated hem tabs well above shoulder
    for idx, dx in enumerate((-0.9375, 0.0, 0.9375)):
        drop = 1.125 if idx == 1 else 0.75
        box("banner", "lacquer_mid" if idx == 1 else "lacquer_dark", px + 2.375 + dx, -4.625, 4.9375, 0.75, drop, 0.25)

    # 3. Broad hematite lamellar left pauldron & vambrace (leftArm)
    lx = 6.0
    box("shoulder_l", "iron_dark", lx + 0.25, -0.75, 0.0, 5.25, 1.625, 4.875)
    box("shoulder_l", "lacquer_mid", lx + 0.625, -1.875, 0.0, 5.375, 1.125, 4.625)
    box("shoulder_l", "iron_mid", lx + 1.0, -2.625, 0.0, 4.5, 0.75, 4.125)
    box("shoulder_l", "copper_mid", lx + 1.375, -3.125, 0.0, 3.25, 0.5, 3.25)
    box("shoulder_l", "gold_inlay", lx + 1.375, -3.375, 0.0, 1.625, 0.25, 1.625)
    box("shoulder_l", "copper_dark", lx + 0.375, 0.875, 0.0, 5.125, 0.5, 4.75)
    box("shoulder_l", "lacquer_dark", lx + 0.25, 1.375, 0.0, 4.875, 0.75, 4.5)
    box("shoulder_l", "copper_mid", lx, 6.25, 0.0, 4.625, 0.375, 4.625)
    box("shoulder_l", "iron_dark", lx, 6.625, 0.0, 4.5, 2.375, 4.5)
    box("shoulder_l", "lacquer_hi", lx + 2.375, 7.0, 0.0, 0.25, 1.5, 1.5)

    # 4. Angled sword-arm right lamellar shoulder & bracer (rightArm)
    rx = -6.0
    box("shoulder_r", "iron_dark", rx - 0.125, -0.625, 0.0, 5.0, 1.5, 4.75)
    box("shoulder_r", "lacquer_mid", rx - 0.5, -1.625, 0.0, 4.625, 1.0, 4.375)
    box("shoulder_r", "copper_mid", rx - 0.75, -2.125, 0.0, 3.25, 0.5, 3.5)
    box("shoulder_r", "copper_dark", rx - 0.25, 0.875, 0.0, 4.875, 0.5, 4.625)
    box("shoulder_r", "copper_mid", rx, 6.25, 0.0, 4.625, 0.375, 4.625)
    box("shoulder_r", "iron_mid", rx, 6.625, 0.0, 4.5, 2.375, 4.5)
    box("shoulder_r", "copper_hi", rx - 2.375, 7.0, 0.0, 0.25, 1.375, 1.375)

    # 5. Waist belt, brass beast buckle & lamellar war tassets (body bone)
    box("tassets", "iron_dark", 0.0, 9.5, -2.25, 8.375, 1.5, 0.375)
    box("tassets", "iron_dark", 0.0, 9.5, 2.25, 8.375, 1.5, 0.375)
    box("tassets", "iron_mid", 4.25, 9.5, 0.0, 0.375, 1.5, 4.125)
    box("tassets", "iron_mid", -4.25, 9.5, 0.0, 0.375, 1.5, 4.125)
    box("tassets", "copper_mid", 0.0, 9.25, -2.625, 2.5, 2.0, 0.375)
    box("tassets", "gold_inlay", 0.0, 9.625, -2.875, 1.25, 1.125, 0.125)
    box("tassets", "lacquer_dark", 0.0, 11.25, -2.5, 3.25, 3.0, 0.375)
    box("tassets", "copper_hi", 0.0, 14.25, -2.5, 3.25, 0.375, 0.5)
    box("tassets", "lacquer_mid", 0.0, 11.0, 2.5, 7.5, 3.25, 0.375)
    box("tassets", "iron_mid", 0.0, 14.25, 2.5, 7.5, 0.625, 0.5)
    for sx in (-4.375, 4.375):
        box("tassets", "iron_dark", sx, 11.0, 0.0, 0.5, 2.75, 4.0)
        box("tassets", "lacquer_hi", sx + (0.3125 if sx > 0 else -0.3125), 11.5, 0.0, 0.125, 1.75, 2.5)

    spec = {
        "meta": {"name": "chixiao_garb", "description": "Chixiao third-person cosmetics (red topknot, war banner, lamellar pauldrons, tassets)", "schema_version": 1},
        "target": "item",
        "atlas": {"width": 64, "height": 16, "regions": regions},
        "parts": parts,
        "face_details": [],
    }
    return spec, pivots


# ---------------------------------------------------------------------------
# 2. TIANXING (雷部·天刑) — High midnight-blue ponytail clear of wheel,
#    continuous octagonal spinning thunder wheel, silver-navy pauldrons, swallowtail coat
# ---------------------------------------------------------------------------
def spec_tianxing() -> tuple[dict, dict[str, tuple[float, float, float]]]:
    palette = {
        "hair_dark": "#101B33",
        "hair_mid": "#1A2C52",
        "hair_hi": "#2B467A",
        "navy_dark": "#14213A",
        "navy_mid": "#20345B",
        "silver_mid": "#AEBECD",
        "silver_hi": "#E1EAF5",
        "gold_mid": "#C7A04C",
        "gold_hi": "#F0D584",
        "cobalt": "#2A69C4",
        "cyan_glow": "#57DCFF",
        "arc_white": "#E8FBFF",
    }
    pivots = {
        "ponytail": (0.0, -6.75, 4.25),
        "clasp": (0.0, -6.75, 4.25),
        "ring": (0.0, 3.0, 4.5),
        "shoulder_l": (6.0, 1.0, 0.0),
        "shoulder_r": (-6.0, 1.0, 0.0),
        "coat": (0.0, 5.5, 2.5),
    }
    regions, parts, box = make_builder(palette)

    # 1. Compact swept midnight-blue high ponytail (cleanly ends above the back thunder wheel)
    box("ponytail", "hair_dark", 0.0, -7.5, 4.75, 2.25, 1.625, 1.75)
    box("ponytail", "hair_mid", 0.0, -5.875, 5.625, 2.25, 2.5, 1.75)
    box("ponytail", "hair_hi", 0.0, -5.375, 6.625, 1.25, 1.75, 0.25)
    box("ponytail", "hair_dark", 0.0, -3.375, 6.25, 1.5, 2.0, 1.375)

    # 2. Angular silver-blue winged thunder hair clasp
    box("clasp", "silver_mid", 0.0, -7.125, 4.375, 1.5, 1.25, 0.625)
    box("clasp", "cobalt", 0.0, -6.875, 4.8125, 0.75, 0.75, 0.25)
    box("clasp", "silver_hi", -1.625, -7.75, 4.5, 1.75, 0.75, 0.375)
    box("clasp", "silver_hi", 1.625, -7.75, 4.5, 1.75, 0.75, 0.375)
    box("clasp", "cyan_glow", -2.125, -8.375, 4.5, 0.75, 0.625, 0.25)
    box("clasp", "cyan_glow", 2.125, -8.375, 4.5, 0.75, 0.625, 0.25)

    # 3. Continuous Connected Octagonal Thunder Conductor Wheel (天雷法轮, centered at (0, 3.0, 4.5))
    #    Every rim & spoke piece touches seamlessly with ZERO floating gaps and ZERO coplanar overlaps!
    cy, cz = 3.0, 4.5
    # Continuous octagonal outer rim (exact 0.25-stepped Z depths -> 0 coplanar Z-fighting!)
    box("ring", "navy_dark", 0.0, cy - 4.5, cz, 4.25, 0.875, 0.75)
    box("ring", "navy_dark", 0.0, cy + 3.625, cz, 4.25, 0.875, 0.75)
    box("ring", "navy_dark", -4.0625, cy - 2.125, cz, 0.875, 4.25, 0.75)
    box("ring", "navy_dark", 4.0625, cy - 2.125, cz, 0.875, 4.25, 0.75)
    for sx in (-1, 1):
        for sy in (-1, 1):
            bx = sx * 2.875
            by = cy + (sy * 3.125 - (0.5 if sy > 0 else 0.75))
            box("ring", "silver_mid", bx, by, cz, 1.5, 1.25, 0.5)
            bx2 = sx * 3.5
            by2 = cy + (sy * 2.375 - (0.375 if sy > 0 else 0.625))
            box("ring", "silver_hi", bx2, by2, cz, 1.0, 1.0, 0.25)
            box("ring", "gold_hi", sx * 3.0, cy + sy * 2.875 - 0.375, cz + 0.375, 0.75, 0.75, 0.25)
    # Four radial inner spokes linking rim to central hub
    box("ring", "gold_mid", 0.0, cy - 3.625, cz, 0.5, 2.5, 0.25)
    box("ring", "gold_mid", 0.0, cy + 1.125, cz, 0.5, 2.5, 0.25)
    box("ring", "gold_mid", -2.375, cy - 0.25, cz, 2.5, 0.5, 0.25)
    box("ring", "gold_mid", 2.375, cy - 0.25, cz, 2.5, 0.5, 0.25)
    # Four crisp outward silver-and-cyan thunder pylons (compact so lower pylon stays above coat split)
    box("ring", "silver_hi", 0.0, cy - 5.75, cz, 1.25, 1.25, 1.0)
    box("ring", "cyan_glow", 0.0, cy - 6.5, cz, 0.625, 0.75, 0.5)
    box("ring", "silver_hi", 0.0, cy + 4.5, cz, 1.25, 1.25, 1.0)
    box("ring", "cyan_glow", 0.0, cy + 5.75, cz, 0.625, 0.75, 0.5)
    box("ring", "silver_hi", -5.125, cy - 0.625, cz, 1.25, 1.25, 1.0)
    box("ring", "cyan_glow", -6.125, cy - 0.3125, cz, 0.75, 0.625, 0.5)
    box("ring", "silver_hi", 5.125, cy - 0.625, cz, 1.25, 1.25, 1.0)
    box("ring", "cyan_glow", 6.125, cy - 0.3125, cz, 0.75, 0.625, 0.5)
    # Central cobalt-and-gold thunder hub
    box("ring", "gold_hi", 0.0, cy - 1.125, cz, 2.25, 2.25, 0.5)
    box("ring", "cobalt", 0.0, cy - 0.75, cz + 0.375, 1.5, 1.5, 0.25)
    box("ring", "arc_white", 0.0, cy - 0.375, cz + 0.5625, 0.75, 0.75, 0.125)

    # 4. Angular silver-white & navy left thunder pauldron + cuff (leftArm)
    lx = 6.0
    box("shoulder_l", "navy_dark", lx + 0.125, -0.625, 0.0, 5.0, 1.5, 4.75)
    box("shoulder_l", "silver_hi", lx + 0.5, -1.75, 0.0, 5.25, 1.125, 4.5)
    box("shoulder_l", "silver_mid", lx + 1.25, -2.5, 0.0, 3.5, 0.75, 3.5)
    box("shoulder_l", "cyan_glow", lx + 2.0, -3.0, 0.0, 1.75, 0.5, 1.25)
    box("shoulder_l", "gold_mid", lx + 0.25, 0.875, 0.0, 5.0, 0.375, 4.75)
    box("shoulder_l", "gold_hi", lx - 0.75, -0.5, -2.5625, 1.25, 1.25, 0.375)
    box("shoulder_l", "cobalt", lx - 0.75, -0.25, -2.8125, 0.625, 0.625, 0.125)
    box("shoulder_l", "silver_hi", lx, 6.375, 0.0, 4.625, 0.5, 4.625)
    box("shoulder_l", "navy_mid", lx, 6.875, 0.0, 4.5, 2.125, 4.5)
    box("shoulder_l", "cyan_glow", lx + 2.3125, 7.25, 0.0, 0.125, 1.25, 1.0)

    # 5. Angular silver-white & navy right thunder pauldron + cuff (rightArm)
    rx = -6.0
    box("shoulder_r", "navy_dark", rx - 0.125, -0.625, 0.0, 5.0, 1.5, 4.75)
    box("shoulder_r", "silver_hi", rx - 0.5, -1.75, 0.0, 5.25, 1.125, 4.5)
    box("shoulder_r", "silver_mid", rx - 1.25, -2.5, 0.0, 3.5, 0.75, 3.5)
    box("shoulder_r", "cyan_glow", rx - 2.0, -3.0, 0.0, 1.75, 0.5, 1.25)
    box("shoulder_r", "gold_mid", rx - 0.25, 0.875, 0.0, 5.0, 0.375, 4.75)
    box("shoulder_r", "silver_hi", rx, 6.375, 0.0, 4.625, 0.5, 4.625)
    box("shoulder_r", "navy_mid", rx, 6.875, 0.0, 4.5, 2.125, 4.5)
    box("shoulder_r", "gold_hi", rx - 2.3125, 7.25, 0.0, 0.125, 1.25, 1.0)

    # 6. Swallowtail navy & silver battle coattails
    box("coat", "navy_dark", 0.0, 5.5, 2.625, 8.25, 2.0, 0.5)
    box("coat", "gold_mid", 0.0, 7.5, 2.6875, 8.5, 0.375, 0.625)
    for side in (-1, 1):
        bx = side * 2.375
        box("coat", "navy_mid", bx, 7.875, 2.75, 3.5, 3.5, 0.5)
        box("coat", "silver_hi", bx, 11.375, 2.875, 3.25, 1.0, 0.375)
        box("coat", "navy_dark", bx + side * 0.375, 12.375, 2.9375, 2.125, 2.0, 0.375)
        box("coat", "cyan_glow", bx + side * 0.625, 14.375, 3.0, 0.875, 1.0, 0.25)

    spec = {
        "meta": {"name": "tianxing_garb", "description": "Tianxing third-person cosmetics (midnight ponytail, silver clasp, connected spinning thunder wheel, angular pauldrons, swallowtail coat)", "schema_version": 1},
        "target": "item",
        "atlas": {"width": 64, "height": 16, "regions": regions},
        "parts": parts,
        "face_details": [],
    }
    return spec, pivots


# ---------------------------------------------------------------------------
# 3. LINGYUAN (御剑·凌渊) — Refined silver hairknot & gold crown, continuous
#    back sword-disc ring, clean floating mini Returning-Jian (instantiated 4-8x)
# ---------------------------------------------------------------------------
def spec_lingyuan() -> tuple[dict, dict[str, tuple[float, float, float]]]:
    palette = {
        "hair_dark": "#8C99AD",
        "hair_mid": "#C2CDD9",
        "hair_hi": "#E9EFF5",
        "teal_dark": "#122D35",
        "teal_mid": "#1D4752",
        "teal_hi": "#2D6673",
        "gold_dark": "#825F35",
        "gold_mid": "#B5894F",
        "gold_hi": "#E3C184",
        "indigo": "#3F3D6E",
        "jade_glow": "#67D4E8",
        "jade_hi": "#C6F8FA",
    }
    pivots = {
        "hairknot": (0.0, -7.25, 0.5),
        "halo": (0.0, 3.5, 3.5),
        "sword_orb": (0.0, 3.5, 4.75),
        "shoulder_l": (6.0, 1.0, 0.0),
        "shoulder_r": (-6.0, 1.0, 0.0),
        "robe": (0.0, 6.0, 2.5),
    }
    regions, parts, box = make_builder(palette)

    # 1. Refined silver swordmaster hairknot + gold lotus crown (ends cleanly ABOVE pauldrons!)
    box("hairknot", "gold_dark", 0.0, -8.375, 0.5, 2.625, 0.5, 2.625)
    box("hairknot", "gold_mid", 0.0, -9.25, 0.5, 2.25, 0.875, 2.25)
    box("hairknot", "jade_glow", 0.0, -9.0, -0.75, 0.875, 0.625, 0.25)
    box("hairknot", "hair_mid", 0.0, -10.875, 0.5, 1.875, 1.625, 1.875)
    box("hairknot", "hair_hi", 0.0, -11.375, 0.5, 1.25, 0.5, 1.25)
    box("hairknot", "gold_hi", 0.0, -9.625, 0.5, 4.25, 0.25, 0.25)
    # Tapered short silver temple wisps ending well above shoulders (y <= -1.75)
    for side in (-1, 1):
        box("hairknot", "hair_hi", side * 4.25, -5.5, -2.25, 0.5, 2.25, 0.875)
        box("hairknot", "hair_mid", side * 4.1875, -3.25, -2.125, 0.375, 1.5, 0.625)
    # Compact nape hair knot behind head (y = -6.75 .. -2.75, clear of back sword-disc!)
    box("hairknot", "hair_mid", 0.0, -6.75, 4.25, 4.25, 2.25, 0.625)
    box("hairknot", "hair_dark", 0.0, -4.5, 4.375, 3.0, 1.75, 0.5)

    # 2. Continuous Connected Antique-Gold & Deep-Teal Sword-Disc Ring (exact 0.25 Z steps -> 0 coplanar!)
    cy, cz = 3.5, 3.5
    box("halo", "teal_dark", 0.0, cy - 3.625, cz, 3.75, 0.75, 0.5)
    box("halo", "teal_dark", 0.0, cy + 2.875, cz, 3.75, 0.75, 0.5)
    box("halo", "teal_dark", -3.25, cy - 1.875, cz, 0.75, 3.75, 0.5)
    box("halo", "teal_dark", 3.25, cy - 1.875, cz, 0.75, 3.75, 0.5)
    for sx in (-1, 1):
        for sy in (-1, 1):
            box("halo", "gold_mid", sx * 2.5, cy + (sy * 2.5 - (0.5 if sy > 0 else 0.75)), cz, 1.375, 1.25, 0.75)
            box("halo", "gold_hi", sx * 2.625, cy + sy * 2.375 - 0.3125, cz + 0.5, 0.625, 0.625, 0.25)
    # Inner cross filigree connecting ring to jade medallion hub
    box("halo", "gold_dark", 0.0, cy - 2.875, cz, 0.375, 2.0, 0.25)
    box("halo", "gold_dark", 0.0, cy + 0.875, cz, 0.375, 2.0, 0.25)
    box("halo", "gold_dark", -1.875, cy - 0.1875, cz, 2.0, 0.375, 0.25)
    box("halo", "gold_dark", 1.875, cy - 0.1875, cz, 2.0, 0.375, 0.25)
    box("halo", "gold_hi", 0.0, cy - 0.875, cz, 1.75, 1.75, 0.5)
    box("halo", "jade_glow", 0.0, cy - 0.5, cz + 0.3125, 1.0, 1.0, 0.125)

    # 3. Single Mini Floating Returning-Jian (青冥灵剑), strictly proud behind halo at z=4.75
    sy, sz = 3.5, 4.75
    box("sword_orb", "gold_hi", 0.0, sy + 2.875, sz, 0.625, 0.5, 0.5)
    box("sword_orb", "indigo", 0.0, sy + 1.375, sz, 0.5, 1.5, 0.5)
    box("sword_orb", "gold_mid", 0.0, sy + 0.75, sz, 1.875, 0.625, 0.625)
    box("sword_orb", "jade_glow", 0.0, sy + 0.875, sz + 0.375, 0.625, 0.375, 0.125)
    box("sword_orb", "hair_hi", 0.0, sy - 4.75, sz, 0.875, 5.5, 0.25)
    box("sword_orb", "indigo", 0.0, sy - 4.25, sz + 0.1875, 0.375, 4.5, 0.125)
    box("sword_orb", "indigo", 0.0, sy - 4.25, sz - 0.1875, 0.375, 4.5, 0.125)
    box("sword_orb", "jade_hi", 0.0, sy - 6.25, sz, 0.5, 1.5, 0.25)

    # 4. Deep-teal & antique-gold left Daoist shoulder mantle + wide cuff (leftArm)
    lx = 6.0
    box("shoulder_l", "teal_dark", lx + 0.125, -0.5, 0.0, 5.0, 1.625, 4.75)
    box("shoulder_l", "teal_mid", lx + 0.5, -1.5, 0.0, 5.0, 1.0, 4.5)
    box("shoulder_l", "gold_mid", lx + 0.75, -2.0, 0.0, 4.25, 0.5, 4.0)
    box("shoulder_l", "jade_glow", lx + 0.75, -2.25, 0.0, 1.75, 0.25, 1.75)
    box("shoulder_l", "gold_hi", lx + 0.25, 1.125, 0.0, 5.125, 0.375, 4.875)
    box("shoulder_l", "gold_mid", lx, 6.25, 0.0, 4.625, 0.375, 4.625)
    box("shoulder_l", "teal_dark", lx, 6.625, 0.0, 4.5, 2.375, 4.5)
    box("shoulder_l", "gold_hi", lx, 9.0, 0.0, 4.625, 0.375, 4.625)

    # 5. Deep-teal & antique-gold right shoulder mantle + cuff (rightArm)
    rx = -6.0
    box("shoulder_r", "teal_dark", rx - 0.125, -0.5, 0.0, 5.0, 1.625, 4.75)
    box("shoulder_r", "teal_mid", rx - 0.5, -1.5, 0.0, 5.0, 1.0, 4.5)
    box("shoulder_r", "gold_mid", rx - 0.75, -2.0, 0.0, 4.25, 0.5, 4.0)
    box("shoulder_r", "gold_hi", rx - 0.25, 1.125, 0.0, 5.125, 0.375, 4.875)
    box("shoulder_r", "gold_mid", rx, 6.25, 0.0, 4.625, 0.375, 4.625)
    box("shoulder_r", "teal_dark", rx, 6.625, 0.0, 4.5, 2.375, 4.5)
    box("shoulder_r", "gold_hi", rx, 9.0, 0.0, 4.625, 0.375, 4.625)

    # 6. Flowing deep-teal & antique-gold Daoist robe coattail (tapered at hip for arm clearance)
    box("robe", "teal_dark", 0.0, 6.0, 2.625, 7.75, 2.25, 0.5)
    box("robe", "gold_mid", 0.0, 8.25, 2.6875, 8.0, 0.375, 0.625)
    box("robe", "teal_mid", 0.0, 8.625, 2.75, 8.25, 4.0, 0.5)
    box("robe", "gold_hi", 0.0, 12.625, 2.8125, 8.25, 0.375, 0.625)
    for idx, dx in enumerate((-3.0, -1.0, 1.0, 3.0)):
        drop = 2.25 if idx in (0, 3) else 1.5
        box("robe", "teal_hi" if idx in (1, 2) else "teal_dark", dx, 13.0, 2.875, 1.75, drop, 0.375)
        box("robe", "jade_glow", dx, 13.0 + drop, 2.9375, 0.75, 0.5, 0.25)

    spec = {
        "meta": {"name": "lingyuan_garb", "description": "Lingyuan third-person cosmetics (silver hairknot, connected gold sword-disc, floating spirit jians, teal-gold Daoist robes)", "schema_version": 1},
        "target": "item",
        "atlas": {"width": 64, "height": 16, "regions": regions},
        "parts": parts,
        "face_details": [],
    }
    return spec, pivots


# ---------------------------------------------------------------------------
# 4. HANZE (霜部·寒泽) — Tailored silver hair, connected high glacial navy collar,
#    floating faceted frost crystal prism (instantiated 4-6x), ice pauldrons & serrated cloak
# ---------------------------------------------------------------------------
def spec_hanze() -> tuple[dict, dict[str, tuple[float, float, float]]]:
    palette = {
        "hair_dark": "#9BB0C7",
        "hair_mid": "#D0DFEE",
        "hair_hi": "#EFF6FC",
        "navy_dark": "#111C36",
        "navy_mid": "#1D3059",
        "navy_hi": "#2B467A",
        "ice_deep": "#3E8DD6",
        "ice_mid": "#6CC9F7",
        "ice_light": "#B5EEFF",
        "ice_white": "#EEFBFF",
        "aurora": "#8D9EF7",
        "silver_trim": "#BCCEE0",
    }
    pivots = {
        "hair": (0.0, -5.5, 3.5),
        "collar": (0.0, 0.5, 0.0),
        "crystal": (0.0, 3.5, 4.5),
        "shoulder_l": (6.0, 1.0, 0.0),
        "shoulder_r": (-6.0, 1.0, 0.0),
        "cloak": (0.0, 2.0, 2.5),
    }
    regions, parts, box = make_builder(palette)

    # 1. Sleek swept silver-white hair ending cleanly ABOVE the high glacial collar (zero collar burial!)
    box("hair", "hair_hi", 0.0, -7.25, 4.375, 6.25, 2.25, 0.625)
    box("hair", "hair_mid", 0.0, -5.0, 4.5, 5.25, 1.75, 0.625)
    box("hair", "hair_dark", 0.0, -3.25, 4.625, 3.75, 1.25, 0.5)
    # Tapered temple bangs framing the face symmetrically (ending cleanly above shoulders)
    for side in (-1, 1):
        box("hair", "hair_hi", side * 4.25, -5.75, -1.75, 0.5, 2.5, 1.25)
        box("hair", "hair_mid", side * 4.1875, -3.25, -1.5, 0.375, 1.625, 0.875)
    # Symmetric tiny frost temple pins
    box("hair", "ice_light", 4.5625, -6.25, -2.0, 0.25, 0.875, 0.5)
    box("hair", "ice_light", -4.5625, -6.25, -2.0, 0.25, 0.875, 0.5)

    # 2. Continuous Connected High Glacial-Navy Stand Collar & Front Crystalline Brooch (body bone)
    #    Rear collar (y=-1.875..0.375), side walls stepped cleanly (y=-1.625..0.5), front V-lapels joining chest clasp!
    box("collar", "navy_dark", 0.0, -1.875, 2.375, 8.75, 2.25, 0.625)
    box("collar", "silver_trim", 0.0, -2.25, 2.375, 8.75, 0.375, 0.75)
    for side in (-1, 1):
        # Side stand collar extending cleanly from back (z=2.0625) to front (z=-2.25)
        box("collar", "navy_mid", side * 4.125, -1.625, -0.0625, 0.5, 2.125, 4.25)
        box("collar", "ice_light", side * 4.125, -2.0, -0.0625, 0.5, 0.375, 4.25)
        # Connected front shoulder lapel straps meeting central chest lapel cleanly at x=+-2.25 (0 overlap)
        box("collar", "navy_mid", side * 3.3125, 0.5, -2.25, 2.125, 1.375, 0.375)
    # Connected central chest lapel & crystalline ice brooch
    box("collar", "navy_dark", 0.0, 0.5, -2.3125, 4.5, 1.75, 0.375)
    box("collar", "ice_mid", 0.0, 0.625, -2.625, 1.75, 1.5, 0.25)
    box("collar", "ice_white", 0.0, 1.0, -2.8125, 0.75, 0.75, 0.125)

    # 3. Faceted Double-Pointed Glacial Crystal Shard (centered at (0, 3.5, 4.5), instantiated 4-6x in orbit!)
    cy, cz = 3.5, 4.5
    box("crystal", "ice_white", 0.0, cy - 3.25, cz, 0.625, 1.25, 0.625)
    box("crystal", "ice_light", 0.0, cy - 2.0, cz, 1.25, 1.5, 1.25)
    box("crystal", "ice_mid", 0.0, cy - 0.5, cz, 1.75, 1.625, 1.75)
    box("crystal", "aurora", 0.0, cy - 0.125, cz + 0.9375, 0.875, 0.875, 0.125)
    box("crystal", "aurora", 0.0, cy - 0.125, cz - 0.9375, 0.875, 0.875, 0.125)
    box("crystal", "ice_deep", 0.0, cy + 1.125, cz, 1.25, 1.375, 1.25)
    box("crystal", "ice_light", 0.0, cy + 2.5, cz, 0.625, 1.125, 0.625)

    # 4. Angular faceted frost-blue crystalline left shoulder & sleeve (leftArm)
    lx = 6.0
    box("shoulder_l", "navy_dark", lx + 0.125, -0.5, 0.0, 5.0, 1.625, 4.75)
    box("shoulder_l", "ice_deep", lx + 0.5, -1.625, 0.0, 5.0, 1.125, 4.5)
    box("shoulder_l", "ice_mid", lx + 1.25, -2.5, 0.0, 3.5, 0.875, 3.625)
    box("shoulder_l", "ice_light", lx + 2.125, -3.5, 0.0, 1.75, 1.0, 2.25)
    box("shoulder_l", "ice_white", lx + 2.625, -4.25, 0.0, 0.75, 0.75, 1.125)
    box("shoulder_l", "silver_trim", lx + 0.25, 1.125, 0.0, 5.0, 0.375, 4.75)
    box("shoulder_l", "ice_light", lx, 6.25, 0.0, 4.625, 0.375, 4.625)
    box("shoulder_l", "navy_mid", lx, 6.625, 0.0, 4.5, 2.375, 4.5)
    box("shoulder_l", "ice_white", lx + 2.3125, 7.125, 0.0, 0.125, 1.375, 1.0)

    # 5. Angular faceted frost-blue crystalline right shoulder & sleeve (rightArm)
    rx = -6.0
    box("shoulder_r", "navy_dark", rx - 0.125, -0.5, 0.0, 5.0, 1.625, 4.75)
    box("shoulder_r", "ice_deep", rx - 0.5, -1.625, 0.0, 5.0, 1.125, 4.5)
    box("shoulder_r", "ice_mid", rx - 1.25, -2.5, 0.0, 3.5, 0.875, 3.625)
    box("shoulder_r", "ice_light", rx - 2.125, -3.5, 0.0, 1.75, 1.0, 2.25)
    box("shoulder_r", "ice_white", rx - 2.625, -4.25, 0.0, 0.75, 0.75, 1.125)
    box("shoulder_r", "silver_trim", rx - 0.25, 1.125, 0.0, 5.0, 0.375, 4.75)
    box("shoulder_r", "ice_light", rx, 6.25, 0.0, 4.625, 0.375, 4.625)
    box("shoulder_r", "navy_mid", rx, 6.625, 0.0, 4.5, 2.375, 4.5)
    box("shoulder_r", "ice_white", rx - 2.3125, 7.125, 0.0, 0.125, 1.375, 1.0)

    # 6. Glacial-navy frost cloak with crystalline serrated hem
    box("cloak", "navy_dark", 0.0, 2.0, 2.75, 9.0, 2.5, 0.5)
    box("cloak", "navy_mid", 0.0, 4.5, 2.875, 9.5, 4.5, 0.5)
    box("cloak", "navy_hi", 0.0, 9.0, 3.0, 9.75, 2.0, 0.375)
    box("cloak", "ice_mid", 0.0, 11.0, 3.0625, 9.75, 0.625, 0.375)
    hem = [(-3.625, 1.5, "ice_deep"), (-1.8125, 2.25, "ice_mid"), (0.0, 2.875, "ice_light"),
           (1.8125, 2.25, "ice_mid"), (3.625, 1.5, "ice_deep")]
    for dx, drop, mat in hem:
        box("cloak", mat, dx, 11.625, 3.125, 1.5, drop, 0.375)
        box("cloak", "ice_white", dx, 11.625 + drop, 3.1875, 0.625, 0.625, 0.25)

    spec = {
        "meta": {"name": "hanze_garb", "description": "Hanze third-person cosmetics (silver hair, connected high glacial collar, floating frost crystals, ice pauldrons, serrated frost cloak)", "schema_version": 1},
        "target": "item",
        "atlas": {"width": 64, "height": 16, "regions": regions},
        "parts": parts,
        "face_details": [],
    }
    return spec, pivots


# ---------------------------------------------------------------------------
# 5. YUNSHENG (灵契·云笙) — Dark indigo hair bun with ivory ceramic pins & jade beads,
#    cloud-blue & ivory collar with celadon bell clasp, orbiting origami paper cranes,
#    airy cloud-silk shoulder sleeves, layered ivory-blue covenant sash
# ---------------------------------------------------------------------------
def spec_yunsheng() -> tuple[dict, dict[str, tuple[float, float, float]]]:
    palette = {
        "indigo_dark": "#1D243C",
        "indigo_mid": "#2D385C",
        "indigo_hi": "#445480",
        "ivory_dark": "#C9D0D9",
        "ivory_mid": "#E7ECF2",
        "ivory_hi": "#F8FAFD",
        "cloud_dark": "#4B7CA6",
        "cloud_mid": "#73AED8",
        "cloud_hi": "#A8D8F5",
        "jade_mid": "#5CC4B2",
        "jade_hi": "#9AF0DE",
        "gold_mid": "#D8B362",
    }
    pivots = {
        "hair": (0.0, -7.75, 0.75),
        "collar": (0.0, 1.0, 0.0),
        "crane": (0.0, 0.0, 0.0),
        "shoulder_l": (6.0, 1.0, 0.0),
        "shoulder_r": (-6.0, 1.0, 0.0),
        "belt": (0.0, 10.5, 2.5),
        "sash": (0.0, 10.5, 2.5),
    }
    regions, parts, box = make_builder(palette)

    # 1. Dark indigo elegant bun + ivory ceramic crown hairpin + jade bead side drops (head)
    box("hair", "indigo_dark", 0.0, -8.75, 1.25, 3.5, 0.75, 3.0)
    box("hair", "indigo_mid", 0.0, -10.25, 1.5, 2.75, 1.5, 2.5)
    box("hair", "indigo_hi", 0.0, -10.75, 1.5, 1.75, 0.5, 1.75)
    # Curved ivory ceramic comb & transverse hairpin with jade finials
    box("hair", "ivory_mid", 0.0, -9.5, -0.25, 2.5, 1.0, 0.5)
    box("hair", "gold_mid", 0.0, -9.25, -0.625, 1.25, 0.5, 0.25)
    box("hair", "jade_hi", 0.0, -9.75, -0.625, 0.5, 0.5, 0.25)
    box("hair", "ivory_hi", 0.0, -9.625, 1.5, 5.75, 0.25, 0.25)
    box("hair", "jade_mid", 3.125, -9.875, 1.5, 0.75, 0.75, 0.75)
    box("hair", "jade_mid", -3.125, -9.875, 1.5, 0.75, 0.75, 0.75)
    # Soft indigo rear veil drape kept cleanly above collar (y <= -1.25)
    box("hair", "indigo_dark", 0.0, -7.25, 4.375, 5.0, 3.25, 0.5)
    box("hair", "indigo_mid", 0.0, -4.0, 4.5, 4.0, 2.5, 0.5)
    # Side temple jade-bead ear tassels (clear of face and shoulders)
    for sx in (-4.375, 4.375):
        box("hair", "indigo_mid", sx, -6.25, 0.25, 0.5, 2.25, 1.0)
        box("hair", "gold_mid", sx, -4.0, 0.25, 0.5, 0.5, 0.5)
        box("hair", "jade_hi", sx, -3.5, 0.25, 0.75, 0.75, 0.75)
        box("hair", "ivory_hi", sx, -2.75, 0.25, 0.5, 1.0, 0.5)

    # 2. Airy ivory-and-cloud-blue cloud shawl collar + celadon gold-ribbed bell chest clasp (body)
    box("collar", "ivory_mid", 0.0, 0.0, 2.5, 7.5, 2.5, 0.5)
    box("collar", "cloud_mid", 0.0, 0.5, 2.875, 6.0, 1.75, 0.25)
    box("collar", "ivory_hi", 0.0, -0.75, 2.5, 5.5, 0.75, 0.75)
    # Connected shoulder-front lapels into chest bell clasp
    for sx in (-3.25, 3.25):
        box("collar", "ivory_mid", sx, -0.5, 0.0, 1.5, 1.0, 4.5)
        box("collar", "cloud_hi", sx * 0.78, 0.5, -2.375, 1.75, 2.0, 0.5)
    box("collar", "ivory_hi", 0.0, 1.25, -2.625, 3.25, 1.5, 0.25)
    # Celadon & gold covenant bell clasp at chest
    box("collar", "gold_mid", 0.0, 1.75, -2.875, 1.25, 0.5, 0.25)
    box("collar", "jade_mid", 0.0, 2.25, -2.875, 1.5, 1.25, 0.5)
    box("collar", "gold_mid", 0.0, 3.5, -2.875, 1.0, 0.25, 0.5)
    box("collar", "ivory_hi", 0.0, 3.75, -2.875, 0.5, 1.25, 0.25)
    # Back cloud-crest porcelain medallion (frame for orbiting cranes)
    box("collar", "cloud_dark", 0.0, 2.75, 2.5, 3.5, 3.0, 0.5)
    box("collar", "ivory_hi", 0.0, 3.25, 2.875, 2.25, 2.0, 0.25)
    box("collar", "jade_hi", 0.0, 3.75, 3.125, 1.0, 1.0, 0.25)

    # 3. Standalone orbiting origami paper crane (centered at origin for multi-instance orbiting)
    # Sleek folded ivory body + upturned neck/head + sweeping cloud-blue edged wings + tail
    box("crane", "ivory_hi", 0.0, -0.375, 0.0, 1.0, 0.75, 2.5)
    box("crane", "gold_mid", 0.0, -0.25, 0.0, 1.25, 0.25, 0.75)
    # Neck & folded beak (pointing -Z forward in crane local space, stacked cleanly)
    box("crane", "ivory_mid", 0.0, -1.375, -1.375, 0.5, 1.0, 0.5)
    box("crane", "cloud_mid", 0.0, -1.875, -1.875, 0.5, 0.5, 0.75)
    # Upturned folded tail (+Z, stacked cleanly)
    box("crane", "ivory_mid", 0.0, -1.125, 1.5, 0.5, 0.75, 0.75)
    box("crane", "cloud_hi", 0.0, -1.625, 1.875, 0.5, 0.5, 0.5)
    # Stepped swept origami wings (left +X, right -X, non-coplanar thickness steps)
    for sx in (-1.0, 1.0):
        box("crane", "ivory_hi", sx * 1.5, -0.625, 0.0, 2.0, 0.5, 1.75)
        box("crane", "cloud_hi", sx * 3.0, -1.125, 0.25, 1.5, 0.5, 1.25)
        box("crane", "cloud_mid", sx * 4.0, -1.5, 0.5, 1.0, 0.25, 0.75)

    # 4. Left & right cloud-silk airy shoulder caps & celadon wrist cuffs (leftArm / rightArm)
    for grp, ax, sign in (("shoulder_l", 6.0, 1.0), ("shoulder_r", -6.0, -1.0)):
        box(grp, "ivory_mid", ax + sign * 0.25, -0.5, 0.0, 4.75, 1.25, 4.75)
        box(grp, "cloud_mid", ax + sign * 0.5, -1.25, 0.0, 4.0, 0.75, 4.0)
        box(grp, "gold_mid", ax + sign * 0.75, -1.5, 0.0, 2.0, 0.25, 2.0)
        box(grp, "cloud_hi", ax + sign * 0.25, 0.75, 0.0, 4.75, 0.75, 4.5)
        # Flared cloud-silk sleeve cuff & jade bead wrist ornament
        box(grp, "ivory_mid", ax, 6.25, 0.0, 4.75, 2.25, 4.75)
        box(grp, "cloud_hi", ax, 8.5, 0.0, 5.0, 0.5, 5.0)
        box(grp, "jade_hi", ax + sign * 2.5, 7.25, 0.0, 0.25, 1.0, 1.0)

    # 5. Flowing ivory-and-cloud-blue waist belt & layered rear sash with hanging porcelain bell (body)
    box("belt", "cloud_dark", 0.0, 9.25, -2.375, 8.25, 1.25, 0.5)
    box("belt", "cloud_dark", 0.0, 9.25, 2.375, 8.25, 1.25, 0.5)
    box("belt", "ivory_mid", 4.25, 9.25, 0.0, 0.5, 1.25, 4.25)
    box("belt", "ivory_mid", -4.25, 9.25, 0.0, 0.5, 1.25, 4.25)
    box("belt", "gold_mid", 0.0, 9.375, -2.75, 2.25, 1.0, 0.25)
    box("belt", "jade_hi", 0.0, 9.625, -3.0, 0.75, 0.5, 0.25)
    # Layered back sash panels (stepped Z depths, zero coplanar overlaps)
    box("sash", "ivory_mid", 0.0, 10.5, 2.625, 7.0, 3.0, 0.5)
    box("sash", "cloud_mid", 0.0, 13.5, 2.875, 5.75, 2.75, 0.5)
    box("sash", "cloud_hi", 0.0, 16.25, 3.125, 4.0, 1.75, 0.25)
    box("sash", "gold_mid", 0.0, 11.25, 3.0, 1.25, 2.25, 0.25)
    # Side hip bell tassel on left hip
    box("belt", "jade_mid", 4.5, 10.75, 0.5, 1.0, 1.0, 1.0)
    box("belt", "ivory_hi", 4.5, 11.75, 0.5, 0.5, 1.5, 0.5)

    spec = {
        "meta": {"name": "yunsheng_garb", "description": "Yunsheng third-person cosmetics (indigo bun & ceramic pin, cloud collar, orbiting origami cranes, silk sleeves, layered sash)", "schema_version": 1},
        "target": "item",
        "atlas": {"width": 64, "height": 16, "regions": regions},
        "parts": parts,
        "face_details": [],
    }
    return spec, pivots


# ---------------------------------------------------------------------------
# 6. SHUO (居合·朔) — Angular tied-back black topknot with slate-blue cloth tie,
#    inky-navy wrap coat & ivory collar, floating silver-iron crescent crest,
#    asymmetric restrained iaido shoulder guards, split haori hem clearing hip scabbard
# ---------------------------------------------------------------------------
def spec_shuo() -> tuple[dict, dict[str, tuple[float, float, float]]]:
    palette = {
        "hair_dark": "#14161D",
        "hair_mid": "#232836",
        "navy_dark": "#162033",
        "navy_mid": "#22314D",
        "navy_hi": "#344A70",
        "slate_tie": "#556E8C",
        "ivory_mid": "#DDE2EB",
        "ivory_hi": "#F2F5FA",
        "silver_dark": "#6E7B8C",
        "silver_mid": "#A9B8CC",
        "silver_hi": "#E4EEF8",
        "moon_cyan": "#86CFFF",
    }
    pivots = {
        "topknot": (0.0, -7.25, 2.75),
        "collar": (0.0, 1.0, 0.0),
        "crest": (0.0, 0.0, 0.0),
        "shoulder_l": (6.0, 1.0, 0.0),
        "shoulder_r": (-6.0, 1.0, 0.0),
        "belt": (0.0, 10.5, 2.5),
        "haori": (0.0, 10.5, 2.5),
    }
    regions, parts, box = make_builder(palette)

    # 1. Angular tied-back black topknot + slate-blue cloth tie + crisp hair tail (head)
    box("topknot", "hair_dark", 0.0, -8.5, 2.0, 3.0, 1.0, 2.5)
    box("topknot", "slate_tie", 0.0, -8.875, 3.5, 2.25, 1.0, 0.75)
    box("topknot", "silver_mid", 0.0, -8.625, 4.0, 1.0, 0.5, 0.25)
    box("topknot", "hair_mid", 0.0, -10.25, 3.0, 1.75, 1.5, 1.5)
    box("topknot", "hair_dark", 0.0, -7.5, 4.25, 1.75, 2.5, 0.75)
    box("topknot", "hair_mid", 0.0, -5.0, 4.5, 1.25, 1.75, 0.5)
    # Short slate-blue tie knot ends
    box("topknot", "slate_tie", -1.125, -7.75, 4.25, 0.5, 1.5, 0.25)
    box("topknot", "slate_tie", 1.125, -7.75, 4.25, 0.5, 1.25, 0.25)

    # 2. Inky-navy wrap coat high collar + crisp ivory inner lapel + silver haori cord (body)
    box("collar", "navy_dark", 0.0, -1.25, 2.5, 7.25, 3.0, 0.5)
    box("collar", "ivory_mid", 0.0, -1.5, 2.125, 6.25, 1.75, 0.25)
    for sx in (-3.25, 3.25):
        box("collar", "navy_mid", sx, -0.75, 0.25, 1.25, 2.0, 4.25)
        box("collar", "ivory_hi", sx * 0.75, -0.5, -2.375, 1.5, 2.25, 0.5)
    # Diagonal ivory wrap lapel across chest & silver haori clasp cord
    box("collar", "ivory_mid", -0.5, 1.75, -2.5, 3.25, 1.0, 0.25)
    box("collar", "navy_hi", 0.75, 2.5, -2.5, 3.0, 1.0, 0.5)
    box("collar", "silver_mid", 0.0, 2.25, -2.875, 2.5, 0.5, 0.25)
    box("collar", "moon_cyan", 0.0, 2.375, -3.125, 0.5, 0.25, 0.25)

    # 3. Standalone restrained silver-iron crescent moon crest (centered at origin, stepped non-overlapping segments)
    box("crest", "silver_dark", -1.5, -1.0, 0.0, 1.0, 2.0, 0.5)
    box("crest", "silver_mid", -1.0, -2.5, 0.0, 1.25, 1.5, 0.5)
    box("crest", "silver_hi", 0.25, -3.5, 0.0, 1.75, 1.0, 0.5)
    box("crest", "moon_cyan", 1.5, -3.75, 0.0, 1.0, 0.5, 0.25)
    box("crest", "silver_mid", -1.0, 1.0, 0.0, 1.25, 1.5, 0.5)
    box("crest", "silver_hi", 0.25, 2.5, 0.0, 1.75, 0.75, 0.5)
    box("crest", "moon_cyan", 1.5, 3.25, 0.0, 1.0, 0.5, 0.25)
    # Inner slim silver rib accent cleanly proud on rear +Z
    box("crest", "moon_cyan", -1.0, -0.75, 0.375, 0.5, 1.5, 0.25)

    # 4. Asymmetric restrained iaido sleeves: left (offhand) layered lacquered sode, right (draw arm) sleek wrap
    lx = 6.0
    box("shoulder_l", "navy_dark", lx + 0.25, -0.5, 0.0, 4.75, 1.5, 4.75)
    box("shoulder_l", "navy_mid", lx + 0.5, -1.5, 0.0, 4.5, 1.0, 4.25)
    box("shoulder_l", "silver_dark", lx + 0.75, -2.0, 0.0, 3.25, 0.5, 3.25)
    box("shoulder_l", "slate_tie", lx + 0.375, 1.0, 0.0, 4.75, 0.5, 4.5)
    box("shoulder_l", "navy_dark", lx, 6.25, 0.0, 4.5, 2.25, 4.5)
    box("shoulder_l", "silver_mid", lx + 2.375, 6.75, 0.0, 0.25, 1.25, 1.25)

    rx = -6.0
    box("shoulder_r", "navy_dark", rx - 0.125, -0.25, 0.0, 4.5, 1.25, 4.5)
    box("shoulder_r", "navy_hi", rx - 0.375, -1.0, 0.0, 3.75, 0.75, 4.0)
    box("shoulder_r", "ivory_mid", rx - 0.25, 1.0, 0.0, 4.5, 0.5, 4.5)
    box("shoulder_r", "navy_mid", rx, 6.5, 0.0, 4.5, 2.0, 4.5)
    box("shoulder_r", "slate_tie", rx, 6.0, 0.0, 4.75, 0.5, 4.75)

    # 5. Split inky-navy haori rear coat-tails + obi sash (strictly clears hip scabbard on x=+-5)
    box("belt", "navy_dark", 0.0, 9.0, -2.25, 8.25, 1.5, 0.5)
    box("belt", "navy_dark", 0.0, 9.0, 2.25, 8.25, 1.5, 0.5)
    box("belt", "slate_tie", 0.0, 9.5, -2.625, 7.5, 0.75, 0.25)
    box("belt", "silver_mid", 0.0, 9.25, -2.875, 1.5, 1.0, 0.25)
    # Split twin rear haori tails (center vent for sleek movement & zero scabbard collision)
    for sx in (-2.25, 2.25):
        box("haori", "navy_dark", sx, 10.5, 2.625, 3.25, 4.5, 0.5)
        box("haori", "navy_mid", sx, 15.0, 2.875, 2.75, 3.5, 0.5)
        box("haori", "ivory_mid", sx, 18.5, 3.125, 2.5, 0.5, 0.25)
        box("haori", "silver_dark", sx, 12.25, 3.0, 0.5, 2.5, 0.25)

    spec = {
        "meta": {"name": "shuo_garb", "description": "Shuo third-person cosmetics (black topknot, navy-ivory wrap collar, floating crescent crest, asymmetric iaido sleeves, split haori)", "schema_version": 1},
        "target": "item",
        "atlas": {"width": 64, "height": 16, "regions": regions},
        "parts": parts,
        "face_details": [],
    }
    return spec, pivots


# ---------------------------------------------------------------------------
# 7. RIVET (铆钉·战场筑垒师) — Lifted amber safety goggles parked over brows (clear eyes),
#    worn yellow utilitarian collar, dynamic hydraulic magnetic exo-pack,
#    dual spinning magnetic induction coils, heavy steel-blue industrial pauldrons
# ---------------------------------------------------------------------------
def spec_rivet() -> tuple[dict, dict[str, tuple[float, float, float]]]:
    palette = {
        "steel_dark": "#25313B",
        "steel_mid": "#3E5263",
        "steel_hi": "#657E91",
        "iron_dark": "#1D2228",
        "iron_mid": "#495159",
        "yellow_dark": "#9E701A",
        "yellow_mid": "#D8A12A",
        "yellow_hi": "#F4C54C",
        "amber_lens": "#E68A2E",
        "amber_hi": "#FFC966",
        "cyan_mid": "#38A8B8",
        "cyan_hi": "#7AF0F8",
    }
    pivots = {
        "goggles": (0.0, -6.75, -4.0),
        "collar": (0.0, 1.0, 0.0),
        "pack": (0.0, 2.5, 2.5),
        "coil": (0.0, 0.0, 0.0),
        "shoulder_l": (6.0, 1.0, 0.0),
        "shoulder_r": (-6.0, 1.0, 0.0),
    }
    regions, parts, box = make_builder(palette)

    # 1. Lifted amber safety goggles parked cleanly ABOVE brows (y in [-7.75, -5.75], eyes stay 100% open)
    # Strap wrapping head crown
    box("goggles", "iron_dark", 0.0, -7.25, 4.25, 8.5, 1.0, 0.5)
    box("goggles", "iron_dark", 4.25, -7.25, 0.0, 0.5, 1.0, 8.0)
    box("goggles", "iron_dark", -4.25, -7.25, 0.0, 0.5, 1.0, 8.0)
    # Bridge & dual angled goggle frames on forehead
    box("goggles", "steel_mid", 0.0, -7.5, -4.375, 8.25, 1.5, 0.75)
    box("goggles", "steel_hi", 0.0, -7.25, -4.875, 1.25, 0.75, 0.25)
    for sx in (-2.0, 2.0):
        box("goggles", "iron_dark", sx, -7.75, -4.875, 2.75, 2.0, 0.5)
        box("goggles", "amber_lens", sx, -7.5, -5.25, 2.0, 1.25, 0.25)
        box("goggles", "amber_hi", sx - 0.375, -7.375, -5.5, 0.75, 0.5, 0.25)
    # Side temple latch bolts
    box("goggles", "yellow_mid", 4.625, -7.25, -2.5, 0.25, 1.25, 1.25)
    box("goggles", "yellow_mid", -4.625, -7.25, -2.5, 0.25, 1.25, 1.25)

    # 2. Worn yellow utilitarian armored collar + chest harness & cyan diagnostic badge (body)
    box("collar", "yellow_dark", 0.0, -0.75, 2.5, 8.0, 2.25, 0.75)
    box("collar", "yellow_mid", 0.0, -1.25, 2.875, 6.5, 1.0, 0.25)
    for sx in (-3.25, 3.25):
        box("collar", "yellow_mid", sx, -0.5, 0.0, 1.75, 1.5, 4.5)
        box("collar", "steel_dark", sx * 0.75, 1.0, -2.375, 2.0, 2.5, 0.5)
    # Heavy bolted chest plate & cyan indicator strip (stepped cleanly forward of side harnesses)
    box("collar", "steel_mid", 0.0, 1.5, -2.625, 5.75, 3.0, 0.25)
    box("collar", "yellow_mid", 0.0, 1.75, -2.875, 4.5, 0.5, 0.25)
    box("collar", "cyan_hi", 1.5, 2.75, -2.875, 1.25, 0.5, 0.25)
    box("collar", "iron_mid", -1.5, 2.75, -2.875, 1.25, 0.75, 0.25)
    # Industrial utility waist belt with tool buckle & yellow hazard tabs
    box("collar", "iron_dark", 0.0, 9.25, -2.375, 8.5, 1.75, 0.5)
    box("collar", "iron_dark", 0.0, 9.25, 2.375, 8.5, 1.75, 0.5)
    box("collar", "steel_dark", 4.375, 9.25, 0.0, 0.5, 1.75, 4.25)
    box("collar", "steel_dark", -4.375, 9.25, 0.0, 0.5, 1.75, 4.25)
    box("collar", "yellow_mid", 0.0, 9.0, -2.75, 2.5, 1.75, 0.5)
    box("collar", "cyan_mid", 0.0, 9.5, -3.125, 1.0, 0.75, 0.25)

    # 3. Dynamic hydraulic magnetic exo-pack (body back, replaces static rivet_pack when cosmetics ON)
    box("pack", "iron_dark", 0.0, 1.0, 2.75, 6.5, 8.0, 1.25)
    box("pack", "steel_dark", 0.0, 1.75, 4.0, 5.5, 6.5, 1.25)
    box("pack", "steel_mid", 0.0, 2.5, 5.25, 4.0, 4.75, 0.75)
    # Central magnetic capacitor core window
    box("pack", "cyan_mid", 0.0, 3.25, 5.875, 2.0, 3.0, 0.5)
    box("pack", "cyan_hi", 0.0, 4.0, 6.25, 1.0, 1.5, 0.25)
    # Upper & lower hazard-yellow roll bars
    box("pack", "yellow_mid", 0.0, 0.25, 4.25, 7.25, 1.0, 1.25)
    box("pack", "yellow_dark", 0.0, 8.5, 4.0, 6.5, 1.0, 1.25)
    # Twin exhaust hydraulic vents flanking the pack
    for sx in (-3.25, 3.25):
        box("pack", "iron_mid", sx, 1.5, 4.75, 1.25, 5.5, 1.25)
        box("pack", "amber_lens", sx, 0.75, 5.5, 0.75, 0.75, 0.5)
        box("pack", "steel_hi", sx, 7.0, 4.75, 1.5, 1.0, 1.5)

    # 4. Standalone spinning magnetic induction coil / rotor pod (centered at origin for dual animated pods)
    box("coil", "iron_dark", 0.0, -0.75, 0.0, 1.5, 1.5, 2.25)
    box("coil", "steel_hi", 0.0, -1.25, 0.0, 2.25, 0.5, 1.25)
    box("coil", "steel_hi", 0.0, 0.75, 0.0, 2.25, 0.5, 1.25)
    box("coil", "yellow_mid", -1.25, -0.75, 0.0, 0.5, 1.5, 1.25)
    box("coil", "yellow_mid", 1.25, -0.75, 0.0, 0.5, 1.5, 1.25)
    box("coil", "cyan_hi", 0.0, -0.5, 1.25, 1.0, 1.0, 0.5)
    box("coil", "cyan_mid", 0.0, -0.5, -1.25, 1.0, 1.0, 0.5)

    # 5. Heavy steel-blue industrial pauldrons with hazard stripes & hydraulic gauntlets (leftArm / rightArm)
    lx = 6.0
    box("shoulder_l", "steel_dark", lx + 0.375, -0.75, 0.0, 5.5, 2.0, 5.0)
    box("shoulder_l", "steel_mid", lx + 0.75, -2.0, 0.0, 5.0, 1.25, 4.5)
    box("shoulder_l", "yellow_mid", lx + 1.0, -2.5, 0.0, 3.5, 0.5, 3.5)
    box("shoulder_l", "iron_mid", lx + 3.25, -0.5, 0.0, 0.5, 1.5, 3.0)
    box("shoulder_l", "yellow_hi", lx + 3.625, -0.25, 0.0, 0.25, 1.0, 1.75)
    # Heavy work gauntlet
    box("shoulder_l", "steel_dark", lx, 6.0, 0.0, 4.75, 2.75, 4.75)
    box("shoulder_l", "yellow_dark", lx, 5.5, 0.0, 5.0, 0.5, 5.0)
    box("shoulder_l", "cyan_hi", lx + 2.5, 6.75, 0.0, 0.25, 1.0, 1.0)

    rx = -6.0
    box("shoulder_r", "steel_dark", rx - 0.375, -0.75, 0.0, 5.5, 2.0, 5.0)
    box("shoulder_r", "steel_mid", rx - 0.75, -2.0, 0.0, 5.0, 1.25, 4.5)
    box("shoulder_r", "iron_mid", rx - 1.0, -2.5, 0.0, 3.5, 0.5, 3.5)
    box("shoulder_r", "cyan_mid", rx - 3.25, -0.5, 0.0, 0.5, 1.5, 2.5)
    box("shoulder_r", "cyan_hi", rx - 3.625, -0.25, 0.0, 0.25, 0.75, 1.25)
    # Heavy hammer-arm gauntlet
    box("shoulder_r", "steel_dark", rx, 6.0, 0.0, 4.75, 2.75, 4.75)
    box("shoulder_r", "iron_mid", rx, 5.5, 0.0, 5.0, 0.5, 5.0)
    box("shoulder_r", "yellow_mid", rx - 2.5, 6.75, 0.0, 0.25, 1.25, 1.25)

    spec = {
        "meta": {"name": "rivet_garb", "description": "Rivet third-person cosmetics (lifted amber goggles, yellow utilitarian collar, hydraulic magnetic pack, dual spinning coils, industrial pauldrons)", "schema_version": 1},
        "target": "item",
        "atlas": {"width": 64, "height": 16, "regions": regions},
        "parts": parts,
        "face_details": [],
    }
    return spec, pivots


# ---------------------------------------------------------------------------
# 8. YINGXIAO (夜影) — Charcoal assassin hood & lower cloth face mask (eyes clear),
#    layered graphite-violet cowl collar, asymmetric leather pauldrons with bronze
#    buckle, split swallowtail shadow cloak, floating phantom shadow-dagger crest
# ---------------------------------------------------------------------------
def spec_yingxiao() -> tuple[dict, dict[str, tuple[float, float, float]]]:
    palette = {
        "charcoal_dark": "#17151C",
        "charcoal_mid": "#282530",
        "charcoal_hi": "#3D3948",
        "cloth_dark": "#1D1A26",
        "cloth_mid": "#322B42",
        "violet_dark": "#4A2C6B",
        "violet_mid": "#7A46B8",
        "violet_hi": "#B582F2",
        "bronze_dark": "#5E4530",
        "bronze_mid": "#96714B",
        "silver_mid": "#A8B0C2",
        "silver_hi": "#E3E9F7",
    }
    pivots = {
        "hood": (0.0, -7.75, 0.0),
        "collar": (0.0, 1.0, 0.0),
        "crest": (0.0, 2.5, 4.75),
        "shoulder_l": (6.0, 1.0, 0.0),
        "shoulder_r": (-6.0, 1.0, 0.0),
        "cloak": (0.0, 2.0, 2.5),
    }
    regions, parts, box = make_builder(palette)

    # 1. Charcoal assassin hood (crown, rear pointed drape, side framing) + lower cloth face mask
    #    Strictly leaves eye band (y = -5.5..-2.75 on front z=-4.5) 100% open so violet eyes stay clear!
    # Crown shell & pointed assassin ridge above head
    box("hood", "charcoal_dark", 0.0, -9.0, 0.375, 9.25, 1.25, 9.5)
    box("hood", "charcoal_mid", 0.0, -9.625, 1.0, 7.5, 0.625, 8.25)
    box("hood", "charcoal_hi", 0.0, -10.125, 2.5, 4.5, 0.5, 5.25)
    # Pointed rear hood tail draping cleanly down the back of head
    box("hood", "charcoal_dark", 0.0, -7.75, 4.625, 8.75, 5.5, 1.0)
    box("hood", "charcoal_mid", 0.0, -8.5, 5.375, 6.0, 3.75, 0.5)
    box("hood", "violet_dark", 0.0, -8.25, 5.75, 2.25, 2.75, 0.25)
    # Front upper cowl overhang (high above brow, y = -8.375..-7.375) + sharp layered black fringe tips
    box("hood", "charcoal_mid", 0.0, -8.375, -4.5, 8.75, 1.0, 0.75)
    box("hood", "violet_dark", 0.0, -7.5, -5.0, 7.25, 0.25, 0.25)
    box("hood", "charcoal_dark", -2.5, -7.375, -4.5, 1.5, 1.0, 0.5)
    box("hood", "charcoal_dark", 2.5, -7.375, -4.5, 1.5, 1.0, 0.5)
    box("hood", "charcoal_dark", 0.25, -7.375, -4.625, 1.25, 0.75, 0.25)
    # Side hood walls framing cheeks without narrowing frontal eye view (distinct top & rear Z from rear drape)
    for sx in (-4.5, 4.5):
        box("hood", "charcoal_dark", sx, -7.5, 0.25, 0.75, 7.25, 7.75)
        box("hood", "charcoal_mid", sx + (0.375 if sx > 0 else -0.375), -7.0, 1.0, 0.25, 5.5, 6.0)
        box("hood", "violet_dark", sx, -6.5, -3.75, 0.5, 4.25, 0.5)
    # Lower charcoal cloth face mask covering nose bridge base, mouth & chin (strictly below eyes)
    box("hood", "cloth_dark", 0.0, -2.5, -4.5, 8.5, 2.25, 0.75)
    box("hood", "cloth_mid", 0.0, -2.125, -4.9375, 6.25, 1.5, 0.25)
    box("hood", "violet_dark", 0.0, -1.75, -5.125, 3.0, 0.375, 0.25)
    box("hood", "charcoal_dark", 0.0, -0.375, -3.25, 7.75, 0.5, 2.0)

    # 2. Layered graphite-violet cowl collar, chest cross-strap & muted bronze buckle (body)
    box("collar", "charcoal_dark", 0.0, -0.25, 2.125, 8.75, 2.0, 1.5)
    box("collar", "charcoal_mid", 0.0, 0.0, 3.0, 7.25, 1.5, 0.5)
    box("collar", "cloth_dark", 0.0, 0.25, -2.375, 8.5, 2.25, 0.75)
    box("collar", "cloth_mid", 0.0, 0.5, -2.875, 6.5, 1.5, 0.5)
    box("collar", "violet_mid", 0.0, 1.0, -3.125, 3.75, 0.375, 0.25)
    # Side cowl folds bridging shoulders cleanly
    for sx in (-4.125, 4.125):
        box("collar", "charcoal_mid", sx, -0.125, 0.0, 0.75, 2.0, 4.25)
    # Diagonal chest leather strap + muted bronze buckle & waist shadow sash
    box("collar", "charcoal_dark", -1.5, 2.75, -2.5, 2.25, 1.5, 0.5)
    box("collar", "charcoal_dark", 0.0, 4.25, -2.5, 2.25, 1.5, 0.5)
    box("collar", "charcoal_dark", 1.5, 5.75, -2.5, 2.25, 1.5, 0.5)
    box("collar", "bronze_dark", -1.625, 2.875, -2.875, 1.5, 1.25, 0.5)
    box("collar", "bronze_mid", -1.625, 3.125, -3.125, 1.0, 0.75, 0.25)
    # Waist assassin belt with bronze clasp & rear dagger-needle pouch
    box("collar", "charcoal_dark", 0.0, 9.75, 0.0, 8.75, 1.5, 4.75)
    box("collar", "violet_dark", 0.0, 10.125, -2.5, 5.75, 0.75, 0.5)
    box("collar", "bronze_mid", 0.0, 10.0, -2.875, 1.5, 1.0, 0.25)
    box("collar", "charcoal_mid", 2.5, 9.625, 2.5, 2.25, 1.75, 0.75)
    box("collar", "silver_mid", 2.5, 9.875, 3.0, 0.5, 1.125, 0.25)

    # 3. Floating phantom shadow-dagger & dark-violet crescent crest behind upper spine (centered at pivot)
    cz = 4.75
    cy = 2.5
    # Central sleek silver-edged phantom dagger vertical motif (all sizes multiples of 0.25, zero Z-overlap)
    box("crest", "charcoal_dark", 0.0, cy - 3.5, cz, 0.75, 2.0, 0.5)
    box("crest", "bronze_mid", 0.0, cy - 1.5, cz, 2.0, 0.5, 0.75)
    box("crest", "violet_mid", 0.0, cy - 1.0, cz, 1.0, 3.25, 0.5)
    box("crest", "silver_hi", 0.0, cy + 2.25, cz, 0.75, 2.5, 0.5)
    box("crest", "silver_mid", 0.0, cy + 4.75, cz, 0.5, 1.25, 0.25)
    # Flanking dark-violet & silver-tipped shadow crescent fangs
    for sx in (-1, 1):
        box("crest", "violet_dark", sx * 2.25, cy - 1.5, cz + 0.375, 1.5, 0.625, 0.5)
        box("crest", "violet_mid", sx * 3.125, cy - 0.875, cz + 0.625, 1.0, 2.25, 0.5)
        box("crest", "violet_hi", sx * 2.625, cy + 1.375, cz + 0.75, 0.75, 1.75, 0.25)
        box("crest", "silver_hi", sx * 1.75, cy + 3.0, cz + 0.875, 0.75, 1.0, 0.25)

    # 4. Asymmetric overlapping dark-gray leather left pauldron + muted bronze buckle & needle bracer (leftArm)
    lx = 6.0
    box("shoulder_l", "charcoal_dark", lx + 0.375, -0.875, 0.0, 5.25, 1.5, 4.875)
    box("shoulder_l", "charcoal_mid", lx + 0.75, -2.0, 0.0, 4.75, 1.125, 4.375)
    box("shoulder_l", "charcoal_hi", lx + 1.125, -2.75, 0.0, 3.75, 0.75, 3.625)
    box("shoulder_l", "violet_dark", lx + 0.625, 0.625, 0.0, 5.0, 0.625, 4.625)
    # Muted bronze buckle on outer leather shoulder strap
    box("shoulder_l", "bronze_dark", lx + 3.125, -0.5, -0.75, 0.5, 1.25, 1.75)
    box("shoulder_l", "bronze_mid", lx + 3.5, -0.25, -0.75, 0.25, 0.75, 1.0)
    # Fitted leather forearm wrap with twin silver shadow-needle studs
    box("shoulder_l", "charcoal_dark", lx, 6.25, 0.0, 4.625, 2.5, 4.625)
    box("shoulder_l", "violet_mid", lx, 5.75, 0.0, 4.875, 0.5, 4.875)
    box("shoulder_l", "silver_hi", lx + 2.4375, 6.625, -0.75, 0.25, 1.5, 0.375)
    box("shoulder_l", "silver_mid", lx + 2.4375, 6.625, 0.5, 0.25, 1.5, 0.375)

    # 5. Sleek knife-arm right leather shoulder plate & reverse-grip dagger vambrace (rightArm)
    rx = -6.0
    box("shoulder_r", "charcoal_dark", rx - 0.25, -0.75, 0.0, 5.0, 1.375, 4.75)
    box("shoulder_r", "charcoal_mid", rx - 0.625, -1.75, 0.0, 4.25, 1.0, 4.125)
    box("shoulder_r", "violet_dark", rx - 0.375, 0.625, 0.0, 4.875, 0.5, 4.5)
    box("shoulder_r", "bronze_mid", rx - 2.875, -0.5, 0.0, 0.375, 0.875, 1.25)
    box("shoulder_r", "charcoal_dark", rx, 6.25, 0.0, 4.625, 2.5, 4.625)
    box("shoulder_r", "cloth_mid", rx, 5.75, 0.0, 4.875, 0.5, 4.875)
    box("shoulder_r", "silver_hi", rx - 2.4375, 6.5, 0.0, 0.25, 1.75, 0.625)

    # 6. Split swallowtail assassin shadow cloak & trailing dark-violet scarf hem (body)
    # Upper back yoke anchoring cleanly against shoulder blades
    box("cloak", "charcoal_dark", 0.0, 1.5, 2.5, 7.75, 3.0, 0.5)
    box("cloak", "cloth_mid", 0.0, 2.25, 3.0, 6.25, 2.25, 0.375)
    box("cloak", "violet_dark", 0.0, 3.0, 3.3125, 3.5, 1.25, 0.25)
    # Split left & right swallowtail panels (clear center spine vent for dynamic air flow & crest)
    for sx in (-1, 1):
        box("cloak", "charcoal_dark", sx * 2.5, 4.5, 2.625, 3.0, 4.25, 0.5)
        box("cloak", "cloth_mid", sx * 2.875, 8.75, 2.875, 2.5, 3.75, 0.5)
        box("cloak", "violet_dark", sx * 3.125, 12.5, 3.125, 1.75, 2.5, 0.375)
        box("cloak", "violet_hi", sx * 3.25, 15.0, 3.25, 1.0, 1.25, 0.25)
        box("cloak", "silver_mid", sx * 3.25, 16.25, 3.375, 0.5, 0.75, 0.25)
    # Shorter jagged center shadow pennant between the swallowtails
    box("cloak", "charcoal_mid", 0.0, 4.5, 2.75, 1.75, 3.5, 0.375)
    box("cloak", "violet_mid", 0.0, 8.0, 3.0, 1.25, 2.25, 0.25)
    box("cloak", "silver_hi", 0.0, 10.25, 3.125, 0.625, 1.0, 0.25)

    spec = {
        "meta": {"name": "yingxiao_garb", "description": "Yingxiao third-person cosmetics (charcoal hood & lower cloth face mask, layered cowl collar with bronze buckle, overlapping leather pauldrons, split swallowtail shadow cloak, floating phantom shadow-dagger crest)", "schema_version": 1},
        "target": "item",
        "atlas": {"width": 64, "height": 16, "regions": regions},
        "parts": parts,
        "face_details": [],
    }
    return spec, pivots


# ---------------------------------------------------------------------------
# 9. QINGLUO (丹心·青萝) — Dark-brown twin high buns with cream herb blossoms
#    & celadon tassels, emerald forehead teardrop (strictly above brow), crossed
#    cream-sage collar with carved jade medicine gourd, orbiting 3D Spirit Dew-Buds,
#    botanical cloud-shawl sleeves, and leaf-trimmed apothecary skirt
# ---------------------------------------------------------------------------
def spec_qingluo() -> tuple[dict, dict[str, tuple[float, float, float]]]:
    palette = {
        "hair_dark": "#2B1B16",
        "hair_mid": "#482D24",
        "hair_hi": "#724632",
        "cream_dark": "#C8BEA2",
        "cream_mid": "#E5DEC7",
        "cream_hi": "#F7F2E2",
        "sage_dark": "#2F5441",
        "sage_mid": "#4E7E57",
        "sage_hi": "#86B853",
        "jade_mid": "#5CB874",
        "jade_hi": "#A8E89E",
        "gold_mid": "#D6A142",
    }
    pivots = {
        "hair": (0.0, -7.75, 0.5),
        "collar": (0.0, 1.0, 0.0),
        "bud": (0.0, 0.0, 0.0),
        "shoulder_l": (6.0, 1.0, 0.0),
        "shoulder_r": (-6.0, 1.0, 0.0),
        "belt": (0.0, 10.625, 2.5),
        "skirt": (0.0, 10.625, 2.5),
    }
    regions, parts, box = make_builder(palette)

    # 1. Braided dark-brown crown + twin high buns with cream herb blossoms, celadon tassels & jade brow drop
    #    Strictly keeps frontal eye/face box (y in [-5.5, -1.0], z <= -4.0) 100% clear!
    box("hair", "hair_dark", 0.0, -8.625, 0.75, 6.75, 0.625, 3.0)
    box("hair", "hair_mid", 0.0, -9.0, 0.75, 5.25, 0.375, 2.75)
    # Tiny forehead gold hairline chain, cross-stud & emerald jade teardrop strictly above brow (ends at y = -5.875)
    box("hair", "gold_mid", 0.0, -8.0, -4.125, 0.25, 0.875, 0.25)
    box("hair", "gold_mid", 0.0, -7.125, -4.125, 0.75, 0.5, 0.25)
    box("hair", "jade_mid", 0.0, -6.625, -4.25, 0.625, 0.75, 0.25)
    box("hair", "jade_hi", 0.0, -6.375, -4.375, 0.25, 0.25, 0.25)
    # Voluminous twin high buns (left +X, right -X) + cream blossoms + sage leaves + hanging celadon tassels
    for sx in (-1, 1):
        bx = sx * 4.25
        box("hair", "hair_dark", bx, -10.5, 0.75, 2.75, 2.75, 2.75)
        box("hair", "hair_mid", bx + sx * 0.25, -10.875, 0.75, 2.0, 0.375, 2.0)
        box("hair", "hair_hi", bx, -10.125, -0.75, 1.75, 1.5, 0.25)
        # Cream herb blossom & gold center perched on inner-front face of each bun (leaves cleanly above/beside!)
        fx = sx * 3.125
        box("hair", "cream_hi", fx, -9.625, -1.125, 1.5, 1.5, 0.5)
        box("hair", "gold_mid", fx, -9.25, -1.5, 0.75, 0.75, 0.25)
        box("hair", "sage_hi", fx + sx * 1.125, -10.0, -0.875, 0.75, 0.5, 0.25)
        box("hair", "sage_mid", fx - sx * 0.625, -10.125, -0.75, 0.75, 0.5, 0.25)
        # Outer bun gold knot & aligned celadon silk tassel
        tx = sx * 5.875
        box("hair", "gold_mid", tx, -9.25, 0.75, 0.5, 0.625, 0.625)
        box("hair", "jade_hi", tx, -8.625, 0.75, 0.5, 2.25, 0.5)
        box("hair", "cream_mid", tx, -6.375, 0.75, 0.375, 1.125, 0.375)
        # Side temple dark-brown wisps & flush pale-jade drop earrings (clear of eyes & shoulders)
        box("hair", "hair_mid", sx * 4.25, -7.75, -0.75, 0.5, 4.0, 1.0)
        box("hair", "gold_mid", sx * 4.25, -3.75, 0.25, 0.5, 0.5, 0.5)
        box("hair", "jade_hi", sx * 4.25, -3.25, 0.25, 0.625, 1.0, 0.625)
    # Soft dark-brown rear hair locks cleanly above collar (y <= -1.25)
    box("hair", "hair_dark", 0.0, -7.75, 4.375, 5.75, 3.75, 0.5)
    box("hair", "hair_mid", 0.0, -4.0, 4.5, 4.5, 2.5, 0.5)
    box("hair", "hair_hi", 0.0, -6.5, 4.75, 3.0, 2.0, 0.25)

    # 2. Crossed cream linen stand-collar piped in sage + carved green-jade medicine gourd on chest (body)
    box("collar", "cream_mid", 0.0, -0.5, 2.5, 7.5, 2.5, 0.5)
    box("collar", "sage_dark", 0.0, -1.0, 2.625, 6.25, 0.5, 0.625)
    box("collar", "cream_hi", 0.0, 0.25, 2.875, 5.75, 1.5, 0.25)
    for sx in (-3.25, 3.25):
        box("collar", "cream_mid", sx, -0.5, 0.0, 1.5, 1.0, 4.5)
        box("collar", "sage_mid", sx * 0.78, 0.5, -2.375, 1.75, 2.25, 0.5)
    # Crossed front lapel & gold 4-petal brooch (distinct Y/Z bounds -> zero coplanar!)
    box("collar", "cream_hi", 0.0, 1.0, -2.625, 4.25, 1.5, 0.25)
    box("collar", "sage_dark", -0.5, 1.625, -2.875, 3.0, 0.375, 0.25)
    box("collar", "gold_mid", 1.125, 1.125, -3.0, 0.75, 0.75, 0.25)
    # Signature carved green-jade medicine gourd (青玉葫芦) hanging cleanly proud on chest
    gx = -0.75
    box("collar", "gold_mid", gx, 2.125, -3.125, 0.625, 0.375, 0.375)
    box("collar", "jade_mid", gx, 2.5, -3.125, 1.125, 0.875, 0.625)
    box("collar", "gold_mid", gx, 3.375, -3.125, 0.875, 0.25, 0.75)
    box("collar", "jade_mid", gx, 3.625, -3.125, 1.5, 1.375, 0.75)
    box("collar", "jade_hi", gx, 3.875, -3.625, 0.75, 0.75, 0.25)
    box("collar", "cream_hi", gx, 5.0, -3.125, 0.5, 0.875, 0.25)
    # Rear botanical shawl emblem framing orbiting Spirit Dew-Buds
    box("collar", "sage_dark", 0.0, 2.5, 2.5, 3.75, 3.0, 0.5)
    box("collar", "cream_hi", 0.0, 3.0, 2.875, 2.5, 2.0, 0.25)
    box("collar", "jade_hi", 0.0, 3.5, 3.125, 1.0, 1.0, 0.25)

    # 3. Standalone orbiting 3D Spirit Dew-Bud (青玉灵苞, centered at origin for 2-5x orbiting bloom)
    box("bud", "sage_dark", 0.0, 0.75, 0.0, 1.0, 1.25, 1.0)
    # Four stepped sage calyx leaves cradling the glowing bud
    box("bud", "sage_mid", 1.125, 0.25, 0.0, 1.0, 1.0, 0.75)
    box("bud", "sage_mid", -1.125, 0.25, 0.0, 1.0, 1.0, 0.75)
    box("bud", "sage_hi", 0.0, 0.25, 1.125, 0.75, 1.0, 1.0)
    box("bud", "sage_hi", 0.0, 0.25, -1.125, 0.75, 1.0, 1.0)
    # Faceted glowing cream-and-jade lotus bud core + golden dew apex
    box("bud", "cream_hi", 0.0, -1.0, 0.0, 1.75, 1.75, 1.75)
    box("bud", "jade_mid", 0.0, -0.75, 1.0, 1.0, 1.125, 0.25)
    box("bud", "jade_mid", 0.0, -0.75, -1.0, 1.0, 1.125, 0.25)
    box("bud", "jade_hi", 0.0, -2.0, 0.0, 1.25, 1.0, 1.25)
    box("bud", "gold_mid", 0.0, -2.75, 0.0, 0.625, 0.75, 0.625)

    # 4. Soft botanical cloud-shawl left & right shoulders + draped herbalist cuffs (right compact for staff)
    lx = 6.0
    box("shoulder_l", "cream_mid", lx + 0.25, -0.5, 0.0, 4.75, 1.375, 4.75)
    box("shoulder_l", "sage_mid", lx + 0.5, -1.25, 0.0, 4.0, 0.75, 4.0)
    box("shoulder_l", "gold_mid", lx + 0.75, -1.5, 0.0, 1.75, 0.25, 1.75)
    box("shoulder_l", "sage_hi", lx + 0.25, 0.875, 0.0, 4.75, 0.5, 4.5)
    box("shoulder_l", "cream_mid", lx, 6.25, 0.0, 4.75, 2.25, 4.75)
    box("shoulder_l", "sage_dark", lx, 8.5, 0.0, 4.875, 0.375, 4.875)
    box("shoulder_l", "jade_hi", lx + 2.5, 7.125, 0.0, 0.25, 1.0, 1.0)

    rx = -6.0
    box("shoulder_r", "cream_mid", rx - 0.125, -0.5, 0.0, 4.625, 1.375, 4.625)
    box("shoulder_r", "sage_mid", rx - 0.375, -1.25, 0.0, 3.875, 0.75, 3.875)
    box("shoulder_r", "gold_mid", rx - 0.625, -1.5, 0.0, 1.5, 0.25, 1.5)
    box("shoulder_r", "sage_hi", rx - 0.125, 0.875, 0.0, 4.625, 0.5, 4.375)
    box("shoulder_r", "cream_mid", rx, 6.25, 0.0, 4.5, 2.0, 4.5)
    box("shoulder_r", "sage_dark", rx, 8.25, 0.0, 4.625, 0.375, 4.625)

    # 5. Sage-and-cream apothecary waist belt & flowing leaf-trimmed rear skirt (body)
    box("belt", "sage_dark", 0.0, 9.25, -2.375, 8.25, 1.375, 0.5)
    box("belt", "sage_dark", 0.0, 9.25, 2.375, 8.25, 1.375, 0.5)
    box("belt", "cream_mid", 4.25, 9.25, 0.0, 0.5, 1.375, 4.25)
    box("belt", "cream_mid", -4.25, 9.25, 0.0, 0.5, 1.375, 4.25)
    box("belt", "gold_mid", 0.0, 9.375, -2.75, 2.0, 1.125, 0.25)
    box("belt", "jade_hi", 0.0, 9.625, -3.0, 0.75, 0.625, 0.25)
    # Layered botanical rear skirt panels with scalloped leaf points
    box("skirt", "cream_mid", 0.0, 10.625, 2.625, 7.5, 3.0, 0.5)
    box("skirt", "sage_mid", 0.0, 13.625, 2.875, 6.5, 2.5, 0.5)
    box("skirt", "gold_mid", 0.0, 11.25, 3.0, 1.25, 2.25, 0.25)
    for idx, dx in enumerate((-2.375, 0.0, 2.375)):
        drop = 2.0 if idx == 1 else 1.5
        box("skirt", "sage_hi" if idx == 1 else "sage_dark", dx, 16.125, 3.0, 1.75, drop, 0.375)
        box("skirt", "jade_hi", dx, 16.125 + drop, 3.125, 0.75, 0.625, 0.25)

    spec = {
        "meta": {"name": "qingluo_garb", "description": "Qingluo third-person cosmetics (twin high buns with cream herb blossoms, jade brow pendant, jade medicine gourd collar, orbiting Spirit Dew-Buds, botanical shawl sleeves, leaf skirt)", "schema_version": 1},
        "target": "item",
        "atlas": {"width": 64, "height": 16, "regions": regions},
        "parts": parts,
        "face_details": [],
    }
    return spec, pivots


# ---------------------------------------------------------------------------
# 10. XUANCHEN (玄阵·墨尘) — Tall folded black scholar crown with ivory fretwork,
#     square jade clasp & transverse jade hairpin + pendants, obsidian-ivory
#     crossed scholar collar, orbiting 3D folded paper talismans, sleek sleeves,
#     layered ink-and-parchment split scholar robe tails
# ---------------------------------------------------------------------------
def spec_xuanchen() -> tuple[dict, dict[str, tuple[float, float, float]]]:
    palette = {
        "ink_dark": "#161419",
        "ink_mid": "#27242C",
        "ink_hi": "#3E3B45",
        "ivory_dark": "#BFB59F",
        "ivory_mid": "#DFD5BE",
        "ivory_hi": "#F3ECDA",
        "jade_dark": "#7B8C7E",
        "jade_mid": "#A4B5A3",
        "jade_hi": "#CBD9C7",
        "gold_dark": "#8A6C44",
        "gold_mid": "#C49F64",
        "vermilion": "#9E3E33",
    }
    pivots = {
        "crown": (0.0, -7.75, 0.5),
        "collar": (0.0, 1.0, 0.0),
        "talisman": (0.0, 0.0, 0.0),
        "shoulder_l": (6.0, 1.0, 0.0),
        "shoulder_r": (-6.0, 1.0, 0.0),
        "belt": (0.0, 10.75, 2.5),
        "robe": (0.0, 10.75, 2.5),
    }
    regions, parts, box = make_builder(palette)

    # 1. Tall folded black scholar crown (折巾黑冠) + ivory fretwork + square jade clasp + connected hairpin & pendants
    box("crown", "ink_dark", 0.0, -9.25, 0.5, 4.25, 1.25, 4.25)
    box("crown", "ink_mid", 0.0, -11.0, 0.75, 3.5, 1.75, 3.5)
    box("crown", "ink_hi", 0.0, -12.0, 1.0, 2.5, 1.0, 2.5)
    # Vertical central ivory meander band & square pale-jade front clasp (strictly inside crown Y -> 0 Z-fight!)
    box("crown", "ivory_mid", 0.0, -11.5, -1.125, 1.25, 2.25, 0.25)
    box("crown", "gold_mid", 0.0, -9.125, -1.75, 1.625, 1.0, 0.375)
    box("crown", "jade_hi", 0.0, -9.0, -2.0, 1.0, 0.75, 0.25)
    # Transverse antique-gold & jade hairpin seamlessly meeting twin dangling jade pendants (zero air gap!)
    box("crown", "gold_mid", 0.0, -10.125, 0.75, 8.25, 0.375, 0.25)
    for sx in (-1, 1):
        box("crown", "jade_mid", sx * 4.25, -10.375, 0.75, 0.75, 0.875, 0.75)
        box("crown", "vermilion", sx * 4.25, -9.5, 0.75, 0.375, 0.5, 0.375)
        box("crown", "jade_hi", sx * 4.25, -9.0, 0.75, 0.625, 1.75, 0.625)
        box("crown", "gold_dark", sx * 4.25, -7.25, 0.75, 0.375, 0.5, 0.375)
        # Sleek ink-black temple hair framing outside eyes (|x| >= 4.25)
        box("crown", "ink_dark", sx * 4.25, -7.75, -1.0, 0.5, 4.75, 1.0)
        box("crown", "ink_mid", sx * 4.25, -3.0, -0.75, 0.375, 1.5, 0.75)
    # Flowing ink-black rear hair drape & flush hanging ivory scholar crown ribbon (冠带)
    box("crown", "ink_dark", 0.0, -7.75, 4.375, 5.75, 4.0, 0.5)
    box("crown", "ink_mid", 0.0, -3.75, 4.5, 4.5, 2.25, 0.5)
    box("crown", "ivory_mid", 0.0, -7.75, 4.75, 1.0, 5.25, 0.25)

    # 2. Layered ivory-and-obsidian crossed scholar collar + flat square jade chest clasp (clears offhand sweeps!)
    box("collar", "ink_dark", 0.0, -1.0, 2.5, 7.75, 2.75, 0.5)
    box("collar", "ivory_hi", 0.0, -1.25, 2.125, 6.5, 1.75, 0.25)
    box("collar", "gold_dark", 0.0, 1.75, 2.625, 6.75, 0.375, 0.5)
    for sx in (-3.375, 3.375):
        box("collar", "ink_mid", sx, -0.625, -0.125, 1.25, 1.875, 4.0)
        box("collar", "ivory_hi", sx * 0.76, -0.375, -2.375, 1.625, 2.25, 0.5)
    # Flat diagonal crossed scholar lapel & square pale-jade front clasp (distinct Z steps -> zero Z-fight!)
    box("collar", "ivory_mid", -0.375, 1.625, -2.625, 3.5, 1.125, 0.25)
    box("collar", "ink_hi", 0.625, 2.375, -2.5, 3.25, 1.0, 0.25)
    box("collar", "gold_mid", 0.0, 1.875, -2.875, 1.625, 1.375, 0.25)
    box("collar", "jade_hi", 0.0, 2.125, -3.0, 1.0, 0.875, 0.25)
    box("collar", "vermilion", 0.0, 3.25, -2.75, 0.5, 0.5, 0.25)
    box("collar", "jade_mid", 0.0, 3.75, -2.75, 0.5, 1.25, 0.25)
    # Rear bronze-and-ink array plaque behind upper spine
    box("collar", "ink_dark", 0.0, 2.5, 2.5, 3.75, 3.25, 0.5)
    box("collar", "gold_dark", 0.0, 2.875, 2.875, 2.75, 2.5, 0.25)
    box("collar", "ivory_hi", 0.0, 3.375, 3.125, 1.5, 1.5, 0.25)

    # 3. Standalone orbiting 3D Folded Paper Talisman (折纸玄符, centered at origin for 3-5x array orbit)
    box("talisman", "gold_mid", 0.0, -2.5, 0.0, 1.875, 0.5, 0.5)
    box("talisman", "vermilion", 0.0, -3.0, 0.0, 0.625, 0.5, 0.375)
    box("talisman", "ivory_hi", 0.0, -2.0, 0.0, 1.75, 4.0, 0.25)
    box("talisman", "ivory_mid", 0.0, 2.0, 0.0, 1.25, 0.75, 0.25)
    # Dry-ink calligraphy bars on BOTH front (-Z) & back (+Z) faces
    for sz in (-0.25, 0.25):
        box("talisman", "ink_dark", 0.0, -1.5, sz, 1.0, 0.375, 0.25)
        box("talisman", "ink_dark", 0.0, -0.625, sz, 0.5, 1.625, 0.25)
        box("talisman", "vermilion", 0.0, 1.125, sz, 0.75, 0.5, 0.25)

    # 4. Structured obsidian scholar robe shoulders with gold piping & ivory meander + sleek cuffs
    for grp, ax, sign in (("shoulder_l", 6.0, 1.0), ("shoulder_r", -6.0, -1.0)):
        box(grp, "ink_dark", ax + sign * 0.25, -0.5, 0.0, 4.75, 1.5, 4.75)
        box(grp, "ink_mid", ax + sign * 0.5, -1.375, 0.0, 4.25, 0.875, 4.25)
        box(grp, "gold_mid", ax + sign * 0.75, -1.75, 0.0, 3.0, 0.375, 3.25)
        box(grp, "ivory_hi", ax + sign * 0.375, 1.0, 0.0, 4.875, 0.5, 4.625)
        # Sleek compact wrist wrap so InkHeldView offhand/main-hand gestures never clip
        box(grp, "ink_dark", ax, 6.25, 0.0, 4.5, 2.125, 4.5)
        box(grp, "gold_dark", ax, 5.875, 0.0, 4.625, 0.375, 4.625)
        box(grp, "ivory_mid", ax + sign * 2.375, 6.75, 0.0, 0.25, 1.125, 1.0)

    # 5. Obsidian scholar waist belt with jade seal & split ink-and-ivory robe coattails (body)
    box("belt", "ink_dark", 0.0, 9.25, -2.375, 8.25, 1.5, 0.5)
    box("belt", "ink_dark", 0.0, 9.25, 2.375, 8.25, 1.5, 0.5)
    box("belt", "ink_mid", 4.25, 9.25, 0.0, 0.5, 1.5, 4.25)
    box("belt", "ink_mid", -4.25, 9.25, 0.0, 0.5, 1.5, 4.25)
    box("belt", "gold_mid", 0.0, 9.375, -2.75, 2.0, 1.25, 0.25)
    box("belt", "jade_hi", 0.0, 9.625, -3.0, 1.0, 0.75, 0.25)
    box("robe", "vermilion", 2.25, 10.75, -2.625, 0.5, 1.75, 0.25)
    # Split layered scholar coat-tails with ivory meander border (gold trim cleanly proud at z = 3.25!)
    for sx in (-2.25, 2.25):
        box("robe", "ink_dark", sx, 10.75, 2.625, 3.375, 4.25, 0.5)
        box("robe", "ink_mid", sx, 15.0, 2.875, 3.0, 2.5, 0.5)
        box("robe", "ivory_hi", sx, 17.5, 3.0, 2.75, 0.875, 0.375)
        box("robe", "gold_dark", sx, 12.25, 3.25, 0.625, 3.25, 0.25)

    spec = {
        "meta": {"name": "xuanchen_garb", "description": "Xuanchen third-person cosmetics (folded black scholar crown & jade hairpin, obsidian-ivory crossed collar, orbiting folded paper talismans, scholar sleeves, split ink-parchment coat-tails)", "schema_version": 1},
        "target": "item",
        "atlas": {"width": 64, "height": 16, "regions": regions},
        "parts": parts,
        "face_details": [],
    }
    return spec, pivots


# ---------------------------------------------------------------------------
# 11. YIKE (虹轨·伊珂) — Asymmetric deep-violet bob with right-temple above-brow
#     cyan holographic optic, white-ceramic & cobalt technical collar with coral
#     square buckle, articulated left-back photonic focusing fin, spinning faceted
#     violet refraction prisms, asymmetric futuristic shoulders, notched violet cape
# ---------------------------------------------------------------------------
def spec_yike() -> tuple[dict, dict[str, tuple[float, float, float]]]:
    palette = {
        "violet_dark": "#2B0D3E",
        "violet_mid": "#591C78",
        "violet_hi": "#8D42B0",
        "lilac_trim": "#B394E8",
        "graphite": "#182430",
        "cobalt": "#23538A",
        "ceramic_dark": "#B5C4D0",
        "ceramic_mid": "#DCE8F0",
        "ceramic_hi": "#F4FBFF",
        "coral_clasp": "#D94E5A",
        "cyan_glow": "#5DDEFF",
        "core_white": "#F1FCFF",
    }
    pivots = {
        "optic": (0.0, -6.75, 0.0),
        "collar": (0.0, 1.0, 0.0),
        "fin": (3.0, 1.0, 3.5),
        "prism": (0.0, 0.0, 0.0),
        "shoulder_l": (6.0, 1.0, 0.0),
        "shoulder_r": (-6.0, 1.0, 0.0),
        "cape": (0.0, 6.5, 2.75),
    }
    regions, parts, box = make_builder(palette)

    # 1. Asymmetric deep-violet layered bob + right-temple futuristic ceramic & cyan brow optic
    #    Strictly keeps BOTH icy-cyan eyes (y in [-5.5, -1.5], z <= -4.0) 100% open!
    box("optic", "violet_dark", 0.0, -8.5, 0.5, 8.25, 0.75, 8.25)
    box("optic", "violet_mid", 0.5, -8.875, 0.75, 6.0, 0.375, 6.25)
    # Longer asymmetric left cheek hair sweep (+X, seamless into crown) & cropped right side (-X) exposing optic bracket
    box("optic", "violet_mid", 4.25, -8.0, -1.25, 0.625, 5.5, 2.25)
    box("optic", "violet_hi", 4.375, -2.5, -1.5, 0.5, 1.5, 1.25)
    box("optic", "violet_dark", -4.25, -8.0, 1.5, 0.5, 2.75, 4.25)
    # Layered rear bob clearing collar
    box("optic", "violet_dark", 0.0, -7.75, 4.375, 7.5, 3.75, 0.625)
    box("optic", "violet_mid", 0.25, -4.0, 4.5, 5.75, 2.0, 0.5)
    # Flush right-temple ceramic & graphite optic mount + stepped cyan brow visor (y = -7.0..-6.375, zero Z-fight!)
    box("optic", "graphite", -4.375, -7.25, -2.5, 0.75, 1.5, 3.25)
    box("optic", "ceramic_hi", -4.75, -7.0, -2.5, 0.25, 1.0, 2.75)
    box("optic", "coral_clasp", -5.0, -6.75, -1.5, 0.25, 0.5, 0.625)
    box("optic", "ceramic_mid", -3.875, -7.25, -4.375, 1.5, 1.0, 0.5)
    box("optic", "cyan_glow", -2.125, -7.0, -4.625, 2.75, 0.625, 0.25)
    box("optic", "core_white", -2.125, -6.875, -4.875, 2.0, 0.25, 0.25)

    # 2. Segmented white-ceramic technical collar, cobalt chest armor, coral buckle, upper cape yoke & dorsal stabilizer
    box("collar", "graphite", 0.0, -0.75, 2.375, 7.5, 2.0, 0.625)
    box("collar", "ceramic_hi", 0.0, -1.125, 2.625, 6.75, 0.75, 0.5)
    for sx in (-3.25, 3.25):
        box("collar", "ceramic_mid", sx, -0.625, 0.0, 1.5, 1.375, 4.25)
        box("collar", "graphite", sx * 0.78, 0.75, -2.375, 1.75, 2.25, 0.5)
    # Ceramic armored chestplate with cobalt optical stripes & off-center coral square cape clasp
    box("collar", "ceramic_mid", 0.0, 1.0, -2.625, 5.5, 3.0, 0.25)
    box("collar", "cobalt", 1.375, 1.375, -2.875, 0.75, 2.25, 0.25)
    box("collar", "cyan_glow", 1.375, 1.875, -3.125, 0.25, 1.25, 0.25)
    box("collar", "violet_mid", -1.625, 0.75, -2.875, 2.75, 1.75, 0.25)
    box("collar", "coral_clasp", -1.5, 1.125, -3.125, 1.375, 1.375, 0.25)
    box("collar", "ceramic_hi", -1.5, 1.5, -3.375, 0.625, 0.625, 0.25)
    # Upper violet cape yoke flush against back (below which the dynamic cape swings clear of stabilizer!)
    box("collar", "violet_dark", 0.0, 1.5, 2.375, 8.25, 5.0, 0.5)
    # Dorsal photonic stabilizer housing proud behind upper cape yoke
    box("collar", "graphite", 0.0, 1.75, 3.125, 4.75, 4.75, 1.0)
    box("collar", "ceramic_mid", 0.0, 2.25, 3.875, 3.5, 3.75, 0.5)
    box("collar", "cobalt", 0.0, 2.875, 4.25, 1.75, 2.5, 0.25)
    box("collar", "cyan_glow", 0.0, 3.375, 4.5, 0.75, 1.5, 0.25)

    # 3. Unified Articulated Left-Back Photonic Focusing Fin (肩后光子聚焦翼, rooted cleanly at dorsal stabilizer!)
    box("fin", "graphite", 2.875, 0.5, 3.625, 1.75, 2.5, 1.0)
    box("fin", "ceramic_dark", 4.125, -1.5, 3.75, 2.0, 3.25, 1.0)
    box("fin", "ceramic_hi", 5.125, -3.5, 3.75, 2.0, 3.25, 0.75)
    box("fin", "ceramic_mid", 6.0, -5.0, 3.75, 1.25, 2.25, 0.5)
    # Flush rear photonic light channel directly seated on wing spine (zero floating gap!)
    box("fin", "cobalt", 4.375, -2.75, 4.25, 0.75, 3.75, 0.25)
    box("fin", "cyan_glow", 5.25, -4.25, 4.25, 0.75, 3.5, 0.25)
    box("fin", "core_white", 5.5, -4.75, 4.5, 0.375, 1.5, 0.25)

    # 4. Standalone spinning Faceted Violet Refraction Prism (折光棱镜核, centered at origin for 1-3x array)
    box("prism", "ceramic_hi", 0.0, -2.5, 0.0, 1.25, 0.5, 1.25)
    box("prism", "graphite", 0.0, 2.0, 0.0, 1.25, 0.5, 1.25)
    box("prism", "violet_hi", 0.0, -2.0, 0.0, 1.125, 1.0, 1.125)
    box("prism", "violet_mid", 0.0, -1.0, 0.0, 1.75, 2.0, 1.75)
    box("prism", "lilac_trim", 0.0, -0.625, 1.0, 0.875, 1.25, 0.25)
    box("prism", "lilac_trim", 0.0, -0.625, -1.0, 0.875, 1.25, 0.25)
    box("prism", "cyan_glow", 1.0, -0.5, 0.0, 0.25, 1.0, 0.875)
    box("prism", "cyan_glow", -1.0, -0.5, 0.0, 0.25, 1.0, 0.875)
    box("prism", "violet_hi", 0.0, 1.0, 0.0, 1.125, 1.0, 1.125)

    # 5. Asymmetric futuristic shoulders: left ceramic pauldron + cobalt stripe; right sleek violet cape fold (cannon clearance!)
    lx = 6.0
    box("shoulder_l", "graphite", lx + 0.25, -0.625, 0.0, 4.875, 1.5, 4.75)
    box("shoulder_l", "ceramic_hi", lx + 0.625, -1.75, 0.0, 4.625, 1.125, 4.375)
    box("shoulder_l", "cobalt", lx + 1.0, -2.25, 0.0, 2.75, 0.5, 3.25)
    box("shoulder_l", "cyan_glow", lx + 3.0, -1.125, 0.0, 0.25, 0.75, 2.0)
    box("shoulder_l", "graphite", lx, 6.25, 0.0, 4.625, 2.25, 4.625)
    box("shoulder_l", "ceramic_mid", lx, 5.875, 0.0, 4.75, 0.375, 4.75)
    box("shoulder_l", "cyan_glow", lx + 2.5, 6.75, 0.0, 0.25, 1.25, 1.0)

    rx = -6.0
    box("shoulder_r", "violet_dark", rx - 0.125, -0.5, 0.0, 4.625, 1.25, 4.5)
    box("shoulder_r", "violet_mid", rx - 0.375, -1.25, 0.0, 3.875, 0.75, 4.0)
    box("shoulder_r", "lilac_trim", rx - 0.125, 0.75, 0.0, 4.625, 0.375, 4.375)
    box("shoulder_r", "graphite", rx, 6.375, 0.0, 4.5, 2.0, 4.5)
    box("shoulder_r", "ceramic_mid", rx, 6.0, 0.0, 4.625, 0.375, 4.625)

    # 6. Short hip-length asymmetric notched deep-violet technical cape swinging cleanly BELOW dorsal stabilizer!
    box("cape", "violet_mid", -0.5, 6.5, 2.75, 7.5, 2.5, 0.5)
    box("cape", "violet_dark", -1.25, 9.0, 2.875, 5.5, 2.25, 0.5)
    # Crisp angular lilac zigzag/chevron hem stripe & graphite seam clips
    box("cape", "lilac_trim", -1.25, 11.25, 3.0, 5.5, 0.5, 0.375)
    box("cape", "lilac_trim", 2.75, 9.0, 3.0, 2.0, 0.5, 0.375)
    box("cape", "graphite", -3.25, 7.25, 3.125, 0.75, 2.0, 0.25)
    box("cape", "cyan_glow", -3.25, 7.75, 3.375, 0.25, 1.0, 0.25)

    spec = {
        "meta": {"name": "yike_garb", "description": "Yike third-person cosmetics (asymmetric violet bob & right-temple cyan optic, ceramic-cobalt collar with coral buckle, articulated photonic focusing fin, orbiting violet refraction prisms, notched technical cape)", "schema_version": 1},
        "target": "item",
        "atlas": {"width": 64, "height": 16, "regions": regions},
        "parts": parts,
        "face_details": [],
    }
    return spec, pivots


# ---------------------------------------------------------------------------
# 12. LUOXIA (落霞) — Wavy dark indigo-violet hair & practical loose side braid
#     with honey-amber studs, folded violet travel cowl with copper setting-sun
#     clasp, diagonal back-mounted sunset-feather quiver, fanning sunset feather
#     plumes, slim archer bracers, feather-notched violet courier travel cloak
# ---------------------------------------------------------------------------
def spec_luoxia() -> tuple[dict, dict[str, tuple[float, float, float]]]:
    palette = {
        "hair_dark": "#1F0F26",
        "hair_mid": "#3A194A",
        "hair_hi": "#5E2C6E",
        "cloak_dark": "#33153D",
        "cloak_mid": "#55245E",
        "cloak_hi": "#6E448A",
        "ivory_mid": "#E6D3B3",
        "ivory_hi": "#FFF2CB",
        "copper_dark": "#8C4735",
        "copper_mid": "#CC7448",
        "sunset_gold": "#FFC65D",
        "coral_hi": "#FF765B",
    }
    pivots = {
        "hair": (0.0, -7.25, 0.5),
        "cowl": (0.0, 1.0, 0.0),
        "quiver": (0.0, 2.5, 3.0),
        "feather": (0.0, 0.0, 0.0),
        "shoulder_l": (6.0, 1.0, 0.0),
        "shoulder_r": (-6.0, 1.0, 0.0),
        "cloak": (0.0, 2.0, 2.5),
    }
    regions, parts, box = make_builder(palette)

    # 1. Lush wavy dark indigo-violet hair crown + seamless side braid + flush honey-amber stud earrings
    box("hair", "hair_dark", 0.0, -8.625, 0.5, 8.25, 0.75, 8.25)
    box("hair", "hair_mid", 0.0, -9.0, 1.0, 6.25, 0.375, 6.5)
    # Soft rear swept hair ending above folded travel cowl
    box("hair", "hair_dark", 0.0, -7.875, 4.375, 7.25, 3.875, 0.625)
    box("hair", "hair_mid", 0.0, -4.0, 4.5, 5.5, 2.0, 0.5)
    # Practical thick loose side braid seamlessly joined to crown (clear of bowstring plane & shoulders!)
    box("hair", "hair_dark", -4.25, -8.0, 1.625, 1.25, 2.0, 1.5)
    box("hair", "hair_mid", -4.375, -6.0, 1.625, 1.5, 2.0, 1.5)
    box("hair", "hair_hi", -4.5, -4.0, 1.375, 1.375, 1.75, 1.375)
    box("hair", "hair_dark", -4.375, -2.25, 1.125, 1.25, 1.5, 1.25)
    box("hair", "copper_mid", -4.375, -0.75, 1.125, 1.375, 0.5, 1.375)
    box("hair", "hair_mid", -4.375, -0.25, 1.125, 1.0, 1.0, 1.0)
    # Seamless left cheek wisp & flush round honey-amber stud earrings (eyes 100% open)
    box("hair", "hair_mid", 4.25, -8.0, -0.75, 0.5, 4.5, 1.125)
    box("hair", "sunset_gold", 4.125, -2.75, -0.25, 0.5, 0.625, 0.625)
    box("hair", "sunset_gold", -4.125, -2.75, -0.25, 0.5, 0.625, 0.625)

    # 2. Warm ivory V-collar inside folded-down violet travel cowl + copper Setting-Sun Clasp (0 Z-fights!)
    box("cowl", "cloak_dark", 0.0, -1.0, 2.5, 8.5, 2.5, 0.75)
    box("cowl", "cloak_mid", 0.0, -0.25, 3.0, 7.25, 2.0, 0.5)
    box("cowl", "copper_mid", 0.0, 1.75, 3.125, 6.75, 0.375, 0.375)
    for sx in (-1, 1):
        box("cowl", "cloak_mid", sx * 3.375, -0.625, 0.125, 1.25, 1.75, 4.25)
        box("cowl", "cloak_dark", sx * 2.75, 0.625, -2.375, 2.0, 2.0, 0.5)
    # Cream-ivory inner V-collar & prominent copper semi-circular Setting-Sun Clasp (distinct Z steps!)
    box("cowl", "ivory_mid", 0.0, 0.875, -2.75, 3.75, 1.5, 0.25)
    box("cowl", "ivory_hi", 0.0, 1.0, -3.0, 2.25, 1.0, 0.25)
    box("cowl", "copper_dark", 1.75, 1.625, -3.25, 1.875, 0.5, 0.25)
    box("cowl", "copper_mid", 1.75, 0.875, -3.25, 1.75, 0.75, 0.25)
    box("cowl", "sunset_gold", 1.75, 1.125, -3.5, 1.0, 0.5, 0.25)
    box("cowl", "cloak_hi", 1.375, 2.125, -3.0, 0.5, 1.625, 0.25)
    box("cowl", "cloak_dark", 2.125, 2.125, -3.0, 0.5, 1.25, 0.25)

    # 3. Diagonal back-mounted Sunset-Feather Archer Quiver (霞羽箭囊, 0 Z-fights, arrows deep inside rim!)
    quiver_steps = [
        (2.875, 0.25, 2.25, 2.0, 1.5, "cloak_dark"),
        (1.625, 2.25, 2.25, 2.0, 1.25, "cloak_mid"),
        (0.375, 4.25, 2.0, 2.0, 1.5, "cloak_dark"),
        (-0.875, 6.25, 1.875, 1.75, 1.25, "cloak_mid"),
        (-1.875, 8.0, 1.5, 1.25, 1.5, "copper_dark"),
    ]
    for qx, qy, qw, qh, qd, qm in quiver_steps:
        box("quiver", qm, qx, qy, 4.25, qw, qh, qd)
    # Matte copper bands enclosing quiver cleanly (d = 1.75 around 1.5/1.25 -> 0 coplanar!)
    box("quiver", "copper_mid", 2.875, -0.125, 4.25, 2.5, 0.5, 1.75)
    box("quiver", "copper_mid", 1.0, 3.625, 4.25, 2.375, 0.5, 1.75)
    box("quiver", "sunset_gold", 1.0, 3.75, 5.25, 0.75, 0.375, 0.25)
    # Three protruding sunset-fletched arrows rooted INSIDE quiver mouth (x in [2.25..3.625], y down to +0.5!)
    arrows = [
        (2.25, -2.5, 3.875, "coral_hi", "ivory_hi"),
        (3.0, -3.25, 4.25, "sunset_gold", "coral_hi"),
        (3.625, -2.125, 4.625, "ivory_hi", "sunset_gold"),
    ]
    for ax, ay, az, fletch1, fletch2 in arrows:
        box("quiver", "copper_dark", ax, ay + 1.25, az, 0.375, 0.5 - (ay + 1.25), 0.25)
        box("quiver", fletch1, ax, ay, az, 0.75, 1.25, 0.5)
        box("quiver", fletch2, ax + 0.125, ay - 0.625, az, 0.5, 0.625, 0.375)

    # 4. Standalone orbiting/fanning 3D Sunset Feather Plume (霞羽流翎, proud quill -> 0 Z-fights!)
    box("feather", "ivory_hi", 0.0, -2.5, 0.0, 0.375, 4.5, 0.5)
    box("feather", "sunset_gold", 0.0, -2.25, 0.0, 1.125, 1.5, 0.25)
    box("feather", "coral_hi", 0.0, -0.75, 0.0, 1.5, 1.75, 0.25)
    box("feather", "cloak_hi", 0.0, 1.0, 0.0, 1.0, 1.25, 0.25)

    # 5. Slim draped cloak shoulder folds + fitted archer leather bracers & shooting glove wraps (bow clearance!)
    for grp, ax, sign in (("shoulder_l", 6.0, 1.0), ("shoulder_r", -6.0, -1.0)):
        box(grp, "cloak_dark", ax + sign * 0.125, -0.375, 0.0, 4.625, 1.125, 4.5)
        box(grp, "cloak_mid", ax + sign * 0.375, -1.0, 0.0, 3.75, 0.625, 4.0)
        box(grp, "copper_mid", ax + sign * 0.125, 0.75, 0.0, 4.625, 0.375, 4.375)
        # Fitted archer leather forearm bracer with copper band
        box(grp, "cloak_dark", ax, 6.25, 0.0, 4.5, 2.25, 4.5)
        box(grp, "copper_mid", ax, 5.875, 0.0, 4.625, 0.375, 4.625)
        box(grp, "sunset_gold", ax + sign * 2.375, 6.75, 0.0, 0.25, 1.0, 0.875)

    # 6. Layered asymmetric sunset-violet courier travel cloak with bronze chevron & feather-notched hem (body)
    box("cloak", "cloak_dark", 0.0, 2.0, 2.625, 8.75, 3.0, 0.5)
    box("cloak", "cloak_mid", 0.0, 5.0, 2.75, 9.25, 4.25, 0.5)
    box("cloak", "copper_mid", 0.0, 9.25, 2.875, 9.25, 0.5, 0.375)
    box("cloak", "sunset_gold", 0.0, 9.75, 2.9375, 8.5, 0.375, 0.25)
    hem = [(-3.375, 1.75, "cloak_dark", "coral_hi"), (-1.125, 2.5, "cloak_hi", "sunset_gold"),
           (1.125, 2.25, "cloak_mid", "coral_hi"), (3.375, 1.5, "cloak_dark", "sunset_gold")]
    for dx, drop, mat, tip in hem:
        box("cloak", mat, dx, 10.125, 3.0, 1.875, drop, 0.375)
        box("cloak", tip, dx, 10.125 + drop, 3.125, 0.875, 0.625, 0.25)

    spec = {
        "meta": {"name": "luoxia_garb", "description": "Luoxia third-person cosmetics (indigo wavy hair & side braid, folded violet cowl with copper setting-sun clasp, diagonal sunset-feather quiver, fanning sunset plumes, archer bracers, feather-notched travel cloak)", "schema_version": 1},
        "target": "item",
        "atlas": {"width": 64, "height": 16, "regions": regions},
        "parts": parts,
        "face_details": [],
    }
    return spec, pivots


# ---------------------------------------------------------------------------
# 13. KEHENG (时律·刻衡) — Wind-layered deep blue-black hair, architectural high
#     brass-graduated petrol collar & ivory cravat with left-chest escapement
#     brooch, broken ~240° precision brass timing arc + independently ticking
#     needle hand, tailored brass epaulets & wrist escapement, split duelist coat
# ---------------------------------------------------------------------------
def spec_keheng() -> tuple[dict, dict[str, tuple[float, float, float]]]:
    palette = {
        "hair_dark": "#10121B",
        "hair_navy": "#212940",
        "petrol_dark": "#10222B",
        "petrol_mid": "#1D3A47",
        "petrol_hi": "#2D5666",
        "ivory_shirt": "#D8DEE3",
        "silver_hi": "#F2F6EA",
        "brass_dark": "#8C6330",
        "brass_mid": "#C99848",
        "brass_hi": "#F1C76B",
        "teal_crystal": "#42D9BD",
        "echo_violet": "#8C5A8E",
    }
    pivots = {
        "hair": (0.0, -7.25, 0.5),
        "collar": (0.0, 1.0, 0.0),
        "arc": (0.0, 2.5, 4.75),
        "hand": (0.0, 2.5, 5.25),
        "shoulder_l": (6.0, 1.0, 0.0),
        "shoulder_r": (-6.0, 1.0, 0.0),
        "belt": (0.0, 10.5, 2.5),
        "coat": (0.0, 10.5, 2.5),
    }
    regions, parts, box = make_builder(palette)

    # 1. Neatly brushed-back, wind-layered deep blue-black hair (seamless crown -> bangs/sideburns/nape!)
    box("hair", "hair_dark", 0.0, -8.75, 0.625, 8.25, 0.875, 8.0)
    box("hair", "hair_navy", 0.25, -9.25, 1.25, 6.25, 0.5, 6.5)
    # Sleek high central parted fringe lock (strictly above brow, ends y = -7.0!)
    box("hair", "hair_navy", -1.25, -8.125, -4.25, 2.25, 1.125, 0.5)
    box("hair", "hair_dark", 1.5, -8.125, -4.25, 2.0, 1.0, 0.5)
    # Seamless tapered temple sideburns & nape clearing tall standing collar
    for sx in (-1, 1):
        box("hair", "hair_dark", sx * 4.25, -8.0, -0.5, 0.5, 3.5, 2.5)
    box("hair", "hair_dark", 0.0, -8.0, 4.25, 6.5, 3.5, 0.5)
    box("hair", "hair_navy", 0.0, -4.5, 4.375, 4.5, 1.75, 0.5)

    # 2. Architectural tall brass-graduated dark-petrol collar + ivory cravat + left-chest escapement brooch (body)
    box("collar", "petrol_dark", 0.0, -1.75, 2.375, 8.5, 2.5, 0.625)
    box("collar", "brass_hi", 0.0, -2.125, 2.375, 7.5, 0.375, 0.75)
    # Precision vertical brass measuring tick marks cleanly proud on rear collar (d = 0.25 -> 0 Z-fight!)
    for tx in (-2.75, -1.375, 0.0, 1.375, 2.75):
        box("collar", "brass_mid", tx, -1.375, 2.875, 0.25, 1.25, 0.25)
    for sx in (-1, 1):
        box("collar", "petrol_mid", sx * 4.0, -1.5, 0.0, 0.5, 2.125, 4.125)
        box("collar", "brass_hi", sx * 4.0, -1.875, 0.0, 0.5, 0.375, 4.125)
        box("collar", "petrol_dark", sx * 3.125, 0.625, -2.25, 2.25, 1.75, 0.375)
    # Stepped crisp ivory cravat/shirt & full-length vertical instrument straps joining waist belt
    box("collar", "ivory_shirt", 0.0, 0.625, -2.375, 3.5, 2.25, 0.25)
    box("collar", "silver_hi", 0.0, 0.875, -2.625, 1.5, 1.75, 0.25)
    box("collar", "petrol_hi", -2.25, 2.375, -2.375, 1.0, 6.625, 0.25)
    box("collar", "petrol_hi", 2.25, 2.375, -2.375, 1.0, 6.625, 0.25)
    box("collar", "brass_mid", -2.25, 4.0, -2.625, 1.125, 0.5, 0.25)
    box("collar", "brass_mid", 2.25, 5.75, -2.625, 1.125, 0.5, 0.25)
    # Left-chest miniature precision brass escapement wheel brooch with plum-violet center jewel
    box("collar", "brass_dark", 2.125, 2.25, -2.625, 1.75, 1.75, 0.25)
    box("collar", "brass_hi", 2.125, 2.5, -2.875, 1.25, 1.25, 0.25)
    box("collar", "echo_violet", 2.125, 2.75, -3.125, 0.625, 0.625, 0.25)

    # 3. Continuous Connected Open ~240° Burnished Brass Vernier Timing Arc (r ~ 5.25px, bold at idle, 0 gaps, 0 Z-fights!)
    #    Primary rim in burnished brass_mid/brass_hi with dark petrol inner trim; adjacent blocks overlap >= 0.5px and alternate d = 0.5 vs 0.75!
    cy, cz = 2.5, 4.75
    box("arc", "brass_mid", -0.25, cy - 5.25, cz, 5.5, 1.0, 0.5)
    box("arc", "brass_hi", 3.0, cy - 4.75, cz, 2.0, 1.5, 0.75)
    box("arc", "teal_crystal", 4.375, cy - 3.625, cz, 1.125, 1.25, 0.5)
    box("arc", "brass_hi", -3.5, cy - 4.75, cz, 2.25, 1.625, 0.75)
    box("arc", "brass_mid", -4.875, cy - 3.25, cz, 1.125, 6.5, 0.5)
    box("arc", "brass_hi", -3.5, cy + 3.0, cz, 2.25, 1.625, 0.75)
    box("arc", "brass_mid", -0.875, cy + 4.125, cz, 4.25, 1.0, 0.5)
    box("arc", "teal_crystal", 1.625, cy + 3.875, cz, 1.125, 1.125, 0.75)
    # Dark petrol recessed inner rim accent + five protruding radial brass vernier graduation ticks (d = 0.25 -> 0 Z-fight!)
    box("arc", "petrol_dark", -4.125, cy - 2.625, cz, 0.5, 5.25, 0.25)
    box("arc", "brass_hi", 0.0, cy - 6.25, cz, 0.5, 1.25, 0.25)
    box("arc", "brass_hi", -4.375, cy - 5.25, cz, 0.875, 0.875, 0.25)
    box("arc", "brass_hi", -5.875, cy - 0.25, cz, 1.25, 0.5, 0.25)
    box("arc", "brass_hi", -4.375, cy + 4.25, cz, 0.875, 0.875, 0.25)
    box("arc", "brass_hi", -0.875, cy + 4.875, cz, 0.5, 1.25, 0.25)
    # Inner structural brace & stationary backing hub supporting the independently rotating needle
    box("arc", "brass_dark", -1.9375, cy - 0.25, cz, 3.875, 0.5, 0.25)
    box("arc", "petrol_dark", 0.0, cy - 0.75, cz - 0.125, 1.5, 1.5, 0.375)

    # 4. Independently Ticking Chronometric Needle Hand (时律指针, centered at (0, 2.5, 5.25))
    hy, hz = 2.5, 5.25
    box("hand", "brass_mid", 0.0, hy - 0.875, hz, 1.75, 1.75, 0.5)
    box("hand", "teal_crystal", 0.0, hy - 0.5, hz + 0.375, 0.875, 0.875, 0.25)
    # Slender precision silver-and-brass upper needle pointer
    box("hand", "brass_hi", 0.0, hy - 3.625, hz, 0.5, 2.75, 0.25)
    box("hand", "silver_hi", 0.0, hy - 5.25, hz, 0.375, 1.625, 0.25)
    # Counterbalanced brass tail with plum-violet echo stone
    box("hand", "brass_dark", 0.0, hy + 0.875, hz, 0.5, 1.25, 0.25)
    box("hand", "echo_violet", 0.0, hy + 2.125, hz, 0.875, 0.875, 0.375)

    # 5. Tailored petrol officer shoulders with brass epaulets + offhand wrist escapement & sleek rapier cuff
    lx = 6.0
    box("shoulder_l", "petrol_dark", lx + 0.125, -0.5, 0.0, 4.75, 1.25, 4.625)
    box("shoulder_l", "brass_mid", lx + 0.375, -1.0, 0.0, 4.0, 0.5, 2.25)
    box("shoulder_l", "brass_hi", lx + 2.125, -1.25, 0.0, 0.75, 0.25, 2.25)
    # Signature wrist escapement mechanism (腕部擒纵机构) on offhand outer cuff
    box("shoulder_l", "petrol_dark", lx, 6.125, 0.0, 4.625, 2.25, 4.625)
    box("shoulder_l", "brass_mid", lx, 5.75, 0.0, 4.75, 0.375, 4.75)
    box("shoulder_l", "brass_hi", lx + 2.5, 6.5, 0.0, 0.375, 1.5, 1.5)
    box("shoulder_l", "teal_crystal", lx + 2.875, 6.875, 0.0, 0.25, 0.75, 0.75)

    rx = -6.0
    box("shoulder_r", "petrol_dark", rx - 0.125, -0.5, 0.0, 4.625, 1.25, 4.5)
    box("shoulder_r", "brass_mid", rx - 0.375, -1.0, 0.0, 3.875, 0.5, 2.25)
    box("shoulder_r", "brass_hi", rx - 2.0, -1.25, 0.0, 0.75, 0.25, 2.25)
    # Ultra-compact sword-arm cuff (<= 4.5 wide, ends by y = 8.25) clearing Hengke open half-ring guard!
    box("shoulder_r", "petrol_dark", rx, 6.25, 0.0, 4.5, 1.875, 4.5)
    box("shoulder_r", "brass_mid", rx, 5.875, 0.0, 4.625, 0.375, 4.625)

    # 6. Tailored short dark-petrol duelist coat with brass vernier belt & crisp split swallowtail vents (body)
    box("belt", "petrol_dark", 0.0, 9.0, -2.375, 8.25, 1.5, 0.5)
    box("belt", "petrol_dark", 0.0, 9.0, 2.375, 8.25, 1.5, 0.5)
    box("belt", "petrol_mid", 4.25, 9.0, 0.0, 0.5, 1.5, 4.25)
    box("belt", "petrol_mid", -4.25, 9.0, 0.0, 0.5, 1.5, 4.25)
    box("belt", "brass_mid", 0.0, 9.125, -2.75, 2.0, 1.125, 0.25)
    box("belt", "teal_crystal", 0.0, 9.375, -3.0, 0.75, 0.5, 0.25)
    # Short tailored split duelist coat-tails with brass piping for clean fencing lunges
    for sx in (-2.25, 2.25):
        box("coat", "petrol_dark", sx, 10.5, 2.625, 3.25, 3.75, 0.5)
        box("coat", "petrol_mid", sx, 14.25, 2.875, 2.5, 2.0, 0.5)
        box("coat", "brass_mid", sx, 16.25, 3.0, 2.25, 0.375, 0.375)
        box("coat", "brass_hi", sx + (1.25 if sx > 0 else -1.25), 11.25, 3.0, 0.375, 3.0, 0.25)

    spec = {
        "meta": {"name": "keheng_garb", "description": "Keheng third-person cosmetics (blue-black hair, tall brass-graduated petrol collar & escapement brooch, broken brass timing arc & independently ticking needle hand, epaulets & wrist escapement, split tailored duelist coat)", "schema_version": 1},
        "target": "item",
        "atlas": {"width": 64, "height": 16, "regions": regions},
        "parts": parts,
        "face_details": [],
    }
    return spec, pivots


def export_group(model: dict, name: str, source_rel: str, group: str, pivot: tuple[float, float, float]) -> dict:
    w, h = model["resolution"]["width"], model["resolution"]["height"]
    tex = f"myriad:item/{name}"
    px, py, pz = pivot
    elements = []
    for cube in model["elements"]:
        if not cube["name"].startswith(group + "_"):
            continue
        el = {
            "name": cube["name"],
            "from": [round(v - d, 4) for v, d in zip(cube["from"], (px, -py, -pz))],
            "to": [round(v - d, 4) for v, d in zip(cube["to"], (px, -py, -pz))],
            "faces": {},
        }
        for side, face in cube["faces"].items():
            l, t, r, b = face["uv"]
            el["faces"][side] = {
                "uv": [round(l * 16 / w, 4), round(t * 16 / h, 4), round(r * 16 / w, 4), round(b * 16 / h, 4)],
                "texture": "#0",
            }
        elements.append(el)
    return {
        "credit": f"MYRIAD {name} / {source_rel}",
        "ambientocclusion": False,
        "gui_light": "front",
        "textures": {"0": tex, "particle": tex},
        "elements": elements,
    }


def write_json(path: Path, data: dict):
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(data, indent=2) + "\n", encoding="utf-8", newline="\n")


def build_hero(hero: str, spec_fn):
    name = f"{hero}_garb"
    source_dir = ROOT / f"art_source/{hero}-garb"
    source_dir.mkdir(parents=True, exist_ok=True)
    spec, pivots = spec_fn()

    compiler.validate_schema(spec)
    serial = count()
    compiler._uuid = lambda: str(uuid5(NAMESPACE_URL, f"myriad:{name}/{next(serial)}"))
    compiler._snap = lambda value: round(value * 8) / 8
    tex = compiler.render_atlas(spec, 64, 16)
    model = compiler.build_bbmodel(spec, 64, 16, tex, f"{name}.png")
    errors = compiler.validate_geometry(spec) + compiler.validate_bbmodel(model, spec)
    if errors:
        raise ValueError(f"{name} geometry validation errors: {errors}")
    model["meta"].update(model_format="java_block", format_version="4.10")
    model["textures"][0].update(name=f"{name}.png", folder="item", namespace="myriad")

    write_json(source_dir / f"{name}.spec.json", spec)
    write_json(source_dir / f"{name}.bbmodel", model)
    (ASSETS / f"textures/item/{name}.png").write_bytes(tex)

    source_rel = f"art_source/{hero}-garb/{name}.spec.json"
    for group, pivot in pivots.items():
        part_name = f"{name}_{group}"
        write_json(ASSETS / f"models/item/{part_name}.json", export_group(model, name, source_rel, group, pivot))
        write_json(
            ASSETS / f"items/{part_name}.json",
            {"model": {"type": "minecraft:model", "model": f"myriad:item/{part_name}"}},
        )

    print(f"{name}: {len(model['elements'])} cuboids exported across {len(pivots)} bone groups -> {list(pivots)}")


def main():
    for hero, fn in (
        ("chixiao", spec_chixiao),
        ("tianxing", spec_tianxing),
        ("lingyuan", spec_lingyuan),
        ("hanze", spec_hanze),
        ("yunsheng", spec_yunsheng),
        ("shuo", spec_shuo),
        ("rivet", spec_rivet),
        ("yingxiao", spec_yingxiao),
        ("qingluo", spec_qingluo),
        ("xuanchen", spec_xuanchen),
        ("yike", spec_yike),
        ("luoxia", spec_luoxia),
        ("keheng", spec_keheng),
    ):
        build_hero(hero, fn)


if __name__ == "__main__":
    main()
