"""Rebuild MYRIAD's shared 9-slice menu panels, buttons, cards, toggles & sliders as crisp 2:1 pixel art.

Replaces the blurry legacy lobby/draft/match UI textures with razor-sharp Xuan-stone basalt,
oxidized antique-bronze, ivory-jade, guardian-cyan, and destruction-crimson pixel art matching
combat_hud.png and health_bars.png.

Minecraft 26.3 GuiSpriteScaling.NineSlice natively maps a 2x PNG onto logical (width, height)
GUI dimensions (e.g. 64x64 PNG with mcmeta width=32, height=32, border=8 -> exact 2:1 density).
"""
import json
from pathlib import Path
from PIL import Image

ROOT = Path(__file__).resolve().parents[2]
SPRITES = ROOT / "src/main/resources/assets/myriad/textures/gui/sprites"

TRANSPARENT = (0, 0, 0, 0)
INK = (10, 16, 20, 255)            # #0A1014 crisp outer contour
INK_INNER = (13, 21, 26, 248)      # #0D151A recessed inner groove

# Basalt / Inkstone plate tones
BSL_TOP = (23, 35, 40, 244)        # #172328
BSL_MID = (27, 41, 47, 242)        # #1B292F
BSL_BOT = (20, 30, 35, 246)        # #141E23
BSL_EDGE_HI = (94, 122, 118, 255)
BSL_EDGE_MID = (58, 78, 80, 255)
BSL_EDGE_LO = (31, 44, 48, 255)

# Oxidized Antique Bronze ramp
BRZ_DARK = (74, 56, 38, 255)
BRZ_MID = (138, 108, 72, 255)
BRZ_WARM = (196, 160, 104, 255)
BRZ_HI = (242, 218, 164, 255)

# Gilded Draft Gold ramp
GLD_DARK = (112, 74, 24, 255)
GLD_MID = (196, 148, 56, 255)
GLD_HI = (248, 218, 128, 255)
GLD_SPEC = (255, 248, 208, 255)

# Ivory Jade accent ramp
JADE_DEEP = (24, 62, 58, 255)
JADE_DARK = (44, 108, 94, 255)
JADE_MID = (94, 174, 150, 255)
JADE_HI = (176, 232, 210, 255)
JADE_SPEC = (230, 252, 242, 255)

# Guardian Cyan-Jade faction ramp
GRD_DARK = (26, 86, 104, 255)
GRD_MID = (58, 164, 186, 255)
GRD_HI = (140, 230, 242, 255)
GRD_SPEC = (224, 252, 255, 255)

# Destruction Crimson-Amber faction ramp
DST_DARK = (104, 26, 34, 255)
DST_MID = (192, 56, 68, 255)
DST_HI = (244, 124, 116, 255)
DST_SPEC = (255, 224, 198, 255)


def put(px, w, h, x, y, c):
    if 0 <= x < w and 0 <= y < h:
        px[x, y] = c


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
    """64x64 (logical 32x32, border=8 -> 16 src px fixed corners!) sculpted MYRIAD dialog panel."""
    w, h = 64, 64
    img = Image.new("RGBA", (w, h), TRANSPARENT)
    px = img.load()

    if draft:
        c_hi, c_warm, c_mid, c_dark = GLD_SPEC, GLD_HI, GLD_MID, GLD_DARK
        inlay_hi, inlay_mid = GLD_SPEC, GLD_HI
        plate_top = (18, 24, 32, 244)
        plate_mid = (22, 30, 39, 242)
        plate_bot = (16, 22, 30, 246)
    else:
        c_hi, c_warm, c_mid, c_dark = BRZ_HI, BRZ_WARM, BRZ_MID, BRZ_DARK
        inlay_hi, inlay_mid = JADE_HI, JADE_MID
        plate_top, plate_mid, plate_bot = BSL_TOP, BSL_MID, BSL_BOT

    def inside(x, y, inset=0, cut=3):
        lx, rx = x - inset, (w - 1 - inset) - x
        ty, by = y - inset, (h - 1 - inset) - y
        if lx < 0 or rx < 0 or ty < 0 or by < 0:
            return False
        return (lx + ty >= cut and rx + ty >= cut and lx + by >= cut and rx + by >= cut)

    for y in range(h):
        for x in range(w):
            if not inside(x, y, 0, 3):
                continue
            if not inside(x, y, 2, 3):
                px[x, y] = INK
            elif not inside(x, y, 4, 2):
                # Outer basalt-metal beveled rail (stretch-safe straight edges!)
                if y < 4 or x < 4:
                    px[x, y] = BSL_EDGE_HI if (y == 2 or x == 2) else BSL_EDGE_MID
                else:
                    px[x, y] = BSL_EDGE_LO if (y >= h - 3 or x >= w - 3) else BSL_EDGE_MID
            elif not inside(x, y, 6, 2):
                # Deep recessed inner shadow groove separating frame from plate
                px[x, y] = INK_INNER if (y < 6 or x < 6) else (42, 60, 64, 248)
            else:
                # Stretch-safe smooth vertical dark basalt stone plate
                if y < 14:
                    px[x, y] = plate_top
                elif y >= h - 14:
                    px[x, y] = plate_bot
                else:
                    px[x, y] = plate_mid

    # Chunky sculpted antique-bronze / gilded corner L-brackets strictly inside 16x16 fixed corners!
    for (cx, cy, sx, sy) in [(0, 0, 1, 1), (w - 1, 0, -1, 1), (0, h - 1, 1, -1), (w - 1, h - 1, -1, -1)]:
        is_top = sy == 1
        is_left = sx == 1
        for u in range(1, 15):
            for v in range(1, 6):
                if u + v < 4:
                    continue
                for (bx, by) in ((cx + sx * u, cy + sy * v), (cx + sx * v, cy + sy * u)):
                    if u == 1 or v == 1 or u == 14 or v == 5:
                        col = INK
                    elif (v == 2 and is_top) or (u == 2 and is_left):
                        col = c_hi if (is_top and is_left) else c_warm
                    elif v == 4 and not is_top:
                        col = c_dark
                    else:
                        col = c_warm if (is_top or is_left) else c_mid
                    put(px, w, h, bx, by, col)

        # Corner rivet clasp housing (u,v in 3..9) + ivory-jade corner stud
        for u in range(3, 10):
            for v in range(3, 10):
                bx, by = cx + sx * u, cy + sy * v
                if u == 9 or v == 9:
                    put(px, w, h, bx, by, INK)
                elif u in (5, 6) and v in (5, 6):
                    if u == 5 and v == 5 and (is_top or is_left):
                        put(px, w, h, bx, by, c_hi)
                    elif u == 6 and v == 6:
                        put(px, w, h, bx, by, INK)
                    else:
                        put(px, w, h, bx, by, c_dark)
                elif (u == 7 and v == 7) or (u == 8 and v == 7) or (u == 7 and v == 8):
                    put(px, w, h, bx, by, inlay_hi if (u == 7 and v == 7 and (is_top or is_left)) else inlay_mid)
                else:
                    put(px, w, h, bx, by, c_warm if (is_top or is_left) else c_mid)
        # Ivory-jade decorative inlay pin along bracket tail (still inside 16x16 corner!)
        put(px, w, h, cx + sx * 12, cy + sy * 3, inlay_hi if (is_top or is_left) else inlay_mid)
        put(px, w, h, cx + sx * 3, cy + sy * 12, inlay_hi if (is_top or is_left) else inlay_mid)
    return img


def make_hollow_frame(style):
    """64x64 (logical 32x32, border=6 -> 12 src px corners) crisp hollow-center 9-slice frame."""
    w, h = 64, 64
    img = Image.new("RGBA", (w, h), TRANSPARENT)
    px = img.load()

    if style == "guardian":
        hi, mid, lo, gem_hi, gem_mid = GRD_SPEC, GRD_HI, GRD_DARK, GRD_SPEC, GRD_MID
    elif style == "destruction":
        hi, mid, lo, gem_hi, gem_mid = DST_SPEC, DST_HI, DST_DARK, GLD_SPEC, DST_MID
    else:  # draft/card (antique bronze + emerald jade corners)
        hi, mid, lo, gem_hi, gem_mid = BRZ_HI, BRZ_WARM, BRZ_DARK, JADE_SPEC, JADE_MID

    for y in range(h):
        for x in range(w):
            dx, dy = min(x, w - 1 - x), min(y, h - 1 - y)
            if dx + dy < 2:
                continue
            if dx >= 6 and dy >= 6:
                continue  # Hollow center!
            if dx == 0 or dy == 0 or dx + dy == 2 or dx == 5 or dy == 5:
                px[x, y] = INK
            elif dx == 1 or dy == 1:
                px[x, y] = hi if (y == 1 or x == 1) else lo
            elif dx == 4 or dy == 4:
                px[x, y] = lo if (y == 4 or x == 4) else mid
            else:
                px[x, y] = mid

    # Sculpted corner gem clasps strictly inside 12x12 corners!
    for (cx, cy, sx, sy) in [(0, 0, 1, 1), (w - 1, 0, -1, 1), (0, h - 1, 1, -1), (w - 1, h - 1, -1, -1)]:
        is_tl = (sx == 1 and sy == 1)
        for u in range(1, 11):
            for v in range(1, 5):
                if u + v < 3:
                    continue
                for (bx, by) in ((cx + sx * u, cy + sy * v), (cx + sx * v, cy + sy * u)):
                    if u == 10:
                        put(px, w, h, bx, by, INK)
                    elif v == 1:
                        put(px, w, h, bx, by, hi if (sy == 1 or sx == 1) else mid)
                    elif v == 4:
                        put(px, w, h, bx, by, lo)
        # 4x4 corner gem inlay (u,v in 3..6)
        for u in range(3, 7):
            for v in range(3, 7):
                bx, by = cx + sx * u, cy + sy * v
                if u == 6 or v == 6:
                    put(px, w, h, bx, by, INK)
                elif u == 3 and v == 3:
                    put(px, w, h, bx, by, gem_hi if is_tl else hi)
                elif u <= 4 and v <= 4:
                    put(px, w, h, bx, by, gem_hi if (sy == 1) else gem_mid)
                else:
                    put(px, w, h, bx, by, gem_mid)
    return img


def make_subpanel(hover=False):
    """64x64 (logical 32x32, border=4 -> 8 src px corners) recessed dark basalt inner card/row."""
    w, h = 64, 64
    img = Image.new("RGBA", (w, h), TRANSPARENT)
    px = img.load()

    if hover:
        rim_hi = BRZ_HI
        rim_mid = BRZ_WARM
        rim_lo = BRZ_DARK
        fill_top = (35, 53, 59, 228)
        fill_mid = (31, 47, 53, 224)
        fill_bot = (25, 39, 45, 232)
        corner_dot = JADE_HI
    else:
        rim_hi = (68, 92, 94, 240)
        rim_mid = (46, 63, 66, 234)
        rim_lo = (26, 37, 42, 240)
        fill_top = (15, 23, 28, 218)
        fill_mid = (19, 28, 34, 212)
        fill_bot = (22, 33, 39, 220)
        corner_dot = BRZ_WARM

    for y in range(h):
        for x in range(w):
            dx, dy = min(x, w - 1 - x), min(y, h - 1 - y)
            if dx + dy < 2:
                continue
            if dx == 0 or dy == 0 or dx + dy == 2:
                px[x, y] = INK
            elif dx == 1 or dy == 1:
                px[x, y] = rim_hi if (y == 1 or x == 1) else rim_lo
            elif dx == 2 or dy == 2:
                px[x, y] = INK_INNER if (y == 2 or x == 2) else rim_mid
            else:
                px[x, y] = fill_top if y < 8 else fill_bot if y >= h - 8 else fill_mid

    for cx, cy in [(2, 2), (w - 3, 2), (2, h - 3), (w - 3, h - 3)]:
        put(px, w, h, cx, cy, corner_dot if cy == 2 else rim_mid)
    return img


def make_button(style):
    """80x40 (logical 40x20, border=5 -> 10 src px corners) crisp MYRIAD pixel-art button."""
    w, h = 80, 40
    img = Image.new("RGBA", (w, h), TRANSPARENT)
    px = img.load()

    if style == "primary":
        rim_hi, rim_mid, rim_lo = BRZ_HI, BRZ_WARM, BRZ_DARK
        body_spec = (82, 160, 138, 255)
        body_top = (46, 108, 96, 255)
        body_mid = (33, 82, 76, 255)
        body_bot = (20, 52, 52, 255)
        corner_hi, corner_mid, corner_lo = GLD_SPEC, GLD_HI, GLD_DARK
        stud = JADE_SPEC
    elif style == "primary_hover":
        rim_hi, rim_mid, rim_lo = GLD_SPEC, GLD_HI, GLD_DARK
        body_spec = (144, 224, 194, 255)
        body_top = (68, 152, 132, 255)
        body_mid = (48, 118, 104, 255)
        body_bot = (28, 74, 68, 255)
        corner_hi, corner_mid, corner_lo = GLD_SPEC, GLD_HI, GLD_MID
        stud = (255, 254, 236, 255)
    elif style == "hover":
        rim_hi, rim_mid, rim_lo = BRZ_HI, BRZ_WARM, BRZ_DARK
        body_spec = (114, 158, 150, 255)
        body_top = (58, 90, 92, 255)
        body_mid = (42, 68, 74, 255)
        body_bot = (26, 44, 50, 255)
        corner_hi, corner_mid, corner_lo = GLD_SPEC, BRZ_HI, BRZ_DARK
        stud = JADE_SPEC
    elif style == "disabled":
        rim_hi, rim_mid, rim_lo = (74, 84, 88, 232), (54, 62, 66, 232), (34, 40, 44, 232)
        body_spec = (52, 62, 66, 224)
        body_top = (36, 44, 48, 224)
        body_mid = (30, 37, 41, 224)
        body_bot = (23, 29, 33, 228)
        corner_hi, corner_mid, corner_lo = (76, 86, 90, 232), (56, 64, 68, 232), (34, 40, 44, 232)
        stud = (84, 94, 98, 224)
    else:
        rim_hi, rim_mid, rim_lo = (122, 142, 136, 255), (78, 98, 96, 255), (38, 50, 52, 255)
        body_spec = (72, 100, 102, 255)
        body_top = (38, 56, 62, 255)
        body_mid = (29, 44, 50, 255)
        body_bot = (19, 30, 36, 255)
        corner_hi, corner_mid, corner_lo = BRZ_HI, BRZ_WARM, BRZ_DARK
        stud = JADE_MID

    for y in range(h):
        for x in range(w):
            dx, dy = min(x, w - 1 - x), min(y, h - 1 - y)
            if dx + dy < 2:
                continue
            if dx == 0 or dy == 0 or dx + dy == 2:
                px[x, y] = INK
            elif dx == 1 or dy == 1:
                px[x, y] = rim_hi if (y == 1 or x == 1) else rim_lo
            elif dx == 2 or dy == 2:
                px[x, y] = rim_mid if (y == 2 or x == 2) else rim_lo
            elif dx == 3 or dy == 3:
                px[x, y] = body_spec if (y == 3) else body_bot if (y == h - 4) else (body_top if x == 3 else body_bot)
            else:
                t = (y - 4) / max(1.0, float(h - 9))
                if y == 4:
                    px[x, y] = body_spec
                elif t < 0.35:
                    px[x, y] = body_top
                elif t < 0.78:
                    px[x, y] = body_mid
                else:
                    px[x, y] = body_bot

    for (cx, cy, sx, sy) in [(0, 0, 1, 1), (w - 1, 0, -1, 1), (0, h - 1, 1, -1), (w - 1, h - 1, -1, -1)]:
        is_top = sy == 1
        is_left = sx == 1
        for u in range(1, 8):
            put(px, w, h, cx + sx * u, cy + sy * 1, corner_hi if (is_top and is_left) else corner_mid if is_top else corner_lo)
            put(px, w, h, cx + sx * 1, cy + sy * u, corner_hi if (is_top and is_left) else corner_mid if is_left else corner_lo)
            if u < 6:
                put(px, w, h, cx + sx * u, cy + sy * 2, corner_mid if (is_top or is_left) else corner_lo)
                put(px, w, h, cx + sx * 2, cy + sy * u, corner_mid if (is_top or is_left) else corner_lo)
        put(px, w, h, cx + sx * 3, cy + sy * 3, stud if (is_top or is_left) else corner_lo)
        put(px, w, h, cx + sx * 8, cy + sy * 1, INK)
        put(px, w, h, cx + sx * 1, cy + sy * 8, INK)
    return img


def make_toggle(state):
    """48x24 (logical 24x12 GUI px) sculpted MYRIAD chamfered jade/bronze toggle switch."""
    w, h = 48, 24
    img = Image.new("RGBA", (w, h), TRANSPARENT)
    px = img.load()
    on = state == "on"
    disabled = state == "disabled"

    # 1. Chamfered recessed track
    rim_hi = (70, 82, 86, 230) if disabled else (JADE_HI if on else (88, 108, 110, 255))
    rim_lo = (34, 42, 46, 230) if disabled else (JADE_DARK if on else (32, 44, 48, 255))
    well_top = (28, 34, 38, 230) if disabled else ((34, 96, 82, 255) if on else (16, 24, 30, 255))
    well_mid = (34, 42, 46, 230) if disabled else ((48, 134, 112, 255) if on else (22, 33, 40, 255))
    well_bot = (24, 30, 34, 230) if disabled else ((26, 74, 66, 255) if on else (28, 42, 49, 255))

    for y in range(h):
        for x in range(w):
            dx, dy = min(x, w - 1 - x), min(y, h - 1 - y)
            if dx + dy < 2:
                continue
            if dx == 0 or dy == 0 or dx + dy == 2:
                px[x, y] = INK
            elif dx == 1 or dy == 1:
                px[x, y] = rim_hi if (y == 1 or x == 1) else rim_lo
            elif y <= 3:
                px[x, y] = well_top
            elif y >= h - 4:
                px[x, y] = well_bot
            else:
                px[x, y] = well_mid

    # Tiny jade indicator pip on left side when ON
    if on and not disabled:
        for y in range(8, 16):
            put(px, w, h, 9, y, JADE_SPEC if y < 11 else JADE_HI)
            put(px, w, h, 10, y, JADE_HI)

    # 2. Sculpted metallic square-beveled slider knob (18x18 inside track)
    kx0 = 26 if on else 4
    ky0 = 3
    kw, kh = 18, 18
    k_spec = (130, 142, 146, 255) if disabled else (GLD_SPEC if on else (178, 198, 196, 255))
    k_hi = (108, 118, 122, 255) if disabled else (BRZ_HI if on else (136, 156, 156, 255))
    k_mid = (84, 94, 98, 255) if disabled else (BRZ_WARM if on else (96, 116, 118, 255))
    k_lo = (48, 56, 60, 255) if disabled else (BRZ_DARK if on else (52, 68, 72, 255))

    for y in range(kh):
        for x in range(kw):
            dx, dy = min(x, kw - 1 - x), min(y, kh - 1 - y)
            if dx + dy < 1:
                continue
            gx, gy = kx0 + x, ky0 + y
            if dx == 0 or dy == 0:
                px[gx, gy] = INK
            elif y == 1 or x == 1:
                px[gx, gy] = k_spec if (x <= 8 and y <= 8) else k_hi
            elif y == kh - 2 or x == kw - 2:
                px[gx, gy] = k_lo
            else:
                # Subtle vertical center grip groove on knob
                if x in (8, 9) and 5 <= y <= kh - 6:
                    px[gx, gy] = k_lo if x == 8 else k_spec
                else:
                    px[gx, gy] = k_hi if y < 6 else k_mid
    return img


def make_slider_track():
    """64x20 (logical 32x10, border=3) recessed basalt-bronze slider channel."""
    w, h = 64, 20
    img = Image.new("RGBA", (w, h), TRANSPARENT)
    px = img.load()
    for y in range(h):
        for x in range(w):
            dx, dy = min(x, w - 1 - x), min(y, h - 1 - y)
            if dx + dy < 1:
                continue
            if dx == 0 or dy == 0:
                px[x, y] = INK
            elif dx == 1 or dy == 1:
                px[x, y] = BRZ_WARM if (y == 1 or x == 1) else BRZ_DARK
            elif y <= 3:
                px[x, y] = (12, 18, 24, 255)
            elif y >= h - 3:
                px[x, y] = (32, 46, 54, 255)
            else:
                px[x, y] = (20, 29, 36, 255)
    return img


def make_slider_thumb(hover=False):
    """16x32 (logical 8x16 GUI px) sculpted bronze-gold slider handle."""
    w, h = 16, 32
    img = Image.new("RGBA", (w, h), TRANSPARENT)
    px = img.load()
    hi = GLD_SPEC if hover else BRZ_HI
    mid = GLD_HI if hover else BRZ_WARM
    lo = GLD_DARK if hover else BRZ_DARK
    gem = JADE_SPEC if hover else JADE_HI
    for y in range(h):
        for x in range(w):
            dx, dy = min(x, w - 1 - x), min(y, h - 1 - y)
            if dx + dy < 2:
                continue
            if dx == 0 or dy == 0 or dx + dy == 2:
                px[x, y] = INK
            elif dx == 1 or dy == 1:
                px[x, y] = hi if (y <= h // 2 or x == 1) else lo
            elif dx == 2 or dy == 2:
                px[x, y] = mid if (y < h - 3) else lo
            else:
                px[x, y] = hi if y < 8 else mid if y < h - 8 else lo
    # Center jade gem pip
    for y in range(13, 19):
        for x in range(6, 10):
            put(px, w, h, x, y, gem if (y < 16 and x < 8) else JADE_MID)
    return img


def build_all():
    save_nine_slice("lobby/panel", make_panel(draft=False), 32, 32, 8)
    save_nine_slice("draft/panel", make_panel(draft=True), 32, 32, 8)
    save_nine_slice("draft/card", make_hollow_frame("card"), 32, 32, 6)
    save_nine_slice("match/guardian_frame", make_hollow_frame("guardian"), 32, 32, 6)
    save_nine_slice("match/destruction_frame", make_hollow_frame("destruction"), 32, 32, 6)
    save_nine_slice("match/subpanel", make_subpanel(hover=False), 32, 32, 4)
    save_nine_slice("match/subpanel_hover", make_subpanel(hover=True), 32, 32, 4)
    save_nine_slice("match/button", make_button("normal"), 40, 20, 5)
    save_nine_slice("match/button_hover", make_button("hover"), 40, 20, 5)
    save_nine_slice("match/button_disabled", make_button("disabled"), 40, 20, 5)
    save_nine_slice("match/button_primary", make_button("primary"), 40, 20, 5)
    save_nine_slice("match/button_primary_hover", make_button("primary_hover"), 40, 20, 5)
    save_sprite("match/toggle_on", make_toggle("on"))
    save_sprite("match/toggle_off", make_toggle("off"))
    save_sprite("match/toggle_disabled", make_toggle("disabled"))
    save_nine_slice("match/slider_track", make_slider_track(), 32, 10, 3)
    save_sprite("match/slider_thumb", make_slider_thumb(hover=False))
    save_sprite("match/slider_thumb_hover", make_slider_thumb(hover=True))
    print("Rebuilt all 18 crisp MYRIAD 2:1 menu UI sprites.")


if __name__ == "__main__":
    build_all()
