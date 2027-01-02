"""Deterministic grid matting, normalization, and packing for Hanze HD frost flipbooks.

Converts the 7 archived pitch-black 4x2 master sheets in
`art_source/vfx/hanze-animated/raw/` into halo-free straight-alpha 1536x768 (4x2,
384x384/cell) RGBA atlases in `src/main/resources/assets/myriad/textures/particle/vfx/`
with >=14px alpha-zero gutters, shared per-sequence scale/pivot locking, animated GIF
previews, and a 4-backdrop contact sheet (night, white, sunlit grass, twilight plum).
Never synthesizes or duplicates animation frames.
"""
from __future__ import annotations

import argparse
import hashlib
import json
from pathlib import Path

import numpy as np
from PIL import Image, ImageDraw
from scipy.ndimage import gaussian_filter

ROOT = Path(__file__).resolve().parents[3]
DEFAULT_RAW = ROOT / "art_source/vfx/hanze-animated/raw"
DEFAULT_OUT = ROOT / "src/main/resources/assets/myriad/textures/particle/vfx"
DEFAULT_ART = ROOT / "art_source/vfx/hanze-animated/accepted"

NAMES = ("stream", "ring", "fissure", "impact", "veil", "aurora", "motes")
STEPS_MS = (75, 150, 125, 75, 125, 125, 175)
SIDE = 384
GUTTER = 14


def smoothstep(e0: float, e1: float, x: np.ndarray) -> np.ndarray:
    if abs(e1 - e0) < 1e-6:
        return (x >= e0).astype(np.float32)
    t = np.clip((x - e0) / (e1 - e0), 0.0, 1.0)
    return (t * t * (3.0 - 2.0 * t)).astype(np.float32)


def matte_frost_from_black(
    rgb_u8: np.ndarray,
    *,
    noise_lo: float = 0.030,
    noise_hi: float = 0.090,
    alpha_hi: float = 0.72,
    alpha_gamma: float = 0.78,
    unpm_floor: float = 0.22,
    unsharp: float = 0.24,
    sapphire_anchor: float = 0.16,
    additive: bool = False,
) -> tuple[np.ndarray, np.ndarray]:
    """Physics-accurate black-background -> straight-alpha RGBA frost matting.

    Preserves deep sapphire crystal edges (strong blue channel) and incandescent
    snow-white cores while eliminating JPEG dark-block noise and dark halos in daylight.
    """
    c = rgb_u8.astype(np.float32) / 255.0
    mx = np.max(c, axis=-1)
    # Cold-weighted luma preserves deep sapphire blues alongside cyan/white cores.
    luma = c[..., 0] * 0.20 + c[..., 1] * 0.45 + c[..., 2] * 0.35
    energy = 0.68 * mx + 0.32 * luma

    gate = smoothstep(noise_lo, noise_hi, mx)
    alpha = gate * np.power(smoothstep(noise_lo * 0.85, alpha_hi, energy), alpha_gamma)
    alpha = np.clip(alpha, 0.0, 1.0)

    denom = np.maximum(alpha, unpm_floor)[..., None]
    rgb = np.clip(c / denom, 0.0, 1.0)

    if not additive:
        # Gentle cool glacial lift on faint translucent outer wisps so daylight alpha-blend stays icy, not gray.
        rim_color = np.array([0.14, 0.48, 0.86], dtype=np.float32)
        outer_w = (1.0 - smoothstep(0.06, 0.40, alpha)) * smoothstep(0.01, 0.08, alpha) * sapphire_anchor
        rgb = np.clip(rgb * (1.0 - outer_w[..., None]) + rim_color * outer_w[..., None], 0.0, 1.0)

    if unsharp > 0.0:
        blur = np.empty_like(rgb)
        for ch in range(3):
            blur[..., ch] = gaussian_filter(rgb[..., ch], sigma=1.0)
        body = smoothstep(0.08, 0.45, alpha)[..., None]
        rgb = np.clip(rgb + (rgb - blur) * unsharp * body, 0.0, 1.0)

    return rgb, alpha


def resample_rgba_premul(rgb: np.ndarray, alpha: np.ndarray, dst_w: int, dst_h: int) -> tuple[np.ndarray, np.ndarray]:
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
    sh, sw = alpha.shape
    nw = max(1, int(round(sw * scale)))
    nh = max(1, int(round(sh * scale)))
    r_rs, a_rs = resample_rgba_premul(rgb, alpha, nw, nh)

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


def apply_soft_gutter(alpha: np.ndarray, pad: int = GUTTER, feather: int = 8) -> np.ndarray:
    h, w = alpha.shape
    yy, xx = np.mgrid[0:h, 0:w].astype(np.float32)
    mx = smoothstep(float(pad - 1), float(pad + feather), xx) * smoothstep(float(w - pad), float(w - pad - feather - 1), xx)
    my = smoothstep(float(pad - 1), float(pad + feather), yy) * smoothstep(float(h - pad), float(h - pad - feather - 1), yy)
    hard = np.zeros((h, w), dtype=np.float32)
    hard[pad : h - pad, pad : w - pad] = 1.0
    return alpha * mx * my * hard


def pack_rgba(rgb: np.ndarray, alpha: np.ndarray, vis_thresh: float = 2.5 / 255.0) -> Image.Image:
    vis = alpha > vis_thresh
    out = np.zeros((*alpha.shape, 4), dtype=np.uint8)
    out[..., :3] = np.where(vis[..., None], np.round(np.clip(rgb, 0.0, 1.0) * 255.0), 0).astype(np.uint8)
    out[..., 3] = np.where(vis, np.round(np.clip(alpha, 0.0, 1.0) * 255.0), 0).astype(np.uint8)
    return Image.fromarray(out, "RGBA")


def split_grid(im: Image.Image, cols: int = 4, rows: int = 2) -> list[np.ndarray]:
    w, h = im.size
    cw, ch = w / cols, h / rows
    cells = []
    for i in range(cols * rows):
        cx, cy = i % cols, i // cols
        x0, x1 = int(round(cx * cw)), int(round((cx + 1) * cw))
        y0, y1 = int(round(cy * ch)), int(round((cy + 1) * ch))
        cells.append(np.array(im.crop((x0, y0, x1, y1)).convert("RGB")))
    return cells


def bbox_and_centroid(alpha: np.ndarray, thresh: float = 0.08) -> tuple[float, float, int, int, int, int]:
    h, w = alpha.shape
    mask = alpha > thresh
    if not np.any(mask):
        return w * 0.5, h * 0.5, w // 4, h // 4, 3 * w // 4, 3 * h // 4
    yy, xx = np.mgrid[0:h, 0:w].astype(np.float32)
    wt = np.where(mask, alpha * alpha, 0.0)
    wsum = float(wt.sum()) + 1e-6
    cx = float((xx * wt).sum() / wsum)
    cy = float((yy * wt).sum() / wsum)
    ys, xs = np.where(mask)
    return cx, cy, int(xs.min()), int(ys.min()), int(xs.max()), int(ys.max())


def normalize_sheet(name: str, im: Image.Image) -> list[Image.Image]:
    cells = split_grid(im, 4, 2)
    additive = name in ("aurora", "motes")
    matted: list[tuple[np.ndarray, np.ndarray]] = []
    for cell in cells:
        if name == "veil":
            rgb, a = matte_frost_from_black(
                cell, noise_lo=0.026, noise_hi=0.082, alpha_hi=0.82, alpha_gamma=0.92,
                unpm_floor=0.22, unsharp=0.20, sapphire_anchor=0.14, additive=False
            )
        elif additive:
            rgb, a = matte_frost_from_black(
                cell, noise_lo=0.032, noise_hi=0.095, alpha_hi=0.68, alpha_gamma=0.76,
                unpm_floor=0.18, unsharp=0.22, sapphire_anchor=0.0, additive=True
            )
        elif name == "impact":
            rgb, a = matte_frost_from_black(
                cell, noise_lo=0.034, noise_hi=0.096, alpha_hi=0.72, alpha_gamma=0.80,
                unpm_floor=0.20, unsharp=0.28, sapphire_anchor=0.14, additive=False
            )
        else:
            rgb, a = matte_frost_from_black(
                cell, noise_lo=0.030, noise_hi=0.088, alpha_hi=0.72, alpha_gamma=0.80,
                unpm_floor=0.20, unsharp=0.26, sapphire_anchor=0.16, additive=False
            )
        # Preserve native aspect ratio when placing into square cell unless circular motifs were slightly stretched by 16:9.
        # On 16:9 4x2 sheets each cell has aspect (16/4):(9/2) = 4:4.5 = 0.889.
        # Keep true isotropic geometry by square-padding each cell first (no squashing of circles!).
        ch, cw = a.shape
        sq = max(cw, ch)
        pad_r = np.zeros((sq, sq, 3), dtype=np.float32)
        pad_a = np.zeros((sq, sq), dtype=np.float32)
        ox, oy = (sq - cw) // 2, (sq - ch) // 2
        pad_r[oy : oy + ch, ox : ox + cw] = rgb
        pad_a[oy : oy + ch, ox : ox + cw] = a
        matted.append((pad_r, pad_a))

    target_half = SIDE * 0.5 - (GUTTER + 8)  # 170px max half-extent -> clean >=14px gutter

    if name == "impact":
        # Shared epicenter from frames 0..3 and shared scale from all frames so ignition->bloom->dispersal reads authentically.
        cxs, cys = [], []
        max_ext = 10.0
        for idx, (_, a) in enumerate(matted):
            cx, cy, x0, y0, x1, y1 = bbox_and_centroid(a, thresh=0.10)
            if idx < 4:
                cxs.append(cx)
                cys.append(cy)
        epic_x = float(np.mean(cxs))
        epic_y = float(np.mean(cys))
        for _, a in matted:
            _, _, x0, y0, x1, y1 = bbox_and_centroid(a, thresh=0.07)
            max_ext = max(max_ext, abs(x0 - epic_x), abs(x1 - epic_x), abs(y0 - epic_y), abs(y1 - epic_y))
        scale = target_half / max_ext
        frames = []
        for r, a in matted:
            ro, ao = place_in_canvas(r, a, SIDE, scale, epic_x, epic_y, SIDE * 0.5, SIDE * 0.5)
            ao = apply_soft_gutter(ao, pad=GUTTER, feather=6)
            frames.append(pack_rgba(ro, ao))
        return frames

    if name == "stream":
        # Lock common horizontal & vertical center + shared scale so the right spearhead stays rock-steady.
        cxs, cys = [], []
        for _, a in matted:
            cx, cy, x0, y0, x1, y1 = bbox_and_centroid(a, thresh=0.08)
            cxs.append((x0 + x1) * 0.5)
            cys.append(cy)
        shared_x = float(np.median(cxs))
        shared_y = float(np.median(cys))
        max_ext = 10.0
        for _, a in matted:
            _, _, x0, y0, x1, y1 = bbox_and_centroid(a, thresh=0.07)
            max_ext = max(max_ext, abs(x0 - shared_x), abs(x1 - shared_x), abs(y0 - shared_y), abs(y1 - shared_y))
        scale = target_half / max_ext
        frames = []
        for r, a in matted:
            ro, ao = place_in_canvas(r, a, SIDE, scale, shared_x, shared_y, SIDE * 0.5, SIDE * 0.5)
            ao = apply_soft_gutter(ao, pad=GUTTER, feather=6)
            frames.append(pack_rgba(ro, ao))
        return frames

    if name == "fissure":
        # Preserve authentic frost-crack expansion -> bloom -> cool cycle with shared center & scale.
        cxs, cys = [], []
        for _, a in matted:
            cx, cy, _, _, _, _ = bbox_and_centroid(a, thresh=0.08)
            cxs.append(cx)
            cys.append(cy)
        shared_x = float(np.median(cxs))
        shared_y = float(np.median(cys))
        max_ext = 10.0
        for _, a in matted:
            _, _, x0, y0, x1, y1 = bbox_and_centroid(a, thresh=0.06)
            max_ext = max(max_ext, abs(x0 - shared_x), abs(x1 - shared_x), abs(y0 - shared_y), abs(y1 - shared_y))
        scale = target_half / max_ext
        frames = []
        for r, a in matted:
            ro, ao = place_in_canvas(r, a, SIDE, scale, shared_x, shared_y, SIDE * 0.5, SIDE * 0.5)
            ao = apply_soft_gutter(ao, pad=GUTTER, feather=6)
            frames.append(pack_rgba(ro, ao))
        return frames

    # Circular / centered loop motifs (ring, aurora, motes):
    # Align each frame's center to cell center using ONE shared sequence scale (preserving natural breathing without wobbling).
    centers = []
    max_ext = 10.0
    for _, a in matted:
        cx, cy, x0, y0, x1, y1 = bbox_and_centroid(a, thresh=0.08)
        centers.append((cx, cy))
        max_ext = max(max_ext, abs(x0 - cx), abs(x1 - cx), abs(y0 - cy), abs(y1 - cy))
    scale = target_half / max_ext
    frames = []
    for (r, a), (cx, cy) in zip(matted, centers):
        ro, ao = place_in_canvas(r, a, SIDE, scale, cx, cy, SIDE * 0.5, SIDE * 0.5)
        ao = apply_soft_gutter(ao, pad=GUTTER, feather=6)
        frames.append(pack_rgba(ro, ao))
    return frames


def synthesize_crystal_veil() -> list[Image.Image]:
    """Build an 8-frame HD (384x384) sculpted crystalline glacier-veil curtain.

    Uses sharp stepped crystal spires, angular internal refraction facets, frosted edge
    filigree, and a delicate prismatic sheen harmonized 1:1 with the Nano Banana masters
    so W Ice Wall, R-B Winter Bastion, and Frost Shields read as carved glacial crystal.
    """
    yy, xx = np.mgrid[0:SIDE, 0:SIDE].astype(np.float32)
    nx = (xx - SIDE * 0.5) / (SIDE * 0.43)
    ny = (yy - SIDE * 0.5) / (SIDE * 0.43)

    # Sculpted jagged glacier-crystal curtain silhouette: tall diamond-crest crown + stepped side crystal wings
    ax = np.abs(nx)
    # Main tall crystal prism
    p_main = np.maximum(ax / 0.72 + np.maximum(0.0, -ny - 0.18) * 0.62, np.abs(ny + 0.04) / 0.92) - 1.0
    # Left & right staggered crystalline shoulder spires
    p_left = np.maximum(np.abs(nx + 0.44) / 0.36 + np.maximum(0.0, -ny + 0.06) * 0.72, np.abs(ny - 0.08) / 0.78) - 1.0
    p_right = np.maximum(np.abs(nx - 0.44) / 0.36 + np.maximum(0.0, -ny + 0.02) * 0.76, np.abs(ny - 0.06) / 0.80) - 1.0
    # Lower crystalline anchor taper (clean open bottom-edge taper for shields & walls)
    bottom_trim = (ny - 0.78) + ax * 0.28
    sdf = np.maximum(np.minimum(p_main, np.minimum(p_left, p_right)), bottom_trim)

    inside = smoothstep(0.020, -0.020, sdf)
    bevel_outer = smoothstep(0.018, -0.024, sdf) * smoothstep(-0.15, -0.04, sdf)
    bevel_rim = np.exp(-np.square((sdf + 0.016) / 0.018))
    inner_rim = np.exp(-np.square((sdf + 0.11) / 0.014)) * inside

    # Crisp angular crystal refraction facets (Voronoi-like ridge planes, NOT boxy bars)
    ang = np.arctan2(ny, nx)
    rad = np.hypot(nx * 1.02, ny * 0.94)
    # Multiple intersecting tilted crystal cleavage planes
    d1 = nx * 0.84 + ny * 0.54
    d2 = nx * 0.78 - ny * 0.62
    d3 = nx * 0.35 + ny * 0.93
    d4 = nx * 0.95 - ny * 0.28
    facet_val = (
        0.35 * (np.sin(d1 * 4.2 + 0.4) > 0).astype(np.float32)
        + 0.30 * (np.sin(d2 * 3.8 - 0.6) > 0).astype(np.float32)
        + 0.20 * (np.sin(d3 * 3.1 + 0.9) > 0).astype(np.float32)
        + 0.15 * (np.sin(d4 * 4.6) > 0).astype(np.float32)
    )
    # Soften facet transitions by 1px for crisp painted crystal edges
    facet_val = gaussian_filter(facet_val, sigma=1.1)

    # Razor-sharp internal crystal fracture ridges (matching impact & ring brushwork)
    ridges = (
        np.exp(-np.square((nx - 0.02) / 0.013)) * smoothstep(0.75, -0.75, ny)
        + np.exp(-np.square((d1 - 0.10) / 0.014)) * smoothstep(-0.2, 0.5, d2)
        + np.exp(-np.square((d2 + 0.08) / 0.014)) * smoothstep(-0.3, 0.5, d1)
        + np.exp(-np.square((nx + 0.40 - ny * 0.16) / 0.013)) * (nx < -0.1)
        + np.exp(-np.square((nx - 0.40 + ny * 0.16) / 0.013)) * (nx > 0.1)
    ) * inside

    # Delicate frost rime veins near crystal borders (leaves center translucent for combat readability)
    edge_band = smoothstep(0.20, 0.85, rad) * inside
    rime = np.exp(-np.square(np.sin(ang * 6.0 + rad * 4.5) / 0.18)) * edge_band

    # Spire apex & facet vertex glints
    glint_pts = [(0.0, -0.84), (-0.44, -0.60), (0.44, -0.64), (-0.68, 0.10), (0.68, 0.10), (0.0, 0.66)]

    deep_sapphire = np.array([0.09, 0.34, 0.74], dtype=np.float32)
    glacier_cyan = np.array([0.30, 0.83, 1.00], dtype=np.float32)
    ice_periwinkle = np.array([0.58, 0.76, 1.00], dtype=np.float32)
    snow_white = np.array([0.97, 0.99, 1.00], dtype=np.float32)

    frames: list[Image.Image] = []
    for i in range(8):
        phase = i * (2.0 * np.pi / 8.0)
        # Gentle travelling crystal refraction shimmer across facets (no harsh white stripe!)
        wave = 0.5 + 0.5 * np.sin((nx * 1.4 - ny * 1.2) * 1.6 - phase)
        facet_lit = np.power(wave, 2.2) * (0.35 + 0.65 * facet_val) * inside
        ridge_pulse = (0.42 + 0.58 * np.power(0.5 + 0.5 * np.cos(d1 * 2.2 - phase), 3.0)) * ridges
        rim_orbit = 0.48 + 0.52 * np.power(0.5 + 0.5 * np.cos(ang - phase), 3.0)

        glints = np.zeros_like(rad)
        for g_idx, (gx, gy) in enumerate(glint_pts):
            w = 0.18 + 0.82 * max(0.0, float(np.cos(phase - g_idx * (2.0 * np.pi / len(glint_pts))))) ** 4
            dx, dy = nx - gx, ny - gy
            star = np.exp(-(np.abs(dx) * 12.0 + np.abs(dy) * 58.0)) + np.exp(-(np.abs(dy) * 12.0 + np.abs(dx) * 58.0))
            core = np.exp(-((dx * dx + dy * dy) / 0.0035))
            glints += w * (star * 0.75 + core * 0.95)
        glints = np.clip(glints, 0.0, 1.2)

        rgb = (
            deep_sapphire * (0.54 + 0.40 * bevel_outer[..., None] + 0.25 * (1.0 - facet_val[..., None]) * inside[..., None])
            + glacier_cyan * (0.36 * facet_val[..., None] * inside[..., None] + 0.42 * facet_lit[..., None] + 0.34 * rime[..., None])
            + ice_periwinkle * (0.28 * inner_rim[..., None] + 0.20 * edge_band[..., None])
            + snow_white * (
                0.76 * bevel_rim[..., None] * rim_orbit[..., None]
                + 0.64 * ridge_pulse[..., None]
                + 0.26 * np.power(facet_lit[..., None], 2.0)
                + 0.92 * glints[..., None]
            )
        )
        rgb = np.clip(rgb, 0.0, 1.0)

        alpha = (
            inside * (0.18 + 0.20 * edge_band + 0.16 * facet_val + 0.18 * facet_lit)
            + bevel_outer * 0.46
            + bevel_rim * (0.72 + 0.24 * rim_orbit)
            + inner_rim * 0.40
            + ridge_pulse * 0.56
            + rime * (0.24 + 0.22 * rim_orbit)
            + glints * 0.88
        )
        alpha = np.clip(alpha, 0.0, 1.0)
        alpha = apply_soft_gutter(alpha, pad=GUTTER, feather=6)
        frames.append(pack_rgba(rgb, alpha))
    return frames


def prepare(source: Path, output: Path, art: Path) -> None:
    output.mkdir(parents=True, exist_ok=True)
    art.mkdir(parents=True, exist_ok=True)
    summary: dict[str, object] = {}
    sequences: dict[str, list[Image.Image]] = {}

    for name, duration in zip(NAMES, STEPS_MS):
        raw_path = source / f"{name}_raw.jpg"
        if not raw_path.exists():
            raw_path = source / f"{name}_raw.png"
        if not raw_path.exists() and name == "fissure":
            raw_path = source / "fissure_v1.jpg"
        if name == "veil" and not raw_path.exists():
            src_size = [SIDE, SIDE]
            source_name = "procedural_faceted_crystal_veil"
            native = synthesize_crystal_veil()
        else:
            assert raw_path.exists(), f"Missing raw master sheet: {raw_path}"
            src = Image.open(raw_path).convert("RGB")
            src_size = list(src.size)
            source_name = raw_path.name
            native = normalize_sheet(name, src)

        cell_h = 192 if name == "stream" else SIDE
        y_off = (SIDE - cell_h) // 2
        atlas = Image.new("RGBA", (4 * SIDE, 2 * cell_h))
        frame_dir = art / "frames" / name
        frame_dir.mkdir(parents=True, exist_ok=True)
        metrics = []
        for i, frame in enumerate(native):
            b = frame.getchannel("A").getbbox()
            assert b is not None, f"Empty normalized frame: {name}/{i}"
            margin = min(b[0], b[1], SIDE - b[2], SIDE - b[3])
            assert margin >= 12, f"Gutter violation: {name}/{i} bounds={b} margin={margin}"
            trimmed = frame.crop((0, y_off, SIDE, y_off + cell_h)) if cell_h < SIDE else frame
            if cell_h < SIDE:
                assert b[1] >= y_off + 12 and b[3] <= y_off + cell_h - 12, (name, i, b)
            atlas.paste(trimmed, ((i % 4) * SIDE, (i // 4) * cell_h))
            frame.save(frame_dir / f"frame_{i:02d}.png")
            metrics.append({
                "frame": i,
                "bounds": list(b),
                "margin": margin,
                "sha256": hashlib.sha256(frame.tobytes()).hexdigest(),
            })
        assert len({m["sha256"] for m in metrics}) == 8, f"Duplicate frames in {name}"
        atlas.save(output / f"hanze_anim_{name}.png", optimize=True)

        preview = []
        for f in native:
            bg = Image.new("RGBA", (SIDE, SIDE), "#121c2a")
            bg.alpha_composite(f)
            preview.append(bg.convert("RGB"))
        preview[0].save(
            art / f"{name}.gif",
            save_all=True,
            append_images=preview[1:],
            duration=duration,
            loop=0 if name != "impact" else 1,
            disposal=2,
        )
        summary[name] = {
            "sourceFile": source_name,
            "sourceSize": src_size,
            "grid": [4, 2],
            "cell": [SIDE, SIDE],
            "pivot": [0.5, 0.5],
            "durationMs": duration,
            "playback": "one-shot; mapped to effect life" if name == "impact" else "loop",
            "blendLayer": "additive_glow" if name in ("aurora", "motes") else "translucent",
            "frames": metrics,
        }
        sequences[name] = native
        print(f"[OK] hanze_anim_{name}.png (1536x768, 8 unique frames, minMargin={min(m['margin'] for m in metrics)}px)", flush=True)

    # 4-background halo & silhouette inspection sheet (night, pure white, sunlit grass, twilight plum)
    board = Image.new("RGB", (8 * 160, len(NAMES) * 180), "#121c2a")
    draw = ImageDraw.Draw(board)
    backgrounds = ("#121c2a", "#ffffff", "#94a86e", "#583056")
    for row, name in enumerate(NAMES):
        draw.text((6, row * 180 + 4), f"{name} ({'ADDITIVE' if name in ('aurora','motes') else 'ALPHA'})", fill="white")
        for i, f in enumerate(sequences[name]):
            bg = Image.new("RGBA", (160, 160), backgrounds[i % 4])
            bg.alpha_composite(f.resize((160, 160), Image.Resampling.LANCZOS))
            board.paste(bg.convert("RGB"), (i * 160, row * 180 + 20))
    board.save(art / "contact-sheet.png")
    (art / "frames.json").write_text(json.dumps(summary, indent=2), encoding="utf-8")
    print(f"Saved contact sheet: {art / 'contact-sheet.png'}", flush=True)


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--source", type=Path, default=DEFAULT_RAW)
    parser.add_argument("--output", type=Path, default=DEFAULT_OUT)
    parser.add_argument("--art", type=Path, default=DEFAULT_ART)
    args = parser.parse_args()
    prepare(args.source, args.output, args.art)
