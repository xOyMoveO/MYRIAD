"""Guard denominators and pairing independently of the Java evaluator."""
import copy
import json
import tempfile
import unittest
from pathlib import Path

from tools.balance.macro.review import classify, compare, positions


class ReviewTests(unittest.TestCase):
    def test_regions(self):
        for tempo in ("CHERRY_V3", "CLOUDFORGE_V1"):
            geom = positions(tempo)
            for label, (x, z) in [("base", geom[1][0]), ("pit", geom[2])]:
                self.assertEqual(classify(dict(x=x, z=z), geom, 12), label)
        geom = ([(0, 0), (100, 0)], [(0, 0), (100, 0)], (50, 40))
        self.assertEqual(classify(dict(x=50, z=12), geom, 12), "lane")
        self.assertEqual(classify(dict(x=50, z=12), geom, 8), "side")

    def test_pair(self):
        seats = [dict(hero=str(i), faction="guardian" if i < 3 else "destruction", difficulty="normal",
                      assistPercent=100, buildName="A", wingEvents=[], wingGold=0, wingXp=0,
                      aliveTicks=600, stationaryNoCombatTicks=0, raidKills=0, directiveTicks={},
                      macroEvaluations=1, deferredMacros=0) for i in range(6)]
        data = dict(final=True, endReason="crystal", crystalTick=840, durationSeconds=42, seats=seats,
                    tempo="CHERRY_V3", scenarioId="map", rulesSha256="rules", sourceId="baseline", seed=371,
                    firstTowerTick=500, winner="guardian", crabKills=0, matchAiPerf={"p95Ms": .2})
        lane = positions(data["tempo"])[0]
        x, z = lane[len(lane) // 2]
        row = [dict(seat=i, faction=s["faction"], x=x, z=z, alive=i < 5, dmg=0, taken=0, heal=0,
                    lv=1, totalGold=0, hero=s["hero"], directive="HOLD_MID_LANE") for i, s in enumerate(seats)]
        frames = []
        for elapsed in (10, 20, 30, 40, 42):
            heroes = copy.deepcopy(row)
            heroes[0]["dmg"] = elapsed
            heroes[3].update(x=1000, z=1000, directive="CLEAR_WING_CAMP")
            if elapsed == 40:
                heroes[3].update(assignment="DEFEND", directive="HOLD_MID_LANE")
            tower = dict(faction="destruction", kind="tower", tier=1, hp=1000-elapsed)
            frames.append(json.dumps(dict(elapsedSec=elapsed, heroes=heroes, structures=[tower])))

        with tempfile.TemporaryDirectory() as root:
            left, right = Path(root) / "left", Path(root) / "right"
            for folder in [left, right]:
                (folder / "summaries").mkdir(parents=True)
                (folder / "runs/one").mkdir(parents=True)
                (folder / "runs/one/timeline.jsonl").write_text("\n".join(frames))
                (folder / "manifest.json").write_text(json.dumps({"mapSha256": "map"}))
                (folder / "summaries/one.json").write_text(json.dumps(data))
            c = compare(left, right)["after"]["phases"]["all"]
            self.assertEqual(c["threeAlive"], 2)
            self.assertEqual(c["quietMember"], 2)
            self.assertEqual(c["active"], 2)
            self.assertEqual(c["withFarm"], 2)
            self.assertEqual(c["defendingNext"], 1)
            self.assertEqual(c["lostHpWhileFarm"], 20)
            self.assertEqual(len(compare(left, right)["after"]["exposure"]), 2)
            data["seats"][1]["buildName"] = "B"
            (right / "summaries/one.json").write_text(json.dumps(data))
            with self.assertRaisesRegex(ValueError, "roster"):
                compare(left, right)
            data["endReason"] = "timeout"
            with self.assertRaisesRegex(ValueError, "non-crystal"):
                (right / "summaries/one.json").write_text(json.dumps(data))
                compare(left, right)
