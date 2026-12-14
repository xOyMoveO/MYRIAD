"""Generate MYRIAD's 2:1 ornate Player Info / Hero Cultivation UI sprites.

Matches the Xuan-stone basalt + oxidized antique bronze + gilded cloud-fret filigree +
faceted emerald-jade cabochon language of MYRIAD's menu system, while preserving all
GameTest contracts in SkillChoiceUiChecks:
  - skill_choice/panel/myriad_default.png: 512x256 RGBA nine-slice (logical 256x128,
    border 20/20/17/17), transparent (0,0) cut corner, opaque center (256,128).
  - cultivation/navigation/{skills,attributes,supplies}.png: crisp 32x32 (2:1) emblems
    loaded automatically by CultivationIcons.navigation.
  - cultivation/{card_*,tab_*,icon_frame_*,tooltip_panel,scrollbar_*}: 2:1 nine-slice
    plates, tabs, medallion sockets, popovers and scrollbar tracks.
"""
import json
from pathlib import Path
from PIL import Image

ROOT = Path(__file__).resolve().parents[2]
SPRITES = ROOT / "src/main/resources/assets/myriad/textures/gui/sprites"
ART_PANEL_MIRROR = ROOT / "art_source/skill_choice/panel/myriad_default.png"

TRANSPARENT = (0, 0, 0, 0)
INK = (8, 13, 17, 255)
INK_SOFT = (10, 18, 23, 252)

# Deep Xuan-stone / obsidian-teal ramps (100% opaque center for SkillChoiceUiChecks)
OBS_TOP = (20, 40, 46, 255)
OBS_MID = (13, 28, 34, 255)
OBS_BOT = (9, 20, 25, 255)
OBS_GRAIN_HI = (24, 46, 52, 255)
OBS_GRAIN_LO = (8, 18, 23, 255)

# Oxidized Antique Bronze ramp (directional lighting: warm top/left, cool-dark bottom/right)
BRZ_SHADOW = (44, 33, 22, 255)
BRZ_DARK = (86, 65, 42, 255)
BRZ_MID = (148, 116, 74, 255)
BRZ_WARM = (204, 166, 106, 255)
BRZ_HI = (242, 218, 162, 255)
BRZ_SPEC = (255, 245, 212, 255)

# Gilded Gold ramp
GLD_DARK = (118, 78, 26, 255)
GLD_MID = (196, 148, 58, 255)
GLD_HI = (246, 214, 126, 255)
GLD_SPEC = (255, 248, 208, 255)

# Emerald / Celadon Jade ramp
JADE_DEEP = (16, 54, 50, 255)
JADE_DARK = (34, 98, 86, 255)
JADE_MID = (78, 172, 148, 255)
JADE_HI = (156, 232, 208, 255)
JADE_SPEC = (232, 255, 246, 255)

# Muted oxidized slate-iron (locked states)
SLATE_DARK = (30, 44, 50, 255)
SLATE_MID = (56, 76, 84, 255)
SLATE_HI = (86, 110, 118, 255)

# Crimson silk accent (elixir gourd knot)
SILK_DARK = (120, 32, 42, 255)
SILK_MID = (196, 58, 68, 255)
SILK_HI = (244, 124, 116, 255)


def put(px, w, h, x, y, c):
    if 0 <= x < w and 0 <= y < h:
        px[x, y] = c


def fill_rect(px, w, h, x0, y0, x1, y1, c):
    for y in range(max(0, y0), min(h, y1)):
        for x in range(max(0, x0), min(w, x1)):
            px[x, y] = c


def lerp_rgba(a, b, t):
    t = max(0.0, min(1.0, t))
    return tuple(int(round(a[i] + (b[i] - a[i]) * t)) for i in range(4))


def draw_diamond_gem(px, w, h, cx, cy, r, c_dark, c_mid, c_hi, c_spec):
    for dy in range(-r - 1, r + 2):
        for dx in range(-r - 1, r + 2):
            d = abs(dx) + abs(dy)
            if d == r + 1:
                put(px, w, h, cx + dx, cy + dy, INK)
            elif d == r:
                put(px, w, h, cx + dx, cy + dy, c_hi if (dx + dy) < 0 else c_dark)
            elif d < r:
                if dx <= 0 and dy <= 0 and d <= max(1, r - 1):
                    spec = (dx == 0 and dy == -max(0, r - 2)) or d == 0
                    put(px, w, h, cx + dx, cy + dy, c_spec if spec else c_hi)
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


def draw_sym_rect(px, w, h, x, y, rw, rh, c):
    """Mirror a top-left corner rect across all 4 corners."""
    for fx in (False, True):
        for fy in (False, True):
            rx = (w - x - rw) if fx else x
            ry = (h - y - rh) if fy else y
            fill_rect(px, w, h, rx, ry, rx + rw, ry + rh, c)


def make_cultivation_panel():
    """512x256 (logical 256x128, border left/right=20, top/bottom=17 -> 40x34 src px fixed corners).
    Stepped chamfered antique-bronze + gilded cloud-fret corner clasps, 4 emerald-jade diamond
    cabochons, recessed double jade-gold rail, and opaque carved Xuan-stone interior.
    """
    w, h = 512, 256
    img = Image.new("RGBA", (w, h), TRANSPARENT)
    px = img.load()

    def in_cut_corner(x, y):
        dx = min(x, w - 1 - x)
        dy = min(y, h - 1 - y)
        return (dx + dy) < 6

    # 1. Base opaque plate + directional outer frame molding
    for y in range(h):
        for x in range(w):
            if in_cut_corner(x, y):
                continue
            dx = min(x, w - 1 - x)
            dy = min(y, h - 1 - y)
            d = min(dx, dy)
            top_left_lit = (y < h // 2 and dy <= dx) or (x < w // 2 and dx <= dy)

            if dx + dy == 6 or d == 0 or d == 1:
                px[x, y] = INK
            elif d == 2:
                px[x, y] = BRZ_HI if top_left_lit else BRZ_DARK
            elif d == 3:
                px[x, y] = GLD_HI if y < 6 else (BRZ_WARM if top_left_lit else BRZ_MID)
            elif d == 4:
                px[x, y] = BRZ_WARM if top_left_lit else BRZ_DARK
            elif d == 5:
                px[x, y] = BRZ_MID if top_left_lit else BRZ_SHADOW
            elif d == 6:
                px[x, y] = INK
            elif d == 7:
                # Recessed jade inlay track
                px[x, y] = JADE_MID if top_left_lit else JADE_DARK
            elif d == 8:
                px[x, y] = JADE_DEEP
            elif d == 9:
                px[x, y] = INK_SOFT
            elif d == 10:
                # Fine gilded inner bezel pinstripe
                px[x, y] = GLD_MID if top_left_lit else BRZ_DARK
            elif d == 11:
                px[x, y] = BRZ_SHADOW
            else:
                # Interior deep Xuan-stone basalt (strictly alpha=255)
                ty = y / float(h - 1)
                if ty < 0.35:
                    base = lerp_rgba(OBS_TOP, OBS_MID, ty / 0.35)
                else:
                    base = lerp_rgba(OBS_MID, OBS_BOT, (ty - 0.35) / 0.65)
                # Subtle carved stone diagonal weave + top ambient emerald reflection
                if y <= 16:
                    base = lerp_rgba(base, (34, 78, 76, 255), (17 - y) / 26.0)
                elif y >= h - 15:
                    base = lerp_rgba(base, (6, 13, 17, 255), (y - (h - 16)) / 18.0)
                if ((x + y) % 16 == 0) and (y % 4 == 0):
                    base = lerp_rgba(base, OBS_GRAIN_HI, 0.28)
                elif ((x - y) % 24 == 0) and (x % 3 == 0):
                    base = lerp_rgba(base, OBS_GRAIN_LO, 0.32)
                px[x, y] = (base[0], base[1], base[2], 255)

    # 2. Inner delicate filigree hairline (d = 15, inside fixed 40x34 border for corners & clean edges)
    for x in range(16, w - 16):
        px[x, 15] = (46, 90, 86, 255)
        px[x, h - 16] = (24, 50, 52, 255)
    for y in range(16, h - 16):
        px[15, y] = (40, 80, 78, 255)
        px[w - 16, y] = (24, 50, 52, 255)

    # 3. Ornate Oriental Cloud-Fret (回纹云肩) Corner Clasps — strictly within 40x34 border!
    # Corner base bronze plate (28x24)
    draw_sym_rect(px, w, h, 4, 4, 26, 22, BRZ_DARK)
    draw_sym_rect(px, w, h, 5, 5, 24, 20, BRZ_MID)
    draw_sym_rect(px, w, h, 6, 6, 21, 17, INK_SOFT)
    # Extending stepped L-wings along horizontal (up to x=38) and vertical (up to y=32)
    draw_sym_rect(px, w, h, 28, 3, 10, 9, INK)
    draw_sym_rect(px, w, h, 28, 4, 9, 7, BRZ_WARM)
    draw_sym_rect(px, w, h, 29, 5, 7, 5, GLD_HI)
    draw_sym_rect(px, w, h, 30, 6, 5, 3, JADE_DARK)
    draw_sym_rect(px, w, h, 31, 7, 3, 1, JADE_HI)

    draw_sym_rect(px, w, h, 3, 24, 9, 8, INK)
    draw_sym_rect(px, w, h, 4, 24, 7, 7, BRZ_WARM)
    draw_sym_rect(px, w, h, 5, 25, 5, 5, GLD_HI)
    draw_sym_rect(px, w, h, 6, 26, 3, 3, JADE_DARK)
    draw_sym_rect(px, w, h, 7, 27, 1, 1, JADE_HI)

    # Inner spiral fret hook inside corner (x=18..34, y=14..26)
    draw_sym_rect(px, w, h, 18, 12, 16, 2, GLD_MID)
    draw_sym_rect(px, w, h, 32, 12, 2, 8, GLD_MID)
    draw_sym_rect(px, w, h, 24, 18, 10, 2, BRZ_WARM)
    draw_sym_rect(px, w, h, 24, 15, 2, 5, BRZ_WARM)
    draw_sym_rect(px, w, h, 27, 15, 3, 2, JADE_MID)

    draw_sym_rect(px, w, h, 12, 18, 2, 12, GLD_MID)
    draw_sym_rect(px, w, h, 12, 28, 8, 2, GLD_MID)
    draw_sym_rect(px, w, h, 18, 22, 2, 8, BRZ_WARM)
    draw_sym_rect(px, w, h, 15, 22, 5, 2, BRZ_WARM)
    draw_sym_rect(px, w, h, 15, 25, 2, 2, JADE_MID)

    # Faceted Emerald-Jade Diamond Cabochon in each corner + flanking gilded rivets
    for cx, cy in ((13, 13), (w - 14, 13), (13, h - 14), (w - 14, h - 14)):
        draw_diamond_gem(px, w, h, cx, cy, 5, JADE_DARK, JADE_MID, JADE_HI, JADE_SPEC)
    for rx, ry in (
        (24, 7), (7, 21),
        (w - 25, 7), (w - 8, 21),
        (24, h - 8), (7, h - 22),
        (w - 25, h - 8), (w - 8, h - 22),
    ):
        draw_rivet(px, w, h, rx, ry, GLD_SPEC, GLD_MID, BRZ_SHADOW)

    # Ensure exact cut corner transparency at (0,0) and all 4 corners
    for y in range(6):
        for x in range(6 - y):
            px[x, y] = TRANSPARENT
            px[w - 1 - x, y] = TRANSPARENT
            px[x, h - 1 - y] = TRANSPARENT
            px[w - 1 - x, h - 1 - y] = TRANSPARENT

    return img


def make_card(style):
    """64x64 (logical 32x32, border=7 -> 14 src px corners) ornate skill/attribute card."""
    w, h = 64, 64
    img = Image.new("RGBA", (w, h), TRANSPARENT)
    px = img.load()

    presets = {
        "idle": dict(
            rim_hi=BRZ_MID, rim_lo=BRZ_SHADOW,
            inlay=JADE_DEEP, inlay_hi=(54, 108, 100, 255),
            fill_top=(18, 36, 42, 242), fill_bot=(12, 24, 30, 246),
            clasp_hi=BRZ_WARM, clasp_lo=BRZ_DARK,
            gem=(JADE_DARK, JADE_MID, JADE_HI, JADE_SPEC),
            left_bar=None,
        ),
        "hover": dict(
            rim_hi=JADE_HI, rim_lo=JADE_DARK,
            inlay=JADE_MID, inlay_hi=JADE_HI,
            fill_top=(24, 52, 56, 246), fill_bot=(14, 32, 38, 248),
            clasp_hi=GLD_HI, clasp_lo=BRZ_MID,
            gem=(JADE_DARK, JADE_MID, JADE_HI, JADE_SPEC),
            left_bar=JADE_MID,
        ),
        "learned": dict(
            rim_hi=BRZ_WARM, rim_lo=BRZ_DARK,
            inlay=BRZ_MID, inlay_hi=GLD_HI,
            fill_top=(24, 48, 49, 246), fill_bot=(15, 32, 35, 248),
            clasp_hi=GLD_HI, clasp_lo=BRZ_DARK,
            gem=(JADE_DARK, JADE_MID, JADE_HI, JADE_SPEC),
            left_bar=BRZ_WARM,
        ),
        "selected": dict(
            rim_hi=GLD_SPEC, rim_lo=GLD_DARK,
            inlay=GLD_MID, inlay_hi=GLD_SPEC,
            fill_top=(32, 64, 60, 250), fill_bot=(19, 42, 43, 252),
            clasp_hi=GLD_SPEC, clasp_lo=GLD_MID,
            gem=(GLD_DARK, GLD_MID, GLD_HI, GLD_SPEC),
            left_bar=GLD_HI,
        ),
        "locked": dict(
            rim_hi=SLATE_HI, rim_lo=SLATE_DARK,
            inlay=SLATE_DARK, inlay_hi=SLATE_MID,
            fill_top=(18, 28, 35, 232), fill_bot=(13, 20, 26, 238),
            clasp_hi=SLATE_MID, clasp_lo=SLATE_DARK,
            gem=(SLATE_DARK, SLATE_MID, SLATE_HI, SLATE_HI),
            left_bar=None,
        ),
    }
    p = presets[style]

    for y in range(h):
        for x in range(w):
            dx = min(x, w - 1 - x)
            dy = min(y, h - 1 - y)
            if dx + dy < 3:
                continue
            d = min(dx, dy)
            top_lit = (y < h // 2 and dy <= dx) or (x < w // 2 and dx <= dy)
            if dx + dy == 3 or d == 0:
                px[x, y] = INK
            elif d == 1:
                px[x, y] = p["rim_hi"] if top_lit else p["rim_lo"]
            elif d == 2:
                px[x, y] = p["inlay_hi"] if y == 2 else (p["inlay"] if top_lit else INK_SOFT)
            elif d == 3:
                px[x, y] = INK_SOFT
            else:
                ty = (y - 4) / float(h - 9)
                col = lerp_rgba(p["fill_top"], p["fill_bot"], ty)
                if y == 4 or y == 5:
                    col = lerp_rgba(col, p["inlay_hi"], 0.24 if style != "locked" else 0.10)
                if (x + y) % 12 == 0 and y % 4 == 0:
                    col = lerp_rgba(col, (255, 255, 255, col[3]), 0.04)
                px[x, y] = col

    # Stepped antique bronze L-corner clasps inside 14px fixed border
    draw_sym_rect(px, w, h, 2, 2, 10, 3, p["clasp_hi"])
    draw_sym_rect(px, w, h, 2, 2, 3, 10, p["clasp_hi"])
    draw_sym_rect(px, w, h, 4, 4, 5, 2, p["clasp_lo"])
    draw_sym_rect(px, w, h, 4, 4, 2, 5, p["clasp_lo"])

    # Corner micro-gems (radius 2)
    for cx, cy in ((5, 5), (w - 6, 5), (5, h - 6), (w - 6, h - 6)):
        draw_diamond_gem(px, w, h, cx, cy, 2, *p["gem"])

    # Left jewel ribbon for learned / selected / hover
    if p["left_bar"] is not None:
        fill_rect(px, w, h, 4, 14, 7, h - 14, p["left_bar"])
        fill_rect(px, w, h, 4, 14, 5, h - 14, GLD_SPEC if style == "selected" else JADE_HI)
        fill_rect(px, w, h, 7, 14, 8, h - 14, INK_SOFT)

    return img


def make_tab(style):
    """64x48 (logical 32x24, border=6 -> 12 src px corners) navigation tab plate."""
    w, h = 64, 48
    img = Image.new("RGBA", (w, h), TRANSPARENT)
    px = img.load()

    if style == "selected":
        rim_hi, rim_lo = GLD_SPEC, GLD_DARK
        top_c, bot_c = (36, 78, 72, 250), (18, 46, 46, 252)
        inlay = GLD_HI
        gem = (GLD_DARK, GLD_MID, GLD_HI, GLD_SPEC)
    elif style == "hover":
        rim_hi, rim_lo = JADE_HI, JADE_DARK
        top_c, bot_c = (28, 60, 62, 246), (16, 36, 40, 248)
        inlay = JADE_MID
        gem = (JADE_DARK, JADE_MID, JADE_HI, JADE_SPEC)
    else:
        rim_hi, rim_lo = BRZ_MID, BRZ_SHADOW
        top_c, bot_c = (20, 38, 44, 240), (13, 24, 30, 244)
        inlay = JADE_DEEP
        gem = (BRZ_DARK, BRZ_MID, BRZ_WARM, BRZ_HI)

    for y in range(h):
        for x in range(w):
            dx = min(x, w - 1 - x)
            dy = min(y, h - 1 - y)
            if dx + dy < 3:
                continue
            d = min(dx, dy)
            lit = (y < h // 2 and dy <= dx) or (x < w // 2 and dx <= dy)
            if dx + dy == 3 or d == 0:
                px[x, y] = INK
            elif d == 1:
                px[x, y] = rim_hi if lit else rim_lo
            elif d == 2:
                px[x, y] = inlay if lit else INK_SOFT
            elif d == 3:
                px[x, y] = INK_SOFT
            else:
                ty = (y - 4) / float(h - 9)
                col = lerp_rgba(top_c, bot_c, ty)
                if y == 4:
                    col = lerp_rgba(col, rim_hi, 0.32)
                px[x, y] = col

    # Corner clasps + tiny faceted studs
    draw_sym_rect(px, w, h, 2, 2, 8, 2, rim_hi)
    draw_sym_rect(px, w, h, 2, 2, 2, 8, rim_hi)
    for cx, cy in ((5, 5), (w - 6, 5), (5, h - 6), (w - 6, h - 6)):
        draw_diamond_gem(px, w, h, cx, cy, 1, *gem)

    if style == "selected":
        # Golden accent bar on left + bottom highlight rail
        fill_rect(px, w, h, 3, 10, 6, h - 10, GLD_HI)
        fill_rect(px, w, h, 3, 10, 4, h - 10, GLD_SPEC)
        fill_rect(px, w, h, 10, h - 5, w - 10, h - 3, GLD_MID)
    return img


def make_icon_frame(style):
    """48x48 (logical 24x24, border=6 -> 12 src px) sculpted medallion socket for icons/portraits/equip."""
    w, h = 48, 48
    img = Image.new("RGBA", (w, h), TRANSPARENT)
    px = img.load()

    if style == "gold":
        rim_hi, rim_lo = GLD_SPEC, GLD_DARK
        mid_ring = GLD_MID
        fill_top, fill_bot = (20, 42, 46, 245), (12, 24, 30, 248)
        gem = (JADE_DARK, JADE_MID, JADE_HI, JADE_SPEC)
    elif style == "locked":
        rim_hi, rim_lo = SLATE_HI, SLATE_DARK
        mid_ring = SLATE_MID
        fill_top, fill_bot = (16, 24, 30, 232), (10, 16, 22, 238)
        gem = (SLATE_DARK, SLATE_MID, SLATE_HI, SLATE_HI)
    else:
        rim_hi, rim_lo = BRZ_WARM, BRZ_SHADOW
        mid_ring = BRZ_MID
        fill_top, fill_bot = (16, 30, 36, 242), (10, 19, 24, 246)
        gem = (JADE_DARK, JADE_MID, JADE_HI, JADE_SPEC)

    for y in range(h):
        for x in range(w):
            dx = min(x, w - 1 - x)
            dy = min(y, h - 1 - y)
            if dx + dy < 2:
                continue
            d = min(dx, dy)
            lit = (y < h // 2 and dy <= dx) or (x < w // 2 and dx <= dy)
            if dx + dy == 2 or d == 0:
                px[x, y] = INK
            elif d == 1:
                px[x, y] = rim_hi if lit else rim_lo
            elif d == 2:
                px[x, y] = mid_ring if lit else BRZ_SHADOW
            elif d == 3:
                px[x, y] = INK_SOFT
            else:
                ty = (y - 4) / float(h - 9)
                col = lerp_rgba(fill_top, fill_bot, ty)
                if d == 4:
                    col = lerp_rgba(col, INK, 0.45)  # recessed inner groove shadow
                px[x, y] = col

    # Stepped corner brackets
    draw_sym_rect(px, w, h, 1, 1, 8, 2, rim_hi)
    draw_sym_rect(px, w, h, 1, 1, 2, 8, rim_hi)
    for cx, cy in ((4, 4), (w - 5, 4), (4, h - 5), (w - 5, h - 5)):
        draw_diamond_gem(px, w, h, cx, cy, 1, *gem)
    return img


def make_tooltip_panel():
    """64x64 (logical 32x32, border=8 -> 16 src px) ornate high-contrast popover panel."""
    w, h = 64, 64
    img = Image.new("RGBA", (w, h), TRANSPARENT)
    px = img.load()

    for y in range(h):
        for x in range(w):
            dx = min(x, w - 1 - x)
            dy = min(y, h - 1 - y)
            if dx + dy < 3:
                continue
            d = min(dx, dy)
            lit = (y < h // 2 and dy <= dx) or (x < w // 2 and dx <= dy)
            if dx + dy == 3 or d == 0:
                px[x, y] = INK
            elif d == 1:
                px[x, y] = GLD_HI if lit else BRZ_DARK
            elif d == 2:
                px[x, y] = BRZ_WARM if lit else BRZ_SHADOW
            elif d == 3:
                px[x, y] = INK
            elif d == 4:
                px[x, y] = JADE_MID if lit else JADE_DEEP
            elif d == 5:
                px[x, y] = INK_SOFT
            else:
                ty = (y - 6) / float(h - 13)
                px[x, y] = lerp_rgba((14, 29, 36, 250), (8, 18, 24, 252), ty)

    draw_sym_rect(px, w, h, 2, 2, 10, 3, GLD_HI)
    draw_sym_rect(px, w, h, 2, 2, 3, 10, GLD_HI)
    for cx, cy in ((6, 6), (w - 7, 6), (6, h - 7), (w - 7, h - 7)):
        draw_diamond_gem(px, w, h, cx, cy, 2, JADE_DARK, JADE_MID, JADE_HI, JADE_SPEC)
    return img


def make_scrollbar_track():
    """16x48 (logical 8x24, border=3) engraved bronze scrollbar channel."""
    w, h = 16, 48
    img = Image.new("RGBA", (w, h), TRANSPARENT)
    px = img.load()
    for y in range(h):
        for x in range(w):
            dx = min(x, w - 1 - x)
            dy = min(y, h - 1 - y)
            if dx + dy < 2:
                continue
            d = min(dx, dy)
            if d == 0:
                px[x, y] = INK
            elif d == 1:
                px[x, y] = BRZ_DARK if x < w // 2 else BRZ_SHADOW
            elif d == 2:
                px[x, y] = (10, 19, 24, 220)
            else:
                px[x, y] = (24, 46, 50, 200) if x in (7, 8) else (12, 23, 28, 220)
    return img


def make_scrollbar_thumb():
    """16x48 (logical 8x24, border=3) gilded bronze + emerald ridge scrollbar thumb."""
    w, h = 16, 48
    img = Image.new("RGBA", (w, h), TRANSPARENT)
    px = img.load()
    for y in range(h):
        for x in range(w):
            dx = min(x, w - 1 - x)
            dy = min(y, h - 1 - y)
            if dx + dy < 2:
                continue
            d = min(dx, dy)
            if d == 0:
                px[x, y] = INK
            elif d == 1:
                px[x, y] = GLD_HI if (x < w // 2 or y < 6) else BRZ_DARK
            elif d == 2:
                px[x, y] = BRZ_WARM if x < w // 2 else BRZ_MID
            else:
                px[x, y] = JADE_HI if x == 7 else (JADE_MID if x == 8 else GLD_MID)
    # Center tactile grip diamond
    draw_diamond_gem(px, w, h, 7, h // 2, 2, JADE_DARK, JADE_MID, JADE_HI, JADE_SPEC)
    return img


def make_nav_icon_skills():
    """32x32 (2:1) Jade Spirit-Sword & Meridian Star icon for Skills tab."""
    w, h = 32, 32
    img = Image.new("RGBA", (w, h), TRANSPARENT)
    px = img.load()
    cx, cy = 15, 15

    # Diagonal golden meridian aura rays behind sword
    for k in range(3, 12):
        for sx, sy in ((-1, -1), (1, -1), (-1, 1), (1, 1)):
            c = GLD_HI if k <= 6 else (GLD_MID if k <= 9 else BRZ_DARK)
            put(px, w, h, cx + sx * k, cy + sy * k, c)
            if k <= 7:
                put(px, w, h, cx + sx * k, cy + sy * (k - 1), BRZ_DARK)

    # Outer 4 cardinal star pips
    for px0, py0 in ((cx, 3), (cx, 28), (3, cy), (28, cy)):
        draw_diamond_gem(px, w, h, px0, py0, 2, GLD_DARK, GLD_MID, GLD_HI, GLD_SPEC)

    # Vertical Jade Spirit-Sword blade (y=4..22)
    for y in range(4, 22):
        hw = 1 if y <= 6 else 2
        for x in range(cx - hw - 1, cx + hw + 2):
            if abs(x - cx) == hw + 1:
                put(px, w, h, x, y, INK)
            elif x < cx:
                put(px, w, h, x, y, JADE_SPEC if (x == cx - 1 and y < 14) else JADE_HI)
            elif x == cx:
                put(px, w, h, x, y, JADE_SPEC if y < 17 else JADE_HI)
            else:
                put(px, w, h, x, y, JADE_MID if x == cx + 1 else JADE_DARK)
    put(px, w, h, cx, 3, INK)

    # Winged gilded crossguard (y=19..22, x=8..23)
    for y in range(19, 23):
        for x in range(8, 24):
            dist = abs(x - cx)
            if (y == 19 or y == 22) and dist > 6:
                continue
            if y == 19 or y == 22 or dist == 7:
                put(px, w, h, x, y, INK)
            else:
                put(px, w, h, x, y, GLD_SPEC if y == 20 and x <= cx else (GLD_HI if y == 20 else GLD_MID))

    # Grip & pommel gem (y=23..28)
    for y in range(23, 27):
        put(px, w, h, cx - 2, y, INK)
        put(px, w, h, cx - 1, y, BRZ_WARM)
        put(px, w, h, cx, y, GLD_HI)
        put(px, w, h, cx + 1, y, BRZ_DARK)
        put(px, w, h, cx + 2, y, INK)
    draw_diamond_gem(px, w, h, cx, 20, 2, JADE_DARK, JADE_MID, JADE_HI, JADE_SPEC)
    draw_diamond_gem(px, w, h, cx, 28, 2, GLD_DARK, GLD_MID, GLD_HI, GLD_SPEC)
    return img


def make_nav_icon_attributes():
    """32x32 (2:1) Gilded Ascending Five-Meridian Pillars + Jade Core for Attributes tab."""
    w, h = 32, 32
    img = Image.new("RGBA", (w, h), TRANSPARENT)
    px = img.load()

    # Radiant floating emerald-jade core at top center
    draw_diamond_gem(px, w, h, 15, 7, 4, JADE_DARK, JADE_MID, JADE_HI, JADE_SPEC)

    # 5 ascending gilded bronze-jade pillars (symmetrical pagoda/meridian bar graph)
    pillars = [
        (4, 19, 4),   # x, top_y, width
        (9, 15, 4),
        (14, 13, 4),
        (19, 15, 4),
        (24, 19, 4),
    ]
    base_y = 26
    for idx, (x0, top_y, pw) in enumerate(pillars):
        is_center = idx == 2
        for y in range(top_y - 1, base_y + 1):
            for x in range(x0 - 1, x0 + pw + 1):
                if y == top_y - 1 or x == x0 - 1 or x == x0 + pw:
                    put(px, w, h, x, y, INK)
                elif y == top_y:
                    put(px, w, h, x, y, JADE_SPEC if is_center else GLD_SPEC)
                elif y == top_y + 1:
                    put(px, w, h, x, y, JADE_HI if is_center else GLD_HI)
                else:
                    if x == x0:
                        c = JADE_HI if is_center else GLD_HI
                    elif x == x0 + pw - 1:
                        c = JADE_DARK if is_center else BRZ_DARK
                    else:
                        c = JADE_MID if is_center else GLD_MID
                    put(px, w, h, x, y, c)

    # Carved bronze plinth base (y=26..30)
    for y in range(26, 30):
        for x in range(2, 30):
            if y == 26 or y == 29 or x == 2 or x == 29:
                put(px, w, h, x, y, INK)
            elif y == 27:
                put(px, w, h, x, y, GLD_HI if x < 16 else GLD_MID)
            else:
                put(px, w, h, x, y, BRZ_MID if x < 16 else BRZ_DARK)
    return img


def make_nav_icon_supplies():
    """32x32 (2:1) Xianxia Emerald-Jade Elixir Gourd (灵葫) with Gilded Waist-Band & Silk Knot."""
    w, h = 32, 32
    img = Image.new("RGBA", (w, h), TRANSPARENT)
    px = img.load()
    cx = 15

    # Cork stopper & gilded neck rim (y=3..7)
    for y in range(3, 7):
        for x in range(cx - 3, cx + 4):
            if y == 3 or abs(x - cx) == 3:
                put(px, w, h, x, y, INK)
            elif y == 4:
                put(px, w, h, x, y, BRZ_HI if x <= cx else BRZ_MID)
            else:
                put(px, w, h, x, y, GLD_HI if x <= cx else GLD_DARK)

    # Double-bulb gourd silhouette (upper bulb center y=11 r=5.2, lower bulb center y=21 r=7.8)
    def gourd_mask(x, y):
        if y < 6 or y > 29:
            return False
        d_top = ((x - cx) / 5.2) ** 2 + ((y - 11.2) / 4.8) ** 2
        d_bot = ((x - cx) / 7.8) ** 2 + ((y - 21.4) / 7.2) ** 2
        return d_top <= 1.0 or d_bot <= 1.0

    for y in range(6, 30):
        for x in range(4, 28):
            inside = gourd_mask(x, y)
            if not inside:
                # 1px crisp dark outline around gourd silhouette
                if any(gourd_mask(x + ox, y + oy) for ox, oy in ((-1, 0), (1, 0), (0, -1), (0, 1))):
                    put(px, w, h, x, y, INK)
                continue
            # Directional top-left emerald-jade celadon shading
            light = (cx - x) * 0.10 + (14 - y) * 0.04
            if light > 0.36:
                c = JADE_SPEC
            elif light > 0.14:
                c = JADE_HI
            elif light > -0.18:
                c = JADE_MID
            elif light > -0.45:
                c = JADE_DARK
            else:
                c = JADE_DEEP
            put(px, w, h, x, y, c)

    # Specular jade highlight crescent on upper-left & lower-left bulb
    for hx, hy in ((12, 9), (12, 10), (13, 9), (10, 19), (10, 20), (11, 18), (11, 19)):
        put(px, w, h, hx, hy, JADE_SPEC)

    # Gilded waist-band + crimson silk knot around gourd waist (y=14..16)
    for y in range(14, 17):
        for x in range(cx - 5, cx + 6):
            if gourd_mask(x, y):
                c = GLD_SPEC if (y == 14 and x <= cx) else (GLD_HI if y == 15 else GLD_DARK)
                put(px, w, h, x, y, c)
    # Silk tassel flowing right
    for x, y, c in (
        (cx, 15, SILK_HI), (cx + 1, 15, SILK_MID), (cx - 1, 15, SILK_MID),
        (cx + 2, 16, SILK_MID), (cx + 3, 17, SILK_HI), (cx + 4, 18, SILK_MID),
        (cx + 4, 19, SILK_DARK), (cx + 5, 19, SILK_MID), (cx + 5, 20, SILK_DARK),
    ):
        put(px, w, h, x, y, c)

    # Gilded foot rim at bottom (y=28)
    for x in range(cx - 4, cx + 5):
        if gourd_mask(x, 28):
            put(px, w, h, x, 28, GLD_MID if x <= cx else GLD_DARK)
    return img


def main():
    # 1. Upgraded 512x256 main panel for FirstGroupScreen (preserves SkillChoiceUiChecks contract!)
    panel = make_cultivation_panel()
    assert panel.size == (512, 256)
    assert panel.getpixel((0, 0))[3] == 0, "Corner (0,0) must be transparent"
    assert panel.getpixel((256, 128))[3] == 255, "Center (256,128) must be opaque"
    save_nine_slice(
        "skill_choice/panel/myriad_default",
        panel,
        256,
        128,
        {"left": 20, "right": 20, "top": 17, "bottom": 17},
    )
    ART_PANEL_MIRROR.parent.mkdir(parents=True, exist_ok=True)
    panel.save(ART_PANEL_MIRROR, optimize=True)

    # 2. 32x32 (2:1) Navigation emblems (auto-loaded by CultivationIcons.navigation)
    save_sprite("cultivation/navigation/skills", make_nav_icon_skills())
    save_sprite("cultivation/navigation/attributes", make_nav_icon_attributes())
    save_sprite("cultivation/navigation/supplies", make_nav_icon_supplies())

    # 3. 5 Ornate skill/attribute card states
    for style in ("idle", "hover", "learned", "selected", "locked"):
        save_nine_slice(f"cultivation/card_{style}", make_card(style), 32, 32, 7)

    # 4. 3 Ornate navigation tab states
    for style in ("idle", "hover", "selected"):
        save_nine_slice(f"cultivation/tab_{style}", make_tab(style), 32, 24, 6)

    # 5. 3 Medallion icon/slot sockets
    for style in ("idle", "gold", "locked"):
        save_nine_slice(f"cultivation/icon_frame_{style}", make_icon_frame(style), 24, 24, 6)

    # 6. Ornate tooltip popover panel
    save_nine_slice("cultivation/tooltip_panel", make_tooltip_panel(), 32, 32, 8)

    # 7. Engraved scrollbar track & thumb
    save_nine_slice("cultivation/scrollbar_track", make_scrollbar_track(), 8, 24, 3)
    save_nine_slice("cultivation/scrollbar_thumb", make_scrollbar_thumb(), 8, 24, 3)

    print("Generated 18 ornate 2:1 player info / cultivation UI sprites successfully.")


if __name__ == "__main__":
    main()
