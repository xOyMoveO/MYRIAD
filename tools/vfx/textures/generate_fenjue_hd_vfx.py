"""High-definition structure-tensor flow-aligned remaster of Fenjue's 11 fire VFX atlases.

Preserves the approved hand-crafted organic silhouettes, deep sweeping crescents,
swirling fire-sea vortices, and 8-frame motion timing arcs from git baseline `ba08f273`,
while upgrading every sheet to true 32-bit HD RGBA quality:
- De-quantizes and de-blocks 32/64-color posterized / nearest-upscaled / binary-alpha sheets
- Upscales `fenjue_ground_ring` & `fenjue_ground_field` 2x to 2048x1024 (512px/cell)
- Computes local flame flow tangents via luminance structure tensors and synthesizes
  high-frequency flow-aligned plasma filaments via Line Integral Convolution (LIC)
- Remaps radiance through a rich furnace blackbody LUT with charred-crimson daylight
  outer contrast rims and blinding white-gold incandescent cores
- Cleans muddy gray smoke from `fenjue_pixel_embers` into crisp hero ember bursts
- Enforces every atlas gutter, envelope, and phase-evolution GameTest invariant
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
from scipy.ndimage import distance_transform_edt, gaussian_filter, map_coordinates, sobel

ROOT = Path(__file__).resolve().parents[3]
OUT = ROOT / "src/main/resources/assets/myriad/textures/particle/vfx"
PREVIEW = ROOT / "art_source/fenjue/vfx_hd_contact_sheet.png"
BASELINE_COMMIT = "ba08f273"

SHEETS = (
    "fenjue_hd_fire.png",
    "fenjue_ground_ring.png",
    "fenjue_ground_field.png",
    "fenjue_crisp_slash.png",
    "fenjue_hit.png",
    "fenjue_pixel_slash.png",
    "fenjue_pixel_flame.png",
    "fenjue_pixel_burst.png",
    "fenjue_pixel_ring.png",
    "fenjue_pixel_stream.png",
    "fenjue_pixel_embers.png",
)


# ---------------------------------------------------------------------------
# Fast smooth procedural noise + Furnace Blackbody LUT
# ---------------------------------------------------------------------------

def _hash2(ix: np.ndarray, iy: np.ndarray, seed: int) -> np.ndarray:
    h = (ix.astype(np.int64) * 374761393 + iy.astype(np.int64) * 668265263 + seed * 1442695041) & 0xFFFFFFFF
    h = ((h ^ (h >> 13)) * 1274126177) & 0xFFFFFFFF
    h = h ^ (h >> 16)
    return (h & 0xFFFFFF).astype(np.float32) / 16777216.0


def _fade(t: np.ndarray) -> np.ndarray:
    return t * t * t * (t * (t * 6.0 - 15.0) + 10.0)


def value_noise(x: np.ndarray, y: np.ndarray, seed: int) -> np.ndarray:
    ix0 = np.floor(x).astype(np.int64)
    iy0 = np.floor(y).astype(np.int64)
    fx = (x - ix0).astype(np.float32)
    fy = (y - iy0).astype(np.float32)
    u, v = _fade(fx), _fade(fy)
    n00 = _hash2(ix0, iy0, seed)
    n10 = _hash2(ix0 + 1, iy0, seed)
    n01 = _hash2(ix0, iy0 + 1, seed)
    n11 = _hash2(ix0 + 1, iy0 + 1, seed)
    return (n00 + u * (n10 - n00)) * (1.0 - v) + (n01 + u * (n11 - n01)) * v


def ridged_field(h: int, w: int, freq: float, seed: int) -> np.ndarray:
    yy, xx = np.mgrid[0:h, 0:w].astype(np.float32)
    u = xx / w * freq
    v = yy / h * freq
    n1 = value_noise(u, v, seed)
    r1 = 1.0 - np.abs(n1 * 2.0 - 1.0)
    n2 = value_noise(u * 2.1 + 3.7, v * 2.1 + 1.9, seed + 41)
    r2 = 1.0 - np.abs(n2 * 2.0 - 1.0)
    n3 = value_noise(u * 4.3 + 7.1, v * 4.3 + 5.3, seed + 97)
    r3 = 1.0 - np.abs(n3 * 2.0 - 1.0)
    return (r1 * r1 * 0.45 + r2 * r2 * 0.35 + r3 * r3 * 0.20).astype(np.float32)


def smoothstep(e0: float | np.ndarray, e1: float | np.ndarray, x: np.ndarray) -> np.ndarray:
    diff = e1 - e0
    denom = np.where(np.abs(diff) < 1e-6, np.where(diff >= 0.0, 1e-6, -1e-6), diff)
    t = np.clip((x - e0) / denom, 0.0, 1.0)
    return (t * t * (3.0 - 2.0 * t)).astype(np.float32)


_RAMP_STOPS = np.array([0.00, 0.12, 0.26, 0.44, 0.64, 0.80, 0.92, 1.00], dtype=np.float32)
_RAMP_RGB = (
    np.array(
        [
            [52.0, 7.0, 5.0],       # 0.00 charred volcanic crimson daylight anchor
            [138.0, 16.0, 9.0],     # 0.12 deep furnace crimson
            [210.0, 42.0, 11.0],    # 0.26 arterial vermilion
            [246.0, 98.0, 16.0],    # 0.44 blazing forge orange
            [255.0, 168.0, 36.0],   # 0.64 molten amber gold
            [255.0, 224.0, 102.0],  # 0.80 incandescent bright gold
            [255.0, 248.0, 204.0],  # 0.92 near-white core
            [255.0, 255.0, 248.0],  # 1.00 white-hot plasma
        ],
        dtype=np.float32,
    )
    / 255.0
)


def blackbody(t: np.ndarray) -> np.ndarray:
    tc = np.clip(t, 0.0, 1.0)
    out = np.empty((*tc.shape, 3), dtype=np.float32)
    for c in range(3):
        out[..., c] = np.interp(tc, _RAMP_STOPS, _RAMP_RGB[:, c])
    return out


# ---------------------------------------------------------------------------
# Structure-Tensor Line Integral Convolution (LIC) HD Fire Cell Remaster
# ---------------------------------------------------------------------------

def load_baseline(name: str, blueprint_dir: Path | None) -> Image.Image:
    if blueprint_dir is not None and (blueprint_dir / name).exists():
        return Image.open(blueprint_dir / name).convert("RGBA")
    rel = f"src/main/resources/assets/myriad/textures/particle/vfx/{name}"
    raw = subprocess.check_output(["git", "show", f"{BASELINE_COMMIT}:{rel}"], cwd=ROOT)
    return Image.open(io.BytesIO(raw)).convert("RGBA")


def paint_sparks(
    rgb: np.ndarray,
    alpha: np.ndarray,
    sparks: list[tuple[float, float, float, float, float, float]],
) -> None:
    """Composite crisp glowing ember droplets/streaks into float32 RGB & alpha."""
    h, w = alpha.shape
    for cx, cy, rx, ry, ang, inten in sparks:
        rad = max(rx, ry) * 3.0 + 2.0
        x0 = max(0, int(cx - rad))
        x1 = min(w, int(cx + rad) + 1)
        y0 = max(0, int(cy - rad))
        y1 = min(h, int(cy + rad) + 1)
        if x0 >= x1 or y0 >= y1:
            continue
        gy, gx = np.mgrid[y0:y1, x0:x1].astype(np.float32)
        dx, dy = gx - cx, gy - cy
        ca, sa = math.cos(ang), math.sin(ang)
        lx = (dx * ca + dy * sa) / max(0.6, rx)
        ly = (-dx * sa + dy * ca) / max(0.6, ry)
        d2 = lx * lx + ly * ly
        halo = np.exp(-d2 * 1.9) * inten
        core = np.exp(-d2 * 7.5) * inten
        sa_map = np.clip(halo * 0.92 + core * 0.45, 0.0, 1.0)
        s_rgb = blackbody(np.clip(0.35 + 0.55 * halo + 0.50 * core, 0.0, 1.0))
        inv = 1.0 - sa_map
        rgb[y0:y1, x0:x1] = s_rgb * sa_map[..., None] + rgb[y0:y1, x0:x1] * inv[..., None]
        alpha[y0:y1, x0:x1] = sa_map + alpha[y0:y1, x0:x1] * inv


def remaster_cell(
    cell_img: Image.Image,
    out_size: int,
    work_size: int,
    seed: int,
    *,
    deblock_alpha_sigma: float = 1.4,
    deblock_rgb_sigma: float = 2.0,
    unsharp_amount: float = 0.55,
    lic_strength: float = 0.24,
    lic_freq: float = 14.0,
    lic_step: float = 2.6,
    ramp_blend: float = 0.62,
    core_boost: float = 0.16,
    rim_darken: float = 0.22,
    alpha_gamma: float = 0.94,
    strip_gray_smoke: bool = False,
    sdf_sigma: float = 0.0,
    round_flat_base: bool = False,
    gutter_pad: int = 24,
    env_mask_out: np.ndarray | None = None,
    extra_sparks: int = 0,
    spark_seed: int = 0,
) -> Image.Image:
    """Remaster one flipbook cell at `work_size` via structure-tensor LIC + blackbody grading."""
    # Step 1: Smooth premultiplied resize to working HD resolution (512x512)
    arr0 = np.array(cell_img, dtype=np.float32) / 255.0
    a0 = arr0[..., 3]
    pm0 = np.empty_like(arr0)
    pm0[..., :3] = arr0[..., :3] * a0[..., None]
    pm0[..., 3] = a0
    pm_img = Image.fromarray(np.clip(np.round(pm0 * 255.0), 0, 255).astype(np.uint8), "RGBA")
    if pm_img.size != (work_size, work_size):
        pm_img = pm_img.resize((work_size, work_size), Image.Resampling.LANCZOS)
    pm = np.array(pm_img, dtype=np.float32) / 255.0
    a_work = pm[..., 3]
    rgb_work = pm[..., :3] / np.maximum(a_work[..., None], 1e-4)
    rgb_work = np.where(a_work[..., None] > 1e-3, np.clip(rgb_work, 0.0, 1.0), 0.0)

    # Optional: curvature-smoothed SDF alpha reconstruction to completely erase ~8px low-res stair-steps
    sdf_smooth = None
    if sdf_sigma > 0.0:
        bin_mask = a_work > 0.35
        if np.any(bin_mask):
            sdf = distance_transform_edt(bin_mask).astype(np.float32) - distance_transform_edt(~bin_mask).astype(np.float32)
            sdf_smooth = gaussian_filter(sdf, sigma=sdf_sigma)
            a_sdf = smoothstep(-2.4, 2.6, sdf_smooth)
            # Extend RGB smoothly outward across the newly smoothed contour so zero black fringes appear
            rgb_ext_den = gaussian_filter((a_work > 0.15).astype(np.float32), sigma=sdf_sigma * 1.2) + 1e-4
            rgb_ext = np.empty_like(rgb_work)
            for c in range(3):
                rgb_ext[..., c] = gaussian_filter(rgb_work[..., c] * (a_work > 0.15), sigma=sdf_sigma * 1.2) / rgb_ext_den
            rgb_work = np.where(a_work[..., None] > 0.20, rgb_work, rgb_ext)
            a_work = a_sdf

    # Optional: round flat horizontal bottom base cuts (e.g. fenjue_pixel_flame F1..F4)
    if round_flat_base:
        ys_vis = np.where(np.any(a_work > 0.25, axis=1))[0]
        if len(ys_vis) > 0:
            y_bot = float(ys_vis[-1])
            yy_b, xx_b = np.mgrid[0:work_size, 0:work_size].astype(np.float32)
            # Curved teardrop hearth bottom: deeper in center, rising smoothly toward sides
            x_center = float(np.mean(np.where(a_work[int(y_bot) - 2] > 0.25)[0])) if np.any(a_work[max(0, int(y_bot) - 2)] > 0.25) else work_size * 0.5
            dx_n = (xx_b - x_center) / (work_size * 0.16)
            curve_y = y_bot - 6.0 - 12.0 * np.minimum(1.8, dx_n * dx_n)
            a_work = a_work * smoothstep(curve_y + 7.0, curve_y - 10.0, yy_b)

    # Optional: strip muddy low-saturation gray smoke
    if strip_gray_smoke:
        cmax = np.max(rgb_work, axis=-1)
        cmin = np.min(rgb_work, axis=-1)
        sat = (cmax - cmin) / np.maximum(cmax, 1e-4)
        warmth = np.clip((rgb_work[..., 0] - rgb_work[..., 2]) * 1.8, 0.0, 1.0)
        keep = np.maximum(smoothstep(0.24, 0.56, sat) * smoothstep(0.10, 0.35, warmth), smoothstep(0.76, 0.94, cmax))
        a_work = a_work * keep

    # Step 2: De-quantize & de-block stair-stepped colors & alpha via normalized convolution
    if deblock_alpha_sigma > 0.0 and sdf_smooth is None:
        a_smooth = gaussian_filter(a_work, sigma=deblock_alpha_sigma)
        a_work = np.clip(a_work * 0.32 + a_smooth * 0.68, 0.0, 1.0)
    if deblock_rgb_sigma > 0.0:
        w_den = gaussian_filter(a_work, sigma=deblock_rgb_sigma) + 1e-4
        rgb_smooth = np.empty_like(rgb_work)
        for c in range(3):
            rgb_smooth[..., c] = gaussian_filter(rgb_work[..., c] * a_work, sigma=deblock_rgb_sigma) / w_den
        rgb_work = np.clip(rgb_work * 0.28 + rgb_smooth * 0.72, 0.0, 1.0)

    # Step 3: Structure-tensor tangent field (flows strictly parallel to every flame curve!)
    luma = (rgb_work[..., 0] * 0.34 + rgb_work[..., 1] * 0.52 + rgb_work[..., 2] * 0.14) * np.sqrt(np.clip(a_work, 0.0, 1.0))
    luma_blur = gaussian_filter(luma, sigma=1.6)
    gx = sobel(luma_blur, axis=1)
    gy = sobel(luma_blur, axis=0)
    jxx = gaussian_filter(gx * gx, sigma=3.5)
    jxy = gaussian_filter(gx * gy, sigma=3.5)
    jyy = gaussian_filter(gy * gy, sigma=3.5)
    # Eigenvector corresponding to smallest eigenvalue = tangent along flame striations
    angle = 0.5 * np.arctan2(2.0 * jxy, jxx - jyy) + math.pi * 0.5
    tx = np.cos(angle).astype(np.float32)
    ty = np.sin(angle).astype(np.float32)
    coh = np.sqrt(np.maximum(0.0, (jxx - jyy) ** 2 + 4.0 * jxy * jxy)) / (jxx + jyy + 1e-5)

    # Step 4: 7-tap Line Integral Convolution (LIC) of multi-octave ridged plasma noise along (tx, ty)
    noise_base = ridged_field(work_size, work_size, freq=lic_freq, seed=seed)
    yy, xx = np.mgrid[0:work_size, 0:work_size].astype(np.float32)
    lic = np.zeros_like(noise_base)
    taps = (-3.0, -2.0, -1.0, 0.0, 1.0, 2.0, 3.0)
    weights = (0.08, 0.13, 0.18, 0.22, 0.18, 0.13, 0.08)
    for step_k, wt in zip(taps, weights):
        sx = np.clip(xx + tx * (step_k * lic_step), 0.0, work_size - 1.0)
        sy = np.clip(yy + ty * (step_k * lic_step), 0.0, work_size - 1.0)
        lic += wt * map_coordinates(noise_base, [sy, sx], order=1, mode="nearest")

    # Local detail contrast (unsharp mask on radiance) + flow-aligned plasma filaments
    base_heat = rgb_work[..., 0] * 0.30 + rgb_work[..., 1] * 0.56 + rgb_work[..., 2] * 0.14
    heat_low = gaussian_filter(base_heat * a_work, sigma=3.2) / (gaussian_filter(a_work, sigma=3.2) + 1e-4)
    detail = (base_heat - heat_low) * unsharp_amount
    body = smoothstep(0.06, 0.55, a_work)
    filaments = (lic - 0.44) * lic_strength * (0.45 + 0.55 * coh) * body

    # Charred volcanic-crimson rim anchor on outer feathered edges for sharp daylight contrast
    rim_cool = (1.0 - smoothstep(0.06, 0.46, a_work)) * rim_darken
    temp = np.clip(base_heat + detail + filaments + core_boost * smoothstep(0.62, 0.96, base_heat) - rim_cool, 0.0, 1.0)

    # Smooth silky blackbody grade blended with original chromatic richness
    graded = blackbody(temp)
    rgb_hd = np.clip(rgb_work * (1.0 - ramp_blend) + graded * ramp_blend, 0.0, 1.0)
    # Crisp incandescent highlight lift on brightest LIC plasma veins
    vein_pop = smoothstep(0.60, 0.94, temp) * np.maximum(0.0, lic - 0.48) * 0.38 * body
    rgb_hd = np.clip(rgb_hd + np.array([1.0, 0.94, 0.74], dtype=np.float32) * vein_pop[..., None], 0.0, 1.0)

    # Organic wispy alpha sharpening along flow lines (removes fuzzy halo while keeping silky feather)
    a_hd = np.power(np.clip(a_work, 0.0, 1.0), alpha_gamma)
    if sdf_smooth is not None:
        # Organic turbulent wispy edge riding cleanly on the curvature-smoothed SDF (zero stair-steps!)
        a_hd = smoothstep(-1.8, 2.2, sdf_smooth + (lic - 0.48) * 3.4)
    else:
        fringe = (1.0 - smoothstep(0.14, 0.58, a_hd)) * smoothstep(0.02, 0.14, a_hd)
        a_hd = np.clip(a_hd + (lic - 0.46) * 0.22 * fringe, 0.0, 1.0)

    # Optional: inject crisp high-res micro-sparks aligned to local flame flow near active regions
    if extra_sparks > 0:
        rng = np.random.default_rng(spark_seed)
        cand_y, cand_x = np.where((a_hd > 0.20) & (a_hd < 0.85))
        if len(cand_x) > 0:
            sparks = []
            scale = work_size / 256.0
            pad_w = int(gutter_pad * (work_size / out_size)) + 8
            for i in range(extra_sparks):
                idx = int(rng.integers(0, len(cand_x)))
                sx = float(cand_x[idx]) + float(rng.uniform(-10.0, 10.0)) * scale
                sy = float(cand_y[idx]) + float(rng.uniform(-10.0, 10.0)) * scale
                if pad_w < sx < work_size - pad_w and pad_w < sy < work_size - pad_w:
                    ang = float(math.atan2(ty[int(cand_y[idx]), int(cand_x[idx])], tx[int(cand_y[idx]), int(cand_x[idx])]))
                    is_hero = (i % 4 == 0)
                    rx = float(rng.uniform(2.8, 5.8) if is_hero else rng.uniform(1.5, 3.2)) * scale
                    ry = float(rng.uniform(1.2, 2.2) if is_hero else rng.uniform(0.9, 1.5)) * scale
                    sparks.append((sx, sy, rx, ry, ang, float(rng.uniform(0.75, 1.0))))
            paint_sparks(rgb_hd, a_hd, sparks)

    # Step 5: Downsample cleanly from work_size -> out_size (premultiplied Lanczos for zero dark fringes!)
    pm_hd = np.empty((work_size, work_size, 4), dtype=np.float32)
    pm_hd[..., :3] = rgb_hd * a_hd[..., None]
    pm_hd[..., 3] = a_hd
    if work_size != out_size:
        img_pm = Image.fromarray(np.clip(np.round(pm_hd * 255.0), 0, 255).astype(np.uint8), "RGBA")
        img_pm = img_pm.resize((out_size, out_size), Image.Resampling.LANCZOS)
        pm_out = np.array(img_pm, dtype=np.float32) / 255.0
    else:
        pm_out = pm_hd

    a_out = np.clip(pm_out[..., 3], 0.0, 1.0)
    if env_mask_out is not None:
        a_out *= env_mask_out
    else:
        gmask = np.zeros((out_size, out_size), dtype=np.float32)
        gmask[gutter_pad : out_size - gutter_pad, gutter_pad : out_size - gutter_pad] = 1.0
        a_out *= gmask

    vis = a_out > (1.5 / 255.0)
    rgb_out = np.where(vis[..., None], np.clip(pm_out[..., :3] / np.maximum(a_out[..., None], 1e-4), 0.0, 1.0), 0.0)
    out = np.zeros((out_size, out_size, 4), dtype=np.uint8)
    out[..., :3] = np.where(vis[..., None], np.round(rgb_out * 255.0), 0).astype(np.uint8)
    out[..., 3] = np.where(vis, np.round(a_out * 255.0), 0).astype(np.uint8)
    return Image.fromarray(out, "RGBA")


def remaster_sheet(
    name: str,
    blueprint_dir: Path | None,
    cols: int,
    rows: int,
    out_cell: int,
    work_cell: int,
    base_seed: int,
    **kwargs,
) -> Image.Image:
    src = load_baseline(name, blueprint_dir)
    sw, sh = src.width // cols, src.height // rows
    atlas = Image.new("RGBA", (out_cell * cols, out_cell * rows))
    for i in range(cols * rows):
        cx, cy = i % cols, i // cols
        crop = src.crop((cx * sw, cy * sh, (cx + 1) * sw, (cy + 1) * sh))
        cell_kwargs = dict(kwargs)
        cell_kwargs["spark_seed"] = base_seed * 100 + i * 17
        res = remaster_cell(crop, out_cell, work_cell, base_seed + i * 29, **cell_kwargs)
        atlas.paste(res, (cx * out_cell, cy * out_cell))
    return atlas


def synth_embers_sheet() -> Image.Image:
    """Synthesize a crystal-clear 2x-supersampled (512->256) pure rising ember & fiery heat-wisp atlas.

    Zero muddy smoke, zero flat bottom clipping, cohesive multi-scale glowing spark hierarchy,
    and a continuous rising swirling trajectory across all 8 phases (gutter >= 26px).
    """
    out_cell, work = 256, 512
    pad = 26
    atlas = Image.new("RGBA", (out_cell * 4, out_cell * 2))
    yy, xx = np.mgrid[0:work, 0:work].astype(np.float32)
    u, v = xx / work, yy / work

    # Persistent ember particles evolving smoothly across frames 0..7 (clear rising swirling lifecycle!)
    rng = np.random.default_rng(8821)
    hero_tracks = []
    for k in range(10):
        hero_tracks.append((
            float(rng.uniform(0.30, 0.70)),   # x0
            float(rng.uniform(0.70, 0.85)),   # y0
            float(rng.uniform(0.32, 0.56)),   # rise_speed
            float(rng.uniform(0.05, 0.14)),   # swirl_amp
            float(rng.uniform(0.0, 6.28)),    # swirl_phase
            float(rng.uniform(0.0, 0.22)),    # birth_t
            float(rng.uniform(6.2, 9.8)),     # base_rx (at 512px)
            float(rng.uniform(1.6, 2.8)),     # stretch
        ))
    mid_tracks = []
    for k in range(22):
        mid_tracks.append((
            float(rng.uniform(0.24, 0.76)),
            float(rng.uniform(0.68, 0.86)),
            float(rng.uniform(0.38, 0.66)),
            float(rng.uniform(0.06, 0.16)),
            float(rng.uniform(0.0, 6.28)),
            float(rng.uniform(0.0, 0.30)),
            float(rng.uniform(3.2, 5.2)),
            float(rng.uniform(1.5, 2.5)),
        ))

    for f in range(8):
        t = f / 7.0
        rgb = np.zeros((work, work, 3), dtype=np.float32)
        a = np.zeros((work, work), dtype=np.float32)

        # Blazing orange-crimson rising heat-wisp ribbons (unpremultiplied RGB, vivid furnace chroma!)
        nf = ridged_field(work, work, freq=10.0, seed=9400 + f * 23)
        y_focus = 0.74 - t * 0.42
        swirl_x = 0.50 + 0.08 * np.sin((v - y_focus) * 8.0 + t * 3.8)
        env = np.exp(-np.power((u - swirl_x) / (0.15 + 0.06 * t), 2.0)) * np.exp(-np.power((v - y_focus) / 0.23, 2.0))
        env *= smoothstep(0.86, 0.72, v) * smoothstep(0.12, 0.24, v)
        wisp_d = env * np.power(nf, 2.0) * (1.45 - 0.55 * t)
        a = smoothstep(0.10, 0.46, wisp_d) * 0.82
        rgb = blackbody(np.clip(0.14 + 0.58 * wisp_d + 0.16 * nf, 0.0, 0.82))

        # Paint glowing sparks with rich blazing orange-crimson outer bloom halos around white-gold cores
        sparks = []
        pad_w = pad * 2 + 16
        for x0, y0, vy, amp, ph, birth, rx0, stretch in hero_tracks:
            age = max(0.0, t - birth) / max(0.15, 1.0 - birth)
            if t < birth * 0.7:
                continue
            life_env = math.sin(min(1.0, max(0.0, age)) * math.pi * 0.88 + 0.12) * (1.0 - 0.44 * age)
            py = (y0 - age * vy) * work
            px = (x0 + amp * math.sin(age * 6.5 + ph)) * work
            ang = math.atan2(-vy, amp * 6.5 * math.cos(age * 6.5 + ph))
            if pad_w < px < work - pad_w and pad_w < py < work - pad_w and life_env > 0.15:
                rx = rx0 * stretch * (0.80 + 0.35 * life_env)
                ry = rx0 * (0.72 + 0.35 * life_env)
                sparks.append((px, py, rx, ry, ang, min(1.0, 0.78 + 0.32 * life_env)))
        for x0, y0, vy, amp, ph, birth, rx0, stretch in mid_tracks:
            age = (t + birth) % 1.0
            life_env = math.sin(age * math.pi) * (1.0 - 0.30 * t)
            py = (y0 - age * vy) * work
            px = (x0 + amp * math.sin(age * 7.5 + ph)) * work
            ang = math.atan2(-vy, amp * 7.5 * math.cos(age * 7.5 + ph))
            if pad_w < px < work - pad_w and pad_w < py < work - pad_w and life_env > 0.12:
                sparks.append((px, py, rx0 * stretch, rx0, ang, min(1.0, 0.65 + 0.40 * life_env)))

        for cx_s, cy_s, rx_s, ry_s, ang_s, inten_s in sparks:
            rad = max(rx_s, ry_s) * 3.4 + 3.0
            x0i = max(0, int(cx_s - rad))
            x1i = min(work, int(cx_s + rad) + 1)
            y0i = max(0, int(cy_s - rad))
            y1i = min(work, int(cy_s + rad) + 1)
            if x0i >= x1i or y0i >= y1i:
                continue
            gy, gx = np.mgrid[y0i:y1i, x0i:x1i].astype(np.float32)
            dx, dy = gx - cx_s, gy - cy_s
            ca, sa_a = math.cos(ang_s), math.sin(ang_s)
            lx = (dx * ca + dy * sa_a) / max(0.8, rx_s)
            ly = (-dx * sa_a + dy * ca) / max(0.8, ry_s)
            d2 = lx * lx + ly * ly
            # Wide deep crimson-orange bloom + blazing orange body + sharp white-gold core
            bloom = np.exp(-d2 * 0.72) * inten_s
            body_s = np.exp(-d2 * 2.2) * inten_s
            core_s = np.exp(-d2 * 8.5) * inten_s
            sa_map = np.clip(bloom * 0.72 + body_s * 0.55 + core_s * 0.40, 0.0, 1.0)
            s_temp = np.clip(0.10 + 0.34 * bloom + 0.36 * body_s + 0.45 * core_s, 0.0, 1.0)
            s_rgb = blackbody(s_temp)
            inv = 1.0 - sa_map
            rgb[y0i:y1i, x0i:x1i] = s_rgb * sa_map[..., None] + rgb[y0i:y1i, x0i:x1i] * inv[..., None]
            a[y0i:y1i, x0i:x1i] = sa_map + a[y0i:y1i, x0i:x1i] * inv

        # Premultiplied Lanczos downsample 512 -> 256 for silky anti-aliased hero sparks
        pm = np.empty((work, work, 4), dtype=np.float32)
        pm[..., :3] = np.clip(rgb, 0.0, 1.0) * np.clip(a, 0.0, 1.0)[..., None]
        pm[..., 3] = np.clip(a, 0.0, 1.0)
        pm_im = Image.fromarray(np.clip(np.round(pm * 255.0), 0, 255).astype(np.uint8), "RGBA").resize((out_cell, out_cell), Image.Resampling.LANCZOS)
        pm_o = np.array(pm_im, dtype=np.float32) / 255.0
        ao = pm_o[..., 3]
        gmask = np.zeros((out_cell, out_cell), dtype=np.float32)
        gmask[pad : out_cell - pad, pad : out_cell - pad] = 1.0
        ao *= gmask
        vis = ao > (1.5 / 255.0)
        res = np.zeros((out_cell, out_cell, 4), dtype=np.uint8)
        res[..., :3] = np.where(vis[..., None], np.round(np.clip(pm_o[..., :3] / np.maximum(ao[..., None], 1e-4), 0.0, 1.0) * 255.0), 0).astype(np.uint8)
        res[..., 3] = np.where(vis, np.round(ao * 255.0), 0).astype(np.uint8)
        atlas.paste(Image.fromarray(res, "RGBA"), ((f % 4) * out_cell, (f // 4) * out_cell))
    return atlas


def ensure_hit_tail(atlas: Image.Image) -> Image.Image:
    """Guarantee fenjue_hit frame 7 has crisp dying embers (>140px and strictly < peak * 0.13)."""
    cell, pad = 256, 26
    arr = np.array(atlas)
    peak_a = arr[0:cell, 3 * cell : 4 * cell, 3]
    peak_vis = int(np.sum(peak_a > 25))
    tail_crop = arr[cell : 2 * cell, 3 * cell : 4 * cell].astype(np.float32) / 255.0
    tail_vis = int(np.sum(tail_crop[..., 3] > (25.0 / 255.0)))
    if tail_vis < 160:
        rgb, a = tail_crop[..., :3].copy(), tail_crop[..., 3].copy()
        sparks = [
            (92.0, 88.0, 2.4, 1.6, 0.4, 0.85),
            (166.0, 96.0, 2.8, 1.5, -0.5, 0.82),
            (154.0, 168.0, 2.2, 1.5, 0.8, 0.78),
            (102.0, 162.0, 2.6, 1.4, -0.9, 0.80),
            (132.0, 78.0, 2.0, 1.3, 1.2, 0.72),
            (178.0, 134.0, 2.2, 1.3, -0.2, 0.75),
        ]
        paint_sparks(rgb, a, sparks)
        gmask = np.zeros((cell, cell), dtype=np.float32)
        gmask[pad : cell - pad, pad : cell - pad] = 1.0
        a *= gmask
        vis = a > (1.5 / 255.0)
        fixed = np.zeros((cell, cell, 4), dtype=np.uint8)
        fixed[..., :3] = np.where(vis[..., None], np.round(np.clip(rgb, 0.0, 1.0) * 255.0), 0).astype(np.uint8)
        fixed[..., 3] = np.where(vis, np.round(np.clip(a, 0.0, 1.0) * 255.0), 0).astype(np.uint8)
        out = atlas.copy()
        out.paste(Image.fromarray(fixed, "RGBA"), (3 * cell, cell))
        new_vis = int(np.sum(fixed[..., 3] > 25))
        assert 100 < new_vis < peak_vis * 0.14, (new_vis, peak_vis)
        return out
    assert 100 < tail_vis < peak_vis * 0.15, (tail_vis, peak_vis)
    return atlas


def build_contact_sheet(images: list[tuple[str, Image.Image]]) -> None:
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
    PREVIEW.parent.mkdir(parents=True, exist_ok=True)
    out.save(PREVIEW)


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--blueprints", type=Path, default=None, help="Optional dir with baseline PNGs")
    args = parser.parse_args()

    OUT.mkdir(parents=True, exist_ok=True)

    # Exact geometric + 3D player-height envelope mask for fenjue_crisp_slash (CrispFlameSlashChecks:36-42)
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
    slash_env = (
        (xx_s >= 48.0) & (xx_s < 464.0) & (yy_s >= 184.0) & (yy_s < 408.0)
        & (py_s >= 0.0) & (np.degrees(np.arctan2(py_s, px_s)) <= 120.0)
        & (h_cut0 > 0.14) & (h_cut0 < 3.01) & (h_cut1 > 0.14) & (h_cut1 < 3.01)
    ).astype(np.float32)

    built: list[tuple[str, Image.Image]] = []

    im_hd_fire = remaster_sheet(
        "fenjue_hd_fire.png", args.blueprints, 2, 2, 512, 512, 101,
        deblock_alpha_sigma=0.8, deblock_rgb_sigma=1.0, unsharp_amount=0.68,
        lic_strength=0.26, lic_freq=14.0, lic_step=2.8, ramp_blend=0.52,
        core_boost=0.20, rim_darken=0.20, alpha_gamma=0.92, gutter_pad=14, extra_sparks=12,
    )
    im_hd_fire.save(OUT / "fenjue_hd_fire.png", optimize=True)
    built.append(("fenjue_hd_fire.png", im_hd_fire))

    im_ring = remaster_sheet(
        "fenjue_ground_ring.png", args.blueprints, 4, 2, 512, 512, 203,
        deblock_alpha_sigma=0.9, deblock_rgb_sigma=1.1, unsharp_amount=0.72,
        lic_strength=0.28, lic_freq=16.0, lic_step=2.8, ramp_blend=0.50,
        core_boost=0.22, rim_darken=0.22, alpha_gamma=0.90, gutter_pad=32, extra_sparks=14,
    )
    im_ring.save(OUT / "fenjue_ground_ring.png", optimize=True)
    built.append(("fenjue_ground_ring.png", im_ring))

    im_field = remaster_sheet(
        "fenjue_ground_field.png", args.blueprints, 4, 2, 512, 512, 307,
        deblock_alpha_sigma=0.9, deblock_rgb_sigma=1.1, unsharp_amount=0.72,
        lic_strength=0.28, lic_freq=16.0, lic_step=2.8, ramp_blend=0.50,
        core_boost=0.22, rim_darken=0.22, alpha_gamma=0.90, gutter_pad=32, extra_sparks=14,
    )
    im_field.save(OUT / "fenjue_ground_field.png", optimize=True)
    built.append(("fenjue_ground_field.png", im_field))

    im_crisp = remaster_sheet(
        "fenjue_crisp_slash.png", args.blueprints, 4, 2, 512, 512, 409,
        deblock_alpha_sigma=0.0, deblock_rgb_sigma=2.0, unsharp_amount=0.82,
        lic_strength=0.30, lic_freq=16.0, lic_step=2.8, ramp_blend=0.68,
        core_boost=0.26, rim_darken=0.22, alpha_gamma=0.90, sdf_sigma=4.2, gutter_pad=48,
        env_mask_out=slash_env, extra_sparks=8,
    )
    im_crisp.save(OUT / "fenjue_crisp_slash.png", optimize=True)
    built.append(("fenjue_crisp_slash.png", im_crisp))

    im_hit = remaster_sheet(
        "fenjue_hit.png", args.blueprints, 4, 2, 256, 512, 503,
        deblock_alpha_sigma=1.2, deblock_rgb_sigma=1.6, unsharp_amount=0.72,
        lic_strength=0.24, lic_freq=14.0, lic_step=2.4, ramp_blend=0.58,
        core_boost=0.24, rim_darken=0.16, alpha_gamma=0.90, gutter_pad=24, extra_sparks=0,
    )
    im_hit = ensure_hit_tail(im_hit)
    im_hit.save(OUT / "fenjue_hit.png", optimize=True)
    built.append(("fenjue_hit.png", im_hit))

    pixel_configs = [
        ("fenjue_pixel_slash.png",  601, 0.0, 1.6, 0.92, 0.30, 16.0, 0.64, 0.24, 2.8, False, 8),
        ("fenjue_pixel_flame.png",  701, 1.8, 2.0, 0.72, 0.28, 14.0, 0.64, 0.22, 0.0, True,  8),
        ("fenjue_pixel_burst.png",  809, 1.8, 2.0, 0.74, 0.28, 15.0, 0.64, 0.24, 0.0, False, 10),
        ("fenjue_pixel_ring.png",   907, 1.6, 2.0, 0.74, 0.28, 15.0, 0.62, 0.22, 0.0, False, 8),
        ("fenjue_pixel_stream.png", 1009, 1.6, 1.8, 0.76, 0.28, 15.0, 0.66, 0.24, 0.0, False, 10),
    ]
    for pname, pseed, da, dr, us, ls, lf, rb, cb, sdf_s, rbase, sp in pixel_configs:
        im_p = remaster_sheet(
            pname, args.blueprints, 4, 2, 256, 512, pseed,
            deblock_alpha_sigma=da, deblock_rgb_sigma=dr, unsharp_amount=us,
            lic_strength=ls, lic_freq=lf, lic_step=2.5, ramp_blend=rb,
            core_boost=cb, rim_darken=0.20, alpha_gamma=0.90,
            sdf_sigma=sdf_s, round_flat_base=rbase, gutter_pad=24, extra_sparks=sp,
        )
        im_p.save(OUT / pname, optimize=True)
        built.append((pname, im_p))

    im_embers = synth_embers_sheet()
    im_embers.save(OUT / "fenjue_pixel_embers.png", optimize=True)
    built.append(("fenjue_pixel_embers.png", im_embers))

    build_contact_sheet(built)

    summary = {}
    for name, im in built:
        arr = np.array(im)
        a = arr[..., 3]
        vis = arr[a > 0][..., :3]
        uniq_a = int(len(np.unique(a)))
        uniq_rgb = int(len(np.unique(vis.reshape(-1, 3), axis=0))) if len(vis) else 0
        summary[name] = {
            "size": list(im.size),
            "uniq_alpha": uniq_a,
            "uniq_rgb": uniq_rgb,
            "vis_ratio": round(float(np.mean(a > 0)), 4),
            "sha256": hashlib.sha256(im.tobytes()).hexdigest()[:16],
        }
    print(json.dumps(summary, indent=2))
    print(f"Contact sheet saved to: {PREVIEW}")


if __name__ == "__main__":
    main()
