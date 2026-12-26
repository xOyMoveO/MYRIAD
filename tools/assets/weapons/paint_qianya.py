"""Paint a dedicated 512x512 per-face UV atlas for YinZhe's living chitin weapon (Qianya).

Design grounded in art_source/yinzhe-gu/reference.png:
- Charred obsidian-slate chitin armor (never cartoon purple) with arched plate seams & cool violet sheen
- Tarnished antique bronze & burnished gold chased filigree trim with recessed dark patina
- Continuous iridescent blade sweep along the twin curved sickle jaws:
    obsidian-amethyst root -> oxidized peacock-teal mid -> luminous jade-emerald & honed silver-mint edge
- Aged ivory-bone serrated fangs with dark-emerald venom sockets and razor tips
- Dark-framed branching violet-magenta Gu-energy veins (inlaid cracks, not solid neon bricks)
- Distinct 6-direction lighting/material finishes (north/south broad art, outer spine, inner cutting
  edge, sunlit up bevel, deep ambient-occluded down shadow) with 2px edge-extruded UV padding.
"""
from __future__ import annotations

import io
import math
from PIL import Image, ImageDraw

ATLAS_W = 512
ATLAS_H = 512
PADDING = 2

# ---------------------------------------------------------------------------
# Hue-shifted material color ramps (RGB tuples)
# ---------------------------------------------------------------------------
OBSIDIAN = [
    (12, 10, 18),    # 0 deep crevice / seam
    (22, 18, 30),    # 1 shadow chitin
    (34, 29, 45),    # 2 base obsidian-slate
    (50, 42, 66),    # 3 mid carapace
    (73, 57, 99),    # 4 raised violet-iridescent ridge
    (108, 86, 140),  # 5 cool metallic catchlight
    (152, 130, 184), # 6 pinpoint specular
]

BRONZE = [
    (38, 29, 20),    # 0 recessed patina crevice
    (76, 58, 37),    # 1 tarnished dark bronze
    (123, 97, 61),   # 2 antique bronze body
    (173, 141, 89),  # 3 chased filigree gold-bronze
    (217, 190, 134), # 4 warm edge glint
    (242, 224, 180), # 5 specular highlight
]
PATINA = (44, 79, 70)

EMERALD = [
    (13, 38, 36),    # 0 abyssal jade shadow
    (24, 71, 64),    # 1 dark oxidized peacock-teal
    (42, 125, 108),  # 2 iridescent malachite
    (85, 184, 154),  # 3 luminous jade sheen
    (157, 227, 199), # 4 honed mint-steel edge
    (222, 250, 235), # 5 razor cold silver-white edge
]

VIOLET = [
    (20, 13, 30),    # 0 dark obsidian housing
    (63, 27, 107),   # 1 deep amethyst halo
    (127, 56, 201),  # 2 vibrant royal violet
    (199, 117, 255), # 3 radiant orchid-magenta
    (247, 228, 255), # 4 incandescent lilac-white core
]

BONE = [
    (30, 43, 41),    # 0 venom-stained dark socket
    (79, 72, 66),    # 1 dark aged bone shadow
    (140, 131, 119), # 2 weathered ivory-silver
    (201, 192, 176), # 3 pale honed bone
    (238, 232, 220), # 4 razor ivory-steel tip
]

LEATHER = [
    (15, 14, 21),    # 0 deep cord shadow
    (30, 27, 40),    # 1 charcoal-indigo wrap
    (51, 45, 64),    # 2 raised weave sheen
    (138, 111, 71),  # 3 antique bronze stitch
]


def clamp(v: float, lo: float = 0.0, hi: float = 1.0) -> float:
    return lo if v < lo else hi if v > hi else v


def mix(c1: tuple[int, int, int], c2: tuple[int, int, int], t: float) -> tuple[int, int, int]:
    t = clamp(t)
    return (
        int(round(c1[0] + (c2[0] - c1[0]) * t)),
        int(round(c1[1] + (c2[1] - c1[1]) * t)),
        int(round(c1[2] + (c2[2] - c1[2]) * t)),
    )


def ramp(colors: list[tuple[int, int, int]], t: float) -> tuple[int, int, int]:
    t = clamp(t) * (len(colors) - 1)
    idx = min(int(t), len(colors) - 2)
    return mix(colors[idx], colors[idx + 1], t - idx)


def hash_noise(x: float, y: float, seed: float = 0.0) -> float:
    """Deterministic smooth micro-grain in [-1, 1] without ugly random speckle."""
    n = math.sin(x * 12.9898 + y * 78.233 + seed * 37.719) * 43758.5453
    return (n - math.floor(n)) * 2.0 - 1.0


def striated_grain(u: float, v: float, freq_u: float = 28.0, freq_v: float = 7.0) -> float:
    """Organic chitin / forged-metal striations in [-1, 1]."""
    wave = math.sin(u * freq_u + math.sin(v * freq_v) * 1.45)
    fine = math.sin(u * freq_u * 2.3 - v * freq_v * 1.7) * 0.45
    return clamp((wave * 0.68 + fine * 0.32), -1.0, 1.0)


def extrude_paste(atlas: Image.Image, tile: Image.Image, x: int, y: int, pad: int = PADDING) -> list[int]:
    """Paste tile at (x+pad, y+pad) with edge-extruded padding and return inner UV [x1, y1, x2, y2]."""
    w, h = tile.size
    padded = Image.new("RGBA", (w + 2 * pad, h + 2 * pad))
    padded.paste(tile, (pad, pad))
    # Extrude left/right columns
    left_col = tile.crop((0, 0, 1, h)).resize((pad, h), Image.Resampling.NEAREST)
    right_col = tile.crop((w - 1, 0, w, h)).resize((pad, h), Image.Resampling.NEAREST)
    padded.paste(left_col, (0, pad))
    padded.paste(right_col, (w + pad, pad))
    # Extrude top/bottom rows across full padded width
    top_row = padded.crop((0, pad, w + 2 * pad, pad + 1)).resize((w + 2 * pad, pad), Image.Resampling.NEAREST)
    bot_row = padded.crop((0, pad + h - 1, w + 2 * pad, pad + h)).resize((w + 2 * pad, pad), Image.Resampling.NEAREST)
    padded.paste(top_row, (0, 0))
    padded.paste(bot_row, (0, pad + h))
    atlas.paste(padded, (x, y))
    return [x + pad, y + pad, x + pad + w, y + pad + h]


# ---------------------------------------------------------------------------
# Continuous Planar Panels (Broad North / South Faces)
# ---------------------------------------------------------------------------

def paint_jaw_panel(width: int, height: int, right_jaw: bool) -> Image.Image:
    """Paint a continuous sickle-jaw broad face from root (bottom, p=0) to razor tip (top, p=1).

    For right_jaw (long upper jaw, sign=+1):
      u=0.00..0.16 inner cutting edge (`edge`)
      u=0.16..0.85 main curved chitin carapace (`jaw` & `joint`)
      u=0.85..1.00 outer dorsal bronze filigree spine (`gold`)
    For left_jaw (shorter lower jaw, sign=-1):
      u=0.00..0.15 outer dorsal bronze filigree spine (`gold`)
      u=0.15..0.84 main curved chitin carapace (`jaw` & `joint`)
      u=0.84..1.00 inner cutting edge (`edge`)
    """
    img = Image.new("RGBA", (width, height))
    px = img.load()
    steps = 18 if right_jaw else 14

    for py in range(height):
        p = 1.0 - (py + 0.5) / height
        seg_pos = p * steps
        seg_idx = int(seg_pos)
        seg_frac = seg_pos - seg_idx

        for px_i in range(width):
            u = (px_i + 0.5) / width
            edge_t = u if right_jaw else (1.0 - u)
            grain = striated_grain(edge_t, p, 34.0, 9.0)
            micro = hash_noise(px_i, py, 1.0 if right_jaw else 2.0) * 0.03

            if edge_t < 0.16:
                # Inner cutting bevel (`edge`): forged peacock-emerald Damascus steel on right jaw,
                # dark smoked amethyst-emerald tempered steel on left jaw, razor silver-mint lip.
                bevel = edge_t / 0.16
                if right_jaw:
                    tip_boost = clamp((p - 0.12) / 0.72)
                    base_c = ramp(EMERALD, 0.18 + 0.48 * (1.0 - bevel) ** 1.4 + 0.28 * tip_boost + 0.06 * grain)
                    if bevel < 0.24:
                        base_c = mix(base_c, EMERALD[5], (1.0 - bevel / 0.24) * (0.72 + 0.26 * tip_boost))
                    elif bevel > 0.80:
                        base_c = mix(base_c, OBSIDIAN[0], (bevel - 0.80) / 0.20 * 0.82)
                    hamon = 0.48 + 0.13 * math.sin(p * 36.0 + math.sin(p * 11.0))
                    if abs(bevel - hamon) < 0.075:
                        base_c = mix(base_c, EMERALD[4], 0.46)
                else:
                    tip_boost = clamp((p - 0.30) / 0.65)
                    dark_edge = mix(OBSIDIAN[2], EMERALD[1], 0.35 + tip_boost * 0.55)
                    bright_edge = mix(VIOLET[3], EMERALD[4], 0.50 + tip_boost * 0.48)
                    base_c = mix(bright_edge, dark_edge, clamp(bevel ** 0.82))
                    if bevel < 0.24:
                        base_c = mix(base_c, EMERALD[5], (1.0 - bevel / 0.24) * (0.52 + 0.38 * tip_boost))
                    elif bevel > 0.80:
                        base_c = mix(base_c, OBSIDIAN[0], (bevel - 0.80) / 0.20 * 0.82)
                    base_c = mix(base_c, OBSIDIAN[4], clamp(grain * 0.06))
                col = base_c

            elif edge_t > 0.85:
                # Outer chased antique-bronze dorsal spine (`gold`): darkened patina flanks + crisp burnished ridge
                spine_u = (edge_t - 0.85) / 0.15
                rib = 0.5 + 0.5 * math.sin(p * steps * math.pi * 2.0)
                scroll = math.sin(p * 46.0 + spine_u * 4.2)
                val = 0.16 + 0.34 * math.sin(spine_u * math.pi) + 0.14 * rib + 0.06 * grain
                if 0.48 < spine_u < 0.74:
                    val += 0.24 + 0.10 * max(0.0, scroll)
                if spine_u < 0.22 or spine_u > 0.88:
                    val *= 0.42
                if seg_frac < 0.16 or (scroll < -0.75 and 0.24 < spine_u < 0.50):
                    col = mix(BRONZE[0], PATINA, 0.24)
                else:
                    col = ramp(BRONZE, clamp(val + micro))
                if seg_idx % 4 == 0 and 0.32 < seg_frac < 0.70 and 0.42 < spine_u < 0.78:
                    col = mix(col, BRONZE[5], 0.36)

            else:
                # Main curved chitin carapace (`jaw` + `joint`)
                body_u = (edge_t - 0.16) / 0.69
                arch = (seg_pos - 0.56 * (body_u - 0.32) ** 2 - 0.28 * body_u) % 1.0
                arch_light = math.sin(body_u * math.pi * 0.90 + 0.14)
                val = 0.12 + 0.26 * arch_light + 0.12 * (1.0 - arch) + 0.06 * grain + micro

                if arch < 0.12:
                    # Deep inter-plate crevice — glows subtly violet-magenta near jaw root (p < 0.46)!
                    col = mix(OBSIDIAN[0], OBSIDIAN[1], arch / 0.12)
                    if p < 0.46 and 0.18 < body_u < 0.76:
                        seam_glow = clamp((1.0 - p / 0.46) * math.sin((body_u - 0.18) / 0.58 * math.pi))
                        core_t = 1.0 - abs(arch - 0.055) / 0.055
                        if core_t > 0.0:
                            glow_c = mix(VIOLET[2], VIOLET[4], clamp(core_t * 0.75 * seam_glow))
                            col = mix(col, glow_c, clamp(seam_glow * core_t * 0.92))
                else:
                    col = ramp(OBSIDIAN, val)

                    # Rich beetle-wing peacock-emerald iridescence sweeping across upper blade!
                    irid_start = 0.24 if right_jaw else 0.44
                    jade_w = clamp((p - irid_start) / (1.0 - irid_start))
                    ridge_band = math.exp(-((body_u - 0.34) / 0.34) ** 2)
                    if jade_w > 0.0:
                        sweep = 0.5 + 0.5 * math.sin(p * 14.0 - body_u * 4.5)
                        jade_c = ramp(EMERALD, 0.18 + 0.56 * jade_w + 0.16 * sweep + 0.07 * grain)
                        col = mix(col, jade_c, jade_w * ridge_band * (0.82 if right_jaw else 0.58))

                    # Subtle dark amethyst iridescence near base carapace ridge
                    amy_w = (1.0 - jade_w * 0.80) * math.exp(-((body_u - 0.56) / 0.24) ** 2)
                    if amy_w > 0.05:
                        col = mix(col, OBSIDIAN[4], amy_w * 0.40)

                    # Angular Xianxia chased-bronze chevron filigree hugging outer-half scale ribs
                    if body_u > 0.56:
                        rib_dist = abs(arch - (0.24 + (body_u - 0.56) * 0.48))
                        if rib_dist < 0.055:
                            col = mix(BRONZE[1], BRONZE[4], clamp(0.42 + 0.52 * (1.0 - rib_dist / 0.055)))
                        elif rib_dist < 0.095:
                            col = mix(col, BRONZE[0], 0.55)
                    # Outer border gold trim scroll parallel to spine
                    if body_u > 0.80:
                        filigree_wave = 0.88 + 0.05 * math.sin(p * steps * math.pi)
                        dist_f = abs(body_u - filigree_wave)
                        if dist_f < 0.038:
                            col = mix(BRONZE[2], BRONZE[4], clamp(1.0 - dist_f / 0.038))

                    # Crisp metallic lip right below each plate overlap crease
                    if 0.12 <= arch < 0.20:
                        lip_c = mix(OBSIDIAN[4], EMERALD[3], jade_w * 0.75)
                        col = mix(col, lip_c, (1.0 - (arch - 0.12) / 0.08) * 0.42)

                    # Subtle recessed amethyst fracture crack radiating from jaw hinge (p < 0.36 only, never neon noodle)
                    if p < 0.38:
                        vein_fade = clamp(1.0 - p / 0.38) ** 1.25
                        vein_center = 0.44 + 0.06 * math.sin(p * 34.0)
                        dv = abs(body_u - vein_center)
                        width_v = 0.065 * vein_fade + 0.015
                        if dv < width_v:
                            nd = dv / width_v
                            if nd < 0.26:
                                col = mix(col, mix(VIOLET[3], VIOLET[4], vein_fade), clamp(0.88 * vein_fade))
                            elif nd < 0.62:
                                col = mix(col, VIOLET[2], clamp(0.65 * vein_fade))
                            else:
                                col = mix(col, OBSIDIAN[0], 0.72)

                    # Every 4th knuckle segment: sharp sculpted V-ridge & bronze rivet (replaces oval ring)
                    if seg_idx % 4 == 0 and seg_idx < steps - 3 and 0.26 < body_u < 0.78:
                        v_rib = abs(seg_frac - (0.36 + abs(body_u - 0.52) * 0.75))
                        if v_rib < 0.075:
                            col = mix(BRONZE[1], BRONZE[4], clamp(0.50 + 0.45 * (1.0 - v_rib / 0.075)))
                        elif math.hypot((body_u - 0.52) * 2.4, (seg_frac - 0.54) * 2.0) < 0.14:
                            col = BRONZE[4]

            px[px_i, py] = (*col, 255)

    draw = ImageDraw.Draw(img)
    seam_edge = round((0.16 if right_jaw else 0.84) * width)
    seam_gold = round((0.85 if right_jaw else 0.15) * width)
    draw.line([(seam_edge, 0), (seam_edge, height - 1)], fill=(*OBSIDIAN[0], 255), width=1)
    draw.line([(seam_gold, 0), (seam_gold, height - 1)], fill=(*BRONZE[0], 255), width=1)
    return img


def paint_vambrace_panel(width: int, height: int) -> Image.Image:
    """Paint the 5-tier overlapping Xianxia chitin vambrace broad face (y in [-4.7, 3.6], x in [-3.1, 3.1])."""
    img = Image.new("RGBA", (width, height))
    px = img.load()

    for py in range(height):
        # Map top->bottom to world y in [3.6, -4.7]
        wy = 3.6 - (py + 0.5) / height * 8.3
        # Find nearest of 5 armor tiers (y_i = -3.9 + i * 1.46, i = 0..4)
        tier_f = (wy + 3.9 + 0.73) / 1.46
        tier_i = max(0, min(4, int(math.floor(tier_f))))
        local_y = wy - (-3.9 + tier_i * 1.46)  # roughly [-0.73, +0.73]

        for px_i in range(width):
            wx = ((px_i + 0.5) / width - 0.5) * 6.2
            sym_x = abs(wx)
            u = (px_i + 0.5) / width
            grain = striated_grain(u, (wy + 4.7) / 8.3, 26.0, 12.0)
            micro = hash_noise(px_i, py, 3.0) * 0.03

            # Arch the visual plate profile slightly upward in center (like real articulated gauntlet lames)
            arched_y = local_y + 0.14 * math.cos(clamp(sym_x / 2.8) * math.pi * 0.5) - 0.07

            # Cylindrical lighting across gauntlet width
            cyl = math.cos(clamp(sym_x / 3.0) * math.pi * 0.46)

            # Lower rim collar band of each tier (around local_y ~ -0.62)
            if abs(local_y + 0.62) < 0.14:
                rim_t = 1.0 - abs(local_y + 0.62) / 0.14
                bead = 0.5 + 0.5 * math.sin(wx * 8.5)
                col = ramp(BRONZE, clamp(0.28 + 0.42 * cyl + 0.18 * rim_t + 0.10 * bead + micro))
                if abs(local_y + 0.62) > 0.10:
                    col = mix(col, BRONZE[0], 0.55)
            else:
                # Obsidian carapace lame
                val = 0.14 + 0.34 * cyl + 0.16 * clamp((arched_y + 0.65) / 1.3) + 0.07 * grain + micro
                col = ramp(OBSIDIAN, val)

                # Deep overlap shadow tucked just beneath the upper lame border
                if arched_y > 0.50:
                    sh = clamp((arched_y - 0.50) / 0.24)
                    col = mix(col, OBSIDIAN[0], sh * 0.82)
                # Subtle raised violet-slate bevel right above the bronze rim
                elif -0.46 < arched_y < -0.32:
                    col = mix(col, OBSIDIAN[5], 0.30 * cyl)

                # Chased bronze filigree V-chevron & scroll motifs across each gauntlet lame
                chevron = abs(arched_y - (0.28 - sym_x * 0.20))
                if sym_x < 2.25 and chevron < 0.085:
                    col = mix(BRONZE[1], BRONZE[4], clamp(0.45 + 0.45 * cyl) * (1.0 - chevron / 0.085))
                elif sym_x < 2.25 and chevron < 0.13:
                    col = mix(col, OBSIDIAN[0], 0.55)

                # Recessed dark central dorsal groove with subtle amethyst sheen
                if sym_x < 0.24:
                    col = mix(col, OBSIDIAN[0], (1.0 - sym_x / 0.24) * 0.58)
                elif sym_x < 0.42:
                    col = mix(col, OBSIDIAN[4], 0.35)

                # Small antique bronze rivets near outer lame corners
                rivet_d = math.hypot(sym_x - 1.55, local_y - 0.06)
                if rivet_d < 0.14:
                    col = BRONZE[4] if rivet_d < 0.07 else BRONZE[1]

                # Subtle oxidized emerald patina accent on highest plate near the Gu-Eye brooch
                if tier_i == 4 and sym_x < 1.5 and local_y > 0.1:
                    col = mix(col, EMERALD[1], 0.32 * cyl)

            px[px_i, py] = (*col, 255)
    return img


# ---------------------------------------------------------------------------
# Dedicated Brooch & Open-Maw Panels
# ---------------------------------------------------------------------------

def paint_brooch_setting(w: int, h: int) -> Image.Image:
    """Ornate octagonal chased antique-bronze bezel housing for the central Gu-Eye."""
    img = Image.new("RGBA", (w, h))
    px = img.load()
    for y in range(h):
        v = (y + 0.5) / h * 2.0 - 1.0  # -1 top .. +1 bottom
        for x in range(w):
            u = (x + 0.5) / w * 2.0 - 1.0
            au, av = abs(u), abs(v)
            oct_d = max(au, av, (au + av) * 0.74)
            micro = hash_noise(x, y, 11.0) * 0.03
            light = clamp(0.55 - 0.25 * v - 0.18 * u)

            if oct_d > 0.90:
                # Deep obsidian corner chamfer so silhouette reads octagonal/medallion instead of square
                col = OBSIDIAN[0]
            elif oct_d > 0.74:
                # Outer chased antique-bronze rim with subtle dark patina border
                bevel = 1.0 - abs(oct_d - 0.82) / 0.08
                col = ramp(BRONZE, clamp(0.20 + 0.42 * light + 0.26 * bevel + micro))
                ang = math.atan2(v, u)
                if math.sin(ang * 16.0) < -0.60 and 0.77 < oct_d < 0.88:
                    col = mix(col, BRONZE[0], 0.62)
            elif oct_d > 0.58:
                # Recessed dark patina filigree channel with bronze claw prongs gripping the gem
                col = mix(BRONZE[0], PATINA, 0.30)
                if abs(au - av) < 0.13 or min(au, av) < 0.09:
                    col = ramp(BRONZE, clamp(0.40 + 0.38 * light))
            else:
                col = mix(OBSIDIAN[0], BRONZE[1], clamp(0.22 + 0.32 * oct_d))

            # Four recessed octagonal corner rivets
            if math.hypot(au - 0.72, av - 0.72) < 0.11:
                col = BRONZE[5] if u + v < 0 else BRONZE[2]
            px[x, y] = (*col, 255)
    return img


def paint_brooch_gem(w: int, h: int) -> Image.Image:
    """Multi-faceted deep malachite-emerald & abyssal-amethyst cabochon gemstone."""
    img = Image.new("RGBA", (w, h))
    px = img.load()
    for y in range(h):
        v = (y + 0.5) / h * 2.0 - 1.0
        for x in range(w):
            u = (x + 0.5) / w * 2.0 - 1.0
            r = math.hypot(u, v)
            ang = math.atan2(v, u)
            # 8 crystal facets
            facet = math.floor((ang + math.pi) / (math.pi / 4.0))
            facet_val = [0.78, 0.56, 0.34, 0.22, 0.42, 0.66, 0.88, 0.62][int(facet) % 8]
            micro = hash_noise(x, y, 12.0) * 0.025

            if r > 0.92:
                col = mix(BRONZE[1], OBSIDIAN[0], 0.65)
            elif r > 0.58:
                # Outer faceted pavilion with emerald-teal depth + subtle violet corner tint
                t = clamp(0.18 + 0.44 * facet_val * (1.0 - (r - 0.58) * 1.1) + micro)
                col = ramp(EMERALD, t)
                if abs(v) > 0.55 and abs(u) > 0.55:
                    col = mix(col, VIOLET[1], 0.35)
                # Crisp facet ridge lines
                ridge = abs(((ang + math.pi) % (math.pi / 4.0)) - math.pi / 8.0)
                if ridge > math.pi / 8.0 - 0.08:
                    col = mix(col, EMERALD[4], 0.32)
            else:
                # Inner radiant jade table catching top-left light
                glow = clamp(1.0 - r / 0.58)
                t = clamp(0.38 + 0.42 * glow - 0.16 * u - 0.18 * v + micro)
                col = ramp(EMERALD, t)
                if abs(r - 0.55) < 0.06:
                    col = mix(col, EMERALD[5], 0.45)

            px[x, y] = (*col, 255)
    return img


def paint_brooch_iris(w: int, h: int) -> Image.Image:
    """Luminous Gu-King vertical slit pupil with emerald-gold fire rim."""
    img = Image.new("RGBA", (w, h))
    px = img.load()
    for y in range(h):
        v = (y + 0.5) / h * 2.0 - 1.0  # -1..+1 vertically
        for x in range(w):
            u = (x + 0.5) / w * 2.0 - 1.0  # -1..+1 horizontally
            # Almond / slit shape tapering toward top & bottom
            width_at_v = max(0.08, 1.0 - v * v * 0.92)
            du = abs(u) / width_at_v
            if du < 0.24 and abs(v) < 0.84:
                # Sharp dark-emerald/obsidian vertical slit pupil
                col = mix(OBSIDIAN[0], EMERALD[0], clamp(du / 0.24))
            elif du < 0.58:
                # Incandescent pale gold-emerald iris ring
                t = 1.0 - abs(du - 0.38) / 0.22
                col = mix(EMERALD[4], BRONZE[5], clamp(t * 0.65))
            elif du < 0.92:
                # Radiant jade outer iris
                col = ramp(EMERALD, clamp(0.85 - (du - 0.58) * 1.4))
            else:
                col = EMERALD[1]
            px[x, y] = (*col, 255)
    return img


def paint_brooch_glint(w: int, h: int) -> Image.Image:
    """Crisp crystalline glass catchlight."""
    img = Image.new("RGBA", (w, h))
    px = img.load()
    for y in range(h):
        v = (y + 0.5) / h * 2.0 - 1.0
        for x in range(w):
            u = (x + 0.5) / w * 2.0 - 1.0
            d = abs(u) + abs(v)
            if d < 0.45:
                col = (248, 255, 250)
            elif d < 0.95:
                col = mix(EMERALD[5], EMERALD[3], (d - 0.45) / 0.50)
            else:
                col = EMERALD[2]
            px[x, y] = (*col, 255)
    return img


def paint_maw_energy(w: int, h: int, kind: str) -> Image.Image:
    """Cohesive arcane Gu energy vortex for qianya_open (violet throat -> emerald-lilac spire)."""
    img = Image.new("RGBA", (w, h))
    px = img.load()
    for y in range(h):
        v = (y + 0.5) / h  # 0 top, 1 bottom
        for x in range(w):
            u = (x + 0.5) / w
            cu = u * 2.0 - 1.0
            cv = v * 2.0 - 1.0
            bolt = 0.16 * math.sin(v * 16.0) + 0.08 * math.sin(v * 39.0 + 1.1)
            dist = abs(cu - bolt)

            if kind == "core":
                # Smoothly shifts from royal amethyst at bottom (v=1) to glowing teal-violet at top (v=0)
                top_emerald = clamp((0.55 - v) / 0.55)
                taper = clamp(1.0 - abs(cu) ** 1.8) * clamp(1.0 - max(0.0, abs(cv) - 0.72) / 0.28)
                core_col = mix(VIOLET[4], EMERALD[5], top_emerald * 0.70)
                mid_col = mix(VIOLET[2], EMERALD[3], top_emerald * 0.65)
                halo_col = mix(VIOLET[1], EMERALD[1], top_emerald * 0.55)
                if dist < 0.18 and taper > 0.1:
                    col = mix(mid_col, core_col, clamp((1.0 - dist / 0.18) * taper))
                elif dist < 0.58:
                    col = mix(OBSIDIAN[0], mix(halo_col, mid_col, clamp(1.0 - (dist - 0.18) / 0.40)), taper)
                else:
                    col = mix(OBSIDIAN[0], halo_col, clamp(taper * 0.35))
            elif kind == "spark":
                # Seamless spire continuation: luminous violet-emerald filament fading to dark aura at edges
                r = math.hypot(cu * 1.18, cv * 0.96)
                taper = clamp(1.0 - r * 0.95)
                if dist < 0.22 and r < 0.85:
                    col = mix(EMERALD[4], (248, 255, 252), clamp((1.0 - dist / 0.22) * taper))
                elif r < 0.92:
                    col = mix(OBSIDIAN[0], mix(VIOLET[2], EMERALD[3], clamp(1.0 - v * 0.55)), taper)
                else:
                    col = OBSIDIAN[0]
            else:
                # Maw crest hinge throat: dark chitin pivot glowing with symmetric violet-gold arcs
                arc = abs(cv - (-0.30 + 0.68 * cu * cu))
                if arc < 0.18:
                    col = mix(VIOLET[3], BRONZE[5], clamp((1.0 - arc / 0.18) * 0.40))
                elif arc < 0.42:
                    col = ramp(VIOLET, clamp(0.70 - (arc - 0.18) / 0.24 * 0.50))
                else:
                    col = mix(OBSIDIAN[0], OBSIDIAN[2], clamp(0.35 + 0.40 * (1.0 - abs(cu))))
            px[x, y] = (*col, 255)
    return img


# ---------------------------------------------------------------------------
# Dedicated Per-Face Material Islands (Sides, Caps, Teeth, Veins, Spurs, Grip)
# ---------------------------------------------------------------------------

def paint_island(kind: str, w: int, h: int) -> Image.Image:
    """Paint a physically tailored per-face island with directional bevel lighting."""
    img = Image.new("RGBA", (w, h))
    px = img.load()

    for y in range(h):
        v = (y + 0.5) / h
        for x in range(w):
            u = (x + 0.5) / w
            edge_u = min(u, 1.0 - u)
            edge_v = min(v, 1.0 - v)
            border = min(edge_u * w, edge_v * h)
            grain = striated_grain(u, v, 18.0, 8.0)
            micro = hash_noise(x, y, hash(kind) % 97) * 0.03

            if kind == "tang_side":
                # Criss-cross braided charcoal leather wrap + antique bronze seam ticks
                d1 = (y + x * 0.72) % 9
                d2 = (y - x * 0.72) % 9
                if d1 < 1.4 or d2 < 1.4:
                    col = LEATHER[0]
                elif d1 < 3.6:
                    col = mix(LEATHER[1], LEATHER[2], 0.55 + 0.25 * (1.0 - v))
                elif d2 < 3.6:
                    col = LEATHER[1]
                else:
                    col = mix(LEATHER[0], OBSIDIAN[2], 0.45)
                if 0.42 < u < 0.58 and (y % 9) in (4, 5):
                    col = LEATHER[3]

            elif kind == "tang_cap":
                r = math.hypot(u - 0.5, v - 0.5)
                col = mix(BRONZE[1], OBSIDIAN[0], clamp(r * 1.8))

            elif kind == "plate_side":
                # Articulated dark obsidian vambrace side plates + bronze rivets
                cyl = math.sin(u * math.pi)
                col = ramp(OBSIDIAN, clamp(0.16 + 0.34 * cyl + 0.14 * (1.0 - v) + 0.06 * grain + micro))
                if v < 0.14 or v > 0.88:
                    col = mix(col, OBSIDIAN[0], 0.65)
                if 0.14 <= v < 0.24:
                    col = mix(col, OBSIDIAN[5], 0.32)
                if math.hypot(u - 0.5, v - 0.5) < 0.16:
                    col = BRONZE[3] if v < 0.5 else BRONZE[1]

            elif kind == "plate_up":
                # Dark obsidian upper carapace bevel with crisp thin bronze rim (no bright lilac slab)
                col = ramp(OBSIDIAN, clamp(0.14 + 0.20 * (1.0 - v) + 0.06 * grain + micro))
                if border < 1.5:
                    col = mix(col, BRONZE[3], 0.58)
                elif border < 3.0:
                    col = mix(col, OBSIDIAN[0], 0.55)

            elif kind == "plate_down":
                col = ramp(OBSIDIAN, clamp(0.05 + 0.11 * math.sin(u * math.pi) + micro))

            elif kind in ("rim_side", "rim_up", "rim_down"):
                # Embossed antique bronze molding with tarnished dark recesses
                bead = 0.5 + 0.5 * math.sin(u * 22.0)
                if kind == "rim_up":
                    col = ramp(BRONZE, clamp(0.32 + 0.28 * bead + 0.16 * (1.0 - v) + micro))
                    if border < 1.3:
                        col = mix(col, BRONZE[5], 0.32)
                elif kind == "rim_down":
                    col = ramp(BRONZE, clamp(0.08 + 0.14 * bead + micro))
                else:
                    col = ramp(BRONZE, clamp(0.24 + 0.30 * math.sin(v * math.pi) + 0.16 * bead + micro))
                    if v < 0.20:
                        col = mix(col, BRONZE[4], 0.30)
                    elif v > 0.80:
                        col = mix(col, BRONZE[0], 0.65)

            elif kind in ("spur_face", "spur_outer", "spur_up", "spur_down"):
                # Sculpted blackened-bronze curved armor thorns (dark obsidian-bronze flanks + crisp gold crest)
                taper = clamp(1.0 - v)
                if kind == "spur_down":
                    col = ramp(BRONZE, clamp(0.08 + 0.14 * taper + micro))
                elif kind == "spur_up":
                    ridge = 1.0 - abs(u - 0.5) * 2.0
                    col = ramp(BRONZE, clamp(0.24 + 0.36 * ridge + 0.18 * taper + micro))
                elif kind == "spur_outer":
                    # Darkened obsidian-bronze flanks with sharp forged central spine crest!
                    ridge = max(0.0, 1.0 - abs(u - 0.5) * 2.4) ** 1.3
                    flank = mix(OBSIDIAN[1], BRONZE[1], 0.45)
                    crest = ramp(BRONZE, clamp(0.42 + 0.38 * taper + 0.08 * grain))
                    col = mix(flank, crest, ridge)
                    if v < 0.14 or v > 0.86:
                        col = mix(col, OBSIDIAN[0], 0.70)
                else:
                    col = ramp(BRONZE, clamp(0.14 + 0.26 * taper + 0.20 * math.sin(u * math.pi) + 0.06 * grain + micro))
                    if border < 1.3:
                        col = mix(col, OBSIDIAN[0], 0.62)

            elif kind in ("spike_face", "spike_side", "spike_cap"):
                # Burnished antique-bronze thorn tips with dark forged roots
                taper = clamp(1.0 - v)
                if kind == "spike_cap":
                    col = BRONZE[4] if u + v < 1.0 else BRONZE[1]
                else:
                    ridge = 1.0 - abs(u - 0.5) * 1.8
                    col = ramp(BRONZE, clamp(0.20 + 0.46 * taper + 0.18 * clamp(ridge) + micro))
                    if v > 0.78:
                        col = mix(col, OBSIDIAN[0], 0.58)

            elif kind in ("vein_face", "vein_side", "vein_cap"):
                cu = abs(u * 2.0 - 1.0)
                cv = abs(v * 2.0 - 1.0)
                if kind == "vein_face":
                    crack = abs((u - 0.5) * 2.0 - 0.16 * math.sin(v * 9.5))
                    if crack < 0.24 and cv < 0.82:
                        col = mix(VIOLET[3], VIOLET[4], clamp(1.0 - crack / 0.24))
                    elif crack < 0.58 and cv < 0.90:
                        col = ramp(VIOLET, clamp(0.72 - (crack - 0.24) / 0.34 * 0.55))
                    else:
                        col = OBSIDIAN[0]
                elif kind == "vein_side":
                    col = mix(OBSIDIAN[0], VIOLET[1], clamp(1.0 - cu * 1.6) * 0.45)
                else:
                    col = OBSIDIAN[0]

            elif kind in ("jaw_outer", "jaw_inner", "jaw_up", "jaw_down"):
                # Rich dark obsidian chitin across all angles (NO flat pale lavender slabs!)
                if kind == "jaw_outer":
                    keel = math.sin(u * math.pi)
                    col = ramp(OBSIDIAN, clamp(0.14 + 0.26 * keel + 0.12 * (1.0 - v) + 0.06 * grain + micro))
                    if v < 0.16:
                        col = mix(col, OBSIDIAN[4], 0.35)
                    elif v > 0.84:
                        col = mix(col, OBSIDIAN[0], 0.76)
                    if 0.42 < u < 0.58:
                        col = mix(col, BRONZE[2], 0.36)
                elif kind == "jaw_inner":
                    col = mix(OBSIDIAN[0], OBSIDIAN[2], clamp(0.22 + 0.30 * math.sin(u * math.pi)))
                    col = mix(col, EMERALD[0], 0.34)
                elif kind == "jaw_up":
                    # Deep charcoal-obsidian carapace step with thin crisp bronze/amethyst rim highlight
                    col = ramp(OBSIDIAN, clamp(0.14 + 0.18 * (1.0 - v) + 0.06 * grain + micro))
                    if edge_u < 0.16:
                        col = mix(col, BRONZE[3], 0.55)
                    elif v < 0.18:
                        col = mix(col, OBSIDIAN[5], 0.42)
                    elif v > 0.84:
                        col = mix(col, OBSIDIAN[0], 0.70)
                else:
                    col = ramp(OBSIDIAN, clamp(0.04 + 0.10 * math.sin(u * math.pi) + micro))

            elif kind in ("gold_outer", "gold_inner", "gold_up", "gold_down"):
                # Sculpted blackened-bronze dorsal keel (replaces chunky bright tan ladder in side view!)
                if kind == "gold_outer":
                    # Deep obsidian-bronze flanks + razor burnished antique-gold central ridge crest
                    crest = max(0.0, 1.0 - abs(u - 0.5) * 2.5) ** 1.35
                    flank = mix(OBSIDIAN[1], BRONZE[1], 0.42)
                    ridge_c = ramp(BRONZE, clamp(0.46 + 0.34 * (1.0 - v) + 0.08 * grain + micro))
                    col = mix(flank, ridge_c, crest)
                    # Horizontal plate overlap notch at top/bottom of every spine segment
                    if v < 0.16:
                        col = mix(col, BRONZE[5], 0.28 * crest)
                    elif v > 0.80:
                        col = mix(col, OBSIDIAN[0], 0.78)
                    # Subtle verdigris patina speck in recessed flank groove
                    if 0.22 < abs(u - 0.5) < 0.34 and 0.45 < v < 0.65:
                        col = mix(col, PATINA, 0.32)
                elif kind == "gold_up":
                    crest = 1.0 - abs(u - 0.5) * 1.8
                    col = ramp(BRONZE, clamp(0.28 + 0.36 * clamp(crest) + 0.16 * (1.0 - v) + micro))
                elif kind == "gold_down":
                    col = ramp(BRONZE, clamp(0.07 + 0.12 * math.sin(u * math.pi) + micro))
                else:
                    col = ramp(BRONZE, clamp(0.14 + 0.18 * math.sin(u * math.pi) + micro))

            elif kind in ("edge_inner_r", "edge_inner_l", "edge_up_r", "edge_up_l", "edge_down"):
                if kind == "edge_inner_r":
                    # Dark peacock-teal fuller flanks with a razor-thin honed mint-silver cutting centerline
                    center = max(0.0, 1.0 - abs(u - 0.5) * 2.0)
                    col = ramp(EMERALD, clamp(0.14 + 0.84 * (center ** 2.3) + 0.04 * grain + micro))
                elif kind == "edge_inner_l":
                    # Dark obsidian-amethyst tempered flanks with a crisp thin pale silver-jade cutting line
                    center = max(0.0, 1.0 - abs(u - 0.5) * 2.0)
                    flank = mix(OBSIDIAN[1], VIOLET[1], clamp(center * 0.9))
                    col = mix(flank, EMERALD[5], clamp((center ** 2.5) * 0.92))
                elif kind == "edge_up_r":
                    center = max(0.0, 1.0 - abs(u - 0.5) * 2.0)
                    col = ramp(EMERALD, clamp(0.22 + 0.65 * (center ** 1.6) + 0.10 * (1.0 - v) + micro))
                elif kind == "edge_up_l":
                    center = max(0.0, 1.0 - abs(u - 0.5) * 2.0)
                    col = mix(OBSIDIAN[2], EMERALD[4], clamp((center ** 1.8) * 0.78 + 0.10 * (1.0 - v)))
                else:
                    col = mix(OBSIDIAN[0], EMERALD[0], 0.55)

            elif kind in ("fang_face_r", "fang_face_l", "fang_up", "fang_down", "fang_end"):
                # Sculpted curved ivory-bone fangs with deep shadow under-curve (kills blocky gray look!)
                if kind in ("fang_face_r", "fang_face_l"):
                    tip_t = (1.0 - u) if kind == "fang_face_r" else u
                    # Simulated hooked fang profile: bright curved spine on upper arc, dark undercut below
                    curve_edge = 0.25 + 0.52 * (1.0 - tip_t)
                    if v > curve_edge + 0.16:
                        # Deep shadow under the curved tooth hook
                        col = mix(OBSIDIAN[0], BONE[0], 0.45)
                    else:
                        enamel = clamp(1.0 - abs(v - curve_edge * 0.45) * 1.9)
                        col = ramp(BONE, clamp(0.14 + 0.72 * (tip_t ** 0.85) + 0.16 * enamel + 0.05 * grain + micro))
                        if tip_t < 0.26:
                            col = mix(BONE[0], col, tip_t / 0.26)
                        if abs(v - curve_edge * 0.65) < 0.14 and tip_t > 0.38:
                            col = mix(col, EMERALD[3], 0.34 * tip_t)
                        if v < 0.20:
                            col = mix(col, BONE[4], 0.48 * tip_t)
                elif kind == "fang_up":
                    # Tapered tooth top ridge: warm aged bone root -> bright honed ivory tip (matches front face)
                    ridge = max(0.0, 1.0 - abs(v - 0.5) * 1.6)
                    col = ramp(BONE, clamp(0.42 + 0.44 * (1.0 - u) + 0.14 * ridge + micro))
                elif kind == "fang_down":
                    col = mix(OBSIDIAN[0], BONE[1], 0.35)
                else:
                    col = mix(BONE[2], EMERALD[3], 0.32)

            elif kind in ("tip_face", "tip_up", "tip_down"):
                if kind == "tip_down":
                    col = mix(OBSIDIAN[0], EMERALD[1], 0.45)
                elif kind == "tip_up":
                    col = mix(BONE[3], EMERALD[5], 0.48)
                else:
                    # Sharp curved needle shading on fang tip
                    if v > 0.68:
                        col = mix(OBSIDIAN[0], EMERALD[0], 0.55)
                    else:
                        ridge = 1.0 - abs(v - 0.34) * 2.0
                        col = mix(BONE[3], EMERALD[4], clamp(0.30 + 0.36 * clamp(ridge)))
                        if ridge > 0.55:
                            col = mix(col, (248, 255, 250), 0.55)

            elif kind in ("joint_side", "joint_up", "joint_down"):
                # Dark sculpted chitin knuckle boss (no bright lilac cap!) + tarnished bronze hinge pin
                if kind == "joint_up":
                    col = ramp(OBSIDIAN, clamp(0.16 + 0.20 * (1.0 - v) + micro))
                    if border < 1.4:
                        col = mix(col, BRONZE[3], 0.55)
                elif kind == "joint_down":
                    col = ramp(OBSIDIAN, clamp(0.05 + 0.10 * math.sin(u * math.pi) + micro))
                else:
                    col = ramp(OBSIDIAN, clamp(0.16 + 0.28 * math.sin(u * math.pi) + 0.08 * grain + micro))
                    if math.hypot(u - 0.5, v - 0.5) < 0.22:
                        col = BRONZE[3]

            elif kind == "brooch_side":
                col = ramp(BRONZE, clamp(0.16 + 0.34 * math.sin(u * math.pi) + 0.14 * (1.0 - v) + micro))
                if v < 0.20:
                    col = mix(col, BRONZE[4], 0.38)
                elif v > 0.80:
                    col = mix(col, OBSIDIAN[0], 0.62)

            else:
                col = OBSIDIAN[2]

            px[x, y] = (*col, 255)
    return img


# ---------------------------------------------------------------------------
# Atlas Assembly & Per-Part UV Resolver
# ---------------------------------------------------------------------------

def build_qianya_atlas() -> tuple[bytes, dict[str, list[int]]]:
    """Build the 512x512 Qianya weapon atlas and return (png_bytes, uv_boxes_map)."""
    atlas = Image.new("RGBA", (ATLAS_W, ATLAS_H), (*OBSIDIAN[0], 255))
    boxes: dict[str, list[int]] = {}
    occupied: list[tuple[int, int, int, int, str]] = []

    def place(name: str, tile: Image.Image, x: int, y: int, pad: int = PADDING) -> None:
        w, h = tile.size
        rect = (x, y, x + w + 2 * pad, y + h + 2 * pad)
        assert 0 <= rect[0] < rect[2] <= ATLAS_W and 0 <= rect[1] < rect[3] <= ATLAS_H, (name, rect)
        for ox1, oy1, ox2, oy2, oname in occupied:
            if rect[0] < ox2 and rect[2] > ox1 and rect[1] < oy2 and rect[3] > oy1:
                raise AssertionError(f"Atlas overlap between {name} {rect} and {oname} {(ox1, oy1, ox2, oy2)}")
        occupied.append((*rect, name))
        boxes[name] = extrude_paste(atlas, tile, x, y, pad=pad)

    # 1. Left half: Continuous broad-face panels (4px extruded border)
    place("jaw_r_panel", paint_jaw_panel(124, 324, right_jaw=True), 4, 4, pad=4)
    place("jaw_l_panel", paint_jaw_panel(108, 272, right_jaw=False), 140, 4, pad=4)
    place("vambrace_panel", paint_vambrace_panel(136, 160), 4, 340, pad=4)

    # 2. Central brooch & open-maw panels
    place("setting_face", paint_brooch_setting(48, 48), 152, 288)
    place("gem_face", paint_brooch_gem(40, 40), 206, 288)
    place("iris_face", paint_brooch_iris(20, 44), 152, 342)
    place("glint_face", paint_brooch_glint(16, 20), 178, 342)
    place("brooch_side", paint_island("brooch_side", 44, 16), 200, 342)

    place("maw_core", paint_maw_energy(40, 68, "core"), 152, 396)
    place("maw_spark", paint_maw_energy(24, 52, "spark"), 198, 396)
    place("maw_crest", paint_maw_energy(48, 28, "crest"), 198, 456)

    # 3. Right half (x=260..508): Shelf-packed dedicated per-face islands
    island_specs = [
        ("tang_side", 24, 68),
        ("tang_cap", 20, 20),
        ("plate_side", 44, 24),
        ("plate_up", 56, 44),
        ("plate_down", 56, 44),
        ("rim_side", 48, 12),
        ("rim_up", 56, 44),
        ("rim_down", 56, 44),
        ("spur_face", 16, 28),
        ("spur_outer", 24, 28),
        ("spur_up", 16, 24),
        ("spur_down", 16, 24),
        ("spike_face", 12, 20),
        ("spike_side", 16, 20),
        ("spike_cap", 12, 16),
        ("vein_face", 16, 28),
        ("vein_side", 10, 28),
        ("vein_cap", 16, 10),
        ("jaw_outer", 32, 20),
        ("jaw_inner", 32, 20),
        ("jaw_up", 32, 28),
        ("jaw_down", 32, 28),
        ("gold_outer", 32, 18),
        ("gold_inner", 28, 18),
        ("gold_up", 14, 28),
        ("gold_down", 14, 28),
        ("edge_inner_r", 28, 18),
        ("edge_inner_l", 28, 18),
        ("edge_up_r", 14, 28),
        ("edge_up_l", 14, 28),
        ("edge_down", 14, 28),
        ("fang_face_r", 24, 16),
        ("fang_face_l", 24, 16),
        ("fang_up", 24, 14),
        ("fang_down", 24, 14),
        ("fang_end", 14, 14),
        ("tip_face", 14, 12),
        ("tip_up", 14, 12),
        ("tip_down", 14, 12),
        ("joint_side", 32, 16),
        ("joint_up", 28, 32),
        ("joint_down", 28, 32),
    ]
    cx, cy, row_h = 260, 4, 0
    for name, w, h in sorted(island_specs, key=lambda s: (-s[2], -s[1], s[0])):
        pw, ph = w + 2 * PADDING, h + 2 * PADDING
        if cx + pw > ATLAS_W - 2:
            cx = 260
            cy += row_h + 2
            row_h = 0
        place(name, paint_island(name, w, h), cx, cy)
        cx += pw + 2
        row_h = max(row_h, ph)

    buf = io.BytesIO()
    atlas.save(buf, format="PNG")
    return buf.getvalue(), boxes


def sub_uv(box: list[int], u1: float, v1: float, u2: float, v2: float) -> list[float]:
    """Interpolate a sub-rectangle inside an atlas UV box [x1, y1, x2, y2]."""
    x1, y1, x2, y2 = box
    w, h = x2 - x1, y2 - y1
    return [
        round(x1 + u1 * w, 4),
        round(y1 + v1 * h, 4),
        round(x1 + u2 * w, 4),
        round(y1 + v2 * h, 4),
    ]


def flip_h(uv: list[float]) -> list[float]:
    return [uv[2], uv[1], uv[0], uv[3]]


def qianya_faces(
    role: str,
    boxes: dict[str, list[int]],
    *,
    pos: list[float],
    size: list[float],
    sign: int = 0,
    progress: float = 0.0,
    step_span: float = 1.0 / 18.0,
) -> dict[str, dict[str, list[float]]]:
    """Compute tailored per-face UVs in 0..512 atlas pixels for a Qianya cuboid."""
    # Helper for broad north/south world-mapped vambrace coordinates (center=8)
    x0, y0, _ = pos
    w, h, _ = size
    wx1, wx2 = x0 - 8.0, x0 + w - 8.0
    wy1, wy2 = y0 - 8.0, y0 + h - 8.0

    def vambrace_ns() -> tuple[list[float], list[float]]:
        u1 = clamp((wx1 + 3.1) / 6.2)
        u2 = clamp((wx2 + 3.1) / 6.2)
        v_top = clamp((3.6 - wy2) / 8.3)
        v_bot = clamp((3.6 - wy1) / 8.3)
        south = sub_uv(boxes["vambrace_panel"], u1, v_top, u2, v_bot)
        return flip_h(south), south

    def jaw_ns(u_lo: float, u_hi: float) -> tuple[list[float], list[float]]:
        panel = boxes["jaw_r_panel" if sign > 0 else "jaw_l_panel"]
        # p = 0 at root (bottom v=1), p = 1 at tip (top v=0)
        p_lo = clamp(progress)
        p_hi = clamp(progress + step_span)
        v_top = clamp(1.0 - p_hi)
        v_bot = clamp(1.0 - p_lo)
        # On right jaw (+X): inner edge is on -X (u=0..0.16), outer gold is on +X (u=0.85..1.00)
        # On left jaw (-X): outer gold is on -X (u=0..0.15), inner edge is on +X (u=0.84..1.00)
        if sign > 0:
            south = sub_uv(panel, u_lo, v_top, u_hi, v_bot)
        else:
            south = sub_uv(panel, 1.0 - u_hi, v_top, 1.0 - u_lo, v_bot)
        return flip_h(south), south

    def pack(north, south, east, west, up, down):
        return {
            "north": {"uv": north},
            "south": {"uv": south},
            "east": {"uv": east},
            "west": {"uv": west},
            "up": {"uv": up},
            "down": {"uv": down},
        }

    if role == "tang":
        s = boxes["tang_side"]
        c = boxes["tang_cap"]
        return pack(s, s, s, s, c, c)

    if role == "plate":
        n, s = vambrace_ns()
        return pack(n, s, boxes["plate_side"], boxes["plate_side"], boxes["plate_up"], boxes["plate_down"])

    if role == "rim":
        n, s = vambrace_ns()
        return pack(n, s, boxes["rim_side"], boxes["rim_side"], boxes["rim_up"], boxes["rim_down"])

    if role == "spur":
        outer = boxes["spur_outer"]
        inner = boxes["spur_face"]
        east, west = (outer, inner) if sign > 0 else (inner, outer)
        return pack(boxes["spur_face"], boxes["spur_face"], east, west, boxes["spur_up"], boxes["spur_down"])

    if role == "spike":
        return pack(
            boxes["spike_face"],
            boxes["spike_face"],
            boxes["spike_side"],
            boxes["spike_side"],
            boxes["spike_cap"],
            boxes["spur_down"],
        )

    if role == "vein":
        return pack(
            boxes["vein_face"],
            boxes["vein_face"],
            boxes["vein_side"],
            boxes["vein_side"],
            boxes["vein_cap"],
            boxes["vein_cap"],
        )

    if role == "setting":
        f = boxes["setting_face"]
        sd = boxes["brooch_side"]
        return pack(f, f, sd, sd, boxes["rim_up"], boxes["rim_down"])

    if role == "gem":
        f = boxes["gem_face"]
        sd = boxes["brooch_side"]
        return pack(f, f, sd, sd, sd, boxes["rim_down"])

    if role == "iris":
        f = boxes["iris_face"]
        return pack(f, f, f, f, f, f)

    if role == "glint":
        f = boxes["glint_face"]
        return pack(f, f, f, f, f, f)

    if role in ("maw_core", "maw_spark", "maw_crest"):
        f = boxes[role]
        return pack(f, f, f, f, f, f)

    if role == "jaw":
        n, s = jaw_ns(0.16, 0.85)
        east, west = (boxes["jaw_outer"], boxes["jaw_inner"]) if sign > 0 else (boxes["jaw_inner"], boxes["jaw_outer"])
        return pack(n, s, east, west, boxes["jaw_up"], boxes["jaw_down"])

    if role == "gold":
        n, s = jaw_ns(0.85, 1.00)
        east, west = (boxes["gold_outer"], boxes["gold_inner"]) if sign > 0 else (boxes["gold_inner"], boxes["gold_outer"])
        return pack(n, s, east, west, boxes["gold_up"], boxes["gold_down"])

    if role == "edge":
        n, s = jaw_ns(0.00, 0.16)
        inner_box = boxes["edge_inner_r" if sign > 0 else "edge_inner_l"]
        up_box = boxes["edge_up_r" if sign > 0 else "edge_up_l"]
        east, west = (boxes["jaw_inner"], inner_box) if sign > 0 else (inner_box, boxes["jaw_inner"])
        return pack(n, s, east, west, up_box, boxes["edge_down"])

    if role == "fang":
        face = boxes["fang_face_r" if sign > 0 else "fang_face_l"]
        # North mirrors X relative to South so tip still points toward the jaw gap!
        n = flip_h(face)
        up = boxes["fang_up"] if sign > 0 else flip_h(boxes["fang_up"])
        east, west = (boxes["jaw_inner"], boxes["fang_end"]) if sign > 0 else (boxes["fang_end"], boxes["jaw_inner"])
        return pack(n, face, east, west, up, boxes["fang_down"])

    if role == "tip":
        f = boxes["tip_face"]
        return pack(flip_h(f), f, boxes["fang_end"], boxes["fang_end"], boxes["tip_up"], boxes["tip_down"])

    if role == "joint":
        n, s = jaw_ns(0.28, 0.72)
        return pack(n, s, boxes["joint_side"], boxes["joint_side"], boxes["joint_up"], boxes["joint_down"])

    raise ValueError(f"Unknown Qianya part role: {role}")
