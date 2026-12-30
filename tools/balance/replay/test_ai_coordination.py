"""Deterministic examples for timeline validation and per-match paired rates."""
import hashlib
import json
from pathlib import Path
import tempfile
import unittest

if __package__:
    from . import ai_coordination as coordination, jade_factorial, run_ai_matches as runner
    from .test_ai_matches import named, sample
else:
    import ai_coordination as coordination
    import jade_factorial
    import run_ai_matches as runner
    from test_ai_matches import named, sample


def sha(raw):
    return hashlib.sha256(raw).hexdigest()


def example(uid=1, seed=371, source="a"):
    game = sample(uid, seed=seed, sourceId=source, firstTowerTick=1600, rulesSha256=sha(b"{}"))
    frames = []
    for s in game["seats"]:
        s.update(buildName=s["hero"] + "_first", kills=0, assists=0, deaths=int(s["seatIndex"] in (4, 5)))
    for t in range(0, 121, 10):
        buildings = [{"kind": "CRYSTAL" if tier == 4 else "TOWER", "faction": side, "tier": tier,
                      "hp": 500 if t == 70 and side == "destruction" and tier == 1 else 1000, "maxHp": 1000}
                     for side in ("guardian", "destruction") for tier in (1, 3, 4)
                     if t and (side == "guardian" or t < {1: 80, 3: 110, 4: 120}[tier])]
        heroes = []
        for i, s in enumerate(game["seats"]):
            x = 0 if i < 3 else 100
            if (t == 30 and i in (0, 3, 4)) or (t == 40 and i in (0, 1, 3, 4)) or (t == 50 and i == 1):
                x = 50
            heroes.append(dict(seat=i, faction=s["faction"], hero=s["hero"], lv=5, x=x, z=0,
                               alive=not (i >= 4 and t in (50, 60)), k=0, d=s["deaths"], a=0, dmg=s["heroDamage"],
                               directive="PUSH_TOWER" if i < 2 and t in (50, 60) else "HOLD_MID_LANE"))
        frames.append(dict(tick=t*20+200, elapsedSec=t, phase="PLAYING" if t < 120 else "ENDED",
                           structures=buildings, heroes=heroes))
    game["structures"] = frames[-1]["structures"]
    return game, frames


class Coordination(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)

    def store(self, name, game, frames, map_sha=None, rules=None, plan=None):
        folder = self.root / name
        plan = plan or runner.Case("012345", game["seed"], "normal", "normal")
        if map_sha:
            game["scenarioId"] = "imported-3v3-" + map_sha[:16]
        rules = rules or {}
        game["rulesSha256"] = sha(json.dumps(rules, sort_keys=True, separators=(",", ":")).encode())
        snapshot = json.dumps({"rules": rules, "rulesSha256": game["rulesSha256"]}).encode()
        raw = json.dumps(game).encode()
        case = dict(vars(plan), name=plan.name, status="passed", exitCode=0, sha256=sha(raw),
                    matchId=game["matchId"], rulesSha256=game["rulesSha256"], snapshotSha256=sha(snapshot))
        manifest = {k: game[k] for k in ("sourceId","scenarioId","tempo")}
        if "forcedBuilds" in game and not plan.builds:
            manifest["forcedBuilds"] = game["forcedBuilds"]
        manifest.update(formatVersion=1, cases=[case], sourceFingerprint=sha(game["sourceId"].encode()),
                        mapSha256=map_sha, snapshot=dict(sha256=sha(snapshot), rulesSha256=game["rulesSha256"]))
        target = folder / "runs" / plan.name
        target.mkdir(parents=True)
        if "buildOptions" in game:
            runtime = json.dumps({k: v for k, v in game.items() if k not in ("forcedBuilds", "buildOptions")}).encode()
            case["runtimeSha256"] = sha(runtime)
            (target/"runtime-summary.json").write_bytes(runtime)
        (folder/"summaries").mkdir()
        (folder/"manifest.json").write_text(json.dumps(manifest), encoding="utf-8")
        (folder/"balance-snapshot.json").write_bytes(snapshot)
        (folder/"summaries"/(plan.name+".json")).write_bytes(raw)
        (target/"timeline.jsonl").write_text("".join(json.dumps(f)+"\n" for f in frames), encoding="utf-8")
        return folder

    def experiment(self, prefix="cell", drift=None):
        inputs = []
        for i, bits in enumerate(jade_factorial.CELLS):
            policy, reward, layout = map(int, bits)
            game, frames = example(50 + i, source=bits[:2])
            game["tempo"] = "CHERRY_V3"
            rules = {"battlefield": {"monsters": {"types": {"cherry_jade_beast": {
                "baseExperience": {"value": (109, 140)[reward]}}}}}}
            rules["modeProfiles"] = {"cherry_3v3": {"profile": {"value": "CHERRY_V3"}}}
            camps = {site: {"type": {"value": "cherry_jade_beast"},
                            "position": {"value": {"x": layout, "y": 81, "z": i}}}
                     for i, site in enumerate(jade_factorial.SITES)}
            rules["battlefield"]["maps"] = {"3v3": {"tempoProfile": {"value": "CHERRY_V3"}, "camps": camps}}
            for seat in game["seats"]:
                seat.update(campActivity={}, wingEvents=[])
            if policy and reward:
                site = jade_factorial.SITES[0]
                game["seats"][0].update(campActivity={site: {"trips": 1, "receipts": 1, "hits": 4}},
                                        wingEvents=[{"point": site, "outcome": "lane"}])
            if drift and bits == "111":
                drift(game, rules)
            folder = self.store(prefix + bits, game, frames, str(layout) * 64, rules)
            inputs.append((bits, folder))
        return inputs

    def test_jade_factorial_contrasts(self):
        report = jade_factorial.analyze(self.experiment())
        estimates = report["meanDifferences"]
        self.assertEqual(estimates["AI × 经验"], 5)
        self.assertEqual(estimates["AI"], 2.5)
        self.assertEqual(estimates["点位"], 0)
        self.assertEqual(estimates["AI × 经验 × 点位"], 0)
        self.assertIn("111", jade_factorial.render(report))
        self.assertEqual(report["blocks"][0]["cells"]["111"]["returns"], 1)
        only_last = {bits: float(bits == "111") for bits in jade_factorial.CELLS}
        self.assertEqual(jade_factorial.differences(only_last)["AI × 经验 × 点位"], 1)

    def test_jade_factorial_rejects_partial_or_reused_blocks(self):
        items = self.experiment()
        with self.assertRaisesRegex(ValueError, "incomplete_block"):
            jade_factorial.analyze(items[:-1])
        with self.assertRaisesRegex(ValueError, "reused_match"):
            jade_factorial.analyze(items + items[:1])
        with self.assertRaisesRegex(ValueError, "layout_drift"):
            jade_factorial.analyze(items[:2] + [("011", items[2][1])])

    def test_jade_factorial_rejects_unrelated_rules_or_lost_receipts(self):
        with self.assertRaisesRegex(ValueError, "unrelated_rule_change"):
            jade_factorial.analyze(self.experiment("drift", lambda game, rules: rules.update(tower=2)))
        with self.assertRaisesRegex(ValueError, "unmatched_jade_receipt"):
            jade_factorial.analyze(self.experiment("lost", lambda game, rules: game["seats"][0].update(wingEvents=[])))

    def test_jade_factorial_rejects_reference_map_or_moving_markers(self):
        def wrong_tempo(game, rules):
            rules["modeProfiles"]["cherry_3v3"]["profile"]["value"] = "CHERRY_V4"

        def move_camp(game, rules):
            site = jade_factorial.SITES[0]
            rules["battlefield"]["maps"]["3v3"]["camps"][site]["position"]["value"]["z"] += 1

        with self.assertRaisesRegex(ValueError, "reference_snapshot_does_not_match_import"):
            jade_factorial.analyze(self.experiment("wrong", wrong_tempo))
        with self.assertRaisesRegex(ValueError, "marker_drift"):
            jade_factorial.analyze(self.experiment("moved", move_camp))

    def test_roster_replay_checks_order_runtime_and_batch_builds(self):
        game, frames = example()
        plan = runner.Case(runner.ROSTER[2], 371, "normal", "normal", True, "ABABAB")
        named(game, plan.lineup, True, plan.builds)
        for frame in frames:
            for h in frame["heroes"]:
                h["hero"] = game["seats"][h["seat"]]["hero"]
        folder = self.store("roster", game, frames, plan=plan)
        self.assertEqual(coordination.build([folder])["games"], 1)
        (folder/"runs"/plan.name/"runtime-summary.json").write_text("{}")
        self.assertEqual(coordination.build([folder])["excluded"]["candidate"][0][1], "runtime_mismatch")
        game["buildOptions"] = game["buildOptions"][2:] + game["buildOptions"][:2]
        reordered = self.store("reordered", game, frames, plan=plan)
        self.assertEqual(coordination.build([reordered])["excluded"]["candidate"][0][1], "mismatched_build_order")
        for lineup, code in ((plan.lineup, "../ABC"), ("bad/../ids", plan.builds)):
            bad = runner.Case(lineup, 371, "normal", "normal", False, code)
            with self.assertRaisesRegex(ValueError, "invalid_plan"):
                coordination.load_game(folder, {}, dict(bad.record(), name=bad.name), "all")

    def test_team_frames_hero_frames_edges_and_progress(self):
        folder = self.store("team", *example())
        report = coordination.build([folder])
        self.assertEqual(report["excluded"]["candidate"], [])
        counts = report["rows"][0][0]["counts"]
        expected = {"contact": (3, 18), "shortHanded": (2, 18), "unsupported": (1, 18),
                    "isolatedContact": (1, 5), "multiPush": (2, 16), "splitPush": (1, 2),
                    "pushDamage20": (1, 1), "advantageDamage20": (1, 1), "advantageBreak20": (0, 1)}
        for k, (hits, opportunities) in expected.items():
            self.assertEqual(counts[k], {"hits": hits, "opportunities": opportunities}, k)
        self.assertEqual(report["metrics"]["heroDamagePerMin"]["candidate"], 12.5)
        self.assertIsNone(report["metrics"]["stationaryNoCombatPct"]["candidate"])
        self.assertEqual(report["metrics"]["advantageBreak20"]["candidate"], 0)

    def test_no_new_edge_when_filtering_or_still_pushing(self):
        game, frames = example()
        for h in frames[5]["heroes"][:3]:
            h["lv"] = 7
        row = coordination.build([self.store("scope", game, frames)], scope="even")
        self.assertEqual(row["metrics"]["splitPush"]["candidate"], 0)
        for k in ("advantageDamage20","pushDamage20"):
            self.assertIsNone(row["metrics"][k]["candidate"])
            self.assertEqual(row["metrics"][k]["n"], 0)

    def test_partial_final_window_and_survivor(self):
        _, frames = example()
        for h in frames[-2]["heroes"][3:5]:
            h["alive"] = False
        frames[-2]["heroes"][5]["x"] = 0
        counts = coordination.measure(frames, "all")
        self.assertEqual(counts["advantageBreak20"], {"hits": 1, "opportunities": 2})
        self.assertEqual(counts["isolatedContact"]["opportunities"], 5)
        self.assertEqual(counts["contact"]["hits"], 4)

    def test_pairing_weight_and_zero_denominator(self):
        new1 = self.store("new1", *example(1, 12, "new"))
        game, frames = example(2, 13, "new")
        frames[5]["heroes"][1]["x"] = 0
        frames[6]["heroes"][1]["directive"] = "HOLD_MID_LANE"
        new2 = self.store("new2", game, frames)
        old1 = self.store("old1", *example(3, 12))
        game, frames = example(4, 13)
        for h in frames[5]["heroes"] + frames[6]["heroes"]:
            h["directive"] = "HOLD_MID_LANE"
        old2 = self.store("old2", game, frames)
        self.assertEqual(coordination.build([new1, new2])["metrics"]["splitPush"]["candidate"], 25)
        report = coordination.build([new1,new2], [old2,old1])
        self.assertEqual(report["games"], 2)
        self.assertEqual(report["metrics"]["contact"]["n"], 2)
        self.assertEqual(report["metrics"]["splitPush"]["n"], 1)
        self.assertEqual(report["metrics"]["splitPush"]["change"], 0)
        coordination.write(report, self.root)
        self.assertIn("50.00 (1/2)", (self.root/"ai-coordination.md").read_text(encoding="utf-8"))
        self.assertEqual(json.loads((self.root/"ai-coordination.json").read_text())["games"], 2)

    def test_no_cross_map_rule_build_seed_or_reused_match(self):
        old = self.store("old", *example(), map_sha="c"*64)
        new = self.store("new", *example(2, source="new"), map_sha="c"*64)
        self.assertEqual(coordination.build([new], [old])["games"], 1)
        game, frames = example(3)
        game["seats"][0]["buildName"] = "other"
        for candidate in (self.store("build", game, frames, map_sha="c"*64),
                          self.store("suffix", *example(4), map_sha="c"*63+"0"),
                          self.store("rules", *example(5), map_sha="c"*64, rules={"version": 2}),
                          self.store("seed", *example(6, 17), map_sha="c"*64), old):
            result = coordination.build([candidate], [old])
            self.assertEqual(result["games"], 0)
            self.assertTrue(all(result["excluded"].values()))
        extra = self.store("extra", *example(7, source="new"), map_sha="c"*64)
        self.assertEqual(coordination.build([new,extra], [old])["games"], 0)
        self.assertEqual(coordination.build([old,new])["games"], 0)
        self.assertEqual(coordination.build([old,old])["games"], 1)

    def test_forced_builds_do_not_pollute_seeded_pairs(self):
        def batch(uid, code, forced):
            game, frames = example(uid)
            if forced:
                game["forcedBuilds"] = code
            for i, seat in enumerate(game["seats"]):
                seat["buildName"] = coordination.stats.HERO_BUILDS[seat["hero"]][code[i] == "B"]
            return self.store(str(uid), game, frames)

        baseline = batch(1, "ABBBBB", False)
        natural = batch(2, "ABBBBB", False)
        explicit = batch(3, "ABBBBB", True)
        changed = batch(4, "ABABBB", True)
        explicit_ref = batch(5, "ABBBBB", True)
        control = coordination.build([natural, explicit, changed], [baseline])
        self.assertEqual(control["games"], 1)
        self.assertIsNone(control["rows"][0][0]["forcedBuilds"])
        self.assertEqual(coordination.build([explicit, changed], [baseline])["games"], 0)
        self.assertEqual(coordination.build([explicit, changed], [explicit_ref])["games"], 1)
        path = explicit/"manifest.json"
        manifest = json.loads(path.read_text())
        manifest["forcedBuilds"] = "ABABBB"
        path.write_text(json.dumps(manifest))
        result = coordination.build([explicit])
        self.assertEqual(result["games"], 0)
        self.assertEqual(result["excluded"]["candidate"][0][1], "manifest_build_mismatch")

    def test_bad_or_missing_inputs_are_reported(self):
        invalid = []
        for name, mutate in (("gap", lambda f: f.pop(4)),
                             ("end", lambda f: f.pop()),
                             ("hero", lambda f: f[3]["heroes"][2].update(hero="wrong")),
                             ("stats", lambda f: f[-1]["heroes"][0].update(dmg=999)),
                             ("building", lambda f: f[4]["structures"].pop(1)),
                             ("nan", lambda f: f[5]["heroes"][1].update(x=float("nan")))):
            game, frames = example()
            mutate(frames)
            invalid.append(self.store(name, game, frames))
        for name, target in (("snapshot","balance-snapshot.json"),("missing","runs/*/timeline.jsonl"),
                             ("summary","summaries/*.json")):
            folder = self.store(name,*example())
            next(folder.glob(target)).unlink()
            invalid.append(folder)
        failed = self.store("failed",*example())
        path = failed/"manifest.json"
        manifest = json.loads(path.read_text())
        manifest["cases"][0]["status"] = "failed"
        path.write_text(json.dumps(manifest))
        result = coordination.build(invalid + [failed])
        self.assertEqual(result["games"], 0)
        self.assertEqual(len(result["excluded"]["candidate"]), len(invalid)+1)


if __name__ == "__main__":
    unittest.main()
