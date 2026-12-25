"""Generate crisp, language-neutral 640x360 tutorial illustrations for MYRIAD from native mod art assets."""
from __future__ import annotations

import math
from pathlib import Path
from PIL import Image, ImageChops, ImageDraw, ImageEnhance, ImageFilter

ROOT = Path(__file__).resolve().parents[2]
GUI = ROOT / "src/main/resources/assets/myriad/textures/gui"
OUT = GUI / "tutorial"
W, H = 640, 360

GOLD = (243, 212, 146)
GOLD_DIM = (182, 146, 92)
JADE = (136, 217, 190)
JADE_BRIGHT = (188, 252, 232)
CRIMSON = (232, 106, 118)
AZURE = (98, 186, 252)
VIOLET = (184, 140, 255)
BG_DARK = (11, 24, 31)
PANEL_DARK = (12, 26, 34)


def load_rgba(rel: str) -> Image.Image:
    return Image.open(GUI / rel).convert("RGBA")


def cover_crop(img: Image.Image, tw: int, th: int) -> Image.Image:
    sw, sh = img.size
    scale = max(tw / sw, th / sh)
    nw, nh = int(round(sw * scale)), int(round(sh * scale))
    resized = img.resize((nw, nh), Image.Resampling.LANCZOS)
    x0 = (nw - tw) // 2
    y0 = (nh - th) // 2
    return resized.crop((x0, y0, x0 + tw, y0 + th))


def add_radial_glow(base: Image.Image, cx: int, cy: int, radius: int, color: tuple[int, int, int], peak_alpha: int) -> None:
    glow = Image.new("RGBA", (radius * 2, radius * 2), (0, 0, 0, 0))
    d = ImageDraw.Draw(glow)
    steps = 28
    for i in range(steps, 0, -1):
        t = i / steps
        r = int(radius * t)
        a = int(peak_alpha * ((1.0 - t) ** 2.1))
        if a <= 0:
            continue
        d.ellipse((radius - r, radius - r, radius + r, radius + r), fill=(*color, a))
    glow = glow.filter(ImageFilter.GaussianBlur(max(2, radius // 12)))
    base.alpha_composite(glow, (cx - radius, cy - radius))


def apply_vignette(img: Image.Image, strength: float = 0.58) -> None:
    overlay = Image.new("RGBA", img.size, (0, 0, 0, 0))
    d = ImageDraw.Draw(overlay)
    w, h = img.size
    for i in range(44):
        t = i / 43.0
        pad = int(t * min(w, h) * 0.24)
        a = int(255 * strength * ((1.0 - t) ** 2.2) * 0.14)
        if a > 0:
            d.rectangle((pad, pad, w - 1 - pad, h - 1 - pad), outline=(5, 11, 16, a), width=4)
    img.alpha_composite(overlay)


def draw_ornate_frame(img: Image.Image, accent: tuple[int, int, int] = GOLD) -> None:
    d = ImageDraw.Draw(img, "RGBA")
    # Outer dark inset + bronze-gold trim + corner jade glints
    d.rectangle((0, 0, W - 1, H - 1), outline=(*GOLD_DIM, 210), width=2)
    d.rectangle((4, 4, W - 5, H - 5), outline=(*accent, 110), width=1)
    arm = 22
    for cx, cy, sx, sy in ((8, 8, 1, 1), (W - 9, 8, -1, 1), (8, H - 9, 1, -1), (W - 9, H - 9, -1, -1)):
        d.line((cx, cy, cx + sx * arm, cy), fill=(*GOLD, 230), width=2)
        d.line((cx, cy, cx, cy + sy * arm), fill=(*GOLD, 230), width=2)
        d.polygon(
            [(cx + sx * 4, cy + sy * 1), (cx + sx * 7, cy + sy * 4), (cx + sx * 4, cy + sy * 7), (cx + sx * 1, cy + sy * 4)],
            fill=(*JADE_BRIGHT, 220),
        )


def draw_diamond_ring(d: ImageDraw.ImageDraw, cx: int, cy: int, r: int, color: tuple[int, int, int], alpha: int = 180, width: int = 2) -> None:
    d.ellipse((cx - r, cy - r, cx + r, cy + r), outline=(*color, alpha), width=width)
    for deg in range(0, 360, 45):
        rad = math.radians(deg)
        px = cx + math.cos(rad) * r
        py = cy + math.sin(rad) * r
        sz = 4 if deg % 90 == 0 else 2.5
        d.polygon([(px, py - sz), (px + sz, py), (px, py + sz), (px - sz, py)], fill=(*color, min(255, alpha + 45)))


def draw_hex_badge(img: Image.Image, cx: int, cy: int, radius: int, icon: Image.Image, accent: tuple[int, int, int], icon_size: int) -> None:
    add_radial_glow(img, cx, cy, int(radius * 1.65), accent, 125)
    d = ImageDraw.Draw(img, "RGBA")
    pts = [
        (cx + radius * math.cos(math.radians(60 * k - 30)), cy + radius * math.sin(math.radians(60 * k - 30)))
        for k in range(6)
    ]
    d.polygon(pts, fill=(*PANEL_DARK, 235), outline=(*accent, 235))
    inner = [
        (cx + (radius - 4) * math.cos(math.radians(60 * k - 30)), cy + (radius - 4) * math.sin(math.radians(60 * k - 30)))
        for k in range(6)
    ]
    d.polygon(inner, outline=(*GOLD, 120))
    scaled = icon.resize((icon_size, icon_size), Image.Resampling.LANCZOS)
    img.alpha_composite(scaled, (cx - icon_size // 2, cy - icon_size // 2))


def draw_portrait_card(img: Image.Image, cx: int, cy: int, size: int, portrait_name: str, accent: tuple[int, int, int], border: int = 3) -> None:
    p = load_rgba(f"sprites/portraits/{portrait_name}.png")
    p = cover_crop(p, size, size)
    # Circular-bevel diamond-cut mask
    mask = Image.new("L", (size, size), 0)
    md = ImageDraw.Draw(mask)
    cut = max(8, size // 6)
    md.polygon([
        (cut, 0), (size - cut, 0), (size, cut), (size, size - cut),
        (size - cut, size), (cut, size), (0, size - cut), (0, cut),
    ], fill=255)
    card = Image.new("RGBA", (size + border * 2, size + border * 2), (0, 0, 0, 0))
    cd = ImageDraw.Draw(card, "RGBA")
    s2 = size + border * 2
    c2 = cut + border
    cd.polygon([
        (c2, 0), (s2 - c2, 0), (s2, c2), (s2, s2 - c2),
        (s2 - c2, s2), (c2, s2), (0, s2 - c2), (0, c2),
    ], fill=(*PANEL_DARK, 245), outline=(*accent, 240))
    card.paste(p, (border, border), mask)
    add_radial_glow(img, cx, cy, int(size * 0.9), accent, 90)
    img.alpha_composite(card, (cx - s2 // 2, cy - s2 // 2))


def make_welcome() -> Image.Image:
    base = cover_crop(load_rgba("lobby/background.png"), W, H)
    base = ImageEnhance.Brightness(base).enhance(0.68)
    base = ImageEnhance.Contrast(base).enhance(1.12)
    add_radial_glow(base, W // 2, H // 2 - 10, 210, JADE, 120)
    add_radial_glow(base, W // 2, H // 2 - 15, 130, GOLD, 105)

    d = ImageDraw.Draw(base, "RGBA")
    # Astrolabe orbital rings
    draw_diamond_ring(d, W // 2, H // 2 - 6, 138, GOLD, 110, 2)
    draw_diamond_ring(d, W // 2, H // 2 - 6, 104, JADE, 140, 2)
    draw_diamond_ring(d, W // 2, H // 2 - 6, 68, GOLD, 90, 1)

    crest = load_rgba("skill_choice/meridian_crest.png").resize((112, 116), Image.Resampling.LANCZOS)
    base.alpha_composite(crest, (W // 2 - 56, H // 2 - 64))

    # Fanned hero portrait showcase representing MYRIAD's roster
    roster = [
        ("sulan", 104, 218, 76, JADE),
        ("chixiao", 200, 178, 86, CRIMSON),
        ("lingyuan", 320, 152, 96, GOLD),
        ("yunsheng", 440, 178, 86, AZURE),
        ("jie", 536, 218, 76, VIOLET),
    ]
    for name, cx, cy, sz, accent in roster:
        draw_portrait_card(base, cx, cy, sz, name, accent, border=3)

    # Bottom glowing supply trio emblem strip
    for i, (spr, acc) in enumerate((
        ("sprites/supply_blood_pill.png", CRIMSON),
        ("sprites/cultivation/navigation/skills.png", GOLD),
        ("sprites/supply_mana_pill.png", AZURE),
    )):
        draw_hex_badge(base, W // 2 + (i - 1) * 86, 294, 28, load_rgba(spr), acc, 34)

    apply_vignette(base, 0.55)
    draw_ornate_frame(base, GOLD)
    return base


def make_page_lobby() -> Image.Image:
    base = cover_crop(load_rgba("lobby/background.png"), W, H)
    base = ImageEnhance.Brightness(base).enhance(0.62)
    add_radial_glow(base, W // 2, 150, 185, GOLD, 110)
    add_radial_glow(base, 140, 250, 130, JADE, 110)
    add_radial_glow(base, 500, 250, 130, VIOLET, 100)

    d = ImageDraw.Draw(base, "RGBA")
    # Floating sanctuary platform map schematic
    cx, cy = W // 2, 154
    d.ellipse((cx - 195, cy - 62, cx + 195, cy + 62), fill=(12, 30, 38, 175), outline=(*GOLD, 195), width=3)
    d.ellipse((cx - 145, cy - 44, cx + 145, cy + 44), outline=(*JADE, 135), width=2)

    # Connecting energy bridges from center Astrolabe to SW Training & SE Compendium
    for tx, ty, col in ((135, 252, JADE), (505, 252, VIOLET)):
        d.line((cx, cy + 12, tx, ty - 28), fill=(*col, 150), width=5)
        d.line((cx, cy + 12, tx, ty - 28), fill=(245, 255, 250, 160), width=2)

    # Center Astrolabe monument
    crest = load_rgba("skill_choice/meridian_crest.png").resize((92, 95), Image.Resampling.LANCZOS)
    base.alpha_composite(crest, (cx - 46, cy - 52))
    draw_diamond_ring(d, cx, cy - 4, 58, GOLD, 190, 2)

    # Left node: Training Ground portal emblem
    draw_hex_badge(base, 135, 252, 42, load_rgba("sprites/attributes/attack_speed.png"), JADE, 44)
    # Right node: Compendium / Character guide emblem
    draw_portrait_card(base, 505, 252, 74, "lingyuan", VIOLET, border=3)

    # Top miniature arena preview cards (3v3 & 5v5)
    for idx, (rel, x0, accent) in enumerate((("lobby/map_3v3.png", 34, AZURE), ("lobby/map_5v5.png", W - 184, GOLD))):
        banner = cover_crop(load_rgba(rel), 150, 56)
        d.rectangle((x0 - 2, 24, x0 + 152, 84), fill=(*PANEL_DARK, 230), outline=(*accent, 220), width=2)
        base.alpha_composite(banner, (x0, 26))

    apply_vignette(base, 0.5)
    draw_ornate_frame(base, JADE)
    return base


def make_page_training() -> Image.Image:
    base = cover_crop(load_rgba("draft/background.png"), W, H)
    base = ImageEnhance.Brightness(base).enhance(0.58)
    add_radial_glow(base, 148, 180, 150, JADE, 145)
    add_radial_glow(base, 448, 178, 165, GOLD, 115)

    d = ImageDraw.Draw(base, "RGBA")
    # Perspective training courtyard floor grid
    floor_y = 225
    d.polygon([(36, H - 18), (W - 36, H - 18), (565, 195), (75, 195)], fill=(12, 32, 38, 195), outline=(*JADE, 140))
    for i in range(1, 7):
        t = i / 7.0
        y = int(195 + (H - 18 - 195) * (t ** 1.2))
        x_l = int(75 - 39 * t)
        x_r = int(565 + 39 * t)
        d.line((x_l, y, x_r, y), fill=(*JADE, 55), width=1)
    for i in range(-3, 4):
        d.line((W // 2 + i * 54, 195, W // 2 + i * 92, H - 18), fill=(*JADE, 55), width=1)

    # Left: Glowing Jade Training Portal Gate
    px, py = 148, 175
    for r, a in ((78, 70), (64, 130), (50, 210)):
        d.ellipse((px - r, py - r - 12, px + r, py + r - 12), outline=(*JADE_BRIGHT, a), width=4)
    d.ellipse((px - 44, py - 56, px + 44, py + 32), fill=(36, 132, 116, 170), outline=(*GOLD, 220), width=3)
    d.ellipse((px - 72, py + 44, px + 72, py + 76), fill=(48, 190, 158, 85), outline=(*JADE_BRIGHT, 225), width=3)

    # Curved travel trajectory arrow from Portal to Training Arena
    for step in range(9):
        t = step / 8.0
        ax = int(224 + t * 102)
        ay = int(172 - math.sin(t * math.pi) * 34)
        rad = 4 + (2 if step == 8 else 0)
        d.ellipse((ax - rad, ay - rad, ax + rad, ay + rad), fill=(*GOLD, 160 + step * 10))
    d.polygon([(340, 172), (324, 162), (324, 182)], fill=(*GOLD, 245))

    # Right: Practice Arena Target Rings + Hero & Dummy silhouettes + Training Toggles
    tx, ty = 468, 228
    d.ellipse((tx - 96, ty - 34, tx + 96, ty + 34), fill=(26, 46, 52, 170), outline=(*GOLD, 210), width=2)
    d.ellipse((tx - 58, ty - 20, tx + 58, ty + 20), outline=(*CRIMSON, 195), width=2)
    # Stylized glowing sword-arc slash sweeping across dummy
    d.arc((tx - 108, ty - 115, tx + 108, ty + 35), start=205, end=340, fill=(*JADE_BRIGHT, 225), width=6)
    d.arc((tx - 102, ty - 108, tx + 102, ty + 28), start=210, end=335, fill=(*GOLD, 180), width=3)

    # Practice Dummy statue (clean geometric armor-stand silhouette)
    d.rectangle((tx - 14, ty - 82, tx + 14, ty - 54), fill=(196, 158, 108, 245), outline=(*GOLD, 255), width=2)
    d.rectangle((tx - 24, ty - 50, tx + 24, ty - 10), fill=(140, 96, 62, 245), outline=(*GOLD, 235), width=2)
    d.rectangle((tx - 38, ty - 46, tx + 38, ty - 34), fill=(168, 124, 82, 245), outline=(*GOLD, 220), width=2)
    d.rectangle((tx - 6, ty - 10, tx + 6, ty + 14), fill=(110, 78, 52, 245))
    # HP bar above dummy
    d.rectangle((tx - 38, ty - 98, tx + 38, ty - 89), fill=(10, 18, 22, 235), outline=(*GOLD, 210), width=1)
    d.rectangle((tx - 36, ty - 96, tx + 16, ty - 91), fill=(*CRIMSON, 245))

    # Top-right training utility badges (Cooldown reset, Full HP, Unlimited Gold, Role Switch)
    badges = [
        ("sprites/attributes/cooldown_reduction.png", JADE),
        ("sprites/attributes/max_health.png", CRIMSON),
        ("sprites/attributes/max_mana.png", AZURE),
        ("sprites/cultivation/navigation/skills.png", GOLD),
    ]
    for i, (spr, acc) in enumerate(badges):
        draw_hex_badge(base, 368 + i * 64, 62, 25, load_rgba(spr), acc, 28)

    apply_vignette(base, 0.52)
    draw_ornate_frame(base, JADE)
    return base


def make_page_supplies() -> Image.Image:
    base = cover_crop(load_rgba("draft/background.png"), W, H)
    base = ImageEnhance.Brightness(base).enhance(0.50)
    add_radial_glow(base, 175, 118, 145, CRIMSON, 130)
    add_radial_glow(base, 320, 112, 135, AZURE, 125)
    add_radial_glow(base, 485, 118, 145, JADE, 120)
    add_radial_glow(base, W // 2, 266, 170, GOLD, 95)

    d = ImageDraw.Draw(base, "RGBA")
    # Top row: All 5 real MYRIAD 64x64 supply icons on glowing bronze pedestals
    supplies = [
        ("sprites/supply_blood_pill.png", 92, 108, CRIMSON),
        ("sprites/supply_mana_pill.png", 206, 108, AZURE),
        ("sprites/supply_scout_totem.png", 320, 108, JADE),
        ("sprites/supply_true_sight_charm.png", 434, 108, VIOLET),
        ("sprites/supply_spirit_snare.png", 548, 108, GOLD),
    ]
    for rel, cx, cy, acc in supplies:
        draw_hex_badge(base, cx, cy, 44, load_rgba(rel), acc, 54)

    # Bottom-left: Enlarged 3-slot Tactical Belt visual diagram
    bx, by, bw, bh = 54, 214, 264, 104
    d.rounded_rectangle((bx, by, bx + bw, by + bh), radius=10, fill=(10, 24, 31, 235), outline=(*GOLD, 225), width=2)
    slot_specs = [
        ("sprites/supply_blood_pill.png", CRIMSON, 0.72),
        ("sprites/supply_scout_totem.png", JADE, 0.0),
        ("sprites/supply_spirit_snare.png", GOLD, 0.0),
    ]
    for i, (rel, acc, prog) in enumerate(slot_specs):
        sx = bx + 18 + i * 80
        sy = by + 18
        d.rounded_rectangle((sx, sy, sx + 68, sy + 68), radius=6, fill=(16, 36, 44, 245), outline=(*acc, 235), width=2)
        if prog > 0:
            d.rectangle((sx + 4, sy + 4, sx + 4 + int(60 * prog), sy + 9), fill=(*acc, 245))
        icon = load_rgba(rel).resize((46, 46), Image.Resampling.LANCZOS)
        base.alpha_composite(icon, (sx + 11, sy + 13))

    # Connecting glow arrow from Belt Slot 1 to Radial Wheel
    d.line((328, 266, 392, 266), fill=(*GOLD, 210), width=4)
    d.polygon([(404, 266), (388, 256), (388, 276)], fill=(*GOLD, 245))

    # Bottom-right: 5-Sector Tactical Supply Wheel schematic (hold Z)
    wx, wy, wr_out, wr_in = 502, 264, 72, 24
    add_radial_glow(base, wx, wy, 95, GOLD, 100)
    d.ellipse((wx - wr_out, wy - wr_out, wx + wr_out, wy + wr_out), fill=(11, 26, 34, 235), outline=(*GOLD, 235), width=3)
    wheel_items = [
        ("sprites/supply_blood_pill.png", CRIMSON),
        ("sprites/supply_mana_pill.png", AZURE),
        ("sprites/supply_true_sight_charm.png", VIOLET),
        ("sprites/supply_scout_totem.png", JADE),
        ("sprites/supply_spirit_snare.png", GOLD),
    ]
    for i, (rel, acc) in enumerate(wheel_items):
        ang = math.radians(-90 + i * 72)
        sep = math.radians(-90 + i * 72 - 36)
        d.line(
            (wx + wr_in * math.cos(sep), wy + wr_in * math.sin(sep), wx + wr_out * math.cos(sep), wy + wr_out * math.sin(sep)),
            fill=(*GOLD_DIM, 150),
            width=2,
        )
        ix = int(wx + 48 * math.cos(ang))
        iy = int(wy + 48 * math.sin(ang))
        d.ellipse((ix - 17, iy - 17, ix + 17, iy + 17), fill=(16, 36, 44, 235), outline=(*acc, 235), width=2)
        icon = load_rgba(rel).resize((24, 24), Image.Resampling.LANCZOS)
        base.alpha_composite(icon, (ix - 12, iy - 12))
    d.ellipse((wx - wr_in, wy - wr_in, wx + wr_in, wy + wr_in), fill=(10, 22, 28, 245), outline=(*JADE, 235), width=2)

    apply_vignette(base, 0.5)
    draw_ornate_frame(base, GOLD)
    return base


def make_page_combat() -> Image.Image:
    base = cover_crop(load_rgba("draft/background.png"), W, H)
    base = ImageEnhance.Brightness(base).enhance(0.54)
    add_radial_glow(base, 195, 180, 175, JADE, 125)
    add_radial_glow(base, 470, 180, 175, GOLD, 125)

    d = ImageDraw.Draw(base, "RGBA")
    # Left half: Dual-branch Meridian Skill Tree constellation
    mx, my = 186, 182
    crest = load_rgba("skill_choice/meridian_crest.png").resize((136, 142), Image.Resampling.LANCZOS)
    base.alpha_composite(crest, (mx - 68, my - 71))
    draw_diamond_ring(d, mx, my, 92, JADE, 150, 2)

    # Diverging dual branch nodes (Branch A vs Branch B)
    branch_nodes = [
        (mx - 88, my - 68, JADE, "sprites/cultivation/navigation/skills.png"),
        (mx + 88, my - 68, GOLD, "sprites/cultivation/navigation/skills.png"),
        (mx - 88, my + 74, AZURE, "sprites/attributes/spell_power.png"),
        (mx + 88, my + 74, CRIMSON, "sprites/attributes/physical_attack.png"),
    ]
    for nx, ny, acc, spr in branch_nodes:
        d.line((mx, my, nx, ny), fill=(*acc, 185), width=4)
        d.line((mx, my, nx, ny), fill=(255, 252, 238, 150), width=1)
        draw_hex_badge(base, nx, ny, 30, load_rgba(spr), acc, 30)

    # Right half: 6-attribute crystal ring & 4-point / 8-point mastery milestones
    ax, ay = 472, 168
    draw_diamond_ring(d, ax, ay, 88, GOLD, 175, 2)
    draw_hex_badge(base, ax, ay, 34, load_rgba("sprites/cultivation/navigation/attributes.png"), GOLD, 36)
    attrs = [
        ("sprites/attributes/physical_attack.png", CRIMSON),
        ("sprites/attributes/spell_power.png", AZURE),
        ("sprites/attributes/attack_speed.png", GOLD),
        ("sprites/attributes/movement_speed.png", JADE),
        ("sprites/attributes/physical_defense.png", (205, 175, 130)),
        ("sprites/attributes/cooldown_reduction.png", VIOLET),
    ]
    for i, (rel, acc) in enumerate(attrs):
        ang = math.radians(-90 + i * 60)
        px = int(ax + 88 * math.cos(ang))
        py = int(ay + 88 * math.sin(ang))
        draw_hex_badge(base, px, py, 24, load_rgba(rel), acc, 24)

    # Bottom right mastery progression bar (0 -> 4 mastery -> 8 empower)
    bar_x, bar_y, bar_w = 368, 304, 210
    d.rounded_rectangle((bar_x, bar_y, bar_x + bar_w, bar_y + 18), radius=6, fill=(10, 22, 28, 235), outline=(*GOLD, 210), width=2)
    for k in range(8):
        sx = bar_x + 8 + k * 24
        col = JADE if k < 4 else GOLD
        d.rounded_rectangle((sx, bar_y + 4, sx + 18, bar_y + 14), radius=2, fill=(*col, 235))

    apply_vignette(base, 0.5)
    draw_ornate_frame(base, GOLD)
    return base


def make_page_match() -> Image.Image:
    base = cover_crop(load_rgba("minimap/maps/cherry_rift_frontline_3v3_v2.png"), W, H)
    base = ImageEnhance.Brightness(base).enhance(0.76)
    base = ImageEnhance.Contrast(base).enhance(1.12)
    add_radial_glow(base, 118, 272, 145, AZURE, 155)
    add_radial_glow(base, 522, 88, 145, CRIMSON, 155)
    add_radial_glow(base, W // 2, H // 2, 110, GOLD, 80)

    d = ImageDraw.Draw(base, "RGBA")
    # Glowing frontline lane vector from Guardian Base -> Towers -> Destruction Base
    pts = [(118, 272), (218, 224), (320, 180), (422, 136), (522, 88)]
    d.line(pts, fill=(*GOLD, 195), width=5)
    d.line(pts, fill=(255, 248, 222, 175), width=2)

    # Guardian & Destruction Nexus crystal badges
    draw_diamond_ring(d, 118, 272, 42, AZURE, 235, 3)
    d.polygon([(118, 240), (144, 272), (118, 304), (92, 272)], fill=(*AZURE, 220), outline=(235, 250, 255, 255))

    draw_diamond_ring(d, 522, 88, 42, CRIMSON, 235, 3)
    d.polygon([(522, 56), (548, 88), (522, 120), (496, 88)], fill=(*CRIMSON, 220), outline=(255, 235, 235, 255))

    # Tower markers along lane
    for tx, ty, col in ((218, 224, AZURE), (422, 136, CRIMSON)):
        d.ellipse((tx - 16, ty - 16, tx + 16, ty + 16), fill=(12, 24, 30, 235), outline=(*col, 240), width=3)
        d.rectangle((tx - 5, ty - 8, tx + 5, ty + 8), fill=(*col, 240))

    # Flanking Jungle Boss Buff icons
    buffs = [
        ("sprites/buff_icons/azure_horn.png", 172, 108, AZURE),
        ("sprites/buff_icons/gale_roc.png", 268, 72, JADE),
        ("sprites/buff_icons/vermilion_flame.png", 468, 254, CRIMSON),
        ("sprites/buff_icons/obsidian_tortoise.png", 374, 290, GOLD),
    ]
    for rel, bx, by, acc in buffs:
        draw_hex_badge(base, bx, by, 26, load_rgba(rel), acc, 28)

    # Center clash emblem
    draw_diamond_ring(d, W // 2, H // 2, 28, GOLD, 230, 2)
    d.ellipse((W // 2 - 12, H // 2 - 12, W // 2 + 12, H // 2 + 12), fill=(*GOLD, 220))

    apply_vignette(base, 0.52)
    draw_ornate_frame(base, GOLD)
    return base


def main() -> None:
    OUT.mkdir(parents=True, exist_ok=True)
    builders = {
        "welcome.png": make_welcome,
        "page_lobby.png": make_page_lobby,
        "page_training.png": make_page_training,
        "page_supplies.png": make_page_supplies,
        "page_combat.png": make_page_combat,
        "page_match.png": make_page_match,
    }
    for name, fn in builders.items():
        img = fn().convert("RGB")
        target = OUT / name
        img.save(target, format="PNG", optimize=True)
        print(f"Generated {target.relative_to(ROOT)} ({img.size[0]}x{img.size[1]})")


if __name__ == "__main__":
    main()
