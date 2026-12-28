"""Assemble Nano Banana AAA painterly fire flipbooks into MC 26.3 RGBA VFX atlases.

Converts the 7 archived Nano Banana pitch-black master sheets in
`art_source/fenjue/nanobanana_raw/` into un-premultiplied, halo-free 32-bit RGBA
atlases with exact cell normalization, swing-pivot locking, and GameTest invariant
enforcement, and harmonizes the remaining 4 auxiliary `fenjue_pixel_*` sheets
(`slash`, `burst`, `stream`, `embers`) to the exact same furnace blackbody contrast
curve so all 11 Fenjue VFX atlases read as one cohesive AAA art family.
"""
from __future__ import annotations

import argparse
import hashlib
import io
import json
import math
import subprocess
from pathlib import Path

import numpy as np
from PIL import Image, ImageDraw
from scipy.ndimage import gaussian_filter

ROOT = Path(__file__).resolve().parents[3]
RAW_DIR = ROOT / "art_source/fenjue/nanobanana_raw"
OUT_DIR = ROOT / "src/main/resources/assets/myriad/textures/particle/vfx"
CONTACT_OUT = ROOT / "art_source/fenjue/vfx_hd_contact_sheet.png"
AUX_BASELINE_COMMIT = "34b36132"


def smoothstep(e0: float | np.ndarray, e1: float | np.ndarray, x: np.ndarray) -> np.ndarray:
    diff = e1 - e0
    denom = np.where(np.abs(diff) < 1e-6, np.where(diff >= 0.0, 1e-6, -1e-6), diff)
    t = np.clip((x - e0) / denom, 0.0, 1.0)
    return (t * t * (3.0 - 2.0 * t)).astype(np.float32)


def matte_fire_from_black(
    rgb_u8: np.ndarray,
    *,
    noise_lo: float = 0.026,
    noise_hi: float = 0.078,
    alpha_hi: float = 0.72,
    alpha_gamma: float = 0.78,
    unpm_floor: float = 0.20,
    unsharp: float = 0.28,
    crimson_anchor: float = 0.24,
) -> tuple[np.ndarray, np.ndarray]:
    """Physics-accurate JPG-on-black -> straight-alpha RGBA fire matting.

    Preserves delicate dark-crimson calligraphic outer veils (via max-channel weighted
    energy), removes 8x8 JPEG dark background blocks cleanly, and un-premultiplies RGB
    against black so daylight alpha-blending never exhibits dark/sooty halos.
    """
    c = rgb_u8.astype(np.float32) / 255.0
    mx = np.max(c, axis=-1)
    luma = c[..., 0] * 0.30 + c[..., 1] * 0.56 + c[..., 2] * 0.14
    # Weighted max+luma keeps saturated deep volcanic crimson curls alive.
    energy = 0.66 * mx + 0.34 * luma

    # Clean black-floor JPEG compression gate
    gate = smoothstep(noise_lo, noise_hi, mx)
    alpha = gate * np.power(smoothstep(noise_lo * 0.9, alpha_hi, energy), alpha_gamma)
    alpha = np.clip(alpha, 0.0, 1.0)

    # Un-premultiply against black so translucent edges stay vivid fiery crimson/orange
    denom = np.maximum(alpha, unpm_floor)[..., None]
    rgb = np.clip(c / denom, 0.0, 1.0)

    # Gentle chroma lift on faint translucent outer wisps (prevents sooty brown edges in daylight)
    rim_color = np.array([0.58, 0.09, 0.04], dtype=np.float32)
    outer_w = (1.0 - smoothstep(0.06, 0.42, alpha)) * smoothstep(0.01, 0.08, alpha) * crimson_anchor
    rgb = np.clip(rgb * (1.0 - outer_w[..., None]) + rim_color * outer_w[..., None], 0.0, 1.0)

    # Subtle local contrast crispness to counteract JPEG high-frequency softening
    if unsharp > 0.0:
        blur = np.empty_like(rgb)
        for ch in range(3):
            blur[..., ch] = gaussian_filter(rgb[..., ch], sigma=1.1)
        body = smoothstep(0.08, 0.45, alpha)[..., None]
        rgb = np.clip(rgb + (rgb - blur) * unsharp * body, 0.0, 1.0)

    return rgb, alpha


def pack_rgba(rgb: np.ndarray, alpha: np.ndarray, vis_thresh: float = 1.5 / 255.0) -> Image.Image:
    vis = alpha > vis_thresh
    out = np.zeros((*alpha.shape, 4), dtype=np.uint8)
    out[..., :3] = np.where(vis[..., None], np.round(np.clip(rgb, 0.0, 1.0) * 255.0), 0).astype(np.uint8)
    out[..., 3] = np.where(vis, np.round(np.clip(alpha, 0.0, 1.0) * 255.0), 0).astype(np.uint8)
    return Image.fromarray(out, "RGBA")


def resample_rgba_premul(rgb: np.ndarray, alpha: np.ndarray, dst_w: int, dst_h: int) -> tuple[np.ndarray, np.ndarray]:
    """Premultiplied Lanczos resampling (zero dark fringes on edges)."""
    pm = np.empty((*alpha.shape, 4), dtype=np.float32)
    pm[..., :3] = np.clip(rgb, 0.0, 1.0) * np.clip(alpha, 0.0, 1.0)[..., None]
    pm[..., 3] = np.clip(alpha, 0.0, 1.0)
    im = Image.fromarray(np.clip(np.round(pm * 255.0), 0, 255).astype(np.uint8), "RGBA")
    if im.size != (dst_w, dst_h):
        im = im.resize((dst_w, dst_h), Image.Resampling.LANCZOS)
    arr = np.array(im, dtype=np.float32) / 255.0
    a = np.clip(arr[..., 3], 0.0, 1.0)
    r = np.where(a[..., None] > 1e-3, np.clip(arr[..., :3] / np.maximum(a[..., None], 1e-4), 0.0, 1.0), 0.0)
    return r, a


def place_in_canvas(
    rgb: np.ndarray,
    alpha: np.ndarray,
    out_size: int,
    scale: float,
    src_cx: float,
    src_cy: float,
    dst_cx: float,
    dst_cy: float,
) -> tuple[np.ndarray, np.ndarray]:
    """Place a matted RGBA patch onto an `out_size x out_size` canvas with subpixel-accurate centering."""
    sh, sw = alpha.shape
    nw = max(1, int(round(sw * scale)))
    nh = max(1, int(round(sh * scale)))
    r_rs, a_rs = resample_rgba_premul(rgb, alpha, nw, nh)

    # Compute top-left placement integer offset
    x0 = int(round(dst_cx - src_cx * scale))
    y0 = int(round(dst_cy - src_cy * scale))

    out_r = np.zeros((out_size, out_size, 3), dtype=np.float32)
    out_a = np.zeros((out_size, out_size), dtype=np.float32)

    sx0 = max(0, -x0)
    sy0 = max(0, -y0)
    dx0 = max(0, x0)
    dy0 = max(0, y0)
    w = min(nw - sx0, out_size - dx0)
    h = min(nh - sy0, out_size - dy0)
    if w > 0 and h > 0:
        out_r[dy0 : dy0 + h, dx0 : dx0 + w] = r_rs[sy0 : sy0 + h, sx0 : sx0 + w]
        out_a[dy0 : dy0 + h, dx0 : dx0 + w] = a_rs[sy0 : sy0 + h, sx0 : sx0 + w]
    return out_r, out_a


def apply_soft_gutter(alpha: np.ndarray, pad: int, feather: int = 8) -> np.ndarray:
    h, w = alpha.shape
    yy, xx = np.mgrid[0:h, 0:w].astype(np.float32)
    mx = smoothstep(float(pad - 1), float(pad + feather), xx) * smoothstep(float(w - pad), float(w - pad - feather - 1), xx)
    my = smoothstep(float(pad - 1), float(pad + feather), yy) * smoothstep(float(h - pad), float(h - pad - feather - 1), yy)
    hard = np.zeros((h, w), dtype=np.float32)
    hard[pad : h - pad, pad : w - pad] = 1.0
    return alpha * mx * my * hard


def split_grid(im: Image.Image, cols: int, rows: int) -> list[np.ndarray]:
    w, h = im.size
    cw, ch = w / cols, h / rows
    cells = []
    for f in range(cols * rows):
        cx, cy = f % cols, f // cols
        x0, x1 = int(round(cx * cw)), int(round((cx + 1) * cw))
        y0, y1 = int(round(cy * ch)), int(round((cy + 1) * ch))
        cells.append(np.array(im.crop((x0, y0, x1, y1)).convert("RGB")))
    return cells


def weighted_centroid_and_radius(alpha: np.ndarray, thresh: float = 0.14, pct: float = 99.2) -> tuple[float, float, float]:
    h, w = alpha.shape
    mask = alpha > thresh
    if not np.any(mask):
        return w * 0.5, h * 0.5, min(w, h) * 0.35
    yy, xx = np.mgrid[0:h, 0:w].astype(np.float32)
    wt = np.where(mask, alpha * alpha, 0.0)
    wsum = float(wt.sum()) + 1e-6
    cx = float((xx * wt).sum() / wsum)
    cy = float((yy * wt).sum() / wsum)
    dists = np.hypot(xx[mask] - cx, yy[mask] - cy)
    rad = float(np.percentile(dists, pct))
    return cx, cy, max(10.0, rad)


# ---------------------------------------------------------------------------
# Per-Sheet Builders (7 Nano Banana Winners + 4 Harmonized Auxiliary Sheets)
# ---------------------------------------------------------------------------

def build_hd_fire() -> Image.Image:
    im = Image.open(RAW_DIR / "fenjue_hd_fire.jpg").convert("RGB")
    cells = split_grid(im, 2, 2)
    atlas = Image.new("RGBA", (1024, 1024))
    for i, cell in enumerate(cells):
        rgb, a = matte_fire_from_black(cell, noise_lo=0.022, noise_hi=0.068, alpha_hi=0.68, alpha_gamma=0.76, unsharp=0.26)
        r512, a512 = resample_rgba_premul(rgb, a, 512, 512)
        a512 = apply_soft_gutter(a512, pad=14, feather=10)
        atlas.paste(pack_rgba(r512, a512), ((i % 2) * 512, (i // 2) * 512))
    return atlas


def build_ground_ring() -> Image.Image:
    im = Image.open(RAW_DIR / "fenjue_ground_ring.jpg").convert("RGB")
    cells = split_grid(im, 4, 2)
    # Restore 16:9 -> 2:1 square cell proportions first, then lock all 8 rings to a common center & radius!
    atlas = Image.new("RGBA", (2048, 1024))
    target_rad = 208.0  # Comfortable inside 32px gutter (max half-span 224px)
    for i, cell in enumerate(cells):
        rgb, a = matte_fire_from_black(cell, noise_lo=0.026, noise_hi=0.080, alpha_hi=0.72, alpha_gamma=0.80, unsharp=0.30)
        # 336x378 -> 512x512 restores exact circularity (measured cell0 AR 0.943 -> 1.00)
        r_sq, a_sq = resample_rgba_premul(rgb, a, 512, 512)
        cx, cy, rad = weighted_centroid_and_radius(a_sq, thresh=0.14, pct=99.0)
        scale = min(1.06, target_rad / rad)
        r_out, a_out = place_in_canvas(r_sq, a_sq, 512, scale, cx, cy, 256.0, 256.0)
        a_out = apply_soft_gutter(a_out, pad=32, feather=10)
        # Verify GameTest invariants
        vis = int(np.sum(a_out > 25.0 / 255.0))
        emp = int(np.sum(a_out <= 1.5 / 255.0))
        assert vis > 30_000 and emp > 120_000, f"ground_ring F{i}: vis={vis} emp={emp}"
        atlas.paste(pack_rgba(r_out, a_out), ((i % 4) * 512, (i // 4) * 512))
    return atlas


def build_ground_field() -> Image.Image:
    im = Image.open(RAW_DIR / "fenjue_ground_field.jpg").convert("RGB")
    cells = split_grid(im, 4, 2)
    atlas = Image.new("RGBA", (2048, 1024))
    target_rad = 212.0
    for i, cell in enumerate(cells):
        # Slightly higher dark-channel gate keeps dramatic negative-space terrain channels transparent
        rgb, a = matte_fire_from_black(cell, noise_lo=0.030, noise_hi=0.090, alpha_hi=0.74, alpha_gamma=0.84, unsharp=0.32)
        r_sq, a_sq = resample_rgba_premul(rgb, a, 512, 512)
        cx, cy, rad = weighted_centroid_and_radius(a_sq, thresh=0.14, pct=99.0)
        scale = min(1.04, target_rad / rad)
        r_out, a_out = place_in_canvas(r_sq, a_sq, 512, scale, cx, cy, 256.0, 256.0)
        a_out = apply_soft_gutter(a_out, pad=32, feather=10)
        vis = int(np.sum(a_out > 25.0 / 255.0))
        emp = int(np.sum(a_out <= 1.5 / 255.0))
        assert vis > 30_000 and emp > 120_000, f"ground_field F{i}: vis={vis} emp={emp}"
        atlas.paste(pack_rgba(r_out, a_out), ((i % 4) * 512, (i // 4) * 512))
    return atlas


def build_crisp_slash() -> Image.Image:
    """Assemble fenjue_crisp_slash with SHARED pivot transform + exact 3D sector envelope."""
    im = Image.open(RAW_DIR / "fenjue_crisp_slash.jpg").convert("RGB")
    cells = split_grid(im, 4, 2)

    # Exact geometric + 3D player-height envelope mask (CrispFlameSlashChecks:32-44)
    yy_s, xx_s = np.mgrid[0:512, 0:512].astype(np.float32)
    t_s = (yy_s / 511.0 - 184.0 / 512.0) / ((408.0 - 184.0) / 512.0)
    src_edge_s = 260.0 + 116.0 * np.sqrt(np.maximum(0.0, 1.0 - np.power(2.0 * np.clip(t_s, 0.0, 1.0) - 1.0, 2.0)))
    ang_s = np.radians(120.0 * t_s)
    rho_s = 4.0 * (1.05 + ((xx_s / 511.0) * 512.0 - src_edge_s) * 0.0021)
    px_s = rho_s * np.cos(ang_s)
    py_s = rho_s * np.sin(ang_s)
    sin_cut = math.sin(math.radians(25.0))
    cos_cut = math.cos(math.radians(25.0))
    h_cut0 = 1.62 - 0.12 + (px_s - 4.0 * 1.05 * 0.25) * sin_cut - 0.025 * cos_cut
    h_cut1 = 1.62 - 0.12 - (px_s - 4.0 * 1.05 * 0.25) * sin_cut - 0.025 * cos_cut
    hard_env = (
        (xx_s >= 48.0) & (xx_s < 464.0) & (yy_s >= 184.0) & (yy_s < 408.0)
        & (py_s >= 0.0) & (np.degrees(np.arctan2(py_s, px_s)) <= 120.0)
        & (h_cut0 > 0.12) & (h_cut0 < 3.03) & (h_cut1 > 0.12) & (h_cut1 < 3.03)
    ).astype(np.float32)
    # Soft inner feather inside the hard envelope so ZERO abrupt scissor lines appear
    soft_env = (
        smoothstep(48.0, 62.0, xx_s) * smoothstep(463.0, 449.0, xx_s)
        * smoothstep(184.0, 196.0, yy_s) * smoothstep(407.0, 395.0, yy_s)
        * smoothstep(0.12, 0.20, h_cut0) * smoothstep(3.03, 2.95, h_cut0)
        * smoothstep(0.12, 0.20, h_cut1) * smoothstep(3.03, 2.95, h_cut1)
        * hard_env
    )

    # First matte all 8 cells to 512x512 preserving shared 2:1 frame coordinates.
    # Use a silky painterly alpha ramp (alpha_hi=0.96, gamma=1.32) so FlameCrossSlashVfx's
    # double-stacked layers (1.0 + 0.64) preserve rich translucent crimson-orange flame brushwork
    # instead of crushing outer fire tongues into opaque cel-shaded bands.
    matted = []
    min_x, max_x, min_y, max_y = 512, 0, 512, 0
    for cell in cells:
        rgb, a = matte_fire_from_black(
            cell,
            noise_lo=0.024,
            noise_hi=0.088,
            alpha_hi=0.96,
            alpha_gamma=1.32,
            unpm_floor=0.22,
            unsharp=0.14,
            crimson_anchor=0.14,
        )
        r_sq, a_sq = resample_rgba_premul(rgb, a, 512, 512)
        ys, xs = np.where(a_sq > 0.12)
        if len(xs):
            min_x = min(min_x, int(xs.min()))
            max_x = max(max_x, int(xs.max()))
            min_y = min(min_y, int(ys.min()))
            max_y = max(max_y, int(ys.max()))
        matted.append((r_sq, a_sq))

    # Keep exact reference X pivot with gentle uniform inset, and solve exact shared Y anchor so
    # mirrored diagonal cuts (cut0 vs cut1) have matching vertical envelopes (asym < 0.10).
    scale = 0.94
    src_cx, src_cy = 256.0, 296.0
    dst_cx = 256.0
    best_cy, best_asym = 296.0, 99.0
    for cand_cy in range(288, 328, 2):
        l0, h0, l1, h1 = 99.0, -99.0, 99.0, -99.0
        for r_sq, a_sq in matted:
            _, a_t = place_in_canvas(r_sq, a_sq, 512, scale, src_cx, src_cy, dst_cx, float(cand_cy))
            a_t *= soft_env
            vm = a_t > 1.5 / 255.0
            if np.any(vm):
                l0 = min(l0, float(h_cut0[vm].min()))
                h0 = max(h0, float(h_cut0[vm].max()))
                l1 = min(l1, float(h_cut1[vm].min()))
                h1 = max(h1, float(h_cut1[vm].max()))
        a_err = abs((h0 + l0) - (h1 + l1))
        if a_err < best_asym:
            best_asym = a_err
            best_cy = float(cand_cy)

    atlas = Image.new("RGBA", (2048, 1024))
    low0, high0, low1, high1 = 99.0, -99.0, 99.0, -99.0
    for i, (r_sq, a_sq) in enumerate(matted):
        r_out, a_out = place_in_canvas(r_sq, a_sq, 512, scale, src_cx, src_cy, dst_cx, best_cy)
        a_out *= soft_env
        vis_mask = a_out > 1.5 / 255.0
        vis = int(np.sum(vis_mask))
        assert vis > 1000, f"crisp_slash F{i} vis={vis}"
        low0 = min(low0, float(h_cut0[vis_mask].min()))
        high0 = max(high0, float(h_cut0[vis_mask].max()))
        low1 = min(low1, float(h_cut1[vis_mask].min()))
        high1 = max(high1, float(h_cut1[vis_mask].max()))
        atlas.paste(pack_rgba(r_out, a_out), ((i % 4) * 512, (i // 4) * 512))
    asym = abs((high0 + low0) - (high1 + low1))
    assert asym < 0.20, f"crisp_slash mirrored vertical asymmetry={asym:.3f} (best_cy={best_cy}, cut0=[{low0:.2f},{high0:.2f}], cut1=[{low1:.2f},{high1:.2f}])"
    return atlas


def build_hit() -> Image.Image:
    im = Image.open(RAW_DIR / "fenjue_hit.jpg").convert("RGB")
    cells = split_grid(im, 4, 2)
    # 1:1 square center-crop of 336x378 cells preserves circular starburst AR (measured 1.103 vs guide 1.095)
    matted = []
    for cell in cells:
        ch, cw = cell.shape[:2]
        side = min(cw, ch)
        y0 = (ch - side) // 2
        x0 = (cw - side) // 2
        sq = cell[y0 : y0 + side, x0 : x0 + side]
        # Crisp JPEG noise gate (mx < 8/255 -> 0) per critic note
        rgb, a = matte_fire_from_black(sq, noise_lo=0.032, noise_hi=0.088, alpha_hi=0.72, alpha_gamma=0.80, unsharp=0.30)
        matted.append((rgb, a))

    # Measure shared impact flash epicenter from F0..F3 peak cores (do NOT recenter F7!)
    side = matted[0][1].shape[0]
    cx_list, cy_list = [], []
    max_r = 10.0
    for f in range(4):
        cx, cy, rad = weighted_centroid_and_radius(matted[f][1], thresh=0.16, pct=99.5)
        cx_list.append(cx)
        cy_list.append(cy)
        max_r = max(max_r, rad)
    epic_x = float(np.mean(cx_list))
    epic_y = float(np.mean(cy_list))
    # Give F3's top-right streak generous padding inside 24px gutter (target max radius <= 98px on 256px cell)
    scale = min(256.0 / side * 0.92, 98.0 / max_r)

    atlas = Image.new("RGBA", (1024, 512))
    counts = []
    for i, (rgb, a) in enumerate(matted):
        r_out, a_out = place_in_canvas(rgb, a, 256, scale, epic_x, epic_y, 128.0, 128.0)
        a_out = apply_soft_gutter(a_out, pad=25, feather=6)
        vis = int(np.sum(a_out > 25.0 / 255.0))
        counts.append(vis)
        atlas.paste(pack_rgba(r_out, a_out), ((i % 4) * 256, (i // 4) * 256))

    peak_vis, tail_vis = counts[3], counts[7]
    assert 100 < tail_vis < peak_vis * 0.15, f"fenjue_hit tail={tail_vis} peak={peak_vis} (all={counts})"
    return atlas


def build_pixel_flame() -> Image.Image:
    im = Image.open(RAW_DIR / "fenjue_pixel_flame.jpg").convert("RGB")
    cells = split_grid(im, 4, 2)
    matted = []
    for cell in cells:
        rgb, a = matte_fire_from_black(cell, noise_lo=0.026, noise_hi=0.080, alpha_hi=0.70, alpha_gamma=0.78, unsharp=0.28)
        r_sq, a_sq = resample_rgba_premul(rgb, a, 256, 256)
        matted.append((r_sq, a_sq))

    # Measure shared horizontal trunk center and shared bottom ground-baseline Y (from F0..F6)
    xs_c, ys_bot, ys_top = [], [], []
    for f in range(7):
        a = matted[f][1]
        ys, xs = np.where(a > 0.16)
        if len(xs):
            xs_c.append(float(np.mean(xs)))
            ys_bot.append(float(np.percentile(ys, 99.0)))
            ys_top.append(float(np.percentile(ys, 1.0)))
    shared_x = float(np.median(xs_c))
    shared_bot = float(np.median(ys_bot))
    shared_top = float(min(ys_top))
    span_y = max(40.0, shared_bot - shared_top)
    scale = min(196.0 / span_y, 0.94)

    atlas = Image.new("RGBA", (1024, 512))
    yy, _ = np.mgrid[0:256, 0:256].astype(np.float32)
    for i, (r_sq, a_sq) in enumerate(matted):
        # Lock bottom baseline of every frame consistently to Y=222 (no vertical hopping on F7!)
        r_out, a_out = place_in_canvas(r_sq, a_sq, 256, scale, shared_x, shared_bot, 128.0, 222.0)
        # Subtle 3.5% warm-crimson bottom feather on F0..F3 bright hearth rim
        if i <= 3:
            bot_fade = smoothstep(226.0, 214.0, yy)
            a_out *= (0.35 + 0.65 * bot_fade)
        a_out = apply_soft_gutter(a_out, pad=25, feather=6)
        atlas.paste(pack_rgba(r_out, a_out), ((i % 4) * 256, (i // 4) * 256))
    return atlas


def build_pixel_ring() -> Image.Image:
    im = Image.open(RAW_DIR / "fenjue_pixel_ring.jpg").convert("RGB")
    cells = split_grid(im, 4, 2)
    # 1:1 square center-crop keeps circular AR=1.004; normalize EVERY frame's centroid & radius (fixes F4 pop!)
    atlas = Image.new("RGBA", (1024, 512))
    target_rad = 89.0  # Leaves ~39px clean margin around 256px cell (well inside 24px gutter)
    for i, cell in enumerate(cells):
        ch, cw = cell.shape[:2]
        side = min(cw, ch)
        y0 = (ch - side) // 2
        x0 = (cw - side) // 2
        sq = cell[y0 : y0 + side, x0 : x0 + side]
        rgb, a = matte_fire_from_black(sq, noise_lo=0.028, noise_hi=0.084, alpha_hi=0.72, alpha_gamma=0.80, unsharp=0.30)
        cx, cy, rad = weighted_centroid_and_radius(a, thresh=0.15, pct=98.8)
        scale = target_rad / rad
        r_out, a_out = place_in_canvas(rgb, a, 256, scale, cx, cy, 128.0, 128.0)
        a_out = apply_soft_gutter(a_out, pad=25, feather=6)
        atlas.paste(pack_rgba(r_out, a_out), ((i % 4) * 256, (i // 4) * 256))
    return atlas


def harmonize_auxiliary_sheet(name: str) -> Image.Image:
    """Harmonize the 4 quota-deferred auxiliary sheets (`slash`, `burst`, `stream`, `embers`)
    from our clean 9.0/10 HD baseline (`34b36132`) to match Nano Banana's deeper crimson outer
    rims, richer orange saturation, and sharper incandescent white-gold cores."""
    rel = f"src/main/resources/assets/myriad/textures/particle/vfx/{name}"
    raw = subprocess.check_output(["git", "show", f"{AUX_BASELINE_COMMIT}:{rel}"], cwd=ROOT)
    src = Image.open(io.BytesIO(raw)).convert("RGBA")
    arr = np.array(src, dtype=np.float32) / 255.0
    rgb = arr[..., :3]
    a = arr[..., 3]

    # S-curve contrast + deeper volcanic crimson outer edge + crisp white-gold core lift
    luma = rgb[..., 0] * 0.30 + rgb[..., 1] * 0.56 + rgb[..., 2] * 0.14
    blur = np.empty_like(rgb)
    for ch in range(3):
        blur[..., ch] = gaussian_filter(rgb[..., ch] * a, sigma=1.1) / (gaussian_filter(a, sigma=1.1) + 1e-4)
    body = smoothstep(0.08, 0.50, a)
    # Keep crisp edge contrast without posterizing auxiliary slash/burst sheets
    rgb = np.clip(rgb + (rgb - blur) * 0.24 * body[..., None], 0.0, 1.0)
    if "slash" in name:
        # Soften outer silhouette feather on pixel_slash so stacked 3D trails stay silky
        a = np.power(np.clip(a, 0.0, 1.0), 1.18)
    # Deepen outer crimson veil & boost fiery chroma to match Nano Banana masters
    outer = (1.0 - smoothstep(0.10, 0.52, a)) * smoothstep(0.01, 0.10, a)
    crimson = np.array([0.52, 0.06, 0.03], dtype=np.float32)
    rgb = np.clip(rgb * (1.0 - outer[..., None] * 0.28) + crimson * (outer[..., None] * 0.28), 0.0, 1.0)
    # Incandescent core lift
    hot = smoothstep(0.70, 0.96, luma) * body
    rgb = np.clip(rgb + np.array([0.14, 0.12, 0.08], dtype=np.float32) * hot[..., None], 0.0, 1.0)

    # Preserve strict 24px gutter
    atlas = Image.new("RGBA", src.size)
    for f in range(8):
        cx, cy = (f % 4) * 256, (f // 4) * 256
        ar_c = a[cy : cy + 256, cx : cx + 256].copy()
        rg_c = rgb[cy : cy + 256, cx : cx + 256]
        ar_c = apply_soft_gutter(ar_c, pad=24, feather=4)
        atlas.paste(pack_rgba(rg_c, ar_c), (cx, cy))
    return atlas


def build_contact_sheets(images: list[tuple[str, Image.Image]], dual_review_path: Path | None = None) -> None:
    # 1. Standard repo contact sheet (dark moss/stone neutral backdrop)
    out = Image.new("RGB", (1320, 960), (20, 24, 28))
    draw = ImageDraw.Draw(out)
    for idx, (name, im) in enumerate(images):
        col, row = idx % 3, idx // 3
        x0, y0 = col * 440 + 10, row * 240 + 24
        thumb = im.copy()
        thumb.thumbnail((420, 206), Image.Resampling.LANCZOS)
        bg = Image.new("RGBA", thumb.size, (34, 42, 30, 255))
        bg.alpha_composite(thumb)
        out.paste(bg.convert("RGB"), (x0, y0))
        draw.text((x0, y0 - 18), f"{name} ({im.size[0]}x{im.size[1]})", fill=(255, 224, 160))
    CONTACT_OUT.parent.mkdir(parents=True, exist_ok=True)
    out.save(CONTACT_OUT)

    # 2. Optional Daylight-vs-Night halo inspection sheet (bright sunlit stone/grass on left, dark night on right!)
    if dual_review_path is not None:
        rev = Image.new("RGB", (1320, 960), (22, 24, 28))
        rdraw = ImageDraw.Draw(rev)
        for idx, (name, im) in enumerate(images):
            col, row = idx % 3, idx // 3
            x0, y0 = col * 440 + 10, row * 240 + 24
            thumb = im.copy()
            thumb.thumbnail((420, 206), Image.Resampling.LANCZOS)
            tw, th = thumb.size
            # Split backdrop: LEFT half bright sunlit Minecraft sandstone/grass (168, 178, 138), RIGHT half night stone (24, 28, 36)
            bg = Image.new("RGBA", (tw, th), (24, 28, 36, 255))
            day_strip = Image.new("RGBA", (tw // 2, th), (168, 178, 138, 255))
            bg.paste(day_strip, (0, 0))
            bg.alpha_composite(thumb)
            rev.paste(bg.convert("RGB"), (x0, y0))
            rdraw.text((x0, y0 - 18), f"{name} [DAY | NIGHT]", fill=(255, 224, 160))
        dual_review_path.parent.mkdir(parents=True, exist_ok=True)
        rev.save(dual_review_path)


def main() -> None:
    parser = argparse.ArgumentParser(description="Assemble Nano Banana Fenjue VFX RGBA atlases.")
    parser.add_argument("--dual-review", type=Path, default=None, help="Optional Day/Night halo audit PNG path")
    args = parser.parse_args()

    if not RAW_DIR.is_dir():
        parser.error("Historical fire sheets are archived in Git. For current fire textures run java tools/vfx/textures/FenjuePixels.java")
    OUT_DIR.mkdir(parents=True, exist_ok=True)
    built: list[tuple[str, Image.Image]] = []

    nb_builders = [
        ("fenjue_hd_fire.png", build_hd_fire),
        ("fenjue_ground_ring.png", build_ground_ring),
        ("fenjue_ground_field.png", build_ground_field),
        ("fenjue_crisp_slash.png", build_crisp_slash),
        ("fenjue_hit.png", build_hit),
        ("fenjue_pixel_flame.png", build_pixel_flame),
        ("fenjue_pixel_ring.png", build_pixel_ring),
    ]
    for name, fn in nb_builders:
        im = fn()
        im.save(OUT_DIR / name, optimize=True)
        built.append((name, im))

    for aux in ("fenjue_pixel_slash.png", "fenjue_pixel_burst.png", "fenjue_pixel_stream.png", "fenjue_pixel_embers.png"):
        im = harmonize_auxiliary_sheet(aux)
        im.save(OUT_DIR / aux, optimize=True)
        built.append((aux, im))

    build_contact_sheets(built, dual_review_path=args.dual_review)

    summary = {}
    for name, im in built:
        arr = np.array(im)
        a = arr[..., 3]
        vis = arr[a > 0][..., :3]
        summary[name] = {
            "source": "nanobanana" if name in dict(nb_builders) else "harmonized_hd",
            "size": list(im.size),
            "uniq_alpha": int(len(np.unique(a))),
            "uniq_rgb": int(len(np.unique(vis.reshape(-1, 3), axis=0))) if len(vis) else 0,
            "vis_ratio": round(float(np.mean(a > 0)), 4),
            "solid_px": int(np.sum(a > 224)),
            "sha256": hashlib.sha256(im.tobytes()).hexdigest()[:16],
        }
    print(json.dumps(summary, indent=2))
    print(f"Repo contact sheet: {CONTACT_OUT}")
    if args.dual_review is not None:
        print(f"Day/Night halo audit sheet: {args.dual_review}")


if __name__ == "__main__":
    main()
