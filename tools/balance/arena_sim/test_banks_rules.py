"""Design checks only. Loading the route graph never starts a match."""

import json
import unittest
from math import floor
from pathlib import Path

from access import geometry

RULES = json.loads(
    Path(__file__).with_name("banks_rules.json").read_text(encoding="utf8")
)
LANE, GATES = RULES["lane"], RULES["gates"]


class BanksRules(unittest.TestCase):
    def test_sites_match_both_and_are_distinct(self):
        self.assertEqual(RULES["geometry"], "both")
        board, route = geometry(RULES["geometry"])
        expected = [(c["kind"], board.nodes[c["node"]]) for c in route["camps"]]
        camps = [
            (name, (sign * x, z))
            for name, c in RULES["ordinary"].items()
            for x, z in c["east"]
            for sign in (-1, 1)
        ]
        self.assertCountEqual(camps, expected)
        public = [
            tuple(g["at"]) for g in (GATES["north"], GATES["south"], RULES["crab"])
        ]
        self.assertEqual(
            public, [board.nodes[i] for i in (*route["sites"], route["crab"])]
        )
        self.assertEqual(len({p for _, p in camps} | set(public)), 15)
        for k, nodes in (("outer", "tower"), ("inner", "inner")):
            self.assertEqual(
                tuple(RULES["structures"][k]["east"]), board.nodes[route[nodes][1]]
            )

    def test_v3_quotes_before_catch_up(self):
        self.assertEqual(RULES["inherits"], "MatchTempo.CHERRY_V3")
        e = RULES["economy"]
        for c in (*RULES["ordinary"].values(), RULES["juvenile"], RULES["crab"], GATES):
            self.assertEqual(c["gold"], floor(c["baseGold"] * e["goldScale"] + 0.5))
            self.assertEqual(c["xp"], (c["baseXp"] * e["campXpPercent"] + 50) // 100)
        self.assertEqual((GATES["gold"], GATES["xp"]), (115, 294))

        # V3 floors each minion's V2 share before scaling and rounding.
        def shared(seconds):
            cap = LANE["rewardCapAt"]
            total = 0
            for kind in LANE["formation"]:
                raw = LANE["units"][kind]["baseXp"]
                part = (
                    raw
                    * (cap + min(seconds, cap))
                    * LANE["sharedXpPercent"]
                    // (100 * cap)
                )
                total += (part * e["laneXpPercent"] + 50) // 100
            return total

        self.assertEqual(
            [shared(t) for t in (0, 600, 900, 1200, 1500)], [252, 374, 440, 504, 504]
        )

    def test_clocks_and_growth_are_separate(self):
        self.assertEqual(RULES["clock"]["respawnFrom"], "death")
        self.assertEqual((LANE["first"], LANE["interval"]), (35, 40))
        for k, c in RULES["ordinary"].items():
            self.assertEqual(
                (c["first"], c["respawn"]),
                (20, 75) if k in ("hare", "scout") else (40, 100),
            )
        crab = RULES["crab"]
        self.assertEqual(
            (crab["first"], crab["respawn"], crab["hp"], crab["hpPerRespawn"]),
            (260, 150, 2500, 300),
        )
        self.assertEqual(
            (GATES["first"], GATES["respawn"], GATES["publicCountdown"]), (100, 110, 10)
        )
        self.assertEqual((GATES["hp"], GATES["hpPerRespawn"]), (825, 0))
        self.assertEqual((GATES["leashRadius"], GATES["resetAfterNoDamage"]), (5, 8))
        self.assertEqual(RULES["v3Camps"]["leashRadius"], 20)
        self.assertTrue(GATES["allowRangedLastHit"])

    def test_passes_open_symmetrically_and_remain_open(self):
        p = RULES["passes"]
        self.assertEqual(p["initial"], "closed")
        self.assertEqual(p["draw"], {"north": 0.5, "south": 0.5})
        self.assertEqual((p["visibility"], p["second"]), ("public", "opposite_bank"))
        self.assertCountEqual(p["openTogether"], ["west", "east"])
        self.assertEqual(
            (p["reveal"], p["open"], p["secondReveal"], p["secondOpen"]),
            (140, 155, 420, 435),
        )
        self.assertFalse(p["closeDuringMatch"])
        self.assertEqual(p["reset"], "match_ended_and_field_empty")

    def test_shared_pit_has_one_juvenile_and_a_separate_adult_clock(self):
        young, adult = RULES["juvenile"], RULES["crab"]
        self.assertEqual(young["at"], adult["at"])
        self.assertEqual(
            (young["first"], young["hp"], young["gold"], young["xp"]),
            (165, 1050, 126, 301),
        )
        self.assertEqual(young["first"] - RULES["passes"]["open"], 10)
        self.assertEqual((young["warning"], young["withdraw"]), (225, 240))
        self.assertIsNone(young["respawn"])
        self.assertIsNone(young["teamBuff"])
        self.assertFalse(young["withdrawReward"])
        self.assertEqual(
            young["combat"]["template"], RULES["ordinary"]["walker"]["type"]
        )
        self.assertFalse(young["combat"]["shell"])
        self.assertTrue(adult["independentOfJuvenile"])
        self.assertEqual(
            (adult["gold"], adult["xp"], adult["duration"]), (224, 358, 60)
        )
        for c in young, adult:
            self.assertEqual(
                (c["publicCountdown"], c["broadcast"]), (15, "spawn_timer_only")
            )
        self.assertGreater(adult["first"] - adult["publicCountdown"], young["withdraw"])

    def test_twenty_minute_nominal_supply_excludes_unearned_time(self):
        young, adult = RULES["juvenile"], RULES["crab"]

        def quote(clear):
            end = 1200
            deaths = range(adult["first"] + clear, end, adult["respawn"] + clear)
            paid = young["first"] + clear < young["withdraw"]
            gold = paid * young["gold"] + len(deaths) * adult["gold"]
            xp = paid * young["xp"] + len(deaths) * adult["xp"]
            buff = sum(min(end - t, adult["duration"]) for t in deaths)
            return gold, xp, buff

        self.assertEqual(quote(25), (1470, 2449, 340))
        self.assertEqual(quote(93), (896, 1432, 240))

    def test_gate_uses_walker_strike_but_not_its_health_or_leash(self):
        combat = GATES["combat"]
        self.assertEqual(combat["template"], RULES["ordinary"]["walker"]["type"])
        source = (
            Path(__file__).resolve().parents[3]
            / "src/main/resources/data/myriad/cherry_rift/attack_timings.json"
        )
        timing = json.loads(source.read_text(encoding="utf8"))[
            combat["template"].lower()
        ]
        self.assertEqual(
            (combat["durationTicks"], combat["hitTick"]),
            (timing["duration"], timing["hit"]),
        )
        self.assertEqual(combat["skills"], [])
        self.assertFalse(GATES["healOnReturn"])
        self.assertEqual(GATES["reset"], "full_health_clear_threat")

    def test_one_reward_and_one_wave(self):
        e = RULES["economy"]
        self.assertEqual(
            (e["campCredit"], e["campParticipationShare"], e["ordinaryWaveCharges"]),
            ("last_hit_only", 0, 0),
        )
        n, s = GATES["north"], GATES["south"]
        self.assertEqual(
            (n["effect"], n["radius"], n["healMaxHpFraction"]), ("heal_once", 18, 0.15)
        )
        self.assertEqual(s["consume"], "first_spawn_strictly_after_kill")
        self.assertEqual((s["maxPending"], s["stack"]), (1, False))
        self.assertEqual((s["hpScale"], s["damageToMinionsScale"]), (1.2, 1.2))
        self.assertEqual(
            (s["damageToBuildingsScale"], s["damageToHeroesScale"]), (1, 1)
        )
        self.assertNotIn("healMaxHpFraction", s)
        self.assertNotIn("hpScale", n)
        self.assertGreater(GATES["respawn"], LANE["interval"])


if __name__ == "__main__":
    unittest.main()
