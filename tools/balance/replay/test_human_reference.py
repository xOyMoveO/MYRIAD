"""Synthetic scoreboard rows and AI summaries only. These are not player observations."""

import csv
import json
import tempfile
import unittest
from pathlib import Path

if __package__:
    from . import human_reference as reference
else:
    import human_reference as reference


HEROES = ("chixiao", "hanze", "qingluo", "tianxing", "luoxia", "fenjue")


def synthetic_humans(game=1, **changes):
    rows = []
    for i, hero in enumerate(HEROES):
        row = dict(game=game, sourceId="simulated", rulesSha256="", mapKind="fixture",
                   scenarioId="mirrored-mid-v1", tempo="CHERRY_V4", endReason="crystal",
                   winner="guardian", durationSeconds=600, ai="false",
                   faction=reference.SIDES[i // 3], character=hero,
                   level=10, kills=1, deaths=1, assists=1, gold=3500,
                   heroDamage=1600, damageTaken=2000, healingReceived=0)
        row.update(changes)
        rows.append(row)
    return rows


def synthetic_ai(match_id="test-match"):
    seats = [dict(seatIndex=i, hero=hero, faction=reference.SIDES[i // 3], difficulty="normal",
                  type="AI", assistPercent=reference.ai_matches.ASSIST.copy(), level=11, totalGoldEarned=4000,
                  gold=10, kills=1, deaths=1, assists=1, heroDamage=1500, damageTaken=1950, healingReceived=100,
                  aliveTicks=11000, deadTicks=1000) for i, hero in enumerate(HEROES)]
    return dict(final=True, endReason="crystal", winner="guardian", matchId=match_id, sourceId="simulated",
                arenaId="3v3", scenarioId="mirrored-mid-v1", tempo="CHERRY_V4", elapsedTicks=12000,
                firstTowerTick=1400, crystalTick=12000, durationSeconds=600, seats=seats)


class HumanReferenceTests(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.folder = Path(tmp.name)
        self.data = self.folder / "scoreboard.csv"

    def compare(self, rows, *summaries, **options):
        if rows is not None:
            with self.data.open("w", encoding="utf-8-sig", newline="") as stream:
                writer = csv.DictWriter(stream, fieldnames=list(rows[0]) if rows else reference.FIELDS)
                writer.writeheader()
                writer.writerows(rows)
        paths = []
        for i, item in enumerate(summaries):
            path = self.folder / f"bot{i}.json"
            path.write_text(json.dumps(item), encoding="utf-8")
            paths.append(path)
        return reference.report(None if rows is None else self.data, paths, self.folder, **options)

    def test_no_human_is_pending(self):
        for rows in (None, []):
            result = self.compare(rows, synthetic_ai())
            self.assertEqual(result["state"], "pending")
            self.assertIn("未验证", result["summary"])
            self.assertEqual(result["matchedPairs"], 0)
            self.assertIsNone(result["groups"][0]["aiGroups"][0]["aiMinusHuman"])

    def test_complete_game_by_hero_not_csv_order(self):
        result = self.compare(synthetic_humans()[::-1], synthetic_ai())
        self.assertEqual(result["state"], "available")
        self.assertEqual(result["matchedPairs"], 1)
        group = result["groups"][0]
        self.assertEqual(group["human"]["heroes"]["qingluo"]["healingReceivedPerMin"], {"median": 0, "n": 1})
        delta = group["aiGroups"][0]["aiMinusHuman"]["qingluo"]
        self.assertEqual(delta["totalGoldEarnedPerMin"], 50)
        self.assertEqual(delta["heroDamagePerMin"], -10)
        self.assertEqual(delta["deathsPerMin"], 0)

    def test_exclude_malformed_games_and_keep_valid_game(self):
        for field, value in (("ai", "true"), ("ai", ""), ("character", "luoxia"), ("level", 21),
                             ("gold", 430), ("assists", -1), ("deaths", ""), ("heroDamage", 1.3),
                             ("kills", 8), ("winner", "destruction"), ("faction", "destruction")):
            rows = synthetic_humans()
            rows[0][field] = value
            result = self.compare(rows + synthetic_humans(2), synthetic_ai())
            self.assertEqual(result["acceptedHuman"], 1, field)
            self.assertEqual(result["matchedPairs"], 1)
            self.assertTrue(result["excluded"]["human"], field)

    def test_missing_seat_and_short_end_excluded(self):
        for rows in (synthetic_humans()[:5], synthetic_humans(endReason="remake"),
                     synthetic_humans(durationSeconds=0), synthetic_humans(sourceId="")):
            result = self.compare(rows, synthetic_ai())
            self.assertEqual(result["acceptedHuman"], 0)
            self.assertEqual(result["state"], "partial")
            self.assertEqual(result["matchedPairs"], 0)

    def test_anonymous_headers_and_no_raw_names(self):
        ai = synthetic_ai()
        ai["seats"][1]["displayName"] = "test-personal-string"
        result = self.compare(synthetic_humans(name="test-personal-string"), ai)
        self.assertEqual(result["acceptedHuman"], 0)
        for file in self.folder.glob("human-reference.*"):
            self.assertNotIn("test-personal-string", file.read_text(encoding="utf-8"))

    def test_context_mismatch_does_not_generate_deltas(self):
        for fields in (dict(mapKind="real", scenarioId="cherry-real"), dict(sourceId="other"),
                       dict(tempo="CHERRY_V3"), dict(durationSeconds=720), dict(rulesSha256="a" * 64)):
            result = self.compare(synthetic_humans(**fields), synthetic_ai())
            self.assertEqual(result["acceptedHuman"], 1, fields)
            self.assertEqual(result["matchedPairs"], 0, fields)
            for group in result["groups"]:
                self.assertTrue(group["unmatched"])
                for entry in group["aiGroups"]:
                    self.assertIsNone(entry["aiMinusHuman"])
        rows = synthetic_humans()
        rows[0]["character"], rows[3]["character"] = rows[3]["character"], rows[0]["character"]
        self.assertEqual(self.compare(rows, synthetic_ai())["matchedPairs"], 0)

    def test_no_automatic_assumptions_or_live_maps(self):
        for kind in ("assist", "missingAssist", "live", "ongoing"):
            item = synthetic_ai()
            if kind == "assist":
                item["seats"][0]["assistPercent"] = dict(income=100, damage=120, tank=100)
            if kind == "missingAssist":
                for seat in item["seats"]:
                    del seat["assistPercent"]
            if kind == "live":
                item["scenarioId"] = "live"
            if kind == "ongoing":
                item["final"] = False
            result = self.compare(synthetic_humans(), item)
            self.assertEqual(result["acceptedAi"], 0)
            self.assertTrue(result["excluded"]["ai"])

    def test_imported_map_pairs_only_with_explicit_matching_conditions(self):
        scenario = "imported-3v3-0123456789abcdef"
        fields = dict(mapKind="imported", scenarioId=scenario, tempo="CHERRY_V3", rulesSha256="a" * 64)
        bot = dict(synthetic_ai(), scenarioId=scenario, tempo="CHERRY_V3", rulesSha256="a" * 64)
        rows = synthetic_humans(**fields)
        result = self.compare(rows, bot)
        self.assertEqual(result["state"], "available")
        self.assertEqual(result["matchedPairs"], 1)
        self.assertEqual(result["groups"][0]["conditions"]["mapKind"], "imported")
        self.assertIn("16 位地图摘要", (self.folder / "human-reference.md").read_text(encoding="utf-8"))
        for changes, reason in ((dict(mapKind="real", scenarioId="cherry-real"), "different_map_kind"),
                                (dict(mapKind="fixture", scenarioId="mirrored-mid-v1"), "different_map_kind"),
                                (dict(scenarioId=scenario[:-1] + "0"), "different_scenario"),
                                (dict(sourceId="other"), "different_version"),
                                (dict(rulesSha256=""), "different_version"),
                                (dict(tempo="CHERRY_V4"), "different_tempo"),
                                (dict(durationSeconds=720), "different_duration")):
            result = self.compare(synthetic_humans(**(fields | changes)), bot)
            self.assertEqual(result["matchedPairs"], 0)
            human = next(row for row in result["groups"] if row["human"])
            self.assertEqual(human["unmatched"], reason)
        rows[0]["character"], rows[3]["character"] = rows[3]["character"], rows[0]["character"]
        self.assertEqual(self.compare(rows, bot)["matchedPairs"], 0)

    def test_imported_map_rejects_bad_ids_and_category_aliases(self):
        scenario = "imported-3v3-0123456789abcdef"
        for bad in (scenario[:-1], scenario + "0", scenario[:-1] + "g", "imported-5v5-" + scenario[-16:]):
            result = self.compare(synthetic_humans(mapKind="imported", scenarioId=bad),
                                  dict(synthetic_ai(), scenarioId=bad))
            self.assertEqual(result["acceptedHuman"], 0)
            self.assertEqual(result["acceptedAi"], 0)
            self.assertEqual(result["excluded"]["ai"], {"ai_no_verified_map": 1})
        for kind in ("fixture", "real"):
            result = self.compare(synthetic_humans(mapKind=kind, scenarioId=scenario),
                                  dict(synthetic_ai(), scenarioId=scenario))
            self.assertEqual(result["acceptedHuman"], 0)
            self.assertEqual(result["matchedPairs"], 0)

    def test_declared_digest_must_match_selected_rules(self):
        item = synthetic_ai()
        item["rulesSha256"] = "a" * 64
        rows = synthetic_humans(rulesSha256="a" * 64)
        result = self.compare(rows, item, rules_sha256="b" * 64)
        self.assertEqual(result["acceptedAi"], 0)
        self.assertEqual(self.compare(rows, item, rules_sha256="a" * 64)["matchedPairs"], 1)

    def test_keep_difficulties_separate_and_distinguish_missing_from_zero(self):
        easy = synthetic_ai("easy")
        for seat in easy["seats"]:
            seat["difficulty"] = "easy"
        del easy["seats"][0]["heroDamage"]
        result = self.compare(synthetic_humans(), synthetic_ai(), easy)
        self.assertEqual(result["matchedPairs"], 2)
        self.assertEqual(result["matchedHuman"], 1)
        self.assertEqual(result["state"], "partial")
        self.assertEqual(result["missingAiSeatMetrics"], {"heroDamagePerMin": 1})
        entry = next(g for g in result["groups"][0]["aiGroups"] if g["difficulties"]["chixiao"] == "easy")
        self.assertIsNone(entry["aiMinusHuman"]["chixiao"]["heroDamagePerMin"])
        self.assertEqual(entry["ai"]["heroes"]["chixiao"]["heroDamagePerMin"]["n"], 0)

    def test_duplicate_references_not_counted_twice(self):
        human = synthetic_humans() + synthetic_humans(2)
        robot = synthetic_ai()
        result = self.compare(human, robot, robot)
        self.assertEqual(result["acceptedHuman"], 1)
        self.assertEqual(result["acceptedAi"], 1)
        self.assertEqual(result["matchedPairs"], 1)


if __name__ == "__main__":
    unittest.main()
