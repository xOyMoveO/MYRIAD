"""Generate Cendu's stepped pixel-art VFX atlases and restrained additive light masks."""

from __future__ import annotations

import argparse
from math import atan2, cos, exp, hypot, pi, sin
from pathlib import Path
import random

from PIL import Image, ImageDraw, ImageFont


ROOT = Path(__file__).resolve().parents[2]
DESTINATION = ROOT / "src/main/resources/assets/myriad/textures/particle/vfx"

# Stepped hue-shifted palette anchored with dark slate/umber values for daylight & night contrast.
INK_TEAL = (18, 42, 54, 255)       # #122A36
RAIN_SLATE = (39, 72, 89, 255)     # #274859
DEEP_UMBER = (70, 38, 20, 255)     # #462614
COPPER_DARK = (140, 88, 50, 255)   # #8C5832
COPPER_MID = (196, 138, 79, 255)   # #C48A4F
COPPER_HOT = (242, 188, 114, 255)  # #F2BC72
IVORY = (255, 248, 223, 255)       # #FFF8DF
HAWSER = (218, 112, 64, 255)       # #DA7040
TEAL_DEEP = (36, 91, 107, 255)     # #245B6B
TEAL_MID = (61, 184, 181, 255)     # #3DB8B5
TEAL_BRIGHT = (140, 238, 230, 255) # #8CEEE6
FOAM_WHITE = (232, 255, 252, 255)  # #E8FFFC

BAYER_4X4 = (
    (0, 8, 2, 10),
    (12, 4, 14, 6),
    (3, 11, 1, 9),
    (15, 7, 13, 5),
)


def bayer_keep(x: int, y: int, threshold: float) -> bool:
    if threshold >= 1.0:
        return True
    if threshold <= 0.0:
        return False
    return (BAYER_4X4[y & 3][x & 3] + 0.5) / 16.0 < threshold


def add_dark_outline(img: Image.Image, outline_rgba: tuple[int, int, int, int]) -> Image.Image:
    """Add a 1px crisp dark anchor border around opaque pixels without blurring."""
    w, h = img.size
    src = img.load()
    out = img.copy()
    dst = out.load()
    for y in range(h):
        for x in range(w):
            if src[x, y][3] > 0:
                continue
            has_neighbor = False
            for dx, dy in ((1, 0), (-1, 0), (0, 1), (0, -1)):
                nx, ny = x + dx, y + dy
                if 0 <= nx < w and 0 <= ny < h and src[nx, ny][3] > 0:
                    has_neighbor = True
                    break
            if has_neighbor:
                dst[x, y] = outline_rgba
    return out


def dither_erode(img: Image.Image, keep_fn) -> Image.Image:
    """Apply ordered Bayer 4x4 alpha erosion without introducing soft alpha mush."""
    w, h = img.size
    out = img.copy()
    px = out.load()
    for y in range(h):
        for x in range(w):
            if px[x, y][3] == 0:
                continue
            if not bayer_keep(x, y, keep_fn(x, y)):
                px[x, y] = (0, 0, 0, 0)
    return out


def draw_edge_frame(phase: int) -> Image.Image:
    """64x32 native pixel spear-lance silhouette pointing +X, upscaled 4x nearest to 256x128."""
    w, h = 64, 32
    img = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    px = img.load()
    cy = 15.5
    tip_x = (56, 59, 60, 59)[phase]
    tail_x = (10, 4, 14, 26)[phase]
    half_h = (6.2, 5.4, 4.4, 3.0)[phase]

    for y in range(h):
        dy = y - cy
        for x in range(tail_x, tip_x + 1):
            u = (x - tail_x) / max(1, tip_x - tail_x)
            # Taper sharply to a spear point at +X, notched chevron tail at -X.
            profile = (sin(min(1.0, u * 1.15) * pi * 0.5) ** 0.7) * (1.0 - max(0.0, u - 0.55) / 0.45 * 0.85)
            if u > 0.78:
                profile = max(0.22, (1.0 - u) / 0.22 * 0.72)
            # Trailing swallowtail cutout on left edge
            notch = u < 0.20 and abs(dy) < (1.0 - u / 0.20) * (half_h * 0.55)
            if notch:
                continue
            # Speed notches along tail in phases 1..2
            if phase in (1, 2) and 0.15 < u < 0.48 and ((x + abs(int(dy))) % 7 == 0) and abs(dy) > half_h * profile * 0.68:
                continue
            if abs(dy) <= half_h * profile:
                norm_y = abs(dy) / max(0.5, half_h * profile)
                if phase == 0:
                    color = IVORY if (norm_y < 0.42 and u > 0.25) else COPPER_HOT if norm_y < 0.75 else COPPER_MID
                elif phase == 1:
                    if norm_y < 0.28 and u > 0.30:
                        color = IVORY
                    elif norm_y < 0.58:
                        color = COPPER_HOT if dy <= 0 else TEAL_BRIGHT
                    else:
                        color = COPPER_MID if dy <= 0 else TEAL_MID
                elif phase == 2:
                    if norm_y < 0.25 and u > 0.52:
                        color = COPPER_HOT
                    elif dy < 0:
                        color = COPPER_MID if u > 0.45 else COPPER_DARK
                    else:
                        color = TEAL_MID if u > 0.40 else TEAL_DEEP
                else:
                    # Phase 3: fragmented tip shards
                    if (x * 3 + y * 5) % 4 == 0:
                        continue
                    color = COPPER_HOT if (u > 0.65 and norm_y < 0.45) else TEAL_MID if dy > 0 else COPPER_DARK
                px[x, y] = color

    # Detached trailing speed flecks on frames 1..3
    rng = random.Random(100 + phase)
    fleck_count = (2, 5, 7, 6)[phase]
    for _ in range(fleck_count):
        fx = rng.randint(2, max(4, tail_x + 12))
        fy = int(round(cy + rng.uniform(-7.0, 7.0)))
        if 1 <= fx < w - 2 and 1 <= fy < h - 1:
            px[fx, fy] = HAWSER if rng.random() < 0.45 else TEAL_BRIGHT
            if phase < 3 and fx + 1 < w - 1:
                px[fx + 1, fy] = COPPER_MID

    if phase >= 2:
        erode_min = 0.25 if phase == 2 else 0.12
        img = dither_erode(img, lambda x, y: erode_min + 0.85 * ((x - tail_x) / max(1, tip_x - tail_x)))
    img = add_dark_outline(img, DEEP_UMBER if phase <= 1 else INK_TEAL)
    return img.resize((256, 128), Image.Resampling.NEAREST)


def draw_wake_frame(phase: int) -> Image.Image:
    """64x32 native pixel tidal wake surging +X and dissolving cleanly, upscaled 4x nearest."""
    w, h = 64, 32
    img = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    px = img.load()
    cy = 15.5
    head_x = (54, 58, 60, 59)[phase]
    tail_x = (6, 4, 12, 22)[phase]
    amp = (2.8, 3.6, 4.2, 3.2)[phase]
    thick = (5.8, 6.4, 5.2, 3.4)[phase]

    for x in range(tail_x, head_x + 1):
        u = (x - tail_x) / max(1, head_x - tail_x)
        # Curled tidal spine wave shifting forward across frames
        spine = cy + sin(u * 4.4 - phase * 0.9) * amp * (0.35 + 0.65 * u)
        local_half = thick * (0.25 + 0.75 * sin(min(1.0, u * 0.92) * pi * 0.65)) * (1.0 - max(0.0, u - 0.80) / 0.20 * 0.75)
        for y in range(1, h - 1):
            dist = y - spine
            if abs(dist) > local_half:
                continue
            # Wave curl notches along outer edges
            edge_wave = sin(x * 0.45 - phase * 1.4) * 1.1
            if abs(dist) > local_half - 1.0 + edge_wave * 0.6:
                continue
            if phase == 0:
                color = FOAM_WHITE if abs(dist) < 1.3 and u > 0.45 else TEAL_BRIGHT if dist < 0 else TEAL_MID
            elif phase == 1:
                color = FOAM_WHITE if (dist < -local_half * 0.25 and u > 0.35) else TEAL_BRIGHT if abs(dist) < local_half * 0.55 else TEAL_DEEP
            elif phase == 2:
                color = TEAL_BRIGHT if (dist < 0 and u > 0.48) else TEAL_MID if abs(dist) < local_half * 0.60 else TEAL_DEEP
            else:
                color = TEAL_BRIGHT if (u > 0.68 and abs(dist) < 1.2) else TEAL_MID if dist < 0 else TEAL_DEEP
            px[x, y] = color

    # Copper-fleck accents along the crest on phases 0..2
    rng = random.Random(200 + phase)
    for _ in range((4, 6, 5, 4)[phase]):
        fx = rng.randint(max(2, tail_x + 4), head_x - 2)
        u = (fx - tail_x) / max(1, head_x - tail_x)
        fy = int(round(cy + sin(u * 4.4 - phase * 0.9) * amp * (0.35 + 0.65 * u) + rng.uniform(-5.5, 5.5)))
        if 1 <= fy < h - 1:
            px[fx, fy] = COPPER_HOT if phase <= 1 else COPPER_MID

    if phase >= 2:
        base_keep = 0.30 if phase == 2 else 0.10
        img = dither_erode(img, lambda x, y: base_keep + 0.85 * ((x - tail_x) / max(1, head_x - tail_x)))
    img = add_dark_outline(img, INK_TEAL)
    return img.resize((256, 128), Image.Resampling.NEAREST)


def draw_sweep_frame(phase: int) -> Image.Image:
    """64x32 unified cleave blade: top (y=0) is outer cutting edge, bottom is inner wake, right (+X) is lead."""
    w, h = 64, 32
    img = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    px = img.load()
    head_x = (56, 60, 60, 59)[phase]
    tail_x = (14, 4, 16, 28)[phase]

    for x in range(tail_x, head_x + 1):
        u = (x - tail_x) / max(1, head_x - tail_x)
        # Asymmetric blade envelope: razor tip at right (u->1), thick shoulder at u~0.75, tapering cleanly toward tail (u->0)
        tip_taper = 1.0 if u < 0.84 else max(0.18, (1.0 - u) / 0.16)
        tail_taper = sin(min(1.0, u / 0.72) * pi * 0.5) ** 0.85
        span = (21.0 if phase <= 1 else 18.0 if phase == 2 else 13.0) * tip_taper * tail_taper
        top_y = 2.0 + (1.0 - tip_taper) * 4.0 + (1.0 - tail_taper) * 2.5
        bot_y = min(h - 2.0, top_y + max(2.2, span))

        for y in range(int(top_y), int(bot_y) + 1):
            v_local = (y - top_y) / max(1.0, bot_y - top_y)
            # Organic serrated inner wake edge near bottom
            if v_local > 0.72 and ((x * 5 + phase * 3) % 7 < 2):
                continue
            if phase == 0:
                # 1-frame white-hot hero cutting edge fused into copper + deep teal wake
                if v_local < 0.28 and u > 0.25:
                    color = IVORY
                elif v_local < 0.52:
                    color = COPPER_HOT if u > 0.35 else COPPER_MID
                elif v_local < 0.76:
                    color = TEAL_BRIGHT
                else:
                    color = TEAL_MID
            elif phase == 1:
                if v_local < 0.18 and u > 0.45:
                    color = IVORY
                elif v_local < 0.42:
                    color = COPPER_HOT if u > 0.30 else COPPER_MID
                elif v_local < 0.62:
                    color = HAWSER if u > 0.55 else COPPER_DARK
                elif v_local < 0.84:
                    color = TEAL_BRIGHT if u > 0.40 else TEAL_MID
                else:
                    color = TEAL_DEEP
            elif phase == 2:
                if v_local < 0.25 and u > 0.58:
                    color = COPPER_HOT
                elif v_local < 0.48:
                    color = COPPER_MID if u > 0.35 else COPPER_DARK
                elif v_local < 0.80:
                    color = TEAL_MID
                else:
                    color = TEAL_DEEP
            else:
                if v_local < 0.38 and u > 0.65:
                    color = COPPER_HOT
                elif v_local < 0.60:
                    color = COPPER_MID
                else:
                    color = TEAL_MID if v_local < 0.82 else TEAL_DEEP
            px[x, y] = color

    # Detached trailing foam/copper droplets behind the tail on phases 1..3
    rng = random.Random(300 + phase)
    for _ in range((2, 6, 8, 6)[phase]):
        fx = rng.randint(1, max(3, tail_x + 14))
        fy = rng.randint(5, 27)
        px[fx, fy] = COPPER_HOT if rng.random() < 0.4 else TEAL_BRIGHT

    if phase >= 2:
        erode_base = 0.22 if phase == 2 else 0.08
        img = dither_erode(img, lambda x, y: erode_base + 0.90 * ((x - tail_x) / max(1, head_x - tail_x)))
    img = add_dark_outline(img, INK_TEAL)
    return img.resize((256, 128), Image.Resampling.NEAREST)


def draw_impact_frame(phase: int) -> Image.Image:
    """64x64 asymmetric crisp starburst with hollowing center on f1..f3 to keep crosshair legible."""
    side = 64
    img = Image.new("RGBA", (side, side), (0, 0, 0, 0))
    px = img.load()
    cx = cy = 31.5

    # Asymmetric directional rays (7 rays at uneven angles/lengths, NOT a symmetrical clockface)
    rays = (
        (-0.25, 1.00, True),
        (0.42, 0.78, False),
        (1.18, 0.92, True),
        (2.05, 0.72, False),
        (2.85, 0.96, True),
        (-2.32, 0.80, False),
        (-1.38, 0.88, True),
    )
    outer_scale = (19.0, 25.5, 28.5, 29.5)[phase]
    inner_clear = (0.0, 5.5, 10.5, 16.0)[phase]

    for y in range(1, side - 1):
        for x in range(1, side - 1):
            dx, dy = x - cx, y - cy
            dist = hypot(dx, dy)
            if dist < inner_clear or dist > outer_scale:
                continue
            ang = atan2(dy, dx)
            # Compute closest ray envelope
            best = 0.0
            is_copper = True
            for base_ang, length_mult, warm in rays:
                diff = abs((ang - base_ang + pi) % (2 * pi) - pi)
                width = (0.28 if warm else 0.22) * (1.0 - dist / (outer_scale * 1.15))
                if diff < width:
                    score = (1.0 - diff / max(0.05, width)) * length_mult
                    if score > best:
                        best = score
                        is_copper = warm
            core_ring = dist < (9.5, 9.0, 0.0, 0.0)[phase] and dist >= inner_clear
            if not core_ring and dist > outer_scale * (0.35 + 0.65 * best):
                continue

            if phase == 0:
                if dist < 5.0:
                    color = IVORY
                elif dist < 10.5:
                    color = COPPER_HOT if is_copper else TEAL_BRIGHT
                else:
                    color = COPPER_MID if is_copper else TEAL_MID
            elif phase == 1:
                if dist < 8.5 and best > 0.35:
                    color = IVORY
                elif is_copper:
                    color = COPPER_HOT if dist < outer_scale * 0.62 else HAWSER
                else:
                    color = TEAL_BRIGHT if dist < outer_scale * 0.58 else TEAL_MID
            elif phase == 2:
                if (x + y) % 3 == 0 and dist < 16.0:
                    continue
                color = (COPPER_HOT if dist < 21.0 else COPPER_MID) if is_copper else TEAL_MID
            else:
                if (x + y) % 2 == 1 and dist < 21.0:
                    continue
                color = COPPER_MID if is_copper else TEAL_BRIGHT
            px[x, y] = color

    # Asymmetric detached sparks
    rng = random.Random(400 + phase)
    for _ in range((4, 8, 10, 7)[phase]):
        ang = rng.uniform(0, 2 * pi)
        r = rng.uniform(max(8.0, inner_clear + 2), 29.0)
        sx = int(round(cx + cos(ang) * r))
        sy = int(round(cy + sin(ang) * r))
        if 1 <= sx < side - 1 and 1 <= sy < side - 1:
            px[sx, sy] = IVORY if phase == 0 else HAWSER if rng.random() < 0.5 else TEAL_BRIGHT

    if phase >= 2:
        img = dither_erode(img, lambda x, y: 0.35 if phase == 2 else 0.22)
    img = add_dark_outline(img, DEEP_UMBER if phase == 0 else INK_TEAL)
    return img.resize((256, 256), Image.Resampling.NEAREST)


def draw_rim_frame(phase: int) -> Image.Image:
    """64x64 bold stepped tidal shock-ring with directional top-left shading and organic breaks."""
    side = 64
    img = Image.new("RGBA", (side, side), (0, 0, 0, 0))
    px = img.load()
    cx = cy = 31.5
    radius = (14.5, 21.0, 26.0, 29.0)[phase]
    thickness = (3.4, 3.6, 2.8, 1.8)[phase]

    for y in range(1, side - 1):
        for x in range(1, side - 1):
            dx, dy = x - cx, y - cy
            ang = atan2(dy, dx)
            # Subtle organic ripple & directional gaps in later frames
            wobble = 1.1 * sin(3 * ang + phase * 0.8) + 0.6 * cos(5 * ang - phase * 0.5)
            d = abs(hypot(dx, dy) - (radius + wobble))
            if d > thickness:
                continue
            gap_signal = sin(2 * ang + 0.7) + 0.5 * cos(3 * ang - 1.1)
            if phase == 2 and gap_signal < -0.55:
                continue
            if phase == 3 and gap_signal < 0.05:
                continue
            # Top-left directional light (-dx - dy > 0 is lit)
            lit = (-dx - dy) / max(1.0, radius)
            if phase == 0:
                color = IVORY if (d < 1.2 and lit > 0.15) else COPPER_HOT if lit > -0.15 else TEAL_BRIGHT if d < 1.8 else TEAL_MID
            elif phase == 1:
                color = COPPER_HOT if (d < 1.3 and lit > 0.10) else TEAL_BRIGHT if lit > -0.25 else TEAL_MID
            elif phase == 2:
                color = COPPER_MID if (d < 1.0 and lit > 0.20) else TEAL_MID if lit > -0.20 else TEAL_DEEP
            else:
                color = COPPER_MID if lit > 0.25 else TEAL_MID
            px[x, y] = color

    if phase >= 2:
        img = dither_erode(img, lambda x, y: 0.68 if phase == 2 else 0.36)
    img = add_dark_outline(img, INK_TEAL)
    return img.resize((256, 256), Image.Resampling.NEAREST)


def draw_flakes_frame(phase: int) -> Image.Image:
    """32x32 asymmetric scattered droplets and bronze sparks with gravity arc, upscaled 4x nearest."""
    side = 32
    img = Image.new("RGBA", (side, side), (0, 0, 0, 0))
    px = img.load()
    cx = cy = 15.5
    # 9 seeded particles with varied angles, initial offsets, speeds, sizes, and gravity droop.
    particles = (
        (-2.6, 5.0, 3.0, 2, 1, COPPER_HOT),
        (-1.7, 4.5, 4.0, 2, 2, TEAL_BRIGHT),
        (-0.9, 5.5, 3.5, 1, 2, HAWSER),
        (-0.2, 4.0, 4.2, 2, 1, TEAL_MID),
        (0.5, 5.0, 3.8, 2, 2, COPPER_MID),
        (1.2, 4.5, 3.4, 1, 1, IVORY),
        (1.9, 5.2, 3.2, 2, 1, TEAL_BRIGHT),
        (2.4, 4.2, 3.6, 1, 2, HAWSER),
        (2.9, 4.8, 2.8, 1, 1, COPPER_HOT),
    )
    t = phase / 3.0
    for idx, (ang, r0, speed, pw, ph, color) in enumerate(particles):
        if phase == 3 and idx % 2 == 1:
            continue
        r = r0 + speed * (t * 2.1)
        x0 = int(round(cx + cos(ang) * r))
        y0 = int(round(cy + sin(ang) * r + 3.6 * t * t))  # subtle gravity droop (+Y = down)
        w_cur = 1 if phase >= 2 else pw
        h_cur = 1 if phase == 3 else ph
        for dy in range(h_cur):
            for dx in range(w_cur):
                x, y = x0 + dx, y0 + dy
                if 1 <= x < side - 1 and 1 <= y < side - 1:
                    px[x, y] = color

    img = add_dark_outline(img, INK_TEAL)
    return img.resize((128, 128), Image.Resampling.NEAREST)


def glow_line(x: float, y: float, phase: int) -> float:
    head = 0.48 - 0.16 * phase
    envelope = min(1.0, (x + 0.90) * 2.4, (0.94 - x) * 6.5)
    hot = exp(-((x - head) / 0.34) ** 2)
    y -= sin(x * 2.6 + phase * 0.35) * 0.045
    penumbra = exp(-(y / (0.24 + 0.03 * phase)) ** 2)
    ridge = exp(-(y / (0.08 + 0.01 * phase)) ** 2)
    decay = (1.0, 0.85, 0.62, 0.38)[phase]
    return max(0.0, envelope) * decay * (penumbra * (0.20 + 0.28 * hot) + ridge * (0.34 + 0.22 * hot))


def glow_burst(x: float, y: float, phase: int) -> float:
    extent = 0.48 + 0.10 * phase
    distance = hypot(x, y)
    decay = (1.0, 0.78, 0.46, 0.22)[phase]
    # Hollow center slightly in later frames so night white-out is avoided
    center_hole = 1.0 if phase == 0 else min(1.0, distance / (0.14 * phase))
    haze = exp(-(distance / (0.22 + 0.04 * phase)) ** 2) * center_hole
    streak = max(
        exp(-(y / 0.055) ** 2) * exp(-(x / extent) ** 4),
        exp(-(x / 0.055) ** 2) * exp(-(y / (extent * 0.68)) ** 4),
    )
    return decay * (haze * 0.58 + streak * 0.36)


def glow_rim(x: float, y: float, phase: int) -> float:
    radius = (0.44, 0.62, 0.74, 0.81)[phase]
    edge = hypot(x, y) - radius
    arc = 0.74 + 0.26 * cos(3 * atan2(y, x) + phase * 0.7)
    decay = (0.92, 0.86, 0.62, 0.34)[phase]
    return decay * arc * (0.62 * exp(-(edge / 0.040) ** 2) + 0.22 * exp(-(edge / 0.105) ** 2))


def write_glows() -> dict[str, Image.Image]:
    """Build stepped pixel-grid additive light masks (no smooth airbrush halos)."""
    atlases: dict[str, Image.Image] = {}
    for label, native_h, effect in (("line", 32, glow_line), ("burst", 64, glow_burst), ("rim", 64, glow_rim)):
        native_w = 64
        out_w, out_h = native_w * 4, native_h * 4
        atlas = Image.new("RGBA", (out_w * 4, out_h))
        for phase in range(4):
            native = Image.new("RGBA", (native_w, native_h), (0, 0, 0, 0))
            px = native.load()
            for y in range(1, native_h - 1):
                ny = 2 * (y + 0.5) / native_h - 1
                for x in range(1, native_w - 1):
                    nx = 2 * (x + 0.5) / native_w - 1
                    val = min(1.0, max(0.0, effect(nx, ny, phase)))
                    # Quantize to crisp pixel-art light steps with Bayer dither at outer falloff.
                    if val < 0.14:
                        a = 0
                    elif val < 0.34:
                        a = 64 if bayer_keep(x, y, (val - 0.14) / 0.20) else 0
                    elif val < 0.62:
                        a = 144
                    else:
                        a = 224
                    if a > 0:
                        px[x, y] = (255, 255, 255, a)
            frame = native.resize((out_w, out_h), Image.Resampling.NEAREST)
            atlas.paste(frame, (phase * out_w, 0))
        atlas.save(DESTINATION / f"cendu_glow_{label}.png", optimize=True)
        atlases[f"glow_{label}"] = atlas
    return atlases


def write_preview(atlases: dict[str, Image.Image], preview_path: Path) -> None:
    """Render a labelled contact sheet on both daylight grey and midnight navy backgrounds."""
    preview_path.parent.mkdir(parents=True, exist_ok=True)
    order = ["edge", "wake", "sweep", "impact", "rim", "flakes", "glow_line", "glow_burst", "glow_rim"]
    cell_w = 512
    row_h = 148
    pad = 16
    sheet_w = pad * 3 + cell_w * 2
    sheet_h = pad * 2 + row_h * len(order) + 32
    sheet = Image.new("RGBA", (sheet_w, sheet_h), (28, 32, 38, 255))
    draw = ImageDraw.Draw(sheet)
    font = ImageFont.load_default()
    draw.text((pad, 8), "DAYLIGHT BACKING (#9AA2AB)", fill=(240, 240, 240, 255), font=font)
    draw.text((pad * 2 + cell_w, 8), "NIGHT BACKING (#111926)", fill=(160, 225, 220, 255), font=font)

    for idx, name in enumerate(order):
        atlas = atlases[name]
        y0 = 28 + pad + idx * row_h
        scale = min(cell_w / atlas.width, (row_h - 24) / atlas.height)
        rw = max(1, round(atlas.width * scale))
        rh = max(1, round(atlas.height * scale))
        resized = atlas.resize((rw, rh), Image.Resampling.NEAREST)
        for col, bg in enumerate(((154, 162, 171, 255), (17, 25, 38, 255))):
            x0 = pad + col * (cell_w + pad)
            box = Image.new("RGBA", (cell_w, row_h - 18), bg)
            box.alpha_composite(resized, (0, (row_h - 18 - rh) // 2))
            sheet.alpha_composite(box, (x0, y0 + 14))
            draw.text((x0 + 4, y0), f"cendu_{name} ({atlas.width}x{atlas.height})", fill=(230, 235, 240, 255), font=font)

    sheet.save(preview_path, optimize=True)


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--preview", type=Path, default=None, help="Optional contact sheet output path")
    args = parser.parse_args()

    builders = {
        "edge": draw_edge_frame,
        "wake": draw_wake_frame,
        "sweep": draw_sweep_frame,
        "impact": draw_impact_frame,
        "rim": draw_rim_frame,
        "flakes": draw_flakes_frame,
    }
    atlases: dict[str, Image.Image] = {}
    for name, fn in builders.items():
        frames = [fn(phase) for phase in range(4)]
        fw, fh = frames[0].size
        atlas = Image.new("RGBA", (fw * 4, fh))
        for phase, frame in enumerate(frames):
            atlas.paste(frame, (phase * fw, 0))
        atlas.save(DESTINATION / f"cendu_{name}.png", optimize=True)
        atlases[name] = atlas

    atlases.update(write_glows())
    if args.preview is not None:
        write_preview(atlases, args.preview)


if __name__ == "__main__":
    main()
