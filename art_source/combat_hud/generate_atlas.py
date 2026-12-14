"""Rebuild the 1024px MYRIAD combat HUD & team card atlas with Pillow.

Faithfully realizes art_source/combat_hud/concept.png at crisp native pixel resolution:
- Matte blue-green basalt stone plate with subtle ordered grain
- Oxidized antique-bronze corner L-brackets with rivets and top-left 45-deg brass speculars
- Minimal ivory-jade inlays and carved stone portrait/skill/ultimate 9-slice frames
- Compact Team Status HUD card frames (normal / low HP / spectate / fallen)
- Native 16x16 pixel-art status glyphs (lock, mana drop, charge, recast, control, ancient coin)
"""
from pathlib import Path
from PIL import Image, ImageColor, ImageDraw

ROOT = Path(__file__).resolve().parents[2]
OUTPUT = ROOT / "src/main/resources/assets/myriad/textures/gui/combat_hud.png"

TRANSPARENT = (0, 0, 0, 0)
INK = (10, 16, 20, 255)            # #0A1014 crisp outer contour
BASALT_DEEP = (20, 30, 34, 246)    # #141E22
BASALT_MID = (28, 40, 44, 244)     # #1C282C
BASALT_GRAIN = (33, 47, 52, 244)   # #212F34
BASALT_EDGE_HI = (82, 106, 105, 255)
BASALT_EDGE_MID = (56, 73, 74, 255)
BASALT_EDGE_LO = (34, 46, 48, 255)

BRZ_DARK = (74, 56, 38, 255)
BRZ_MID = (138, 108, 72, 255)
BRZ_WARM = (188, 152, 100, 255)
BRZ_HI = (232, 206, 152, 255)

GLD_DARK = (118, 78, 26, 255)
GLD_MID = (196, 152, 64, 255)
GLD_HI = (248, 218, 134, 255)
GLD_SPEC = (255, 246, 204, 255)

JADE_DARK = (72, 110, 101, 255)
JADE_MID = (138, 182, 168, 255)
JADE_HI = (202, 228, 216, 255)

READY_DARK = (58, 130, 106, 255)
READY_MID = (132, 204, 173, 255)
READY_HI = (206, 246, 224, 255)

CRIMSON_DARK = (122, 34, 48, 255)
CRIMSON_MID = (208, 92, 106, 255)
CRIMSON_HI = (248, 166, 172, 255)
CRIMSON_SPEC = (255, 224, 224, 255)


def rgba(hex_color, alpha=255):
    r, g, b = ImageColor.getrgb(hex_color)
    return (r, g, b, alpha)


def put(px, w, h, x, y, c):
    if 0 <= x < w and 0 <= y < h:
        px[x, y] = c


def panel(low_health=False):
    """128x64 native 2:1 panel (9-slice src=16, dst=8 GUI px).

    Corner antique-bronze brackets stay within 10 src px (5 GUI px) so content at GAP=6 is clear.
    """
    w, h = 128, 64
    img = Image.new("RGBA", (w, h), TRANSPARENT)
    px = img.load()

    def inside(x, y, inset=0, cut=3):
        lx, rx = x - inset, (w - 1 - inset) - x
        ty, by = y - inset, (h - 1 - inset) - y
        if lx < 0 or rx < 0 or ty < 0 or by < 0:
            return False
        return (lx + ty >= cut and rx + ty >= cut and lx + by >= cut and rx + by >= cut)

    if low_health:
        # Glowing crimson outer warning rim + corner brackets
        for y in range(h):
            for x in range(w):
                if not inside(x, y, 0, 3):
                    continue
                if not inside(x, y, 2, 3):
                    px[x, y] = CRIMSON_HI if (y < 3 or x < 3) else CRIMSON_MID
                elif not inside(x, y, 4, 2):
                    px[x, y] = (208, 92, 106, 120)
        # Sculpted crimson corner bracket highlights (stay within 10px of corners)
        for cx, cy, sx, sy in [(0, 0, 1, 1), (w - 1, 0, -1, 1), (0, h - 1, 1, -1), (w - 1, h - 1, -1, -1)]:
            for t in range(2, 11):
                for d in range(1, 5):
                    put(px, w, h, cx + sx * t, cy + sy * d, CRIMSON_HI if d <= 2 else CRIMSON_MID)
                    put(px, w, h, cx + sx * d, cy + sy * t, CRIMSON_HI if d <= 2 else CRIMSON_MID)
            # Rivet glint
            put(px, w, h, cx + sx * 4, cy + sy * 4, CRIMSON_SPEC)
            put(px, w, h, cx + sx * 5, cy + sy * 4, CRIMSON_SPEC)
            put(px, w, h, cx + sx * 4, cy + sy * 5, CRIMSON_SPEC)
        return img

    # Normal 玄石 + 古青铜 panel
    for y in range(h):
        for x in range(w):
            if not inside(x, y, 0, 3):
                continue
            if not inside(x, y, 2, 3):
                px[x, y] = INK
            elif not inside(x, y, 4, 2):
                # Beveled oxidized slate-stone rim (top-left lit)
                if y < 4 or x < 4:
                    px[x, y] = BASALT_EDGE_HI if (y == 2 or x == 2) else BASALT_EDGE_MID
                else:
                    px[x, y] = BASALT_EDGE_LO if (y >= h - 3 or x >= w - 3) else BASALT_EDGE_MID
            elif not inside(x, y, 6, 2):
                # Recessed inner dark groove separating rail from plate
                px[x, y] = (14, 22, 25, 250) if (y < 6 or x < 6) else (38, 52, 54, 248)
            else:
                # Quiet stretch-safe vertical matte basalt plate (zero stretched dots!)
                if y <= 8:
                    px[x, y] = BASALT_DEEP
                elif y >= h - 9:
                    px[x, y] = (23, 33, 37, 246)
                else:
                    px[x, y] = BASALT_MID

    # Subtle ivory-jade corner trim inlays strictly inside fixed corner bands (never stretched!)
    for ix in (13, 14, w - 15, w - 14):
        put(px, w, h, ix, 3, JADE_HI if ix < 20 else JADE_MID)
        put(px, w, h, ix, h - 4, JADE_DARK)

    # Chunky oxidized antique-bronze corner L-brackets with rivets (matching concept.png!)
    # Each bracket extends 12 src px (6 GUI px) along edges, thickness 5 src px (2.5 GUI px)
    # and steps inward at the very corner (0..8, 0..8) leaving (10..15, 10..15) completely clean!
    for idx, (cx, cy, sx, sy) in enumerate([
        (0, 0, 1, 1),          # Top-left (brightest catchlight)
        (w - 1, 0, -1, 1),     # Top-right
        (0, h - 1, 1, -1),     # Bottom-left
        (w - 1, h - 1, -1, -1) # Bottom-right (coolest shadow)
    ]):
        is_top = sy == 1
        is_left = sx == 1
        for u in range(1, 13):
            for v in range(1, 6):
                if u + v < 4:
                    continue
                # Horizontal & vertical bracket arms
                for (bx, by) in ((cx + sx * u, cy + sy * v), (cx + sx * v, cy + sy * u)):
                    if u == 1 or v == 1 or u == 12 or v == 5:
                        c = INK
                    elif (v == 2 and is_top) or (u == 2 and is_left):
                        c = BRZ_HI if (is_top and is_left) else BRZ_WARM
                    elif v == 4 and not is_top:
                        c = BRZ_DARK
                    else:
                        c = BRZ_WARM if (is_top or is_left) else BRZ_MID
                    put(px, w, h, bx, by, c)
        # Inner corner square housing for bronze rivet (u,v in 3..8)
        for u in range(3, 9):
            for v in range(3, 9):
                bx, by = cx + sx * u, cy + sy * v
                if u == 8 or v == 8:
                    put(px, w, h, bx, by, INK)
                elif u in (5, 6) and v in (5, 6):
                    # Sculpted dark-ringed rivet with top-left specular dot
                    if (u == 5 and v == 5 and is_left and is_top) or (u == 6 and v == 5 and not is_left and is_top):
                        put(px, w, h, bx, by, BRZ_HI)
                    elif (u == 5 and v == 6) or (u == 6 and v == 6):
                        put(px, w, h, bx, by, INK)
                    else:
                        put(px, w, h, bx, by, BRZ_DARK)
                elif u == 7 and v == 7:
                    # Tiny ivory-jade corner stud (signature MYRIAD touch)
                    put(px, w, h, bx, by, JADE_HI if (is_top or is_left) else JADE_MID)
                else:
                    put(px, w, h, bx, by, BRZ_WARM if (u < 6 and v < 6) else BRZ_MID)
    return img


def team_card(style="normal"):
    """96x48 compact 2:1 basalt-and-bronze card frame for TeamHudOverlay (9-slice src=8, dst=4)."""
    w, h = 96, 48
    img = Image.new("RGBA", (w, h), TRANSPARENT)
    px = img.load()

    if style == "dead":
        edge_hi = (84, 96, 102, 255)
        edge_mid = (60, 70, 76, 255)
        edge_lo = (40, 48, 54, 255)
        plate = (18, 24, 29, 224)
        plate_g = (22, 30, 36, 224)
        brz_hi, brz_mid, brz_lo = edge_hi, edge_mid, edge_lo
        inlay = edge_hi
    elif style == "low":
        edge_hi = CRIMSON_HI
        edge_mid = CRIMSON_MID
        edge_lo = CRIMSON_DARK
        plate = (34, 24, 29, 240)
        plate_g = (42, 28, 34, 240)
        brz_hi, brz_mid, brz_lo = CRIMSON_SPEC, CRIMSON_HI, CRIMSON_DARK
        inlay = CRIMSON_SPEC
    elif style == "spectate":
        edge_hi = GLD_SPEC
        edge_mid = GLD_HI
        edge_lo = GLD_DARK
        plate = (28, 38, 42, 244)
        plate_g = (34, 46, 50, 244)
        brz_hi, brz_mid, brz_lo = GLD_SPEC, GLD_HI, GLD_DARK
        inlay = GLD_SPEC
    else:
        edge_hi = BASALT_EDGE_HI
        edge_mid = BASALT_EDGE_MID
        edge_lo = BASALT_EDGE_LO
        plate = (24, 36, 41, 238)
        plate_g = (29, 43, 49, 238)
        brz_hi, brz_mid, brz_lo = BRZ_HI, BRZ_WARM, BRZ_DARK
        inlay = JADE_HI

    for y in range(h):
        for x in range(w):
            dx = min(x, w - 1 - x)
            dy = min(y, h - 1 - y)
            if dx + dy < 2:
                continue
            if dx == 0 or dy == 0 or dx + dy == 2:
                px[x, y] = INK
            elif dx == 1 or dy == 1:
                # 1-texel crisp beveled frame
                px[x, y] = edge_hi if (y == 1 or x == 1) else edge_lo
            elif dx == 2 or dy == 2:
                px[x, y] = (14, 22, 26, 242) if (y == 2 or x == 2) else edge_mid
            else:
                # Stretch-safe subtle vertical basalt shade (zero stretched dots!)
                px[x, y] = plate_g if y >= h - 8 else plate

    # Compact antique-bronze corner tabs (within 6 src px = 3 GUI px, clear of 2px interior!)
    for cx, cy, sx, sy in [(0, 0, 1, 1), (w - 1, 0, -1, 1), (0, h - 1, 1, -1), (w - 1, h - 1, -1, -1)]:
        is_tl = (sx == 1 and sy == 1)
        for u in range(1, 7):
            put(px, w, h, cx + sx * u, cy + sy * 1, brz_hi if (is_tl or sy == 1) else brz_mid)
            put(px, w, h, cx + sx * 1, cy + sy * u, brz_hi if (is_tl or sx == 1) else brz_mid)
        put(px, w, h, cx + sx * 2, cy + sy * 2, inlay if is_tl else brz_mid)
        put(px, w, h, cx + sx * 7, cy + sy * 1, brz_lo)
        put(px, w, h, cx + sx * 1, cy + sy * 7, brz_lo)
    return img


def slot_frame(style):
    """32x32 native 9-slice frame (srcCorner=8, dstCorner=4 GUI px) with hollow center.

    Scales crisply to 20x20, 24x24, 26x26, and 34x34 without distorting border thickness!
    """
    w, h = 32, 32
    img = Image.new("RGBA", (w, h), TRANSPARENT)
    px = img.load()

    if style == "ready":
        # Hollow luminous jade-emerald ready highlight outline
        for y in range(h):
            for x in range(w):
                dx, dy = min(x, w - 1 - x), min(y, h - 1 - y)
                if dx + dy < 2:
                    continue
                if dx < 2 or dy < 2:
                    if dx == 0 or dy == 0:
                        px[x, y] = READY_HI if (x < 10 or y < 10) else READY_MID
                    else:
                        px[x, y] = READY_MID if (x < w - 2 and y < h - 2) else READY_DARK
        # Corner luminous stepped chevrons
        for cx, cy, sx, sy in [(0, 0, 1, 1), (w - 1, 0, -1, 1), (0, h - 1, 1, -1), (w - 1, h - 1, -1, -1)]:
            for t in range(1, 6):
                put(px, w, h, cx + sx * t, cy + sy * 0, READY_HI)
                put(px, w, h, cx + sx * 0, cy + sy * t, READY_HI)
            put(px, w, h, cx + sx * 2, cy + sy * 2, READY_HI)
        return img

    if style == "portrait":
        hi, mid, lo, accent = BRZ_HI, BRZ_WARM, BRZ_DARK, JADE_HI
    elif style == "ultimate":
        hi, mid, lo, accent = GLD_SPEC, GLD_HI, GLD_DARK, GLD_SPEC
    else:  # ordinary skill
        hi, mid, lo, accent = BASALT_EDGE_HI, BASALT_EDGE_MID, BASALT_EDGE_LO, JADE_MID

    for y in range(h):
        for x in range(w):
            dx, dy = min(x, w - 1 - x), min(y, h - 1 - y)
            if dx + dy < 2:
                continue
            if dx >= 4 and dy >= 4:
                continue  # Hollow interior (2 GUI px frame thickness)
            if dx == 0 or dy == 0 or dx + dy == 2:
                px[x, y] = INK
            elif dx == 3 or dy == 3:
                # Crisp dark recessed inner bevel
                px[x, y] = INK if (y == 3 or x == 3) else (22, 32, 36, 200)
            elif dx == 1 or dy == 1:
                px[x, y] = hi if (y == 1 or x == 1) else lo
            else:
                px[x, y] = mid

    # Stepped corner notches & rivets inside the 8x8 corner slices
    for cx, cy, sx, sy in [(0, 0, 1, 1), (w - 1, 0, -1, 1), (0, h - 1, 1, -1), (w - 1, h - 1, -1, -1)]:
        is_tl = (sx == 1 and sy == 1)
        put(px, w, h, cx + sx * 2, cy + sy * 2, accent if is_tl else hi)
        if style in ("portrait", "ultimate"):
            # Stepped brass/jade corner clasp extending 6 src px
            for t in range(2, 7):
                put(px, w, h, cx + sx * t, cy + sy * 1, hi if (sy == 1) else mid)
                put(px, w, h, cx + sx * 1, cy + sy * t, hi if (sx == 1) else mid)
            put(px, w, h, cx + sx * 7, cy + sy * 1, lo)
            put(px, w, h, cx + sx * 1, cy + sy * 7, lo)
            put(px, w, h, cx + sx * 3, cy + sy * 3, accent if (sy == 1) else mid)
    return img


def level_plate():
    """68x22 (34x11 GUI px) carved stone-and-bronze level nameplate beneath portrait."""
    w, h = 68, 22
    img = Image.new("RGBA", (w, h), TRANSPARENT)
    px = img.load()
    for y in range(h):
        for x in range(w):
            dx, dy = min(x, w - 1 - x), min(y, h - 1 - y)
            if dx + dy < 2:
                continue
            if dx == 0 or dy == 0 or dx + dy == 2:
                px[x, y] = INK
            elif dx == 1 or dy == 1:
                px[x, y] = BRZ_WARM if (y == 1 or x == 1) else BRZ_DARK
            elif dx == 2 or dy == 2:
                px[x, y] = (14, 20, 24, 255)
            else:
                px[x, y] = (20, 30, 35, 245) if y < h - 3 else (27, 39, 45, 245)
    # Corner brass studs
    for cx, cy in [(2, 2), (w - 3, 2), (2, h - 3), (w - 3, h - 3)]:
        put(px, w, h, cx, cy, BRZ_HI if cy == 2 else BRZ_MID)
    return img


def legacy_track(height):
    """Upgraded basalt-bronze track at legacy coordinates for backward compatibility."""
    img = Image.new("RGBA", (16, height), TRANSPARENT)
    px = img.load()
    for y in range(height):
        for x in range(16):
            if min(x, 15 - x) + min(y, height - 1 - y) < 1:
                continue
            if x == 0 or x == 15 or y == 0 or y == height - 1:
                px[x, y] = INK
            elif x == 1 or x == 14 or y == 1 or y == height - 2:
                px[x, y] = BRZ_WARM if (y == 1 or x == 1) else BASALT_EDGE_LO
            elif y == 2:
                px[x, y] = (14, 21, 27, 255)
            elif y == height - 3:
                px[x, y] = (35, 49, 58, 255)
            else:
                px[x, y] = (22, 31, 39, 255)
    return img


def legacy_shield():
    """Upgraded 16x16 warm ochre-gold diagonal shield tile at legacy coordinates."""
    img = Image.new("RGBA", (16, 16), TRANSPARENT)
    px = img.load()
    colors = ["#F5D88B", "#DFB054", "#C48E3C", "#966328", "#69421B", "#543314", "#69421B", "#B47E34"]
    for y in range(16):
        for x in range(16):
            c = rgba(colors[(x + y) % 8])
            if y < 2:
                c = tuple(min(255, c[i] + 24) if i < 3 else 255 for i in range(4))
            elif y >= 14:
                c = tuple(max(0, c[i] - 28) if i < 3 else 255 for i in range(4))
            px[x, y] = c
    return img


def glyph16(rows, palette_hex):
    """Render a native 16x16 crisp pixel-art icon directly (no 2x blocky upscaling!)."""
    palette = {".": TRANSPARENT, "o": INK}
    for k, v in palette_hex.items():
        palette[k] = rgba(v)
    img = Image.new("RGBA", (16, 16), TRANSPARENT)
    px = img.load()
    for y, row in enumerate(rows):
        for x, ch in enumerate(row):
            px[x, y] = palette[ch]
    return img


def build_atlas():
    atlas = Image.new("RGBA", (1024, 1024), TRANSPARENT)

    # Panels (existing coords)
    atlas.paste(panel(low_health=False), (16, 16))
    atlas.paste(panel(low_health=True), (160, 16))

    # NEW Team Status HUD Card Frames (96x48 each)
    atlas.paste(team_card("normal"), (304, 16))
    atlas.paste(team_card("low"), (416, 16))
    atlas.paste(team_card("spectate"), (528, 16))
    atlas.paste(team_card("dead"), (640, 16))

    # 9-slice Portrait / Skill / Ultimate / Ready Frames (existing coords)
    atlas.paste(slot_frame("portrait"), (16, 96))
    atlas.paste(slot_frame("skill"), (64, 96))
    atlas.paste(slot_frame("ultimate"), (112, 96))
    atlas.paste(slot_frame("ready"), (160, 96))

    # NEW Portrait Level Nameplate (68x22)
    atlas.paste(level_plate(), (208, 96))

    # Upgraded legacy tracks & shield
    for y, height in [(160, 16), (192, 12), (224, 8), (248, 8)]:
        atlas.paste(legacy_track(height), (16, y))
    atlas.paste(legacy_shield(), (64, 160))

    # Native 16x16 pixel-art status glyphs (existing coords at y=288)
    icons = [
        # Lock (sculpted iron-silver padlock)
        (16, {"d": "#6A7578", "m": "#A8B0AD", "h": "#E2E6DC", "w": "#FFFFFF", "k": "#222B30"}, [
            ".....oooooo.....",
            "....ohhhhhmo....",
            "...ohmmoommmo...",
            "...ohmo..omdo...",
            "...ohmo..omdo...",
            "...ohmo..omdo...",
            "..oohmooommdoo..",
            ".ohwhhhhhhhhhmo.",
            ".ohmmmmmmmmmmmo.",
            ".ohmmmokkmmmmdo.",
            ".ohmmmokkmmmmdo.",
            ".ohmmmmkkmmmmdo.",
            ".ohmmmmkkmmmmdo.",
            ".omdddddddddddo.",
            "..oooooooooooo..",
            "................",
        ]),
        # Mana drop (faceted ice-blue teardrop)
        (48, {"d": "#276C9C", "m": "#55B3EB", "h": "#A4E6FF", "w": "#F0FDFF"}, [
            ".......oo.......",
            "......ohmo......",
            "......ohmo......",
            ".....ohhmmo.....",
            "....ohwhmmmo....",
            "....ohwhmmmo....",
            "...ohwhhmmmdo...",
            "...ohhhmmmmdo...",
            "..ohhhmmmmmdoo..",
            "..ohhhmmmmmdmo..",
            "..ohmmmmmmddmo..",
            "...ommmmmdddo...",
            "...ommdddddo....",
            "....odddddo.....",
            ".....ooooo......",
            "................",
        ]),
        # Charge pip (jade diamond crystal)
        (80, {"d": "#3C7D68", "m": "#78C9A8", "h": "#B9F2D4", "w": "#F2FFF8"}, [
            "................",
            ".......oo.......",
            "......ohho......",
            ".....ohwhmo.....",
            "....ohwhmmmo....",
            "...ohwhhmmmdo...",
            "..ohhhmmmmmdmo..",
            "..ohmmmmmddddo..",
            "...ommmmddddo...",
            "....ommmdddo....",
            ".....omdddo.....",
            "......oddo......",
            ".......oo.......",
            "................",
            "................",
            "................",
        ]),
        # Recast double chevron (luminous amethyst arrows)
        (112, {"d": "#6C4C9E", "m": "#AD8CE0", "h": "#E2CCFF", "w": "#FAF2FF"}, [
            "................",
            "..ooo....ooo....",
            ".ohwmo..ohwmo...",
            ".oohwmo.oohwmo..",
            "..oohwmo.oohwmo.",
            "...oohwmo.oohwmo",
            "....oohmo..oohmo",
            "....oomdo..oomdo",
            "...oomdo..oomdo.",
            "..oomdo..oomdo..",
            ".oomdo..oomdo...",
            ".oodo...oodo....",
            "..oo.....oo.....",
            "................",
            "................",
            "................",
        ]),
        # Control seal (sculpted coral-amber hex/shatter mark)
        (144, {"d": "#964038", "m": "#DF7C6E", "h": "#FFC4A8", "w": "#FFF0DE"}, [
            "......oooo......",
            "....oohhhhoo....",
            "...ohwhmmmdoo...",
            "..ohwhmommmdmo..",
            ".ohwhmooooomdmo.",
            ".ohhmmo..oomdmo.",
            "ohhhmo.oo.omddmo",
            "ohhmo.o..o.omddo",
            "ohmmo.o..o.omddo",
            "ommdmo.oo.omdddo",
            ".ommdmo..omdddo.",
            ".omddmooooodddo.",
            "..omddmommdddo..",
            "...ooddddddoo...",
            "....oooooooo....",
            "................",
        ]),
        # Gold coin (symmetric circular antique MYRIAD square-hole coin!)
        (176, {"d": "#85551B", "m": "#D49B44", "h": "#F5D07E", "w": "#FFF6C8"}, [
            "....oooooooo....",
            "..oohwhhhhhhoo..",
            ".ohwhhmmmmmmmdo.",
            ".ohhhmmmmmmmmdo.",
            "ohhhmmmmmmmmdddo",
            "ohhmmoooooommddo",
            "ohhmmo....ommddo",
            "ohhmmo....ommddo",
            "ohmmmo....omdddo",
            "ohmmmo....omdddo",
            "ommmmoooooomdddo",
            "ommmmmmmmmmddddo",
            ".ommmmmmmmddddo.",
            ".omdddddddddddo.",
            "..oodddddddddo..",
            "....oooooooo....",
        ]),
    ]
    for x, palette_hex, rows in icons:
        atlas.paste(glyph16(rows, palette_hex), (x, 288))

    return atlas


if __name__ == "__main__":
    OUTPUT.parent.mkdir(parents=True, exist_ok=True)
    build_atlas().save(OUTPUT, optimize=True)
    print(f"Wrote {OUTPUT}")
