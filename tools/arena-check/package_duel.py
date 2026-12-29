# /// script
# requires-python = ">=3.10"
# dependencies = ["nbtlib==2.0.4", "numpy>=2"]
# ///
"""Build or verify a new double-map release entirely from repository assets."""

import argparse
import gzip
import hashlib
import json
from collections import deque
from io import BytesIO
from pathlib import Path
from tempfile import TemporaryDirectory
from zipfile import ZIP_DEFLATED, ZipFile, ZipInfo

import nbtlib as nbt

import package_cherry_scaled as cherry
import prepare_ai_map
from duel_terrain import CX, CY, CZ, DEFINITION, Dome, SPEC, TEMPLATE, VERSION, disc, regions, structure
from package_cherry_flat import EMPTY, OVERWORLD, ROOT, Terrain, decode, records

RELEASE = ROOT / "maps/duel-arena"
WORLD = "MYRIAD_Star_Dome"
BUNDLE = "star-dome-3v3-1v1.zip"
CONFIG = "myriad_arenas/duel/arena.json"
OLD_REGIONS = {f"{OVERWORLD}/region/r.{x}.{z}.mca" for x in (-2, -1, 0, 1) for z in (-1, 0)}
NEW_REGIONS = {f"{OVERWORLD}/region/r.{x}.{z}.mca" for x in (-1, 0) for z in (1, 2)}
BASE = {"level.dat", "myriad_arena_selection.json", cherry.SPAWN_TICKETS, *cherry.WORLD_ASSETS,
        *(f"{cherry.ARENA}/{file}" for file in cherry.CONFIG_FILES), *OLD_REGIONS}
BASE_RELEASE = json.loads((cherry.FRONTLINE / "release.json").read_bytes())


def sha(data):
    return hashlib.sha256(data).hexdigest()


def read_archive(path, prefix, allowed):
    # Match exact names (including multiplicities) before reading anything to disk.
    with ZipFile(path) as archive:
        if sorted(archive.namelist()) != sorted(f"{prefix}/{file}" for file in allowed):
            raise ValueError(f"Unexpected, missing or duplicate archive member in {path.name}")
        if sum(info.file_size for info in archive.infolist()) > 32 * 1024 * 1024:
            raise ValueError("Oversized world candidate")
        return {file: archive.read(f"{prefix}/{file}") for file in sorted(allowed)}


def base_world():
    source = cherry.FRONTLINE / "cherry-rift-frontline-3v3.zip"
    if sha(source.read_bytes()) != BASE_RELEASE["zipSha256"]:
        raise ValueError("Unrecognized double-bridge baseline")
    result = read_archive(source, cherry.FRONTLINE_NAME, BASE)
    if sha(result["resourcepacks/resources.zip"]) != BASE_RELEASE["resourcePackSha256"]:
        raise ValueError("Unexpected double-bridge resource pack")
    level = nbt.File.parse(BytesIO(gzip.decompress(result["level.dat"])))
    if level["Data"]["DataVersion"] != VERSION:
        raise ValueError("Expected 26.3")
    level["Data"]["LevelName"] = nbt.String("万象 · 星穹斗场与樱隙前线")
    result["level.dat"] = gzip.compress(prepare_ai_map.encoded(level), mtime=0)
    return result


def validate_ground(ground):
    def block(x, y, z):
        return ground.block(x + CX, y + CY, z + CZ)

    def feet(x, y, z):
        return (x + CX + .5, y + CY, z + CZ + .5)

    blue, red = SPEC["spawns"]
    if (red[0] - blue[0], blue[2], red[2]) != (36, 0, 0):
        raise ValueError("Expected 36 blocks between the two gates")
    for p in [blue, red, SPEC["stands"]]:
        ground.check_clear("arena spawn", *feet(*p), .4, 3)
    if ground.sight(feet(-18, 1.62, 0), feet(18, 1.62, 0)):
        raise ValueError("Direct initial shot is possible")
    brush = set()
    for (x0, _, z0), (x1, _, z1) in SPEC["brushes"]:
        for x in range(x0, x1 + 1):
            for z in range(z0, z1 + 1):
                if block(x, -1, z) != "moss_block" or block(x, 0, z) not in ("fern", "short_grass"):
                    raise ValueError("Mismatched tactical brush")
                brush.add((x, z))
    if len(brush) != 48:
        raise ValueError("Expected two disjoint 6 × 4 tactical patches")
    for (x, _, z0), (_, _, z1) in SPEC["walls"]:
        if z1 - z0 != 5:
            raise ValueError("Wrong cover length")
        for z in range(z0, z1 + 1):
            if any(block(x, y, z) in EMPTY for y in range(3)):
                raise ValueError("Hole in cover")
            ground.check_clear("walkable cover", *feet(x, 3, z), .4, 2)
    for x, _, z in SPEC["pillars"]:
        for dx in (-1, 0, 1):
            for dz in (-1, 0, 1):
                if any(block(x + dx, y, z + dz) in EMPTY for y in range(4)):
                    raise ValueError("Hollow pillar")
        if block(x, 4, z) != "sea_lantern":
            raise ValueError("Missing pillar tip")
    heights = {}
    for x, z, distance in disc(25):
        if distance > 24:
            if any(block(x, y, z) in EMPTY for y in range(18)):
                raise ValueError(f"Perimeter gap at {(x, z)}")
            continue
        if block(x, -1, z) in EMPTY:
            raise ValueError(f"Missing ground at {(x, z)}")
        if distance <= 8:
            ground.check_clear("final ring", *feet(x, 0, z), .4, 5)
        if block(x, 1, z) in EMPTY:
            surface = block(x, 0, z)
            heights[x, z] = 0 if surface in EMPTY else .5 if surface.endswith("_slab") else 1
    if any(heights.get((-x, -z)) != h for (x, z), h in heights.items()):
        raise ValueError("Unbalanced walking surface")
    # No jumping or dashes. Both gates, both patches and raised shoulders must connect.
    todo = deque([(0, 0)])
    seen = {(0, 0)}
    while todo:
        x, z = todo.popleft()
        for point in ((x + 1, z), (x - 1, z), (x, z + 1), (x, z - 1)):
            if point in seen or point not in heights or abs(heights[point] - heights[x, z]) > .5:
                continue
            seen.add(point)
            todo.append(point)
    if seen != set(heights) or not brush <= seen or not {(-18, 0), (18, 0)} <= seen:
        raise ValueError(f"Unreachable terrain {set(heights) - seen}")
    return len(seen)


def inspect_bundle(archive, base, dome):
    files = read_archive(archive, WORLD, BASE | NEW_REGIONS | {CONFIG})
    if any(files[name] != data for name, data in base.items() if name != "level.dat"):
        raise ValueError("Double-bridge files changed")
    if gzip.decompress(files["level.dat"]) != gzip.decompress(base["level.dat"]):
        raise ValueError("World metadata changed")
    if files[CONFIG] != DEFINITION.read_bytes():
        raise ValueError("Duel arena profile mismatch")
    expected = regions(dome.blocks)
    if expected.keys() != NEW_REGIONS or OLD_REGIONS & NEW_REGIONS:
        raise ValueError("Duel regions cross the baseline")
    chunks = 0
    for name in sorted(NEW_REGIONS):
        actual = dict(records(files[name]))
        original = dict(records(expected[name]))
        if original.keys() != actual.keys():
            raise ValueError(f"Bad chunk inventory in {name}")
        for slot, record in actual.items():
            data = decode(record)
            if prepare_ai_map.encoded(data) != prepare_ai_map.encoded(decode(original[slot])):
                raise ValueError(f"Altered chunk in {name} at {slot}")
            chunks += 1
    with TemporaryDirectory() as directory:
        world = Path(directory).resolve() / WORLD
        for file, data in files.items():
            dest = world / file
            dest.parent.mkdir(parents=True, exist_ok=True)
            dest.write_bytes(data)
        identity = prepare_ai_map.prepare(world, inspect=True)
        if identity != {k: BASE_RELEASE[k] for k in identity}:
            raise ValueError("Original arena fingerprint changed")
        calibration = json.loads((world / cherry.ARENA / cherry.MAP).read_bytes())
        lane_count = cherry.validate(world, calibration, frontline=True)
        ground = Terrain(world)
        ground.check_clear("original plaza", -6.5, 81, 7.5, .4, 3)
        count = validate_ground(ground)
    return {"world": WORLD, "zipSha256": sha(archive.read_bytes()),
            "baseZipSha256": BASE_RELEASE["zipSha256"], "resourcePackSha256": BASE_RELEASE["resourcePackSha256"],
            "frontline": dict(identity, laneSamples=lane_count, regions=sorted(OLD_REGIONS)),
            "duel": {"version": SPEC["version"], "center": SPEC["center"], "chunkCount": chunks,
                     "blockCount": len(dome.blocks), "walkingCells": count, "configSha256": sha(files[CONFIG]),
                     "structureSha256": sha(TEMPLATE.read_bytes()),
                     "regions": {file: sha(files[file]) for file in sorted(NEW_REGIONS)}}}


def package(folder, check=False):
    folder = folder.resolve()
    archive = folder / BUNDLE
    manifest = folder / "release.json"
    if not check and folder.exists():
        raise FileExistsError("Choose a new output folder")
    base = base_world()
    dome = Dome()
    if gzip.decompress(structure(dome.blocks)) != gzip.decompress(TEMPLATE.read_bytes()):
        raise ValueError("Outdated bundled structure. Regenerate with --template and review it.")
    if check:
        report = inspect_bundle(archive, base, dome)
        if report != json.loads(manifest.read_bytes()):
            raise ValueError("Release manifest mismatch")
        return report
    files = {**base, CONFIG: DEFINITION.read_bytes(), **regions(dome.blocks)}
    folder.parent.mkdir(parents=True, exist_ok=True)
    with TemporaryDirectory(dir=folder.parent) as temp:
        candidate = Path(temp) / BUNDLE
        with ZipFile(candidate, "x") as output:
            for name, data in sorted(files.items()):
                output.writestr(ZipInfo(f"{WORLD}/{name}"), data, compress_type=ZIP_DEFLATED, compresslevel=9)
        report = inspect_bundle(candidate, base, dome)
        folder.mkdir()
        candidate.rename(archive)
        manifest.write_text(json.dumps(report, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    return report


def export_realm(folder, release=RELEASE):
    """Export only a fresh arena dimension and its configs, never a hub overworld or player state."""
    if folder.is_symlink() or folder.exists():
        raise FileExistsError("Choose a new staging directory outside existing saves")
    package(release, check=True)
    files = read_archive(release / BUNDLE, WORLD, BASE | NEW_REGIONS | {CONFIG})
    prepared = {f"dimensions/myriad/arena_3v3/region/{Path(file).name}": files[file]
                for file in OLD_REGIONS | NEW_REGIONS}
    for name in (CONFIG, "myriad_arena_selection.json", *(f"{cherry.ARENA}/{file}" for file in cherry.CONFIG_FILES)):
        prepared[name] = files[name]
    folder.mkdir(parents=True, exist_ok=False)
    for file, data in sorted(prepared.items()):
        target = folder / file
        target.parent.mkdir(parents=True, exist_ok=True)
        with target.open("xb") as stream:
            stream.write(data)
    if any((folder / name).read_bytes() != data for name, data in prepared.items()):
        raise ValueError("Realm staging copy mismatch")
    return {"dimension": "myriad:arena_3v3", "regionCount": 12, "configCount": 8}


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    action = parser.add_mutually_exclusive_group(required=True)
    action.add_argument("--output", type=Path, help="Build in a new directory")
    action.add_argument("--check", type=Path, nargs="?", const=RELEASE, help="Check distribution and manifest")
    action.add_argument("--template", type=Path, help="Write a new 26.3 structure file")
    action.add_argument("--realm", type=Path, help="Export only the two maps and configs to a new staging directory")
    args = parser.parse_args()
    if args.realm:
        print(json.dumps(export_realm(args.realm)))
    elif args.template:
        args.template.parent.mkdir(parents=True, exist_ok=True)
        with args.template.open("xb") as output:
            output.write(structure(Dome().blocks))
    else:
        print(json.dumps(package(args.check or args.output, check=args.check is not None), indent=2))
