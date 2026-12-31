"""Keep respawns, individual receipts and repeated intrusion samples distinct."""
import unittest
from collections import defaultdict
from tools.balance.macro.jungle import camp_lives, check_record, episodes, owner, reactions, utilization


class JungleTests(unittest.TestCase):
    def setUp(self):
        self.sites = [dict(point="east_gate", tick=tick, x=25, z=16) for tick in [100, 1200, 2300]]
        self.seats = {
            0: dict(faction="guardian", wingEvents=[dict(point="east_gate", tick=140, gold=45, xp=192)]),
            3: dict(faction="destruction", wingEvents=[dict(point="east_gate", tick=1270, gold=50, xp=190)])}
        self.audit = dict(lives=self.sites, hits=[dict(tick=t, point="east_gate", actor=0, victim=-1)
                                                for t in [125, 138, 1210]])
        self.lives = camp_lives(self.audit, self.seats)

    def test_account_per_life(self):
        d = utilization(self.lives, "destruction", 2500)
        self.assertEqual((d["spawn"], d["eligible"], d["respawnEligible"]), (3, 2, 1))
        self.assertEqual((d["home45"], d["lost45"], d["respawnHome45"], d["gold"]), (1, 1, 1, 50))
        self.assertEqual(d["stockTicks"], 40 + 70 + 200)

    def test_duplicate_credit(self):
        self.seats[3]["wingEvents"][0]["tick"] = 145
        with self.assertRaises(ValueError):
            camp_lives(self.audit, self.seats)

    def test_no_credit_for_trespass_alone(self):
        self.assertEqual(len(episodes(self.lives, 0, 2500)), 2)
        self.assertEqual(len(episodes(self.lives, 0, 1199)), 1)
        frames = defaultdict(dict)
        frames[1200] = {i: dict(x=25, z=16, alive=True, job="LINE", focus=-1, visible=1)
                        for i in (0, 3)}
        visits = reactions(self.lives, self.audit, 0, [3], 2500, frames)
        self.assertEqual(visits[0]["credits"]["stolen_gold"], 45)
        self.assertEqual(visits[1]["credits"]["secured_gold"], 50)
        self.assertEqual((visits[1]["present"], visits[1]["fought"], visits[1]["ordered"]), (1, 0, 0))

    def test_control_and_action_are_separate(self):
        frames = defaultdict(dict)
        frames[1200] = {i: dict(x=25, z=16, alive=True, job="SECURE", reason="lane_pressure",
                               focus=0, visible=1) for i in (0, 3)}
        self.audit["hits"].append(dict(tick=1218, actor=3, victim=0))
        v = reactions(self.lives, self.audit, 0, [3], 2500, frames)[1]
        self.assertEqual((v["ordered"], v["executed"], v["arrived"], v["fought"]), (1, 0, 0, 1))
        frames[1200][3]["reason"] = "defend_camp"
        v = reactions(self.lives, self.audit, 0, [3], 2500, frames)[1]
        self.assertEqual((v["executed"], v["arrived"]), (1, 1))

    def test_reject_wrong_or_partial_receipt(self):
        case = dict(status="passed", matchId="one", sha256="digest", rulesSha256="rules")
        manifest = dict(cases=[case], raider="hanze", sourceId="test")
        d = dict(matchId="one", jungle=dict(opponent="hanze"), sourceId="test", rulesSha256="rules",
                 final=True, endReason="crystal", crystalTick=1200)
        check_record(manifest, d, "digest")
        for field in [dict(final=False), dict(matchId="two"), dict(crystalTick=0),
                      dict(jungle={}), dict(jungle=dict(opponent="other"))]:
            with self.assertRaises(ValueError):
                check_record(manifest, d | field, "digest")
        with self.assertRaises(ValueError):
            check_record(manifest, d, "unrelated")

    def test_only_fixed_side_sites(self):
        self.assertEqual(owner("w_garden"), "guardian")
        self.assertEqual(owner("east_gate"), "destruction")
        with self.assertRaises(ValueError):
            owner("rift")
