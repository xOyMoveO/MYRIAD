"""In-memory game data and temporary batch files only. No map or server access."""
from contextlib import redirect_stdout
from copy import deepcopy
import io
import json
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch

if __package__:
    from . import lineup_audit as audit
    from .test_ai_coordination import example, sha
else:
    import lineup_audit as audit
    from test_ai_coordination import example, sha


class LineupAudit(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name)

    def store(self, idx, lineup="012345", swap=False, code="BAABBB", seed=93, source="source",
              map_sha=None, tier="normal", short=False, status="passed", uid=None):
        folder = self.root / str(idx)
        game, frames = example(idx if uid is None else uid, seed, source)
        plan = audit.runner.Case(lineup, seed, tier, tier, swap)
        if not short:
            for t in range(120, 181, 10):
                frames.insert(-1, dict(deepcopy(frames[-2]), tick=t*20+200, elapsedSec=t))
            frames[-1].update(tick=4000, elapsedSec=190)
            game.update(durationSeconds=190, elapsedTicks=3800, crystalTick=3800)
        for i, seat in enumerate(game["seats"]):
            digit = int(lineup[(i+3*swap) % 6])
            hero = audit.runner.HEROES[digit]
            seat.update(hero=hero, difficulty=tier, buildName=audit.stats.HERO_BUILDS[hero][code[digit]=="B"])
            if not short:
                seat["aliveTicks"] += 1400
            for frame in frames:
                frame["heroes"][i].update(hero=hero, totalGold=1000+digit*10, lv=2+digit)
                if digit == 0 and frame["elapsedSec"] == 30:
                    frame["heroes"][i]["directive"] = "CLEAR_WING_CAMP"
        if map_sha:
            game["scenarioId"] = "imported-3v3-" + map_sha[:16]
        snapshot = json.dumps(dict(rules={}, rulesSha256=sha(b"{}"))).encode()
        runtime = json.dumps(game).encode()
        raw = json.dumps(dict(game, forcedBuilds=code)).encode()
        record = dict(vars(plan), name=plan.name, exitCode=0, status=status, matchId=game["matchId"],
                      sha256=sha(raw), runtimeSha256=sha(runtime), snapshotSha256=sha(snapshot),
                      rulesSha256=sha(b"{}"))
        manifest = dict(formatVersion=1, cases=[record], forcedBuilds=code, sourceId=source,
                        sourceFingerprint=sha(source.encode()), mapSha256=map_sha, tempo=game["tempo"],
                        scenarioId=game["scenarioId"], snapshot=dict(sha256=sha(snapshot), rulesSha256=sha(b"{}")))
        run = folder / "runs" / plan.name
        run.mkdir(parents=True)
        (folder/"summaries").mkdir()
        (folder/"balance-snapshot.json").write_bytes(snapshot)
        (folder/"manifest.json").write_text(json.dumps(manifest))
        (folder/"summaries"/(plan.name+".json")).write_bytes(raw)
        (run/"runtime-summary.json").write_bytes(runtime)
        (run/"timeline.jsonl").write_text("".join(json.dumps(f)+"\n" for f in frames))
        return folder

    def test_complete_orientations_and_cohorts(self):
        dirs = [self.store(2*i + int(s), a+b, s)
                for i, (a, b) in enumerate(audit.TEAMS.items()) for s in (False, True)]
        out = self.root/"results"
        with redirect_stdout(io.StringIO()):
            self.assertEqual(audit.main(["--inputs", *map(str, reversed(dirs)), "--output", str(out)]), 0)
        data = json.loads((out/"lineup-audit.json").read_bytes())
        self.assertEqual((data["groups"], data["matches"], data["builds"]), (10, 20, "BAABBB"))
        self.assertEqual(data["summary"], dict(guardianWins=20, compositionSweeps=0, splitPairs=10,
                                               loserNoTower=20, earlyCampMatches=20))
        first = data["rows"][0]
        self.assertEqual((first["key"], first["wins"], first["gold180"], first["level180"]),
                         ("012|345", 1, -90, -9))
        self.assertEqual((first["firstTower"], first["firstTowerKnown"]), (1, 2))
        self.assertEqual((first["earlyCamp"], first["opponentEarlyCamp"]), (2, 0))
        groups = {r["id"]: r for r in data["cohorts"]}
        for label, n in {"qingluo": 10, "twoRanged": 9, "threeRanged": 1, "frontPair": 4,
                         "qingVsTian": 6, "qingOnlyRanged": 3}.items():
            self.assertEqual((groups[label]["pairs"], groups[label]["split"]), (n,n))
        self.assertEqual(groups["threeRanged"]["gold180"], -10)
        self.assertEqual(groups["threeRanged"]["opponentEarlyCamp"], 2)
        self.assertIn("10/10", (out/"lineup-audit.md").read_text())

    def test_missing_repeated_and_ambiguous(self):
        left, right = self.store(1), self.store(2, swap=True)
        failed = self.store(3, "013245", status="failed")
        data = audit.build([left, right, left, failed])
        self.assertEqual(data["groups"], 1)
        self.assertEqual(len(data["missing"]), 18)
        self.assertCountEqual([issue[1] for issue in data["excluded"]], ["failed", "duplicate_or_conflicting_match"])
        repeated = audit.build([left, right, self.store(4)])
        self.assertEqual(repeated["matches"], 0)
        self.assertIn(["012", "guardian", "ambiguous"], repeated["missing"])
        self.assertEqual(audit.build([left, self.store(5, swap=True, uid=1)])["groups"], 0)
        self.assertEqual(audit.build([left, self.store(6, "021345", True)])["groups"], 0)

    def test_strict_condition_and_short_followup(self):
        left = self.store(1, map_sha="a"*64)
        for n, kw in enumerate([dict(map_sha="a"*63+"b"),dict(seed=94),dict(tier="hard"),
                                dict(code="BBBBBB"),dict(source="other")], start=2):
            right = self.store(n, swap=True, **{"map_sha":"a"*64, **kw})
            data = audit.build([left, right])
            self.assertEqual(data["groups"], 0)
            self.assertTrue(all(r[1]=="mixed_conditions" for r in data["excluded"]))
        short = self.store(8, swap=True, short=True, map_sha="a"*64)
        data = audit.build([left, short])
        self.assertIsNone(data["rows"][0]["gold180"])
        self.assertEqual(data["cohorts"][0]["gold180Pairs"], 0)
        next(short.glob("runs/*/runtime-summary.json")).write_text("{}")
        self.assertIn("runtime_mismatch", [r[1] for r in audit.build([left, short])["excluded"]])

    def test_plan_is_data_only(self):
        with patch.object(audit.runner,"launch",side_effect=AssertionError), \
             patch.object(audit.runner,"prepare_map",side_effect=AssertionError), \
             redirect_stdout(io.StringIO()) as out:
            audit.main(["--plan","--output",str(self.root/"none"),"--world","not read",
                        "--seed","93","--tier","hard","--builds","BAABBB"])
        rows = json.loads(out.getvalue())
        self.assertEqual(len({r["case"] for r in rows}), 20)
        self.assertEqual(sum("--swap" in r["argv"] for r in rows), 10)
        self.assertTrue(all("single" in r["argv"] and "not read" in r["argv"] for r in rows))
        self.assertFalse((self.root/"none").exists())

    def test_rejects_roster_panels(self):
        with self.assertRaisesRegex(ValueError, "requires_legacy_lineup"):
            audit.observe(self.root, {}, {"lineup": audit.runner.ROSTER[0]})


if __name__ == "__main__":
    unittest.main()
