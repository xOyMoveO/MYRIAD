"""Synthetic records and a fake launcher only. Real launches use run_ai_matches.py."""
from contextlib import redirect_stderr, redirect_stdout
import io
import hashlib
import json
import os
from pathlib import Path
from subprocess import CompletedProcess
import tempfile
import unittest
from unittest.mock import patch

if __package__:
    from . import ai_matches as stats, run_ai_matches as runner
else:
    import ai_matches as stats
    import run_ai_matches as runner


def sample(uid=1, blue="normal", red="normal", swap=False, winner="guardian", **extra):
    heroes = runner.HEROES[3:] + runner.HEROES[:3] if swap else runner.HEROES
    seats = [{"seatIndex": i, "hero": hero, "faction": stats.SIDES[i // 3],
              "difficulty": blue if i < 3 else red, "assistPercent": stats.ASSIST.copy(), "level": 5,
              "aliveTicks": 2200, "deadTicks": 200, "totalGoldEarned": 1234, "basicAccepted": 10,
              "basicRejected": 0, "skillAccepted": [1, 2, 3, 0], "skillRejected": [0, 0, 0, 0],
              "stanceTicks": {"RETREAT": 220}, "heroDamage": i * 10, "targetSwitches": 2,
              "visibleFocusTicks": 600, "stuckStage2Ticks": 0, "stuckStage3Ticks": 0}
             for i, hero in enumerate(heroes)]
    return {"matchId": f"{uid:08x}-a", "sourceId": "unit", "final": True, "endReason": "crystal", "winner": winner,
            "arenaId": "3v3", "scenarioId": "mirrored-mid-v1", "seed": 371, "tempo": "CHERRY_V4",
            "durationSeconds": 120, "elapsedTicks": 2400, "firstTowerTick": 1200, "crystalTick": 2400,
            "aiPerf": {"p95Ms": 2, "samples": 512}, "seats": seats, **extra}


def controlled(uid, code, **extra):
    data = sample(uid, rulesSha256=hashlib.sha256(b"{}").hexdigest(), forcedBuilds=code, **extra)
    for s in data["seats"]:
        s["buildName"] = stats.HERO_BUILDS[s["hero"]][code[runner.HEROES.index(s["hero"])] == "B"]
    return data


def named(game, lineup, swap=False, builds=None):
    """Model the running JVM's choice labels, independent of Python's historical six."""
    ids = runner.parse_lineup(lineup)
    options = [[h, h + "_alpha", h + "_beta"] for h in ids]
    game["buildOptions"] = options
    if builds:
        game["forcedBuilds"] = builds
    for i, seat in enumerate(game["seats"]):
        n = (i + 3*swap) % 6
        seat.update(hero=ids[n], buildName=options[n][2 if builds and builds[n] == "B" else 1],
                    directiveTicks={"PUSH_TOWER": 20, "HOLD_MID_LANE": 100})
    return game


def log_text(path):
    return ("Will run tests matching myriad:ai_full_match (1 tests)\n"
            "[ai-full] seed=371 swap=false lineup=012345 blue=NORMAL red=NORMAL\n"
            f'[ai-full] winner="guardian" crystal=2400 report={path}\n'
            "1 GAME TESTS COMPLETE\nAll 1 required tests passed\nBUILD SUCCESSFUL\n")


def arena_info(run="0123456789ab", digest="c" * 64, **extra):
    return {"scenarioId": "imported-3v3-" + digest[:16], "mapSha256": digest, "tempo": "CHERRY_V3",
            "chunkCount": 374, "runId": run, "runDir": "run-fabric-gametest/map-" + run, **extra}


class Reports(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.temp = Path(tmp.name)
        # Fake launchers have no JVMs. Do not inspect live sessions or reserve their slot.
        self.enterContext(patch.object(runner.session_capacity, "owned_processes", return_value=set()))
        self.enterContext(patch.object(runner.session_capacity, "_record", return_value=self.temp / "slot.json"))

    def store(self, name, data):
        path = self.temp / (name + ".json")
        path.write_text(json.dumps(data), encoding="utf-8")
        return path

    def test_fingerprint_excludes_finder_settings_but_keeps_new_gameplay_files(self):
        root = self.temp / "src/main/java"
        root.mkdir(parents=True)
        with patch.object(runner, "ROOT", self.temp):
            original = runner.fingerprint()
            (root / ".DS_Store").write_bytes(b"view")
            self.assertEqual(original, runner.fingerprint())
            (root / "New.java").write_text("class New {}")
            self.assertNotEqual(original, runner.fingerprint())

    def test_independent_branches_keep_template_and_forced_comparisons_strict(self):
        data = named(sample(), ",".join(runner.HEROES))
        row = data["seats"][0]
        row["buildName"] += "_ABA"
        stats.validate(data)
        data["forcedBuilds"] = "AAAAAA"
        with self.assertRaisesRegex(ValueError, "mismatched_forced_builds"):
            stats.validate(data)
        del data["forcedBuilds"]
        row["buildName"] += "B"
        with self.assertRaisesRegex(ValueError, "mismatched_build_options"):
            stats.validate(data)

    def test_denominators_and_missing_measurements(self):
        report = stats.build([self.store("a", sample())])
        cohort = report["candidate"]
        tier, = cohort["byDifficulty"]
        self.assertEqual(tier["games"], 1)
        self.assertEqual(tier["win"]["n"], 0)
        self.assertIsNone(tier["win"]["wilson95"])
        self.assertEqual(tier["metrics"]["heroDamagePerMin"]["n"], 1)
        self.assertEqual(tier["metrics"]["heroDamagePerMin"]["mean"], 12.5)
        self.assertEqual(tier["metrics"]["switchesPerFocusMin"]["mean"], 4)
        self.assertEqual(tier["metrics"]["retreatPct"]["mean"], 10)
        self.assertEqual(tier["metrics"]["basicRejectedPct"]["mean"], 0)
        self.assertEqual(tier["metrics"]["skillPerMin"]["mean"], 3)
        self.assertIsNone(cohort["overall"]["metrics"]["p95Ms"]["mean"])  # rolling window only
        self.assertIsNone(tier["metrics"]["observationAgeTicks"]["mean"])
        self.assertAlmostEqual(stats.wins([True])["wilson95"][0], .20655, places=4)
        self.assertEqual(stats.wins([False])["wilson95"][0], 0)
        stats.write(report, self.temp)
        self.assertIn("未测", (self.temp / "ai-matches.md").read_text(encoding="utf-8"))
        self.assertEqual(json.loads((self.temp / "ai-matches.json").read_text())["formatVersion"], 1)

    def test_motion_buckets_and_quiet_duration(self):
        legacy = sample(1)
        current = sample(2)
        for i, seat in enumerate(current["seats"]):
            seat.update(lowMotionAliveTicks=440, lowMotionCombatTicks=220, lowMotionReturnTicks=60,
                        stationaryNoCombatTicks=160, longestStationaryNoCombatTicks=(i + 1) * 20,
                        stationaryStances={"POKE": 160})
        report = stats.build([self.store("old", legacy), self.store("new", current)])
        row, = report["candidate"]["byDifficulty"]
        self.assertEqual(row["longestQuietSeconds"], 6)
        self.assertEqual(row["metrics"]["lowMotionCombatPct"], {"n": 1, "mean": 10, "median": 10})
        self.assertAlmostEqual(sum(row["metrics"][field]["mean"] for field in
                                   ("lowMotionCombatPct", "lowMotionReturnPct", "stationaryNoCombatPct")), 20)
        current["seats"][0]["lowMotionReturnTicks"] = 40
        self.assertIsNone(stats.seat_metrics(current["seats"][0], 120)["stationaryNoCombatPct"])

    def test_split_xp_matches_and_legacy_income(self):
        data = sample()
        self.assertFalse(stats.validate(data))
        data["seats"][0]["assistPercent"]["xp"] = 105
        with self.assertRaisesRegex(ValueError, "assisted_or_partial_assist"):
            stats.validate(data, assume_default_assist=True)
        del data["seats"][0]["assistPercent"]["xp"]
        with self.assertRaisesRegex(ValueError, "assisted_or_partial_assist"):
            stats.validate(data)
        for seat in data["seats"][1:]:
            del seat["assistPercent"]["xp"]
        self.assertFalse(stats.validate(data))

    def test_quarantine_and_input_errors(self):
        non_default = sample(1)
        non_default["seats"][0]["assistPercent"]["tank"] = 105
        partial = sample(2)
        del partial["seats"][0]["assistPercent"]
        bad = sample(3)
        bad["seats"][0]["hero"] = bad["seats"][-1]["hero"]
        malformed = self.temp / "malformed.json"
        malformed.write_text("{}", encoding="utf-8")
        paths = [self.store(str(i), d) for i, d in enumerate([
            non_default, partial, bad, sample(4, final=False), sample(5, winner=""),
            sample(6, endReason="abort"), sample(7, crystalTick=2000),
            sample(8, seats=sample()["seats"][:5]), sample(9), sample(9, winner="destruction")])]
        self.assertEqual(len(paths), 10)
        r = stats.build([self.temp / "*.json"], assume_default_assist=True)["candidate"]["coverage"]
        self.assertEqual(r["accepted"], 0)
        self.assertEqual(len(r["excluded"]), 11)
        self.assertEqual(sum(e["reason"] == "conflicting_match_id" for e in r["excluded"]), 2)

    def test_dedup_and_no_shared_matches(self):
        copy = self.store("latest-summary", sample())
        candidate = self.store("regular-summary", sample())
        base = self.store("baseline", sample(2))
        r = stats.build([copy, candidate, base], [base])
        self.assertEqual(r["candidate"]["coverage"]["accepted"], 1)
        self.assertEqual(r["baseline"]["coverage"]["accepted"], 0)
        self.assertEqual(r["comparison"]["conditions"], 0)
        self.assertEqual({row["reason"] for row in r["candidate"]["coverage"]["excluded"]},
                         {"duplicate", "both_cohorts"})

    def test_legacy_requires_assumption_and_matching_game_log(self):
        legacy = sample(2)
        for s in legacy["seats"]:
            del s["assistPercent"]
        for key in ("scenarioId", "arenaId", "seed", "sourceId"):
            del legacy[key]
        current, old = [self.store("cur", sample())], [self.store("old", legacy)]
        self.assertEqual(stats.build(current, old)["baseline"]["coverage"]["accepted"], 0)
        self.assertEqual(stats.build(current, old, assume_default_assist=True)["comparison"]["conditions"], 0)
        args = dict(assume_default_assist=True, legacy_fixture=["3v3", "mirrored-mid-v1"])
        sibling = old[0].with_suffix(".log")
        sibling.write_text(log_text("other-12345678-summary.json"))
        self.assertEqual(stats.build(current, old, **args)["comparison"]["conditions"], 0)
        sibling.write_text(log_text("verified-00000002-summary.json"))
        result = stats.build(current, old, **args)
        self.assertEqual(result["baseline"]["coverage"]["assumedAssist"], 1)
        self.assertEqual(result["comparison"]["conditions"], 1)

    def test_difficulty_and_side_crossovers(self):
        cases = [sample(1, "easy", "hard", winner="destruction"), sample(2, "hard", "easy"),
                 sample(3, "easy", "hard", True, "destruction"), sample(4, "normal", "easy", seed=2),
                 sample(5, "easy", "normal", seed=3)]
        results = stats.build([self.store(str(i), m) for i, m in enumerate(cases)])["candidate"]
        swap, = results["difficultyCrossovers"]
        self.assertEqual(swap["highWinRate"], 1)
        side, = results["sideCrossovers"]
        self.assertEqual(side["guardianWinRate"], .5)
        self.assertEqual(side["firstLineupWinRate"], 1)
        self.assertEqual(next(t for t in results["byDifficulty"] if t["difficulty"] == "hard")["win"]["n"], 3)

    def test_swapping_difficulty_cancels_fixed_lineup_damage_and_pick_bias(self):
        games = [sample(1, "easy", "hard"), sample(2, "hard", "easy")]
        for game in games:
            for s in game["seats"]:
                if s["difficulty"] == "hard":
                    s["heroDamage"] += 160
        cohort = stats.build([self.store(str(i), m) for i, m in enumerate(games)])["candidate"]
        effect, = cohort["difficultyEffects"]
        self.assertEqual(effect["tied"], 1)
        self.assertEqual(effect["positiveAmongDecided"]["n"], 0)
        self.assertEqual(effect["highMinusLow"]["heroDamagePerMin"]["mean"], 80)
        self.assertEqual(effect["highMinusLow"]["heroDamagePerMin"]["n"], 1)

    def test_no_crossover_between_scenarios_or_sources(self):
        first = self.store("current", sample(1, "easy", "hard"))
        other_map = self.store("layout", sample(2, "hard", "easy", scenarioId="close-mid-v1"))
        other_branch = self.store("version", sample(3, "hard", "easy", sourceId="other"))
        cohort = stats.build([first, other_map, other_branch])["candidate"]
        self.assertEqual(cohort["difficultyCrossovers"], [])
        self.assertEqual(len(cohort["byMap"]), 2)
        reference = self.store("ref", sample(4, "easy", "hard"))
        mixed = self.store("second", sample(5, "easy", "hard", sourceId="other"))
        result = stats.build([first, mixed], [reference])["comparison"]
        self.assertEqual(result["mixedVersionConditionsExcluded"], 1)
        self.assertEqual(result["conditions"], 0)

    def test_pairing_controls_arena_seed_seats_and_difficulty(self):
        reference = self.store("ref", sample(1))
        others = [sample(2, swap=True), sample(3, seed=372), sample(4, scenarioId="fixture-v1"),
                  sample(5, "hard", "easy"), sample(6, tempo="CHERRY_V3"), sample(7, arenaId="other")]
        for i, payload in enumerate(others):
            pair = stats.build([self.store(f"other-{i}", payload)], [reference])["comparison"]
            self.assertEqual(pair["conditions"], 0)
        extra = sample(11)
        for s in extra["seats"]:
            s["basicAccepted"] = 18
        result = stats.build([self.store("v1", sample(10)), self.store("v2", extra)], [reference])["comparison"]
        self.assertEqual(result["conditions"], 1)
        self.assertEqual(result["candidateGames"], 2)
        self.assertEqual(result["metrics"]["basicPerMin"]["mean"], 2)
        self.assertEqual(len(result["byHero"]), 6)

    def test_panel_sizes_and_unique_cases(self):
        for panel, count in (("single", 1), ("smoke", 2), ("baseline", 11), ("swaps", 6), ("ladder", 8),
                             ("full", 54), ("roster", 16)):
            text = io.StringIO()
            with redirect_stdout(text):
                runner.main(["--dry-run", "--panel", panel, "--output", str(self.temp / "no-write")])
            cases = json.loads(text.getvalue())["cases"]
            self.assertEqual(len(cases), count)
            self.assertEqual(len({runner.Case(**c).name for c in cases}), count)
            self.assertFalse((self.temp / "no-write").exists())

    def test_roster_covers_both_sides_and_rejects_bad_plans(self):
        args = ["--dry-run", "--output", str(self.temp/"dry")]
        with redirect_stdout(io.StringIO()) as out:
            runner.main([*args, "--panel", "roster", "--seed", "-82"])
        cases = json.loads(out.getvalue())["cases"]
        for builds in ("AAAAAA", "BBBBBB"):
            for swapped in (True, False):
                drafts = [c for c in cases if c["swap"] == swapped and c["builds"] == builds]
                self.assertEqual({h for c in drafts for h in runner.parse_lineup(c["lineup"])}, set(stats.HERO_NAMES))
                self.assertTrue(all(c["seed"] == -82 and c["blue"] == c["red"] == "normal" for c in drafts))
                for draft in drafts:
                    cmd = runner.command(runner.Case(**draft), runner.FIXTURES[0], "unit", self.temp/"test.xml")
                    self.assertIn("-PaiBuilds=" + builds, cmd)
        with redirect_stdout(io.StringIO()) as out:
            runner.main([*args, "--panel", "roster", "--tier", "hard", "--builds", "ABBABA"])
        cases = json.loads(out.getvalue())["cases"]
        self.assertEqual(len(cases), 8)
        self.assertTrue(all(c["blue"] == c["red"] == "hard" and c["builds"] == "ABBABA" for c in cases))
        for ids in ("012345", "rivet,rivet,shuo,jie,yike,keheng", "../a,rivet,shuo,jie,yike,keheng",
                    "qinuo,rivet,shuo,jie,yike", "invalid,rivet,shuo,jie,yike,keheng"):
            with self.assertRaises(SystemExit), redirect_stderr(io.StringIO()):
                runner.main([*args, "--panel", "single", "--heroes", ids])
        for extra in (["--panel", "single", "--lineup", "012345"], ["--panel", "roster"]):
            with self.assertRaises(SystemExit), redirect_stderr(io.StringIO()):
                runner.main([*args, "--heroes", runner.ROSTER[0], *extra])

    def test_roster_uses_jvm_builds_and_preserves_original_on_swap(self):
        digest = hashlib.sha256(b"{}").hexdigest()
        snapshot = self.store("balance-snapshot", {"rules": {}, "rulesSha256": digest})
        ids = runner.ROSTER[0]
        for variant in ("natural", "forced", "wrong_order", "wrong_choice", "missing_options"):
            out = self.temp / variant
            original = self.temp / "match-00000001-summary.json"
            builds = None if variant == "natural" else "ABABAB"

            def fake(cmd, log, timeout):
                self.assertIn("-PaiLineup=" + ids, cmd)
                self.assertIn("-PaiSwap=true", cmd)
                game = named(sample(1, "hard", "easy", rulesSha256=digest), ids, True, builds)
                options = game.pop("buildOptions")
                game.pop("forcedBuilds", None)
                if variant == "wrong_order":
                    options = options[2:] + options[:2]
                if variant == "wrong_choice":
                    game["seats"][0]["buildName"] = options[3][1]
                original.write_text(json.dumps(game))
                marker = "[ai-full-builds] builds=" + builds + "\n" if builds else ""
                if variant != "missing_options":
                    marker += "[ai-full-roster] options=" + json.dumps(options) + "\n"
                log.write_text(marker + log_text(original))
                (log.parent/"report.xml").write_text('<testsuite><testcase name="myriad:ai_full_match"/></testsuite>')
                return 0

            with patch.object(runner, "launch", fake), patch.object(runner, "TELEMETRY", self.temp), \
                    patch.object(runner, "SNAPSHOT", snapshot), patch.object(runner, "fingerprint", return_value="unit"), \
                    redirect_stdout(io.StringIO()):
                result = runner.main(["--output", str(out), "--panel", "single", "--swap", "--heroes", ids,
                                      "--blue", "hard", "--red", "easy", *(["--builds", builds] if builds else [])])
            passed = variant in ("natural", "forced")
            self.assertEqual(result, 0 if passed else 1, variant)
            if passed:
                case, = json.loads((out/"manifest.json").read_bytes())["cases"]
                self.assertEqual(case["runtimeSha256"], hashlib.sha256(original.read_bytes()).hexdigest())
                summary = json.loads((out/"summaries"/(case["name"]+".json")).read_bytes())
                self.assertEqual(summary.get("forcedBuilds"), builds)
                report = json.loads((out/"ai-matches.json").read_bytes())["candidate"]["matches"][0]
                self.assertEqual(report["seats"][0]["skillAccepted"], [1, 2, 3, 0])
                self.assertEqual(report["seats"][0]["hero"], "cendu")
                text = (out/"ai-matches.md").read_text(encoding="utf-8")
                self.assertIn("HOLD_MID_LANE", text)
                self.assertIn("1/2/3/0", text)

    def test_roster_pairing_tracks_heroes_across_input_orders(self):
        ids = runner.ROSTER[1]
        half = ids.split(",")
        reverse = ",".join(half[3:] + half[:3])
        def save(i, order, builds, swap=False):
            return self.store(str(i), named(sample(i, rulesSha256="rule"), order, swap, builds))
        base = save(1, ids, "ABBBBB")
        wrong = save(2, reverse, "ABBBBB")
        match = save(3, reverse, "BBBABB")
        changed = save(4, reverse, "BBBBBB", True)
        self.assertFalse(stats.build([base, wrong])["candidate"]["sideCrossovers"])
        cohort = stats.build([base, match, changed])["candidate"]
        self.assertEqual(len(cohort["sideCrossovers"]), 1)
        row, = cohort["buildContrasts"]
        self.assertEqual(row["hero"], half[0])
        self.assertEqual(row["heroOrder"][row["otherBuilds"].index("*")], half[0])

    def test_forced_build_cli_requires_supported_panel_and_uppercase(self):
        args = ["--output", str(self.temp/"dry"), "--dry-run"]
        for panel, code in (("smoke","ABBBBB"),("single","A"),("single","abbbbb"),("single","AABBBX")):
            with self.assertRaises(SystemExit), redirect_stderr(io.StringIO()):
                runner.main([*args, "--panel", panel, "--builds", code])
        text = io.StringIO()
        with redirect_stdout(text):
            self.assertEqual(runner.main([*args, "--panel", "single", "--builds", "ABBBBB"]), 0)
        self.assertEqual(json.loads(text.getvalue())["forcedBuilds"], "ABBBBB")
        self.assertNotIn("-PaiBuilds", " ".join(runner.command(runner.Case("012345",371,"normal","normal"),
                                                              runner.FIXTURES[0], "test", self.temp/"test.xml")))

    def test_controlled_build_roundtrip_and_runtime_proof(self):
        digest = hashlib.sha256(b"{}").hexdigest()
        snapshot = self.store("balance-snapshot", {"rules": {}, "rulesSha256": digest})
        for variant, expected in (("ok", 0), ("bad_marker", 1), ("bad_build", 1)):
            out = self.temp / variant
            original = self.temp / "match-00000001-summary.json"

            def fake(cmd, log, timeout):
                self.assertIn("-PaiBuilds=ABBBBB", cmd)
                self.assertIn("-PaiSwap=true", cmd)
                game = controlled(1, "ABBBBB", swap=True)
                game.pop("forcedBuilds")
                if variant == "bad_build":
                    game["seats"][3]["buildName"] = "chixiao_reaper"
                original.write_text(json.dumps(game))
                code = "BBBBBB" if variant == "bad_marker" else "ABBBBB"
                log.write_text("[ai-full-builds] builds=" + code + "\n" + log_text(original))
                (log.parent/"report.xml").write_text('<testsuite><testcase name="myriad:ai_full_match"/></testsuite>')
                return 0

            with patch.object(runner, "launch", fake), patch.object(runner, "TELEMETRY", self.temp), \
                    patch.object(runner, "SNAPSHOT", snapshot), patch.object(runner, "fingerprint", return_value="unit"), \
                    redirect_stdout(io.StringIO()):
                self.assertEqual(runner.main(["--output", str(out), "--panel", "single", "--swap",
                                              "--builds", "ABBBBB"]), expected)
            manifest = json.loads((out/"manifest.json").read_text())
            self.assertEqual(manifest["forcedBuilds"], "ABBBBB")
            case, = manifest["cases"]
            self.assertEqual(case["status"], "passed" if not expected else "failed")
            if not expected:
                saved = out/"runs"/case["name"]/"runtime-summary.json"
                self.assertEqual(saved.read_bytes(), original.read_bytes())
                self.assertNotIn("forcedBuilds", json.loads(original.read_text()))
                summary = out/"summaries"/(case["name"]+".json")
                self.assertEqual(json.loads(summary.read_text())["forcedBuilds"], "ABBBBB")
                self.assertEqual(case["sha256"], hashlib.sha256(summary.read_bytes()).hexdigest())

    def test_build_is_fixed_by_hero_not_side_and_legacy_keys_stay_comparable(self):
        old = controlled(1, "ABBBBB")
        del old["forcedBuilds"]
        seeded = self.store("seeded", old)
        legacy = self.store("legacy", sample(2))
        self.assertEqual(stats.build([seeded], [legacy])["comparison"]["conditions"], 1)
        forced = self.store("forced", controlled(3, "ABABBB"))
        other = self.store("other", controlled(4, "ABBBBB"))
        self.assertEqual(stats.build([forced], [other])["comparison"]["conditions"], 0)
        same = self.store("same", controlled(5, "ABABBB"))
        self.assertEqual(stats.build([forced], [same])["comparison"]["conditions"], 1)
        unpaired = self.store("differentSwap", controlled(6, "ABBBBB", swap=True))
        swapped = self.store("swap", controlled(7, "ABABBB", swap=True))
        self.assertEqual(stats.build([forced,unpaired])["candidate"]["sideCrossovers"], [])
        self.assertEqual(len(stats.build([forced,swapped])["candidate"]["sideCrossovers"]), 1)
        low = self.store("low", controlled(8, "ABABBB", blue="easy"))
        wrong = self.store("high", controlled(9, "ABBBBB", red="easy"))
        self.assertEqual(stats.build([low,wrong])["candidate"]["difficultyCrossovers"], [])
        inconsistent = controlled(10, "ABABBB")
        inconsistent["forcedBuilds"] = "ABBBBB"
        with self.assertRaisesRegex(ValueError, "mismatched_forced_builds"):
            stats.validate(inconsistent)

    def test_single_hero_build_contrasts_only(self):
        game = controlled(1, "ABBBBB")
        del game["forcedBuilds"]
        game["seats"][2]["heroDamage"] += 100
        current = self.store("current", game)
        switch = self.store("switch", controlled(2, "ABABBB"))
        changed_two = self.store("two", controlled(3, "ABABBA"))
        changed_seed = self.store("seed", controlled(4, "ABABBB", seed=517))
        changed_source = controlled(5, "ABABBB")
        changed_source["sourceId"] = "different"
        self.assertFalse(stats.build([current, changed_two, changed_seed,
                                      self.store("source", changed_source)])["candidate"]["buildContrasts"])
        report = stats.build([current,switch])
        row, = report["candidate"]["buildContrasts"]
        self.assertEqual((row["hero"], row["otherBuilds"]), ("qingluo", "AB*BBB"))
        self.assertEqual(row["bMinusA"]["heroDamagePerMin"], 50)
        self.assertIn("单英雄构筑对照", stats.markdown(report))

    def test_pairing_declared_rule_digests(self):
        good = self.store("current", sample(1, rulesSha256="current"))
        wrong = self.store("mismatch", sample(2, rulesSha256="previous"))
        old = self.store("baseline", sample(3, rulesSha256="previous"))
        legacy = self.store("legacy", sample(4))
        report = stats.build([good, wrong, legacy], [old], rules_sha256="current",
                             baseline_rules_sha256="previous")
        coverage = report["candidate"]["coverage"]
        self.assertEqual(coverage["accepted"], 2)
        self.assertEqual(coverage["missingRules"], 1)
        self.assertEqual(coverage["excluded"][0]["reason"], "rules_mismatch")
        self.assertEqual(report["baseline"]["coverage"]["accepted"], 1)
        bad = self.store("snapshot", {"rules": {"x": 2}, "rulesSha256": "current"})
        with patch.object(runner, "SNAPSHOT", bad), self.assertRaisesRegex(ValueError, "rules_mismatch"):
            runner.paired_snapshot(sample(1, rulesSha256="current"))

    def test_ladder_pairs_adjacent_tiers_on_same_seed(self):
        for seed in (None, 0, 1123):
            text = io.StringIO()
            extra = [] if seed is None else ["--seed", str(seed)]
            with redirect_stdout(text):
                runner.main(["--dry-run", "--panel", "ladder", "--output", str(self.temp / "dry"), *extra])
            cases = json.loads(text.getvalue())["cases"]
            self.assertEqual({case["seed"] for case in cases}, {847 if seed is None else seed})
            self.assertEqual({(c["lineup"], c["blue"], c["red"]) for c in cases},
                             {(lineup, blue, red) for lineup in ("024315", "015324")
                              for blue, red in (("easy", "normal"), ("normal", "easy"),
                                                ("normal", "hard"), ("hard", "normal"))})
            self.assertFalse(any(c["swap"] for c in cases))

    def test_swaps_cross_each_seat_once_and_mirror_at_equal_difficulty(self):
        for seed in (None, 0, 1123):
            text = io.StringIO()
            extra = [] if seed is None else ["--seed", str(seed)]
            with redirect_stdout(text):
                runner.main(["--dry-run", "--panel", "swaps", "--output", str(self.temp / "dry"), *extra])
            cases = json.loads(text.getvalue())["cases"]
            self.assertEqual({case["seed"] for case in cases}, {371 if seed is None else seed})
            self.assertEqual({(c["blue"], c["red"]) for c in cases}, {("normal", "normal")})
            expected = set()
            for i in range(3):
                lineup = list("012345")
                lineup[i], lineup[i + 3] = lineup[i + 3], lineup[i]
                expected.update(("".join(lineup), swap) for swap in (False, True))
            self.assertEqual({(c["lineup"], c["swap"]) for c in cases}, expected)

    def test_runner_isolates_failures_and_checks_xml(self):
        calls = []
        digest = hashlib.sha256(b'{"x":2}').hexdigest()
        snapshot = self.store("balance-snapshot", {"rules": {"x": 2}, "rulesSha256": digest})
        out = self.temp / "runs"
        def fake(cmd, log, timeout):
            del timeout
            calls.append(cmd)
            i = len(calls)
            raw = sample(i, swap=i == 2, rulesSha256=digest)
            self.assertIn("-PpairBalanceSnapshot=true", cmd)
            path = self.store(f"match-{i:08x}-summary", raw)
            log.write_text(log_text(path), encoding="utf-8")
            xml = log.parent / "report.xml"
            self.assertIn("-PgameTestReport=" + str(xml), cmd)
            xml.write_text('<testsuite><testcase name="myriad:ai_full_match"/></testsuite>')
            if i == 1:
                os.utime(xml, (5, 5))
            return 0

        with patch.object(runner, "launch", fake), patch.object(runner, "TELEMETRY", self.temp), \
                patch.object(runner, "SNAPSHOT", snapshot), patch.object(runner, "fingerprint", return_value="unit"), \
                redirect_stdout(io.StringIO()):
            rc = runner.main(["--output", str(out)])
        self.assertEqual(rc, 1)
        self.assertEqual(json.loads((out / "manifest.json").read_text())["snapshot"]["rulesSha256"], digest)
        self.assertEqual((out / snapshot.name).read_bytes(), snapshot.read_bytes())
        self.assertEqual([c["status"] for c in json.loads((out / "manifest.json").read_text())["cases"]],
                         ["failed", "passed"])
        self.assertEqual(len(list((out / "summaries").glob("*.json"))), 1)
        self.assertEqual(len(list((out / "runs").glob("*/game.log"))), 2)
        self.assertEqual(len(list((out / "runs").glob("*/report.xml"))), 2)
        with self.assertRaises(SystemExit):
            runner.main(["--output", str(out)])

    def test_runner_rejects_wrong_test_multitest_and_skipped(self):
        directory = self.temp / "fixture"
        directory.mkdir()
        case = runner.Case("012345", 371, "normal", "normal")
        for body in ('<testcase name="wrong"/>', '<testcase name="myriad:ai_full_match"/>' * 2,
                     '<testcase name="myriad:ai_full_match"><skipped/></testcase>'):
            (directory / "report.xml").write_text("<testsuite>" + body + "</testsuite>")
            with self.assertRaisesRegex(ValueError, "invalid_or_failed_test"):
                runner.verify(case, runner.FIXTURES[0], "unit", directory, 0)

    def test_economic_panel_only_accepts_a_drafted_opponent(self):
        common = ["--output", str(self.temp / "empty"), "--dry-run"]
        correct = ["--panel", "single", "--world", str(self.temp / "terrain")]
        with redirect_stderr(io.StringIO()):
            for wrong in [["--panel", "single", "--economy"], correct + ["--raider", "not_a_seat"],
                          ["--world", "terrain", "--economy", "--panel", "budget"]]:
                with self.assertRaises(SystemExit):
                    runner.main(common + wrong)
        text = io.StringIO()
        with patch.object(runner, "prepare_map", return_value=arena_info()), redirect_stdout(text):
            runner.main(common + correct + ["--raider", "hanze", "--swap"])
        self.assertEqual(json.loads(text.getvalue())["raider"], "hanze")

    def test_arena_dry_run_is_read_only_and_validates_identity(self):
        world = self.temp / "supplied world"
        out = self.temp / "no-write"
        text = io.StringIO()
        info = arena_info()
        with patch.object(runner.subprocess, "run", return_value=CompletedProcess([], 0, json.dumps(info))) as importer, \
                patch.object(runner, "launch") as launch, redirect_stdout(text):
            runner.main(["--world", str(world), "--output", str(out), "--dry-run"])
        cmd = importer.call_args.args[0]
        self.assertEqual(cmd[:3], ["uv", "run", "--offline"])
        self.assertEqual(cmd[-3:], ["--world", str(world), "--inspect"])
        plan = json.loads(text.getvalue())
        self.assertEqual(plan["scenarioId"], info["scenarioId"])
        self.assertEqual(plan["tempo"], "CHERRY_V3")
        self.assertNotIn("runId", plan)
        self.assertFalse(out.exists())
        launch.assert_not_called()
        with self.assertRaises(SystemExit):
            runner.main(["--world", str(world), "--output", str(world / "nested")])
        for bad in (arena_info(run="a/b"), arena_info(runDir="../outside"), arena_info(tempo="STANDARD"),
                    arena_info(digest="c" * 62), arena_info(scenarioId="mirrored-mid-v1"), arena_info(chunkCount=0)):
            with patch.object(runner.subprocess, "run", return_value=CompletedProcess([], 0, json.dumps(bad))), \
                    self.assertRaisesRegex(ValueError, "invalid_map"):
                runner.prepare_map(world)

    def test_arena_failure_stops_before_gradle_and_hides_source_path(self):
        world = self.temp / "private"
        out = self.temp / "failure"
        error = CompletedProcess([], 1, "", f"FileNotFoundError: {world}/myriad_arenas/3v3/map.json")
        with patch.object(runner.subprocess, "run", return_value=error) as importer, \
                patch.object(runner, "launch") as launch, patch.object(runner, "fingerprint", return_value="unit"), \
                redirect_stdout(io.StringIO()):
            self.assertEqual(runner.main(["--world", str(world), "--output", str(out)]), 1)
        launch.assert_not_called()
        importer.assert_called_once()
        manifest = (out / "manifest.json").read_text()
        self.assertNotIn(str(world), manifest)
        self.assertIn("FileNotFoundError", manifest)
        self.assertEqual([c["status"] for c in json.loads(manifest)["cases"]], ["failed", "pending"])

    def test_arena_batch_cross_checks_terrain_telemetry_and_tempo(self):
        world = self.temp / "supplied"
        digest = hashlib.sha256(b'{"x":2}').hexdigest()
        snapshot = self.store("balance-snapshot", {"rules": {"x": 2}, "rulesSha256": digest})
        info = arena_info()
        for check, reason in (("valid", None), ("wrong_tempo", "mismatched_scenario"),
                              ("wrong_run", "invalid_or_stale_summary"),
                              ("wrong_digest", "missing_or_mismatched_map_evidence")):
            out = self.temp / check

            def fake(cmd, log, timeout):
                self.assertNotIn(str(world), " ".join(cmd))
                self.assertIn("-PaiMapRun=" + info["runId"], cmd)
                self.assertIn("-PaiScenario=" + info["scenarioId"], cmd)
                path = self.temp / ("other" if check == "wrong_run" else info["runDir"]) / "outputs/ai-telemetry"
                path.mkdir(parents=True, exist_ok=True)
                path = path / "match-00000001-summary.json"
                tempo = "CHERRY_V4" if check == "wrong_tempo" else info["tempo"]
                path.write_text(json.dumps(sample(1, rulesSha256=digest, tempo=tempo, scenarioId=info["scenarioId"])))
                mapped = info["mapSha256"][:-1] + "0" if check == "wrong_digest" else info["mapSha256"]
                marker = f'[ai-map] scenario={info["scenarioId"]} tempo=CHERRY_V3 mapSha256={mapped} chunks=374 probes=32'
                log.write_text(marker + "\n" + log_text(path), encoding="utf-8")
                (log.parent / "report.xml").write_text('<testsuite><testcase name="myriad:ai_full_match"/></testsuite>')
                return 0

            with patch.object(runner, "ROOT", self.temp), patch.object(runner, "launch", fake), \
                    patch.object(runner, "SNAPSHOT", snapshot), patch.object(runner, "fingerprint", return_value="unit"), \
                    patch.object(runner, "prepare_map", return_value=info), redirect_stdout(io.StringIO()):
                rc = runner.main(["--panel", "single", "--world", str(world), "--output", str(out)])
            self.assertEqual(rc, int(reason is not None))
            manifest = json.loads((out / "manifest.json").read_text())
            self.assertEqual(manifest["cases"][0].get("reason"), reason)
            self.assertEqual(manifest["cases"][0]["runId"], info["runId"])
            self.assertEqual(manifest["mapSha256"], info["mapSha256"])
            self.assertEqual(len(list((out / "summaries").glob("*.json"))), int(reason is None))
            self.assertIn(info["mapSha256"], (out / "ai-matches.md").read_text(encoding="utf-8"))

    def test_arena_batch_rejects_changed_terrain_and_reused_run(self):
        for second, reason in ((arena_info(), "reused_map_run"),
                               (arena_info("b" * 12, "c" * 63 + "0"), "map_changed_during_batch")):
            out = self.temp / reason
            with patch.object(runner, "prepare_map", side_effect=[arena_info(), second]), \
                    patch.object(runner, "launch", return_value=1) as launch, \
                    patch.object(runner, "fingerprint", return_value="unit"), redirect_stdout(io.StringIO()):
                rc = runner.main(["--world", str(self.temp / "arena"), "--output", str(out)])
            self.assertEqual(rc, 1)
            launch.assert_called_once()
            manifest = json.loads((out / "manifest.json").read_text())
            self.assertEqual([c["reason"] for c in manifest["cases"]], ["gradle_failure", reason])


if __name__ == "__main__":
    unittest.main()
