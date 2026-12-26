"""Reference arithmetic and an optional paired run against the locally exported snapshot."""
import json
import os
from copy import deepcopy
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest

if __package__:
    from . import economy_audit as audit
else:
    import economy_audit as audit

ledger = audit.ledger
SNAPSHOT = Path(os.getenv("MYRIAD_BALANCE_SNAPSHOT",
                           Path(__file__).resolve().parents[3] / "build/balance/balance-snapshot.json"))
FLAT = Path(__file__).resolve().parents[3] / "maps/cherry-rift-frontline/3v3-flat/myriad_arenas/3v3"


def samples(pairs):
    inputs = ((0, 0, 0, 0), (4800, 0, 0, 0), (9600, 0, 0, 0), (9600, 5, 0, 3), (9600, 0, 6, 0))
    return [{"elapsedTicks": tick, "victimStreak": streak, "victimDeathsWithoutKill": deaths,
             "victimLevelMinusKiller": gap, "preGlobalGold": {"value": gold}, "experience": {"value": xp}}
            for (tick, streak, deaths, gap), (gold, xp) in zip(inputs, pairs, strict=True)]


OLD = samples([(70, 30), (85, 55), (100, 80), (375, 210), (30, 24)])
NEW = samples([(120, 100), (144, 147), (168, 193), (590, 515), (50, 58)])


def rules_for(rows):
    # Isolate exported formula selection without needing a build or unrelated map samples.
    rules = ledger.Rules.__new__(ledger.Rules)
    rules.economy = {"heroKillRewards": rows}
    rules.catalog = {"types": {}}
    rules.check_samples()
    return rules


class EconomyChecks(unittest.TestCase):
    def test_historical_curve_keeps_its_own_timing_and_shutdown(self):
        rules = rules_for(OLD)
        self.assertIs(rules.kill_reward, ledger.kill_reward)
        self.assertEqual(rules.kill_reward(False, 4800, 0, 0, 0, 1), (85, 85))
        self.assertEqual(rules.kill_reward(True, 9600, 5, 0, 3, 1), (80, 210))
        self.assertEqual(rules.kill_reward(False, 9600, 5, 0, 3, 0), (100, 100))

    def test_new_curve_has_two_distinct_caps(self):
        rules = rules_for(NEW)
        self.assertEqual(rules.kill_reward(False, 12000, 0, 0, 0, 1), (180, 180))
        self.assertEqual(rules.kill_reward(True, 12000, 0, 0, 0, 1), (217, 217))
        self.assertEqual(rules.kill_reward(True, 14400, 0, 0, 0, 1), (240, 240))
        self.assertEqual(rules.kill_reward(False, 14400, 7, 0, 20, 1), (180, 810))

    def test_inconsistent_or_absent_formula_samples_do_not_guess(self):
        for rows in ([], NEW[1:] + OLD[:1], OLD[1:] + NEW[:1]):
            with self.assertRaisesRegex(ValueError, "Kill formula"):
                rules_for(rows)

    def test_cherry_xp_rounding_and_respawn_floor_differ_by_tempo(self):
        rules = rules_for(NEW)
        rules.tempo = "CHERRY_V4"
        rules.cherry_curve = True
        rules.reward_cap = 18000
        rules.farm_xp_percent = {"lane": 260, "camp": 105}
        self.assertEqual(rules.lane_reward(18, 700, 75, experience=True), 36)
        self.assertEqual(rules.lane_reward(18, 24000, 100, experience=True), 93)
        self.assertEqual(rules.farm_experience(36, "lane"), 36)
        self.assertEqual(rules.farm_experience(85, "camp"), 89)
        self.assertEqual([rules.respawn_floor(t) for t in (7199, 7200, 12000, 18000, 19200, 36000)],
                         [0, 360, 640, 1000, 1020, 1100])
        rules.tempo = "CHERRY_V3"
        rules.reward_cap = 24000
        rules.farm_xp_percent = {"lane": 360, "camp": 320}
        self.assertEqual(rules.farm_experience(rules.lane_reward(18, 700, 80, experience=True), "lane"), 50)
        self.assertEqual(rules.respawn_floor(36000), 0)

    def test_quotes_are_rounded_per_step_and_movement_is_separate(self):
        rules = rules_for(NEW)
        rules.pricing = {"rounding": "nearest_gold_each_step", "startingGold": 360, "stepNumerator": 6,
                         "stepDenominator": 5, "movementSpeedGold": 600}
        prices = audit.purchases(rules, {"unlockRank": 4, "upgradeRank": 8})
        self.assertEqual(prices["nextPointGold"][:5], [360, 432, 518, 622, 746])
        self.assertEqual(prices["milestoneGold"], {"firstMoveSpeed": 600, "firstPoint": 360,
                                                  "unlock": 1932, "upgrade": 5936, "twoUnlocks": 3864})
        haste = {"denominatorBase": 100, "minPositiveTicks": 1, "perPurchase": 12.5}
        self.assertEqual([audit.cooldown(t, 4, haste, 10) for t in (0, 1, 150)], [0, 1, 93])

    def test_ledger_weights_and_supply_costs_are_separate(self):
        income = audit.gross_sources({"lane": 40, "laneAdjustment": 10, "kill": 100,
                                      "killAdjustment": -40, "supply": -60, "vein": 10})
        self.assertEqual((income["lane"], income["kill"], sum(income.values())), (50, 60, 120))

    @unittest.skipUnless(SNAPSHOT.is_file(), "Generate a current snapshot for map checks")
    def test_explicit_arena_uses_declared_tempo_and_coordinates_for_both_releases(self):
        with TemporaryDirectory() as folder:
            path = Path(folder) / "world/myriad_arenas/3v3"
            path.mkdir(parents=True)
            for key in audit.MAP_CONFIGS:
                name = f"myriad_{key}.json"
                doc = json.loads((FLAT / name).read_bytes())
                if key == "match_tempo":
                    doc["profile"] = "cherry_v3"
                if key == "monster_spawns":
                    next(p for p in doc["points"] if p["id"] == "west_industry_walker")["x"] = -100
                (path / name).write_text(json.dumps(doc))
            data = audit.report(SNAPSHOT, Path(folder) / "out", SNAPSHOT, arena_3v3=path)
            raw, identity = audit.parse_snapshot(SNAPSHOT)
            initial = deepcopy(raw)
            rules, arena = audit.mapped_cherry(raw, audit.read_arena(path))
            self.assertEqual(raw, initial)
            self.assertEqual(data["candidate"]["identity"], identity)
            self.assertEqual(ledger.value(rules.map["camps"]["west_industry_walker"], "position")["x"], -100)
            self.assertEqual(len(arena["configSha256"]), 6)
            self.assertEqual(arena["xpPercent"], {"lane": 360, "camp": 320})
            self.assertFalse(arena["sharesNearbyTeammateGold"])
            self.assertEqual(arena["campTypes"]["cherry_rift_crab"]["firstTicks"], 4800)
            self.assertEqual(arena["campTypes"]["cherry_heavy_walker"]["respawnTicks"], 2000)
            self.assertEqual(sum(t["count"] for t in arena["campTypes"].values()), 13)
            three = data["candidate"]["profiles"]["3v3"]
            self.assertEqual((three["profile"], three["firstWaveTicks"], three["waveIntervalTicks"]),
                             ("CHERRY_V3", 700, 800))
            self.assertEqual(three, data["baseline"]["profiles"]["3v3"])
            for case in three["cases"]:
                self.assertEqual(sum(case["campKills"].values()), sum(case["campKillsBySize"].values()))
            (path / "myriad_match_tempo.json").unlink()
            if ledger.value(raw["modeProfiles"]["cherry_3v3"], "profile") == "CHERRY_V4":
                default, provenance = audit.mapped_cherry(raw, audit.read_arena(path))
                self.assertEqual(default.tempo, "CHERRY_V4")
                self.assertTrue(provenance["defaultTempo"])
                self.assertTrue(default.same_team_gold)

    def test_arena_inputs_are_read_only_and_linked_files_are_not_followed(self):
        with TemporaryDirectory() as folder:
            world = Path(folder) / "world"
            config = world / "myriad_arenas/3v3"
            config.mkdir(parents=True)
            with self.assertRaisesRegex(ValueError, "outside"):
                audit.report(SNAPSHOT, world / "out", arena_3v3=config)
            self.assertFalse((world / "out").exists())
            try:
                (config / "myriad_lane_layout.json").symlink_to(FLAT / "myriad_lane_layout.json")
            except OSError as error:
                self.skipTest(f"Symbolic links unavailable: {error}")
            with self.assertRaisesRegex(ValueError, "regular"):
                audit.read_arena(config)

    @unittest.skipUnless(SNAPSHOT.is_file(), "Generate a current snapshot for map checks")
    def test_v3_era_export_has_no_mode_profile_first_wave(self):
        raw, _ = audit.parse_snapshot(SNAPSHOT)
        config, hashes = audit.read_arena(FLAT)
        config["match_tempo"]["profile"] = "cherry_v3"
        raw["modeProfiles"]["cherry_3v3"] = {
            "profile": {"value": "CHERRY_V3"}, "laneExperiencePercent": {"value": 360},
            "campExperiencePercent": {"value": 320}}
        raw["battlefield"]["maps"]["3v3"].update(tempoProfile={"value": "CHERRY_V3"}, firstWave={"value": 700})
        projected, arena = audit.mapped_cherry(raw, (config, hashes))
        self.assertEqual(ledger.value(projected.map, "firstWave"), 700)
        self.assertIn("snapshot.battlefield.maps.3v3.firstWave", arena["tempoSource"])

    @unittest.skipUnless(SNAPSHOT.is_file(), "Generate a current snapshot for map checks")
    def test_unsupported_map_cannot_silently_reuse_snapshot_rewards(self):
        raw, _ = audit.parse_snapshot(SNAPSHOT)
        for key, mutate in (
                ("match_tempo", lambda d: d.update(profile="cherry_v99")),
                ("vein_spawns", lambda d: d.update(enabled=True)),
                ("lane_layout", lambda d: d["towers"].pop()),
                ("monster_spawns", lambda d: d["points"].append(d["points"][0])),
                ("monster_spawns", lambda d: d["points"][0].update(type="gold_pig"))):
            docs, hashes = audit.read_arena(FLAT)
            mutate(docs[key])
            with self.subTest(key=key), self.assertRaises(ValueError):
                audit.mapped_cherry(raw, (docs, hashes))

    @unittest.skipUnless(SNAPSHOT.is_file(), "Generate a current snapshot for end-to-end ledger checks")
    def test_identity_pair_both_modes_and_all_specializations(self):
        with TemporaryDirectory() as folder:
            path = Path(folder)
            data = audit.report(SNAPSHOT, path, SNAPSHOT)
            self.assertTrue((path / "economics.md").read_text().startswith("# "))
            saved = json.loads((path / "economics.json").read_text())
        current = data["candidate"]
        self.assertEqual(saved["candidate"]["identity"], current["identity"])
        self.assertEqual(len(current["specializations"]), 6)
        self.assertEqual(len(current["specializationRules"]["options"]), 10)
        for stage in current["specializations"]:
            self.assertEqual(len(stage["perRole"]), current["roleCount"])
        self.assertFalse(data["comparison"]["projectedEffectsChanged"])
        for mode, count, seats in (("3v3", 4, 6), ("5v5", 6, 10)):
            runs = current["profiles"][mode]["cases"]
            self.assertEqual(len(runs), count)
            for r in runs:
                self.assertEqual(len(r["seats"]), seats)
                for seat in r["seats"]:
                    self.assertEqual(seat["gold"], seat["wallet"] + seat["attributeSpend"] + seat["suppliesPaid"])
                    for key, reached in seat["reservingSupplies"].items():
                        if reached["tick"] is not None:
                            self.assertGreaterEqual(reached["tick"], seat["noOtherSpend"][key]["tick"])
            for r in data["comparison"]["cases"][mode]:
                self.assertTrue(all(not any(d.values()) for d in r["perSeatDelta"].values()))


if __name__ == "__main__":
    unittest.main()
