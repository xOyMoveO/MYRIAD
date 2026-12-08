"""Generate the full concept-art vanilla-block myriad:lobby structure (110x64x110).

Zero external dependencies (Python stdlib only). Always run with `python`.
Outputs `src/main/resources/data/myriad/structure/lobby.nbt` and runs strict
static geometry & NBT round-trip self-checks (non-zero exit on any failure).
"""
from __future__ import annotations

import gzip
import math
import struct
import sys
from pathlib import Path
from typing import Any

# Canonical coordinates mirrored from com.myriad.game.lobby.LobbyMap
ORIGIN_X, ORIGIN_Y, ORIGIN_Z = -55, 32, -55
SIZE_X, SIZE_Y, SIZE_Z = 110, 64, 110
DECK_Y = 64
PLATFORM_RADIUS = 17
DATA_VERSION = 5023  # Minecraft 26.3 world_version

SPAWN_BLOCK = (0, DECK_Y, 13)
ASTROLABE_BASE = (0, 65, 0)
SENTINEL_AIR = (1, 66, 1)  # Used by LobbyWorldChecks rebuild test

ANCHORS = {
    "training_sw": (-21, DECK_Y, 21),
    "compendium_se": (21, DECK_Y, 21),
    "viewing_nw": (-21, DECK_Y, -21),
    "viewing_ne": (21, DECK_Y, -21),
}

RIFT_CENTERS = {
    "xianxia_west": (-42.5, 73.0, 0.5),
    "steampunk_ne": (32.5, 74.0, -31.5),
    "scifi_east": (43.5, 75.0, 0.5),
}

MIN_RIFT_CLEARANCE = 8.0

BlockState = tuple[str, tuple[tuple[str, str], ...]]


def bs(name: str, **props: str) -> BlockState:
    full = name if ":" in name else f"minecraft:{name}"
    return (full, tuple(sorted((k, str(v)) for k, v in props.items())))


def _hash3(x: int, y: int, z: int) -> int:
    h = (x * 374761393 + y * 668265263 + z * 2147483647) & 0xFFFFFFFF
    h = ((h ^ (h >> 13)) * 1274126177) & 0xFFFFFFFF
    return (h ^ (h >> 16)) & 0xFFFFFFFF


def _noise2(x: float, z: float) -> float:
    return (
        0.50 * math.sin(x * 0.27 + z * 0.19)
        + 0.30 * math.cos(x * 0.43 - z * 0.37)
        + 0.20 * math.sin((x + z) * 0.61)
    )


class LobbyBuilder:
    def __init__(self) -> None:
        self.blocks: dict[tuple[int, int, int], BlockState] = {}
        self.island_xz: set[tuple[int, int]] = set()
        self.rift_xz: dict[str, set[tuple[int, int]]] = {k: set() for k in RIFT_CENTERS}
        self.rift_bounds: dict[str, list[int]] = {}  # [minx, miny, minz, maxx, maxy, maxz]

    def in_bounds(self, wx: int, wy: int, wz: int) -> bool:
        return (
            ORIGIN_X <= wx < ORIGIN_X + SIZE_X
            and ORIGIN_Y <= wy < ORIGIN_Y + SIZE_Y
            and ORIGIN_Z <= wz < ORIGIN_Z + SIZE_Z
        )

    def put(self, wx: int, wy: int, wz: int, state: BlockState, zone: str = "island") -> None:
        if not self.in_bounds(wx, wy, wz):
            raise ValueError(f"Out of bounds block ({wx}, {wy}, {wz}) in zone={zone}")
        self.blocks[(wx, wy, wz)] = state
        if zone == "island":
            self.island_xz.add((wx, wz))
        elif zone in self.rift_xz:
            self.rift_xz[zone].add((wx, wz))
            b = self.rift_bounds.get(zone)
            if b is None:
                self.rift_bounds[zone] = [wx, wy, wz, wx, wy, wz]
            else:
                if wx < b[0]: b[0] = wx
                if wy < b[1]: b[1] = wy
                if wz < b[2]: b[2] = wz
                if wx > b[3]: b[3] = wx
                if wy > b[4]: b[4] = wy
                if wz > b[5]: b[5] = wz
        else:
            raise ValueError(f"Unknown zone: {zone}")

    def put_if_in_bounds(self, wx: int, wy: int, wz: int, state: BlockState, zone: str = "island") -> None:
        if self.in_bounds(wx, wy, wz):
            self.put(wx, wy, wz, state, zone=zone)

    def put_if_empty(self, wx: int, wy: int, wz: int, state: BlockState, zone: str = "island") -> None:
        if self.in_bounds(wx, wy, wz) and (wx, wy, wz) not in self.blocks:
            self.put(wx, wy, wz, state, zone=zone)

    def clear(self, wx: int, wy: int, wz: int) -> None:
        self.blocks.pop((wx, wy, wz), None)

    def get(self, wx: int, wy: int, wz: int) -> BlockState | None:
        return self.blocks.get((wx, wy, wz))


# ---------------------------------------------------------------------------
# 1. Central Floating Circular Platform, Astrolabe Dial, Water Pools, Cone, Banner
# ---------------------------------------------------------------------------
def build_central_platform(b: LobbyBuilder) -> None:
    quartz = bs("smooth_quartz")
    calcite = bs("calcite")
    diorite = bs("polished_diorite")
    quartz_blk = bs("quartz_block")
    slate = bs("deepslate_tiles")
    pol_slate = bs("polished_deepslate")
    copper = bs("waxed_cut_copper")
    copper_blk = bs("waxed_copper_block")
    raw_gold = bs("raw_gold_block")
    gilded = bs("gilded_blackstone")
    prismarine = bs("prismarine_bricks")
    dark_pris = bs("dark_prismarine")
    ox_copper = bs("waxed_oxidized_cut_copper")
    sea_lantern = bs("sea_lantern")
    cyan_glass = bs("cyan_stained_glass")
    lblue_glass = bs("light_blue_stained_glass")
    blue_glass = bs("blue_stained_glass")
    water = bs("water", level="0")

    def pale_stone(x: int, z: int) -> BlockState:
        h = _hash3(x, DECK_Y, z) % 10
        if h == 0:
            return calcite
        if h == 1:
            return diorite
        if h == 2:
            return quartz_blk
        return quartz

    # Deck top (Y = 64) + structural sub-layer (Y = 63, 62)
    for x in range(-PLATFORM_RADIUS, PLATFORM_RADIUS + 1):
        for z in range(-PLATFORM_RADIUS, PLATFORM_RADIUS + 1):
            r = math.hypot(x, z)
            if r > PLATFORM_RADIUS + 0.35:
                continue

            ax, az = abs(x), abs(z)
            diag_dist = abs(ax - az) / math.sqrt(2.0)
            on_diag_walk = diag_dist <= 1.75
            on_south_pier = z >= 8 and ax <= 2

            # Structural backing at Y = 63
            if r >= 16.0:
                b.put(x, DECK_Y - 1, z, pol_slate)
            else:
                b.put(x, DECK_Y - 1, z, slate if r <= 7.5 else diorite)

            # 1) Luminous teal-cyan center crystal well (r <= 2.3)
            if r <= 2.3:
                b.put(x, DECK_Y - 1, z, sea_lantern)
                b.put(x, DECK_Y - 2, z, pol_slate)
                if x == 0 and z == 0:
                    b.put(x, DECK_Y, z, sea_lantern)
                elif r <= 1.5:
                    b.put(x, DECK_Y, z, lblue_glass)
                else:
                    b.put(x, DECK_Y, z, cyan_glass)
                continue

            # 2) Inner bronze bezel (2.3 < r <= 3.35)
            if r <= 3.35:
                block = raw_gold if (ax == 0 or az == 0 or ax == az) else copper_blk
                b.put(x, DECK_Y, z, block)
                continue

            # 3) Dark slate celestial dial band with 8-spoke antique bronze-gold inlay (3.35 < r <= 6.35)
            if r <= 6.35:
                on_cardinal = ax == 0 or az == 0
                on_diag = ax == az
                on_mid_ring = 4.6 <= r <= 5.2
                if on_cardinal or on_diag:
                    b.put(x, DECK_Y, z, raw_gold if on_mid_ring else copper)
                elif on_mid_ring:
                    b.put(x, DECK_Y, z, gilded if (_hash3(x, 0, z) % 3 == 0) else copper)
                else:
                    b.put(x, DECK_Y, z, slate if (x + z) % 2 == 0 else pol_slate)
                continue

            # 4) Outer bronze astrolabe medallion ring (6.35 < r <= 7.35)
            if r <= 7.35:
                b.put(x, DECK_Y, z, raw_gold if (ax == 0 or az == 0 or ax == az) else copper)
                continue

            # 5) Crisp outer white stone curb (r >= 16.0)
            if r >= 16.0:
                b.put(x, DECK_Y, z, quartz)
                continue

            # 6) South ceremonial entrance pier around SPAWN_POS (0.5, 65.0, 13.5)
            if on_south_pier and r >= 10.6:
                if ax == 2:
                    b.put(x, DECK_Y, z, copper if z % 2 == 0 else quartz)
                elif ax == 0 and z in (11, 15):
                    b.put(x, DECK_Y - 1, z, sea_lantern)
                    b.put(x, DECK_Y, z, cyan_glass)
                else:
                    b.put(x, DECK_Y, z, pale_stone(x, z))
                continue

            # 7) 4 Diagonal stone walkways with emerald-jade spine & teal diamond accents
            if on_diag_walk and r >= 10.6:
                if ax == az:
                    if 13 <= ax <= 14:
                        b.put(x, DECK_Y - 1, z, sea_lantern)
                        b.put(x, DECK_Y, z, cyan_glass)
                    else:
                        b.put(x, DECK_Y, z, prismarine if ax % 2 == 0 else ox_copper)
                elif abs(ax - az) == 1 and 13 <= max(ax, az) <= 14:
                    # Teal diamond flare at outer diagonal corner
                    b.put(x, DECK_Y, z, prismarine)
                else:
                    b.put(x, DECK_Y, z, pale_stone(x, z))
                continue

            # 8) Middle white stone ring (7.35 < r < 11.2) with luminous emerald-jade inlay channel
            if r < 11.2:
                if 9.15 <= r <= 10.15:
                    if (ax + az) % 4 == 0:
                        b.put(x, DECK_Y - 1, z, sea_lantern)
                        b.put(x, DECK_Y, z, cyan_glass)
                    else:
                        b.put(x, DECK_Y, z, prismarine if (x + z) % 2 == 0 else ox_copper)
                else:
                    b.put(x, DECK_Y, z, pale_stone(x, z))
                continue

            # 9) 4 Cardinal shallow reflective water pools (11.2 <= r < 16.0, between diagonal arms)
            # Ensure crisp stone inner border adjacent to walkways/pier
            if diag_dist <= 2.45 or (z >= 8 and ax == 3):
                b.put(x, DECK_Y, z, quartz)
                continue

            # Pool water block with dark reflective cosmic bed & subtle underglow
            b.put(x, DECK_Y, z, water)
            b.put(x, DECK_Y - 2, z, pol_slate)
            if (x * x + z * z) % 13 == 0:
                b.put(x, DECK_Y - 2, z, sea_lantern)
                b.put(x, DECK_Y - 1, z, blue_glass)
            else:
                b.put(x, DECK_Y - 1, z, dark_pris if (x + z) % 2 == 0 else slate)

    # Ensure ASTROLABE_BASE (0, 65, 0) is a non-air translucent crystal focus lens (required by LobbyWorldChecks)
    b.put(0, 65, 0, cyan_glass)
    # Low cardinal compass nibs around r=3 on Y=65 (keeps (1, 66, 1) and visual astrolabe completely clear)
    for dx, dz in ((3, 0), (-3, 0), (0, 3), (0, -3)):
        b.put(dx, 65, dz, bs("waxed_cut_copper_slab", type="bottom"))

    # Guarantee dry solid ceremonial stone right under SPAWN_POS (0, 64, 13)
    for dx in (-1, 0, 1):
        for dz in (-1, 0, 1):
            b.put(SPAWN_BLOCK[0] + dx, DECK_Y, SPAWN_BLOCK[2] + dz, quartz)
    b.put(0, DECK_Y, 13, calcite)

    # Outer rim stepped underside bevel (Y = 63..62)
    for x in range(-PLATFORM_RADIUS, PLATFORM_RADIUS + 1):
        for z in range(-PLATFORM_RADIUS, PLATFORM_RADIUS + 1):
            r = math.hypot(x, z)
            if 15.6 <= r <= PLATFORM_RADIUS + 0.35:
                b.put(x, DECK_Y - 1, z, quartz if r >= 16.7 else pol_slate)

    # Tapered jagged floating rocky underside cone (Y = 62 down to Y = 39)
    rock_palette = [
        bs("deepslate"),
        bs("cobbled_deepslate"),
        bs("tuff"),
        bs("polished_tuff"),
        bs("blackstone"),
        pol_slate,
    ]
    for wy in range(62, 38, -1):
        t = (62 - wy) / 24.0  # 0 at top -> 1 at tip
        base_r = 16.0 * ((1.0 - t) ** 1.18)
        for x in range(-17, 18):
            for z in range(-17, 18):
                r = math.hypot(x, z)
                if r > base_r + 2.5:
                    continue
                angle = math.atan2(z, x)
                jagged = (
                    1.35 * math.sin(angle * 5.0 + wy * 0.17)
                    + 0.85 * math.cos(angle * 9.0 - wy * 0.23)
                    + 0.60 * _noise2(x * 0.5, z * 0.5)
                ) * (0.35 + 0.65 * t)
                local_r = max(0.0, base_r + jagged)
                if r <= local_r:
                    # Hollow interior deep inside to save block count while keeping solid shell
                    if r < local_r - 2.2 and wy < 61:
                        continue
                    # Subtle luminous cosmic veins tucked in crevices
                    if 48 <= wy <= 58 and r >= local_r - 0.9 and (_hash3(x, wy, z) % 29 == 0):
                        b.put(x, wy, z, sea_lantern)
                    else:
                        idx = _hash3(x, wy, z) % len(rock_palette)
                        b.put(x, wy, z, rock_palette[idx])

    # Iconic South (+Z) Hanging Banner below South rim (x = -2..2, z = 17, y = 63..45)
    navy = bs("blue_terracotta")
    navy_deep = bs("blue_concrete")
    for wy in range(63, 44, -1):
        # Taper to V-tip at bottom 3 blocks
        if wy >= 48:
            half_w = 2
        elif wy == 47:
            half_w = 1
        elif wy == 46:
            half_w = 1
        else:
            half_w = 0
        for dx in range(-half_w, half_w + 1):
            is_border = abs(dx) == half_w or wy == 63 or wy <= 46
            is_center_line = dx == 0 and 49 <= wy <= 60
            if is_border:
                blk = raw_gold if (wy in (63, 55, 45) or (abs(dx) == 2 and wy % 4 == 0)) else copper
            elif is_center_line:
                blk = raw_gold if wy in (60, 54, 49) else copper
            else:
                blk = navy_deep if (wy + dx) % 2 == 0 else navy
            b.put(dx, wy, 17, blk)
            # Subtle backing so banner has clean depth from side angles
            if wy >= 59 and abs(dx) <= 1:
                b.put(dx, wy, 16, pol_slate)

    # Drifting floating stone shards around the lower circular platform rim
    shards = [
        (-19, 60, 9, 2), (-18, 56, -8, 2), (19, 59, 8, 2), (18, 55, -10, 2),
        (-10, 57, 18, 2), (10, 58, 18, 2), (-12, 54, -17, 2), (11, 56, -18, 2),
        (-16, 62, 14, 1), (16, 61, 14, 1), (-15, 62, -14, 1), (15, 61, -15, 1),
    ]
    for sx, sy, sz, sz_rad in shards:
        for dx in range(-sz_rad + 1, sz_rad):
            for dz in range(-sz_rad + 1, sz_rad):
                if abs(dx) + abs(dz) <= sz_rad:
                    b.put(sx + dx, sy, sz + dz, quartz if dx == 0 and dz == 0 else bs("deepslate"))
                    if abs(dx) + abs(dz) == 0:
                        b.put(sx, sy - 1, sz, bs("tuff"))


# ---------------------------------------------------------------------------
# 2. Four Diagonal Cross Broken Bridges & Anchor Pads
# ---------------------------------------------------------------------------
def build_diagonal_bridges(b: LobbyBuilder) -> None:
    quartz = bs("smooth_quartz")
    calcite = bs("calcite")
    diorite = bs("polished_diorite")
    quartz_slab_top = bs("smooth_quartz_slab", type="top")
    slate = bs("deepslate_tiles")
    pol_slate = bs("polished_deepslate")
    copper = bs("waxed_cut_copper")
    copper_blk = bs("waxed_copper_block")
    exp_copper = bs("waxed_exposed_copper")
    copper_grate = bs("waxed_copper_grate")
    prismarine = bs("prismarine_bricks")
    sea_lantern = bs("sea_lantern")
    cyan_glass = bs("cyan_stained_glass")
    purple_glass = bs("purple_stained_glass")
    amethyst = bs("amethyst_block")
    iron_bars = bs("iron_bars")
    lantern = bs("lantern", hanging="false")
    slate_wall = bs("deepslate_tile_wall")
    pol_slate_wall = bs("polished_deepslate_wall")

    def stone_var(x: int, z: int) -> BlockState:
        h = _hash3(x, DECK_Y, z) % 7
        if h == 0:
            return calcite
        if h == 1:
            return diorite
        return quartz

    def add_shard(cx: int, cy: int, cz: int, top: BlockState = quartz) -> None:
        b.put(cx, cy, cz, top)
        b.put(cx, cy - 1, cz, bs("tuff"))

    # --- Helper for pale stone broken bridges (SW, SE, NW) ---
    def build_stone_bridge(sx: int, sz: int, inlay: BlockState, border: BlockState) -> None:
        # Bridge spine from step 12 (attached to rim) to step 21 (anchor center)
        for step in range(12, 22):
            bx, bz = sx * step, sz * step
            for p in range(-2, 3):
                for off_x, off_z in ((0, 0), (sx, 0), (0, sz)):
                    wx = bx + p * (-sz) + off_x
                    wz = bz + p * sx + off_z
                    lat = abs((wx - bx) * (-sz) + (wz - bz) * sx)
                    if lat > 3:
                        continue
                    if step == 21 and (abs(wx) > 23 or abs(wz) > 23):
                        continue
                    is_center = abs(wx) == abs(wz)
                    if lat == 3:
                        # Weathered broken stepped stone flank teeth matching concept art
                        if (step + p) % 2 == 0 and 13 <= step <= 20:
                            b.put(wx, DECK_Y, wz, quartz_slab_top)
                            b.put(wx, DECK_Y - 1, wz, diorite)
                    else:
                        blk = inlay if is_center else (border if lat == 2 and step % 2 == 0 else stone_var(wx, wz))
                        b.put(wx, DECK_Y, wz, blk)
                        b.put(wx, DECK_Y - 1, wz, pol_slate if is_center else diorite)
                        if lat <= 1 and step % 2 == 0:
                            b.put(wx, DECK_Y - 2, wz, bs("deepslate"))

    # 2A. SW Bridge & Training Ground Pad (-21, 64, 21)
    build_stone_bridge(-1, 1, prismarine, copper)
    ax, az = -21, 21
    for dx in range(-3, 4):
        for dz in range(-3, 4):
            if abs(dx) == 3 and abs(dz) == 3:
                continue
            wx, wz = ax + dx, az + dz
            dist = max(abs(dx), abs(dz))
            if dx == 0 and dz == 0:
                b.put(wx, DECK_Y - 1, wz, sea_lantern)
                b.put(wx, DECK_Y, wz, cyan_glass)
            elif dist == 1:
                b.put(wx, DECK_Y - 1, wz, sea_lantern)
                b.put(wx, DECK_Y, wz, cyan_glass if (dx == 0 or dz == 0) else copper)
            elif dist == 2:
                b.put(wx, DECK_Y, wz, prismarine if (dx == 0 or dz == 0) else stone_var(wx, wz))
                b.put(wx, DECK_Y - 1, wz, pol_slate)
            else:
                b.put(wx, DECK_Y, wz, copper if (dx + dz) % 2 == 0 else quartz)
                b.put(wx, DECK_Y - 1, wz, pol_slate)
            if dist <= 2:
                b.put(wx, DECK_Y - 2, wz, bs("deepslate"))
    # Low warm corner bollards on SW pad (leaving >=4 headroom at center 3x3)
    for dx, dz in ((-3, 1), (-1, 3), (-3, -1), (1, 3)):
        b.put(ax + dx, DECK_Y + 1, az + dz, slate_wall)
    b.put(ax - 3, DECK_Y + 2, az + 1, lantern)
    b.put(ax - 1, DECK_Y + 2, az + 3, lantern)
    # Floating stone shards near SW bridge
    add_shard(-17, 62, 22, quartz)
    add_shard(-23, 61, 17, diorite)
    add_shard(-25, 62, 23, quartz)

    # 2B. SE Bridge & Character Compendium Pad (21, 64, 21)
    build_stone_bridge(1, 1, amethyst, prismarine)
    ax, az = 21, 21
    for dx in range(-3, 4):
        for dz in range(-3, 4):
            if abs(dx) == 3 and abs(dz) == 3:
                continue
            wx, wz = ax + dx, az + dz
            dist = max(abs(dx), abs(dz))
            if dx == 0 and dz == 0:
                b.put(wx, DECK_Y - 1, wz, sea_lantern)
                b.put(wx, DECK_Y, wz, purple_glass)
            elif dist == 1:
                b.put(wx, DECK_Y - 1, wz, sea_lantern)
                b.put(wx, DECK_Y, wz, amethyst if abs(dx) + abs(dz) == 1 else cyan_glass)
            elif dist == 2:
                b.put(wx, DECK_Y, wz, stone_var(wx, wz))
                b.put(wx, DECK_Y - 1, wz, pol_slate)
            else:
                b.put(wx, DECK_Y, wz, quartz if (dx + dz) % 2 == 0 else diorite)
                b.put(wx, DECK_Y - 1, wz, pol_slate)
            if dist <= 2:
                b.put(wx, DECK_Y - 2, wz, bs("deepslate"))
    # Subtle compendium corner pedestals
    for dx, dz in ((3, 1), (1, 3)):
        b.put(ax + dx, DECK_Y + 1, az + dz, bs("chiseled_quartz_block"))
        b.put(ax + dx, DECK_Y + 2, az + dz, lantern)
    # Floating weathered rock shards around SE bridge
    add_shard(17, 62, 22, quartz)
    add_shard(24, 61, 18, diorite)
    add_shard(25, 62, 24, quartz)

    # 2C. NW Bridge & Iconic Twin Tall Weathered Stone Monolith Pillars (-21, 64, -21)
    build_stone_bridge(-1, -1, prismarine, diorite)
    ax, az = -21, -21
    for dx in range(-3, 4):
        for dz in range(-3, 4):
            if abs(dx) == 3 and abs(dz) == 3:
                continue
            wx, wz = ax + dx, az + dz
            dist = max(abs(dx), abs(dz))
            b.put(wx, DECK_Y, wz, quartz if dist <= 1 else stone_var(wx, wz))
            b.put(wx, DECK_Y - 1, wz, pol_slate)
            if dist <= 2:
                b.put(wx, DECK_Y - 2, wz, bs("deepslate"))
            if dist <= 1:
                b.put(wx, DECK_Y - 3, wz, bs("tuff"))
    # Twin weathered stone monolith pillars at far NW outer flank (clear of (-21, 65..68, -21)!)
    # Pillar 1: taller (13 blocks high), centered at (-24, -20..-21)
    pillar_specs = [
        (-24, -20, 13),  # West-facing monolith
        (-20, -24, 11),  # North-facing monolith
    ]
    for px, pz, height in pillar_specs:
        # Solid pedestal foot extending down to Y=61
        for dx in (0, 1):
            for dz in (0, 1):
                wx = px - dx if px < -22 else px + dx
                wz = pz - dz if pz < -22 else pz + dz
                # Keep inside [-25..-19] so distance to Xianxia rift (>=10 blocks) stays huge
                wx = max(-24, min(-19, wx))
                wz = max(-24, min(-19, wz))
                for wy in range(DECK_Y - 2, DECK_Y + 2):
                    b.put(wx, wy, wz, pol_slate if wy < DECK_Y else diorite)
        # Tall weathered shaft
        for dy in range(1, height + 1):
            wy = DECK_Y + dy
            if dy == 1:
                blk = pol_slate
            elif dy == height:
                blk = bs("polished_diorite_slab", type="bottom")
            elif dy % 4 == 0:
                blk = bs("stone_bricks")
            elif dy % 3 == 0:
                blk = calcite
            else:
                blk = quartz
            b.put(px, wy, pz, blk)
            # Weathered side buttress on lower/mid sections
            sx_off = 1 if px == -24 else 0
            sz_off = 1 if pz == -24 else 0
            if dy <= height - 3:
                b.put(px + sx_off, wy, pz + sz_off, diorite if dy % 2 == 0 else quartz)
            elif dy == height - 2:
                b.put(px + sx_off, wy, pz + sz_off, bs("smooth_quartz_slab", type="bottom"))
    # Floating stone shards around NW causeway
    add_shard(-16, 62, -21, quartz)
    add_shard(-22, 60, -16, diorite)
    add_shard(-18, 66, -15, quartz)

    # 2D. NE Industrial Bronze/Iron-Railed Steampunk Trestle Bridge (21, 64, -21)
    # Runs along (+1, -1) diagonal from step 12 to step 22, stopping cleanly at max x=23, min z=-23
    for step in range(12, 23):
        bx, bz = step, -step
        for p in range(-2, 3):
            for off_x, off_z in ((0, 0), (1, 0), (0, -1)):
                wx = bx + p + off_x
                wz = bz + p + off_z
                if wx > 23 or wz < -23:
                    continue
                lat = abs(wx + wz)  # 0 along centerline (+k, -k)
                if lat > 3:
                    continue
                if lat == 0:
                    b.put(wx, DECK_Y, wz, copper_grate if step % 2 == 0 else copper)
                    b.put(wx, DECK_Y - 1, wz, pol_slate)
                elif lat <= 2:
                    b.put(wx, DECK_Y, wz, slate if (wx + wz + step) % 2 == 0 else exp_copper)
                    b.put(wx, DECK_Y - 1, wz, copper_blk if lat == 2 else pol_slate)
                else:
                    # Industrial iron & copper side railing at lat == 3
                    b.put(wx, DECK_Y, wz, copper)
                    b.put(wx, DECK_Y - 1, wz, pol_slate)
                    if step % 3 == 0:
                        b.put(wx, DECK_Y + 1, wz, pol_slate_wall)
                        b.put(wx, DECK_Y + 2, wz, lantern if step in (15, 21) else bs("waxed_cut_copper_slab", type="bottom"))
                    else:
                        b.put(wx, DECK_Y + 1, wz, iron_bars)
        # Underneath industrial truss support pillars & cross-braces
        if step in (14, 17, 20):
            for dy in range(1, 7):
                b.put(bx + 2, DECK_Y - dy, bz + 2, copper_blk if dy % 2 == 0 else pol_slate)
                b.put(bx - 2, DECK_Y - dy, bz - 2, copper_blk if dy % 2 == 0 else pol_slate)
            for p in range(-1, 2):
                b.put(bx + p, DECK_Y - 3, bz + p, iron_bars)
                b.put(bx + p, DECK_Y - 5, bz + p, copper)

    # Solid NE anchor landing pad centered at (21, 64, -21) within [19..23, -23..-19]
    for dx in range(-2, 3):
        for dz in range(-2, 3):
            wx, wz = 21 + dx, -21 + dz
            if dx == 0 and dz == 0:
                b.put(wx, DECK_Y, wz, copper_blk)
            elif abs(dx) == 2 or abs(dz) == 2:
                b.put(wx, DECK_Y, wz, copper)
            else:
                b.put(wx, DECK_Y, wz, slate)
            b.put(wx, DECK_Y - 1, wz, pol_slate)
            # Clear headroom above 3x3 anchor pad
            if abs(dx) <= 1 and abs(dz) <= 1:
                for hy in range(1, 5):
                    b.clear(wx, DECK_Y + hy, wz)
    # Front viewing safety rail along far NE tip (keeping (21, 65..68, -21) open)
    for wx, wz in ((23, -23), (23, -22), (22, -23)):
        b.put(wx, DECK_Y + 1, wz, iron_bars)
    b.put(23, DECK_Y + 1, -23, pol_slate_wall)
    b.put(23, DECK_Y + 2, -23, lantern)


# ---------------------------------------------------------------------------
# 3. Three Giant Curved Luminous Rift Arcs & Micro-Diorama Worlds
# ---------------------------------------------------------------------------
def build_xianxia_rift(b: LobbyBuilder) -> None:
    """West (-X) golden-warm luminous rift framing emerald karst peaks, clouds & Chinese pavilions."""
    zone = "xianxia_west"
    ochre = bs("ochre_froglight")
    glow = bs("glowstone")
    y_glass = bs("yellow_stained_glass")
    w_glass = bs("white_stained_glass")
    o_glass = bs("orange_stained_glass")
    snow = bs("snow_block")
    calcite = bs("calcite")
    moss = bs("moss_block")
    green_t = bs("green_terracotta")
    lime_t = bs("lime_terracotta")
    ox_cop = bs("waxed_oxidized_copper")
    stone = bs("stone")
    mossy = bs("mossy_stone_bricks")
    spruce_log = bs("spruce_log", axis="y")
    spruce_leaf = bs("spruce_leaves", persistent="true")
    dark_oak = bs("dark_oak_planks")
    dark_slab = bs("dark_oak_slab", type="bottom")
    dark_slab_top = bs("dark_oak_slab", type="top")
    dark_fence = bs("dark_oak_fence")
    sandstone = bs("smooth_sandstone")
    raw_gold = bs("raw_gold_block")
    prismarine = bs("prismarine_bricks")
    lantern = bs("lantern", hanging="true")

    # A) Tall curved warm-gold/cream luminous rift portal arc facing East (+X)
    # Runs vertically from Y=42..93, curving along Z=-15..15, front edge X=-33..-38 (clearance >= 10!)
    for wy in range(42, 94):
        ny = (wy - 68.0) / 26.0  # -1..1
        # Parabolic crescent width shrinks gracefully at top & bottom
        half_z = 14.8 * math.sqrt(max(0.0, 1.0 - 0.72 * ny * ny))
        arc_bow = 2.6 * (1.0 - ny * ny)
        for sign in (-1, 1):
            edge_z = int(round(sign * half_z))
            front_x = int(round(-36.0 + arc_bow - 0.015 * edge_z * edge_z))
            front_x = min(-34, front_x)
            # Multi-layered glowing rim (bright cream-gold core + outer soft golden halo)
            b.put_if_in_bounds(front_x, wy, edge_z, ochre if wy % 2 == 0 else glow, zone=zone)
            b.put_if_in_bounds(front_x + 1, wy, edge_z, w_glass if wy % 3 == 0 else y_glass, zone=zone)
            b.put_if_in_bounds(front_x, wy, edge_z - sign, y_glass, zone=zone)
            b.put_if_in_bounds(front_x - 1, wy, edge_z, o_glass if wy % 2 == 0 else y_glass, zone=zone)
            b.put_if_in_bounds(front_x - 2, wy, edge_z, y_glass, zone=zone)
        # Top & bottom connecting glowing arch caps
        if wy >= 91 or wy <= 44:
            iz_max = int(round(half_z))
            for wz in range(-iz_max, iz_max + 1):
                fx = min(-34, int(round(-36.0 + arc_bow - 0.015 * wz * wz)))
                b.put_if_in_bounds(fx, wy, wz, ochre if (wz + wy) % 2 == 0 else y_glass, zone=zone)
                b.put_if_in_bounds(fx + 1, wy, wz, w_glass, zone=zone)

    # B) Warm sunlit golden sky veil behind the peaks (X = -54)
    for wy in range(56, 92):
        for wz in range(-12, 13):
            if math.hypot((wy - 74) * 0.65, wz) <= 13.5:
                if wy >= 80:
                    blk = ochre if (wy + wz) % 4 == 0 else w_glass
                elif wy >= 68:
                    blk = y_glass if (wy + wz) % 3 != 0 else w_glass
                else:
                    blk = o_glass if (wy + wz) % 3 == 0 else y_glass
                b.put_if_in_bounds(-54, wy, wz, blk, zone=zone)

    # C) Swirling white-gold cloud sea (Y = 48..62)
    for wx in range(-53, -36):
        for wz in range(-13, 14):
            dist_from_edge = math.hypot((wx + 45) * 0.85, wz * 0.85)
            if dist_from_edge > 12.0:
                continue
            wave = 3.2 * _noise2(wx * 0.45, wz * 0.45)
            top_y = int(round(58.0 + wave - 0.15 * dist_from_edge))
            bot_y = int(round(51.0 + 0.5 * wave))
            for wy in range(max(47, bot_y), min(64, top_y) + 1):
                if wy == top_y:
                    blk = snow if (wx + wz) % 3 == 0 else w_glass
                elif wy >= top_y - 1:
                    blk = w_glass if (wx + wy + wz) % 2 == 0 else calcite
                elif wy == bot_y:
                    blk = y_glass if (wx + wz) % 3 != 0 else ochre
                else:
                    blk = w_glass if (wx + wy) % 2 == 0 else y_glass
                b.put_if_in_bounds(wx, wy, wz, blk, zone=zone)

    # D) Towering emerald karst mountain peaks (3 staggered dramatic peaks)
    peaks = [
        # (cx, cz, base_y, peak_y, rx, rz)
        (-47, -5, 48, 82, 5.5, 5.0),   # High North-West Hero Peak (crowned by Grand Pavilion)
        (-41, 6, 49, 71, 4.8, 4.5),    # Mid South-East Cliff (secondary pavilion)
        (-51, 5, 52, 81, 4.2, 4.2),    # Distant misty backdrop peak
        (-43, -10, 50, 74, 3.6, 3.4),  # North flanking crag
    ]
    for cx, cz, by, py, rx, rz in peaks:
        h_span = py - by
        for wy in range(by, py + 1):
            t = (wy - by) / max(1, h_span)
            # Steep karst spire taper with flat summit terrace on top 2 layers
            scale = max(0.32, (1.0 - t) ** 0.72) if t < 0.92 else 0.45
            rad_x = rx * scale
            rad_z = rz * scale
            for wx in range(int(cx - rad_x - 2), int(cx + rad_x + 3)):
                for wz in range(int(cz - rad_z - 2), int(cz + rad_z + 3)):
                    if wx > -36:
                        continue
                    nx = (wx - cx) / max(0.6, rad_x)
                    nz = (wz - cz) / max(0.6, rad_z)
                    crag = 0.22 * math.sin(wx * 0.9 + wy * 0.4) + 0.18 * math.cos(wz * 0.8 - wy * 0.3)
                    d = math.hypot(nx, nz) + crag
                    if d <= 1.0:
                        if wy >= py - 1:
                            blk = moss if (wx + wz) % 2 == 0 else green_t
                        elif d > 0.72 and wy > by + 8:
                            h = _hash3(wx, wy, wz) % 5
                            blk = [moss, green_t, ox_cop, mossy, lime_t][h]
                        else:
                            blk = stone if (wx + wy + wz) % 3 != 0 else mossy
                        b.put_if_in_bounds(wx, wy, wz, blk, zone=zone)

    # E) Multi-tiered traditional Chinese pavilions with upturned eaves & warm glowing interiors
    def build_pavilion(cx: int, base_y: int, cz: int, tiers: int) -> None:
        # Stone foundation terrace
        for dx in range(-2, 3):
            for dz in range(-2, 3):
                b.put_if_in_bounds(cx + dx, base_y, cz + dz, sandstone, zone=zone)
        y = base_y + 1
        for tier in range(tiers):
            rad = 2 if tier == 0 else 1
            # Corner wooden pillars + warm lantern interior
            for dy in range(2):
                for dx in (-rad, rad):
                    for dz in (-rad, rad):
                        b.put_if_in_bounds(cx + dx, y + dy, cz + dz, dark_fence, zone=zone)
                b.put_if_in_bounds(cx, y + dy, cz, ochre if dy == 0 else y_glass, zone=zone)
                if rad == 2:
                    for ox, oz in ((1, 0), (-1, 0), (0, 1), (0, -1)):
                        b.put_if_in_bounds(cx + ox, y + dy, cz + oz, y_glass if dy == 0 else w_glass, zone=zone)
            # Upturned eaves roof
            roof_y = y + 2
            eave_r = rad + 1
            for dx in range(-eave_r, eave_r + 1):
                for dz in range(-eave_r, eave_r + 1):
                    adx, adz = abs(dx), abs(dz)
                    if adx == eave_r and adz == eave_r:
                        # Upturned corner tip!
                        b.put_if_in_bounds(cx + dx, roof_y + 1, cz + dz, dark_slab, zone=zone)
                        b.put_if_in_bounds(cx + dx, roof_y, cz + dz, dark_slab_top, zone=zone)
                        if tier == 0:
                            b.put_if_in_bounds(cx + dx, roof_y - 1, cz + dz, lantern, zone=zone)
                    elif adx == eave_r or adz == eave_r:
                        b.put_if_in_bounds(cx + dx, roof_y, cz + dz, dark_oak if (dx + dz) % 2 == 0 else prismarine, zone=zone)
                    else:
                        b.put_if_in_bounds(cx + dx, roof_y + 1, cz + dz, prismarine if (adx == 0 or adz == 0) else dark_oak, zone=zone)
            y = roof_y + 2
        # Golden pagoda finial spire
        b.put_if_in_bounds(cx, y, cz, raw_gold, zone=zone)
        b.put_if_in_bounds(cx, y + 1, cz, bs("end_rod", facing="up"), zone=zone)

    build_pavilion(-47, 82, -5, tiers=2)
    build_pavilion(-41, 71, 6, tiers=1)

    # F) Cliffside gnarled Xianxia pine trees
    pines = [(-44, 78, -2), (-49, 81, -9), (-39, 68, 9), (-43, 74, -10)]
    for tx, ty, tz in pines:
        for dy in range(3):
            b.put_if_in_bounds(tx, ty + dy, tz, spruce_log, zone=zone)
        for dx in range(-2, 3):
            for dz in range(-2, 3):
                if abs(dx) + abs(dz) <= 2:
                    b.put_if_in_bounds(tx + dx, ty + 3, tz + dz, spruce_leaf, zone=zone)
                if abs(dx) + abs(dz) <= 1:
                    b.put_if_in_bounds(tx + dx, ty + 4, tz + dz, spruce_leaf, zone=zone)


def build_steampunk_rift(b: LobbyBuilder) -> None:
    """NE (+X, -Z) orange-copper luminous rift framing giant interlocking copper gears & pipes."""
    zone = "steampunk_ne"
    shroom = bs("shroomlight")
    o_glass = bs("orange_stained_glass")
    y_glass = bs("yellow_stained_glass")
    copper_bulb = bs("waxed_copper_bulb", lit="true", powered="false")
    copper = bs("waxed_copper_block")
    cut_copper = bs("waxed_cut_copper")
    exp_copper = bs("waxed_exposed_copper")
    copper_grate = bs("waxed_copper_grate")
    raw_gold = bs("raw_gold_block")
    slate = bs("deepslate_tiles")
    pol_slate = bs("polished_deepslate")
    blackstone = bs("polished_blackstone_bricks")
    iron_bars = bs("iron_bars")
    iron_chain = bs("iron_chain", axis="y")
    glow = bs("glowstone")

    # Local orthonormal basis for NE diagonal:
    # u_hat = (+1, -1) / sqrt(2) (depth outward from center)
    # v_hat = (+1, +1) / sqrt(2) (horizontal tangent across the rift)
    inv_s2 = 1.0 / math.sqrt(2.0)

    def uv_to_xz(u: float, v: float) -> tuple[int, int]:
        wx = int(round((u + v) * inv_s2))
        wz = int(round((-u + v) * inv_s2))
        return wx, wz

    # Helper to guarantee every steampunk block stays safely deep (u >= 44.0 => dist >= 10 from NE bridge!)
    def rift_half_v(wy: int) -> float:
        ny = (wy - 69.0) / 24.0
        return 13.8 * math.sqrt(max(0.0, 1.0 - 0.72 * ny * ny))

    def put_uv(u: float, wy: int, v: float, state: BlockState, clip_portal: bool = False) -> None:
        if u < 43.8:
            return
        if clip_portal:
            if wy < 46 or wy > 92 or abs(v) > rift_half_v(wy) - 0.6:
                return
        wx, wz = uv_to_xz(u, v)
        b.put_if_in_bounds(wx, wy, wz, state, zone=zone)

    # A) Tall curved warm amber-orange luminous rift portal arc facing SW
    # Front rim around u = 45..48, sweeping v in [-14..+14], Y in [45..93]
    for wy in range(45, 94):
        ny = (wy - 69.0) / 24.0
        half_v = 13.8 * math.sqrt(max(0.0, 1.0 - 0.72 * ny * ny))
        arc_bow = 2.2 * (1.0 - ny * ny)
        for sign in (-1, 1):
            ev = sign * half_v
            u_front = max(44.5, 47.0 - arc_bow + 0.014 * ev * ev)
            put_uv(u_front, wy, ev, shroom if wy % 2 == 0 else copper_bulb)
            put_uv(u_front - 0.7, wy, ev, o_glass if wy % 3 != 0 else y_glass)
            put_uv(u_front, wy, ev - sign * 1.1, o_glass)
            put_uv(u_front + 1.0, wy, ev, o_glass if wy % 2 == 0 else y_glass)
        if wy >= 91 or wy <= 47:
            for iv in range(int(-half_v), int(half_v) + 1):
                u_front = max(44.5, 47.0 - arc_bow + 0.014 * iv * iv)
                put_uv(u_front, wy, iv, shroom if (iv + wy) % 2 == 0 else o_glass)

    # B) Giant Interlocking Toothed Copper/Bronze Cogwheels in (v, y) plane facing SW!
    def build_gear(u_center: float, v_center: float, y_center: float, outer_r: float,
                   inner_r: float, hub_r: float, num_teeth: int, num_spokes: int,
                   thickness: int = 2, phase: float = 0.0) -> None:
        r_max = outer_r + 2.5
        for dv in range(int(-r_max) - 1, int(r_max) + 2):
            for dy in range(int(-r_max) - 1, int(r_max) + 2):
                dist = math.hypot(dv, dy)
                if dist > outer_r + 2.2:
                    continue
                ang = math.atan2(dy, dv) + phase
                # Protruding square gear teeth around outer rim
                tooth_wave = math.cos(ang * num_teeth)
                in_tooth = outer_r <= dist <= outer_r + 1.85 and tooth_wave > 0.25
                in_rim = inner_r <= dist <= outer_r
                in_hub = dist <= hub_r
                # Radial spokes connecting hub to rim
                spoke_angle_dist = abs(math.sin(ang * (num_spokes / 2.0))) * dist
                in_spoke = hub_r < dist < inner_r and spoke_angle_dist <= 1.05
                if not (in_tooth or in_rim or in_hub or in_spoke):
                    continue
                wy = int(round(y_center + dy))
                for du in range(thickness):
                    if in_hub and dist <= 1.5:
                        blk = raw_gold if du == 0 else shroom
                    elif in_hub:
                        blk = pol_slate if du == 0 else copper
                    elif in_tooth:
                        blk = cut_copper if (dv + dy) % 2 == 0 else exp_copper
                    elif in_spoke:
                        blk = exp_copper if du == 0 else copper
                    else:
                        # Rich bronze/copper rim bands
                        if abs(dist - (outer_r + inner_r) * 0.5) < 0.7:
                            blk = copper_bulb if (int(abs(dv) + abs(dy)) % 5 == 0) else raw_gold
                        else:
                            blk = copper if (dv + dy + du) % 2 == 0 else cut_copper
                    put_uv(u_center + du * 1.0, wy, v_center + dv, blk, clip_portal=True)

    # Giant primary hero gear (radius 11.5, massive silhouette dominating the NE rift!)
    build_gear(u_center=54.0, v_center=-1.5, y_center=76.0, outer_r=11.0, inner_r=8.2, hub_r=3.0,
               num_teeth=16, num_spokes=6, thickness=2, phase=0.15)
    # Secondary interlocking gear meshing lower-right
    build_gear(u_center=57.0, v_center=8.0, y_center=65.5, outer_r=6.5, inner_r=4.6, hub_r=2.0,
               num_teeth=12, num_spokes=4, thickness=2, phase=0.4)
    # Tertiary upper-left depth gear
    build_gear(u_center=60.5, v_center=-7.0, y_center=81.0, outer_r=6.0, inner_r=4.2, hub_r=1.8,
               num_teeth=10, num_spokes=4, thickness=2, phase=0.2)

    # C) Distant industrial trestle continuation & overhead steel/copper pipe scaffolding
    # Gantry walkway receding into the gears (strictly inside rift at u >= 46.5)
    for iu in range(46, 65):
        for iv in range(-2, 3):
            put_uv(iu, 64, iv + 2.0, copper_grate if abs(iv) <= 1 else copper, clip_portal=True)
            put_uv(iu, 63, iv + 2.0, pol_slate, clip_portal=True)
        if iu % 3 == 0:
            put_uv(iu, 65, 4.0, iron_bars, clip_portal=True)
            put_uv(iu, 65, 0.0, iron_bars, clip_portal=True)
            for dy in range(1, 9):
                put_uv(iu, 64 - dy, 4.0, pol_slate, clip_portal=True)
                put_uv(iu, 64 - dy, 0.0, pol_slate, clip_portal=True)

    # Vertical industrial copper/iron pipes & chains along right/back
    pipe_specs = [(50.0, 8.5, 50, 91), (53.0, 10.5, 52, 91), (59.0, -9.5, 54, 89), (63.0, 4.0, 50, 91)]
    for pu, pv, y0, y1 in pipe_specs:
        for wy in range(y0, y1 + 1):
            blk = copper if wy % 4 != 0 else blackstone
            put_uv(pu, wy, pv, blk, clip_portal=True)
            put_uv(pu + 0.8, wy, pv, exp_copper if wy % 3 == 0 else pol_slate, clip_portal=True)
    # Overhead horizontal beam & hanging chains
    for iv in range(-10, 11):
        put_uv(51.5, 88, iv, blackstone if iv % 2 == 0 else copper, clip_portal=True)
        if iv in (-6, 2, 7):
            for wy in range(81, 88):
                put_uv(51.5, wy, iv, iron_chain, clip_portal=True)

    # D) Warm smoky furnace glow backdrop deep behind the gears (u = 64..66)
    for wy in range(52, 90):
        for iv in range(-10, 11):
            if math.hypot((wy - 71) * 0.7, iv) <= 11.5:
                blk = shroom if (wy + iv) % 5 == 0 else (glow if (wy * iv) % 11 == 0 else o_glass)
                put_uv(65.0, wy, iv, blk)
                if (wy + iv) % 3 == 0:
                    put_uv(63.5, wy, iv, y_glass if wy > 70 else o_glass)


def build_scifi_rift(b: LobbyBuilder) -> None:
    """East (+X) violet-purple & pale-white neon rift framing sleek futuristic spires & energy hoops."""
    zone = "scifi_east"
    amethyst = bs("amethyst_block")
    p_glass = bs("purple_stained_glass")
    m_glass = bs("magenta_stained_glass")
    w_glass = bs("white_stained_glass")
    c_glass = bs("cyan_stained_glass")
    lb_glass = bs("light_blue_stained_glass")
    pearl = bs("pearlescent_froglight")
    sea_lantern = bs("sea_lantern")
    end_rod = bs("end_rod", facing="up")
    quartz = bs("smooth_quartz")
    q_pillar = bs("quartz_pillar", axis="y")
    w_conc = bs("white_concrete")
    iron = bs("iron_block")
    slate = bs("deepslate_tiles")
    pol_slate = bs("polished_deepslate")
    tinted = bs("tinted_glass")

    # A) Tall curved vivid violet-purple & pale-white luminous rift portal arc facing West (-X)
    # Front rim around X = 34..38, sweeping Z in [-15..+15], Y in [42..94] (clearance >= 10!)
    for wy in range(42, 95):
        ny = (wy - 68.0) / 26.5
        half_z = 14.8 * math.sqrt(max(0.0, 1.0 - 0.72 * ny * ny))
        arc_bow = 2.6 * (1.0 - ny * ny)
        for sign in (-1, 1):
            edge_z = int(round(sign * half_z))
            front_x = max(34, int(round(36.0 - arc_bow + 0.015 * edge_z * edge_z)))
            b.put_if_in_bounds(front_x, wy, edge_z, amethyst if wy % 3 != 0 else pearl, zone=zone)
            b.put_if_in_bounds(front_x - 1, wy, edge_z, w_glass if wy % 2 == 0 else m_glass, zone=zone)
            b.put_if_in_bounds(front_x, wy, edge_z - sign, p_glass, zone=zone)
            b.put_if_in_bounds(front_x + 1, wy, edge_z, m_glass if wy % 2 == 0 else p_glass, zone=zone)
            b.put_if_in_bounds(front_x + 2, wy, edge_z, p_glass, zone=zone)
        if wy >= 92 or wy <= 44:
            iz_max = int(round(half_z))
            for wz in range(-iz_max, iz_max + 1):
                fx = max(34, int(round(36.0 - arc_bow + 0.015 * wz * wz)))
                b.put_if_in_bounds(fx, wy, wz, pearl if (wz + wy) % 3 == 0 else p_glass, zone=zone)
                b.put_if_in_bounds(fx - 1, wy, wz, w_glass, zone=zone)

    # B) Sleek Tall White-Silver Angular Futuristic Spires with Vertical Neon Strips
    def build_spire(cx: int, cz: int, y_bot: int, y_top: int, rx: int, rz: int, hero: bool = False) -> None:
        h = y_top - y_bot
        for wy in range(y_bot, y_top + 1):
            t = (wy - y_bot) / max(1, h)
            # Crisp angular architectural step-ins
            step_scale = 1.0 if t < 0.35 else (0.78 if t < 0.68 else (0.52 if t < 0.88 else 0.25))
            cur_rx = max(1, int(round(rx * step_scale)))
            cur_rz = max(1, int(round(rz * step_scale)))
            for dx in range(-cur_rx, cur_rx + 1):
                for dz in range(-cur_rz, cur_rz + 1):
                    # Chamfered diamond-hex futuristic profile
                    if cur_rx >= 2 and cur_rz >= 2 and abs(dx) == cur_rx and abs(dz) == cur_rz:
                        continue
                    wx, wz = cx + dx, cz + dz
                    # Twin vertical split fin at the top of the hero spire (matches concept art!)
                    if hero and t >= 0.72 and dz == 0 and dx <= 0:
                        if wy % 3 == 0:
                            b.put_if_in_bounds(wx, wy, wz, end_rod, zone=zone)
                        continue
                    # Vertical neon channel slicing straight up the West-facing front facade!
                    if dx == -cur_rx and dz == 0 and t < 0.86:
                        b.put_if_in_bounds(wx, wy, wz, sea_lantern if wy % 2 == 0 else c_glass, zone=zone)
                    elif dx == -cur_rx and abs(dz) == 1 and t < 0.70:
                        b.put_if_in_bounds(wx, wy, wz, p_glass if wy % 4 == 0 else pol_slate, zone=zone)
                    elif abs(dx) == cur_rx or abs(dz) == cur_rz:
                        # Sleek white-silver cladding with horizontal dark tech seams
                        if wy % 7 == 0:
                            blk = slate if (dx + dz) % 2 == 0 else tinted
                        elif dx == -cur_rx:
                            blk = quartz if wy % 2 == 0 else w_conc
                        else:
                            blk = q_pillar if (wx + wz) % 2 == 0 else iron
                        b.put_if_in_bounds(wx, wy, wz, blk, zone=zone)
                    else:
                        # Only fill interior every few layers / core for clean weight
                        if wy % 5 == 0 or (dx == 0 and dz == 0):
                            b.put_if_in_bounds(wx, wy, wz, pol_slate, zone=zone)
        # Crown antenna needle
        if hero:
            for wy in range(y_top + 1, min(95, y_top + 4)):
                b.put_if_in_bounds(cx, wy, cz - 1, quartz, zone=zone)
                b.put_if_in_bounds(cx, wy, cz + 1, end_rod if wy == y_top + 3 else iron, zone=zone)
        else:
            b.put_if_in_bounds(cx, min(94, y_top + 1), cz, end_rod, zone=zone)

    # Main Hero Futuristic Spire + two flanking skyline spires (clipped neatly inside portal tear)
    build_spire(cx=45, cz=1, y_bot=45, y_top=90, rx=4, rz=4, hero=True)
    build_spire(cx=49, cz=-8, y_bot=48, y_top=84, rx=3, rz=3, hero=False)
    build_spire(cx=49, cz=9, y_bot=48, y_top=82, rx=3, rz=3, hero=False)
    build_spire(cx=52, cz=-3, y_bot=50, y_top=87, rx=2, rz=3, hero=False)

    # C) Floating Translucent Cyan & Purple Holographic Energy Hoops orbiting the main spire!
    hoops = [
        # (cx, cy, cz, radius, tilt_z, glass_primary, glass_accent)
        (45.0, 62.0, 1.0, 8.2, 0.14, p_glass, m_glass),
        (45.0, 71.5, 1.0, 7.6, -0.16, c_glass, lb_glass),
        (45.0, 80.5, 1.0, 6.4, 0.12, m_glass, c_glass),
    ]
    for hcx, hcy, hcz, hrad, tilt, g1, g2 in hoops:
        steps = 72
        for i in range(steps):
            ang = 2.0 * math.pi * i / steps
            wx = int(round(hcx + hrad * math.cos(ang)))
            wz = int(round(hcz + hrad * math.sin(ang)))
            wy = int(round(hcy + hrad * math.sin(ang) * tilt))
            if wx < 36 or wx > 54 or abs(wz) > 15:
                continue
            if i % 12 == 0:
                blk = sea_lantern
            elif i % 3 == 0:
                blk = g2
            else:
                blk = g1
            b.put_if_empty(wx, wy, wz, blk, zone=zone)

    # D) Deep violet cosmic horizon panel behind skyline (X = 54)
    for wy in range(48, 92):
        for wz in range(-13, 14):
            if math.hypot((wy - 70) * 0.65, wz) <= 13.8:
                blk = amethyst if (wy + wz) % 6 == 0 else (p_glass if (wy + wz) % 2 == 0 else m_glass)
                b.put_if_empty(54, wy, wz, blk, zone=zone)


# ---------------------------------------------------------------------------
# Pure-Python NBT Serializer & Round-Trip Parser (No External Dependencies)
# ---------------------------------------------------------------------------
def _nbt_str(s: str) -> bytes:
    enc = s.encode("utf-8")
    return struct.pack(">H", len(enc)) + enc


def _nbt_tag(tag_type: int, name: str, payload: bytes) -> bytes:
    return bytes([tag_type]) + _nbt_str(name) + payload


def _nbt_int(v: int) -> bytes:
    return struct.pack(">i", v)


def _nbt_list(elem_type: int, items: list[bytes]) -> bytes:
    return bytes([elem_type]) + _nbt_int(len(items)) + b"".join(items)


def serialize_structure_nbt(blocks: dict[tuple[int, int, int], BlockState]) -> bytes:
    palette_states = sorted(set(blocks.values()))
    palette_idx = {st: i for i, st in enumerate(palette_states)}

    palette_entries: list[bytes] = []
    for name, props in palette_states:
        # MC 26.3 (DataVersion 5023) native NbtUtils.writeBlockState schema uses "id" and "properties"
        entry = _nbt_tag(8, "id", _nbt_str(name))
        if props:
            prop_body = b"".join(_nbt_tag(8, k, _nbt_str(v)) for k, v in props) + bytes([0])
            entry += _nbt_tag(10, "properties", prop_body)
        entry += bytes([0])
        palette_entries.append(entry)

    block_entries: list[bytes] = []
    for (wx, wy, wz), st in sorted(blocks.items()):
        lx, ly, lz = wx - ORIGIN_X, wy - ORIGIN_Y, wz - ORIGIN_Z
        entry = (
            _nbt_tag(3, "state", _nbt_int(palette_idx[st]))
            + _nbt_tag(9, "pos", _nbt_list(3, [_nbt_int(lx), _nbt_int(ly), _nbt_int(lz)]))
            + bytes([0])
        )
        block_entries.append(entry)

    body = (
        _nbt_tag(9, "size", _nbt_list(3, [_nbt_int(SIZE_X), _nbt_int(SIZE_Y), _nbt_int(SIZE_Z)]))
        + _nbt_tag(9, "palette", _nbt_list(10, palette_entries))
        + _nbt_tag(9, "blocks", _nbt_list(10, block_entries))
        + _nbt_tag(9, "entities", _nbt_list(10, []))
        + _nbt_tag(3, "DataVersion", _nbt_int(DATA_VERSION))
        + bytes([0])
    )
    return gzip.compress(_nbt_tag(10, "", body), mtime=0)


def parse_structure_nbt(raw_gzip: bytes) -> dict[str, Any]:
    data = gzip.decompress(raw_gzip)
    pos = 0

    def read_u8() -> int:
        nonlocal pos
        v = data[pos]
        pos += 1
        return v

    def read_i32() -> int:
        nonlocal pos
        v = struct.unpack_from(">i", data, pos)[0]
        pos += 4
        return v

    def read_str() -> str:
        nonlocal pos
        n = struct.unpack_from(">H", data, pos)[0]
        pos += 2
        s = data[pos:pos + n].decode("utf-8")
        pos += n
        return s

    def read_payload(tag_type: int) -> Any:
        if tag_type == 3:
            return read_i32()
        if tag_type == 8:
            return read_str()
        if tag_type == 9:
            elem_type = read_u8()
            count = read_i32()
            return [read_payload(elem_type) for _ in range(count)]
        if tag_type == 10:
            obj: dict[str, Any] = {}
            while True:
                t = read_u8()
                if t == 0:
                    return obj
                k = read_str()
                obj[k] = read_payload(t)
        raise ValueError(f"Unexpected NBT tag type {tag_type} at offset {pos}")

    root_type = read_u8()
    if root_type != 10:
        raise ValueError(f"Expected root TAG_Compound(10), got {root_type}")
    _root_name = read_str()
    root = read_payload(10)
    if pos != len(data):
        raise ValueError(f"Trailing bytes in NBT: {len(data) - pos}")
    return root


# ---------------------------------------------------------------------------
# Built-in Static Geometry & NBT Self-Checks (Non-Zero Exit on Any Failure)
# ---------------------------------------------------------------------------
def run_self_checks(b: LobbyBuilder, nbt_bytes: bytes) -> dict[str, Any]:
    errors: list[str] = []

    def is_solid_dry(wx: int, wy: int, wz: int) -> bool:
        st = b.get(wx, wy, wz)
        return st is not None and st[0] != "minecraft:air" and st[0] != "minecraft:water"

    def is_air(wx: int, wy: int, wz: int) -> bool:
        st = b.get(wx, wy, wz)
        return st is None or st[0] == "minecraft:air"

    # 1. Bounding box check
    for (wx, wy, wz) in b.blocks:
        if not b.in_bounds(wx, wy, wz):
            errors.append(f"Block out of LobbyMap.SIZE bounds: {(wx, wy, wz)}")
            break

    # 2. Spawn area: dry solid 3x3 floor + >=3 air headroom + clear path toward astrolabe
    sx, sy, sz = SPAWN_BLOCK
    for dx in (-1, 0, 1):
        for dz in (-1, 0, 1):
            if not is_solid_dry(sx + dx, sy, sz + dz):
                errors.append(f"Spawn pad block {(sx + dx, sy, sz + dz)} is not solid dry floor")
            for hy in (1, 2, 3):
                if not is_air(sx + dx, sy + hy, sz + dz):
                    errors.append(f"Spawn headroom blocked at {(sx + dx, sy + hy, sz + dz)}")

    for wz in range(4, sz + 1):
        if not is_solid_dry(0, DECK_Y, wz):
            errors.append(f"Central forward path from spawn missing solid floor at (0, {DECK_Y}, {wz})")
        for hy in (1, 2, 3):
            if not is_air(0, DECK_Y + hy, wz):
                errors.append(f"Central forward path headroom blocked at (0, {DECK_Y + hy}, {wz})")

    # 3. Astrolabe base non-air + sentinel (1, 66, 1) air + visual core clearance
    if b.get(*ASTROLABE_BASE) is None:
        errors.append(f"LobbyMap.ASTROLABE_BASE {ASTROLABE_BASE} must be non-air")
    if not is_air(*SENTINEL_AIR):
        errors.append(f"LobbyWorldChecks sentinel {SENTINEL_AIR} must be air")
    for hy in range(67, 73):
        if not is_air(0, hy, 0):
            errors.append(f"Astrolabe visual space blocked at (0, {hy}, 0)")

    # 4. All 4 diagonal bridge routes and 3x3 anchor pads: solid dry floor + >=3 headroom
    for name, (ax, ay, az) in ANCHORS.items():
        sign_x = -1 if ax < 0 else 1
        sign_z = -1 if az < 0 else 1
        # Diagonal path from inner ring step 5 out to step 21
        for step in range(5, 22):
            px, pz = sign_x * step, sign_z * step
            if not is_solid_dry(px, DECK_Y, pz):
                errors.append(f"Bridge route {name} missing solid floor at {(px, DECK_Y, pz)}")
            for hy in (1, 2, 3):
                if not is_air(px, DECK_Y + hy, pz):
                    errors.append(f"Bridge route {name} headroom blocked at {(px, DECK_Y + hy, pz)}")
        # 3x3 anchor landing pad
        for dx in (-1, 0, 1):
            for dz in (-1, 0, 1):
                if not is_solid_dry(ax + dx, ay, az + dz):
                    errors.append(f"Anchor pad {name} missing solid floor at {(ax + dx, ay, az + dz)}")
                for hy in (1, 2, 3):
                    if not is_air(ax + dx, ay + hy, az + dz):
                        errors.append(f"Anchor pad {name} headroom blocked at {(ax + dx, ay + hy, az + dz)}")

    # 5. Water pool containment check (every water block bounded below & on all 4 sides)
    water_count = 0
    for (wx, wy, wz), st in b.blocks.items():
        if st[0] != "minecraft:water":
            continue
        water_count += 1
        if not is_solid_dry(wx, wy - 1, wz):
            errors.append(f"Water at {(wx, wy, wz)} lacks solid floor underneath")
        for dx, dz in ((1, 0), (-1, 0), (0, 1), (0, -1)):
            nb = b.get(wx + dx, wy, wz + dz)
            if nb is None or nb[0] == "minecraft:air":
                errors.append(f"Water at {(wx, wy, wz)} is uncontained toward {(wx + dx, wy, wz + dz)}")
    if water_count < 80:
        errors.append(f"Expected 4 cardinal shallow water pools (>=80 water blocks), got {water_count}")

    # 6. Exhaustive horizontal Euclidean distance check: EVERY rift block vs EVERY island/bridge block >= 8.0
    island_list = list(b.island_xz)
    min_dist_by_rift: dict[str, float] = {}
    for rift_name, rift_pts in b.rift_xz.items():
        if not rift_pts:
            errors.append(f"Rift {rift_name} has zero blocks")
            continue
        best_d2 = float("inf")
        best_pair = None
        for rx, rz in rift_pts:
            for ix, iz in island_list:
                d2 = (rx - ix) * (rx - ix) + (rz - iz) * (rz - iz)
                if d2 < best_d2:
                    best_d2 = d2
                    best_pair = ((rx, rz), (ix, iz))
        min_d = math.sqrt(best_d2)
        min_dist_by_rift[rift_name] = min_d
        if min_d < MIN_RIFT_CLEARANCE:
            errors.append(
                f"Rift {rift_name} violates >= {MIN_RIFT_CLEARANCE} clearance: "
                f"min_dist={min_d:.2f} between rift{best_pair[0]} and island{best_pair[1]}"
            )

    # 7. Rift visibility / presence near canonical LobbyMap.RIFT_*_CENTER anchors
    for rift_name, (rcx, rcy, rcz) in RIFT_CENTERS.items():
        near = sum(
            1
            for (wx, wy, wz) in b.blocks
            if math.sqrt((wx - rcx) ** 2 + (wy - rcy) ** 2 + (wz - rcz) ** 2) <= 14.0
        )
        if near < 40:
            errors.append(f"Rift {rift_name} has too few blocks ({near}) near canonical center {(rcx, rcy, rcz)}")

    # 8. NBT round-trip parse check
    parsed = parse_structure_nbt(nbt_bytes)
    if parsed.get("size") != [SIZE_X, SIZE_Y, SIZE_Z]:
        errors.append(f"NBT size mismatch: {parsed.get('size')}")
    if parsed.get("DataVersion") != DATA_VERSION:
        errors.append(f"NBT DataVersion mismatch: {parsed.get('DataVersion')}")
    pal = parsed.get("palette", [])
    blks = parsed.get("blocks", [])
    if not pal or not blks or len(blks) != len(b.blocks):
        errors.append(f"NBT palette/blocks mismatch: palette={len(pal)}, blocks={len(blks)}, expected={len(b.blocks)}")
    for entry in pal:
        if not isinstance(entry.get("id"), str) or ":" not in entry["id"]:
            errors.append(f"NBT palette entry missing valid MC 26.3 'id': {entry}")
            break
    for entry in blks:
        lx, ly, lz = entry["pos"]
        st_idx = entry["state"]
        if not (0 <= lx < SIZE_X and 0 <= ly < SIZE_Y and 0 <= lz < SIZE_Z):
            errors.append(f"NBT block out of local bounds: {entry['pos']}")
            break
        if not (0 <= st_idx < len(pal)):
            errors.append(f"NBT block has invalid palette index: {st_idx}")
            break

    if errors:
        print("LOBBY STRUCTURE SELF-CHECK FAILED:", file=sys.stderr)
        for e in errors[:20]:
            print(f"  - {e}", file=sys.stderr)
        if len(errors) > 20:
            print(f"  ... and {len(errors) - 20} more errors", file=sys.stderr)
        sys.exit(1)

    return {
        "blocks": len(b.blocks),
        "palette": len(pal),
        "nbt_bytes": len(nbt_bytes),
        "water_blocks": water_count,
        "min_dist_by_rift": min_dist_by_rift,
        "rift_bounds": b.rift_bounds,
    }


def main() -> None:
    builder = LobbyBuilder()
    build_central_platform(builder)
    build_diagonal_bridges(builder)
    build_xianxia_rift(builder)
    build_steampunk_rift(builder)
    build_scifi_rift(builder)

    nbt_bytes = serialize_structure_nbt(builder.blocks)
    stats = run_self_checks(builder, nbt_bytes)

    out = Path(__file__).resolve().parents[2] / "src/main/resources/data/myriad/structure/lobby.nbt"
    out.parent.mkdir(parents=True, exist_ok=True)
    out.write_bytes(nbt_bytes)

    print(f"Wrote {out}")
    print(
        f"  Stats: {stats['blocks']} blocks, {stats['palette']} palette entries, "
        f"{stats['water_blocks']} water blocks, {stats['nbt_bytes']} bytes gzip NBT"
    )
    for rname, dist in stats["min_dist_by_rift"].items():
        rb = stats["rift_bounds"][rname]
        print(
            f"  Rift {rname}: min_clearance={dist:.2f} blocks (>= {MIN_RIFT_CLEARANCE}), "
            f"bbox=({rb[0]}..{rb[3]}, Y={rb[1]}..{rb[4]}, {rb[2]}..{rb[5]})"
        )
    print("All static geometry and NBT round-trip self-checks PASSED.")


if __name__ == "__main__":
    main()
