"""Checks for the distinction between moving, hitting, finishing and losing cover."""

import unittest

if __package__:
    from . import field_compare as study
    from . import field_panel as panel
else:
    import field_compare as study
    import field_panel as panel


class FieldTest(unittest.TestCase):
    def test_factors(self):
        self.assertCountEqual(panel.ORDERS, study.CELLS)
        self.assertEqual(panel.BLOCKS[1][:-1], panel.BLOCKS[2][:-1])
        self.assertNotEqual(panel.BLOCKS[1][-1], panel.BLOCKS[2][-1])

    def test_camp_and_lane_do_not_overlap(self):
        self.assertEqual(study.zone(-129.5, 0.5, True), "base")
        self.assertEqual(study.zone(0.5, 15.5, True), "lane")
        self.assertEqual(study.zone(0.5, -57.5, True), "crab")
        self.assertEqual(study.zone(0.5, -29.5, True), "north")
        self.assertEqual(study.zone(0.5, 38.5, True), "south")
        self.assertEqual(study.zone(-137.5, 35.5, False), "base")
        self.assertEqual(study.zone(29.5, 46.5, False), "crab")

    def test_trips_are_censored_at_death_and_end(self):
        def go(t, why="check_camp"):
            return t, "north", "CLEAR_WING_CAMP", why

        def stop(t):
            return t, "lane", "HOLD_MID_LANE", "lane_pressure"

        samples = {
            1: [
                go(10),
                stop(20),
                go(710),
                stop(720),
                go(730),
                stop(800),
                go(810, "edge_invade"),
                stop(820),
                go(930),
                stop(940),
                go(990),
            ]
        }
        d = study.trips(samples, {1: [940]}, [(715, 4), (820, 0)])
        self.assertEqual(
            (d["trips"], d["no_hit"], d["short"], d["ally_hit"]), (2, 1, 1, 0)
        )
        self.assertEqual(study.trips(samples, {1: []}, [(737, 2)])["ally_hit"], 1)

    def test_paid_wave_and_resolved_spawn(self):
        positions = [
            f"pos,400,{i},{i},30,CLEAR_WING_CAMP,check_camp,-" for i in range(6)
        ]
        events = [
            "spawn,390,east_fox,-1,0",
            *positions,
            "fight,401,0,3,1,30,2,30,1.5",
            "hit,402,east_fox,0,5",
            "hit,403,east_fox,3,3",
            "death,404,east_fox,0,0",
            "spawn,1700,east_fox,-1,1",
            *(f"minion,410,B,1,12,0,{i}" for i in [0, 0, 0, 1]),
        ]
        seats = [{"hero": "luoxia", "seatIndex": i, "wingEvents": []} for i in range(6)]
        game = {
            "fieldTrace": events,
            "seats": [dict(**s, deaths=0) for s in seats],
            "durationSeconds": 100,
            "firstTowerTick": 900,
            "crabKills": 0,
            "winner": "guardian",
        }
        arena = {"camps": {"east_fox": {"position": {"value": {"x": 2, "z": 30}}}}}
        c, _, rows, _ = study.metrics(game, arena, True)
        self.assertEqual(
            (c["wing"], c["wing_hit"], c["units"], c["unpaid"], c["empty"]),
            (6, 2, 4, 3, 0),
        )
        self.assertEqual(
            (c["spawns"], c["duels"], c["clears"], c["stolen"]), (2, 1, 1, 1)
        )
        self.assertEqual(sum(r["southHit"] for r in rows), 2)
        events.append("death,1701,east_fox,0,0")
        events.append("death,1702,east_fox,1,0")
        with self.assertRaises(ValueError):
            study.metrics(game, arena, True)
