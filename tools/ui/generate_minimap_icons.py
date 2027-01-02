"""Generate crisp, supersampled 64x64 MOBA minimap and tactical signal sprites.

Re-run after any silhouette, stroke, or palette edit:
    python tools/ui/generate_minimap_icons.py
    python tools/ui/generate_minimap_icons.py --preview path/to/review.png
"""
from __future__ import annotations

import argparse
from pathlib import Path
import numpy as np
from PIL import Image, ImageDraw

ROOT = Path(__file__).resolve().parents[2]
OUT = ROOT / "src/main/resources/assets/myriad/textures/gui/sprites/minimap"
OUT.mkdir(parents=True, exist_ok=True)

SIZE = 64
AA = 0.022  # ~0.7 texels on 64x64: crisp under GL_NEAREST, smooth at guiScale=3 & zoom

# MYRIAD Celestial Astral map palette (RGBA floats 0..1)
INK = (7 / 255, 17 / 255, 28 / 255)
GOLD_HI = (1.00, 0.97, 0.80)
GOLD_MID = (0.98, 0.79, 0.34)
GOLD_SH = (0.76, 0.46, 0.12)
JADE_HI = (0.85, 1.00, 0.96)
JADE_MID = (0.40, 0.91, 0.80)
JADE_SH = (0.16, 0.62, 0.56)
CRAB_HI = (0.88, 1.00, 0.82)
CRAB_MID = (0.50, 0.91, 0.46)
CRAB_SH = (0.20, 0.60, 0.28)
WARD_HI = (0.90, 1.00, 0.99)
WARD_MID = (0.38, 0.92, 0.89)
WARD_SH = (0.14, 0.56, 0.65)
DANGER_HI = (1.00, 0.84, 0.76)
DANGER_MID = (1.00, 0.45, 0.34)
DANGER_SH = (0.72, 0.18, 0.16)
SILVER_HI = (1.00, 0.99, 0.97)
SILVER_MID = (0.87, 0.91, 0.95)
SILVER_SH = (0.62, 0.70, 0.79)
WHITE = (1.00, 1.00, 1.00)
SPRING_HI = (0.93, 1.00, 1.00)
SPRING_MID = (0.68, 0.97, 1.00)

# Shared normalized coordinate grid in [-1, 1] with pixel centers
_coords = (np.arange(SIZE, dtype=np.float32) + 0.5) / SIZE * 2.0 - 1.0
U, V = np.meshgrid(_coords, _coords)


# ---------------------------------------------------------------------------
# 2D Signed Distance Field primitives (negative = inside)
# ---------------------------------------------------------------------------

def sd_circle(u, v, cx, cy, r):
    return np.hypot(u - cx, v - cy) - r


def sd_ellipse(u, v, cx, cy, rx, ry):
    # Clean approximate Euclidean distance for moderate aspect ellipses
    dx = (u - cx) / rx
    dy = (v - cy) / ry
    k0 = np.hypot(dx, dy)
    k1 = np.hypot(dx / rx, dy / ry)
    return np.where(k0 < 1e-6, -min(rx, ry), k0 * (k0 - 1.0) / np.maximum(k1, 1e-6))


def sd_box(u, v, cx, cy, hx, hy, r=0.0):
    qx = np.abs(u - cx) - (hx - r)
    qy = np.abs(v - cy) - (hy - r)
    outside = np.hypot(np.maximum(qx, 0.0), np.maximum(qy, 0.0))
    inside = np.minimum(np.maximum(qx, qy), 0.0)
    return outside + inside - r


def sd_segment(u, v, ax, ay, bx, by, r=0.0):
    pax, pay = u - ax, v - ay
    bax, bay = bx - ax, by - ay
    denom = bax * bax + bay * bay
    h = np.clip((pax * bax + pay * bay) / max(denom, 1e-8), 0.0, 1.0)
    return np.hypot(pax - bax * h, pay - bay * h) - r


def sd_polygon(u, v, pts):
    """Exact SDF of an arbitrary simple 2D polygon (CCW or CW)."""
    pts = [(float(x), float(y)) for x, y in pts]
    n = len(pts)
    d2 = np.full_like(u, np.inf)
    s = np.ones_like(u)
    for i in range(n):
        ax, ay = pts[i]
        bx, by = pts[(i + 1) % n]
        ex, ey = bx - ax, by - ay
        wx, wy = u - ax, v - ay
        t = np.clip((wx * ex + wy * ey) / max(ex * ex + ey * ey, 1e-8), 0.0, 1.0)
        dx, dy = wx - ex * t, wy - ey * t
        d2 = np.minimum(d2, dx * dx + dy * dy)
        c1 = v >= ay
        c2 = v < by
        c3 = ex * wy > ey * wx
        cond = (c1 & c2 & c3) | (~c1 & ~c2 & ~c3)
        s = np.where(cond, -s, s)
    return s * np.sqrt(d2)


def sd_arc(u, v, cx, cy, r, a0, a1, thickness):
    """SDF of a circular arc from angle a0 to a1 (radians, screen coords +Y down)."""
    dx, dy = u - cx, v - cy
    ang = np.arctan2(dy, dx)
    mid = 0.5 * (a0 + a1)
    half = 0.5 * abs(a1 - a0)
    # Wrap relative angle to [-pi, pi]
    rel = (ang - mid + np.pi) % (2.0 * np.pi) - np.pi
    inside_wedge = np.abs(rel) <= half
    d_arc = np.abs(np.hypot(dx, dy) - r)
    ex0, ey0 = cx + r * np.cos(a0), cy + r * np.sin(a0)
    ex1, ey1 = cx + r * np.cos(a1), cy + r * np.sin(a1)
    d_end = np.minimum(np.hypot(u - ex0, v - ey0), np.hypot(u - ex1, v - ey1))
    return np.where(inside_wedge, d_arc, d_end) - thickness


def sd_ring(u, v, cx, cy, r, thickness):
    return np.abs(np.hypot(u - cx, v - cy) - r) - thickness


def sd_union(*ds):
    out = ds[0]
    for d in ds[1:]:
        out = np.minimum(out, d)
    return out


def sd_smooth_union(d1, d2, k):
    h = np.clip(0.5 + 0.5 * (d2 - d1) / k, 0.0, 1.0)
    return d2 * (1.0 - h) + d1 * h - k * h * (1.0 - h)


def sd_sub(d_base, d_cut):
    return np.maximum(d_base, -d_cut)


def sd_intersect(*ds):
    out = ds[0]
    for d in ds[1:]:
        out = np.maximum(out, d)
    return out


def rot(u, v, angle, cx=0.0, cy=0.0):
    c, s = np.cos(angle), np.sin(angle)
    du, dv = u - cx, v - cy
    return du * c + dv * s, -du * s + dv * c


# ---------------------------------------------------------------------------
# Compositing & Shading Engine
# ---------------------------------------------------------------------------

def smoothstep(edge0, edge1, x):
    t = np.clip((x - edge0) / max(edge1 - edge0, 1e-8), 0.0, 1.0)
    return t * t * (3.0 - 2.0 * t)


def mask_from_sd(d, aa=AA):
    return 1.0 - smoothstep(-aa, aa, d)


def new_canvas():
    return np.zeros((SIZE, SIZE, 4), dtype=np.float32)


def composite(dst, rgb, alpha):
    """Straight-alpha Porter-Duff 'over' compositing."""
    a_src = np.clip(alpha, 0.0, 1.0)[..., None]
    a_dst = dst[..., 3:4]
    a_out = a_src + a_dst * (1.0 - a_src)
    safe = np.maximum(a_out, 1e-6)
    c_src = np.broadcast_to(np.asarray(rgb, dtype=np.float32), (SIZE, SIZE, 3))
    c_out = (c_src * a_src + dst[..., :3] * a_dst * (1.0 - a_src)) / safe
    out = np.empty_like(dst)
    out[..., :3] = np.where(a_out > 1e-6, c_out, 0.0)
    out[..., 3:4] = a_out
    return out


def directional_shade(hi, mid, sh, u=U, v=V, bias=0.0):
    """Upper-left directional gradient (no pillow shading)."""
    # Light from top-left (-0.58, -0.81) -> highlight top-left, shadow bottom-right
    t = np.clip(0.50 - 0.36 * u - 0.44 * v + bias, 0.0, 1.0)
    hi_a = np.asarray(hi, dtype=np.float32)
    mid_a = np.asarray(mid, dtype=np.float32)
    sh_a = np.asarray(sh, dtype=np.float32)
    low_blend = smoothstep(0.0, 0.55, t)[..., None]
    hi_blend = smoothstep(0.48, 1.0, t)[..., None]
    c = sh_a * (1.0 - low_blend) + mid_a * low_blend
    c = c * (1.0 - hi_blend) + hi_a * hi_blend
    return c


def paint_outlined(canvas, d_shape, fill_rgb, outline=0.145, inner_hi=True, hi_strength=0.38):
    """Paint a shape with crisp dark ink contour, directional body shading, and top-left rim bevel."""
    # Outer dark ink silhouette
    m_ink = mask_from_sd(d_shape - outline)
    canvas = composite(canvas, INK, m_ink)
    # Main sculpted fill
    m_fill = mask_from_sd(d_shape)
    canvas = composite(canvas, fill_rgb, m_fill)
    if inner_hi:
        # Subtle directional rim highlight along the top-left inner edge only
        d_shift = np.roll(np.roll(d_shape, 2, axis=0), 2, axis=1)
        rim = mask_from_sd(d_shape) * (1.0 - mask_from_sd(d_shift + 0.015))
        tl_weight = np.clip(0.65 - 0.45 * U - 0.55 * V, 0.0, 1.0)
        canvas = composite(canvas, WHITE, rim * tl_weight * hi_strength)
    return canvas


def to_image(canvas):
    """Convert float canvas to straight-alpha RGBA PNG with decontaminated dark-ink transparent RGB."""
    a = np.clip(canvas[..., 3], 0.0, 1.0)
    rgb = np.clip(canvas[..., :3], 0.0, 1.0)
    # Decontaminate fully transparent pixels with INK color to prevent white edge bleed
    ink_arr = np.asarray(INK, dtype=np.float32)
    rgb = np.where(a[..., None] > (1.0 / 255.0), rgb, ink_arr)
    rgba = np.empty((SIZE, SIZE, 4), dtype=np.uint8)
    rgba[..., :3] = np.round(rgb * 255.0).astype(np.uint8)
    rgba[..., 3] = np.round(a * 255.0).astype(np.uint8)
    return Image.fromarray(rgba, mode="RGBA")


def save_sprite(name, canvas):
    to_image(canvas).save(OUT / f"{name}.png", optimize=True)


# ---------------------------------------------------------------------------
# 1. STRUCTURES (Team-tinted base + untinted specular/gold accent overlay)
# ---------------------------------------------------------------------------

def build_tower():
    # Classic MOBA Bastion Turret: 3 battlements, wide parapet collar, tapered shaft, stepped base
    # Sized with >=3px safe transparent padding on all 4 edges (max extent <= 0.78 + 0.13 = 0.91)
    tooth_l = sd_box(U, V, -0.41, -0.60, 0.135, 0.15, r=0.025)
    tooth_c = sd_box(U, V,  0.00, -0.62, 0.145, 0.16, r=0.025)
    tooth_r = sd_box(U, V,  0.41, -0.60, 0.135, 0.15, r=0.025)
    crown = sd_box(U, V, 0.0, -0.39, 0.55, 0.13, r=0.04)
    shaft = sd_polygon(U, V, [(-0.39, -0.28), (0.39, -0.28), (0.47, 0.51), (-0.47, 0.51)])
    base = sd_box(U, V, 0.0, 0.62, 0.60, 0.14, r=0.045)
    body = sd_union(tooth_l, tooth_c, tooth_r, crown, shaft, base)

    fill = directional_shade(SILVER_HI, SILVER_MID, SILVER_SH, bias=0.08)
    slit = sd_union(
        sd_box(U, V, 0.0, 0.15, 0.11, 0.21, r=0.03),
        sd_circle(U, V, 0.0, -0.03, 0.11),
    )
    base_c = paint_outlined(new_canvas(), body, fill, outline=0.135, hi_strength=0.42)
    base_c = composite(base_c, INK, mask_from_sd(slit) * 0.92)
    groove = sd_box(U, V, 0.0, -0.27, 0.48, 0.035)
    base_c = composite(base_c, INK, mask_from_sd(groove) * 0.48)

    # Accent overlay (untinted in MinimapOverlay: keeps warm gold band, white glint, crisp dark slit)
    acc = new_canvas()
    collar = sd_box(U, V, 0.0, -0.31, 0.50, 0.052, r=0.02)
    plinth = sd_box(U, V, 0.0, 0.63, 0.53, 0.06, r=0.02)
    acc = composite(acc, directional_shade(GOLD_HI, GOLD_MID, GOLD_SH), mask_from_sd(sd_union(collar, plinth)) * 0.92)
    acc = composite(acc, INK, mask_from_sd(slit) * 0.95)
    acc = composite(acc, GOLD_HI, mask_from_sd(sd_circle(U, V, 0.0, -0.02, 0.052)) * 0.9)
    top_glint = sd_union(
        sd_box(U, V, -0.42, -0.70, 0.10, 0.032, r=0.015),
        sd_box(U, V, -0.01, -0.72, 0.11, 0.032, r=0.015),
    )
    acc = composite(acc, WHITE, mask_from_sd(top_glint) * 0.85)
    return base_c, acc


def build_crystal():
    # Classic MOBA Faceted Nexus Crystal + twin side crystal wings + golden pedestal cradle
    main_gem = sd_polygon(U, V, [
        (0.00, -0.77),
        (0.40, -0.20),
        (0.30,  0.42),
        (0.00,  0.65),
        (-0.30, 0.42),
        (-0.40, -0.20),
    ])
    wing_l = sd_polygon(U, V, [(-0.41, -0.26), (-0.66, 0.08), (-0.51, 0.44), (-0.26, 0.35)])
    wing_r = sd_polygon(U, V, [( 0.41, -0.26), ( 0.66, 0.08), ( 0.51, 0.44), ( 0.26, 0.35)])
    pedestal = sd_polygon(U, V, [(-0.54, 0.55), (0.54, 0.55), (0.42, 0.75), (-0.42, 0.75)])
    body = sd_union(main_gem, wing_l, wing_r, pedestal)

    left_face = directional_shade(SILVER_HI, (0.94, 0.98, 1.00), SILVER_MID, bias=0.16)
    right_face = directional_shade(SILVER_MID, (0.76, 0.84, 0.92), SILVER_SH, bias=-0.10)
    ridge = smoothstep(-0.025, 0.025, U)[..., None]
    fill = left_face * (1.0 - ridge) + right_face * ridge

    base_c = paint_outlined(new_canvas(), body, fill, outline=0.13, hi_strength=0.30)
    # Crisp dark separation line between crystal and pedestal so HealthPlate standalone also pops
    base_c = composite(base_c, INK, mask_from_sd(sd_box(U, V, 0.0, 0.54, 0.52, 0.028)) * 0.70)
    base_c = composite(base_c, WHITE, mask_from_sd(sd_polygon(U, V, [
        (0.00, -0.60), (0.19, -0.17), (0.00, 0.30), (-0.19, -0.17)
    ])) * 0.45)

    acc = new_canvas()
    acc = composite(acc, directional_shade(GOLD_HI, GOLD_MID, GOLD_SH), mask_from_sd(pedestal) * 0.96)
    acc = composite(acc, INK, mask_from_sd(sd_box(U, V, 0.0, 0.55, 0.54, 0.028)) * 0.72)
    core_outer = sd_polygon(U, V, [(0.00, -0.53), (0.21, -0.16), (0.00, 0.32), (-0.21, -0.16)])
    core_inner = sd_polygon(U, V, [(0.00, -0.40), (0.11, -0.16), (0.00, 0.13), (-0.11, -0.16)])
    acc = composite(acc, (0.94, 0.99, 1.00), mask_from_sd(core_outer) * 0.55)
    acc = composite(acc, WHITE, mask_from_sd(core_inner) * 0.95)
    edge_hi = sd_segment(U, V, -0.04, -0.68, -0.31, -0.21, r=0.032)
    acc = composite(acc, WHITE, mask_from_sd(edge_hi) * 0.85)
    return base_c, acc


def build_fountain():
    # Sanctuary Healing Fountain: bold team-colored circular well/basin + clean arching water jets
    # Basin stays prominent so Blue vs Red team ownership is unmistakable at a glance!
    basin_bowl = sd_polygon(U, V, [
        (-0.70, 0.18), (0.70, 0.18), (0.56, 0.64), (0.36, 0.74), (-0.36, 0.74), (-0.56, 0.64)
    ])
    basin_rim = sd_ellipse(U, V, 0.0, 0.18, 0.72, 0.24)
    # Arching water streams springing upward from center and curving downward into the pool
    jet_center = sd_segment(U, V, 0.0, 0.20, 0.0, -0.56, r=0.115)
    jet_cap = sd_circle(U, V, 0.0, -0.58, 0.13)
    # Symmetric downward-arching fountain streams (left arches up-left then down; right up-right then down)
    arc_l = sd_arc(U, V, -0.26, -0.16, 0.28, -np.pi * 1.08, -np.pi * 0.02, 0.088)
    arc_r = sd_arc(U, V,  0.26, -0.16, 0.28, -np.pi * 0.98,  np.pi * 0.08, 0.088)
    body = sd_union(basin_bowl, basin_rim, jet_center, jet_cap, arc_l, arc_r)

    fill = directional_shade(SILVER_HI, SILVER_MID, SILVER_SH, bias=0.10)
    base_c = paint_outlined(new_canvas(), body, fill, outline=0.13, hi_strength=0.35)
    # Crisp dark separation around the inner pool surface for strong 3D depth
    pool_inner = sd_ellipse(U, V, 0.0, 0.18, 0.56, 0.15)
    base_c = composite(base_c, INK, mask_from_sd(pool_inner) * 0.50)

    # Untinted accent: clean glowing spring-aqua water plume & pool sparkle (leaves basin 100% team-colored!)
    acc = new_canvas()
    water = sd_union(
        sd_segment(U, V, 0.0, 0.18, 0.0, -0.56, r=0.078),
        sd_circle(U, V, 0.0, -0.58, 0.10),
        sd_arc(U, V, -0.26, -0.16, 0.28, -np.pi * 1.05, -np.pi * 0.05, 0.058),
        sd_arc(U, V,  0.26, -0.16, 0.28, -np.pi * 0.95,  np.pi * 0.05, 0.058),
        sd_ellipse(U, V, 0.0, 0.18, 0.44, 0.095),
    )
    acc = composite(acc, directional_shade(SPRING_HI, SPRING_MID, WARD_MID), mask_from_sd(water) * 0.95)
    acc = composite(acc, WHITE, mask_from_sd(sd_circle(U, V, -0.02, -0.58, 0.055)) * 0.95)
    # Subtle golden rim band on the basin lip
    lip = sd_sub(sd_ellipse(U, V, 0.0, 0.25, 0.64, 0.17), sd_ellipse(U, V, 0.0, 0.18, 0.64, 0.17))
    acc = composite(acc, GOLD_HI, mask_from_sd(lip) * 0.60)
    return base_c, acc


# ---------------------------------------------------------------------------
# 2. NEUTRAL CAMPS, BOSS, CRAB, WARD, RESPAWN (Standalone full-color icons)
# ---------------------------------------------------------------------------

def build_camp():
    # Classic MOBA 3-Toe Beast Paw Print (matches MapLayout's "camp paw" metaphor)
    ul, vl = rot(U, V, -0.38, -0.47, -0.34)
    ur, vr = rot(U, V,  0.38,  0.47, -0.34)
    toe_l = sd_ellipse(ul, vl, 0.0, 0.0, 0.175, 0.245)
    toe_c = sd_ellipse(U, V, 0.0, -0.54, 0.185, 0.255)
    toe_r = sd_ellipse(ur, vr, 0.0, 0.0, 0.175, 0.245)
    # Chunky heart-like heel pad
    pad_top = sd_ellipse(U, V, 0.0, 0.20, 0.42, 0.32)
    pad_bl = sd_circle(U, V, -0.22, 0.38, 0.24)
    pad_br = sd_circle(U, V,  0.22, 0.38, 0.24)
    pad = sd_smooth_union(pad_top, sd_union(pad_bl, pad_br), 0.14)
    paw = sd_union(toe_l, toe_c, toe_r, pad)

    c = paint_outlined(new_canvas(), paw, directional_shade(JADE_HI, JADE_MID, JADE_SH), outline=0.16, hi_strength=0.45)
    return c


def build_boss():
    # Imperial Horned Boss Crown / Dragon Crest with radiant jewel
    crown = sd_polygon(U, V, [
        (-0.68,  0.48),
        (-0.78, -0.38),
        (-0.34,  0.04),
        ( 0.00, -0.76),
        ( 0.34,  0.04),
        ( 0.78, -0.38),
        ( 0.68,  0.48),
    ])
    band = sd_box(U, V, 0.0, 0.56, 0.68, 0.16, r=0.07)
    # Crisp horn-tip pearls / points
    body = sd_union(crown, band)
    c = paint_outlined(new_canvas(), body, directional_shade(GOLD_HI, GOLD_MID, GOLD_SH), outline=0.145, hi_strength=0.42)
    # Dark engraved band separator
    c = composite(c, INK, mask_from_sd(sd_box(U, V, 0.0, 0.41, 0.64, 0.035)) * 0.78)
    # Radiant center boss gem (deep ink bezel + bright glowing jade-white diamond)
    gem_bezel = sd_polygon(U, V, [(0.0, -0.18), (0.21, 0.11), (0.0, 0.34), (-0.21, 0.11)])
    gem_inner = sd_polygon(U, V, [(0.0, -0.10), (0.13, 0.11), (0.0, 0.25), (-0.13, 0.11)])
    c = composite(c, INK, mask_from_sd(gem_bezel) * 0.92)
    c = composite(c, (0.72, 1.00, 0.96), mask_from_sd(gem_inner) * 0.98)
    c = composite(c, WHITE, mask_from_sd(sd_circle(U, V, -0.02, 0.06, 0.055)) * 0.95)
    return c


def build_crab():
    # Unmistakable Stylized River Crab: oval shell + 2 raised open pincers + crisp dark eyes
    shell = sd_ellipse(U, V, 0.0, 0.28, 0.54, 0.37)
    # Arm stems connecting shell to claws
    arm_l = sd_segment(U, V, -0.36, 0.12, -0.52, -0.18, r=0.10)
    arm_r = sd_segment(U, V,  0.36, 0.12,  0.52, -0.18, r=0.10)
    # Rounded claws with clean open notch at top
    claw_l = sd_sub(sd_circle(U, V, -0.50, -0.38, 0.29), sd_polygon(U, V, [(-0.52, -0.34), (-0.70, -0.82), (-0.28, -0.78)]))
    claw_r = sd_sub(sd_circle(U, V,  0.50, -0.38, 0.29), sd_polygon(U, V, [( 0.52, -0.34), ( 0.28, -0.78), ( 0.70, -0.82)]))
    # Small side legs
    leg_l = sd_segment(U, V, -0.44, 0.42, -0.74, 0.54, r=0.075)
    leg_r = sd_segment(U, V,  0.44, 0.42,  0.74, 0.54, r=0.075)
    body = sd_union(shell, arm_l, arm_r, claw_l, claw_r, leg_l, leg_r)

    c = paint_outlined(new_canvas(), body, directional_shade(CRAB_HI, CRAB_MID, CRAB_SH), outline=0.145, hi_strength=0.40)
    # Two crisp dark eyes on upper shell edge
    eyes = sd_union(sd_circle(U, V, -0.19, 0.05, 0.075), sd_circle(U, V, 0.19, 0.05, 0.075))
    c = composite(c, INK, mask_from_sd(eyes))
    return c


def build_ward():
    # Classic MOBA All-Seeing Vision Eye: bold almond contour + radiant cyan iris + dark pupil
    # Scaled safely within [-0.74, 0.74] so outline leaves >=3px transparent border on all sides
    c_top = sd_circle(U, V, 0.0,  0.60, 0.93)
    c_bot = sd_circle(U, V, 0.0, -0.60, 0.93)
    almond = sd_intersect(c_top, c_bot)
    c = paint_outlined(new_canvas(), almond, directional_shade(WARD_HI, (0.78, 0.99, 0.97), WARD_MID), outline=0.145, hi_strength=0.30)
    iris_outer = sd_intersect(almond, sd_circle(U, V, 0.0, 0.0, 0.31))
    c = composite(c, directional_shade(WARD_MID, (0.14, 0.72, 0.78), WARD_SH), mask_from_sd(iris_outer))
    pupil = sd_ellipse(U, V, 0.0, 0.0, 0.13, 0.19)
    c = composite(c, INK, mask_from_sd(pupil))
    c = composite(c, WHITE, mask_from_sd(sd_circle(U, V, -0.08, -0.07, 0.07)))
    return c


def build_respawn():
    # Crisp bold beveled revival X badge
    d1 = sd_segment(U, V, -0.52, -0.52,  0.52,  0.52, r=0.155)
    d2 = sd_segment(U, V,  0.52, -0.52, -0.52,  0.52, r=0.155)
    body = sd_union(d1, d2)
    return paint_outlined(new_canvas(), body, directional_shade(SILVER_HI, SILVER_MID, SILVER_SH), outline=0.15, hi_strength=0.35)


# ---------------------------------------------------------------------------
# 3. MINIONS (4 unmistakable iconic silhouettes: Shield, Bow, Arcane Star, Cannon)
# ---------------------------------------------------------------------------

def build_melee_minion():
    # Bold Heater Shield (Frontline Melee Minion)
    shield = sd_polygon(U, V, [
        ( 0.00, -0.74),
        ( 0.64, -0.54),
        ( 0.58,  0.14),
        ( 0.34,  0.52),
        ( 0.00,  0.78),
        (-0.34,  0.52),
        (-0.58,  0.14),
        (-0.64, -0.54),
    ])
    # Split left/right bevel lighting along center vertical ridge
    left_f = directional_shade(SILVER_HI, (0.94, 0.97, 1.00), SILVER_MID, bias=0.12)
    right_f = directional_shade(SILVER_MID, (0.76, 0.83, 0.90), SILVER_SH, bias=-0.08)
    ridge = smoothstep(-0.025, 0.025, U)[..., None]
    fill = left_f * (1.0 - ridge) + right_f * ridge
    base_c = paint_outlined(new_canvas(), shield, fill, outline=0.155, hi_strength=0.35)

    # Subtle untinted center vertical specular highlight + chevron boss
    acc = new_canvas()
    ridge_hi = sd_segment(U, V, -0.02, -0.56, -0.02, 0.54, r=0.045)
    acc = composite(acc, WHITE, mask_from_sd(ridge_hi) * 0.72)
    return base_c, acc


def build_ranged_minion():
    # Bold Drawn War Bow & Arrow pointing upper-right (chunky silhouette readable down to 9px!)
    bx, by = rot(U, V, -np.pi * 0.25)
    stave = sd_arc(bx, by, -0.24, 0.0, 0.68, -np.pi * 0.44, np.pi * 0.44, 0.125)
    s_top = (-0.24 + 0.68 * np.cos(-np.pi * 0.44), 0.68 * np.sin(-np.pi * 0.44))
    s_bot = (-0.24 + 0.68 * np.cos( np.pi * 0.44), 0.68 * np.sin( np.pi * 0.44))
    string_top = sd_segment(bx, by, s_top[0], s_top[1], -0.42, 0.0, r=0.058)
    string_bot = sd_segment(bx, by, s_bot[0], s_bot[1], -0.42, 0.0, r=0.058)
    shaft = sd_segment(bx, by, -0.50, 0.0, 0.50, 0.0, r=0.088)
    head = sd_polygon(bx, by, [(0.82, 0.0), (0.28, -0.32), (0.40, 0.0), (0.28, 0.32)])
    body = sd_union(stave, string_top, string_bot, shaft, head)

    base_c = paint_outlined(new_canvas(), body, directional_shade(SILVER_HI, SILVER_MID, SILVER_SH), outline=0.14, hi_strength=0.38)
    acc = new_canvas()
    acc = composite(acc, WHITE, mask_from_sd(head) * 0.85)
    return base_c, acc


def build_magic_minion():
    # Sharp Concave 4-Point Arcane Star (unmistakably magical, distinct from medical +)
    pts = []
    for i in range(8):
        ang = i * np.pi / 4.0 - np.pi / 2.0
        rad = 0.80 if i % 2 == 0 else 0.27
        pts.append((rad * np.cos(ang), rad * np.sin(ang)))
    star = sd_polygon(U, V, pts)
    base_c = paint_outlined(new_canvas(), star, directional_shade(SILVER_HI, SILVER_MID, SILVER_SH), outline=0.15, hi_strength=0.40)

    acc = new_canvas()
    core = sd_circle(U, V, 0.0, 0.0, 0.22)
    acc = composite(acc, WHITE, mask_from_sd(core) * 0.92)
    return base_c, acc


def build_siege_minion():
    # Heavy Wheeled Siege Cannon pointing upper-right
    # Barrel angled -28 deg (upper-right)
    cx, cy = rot(U, V, -0.46, -0.04, -0.02)
    barrel = sd_polygon(cx, cy, [(-0.56, -0.24), (0.58, -0.18), (0.58, 0.18), (-0.56, 0.24)])
    muzzle = sd_box(cx, cy, 0.58, 0.0, 0.11, 0.27, r=0.045)
    breech = sd_circle(cx, cy, -0.58, 0.0, 0.21)
    # Sturdy carriage & large round war-wheel at bottom-left
    wheel = sd_circle(U, V, -0.12, 0.34, 0.38)
    carriage = sd_box(U, V, -0.08, 0.22, 0.42, 0.16, r=0.06)
    body = sd_union(barrel, muzzle, breech, wheel, carriage)

    base_c = paint_outlined(new_canvas(), body, directional_shade(SILVER_HI, SILVER_MID, SILVER_SH), outline=0.14, hi_strength=0.38)
    # Accent: gold wheel rim, hub, and flared cannon muzzle rim!
    acc = new_canvas()
    wheel_ring = sd_ring(U, V, -0.12, 0.34, 0.27, 0.065)
    wheel_hole = sd_circle(U, V, -0.12, 0.34, 0.19)
    hub = sd_circle(U, V, -0.12, 0.34, 0.11)
    acc = composite(acc, INK, mask_from_sd(wheel_hole) * 0.85)
    acc = composite(acc, directional_shade(GOLD_HI, GOLD_MID, GOLD_SH),
                    mask_from_sd(sd_union(wheel_ring, hub, muzzle)) * 0.94)
    return base_c, acc


# ---------------------------------------------------------------------------
# 4. COMPACT WAVE PIPS & HERO DIRECTIONAL HEADING ARROWS
# ---------------------------------------------------------------------------

def build_wave_pips():
    # Super-clean, uncluttered compact wave pips for the 154x154 resident minimap
    # Melee: crisp orb
    melee = paint_outlined(new_canvas(), sd_circle(U, V, 0.0, 0.0, 0.62),
                           directional_shade(SILVER_HI, SILVER_MID, SILVER_SH), outline=0.22, hi_strength=0.45)
    # Ranged: crisp diamond
    ranged = paint_outlined(new_canvas(), sd_polygon(U, V, [(0, -0.72), (0.72, 0), (0, 0.72), (-0.72, 0)]),
                            directional_shade(SILVER_HI, SILVER_MID, SILVER_SH), outline=0.20, hi_strength=0.45)
    # Magic: crisp diamond-star with glowing white core
    pts = [((0.76 if i % 2 == 0 else 0.36) * np.cos(i * np.pi / 4), (0.76 if i % 2 == 0 else 0.36) * np.sin(i * np.pi / 4))
           for i in range(8)]
    magic = paint_outlined(new_canvas(), sd_polygon(U, V, pts),
                           directional_shade(SILVER_HI, SILVER_MID, SILVER_SH), outline=0.18, hi_strength=0.45)
    # Siege: bold chamfered hexagon with crisp bright core
    hex_pts = [(0.70 * np.cos(i * np.pi / 3 + np.pi / 6), 0.70 * np.sin(i * np.pi / 3 + np.pi / 6)) for i in range(6)]
    siege = paint_outlined(new_canvas(), sd_polygon(U, V, hex_pts),
                           directional_shade(SILVER_HI, SILVER_MID, SILVER_SH), outline=0.20, hi_strength=0.45)
    siege = composite(siege, INK, mask_from_sd(sd_circle(U, V, 0.0, 0.0, 0.28)) * 0.85)
    siege = composite(siege, WHITE, mask_from_sd(sd_circle(U, V, 0.0, 0.0, 0.14)))
    return {
        "wave_melee": melee,
        "wave_ranged": ranged,
        "wave_magic": magic,
        "wave_siege": siege,
    }


def build_heading_arrows():
    # Both point DOWN (+Y) to match MinimapOverlay.renderHeading's atan2(-dx, dy) rotation!
    # Sleek directional chevron outside portrait
    chevron = sd_polygon(U, V, [
        ( 0.00,  0.76),
        ( 0.72, -0.36),
        ( 0.28, -0.36),
        ( 0.00,  0.04),
        (-0.28, -0.36),
        (-0.72, -0.36),
    ])
    heading = paint_outlined(new_canvas(), chevron, directional_shade(SILVER_HI, SILVER_MID, SILVER_SH),
                             outline=0.16, hi_strength=0.40)

    # Crowded self-location navigation arrow (centered at 0,0, sweeping stealth dart pointing +Y)
    dart = sd_polygon(U, V, [
        ( 0.00,  0.78),
        ( 0.66, -0.64),
        ( 0.00, -0.28),
        (-0.66, -0.64),
    ])
    self_arrow = paint_outlined(new_canvas(), dart, directional_shade(SILVER_HI, SILVER_MID, SILVER_SH),
                                outline=0.16, hi_strength=0.45)
    return heading, self_arrow


# ---------------------------------------------------------------------------
# 5. TACTICAL SIGNAL ICONS (12 unmistakable glyphs + dark circular medallion plate)
# ---------------------------------------------------------------------------

def make_signal_glyph(sd_fg):
    """Render a bold white-lit tintable signal glyph (no background box; paired with signal_plate)."""
    c = new_canvas()
    # Subtle dark bevel under-outline keeps high contrast even on bright plates
    c = composite(c, INK, mask_from_sd(sd_fg - 0.075) * 0.85)
    c = composite(c, directional_shade(WHITE, (0.95, 0.97, 1.00), (0.80, 0.86, 0.92), bias=0.12), mask_from_sd(sd_fg))
    return c


def build_signal_plate():
    # Sleek dark circular medallion backing for all tactical signals (replaces boxy fill rects)
    outer = sd_circle(U, V, 0.0, 0.0, 0.88)
    ring = sd_ring(U, V, 0.0, 0.0, 0.80, 0.06)
    c = new_canvas()
    c = composite(c, INK, mask_from_sd(outer - 0.07) * 0.94)
    c = composite(c, (0.04, 0.09, 0.15), mask_from_sd(outer) * 0.92)
    c = composite(c, (0.34, 0.46, 0.58), mask_from_sd(ring) * 0.85)
    return c


def build_signal_ring():
    # Crisp colored rim accent (tinted with signal color in TeamSignalClient.glyph)
    ring = sd_ring(U, V, 0.0, 0.0, 0.81, 0.065)
    c = new_canvas()
    c = composite(c, WHITE, mask_from_sd(ring))
    return c


def build_signals():
    # All symbols sit comfortably inside r <= 0.62 so they fit inside signal_plate's 0.74 inner circle!
    out = {}

    # 0 ATTACK: Crossed Twin Swords (bold strokes for 10px..36px legibility)
    b1 = sd_segment(U, V, -0.44, -0.44, 0.42, 0.42, r=0.084)
    g1 = sd_segment(U, V, 0.06, 0.37, 0.37, 0.06, r=0.066)
    b2 = sd_segment(U, V,  0.44, -0.44, -0.42, 0.42, r=0.084)
    g2 = sd_segment(U, V, -0.06, 0.37, -0.37, 0.06, r=0.066)
    t1 = sd_polygon(U, V, [(-0.56, -0.56), (-0.28, -0.48), (-0.48, -0.28)])
    t2 = sd_polygon(U, V, [( 0.56, -0.56), ( 0.48, -0.28), ( 0.28, -0.48)])
    out["signal_attack"] = make_signal_glyph(sd_union(b1, g1, b2, g2, t1, t2))

    # 1 RETREAT: Curved U-Turn Back Arrow
    arc = sd_arc(U, V, 0.10, 0.05, 0.33, -np.pi * 0.5, np.pi * 0.5, 0.098)
    top_bar = sd_segment(U, V, -0.22, -0.28, 0.10, -0.28, r=0.098)
    bot_bar = sd_segment(U, V, -0.36,  0.38, 0.10,  0.38, r=0.098)
    head = sd_polygon(U, V, [(-0.58, -0.28), (-0.16, -0.58), (-0.16, 0.02)])
    out["signal_retreat"] = make_signal_glyph(sd_union(arc, top_bar, bot_bar, head))

    # 2 GATHER: 4 Bold Inward-Pointing Triangles converging on center
    dot = sd_circle(U, V, 0.0, 0.0, 0.12)
    arrows = [dot]
    for k in range(4):
        au, av = rot(U, V, k * np.pi / 2.0)
        arrows.append(sd_polygon(au, av, [(0.18, 0.0), (0.56, -0.24), (0.56, 0.24)]))
    out["signal_gather"] = make_signal_glyph(sd_union(*arrows))

    # 3 HELP: Bold Rounded Lifeline Cross (+)
    bar_v = sd_box(U, V, 0.0, 0.0, 0.165, 0.52, r=0.05)
    bar_h = sd_box(U, V, 0.0, 0.0, 0.52, 0.165, r=0.05)
    out["signal_help"] = make_signal_glyph(sd_union(bar_v, bar_h))

    # 4 MISSING: Bold Sculpted Question Mark (?)
    q_arc = sd_arc(U, V, 0.0, -0.24, 0.25, -np.pi * 0.92, np.pi * 0.28, 0.102)
    q_neck = sd_segment(U, V, 0.21, -0.07, 0.0, 0.08, r=0.098)
    q_stem = sd_segment(U, V, 0.0, 0.08, 0.0, 0.22, r=0.098)
    q_dot = sd_circle(U, V, 0.0, 0.47, 0.115)
    out["signal_missing"] = make_signal_glyph(sd_union(q_arc, q_neck, q_stem, q_dot))

    # 5 DANGER: Bold Warning Triangle with Crisp Cutout (!)
    tri = sd_polygon(U, V, [(0.0, -0.56), (0.58, 0.48), (-0.58, 0.48)]) - 0.05
    ex_bar = sd_segment(U, V, 0.0, -0.22, 0.0, 0.09, r=0.078)
    ex_dot = sd_circle(U, V, 0.0, 0.30, 0.080)
    out["signal_danger"] = make_signal_glyph(sd_sub(tri, sd_union(ex_bar, ex_dot)))

    # 6 OBJECTIVE: Bold Bullseye Target Reticle (ring + 4 cardinal ticks + center bullseye)
    ring = sd_ring(U, V, 0.0, 0.0, 0.39, 0.088)
    center = sd_circle(U, V, 0.0, 0.0, 0.155)
    ticks = [
        sd_segment(U, V,  0.00, -0.59,  0.00, -0.34, r=0.074),
        sd_segment(U, V,  0.00,  0.34,  0.00,  0.59, r=0.074),
        sd_segment(U, V, -0.59,  0.00, -0.34,  0.00, r=0.074),
        sd_segment(U, V,  0.34,  0.00,  0.59,  0.00, r=0.074),
    ]
    out["signal_objective"] = make_signal_glyph(sd_union(ring, center, *ticks))

    # 7 MOVING: Bold Double Forward Chevron (»)
    c1 = sd_union(
        sd_segment(U, V, -0.44, -0.38, -0.06, 0.0, r=0.102),
        sd_segment(U, V, -0.06,  0.00, -0.44, 0.38, r=0.102),
    )
    c2 = sd_union(
        sd_segment(U, V,  0.04, -0.38,  0.42, 0.0, r=0.102),
        sd_segment(U, V,  0.42,  0.00,  0.04, 0.38, r=0.102),
    )
    out["signal_moving"] = make_signal_glyph(sd_union(c1, c2))

    # 8 DEFEND: Solid Bold Kite Shield with sculpted ridge (immediately reads as Defense Shield!)
    shield = sd_polygon(U, V, [
        ( 0.00, -0.56),
        ( 0.49, -0.38),
        ( 0.44,  0.14),
        ( 0.00,  0.57),
        (-0.44,  0.14),
        (-0.49, -0.38),
    ])
    c_def = new_canvas()
    c_def = composite(c_def, INK, mask_from_sd(shield - 0.075) * 0.85)
    left_s = directional_shade(WHITE, (0.97, 0.99, 1.00), (0.86, 0.91, 0.96), bias=0.15)
    right_s = directional_shade((0.86, 0.91, 0.96), (0.76, 0.82, 0.88), (0.64, 0.72, 0.80), bias=-0.05)
    split = smoothstep(-0.02, 0.02, U)[..., None]
    c_def = composite(c_def, left_s * (1.0 - split) + right_s * split, mask_from_sd(shield))
    out["signal_defend"] = c_def

    # 9 VISION: Open Almond Eye
    eye = sd_intersect(sd_circle(U, V, 0.0, 0.46, 0.72), sd_circle(U, V, 0.0, -0.46, 0.72))
    iris_hole = sd_circle(U, V, 0.0, 0.0, 0.22)
    pupil = sd_circle(U, V, 0.0, 0.0, 0.10)
    out["signal_vision"] = make_signal_glyph(sd_union(sd_sub(eye, iris_hole), pupil))

    # 10 SUSPECTED_WARD: Eye with Bold Diagonal Alert Slash (distinct from both Vision and Missing!)
    slash_cut = sd_segment(U, V, -0.56, -0.50, 0.56, 0.50, r=0.16)
    slash_bar = sd_segment(U, V, -0.54, -0.48, 0.54, 0.48, r=0.095)
    eye_slashed = sd_union(sd_sub(sd_sub(eye, iris_hole), slash_cut), slash_bar)
    out["signal_suspected_ward"] = make_signal_glyph(eye_slashed)

    # 11 RECALL: Bold Circular Return Portal Arrow
    ret_arc = sd_arc(U, V, 0.0, 0.03, 0.38, -np.pi * 0.25, np.pi * 1.25, 0.105)
    ret_head = sd_polygon(U, V, [(0.02, -0.58), (-0.46, -0.32), (-0.04, -0.06)])
    ret_core = sd_circle(U, V, 0.0, 0.03, 0.13)
    out["signal_recall"] = make_signal_glyph(sd_union(ret_arc, ret_head, ret_core))

    return out


# ---------------------------------------------------------------------------
# 6. CLOUDFORGE & SKYCITY REALM EVENT MARKERS
# ---------------------------------------------------------------------------

def build_event_icons():
    out = {}

    # Cloudforge closed gate: locked gold archway with vertical bars
    arch_outer = sd_union(sd_circle(U, V, 0.0, -0.16, 0.56), sd_box(U, V, 0.0, 0.24, 0.56, 0.42, r=0.05))
    arch_hole = sd_union(sd_circle(U, V, 0.0, -0.16, 0.30), sd_box(U, V, 0.0, 0.26, 0.30, 0.40))
    bars = sd_union(
        sd_box(U, V, 0.0, 0.12, 0.08, 0.52),
        sd_box(U, V, 0.0, 0.10, 0.38, 0.08),
    )
    gate_closed = sd_union(sd_sub(arch_outer, arch_hole), sd_intersect(arch_outer, bars))
    out["event_gate_closed"] = paint_outlined(
        new_canvas(), gate_closed, directional_shade(GOLD_HI, GOLD_MID, GOLD_SH), outline=0.145)

    # Cloudforge open gate: open jade archway
    gate_open = sd_sub(arch_outer, arch_hole)
    out["event_gate_open"] = paint_outlined(
        new_canvas(), gate_open, directional_shade(JADE_HI, JADE_MID, JADE_SH), outline=0.145)

    # Cloudforge supply drop: gold hex supply chest with crisp center clasp
    chest = sd_box(U, V, 0.0, 0.04, 0.62, 0.50, r=0.10)
    c_sup = paint_outlined(new_canvas(), chest, directional_shade(GOLD_HI, GOLD_MID, GOLD_SH), outline=0.145)
    c_sup = composite(c_sup, INK, mask_from_sd(sd_box(U, V, 0.0, -0.06, 0.60, 0.05)) * 0.85)
    c_sup = composite(c_sup, INK, mask_from_sd(sd_box(U, V, 0.0, -0.04, 0.16, 0.18, r=0.04)) * 0.92)
    c_sup = composite(c_sup, WHITE, mask_from_sd(sd_box(U, V, 0.0, -0.04, 0.08, 0.10, r=0.02)))
    out["event_supply"] = c_sup

    # Cloudforge patrol lamp: luminous jade lantern diamond with glowing orb
    lantern = sd_polygon(U, V, [(0.0, -0.76), (0.56, -0.10), (0.40, 0.56), (0.0, 0.74), (-0.40, 0.56), (-0.56, -0.10)])
    c_lamp = paint_outlined(new_canvas(), lantern, directional_shade(JADE_HI, JADE_MID, JADE_SH), outline=0.145)
    c_lamp = composite(c_lamp, WHITE, mask_from_sd(sd_circle(U, V, 0.0, 0.02, 0.22)) * 0.92)
    out["event_lamp"] = c_lamp

    # Skycity / Realm markers (winged platform, ascension entry, danger pulse, blocked X)
    plat = sd_polygon(U, V, [(0.0, -0.64), (0.74, 0.0), (0.0, 0.64), (-0.74, 0.0)])
    c_plat = paint_outlined(new_canvas(), plat, directional_shade(GOLD_HI, GOLD_MID, GOLD_SH), outline=0.145)
    c_plat = composite(c_plat, WHITE, mask_from_sd(sd_polygon(U, V, [(0.0, -0.32), (0.36, 0.0), (0.0, 0.32), (-0.36, 0.0)])) * 0.65)
    out["event_sky_platform"] = c_plat

    # Skycity ascension entry: crisp upward double-chevron + grounded portal bar (clearly "Ascend / Entry")
    up1 = sd_union(
        sd_segment(U, V, -0.48,  0.02, 0.0, -0.50, r=0.13),
        sd_segment(U, V,  0.00, -0.50, 0.48, 0.02, r=0.13),
    )
    up2 = sd_union(
        sd_segment(U, V, -0.44,  0.44, 0.0, -0.04, r=0.125),
        sd_segment(U, V,  0.00, -0.04, 0.44, 0.44, r=0.125),
    )
    pad = sd_box(U, V, 0.0, 0.64, 0.44, 0.08, r=0.04)
    c_ent = paint_outlined(new_canvas(), sd_union(up1, up2, pad), directional_shade(WARD_HI, WARD_MID, WARD_SH), outline=0.14)
    out["event_sky_entry"] = c_ent

    c_dan = paint_outlined(new_canvas(), plat, directional_shade(DANGER_HI, DANGER_MID, DANGER_SH), outline=0.145)
    c_dan = composite(c_dan, INK, mask_from_sd(sd_union(
        sd_segment(U, V, 0.0, -0.28, 0.0, 0.08, r=0.075),
        sd_circle(U, V, 0.0, 0.28, 0.085),
    )))
    out["event_sky_danger"] = c_dan

    blk = sd_union(sd_segment(U, V, -0.50, -0.50, 0.50, 0.50, r=0.16),
                   sd_segment(U, V,  0.50, -0.50, -0.50, 0.50, r=0.16))
    out["event_sky_blocked"] = paint_outlined(new_canvas(), blk, directional_shade(DANGER_HI, DANGER_MID, DANGER_SH), outline=0.145)

    return out


# ---------------------------------------------------------------------------
# Preview / Multi-Scale Verification Sheet
# ---------------------------------------------------------------------------

def tint_img(img: Image.Image, rgb: tuple[int, int, int]) -> Image.Image:
    arr = np.asarray(img, dtype=np.float32)
    out = arr.copy()
    out[..., 0] *= rgb[0] / 255.0
    out[..., 1] *= rgb[1] / 255.0
    out[..., 2] *= rgb[2] / 255.0
    return Image.fromarray(np.clip(np.round(out), 0, 255).astype(np.uint8), mode="RGBA")


def blit_nearest(dst: Image.Image, sprite: Image.Image, cx: int, cy: int, size: int):
    sm = sprite.resize((size, size), Image.Resampling.NEAREST)
    dst.alpha_composite(sm, (cx - size // 2, cy - size // 2))


def render_preview(preview_path: Path):
    canvas = Image.new("RGBA", (1420, 960), (11, 20, 30, 255))
    d = ImageDraw.Draw(canvas)

    blue = (98, 199, 255)
    red = (255, 112, 104)
    cb_orange = (255, 153, 46)
    gold = (255, 220, 124)

    def load(name):
        return Image.open(OUT / f"{name}.png").convert("RGBA")

    # Section 1: Team Structures & Minions (64px raw, blue tinted, red tinted, GL_NEAREST 1x/2x/3x)
    d.text((16, 10), "1. Team Structures & Minions (64px raw | Blue | Red | Colorblind Orange | GL_NEAREST 12/24/36px)", fill=(242, 220, 165, 255))
    team_items = [
        ("tower", "tower_accent", 12),
        ("crystal", "crystal_accent", 14),
        ("fountain", "fountain_accent", 11),
        ("melee_minion", "melee_minion_accent", 9),
        ("ranged_minion", "ranged_minion_accent", 9),
        ("magic_minion", "magic_minion_accent", 9),
        ("siege_minion", "siege_minion_accent", 11),
    ]
    for i, (base_n, acc_n, gui_sz) in enumerate(team_items):
        x0 = 20 + i * 195
        y0 = 36
        base = load(base_n)
        acc = load(acc_n)
        # Checker tile
        for cy in range(0, 64, 8):
            for cx in range(0, 64, 8):
                c = (32, 46, 60, 255) if ((cx // 8 + cy // 8) % 2 == 0) else (22, 33, 45, 255)
                d.rectangle((x0 + cx, y0 + cy, x0 + cx + 7, y0 + cy + 7), fill=c)
        # Blue composite at 64x64
        blue_comp = tint_img(base, blue)
        blue_comp.alpha_composite(acc)
        canvas.alpha_composite(blue_comp, (x0, y0))
        # Red composite at 64x64
        red_comp = tint_img(base, red)
        red_comp.alpha_composite(acc)
        canvas.alpha_composite(red_comp, (x0 + 70, y0))
        # Standalone untinted (HealthPlate check) for tower/crystal, or CB-orange
        third = base.copy() if base_n in ("tower", "crystal") else tint_img(base, cb_orange)
        if base_n not in ("tower", "crystal"):
            third.alpha_composite(acc)
        d.rectangle((x0 + 140, y0, x0 + 184, y0 + 44), fill=(12, 26, 43, 255), outline=(181, 157, 120, 255))
        blit_nearest(canvas, third, x0 + 162, y0 + 22, 36)
        d.text((x0, y0 + 68), f"{base_n} ({gui_sz}px)", fill=(220, 236, 245, 255))
        # GL_NEAREST multi-scale row (guiScale 1, 2, 3) on bright pink/stone patch
        d.rectangle((x0, y0 + 86, x0 + 178, y0 + 136), fill=(210, 152, 168, 255))
        blit_nearest(canvas, blue_comp, x0 + 16, y0 + 111, gui_sz)
        blit_nearest(canvas, blue_comp, x0 + 50, y0 + 111, gui_sz * 2)
        blit_nearest(canvas, red_comp, x0 + 104, y0 + 111, gui_sz * 3)

    # Section 2: Neutral Facilities, Compact Waves, Heading Arrows & Events
    d.text((16, 186), "2. Neutral Icons (camp, boss, crab, ward, respawn) | Compact Waves | Arrows | Cloudforge & Sky Events", fill=(242, 220, 165, 255))
    singles = [
        ("camp", None, 10), ("boss", None, 12), ("crab", None, 9), ("ward", None, 10), ("respawn", None, 9),
        ("wave_melee", blue, 6), ("wave_ranged", red, 6), ("wave_magic", blue, 6), ("wave_siege", red, 8),
        ("heading", gold, 10), ("self_arrow", gold, 10),
        ("event_gate_closed", None, 10), ("event_gate_open", None, 10),
        ("event_supply", None, 10), ("event_lamp", None, 10),
        ("event_sky_platform", None, 10), ("event_sky_entry", None, 10),
        ("event_sky_danger", None, 10), ("event_sky_blocked", None, 10),
    ]
    for idx, (nm, tint, gui_sz) in enumerate(singles):
        x0 = 18 + idx * 73
        y0 = 210
        im = load(nm)
        if tint is not None:
            im = tint_img(im, tint)
        d.rectangle((x0, y0, x0 + 64, y0 + 64), fill=(24, 38, 52, 255))
        canvas.alpha_composite(im, (x0, y0))
        # Simulated 3x GUI scale on cherry pink patch
        d.rectangle((x0, y0 + 70, x0 + 64, y0 + 112), fill=(195, 148, 160, 255))
        blit_nearest(canvas, im, x0 + 16, y0 + 91, gui_sz * 2)
        blit_nearest(canvas, im, x0 + 46, y0 + 91, gui_sz * 3)
        short = nm.replace("event_", "").replace("wave_", "w_").replace("sky_", "s_")
        d.text((x0, y0 + 116), short[:10], fill=(210, 228, 236, 255))

    # Section 3: All 12 Tactical Signal Icons
    d.text((16, 354), "3. All 12 Tactical Signal Icons (plate + tinted glyph, 64px + GL_NEAREST 10px/24px/36px)", fill=(242, 220, 165, 255))
    plate = load("signal_plate")
    sring = load("signal_ring")
    sig_specs = [
        ("signal_attack", (255, 143, 100), "attack"),
        ("signal_retreat", (255, 100, 111), "retreat"),
        ("signal_gather", (117, 232, 221), "gather"),
        ("signal_help", (255, 212, 107), "help"),
        ("signal_missing", (199, 160, 255), "missing"),
        ("signal_danger", (255, 182, 91), "danger"),
        ("signal_objective", (128, 207, 255), "objective"),
        ("signal_moving", (117, 227, 168), "moving"),
        ("signal_defend", (147, 166, 255), "defend"),
        ("signal_vision", (117, 205, 243), "vision"),
        ("signal_suspected_ward", (255, 193, 139), "ward?"),
        ("signal_recall", (201, 174, 255), "recall"),
    ]
    for i, (nm, col, lbl) in enumerate(sig_specs):
        x0 = 20 + i * 115
        y0 = 378
        comp = plate.copy()
        comp.alpha_composite(tint_img(sring, col))
        comp.alpha_composite(tint_img(load(nm), col))
        canvas.alpha_composite(comp, (x0, y0))
        d.text((x0 + 4, y0 + 68), lbl, fill=col + (255,))
        # 2x & 3x simulated sizes
        d.rectangle((x0, y0 + 84, x0 + 96, y0 + 130), fill=(48, 72, 68, 255))
        blit_nearest(canvas, comp, x0 + 20, y0 + 107, 24)
        blit_nearest(canvas, comp, x0 + 66, y0 + 107, 36)

    # Section 4: Realistic Mock In-Game Minimap on Cherry Frontline & Cloudforge (guiScale=3 = 432px wide)
    d.text((16, 530), "4. Simulated In-Game Minimap Composition at guiScale=3 (Left: Cherry Rift Frontline | Right: Cloudforge)", fill=(242, 220, 165, 255))
    bg1_path = ROOT / "src/main/resources/assets/myriad/textures/gui/minimap/maps/cherry_rift_frontline_3v3_cove.png"
    bg2_path = ROOT / "src/main/resources/assets/myriad/textures/gui/minimap/maps/cloudforge_3v3_v1.png"

    def comp_team(base_n, acc_n, col):
        im = tint_img(load(base_n), col)
        im.alpha_composite(load(acc_n))
        return im

    if bg1_path.exists():
        bg1 = Image.open(bg1_path).convert("RGBA").resize((480, 366), Image.Resampling.LANCZOS)
        ox, oy = 20, 560
        d.rectangle((ox - 4, oy - 4, ox + 484, oy + 370), fill=(13, 29, 43, 255), outline=(228, 197, 106, 255))
        canvas.alpha_composite(bg1, (ox, oy))
        # Place realistic markers (guiScale=3 -> sizes * 3)
        bt, rt = comp_team("tower", "tower_accent", blue), comp_team("tower", "tower_accent", red)
        bc, rc = comp_team("crystal", "crystal_accent", blue), comp_team("crystal", "crystal_accent", red)
        bf, rf = comp_team("fountain", "fountain_accent", blue), comp_team("fountain", "fountain_accent", red)
        blit_nearest(canvas, bf, ox + 44, oy + 278, 33)
        blit_nearest(canvas, bc, ox + 80, oy + 258, 42)
        blit_nearest(canvas, bt, ox + 132, oy + 250, 36)
        blit_nearest(canvas, bt, ox + 188, oy + 215, 36)
        blit_nearest(canvas, rf, ox + 436, oy + 88, 33)
        blit_nearest(canvas, rc, ox + 400, oy + 108, 42)
        blit_nearest(canvas, rt, ox + 346, oy + 118, 36)
        blit_nearest(canvas, rt, ox + 292, oy + 150, 36)
        camp_im, boss_im, crab_im, ward_im = load("camp"), load("boss"), load("crab"), load("ward")
        for cx, cy in [(135, 118), (190, 92), (168, 308), (312, 62), (350, 244), (294, 272)]:
            blit_nearest(canvas, camp_im, ox + cx, oy + cy, 30)
        blit_nearest(canvas, boss_im, ox + 286, oy + 240, 36)
        blit_nearest(canvas, crab_im, ox + 308, oy + 230, 27)
        blit_nearest(canvas, ward_im, ox + 224, oy + 132, 30)
        # Minions in mid lane
        for nm, col, px, py, sz in [
            ("melee_minion", blue, 222, 184, 27), ("ranged_minion", blue, 206, 198, 27),
            ("magic_minion", red, 256, 168, 27), ("siege_minion", red, 274, 156, 33),
        ]:
            blit_nearest(canvas, comp_team(nm, nm + "_accent", col), ox + px, oy + py, sz)
        # Attack signal ping
        sig = plate.copy()
        sig.alpha_composite(tint_img(sring, (255, 143, 100)))
        sig.alpha_composite(tint_img(load("signal_attack"), (255, 143, 100)))
        blit_nearest(canvas, sig, ox + 240, oy + 182, 38)

    if bg2_path.exists():
        bg2 = Image.open(bg2_path).convert("RGBA").resize((680, 302), Image.Resampling.LANCZOS)
        ox, oy = 540, 592
        d.rectangle((ox - 4, oy - 4, ox + 684, oy + 306), fill=(13, 29, 43, 255), outline=(228, 197, 106, 255))
        canvas.alpha_composite(bg2, (ox, oy))
        bt, rt = comp_team("tower", "tower_accent", blue), comp_team("tower", "tower_accent", red)
        bc, rc = comp_team("crystal", "crystal_accent", blue), comp_team("crystal", "crystal_accent", red)
        blit_nearest(canvas, bc, ox + 92, oy + 151, 42)
        blit_nearest(canvas, bt, ox + 178, oy + 151, 36)
        blit_nearest(canvas, rc, ox + 588, oy + 151, 42)
        blit_nearest(canvas, rt, ox + 502, oy + 151, 36)
        blit_nearest(canvas, load("event_gate_closed"), ox + 265, oy + 86, 30)
        blit_nearest(canvas, load("event_gate_open"), ox + 415, oy + 86, 30)
        blit_nearest(canvas, load("event_supply"), ox + 340, oy + 52, 32)
        blit_nearest(canvas, load("event_lamp"), ox + 340, oy + 248, 32)
        blit_nearest(canvas, load("event_sky_platform"), ox + 340, oy + 151, 32)
        blit_nearest(canvas, load("event_sky_entry"), ox + 248, oy + 210, 30)
        blit_nearest(canvas, load("event_sky_danger"), ox + 432, oy + 210, 30)

    preview_path.parent.mkdir(parents=True, exist_ok=True)
    canvas.save(preview_path, optimize=True)


def generate_all():
    # Team structures & minions (base + untinted specular/architectural accent)
    pairs = {
        "tower": build_tower(),
        "crystal": build_crystal(),
        "fountain": build_fountain(),
        "melee_minion": build_melee_minion(),
        "ranged_minion": build_ranged_minion(),
        "magic_minion": build_magic_minion(),
        "siege_minion": build_siege_minion(),
    }
    for name, (base_c, acc_c) in pairs.items():
        save_sprite(name, base_c)
        save_sprite(f"{name}_accent", acc_c)

    # Neutral & status standalone icons
    for name, canvas in {
        "camp": build_camp(),
        "boss": build_boss(),
        "crab": build_crab(),
        "ward": build_ward(),
        "respawn": build_respawn(),
    }.items():
        save_sprite(name, canvas)

    # Compact wave pips & directional arrows
    for name, canvas in build_wave_pips().items():
        save_sprite(name, canvas)
    heading, self_arrow = build_heading_arrows()
    save_sprite("heading", heading)
    save_sprite("self_arrow", self_arrow)

    # Tactical signal medallion + 12 symbols
    save_sprite("signal_plate", build_signal_plate())
    save_sprite("signal_ring", build_signal_ring())
    for name, canvas in build_signals().items():
        save_sprite(name, canvas)

    # Cloudforge & Skycity event markers
    for name, canvas in build_event_icons().items():
        save_sprite(name, canvas)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--preview", type=Path, help="Optional contact sheet output path")
    args = parser.parse_args()
    generate_all()
    if args.preview:
        render_preview(args.preview)


if __name__ == "__main__":
    main()
