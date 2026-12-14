"""Rebuild the 512x256 MYRIAD unified health & resource bar pixel-art atlas.

Material language: Xuan-stone dark basalt (#0A1014 / #172128), oxidized antique bronze
(#543F28 -> #C4A26B -> #ECD49E), ivory-jade accents (#84B3A4 / #C6DFD2), and amethyst
astrolabe prisms (#5E2894 -> #A751E4 -> #FFF0FF) under a strict top-left 45-deg light source.

All slices are authored at exact 2:1 texel-to-GUI-pixel density with nearest-neighbor
sampling (health_bars.png.mcmeta sets blur=false) and >=8px transparent gutters.
"""
from pathlib import Path
from PIL import Image, ImageColor

ROOT = Path(__file__).resolve().parents[2]
OUTPUT = ROOT / "src/main/resources/assets/myriad/textures/gui/health_bars.png"

# Core structural palette (hue-shifted darks -> cool slate/ink, lights -> warm brass/ivory)
TRANSPARENT = (0, 0, 0, 0)
INK = (10, 16, 20, 255)            # #0A1014 crisp outer contour
INK_SOFT = (15, 23, 29, 255)       # #0F171D inner recess border
WELL_SHADOW = (14, 21, 27, 255)    # #0E151B top cast shadow in empty bar
WELL_MID = (22, 31, 39, 255)       # #161F27 empty trough body
WELL_GRAIN = (26, 37, 46, 255)     # #1A252E subtle ordered basalt grain
WELL_LIP = (35, 49, 58, 255)       # #23313A lower inner catchlight

# Antique Bronze ramp (Hero / Boss / Target / Team)
BRZ_DARK = (74, 56, 38, 255)       # #4A3826
BRZ_MID = (138, 108, 72, 255)      # #8A6C48
BRZ_WARM = (196, 160, 106, 255)    # #C4A06A
BRZ_HI = (238, 212, 158, 255)      # #EED49E

# Gilded Gold ramp (Immune / Protected / Execute / Boss outer)
GLD_DARK = (118, 76, 22, 255)      # #764C16
GLD_MID = (212, 156, 52, 255)      # #D49C34
GLD_BRIGHT = (255, 221, 114, 255)  # #FFDD72
GLD_SPEC = (255, 248, 204, 255)    # #FFF8CC

# Weathered Basalt-Slate / Iron ramp (Dummy / Compact / Monster / HUD Mana / Minion)
STN_DARK = (38, 52, 56, 255)       # #263438
STN_MID = (74, 96, 98, 255)        # #4A6062
STN_HI = (118, 145, 144, 255)      # #769190
STN_SPEC = (164, 190, 185, 255)    # #A4BEB9

# Ivory-Jade accent ramp
JADE_DARK = (72, 110, 101, 255)    # #486E65
JADE_MID = (132, 179, 164, 255)    # #84B3A4
JADE_HI = (202, 228, 216, 255)     # #CAE4D8

# Amethyst Prism ramp (Boss end-caps)
AMY_DEEP = (92, 38, 146, 255)      # #5C2692
AMY_MID = (167, 81, 228, 255)      # #A751E4
AMY_HI = (226, 160, 255, 255)      # #E2A0FF
AMY_SPEC = (255, 242, 255, 255)    # #FFF2FF


def rgba(hex_color, alpha=255):
    r, g, b = ImageColor.getrgb(hex_color)
    return (r, g, b, alpha)


def lerp_rgba(c1, c2, t):
    return tuple(int(round(c1[i] + (c2[i] - c1[i]) * t)) for i in range(4))


def put(px, w, h, x, y, color):
    if 0 <= x < w and 0 <= y < h:
        px[x, y] = color


def fill_rect(px, w, h, x0, y0, x1, y1, color):
    for y in range(max(0, y0), min(h, y1)):
        for x in range(max(0, x0), min(w, x1)):
            px[x, y] = color


def draw_recessed_well(px, w, h, x0, y0, x1, y1, shadow=WELL_SHADOW, mid=WELL_MID,
                       grain=WELL_GRAIN, lip=WELL_LIP):
    """Fill an interior recessed empty-bar trough with stretch-safe directional depth."""
    inner_h = y1 - y0
    for y in range(y0, y1):
        # Purely horizontal shading inside 3-slice stretchable region (zero stretch distortion!)
        if y == y0 or (y == y0 + 1 and inner_h >= 10):
            row_c = shadow
        elif y == y1 - 1 and inner_h >= 6:
            row_c = lip
        elif y == y1 - 2 and inner_h >= 14:
            row_c = grain
        else:
            row_c = mid
        for x in range(x0, x1):
            px[x, y] = shadow if (x == x0 or (x == x0 + 1 and inner_h >= 10)) else row_c


def draw_frame_2px(w, h, top_hi, side_mid, bot_dark, corner_accent=None,
                   rivet_color=None, double_step=False, corner_cut=2, well_lip=WELL_LIP):
    """Build a 2-GUI-px-border (4-texel-border) beveled bar housing at exact 2:1 scale."""
    img = Image.new("RGBA", (w, h), TRANSPARENT)
    px = img.load()
    # 1. Outer crisp dark-ink silhouette with chamfered corners
    for y in range(h):
        for x in range(w):
            dx = min(x, w - 1 - x)
            dy = min(y, h - 1 - y)
            if dx + dy < corner_cut:
                continue
            px[x, y] = INK

    # 2. Outer metallic bezel ring (inset 1..2 texels from edge)
    # Top-left 45-deg directional lighting: top/left catch light, bottom/right fall into shade.
    for x in range(corner_cut, w - corner_cut):
        px[x, 1] = top_hi
        px[x, 2] = side_mid
        px[x, h - 3] = side_mid
        px[x, h - 2] = bot_dark
    for y in range(corner_cut, h - corner_cut):
        px[1, y] = top_hi if y < h // 2 else side_mid
        px[2, y] = side_mid
        px[w - 3, y] = bot_dark
        px[w - 2, y] = bot_dark

    # Corner diagonals connect bevel cleanly
    for cx, cy, col in [
        (corner_cut - 1, corner_cut, top_hi),
        (corner_cut, corner_cut - 1, top_hi),
        (w - 1 - corner_cut, corner_cut - 1, side_mid),
        (w - corner_cut, corner_cut, side_mid),
        (corner_cut - 1, h - 1 - corner_cut, side_mid),
        (corner_cut, h - corner_cut, bot_dark),
        (w - 1 - corner_cut, h - corner_cut, bot_dark),
        (w - corner_cut, h - 1 - corner_cut, bot_dark),
    ]:
        put(px, w, h, cx, cy, col)

    # 3. Inner 1-texel dark lip separating bezel from trough (at inset 3)
    fill_rect(px, w, h, 3, 3, w - 3, h - 3, INK_SOFT)

    # 4. Recessed interior well (inset 4..w-4, 4..h-4 -> exact 2 GUI px border!)
    draw_recessed_well(px, w, h, 4, 4, w - 4, h - 4, lip=well_lip)

    # 5. Subtle endcap bracket detailing & corner accents (stays inside left/right caps)
    cap = 10 if double_step else 8
    if corner_accent is not None:
        # Bright specular accent on top-left & subtle inlay near ends
        for dx in (2, 3, 4):
            put(px, w, h, dx, 1, corner_accent)
        put(px, w, h, w - 4, 1, corner_accent)
        put(px, w, h, 2, 2, corner_accent)
        if h >= 20:
            # Tiny engraved vertical clasp seams at cap boundaries
            for cx in (cap - 2, w - cap + 1):
                put(px, w, h, cx, 1, bot_dark)
                put(px, w, h, cx, 2, top_hi)
                put(px, w, h, cx, h - 3, bot_dark)
                put(px, w, h, cx, h - 2, INK)

    if double_step:
        # Boss ornate brass rivets & gilded corner clasps strictly inside fixed caps (zero middle stretch!)
        for cx in (2, w - 3):
            for cy in (2, h - 3):
                put(px, w, h, cx, cy, rivet_color or GLD_SPEC)
        # Endcap vertical decorative brass ridges & recessed clasp seams inside fixed 12px caps
        for cx in (cap - 3, w - cap + 2):
            put(px, w, h, cx, 1, bot_dark)
            put(px, w, h, cx, 2, GLD_SPEC)
            put(px, w, h, cx, h - 3, bot_dark)
            put(px, w, h, cx, h - 2, INK)
        for y in range(4, h - 4):
            if y in (4, h - 5):
                put(px, w, h, 2, y, corner_accent or top_hi)
                put(px, w, h, w - 3, y, side_mid)
        # Sculpted gilded top-rail corner flare inside caps
        for dx in range(2, 8):
            put(px, w, h, dx, 1, GLD_SPEC if dx <= 5 else top_hi)
            put(px, w, h, w - 1 - dx, 1, top_hi if dx <= 5 else side_mid)

    return img


def draw_frame_1px(w, h, top_hi, side_mid, bot_dark, corner_hi=None, cut=1):
    """Build a 1-GUI-px-border (2-texel-border) beveled track housing at exact 2:1 scale."""
    img = Image.new("RGBA", (w, h), TRANSPARENT)
    px = img.load()
    # 1. Outer 1-texel dark ink contour
    for y in range(h):
        for x in range(w):
            dx = min(x, w - 1 - x)
            dy = min(y, h - 1 - y)
            if dx + dy < cut:
                continue
            px[x, y] = INK

    # 2. Inner 1-texel metallic rim (at inset 1 -> total border = 2 texels = 1 GUI px!)
    for x in range(1, w - 1):
        px[x, 1] = top_hi
        px[x, h - 2] = bot_dark
    for y in range(1, h - 1):
        px[1, y] = top_hi if y < h // 2 else side_mid
        px[w - 2, y] = bot_dark

    # Corner pin glints (inside 3..4 GUI px caps)
    if corner_hi is not None and h >= 12:
        put(px, w, h, 1, 1, corner_hi)
        put(px, w, h, 2, 1, corner_hi)
        put(px, w, h, 1, 2, corner_hi)
        put(px, w, h, w - 2, 1, side_mid)
        put(px, w, h, 1, h - 2, side_mid)
        # Subtle bracket notch at x=5 and w-6 for sculpted HUD trough feel
        if w >= 48 and h >= 20:
            for bx in (5, w - 6):
                put(px, w, h, bx, 1, bot_dark)
                put(px, w, h, bx, h - 2, INK)

    # 3. Recessed empty interior trough (inset 2..w-2, 2..h-2)
    if h > 4:
        draw_recessed_well(px, w, h, 2, 2, w - 2, h - 2)
    return img


def draw_minion_frame(w, h, execute=False):
    """Ultra-crisp 2-GUI-px-border minion bar: minimal iron normally, blazing gilded on execute."""
    img = Image.new("RGBA", (w, h), TRANSPARENT)
    px = img.load()
    cut = 1
    for y in range(h):
        for x in range(w):
            if min(x, w - 1 - x) + min(y, h - 1 - y) < cut:
                continue
            px[x, y] = INK

    if execute:
        # Gilded high-visibility execute bezel
        for x in range(1, w - 1):
            px[x, 1] = GLD_SPEC if (x <= 5 or x >= w - 6) else GLD_BRIGHT
            px[x, 2] = GLD_MID
            px[x, h - 3] = GLD_MID
            px[x, h - 2] = GLD_DARK
        for y in range(1, h - 1):
            px[1, y] = GLD_SPEC if y < h // 2 else GLD_BRIGHT
            px[2, y] = GLD_MID
            px[w - 3, y] = GLD_MID
            px[w - 2, y] = GLD_DARK
        # Corner chevron glint
        for cx, cy in [(1, 1), (2, 1), (1, 2), (w - 2, 1), (w - 3, 1)]:
            put(px, w, h, cx, cy, GLD_SPEC)
    else:
        # Restrained dark obsidian + thin cool iron top/side bevel so minion waves never clutter
        for x in range(2, w - 2):
            px[x, 2] = STN_MID
            px[x, h - 3] = STN_DARK
        for y in range(2, h - 2):
            px[2, y] = STN_MID
            px[w - 3, y] = STN_DARK
        put(px, w, h, 2, 2, STN_HI)
        put(px, w, h, 3, 2, STN_HI)

    fill_rect(px, w, h, 3, 3, w - 3, h - 3, INK_SOFT)
    draw_recessed_well(px, w, h, 4, 4, w - 4, h - 4)
    return img


def draw_level_badge(gold=False):
    """36x26 (18x13 GUI px) chamfered bronze/gilded octagonal hero level medallion."""
    w, h = 36, 26
    img = Image.new("RGBA", (w, h), TRANSPARENT)
    px = img.load()
    hi = GLD_SPEC if gold else BRZ_HI
    mid = GLD_BRIGHT if gold else BRZ_WARM
    shade = GLD_MID if gold else BRZ_MID
    dark = GLD_DARK if gold else BRZ_DARK
    inlay = GLD_SPEC if gold else JADE_HI

    # Octagonal chamfer silhouette (cut=4 on left corners, cut=2 on right side joining bar)
    def inside(x, y, inset=0):
        lx = x - inset
        rx = (w - 1 - inset) - x
        ty = y - inset
        by = (h - 1 - inset) - y
        if lx < 0 or rx < 0 or ty < 0 or by < 0:
            return False
        if lx + ty < 4 or lx + by < 4:
            return False
        if rx + ty < 2 or rx + by < 2:
            return False
        return True

    for y in range(h):
        for x in range(w):
            if not inside(x, y, 0):
                continue
            if not inside(x, y, 1):
                px[x, y] = INK
            elif not inside(x, y, 2):
                # Outer bevel ring (top-left lit!)
                if y <= 2 or (x <= 5 and y < h // 2) or (x + y <= 7):
                    px[x, y] = hi
                elif y >= h - 3 or x >= w - 3:
                    px[x, y] = dark
                else:
                    px[x, y] = mid
            elif not inside(x, y, 3):
                # Secondary sculpted step
                if y <= 3 or x <= 3:
                    px[x, y] = mid
                elif y >= h - 4 or x >= w - 4:
                    px[x, y] = dark
                else:
                    px[x, y] = shade
            elif not inside(x, y, 4):
                px[x, y] = INK_SOFT
            else:
                # Deep obsidian medallion face with subtle top shadow + lower jade-slate sheen
                if y == 4 or x == 4:
                    px[x, y] = (11, 17, 22, 255)
                elif y == h - 5:
                    px[x, y] = (28, 40, 48, 255)
                else:
                    px[x, y] = (17, 25, 32, 255)

    # Ivory-jade (or gold) micro-inlays at cardinal vertices for MYRIAD identity
    for ix, iy in [(5, 2), (w - 4, 2), (2, h // 2 - 1), (2, h // 2)]:
        put(px, w, h, ix, iy, inlay)
    # Corner rivets
    put(px, w, h, 4, 4, shade)
    put(px, w, h, w - 5, 4, shade)
    put(px, w, h, 4, h - 5, dark)
    put(px, w, h, w - 5, h - 5, dark)
    return img


def draw_immune_shield():
    """22x22 (11x11 GUI px) sculpted gilded kite shield for IMMUNE / PROTECTED state."""
    w, h = 22, 22
    img = Image.new("RGBA", (w, h), TRANSPARENT)
    px = img.load()

    # Exact symmetric kite shield mask per row (half-width around center 10.5)
    half_widths = {
        1: 7, 2: 8, 3: 9, 4: 9, 5: 9, 6: 9, 7: 9, 8: 9, 9: 8,
        10: 8, 11: 7, 12: 7, 13: 6, 14: 5, 15: 4, 16: 3, 17: 2, 18: 1, 19: 1
    }

    def in_shield(x, y):
        hw = half_widths.get(y)
        if hw is None:
            return False
        # Center lies between x=10 and x=11
        return (10 - hw + 1) <= x <= (10 + hw)

    # Draw 1px dark ink outline around shield mask
    for y in range(h):
        for x in range(w):
            if in_shield(x, y):
                continue
            for nx, ny in ((x - 1, y), (x + 1, y), (x, y - 1), (x, y + 1)):
                if in_shield(nx, ny):
                    px[x, y] = INK
                    break

    # Fill shield interior with top-left directional faceted metallic lighting
    for y, hw in half_widths.items():
        x0 = 10 - hw + 1
        x1 = 10 + hw
        for x in range(x0, x1 + 1):
            is_edge = (y <= 2 or y >= 18 or x <= x0 + 1 or x >= x1 - 1
                       or not in_shield(x, y + 1) or not in_shield(x, y - 1))
            if is_edge:
                if y <= 3 or x <= x0 + 1:
                    c = GLD_SPEC if (y <= 3 and x <= 11) else GLD_BRIGHT
                else:
                    c = GLD_DARK if (x >= x1 - 1 or y >= 16) else GLD_MID
            else:
                # Faceted center ridge separating left sunlit plane from right warm bronze plane
                if x <= 10:
                    c = GLD_SPEC if (y <= 5 and x <= 8) else GLD_BRIGHT if y <= 11 else GLD_MID
                else:
                    c = GLD_MID if y <= 10 else GLD_DARK
            px[x, y] = c

    # Clean symmetric ivory-gold vertical crest ridge on shield face
    for sy in range(5, 14):
        put(px, w, h, 10, sy, GLD_SPEC if sy <= 8 else (255, 232, 162, 255))
        put(px, w, h, 11, sy, (255, 232, 162, 255) if sy <= 8 else GLD_BRIGHT)
    for sx in (8, 9, 12, 13):
        put(px, w, h, sx, 7, GLD_SPEC if sx < 10 else GLD_BRIGHT)
        put(px, w, h, sx, 8, GLD_BRIGHT if sx < 10 else GLD_MID)
    put(px, w, h, 10, 7, (255, 255, 248, 255))
    return img


def draw_boss_cap(right_side=False):
    """30x34 (15x17 GUI px) Boss gilded wing clasp + multi-faceted amethyst astrolabe prism.

    Both left and right caps use consistent top-left 45-degree lighting (never mirrored lighting!).
    """
    w, h = 30, 34
    img = Image.new("RGBA", (w, h), TRANSPARENT)
    px = img.load()
    cx, cy = (14 if not right_side else 15), 17

    # 1. Outer gilded wing/diamond silhouette (clean sculpted clasp embracing amethyst prism)
    def in_outer(x, y):
        dx = x - cx
        dy = y - cy
        adx, ady = abs(dx), abs(dy)
        # Main elongated vertical diamond
        if adx * 13 + ady * 10 <= 128:
            return True
        # Clean solid clasp collar on bar side (no accidental pinholes!)
        bar_dir = 1 if not right_side else -1
        if dx * bar_dir >= 0 and adx <= 11 and ady <= 10 and adx + ady <= 16:
            return True
        # Outer sharp spear finial pointing outward away from bar
        out_dir = -bar_dir
        if dx * out_dir >= 0 and adx <= 13 and ady <= 3 and adx + ady * 2 <= 13:
            return True
        return False

    def in_gem(x, y):
        dx = abs(x - cx)
        dy = abs(y - cy)
        return dx * 10 + dy * 7 <= 58

    # Ink outline around outer silhouette
    for y in range(h):
        for x in range(w):
            if in_outer(x, y):
                continue
            for nx, ny in ((x - 1, y), (x + 1, y), (x, y - 1), (x, y + 1)):
                if in_outer(nx, ny):
                    px[x, y] = INK
                    break

    # Sculpted antique-gold setting with top-left light source
    for y in range(h):
        for x in range(w):
            if not in_outer(x, y):
                continue
            dx = x - cx
            dy = y - cy
            # Check if near outer border for sharp bevel
            border = any(not in_outer(x + ox, y + oy)
                         for ox, oy in ((-1, 0), (1, 0), (0, -1), (0, 1)))
            if border:
                if dx + dy < -2:
                    c = GLD_SPEC
                elif dx + dy < 4:
                    c = GLD_BRIGHT
                elif dx + dy < 10:
                    c = GLD_MID
                else:
                    c = GLD_DARK
            else:
                if dx < 0 and dy < 0:
                    c = GLD_BRIGHT
                elif dx + dy < 3:
                    c = GLD_MID
                else:
                    c = GLD_DARK
            px[x, y] = c

    # Dark recessed bezel rim cradling the amethyst prism
    for y in range(h):
        for x in range(w):
            if in_gem(x, y):
                continue
            for nx, ny in ((x - 1, y), (x + 1, y), (x, y - 1), (x, y + 1)):
                if in_gem(nx, ny):
                    px[x, y] = INK
                    break

    # Multi-faceted Amethyst Prism (4 distinct planar crystal facets + top-left star glint!)
    for y in range(h):
        for x in range(w):
            if not in_gem(x, y):
                continue
            dx = x - cx
            dy = y - cy
            if dx <= 0 and dy <= 0:
                c = AMY_SPEC if (dx >= -2 and dy >= -3 and dx + dy <= -2) else AMY_HI
            elif dx > 0 and dy <= 0:
                c = AMY_HI if (dx <= 2 and dy <= -2) else AMY_MID
            elif dx <= 0 and dy > 0:
                c = AMY_MID
            else:
                c = AMY_DEEP
            px[x, y] = c

    # Crisp 2x2 white-lilac specular catchlight on top-left crystal table
    for gx, gy in [(cx - 2, cy - 3), (cx - 1, cy - 3), (cx - 2, cy - 2)]:
        put(px, w, h, gx, gy, AMY_SPEC)
    # Tiny gilded crown pins at north/south tips
    put(px, w, h, cx, cy - 11, GLD_SPEC)
    put(px, w, h, cx, cy + 11, GLD_MID)
    return img


def draw_target_finial(right_side=False):
    """16x20 (8x10 GUI px) subtle sculpted bronze-and-jade finial ornament for top target bar."""
    w, h = 16, 20
    img = Image.new("RGBA", (w, h), TRANSPARENT)
    px = img.load()
    # Simple spear-bracket pointing outward from bar edge
    cy = 10
    for y in range(2, h - 2):
        dy = abs(y - cy + 0.5)
        span = max(0, int(round(8 - dy * 1.05)))
        for s in range(span):
            x = (w - 1 - s) if not right_side else s
            if s == span - 1 or y == 2 or y == h - 3:
                px[x, y] = INK
            elif s == span - 2 or y <= 4:
                px[x, y] = BRZ_HI if y < cy else BRZ_MID
            elif s <= 2 and dy <= 2.5:
                px[x, y] = JADE_HI if y < cy else JADE_MID
            else:
                px[x, y] = BRZ_WARM if y < cy else BRZ_DARK
    return img


def draw_shield_tile(mode):
    """32x24 seamlessly horizontally tileable diagonal shield overlay (exact 2:1 pitch)."""
    w, h = 32, 24
    img = Image.new("RGBA", (w, h), TRANSPARENT)
    px = img.load()

    if mode == "cyan":
        # Overhead & Team cyan-white crystalline diagonal hashing
        top_band = [rgba("#FFFFFF"), rgba("#E8FFFF"), rgba("#B8F6FF"), rgba("#6DD8F7"),
                    rgba("#4CC4EB"), rgba("#329BC4"), rgba("#4CC4EB"), rgba("#96ECFF")]
        mid_band = [rgba("#F0FFFF"), rgba("#B8F6FF"), rgba("#7CE2FF"), rgba("#44BAE4"),
                    rgba("#2E8EB5"), rgba("#226E91"), rgba("#2E8EB5"), rgba("#6CD8F7")]
        bot_band = [rgba("#B8F2FA"), rgba("#76D2EB"), rgba("#3EA2C9"), rgba("#247496"),
                    rgba("#185470"), rgba("#124259"), rgba("#185470"), rgba("#3A9EC4")]
    else:
        # Personal Combat HUD warm ochre-gold diagonal hashing (matching concept.png)
        top_band = [rgba("#FFF2BE"), rgba("#F7D888"), rgba("#E4B65B"), rgba("#B88136"),
                    rgba("#855623"), rgba("#6E441A"), rgba("#855623"), rgba("#CC9A48")]
        mid_band = [rgba("#F5D88B"), rgba("#DFB054"), rgba("#C48E3C"), rgba("#966328"),
                    rgba("#69421B"), rgba("#543314"), rgba("#69421B"), rgba("#B47E34")]
        bot_band = [rgba("#C99E4E"), rgba("#A6772E"), rgba("#875920"), rgba("#633E17"),
                    rgba("#472A10"), rgba("#38200B"), rgba("#472A10"), rgba("#7A501E")]

    # Period = 8 texels horizontally -> 32 texels = exact 4 periods seamless!
    for y in range(h):
        band = top_band if y < 2 else bot_band if y >= h - 2 else mid_band
        for x in range(w):
            # 45-degree slant leaning bottom-left to top-right (classic shield energy read)
            phase = (x + y) % 8
            px[x, y] = band[phase]
    return img


def draw_fill_strip(stops, shimmer="forged"):
    """64x22 seamlessly tileable hue-shifted bar fill strip (32x11 GUI px at 2:1).

    stops = (spec_top, upper_bright, core_mid, lower_shade, bottom_trough) hex strings.
    Rows 0..1: crisp top specular highlight
    Rows 2..19: hue-shifted vertical gradient with restrained ordered pixel texture
    Rows 20..21: cool-shifted deep lower shadow
    """
    w, h = 64, 22
    img = Image.new("RGBA", (w, h), TRANSPARENT)
    px = img.load()
    c_spec, c_hi, c_mid, c_sh, c_bot = [rgba(s) for s in stops]
    c_glint = lerp_rgba(c_spec, (255, 255, 255, 255), 0.35)

    for y in range(h):
        for x in range(w):
            if y == 0:
                # Top bright bevel with subtle periodic specular glint every 16px
                c = c_glint if (x % 16 in (2, 3, 4)) else c_spec
            elif y == 1:
                # Secondary catchlight with restrained ordered transition
                c = c_spec if ((x + 1) % 4 == 0) else lerp_rgba(c_spec, c_hi, 0.45)
            elif y >= h - 2:
                # Deep recessed bottom bevel
                c = c_bot if y == h - 1 else lerp_rgba(c_sh, c_bot, 0.55)
            else:
                # Core body rows 2..19 (t = 0..1)
                t = (y - 2) / 17.0
                if t < 0.32:
                    base = lerp_rgba(c_hi, c_mid, t / 0.32)
                elif t < 0.72:
                    base = lerp_rgba(c_mid, c_sh, (t - 0.32) / 0.40)
                else:
                    base = lerp_rgba(c_sh, c_bot, (t - 0.72) / 0.28 * 0.55)

                # Restrained pixel-art material sheen (repeats cleanly every 16px)
                if shimmer == "boss":
                    # Imperial subtle diamond-weave relief
                    d = abs((x % 16) - 8) + abs((y - 11))
                    if d == 4:
                        base = lerp_rgba(base, c_spec, 0.20)
                    elif d == 5:
                        base = lerp_rgba(base, c_bot, 0.14)
                elif shimmer == "flash":
                    # High-energy diagonal sweep highlight for hit-flash
                    if (x + y) % 8 in (0, 1):
                        base = lerp_rgba(base, (255, 255, 255, 255), 0.28)
                else:
                    # Subtle forged enamel horizontal/diagonal micro-sheen (never competes with ticks)
                    band_x = (x + (y // 3)) % 16
                    if band_x in (1, 2) and 3 <= y <= 9:
                        base = lerp_rgba(base, c_spec, 0.14)
                    elif band_x == 11 and y >= 10:
                        base = lerp_rgba(base, c_bot, 0.11)
                    # Ordered dither step at mid-to-shade boundary for authentic pixel craft
                    if y in (8, 9) and ((x + y) % 2 == 0):
                        base = lerp_rgba(base, c_hi if y == 8 else c_sh, 0.08)
                c = base
            px[x, y] = c
    return img


def build_atlas():
    atlas = Image.new("RGBA", (512, 256), TRANSPARENT)

    # --- Column 1 (x=8): Primary 2:1 Bar Frames ---
    # Boss 96x30 (15 -> 11 GUI px, cap 12 -> 6)
    atlas.paste(
        draw_frame_2px(96, 30, GLD_BRIGHT, GLD_MID, GLD_DARK,
                       corner_accent=GLD_SPEC, rivet_color=GLD_SPEC, double_step=True, corner_cut=2),
        (8, 8),
    )
    # Personal Combat HUD Health 96x26 (13 -> 11 GUI px, cap 8 -> 4) - crisp bronze-slate bevel pops off basalt panel
    atlas.paste(
        draw_frame_1px(96, 26, BRZ_HI, BRZ_WARM, BRZ_DARK, corner_hi=GLD_SPEC, cut=1),
        (8, 46),
    )
    # Personal Combat HUD Mana 96x24 (12 -> 10 GUI px, cap 8 -> 4) - cool pewter-jade bevel
    atlas.paste(
        draw_frame_1px(96, 24, STN_SPEC, STN_HI, STN_DARK, corner_hi=JADE_HI, cut=1),
        (8, 80),
    )
    # Overhead Hero Normal 96x22 (11 -> 7 GUI px, cap 10 -> 5)
    atlas.paste(
        draw_frame_2px(96, 22, BRZ_HI, BRZ_WARM, BRZ_DARK, corner_accent=JADE_HI, corner_cut=2),
        (8, 112),
    )
    # Overhead Hero Immune/Protected Gold 96x22 (11 -> 7 GUI px, cap 10 -> 5)
    atlas.paste(
        draw_frame_2px(96, 22, GLD_SPEC, GLD_BRIGHT, GLD_DARK, corner_accent=GLD_SPEC, corner_cut=2),
        (8, 142),
    )
    # Overhead Dummy / Compact Hero Stone 96x22 (11 -> 7 GUI px, cap 10 -> 5)
    atlas.paste(
        draw_frame_2px(96, 22, STN_HI, STN_MID, STN_DARK, corner_accent=STN_SPEC, corner_cut=2),
        (8, 172),
    )
    # Top-Center Target Health 96x20 (10 -> 6 GUI px, cap 10 -> 5)
    atlas.paste(
        draw_frame_2px(96, 20, BRZ_HI, BRZ_MID, BRZ_DARK, corner_accent=JADE_HI, corner_cut=2),
        (8, 202),
    )
    # Overhead Monster 96x18 (9 -> 5 GUI px, cap 8 -> 4)
    atlas.paste(
        draw_frame_2px(96, 18, BRZ_WARM, BRZ_MID, BRZ_DARK, corner_accent=BRZ_HI, corner_cut=1),
        (8, 230),
    )

    # --- Column 2 (x=112): Team / Minion / Slim / Micro Frames + Target Finials ---
    # Team HUD HP 96x14 (7 -> 5 GUI px, cap 6 -> 3) - bright bronze rim reads clearly on dark card
    atlas.paste(
        draw_frame_1px(96, 14, BRZ_HI, BRZ_WARM, BRZ_DARK, corner_hi=GLD_SPEC, cut=1),
        (112, 8),
    )
    # Overhead Minion Normal 96x16 (8 -> 4 GUI px, cap 6 -> 3)
    atlas.paste(draw_minion_frame(96, 16, execute=False), (112, 30))
    # Overhead Minion Last-Hit Execute 96x16 (8 -> 4 GUI px, cap 6 -> 3)
    atlas.paste(draw_minion_frame(96, 16, execute=True), (112, 54))
    # Slim Resource / Attack / Compact Target 96x8 (4 -> 2 GUI px, cap 4 -> 2)
    atlas.paste(
        draw_frame_1px(96, 8, STN_MID, STN_DARK, (22, 30, 34, 255), corner_hi=None, cut=0),
        (112, 78),
    )
    # Micro XP 96x6 (3 -> 1 GUI px, cap 4 -> 2)
    atlas.paste(
        draw_frame_1px(96, 6, STN_MID, STN_DARK, (20, 27, 31, 255), corner_hi=None, cut=0),
        (112, 94),
    )
    # Target Bar Left/Right Finials
    atlas.paste(draw_target_finial(right_side=False), (112, 112))
    atlas.paste(draw_target_finial(right_side=True), (136, 112))

    # --- Column 3 (x=224): Medallions, Badges, Boss Prism Caps & Shield Overlays ---
    atlas.paste(draw_level_badge(gold=False), (224, 8))
    atlas.paste(draw_level_badge(gold=True), (268, 8))
    atlas.paste(draw_immune_shield(), (312, 8))
    atlas.paste(draw_boss_cap(right_side=False), (224, 44))
    atlas.paste(draw_boss_cap(right_side=True), (262, 44))
    atlas.paste(draw_shield_tile("cyan"), (224, 88))
    atlas.paste(draw_shield_tile("gold"), (264, 88))

    # --- Right Block (x=352, x=428): 18 Hue-Shifted Bar Fill Strips (64x22 each) ---
    left_fills = [
        # (stops, shimmer)
        (("#DCFFA6", "#9CF759", "#69DA3A", "#3BA32E", "#1E5C2D"), "forged"),  # 0 SELF
        (("#A8FFD6", "#52E8A0", "#34C480", "#208E62", "#124E43"), "forged"),  # 1 ALLY
        (("#FFA89E", "#F75D66", "#DE3B4B", "#A82236", "#5A1224"), "forged"),  # 2 ENEMY
        (("#EE999E", "#C64D5D", "#A93B4D", "#7F2537", "#491321"), "forged"),  # 3 HUD_LIFE
        (("#FFB5AC", "#F25461", "#CF2E40", "#961C2E", "#520E1D"), "forged"),  # 4 LOW_HP
        (("#FFE196", "#F2A73B", "#D98422", "#A55A14", "#5B2D0C"), "forged"),  # 5 MONSTER
        (("#FFF5BD", "#FFD14D", "#EEAA24", "#BD7414", "#6B3B0A"), "boss"),    # 6 BOSS
        (("#FFF7C7", "#FFB536", "#F07C1A", "#BA4E0E", "#6B2508"), "forged"),  # 7 LAST_HIT
        (("#FFF7B2", "#F0D948", "#CFAF26", "#997A14", "#543F0A"), "forged"),  # 8 TARGET_MID
    ]
    right_fills = [
        (("#B8F0FF", "#5CC2F2", "#429CD6", "#2C6FA8", "#173B63"), "forged"),  # 0 MANA
        (("#FFE69E", "#FFA038", "#E8721C", "#B04410", "#632008"), "forged"),  # 1 HEAT
        (("#FFD8C8", "#FF5059", "#DF2438", "#A31429", "#590A1A"), "forged"),  # 2 OVERHEAT
        (("#D6C2F5", "#9E7EC9", "#8060AD", "#5E4287", "#342152"), "forged"),  # 3 XP
        (("#B5D9CE", "#81AD9E", "#669184", "#476B62", "#273E3A"), "forged"),  # 4 ATTACK
        (("#D0FCE4", "#91DBB8", "#69BA97", "#438C70", "#224E41"), "forged"),  # 5 ATTACK_READY
        (("#FFE5C4", "#F5B880", "#E39456", "#B56834", "#633418"), "forged"),  # 6 DAMAGE_TRAIL
        (("#FFFFFF", "#FFFBE8", "#FFEFCC", "#E8CFA0", "#A88B5E"), "flash"),   # 7 DAMAGE_FLASH
        (("#E8FFEE", "#9AFFB8", "#5CE88A", "#30B363", "#18633B"), "flash"),   # 8 HEAL_PULSE
    ]

    for idx, (stops, shimmer) in enumerate(left_fills):
        atlas.paste(draw_fill_strip(stops, shimmer), (352, 8 + idx * 26))
    for idx, (stops, shimmer) in enumerate(right_fills):
        atlas.paste(draw_fill_strip(stops, shimmer), (428, 8 + idx * 26))

    return atlas


if __name__ == "__main__":
    OUTPUT.parent.mkdir(parents=True, exist_ok=True)
    build_atlas().save(OUTPUT, optimize=True)
    print(f"Wrote {OUTPUT}")
