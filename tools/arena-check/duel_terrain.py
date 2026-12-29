"""Star Dome blockwork, shared by the distribution and the explicit host fixture.

Coordinates are integral block offsets from the centre of the floor at foot height.
The runtime supplies the audience, moving orbits, lighting cues and contracting ring.
"""

import gzip
import json
from collections import defaultdict
from math import atan2, cos, floor, hypot, pi, sin

import nbtlib as nbt
import numpy as np
from cherry_terrain import pack
from package_cherry_flat import OVERWORLD, ROOT
from prepare_ai_map import encoded, region_file

DATA = ROOT / "src/main/resources/data/myriad"
DEFINITION = DATA / "duel/arena.json"
TEMPLATE = DATA / "structure/star_dome.nbt"
SPEC = json.loads(DEFINITION.read_text("utf-8"))
CX, CY, CZ = map(floor, SPEC["center"])
RADIUS = SPEC["radius"]
VERSION = 5023

TEAL = "dark_prismarine"
DARK = "deepslate_tiles"
CUT = "polished_deepslate"
RIB = "chiseled_tuff_bricks"
BRONZE = "waxed_cut_copper"
BRASS = "waxed_exposed_cut_copper"
JADE = "waxed_oxidized_cut_copper"
GOLD = "gold_block"
PEARL = "sea_lantern"
LAMP = "ochre_froglight"
TILE = "smooth_sandstone"
STONE = "smooth_quartz"
ICE = "light_blue_stained_glass"


def disc(radius):
    for x in range(-radius, radius + 1):
        for z in range(-radius, radius + 1):
            if x*x + z*z <= radius*radius:
                yield x, z, hypot(x, z)


def tile(x, z, r):
    """Two concentric bronze bands enclosing an eight-point compass rose."""
    if r == 0:
        return PEARL
    a, b = sorted((abs(x), abs(z)))
    if b <= 7 and a == 0:
        return GOLD if b <= 3 else TEAL
    if r < 7.5:
        if a == b and a < 5:
            return GOLD if a == 4 else JADE
        if a == 1 and b < 4:
            return BRONZE
        if 5.5 < r <= 6.5:
            return BRASS
        return STONE
    if 7.5 <= r < 8.5 or 14.6 < r < 15.5:
        return GOLD if a == 0 or a == b else BRONZE
    if 13.4 < r < 14.1:
        return JADE
    if a == b and b in (7, 8, 12, 13):
        return LAMP if b == 12 else BRASS
    if a == 0 and b in (9, 14, 16, 20, 21):
        return PEARL
    if r >= 22.8:
        return BRASS if r < 23.4 else TEAL
    return "polished_diorite" if (x*x + z*z) % 13 in (0, 3) else STONE


class Dome:
    def __init__(self):
        self.blocks = {}
        self.court()
        self.galleries()
        self.gates()
        self.sky()

    def put(self, x, y, z, name, **properties):
        if not all(0 <= p - start < size for p, start, size in zip((x, y, z), SPEC["origin"], SPEC["size"])):
            raise ValueError(f"Outside template at {(x, y, z)}")
        self.blocks[x, y, z] = name, tuple(sorted(properties.items()))

    def post(self, x, z, low, high, name):
        for y in range(low, high + 1):
            self.put(x, y, z, name)

    def court(self):
        for x, z, r in disc(RADIUS):
            self.put(x, -2, z, DARK)
            self.put(x, -1, z, tile(x, z, r))
            # Raised diagonal shoulders, with a half-step on every approach.
            edge = min(r - 19.5, min(abs(x), abs(z)) - 6)
            if edge > 1.45:
                self.put(x, 0, z, TILE if r < 23 else BRASS)
            elif edge > 0:
                self.put(x, 0, z, "smooth_sandstone_slab", type="bottom", waterlogged="false")
        for a, _, b in SPEC["spawns"]:
            for dx, dz, r in disc(2):
                self.put(a + dx, -1, b + dz, PEARL if r == 0 else BRONZE if r > 1 else JADE)
        for low, high in SPEC["brushes"]:
            for x in range(low[0], high[0] + 1):
                for z in range(low[2], high[2] + 1):
                    self.put(x, -1, z, "moss_block")
                    self.put(x, 0, z, "fern" if (x + z) % 3 == 0 else "short_grass")
        for (x, _, z0), (_, _, z1) in SPEC["walls"]:
            for z in range(z0, z1 + 1):
                edge = z in (z0, z1)
                self.put(x, 0, z, BRASS if edge else DARK)
                self.put(x, 1, z, RIB if edge else JADE if z in (z0 + 2, z1 - 2) else TEAL)
                self.put(x, 2, z, LAMP if edge else BRONZE)
        for px, _, pz in SPEC["pillars"]:
            for dx in range(-1, 2):
                for dz in range(-1, 2):
                    corner = abs(dx) == abs(dz)
                    for h, mat in enumerate((BRASS, CUT, TEAL, BRONZE) if corner else (DARK, RIB, RIB, TEAL)):
                        self.put(px + dx, h, pz + dz, mat)
            self.put(px, 4, pz, PEARL)
            self.put(px, 5, pz, ICE)

    def galleries(self):
        for x, z, r in disc(44):
            if r <= RADIUS:
                continue
            angle = atan2(z, x)
            aisle = abs(x) <= 1
            rib = abs(sin(angle * 12)) * r < 9
            if r < 26:
                self.post(x, z, -3, 3, TEAL)
                self.put(x, -1, z, BRONZE)
                self.put(x, 0, z, CUT)
                self.put(x, 3, z, BRASS)
                if rib:
                    self.post(x, z, 0, 2, RIB)
                    self.put(x, 2, z, LAMP)
                # The server also rejects teleports through this ring, including wall-phasing.
                if r <= 25.5:
                    self.post(x, z, 4, 17, "barrier")
                continue
            if r < 41:
                tier = floor((r - 26) / 5)
                row = floor((r - 26) % 5)
                seat = 4 + tier * 5 + row
                if aisle and r >= 35:
                    seat = 13
                self.post(x, z, seat - 3, seat, DARK)
                self.put(x, seat - 1, z, BRONZE if row == 0 else CUT)
                self.put(x, seat, z, BRASS if aisle else TEAL if row < 4 else JADE)
                if rib and row == 4 and not aisle:
                    self.put(x, seat, z, LAMP)
                if row == 0:
                    self.post(x, z, -4, seat - 4, CUT)
                    self.put(x, -3, z, BRASS)
            else:
                if r > 43:
                    self.post(x, z, -4, 19, DARK if rib else CUT)
                    for y in (-4, 0, 7, 14, 19):
                        self.put(x, y, z, BRASS)
                self.put(x, 18, z, RIB if rib else TEAL)
                self.put(x, 19, z, BRONZE)
                if rib:
                    self.post(x, z, 20, 24, CUT)
                    self.put(x, 23, z, LAMP)
                self.put(x, 25, z, BRASS)
                self.put(x, 26, z, TEAL)
                if 41.8 < r < 43:
                    self.put(x, 27, z, JADE)
        # Roof overhangs, crowns and lamps around the colonnade.
        for i in range(24):
            angle = i * pi / 12
            x, z = round(42*cos(angle)), round(42*sin(angle))
            self.post(x, z, 26, 28, BRONZE)
            self.put(x, 29, z, LAMP)
            self.put(x, 30, z, GOLD)
            if i % 3 == 0:
                self.post(x, z, 31, 32, BRASS)
                self.put(x, 33, z, PEARL)
        for x, z, r in disc(23):
            if abs(r - 22) < .65:
                self.put(x, -3, z, BRASS)
        for x, z, r in disc(41):
            if 23 < r < 40 and (floor(r) % 5 == 0 or abs(sin(atan2(z, x)*8)) < .16):
                self.post(x, z, -5 - floor((40 - r)/6), -2, CUT)
                self.put(x, -6 - floor((40 - r)/6), z, TEAL)

    def gates(self):
        for side, colour, highlight in ((-1, "blue", "light_blue"), (1, "red", "orange")):
            roof, flag = colour + "_concrete", colour + "_wool"
            for z in range(-8, 9):
                # No holes in the arena wall. A glazed recess fills the arch.
                inset = abs(z)
                x = side * (25 if inset == 0 else 24)
                height = 9 - max(0, inset - 1)
                if inset <= 3:
                    self.post(x, z, 1, height - 1, highlight + "_stained_glass")
                    self.put(x, height, z, BRONZE)
                elif inset <= 5:
                    self.post(x, z, 0, 10, TEAL if inset == 5 else BRONZE)
                    for y in (1, 4, 9):
                        self.put(x, y, z, RIB)
                    self.put(x, 7, z, LAMP)
                else:
                    self.post(x, z, 4 + (inset == 7), 12, flag)
                    self.put(x, 11, z, BRONZE)
                    if inset == 7:
                        self.put(x, 8, z, GOLD)
                        self.put(x, 9, z, LAMP)
                for outward in range(0, 5):
                    y = 10 + min(outward, 4 - outward) + max(0, inset - 6)
                    self.put(x + side * outward, y, z, BRASS)
                    self.put(x + side * outward, y + 1, z, roof)
                    if inset <= 5:
                        self.put(x + side * outward, y + 3, z, BRONZE if inset == 5 else roof)
                if inset in (0, 5, 8):
                    self.put(x + 2 * side, 16, z, GOLD)
            self.put(25 * side, 10, 0, LAMP)
            self.put(25 * side, 11, 0, GOLD)

    def sky(self):
        # Hollow central crystal, lit core, four bevelled shoulders.
        for y in range(19, 29):
            width = min(3, (y - 18) * .7, (29 - y) * .7)
            for x, z, r in disc(3):
                if r <= width:
                    mat = PEARL if r < .5 else ICE if r + .8 >= width else "cyan_stained_glass"
                    self.put(x, y, z, mat)
        for radius, tilt, phase in ((42, 8, 0), (56, -11, .85)):
            for i in range(1080):
                if i % 135 >= 104:
                    continue
                a = i * pi / 540
                y = round(35 + tilt * sin(a + phase))
                x, z = round(radius * cos(a)), round(radius * sin(a))
                self.put(x, y, z, LAMP if i % 27 < 4 else BRONZE)
                if i % 135 < 5:
                    self.put(x, y + 1, z, GOLD)
                    self.put(x, y - 1, z, BRASS)
        # The eight suspended pavilions are scenery only. Their terrain is disjoint from the seats.
        for i in range(8):
            angle = pi/8 + i * pi/4
            x, z = round(70*cos(angle)), round(70*sin(angle))
            y = 20 + (i % 3)*5
            for dx, dz, r in disc(7):
                d = int((7 - r) * 1.6) + ((dx*7 + dz*17) % 4)
                self.post(x + dx, z + dz, y - d, y - 1, "tuff" if d % 2 else CUT)
                self.put(x + dx, y, z + dz, "moss_block" if r > 4 else TILE)
                if r < 6:
                    eave = min(3, max(abs(dx), abs(dz)) // 2)
                    self.put(x + dx, y + 8 - eave, z + dz, BRASS if r > 5 else TEAL)
                if abs(dx) == 3 and abs(dz) == 3:
                    self.post(x + dx, z + dz, y + 1, y + 6, DARK)
                    self.put(x + dx, y + 5, z + dz, LAMP)
            self.post(x, z, y + 9, y + 10, GOLD)
            self.put(x, y + 11, z, PEARL)
            self.post(x + 5, z, y + 1, y + 3, "cherry_log")
            for dx, dz, r in disc(3):
                self.put(x + dx + 5, y + (5 if r < 2 else 4), z + dz, "cherry_leaves",
                         persistent="true", distance="1", waterlogged="false")
            for k in range(3):
                xx, zz = x - 10 - k*2, z + k*4
                self.post(xx, zz, y - 2 - k, y, CUT)
                self.put(xx, y + 1, zz, JADE)


def structure(blocks):
    palette = {}
    entries = []
    for (x, y, z), state in sorted(blocks.items(), key=lambda item: (item[0][1], item[0][2], item[0][0])):
        index = palette.setdefault(state, len(palette))
        pos = [v - offset for v, offset in zip((x, y, z), SPEC["origin"])]
        entries.append(nbt.Compound({"pos": nbt.List[nbt.Int](pos), "state": nbt.Int(index)}))
    states = []
    for name, props in palette:
        tag = nbt.Compound({"id": nbt.String("minecraft:" + name)})
        if props:
            tag["properties"] = nbt.Compound({key: nbt.String(value) for key, value in props})
        states.append(tag)
    data = nbt.File({"DataVersion": nbt.Int(VERSION), "size": nbt.List[nbt.Int](SPEC["size"]),
                     "palette": nbt.List[nbt.Compound](states), "blocks": nbt.List[nbt.Compound](entries),
                     "entities": nbt.List[nbt.Compound]()})
    return gzip.compress(encoded(data), mtime=0)


def regions(blocks):
    """Only the four distant Anvil regions. No terrain template or player save is copied."""
    chunks = defaultdict(lambda: defaultdict(list))
    for (x, y, z), state in blocks.items():
        wx, wy, wz = x + CX, y + CY, z + CZ
        chunks[wx // 16, wz // 16][wy // 16].append(((wy % 16 * 16 + wz % 16)*16 + wx % 16, state))
    groups = defaultdict(list)
    for (cx, cz), column in sorted(chunks.items()):
        sections = nbt.List[nbt.Compound]()
        for cy in range(-4, 20):
            palette = {("air", ()): 0}
            cells = np.zeros(4096, dtype=np.uint16)
            for index, state in column.get(cy, ()):
                cells[index] = palette.setdefault(state, len(palette))
            biome = nbt.Compound({"palette": nbt.List[nbt.String](["minecraft:plains"])})
            sections.append(nbt.Compound({"Y": nbt.Byte(cy), "block_states": pack(list(palette), cells),
                                          "biomes": biome}))
        chunk = nbt.File({"DataVersion": nbt.Int(VERSION), "Status": nbt.String("minecraft:full"),
                          "xPos": nbt.Int(cx), "yPos": nbt.Int(-4), "zPos": nbt.Int(cz),
                          "sections": sections})
        groups[cx // 32, cz // 32].append((cz % 32 * 32 + cx % 32, encoded(chunk)))
    return {(OVERWORLD / f"region/r.{x}.{z}.mca").as_posix(): bytes(region_file(rows))
            for (x, z), rows in sorted(groups.items())}
