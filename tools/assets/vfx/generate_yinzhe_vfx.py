"""Generate five 256x256 HD layered 2D VFX textures for hero Yinzhe (殷蛰).

Produces crisp, true-alpha textures aligned with MYRIAD's layered-vfx specification:
- yinzhe_slash.png  : curved serrated chitin-fang crescent slash (leading edge toward v=1)
- yinzhe_thread.png : braided purple-gold gu silk cord with chitin barbs (horizontal U flow)
- yinzhe_sigil.png  : Nanjiang witchcraft bronze-gold & emerald-violet circular gu hex array
- yinzhe_burst.png  : radial chitin-shard & toxic venom rupture starburst
- yinzhe_swarm.png  : crisp translucent-winged gu-insect silhouette with glowing thorax core
"""
import math
from pathlib import Path
from PIL import Image, ImageDraw, ImageFilter

ROOT = Path(__file__).resolve().parents[3]
OUT = ROOT / "src/main/resources/assets/myriad/textures/particle/vfx"
SIZE = 256


def clamp(v, lo=0.0, hi=1.0):
    return lo if v < lo else hi if v > hi else v


def smoothstep(e0, e1, x):
    # Falling ramps need the negative span for tips, barbs and shard falloff.
    t = clamp((x - e0) / (e1 - e0))
    return t * t * (3.0 - 2.0 * t)


def make_slash():
    """Curved serrated fang crescent: outer cutting rim near top (v -> 0/1 in quad space)."""
    img = Image.new("RGBA", (SIZE, SIZE), (0, 0, 0, 0))
    px = img.load()
    for y in range(SIZE):
        v = y / (SIZE - 1)  # 0=top (leading edge in AbilityMeshParticle), 1=bottom (trailing edge)
        for x in range(SIZE):
            u = (x / (SIZE - 1)) * 2.0 - 1.0  # -1..1 across arc width
            # Parabolic crescent spine bowing upward at center (u=0)
            arc = 0.14 + 0.56 * (u * u)
            width = (0.34 * (1.0 - 0.72 * u * u))
            # Serrated fang teeth along inner trailing side
            teeth = 0.045 * abs(math.sin(u * 14.0)) * (1.0 - u * u)
            d = v - arc
            if d < -0.04 or d > width + teeth + 0.08:
                continue
            # Taper at tips (|u| -> 1)
            tip = smoothstep(1.0, 0.72, abs(u))
            if tip <= 0.001:
                continue
            if d < 0.0:
                # Sharp glowing outer razor edge
                edge = smoothstep(-0.04, 0.0, d)
                alpha = edge * tip * 0.96
                r, g, b = 235, 255, 245
            elif d < 0.055:
                # Blazing bright edge core
                alpha = tip * 0.98
                r, g, b = 248, 255, 250
            else:
                # Layered body: bright emerald/white streak fading through chitin grain to deep trail
                t = clamp((d - 0.055) / max(0.05, width + teeth))
                grain = 0.85 + 0.15 * math.sin(u * 26.0 + t * 9.0)
                fade = (1.0 - t) ** 1.35
                # Crisp pixel-like stepped band modulation
                band = 1.0 if (t < 0.25 or 0.42 < t < 0.56) else 0.78
                alpha = clamp(fade * tip * grain * band * 0.94)
                # Mostly white/neutral brightness so vertex tint (emerald / violet / gold / dark belly) drives exact hue
                lum = int(clamp(255 * (1.0 - 0.25 * t), 165, 255))
                r, g, b = lum, lum, lum
            if alpha > 0.01:
                px[x, y] = (r, g, b, int(alpha * 255))
    img.save(OUT / "yinzhe_slash.png")


def make_thread():
    """Braided gu silk tether with chitin energy nodes & jagged barbs along horizontal axis."""
    img = Image.new("RGBA", (SIZE, SIZE), (0, 0, 0, 0))
    px = img.load()
    for y in range(SIZE):
        v = (y / (SIZE - 1)) * 2.0 - 1.0  # -1..1 across thickness
        for x in range(SIZE):
            u = x / (SIZE - 1)  # 0..1 along beam length
            end_fade = smoothstep(0.0, 0.06, u) * smoothstep(1.0, 0.94, u)
            # Central core cord
            core = math.exp(-(v * v) / 0.022)
            # Double helix braided silk strands
            w1 = 0.28 * math.sin(u * math.pi * 6.0)
            w2 = -0.28 * math.sin(u * math.pi * 6.0 + 0.55)
            s1 = math.exp(-((v - w1) ** 2) / 0.014) * 0.85
            s2 = math.exp(-((v - w2) ** 2) / 0.014) * 0.75
            # Periodic chitin barb ticks along length
            barb_phase = (u * 10.0) % 1.0
            barb = smoothstep(0.18, 0.0, abs(barb_phase - 0.5)) * math.exp(-(abs(v) - 0.42) ** 2 / 0.02) * 0.7
            # Subtle outer mist halo
            halo = math.exp(-(v * v) / 0.16) * 0.30
            intensity = clamp((core + s1 + s2 + barb + halo) * end_fade)
            if intensity > 0.02:
                lum = int(clamp(185 + 70 * (core + s1 * 0.5), 185, 255))
                px[x, y] = (lum, lum, lum, int(intensity * 255))
    img.save(OUT / "yinzhe_thread.png")


def make_sigil():
    """Circular Nanjiang witchcraft gu hex array: double bronze-gold rim, 8 fang runes, inner hex web."""
    img = Image.new("RGBA", (SIZE, SIZE), (0, 0, 0, 0))
    draw = ImageDraw.Draw(img)
    cx = cy = SIZE / 2.0

    # Outer double circular frame with crisp glow
    for rad, w, a in ((114, 5, 245), (102, 2, 180), (76, 3, 210), (36, 2, 190)):
        draw.ellipse([cx - rad, cy - rad, cx + rad, cy + rad], outline=(255, 255, 255, a), width=w)

    # 8-point ancient Nanjiang fang-star & interlocking witchcraft lines
    pts_outer = []
    pts_mid = []
    for i in range(8):
        ang = i * math.pi / 4.0
        pts_outer.append((cx + math.cos(ang) * 112, cy + math.sin(ang) * 112))
        pts_mid.append((cx + math.cos(ang + math.pi / 8.0) * 76, cy + math.sin(ang + math.pi / 8.0) * 76))
    # Two rotated squares forming an 8-point seal
    for offset in (0, 1):
        sq = [pts_outer[(offset + k * 2) % 8] for k in range(4)]
        draw.polygon(sq, outline=(245, 245, 245, 210), width=3)
    # Radial fang spikes & triangular gu glyphs around rim
    for i in range(8):
        ang = i * math.pi / 4.0
        p0 = (cx + math.cos(ang) * 76, cy + math.sin(ang) * 76)
        p1 = (cx + math.cos(ang) * 122, cy + math.sin(ang) * 122)
        draw.line([p0, p1], fill=(255, 255, 255, 235), width=3)
        # Small diamond rune between spokes
        mx, my = pts_mid[i]
        d = 9
        draw.polygon([(mx, my - d), (mx + d * 0.7, my), (mx, my + d), (mx - d * 0.7, my)],
                     fill=(255, 255, 255, 225))
    # 16 fine tick marks around outer band
    for i in range(16):
        ang = i * math.pi / 8.0 + math.pi / 16.0
        p0 = (cx + math.cos(ang) * 102, cy + math.sin(ang) * 102)
        p1 = (cx + math.cos(ang) * 113, cy + math.sin(ang) * 113)
        draw.line([p0, p1], fill=(240, 240, 240, 190), width=2)
    # Soft central toxic haze + crisp glow composite
    glow = img.filter(ImageFilter.GaussianBlur(3.2))
    out = Image.alpha_composite(glow, img)
    out.save(OUT / "yinzhe_sigil.png")


def make_burst():
    """Radial splintering chitin shard starburst & shockwave ring."""
    img = Image.new("RGBA", (SIZE, SIZE), (0, 0, 0, 0))
    px = img.load()
    for y in range(SIZE):
        dy = (y / (SIZE - 1)) * 2.0 - 1.0
        for x in range(SIZE):
            dx = (x / (SIZE - 1)) * 2.0 - 1.0
            r = math.hypot(dx, dy)
            if r > 0.98:
                continue
            ang = math.atan2(dy, dx)
            # 12 sharp irregular chitin rays
            rays = (abs(math.cos(ang * 6.0)) ** 3.2) * 0.85 + (abs(math.sin(ang * 3.0 + 0.5)) ** 5.0) * 0.45
            ray_reach = 0.42 + 0.52 * rays
            ray_val = smoothstep(ray_reach, ray_reach * 0.25, r) * (0.45 + 0.55 * rays)
            # Crisp expanding shockwave ring at r ~ 0.68
            ring = math.exp(-((r - 0.68) ** 2) / 0.0045) * 0.90
            # Intense core flash
            core = math.exp(-(r * r) / 0.045)
            # Scattered sharp micro-shards near edge
            shard = 0.0
            if 0.50 < r < 0.92 and abs(math.sin(ang * 12.0 + r * 8.0)) > 0.92:
                shard = 0.72 * smoothstep(0.92, 0.72, r)
            alpha = clamp(max(ray_val * 0.92, ring, core, shard))
            if alpha > 0.02:
                lum = int(clamp(205 + 50 * max(core, ring), 205, 255))
                px[x, y] = (lum, lum, lum, int(alpha * 255))
    img.save(OUT / "yinzhe_burst.png")


def make_swarm():
    """Crisp glowing translucent-winged gu-insect / cicada silhouette for swarm & particle layers."""
    img = Image.new("RGBA", (SIZE, SIZE), (0, 0, 0, 0))
    draw = ImageDraw.Draw(img)
    cx, cy = 128, 128

    # Four swept translucent veined wings (upper broad pair + lower narrow pair)
    for sign in (-1, 1):
        upper = [
            (cx + sign * 10, cy - 12),
            (cx + sign * 86, cy - 66),
            (cx + sign * 116, cy - 34),
            (cx + sign * 92, cy + 6),
            (cx + sign * 14, cy + 8),
        ]
        lower = [
            (cx + sign * 10, cy + 8),
            (cx + sign * 78, cy + 20),
            (cx + sign * 86, cy + 52),
            (cx + sign * 48, cy + 70),
            (cx + sign * 10, cy + 32),
        ]
        draw.polygon(upper, fill=(235, 235, 235, 165), outline=(255, 255, 255, 245))
        draw.polygon(lower, fill=(220, 220, 220, 140), outline=(255, 255, 255, 220))
        # Wing veins
        draw.line([(cx + sign * 14, cy - 6), (cx + sign * 102, cy - 36)], fill=(255, 255, 255, 235), width=3)
        draw.line([(cx + sign * 14, cy + 16), (cx + sign * 72, cy + 46)], fill=(255, 255, 255, 210), width=2)
        # Curved twin mandibles/antennae
        draw.line([(cx + sign * 6, cy - 42), (cx + sign * 28, cy - 82), (cx + sign * 18, cy - 98)],
                  fill=(255, 255, 255, 245), width=4)

    # Segmented armored thorax & abdomen
    draw.ellipse([cx - 14, cy - 48, cx + 14, cy - 14], fill=(255, 255, 255, 255))
    draw.ellipse([cx - 18, cy - 22, cx + 18, cy + 26], fill=(245, 245, 245, 255))
    draw.polygon([(cx - 13, cy + 20), (cx + 13, cy + 20), (cx, cy + 86)], fill=(255, 255, 255, 245))

    glow = img.filter(ImageFilter.GaussianBlur(2.4))
    out = Image.alpha_composite(glow, img)
    out.save(OUT / "yinzhe_swarm.png")


def main():
    OUT.mkdir(parents=True, exist_ok=True)
    make_slash()
    make_thread()
    make_sigil()
    make_burst()
    make_swarm()
    print("Generated 5 HD YinZhe VFX textures in", OUT)


if __name__ == "__main__":
    main()
