"""Build the public Cherry Rift 90% 3v3 save from the validated 26.3 arena."""

import argparse
from collections import Counter
import gzip
from io import BytesIO
import json
from math import ceil, hypot
from pathlib import Path
from zipfile import ZIP_DEFLATED, ZipFile, ZipInfo

import nbtlib

from package_cherry_flat import EMPTY, OVERWORLD, ROOT, WIDTHS, Terrain, decode, records, xyz

ARENA = Path("myriad_arenas/3v3")
MAP = "myriad_minimap.json"
CALIBRATION = ROOT / "maps/cherry-rift-frontline/3v3-scaled" / ARENA / MAP
SAVE_NAME = "Cherry_Rift_3v3_90pct"
CONFIG_FILES = ("myriad_brush_zones.json", "myriad_lane_layout.json", "myriad_match_tempo.json",
                MAP, "myriad_monster_spawns.json", "myriad_vein_spawns.json")
WORLD_ASSETS = ("icon.png", "resourcepacks/resources.zip", "data/minecraft/game_rules.dat",
                "data/minecraft/world_gen_settings.dat")


def validate(world, calibration):
    def config(file):
        return json.loads((world / ARENA / file).read_text("utf-8"))

    layout = config("myriad_lane_layout.json")
    route = [xyz(row) for row in layout["paths"]["mid"]]
    if len(route) != 11 or [(-x, y, -z) for x, y, z in route] != route[::-1]:
        raise ValueError("Expected the mirrored 11-point 3v3 route")
    if config(MAP)["corners"] != calibration["corners"]:
        raise ValueError("Source arena does not match the 90% artwork calibration")
    if config("myriad_match_tempo.json").get("profile") != "cherry_v3":
        raise ValueError("Unexpected 3v3 match tempo")
    camps = config("myriad_monster_spawns.json")["points"]
    if (len(camps), len(layout["towers"]), len(layout["crystals"]), len(layout["fountains"])) != (13, 4, 2, 2):
        raise ValueError("Incomplete arena facilities")
    ground = Terrain(world)
    samples = []
    for (ax, ay, az), (bx, by, bz) in zip(route, route[1:]):
        if ay != by:
            raise ValueError("Expected a continuous lane height")
        length = ceil(hypot(bx - ax, bz - az) * 4)
        for step in range(length + 1):
            sample = (ax + .5 + (bx - ax) * step / length, ay, az + .5 + (bz - az) * step / length)
            ground.check_clear("lane corridor", *sample, .76, 3)
            samples.append(sample)
    for row in camps + layout["fountains"]:
        x, y, z = xyz(row)
        half = WIDTHS[row["type"]] / 2 + .02 if "type" in row else .4
        ground.check_clear(facility_name(row), x + .5, y, z + .5, half, 3)
    for row in layout["towers"] + layout["crystals"]:
        x, y, z = xyz(row)
        ground.check_clear("objective", x + .5, y, z + .5, .49, 3)
        target = (x + .5, y + .78 * (8 if "tier" in row else 5), z + .5)
        if not any(hypot(px - target[0], pz - target[2]) <= row["minionPlatformRadius"] + 1.8
                   and ground.sight((px, py + 1.33, pz), target) for px, py, pz in samples):
            raise ValueError(f"No lane attack sight for {row}")
    for side in ("guardian", "destruction"):
        towers = [row for row in layout["towers"] if row["faction"] == side]
        if len(towers) != 2 or hypot(towers[0]["x"] - towers[1]["x"], towers[0]["z"] - towers[1]["z"]) != 45:
            raise ValueError("Expected 45 blocks between each side's towers")
    for x, z in ((-32, 79), (32, 79), (0, 79), (21, 21)):
        if ground.block(x, 80, z) in EMPTY | {"water", "lava"}:
            raise ValueError(f"Missing terrain at the bridge, boss island or jungle entrance: {(x, z)}")
    return len(samples)


def facility_name(row):
    return row["id"] if "id" in row else "fountain"


def safe_region_files(world):
    directory = world / OVERWORLD / "region"
    counts = Counter()
    paths = sorted(directory.glob("*.mca"))
    if len(paths) != 8:
        raise ValueError("Expected the eight overworld terrain regions")
    for path in paths:
        for _, record in records(path.read_bytes()):
            chunk = decode(record)
            if chunk.get("entities"):
                raise ValueError(f"Embedded entities in {path.name}")
            for block in chunk.get("block_entities", []):
                identifier = str(block["id"])
                if identifier not in ("minecraft:barrel", "minecraft:blast_furnace"):
                    raise ValueError(f"Unexpected block entity: {identifier}")
                if block.get("Items") or block.get("components") or "CustomName" in block or "Lock" in block:
                    raise ValueError(f"Non-empty or customized container in {path.name}")
                counts[identifier] += 1
    if counts != {"minecraft:barrel": 10, "minecraft:blast_furnace": 1}:
        raise ValueError(f"Unexpected fixture count: {counts}")
    return paths


def clean_level(world):
    level = nbtlib.load(world / "level.dat")
    source = level["Data"]
    if str(source["Version"]["Name"]) != "26.3" or str(source["spawn"]["dimension"]) != "minecraft:overworld":
        raise ValueError("Expected the Java 26.3 overworld save")
    allowed = ("difficulty_settings", "GameType", "spawn", "Version", "DataVersion", "version",
               "version_history", "initialized", "allowCommands", "WasModded")
    data = nbtlib.Compound({key: source[key] for key in allowed if key in source})
    packs = source["DataPacks"]
    if any(tag not in ("vanilla", "fabric-convention-tags-v2", "myriad") for tag in packs["Enabled"]):
        raise ValueError("Unexpected enabled datapack")
    data["LevelName"] = nbtlib.String("樱隙前线 · 3v3 缩小版")
    data["Time"] = nbtlib.Long(0)
    data["LastPlayed"] = nbtlib.Long(0)
    data["DataPacks"] = nbtlib.Compound({"Enabled": packs["Enabled"],
        "Disabled": nbtlib.List[nbtlib.String]([tag for tag in packs["Disabled"] if not str(tag).startswith("file/")])})
    buffer = BytesIO()
    nbtlib.File({"Data": data}).write(buffer)
    return gzip.compress(buffer.getvalue(), mtime=0)


def build(world, output):
    calibration = json.loads(CALIBRATION.read_text("utf-8"))
    samples = validate(world, calibration)
    files = {str(path.relative_to(world).as_posix()): path.read_bytes() for path in safe_region_files(world)}
    for file in WORLD_ASSETS:
        files[file] = (world / file).read_bytes()
    for file in CONFIG_FILES:
        path = ARENA / file
        files[path.as_posix()] = CALIBRATION.read_bytes() if file == MAP else (world / path).read_bytes()
    files["myriad_arena_selection.json"] = b'{"mode":"3v3"}\n'
    files["level.dat"] = clean_level(world)
    with ZipFile(output, "x", compression=ZIP_DEFLATED, compresslevel=9) as archive:
        for file, data in sorted(files.items()):
            archive.writestr(ZipInfo(f"{SAVE_NAME}/{file}"), data, compress_type=ZIP_DEFLATED, compresslevel=9)
    with ZipFile(output) as archive:
        if archive.testzip() or len(archive.namelist()) != len(files):
            raise ValueError("Archive integrity check failed")
        for file, data in files.items():
            if archive.read(f"{SAVE_NAME}/{file}") != data:
                raise ValueError(f"Archive content differs for {file}")
    print(f"PASS: {samples} lane samples; 13 camps; 8 unmodified terrain regions; {len(files)} allowlisted ZIP files")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("world", type=Path)
    parser.add_argument("output", type=Path)
    args = parser.parse_args()
    build(args.world.resolve(strict=True), args.output.resolve())
