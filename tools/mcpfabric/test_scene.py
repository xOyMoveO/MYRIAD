"""Offline checks for scenario selection, evidence loss and false-positive casts."""
import unittest
from unittest.mock import Mock

import capture_match
import capture_scene as scene
import scene_setup as setup
from scene_media import timeline


class SceneTests(unittest.TestCase):
    def test_stage_ticks_and_duplicate_samples(self):
        def event(name, tick, remain):
            return dict(scenePacket=name, scenePacketTick=tick, scenePacketRemaining=remain)
        track = [event("CLEAR", 0, 0), event("OPENING", 650, 60), event("OPENING", 670, 40),
                 event("PREPARATION", 730, 80), event("LIVE", 810, 0),
                 event("VICTORY", 920, 80), event("CLEAR", 1000, 0)]
        self.assertEqual(capture_match.verify_ticks(track, "OPENING", "PREPARATION"), 710)
        self.assertEqual(capture_match.verify_ticks(track, "PREPARATION", "LIVE"), 810)
        self.assertEqual(capture_match.verify_ticks(track, "VICTORY", "CLEAR"), 1000)
        with self.assertRaisesRegex(RuntimeError, "no CLEAR"):
            capture_match.verify_ticks(track[:-1], "VICTORY", "CLEAR")
        track[-1]["scenePacketTick"] += 1
        with self.assertRaisesRegex(RuntimeError, "deadline"):
            capture_match.verify_ticks(track, "VICTORY", "CLEAR")

    def test_ending_only_is_distinct_evidence(self):
        partial = {"kind": "live", "test_id": "scene:match-clock-ending"}
        full = {"kind": "live", "test_id": "scene:match-clock-party"}
        self.assertTrue(scene.evidence.rerun_command(partial).endswith("capture-match --ending-only"))
        self.assertTrue(scene.evidence.rerun_command(full).endswith("capture-match --party"))

    def test_actual_button_bounds(self):
        state = dict(uiButtons=[dict(key="lobby.myriad.join", active=False, x=9, y=14),
                                dict(key="lobby.myriad.propose", active=True, x=405, y=203)])
        self.assertIsNone(setup.button_center(state, "lobby.myriad.join"))
        self.assertEqual(setup.button_center(state, "lobby.myriad.propose"), (405, 203))

    def test_config_and_retry(self):
        config = scene.configuration({"preset": "chixiao-wave"}, "blocked")
        self.assertEqual(config["cases"], ["blocked"])
        for bad in ({"distance": True}, {"distance": float("nan")}, {"cases": ["hit", "hit"]},
                    {"unknown": 1}, {"formats": ["wav"]}, {"views": ["pilot"]}, {"cases": ["../"]}):
            with self.assertRaises(ValueError):
                scene.configuration(dict(preset="chixiao-q", **bad))
        with self.assertRaises(ValueError):
            scene.configuration(config, "hit")

    def test_preflight(self):
        state = dict(character="tianxing", dimension=setup.GROUND, lobby={"sparring": True}, level=20,
                     mana=0, noMana=False, noCooldown=False, skills={"g1_tianxing_n1": 1},
                     screen="none", heldInputs=0, placementType="", cooldowns=[0]*5)
        with self.assertRaisesRegex(ValueError, "insufficient mana"):
            setup.ready(state, "g1_tianxing_n1")
        state.update(character="chixiao", level=1, skills={}, mana=700)
        with self.assertRaisesRegex(ValueError, "ultimate locked"):
            setup.ready(state, "g2_chixiao_ua")
        with self.assertRaisesRegex(ValueError, "not learned"):
            setup.ready(state, "g2_chixiao_n1")
        state.update(skills={"g2_chixiao_n1": 1}, cooldowns=[10, 0, 0, 0, 0])
        with self.assertRaisesRegex(ValueError, "cooldown"):
            setup.ready(state, "g2_chixiao_n1")

    def test_ring_wrap_and_gap(self):
        client = Mock()
        client.rpc.return_value = {"lastSequence": 140, "events": [{"sequence": i} for i in range(13, 141)]}
        events = []
        self.assertEqual(scene.drain(client, 12, events), 140)
        self.assertEqual(scene.drain(client, 140, events), 140)
        self.assertEqual(len(events), 128)
        with self.assertRaisesRegex(RuntimeError, "lost presentation"):
            scene.drain(client, 11, [])
        with self.assertRaisesRegex(RuntimeError, "lost presentation"):
            scene.drain(client, 141, [])

    def test_different_client_clocks(self):
        anchor = {"pilot": {"worldTick": 100}, "observer": {"worldTick": 102}}
        tracks = {role: [dict(worldTick=start+i, clientTick=client+i, path=f"{role}/{i}")
                         for i in (0, 1, 3)] for role, start, client in
                  (("pilot", 99, 46), ("observer", 101, 876))}
        self.assertEqual(timeline(tracks, anchor)[1], (0, ["pilot/1", "observer/1"]))
        tracks["pilot"].clear()
        with self.assertRaises(ValueError):
            timeline(tracks, anchor)

    def test_miss_is_not_a_block(self):
        shot = dict(type="ability_vfx", owner=2, kind=4, angle=220, variant=5, started=100)
        wall = dict(type="ability_vfx", owner=7, kind=3, angle=271, variant=4, started=104)
        pilot = dict(observedPlayers=[dict(id=2, name="MyriadPilot"), dict(id=7, name="MyriadObserver")])
        report = dict(case="blocked", before=dict(pilot=pilot), events=dict(pilot=[shot], observer=[shot]),
                      targetHealth=[700, 700])
        self.assertEqual(scene.analyze(report, "g2_chixiao_mb"), "miss")
        report["events"]["pilot"].append(wall)
        with self.assertRaisesRegex(RuntimeError, "interception"):
            scene.analyze(report, "g2_chixiao_mb")
        report["events"]["observer"].append(wall)
        self.assertEqual(scene.analyze(report, "g2_chixiao_mb"), "blocked")
        report["events"]["observer"] = [dict(shot, started=101)]
        with self.assertRaisesRegex(RuntimeError, "shared cast"):
            scene.analyze(report, "g2_chixiao_mb")

    def test_same_tick_cancel_order_for_fusion(self):
        pilot_info = dict(observedPlayers=[dict(id=2, name="MyriadPilot"), dict(id=7, name="MyriadObserver")])
        cancel = dict(type="ability_vfx", owner=2, kind=12, angle=1, variant=7, started=200, sequence=10)
        flights = [dict(type="ability_vfx", owner=2, kind=9, angle=180, variant=7, started=200, sequence=11 + i)
                   for i in range(4)]
        chop = dict(type="ability_vfx", owner=2, kind=4, angle=120, variant=7, started=206, sequence=20)
        stream = [cancel, *flights, chop]
        report = dict(case="fusion", before=dict(pilot=pilot_info),
                      events=dict(pilot=list(stream), observer=list(stream)),
                      targetHealth=[1000, 560])
        self.assertEqual(scene.analyze(report, "g2_lingyuan_ub"), "hit")
        self.assertEqual(report["sameTickCancel"]["pilot"]["survivingFlights"], 4)
        self.assertEqual(report["sameTickCancel"]["observer"]["cancelStarted"], 200)

        # Reordered cancel arriving after fusion flights must fail validation.
        bad_cancel = dict(cancel, sequence=19)
        bad_report = dict(case="fusion", before=dict(pilot=pilot_info),
                          events=dict(pilot=[*flights, bad_cancel, chop], observer=list(stream)),
                          targetHealth=[1000, 560])
        with self.assertRaisesRegex(RuntimeError, "before same-tick cancelSkill"):
            scene.analyze(bad_report, "g2_lingyuan_ub")


if __name__ == "__main__":
    unittest.main()
