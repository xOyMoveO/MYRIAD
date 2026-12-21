"""Offline checks for scenario selection, evidence loss and false-positive casts."""
import unittest
from unittest.mock import Mock

import capture_scene as scene
import scene_setup as setup
from scene_media import timeline


class SceneTests(unittest.TestCase):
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


if __name__ == "__main__":
    unittest.main()
