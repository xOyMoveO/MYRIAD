"""Region definitions, denominators and evidence boundaries for field comparisons."""
import unittest

if __package__:
    from . import ai_regions as regions
else:
    import ai_regions as regions


class Regions(unittest.TestCase):
    def test_lane_has_precedence_and_mirrored_wings(self):
        for x, z in regions.MID[1:-1]:
            if abs(x) < 104:
                self.assertEqual(regions.region(x+.5, z+.5), "lane")
        for side, k in [("east", 1), ("west", -1)]:
            for x, z, area in [(25, 16, "Crossing"), (51, 17, "Garden"), (80, 25, "Grove"), (67, -75, "Industry")]:
                self.assertEqual(regions.region(x*k+.5, z*k+.5), side + area)
        self.assertEqual(regions.region(29.5, 46.5), "crab")
        self.assertEqual(regions.region(-137.5, 35.5), "base")

    def test_contact_does_not_imply_damage(self):
        hero = dict(x=-25, z=-16, faction="guardian", alive=True)
        pair = [hero, dict(hero, x=-24, faction="destruction")]
        frames = [dict(elapsedSec=t, heroes=pair) for t in (10, 20, 22)]
        data = dict(seats=[], durationSeconds=22, winner="guardian")
        stats = regions.aggregate(data, frames)
        self.assertEqual(stats["areas"], {"alive": {"westCrossing": 2}, "near": {"westCrossing": 2}})
        self.assertEqual(stats["cells"]["near"], {"-7,-4": 1, "-6,-4": 1})
        pair[1]["alive"] = False
        self.assertNotIn("near", regions.aggregate(data, frames)["areas"])

    def test_legacy_and_incomplete_damage(self):
        seat = dict(hero="luoxia", wingEvents=[], wingHits=0, brushEntries=1, brushInsideTicks=5,
                    brushHoldTicks=0, raidStarts=0, raidConfirmations=0, raidHits=0, raidKills=0,
                    aliveTicks=60, heroDamage=52)
        data = dict(seats=[seat], durationSeconds=3, winner="guardian")
        self.assertFalse(regions.aggregate(data, [])["damageRecorded"])
        seat["heroDamageCells"] = {"6,4": 51.8}
        self.assertEqual(regions.aggregate(data, [])["areas"]["damage"], {"eastCrossing": 51.8})
        seat["heroDamage"] = 101
        with self.assertRaisesRegex(ValueError, "hero_damage_mismatch"):
            regions.aggregate(data, [])

    def test_pairs_require_same_plan_and_distinct_matches(self):
        a = {"game": {"matchId": "a", "forcedBuilds": None}}
        for b in (a, {"other": a["game"]}, {"game": {"matchId": "b", "forcedBuilds": "AAAAAA"}}):
            with self.assertRaises(ValueError):
                regions.compare(a, b)
