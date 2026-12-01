"""Generate the minimal walkable initial myriad:lobby structure template."""
import gzip
import struct
from pathlib import Path

ORIGIN_X, ORIGIN_Y, ORIGIN_Z = -55, 32, -55
SIZE_X, SIZE_Y, SIZE_Z = 110, 64, 110
DECK_Y = 64
PLATFORM_RADIUS = 17
DATA_VERSION = 4900


def nbt_str(s: str) -> bytes:
    b = s.encode("utf-8")
    return struct.pack(">H", len(b)) + b


def nbt_tag(tag_type: int, name: str, payload: bytes) -> bytes:
    return bytes([tag_type]) + nbt_str(name) + payload


def nbt_int(v: int) -> bytes:
    return struct.pack(">i", v)


def nbt_list(elem_type: int, items: list[bytes]) -> bytes:
    return bytes([elem_type]) + nbt_int(len(items)) + b"".join(items)


def main() -> None:
    blocks: dict[tuple[int, int, int], str] = {}

    def put(wx: int, wy: int, wz: int, block: str) -> None:
        lx, ly, lz = wx - ORIGIN_X, wy - ORIGIN_Y, wz - ORIGIN_Z
        assert 0 <= lx < SIZE_X and 0 <= ly < SIZE_Y and 0 <= lz < SIZE_Z, (wx, wy, wz)
        blocks[(lx, ly, lz)] = block

    # Central circular deck (radius 17, diameter 35)
    r2_outer = PLATFORM_RADIUS * PLATFORM_RADIUS
    r2_rim = (PLATFORM_RADIUS - 1.5) ** 2
    for wx in range(-PLATFORM_RADIUS, PLATFORM_RADIUS + 1):
        for wz in range(-PLATFORM_RADIUS, PLATFORM_RADIUS + 1):
            d2 = wx * wx + wz * wz
            if d2 <= r2_outer:
                block = "minecraft:polished_deepslate" if d2 >= r2_rim else "minecraft:smooth_quartz"
                put(wx, DECK_Y, wz, block)

    # Spawn anchor at (0.5, 65.0, 13.5) -> block (0, 64, 13)
    put(0, DECK_Y, 13, "minecraft:gold_block")

    # Central astrolabe pedestal base at (0, 65, 0)
    put(0, DECK_Y, 0, "minecraft:sea_lantern")
    put(0, 65, 0, "minecraft:chiseled_quartz_block")

    # 4 diagonal bridge anchors and connecting walkways
    anchors = [
        (-21, 21, "minecraft:emerald_block"),   # SW Training Ground
        (21, 21, "minecraft:amethyst_block"),   # SE Character Compendium
        (-21, -21, "minecraft:lapis_block"),    # NW Viewing Platform
        (21, -21, "minecraft:copper_block"),    # NE Viewing Platform
    ]
    for ax, az, marker in anchors:
        sx = -1 if ax < 0 else 1
        sz = -1 if az < 0 else 1
        for step in range(11, 22):
            bx, bz = sx * step, sz * step
            for dx in (-1, 0, 1):
                for dz in (-1, 0, 1):
                    if abs(dx) + abs(dz) <= 1:
                        put(bx + dx, DECK_Y, bz + dz, "minecraft:polished_deepslate")
        for dx in range(-2, 3):
            for dz in range(-2, 3):
                is_edge = abs(dx) == 2 or abs(dz) == 2
                put(ax + dx, DECK_Y, az + dz, "minecraft:polished_deepslate" if is_edge else "minecraft:smooth_quartz")
        put(ax, DECK_Y, az, marker)

    palette_names = sorted(set(blocks.values()))
    palette_idx = {name: i for i, name in enumerate(palette_names)}

    palette_entries = [
        nbt_tag(8, "Name", nbt_str(name)) + bytes([0])
        for name in palette_names
    ]
    block_entries = [
        nbt_tag(3, "state", nbt_int(palette_idx[name]))
        + nbt_tag(9, "pos", nbt_list(3, [nbt_int(lx), nbt_int(ly), nbt_int(lz)]))
        + bytes([0])
        for (lx, ly, lz), name in sorted(blocks.items())
    ]

    body = (
        nbt_tag(9, "size", nbt_list(3, [nbt_int(SIZE_X), nbt_int(SIZE_Y), nbt_int(SIZE_Z)]))
        + nbt_tag(9, "palette", nbt_list(10, palette_entries))
        + nbt_tag(9, "blocks", nbt_list(10, block_entries))
        + nbt_tag(9, "entities", nbt_list(10, []))
        + nbt_tag(3, "DataVersion", nbt_int(DATA_VERSION))
        + bytes([0])
    )
    root = nbt_tag(10, "", body)

    out = Path(__file__).resolve().parents[1] / "src/main/resources/data/myriad/structure/lobby.nbt"
    out.parent.mkdir(parents=True, exist_ok=True)
    out.write_bytes(gzip.compress(root))
    print(f"Wrote {out} ({len(blocks)} blocks, {len(palette_names)} palette entries)")


if __name__ == "__main__":
    main()
