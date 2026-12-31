"""Keep route promises, actual concealment and genuine target hits separate."""
import unittest

from tools.balance.macro.angles import ledger


class AngleTests(unittest.TestCase):
    @staticmethod
    def seat(trips):
        return dict(angles=dict(entries=5, near=4, rear=1, crossfire=2, opposed=1,
                                decisions={"renewed": 8}, journeys=trips), brushInsideTicks=41,
                    brushHoldTicks=11, aliveTicks=300, basicAccepted=2, heroDamage=104,
                    skillAccepted=[1, 0, 0, 0])

    def test_separate_reach_hold_and_damage(self):
        first = dict(route="hide", start=30, reached=50, wait=51, waiting=8, concealed=7,
                     release=59, contact=73, assisted=True, angled=True)
        second = dict(first, release=-1, contact=-1, stop="revealed", waiting=3, concealed=0)
        result = ledger([self.seat([first, second])])
        h = result["routes"]["hide"]
        self.assertEqual((h["taken"], h["waitTicks"], h["concealedTicks"], h["release"]), (2, 11, 7, 1))
        self.assertEqual((h["hiddenHits"], h["assisted"], h["contact"]), (1, 1, 1))
        self.assertEqual(result["stopped"]["revealed"], 1)

    def test_invalid_receipts(self):
        bad = dict(route="side", start=35, reached=40, wait=-1, waiting=0, release=48, contact=99)
        with self.assertRaisesRegex(ValueError, "timely"):
            ledger([self.seat([bad])])
        bogus = self.seat([])
        bogus["angles"]["opposed"] = 3
        with self.assertRaisesRegex(ValueError, "angles"):
            ledger([bogus])
