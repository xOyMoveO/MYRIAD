# /// script
# requires-python = ">=3.10"
# dependencies = ["nbtlib==2.0.4"]
# ///
"""Offline round trip and negative tests against the two published Cherry Rift saves."""

import gzip
import hashlib
import json
import unittest
from pathlib import Path
from tempfile import TemporaryDirectory
from unittest.mock import patch
from zipfile import ZipFile

import nbtlib
import package_cherry_scaled as pack
from prepare_ai_map import prepare


class CherryDistributionChecks(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        tmp = TemporaryDirectory()
        cls.addClassCleanup(tmp.cleanup)
        cls.root = Path(tmp.name).resolve()
        cls.world = cls.root / pack.FRONTLINE_NAME
        cls.archive = pack.FRONTLINE / "cherry-rift-frontline-3v3.zip"
        cls.release = json.loads((pack.FRONTLINE / "release.json").read_bytes())
        cls.map = json.loads((pack.FRONTLINE / pack.ARENA / pack.MAP).read_bytes())
        with ZipFile(cls.archive) as archive:
            archive.extractall(cls.root)

    def test_cover_and_high_ground(self):
        scene = json.loads(pack.SCENE.read_bytes())
        terrain = pack.Terrain(self.world)

        def eye(point):
            return point[0] + .5, 82.62, point[1] + .5

        for area in scene["gardens"] + scene["industry"]:
            for small in area["small"]:
                self.assertFalse(terrain.sight(eye(small), eye(area["med"])), small)
        # The exposed solo camp can be scouted from the plaza, but
        # neither lane bend has a free firing line through the cover.
        for gate in scene["gates"]:
            self.assertTrue(terrain.sight(eye((0, 0)), eye(gate)))
            for bend in ((-12, 10), (12, -10)):
                self.assertFalse(terrain.sight(eye(bend), eye(gate)))
            for garden in scene["gardens"]:
                for x, z in garden["small"]:
                    self.assertGreater((gate[0]-x)**2 + (gate[1]-z)**2, 20**2)
        targets = [(11, 43), (31.5, 30.5), scene["crab"]]
        for station, expected in [
            ((19, 18), [False, True, False]),
            ((10, 34), [True, False, True]),
            ((29, 23), [False, True, True]),
        ]:
            self.assertEqual([terrain.sight(eye(station), eye(p)) for p in targets], expected, station)
        for x, z in scene["rises"]:
            for side in (-1, 1):
                for step, y in enumerate((83, 83, 83, 82, 81, 81)):
                    terrain.check_clear("terrace", x + .5, y, z + side * step + .5, .4, 3)

    def test_published_archive_and_world(self):
        release = self.release
        self.assertEqual(hashlib.sha256(self.archive.read_bytes()).hexdigest(), release["zipSha256"])
        self.assertEqual(release["tempo"], "CHERRY_V3")
        self.assertEqual(release["backdrop"], "myriad:minimap/maps/cherry_rift_frontline_3v3_gates")
        self.assertEqual(self.map["backdrop"], release["backdrop"])
        digest = hashlib.sha256((self.world / "resourcepacks/resources.zip").read_bytes()).hexdigest()
        self.assertEqual(digest, release["resourcePackSha256"])
        identity = prepare(self.world, inspect=True)
        self.assertEqual(identity, {key: release[key] for key in identity})
        self.assertEqual(pack.validate(self.world, self.map, frontline=True), 1064)
        allowed = {"level.dat", "myriad_arena_selection.json", pack.SPAWN_TICKETS, *pack.WORLD_ASSETS}
        for file in pack.CONFIG_FILES:
            path = pack.ARENA / file
            self.assertEqual((self.world / path).read_bytes(), (pack.FRONTLINE / path).read_bytes())
            allowed.add(path.as_posix())
        allowed.update(p.relative_to(self.world).as_posix() for p in pack.safe_region_files(self.world))
        with ZipFile(self.archive) as archive:
            self.assertCountEqual(archive.namelist(), [f"{pack.FRONTLINE_NAME}/{p}" for p in allowed])
        self.assertEqual(gzip.decompress((self.world / "level.dat").read_bytes()),
                         gzip.decompress(pack.clean_level(self.world, frontline=True)))

    def test_adventure_spawn_is_loaded_before_the_first_player(self):
        level = nbtlib.load(self.world / "level.dat")["Data"]
        self.assertEqual(level["GameType"], 2)
        self.assertEqual(level["spawn"]["dimension"], "minecraft:overworld")
        x, y, z = map(int, level["spawn"]["pos"])
        self.assertEqual((x, y, z), (-7, 81, 7))
        floor = pack.Terrain(self.world)
        floor.check_clear("spawn", x + .5, y, z + .5, .4, 3)
        self.assertEqual(floor.block(x, y - 1, z), "polished_diorite")
        rules = nbtlib.load(self.world / "data/minecraft/game_rules.dat")["data"]
        self.assertEqual(rules["minecraft:respawn_radius"], 0)
        ticket_file = nbtlib.load(self.world / "dimensions/minecraft/overworld/data/minecraft/chunk_tickets.dat")
        self.assertEqual(ticket_file["DataVersion"], level["DataVersion"])
        ticket, = ticket_file["data"]["tickets"]
        self.assertEqual(tuple(ticket["chunk_pos"]), (x // 16, z // 16))
        self.assertEqual(ticket["type"], "minecraft:forced")
        self.assertEqual(ticket["level"], 31)
        self.assertNotIn("ticks_left", ticket)

    def test_repack_excludes_private_data_and_never_overwrites(self):
        with TemporaryDirectory() as tmp:
            folder = Path(tmp).resolve()
            with ZipFile(self.archive) as archive:
                archive.extractall(folder)
            world = folder / pack.FRONTLINE_NAME
            for path in ("myriad_match.json", "playerdata/session.dat", "dimensions/minecraft/overworld/entities/test.mca"):
                private = world / path
                private.parent.mkdir(parents=True, exist_ok=True)
                private.write_bytes(b"unrelated")
            target = folder / "release.zip"
            # Never copy a builder's live ticket store into the clean archive.
            (world / pack.SPAWN_TICKETS).write_bytes(b"unrelated forced chunks")
            pack.build(world, target, frontline=True, manifest=folder / "release.json")
            self.assertEqual(json.loads((folder / "release.json").read_bytes())["mapSha256"], self.release["mapSha256"])
            with ZipFile(self.archive) as original, ZipFile(target) as written:
                self.assertCountEqual(original.namelist(), written.namelist())
                name = f"{pack.FRONTLINE_NAME}/{pack.SPAWN_TICKETS}"
                self.assertEqual(gzip.decompress(original.read(name)), gzip.decompress(written.read(name)))
            with self.assertRaises(FileExistsError):
                pack.build(world, target, frontline=True)
            with self.assertRaises(ValueError):
                pack.build(world, world / "unexpected.zip", frontline=True)
            level = nbtlib.load(world / "level.dat")
            level["Data"]["DataPacks"]["Enabled"].append(nbtlib.String("file/example.zip"))
            level.save()
            with self.assertRaisesRegex(ValueError, "datapack"):
                pack.clean_level(world, frontline=True)

    def test_reject_stale_geometry_and_brush_art(self):
        config = self.world / pack.ARENA
        camps = json.loads((config / "myriad_monster_spawns.json").read_bytes())["points"]
        brushes = json.loads((config / "myriad_brush_zones.json").read_bytes())["brushes"]
        terrain = pack.Terrain(self.world)
        block = terrain.block
        for position, substitute, message in (
            ((11, 80, 43), "air", "bridge"),
            ((32, 80, 79), "stone", "cliff"),
            ((-52, 81, 6), "air", "Brush"),
        ):
            def replace(x, y, z, position=position, substitute=substitute):
                return substitute if (x, y, z) == position else block(x, y, z)

            with (
                self.subTest(position=position),
                patch.object(terrain, "block", replace),
                self.assertRaisesRegex(ValueError, message),
            ):
                pack.validate_frontline(terrain, camps, brushes)
        with self.assertRaisesRegex(ValueError, "eight distinct"):
            pack.validate_frontline(terrain, camps, brushes[:-1])

    def test_original_scaled_map_still_valid_but_not_frontline(self):
        archive = pack.CALIBRATION.parents[2] / "cherry-rift-frontline-3v3-90pct.zip"
        with ZipFile(archive) as original:
            original.extractall(self.root)
        legacy = self.root / pack.SAVE_NAME
        self.assertEqual(pack.validate(legacy, json.loads(pack.CALIBRATION.read_bytes())), 1064)
        with self.assertRaisesRegex(ValueError, "configuration differs"):
            pack.validate(legacy, self.map, frontline=True)


if __name__ == "__main__":
    unittest.main()
