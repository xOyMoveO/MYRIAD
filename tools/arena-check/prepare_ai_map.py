# /// script
# requires-python = ">=3.10"
# dependencies = ["nbtlib==2.0.4"]
# ///
"""Prepare a supplied Cherry 3v3 arena for one isolated AI match, benefit, frontline or lane route test.

Only read six configuration files and terrain chunks from the overworld region directory.
Never start a game, load level.dat or carry over entities, containers, commands, scheduled
ticks, data packs, custom player data or match checkpoints. Standard output is one JSON object.
"""

import argparse
from collections import defaultdict
import hashlib
from io import BytesIO
import json
from pathlib import Path
import re
import secrets
import struct
import zlib

import nbtlib

from package_cherry_flat import OVERWORLD, ROOT, SECTOR

ARENA = Path("myriad_arenas/3v3")
REGION = OVERWORLD / "region"
CONFIGS = ("myriad_lane_layout", "myriad_minimap", "myriad_match_tempo",
           "myriad_brush_zones", "myriad_vein_spawns", "myriad_monster_spawns")
UNSAFE = {"command_block", "repeating_command_block", "chain_command_block", "structure_block",
          "jigsaw", "test_block", "test_instance_block", "spawner", "trial_spawner"}
MAX_NBT = 8 * 1024 * 1024


def checked(path, parent):
    """Reject symlinks at every path component, including the final leaf."""
    if path.resolve(strict=True) != path or not path.is_relative_to(parent) or not path.is_file():
        raise ValueError(f"Expected a regular non-linked arena input: {path.name}")
    return path


def configs(source):
    result = {}
    for stem in CONFIGS:
        path = checked(source / ARENA / f"{stem}.json", source)
        if path.stat().st_size > 1024 * 1024:
            raise ValueError(f"Unexpected configuration size: {path.name}")
        value = json.loads(path.read_text(encoding="utf-8-sig"))
        if not isinstance(value, dict):
            raise ValueError(f"Invalid configuration: {path.name}")
        result[stem] = value
    return result


def bounds(config):
    lane = config["myriad_lane_layout"]
    corners = config["myriad_minimap"]["corners"]
    if len(corners) != 4 or sorted(p["slot"] for p in corners) != [1, 2, 3, 4]:
        raise ValueError("Four minimap corners required")
    if (lane["enabledLanes"] != ["mid"] or len(lane["paths"]["mid"]) < 2 or
            len(lane["fountains"]) != 2 or len(lane["crystals"]) != 2 or len(lane["towers"]) != 4):
        raise ValueError("Expected the single-lane, two-tower 3v3 layout")
    sites = [*lane["fountains"], *lane["crystals"], *lane["towers"], *lane["paths"]["mid"],
             *config["myriad_monster_spawns"]["points"]]
    if any(type(p[axis]) is not int or not -10_000_000 <= p[axis] <= 10_000_000
           for p in corners + sites for axis in ("x", "y", "z")):
        raise ValueError("Invalid map coordinate")
    xmin, xmax = min(p["x"] for p in corners), max(p["x"] for p in corners)
    zmin, zmax = min(p["z"] for p in corners), max(p["z"] for p in corners)
    if (not 1 <= xmax - xmin <= 360 or not 1 <= zmax - zmin <= 300 or
            any(not (xmin <= p["x"] <= xmax and zmin <= p["z"] <= zmax and -63 <= p["y"] <= 316) for p in sites)):
        raise ValueError("Arena facilities must fit the supported 3v3 map bounds")
    # One extra chunk beyond each map edge covers corner sweeps and the navigable boundary.
    return range(xmin // 16 - 1, xmax // 16 + 2), range(zmin // 16 - 1, zmax // 16 + 2), sites


def read_chunk(stream, cx, cz):
    slot = (cz % 32) * 32 + cx % 32
    stream.seek(slot * 4)
    location, = struct.unpack(">I", stream.read(4))
    first, sectors = location >> 8, location & 255
    if first < 2 or not sectors:
        raise ValueError(f"Missing terrain chunk {(cx, cz)}")
    stream.seek(first * SECTOR)
    size, codec = struct.unpack(">IB", stream.read(5))
    if codec != 2 or not 1 < size <= sectors * SECTOR - 4:
        raise ValueError(f"Expected bounded zlib terrain at {(cx, cz)}")
    decoder = zlib.decompressobj()
    payload = decoder.decompress(stream.read(size - 1), MAX_NBT)
    if not decoder.eof or decoder.unused_data:
        raise ValueError(f"Invalid or oversized terrain at {(cx, cz)}")
    chunk = nbtlib.File.parse(BytesIO(payload))
    if (chunk.get("xPos"), chunk.get("zPos"), chunk.get("Status")) != (cx, cz, "minecraft:full"):
        raise ValueError(f"Wrong position or incomplete terrain at {(cx, cz)}")
    return chunk


def block_name(state):
    if isinstance(state, nbtlib.Compound):
        if set(state) not in ({"id", "properties"}, {""}, {"id"}, {"Name"}, {"Name", "Properties"}):
            raise ValueError("Unexpected block palette payload")
        properties = state.get("properties", state.get("Properties", {}))
        if not isinstance(properties, dict) or any(not isinstance(value, str) for value in properties.values()):
            raise ValueError("Invalid block properties")
        state = state.get("id", state.get("Name", state.get("")))
    if (not isinstance(state, str) or not re.fullmatch("minecraft:[a-z0-9_]+", state)
            or state.split(":")[1] in UNSAFE):
        raise ValueError("Unsupported or executable block in arena terrain")
    return str(state)


def sanitize(chunk):
    # Construct a new tag tree from a tight whitelist. In particular, container blocks keep
    # their geometry but their block-entity tags, inventories and custom actions are omitted.
    sections = nbtlib.List[nbtlib.Compound]()
    for old in chunk["sections"]:
        section = nbtlib.Compound({"Y": nbtlib.Byte(old["Y"])})
        states = old["block_states"]
        for state in states["palette"]:
            block_name(state)
        for name in ("block_states", "biomes"):
            field = old[name]
            if set(field) - {"palette", "data"} or not field["palette"]:
                raise ValueError(f"Unexpected {name} payload")
            if "data" in field and not isinstance(field["data"], nbtlib.LongArray):
                raise ValueError("Invalid palette data")
            if name == "biomes" and any(not isinstance(item, str) for item in field["palette"]):
                raise ValueError("Unsupported biome palette")
            section[name] = field
        sections.append(section)
    if sorted(int(s["Y"]) for s in sections) != list(range(-4, 20)):
        raise ValueError("Expected a complete overworld column")
    return nbtlib.File({"DataVersion": nbtlib.Int(chunk["DataVersion"]), "Status": nbtlib.String("minecraft:full"),
                        "xPos": nbtlib.Int(chunk["xPos"]), "yPos": nbtlib.Int(-4), "zPos": nbtlib.Int(chunk["zPos"]),
                        "sections": sections})


def probe(chunk, site):
    x, y, z = site["x"], site["y"] - 1, site["z"]
    states = next(s["block_states"] for s in chunk["sections"] if s["Y"] == y // 16)
    palette = states["palette"]
    index = 0
    if len(palette) > 1:
        bits = max(4, (len(palette) - 1).bit_length())
        slots = 64 // bits
        cell = (y % 16) * 256 + (z % 16) * 16 + x % 16
        index = (int(states["data"][cell // slots]) >> (cell % slots * bits)) & ((1 << bits) - 1)
    return {"x": x, "y": y, "z": z, "block": block_name(palette[index])}


def encoded(chunk):
    buffer = BytesIO()
    chunk.write(buffer)
    return buffer.getvalue()


def region_file(records):
    out = bytearray(2 * SECTOR)
    for slot, payload in sorted(records):
        compressed = zlib.compress(payload)
        count = (len(compressed) + 5 + SECTOR - 1) // SECTOR
        if count > 255:
            raise ValueError("External chunks are not supported")
        struct.pack_into(">I", out, slot * 4, (len(out) // SECTOR << 8) | count)
        out.extend(struct.pack(">IB", len(compressed) + 1, 2))
        out.extend(compressed)
        out.extend(bytes(-len(out) % SECTOR))
    return out


def prepare(world, inspect=False):
    if world.is_symlink():
        raise ValueError("Choose the actual arena folder")
    source = world.resolve(strict=True)
    base = ROOT / "run-fabric-gametest"
    if base.resolve() != base or base.is_relative_to(source):
        raise ValueError("GameTest output must be isolated from the supplied arena")
    config = configs(source)
    profile = config["myriad_match_tempo"].get("profile")
    if profile not in ("cherry_v3", "cherry_v4", "cloudforge_v1"):
        raise ValueError("Expected cherry_v3, cherry_v4 or cloudforge_v1")
    if profile == "cloudforge_v1" or "cloudforge" in str(config["myriad_minimap"]):
        expected = json.loads((ROOT/"maps/cloudforge/contract.json").read_bytes())
        for key in CONFIGS:
            if expected[key] != config[key]:
                raise ValueError(f"CF-1 contract mismatch in {key}")
    xs, zs, sites = bounds(config)
    probes = defaultdict(list)
    for site in sites:
        probes[site["x"] // 16, site["z"] // 16].append(site)
    checks = []
    identity = hashlib.sha256(b"myriad-overworld-blocks-v1\0")
    files = {}
    for stem, obj in sorted(config.items()):
        data = json.dumps(obj, sort_keys=True, ensure_ascii=False, separators=(",", ":"), allow_nan=False).encode()
        files[ARENA / f"{stem}.json"] = data
        identity.update(stem.encode() + b"\0" + hashlib.sha256(data).digest())
    regions = defaultdict(list)
    for z in zs:
        for x in xs:
            regions[f"r.{x // 32}.{z // 32}.mca"].append((x, z))
    for name, coords in sorted(regions.items()):
        path = checked(source / REGION / name, source)
        output = []
        with path.open("rb") as f:
            for cx, cz in coords:
                chunk = sanitize(read_chunk(f, cx, cz))
                checks.extend(probe(chunk, point) for point in probes[cx, cz])
                payload = encoded(chunk)
                identity.update(hashlib.sha256(payload).digest())
                if not inspect:
                    output.append(((cz % 32) * 32 + cx % 32, payload))
        if not inspect:
            files[REGION / name] = region_file(output)
    key = identity.hexdigest()
    meta = {"scenarioId": "imported-3v3-" + key[:16], "mapSha256": key, "tempo": profile.upper(),
            "chunkCount": len(xs) * len(zs)}
    if profile == "cloudforge_v1" and not inspect:
        expected = json.loads((ROOT/"maps/cloudforge/cloudforge.json").read_bytes())
        if key != expected["mapSha256"]:
            raise ValueError("CF-1 terrain differs from the published closed-gate template")
    if inspect:
        return meta
    run = secrets.token_hex(6)
    directory = base / f"map-{run}"
    directory.mkdir(parents=True, exist_ok=False)
    if (ROOT / ".git").is_file():
        import sys
        sys.path.insert(0, str(ROOT / "tools/fabric"))
        from task_tree import register_run
        register_run(ROOT, directory, run)
    meta.update(runId=run, runDir=directory.relative_to(ROOT).as_posix())
    hashes = {}
    for rel, data in files.items():
        path = directory / "world" / rel
        path.parent.mkdir(parents=True, exist_ok=True)
        with path.open("xb") as f:
            f.write(data)
        hashes[rel.as_posix()] = hashlib.sha256(data).hexdigest()
    manifest = {**meta, "kind": "myriad-ai-terrain-v1", "files": hashes, "probes": checks}
    with (directory / "arena-map.json").open("x", encoding="utf-8") as f:
        json.dump(manifest, f, ensure_ascii=False, indent=2)
    return meta


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--world", required=True, type=Path, help="Explicit 3v3 arena folder. Read only.")
    parser.add_argument("--inspect", action="store_true", help="Print terrain identity only, without creating a world")
    args = parser.parse_args()
    print(json.dumps(prepare(args.world, args.inspect), ensure_ascii=False))


if __name__ == "__main__":
    main()
