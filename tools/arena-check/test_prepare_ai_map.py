# /// script
# requires-python = ">=3.10"
# dependencies = ["nbtlib==2.0.4"]
# ///
"""Offline isolation checks. All inputs, including the region headers, are generated in a temporary directory."""

from collections import defaultdict
import hashlib
import json
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest
from unittest.mock import patch

import nbtlib as nbt

import prepare_ai_map as arena


def column(x, z, block, private):
    def palette(name):
        return nbt.Compound({"palette": nbt.List[nbt.String]([nbt.String("minecraft:" + name)])})

    sections = nbt.List[nbt.Compound]([
        nbt.Compound({"Y": nbt.Byte(y), "block_states": palette(block if y == 5 else "air"),
                      "biomes": palette("plains"), "BlockLight": nbt.ByteArray([0, 1])})
        for y in range(-4, 20)])
    return nbt.File({"xPos": nbt.Int(x), "zPos": nbt.Int(z), "DataVersion": nbt.Int(5023),
                     "Status": nbt.String("minecraft:full"), "sections": sections,
                     "block_entities": nbt.List[nbt.Compound]([nbt.Compound({"Items": nbt.String(private)})]),
                     "block_ticks": nbt.String(private), "structures": nbt.String(private)})


class ImportChecks(unittest.TestCase):
    def setUp(self):
        temp = TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        root = Path(temp.name).resolve()
        self.source = root / "input"
        self.project = root / "project"
        patch_root = patch.object(arena, "ROOT", self.project)
        patch_root.start()
        self.addCleanup(patch_root.stop)
        configs = self.source / arena.ARENA
        configs.mkdir(parents=True)
        (self.source / arena.REGION).mkdir(parents=True)
        points = [dict(x=x, y=81, z=z, slot=i) for i, (x, z) in enumerate(
            ((1, 1), (1, 9), (9, 9), (9, 1)), 1)]
        values = {"myriad_lane_layout": {"enabledLanes": ["mid"], "paths": {"mid": points},
                  "fountains": points[:2], "crystals": points[2:], "towers": points},
                  "myriad_minimap": {"corners": points}, "myriad_monster_spawns": {"points": [points[0]]},
                  "myriad_match_tempo": {"profile": "cherry_v3"}}
        for name in arena.CONFIGS:
            (configs / (name + ".json")).write_text(json.dumps(values.get(name, {})), encoding="utf-8")
        self.terrain()

    def terrain(self, block="stone", private="ignored"):
        files = defaultdict(list)
        for x in (-1, 0, 1):
            for z in (-1, 0, 1):
                files[f"r.{x // 32}.{z // 32}.mca"].append(
                    ((z % 32) * 32 + x % 32, arena.encoded(column(x, z, block, private))))
        for name, records in files.items():
            (self.source / arena.REGION / name).write_bytes(arena.region_file(records))

    def test_only_allowed_inputs_and_fresh_isolated_outputs(self):
        original = {p: p.read_bytes() for p in self.source.rglob("*") if p.is_file()}
        # Fail even on attempted opens of save data outside the allowed files.
        original_open = Path.open

        def checked_open(path, mode="r", *args, **kwargs):
            if path.is_relative_to(self.source):
                self.assertIn(path, original)
                self.assertIn(mode, ("r", "rb"))
            return original_open(path, mode, *args, **kwargs)

        with patch.object(Path, "open", checked_open):
            identity = arena.prepare(self.source, inspect=True)
            self.assertFalse(self.project.exists())
            prepared = arena.prepare(self.source)
            with patch.object(arena.secrets, "token_hex", return_value=prepared["runId"]):
                with self.assertRaises(FileExistsError):
                    arena.prepare(self.source)
        self.assertEqual(identity, {key: prepared[key] for key in identity})
        self.assertEqual(original, {p: p.read_bytes() for p in self.source.rglob("*") if p.is_file()})
        directory = self.project / prepared["runDir"]
        manifest = json.loads((directory / "arena-map.json").read_text(encoding="utf-8"))
        self.assertNotIn(str(self.source), str(manifest))
        self.assertEqual(manifest["chunkCount"], 9)
        self.assertEqual(manifest["tempo"], "CHERRY_V3")
        self.assertEqual(len(manifest["files"]), 10)
        self.assertEqual({p["block"] for p in manifest["probes"]}, {"minecraft:stone"})
        for path, expected in manifest["files"].items():
            file = directory / "world" / path
            self.assertEqual(hashlib.sha256(file.read_bytes()).hexdigest(), expected)
            self.assertFalse(file.samefile(self.source / path))
        with (directory / "world" / arena.REGION / "r.-1.-1.mca").open("rb") as stream:
            chunk = arena.read_chunk(stream, -1, -1)
        self.assertEqual(set(chunk), {"xPos", "yPos", "zPos", "Status", "DataVersion", "sections"})
        self.assertTrue(all(set(s) == {"Y", "biomes", "block_states"} for s in chunk["sections"]))

    def test_identity_ignores_inventories_and_changes_with_terrain_or_tempo(self):
        initial = arena.prepare(self.source, inspect=True)
        self.terrain(private="changed")
        self.assertEqual(initial, arena.prepare(self.source, inspect=True))
        self.terrain(block="sandstone")
        changed = arena.prepare(self.source, inspect=True)
        self.assertNotEqual(initial["scenarioId"], changed["scenarioId"])
        config = self.source / arena.ARENA / "myriad_match_tempo.json"
        config.write_text('{"profile":"cherry_v4"}', encoding="utf-8")
        updated = arena.prepare(self.source, inspect=True)
        self.assertEqual(updated["tempo"], "CHERRY_V4")
        self.assertNotEqual(changed["mapSha256"], updated["mapSha256"])
        config.write_text('{"profile":"CHERRY_V4"}', encoding="utf-8")
        with self.assertRaisesRegex(ValueError, "profile"):
            arena.prepare(self.source, inspect=True)

    def test_rejects_unsafe_inputs_before_writing(self):
        for block in arena.UNSAFE:
            with self.subTest(block=block), self.assertRaises(ValueError):
                arena.sanitize(column(0, 0, block, ""))
        self.terrain("command_block")
        with self.assertRaisesRegex(ValueError, "executable"):
            arena.prepare(self.source)
        self.terrain()
        region = self.source / arena.REGION / "r.0.0.mca"
        region.write_bytes(bytes(2 * arena.SECTOR))
        with self.assertRaisesRegex(ValueError, "Missing terrain"):
            arena.prepare(self.source)
        self.assertFalse(self.project.exists())

    def test_rejects_linked_inputs_and_overlapping_destinations(self):
        with patch.object(arena, "ROOT", self.source), self.assertRaisesRegex(ValueError, "isolated"):
            arena.prepare(self.source)
        path = self.source / arena.ARENA / "myriad_lane_layout.json"
        external = path.rename(self.project.parent / "external.json")
        try:
            path.symlink_to(external)
        except OSError as error:
            self.skipTest(f"Symlinks unavailable: {error}")
        with self.assertRaisesRegex(ValueError, "non-linked"):
            arena.prepare(self.source)
        self.assertFalse(self.project.exists())


if __name__ == "__main__":
    unittest.main()
