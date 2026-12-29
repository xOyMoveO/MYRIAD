"""Small 26.3 Anvil editor for the fixed Cherry arena. Only writes to a new directory."""

import struct
from pathlib import Path
from shutil import copyfile

import nbtlib as nbt
import numpy as np
from package_cherry_flat import OVERWORLD, SECTOR, Terrain, decode, encode, records
from prepare_ai_map import block_name


def unpack(states):
    palette = []
    for state in states["palette"]:
        props = state.get("properties", {}) if isinstance(state, dict) else {}
        palette.append((block_name(state).removeprefix("minecraft:"), tuple(sorted(props.items()))))
    if len(palette) == 1:
        return palette, np.zeros(4096, dtype=np.uint16)
    bits = max(4, (len(palette) - 1).bit_length())
    words = np.asarray(states["data"], dtype=np.uint64)
    shifts = np.arange(64 // bits, dtype=np.uint64) * bits
    cells = (words[:, None] >> shifts).ravel()[:4096] & ((1 << bits) - 1)
    return palette, cells.astype(np.uint16)


def pack(palette, cells):
    # Use block indices in first palette order. Drop entries no longer represented.
    used, ids = np.unique(cells, return_inverse=True)
    tags = nbt.List[nbt.Compound]()
    for index in used:
        name, props = palette[index]
        block = nbt.String("minecraft:" + name)
        tag = (
            {"id": block, "properties": nbt.Compound({k: nbt.String(v) for k, v in props})}
            if props
            else {"": block}
        )
        tags.append(nbt.Compound(tag))
    result = nbt.Compound({"palette": tags})
    if len(tags) > 1:
        bits = max(4, (len(tags) - 1).bit_length())
        stride = 64 // bits
        padded = np.pad(ids.ravel().astype(np.uint64), (0, -ids.size % stride))
        words = padded.reshape(-1, stride) << (np.arange(stride, dtype=np.uint64) * bits)
        result["data"] = nbt.LongArray(np.bitwise_or.reduce(words, axis=1).view(np.int64))
    return result


class ArenaEditor:
    """Maintain lazy section overlays. The original region and external metadata stay read-only."""

    def __init__(self, world: Path):
        self.terrain = Terrain(world)
        self.cache = {}
        self.dirty = set()

    def section(self, key):
        if key not in self.cache:
            cx, cy, cz = key
            section = self.terrain.sections(cx, cz)[cy]
            palette, cells = unpack(section["block_states"])
            self.cache[key] = palette, cells, {entry: i for i, entry in enumerate(palette)}
        return self.cache[key]

    def get(self, x, y, z):
        palette, cells, _ = self.section((x // 16, y // 16, z // 16))
        return palette[cells[((y % 16) * 16 + z % 16) * 16 + x % 16]][0]

    def put(self, x, y, z, name, **props):
        key = (x // 16, y // 16, z // 16)
        palette, cells, mapping = self.section(key)
        index = ((y % 16) * 16 + z % 16) * 16 + x % 16
        item = name, tuple(sorted(props.items()))
        if palette[cells[index]] == item:
            return
        if palette[cells[index]][0] in ("barrel", "blast_furnace"):
            raise ValueError(f"Do not replace a fixture at {(x, y, z)}")
        if item not in mapping:
            mapping[item] = len(palette)
            palette.append(item)
        cells[index] = mapping[item]
        self.dirty.add(key)

    def save(self, dest: Path):
        directory = dest / OVERWORLD / "region"
        directory.mkdir(parents=True, exist_ok=False)
        changed = {(x, z) for x, _, z in self.dirty}
        for path in sorted(self.terrain.region.glob("*.mca")):
            rx, rz = map(int, path.stem.split(".")[1:])
            if not any(x // 32 == rx and z // 32 == rz for x, z in changed):
                copyfile(path, directory / path.name)
                continue
            source = path.read_bytes()
            data = bytearray(source[: 2 * SECTOR])
            for slot, record in records(source):
                x, z = rx * 32 + slot % 32, rz * 32 + slot // 32
                if (x, z) in changed:
                    chunk = decode(record)
                    # Let the game recompute lighting and all four heightmaps on load.
                    chunk.pop("Heightmaps", None)
                    chunk.pop("isLightOn", None)
                    for section in chunk["sections"]:
                        section.pop("BlockLight", None)
                        section.pop("SkyLight", None)
                        key = (x, int(section["Y"]), z)
                        if key in self.dirty:
                            section["block_states"] = pack(*self.cache[key][:2])
                    record = encode(chunk)
                sectors = (len(record) + SECTOR - 1) // SECTOR
                if sectors > 255:
                    raise ValueError("Oversized chunk")
                struct.pack_into(">I", data, 4 * slot, len(data) // SECTOR * 256 + sectors)
                data.extend(record)
                data.extend(bytes(-len(data) % SECTOR))
            (directory / path.name).write_bytes(data)
        return len(changed)
