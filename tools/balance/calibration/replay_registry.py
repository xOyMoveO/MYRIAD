"""Explicit roster-to-model dispatch shared by offline audits, independent of ticket IDs."""

from pathlib import Path
import sys

if __package__:
    sys.path.insert(0, str(Path(__file__).resolve().parent))

from cendu_calibration import CenduReplay
from chixiao_calibration import ChixiaoReplayMixin
from combo_calibration import Replay
from keheng_calibration import KehengReplay
from fenjue_calibration import FenjueReplayMixin
from formation_calibration import FormationReplay
from huzuo_calibration import HuzuoReplay
from jie_calibration import JieReplay
from mage_support_calibration import QingluoReplay, XuanchenReplayMixin, YunshengReplayMixin
from qinuo_calibration import QinuoReplay
from rivet_calibration import RivetReplay
from shuo_calibration import ShuoReplayMixin
from sulan_calibration import SulanReplayMixin
from sword_frost_calibration import SwordFrostReplayMixin
from tianxing_calibration import TianxingReplayMixin
from yike_calibration import YikeReplayMixin
from yingxiao_calibration import YingxiaoReplay
from yinzhe_calibration import YinzheReplay


class ChixiaoReplay(ChixiaoReplayMixin, Replay):
    pass


class FenjueReplay(FenjueReplayMixin, Replay):
    pass


class ShuoReplay(ShuoReplayMixin, Replay):
    pass


class SulanReplay(SulanReplayMixin, Replay):
    pass


class SwordFrostReplay(SwordFrostReplayMixin, FormationReplay):
    pass


class TianxingReplay(TianxingReplayMixin, Replay):
    pass


class XuanchenReplay(XuanchenReplayMixin, FormationReplay):
    pass


class YikeReplay(YikeReplayMixin, Replay):
    pass


class YunshengReplay(YunshengReplayMixin, FormationReplay):
    pass


# Roles without a custom state machine still have their own event definitions and action list.
ROSTER = {
    "cendu": ("岑渡", "重装前排", CenduReplay),
    "chixiao": ("赤霄", "重装前排", ChixiaoReplay),
    "fenjue": ("焚诀", "重装前排", FenjueReplay),
    "hanze": ("寒泽", "阵地／爆发法师", SwordFrostReplay),
    "huzuo": ("诡戏双生", "刺客", HuzuoReplay),
    "jie": ("界", "刺客", JieReplay),
    "keheng": ("刻衡", "刺客", KehengReplay),
    "lingyuan": ("凌渊", "阵地／爆发法师", SwordFrostReplay),
    "luoxia": ("落霞", "持续射手", Replay),
    "qingluo": ("青萝", "守护／增益辅助", QingluoReplay),
    "qinuo": ("奇诺", "持续射手", QinuoReplay),
    "rivet": ("铆钉", "重装前排", RivetReplay),
    "shuo": ("朔", "灵巧战士", ShuoReplay),
    "sulan": ("素岚", "灵巧战士", SulanReplay),
    "tianxing": ("天刑", "灵巧战士", TianxingReplay),
    "xuanchen": ("墨尘", "阵地／爆发法师", XuanchenReplay),
    "yike": ("伊珂", "阵地／爆发法师", YikeReplay),
    "yingxiao": ("夜影", "刺客", YingxiaoReplay),
    "yinzhe": ("殷蛰", "灵巧战士", YinzheReplay),
    "yunsheng": ("云笙", "守护／增益辅助", YunshengReplay),
}


def replay_type(role_id: str) -> type[Replay]:
    return ROSTER[role_id][2]
