"""Executable examples for the design contract. No match runtime is loaded."""

import json
import unittest
from itertools import product
from pathlib import Path

from banks_event_study import (
    compare_rules,
    deck,
    meteor_phase,
    public_view,
    reveal,
    reveals,
    snapshot,
)


def load(name):
    return json.loads(Path(__file__).with_name(name).read_bytes())


RULES = load("banks_rules.json")
STANDARD = load("banks_events.json")
EVENTS = load("banks_starfall.json")
CLOCK, DRAW = EVENTS["clock"], EVENTS["draw"]
BOX, LIGHT = EVENTS["supply"], EVENTS["patrol"]
TPS = CLOCK["ticksPerSecond"]


def restore(state):
    return json.loads(json.dumps(state))


def site():
    return {"site_claimed": None, "last_processed_tick": -1, "channels": [None, None]}


def interact(state, tick, distances, requests=(), status=None, maxed=()):
    """One site, ticks relative to activation. Seats 0–2 and 3–5 are opponents."""
    if tick <= state["last_processed_tick"] or state["site_claimed"] is not None:
        return None
    state["last_processed_tick"] = tick
    if tick >= BOX["duration"] * TPS:
        state["channels"] = [None, None]
        return None
    status = status or {}
    inside = [set(), set()]
    for seat, distance in distances.items():
        effect = status.get(seat)
        if distance > BOX["radius"] or effect in (
            "death",
            "hard_control",
            "other_space",
        ):
            continue
        if effect == "skill_invisible" and seat not in requests:
            continue
        inside[seat // 3].add(seat)
    for team, crew in enumerate(inside):
        valid = {h for h in crew if status.get(h) not in BOX["resetOn"]}
        channel = state["channels"][team]
        if channel and channel["team_channeler_seat"] not in valid:
            state["channels"][team] = channel = None
        if channel is None:
            if candidates := valid.intersection(requests):
                state["channels"][team] = {
                    "team_channeler_seat": min(candidates),
                    "earned_ticks": 0,
                    "paused": bool(inside[1 - team]),
                }
            continue
        channel["paused"] = bool(inside[1 - team])
        if channel["paused"]:
            continue
        channel["earned_ticks"] += 1
        if channel["earned_ticks"] == BOX["channel"] * TPS:
            seat = channel["team_channeler_seat"]
            state["site_claimed"] = seat
            return seat, BOX["gold"], 0 if seat in maxed else BOX["xp"]


class BanksEvents(unittest.TestCase):
    def test_recommended_deck_keeps_both_patrols_and_shared_rules(self):
        self.assertEqual(
            STANDARD["draw"]["cards"],
            ["north_supply", "south_supply", "north_patrol", "south_patrol"],
        )
        self.assertNotIn("meteor", STANDARD)
        compare_rules(STANDARD, EVENTS)
        for key in ("clock", "supply", "patrol"):
            self.assertEqual(STANDARD[key], EVENTS[key])
            altered = restore(EVENTS)
            altered[key]["changed"] = True
            with self.assertRaisesRegex(ValueError, key):
                compare_rules(STANDARD, altered)

    def test_independent_schedule_can_overlap_later_respawns(self):
        self.assertEqual((CLOCK["firstReveal"], CLOCK["notice"], TPS), (350, 15, 20))
        self.assertEqual(CLOCK["interval"], RULES["lane"]["interval"] * 5)
        starts = [
            t + CLOCK["notice"]
            for t in range(CLOCK["firstReveal"], 1200, CLOCK["interval"])
        ]
        self.assertEqual(starts, [365, 565, 765, 965, 1165])
        self.assertLess(RULES["crab"]["first"], CLOCK["firstReveal"])
        self.assertLess(
            starts[0] + LIGHT["duration"] + LIGHT["display"],
            RULES["passes"]["secondReveal"],
        )
        # Example: a 25-second clear every time. Neither announcement moves.
        fifth = RULES["crab"]["first"] + 4 * (RULES["crab"]["respawn"] + 25)
        self.assertLess(starts[3] - CLOCK["notice"], fifth)
        self.assertLess(fifth, starts[3])
        self.assertGreater(fifth + 25, starts[3])
        live = RULES["gates"]
        eighth = live["first"] + 7 * (live["respawn"] + live["hp"] / 60)
        self.assertTrue(starts[3] < eighth < starts[3] + BOX["duration"])

    def test_public_draw_and_private_checkpoint(self):
        self.assertFalse(DRAW["preselectNext"])
        self.assertIn("passes", DRAW["independentOf"])
        self.assertNotIn("private_random_state", DRAW["public"])
        self.assertEqual(DRAW["selection"], "uniform_without_replacement")
        self.assertEqual(
            DRAW["cards"], ["north_supply", "south_supply", "patrol", "meteor"]
        )
        state = deck(3721)
        self.assertEqual(set(state), set(EVENTS["checkpoint"]["draw"]))
        before = restore(state)
        self.assertEqual(set(public_view(state, 0)), set(DRAW["public"]))
        self.assertEqual(public_view(state, 0)["assigned_banks"], {})
        self.assertEqual(public_view(state, 0), public_view(deck(99999), 0))
        tick = state["next_reveal_tick"]
        reveal(state, tick - 1)
        self.assertEqual(before, state)
        reveal(state, tick)
        after = restore(state)
        reveal(after, tick)
        self.assertEqual(after, state)
        for _ in range(6):
            for d in (state, after):
                reveal(d, d["next_reveal_tick"])
            self.assertEqual(after, state)

    def test_reconnect_between_assignments_and_after_refill(self):
        state = deck(3721)

        def card(key, assign=None):
            return reveal(state, state["next_reveal_tick"], lambda _: key, assign)

        card("patrol", lambda _: "south")
        saved = restore(state)
        instant = state["start_tick"] - TPS
        view = public_view(saved, instant)
        self.assertEqual(view["countdown"], 1)
        self.assertEqual(view["assigned_banks"], {"meteor": "north", "patrol": "south"})
        self.assertEqual(
            view["remaining_set"], ["north_supply", "south_supply", "meteor"]
        )
        self.assertIsNone(meteor_phase(saved, instant))
        self.assertIsNone(reveal(saved, instant, self.fail, self.fail))
        view["assigned_banks"].clear()
        view["remaining_set"].clear()
        self.assertEqual(saved, state)
        with self.assertRaises(ValueError):
            public_view(saved, 349 * TPS)
        state = saved
        card("north_supply", self.fail)
        card("south_supply", self.fail)
        row = card("meteor", self.fail)
        self.assertEqual(row["jointChance"], 1)
        start = state["start_tick"]
        state = restore(state)
        self.assertEqual(state["current_bank"], "north")
        self.assertEqual(state["remaining_set"], DRAW["cards"])
        self.assertEqual(state["assigned_banks"], {})
        for offset, status in (
            (-301, None),
            (-300, "notice"),
            (-121, "notice"),
            (-120, "approach"),
            (-1, "approach"),
            (0, "active"),
            (159, "active"),
            (160, None),
        ):
            resume = restore(state)
            self.assertEqual(meteor_phase(resume, start + offset), status)
            self.assertIsNone(reveal(resume, start + offset, self.fail, self.fail))
            self.assertEqual(resume, state)
        next_row = card("meteor", lambda _: "north")
        self.assertEqual(next_row["jointChance"], 1 / 8)
        self.assertEqual(next_row["assigned"], {"meteor": "north", "patrol": "south"})

    def test_meteor_does_not_override_normal_target_rules(self):
        m = EVENTS["meteor"]
        self.assertEqual(
            (m["approach"], m["duration"], m["radius"], m["closeRange"]), (6, 8, 4, 3)
        )
        for sign, bank in ((-1, "north"), (1, "south")):
            self.assertEqual(m["sites"][bank], [[-10, 25 * sign], [10, 25 * sign]])
            self.assertNotEqual(m["sites"][bank], BOX["sites"][bank])
        self.assertEqual(m["shape"], "closed_xz_disc")
        self.assertEqual(m["segment"], "intersects_interior_of_either_disc")
        self.assertEqual(m["targets"], "opposing_heroes_same_combat_space")
        self.assertCountEqual(
            m["effects"], ["block_direct_sight", "block_new_target_lock"]
        )
        self.assertCountEqual(
            m["exceptions"],
            [
                "xz_distance_at_most_closeRange",
                "both_in_same_closed_disc",
                "tangent_only",
            ],
        )
        self.assertCountEqual(
            m["baseRulesRemain"], ["brush", "walls", "invisibility", "death"]
        )
        self.assertCountEqual(
            m["unchanged"],
            [
                "allies",
                "healing",
                "untargeted_attacks",
                "existing_projectiles",
                "ongoing_channels",
                "minions",
                "structures",
                "monsters",
            ],
        )
        for key in (
            "sharedSightRestoresLock",
            "damage",
            "control",
            "blocksMovement",
            "reward",
        ):
            self.assertFalse(m[key])

    def test_equal_weight_five_draws_supply_budget(self):
        self.assertEqual((BOX["gold"], BOX["xp"]), (42, 84))
        self.assertFalse(
            any(
                BOX[k]
                for k in ("multipliers", "catchUp", "assistReward", "teamShare", "buff")
            )
        )
        payouts = []
        for choices in product(range(4), range(3), range(2), range(1), range(4)):
            state = deck(3721)
            cards = []
            for pick in choices:
                reveal(state, state["next_reveal_tick"], lambda pool, p=pick: pool[p])
                cards.append(state["current_card"])
            self.assertCountEqual(cards[:4], DRAW["cards"])
            picks = iter(choices)
            published = reveals(1199, lambda pool, it=picks: pool[next(it)])
            self.assertEqual([r["card"] for r in published], cards)
            portions = sum(
                len(BOX["sites"][c.split("_")[0]])
                for c in cards
                if c.endswith("_supply")
            )
            payouts.append(portions)
        self.assertEqual(
            (len(payouts), payouts.count(4), payouts.count(6)), (96, 48, 48)
        )
        self.assertEqual(
            [
                (max(payouts) * BOX[k], sum(payouts) * BOX[k] / len(payouts))
                for k in ("gold", "xp")
            ],
            [(252, 210), (504, 420)],
        )

    def test_expiry_precedes_completion_and_payment_is_once(self):
        self.assertEqual((BOX["radius"], BOX["channel"], BOX["duration"]), (2, 5, 14))
        self.assertEqual(BOX["simultaneousTeamRequests"], "lowest_stable_seat")
        self.assertEqual(BOX["channelsPerTeamPerSite"], 1)
        self.assertEqual(BOX["maxLevel"], "gold_only")
        self.assertEqual(
            BOX["resolutionOrder"],
            ["expire", "reset_invalid", "pause_if_contested", "complete"],
        )
        finish = BOX["duration"] * TPS
        last = finish - BOX["channel"] * TPS
        for start, expected in [(last - 1, [(0, 42, 84)]), (last, [])]:
            state = site()
            paid = []
            for t in range(start, finish + 1):
                if reward := interact(state, t, {0: 2, 1: 1}, requests=(1, 0)):
                    paid.append(reward)
                    state = restore(state)
                    self.assertIsNone(interact(state, t, {0: 2}, (0,)))
            self.assertEqual(paid, expected)

    def test_eligible_contest_pauses_both_then_resumes_after_restore(self):
        self.assertEqual(
            set(BOX["eligibility"]), {"same_combat_space", "alive", "can_act"}
        )
        self.assertFalse(BOX["skillInvisibleBlocks"])
        self.assertEqual(
            BOX["requestWhileSkillInvisible"], "end_invisibility_before_interaction"
        )
        self.assertFalse(BOX["ordinaryDamageInterrupts"])
        self.assertTrue(BOX["pauseBothTeams"])
        s = site()
        for t in range(81):
            interact(
                s,
                t,
                {0: 2, 3: 2, 4: 1, 5: 1},
                (0,),
                {0: "poke", 3: "skill_invisible", 4: "other_space", 5: "death"},
            )
        for t in range(81, 101):
            interact(
                s, t, {0: 2, 3: 2}, (3,), {3: "skill_invisible"} if t == 81 else {}
            )
        self.assertEqual([c["earned_ticks"] for c in s["channels"]], [80, 0])
        self.assertTrue(all(c["paused"] for c in s["channels"]))
        s = restore(s)
        self.assertEqual(
            set(s) - {"channels"} | set(s["channels"][0]),
            set(EVENTS["checkpoint"]["supply"]),
        )
        for t in range(101, 121):
            paid = interact(s, t, {0: 2, 3: 2.01}, maxed=(0,))
        self.assertEqual(paid, (0, 42, 0))

    def test_arrival_at_payout_tick_and_invalid_opponent(self):
        s = site()
        for t in range(100):
            interact(s, t, {0: 1}, (0,))
        self.assertIsNone(interact(s, 100, {0: 1, 3: 2}))
        self.assertEqual(s["channels"][0]["earned_ticks"], 99)
        self.assertEqual(
            interact(s, 101, {0: 1, 3: 2}, status={3: "hard_control"}), (0, 42, 84)
        )

    def test_cancel_even_during_contest(self):
        for event in (
            "attack",
            "cast",
            "leave_disc",
            "hard_control",
            "death",
            "cancel",
        ):
            s = site()
            interact(s, 0, {0: 1}, (0,))
            interact(s, 1, {0: 1, 3: 1}, status={0: event})
            self.assertIsNone(s["channels"][0], event)

    def test_last_pulse_survives_restore_without_tracking_or_redelivery(self):
        self.assertEqual(LIGHT["pulses"], [0, 5, 10, 15, LIGHT["duration"]])
        self.assertEqual(
            (LIGHT["duration"], LIGHT["radius"], LIGHT["display"]), (20, 16, 2)
        )
        self.assertTrue(LIGHT["includesBrush"])
        self.assertCountEqual(
            LIGHT["exclude"], ["skill_invisible", "independent_space", "dead"]
        )
        self.assertFalse(
            any(
                LIGHT[k]
                for k in (
                    "tracking",
                    "targetLock",
                    "attackable",
                    "blocksMovement",
                    "reward",
                    "grantsVision",
                )
            )
        )
        self.assertEqual(
            LIGHT["deduplicateBy"], ["pulse", "recipient_team", "enemy_seat"]
        )
        self.assertEqual(LIGHT["expiresAt"], "pulse_plus_display_exclusive")
        # The last pulse is included. Restoring at the next tick must
        # neither resend that pulse nor extend its two-second lifetime.
        end = LIGHT["duration"]
        point, expiry = snapshot("north", end, (3, -30))
        saved = restore(
            {
                "last_pulse_tick": end * TPS,
                "unexpired_team_snapshots_with_original_expiry": [
                    [expiry * TPS, point]
                ],
            }
        )
        self.assertEqual(set(saved), set(EVENTS["checkpoint"]["patrol"]))
        self.assertFalse(
            any(t * TPS > saved["last_pulse_tick"] for t in LIGHT["pulses"])
        )

        def visible(tick):
            return [
                pos
                for until, pos in saved["unexpired_team_snapshots_with_original_expiry"]
                if tick < until
            ]

        self.assertEqual(visible(439), [[3, -30]])
        self.assertEqual(visible(440), [])


if __name__ == "__main__":
    unittest.main()
