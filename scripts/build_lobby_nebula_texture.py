#!/usr/bin/env python
"""Generate a deterministic, seamless equirectangular deep-space nebula dome texture
for myriad:lobby (src/main/resources/assets/myriad/textures/environment/lobby_nebula_dome.png).

Matches the official concept art backdrop:
- Deep midnight navy-indigo cosmos (#050a18 -> #0d1f3a)
- Sweeping diagonal luminous cyan-teal & cobalt-blue nebula bands
- Crisp cosmic starlight specks & soft starlight clusters
"""
from __future__ import annotations

import math
import random
from pathlib import Path
from PIL import Image

ROOT = Path(__file__).resolve().parents[1]
OUT_PATH = ROOT / "src/main/resources/assets/myriad/textures/environment/lobby_nebula_dome.png"
W = 512
H = 256


def _hash3(ix: int, iy: int, iz: int) -> float:
    n = (ix * 374761393 + iy * 668265263 + iz * 2147483647) & 0xFFFFFFFF
    n = ((n ^ (n >> 13)) * 1274126177) & 0xFFFFFFFF
    return ((n ^ (n >> 16)) & 0xFFFFFF) / 16777215.0


def _smoothstep(t: float) -> float:
    return t * t * (3.0 - 2.0 * t)


def _noise3(x: float, y: float, z: float) -> float:
    ix, iy, iz = math.floor(x), math.floor(y), math.floor(z)
    fx, fy, fz = _smoothstep(x - ix), _smoothstep(y - iy), _smoothstep(z - iz)
    c000 = _hash3(ix, iy, iz)
    c100 = _hash3(ix + 1, iy, iz)
    c010 = _hash3(ix, iy + 1, iz)
    c110 = _hash3(ix + 1, iy + 1, iz)
    c001 = _hash3(ix, iy, iz + 1)
    c101 = _hash3(ix + 1, iy, iz + 1)
    c011 = _hash3(ix, iy + 1, iz + 1)
    c111 = _hash3(ix + 1, iy + 1, iz + 1)
    x00 = c000 + (c100 - c000) * fx
    x10 = c010 + (c110 - c010) * fx
    x01 = c001 + (c101 - c001) * fx
    x11 = c011 + (c111 - c011) * fx
    y0 = x00 + (x10 - x00) * fy
    y1 = x01 + (x11 - x01) * fy
    return y0 + (y1 - y0) * fz


def _fbm(x: float, y: float, z: float, octaves: int = 4) -> float:
    val = 0.0
    amp = 0.5
    freq = 1.0
    for _ in range(octaves):
        val += amp * _noise3(x * freq, y * freq, z * freq)
        freq *= 2.07
        amp *= 0.5
    return val


def generate() -> None:
    OUT_PATH.parent.mkdir(parents=True, exist_ok=True)
    img = Image.new("RGBA", (W, H), (5, 10, 22, 255))
    px = img.load()

    # Diagonal plane normal for the iconic sweeping cyan-teal nebula ribbon
    # Sweeps from upper-NW to lower-SE across the northern sky behind the astrolabe
    n1x, n1y, n1z = 0.48, 0.72, -0.50
    n1_len = math.sqrt(n1x * n1x + n1y * n1y + n1z * n1z)
    n1x, n1y, n1z = n1x / n1_len, n1y / n1_len, n1z / n1_len

    # Secondary softer cobalt-indigo cosmic dust plane
    n2x, n2y, n2z = -0.35, 0.80, 0.48
    n2_len = math.sqrt(n2x * n2x + n2y * n2y + n2z * n2z)
    n2x, n2y, n2z = n2x / n2_len, n2y / n2_len, n2z / n2_len

    # Paint deep-space nebula field on the unit sphere (guaranteed seamless wrap!)
    for py in range(H):
        v = (py + 0.5) / H
        lat = (0.5 - v) * math.pi  # +pi/2 zenith -> -pi/2 nadir
        cos_lat = math.cos(lat)
        sin_lat = math.sin(lat)
        for px_i in range(W):
            u = (px_i + 0.5) / W
            lon = u * math.tau
            dx = cos_lat * math.cos(lon)
            dy = sin_lat
            dz = cos_lat * math.sin(lon)

            # Deep midnight navy-indigo cosmos base gradient (slightly deeper at zenith/nadir)
            horizon_glow = math.exp(-((dy - 0.05) * 2.2) ** 2)
            r = 6.0 + 9.0 * horizon_glow
            g = 12.0 + 18.0 * horizon_glow
            b = 26.0 + 34.0 * horizon_glow

            # Domain-warped 3D fBm for wispy cosmic nebula clouds
            warp = _fbm(dx * 2.4 + 3.1, dy * 2.4 - 1.7, dz * 2.4 + 0.9, octaves=3)
            w_shift = (warp - 0.5) * 0.42
            cloud_a = _fbm(dx * 3.1 + w_shift, dy * 3.1 + w_shift, dz * 3.1 - w_shift, octaves=4)
            cloud_b = _fbm(dx * 5.6 - 2.3, dy * 5.6 + 4.1, dz * 5.6 + 1.5, octaves=3)

            # Primary sweeping diagonal cyan-teal nebula ribbon
            dist_band = abs(dx * n1x + dy * n1y + dz * n1z + (warp - 0.5) * 0.28)
            ribbon = math.exp(-((dist_band / 0.34) ** 2))
            nebula_cyan = max(0.0, (cloud_a - 0.30) * 1.85) * ribbon
            nebula_core = max(0.0, (cloud_b - 0.44) * 2.2) * math.exp(-((dist_band / 0.18) ** 2))

            # Secondary deep cobalt-sapphire nebula wash
            dist_band2 = abs(dx * n2x + dy * n2y + dz * n2z + (cloud_a - 0.5) * 0.32)
            cobalt = max(0.0, (cloud_a - 0.25) * 1.4) * math.exp(-((dist_band2 / 0.48) ** 2))

            # Subtle cosmic cyan/teal glow pools below platform horizon too (matches concept art underside glow)
            nadir_wash = max(0.0, (cloud_b - 0.36) * 1.4) * math.exp(-((dy + 0.45) / 0.42) ** 2)

            r += 16.0 * cobalt + 24.0 * nebula_cyan + 72.0 * nebula_core + 12.0 * nadir_wash
            g += 44.0 * cobalt + 116.0 * nebula_cyan + 188.0 * nebula_core + 52.0 * nadir_wash
            b += 110.0 * cobalt + 168.0 * nebula_cyan + 225.0 * nebula_core + 92.0 * nadir_wash

            px[px_i, py] = (
                max(0, min(255, int(round(r)))),
                max(0, min(255, int(round(g)))),
                max(0, min(255, int(round(b)))),
                255,
            )

    # Stamp crisp deterministic cosmic stars uniformly across the sphere
    rng = random.Random(1482026)
    star_colors = [
        (248, 252, 255),  # crisp pure starlight white
        (196, 240, 255),  # luminous pale cyan star
        (165, 214, 255),  # soft cobalt-blue star
        (255, 244, 212),  # subtle warm starlight speck
    ]
    for i in range(620):
        # Uniform random point on sphere
        u_rand = rng.random()
        z_rand = rng.uniform(-0.96, 0.96)
        lat = math.asin(z_rand)
        sx = int(u_rand * W) % W
        sy = max(1, min(H - 2, int((0.5 - lat / math.pi) * H)))
        col = star_colors[rng.randrange(len(star_colors))]
        brightness = 0.45 + 0.55 * (rng.random() ** 1.6)
        is_hero = i < 42

        def blend_star(xx: int, yy: int, strength: float) -> None:
            xx %= W
            if not (0 <= yy < H):
                return
            br, bg, bb, _ = px[xx, yy]
            nr = min(255, int(round(br + col[0] * strength)))
            ng = min(255, int(round(bg + col[1] * strength)))
            nb = min(255, int(round(bb + col[2] * strength)))
            px[xx, yy] = (nr, ng, nb, 255)

        blend_star(sx, sy, brightness)
        if is_hero:
            # Subtle 4-point starlight cross halo
            for ox, oy in ((-1, 0), (1, 0), (0, -1), (0, 1)):
                blend_star(sx + ox, sy + oy, brightness * 0.42)
            for ox, oy in ((-1, -1), (1, -1), (-1, 1), (1, 1)):
                blend_star(sx + ox, sy + oy, brightness * 0.16)

    img.save(OUT_PATH, format="PNG", optimize=False)
    print(f"Generated {OUT_PATH.relative_to(ROOT)} ({W}x{H})")


if __name__ == "__main__":
    generate()
