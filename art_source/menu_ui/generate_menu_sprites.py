"""Rebuild MYRIAD's shared 9-slice menu panels, ornate crests, winged buttons, cards, toggles & sliders
as rich 2:1 pixel art (Xuan-stone basalt + oxidized antique bronze + gilded cloud-fret filigree + emerald jade).

Minecraft 26.3 GuiSpriteScaling.NineSlice natively maps a 2x PNG onto logical (width, height)
GUI dimensions (e.g. 96x96 PNG with mcmeta width=48, height=48, border=14 -> exact 2:1 density).
"""
import json
from pathlib import Path
from PIL import Image

ROOT = Path(__file__).resolve().parents[2]
SPRITES = ROOT / "src/main/resources/assets/myriad/textures/gui/sprites"

TRANSPARENT = (0, 0, 0, 0)
INK = (8, 13, 17, 255)             # #080D11 crisp outer ink contour
INK_SOFT = (11, 18, 23, 248)       # #0B1217 inner recessed groove

# Basalt / Xuan-stone plate tones
BSL_TOP = (24, 38, 44, 246)
BSL_MID = (20, 32, 38, 244)
BSL_BOT = (15, 24, 29, 248)
BSL_GRAIN_HI = (30, 46, 53, 244)
BSL_GRAIN_LO = (13, 21, 26, 248)
BSL_EDGE_HI = (92, 124, 118, 255)
BSL_EDGE_MID = (54, 76, 78, 255)
BSL_EDGE_LO = (27, 40, 44, 255)

# Oxidized Antique Bronze ramp
BRZ_SHADOW = (48, 36, 24, 255)
BRZ_DARK = (86, 65, 42, 255)
BRZ_MID = (150, 118, 76, 255)
BRZ_WARM = (206, 168, 108, 255)
BRZ_HI = (246, 222, 166, 255)
BRZ_SPEC = (255, 246, 214, 255)

# Gilded Gold ramp (draft & primary CTA ornaments)
GLD_DARK = (116, 76, 24, 255)
GLD_MID = (198, 148, 54, 255)
GLD_HI = (248, 216, 124, 255)
GLD_SPEC = (255, 249, 210, 255)

# Emerald / Ivory Jade ramp
JADE_DEEP = (20, 56, 52, 255)
JADE_DARK = (38, 104, 90, 255)
JADE_MID = (86, 178, 152, 255)
JADE_HI = (168, 236, 212, 255)
JADE_SPEC = (234, 255, 246, 255)

# Guardian Cyan-Crystal ramp
GRD_DARK = (24, 82, 102, 255)
GRD_MID = (58, 166, 190, 255)
GRD_HI = (146, 234, 246, 255)
GRD_SPEC = (228, 253, 255, 255)

# Destruction Crimson-Forge ramp
DST_DARK = (102, 24, 34, 255)
DST_MID = (196, 58, 70, 255)
DST_HI = (246, 126, 118, 255)
DST_SPEC = (255, 226, 200, 255)


def put(px, w, h, x, y, c):
    if 0 <= x < w and 0 <= y < h:
        px[x, y] = c


def lerp_rgba(a, b, t):
    return tuple(int(round(a[i] + (b[i] - a[i]) * t)) for i in range(4))


def draw_diamond_gem(px, w, h, cx, cy, r, c_dark, c_mid, c_hi, c_spec):
    """Draw a crisp faceted diamond cabochon gem centered at (cx, cy) with radius r."""
    for dy in range(-r - 1, r + 2):
        for dx in range(-r - 1, r + 2):
            d = abs(dx) + abs(dy)
            if d == r + 1:
                put(px, w, h, cx + dx, cy + dy, INK)
            elif d == r:
                put(px, w, h, cx + dx, cy + dy, c_hi if (dx + dy) < 0 else c_dark)
            elif d < r:
                if dx <= 0 and dy <= 0 and d <= max(1, r - 1):
                    put(px, w, h, cx + dx, cy + dy, c_spec if (dx == 0 and dy == -max(0, r - 2)) or d == 0 else c_hi)
                elif dx + dy <= 0:
                    put(px, w, h, cx + dx, cy + dy, c_hi)
                else:
                    put(px, w, h, cx + dx, cy + dy, c_mid)


def draw_rivet(px, w, h, cx, cy, hi, mid, dark):
    put(px, w, h, cx, cy - 1, dark)
    put(px, w, h, cx, cy + 1, dark)
    put(px, w, h, cx - 1, cy, dark)
    put(px, w, h, cx + 1, cy, dark)
    put(px, w, h, cx, cy, hi)
    put(px, w, h, cx + 1, cy + 1, mid)


def save_nine_slice(rel_path, img, logical_w, logical_h, border):
    png_path = SPRITES / f"{rel_path}.png"
    meta_path = SPRITES / f"{rel_path}.png.mcmeta"
    png_path.parent.mkdir(parents=True, exist_ok=True)
    img.save(png_path, optimize=True)
    meta = {
        "texture": {"blur": False},
        "gui": {
            "scaling": {
                "type": "nine_slice",
                "width": logical_w,
                "height": logical_h,
                "border": border,
                "stretch_inner": True,
            }
        },
    }
    meta_path.write_text(json.dumps(meta, indent=2) + "\n", encoding="utf-8")


def save_sprite(rel_path, img):
    png_path = SPRITES / f"{rel_path}.png"
    meta_path = SPRITES / f"{rel_path}.png.mcmeta"
    png_path.parent.mkdir(parents=True, exist_ok=True)
    img.save(png_path, optimize=True)
    meta = {"texture": {"blur": False}}
    meta_path.write_text(json.dumps(meta, indent=2) + "\n", encoding="utf-8")


def make_panel(draft=False):
    """96x96 (logical 48x48, border=14 -> 28 src px fixed ornate corners!) sculpted MYRIAD dialog panel."""
    w, h = 96, 96
    img = Image.new("RGBA", (w, h), TRANSPARENT)
    px = img.load()

    if draft:
        c_spec, c_hi, c_warm, c_mid, c_dark = GLD_SPEC, GLD_HI, GLD_HI, GLD_MID, GLD_DARK
        gem_d, gem_m, gem_h, gem_s = GLD_DARK, GLD_MID, GLD_HI, GLD_SPEC
        plate_top = (20, 26, 36, 246)
        plate_mid = (16, 22, 31, 244)
        plate_bot = (12, 17, 25, 248)
        rail_inlay = (232, 198, 114, 235)
    else:
        c_spec, c_hi, c_warm, c_mid, c_dark = BRZ_SPEC, BRZ_HI, BRZ_WARM, BRZ_MID, BRZ_DARK
        gem_d, gem_m, gem_h, gem_s = JADE_DARK, JADE_MID, JADE_HI, JADE_SPEC
        plate_top, plate_mid, plate_bot = BSL_TOP, BSL_MID, BSL_BOT
        rail_inlay = (110, 176, 154, 215)

    def inside(x, y, inset=0, cut=5):
        lx, rx = x - inset, (w - 1 - inset) - x
        ty, by = y - inset, (h - 1 - inset) - y
        if lx < 0 or rx < 0 or ty < 0 or by < 0:
            return False
        return lx + ty >= cut and rx + ty >= cut and lx + by >= cut and rx + by >= cut

    for y in range(h):
        for x in range(w):
            if not inside(x, y, 0, 5):
                continue
            lx, rx = x, w - 1 - x
            ty, by = y, h - 1 - y
            d_edge = min(lx, rx, ty, by)
            d_diag = min(lx + ty, rx + ty, lx + by, rx + by)

            # Layer 0-1: crisp ink outer silhouette
            if d_edge <= 1 or d_diag <= 6:
                px[x, y] = INK
                continue

            # Layer 2-4: stepped sculpted antique bronze outer rim
            if d_edge == 2 or d_diag == 7:
                is_lit = (ty <= 2 or lx <= 2 or (lx + ty) <= 8)
                px[x, y] = c_hi if is_lit else c_dark
                continue
            if d_edge == 3 or d_diag == 8:
                is_lit = (ty <= 3 or lx <= 3)
                px[x, y] = c_warm if is_lit else c_mid
                continue
            if d_edge == 4 or d_diag == 9:
                px[x, y] = BRZ_SHADOW
                continue

            # Layer 5: recessed ink groove separating outer bronze & inner jade-gold wire
            if d_edge == 5 or d_diag == 10:
                px[x, y] = INK_SOFT
                continue

            # Layer 6: fine ornamental jade-bronze inner filigree rail
            if d_edge == 6 or d_diag == 11:
                if ty == 6 or lx == 6:
                    px[x, y] = c_warm if ((x + y) % 8 < 5) else rail_inlay
                else:
                    px[x, y] = c_dark if ((x + y) % 8 < 5) else JADE_DEEP
                continue

            # Layer 7: inner recessed drop shadow framing the Xuan-stone plate
            if d_edge == 7:
                px[x, y] = (10, 16, 20, 250) if (ty == 7 or lx == 7) else (34, 52, 56, 235)
                continue

            # Interior Xuan-stone plate with subtle carved diagonal grain + upper jade ambient sheen
            t = y / (h - 1)
            base = lerp_rgba(plate_top, plate_mid, min(1.0, t * 2.0)) if t < 0.5 else lerp_rgba(plate_mid, plate_bot, (t - 0.5) * 2.0)
            # Delicate carved diagonal basalt weave (low contrast so text stays razor sharp)
            diag_pattern = (x + y) % 12
            if diag_pattern == 0:
                base = (min(255, base[0] + 4), min(255, base[1] + 5), min(255, base[2] + 5), base[3])
            elif diag_pattern == 6:
                base = (max(0, base[0] - 3), max(0, base[1] - 3), max(0, base[2] - 3), base[3])
            # Gentle top inner reflection below the top rail
            if 8 <= ty <= 11:
                boost = (12 - ty) * 3
                base = (min(255, base[0] + boost), min(255, base[1] + boost + 2), min(255, base[2] + boost + 2), base[3])
            px[x, y] = base

    # Ornate 28x28 sculpted cloud-fret corner clasps (mirrored symmetrically on all 4 corners)
    for sx in (0, 1):
        for sy in (0, 1):
            def m(u, v):
                return (u if sx == 0 else w - 1 - u), (v if sy == 0 else h - 1 - v)

            lit_corner = (sx == 0 and sy == 0) or (sx == 1 and sy == 0)

            # Heavy stepped L-arm bronze corner plates (extends 24px along both edges)
            for u in range(2, 25):
                for v in range(2, 9):
                    if u + v < 7:
                        continue
                    cx, cy = m(u, v)
                    if v in (2, 8) or u == 24:
                        col = INK if (v == 8 or u == 24) else (c_spec if lit_corner and u < 12 else c_hi)
                    elif v == 3:
                        col = c_hi if lit_corner else c_warm
                    elif v in (4, 5):
                        col = c_warm if (u % 4 != 0) else c_mid
                    else:
                        col = c_dark
                    put(px, w, h, cx, cy, col)
                    # Transpose for vertical arm
                    vx, vy = m(v, u)
                    put(px, w, h, vx, vy, col)

            # Inner diagonal chamfered corner boss (where diamond jade cabochon sits)
            for u in range(6, 17):
                for v in range(6, 17):
                    if u + v <= 23:
                        cx, cy = m(u, v)
                        if u + v == 23:
                            put(px, w, h, cx, cy, INK)
                        elif u + v == 22:
                            put(px, w, h, cx, cy, c_dark)
                        elif u + v == 21:
                            put(px, w, h, cx, cy, c_warm if lit_corner else c_mid)
                        else:
                            put(px, w, h, cx, cy, c_mid if (u + v) > 17 else c_warm)

            # Cloud-scroll fretwork hooks (回纹卷角) curling softly inward along inner frame
            scroll_pts = [
                # Horizontal scroll hook
                (17, 9), (18, 9), (19, 9), (20, 9), (21, 9), (22, 9),
                (22, 10), (22, 11), (22, 12), (21, 12), (20, 12), (19, 12),
                (19, 11),
                # Vertical mirror scroll hook
                (9, 17), (9, 18), (9, 19), (9, 20), (9, 21), (9, 22),
                (10, 22), (11, 22), (12, 22), (12, 21), (12, 20), (12, 19),
                (11, 19),
            ]
            for (su, sv) in scroll_pts:
                cx, cy = m(su, sv)
                put(px, w, h, cx, cy, c_warm if (su + sv) % 2 == 0 else c_mid)
                # Subtle dark outline pixel beside the scroll for crispness
                ox, oy = m(su + 1, sv + 1)
                if px[ox, oy][0] < 45:
                    put(px, w, h, ox, oy, INK_SOFT)

            # Corner faceted diamond jade / gold cabochon gem at (11, 11)
            gx, gy = m(11, 11)
            draw_diamond_gem(px, w, h, gx, gy, 3, gem_d, gem_m, gem_h, gem_s)

            # Decorative bronze rivets flanking the L-arms
            rx1, ry1 = m(20, 5)
            rx2, ry2 = m(5, 20)
            draw_rivet(px, w, h, rx1, ry1, c_spec, c_warm, BRZ_SHADOW)
            draw_rivet(px, w, h, rx2, ry2, c_spec, c_warm, BRZ_SHADOW)

    return img


def make_panel_crest():
    """128x20 (logical 64x10) symmetrical gilded-jade top crown filigree crest."""
    w, h = 128, 20
    img = Image.new("RGBA", (w, h), TRANSPARENT)
    px = img.load()
    cx, cy = w // 2, 10

    # Horizontal tapering bronze-gold cloud wings (symmetrical around cx)
    for dx in range(0, 58):
        # Wing thickness tapers smoothly from center outward
        if dx < 14:
            half_h = 5
        elif dx < 28:
            half_h = 3
        elif dx < 44:
            half_h = 2
        else:
            half_h = 1
        # Gentle upward cloud-wave curve along the wing
        wave = -1 if 18 <= dx <= 28 else (1 if 34 <= dx <= 42 else 0)
        for sign in (-1, 1):
            x = cx + sign * dx
            for dy in range(-half_h - 1, half_h + 2):
                y = cy + dy + wave
                if abs(dy) == half_h + 1:
                    put(px, w, h, x, y, INK)
                elif dy == -half_h:
                    put(px, w, h, x, y, GLD_SPEC if dx < 22 else BRZ_HI)
                elif dy == half_h:
                    put(px, w, h, x, y, BRZ_DARK)
                else:
                    put(px, w, h, x, y, GLD_HI if dx < 16 else (BRZ_WARM if dy <= 0 else BRZ_MID))

    # Upward stepped cloud-curl peaks flanking the central medallion
    curl = [
        (16, -5), (17, -6), (18, -6), (19, -6), (20, -5), (20, -4), (19, -4),
        (30, -4), (31, -5), (32, -5), (33, -4),
        (46, -2), (47, -3), (48, -2),
    ]
    for (dx, dy) in curl:
        for sign in (-1, 1):
            put(px, w, h, cx + sign * dx, cy + dy - 1, INK)
            put(px, w, h, cx + sign * dx, cy + dy, BRZ_HI if dy <= -5 else BRZ_WARM)

    # Central stepped octagonal bronze medallion frame
    for dy in range(-8, 9):
        for dx in range(-12, 13):
            dist = abs(dx) * 0.72 + abs(dy)
            if dist <= 8.6:
                if dist >= 7.6:
                    put(px, w, h, cx + dx, cy + dy, INK)
                elif dist >= 6.4:
                    put(px, w, h, cx + dx, cy + dy, GLD_SPEC if dy < 0 else BRZ_DARK)
                elif dist >= 5.2:
                    put(px, w, h, cx + dx, cy + dy, GLD_HI if dy <= 0 else GLD_MID)
                else:
                    put(px, w, h, cx + dx, cy + dy, INK_SOFT)

    # Central glowing faceted emerald-jade diamond core
    draw_diamond_gem(px, w, h, cx, cy, 4, JADE_DARK, JADE_MID, JADE_HI, JADE_SPEC)
    # Flanking mini jade gems on left & right wings
    draw_diamond_gem(px, w, h, cx - 23, cy - 1, 2, JADE_DARK, JADE_MID, JADE_HI, JADE_SPEC)
    draw_diamond_gem(px, w, h, cx + 23, cy - 1, 2, JADE_DARK, JADE_MID, JADE_HI, JADE_SPEC)
    return img


def make_panel_finial():
    """96x12 (logical 48x6) symmetrical gilded bottom finial ornament."""
    w, h = 96, 12
    img = Image.new("RGBA", (w, h), TRANSPARENT)
    px = img.load()
    cx, cy = w // 2, 5

    for dx in range(0, 44):
        half_h = 3 if dx < 10 else (2 if dx < 24 else 1)
        for sign in (-1, 1):
            x = cx + sign * dx
            for dy in range(-half_h - 1, half_h + 2):
                y = cy + dy
                if abs(dy) == half_h + 1:
                    put(px, w, h, x, y, INK)
                elif dy == -half_h:
                    put(px, w, h, x, y, BRZ_HI if dx < 16 else BRZ_WARM)
                elif dy == half_h:
                    put(px, w, h, x, y, BRZ_DARK)
                else:
                    put(px, w, h, x, y, GLD_HI if dx < 10 else BRZ_MID)
    draw_diamond_gem(px, w, h, cx, cy, 3, JADE_DARK, JADE_MID, JADE_HI, JADE_SPEC)
    return img


def make_divider_ornament():
    """128x12 (logical 64x6) ornate diamond-center divider medallion."""
    w, h = 128, 12
    img = Image.new("RGBA", (w, h), TRANSPARENT)
    px = img.load()
    cx, cy = w // 2, 5
    for dx in range(0, 62):
        alpha = max(30, int(230 * (1.0 - dx / 64.0)))
        col_hi = (BRZ_HI[0], BRZ_HI[1], BRZ_HI[2], alpha) if dx < 28 else (BRZ_WARM[0], BRZ_WARM[1], BRZ_WARM[2], alpha)
        col_sh = (8, 13, 17, min(200, alpha))
        for sign in (-1, 1):
            x = cx + sign * dx
            put(px, w, h, x, cy, col_hi)
            put(px, w, h, x, cy + 1, col_sh)
            if dx < 18 and dx % 4 == 0:
                put(px, w, h, x, cy - 1, (BRZ_WARM[0], BRZ_WARM[1], BRZ_WARM[2], alpha))
    # Winged brackets
    for sign in (-1, 1):
        for dy in (-2, -1, 0, 1, 2):
            put(px, w, h, cx + sign * 12, cy + dy, BRZ_WARM if abs(dy) <= 1 else BRZ_DARK)
            put(px, w, h, cx + sign * 13, cy + dy, INK_SOFT)
    draw_diamond_gem(px, w, h, cx, cy, 3, JADE_DARK, JADE_MID, JADE_HI, JADE_SPEC)
    return img


def make_subpanel(hover=False):
    """64x64 (logical 32x32, border=6 -> 12 src px corners) recessed Xuan-stone inner card/row."""
    w, h = 64, 64
    img = Image.new("RGBA", (w, h), TRANSPARENT)
    px = img.load()

    bg_top = (22, 42, 49, 232) if hover else (14, 24, 30, 224)
    bg_bot = (17, 32, 38, 236) if hover else (11, 19, 24, 232)
    rim_hi = (232, 200, 132, 240) if hover else (92, 118, 114, 195)
    rim_lo = (146, 114, 68, 230) if hover else (40, 56, 60, 210)
    corner_hi = GLD_SPEC if hover else BRZ_WARM
    corner_mid = GLD_MID if hover else BRZ_DARK
    gem = JADE_SPEC if hover else JADE_MID

    for y in range(h):
        for x in range(w):
            lx, rx, ty, by = x, w - 1 - x, y, h - 1 - y
            if min(lx + ty, rx + ty, lx + by, rx + by) < 3:
                continue
            d_edge = min(lx, rx, ty, by)
            d_diag = min(lx + ty, rx + ty, lx + by, rx + by)
            if d_edge == 0 or d_diag == 3:
                px[x, y] = INK
            elif d_edge == 1 or d_diag == 4:
                px[x, y] = rim_hi if (ty <= 1 or lx <= 1) else rim_lo
            elif d_edge == 2:
                px[x, y] = (10, 16, 20, 235) if (ty == 2 or lx == 2) else bg_bot
            else:
                t = y / (h - 1)
                col = lerp_rgba(bg_top, bg_bot, t)
                if hover and 3 <= ty <= 6:
                    col = (min(255, col[0] + 10), min(255, col[1] + 16), min(255, col[2] + 14), col[3])
                px[x, y] = col

    # Delicate 4-corner bronze filigree L-tacks + micro jade gem
    for sx in (0, 1):
        for sy in (0, 1):
            def m(u, v):
                return (u if sx == 0 else w - 1 - u), (v if sy == 0 else h - 1 - v)
            for k in range(2, 9):
                put(px, w, h, *m(k, 1), corner_hi if k < 6 else corner_mid)
                put(px, w, h, *m(1, k), corner_hi if k < 6 else corner_mid)
            put(px, w, h, *m(3, 3), gem)
            put(px, w, h, *m(4, 3), corner_mid)
            put(px, w, h, *m(3, 4), corner_mid)

    return img


def make_button(style="normal"):
    """96x44 (logical 48x22, border=8 -> 16 src px sculpted winged end-caps!) MYRIAD button."""
    w, h = 96, 44
    img = Image.new("RGBA", (w, h), TRANSPARENT)
    px = img.load()

    if style == "primary":
        rim_hi, rim_mid, rim_dark = GLD_SPEC, GLD_HI, GLD_DARK
        filigree = GLD_HI
        top_c, mid_c, bot_c = (44, 120, 102, 250), (30, 88, 76, 250), (20, 62, 56, 252)
        gem_d, gem_m, gem_h, gem_s = JADE_DARK, JADE_MID, JADE_HI, JADE_SPEC
    elif style == "primary_hover":
        rim_hi, rim_mid, rim_dark = GLD_SPEC, GLD_SPEC, GLD_MID
        filigree = GLD_SPEC
        top_c, mid_c, bot_c = (64, 152, 128, 255), (42, 114, 96, 255), (28, 80, 70, 255)
        gem_d, gem_m, gem_h, gem_s = GLD_MID, GLD_HI, GLD_SPEC, GLD_SPEC
    elif style == "hover":
        rim_hi, rim_mid, rim_dark = GLD_SPEC, BRZ_HI, BRZ_DARK
        filigree = JADE_HI
        top_c, mid_c, bot_c = (42, 74, 80, 252), (32, 58, 64, 252), (24, 42, 48, 254)
        gem_d, gem_m, gem_h, gem_s = JADE_DARK, JADE_MID, JADE_HI, JADE_SPEC
    elif style == "disabled":
        rim_hi, rim_mid, rim_dark = (84, 92, 96, 225), (60, 68, 72, 225), (36, 42, 46, 230)
        filigree = (66, 74, 78, 210)
        top_c, mid_c, bot_c = (32, 38, 42, 215), (26, 32, 36, 215), (21, 26, 30, 220)
        gem_d, gem_m, gem_h, gem_s = (44, 50, 54, 220), (62, 70, 74, 220), (80, 88, 92, 220), (96, 104, 108, 220)
    else:
        rim_hi, rim_mid, rim_dark = BRZ_HI, BRZ_WARM, BRZ_DARK
        filigree = BRZ_MID
        top_c, mid_c, bot_c = (34, 54, 60, 246), (25, 42, 48, 246), (19, 31, 37, 248)
        gem_d, gem_m, gem_h, gem_s = BRZ_DARK, BRZ_MID, BRZ_WARM, BRZ_HI

    for y in range(h):
        for x in range(w):
            lx, rx, ty, by = x, w - 1 - x, y, h - 1 - y
            d_edge = min(lx, rx, ty, by)
            d_diag = min(lx + ty, rx + ty, lx + by, rx + by)
            if d_diag < 4:
                continue
            if d_edge == 0 or d_diag == 4:
                px[x, y] = INK
            elif d_edge == 1 or d_diag == 5:
                px[x, y] = rim_hi if (ty <= 1 or lx <= 1) else rim_dark
            elif d_edge == 2 or d_diag == 6:
                px[x, y] = rim_mid if (ty <= 2 or lx <= 2) else rim_dark
            elif d_edge == 3 or d_diag == 7:
                px[x, y] = INK_SOFT
            elif d_edge == 4:
                # Inner hairline filigree rim
                px[x, y] = filigree if (ty == 4 or lx == 4 or rx == 4) else rim_dark
            else:
                t = (y - 5) / max(1, h - 11)
                col = lerp_rgba(top_c, mid_c, t * 2.0) if t < 0.5 else lerp_rgba(mid_c, bot_c, (t - 0.5) * 2.0)
                if 5 <= ty <= 7:
                    col = (min(255, col[0] + 10), min(255, col[1] + 14), min(255, col[2] + 12), col[3])
                px[x, y] = col

    # Sculpted winged bronze end-caps with faceted diamond rivets inside left & right 16px caps
    cy = h // 2
    for side_x in (8, w - 9):
        # Vertical bracket bars flanking the side diamond
        for dy in (-8, -7, -6, 6, 7, 8):
            put(px, w, h, side_x, cy + dy, rim_mid if abs(dy) <= 7 else rim_dark)
        draw_diamond_gem(px, w, h, side_x, cy, 2, gem_d, gem_m, gem_h, gem_s)

    # Extra corner gold claws on primary / hover buttons
    if style in ("primary", "primary_hover", "hover"):
        for sx in (0, 1):
            for sy in (0, 1):
                for k in range(3, 13):
                    ux = k if sx == 0 else w - 1 - k
                    uy = (2 if sy == 0 else h - 3)
                    put(px, w, h, ux, uy, rim_hi if k < 8 else rim_mid)

    return img


def make_frame(theme="draft"):
    """64x64 (logical 32x32, border=8 -> 16 src px corners) hollow ornate frame."""
    w, h = 64, 64
    img = Image.new("RGBA", (w, h), TRANSPARENT)
    px = img.load()

    if theme == "guardian":
        hi, mid, dark, spec = GRD_HI, GRD_MID, GRD_DARK, GRD_SPEC
        gem_d, gem_m, gem_h, gem_s = GRD_DARK, GRD_MID, GRD_HI, GRD_SPEC
    elif theme == "destruction":
        hi, mid, dark, spec = DST_HI, DST_MID, DST_DARK, DST_SPEC
        gem_d, gem_m, gem_h, gem_s = DST_DARK, DST_MID, DST_HI, DST_SPEC
    else:
        hi, mid, dark, spec = BRZ_HI, BRZ_WARM, BRZ_DARK, GLD_SPEC
        gem_d, gem_m, gem_h, gem_s = JADE_DARK, JADE_MID, JADE_HI, JADE_SPEC

    for y in range(h):
        for x in range(w):
            lx, rx, ty, by = x, w - 1 - x, y, h - 1 - y
            d_edge = min(lx, rx, ty, by)
            d_diag = min(lx + ty, rx + ty, lx + by, rx + by)
            if d_diag < 4:
                continue
            if d_edge >= 7 and d_diag >= 14:
                continue  # hollow center
            if d_edge == 0 or d_diag == 4 or d_edge == 6 or d_diag == 13:
                px[x, y] = INK
            elif d_edge == 1 or d_diag == 5:
                px[x, y] = spec if (ty <= 1 or lx <= 1) else dark
            elif d_edge in (2, 3):
                px[x, y] = hi if (ty <= 3 or lx <= 3) else mid
            elif d_edge == 4:
                px[x, y] = dark
            else:
                px[x, y] = mid

    # 4 corner clasps + faceted gems
    for sx in (0, 1):
        for sy in (0, 1):
            gx = 7 if sx == 0 else w - 8
            gy = 7 if sy == 0 else h - 8
            draw_diamond_gem(px, w, h, gx, gy, 3, gem_d, gem_m, gem_h, gem_s)

    return img


def make_toggle_track(state="on"):
    """52x26 (logical 26x13) recessed bronze-jade sliding switch groove."""
    w, h = 52, 26
    img = Image.new("RGBA", (w, h), TRANSPARENT)
    px = img.load()

    if state == "on":
        rim_hi, rim_dark = GLD_HI, BRZ_DARK
        slot_top, slot_bot = JADE_DARK, JADE_DEEP
        glow_line = JADE_HI
    elif state == "disabled":
        rim_hi, rim_dark = (74, 82, 86, 220), (36, 42, 46, 225)
        slot_top, slot_bot = (28, 34, 38, 215), (22, 28, 32, 220)
        glow_line = (58, 66, 70, 200)
    else:
        rim_hi, rim_dark = BRZ_WARM, BRZ_SHADOW
        slot_top, slot_bot = (18, 28, 34, 242), (12, 20, 25, 248)
        glow_line = (54, 72, 78, 220)

    for y in range(h):
        for x in range(w):
            lx, rx, ty, by = x, w - 1 - x, y, h - 1 - y
            d_edge = min(lx, rx, ty, by)
            d_diag = min(lx + ty, rx + ty, lx + by, rx + by)
            if d_diag < 4:
                continue
            if d_edge == 0 or d_diag == 4:
                px[x, y] = INK
            elif d_edge == 1 or d_diag == 5:
                px[x, y] = rim_hi if ty <= 1 else rim_dark
            elif d_edge == 2 or d_diag == 6:
                px[x, y] = BRZ_MID if state != "disabled" else rim_dark
            elif d_edge == 3 or d_diag == 7:
                px[x, y] = INK_SOFT
            else:
                t = (y - 4) / max(1, h - 9)
                col = lerp_rgba(slot_top, slot_bot, t)
                if y == h // 2:
                    col = lerp_rgba(col, glow_line, 0.35)
                px[x, y] = col

    # Subtle rune indicator pips inside left/right track ends
    cy = h // 2
    if state == "on":
        for dy in (-3, -2, -1, 0, 1, 2, 3):
            put(px, w, h, 12, cy + dy, JADE_HI if abs(dy) <= 1 else JADE_MID)
    elif state == "off":
        for dy in (-2, 2):
            for dx in (-2, 2):
                put(px, w, h, w - 13 + dx, cy + dy, (74, 96, 102, 200))
    return img


def make_toggle_knob(active=True, on=True):
    """24x24 (logical 12x12) sculpted gilded-bronze & faceted jade diamond toggle knob."""
    w, h = 24, 24
    img = Image.new("RGBA", (w, h), TRANSPARENT)
    px = img.load()
    if not active:
        hi, mid, dark = (104, 112, 118, 235), (72, 80, 84, 235), (42, 48, 52, 240)
        gd, gm, gh, gs = (46, 52, 56, 235), (68, 76, 80, 235), (90, 98, 104, 235), (112, 120, 124, 235)
    elif on:
        hi, mid, dark = GLD_SPEC, GLD_HI, BRZ_DARK
        gd, gm, gh, gs = JADE_DARK, JADE_MID, JADE_HI, JADE_SPEC
    else:
        hi, mid, dark = BRZ_HI, BRZ_WARM, BRZ_DARK
        gd, gm, gh, gs = (34, 48, 54, 255), (68, 92, 98, 255), (124, 152, 156, 255), (176, 204, 206, 255)

    for y in range(h):
        for x in range(w):
            lx, rx, ty, by = x, w - 1 - x, y, h - 1 - y
            d_edge = min(lx, rx, ty, by)
            d_diag = min(lx + ty, rx + ty, lx + by, rx + by)
            if d_diag < 4:
                continue
            if d_edge == 0 or d_diag == 4:
                px[x, y] = INK
            elif d_edge == 1 or d_diag == 5:
                px[x, y] = hi if (ty <= 2 or lx <= 2) else dark
            elif d_edge in (2, 3):
                px[x, y] = mid
            else:
                px[x, y] = INK_SOFT
    draw_diamond_gem(px, w, h, w // 2, h // 2, 4, gd, gm, gh, gs)
    return img


def make_toggle_composite(state="on"):
    """52x26 composite sprite (track + knob) for compatibility with static blits."""
    track = make_toggle_track(state)
    knob = make_toggle_knob(active=(state != "disabled"), on=(state == "on"))
    kx = 26 if state == "on" else 2
    track.alpha_composite(knob, (kx, 1))
    return track


def make_slider_track():
    """64x20 (logical 32x10, border=3 -> 6 src px) engraved bronze-stone slider track."""
    w, h = 64, 20
    img = Image.new("RGBA", (w, h), TRANSPARENT)
    px = img.load()
    for y in range(h):
        for x in range(w):
            lx, rx, ty, by = x, w - 1 - x, y, h - 1 - y
            d_edge = min(lx, rx, ty, by)
            d_diag = min(lx + ty, rx + ty, lx + by, rx + by)
            if d_diag < 3:
                continue
            if d_edge == 0 or d_diag == 3:
                px[x, y] = INK
            elif d_edge == 1 or d_diag == 4:
                px[x, y] = BRZ_WARM if ty <= 1 else BRZ_DARK
            elif d_edge == 2:
                px[x, y] = INK_SOFT
            else:
                t = (y - 3) / max(1, h - 7)
                col = lerp_rgba((12, 20, 26, 245), (20, 32, 38, 245), t)
                if x % 8 == 0 and 6 <= y <= 13:
                    col = lerp_rgba(col, BRZ_MID, 0.35)
                px[x, y] = col
    return img


def make_slider_thumb(hover=False):
    """20x34 (logical 10x17) diamond-pointed gilded bronze & jade crystal slider pointer."""
    w, h = 20, 34
    img = Image.new("RGBA", (w, h), TRANSPARENT)
    px = img.load()
    hi = GLD_SPEC if hover else BRZ_HI
    warm = GLD_HI if hover else BRZ_WARM
    mid = GLD_MID if hover else BRZ_MID
    dark = BRZ_DARK
    gd, gm, gh, gs = (GLD_MID, GLD_HI, GLD_SPEC, GLD_SPEC) if hover else (JADE_DARK, JADE_MID, JADE_HI, JADE_SPEC)

    for y in range(h):
        for x in range(w):
            lx, rx, ty, by = x, w - 1 - x, y, h - 1 - y
            d_edge = min(lx, rx, ty, by)
            d_diag = min(lx + ty, rx + ty, lx + by, rx + by)
            if d_diag < 5:
                continue
            if d_edge == 0 or d_diag == 5:
                px[x, y] = INK
            elif d_edge == 1 or d_diag == 6:
                px[x, y] = hi if (ty <= 5 or lx <= 2) else dark
            elif d_edge == 2 or d_diag == 7:
                px[x, y] = warm if ty < h // 2 else mid
            elif d_edge == 3:
                px[x, y] = INK_SOFT
            else:
                px[x, y] = (24, 42, 48, 252) if hover else (18, 30, 36, 250)

    draw_diamond_gem(px, w, h, w // 2, h // 2, 4, gd, gm, gh, gs)
    # Top & bottom golden finial pips
    put(px, w, h, w // 2, 4, hi)
    put(px, w, h, w // 2 - 1, 4, hi)
    put(px, w, h, w // 2, h - 5, warm)
    put(px, w, h, w // 2 - 1, h - 5, warm)
    return img


def main():
    # 1. Main sculpted 96x96 ornate panels (border=14 -> 28 src px corners!)
    save_nine_slice("lobby/panel", make_panel(draft=False), 48, 48, 14)
    save_nine_slice("draft/panel", make_panel(draft=True), 48, 48, 14)

    # 2. Dedicated non-stretched 2:1 ornate crests, finials & divider medallions
    save_sprite("match/panel_crest", make_panel_crest())
    save_sprite("match/panel_finial", make_panel_finial())
    save_sprite("match/divider_ornament", make_divider_ornament())

    # 3. Hollow ornate frames (cards & factions)
    save_nine_slice("draft/card", make_frame("draft"), 32, 32, 8)
    save_nine_slice("match/guardian_frame", make_frame("guardian"), 32, 32, 8)
    save_nine_slice("match/destruction_frame", make_frame("destruction"), 32, 32, 8)

    # 4. Recessed inner subpanels & row cards
    save_nine_slice("match/subpanel", make_subpanel(hover=False), 32, 32, 6)
    save_nine_slice("match/subpanel_hover", make_subpanel(hover=True), 32, 32, 6)

    # 5. Winged 96x44 sculpted buttons (left/right=8 -> 16 src px end-caps, top/bottom=5 -> 10 src px rails!)
    btn_border = {"left": 8, "right": 8, "top": 5, "bottom": 5}
    save_nine_slice("match/button", make_button("normal"), 48, 22, btn_border)
    save_nine_slice("match/button_hover", make_button("hover"), 48, 22, btn_border)
    save_nine_slice("match/button_disabled", make_button("disabled"), 48, 22, btn_border)
    save_nine_slice("match/button_primary", make_button("primary"), 48, 22, btn_border)
    save_nine_slice("match/button_primary_hover", make_button("primary_hover"), 48, 22, btn_border)

    # 6. Faceted-gem sliding switches (composite + separated tracks & knobs for smooth animation!)
    save_sprite("match/toggle_on", make_toggle_composite("on"))
    save_sprite("match/toggle_off", make_toggle_composite("off"))
    save_sprite("match/toggle_disabled", make_toggle_composite("disabled"))
    save_sprite("match/toggle_track_on", make_toggle_track("on"))
    save_sprite("match/toggle_track_off", make_toggle_track("off"))
    save_sprite("match/toggle_track_disabled", make_toggle_track("disabled"))
    save_sprite("match/toggle_knob_on", make_toggle_knob(active=True, on=True))
    save_sprite("match/toggle_knob_off", make_toggle_knob(active=True, on=False))
    save_sprite("match/toggle_knob_disabled", make_toggle_knob(active=False, on=False))

    # 7. Engraved bronze slider track & diamond-jade crystal thumbs
    save_nine_slice("match/slider_track", make_slider_track(), 32, 10, 3)
    save_sprite("match/slider_thumb", make_slider_thumb(hover=False))
    save_sprite("match/slider_thumb_hover", make_slider_thumb(hover=True))

    print("Generated 27 crisp 2:1 ornate menu sprites + .mcmeta under", SPRITES)


if __name__ == "__main__":
    main()
