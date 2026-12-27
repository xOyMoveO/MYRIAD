# /// script
# dependencies = ["fonttools==4.62.1"]
# ///
"""Build the optional MYRIAD UI font subsets from pinned upstream TrueType files."""
import argparse
import hashlib
import json
from pathlib import Path
import re
from urllib.request import urlopen

from fontTools import subset
from fontTools.ttLib import TTFont
from fontTools.varLib.instancer import instantiateVariableFont

ROOT = Path(__file__).resolve().parents[2]
SRC = ROOT / "art_source/ui"
RES = ROOT / "src/main/resources"
OUT = RES / "assets/myriad/font"
COMMIT = "d50d12f162efc7bde4ce60f64b03949c56c9f317"
URL = f"https://raw.githubusercontent.com/google/fonts/{COMMIT}/ofl"
# File, sha256, static weight (None for static upstreams), size, oversample.
SOURCES = {
    "heading": ("notoserifsc/NotoSerifSC%5Bwght%5D.ttf",
                "050080d9255a86808f2945bffac582b31ef32bc36411ce29563b4961670c66f9", 700, 9, 4),
    "body": ("notosanssc/NotoSansSC%5Bwght%5D.ttf",
             "a3041811a78c361b1de50f953c805e0244951c21c5bd412f7232ef0d899af0da", 500, 9, 3),
    "digits": ("rajdhani/Rajdhani-SemiBold.ttf",
               "94bbd25a18ca665999feb05a537de9fd2b860dcfb78bbe9ca00270825bf235da", None, 10, 3),
}


def inputs(refresh):
    """Keep the normal build stable when unrelated source files change."""
    path = SRC / "characters.txt"
    if refresh:
        targets = [RES / "assets/myriad/lang/zh_cn.json",
                   *(ROOT / "src/main/java/com/myriad/client").rglob("*.java"),
                   *(RES / "data/myriad/role_rework").rglob("*.json")]
        texts = "".join(target.read_text(encoding="utf-8") for target in targets)
        texts += ("万象初启星海长夜红蓝交锋多人游戏单人世界服务器局域网图鉴角色设置"
                  "退出简体中文辅助功能全屏主题音乐重播开场重连继续最近备份管理置顶"
                  "语言减少闪光动画界面画质完整轻量原版模式选项资源包登录切换返回"
                  "加入地址收藏显示隐藏确认取消关闭完成启用禁用重置默认恢复可用")
        path.write_text("".join(sorted(set(re.findall(r"[\u4e00-\u9fff]", texts)))) + "\n", encoding="utf-8")
    return ("".join(map(chr, range(32, 127))) + "，。！？：、（）《》【】‘’“”「」…·—"
            + path.read_text(encoding="utf-8").strip())


def load_file(filename, digest, download):
    project = filename.split("/")[0]
    local = SRC / "build" / f"{project}.ttf"
    license_file = RES / "META-INF/licenses" / f"astral-{project}.txt"
    if "SIL OPEN FONT LICENSE Version 1.1" not in license_file.read_text(encoding="utf-8"):
        raise ValueError(f"Missing OFL 1.1 notice in {license_file}")
    if download and not local.is_file():
        local.parent.mkdir(parents=True, exist_ok=True)
        with urlopen(f"{URL}/{filename}", timeout=120) as response:
            data = response.read()
        if hashlib.sha256(data).hexdigest() != digest:
            raise ValueError(f"Failed sha256 check for {filename}")
        local.write_bytes(data)
    if not local.is_file():
        raise FileNotFoundError(f"Provide {filename} as {local} or add --download")
    if hashlib.sha256(local.read_bytes()).hexdigest() != digest:
        raise ValueError(f"Unexpected file {local}")
    return local


def build(name, chars, download):
    filename, digest, weight, size, oversample = SOURCES[name]
    original = load_file(filename, digest, download)
    font = TTFont(original, recalcTimestamp=False)
    options = subset.Options()
    options.layout_features = []  # The client draws individual code points.
    options.name_IDs = [0, 5, 8, 9, 11, 13, 14]
    subsetter = subset.Subsetter(options=options)
    subsetter.populate(text=chars)
    subsetter.subset(font)
    if weight is not None:
        instantiateVariableFont(font, {"wght": weight}, inplace=True)
    family = f"Astral UI {name.title()}"
    for index, value in {1: family, 2: "Regular", 3: family + " subset 1",
                         4: family, 6: family.replace(" ", "")}.items():
        font["name"].setName(value, index, 3, 1, 0x409)
    font["head"].modified = font["head"].created
    target = OUT / f"astral_{name}.ttf"
    font.save(target)
    loaded = TTFont(target)
    if "fvar" in loaded or "glyf" not in loaded or set(map(ord, chars)) - loaded.getBestCmap().keys():
        raise ValueError(f"Incomplete static TrueType subset in {target}")
    providers = [
        {"type": "ttf", "file": f"myriad:{target.name}", "size": size, "oversample": oversample},
        {"type": "reference", "id": "minecraft:default"},
    ]
    target.with_suffix(".json").write_text(json.dumps({"providers": providers}, indent=2) + "\n",
                                          encoding="utf-8")
    print(f"{target.name}: {len(loaded.getBestCmap())} code points, {target.stat().st_size:,} bytes")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--download", action="store_true", help="download missing source fonts only")
    parser.add_argument("--refresh-characters", action="store_true", help="refresh the CJK list from code and data")
    args = parser.parse_args()
    characters = inputs(args.refresh_characters)
    for role in SOURCES:
        build(role, " 0123456789:./,%+-" if role == "digits" else characters, args.download)
