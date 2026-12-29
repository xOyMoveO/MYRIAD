# /// script
# requires-python = ">=3.10"
# dependencies = ["nbtlib==2.0.4", "numpy>=2"]
# ///
"""Regression checks for the two-map save and isolated managed dimension."""

import unittest
from pathlib import Path
from tempfile import TemporaryDirectory
from zipfile import ZipFile

import package_duel as pack


class DuelPackageChecks(unittest.TestCase):
    def test_dual_world_and_private_data_exclusion(self):
        with TemporaryDirectory() as tmp:
            folder = Path(tmp) / "candidate"
            meta = pack.package(folder)
            self.assertEqual(meta["frontline"]["chunkCount"], 374)
            self.assertEqual(meta["frontline"]["laneSamples"], 1064)
            self.assertEqual(meta["duel"]["walkingCells"], 1763)
            self.assertEqual(len(meta["duel"]["regions"]), 4)
            with self.assertRaises(FileExistsError):
                pack.package(folder)
            with ZipFile(folder / pack.BUNDLE, "a") as archive:
                archive.writestr(pack.WORLD + "/players/private.dat", b"should not ship")
            with self.assertRaisesRegex(ValueError, "archive member"):
                pack.package(folder, check=True)

    def test_missing_or_changed_configuration(self):
        files = pack.read_archive(pack.RELEASE / pack.BUNDLE, pack.WORLD,
                                  pack.BASE | pack.NEW_REGIONS | {pack.CONFIG})
        with TemporaryDirectory() as tmp:
            for label, new in (("missing", None), ("wrong-version", b'{"version":"invalid"}')):
                file = Path(tmp) / (label + ".zip")
                with ZipFile(file, "w") as archive:
                    for name, data in files.items():
                        if name != pack.CONFIG or new is not None:
                            archive.writestr(f"{pack.WORLD}/{name}", new if name == pack.CONFIG else data)
                with self.assertRaisesRegex(ValueError, "archive member|profile mismatch"):
                    pack.inspect_bundle(file, pack.base_world(), pack.Dome())

    def test_realm_is_staged_and_has_no_overworld(self):
        with TemporaryDirectory() as tmp:
            folder = Path(tmp) / "staging"
            pack.export_realm(folder)
            region = folder / "dimensions/myriad/arena_3v3/region"
            self.assertEqual({p.name for p in region.iterdir()},
                             {Path(name).name for name in pack.NEW_REGIONS | pack.OLD_REGIONS})
            self.assertFalse((folder / "dimensions/minecraft").exists())
            self.assertEqual((folder / pack.CONFIG).read_bytes(), pack.DEFINITION.read_bytes())
            self.assertEqual(len([p for p in folder.rglob("*") if p.is_file()]), 20)
            with self.assertRaises(FileExistsError):
                pack.export_realm(folder)


if __name__ == "__main__":
    unittest.main()
