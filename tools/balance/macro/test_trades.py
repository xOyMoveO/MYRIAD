import unittest
from tools.balance.macro.trades import threatens, windows


def frame(second, deaths=(0, 0), kills=0, mate=30):
    return dict(elapsedSec=second, heroes=[
        dict(seat=0, faction="a", x=3, z=0, alive=True, k=kills, d=deaths[0], lv=7, totalGold=second),
        dict(seat=1, faction="a", x=mate, z=0, alive=True, k=0, d=deaths[1], lv=9, totalGold=second),
        dict(seat=2, faction="b", x=0, z=0, alive=True, k=4, d=0, lv=9, totalGold=second)])


class TradeChecks(unittest.TestCase):
    def test_alone(self):
        result = windows([frame(20), frame(30, (1, 0), mate=6), frame(40, (1, 1))], "a")
        self.assertEqual((result["alone"], result["lossAlone"], result["successive"]), (1, 1, 1))
        self.assertEqual((result["behind"], result["lossBehind"], result["incomeBehind"]), (2, 1, 20))

    def test_gap_and_retaliation(self):
        start = [frame(20), frame(30, (1, 0))]
        for last in [frame(40, (1, 1), 1), frame(50, (1, 1)), frame(40, (2, 0))]:
            self.assertEqual(windows(start + [last], "a")["successive"], 0)

    def test_strength_is_relative(self):
        e = dict(k=7, d=3, lv=9)
        self.assertTrue(threatens(e, dict(lv=10)))
        self.assertFalse(threatens(e, dict(lv=11)))
        self.assertFalse(threatens(dict(k=4, d=4, lv=9), dict(lv=9)))
