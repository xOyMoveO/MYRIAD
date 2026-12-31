# /// script
# requires-python = ">=3.10"
# dependencies = ["nbtlib==2.0.4"]
# ///
"""Offline round trip and negative tests against the two published Cherry Rift saves."""

import gzip
import hashlib
import json
import unittest
from functools import lru_cache
from heapq import heappop, heappush
from itertools import product
from math import dist, hypot, inf
from pathlib import Path
from tempfile import TemporaryDirectory
from unittest.mock import patch
from zipfile import ZipFile

import nbtlib
import package_cherry_scaled as pack
from build_cherry_frontline import PLAN, disk, lane_paving, stroke, trails
from prepare_ai_map import prepare

STEPS = tuple(p for p in product((-1, 0, 1), repeat=2) if p != (0, 0))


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
        for path in (cls.archive, pack.CALIBRATION.parents[2] / "cherry-rift-frontline-3v3-90pct.zip"):
            with ZipFile(path) as archive:
                archive.extractall(cls.root)

    def test_unbroken_paving_and_trail_clearance(self):
        terrain = pack.Terrain(self.world)
        baseline = pack.Terrain(self.root / pack.SAVE_NAME)
        paved = lane_paving()
        for x, z in paved:
            before, after = baseline.block(x, 80, z), terrain.block(x, 80, z)
            self.assertEqual(before in pack.EMPTY or before == "water", after in pack.EMPTY or after == "water", (x, z))
            self.assertNotIn(after, {"smooth_sandstone", "sand", "sandstone", "packed_mud", "mud_bricks",
                                     "rooted_dirt", "coarse_dirt", "grass_block", "moss_block"}, (x, z))
            if 43 <= abs(x) <= 112 and 27 < abs(z) < 43:
                self.assertIn(after, {"polished_diorite", "smooth_stone"}, (x, z))
            if hypot(x, z) <= 26:
                self.assertEqual(after, terrain.block(-z, 80, x), (x, z))
            if after != before:
                self.assertIn(after, {"polished_diorite", "smooth_stone", "polished_tuff", "polished_andesite"})
        for side in (-1, 1):
            for x in range(43, 113):
                for z in (27, 43):
                    for row in (z - 1, z, z + 1):
                        terrain.check_clear("stripe", side*x + .5, 81, -side*row + .5, .4, 9)
                    self.assertEqual(terrain.block(side*x, 80, -side*z),
                                     "cyan_concrete" if side < 0 else "red_terracotta")
        for area in PLAN["gardens"] + PLAN["industry"]:
            for (x, z), d in trails(area).items():
                if d <= 1.45:
                    terrain.check_clear("trail", x + .5, 81, z + .5, .4, 3)

    def test_banks_pools_and_bridge_landings(self):
        terrain = pack.Terrain(self.world)
        # Old shrine roofs, foundations and the unused tail of the crab island.
        for x, z in ((-96, -77), (103, 57), (-6, 70), (8, 76)):
            self.assertTrue(all(terrain.block(x, y, z) == "air" for y in range(105)), (x, z))
        for side in (-1, 1):
            for x in range(50, 121):
                for z in range(47, 91):
                    self.assertNotEqual(terrain.block(side*x, 80, -side*z), "yellow_concrete")
        for point in PLAN["gates"] + [p for a in PLAN["gardens"] + PLAN["industry"] for p in (*a["small"], a["med"])]:
            self.assertNotEqual(terrain.block(point[0], 80, point[1]), "chiseled_sandstone")
        for line in PLAN["pools"]:
            water = [(x, z) for x, z in stroke(line, 6) if terrain.block(x, 80, z) == "water"]
            self.assertGreater(len(water), 20)
            for x, z in water:
                for dx, dy, dz in ((1, 0, 0), (-1, 0, 0), (0, 0, 1), (0, 0, -1), (0, -1, 0)):
                    self.assertNotIn(terrain.block(x+dx, 80+dy, z+dz), pack.EMPTY, (x, z))
        for bridge, shoulder in zip(PLAN["bridges"], PLAN["shoulder"], strict=True):
            self.assertEqual(bridge[-1], shoulder[0])
            for x, z in stroke(shoulder + [PLAN["crab"]], 2.8):
                terrain.check_clear("landing", x + .5, 81, z + .5, .4, 3)
        for x, z in disk(PLAN["crab"], 8):
            terrain.check_clear("crab ring", x + .5, 81, z + .5, .4, 3)
            self.assertNotIn(terrain.block(x, 80, z), {"prismarine_bricks", "waxed_cut_copper", "sea_lantern"})

    def test_scenery_off_the_playable_shelf(self):
        terrain = pack.Terrain(self.world)
        for x, z in ((-120, 4), (-110, -9), (-117, -24), (121, 7), (110, 13), (117, 24)):
            self.assertTrue(all(terrain.block(x, y, z) == "air" for y in range(100)), (x, z))
        for island in PLAN["skyIslands"]:
            a, y, b = island["center"]
            self.assertGreaterEqual(y, 103)
            radius = max(island["radii"]) + 3
            shelf = {(x, z) for x, z in disk((a, b), radius) if terrain.block(x, y, z) not in pack.EMPTY}
            self.assertIn((a, b), shelf)
            nearby = [(x, z) for x, z in disk((a, b), radius + 24) if terrain.block(x, 80, z) not in pack.EMPTY]
            for x, z in shelf:
                self.assertTrue(all((x-u)**2 + (z-v)**2 >= 24**2 for u, v in nearby), (x, z))
                if terrain.block(x, y, z) == "water":
                    self.assertEqual(terrain.block(x, y-1, z), "prismarine")
                    for dx, dz in ((0, 1), (0, -1), (-1, 0), (1, 0)):
                        self.assertIn((x+dx, z+dz), shelf)

    def test_two_garden_routes(self):
        terrain = pack.Terrain(self.world)

        @lru_cache(None)
        def height(x, z):
            for y in range(80, 84):
                if terrain.block(x, y, z) in pack.EMPTY or terrain.block(x, y, z) in ("water", "lava"):
                    continue
                if all(terrain.block(x, h, z) in pack.EMPTY for h in range(y + 1, y + 4)):
                    return y
            return None

        def distance(start, goal):
            # Eight neighbours, one block of climb, no corner cutting.
            goal = tuple(goal)
            best = {start: 0}
            queue = [(0, 0, start)]
            while queue:
                _, cost, point = heappop(queue)
                if point == goal:
                    return cost
                if cost > best[point]:
                    continue
                x, z = point
                y = height(x, z)
                for dx, dz in STEPS:
                    dest = x + dx, z + dz
                    h = height(*dest)
                    if h is None or abs(h - y) > 1:
                        continue
                    if dx and dz and any(k is None or max(abs(k-y), abs(k-h)) > 1
                                         for k in (height(x+dx, z), height(x, z+dz))):
                        continue
                    step = cost + hypot(dx, dz)
                    if step < best.get(dest, inf):
                        best[dest] = step
                        heappush(queue, (step + dist(dest, goal), step, dest))
            self.fail(f"No path from {start} to {goal}")

        routes = []
        for i, side in enumerate((-1, 1)):
            bend, tower = (side*16, -side*14), (side*46, -side*41)
            gate = tuple(PLAN["gates"][i])
            pair = PLAN["gardens"][i]["small"]
            jade = PLAN["gardens"][i]["med"]
            routes.append({
                "bend to gate": distance(bend, gate),
                "bend to pair": min(distance(bend, p) for p in pair),
                "bend to jade": distance(bend, jade),
                "gate to jade": distance(gate, jade),
                "pair to jade": min(distance(tuple(p), jade) for p in pair),
                "tower to brush": distance(tower, PLAN["brush"][i]),
                "tower to pair": min(distance(tower, p) for p in pair),
                "tower to jade": distance(tower, jade),
                "bend to crab": distance(bend, PLAN["crab"]),
                "fountain to jade": distance((side*138, -side*35), jade),
                "fountain to rise": distance((side*138, -side*35), PLAN["rises"][i]),
            })
        west, east = routes
        for path in west:
            self.assertAlmostEqual(west[path], east[path], delta=2, msg=path)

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
        self.assertEqual(release["backdrop"], "myriad:minimap/maps/cherry_rift_frontline_3v3_cove")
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
        legacy = self.root / pack.SAVE_NAME
        self.assertEqual(pack.validate(legacy, json.loads(pack.CALIBRATION.read_bytes())), 1064)
        with self.assertRaisesRegex(ValueError, "configuration differs"):
            pack.validate(legacy, self.map, frontline=True)


if __name__ == "__main__":
    unittest.main()
