# /// script
# requires-python = ">=3.10"
# dependencies = ["nbtlib==2.0.4"]
# ///
"""Build a clean 26.3 save from the scaled arena or its --frontline revision."""

import argparse
import gzip
import hashlib
import itertools
import json
from collections import Counter
from io import BytesIO
from math import ceil, hypot
from pathlib import Path
from tempfile import TemporaryDirectory
from zipfile import ZIP_DEFLATED, ZipFile, ZipInfo

import nbtlib
import prepare_ai_map
from package_cherry_flat import (
    EMPTY,
    OVERWORLD,
    ROOT,
    WIDTHS,
    Terrain,
    decode,
    records,
    xyz,
)

ARENA = Path("myriad_arenas/3v3")
MAP = "myriad_minimap.json"
CALIBRATION = ROOT / "maps/cherry-rift-frontline/3v3-scaled" / ARENA / MAP
SAVE_NAME = "Cherry_Rift_3v3_90pct"
FRONTLINE = ROOT / "maps/cherry-rift-frontline/3v3-frontline"
FRONTLINE_NAME = "Cherry_Rift_3v3_Frontline"
SPAWN_TICKETS = (OVERWORLD / "data/minecraft/chunk_tickets.dat").as_posix()
BACKDROP = "myriad:minimap/maps/cherry_rift_frontline_3v3_cove"
SCENE = Path(__file__).with_name("cherry_frontline.json")
CONFIG_FILES = ("myriad_brush_zones.json", "myriad_lane_layout.json", "myriad_match_tempo.json",
                MAP, "myriad_monster_spawns.json", "myriad_vein_spawns.json")
WORLD_ASSETS = ("icon.png", "resourcepacks/resources.zip", "data/minecraft/game_rules.dat",
                "data/minecraft/world_gen_settings.dat")


def validate_frontline(ground, camps, brushes):
    """Check the new routes against the same scene used to write the terrain."""
    scene = json.loads(SCENE.read_text("utf-8"))
    rows = [zone for group in ("gardens", "industry") for zone in scene[group]]
    centers = [tuple(point) for row in rows for point in (*row["small"], row["med"])]
    gates = [tuple(p) for p in scene["gates"]]
    if [(p["x"], p["z"]) for p in camps if p["id"].endswith("_gate_fox")
            and p["type"] == "cherry_dusk_fox"] != gates:
        raise ValueError("Incorrect gate pair")
    centers.extend(gates)
    crab = tuple(scene["crab"])
    if (Counter((p["x"], p["z"]) for p in camps) != Counter([*centers, crab])
            or [xyz(p) for p in camps if p["type"] == "cherry_rift_crab"] != [(crab[0], 81, crab[1])]):
        raise ValueError("Camp placement differs from the frontline scene")
    # Sample the entire centre line of both bridges, including their landings.
    for (ax, az), (bx, bz) in scene["bridges"]:
        steps = max(abs(bx - ax), abs(bz - az))
        for i in range(steps + 1):
            x, z = round(ax + (bx - ax) * i / steps), round(az + (bz - az) * i / steps)
            ground.check_clear("bridge", x + .5, 81, z + .5, 1.4, 3)
    for x, z in ((-32, 79), (32, 79), (0, 43), (20, 36)):
        if ground.block(x, 80, z) not in {"air", "cave_air", "void_air"}:
            raise ValueError(f"Old bridge or cliff gap filled at {(x, z)}")
    expected = {tuple(pos) for pos in scene["brush"]}
    if len(brushes) != 8 or len({b["id"].lower() for b in brushes}) != 8:
        raise ValueError("Expected eight distinct brush zones")
    for brush in brushes:
        (x1, x2), (y1, y2), (z1, z2) = (sorted((brush[k+"1"], brush[k+"2"])) for k in "xyz")
        center = ((x1+x2)//2, (z1+z2)//2)
        if (center not in expected or (y1, y2) != (81, 83) or sorted((x2-x1, z2-z1)) != [2, 4]):
            raise ValueError(f"Unexpected brush bounds at {center}")
        expected.remove(center)
        for x in range(x1, x2+1):
            for z in range(z1, z2+1):
                ground.check_clear("brush", x + .5, 81, z + .5, .4, 3)
                if ground.block(x, 80, z) != "moss_block" or ground.block(x, 81, z) not in {"fern", "short_grass"}:
                    raise ValueError(f"Brush and terrain disagree at {(x, z)}")


def validate(world, calibration, *, frontline=False):
    def config(file):
        return json.loads((world / ARENA / file).read_text("utf-8"))

    layout = config("myriad_lane_layout.json")
    route = [xyz(row) for row in layout["paths"]["mid"]]
    if (layout["enabledLanes"] != ["mid"] or layout["manualPaths"] != ["mid"]
            or layout["towerTiers"] != [1, 3]
            or [point["slot"] for point in layout["paths"]["mid"]] != list(range(1, 12))
            or [(-x, y, -z) for x, y, z in route] != route[::-1]):
        raise ValueError("Expected the mirrored 11-point 3v3 route")
    if config(MAP)["corners"] != calibration["corners"]:
        raise ValueError("Source arena does not match the 90% artwork calibration")
    if frontline:
        for directory in (world, FRONTLINE):
            if json.loads((directory / "myriad_arena_selection.json").read_text("utf-8")) != {"mode": "3v3"}:
                raise ValueError("Frontline must start with the 3v3 arena selected")
        for file in CONFIG_FILES:
            if config(file) != json.loads((FRONTLINE / ARENA / file).read_text("utf-8")):
                raise ValueError(f"Release configuration differs from source: {file}")
        if config("myriad_vein_spawns.json")["enabled"] or config(MAP) != calibration:
            raise ValueError("Unexpected veins or minimap for the frontline revision")
    # Published scaled saves carry V3. Retain support for pre-existing V4 inputs.
    profiles = ("cherry_v3",) if frontline else ("cherry_v3", "cherry_v4")
    if config("myriad_match_tempo.json").get("profile") not in profiles:
        raise ValueError("Unexpected 3v3 match tempo")
    camps = config("myriad_monster_spawns.json")["points"]
    sides = {"guardian", "destruction"}
    expected = 15 if frontline else 13
    if (len(camps) != expected or len({row["id"] for row in camps}) != expected
            or any(Counter(row["faction"] for row in layout[kind]) != Counter(sides)
                   for kind in ("crystals", "fountains"))
            or Counter((row["faction"], row["lane"], row["tier"]) for row in layout["towers"])
            != Counter((side, "mid", tier) for side in sides for tier in (1, 3))):
        raise ValueError("Incomplete arena facilities")
    ground = Terrain(world)
    samples = []
    for (ax, ay, az), (bx, by, bz) in itertools.pairwise(route):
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
    if frontline:
        validate_frontline(ground, camps, config("myriad_brush_zones.json")["brushes"])
    else:
        for x, z in ((-32, 79), (32, 79), (0, 79), (21, 21)):
            if ground.block(x, 80, z) in EMPTY | {"water", "lava"}:
                raise ValueError(f"Missing terrain at the bridge, boss island or jungle entrance: {(x, z)}")
    return len(samples)


def facility_name(row):
    return row.get("id", "fountain")


def safe_region_files(world):
    directory = world / OVERWORLD / "region"
    counts = Counter()
    paths = sorted(directory.glob("*.mca"))
    if len(paths) != 8:
        raise ValueError("Expected the eight overworld terrain regions")
    for path in paths:
        prepare_ai_map.checked(path, world)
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


def clean_level(world, *, frontline=False):
    level = nbtlib.load(prepare_ai_map.checked(world / "level.dat", world))
    source = level["Data"]
    if str(source["Version"]["Name"]) != "26.3" or str(source["spawn"]["dimension"]) != "minecraft:overworld":
        raise ValueError("Expected the Java 26.3 overworld save")
    allowed = ("difficulty_settings", "GameType", "spawn", "Version", "DataVersion", "version",
               "version_history", "initialized", "allowCommands", "WasModded")
    data = nbtlib.Compound({key: source[key] for key in allowed if key in source})
    packs = source["DataPacks"]
    if any(tag not in ("vanilla", "fabric-convention-tags-v2", "myriad", "six_myriad") for tag in packs["Enabled"]):
        raise ValueError("Unexpected enabled datapack")
    data["LevelName"] = nbtlib.String("樱隙前线 · 3v3" if frontline else "樱隙前线 · 3v3 缩小版")
    data["Time"] = nbtlib.Long(0)
    data["LastPlayed"] = nbtlib.Long(0)
    data["DataPacks"] = nbtlib.Compound({"Enabled": packs["Enabled"],
        "Disabled": nbtlib.List[nbtlib.String]([tag for tag in packs["Disabled"] if not str(tag).startswith("file/")])})
    buffer = BytesIO()
    nbtlib.File({"Data": data}).write(buffer)
    return gzip.compress(buffer.getvalue(), mtime=0)


def spawn_ticket(world, level_bytes):
    """26.3 Adventure resolves collision before its normal spawn search can load terrain."""
    data = nbtlib.File.parse(BytesIO(gzip.decompress(level_bytes)))["Data"]
    x, y, z = map(int, data["spawn"]["pos"])
    Terrain(world).check_clear("world spawn", x + .5, y, z + .5, .4, 3)
    # Generate just the spawn ticket, never import unrelated forced chunks from an authoring save.
    ticket = nbtlib.Compound({
        "chunk_pos": nbtlib.IntArray([x // 16, z // 16]),
        "type": nbtlib.String("minecraft:forced"),
        "level": nbtlib.Int(31),
    })
    payload = nbtlib.Compound({"tickets": nbtlib.List[nbtlib.Compound]([ticket])})
    buffer = BytesIO()
    nbtlib.File({"data": payload, "DataVersion": data["DataVersion"]}).write(buffer)
    return gzip.compress(buffer.getvalue(), mtime=0)


def build(world, output, *, frontline=False, manifest=None):
    world, output = world.resolve(strict=True), output.absolute()
    if manifest is not None and not frontline:
        raise ValueError("Only --frontline supports --manifest")
    for target in (output, manifest):
        if target and target.resolve().is_relative_to(world):
            raise ValueError("Keep the distribution outside the source world")
        if target and target.exists():
            raise FileExistsError(target)
    calibration = json.loads(CALIBRATION.read_text("utf-8"))
    if frontline:
        calibration["backdrop"] = BACKDROP
    prefix = FRONTLINE_NAME if frontline else SAVE_NAME
    identity = prepare_ai_map.prepare(world, inspect=True) if frontline else None
    samples = validate(world, calibration, frontline=frontline)
    files = {path.relative_to(world).as_posix(): path.read_bytes() for path in safe_region_files(world)}
    for file in WORLD_ASSETS:
        files[file] = prepare_ai_map.checked(world / file, world).read_bytes()
    for file in CONFIG_FILES:
        path = ARENA / file
        # Only the legacy packer supplies missing artwork. New saves must already match.
        source = CALIBRATION if not frontline and file == MAP else prepare_ai_map.checked(world / path, world)
        files[path.as_posix()] = source.read_bytes()
    files["myriad_arena_selection.json"] = b'{"mode":"3v3"}\n'
    files["level.dat"] = clean_level(world, frontline=frontline)
    if frontline:
        files[SPAWN_TICKETS] = spawn_ticket(world, files["level.dat"])
    with ZipFile(output, "x", compression=ZIP_DEFLATED, compresslevel=9) as archive:
        for file, data in sorted(files.items()):
            archive.writestr(ZipInfo(f"{prefix}/{file}"), data, compress_type=ZIP_DEFLATED, compresslevel=9)
    with ZipFile(output) as archive:
        if archive.testzip() or len(archive.namelist()) != len(files):
            raise ValueError("Archive integrity check failed")
        for file, data in files.items():
            if archive.read(f"{prefix}/{file}") != data:
                raise ValueError(f"Archive content differs for {file}")
        if frontline:
            with TemporaryDirectory() as fresh:
                archive.extractall(fresh)
                restored = prepare_ai_map.prepare(Path(fresh) / prefix, inspect=True)
                if restored != identity:
                    raise ValueError("Reimported distribution differs from the authored arena")
            info = {**identity, "zipSha256": hashlib.sha256(output.read_bytes()).hexdigest(),
                    "resourcePackSha256": hashlib.sha256(files["resourcepacks/resources.zip"]).hexdigest(),
                    "backdrop": calibration["backdrop"]}
            if manifest:
                with manifest.open("x", encoding="utf-8") as f:
                    f.write(json.dumps(info, indent=2) + "\n")
            print(json.dumps(info))
    print(f"PASS: {samples} lane samples; {15 if frontline else 13} camps; 8 unmodified terrain regions; {len(files)} allowlisted ZIP files")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("world", type=Path)
    parser.add_argument("output", type=Path)
    parser.add_argument("--frontline", action="store_true", help="Package the V3 double-bridge arena with eight brush zones")
    parser.add_argument("--manifest", type=Path, help="Write release.json for --frontline to a new path")
    args = parser.parse_args()
    build(args.world, args.output, frontline=args.frontline, manifest=args.manifest)
