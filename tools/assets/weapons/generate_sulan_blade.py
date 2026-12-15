"""Generate Sulan's detachable Celadon Feather Blade (.spec.json, .bbmodel, atlas, item models & LODs)."""

from base64 import b64decode
from io import BytesIO
from itertools import count
import json
import math
from pathlib import Path
import sys
from uuid import NAMESPACE_URL, uuid5

from PIL import Image, ImageDraw

ROOT = Path(__file__).resolve().parents[3]
SOURCE = ROOT / "art_source/sulan-cloud"
ASSETS = ROOT / "src/main/resources/assets/myriad"
NAME = "sulan_celadon_blade"
ITEM_NAME = "fengren"

SPEC = SOURCE / f"{NAME}.spec.json"
MODEL = SOURCE / f"{NAME}.bbmodel"
ITEM = ASSETS / f"models/item/{ITEM_NAME}.json"
TEXTURE = ASSETS / f"textures/item/{ITEM_NAME}.png"

sys.path.insert(0, str(ROOT / ".agents/skills/minecraft-ai-generate-bbmodel/scripts"))
import generate_bbmodel as compiler

# Reference palette from spec #232:
# porcelain white #F1F5EA, pale jade #8BDAC5, glazed celadon #287C77,
# silver cutting edge #F6FFFC/#DCEEEB, deep teal wrap #1B3736, pale gold clasp #DFC484.
ATLAS_W = 128
ATLAS_H = 128

SWATCHES = {
    "porcelain": (0, 0, 16, 16, "#F1F5EA"),
    "porcelain_shade": (16, 0, 16, 16, "#DCE6DC"),
    "jade": (32, 0, 16, 16, "#8BDAC5"),
    "jade_bright": (48, 0, 16, 16, "#B9EFE0"),
    "celadon": (64, 0, 16, 16, "#287C77"),
    "celadon_deep": (80, 0, 16, 16, "#1E5B59"),
    "silver_edge": (96, 0, 16, 16, "#F6FFFC"),
    "silver_bevel": (112, 0, 16, 16, "#CFEAE4"),
    "wrap_dark": (0, 16, 16, 32, "#1B3736"),
    "gold_light": (16, 16, 16, 16, "#E6CD8C"),
    "gold_mid": (32, 16, 16, 16, "#C7A45E"),
    "gold_dark": (48, 16, 16, 16, "#8E703A"),
    "jade_bead": (64, 16, 16, 16, "#78D6BD"),
    "silk_light": (80, 16, 16, 32, "#A8E5D4"),
    "silk_mid": (96, 16, 16, 32, "#6AC4B0"),
    "wind_core": (112, 16, 16, 16, "#E6FFF8"),
    "blade_face": (0, 48, 32, 80, "#E7F2E9"),
    "feather_face": (32, 48, 32, 64, "#8BDAC5"),
    "guard_face": (64, 48, 32, 48, "#F1F5EA"),
}

DISPLAY = {
    "firstperson_righthand": {"rotation": [0, 70, 15], "translation": [0.0, -0.65, 0.75], "scale": [0.77, 0.77, 0.77]},
    "firstperson_lefthand": {"rotation": [0, -70, -15], "translation": [0.0, -0.65, 0.75], "scale": [0.77, 0.77, 0.77]},
    "thirdperson_righthand": {"rotation": [-8, 90, 0], "translation": [0.0, 0.0, 1.4], "scale": [0.94, 0.94, 0.94]},
    "thirdperson_lefthand": {"rotation": [-8, -90, 0], "translation": [0.0, 0.0, 1.4], "scale": [0.94, 0.94, 0.94]},
    "gui": {"rotation": [12, -16, -38], "translation": [-1.2, -1.0, 0.0], "scale": [0.56, 0.56, 0.56]},
    "ground": {"rotation": [0, 0, 88], "translation": [0.0, 2.0, 0.0], "scale": [0.45, 0.45, 0.45]},
    "fixed": {"rotation": [0, 180, -32], "translation": [0.0, -1.0, 0.0], "scale": [0.58, 0.58, 0.58]},
}


def hex_rgb(value: str) -> tuple[int, int, int, int]:
    h = value.lstrip("#")
    return (int(h[0:2], 16), int(h[2:4], 16), int(h[4:6], 16), 255)


def blend(c1, c2, t):
    return tuple(int(round(a + (b - a) * t)) for a, b in zip(c1, c2))


def paint_atlas() -> bytes:
    img = Image.new("RGBA", (ATLAS_W, ATLAS_H), (0, 0, 0, 0))
    px = img.load()
    draw = ImageDraw.Draw(img)

    for key, (x0, y0, w, h, color) in SWATCHES.items():
        base = hex_rgb(color)
        draw.rectangle([x0, y0, x0 + w - 1, y0 + h - 1], fill=base)

    # Braided deep-teal wrap pattern with subtle gold seam ticks.
    wx0, wy0, ww, wh, _ = SWATCHES["wrap_dark"]
    c_dark = hex_rgb("#162E2D")
    c_mid = hex_rgb("#214340")
    c_hi = hex_rgb("#2F5E59")
    c_gold = hex_rgb("#C7A45E")
    for y in range(wh):
        for x in range(ww):
            diag = (x + y) % 6
            diag2 = (x - y) % 6
            if diag == 0 or diag2 == 0:
                px[wx0 + x, wy0 + y] = c_dark
            elif diag == 2:
                px[wx0 + x, wy0 + y] = c_hi
            else:
                px[wx0 + x, wy0 + y] = c_mid
        if y % 8 == 3:
            px[wx0 + 7, wy0 + y] = c_gold
            px[wx0 + 8, wy0 + y] = c_gold

    # Celadon porcelain main blade face: glazed teal spine -> pale jade body -> porcelain white -> silver edge.
    bx0, by0, bw, bh, _ = SWATCHES["blade_face"]
    c_spine = hex_rgb("#287C77")
    c_jade = hex_rgb("#8BDAC5")
    c_porc = hex_rgb("#F1F5EA")
    c_edge = hex_rgb("#F8FFFD")
    c_vein = hex_rgb("#5EB8A7")
    for y in range(bh):
        v = y / max(1, bh - 1)
        for x in range(bw):
            u = x / max(1, bw - 1)
            if u < 0.22:
                col = blend(c_spine, c_jade, u / 0.22)
            elif u < 0.62:
                col = blend(c_jade, c_porc, (u - 0.22) / 0.40)
            elif u < 0.86:
                col = blend(c_porc, c_edge, (u - 0.62) / 0.24)
            else:
                col = c_edge
            # Subtle celadon crackle / flute sheen along blade length
            if ((x * 3 + y) % 19 == 0) and 0.18 < u < 0.72:
                col = blend(col, c_vein, 0.25)
            if v < 0.18:
                col = blend(col, c_edge, (0.18 - v) * 2.2)
            px[bx0 + x, by0 + y] = col

    # Detachable feather plate face: porcelain white crest, pale jade core, glazed celadon keel, silver tip.
    fx0, fy0, fw, fh, _ = SWATCHES["feather_face"]
    for y in range(fh):
        v = y / max(1, fh - 1)
        for x in range(fw):
            u = x / max(1, fw - 1)
            if u < 0.25:
                col = blend(c_spine, c_jade, u / 0.25)
            elif u < 0.75:
                col = blend(c_jade, c_porc, (u - 0.25) / 0.50)
            else:
                col = blend(c_porc, c_edge, (u - 0.75) / 0.25)
            # Feather barb lines sloping upward toward the cutting tip
            if (y - int(x * 0.6)) % 7 == 0 and 0.15 < u < 0.88:
                col = blend(col, c_spine, 0.22)
            if v < 0.16:
                col = blend(col, c_edge, (0.16 - v) * 3.0)
            px[fx0 + x, fy0 + y] = col

    # Guard porcelain & gold filigree texture
    gx0, gy0, gw, gh, _ = SWATCHES["guard_face"]
    c_g_hi = hex_rgb("#E8D193")
    c_g_lo = hex_rgb("#A98747")
    for y in range(gh):
        for x in range(gw):
            u = x / max(1, gw - 1)
            v = y / max(1, gh - 1)
            col = blend(c_porc, c_jade, 0.35 * (1.0 - v))
            if x in (0, 1, gw - 2, gw - 1) or y in (0, 1, gh - 2, gh - 1):
                col = blend(c_g_lo, c_g_hi, 1.0 - u * 0.5)
            elif (x + y) % 9 == 0 and 0.2 < u < 0.8:
                col = blend(col, c_g_hi, 0.45)
            px[gx0 + x, gy0 + y] = col

    # Silk ribbon gradient
    sx0, sy0, sw, sh, _ = SWATCHES["silk_light"]
    c_s_top = hex_rgb("#287C77")
    c_s_mid = hex_rgb("#8BDAC5")
    c_s_tip = hex_rgb("#F1F5EA")
    for y in range(sh):
        v = y / max(1, sh - 1)
        col = blend(c_s_top, c_s_mid, v * 2.0) if v < 0.5 else blend(c_s_mid, c_s_tip, (v - 0.5) * 2.0)
        for x in range(sw):
            px[sx0 + x, sy0 + y] = blend(col, c_g_hi, 0.35) if x in (0, sw - 1) else col

    # Gold highlight stripe
    glx, gly, glw, glh, _ = SWATCHES["gold_light"]
    for y in range(glh):
        for x in range(glw):
            t = abs(x - glw * 0.4) / glw
            px[glx + x, gly + y] = blend(hex_rgb("#F3E1AA"), hex_rgb("#C9A862"), min(1.0, t * 1.4))

    # Jade bead sheen
    jbx, jby, jbw, jbh, _ = SWATCHES["jade_bead"]
    for y in range(jbh):
        for x in range(jbw):
            d = math.hypot((x - 5.5) / 7.5, (y - 5.5) / 7.5)
            px[jbx + x, jby + y] = blend(hex_rgb("#E8FFF7"), hex_rgb("#287C77"), min(1.0, d))

    buf = BytesIO()
    img.save(buf, format="PNG")
    return buf.getvalue()


def uv_for(swatch: str, inset: float = 1.0) -> list[float]:
    x0, y0, w, h, _ = SWATCHES[swatch]
    return [x0 + inset, y0 + inset, x0 + w - inset, y0 + h - inset]


def build_spec() -> dict:
    regions = [
        {"id": k, "rect": [x0, y0, w, h], "fill": color}
        for k, (x0, y0, w, h, color) in SWATCHES.items()
    ]
    parts = []

    def add_box(
        part_id: str,
        x0: float,
        y0: float,
        z0: float,
        w: float,
        h: float,
        d: float,
        face_swatch: str,
        edge_swatch: str | None = None,
        parent: str | None = None,
        rot: list[float] | None = None,
        pivot: list[float] | None = None,
    ):
        side = edge_swatch or face_swatch
        f_uv = uv_for(face_swatch, 1.0)
        s_uv = uv_for(side, 1.0)
        entry = {
            "id": part_id,
            "pos": [x0, y0, z0],
            "size": [w, h, d],
            "uv_mode": "per_face",
            "faces": {
                "north": {"region": face_swatch, "uv": f_uv},
                "south": {"region": face_swatch, "uv": f_uv},
                "east": {"region": side, "uv": s_uv},
                "west": {"region": side, "uv": s_uv},
                "up": {"region": side, "uv": s_uv},
                "down": {"region": side, "uv": s_uv},
            },
        }
        if parent:
            entry["parent"] = parent
        if rot:
            entry["rot"] = rot
            entry["pivot"] = pivot or [x0 + w / 2, y0 + h / 2, z0 + d / 2]
        parts.append(entry)

    # =========================================================================
    # 1. Grip & Pommel (centered strictly around Minecraft held origin (8, 8, 8))
    #    Every adjacent cuboid butts flush without coplanar overlap (0 Z-fighting!).
    # =========================================================================
    add_box("wrapped_grip", 7.375, 4.75, 7.375, 1.25, 5.0, 1.25, "wrap_dark", "wrap_dark")
    add_box("grip_gold_band_low", 7.25, 5.125, 7.25, 1.5, 0.375, 1.5, "gold_mid", "gold_light", parent="wrapped_grip")
    add_box("grip_gold_band_high", 7.25, 9.125, 7.25, 1.5, 0.5, 1.5, "gold_light", "gold_mid", parent="wrapped_grip")

    # Pommel cap + gold ring + celadon jade bead (matches reference bottom-left)
    add_box("pommel_cap", 7.25, 4.125, 7.25, 1.5, 0.625, 1.5, "gold_mid", "gold_dark", parent="wrapped_grip")
    add_box("pommel_neck", 7.5, 3.625, 7.5, 1.0, 0.5, 1.0, "celadon_deep", "celadon", parent="pommel_cap")
    add_box("pommel_ring_top", 7.375, 3.25, 7.75, 1.25, 0.375, 0.5, "gold_light", "gold_mid", parent="pommel_neck")
    add_box("pommel_ring_left", 7.125, 2.5, 7.75, 0.375, 0.75, 0.5, "gold_mid", "gold_light", parent="pommel_ring_top")
    add_box("pommel_ring_right", 8.5, 2.5, 7.75, 0.375, 0.75, 0.5, "gold_mid", "gold_light", parent="pommel_ring_top")
    add_box("pommel_ring_bot", 7.375, 2.125, 7.75, 1.25, 0.375, 0.5, "gold_light", "gold_mid", parent="pommel_ring_top")
    add_box("pommel_jade_bead", 7.5, 1.125, 7.5, 1.0, 1.0, 1.0, "jade_bead", "jade_bright", parent="pommel_ring_bot")

    # Static twin silk ribbons (present in inventory/GUI fengren.json; replaced by dynamic ribbons when held)
    add_box("ribbon_a_upper", 7.5, -1.625, 7.875, 0.625, 2.75, 0.25, "silk_light", "silk_mid",
            parent="pommel_jade_bead", rot=[0, 0, -22.5], pivot=[7.75, 1.125, 8.0])
    add_box("ribbon_a_lower", 6.5, -4.125, 7.875, 0.5, 2.5, 0.25, "silk_light", "porcelain",
            parent="ribbon_a_upper", rot=[0, 0, -22.5], pivot=[6.75, -1.625, 8.0])
    add_box("ribbon_b_upper", 8.0, -1.125, 7.625, 0.5, 2.25, 0.25, "silk_mid", "silk_light",
            parent="pommel_jade_bead", rot=[0, 0, 22.5], pivot=[8.25, 1.125, 7.75])
    add_box("ribbon_b_lower", 8.75, -3.125, 7.625, 0.375, 2.0, 0.25, "silk_light", "porcelain",
            parent="ribbon_b_upper", rot=[0, 0, 22.5], pivot=[8.875, -1.125, 7.75])

    # =========================================================================
    # 2. Porcelain Feather Crossguard & Gold Clasp (prominent in FP low reverse grip)
    # =========================================================================
    add_box("guard_core", 7.0, 9.75, 7.25, 2.25, 1.375, 1.5, "guard_face", "gold_light", parent="wrapped_grip")
    add_box("guard_gold_clasp", 7.25, 10.125, 7.125, 1.75, 0.875, 1.75, "gold_light", "gold_mid", parent="guard_core")
    add_box("guard_jade_gem", 7.75, 10.25, 7.0, 0.75, 0.625, 2.0, "jade_bright", "celadon", parent="guard_gold_clasp")
    # Swept porcelain feather wings flaring from guard (facing camera on both Z sides)
    add_box("guard_wing_front_1", 9.0, 10.25, 7.5, 1.625, 0.875, 1.0, "porcelain", "gold_light",
            parent="guard_core", rot=[0, 0, 22.5], pivot=[9.0, 10.5, 8.0])
    add_box("guard_wing_front_2", 9.75, 11.25, 7.625, 1.25, 0.625, 0.75, "jade_bright", "porcelain",
            parent="guard_wing_front_1", rot=[0, 0, 22.5], pivot=[9.75, 11.25, 8.0])
    add_box("guard_wing_back_1", 5.5, 10.25, 7.5, 1.5, 0.875, 1.0, "porcelain", "gold_light",
            parent="guard_core", rot=[0, 0, -22.5], pivot=[7.0, 10.5, 8.0])
    add_box("guard_wing_back_2", 5.0, 11.25, 7.625, 1.375, 0.625, 0.75, "jade", "porcelain",
            parent="guard_wing_back_1", rot=[0, 0, -45], pivot=[6.0, 11.25, 8.0])
    # Sculpted side cheek feathers (offset cleanly in Z so zero coplanar overlap with guard_core)
    add_box("guard_cheek_n", 7.375, 11.125, 7.125, 1.625, 1.0, 0.375, "porcelain", "gold_light", parent="guard_core")
    add_box("guard_cheek_s", 7.375, 11.125, 8.5, 1.625, 1.0, 0.375, "porcelain", "gold_light", parent="guard_core")

    # =========================================================================
    # 3. Main Asymmetric Blade with Diamond-Leaf Hollow Spine Cutout (preserved in ALL LODs!)
    #    Every vertical tier butts end-to-end (no shared-Z overlap!).
    # =========================================================================
    # Root collar bridging guard into the split hollow spine (y=11.125..13.0)
    add_box("blade_root", 7.375, 11.125, 7.5, 2.0, 1.875, 1.0, "blade_face", "celadon", parent="guard_core")
    add_box("blade_root_edge", 9.375, 11.125, 7.75, 0.375, 1.875, 0.5, "silver_edge", "silver_bevel", parent="blade_root")

    # Tapered diamond lower-V entering the hollow cutout (y=13.0..15.0, 15.0..18.5, 18.5..22.0)
    add_box("blade_lead_entry", 8.5, 13.0, 7.625, 1.125, 2.0, 0.75, "blade_face", "silver_bevel", parent="blade_root")
    add_box("blade_lead_entry_edge", 9.625, 13.0, 7.875, 0.5, 2.0, 0.25, "silver_edge", "silver_edge", parent="blade_lead_entry")
    add_box("blade_lead_low", 9.0, 15.0, 7.625, 1.0, 3.5, 0.75, "blade_face", "silver_bevel", parent="blade_lead_entry")
    add_box("blade_lead_low_edge", 10.0, 15.0, 7.875, 0.5, 3.5, 0.25, "silver_edge", "silver_edge", parent="blade_lead_low")
    add_box("blade_lead_high", 9.125, 18.5, 7.625, 1.0, 3.5, 0.75, "blade_face", "silver_bevel", parent="blade_lead_low")
    add_box("blade_lead_high_edge", 10.125, 18.5, 7.875, 0.5, 3.5, 0.25, "silver_edge", "silver_edge", parent="blade_lead_high")

    # Rear celadon glazed spine rib curving out into a sleek diamond negative space (y=13.0..14.75, 14.75..18.25, 18.25..21.0, 21.0..22.0)
    add_box("blade_spine_entry", 6.875, 13.0, 7.625, 0.875, 1.75, 0.75, "celadon", "jade", parent="blade_root")
    add_box("blade_spine_low", 6.375, 14.75, 7.625, 0.875, 3.5, 0.75, "celadon", "jade", parent="blade_spine_entry")
    add_box("blade_spine_mid", 6.625, 18.25, 7.625, 0.875, 2.75, 0.75, "celadon", "porcelain_shade", parent="blade_spine_low")
    add_box("blade_spine_top", 7.125, 21.0, 7.625, 1.0, 1.0, 0.75, "jade", "porcelain", parent="blade_spine_mid")
    add_box("blade_spine_gold_pin", 6.25, 18.0, 7.5, 1.125, 0.5, 1.0, "gold_light", "gold_mid", parent="blade_spine_low")

    # Rejoined upper asymmetric leaf-blade & razor silver tip (y=22.0..24.125, 24.125..26.625, 26.625..28.875, 28.875..30.5, 30.5..31.875)
    add_box("blade_bridge", 7.375, 22.0, 7.625, 2.75, 2.125, 0.75, "blade_face", "porcelain", parent="blade_lead_high")
    add_box("blade_bridge_edge", 10.125, 22.0, 7.875, 0.5, 2.125, 0.25, "silver_edge", "silver_edge", parent="blade_bridge")
    add_box("blade_upper_1", 8.0, 24.125, 7.625, 2.25, 2.5, 0.75, "blade_face", "jade_bright", parent="blade_bridge")
    add_box("blade_upper_1_edge", 10.25, 24.125, 7.875, 0.5, 2.5, 0.25, "silver_edge", "silver_edge", parent="blade_upper_1")
    add_box("blade_upper_2", 8.625, 26.625, 7.75, 1.75, 2.25, 0.5, "porcelain", "silver_bevel", parent="blade_upper_1")
    add_box("blade_upper_2_edge", 10.375, 26.625, 7.875, 0.375, 2.25, 0.25, "silver_edge", "silver_edge", parent="blade_upper_2")
    add_box("blade_tip_base", 9.375, 28.875, 7.75, 1.25, 1.625, 0.5, "silver_bevel", "silver_edge", parent="blade_upper_2")
    add_box("blade_tip_point", 10.0, 30.5, 7.875, 0.625, 1.375, 0.25, "silver_edge", "silver_edge", parent="blade_tip_base")

    # =========================================================================
    # 4. Three Staggered Detachable Celadon Feather Plates (layered wing-tip profile, 0 coplanar overlap)
    #    - feather_0: long upper-spine feather (y=19.875..26.75)
    #    - feather_1: medium mid-spine feather (y=15.625..20.625)
    #    - feather_2: short lower-spine feather (y=12.25..16.0)
    # =========================================================================
    add_box("feather_0_body", 5.75, 19.875, 7.75, 0.75, 3.75, 0.5, "feather_face", "porcelain", parent="blade_spine_mid")
    add_box("feather_0_mid", 6.125, 23.625, 7.75, 0.75, 1.5, 0.5, "porcelain", "jade_bright", parent="feather_0_body")
    add_box("feather_0_tip", 6.5, 25.125, 7.875, 0.5, 1.625, 0.25, "silver_edge", "jade_bright", parent="feather_0_mid")
    add_box("feather_0_keel", 6.25, 20.25, 7.625, 0.375, 3.0, 0.75, "celadon", "gold_light", parent="feather_0_body")

    add_box("feather_1_body", 5.25, 15.625, 7.75, 0.875, 3.0, 0.5, "feather_face", "porcelain", parent="blade_spine_low")
    add_box("feather_1_tip", 5.625, 18.625, 7.875, 0.625, 2.0, 0.25, "silver_edge", "jade_bright", parent="feather_1_body")
    add_box("feather_1_keel", 5.875, 16.0, 7.625, 0.375, 2.375, 0.75, "celadon", "gold_light", parent="feather_1_body")

    add_box("feather_2_body", 5.5, 12.25, 7.75, 0.875, 2.125, 0.5, "feather_face", "porcelain", parent="blade_root")
    add_box("feather_2_tip", 5.75, 14.375, 7.875, 0.5, 1.625, 0.25, "silver_edge", "jade_bright", parent="feather_2_body")
    add_box("feather_2_keel", 6.125, 12.5, 7.625, 0.375, 1.625, 0.75, "gold_light", "celadon", parent="feather_2_body")

    return {
        "meta": {
            "name": NAME,
            "description": "Sulan's detachable Celadon Feather Blade (porcelain, pale jade, glazed celadon, silver edge, gold clasp)",
            "schema_version": 1,
        },
        "target": "item",
        "atlas": {"width": ATLAS_W, "height": ATLAS_H, "regions": regions},
        "parts": parts,
        "face_details": [],
    }


def export_item_model(model: dict, elements: list[dict], include_display: bool = True) -> dict:
    w, h = model["resolution"]["width"], model["resolution"]["height"]
    tex = f"myriad:item/{ITEM_NAME}"
    out = {
        "credit": f"MYRIAD Sulan Celadon Feather Blade / art_source/sulan-cloud/{NAME}.spec.json",
        "ambientocclusion": False,
        "gui_light": "front",
        "textures": {"0": tex, "particle": tex},
        "elements": [],
    }
    if include_display:
        out["display"] = DISPLAY
    for cube in elements:
        el = {k: cube[k] for k in ("name", "from", "to")}
        el["faces"] = {}
        for side, face in cube["faces"].items():
            l, t, r, b = face["uv"]
            el["faces"][side] = {
                "uv": [round(l * 16 / w, 4), round(t * 16 / h, 4), round(r * 16 / w, 4), round(b * 16 / h, 4)],
                "texture": "#0",
            }
        rots = [(axis, angle) for axis, angle in zip("xyz", cube["rotation"]) if angle]
        if rots:
            if len(rots) != 1 or rots[0][1] not in (-45, -22.5, 22.5, 45):
                raise ValueError(f"Unsupported Java item rotation on {cube['name']}: {rots}")
            axis, angle = rots[0]
            el["rotation"] = {"origin": cube["origin"], "axis": axis, "angle": angle, "rescale": False}
        out["elements"].append(el)
    return out


def validate_texture_coverage(model: dict, texture_bytes: bytes):
    internal = model["textures"][0]
    if not internal["internal"] or b64decode(internal["source"].split(",", 1)[1]) != texture_bytes:
        raise ValueError("Embedded bbmodel texture must match exported PNG")
    with Image.open(BytesIO(texture_bytes)) as img:
        alpha = img.getchannel("A")
        for cube in model["elements"]:
            if not all(-16 <= a < b <= 32 for a, b in zip(cube["from"], cube["to"])):
                raise ValueError(f"Bounds out of [-16, 32] on {cube['name']}: {cube['from']}..{cube['to']}")
            for side, face in cube["faces"].items():
                if alpha.crop(face["uv"]).getextrema() != (255, 255):
                    raise ValueError(f"Transparent UV pixel on {cube['name']}.{side}")


def write_item_variant(variant_name: str, model_json: dict):
    (ASSETS / "models/item" / f"{variant_name}.json").write_text(
        json.dumps(model_json, indent=2) + "\n", encoding="utf-8", newline="\n"
    )
    definition = {"model": {"type": "minecraft:model", "model": f"myriad:item/{variant_name}"}}
    (ASSETS / "items" / f"{variant_name}.json").write_text(
        json.dumps(definition, indent=2) + "\n", encoding="utf-8", newline="\n"
    )


def main():
    SOURCE.mkdir(parents=True, exist_ok=True)
    spec = build_spec()
    serial = count()
    compiler._snap = lambda value: round(value * 8) / 8
    compiler._uuid = lambda: str(uuid5(NAMESPACE_URL, f"myriad:{NAME}/{next(serial)}"))
    compiler.validate_schema(spec)
    findings = compiler.validate_geometry(spec)
    width, height = compiler.resolve_atlas_size(spec)
    tex_bytes = paint_atlas()
    model = compiler.build_bbmodel(spec, width, height, tex_bytes, f"{ITEM_NAME}.png")
    findings += compiler.validate_bbmodel(model, spec)
    if findings:
        raise ValueError(findings)
    model["meta"].update(model_format="java_block", format_version="4.10")
    model["display"] = DISPLAY
    model["textures"][0].update(name=f"{ITEM_NAME}.png", folder="item", namespace="myriad")
    validate_texture_coverage(model, tex_bytes)

    SPEC.write_text(json.dumps(spec, indent=2) + "\n", encoding="utf-8", newline="\n")
    MODEL.write_text(json.dumps(model, indent=2) + "\n", encoding="utf-8", newline="\n")
    TEXTURE.write_bytes(tex_bytes)

    all_elems = model["elements"]
    # Complete default model (GUI / inventory / ground / fallback)
    ITEM.write_text(json.dumps(export_item_model(model, all_elems, True), indent=2) + "\n", encoding="utf-8", newline="\n")

    # Near-view split models:
    # 1. Core blade (without detachable feathers and without static ribbons)
    core_elems = [e for e in all_elems if not e["name"].startswith(("feather_", "ribbon_"))]
    write_item_variant(f"{ITEM_NAME}_core", export_item_model(model, core_elems, False))

    # 2. Individual detachable feathers, shifted to clean local pivots around (8, 8, 8)
    #    Wait: keeping their natural blade-relative coordinates in item space means
    #    zero offset at peel=0 (perfectly flush in blade!), and runtime translates/rotates
    #    around their known anchor points!
    for idx in range(3):
        f_elems = [e for e in all_elems if e["name"].startswith(f"feather_{idx}_")]
        write_item_variant(f"{ITEM_NAME}_feather_{idx}", export_item_model(model, f_elems, False))

    # 3. Medium-distance LOD (merged feathers + blade, strips fine cheek/pin/bead/ribbon micro-parts, keeps hollow spine!)
    mid_drop_prefixes = ("ribbon_", "guard_cheek_", "grip_gold_band_", "pommel_ring_", "blade_spine_gold_")
    mid_elems = [e for e in all_elems if not e["name"].startswith(mid_drop_prefixes) and not e["name"].endswith("_keel")]
    write_item_variant(f"{ITEM_NAME}_mid", export_item_model(model, mid_elems, False))

    # 4. Far-distance LOD (minimal silhouette, STILL preserves hollow spine negative space!)
    far_keep = {
        "wrapped_grip", "guard_core", "blade_root",
        "blade_lead_entry", "blade_lead_low", "blade_lead_high",
        "blade_spine_entry", "blade_spine_low", "blade_spine_mid", "blade_spine_top",
        "blade_bridge", "blade_upper_1", "blade_upper_2", "blade_tip_base", "blade_tip_point",
        "feather_0_body", "feather_1_body",
    }
    far_elems = [e for e in all_elems if e["name"] in far_keep]
    write_item_variant(f"{ITEM_NAME}_far", export_item_model(model, far_elems, False))

    print(
        f"{NAME}: full={len(all_elems)}, core={len(core_elems)}, "
        f"mid={len(mid_elems)}, far={len(far_elems)} cuboids; grip centered at (8,8,8), hollow spine preserved"
    )


if __name__ == "__main__":
    main()
