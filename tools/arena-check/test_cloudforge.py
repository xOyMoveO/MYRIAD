# /// script
# requires-python = ">=3.10"
# dependencies = ["nbtlib==2.0.4", "pillow", "numpy"]
# ///
"""Independent checks after cloudforge.py writes the installation candidates."""
import json
import unittest
from pathlib import Path
from tempfile import TemporaryDirectory
from zipfile import ZipFile

from PIL import Image
import cloudforge as cf
import package_duel as duel
import prepare_ai_map as importer


class CloudforgeTests(unittest.TestCase):
    out = cf.ROOT/"build/cloudforge"
    manifest = json.loads((cf.DEST/"cloudforge.json").read_bytes())

    def read(self, path, name, prefix=""):
        self.assertEqual(cf.info(path.read_bytes()),self.manifest[name])
        with ZipFile(path) as z:
            self.assertIsNone(z.testzip())
            self.assertEqual(len(z.namelist()),len(set(z.namelist())))
            self.assertTrue(all(p.startswith(prefix) and ".." not in p and not Path(p).is_absolute() for p in z.namelist()))
            return {p.removeprefix(prefix):z.read(p) for p in z.namelist()}

    def test_terrain(self):
        cf.verify(cf.floor())
        self.assertEqual(len(cf.SPEC["brush"]),8)
        self.assertEqual(cf.configs(),json.loads((cf.DEST/"contract.json").read_bytes()))
        art=cf.ASSETS/f"gui/minimap/maps/{cf.MAP}.png"
        with Image.open(art) as png:
            self.assertEqual(png.size,(1960,868))
        self.assertEqual(cf.info(art.read_bytes()),self.manifest["backdrop"])

    def test_archives(self):
        addon=self.read(cf.DEST/"arena.zip","addon")
        world=self.read(self.out/"cloudforge.zip","single","Cloudforge/")
        dual=self.read(self.out/"cloudforge-dome.zip","dual","Cloudforge_Dome/")
        realm=self.read(self.out/"cloudforge-realm.zip","realm")
        configs={f"myriad_arenas/3v3/{stem}.json" for stem in importer.CONFIGS}
        region={f"{cf.OVERWORLD}/region/r.{x}.{z}.mca" for x in (-1,0) for z in (-1,0)}
        self.assertEqual(set(world), (duel.BASE-duel.OLD_REGIONS)|region)
        self.assertEqual(len(addon),10)
        self.assertEqual(len(realm),16)
        for path in configs|region:
            expected=path.replace(str(cf.OVERWORLD),"dimensions/myriad/arena_3v3")
            self.assertEqual(addon[expected.replace("myriad_arenas/3v3/","myriad_arenas/cloudforge/")],world[path])
            self.assertEqual(realm[expected],world[path])
        with ZipFile(duel.RELEASE/duel.BUNDLE) as old:
            for name in duel.NEW_REGIONS|{duel.CONFIG}:
                self.assertEqual(dual[name],old.read(duel.WORLD+"/"+name))
                self.assertEqual(realm[name.replace(str(cf.OVERWORLD),"dimensions/myriad/arena_3v3")],dual[name])
        self.assertEqual({k:v for k,v in dual.items() if k in world},world)
        self.assertEqual(json.loads(realm["myriad_arena_selection.json"])["dimension"],"myriad:arena_3v3")

    def test_import(self):
        with TemporaryDirectory() as temp:
            with ZipFile(self.out/"cloudforge.zip") as z:
                z.extractall(temp)
            world=Path(temp)/"Cloudforge"
            meta=importer.prepare(world,inspect=True)
            self.assertEqual(meta["mapSha256"],self.manifest["mapSha256"])
            self.assertEqual(meta["chunkCount"],220)
            for stem,change in (
                ("match_tempo",lambda c:c["banks"]["gates"].pop()),
                ("match_tempo",lambda c:c.pop("profile")),
                ("minimap",lambda c:c.update(backdrop="myriad:minimap/maps/cherry_rift_frontline_3v3_v3")),
                ("monster_spawns",lambda c:c["points"][0].update(type="unknown")),
                ("monster_spawns",lambda c:c["points"][0].update(id=c["points"][1]["id"])),
                ("lane_layout",lambda c:c["towers"][0].update(y=75))):
                path=world/importer.ARENA/f"myriad_{stem}.json"
                original=path.read_bytes()
                changed=json.loads(original)
                change(changed)
                path.write_text(json.dumps(changed))
                with self.subTest(stem=stem),self.assertRaises(ValueError):
                    importer.prepare(world,inspect=True)
                path.write_bytes(original)


if __name__=="__main__":
    unittest.main()
