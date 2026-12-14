#!/usr/bin/env python
"""Generate high-craft 2x-density MYRIAD 'Astrolabe Boundary-Stone' (星枢界石构装) lane minions:
- Melee  (heavy stepped pauldrons, buckler shield with glowing cross emblem, crystal war-hatchet)
- Ranged (4-tier sculpted pointed hood, double-layered octagonal back halo, crystal crossbow)
- Mage   (4-tier pleated stepped stone robe, 5-spire crown, tilted double-ring astrolabe staff, hovering orb)
- Siege  (colossal 3-tier fortress pauldrons, 3D octagonal chest collar + prism, dual crystal war-hammers)
x Guardian (Blue) and Destruction (Red) = 8 complete models.

Models are authored at 2x sub-voxel resolution (1 unit = 0.5 standard MC pixel = 1/32 block)
with a bespoke 512x256 hand-shaded pixel-art atlas, and scaled by 0.5F in MinionRenderer &
SiegeMinionRenderer so in-world dimensions match hitboxes exactly while delivering 4x texel
detail and crisp stepped chamfers.
"""
from __future__ import annotations

import base64
import io
import json
import math
import random
import subprocess
import sys
from dataclasses import dataclass, field
from pathlib import Path
from PIL import Image

ROOT = Path(__file__).resolve().parents[3]
GENERATOR = ROOT / ".agents/skills/minecraft-ai-generate-bbmodel/scripts/generate_bbmodel.py"
ART_MINIONS = ROOT / "art/models/minions"
PREVIEW_DIR = ROOT / "art_source/lane_rework/previews"
ASSETS = ROOT / "src/main/resources/assets/myriad"
JAVA_CLIENT = ROOT / "src/main/java/com/myriad/client/render"

TEX_W = 512
TEX_H = 256


# ---------------------------------------------------------------------------
# Color Palettes (unified with build_lane_buildings.py)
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
        "stone_deep": (15, 24, 33),
        "stone_shadow": (22, 34, 46),
        "stone_dark": (31, 46, 60),
        "stone_mid": (45, 66, 83),
        "stone_light": (66, 93, 114),
        "stone_hi": (92, 126, 150),
        "metal_shadow": (82, 57, 22),
        "metal_dark": (132, 95, 38),
        "metal_mid": (188, 142, 58),
        "metal_light": (234, 192, 90),
        "metal_hi": (255, 244, 186),
        "crys_deep": (24, 102, 166),
        "crys_mid": (58, 174, 234),
        "crys_bright": (138, 228, 255),
        "crys_hi": (240, 254, 255),
        "fissure": (78, 206, 248),
    },
    "red": {
        "stone_deep": (14, 10, 20),
        "stone_shadow": (22, 16, 30),
        "stone_dark": (36, 28, 46),
        "stone_mid": (53, 42, 66),
        "stone_light": (74, 60, 91),
        "stone_hi": (99, 82, 120),
        "metal_shadow": (36, 25, 32),
        "metal_dark": (76, 46, 42),
        "metal_mid": (126, 68, 48),
        "metal_light": (176, 96, 60),
        "metal_hi": (228, 146, 90),
        "crys_deep": (138, 18, 22),
        "crys_mid": (220, 44, 32),
        "crys_bright": (255, 118, 56),
        "crys_hi": (255, 242, 184),
        "fissure": (255, 90, 40),
    },
}


# ---------------------------------------------------------------------------
# 512 x 256 Atlas Layout (Material Bands + Bespoke Hero Box-UV Islands)
#
# Top rows (y = 0..95): Reusable rich 128x96 pixel-art material bands
#   [0,   0] stone    — carved ink-stone / cracked volcanic armor slabs
#   [128, 0] dark     — deep recessed joints & inner shadow plates
#   [256, 0] metal    — brushed antique bronze-gold / scorched dark-copper
#   [384, 0] crystal  — faceted luminous cyan-ice / crimson-ember crystal
#
# Lower rows (y = 96..255): Non-overlapping bespoke face-painted hero islands
#   [0,   96]  melee_helm     (12x12x12 -> 48x24)
#   [56,  96]  ranged_helm    (10x12x12 -> 44x24)
#   [108, 96]  mage_helm      (10x12x10 -> 40x22)
#   [156, 96]  siege_helm     (14x13x14 -> 56x27)
#   [220, 96]  shield_plate   (3x16x14  -> 34x30)
#   [264, 96]  blade_edge     (2x8x16   -> 36x24)
#   [308, 96]  pauldron_melee (10x7x13  -> 46x20)
#   [364, 96]  pauldron_siege (13x9x18  -> 62x27)
#   [0,   144] melee_chest    (18x16x11 -> 58x27)
#   [68,  144] ranged_chest   (14x14x10 -> 48x24)
#   [124, 144] mage_robe_up   (15x10x11 -> 52x21)
#   [184, 144] mage_robe_lo   (18x11x13 -> 62x24)
#   [256, 144] siege_chest    (26x22x18 -> 88x40)
#   [352, 144] hammer_head    (14x16x18 -> 64x34)
#   [0,   196] stone_cracked  (64x56 volcanic cracked stone band)
# ---------------------------------------------------------------------------
MAT_UV = {
    "stone": (0, 0),
    "dark": (128, 0),
    "metal": (256, 0),
    "crystal": (384, 0),
    "melee_helm": (0, 96),
    "ranged_helm": (56, 96),
    "mage_helm": (108, 96),
    "siege_helm": (156, 96),
    "shield_plate": (220, 96),
    "blade_edge": (264, 96),
    "pauldron_melee": (308, 96),
    "pauldron_siege": (364, 96),
    "melee_chest": (0, 144),
    "ranged_chest": (68, 144),
    "mage_robe_up": (124, 144),
    "mage_robe_lo": (184, 144),
    "siege_chest": (256, 144),
    "hammer_head": (352, 144),
    "stone_cracked": (0, 196),
}


def paint_minion_atlas(faction: str) -> bytes:
    p = PALETTES[faction]
    is_red = faction == "red"
    rng = random.Random(5107 if not is_red else 9743)
    img = Image.new("RGBA", (TEX_W, TEX_H), (*p["stone_dark"], 255))
    px = img.load()

    noise = [[rng.random() for _ in range(128)] for _ in range(128)]

    def put(x: int, y: int, col: tuple[int, int, int]):
        if 0 <= x < TEX_W and 0 <= y < TEX_H:
            px[x, y] = (*col, 255)

    def fill_rect(x0: int, y0: int, w: int, h: int, fn):
        for dy in range(h):
            for dx in range(w):
                put(x0 + dx, y0 + dy, fn(dx, dy, w, h))

    # --- Reusable high-craft material bands ---
    def f_stone(x: int, y: int, w: int, h: int):
        tx, ty = x % 12, y % 12
        n = noise[y % 128][x % 128]
        if tx == 0 or ty == 0:
            return p["stone_shadow"]
        if tx == 1 or ty == 1:
            return p["stone_light"]
        if tx == 11 or ty == 11:
            return p["stone_deep"]
        if is_red and ((x % 19 == 5 and y % 13 in (4, 5, 6)) or (x % 23 == 11 and y % 17 in (7, 8))):
            return p["fissure"] if (x + y) % 2 == 0 else p["crys_deep"]
        return _lerp(p["stone_dark"], p["stone_mid"], 0.35 + 0.48 * n)

    def f_dark(x: int, y: int, w: int, h: int):
        tx, ty = x % 10, y % 10
        n = noise[(y + 29) % 128][(x + 37) % 128]
        if tx == 0 or ty == 0:
            return p["stone_deep"]
        if tx == 1:
            return p["stone_mid"]
        return _lerp(p["stone_shadow"], p["stone_dark"], 0.35 + 0.45 * n)

    def f_metal(x: int, y: int, w: int, h: int):
        ty = y % 8
        n = noise[(y + 13) % 128][(x + 19) % 128]
        if ty == 0:
            return p["metal_shadow"]
        if ty == 1:
            return p["metal_hi"]
        if ty == 2:
            return p["metal_light"]
        if ty == 7:
            return p["metal_dark"]
        return _lerp(p["metal_mid"], p["metal_light"], 0.3 + 0.45 * n)

    def f_crystal(x: int, y: int, w: int, h: int):
        diag = (x + y) % 10
        if diag in (0, 1):
            return p["crys_hi"]
        if diag in (2, 3, 4):
            return p["crys_bright"]
        if diag in (5, 6, 7):
            return p["crys_mid"]
        return p["crys_deep"]

    def f_stone_cracked(x: int, y: int, w: int, h: int):
        base = f_stone(x, y, w, h)
        if is_red:
            if ((x % 14 == 4 and 2 <= y % 16 <= 9) or (y % 16 == 9 and 4 <= x % 14 <= 8)):
                return p["fissure"] if (x + y) % 2 == 0 else p["crys_mid"]
            if (x % 14 == 5 and 3 <= y % 16 <= 8):
                return p["stone_deep"]
        return base

    fill_rect(0, 0, 128, 96, f_stone)
    fill_rect(128, 0, 128, 96, f_dark)
    fill_rect(256, 0, 128, 96, f_metal)
    fill_rect(384, 0, 128, 96, f_crystal)
    fill_rect(0, 196, 64, 56, f_stone_cracked)

    def paint_box_base(u: int, v: int, bw: int, bh: int, bd: int, base_fn, rim=None, inner_rim=None):
        faces = [
            (u + bd, v, bw, bd),                # 0: up
            (u + bd + bw, v, bw, bd),           # 1: down
            (u, v + bd, bd, bh),                # 2: west
            (u + bd, v + bd, bw, bh),           # 3: north (front)
            (u + bd + bw, v + bd, bd, bh),      # 4: east
            (u + 2 * bd + bw, v + bd, bw, bh),  # 5: south (back)
        ]
        for fx, fy, fw, fh in faces:
            for dy in range(fh):
                for dx in range(fw):
                    edge = min(dx, fw - 1 - dx, dy, fh - 1 - dy)
                    if edge == 0:
                        col = rim if rim is not None else p["stone_deep"]
                    elif edge == 1:
                        if inner_rim is not None:
                            col = inner_rim
                        else:
                            col = p["stone_hi"] if (dx == 1 or dy == 1) else p["stone_shadow"]
                    else:
                        col = base_fn(fx + dx, fy + dy, fw, fh)
                    put(fx + dx, fy + dy, col)
        return faces

    def draw_fissure_accent(fx: int, fy: int, fw: int, fh: int, seed: int):
        if not is_red or fw < 6 or fh < 6:
            return
        r = random.Random(seed)
        sx = r.randint(2, fw - 3)
        sy = r.randint(2, fh - 4)
        for step in range(min(5, fh - sy - 1)):
            put(fx + sx, fy + sy + step, p["fissure"] if step % 2 == 0 else p["crys_mid"])
            if step == 2 and sx + 1 < fw - 1:
                put(fx + sx + 1, fy + sy + step, p["crys_deep"])

    # ---- 1. Melee Helm (12x12x12 at [0, 96]) ----
    faces = paint_box_base(0, 96, 12, 12, 12, f_stone)
    fx, fy, fw, fh = faces[3]
    # Recessed dark visor faceplate & sculpted cheek guards
    for dy in range(3, 10):
        for dx in range(2, 10):
            put(fx + dx, fy + dy, p["stone_deep"])
    # Vertical sculpted bronze brow & nose ridge
    for dy in range(0, 11):
        put(fx + 5, fy + dy, p["metal_light"] if dy < 5 else p["metal_mid"])
        put(fx + 6, fy + dy, p["metal_hi"] if dy < 4 else p["metal_dark"])
    # Glowing T-visor with bright inner core & soft glow fringe
    for dx in range(2, 10):
        put(fx + dx, fy + 4, p["crys_mid"])
        put(fx + dx, fy + 5, p["crys_hi"] if 4 <= dx <= 7 else p["crys_bright"])
    for dy in (6, 7, 8):
        put(fx + 5, fy + dy, p["crys_bright"] if dy < 8 else p["crys_mid"])
        put(fx + 6, fy + dy, p["crys_bright"] if dy < 8 else p["crys_mid"])
    # Side horizontal recessed armor grooves on west & east faces
    for fidx in (2, 4):
        sx, sy, sw, sh = faces[fidx]
        for dx in range(2, sw - 2):
            put(sx + dx, sy + 4, p["stone_deep"])
            put(sx + dx, sy + 7, p["stone_deep"])
            put(sx + dx, sy + 5, p["stone_light"])
        draw_fissure_accent(sx, sy, sw, sh, 101 + fidx)
    # Top bronze crest line
    ux, uy, uw, ud = faces[0]
    for dy in range(ud):
        put(ux + 5, uy + dy, p["metal_hi"])
        put(ux + 6, uy + dy, p["metal_mid"])

    # ---- 2. Ranged Hooded Helm (10x12x12 at [56, 96]) ----
    faces = paint_box_base(56, 96, 10, 12, 12, f_stone)
    fx, fy, fw, fh = faces[3]
    # Pointed bronze hood opening rim
    for dy in range(fh):
        for dx in range(fw):
            if dy <= 1 or dx <= 1 or dx >= fw - 2:
                put(fx + dx, fy + dy, p["metal_light"] if (dy == 1 or dx == 1) else p["metal_mid"])
            else:
                put(fx + dx, fy + dy, p["stone_deep"])
    # Sharp glowing twin-angled optic visor inside dark cowl
    for dx in range(2, 8):
        put(fx + dx, fy + 4, p["crys_hi"] if dx in (4, 5) else p["crys_bright"])
        if dx in (3, 4, 5, 6):
            put(fx + dx, fy + 5, p["crys_bright"] if dx in (4, 5) else p["crys_mid"])
    put(fx + 4, fy + 6, p["crys_mid"])
    put(fx + 5, fy + 6, p["crys_mid"])
    for fidx in (2, 4):
        sx, sy, sw, sh = faces[fidx]
        for dy in range(2, sh - 2):
            put(sx + 2, sy + dy, p["stone_deep"])
        draw_fissure_accent(sx, sy, sw, sh, 202 + fidx)

    # ---- 3. Mage Crowned Helm (10x12x10 at [108, 96]) ----
    faces = paint_box_base(108, 96, 10, 12, 10, f_stone)
    fx, fy, fw, fh = faces[3]
    for dy in range(1, fh - 1):
        for dx in range(1, fw - 1):
            put(fx + dx, fy + dy, p["stone_deep"])
    # Bright crisp vertical T-visor matching concept art
    for dx in range(2, 8):
        put(fx + dx, fy + 3, p["crys_hi"] if dx in (4, 5) else p["crys_bright"])
        put(fx + dx, fy + 4, p["crys_bright"] if dx in (4, 5) else p["crys_mid"])
    for dy in range(5, 10):
        put(fx + 4, fy + dy, p["crys_hi"] if dy <= 6 else p["crys_bright"])
        put(fx + 5, fy + dy, p["crys_bright"] if dy <= 7 else p["crys_mid"])

    # ---- 4. Siege Colossus Helm (14x13x14 at [156, 96]) ----
    faces = paint_box_base(156, 96, 14, 13, 14, f_stone)
    fx, fy, fw, fh = faces[3]
    for dy in range(3, 11):
        for dx in range(2, 12):
            put(fx + dx, fy + dy, p["stone_deep"])
    for dy in range(0, 12):
        put(fx + 6, fy + dy, p["metal_light"])
        put(fx + 7, fy + dy, p["metal_mid"])
    for dx in range(2, 12):
        put(fx + dx, fy + 5, p["crys_hi"] if 5 <= dx <= 8 else p["crys_bright"])
        put(fx + dx, fy + 6, p["crys_bright"] if 4 <= dx <= 9 else p["crys_mid"])
    for dy in (7, 8, 9):
        put(fx + 6, fy + dy, p["crys_bright"])
        put(fx + 7, fy + dy, p["crys_mid"])
    ux, uy, uw, ud = faces[0]
    for dy in range(ud):
        put(ux + 6, uy + dy, p["metal_hi"])
        put(ux + 7, uy + dy, p["metal_mid"])

    # ---- 5. Melee Buckler Shield (3x16x14 at [220, 96]) ----
    faces = paint_box_base(220, 96, 3, 16, 14, f_stone, rim=p["metal_light"], inner_rim=p["metal_mid"])
    for fidx in (2, 4):  # broad 14x16 faces
        fx, fy, fw, fh = faces[fidx]
        cx, cy = fw // 2, fh // 2
        for dy in range(fh):
            for dx in range(fw):
                edge = min(dx, fw - 1 - dx, dy, fh - 1 - dy)
                if edge == 0:
                    col = p["metal_shadow"]
                elif edge == 1:
                    col = p["metal_hi"] if (dx == 1 or dy == 1) else p["metal_light"]
                elif edge == 2:
                    col = p["stone_deep"]
                elif (abs(dx - cx) <= 1 and 3 <= dy <= fh - 4) or (abs(dy - cy) <= 1 and 3 <= dx <= fw - 4):
                    dist = abs(dx - cx) + abs(dy - cy)
                    col = p["crys_hi"] if dist <= 1 else (p["crys_bright"] if dist <= 3 else p["crys_mid"])
                elif abs(dx - cx) + abs(dy - cy) <= 4:
                    col = p["crys_deep"]
                else:
                    col = f_stone(fx + dx, fy + dy, fw, fh)
                put(fx + dx, fy + dy, col)

    # ---- 6. Melee Crystal War-Blade (2x8x16 at [264, 96]) ----
    faces = paint_box_base(264, 96, 2, 8, 16, f_stone)
    for fidx in (2, 4):  # broad 16x8 blade sides
        fx, fy, fw, fh = faces[fidx]
        for dy in range(fh):
            for dx in range(fw):
                # Front (-Z) tip is dx=0 on west (fidx=2), dx=fw-1 on east (fidx=4)
                dtip = dx if fidx == 2 else (fw - 1 - dx)
                if dtip >= fw - 3 and dy <= 3:
                    col = p["metal_light"] if dy <= 1 else p["stone_dark"]
                elif dy == 0 and dtip >= 3:
                    col = p["stone_shadow"]
                elif dtip <= 2 or dy >= fh - 2:
                    col = p["crys_hi"] if (dtip == 0 or dy == fh - 1) else p["crys_bright"]
                elif dtip <= 7 or dy >= fh - 4:
                    col = p["crys_bright"] if (dtip + dy) % 2 == 0 else p["crys_mid"]
                else:
                    col = p["crys_deep"] if dy <= 2 else p["crys_mid"]
                put(fx + dx, fy + dy, col)

    # ---- 7. Melee Stepped Pauldron (10x7x13 at [308, 96]) ----
    faces = paint_box_base(308, 96, 10, 7, 13, f_stone)
    for fidx in (2, 3, 4, 5):
        fx, fy, fw, fh = faces[fidx]
        for dx in range(fw):
            put(fx + dx, fy + fh - 1, p["metal_light"])
            put(fx + dx, fy + fh - 2, p["metal_mid"])
        draw_fissure_accent(fx, fy, fw, fh, 305 + fidx)

    # ---- 8. Siege Fortress Pauldron (13x9x18 at [364, 96]) ----
    faces = paint_box_base(364, 96, 13, 9, 18, f_stone)
    for fidx in (2, 3, 4, 5):
        fx, fy, fw, fh = faces[fidx]
        for dx in range(fw):
            put(fx + dx, fy + fh - 1, p["metal_light"])
            put(fx + dx, fy + fh - 2, p["metal_mid"])
            put(fx + dx, fy + 0, p["metal_dark"])
        draw_fissure_accent(fx, fy, fw, fh, 405 + fidx)

    # ---- 9. Melee Chest (18x16x11 at [0, 144]) ----
    faces = paint_box_base(0, 144, 18, 16, 11, f_stone)
    fx, fy, fw, fh = faces[3]
    for dx in range(1, fw - 1):
        put(fx + dx, fy + 1, p["metal_hi"])
        put(fx + dx, fy + 2, p["metal_mid"])
        put(fx + dx, fy + fh - 2, p["metal_light"])
    # Recessed dark chest well around 3D chest diamond
    for dy in range(4, 12):
        for dx in range(6, 12):
            put(fx + dx, fy + dy, p["stone_deep"])
    draw_fissure_accent(fx, fy, fw, fh, 501)

    # ---- 10. Ranged Chest (14x14x10 at [68, 144]) ----
    faces = paint_box_base(68, 144, 14, 14, 10, f_stone)
    fx, fy, fw, fh = faces[3]
    # Crisp double-pixel V-shaped bronze gorget matching concept art
    for i in range(7):
        put(fx + i, fy + i + 1, p["metal_hi"])
        put(fx + i, fy + i + 2, p["metal_mid"])
        put(fx + fw - 1 - i, fy + i + 1, p["metal_hi"])
        put(fx + fw - 1 - i, fy + i + 2, p["metal_mid"])
    for dy in (8, 9):
        put(fx + 6, fy + dy, p["crys_bright"])
        put(fx + 7, fy + dy, p["crys_hi"])

    # ---- 11 & 12. Mage Stepped Robe Upper (15x10x11) & Lower (18x11x13) ----
    for uv_x, uv_y, rw, rh, rd in [(124, 144, 15, 10, 11), (184, 144, 18, 11, 13)]:
        faces = paint_box_base(uv_x, uv_y, rw, rh, rd, f_stone)
        for fidx in (2, 3, 4, 5):
            fx, fy, fw, fh = faces[fidx]
            # Gold hem & vertical stone pleats
            for dx in range(fw):
                put(fx + dx, fy + fh - 1, p["metal_light"])
                put(fx + dx, fy + fh - 2, p["metal_mid"])
            for px_i in (3, fw - 4):
                for dy in range(1, fh - 2):
                    put(fx + px_i, fy + dy, p["stone_deep"])
            if fidx in (3, 5):
                mid = fw // 2
                for dy in range(0, fh - 1):
                    put(fx + mid - 2, fy + dy, p["metal_light"])
                    put(fx + mid - 1, fy + dy, p["stone_dark"])
                    put(fx + mid, fy + dy, p["stone_dark"])
                    put(fx + mid + 1, fy + dy, p["metal_light"])

    # ---- 13. Siege Colossus Chest (26x22x18 at [256, 144]) ----
    faces = paint_box_base(256, 144, 26, 22, 18, f_stone)
    fx, fy, fw, fh = faces[3]
    for dx in range(1, fw - 1):
        put(fx + dx, fy + 1, p["metal_hi"])
        put(fx + dx, fy + 2, p["metal_mid"])
        put(fx + dx, fy + fh - 2, p["metal_light"])
    # Recessed dark core socket behind the 3D octagonal collar & prism
    for dy in range(5, 17):
        for dx in range(7, 19):
            if math.hypot(dx - 12.5, dy - 10.5) <= 6.2:
                put(fx + dx, fy + dy, p["stone_deep"])
    draw_fissure_accent(fx, fy, fw, fh, 601)

    # ---- 14. Siege War-Hammer Head (14x16x18 at [352, 144]) ----
    faces = paint_box_base(352, 144, 14, 16, 18, f_stone, rim=p["metal_mid"], inner_rim=p["metal_light"])
    # Top & bottom caps blaze with luminous crystal strike energy
    for fidx in (0, 1):
        fx, fy, fw, fh = faces[fidx]
        for dy in range(fh):
            for dx in range(fw):
                edge = min(dx, fw - 1 - dx, dy, fh - 1 - dy)
                if edge <= 1:
                    col = p["metal_light"] if edge == 1 else p["metal_shadow"]
                elif edge == 2:
                    col = p["crys_mid"]
                elif edge <= 4:
                    col = p["crys_bright"]
                else:
                    col = p["crys_hi"]
                put(fx + dx, fy + dy, col)
    # Four side faces carry crisp glowing diamond rune emblem & luminous bottom edge
    for fidx in (2, 3, 4, 5):
        fx, fy, fw, fh = faces[fidx]
        cx, cy = fw // 2, fh // 2
        for dy in range(fh):
            for dx in range(fw):
                if dy >= fh - 2:
                    put(fx + dx, fy + dy, p["crys_hi"] if dy == fh - 1 else p["crys_bright"])
                elif dy <= 1:
                    put(fx + dx, fy + dy, p["metal_light"] if dy == 1 else p["metal_shadow"])
                else:
                    dist = abs(dx - cx) + abs(dy - cy)
                    if dist <= 1:
                        put(fx + dx, fy + dy, p["crys_hi"])
                    elif dist <= 3:
                        put(fx + dx, fy + dy, p["crys_bright"])
                    elif dist == 4:
                        put(fx + dx, fy + dy, p["stone_deep"])

    buf = io.BytesIO()
    img.save(buf, format="PNG", optimize=False)
    return buf.getvalue()


# ---------------------------------------------------------------------------
# Single-source 2x Joint & Box Spec
# ---------------------------------------------------------------------------
@dataclass
class BoxDef:
    name: str
    rx: float
    ry: float
    rz: float
    w: int
    h: int
    d: int
    mat: str
    rot: tuple[float, float, float] = (0.0, 0.0, 0.0)
    inflate: float = 0.0


@dataclass
class JointDef:
    name: str
    px: float
    py: float
    pz: float
    boxes: list[BoxDef] = field(default_factory=list)


@dataclass
class MinionRig:
    key: str
    title: str
    joints: list[JointDef] = field(default_factory=list)

    def joint(self, name: str, px: float, py: float, pz: float) -> JointDef:
        j = JointDef(name, px, py, pz)
        self.joints.append(j)
        return j


def add_centered(joint: JointDef, name: str, cx: float, cy: float, cz: float, w: int, h: int, d: int, mat: str, rot=(0.0, 0.0, 0.0), inflate: float = 0.0):
    joint.boxes.append(BoxDef(name, cx - w / 2.0, cy - h / 2.0, cz - d / 2.0, w, h, d, mat, rot, inflate))


def add_diamond_prism(joint: JointDef, prefix: str, cx: float, cy: float, cz: float, w: int, h: int, d: int, mat: str = "crystal"):
    """Sculpted 3D multi-stepped diamond gem for chest cores and belt emblems."""
    add_centered(joint, f"{prefix}_main", cx, cy, cz, w, h, d, mat)
    if w >= 2 and h >= 4:
        add_centered(joint, f"{prefix}_rot", cx, cy, cz - 0.5, max(2, w), max(2, w), max(1, d), mat, rot=(0.0, 0.0, 45.0))
        add_centered(joint, f"{prefix}_top", cx, cy + h * 0.42, cz, max(1, w - 2), max(1, h // 3), max(1, d), mat)
        add_centered(joint, f"{prefix}_bot", cx, cy - h * 0.42, cz, max(1, w - 2), max(1, h // 3), max(1, d), mat)


# ---------------------------------------------------------------------------
# 1. MELEE MINION RIG (2x High-Craft Heavy-Shoulder Shield & War-Cleaver)
# Total height ~48 units (= 24 MC px = 1.50 blocks at 0.5F renderer scale)
# ---------------------------------------------------------------------------
def build_melee_rig() -> MinionRig:
    rig = MinionRig("melee", "MYRIAD Melee Astrolabe Boundary-Stone Construct (2x detail)")
    body = rig.joint("body", 0.0, 0.0, 0.0)
    # Broad armored chest (18x16x11, y = 20..36) + upper sloped collar
    body.boxes.append(BoxDef("torso", -9.0, 20.0, -5.5, 18, 16, 11, "melee_chest"))
    body.boxes.append(BoxDef("gorget", -7.0, 35.0, -5.0, 14, 2, 10, "metal"))
    # Protruding sculpted 3D chest diamond prism
    add_diamond_prism(body, "chest_gem", 0.0, 28.0, -6.2, 4, 8, 2)
    # Recessed waist + bronze belt + pointed 3-step front & rear tabards
    body.boxes.append(BoxDef("waist", -7.0, 16.0, -4.5, 14, 4, 9, "dark"))
    body.boxes.append(BoxDef("belt", -8.0, 18.0, -5.5, 16, 2, 11, "metal"))
    add_centered(body, "belt_gem", 0.0, 19.0, -6.2, 3, 3, 2, "crystal", rot=(0.0, 0.0, 45.0))
    body.boxes.append(BoxDef("tabard_1", -4.0, 12.0, -6.0, 8, 6, 2, "stone"))
    body.boxes.append(BoxDef("tabard_2", -3.0, 9.0, -6.2, 6, 4, 2, "metal"))
    body.boxes.append(BoxDef("tabard_3", -2.0, 7.0, -6.0, 4, 3, 2, "stone"))
    body.boxes.append(BoxDef("tabard_b", -4.0, 10.0, 4.5, 8, 8, 2, "stone"))
    # Chamfered boundary-stone helm (12x12x12, y = 36..48) + sculpted bronze brow crest
    body.boxes.append(BoxDef("head", -6.0, 36.0, -6.0, 12, 12, 12, "melee_helm"))
    body.boxes.append(BoxDef("helm_top", -5.0, 47.5, -5.0, 10, 1, 10, "stone"))
    body.boxes.append(BoxDef("helm_crest", -1.5, 48.0, -6.5, 3, 2, 13, "metal"))

    # Articulated armored legs & stepped boots (pivot y = 16)
    for side, sx in [("L", -4.5), ("R", 4.5)]:
        leg = rig.joint("left_leg" if side == "L" else "right_leg", sx, 16.0, 0.0)
        leg.boxes.append(BoxDef(f"thigh_{side}", -3.5, -9.0, -3.5, 7, 9, 7, "stone"))
        leg.boxes.append(BoxDef(f"knee_{side}", -3.5, -9.5, -4.5, 7, 3, 2, "metal"))
        leg.boxes.append(BoxDef(f"greave_{side}", -4.0, -14.0, -4.0, 8, 6, 8, "stone"))
        leg.boxes.append(BoxDef(f"boot_{side}", -4.0, -16.0, -5.5, 8, 4, 10, "stone"))
        leg.boxes.append(BoxDef(f"boot_trim_{side}", -4.0, -16.0, -6.0, 8, 2, 10, "metal"))

    # Left arm — 3-tier stepped fortress pauldron + buckler shield with 3D cross emblem
    la = rig.joint("left_arm", -12.5, 32.0, 0.0)
    la.boxes.append(BoxDef("pauld_L1", -6.0, -2.0, -6.5, 10, 7, 13, "pauldron_melee"))
    la.boxes.append(BoxDef("pauld_L2", -5.0, 4.5, -5.5, 8, 2, 11, "stone"))
    la.boxes.append(BoxDef("pauld_L3", -4.0, 6.0, -4.5, 6, 2, 9, "stone"))
    la.boxes.append(BoxDef("pauld_Lrim", -6.5, -2.5, -7.0, 10, 2, 14, "metal"))
    la.boxes.append(BoxDef("arm_L", -3.5, -13.0, -3.5, 7, 11, 7, "dark"))
    la.boxes.append(BoxDef("cuff_L", -4.0, -11.5, -4.0, 8, 2, 8, "metal"))
    la.boxes.append(BoxDef("gaunt_L", -4.5, -17.0, -4.5, 9, 6, 9, "stone"))
    # Beveled buckler shield + raised 3D glowing cross emblem
    la.boxes.append(BoxDef("shield", -7.0, -22.0, -9.0, 3, 16, 14, "shield_plate"))
    la.boxes.append(BoxDef("shield_cross_v", -7.5, -18.0, -3.5, 1, 8, 3, "crystal"))
    la.boxes.append(BoxDef("shield_cross_h", -7.5, -15.5, -6.0, 1, 3, 8, "crystal"))

    # Right arm — 3-tier stepped fortress pauldron + sculpted crystal war-cleaver
    ra = rig.joint("right_arm", 12.5, 32.0, 0.0)
    ra.boxes.append(BoxDef("pauld_R1", -4.0, -2.0, -6.5, 10, 7, 13, "pauldron_melee"))
    ra.boxes.append(BoxDef("pauld_R2", -3.0, 4.5, -5.5, 8, 2, 11, "stone"))
    ra.boxes.append(BoxDef("pauld_R3", -2.0, 6.0, -4.5, 6, 2, 9, "stone"))
    ra.boxes.append(BoxDef("pauld_Rrim", -3.5, -2.5, -7.0, 10, 2, 14, "metal"))
    ra.boxes.append(BoxDef("arm_R", -3.5, -13.0, -3.5, 7, 11, 7, "dark"))
    ra.boxes.append(BoxDef("cuff_R", -4.0, -11.5, -4.0, 8, 2, 8, "metal"))
    ra.boxes.append(BoxDef("gaunt_R", -4.5, -17.0, -4.5, 9, 6, 9, "stone"))
    # Sculpted war-cleaver: pommel, hilt, crossguard, dark spine, stepped glowing blade
    ra.boxes.append(BoxDef("hilt", -1.0, -16.0, -8.5, 2, 3, 8, "metal"))
    ra.boxes.append(BoxDef("guard", -2.5, -17.5, -9.5, 5, 6, 2, "metal"))
    ra.boxes.append(BoxDef("blade_spine", -1.0, -13.0, -22.5, 2, 2, 13, "stone"))
    ra.boxes.append(BoxDef("blade_main", -1.0, -20.0, -25.0, 2, 8, 16, "blade_edge"))
    ra.boxes.append(BoxDef("blade_tip", -0.5, -19.0, -27.5, 1, 6, 3, "crystal"))
    return rig


# ---------------------------------------------------------------------------
# 2. RANGED MINION RIG (2x High-Craft Pointed Hood, Double Back Halo & Crossbow)
# Total height ~50 units (= 25 MC px = 1.56 blocks at 0.5F renderer scale)
# ---------------------------------------------------------------------------
def build_ranged_rig() -> MinionRig:
    rig = MinionRig("ranged", "MYRIAD Ranged Astrolabe Halo-Crossbow Construct (2x detail)")
    body = rig.joint("body", 0.0, 0.0, 0.0)
    # Sleek sculpted torso (14x14x10, y = 22..36) + bronze V-collar
    body.boxes.append(BoxDef("torso", -7.0, 22.0, -5.0, 14, 14, 10, "ranged_chest"))
    body.boxes.append(BoxDef("waist", -5.5, 17.0, -4.0, 11, 5, 8, "dark"))
    body.boxes.append(BoxDef("belt", -6.5, 19.0, -4.5, 13, 2, 9, "metal"))
    add_centered(body, "belt_gem", 0.0, 20.0, -5.2, 2, 3, 1, "crystal")
    # Pointed front, rear & side hip tassets
    body.boxes.append(BoxDef("tunic_f1", -3.0, 12.0, -5.2, 6, 7, 2, "stone"))
    body.boxes.append(BoxDef("tunic_f2", -2.0, 9.0, -5.4, 4, 4, 2, "metal"))
    body.boxes.append(BoxDef("tunic_b", -4.0, 11.0, 3.8, 8, 8, 2, "stone"))
    body.boxes.append(BoxDef("tasset_L", -7.5, 13.0, -3.5, 2, 6, 7, "stone"))
    body.boxes.append(BoxDef("tasset_R", 5.5, 13.0, -3.5, 2, 6, 7, "stone"))
    # Sculpted 4-tier pointed hooded stone helm (y = 36..51)
    body.boxes.append(BoxDef("head", -5.0, 36.0, -6.0, 10, 12, 12, "ranged_helm"))
    body.boxes.append(BoxDef("hood_1", -4.5, 47.0, -4.5, 9, 2, 11, "stone"))
    body.boxes.append(BoxDef("hood_2", -3.5, 48.5, -2.5, 7, 2, 9, "stone"))
    body.boxes.append(BoxDef("hood_3", -2.5, 50.0, -0.5, 5, 2, 7, "stone"))
    body.boxes.append(BoxDef("hood_peak", -1.5, 51.0, 2.0, 3, 2, 5, "stone"))
    # Fixed shoulder pauldrons anchored to torso so forward-aimed arm stays cleanly seated
    body.boxes.append(BoxDef("sh_L1", -13.5, 32.0, -4.5, 7, 4, 9, "stone"))
    body.boxes.append(BoxDef("sh_L2", -12.5, 35.5, -3.5, 5, 2, 7, "metal"))
    body.boxes.append(BoxDef("sh_R1", 6.5, 32.0, -4.5, 7, 4, 9, "stone"))
    body.boxes.append(BoxDef("sh_R2", 7.5, 35.5, -3.5, 5, 2, 7, "metal"))

    # Double-Layered Octagonal Astrolabe Back Halo (matches concept art!)
    halo = rig.joint("halo", 0.0, 43.0, 8.0)
    r_out = 10.5
    r_in = 7.8
    for i in range(8):
        ang = i * 45.0
        rad = math.radians(ang)
        # Outer bronze ring segment (alternate tiny inflate on odd segments to prevent corner Z-fighting)
        ox = round(r_out * math.cos(rad) * 2) / 2.0
        oy = round(r_out * math.sin(rad) * 2) / 2.0
        ring_inf = 0.0 if i % 2 == 0 else -0.06
        add_centered(halo, f"halo_o{i}", ox, oy, 0.0, 9, 2, 2, "metal", rot=(0.0, 0.0, ang + 90.0), inflate=ring_inf)
        # Inner luminous crystal ring segment
        ix = round(r_in * math.cos(rad) * 2) / 2.0
        iy = round(r_in * math.sin(rad) * 2) / 2.0
        add_centered(halo, f"halo_i{i}", ix, iy, 0.0, 7, 2, 1, "crystal", rot=(0.0, 0.0, ang + 90.0), inflate=ring_inf)
        if i % 2 == 0:
            # Cardinal glowing crystal nodes
            nx = round((r_out + 0.8) * math.cos(rad) * 2) / 2.0
            ny = round((r_out + 0.8) * math.sin(rad) * 2) / 2.0
            add_centered(halo, f"halo_n{i}", nx, ny, -0.4, 3, 3, 2, "crystal")
        else:
            # Diagonal radial bronze struts linking inner and outer rings
            sx = round(((r_out + r_in) * 0.5) * math.cos(rad) * 2) / 2.0
            sy = round(((r_out + r_in) * 0.5) * math.sin(rad) * 2) / 2.0
            add_centered(halo, f"halo_s{i}", sx, sy, 0.0, 3, 2, 2, "metal", rot=(0.0, 0.0, ang))

    # Lean agile legs (pivot y = 18)
    for side, sx in [("L", -3.5), ("R", 3.5)]:
        leg = rig.joint("left_leg" if side == "L" else "right_leg", sx, 18.0, 0.0)
        leg.boxes.append(BoxDef(f"thigh_{side}", -2.5, -9.0, -2.5, 5, 9, 5, "stone"))
        leg.boxes.append(BoxDef(f"knee_{side}", -2.5, -10.0, -3.2, 5, 2, 2, "metal"))
        leg.boxes.append(BoxDef(f"shin_{side}", -2.5, -16.0, -2.5, 5, 7, 5, "dark"))
        leg.boxes.append(BoxDef(f"boot_{side}", -3.0, -18.0, -4.0, 6, 3, 8, "stone"))
        leg.boxes.append(BoxDef(f"boot_trim_{side}", -3.0, -18.0, -4.5, 6, 1, 8, "metal"))

    # Left arm (sleek balancing arm beneath fixed left pauldron)
    la = rig.joint("left_arm", -9.5, 31.5, 0.0)
    la.boxes.append(BoxDef("arm_L", -2.5, -10.5, -2.5, 5, 11, 5, "dark"))
    la.boxes.append(BoxDef("bracer_L", -3.0, -14.0, -3.0, 6, 5, 6, "stone"))
    la.boxes.append(BoxDef("cuff_L", -3.0, -10.0, -3.0, 6, 2, 6, "metal"))

    # Right arm — forward-aimed forearm with coaxial wrist-mounted crystal arm-crossbow (parallel to arm!)
    ra = rig.joint("right_arm", 10.0, 31.0, 0.0)
    ra.boxes.append(BoxDef("arm_R", -2.5, -2.5, -12.0, 5, 5, 14, "dark"))
    ra.boxes.append(BoxDef("cuff_R", -3.0, -3.0, -11.2, 6, 6, 2, "metal"))
    ra.boxes.append(BoxDef("bracer_R", -3.0, -3.0, -16.2, 6, 6, 5, "stone"))
    # Coaxial crystal crossbow mounted cleanly atop the forearm bracer along -Z
    ra.boxes.append(BoxDef("xbow_stock", -2.0, 2.6, -25.2, 4, 3, 15, "stone"))
    ra.boxes.append(BoxDef("xbow_rail", -1.0, 5.2, -26.2, 2, 2, 15, "metal"))
    add_centered(ra, "xbow_limb_L", -6.0, 4.2, -22.8, 11, 2, 3, "crystal", rot=(0.0, 26.0, 0.0))
    add_centered(ra, "xbow_limb_R", 6.0, 4.2, -22.8, 11, 2, 3, "crystal", rot=(0.0, -26.0, 0.0))
    add_centered(ra, "xbow_str_L", -4.8, 4.2, -18.8, 10, 1, 1, "crystal", rot=(0.0, -20.0, 0.0))
    add_centered(ra, "xbow_str_R", 4.8, 4.2, -18.8, 10, 1, 1, "crystal", rot=(0.0, 20.0, 0.0), inflate=-0.04)
    ra.boxes.append(BoxDef("xbow_bolt", -1.0, 6.6, -30.2, 2, 2, 11, "crystal"))
    add_centered(ra, "xbow_tip", 0.0, 7.6, -30.8, 2, 2, 2, "crystal", rot=(0.0, 45.0, 0.0))
    return rig


# ---------------------------------------------------------------------------
# 3. MAGE MINION RIG (2x High-Craft Stepped Pleated Robe, 5-Spire Crown & Astrolabe Staff)
# Total height ~54 units (= 27 MC px = 1.68 blocks at 0.5F renderer scale)
# ---------------------------------------------------------------------------
def build_mage_rig() -> MinionRig:
    rig = MinionRig("magic", "MYRIAD Mage Crowned Astrolabe-Staff Construct (2x detail)")
    body = rig.joint("body", 0.0, 0.0, 0.0)
    # 4-tier stepped pleated widening stone robe skirt (y = 0..24)
    body.boxes.append(BoxDef("robe_up", -7.5, 14.0, -5.5, 15, 10, 11, "mage_robe_up"))
    body.boxes.append(BoxDef("robe_lo", -9.0, 4.0, -6.5, 18, 11, 13, "mage_robe_lo"))
    body.boxes.append(BoxDef("robe_flare", -10.0, 1.5, -7.5, 20, 4, 15, "stone"))
    body.boxes.append(BoxDef("robe_hem", -10.5, 0.0, -8.0, 21, 2, 16, "metal"))
    # Upper slender torso + sculpted double-layered bronze-trimmed shoulder mantle
    body.boxes.append(BoxDef("torso", -7.0, 24.0, -5.0, 14, 12, 10, "dark"))
    body.boxes.append(BoxDef("belt", -7.5, 23.0, -5.5, 15, 2, 11, "metal"))
    add_centered(body, "belt_gem", 0.0, 24.0, -6.2, 3, 3, 2, "crystal", rot=(0.0, 0.0, 45.0))
    body.boxes.append(BoxDef("mantle_1", -10.0, 31.0, -6.5, 20, 5, 13, "stone"))
    body.boxes.append(BoxDef("mantle_trim", -10.5, 30.0, -7.0, 21, 2, 14, "metal"))
    body.boxes.append(BoxDef("mantle_v", -5.0, 28.0, -7.0, 10, 4, 2, "metal"))
    # Tall crowned stone helm (10x12x10, y = 36..48) + 5-spire sculpted bronze crown (y = 48..55)
    body.boxes.append(BoxDef("head", -5.0, 36.0, -5.0, 10, 12, 10, "mage_helm"))
    body.boxes.append(BoxDef("crown_band", -5.5, 47.0, -5.5, 11, 2, 11, "metal"))
    body.boxes.append(BoxDef("crown_c", -1.5, 49.0, -5.5, 3, 6, 2, "metal"))
    body.boxes.append(BoxDef("crown_fl", -5.5, 49.0, -5.0, 2, 5, 2, "metal"))
    body.boxes.append(BoxDef("crown_fr", 3.5, 49.0, -5.0, 2, 5, 2, "metal"))
    body.boxes.append(BoxDef("crown_bl", -5.0, 49.0, 3.0, 2, 4, 2, "metal"))
    body.boxes.append(BoxDef("crown_br", 3.0, 49.0, 3.0, 2, 4, 2, "metal"))

    # Subtle inner feet beneath robe for walk bob
    ll = rig.joint("left_leg", -4.0, 10.0, 0.0)
    ll.boxes.append(BoxDef("foot_L", -3.0, -10.0, -3.5, 6, 10, 7, "dark"))
    rl = rig.joint("right_leg", 4.0, 10.0, 0.0)
    rl.boxes.append(BoxDef("foot_R", -3.0, -10.0, -3.5, 6, 10, 7, "dark"))

    # Left arm — outstretched armored palm cradling a hovering multi-faceted crystal orb
    la = rig.joint("left_arm", -11.0, 31.0, 0.0)
    la.boxes.append(BoxDef("arm_L", -2.5, -10.0, -2.5, 5, 10, 5, "stone"))
    la.boxes.append(BoxDef("cuff_L", -3.0, -10.5, -3.0, 6, 2, 6, "metal"))
    la.boxes.append(BoxDef("palm_L", -2.5, -12.0, -8.5, 5, 3, 7, "stone"))
    la.boxes.append(BoxDef("palm_trim", -2.5, -12.0, -9.0, 5, 1, 7, "metal"))

    orb = rig.joint("orb", -11.5, 24.5, -7.5)
    add_centered(orb, "orb_a", 0.0, 0.0, 0.0, 4, 4, 4, "crystal", rot=(35.0, 45.0, 0.0))
    add_centered(orb, "orb_b", 0.0, 0.0, 0.0, 3, 5, 3, "crystal", rot=(0.0, 45.0, 0.0))

    # Right arm — tall slender astrolabe staff with open crossed bronze astrolabe cage
    ra = rig.joint("right_arm", 11.0, 31.0, 0.0)
    ra.boxes.append(BoxDef("arm_R", -2.5, -11.0, -2.5, 5, 11, 5, "stone"))
    ra.boxes.append(BoxDef("cuff_R", -3.0, -11.5, -3.0, 6, 2, 6, "metal"))
    # Staff pole positioned cleanly outside crown silhouette
    ra.boxes.append(BoxDef("staff_pole", 3.0, -30.0, -6.5, 2, 48, 2, "dark"))
    ra.boxes.append(BoxDef("staff_foot", 2.0, -31.0, -7.5, 4, 3, 4, "metal"))
    ra.boxes.append(BoxDef("staff_grip", 2.5, -13.0, -7.0, 3, 5, 3, "metal"))
    ra.boxes.append(BoxDef("staff_neck", 2.0, 16.0, -7.5, 4, 3, 4, "metal"))
    # Miniature astrolabe head (center at x=4.0, y=24.0, z=-5.5 -> world y=55!)
    scx, scy, scz = 4.0, 24.0, -5.5
    add_diamond_prism(ra, "staff_gem", scx, scy, scz, 3, 6, 3)
    # 8-segment open hollow bronze vertical ring around the staff crystal
    sr = 5.2
    for i in range(8):
        ang = i * 45.0
        rad = math.radians(ang)
        add_centered(
            ra,
            f"st_r1_{i}",
            scx + round(sr * math.cos(rad) * 2) / 2.0,
            scy + round(sr * math.sin(rad) * 2) / 2.0,
            scz,
            5, 1, 1, "metal",
            rot=(0.0, 0.0, ang + 90.0),
            inflate=0.0 if i % 2 == 0 else -0.06,
        )
    # Second orthogonal open bronze ring in YZ plane (4 crisp angled bars)
    for tag, dy, dz, rx in [("t", sr, 0, 0), ("b", -sr, 0, 0), ("f", 0, -sr, 90), ("k", 0, sr, 90)]:
        add_centered(ra, f"st_r2_{tag}", scx, scy + dy, scz + dz, 1, 1, 9, "metal", rot=(rx, 0.0, 0.0))
    return rig


# ---------------------------------------------------------------------------
# 4. SIEGE COLOSSUS RIG (2x High-Craft Fortress Pauldrons, 3D Octagonal Collar & Dual Hammers)
# Total height ~64 units (= 32 MC px = 2.00 blocks at 0.5F renderer scale)
# ---------------------------------------------------------------------------
def build_siege_rig() -> MinionRig:
    rig = MinionRig("siege", "MYRIAD Siege Dual-Hammer Colossus Construct (2x detail)")
    body = rig.joint("body", 0.0, 0.0, 0.0)
    # Massive fortress torso (26x22x18, y = 26..48)
    body.boxes.append(BoxDef("torso", -13.0, 26.0, -9.0, 26, 22, 18, "siege_chest"))
    body.boxes.append(BoxDef("gorget", -10.0, 47.0, -8.0, 20, 2, 16, "metal"))
    # Protruding sculpted 3D chest diamond prism + 8-segment 3D octagonal bronze collar (symmetrical!)
    add_diamond_prism(body, "chest_gem", 0.0, 37.5, -10.5, 6, 11, 3)
    cr = 6.5
    for i in range(8):
        ang = i * 45.0
        rad = math.radians(ang)
        add_centered(
            body,
            f"collar_{i}",
            round(cr * math.cos(rad) * 2) / 2.0,
            37.5 + round(cr * math.sin(rad) * 2) / 2.0,
            -9.8,
            6, 2, 2, "metal",
            rot=(0.0, 0.0, ang + 90.0),
            inflate=0.0 if i % 2 == 0 else -0.06,
        )
    # Heavy waist, belt & pointed armored loin plate
    body.boxes.append(BoxDef("waist", -11.0, 20.0, -7.5, 22, 6, 15, "dark"))
    body.boxes.append(BoxDef("belt", -12.0, 23.0, -8.5, 24, 3, 17, "metal"))
    add_centered(body, "belt_gem", 0.0, 24.5, -9.8, 5, 5, 2, "crystal", rot=(0.0, 0.0, 45.0))
    body.boxes.append(BoxDef("loin_1", -5.5, 13.0, -9.2, 11, 10, 2, "stone"))
    body.boxes.append(BoxDef("loin_2", -4.0, 9.0, -9.4, 8, 5, 2, "metal"))
    body.boxes.append(BoxDef("loin_3", -2.5, 7.0, -9.2, 5, 3, 2, "stone"))
    # Heavy squared colossus helm (14x13x14, y = 48..61) + top bronze ridge
    body.boxes.append(BoxDef("head", -7.0, 48.0, -7.0, 14, 13, 14, "siege_helm"))
    body.boxes.append(BoxDef("helm_top", -6.0, 60.5, -6.0, 12, 1, 12, "stone"))
    body.boxes.append(BoxDef("helm_crest", -2.0, 61.0, -7.5, 4, 2, 15, "metal"))

    # Thick armored pillar legs & broad boots (pivot y = 20)
    for side, sx in [("L", -7.5), ("R", 7.5)]:
        leg = rig.joint("left_leg" if side == "L" else "right_leg", sx, 20.0, 0.0)
        leg.boxes.append(BoxDef(f"thigh_{side}", -5.5, -11.0, -5.5, 11, 11, 11, "stone"))
        leg.boxes.append(BoxDef(f"knee_{side}", -5.5, -12.0, -6.8, 11, 4, 3, "metal"))
        leg.boxes.append(BoxDef(f"greave_{side}", -6.0, -17.0, -6.0, 12, 7, 12, "stone"))
        leg.boxes.append(BoxDef(f"boot_{side}", -6.5, -20.0, -8.5, 13, 5, 15, "stone"))
        leg.boxes.append(BoxDef(f"boot_trim_{side}", -6.5, -20.0, -9.2, 13, 2, 15, "metal"))

    # Massive symmetrical dual-hammer arms (pivot y = 44)
    for side, sx in [("L", -19.0), ("R", 19.0)]:
        arm = rig.joint("left_arm" if side == "L" else "right_arm", sx, 44.0, 0.0)
        px_off = -7.0 if side == "L" else -6.0
        # 3-tier stepped fortress shoulder pauldron
        arm.boxes.append(BoxDef(f"pauld_{side}1", px_off, -3.0, -9.0, 13, 9, 18, "pauldron_siege"))
        arm.boxes.append(BoxDef(f"pauld_{side}2", px_off + 1.0, 5.5, -8.0, 11, 3, 16, "stone"))
        arm.boxes.append(BoxDef(f"pauld_{side}3", px_off + 2.0, 8.0, -7.0, 9, 2, 14, "stone"))
        arm.boxes.append(BoxDef(f"pauld_{side}rim", px_off - (0.5 if side == "L" else -0.5), -4.0, -9.5, 13, 2, 19, "metal"))
        # Heavy arm, gauntleted fist & visible bronze hammer haft
        arm.boxes.append(BoxDef(f"arm_{side}", -4.5, -19.0, -5.0, 9, 16, 10, "dark"))
        arm.boxes.append(BoxDef(f"cuff_{side}", -5.5, -17.0, -6.0, 11, 3, 12, "metal"))
        arm.boxes.append(BoxDef(f"fist_{side}", -5.5, -24.0, -6.0, 11, 7, 12, "stone"))
        arm.boxes.append(BoxDef(f"haft_{side}", -2.0, -25.0, -14.0, 4, 4, 12, "metal"))
        # Colossal multi-layered crystal war-hammer head held forward
        hx = -7.0
        hz = -21.0
        arm.boxes.append(BoxDef(f"hammer_{side}", hx, -36.0, hz, 14, 16, 18, "hammer_head"))
        arm.boxes.append(BoxDef(f"hcap_top_{side}", hx + 2.0, -20.5, hz + 2.0, 10, 2, 14, "crystal"))
        arm.boxes.append(BoxDef(f"hcap_bot_{side}", hx + 1.5, -38.0, hz + 1.5, 11, 2, 15, "crystal"))
        arm.boxes.append(BoxDef(f"hband_{side}", hx - 0.5, -29.0, hz - 0.5, 15, 3, 19, "metal"))
    return rig


def resolve_rig_zfighting(rig: MinionRig) -> None:
    """Assign tiny CubeDeformation inflates (±0.06..±0.24 in 2x space = ±0.002..0.007 blocks)
    so NO two unrotated boxes share a coplanar overlapping face while keeping integer Box-UVs."""
    entries: list[tuple[JointDef, BoxDef]] = [
        (j, b) for j in rig.joints for b in j.boxes if not any(abs(a) > 1e-4 for a in b.rot)
    ]

    def bounds(j: JointDef, b: BoxDef):
        inf = b.inflate
        return (
            [j.px + b.rx - inf, j.py + b.ry - inf, j.pz + b.rz - inf],
            [j.px + b.rx + b.w + inf, j.py + b.ry + b.h + inf, j.pz + b.rz + b.d + inf],
        )

    def has_conflict(idx: int) -> bool:
        ja, ba = entries[idx]
        af, at = bounds(ja, ba)
        for k in range(idx):
            jb, bb = entries[k]
            bf, bt = bounds(jb, bb)
            for axis in range(3):
                o1, o2 = [m for m in range(3) if m != axis]
                ov1 = min(at[o1], bt[o1]) - max(af[o1], bf[o1])
                ov2 = min(at[o2], bt[o2]) - max(af[o2], bf[o2])
                if ov1 > 0.005 and ov2 > 0.005:
                    if abs(af[axis] - bf[axis]) < 0.035 or abs(at[axis] - bt[axis]) < 0.035:
                        return True
        return False

    outer_keywords = ("trim", "rim", "belt", "knee", "cuff", "band", "crest", "hem", "collar", "gorget", "cap")
    for idx in range(1, len(entries)):
        if not has_conflict(idx):
            continue
        _, b = entries[idx]
        prefer_pos = any(k in b.name.lower() for k in outer_keywords)
        candidates = (
            [0.06, 0.12, -0.06, 0.18, -0.12, 0.24, -0.18, 0.30, -0.24]
            if prefer_pos
            else [-0.06, 0.06, -0.12, 0.12, -0.18, 0.18, -0.24, 0.24, -0.30]
        )
        solved = False
        for c in candidates:
            b.inflate = c
            if not has_conflict(idx):
                solved = True
                break
        assert solved, f"Could not resolve coplanar Z-fighting on {rig.key}:{b.name}"


# ---------------------------------------------------------------------------
# Export to validated .spec.json, .bbmodel, 0.5x-scaled item JSON, and Java
# ---------------------------------------------------------------------------
def rig_to_spec(rig: MinionRig, asset_name: str) -> dict:
    parts: list[dict] = []
    for joint in rig.joints:
        for b in joint.boxes:
            u, v = MAT_UV[b.mat]
            wx = round(joint.px + b.rx, 4)
            wy = round(joint.py + b.ry, 4)
            wz = round(joint.pz + b.rz, 4)
            part: dict = {
                "id": b.name,
                "size": [b.w, b.h, b.d],
                "pos": [wx, wy, wz],
                "uv_mode": "box",
                "uv_origin": [u, v],
            }
            if any(abs(a) > 1e-4 for a in b.rot):
                part["pivot"] = [round(wx + b.w / 2.0, 4), round(wy + b.h / 2.0, 4), round(wz + b.d / 2.0, 4)]
                part["rot"] = [round(a, 3) for a in b.rot]
            parts.append(part)
    return {
        "meta": {
            "name": asset_name,
            "schema_version": 1,
            "description": rig.title,
        },
        "target": "entity",
        "atlas": {"width": TEX_W, "height": TEX_H, "regions": []},
        "parts": parts,
    }


def apply_rig_exact_bounds_to_bbmodel(bbmodel: dict, rig: MinionRig) -> None:
    """Restore exact un-snapped geometry plus CubeDeformation inflate into .bbmodel."""
    by_name = {b.name: (j, b) for j in rig.joints for b in j.boxes}
    for el in bbmodel["elements"]:
        entry = by_name.get(el["name"])
        if not entry:
            continue
        j, b = entry
        inf = b.inflate
        x1 = round(j.px + b.rx - inf, 4)
        y1 = round(j.py + b.ry - inf, 4)
        z1 = round(j.pz + b.rz - inf, 4)
        x2 = round(j.px + b.rx + b.w + inf, 4)
        y2 = round(j.py + b.ry + b.h + inf, 4)
        z2 = round(j.pz + b.rz + b.d + inf, 4)
        el["from"] = [x1, y1, z1]
        el["to"] = [x2, y2, z2]
        if any(abs(a) > 1e-4 for a in b.rot):
            el["origin"] = [round(j.px + b.rx + b.w / 2.0, 4), round(j.py + b.ry + b.h / 2.0, 4), round(j.pz + b.rz + b.d / 2.0, 4)]
            el["rotation"] = [round(a, 3) for a in b.rot]


def export_item_model_from_bbmodel(bbmodel: dict, tex_id: str) -> dict:
    """Scale 2x entity coordinates by 0.5 so preview item models fit strictly within MC [-16, 32]."""
    w = bbmodel["resolution"]["width"]
    h = bbmodel["resolution"]["height"]
    elements = []
    for cube in bbmodel["elements"]:
        faces = {}
        for face, data in cube["faces"].items():
            u1, v1, u2, v2 = data["uv"]
            faces[face] = {
                "uv": [round(u1 * 16.0 / w, 4), round(v1 * 16.0 / h, 4), round(u2 * 16.0 / w, 4), round(v2 * 16.0 / h, 4)],
                "texture": "#0",
            }
        elem: dict = {
            "name": cube["name"],
            "from": [round(cube["from"][0] * 0.5 + 8.0, 4), round(cube["from"][1] * 0.5, 4), round(cube["from"][2] * 0.5 + 8.0, 4)],
            "to": [round(cube["to"][0] * 0.5 + 8.0, 4), round(cube["to"][1] * 0.5, 4), round(cube["to"][2] * 0.5 + 8.0, 4)],
            "faces": faces,
        }
        rot = cube.get("rotation", [0.0, 0.0, 0.0])
        if any(abs(a) > 1e-4 for a in rot):
            orig = cube.get("origin", [0.0, 8.0, 0.0])
            elem["rotation"] = {
                "origin": [round(orig[0] * 0.5 + 8.0, 4), round(orig[1] * 0.5, 4), round(orig[2] * 0.5 + 8.0, 4)],
                "x": round(rot[0], 3),
                "y": round(rot[1], 3),
                "z": round(rot[2], 3),
            }
        elements.append(elem)
    for el in elements:
        for key in ("from", "to"):
            for coord in el[key]:
                assert -16.0 <= coord <= 32.0, f"Item element {el['name']} {key} out of MC bounds: {el[key]}"
    return {
        "format_version": "1.21.11",
        "textures": {"0": tex_id, "particle": tex_id},
        "elements": elements,
    }


def _fmt_f(val: float) -> str:
    s = f"{val:.3f}".rstrip("0").rstrip(".")
    return f"{s}F"


def _emit_joint_java(lines: list[str], parent_var: str, joint: JointDef, var_prefix: str) -> None:
    if joint.name == "body":
        jvar = parent_var
    else:
        jvar = f"{var_prefix}_{joint.name}"
        lines.append(
            f'        PartDefinition {jvar} = {parent_var}.addOrReplaceChild("{joint.name}", '
            f'CubeListBuilder.create(), PartPose.offset({_fmt_f(joint.px)}, {_fmt_f(-joint.py)}, {_fmt_f(joint.pz)}));'
        )
    for b in joint.boxes:
        u, v = MAT_UV[b.mat]
        deform = f", new CubeDeformation({_fmt_f(b.inflate)})" if abs(b.inflate) > 1e-4 else ""
        if any(abs(a) > 1e-4 for a in b.rot):
            cx = b.rx + b.w / 2.0
            cy = -(b.ry + b.h / 2.0)
            cz = b.rz + b.d / 2.0
            rx = -math.radians(b.rot[0])
            ry = -math.radians(b.rot[1])
            rz = -math.radians(b.rot[2])
            lines.append(
                f'        {jvar}.addOrReplaceChild("{b.name}", '
                f'CubeListBuilder.create().texOffs({u}, {v}).addBox({_fmt_f(-b.w / 2.0)}, {_fmt_f(-b.h / 2.0)}, {_fmt_f(-b.d / 2.0)}, {b.w}F, {b.h}F, {b.d}F{deform}), '
                f'PartPose.offsetAndRotation({_fmt_f(cx)}, {_fmt_f(cy)}, {_fmt_f(cz)}, {_fmt_f(rx)}, {_fmt_f(ry)}, {_fmt_f(rz)}));'
            )
        else:
            x0 = b.rx
            y0 = -(b.ry + b.h)
            z0 = b.rz
            lines.append(
                f'        {jvar}.addOrReplaceChild("{b.name}", '
                f'CubeListBuilder.create().texOffs({u}, {v}).addBox({_fmt_f(x0)}, {_fmt_f(y0)}, {_fmt_f(z0)}, {b.w}F, {b.h}F, {b.d}F{deform}), '
                f'PartPose.ZERO);'
            )


def generate_minion_model_java(rigs: list[MinionRig]) -> str:
    lines = [
        "package com.myriad.client.render;",
        "",
        "import net.minecraft.client.model.EntityModel;",
        "import net.minecraft.client.model.geom.ModelPart;",
        "import net.minecraft.client.model.geom.PartPose;",
        "import net.minecraft.client.model.geom.builders.CubeDeformation;",
        "import net.minecraft.client.model.geom.builders.CubeListBuilder;",
        "import net.minecraft.client.model.geom.builders.LayerDefinition;",
        "import net.minecraft.client.model.geom.builders.MeshDefinition;",
        "import net.minecraft.client.model.geom.builders.PartDefinition;",
        "",
        "/** Generated at 2x sub-voxel density via tools/assets/models/build_lane_minions.py; scaled 0.5x in MinionRenderer. */",
        "public final class MinionModel extends EntityModel<MinionRenderState> {",
        "    public MinionModel() {",
        "        super(create());",
        "    }",
        "",
        "    private static ModelPart create() {",
        "        MeshDefinition mesh = new MeshDefinition();",
    ]
    for idx, rig in enumerate(rigs):
        kvar = f"kind{idx}"
        lines.append(f'        PartDefinition {kvar} = mesh.getRoot().addOrReplaceChild("{kvar}", CubeListBuilder.create(), PartPose.offset(0.0F, 24.0F, 0.0F));')
        for joint in rig.joints:
            _emit_joint_java(lines, kvar, joint, f"k{idx}")
    lines.extend([
        f"        return LayerDefinition.create(mesh, {TEX_W}, {TEX_H}).bakeRoot();",
        "    }",
        "",
        "    @Override",
        "    public void setupAnim(MinionRenderState s) {",
        "        super.setupAnim(s);",
        "        for (int i = 0; i < 3; i++) {",
        '            ModelPart body = root.getChild("kind" + i);',
        "            body.visible = i == s.style % 3;",
        "            if (!body.visible) continue;",
        "            float walk = s.moving ? (float) Math.sin(s.ageInTicks * 0.55F) * 0.55F : 0.0F;",
        '            ModelPart leftArm = body.getChild("left_arm");',
        '            ModelPart rightArm = body.getChild("right_arm");',
        '            body.getChild("left_leg").xRot = walk;',
        '            body.getChild("right_leg").xRot = -walk;',
        "            if (s.moving) {",
        "                body.y -= Math.abs((float) Math.sin(s.ageInTicks * 0.55F)) * 0.9F;",
        "            }",
        "            if (i == 0) {",
        "                // Melee: buckler held slightly forward, war-cleaver swings with stride",
        "                leftArm.xRot = -0.22F - walk * 0.28F;",
        "                leftArm.yRot = 0.25F;",
        "                rightArm.xRot = walk * 0.42F;",
        "                if (s.attackTicks > 0) {",
        "                    float t = 1.0F - s.attackTicks / 10.0F;",
        "                    float guard = (float) Math.sin(Math.PI * t);",
        "                    leftArm.xRot = -0.22F - 0.58F * guard;",
        "                    leftArm.yRot = 0.25F + 0.45F * guard;",
        "                    if (t < 0.20F) {",
        "                        float u = t / 0.20F;",
        "                        float e = u * u * (3.0F - 2.0F * u);",
        "                        rightArm.xRot = -2.10F * e;",
        "                        rightArm.zRot = 0.26F * e;",
        "                        body.xRot = -0.04F * e;",
        "                    } else if (t < 0.42F) {",
        "                        float u = (t - 0.20F) / 0.22F;",
        "                        float e = u * u;",
        "                        rightArm.xRot = -2.10F + 1.38F * e;",
        "                        rightArm.zRot = 0.26F - 0.50F * e;",
        "                        rightArm.z -= 4.5F * e;",
        "                        body.xRot = -0.04F + 0.10F * e;",
        "                        body.z -= 6.5F * e;",
        '                        body.getChild("left_leg").xRot = -0.22F * e;',
        '                        body.getChild("right_leg").xRot = 0.22F * e;',
        "                    } else {",
        "                        float u = Math.max(0.0F, (t - 0.54F) / 0.46F);",
        "                        float hold = 1.0F - u * u * (3.0F - 2.0F * u);",
        "                        rightArm.xRot = -0.72F * hold;",
        "                        rightArm.zRot = -0.24F * hold;",
        "                        rightArm.z -= 4.5F * hold;",
        "                        body.xRot = 0.06F * hold;",
        "                        body.z -= 6.5F * hold;",
        '                        body.getChild("left_leg").xRot = -0.22F * hold;',
        '                        body.getChild("right_leg").xRot = 0.22F * hold;',
        "                    }",
        "                }",
        "            } else if (i == 1) {",
        "                // Ranged: coaxial wrist arm-crossbow (0 rad = level aim, +rad = lowered ready)",
        '                ModelPart halo = body.getChild("halo");',
        "                halo.zRot = s.ageInTicks * 0.04F;",
        "                halo.y += (float) Math.sin(s.ageInTicks * 0.14F) * 0.7F;",
        '                ModelPart bolt = rightArm.getChild("xbow_bolt");',
        '                ModelPart tip = rightArm.getChild("xbow_tip");',
        "                bolt.visible = true;",
        "                tip.visible = true;",
        "                float breath = (float) Math.sin(s.ageInTicks * 0.16F) * 0.03F;",
        "                leftArm.xRot = -walk * 0.38F + 0.10F;",
        "                rightArm.xRot = s.moving ? (0.48F + walk * 0.14F) : (0.08F + breath);",
        "                if (s.attackTicks > 0) {",
        "                    float t = 1.0F - s.attackTicks / 10.0F;",
        "                    float recoil = (float) Math.sin(Math.PI * Math.pow(t, 0.55));",
        "                    rightArm.xRot = -0.26F * recoil;",
        "                    rightArm.z += 3.2F * recoil;",
        "                    body.z += 1.1F * recoil;",
        "                    body.xRot = -0.08F * recoil;",
        "                    leftArm.xRot = 0.35F * recoil;",
        "                    leftArm.zRot = -0.22F * recoil;",
        "                    boolean boltReady = t >= 0.48F;",
        "                    bolt.visible = boltReady;",
        "                    tip.visible = boltReady;",
        "                    if (boltReady) {",
        "                        float load = 1.0F - Math.min(1.0F, (t - 0.48F) / 0.32F);",
        "                        bolt.z += load * 4.5F;",
        "                        tip.z += load * 4.5F;",
        "                    }",
        "                }",
        "            } else {",
        "                // Mage: steady tall astrolabe staff during march; lift & pulse orb on cast",
        '                ModelPart orb = body.getChild("orb");',
        "                orb.y += (float) Math.sin(s.ageInTicks * 0.18F) * 0.9F;",
        "                orb.yRot = s.ageInTicks * 0.08F;",
        "                leftArm.xRot = -0.22F - walk * 0.18F;",
        "                rightArm.xRot = -0.14F + walk * 0.12F;",
        "                if (s.attackTicks > 0) {",
        "                    float t = 1.0F - s.attackTicks / 10.0F;",
        "                    float cast = (float) Math.sin(Math.PI * Math.pow(t, 0.72));",
        "                    rightArm.xRot = -0.14F - 0.38F * cast;",
        "                    rightArm.y -= 2.4F * cast;",
        "                    leftArm.xRot = -0.22F - 0.95F * cast;",
        "                    orb.z -= 4.2F * cast;",
        "                    orb.y -= 1.8F * cast;",
        "                    orb.yRot += 2.6F * t;",
        "                    body.xRot = 0.06F * cast;",
        "                }",
        "            }",
        "        }",
        "    }",
        "}",
        "",
    ])
    return "\n".join(lines)


def generate_siege_model_java(rig: MinionRig) -> str:
    lines = [
        "package com.myriad.client.render;",
        "",
        "import net.minecraft.client.model.EntityModel;",
        "import net.minecraft.client.model.geom.ModelPart;",
        "import net.minecraft.client.model.geom.PartPose;",
        "import net.minecraft.client.model.geom.builders.CubeDeformation;",
        "import net.minecraft.client.model.geom.builders.CubeListBuilder;",
        "import net.minecraft.client.model.geom.builders.LayerDefinition;",
        "import net.minecraft.client.model.geom.builders.MeshDefinition;",
        "import net.minecraft.client.model.geom.builders.PartDefinition;",
        "",
        "/** Generated at 2x sub-voxel density via tools/assets/models/build_lane_minions.py; scaled 0.5x in SiegeMinionRenderer. */",
        "public final class SiegeMinionModel extends EntityModel<MinionRenderState> {",
        "    public SiegeMinionModel() {",
        "        super(create());",
        "    }",
        "",
        "    private static ModelPart create() {",
        "        MeshDefinition mesh = new MeshDefinition();",
        '        PartDefinition siege = mesh.getRoot().addOrReplaceChild("siege", CubeListBuilder.create(), PartPose.offset(0.0F, 24.0F, 0.0F));',
    ]
    for joint in rig.joints:
        _emit_joint_java(lines, "siege", joint, "s")
    lines.extend([
        f"        return LayerDefinition.create(mesh, {TEX_W}, {TEX_H}).bakeRoot();",
        "    }",
        "",
        "    @Override",
        "    public void setupAnim(MinionRenderState s) {",
        "        super.setupAnim(s);",
        '        ModelPart body = root.getChild("siege");',
        "        float walk = s.moving ? (float) Math.sin(s.ageInTicks * 0.36F) * 0.42F : 0.0F;",
        '        ModelPart leftArm = body.getChild("left_arm");',
        '        ModelPart rightArm = body.getChild("right_arm");',
        '        body.getChild("left_leg").xRot = walk;',
        '        body.getChild("right_leg").xRot = -walk;',
        "        leftArm.xRot = -walk * 0.30F;",
        "        rightArm.xRot = walk * 0.30F;",
        "        if (s.moving) {",
        "            body.y -= Math.abs((float) Math.sin(s.ageInTicks * 0.36F)) * 1.5F;",
        "        }",
        "        if (s.attackTicks > 0) {",
        "            float t = 1.0F - s.attackTicks / 10.0F;",
        "            if (t < 0.22F) {",
        "                // Fast wind-up: raise both war-hammers high without tipping torso over",
        "                float u = t / 0.22F;",
        "                float e = u * u * (3.0F - 2.0F * u);",
        "                leftArm.xRot = -2.10F * e;",
        "                rightArm.xRot = -2.10F * e;",
        "                body.xRot = -0.04F * e;",
        "                body.y -= 1.2F * e;",
        "            } else if (t < 0.44F) {",
        "                // Accelerated forward smash: lunge stride + arms reach forward to match 2.4-block range",
        "                float u = (t - 0.22F) / 0.22F;",
        "                float e = u * u;",
        "                float armX = -2.10F + 1.28F * e;",
        "                leftArm.xRot = armX;",
        "                rightArm.xRot = armX;",
        "                leftArm.z -= 6.0F * e;",
        "                rightArm.z -= 6.0F * e;",
        "                body.xRot = -0.04F + 0.11F * e;",
        "                body.y += -1.2F + 2.4F * e;",
        "                body.z -= 8.0F * e;",
        '                body.getChild("left_leg").xRot = -0.25F * e;',
        '                body.getChild("right_leg").xRot = 0.25F * e;',
        "            } else {",
        "                // Brief impact hold at forward reach then steady grounded recovery",
        "                float u = Math.max(0.0F, (t - 0.58F) / 0.42F);",
        "                float hold = 1.0F - u * u * (3.0F - 2.0F * u);",
        "                leftArm.xRot = -0.82F * hold;",
        "                rightArm.xRot = -0.82F * hold;",
        "                leftArm.z -= 6.0F * hold;",
        "                rightArm.z -= 6.0F * hold;",
        "                body.xRot = 0.07F * hold;",
        "                body.y += 1.2F * hold;",
        "                body.z -= 8.0F * hold;",
        '                body.getChild("left_leg").xRot = -0.25F * hold;',
        '                body.getChild("right_leg").xRot = 0.25F * hold;',
        "            }",
        "        }",
        "    }",
        "}",
        "",
    ])
    return "\n".join(lines)


def main() -> int:
    ART_MINIONS.mkdir(parents=True, exist_ok=True)
    PREVIEW_DIR.mkdir(parents=True, exist_ok=True)
    (ASSETS / "textures/item").mkdir(parents=True, exist_ok=True)
    (ASSETS / "textures/entity").mkdir(parents=True, exist_ok=True)
    (ASSETS / "models/item").mkdir(parents=True, exist_ok=True)
    (ASSETS / "items").mkdir(parents=True, exist_ok=True)

    atlas_cache = {
        "blue": paint_minion_atlas("blue"),
        "red": paint_minion_atlas("red"),
    }

    melee_rig = build_melee_rig()
    ranged_rig = build_ranged_rig()
    magic_rig = build_mage_rig()
    siege_rig = build_siege_rig()
    for rig in (melee_rig, ranged_rig, magic_rig, siege_rig):
        resolve_rig_zfighting(rig)

    jobs = [
        ("minion_melee_blue", "blue", melee_rig, False),
        ("minion_melee_red", "red", melee_rig, False),
        ("minion_ranged_blue", "blue", ranged_rig, False),
        ("minion_ranged_red", "red", ranged_rig, False),
        ("minion_magic_blue", "blue", magic_rig, False),
        ("minion_magic_red", "red", magic_rig, False),
        ("siege_minion_blue", "blue", siege_rig, True),
        ("siege_minion_red", "red", siege_rig, True),
    ]

    for faction, atlas_bytes in atlas_cache.items():
        (ASSETS / "textures/item" / f"minion_{faction}.png").write_bytes(atlas_bytes)

    for name, faction, rig, is_siege in jobs:
        spec = rig_to_spec(rig, name)
        spec_path = ART_MINIONS / f"{name}.spec.json"
        bb_path = ART_MINIONS / f"{name}.bbmodel"
        tex_path = ASSETS / "textures/item" / f"minion_{faction}.png"

        spec_path.write_text(json.dumps(spec, indent=2) + "\n", encoding="utf-8")
        subprocess.run(
            [sys.executable, str(GENERATOR), str(spec_path), "-o", str(bb_path)],
            check=True,
        )

        atlas_bytes = atlas_cache[faction]
        bbmodel = json.loads(bb_path.read_text(encoding="utf-8"))
        apply_rig_exact_bounds_to_bbmodel(bbmodel, rig)
        b64 = base64.b64encode(atlas_bytes).decode("ascii")
        if bbmodel.get("textures"):
            bbmodel["textures"][0]["source"] = f"data:image/png;base64,{b64}"
            bbmodel["textures"][0]["name"] = name
        bb_path.write_text(json.dumps(bbmodel, indent=2) + "\n", encoding="utf-8")

        if not is_siege:
            item_model = export_item_model_from_bbmodel(bbmodel, f"myriad:item/minion_{faction}")
            (ASSETS / "models/item" / f"{name}.json").write_text(json.dumps(item_model, indent=2) + "\n", encoding="utf-8")
            (ASSETS / "items" / f"{name}.json").write_text(
                json.dumps({"model": {"type": "minecraft:model", "model": f"myriad:item/{name}"}}, indent=2) + "\n",
                encoding="utf-8",
            )
        print(f"Built {name}: {len(bbmodel['elements'])} elements -> {tex_path.relative_to(ROOT)}")

    (JAVA_CLIENT / "MinionModel.java").write_text(
        generate_minion_model_java([melee_rig, ranged_rig, magic_rig]),
        encoding="utf-8",
    )
    (JAVA_CLIENT / "SiegeMinionModel.java").write_text(
        generate_siege_model_java(siege_rig),
        encoding="utf-8",
    )
    print("Updated MinionModel.java and SiegeMinionModel.java (2x density)")

    sys.path.insert(0, str(ROOT / "tools/assets/models"))
    import render_bbmodel

    # Render high-res sheets with unified scale on Mage+Siege so real 1.5x2.0 vs 0.85x1.55 size shines!
    cw, ch = 420, 560
    sheet_basic = Image.new("RGBA", (cw * 4, ch), (17, 25, 35, 255))
    for idx, name in enumerate(["minion_melee_blue", "minion_ranged_blue", "minion_melee_red", "minion_ranged_red"]):
        im = render_bbmodel.render(ART_MINIONS / f"{name}.bbmodel", view="isometric", size=(cw, ch), background="#111923")
        sheet_basic.paste(im, (idx * cw, 0))
    sheet_basic.save(PREVIEW_DIR / "minions_basic_preview.png")
    sheet_basic.save(ART_MINIONS / "preview.png")

    sheet_adv = Image.new("RGBA", (cw * 4, ch), (17, 25, 35, 255))
    for idx, name in enumerate(["minion_magic_blue", "siege_minion_blue", "minion_magic_red", "siege_minion_red"]):
        im = render_bbmodel.render(ART_MINIONS / f"{name}.bbmodel", view="isometric", size=(cw, ch), background="#111923")
        sheet_adv.paste(im, (idx * cw, 0))
    sheet_adv.save(PREVIEW_DIR / "minions_advanced_preview.png")
    sheet_adv.save(ART_MINIONS / "siege_preview.png")
    print(f"Rendered 2x high-craft minion previews -> {PREVIEW_DIR.relative_to(ROOT)}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
