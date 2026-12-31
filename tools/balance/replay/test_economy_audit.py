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

    @staticmethod
    def lane_replay(size, order):
        # Equal levels and unequal team incomes. The two other Rift seats are off-lane.
        rift = size == 5
        rules_cls = audit.rift.RiftRules if rift else ledger.Rules
        rules = rules_cls.__new__(rules_cls)
        rules.farm = (.9, .15, .45, 500)
        rules.gold_scale = 1.4
        rules.xp_thresholds = [1000]
        rules.lane_rewards = {"magic": (40, 25)}
        rules.same_team_gold, rules.nearby_xp = True, 80
        rules.tempo = "STANDARD" if rift else "CHERRY_V3"
        rules.cherry_curve, rules.reward_cap = not rift, 24000
        rules.farm_xp_percent = {"lane": 100 if rift else 360}
        if rift:
            rules.lane_baseline = "CHERRY_V2"
            rules.catalog = {"lateGrowthBegins": {"value": 24000}}
            rules.lane_multipliers, rules.farm_xp_probe = (.65, 2), 1.5
        replay_cls = audit.rift.RiftReplay if rift else ledger.Replay
        replay = replay_cls.__new__(replay_cls)
        replay.rules, replay.tick, replay.farm_weight, replay.trace = rules, 4800, 1, None
        replay.scenario = {"shops": [], "recallMissSeconds": 0}
        replay.teams = {
            "guardian": [ledger.Seat({"id": i, "team": "guardian"}, earned=287 if rift else 301)
                         for i in [*order, *range(4, size + 1)]],
            "destruction": [ledger.Seat({"id": i + 10, "team": "destruction"}, earned=500) for i in range(size)],
        }
        replay.seats = {s.config["id"]: s for s in replay.teams["guardian"]}
        replay.trips = {i: [] for i in replay.seats}
        return replay

    def test_one_minion_freezes_catch_up_for_every_recipient_then_refreshes(self):
        for size, first, second, xp in ((3, [91, 22, 22], [85, 21, 21], [108, 86, 86]),
                                        (5, [60, 14, 14], [59, 13, 13], [90, 72, 72])):
            for order in ([1, 2, 3], [3, 2, 1]):
                with self.subTest(size=size, order=order):
                    replay = self.lane_replay(size, order)
                    event = {"team": "guardian", "unit": "magic", "finisher": 1, "candidates": order}
                    seats = [replay.seats[i] for i in (1, 2, 3)]
                    replay.lane(dict(event, id="first"))
                    self.assertEqual([s.wallet for s in seats], first)
                    self.assertEqual([s.total_xp for s in seats], xp)
                    replay.lane(dict(event, id="next"))
                    self.assertEqual([s.wallet - paid for s, paid in zip(seats, first)], second)
                    self.assertTrue(all(replay.seats[i].wallet == 0 for i in range(4, size + 1)))

    def test_v3_first_wave_matches_server_with_and_without_a_last_hitter(self):
        for foe_income, unit, finisher, gold, xp in (
                (745, "melee", 1, [20, 6, 6], [68, 54, 54]),
                (737, "melee", None, [6, 6, 6], [54, 54, 54]),
                (697, "ranged", None, [7, 7, 7], [72, 72, 72])):
            with self.subTest(foe_income=foe_income):
                replay = self.lane_replay(3, [1, 2, 3])
                replay.tick = 700
                replay.rules.lane_rewards = {"melee": (12, 19), "ranged": (18, 25)}
                for seat in replay.teams["guardian"]:
                    seat.earned = 600
                for seat in replay.teams["destruction"]:
                    seat.earned = foe_income
                replay.lane({"id": "first", "team": "guardian", "unit": unit, "finisher": finisher})
                self.assertEqual([s.wallet for s in replay.teams["guardian"]], gold)
                self.assertEqual([s.total_xp for s in replay.teams["guardian"]], xp)

    def test_legacy_teammate_gold_and_unclaimed_minions(self):
        for size in (3, 5):
            replay = self.lane_replay(size, [1, 2, 3])
            replay.rules.same_team_gold = False
            event = {"team": "guardian", "unit": "magic", "candidates": [1, 2, 3]}
            replay.lane(dict(event, id="ally", finisher=1))
            self.assertEqual([replay.seats[i].wallet for i in (2, 3)], [0, 0])
            replay.lane(dict(event, id="unclaimed", finisher=None))
            self.assertGreater(replay.seats[2].wallet, 0)
            self.assertEqual(replay.seats[2].wallet, replay.seats[3].wallet)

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
            self.assertTrue(arena["sharesNearbyTeammateGold"])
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
    def test_gate_pair_and_legacy_ledgers(self):
        raw, _ = audit.parse_snapshot(SNAPSHOT)
        config, hashes = audit.read_arena(FLAT.parents[2] / "3v3-frontline/myriad_arenas/3v3")
        reference = raw["battlefield"]["maps"]["3v3"]["camps"]
        for key in ("east_gate_fox", "west_gate_fox"):
            reference.pop(key, None)
        rules, summary = audit.mapped_cherry(raw, (config, hashes))
        self.assertEqual(len(rules.map["camps"]), 15)
        self.assertEqual(summary["campTypes"]["cherry_dusk_fox"]["count"], 3)
        points = config["monster_spawns"]["points"]
        gate = next(p for p in points if p["id"] == "west_gate_fox")
        gate["type"] = "cherry_heavy_walker"
        with self.assertRaisesRegex(ValueError, "Unscripted monster type"):
            audit.mapped_cherry(raw, (config, hashes))
        points.remove(gate)
        with self.assertRaisesRegex(ValueError, "camp IDs"):
            audit.mapped_cherry(raw, (config, hashes))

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
