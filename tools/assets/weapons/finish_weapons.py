"""Compile weapon UV finishes, embed them in editable sources and bind GUI-only artwork."""
from pathlib import Path
import base64
import json
import math
import subprocess
import tempfile
from PIL import Image

ROOT = Path(__file__).resolve().parents[3]
SRC = ROOT / "art_source"
ASSET = ROOT / "src/main/resources/assets/myriad"
ITEM = ASSET / "textures/item"
INVENTORY = ("hengke rivet_hammer zhenqi fengren shuo_sword hong_lie shuangbing guixia_bow "
             "qingluo_staff lieyanjian leitingjian yunsheng_bell chixiao_blade lingyuan_sword "
             "liangchao_spear yingxiao_shadow_dagger").split()
# Material tile, texel multiplier and editable source model(s).
FINISH = {
    "hengke": (0, 4, "keheng/hengke"),
    "rivet_metal": (1, 1, "rivet/*"),
    "zhenqi": (2, 2, "ink-wind-weapons/xuanchen_ink_standard"),
    "fengren": (3, 2, "sulan-cloud/sulan_celadon_blade"),
    "shuo_crescent": (4, 1, "shuo-eclipse/shuo_*"),
    "hong_lie": (5, 2, "yike/hong_lie*"),
    "shuangbing": (6, 1, "frost-herb-weapons/hanze_frost_spine"),
    "guixia_bow": (7, 2, "luoxia/bow/guixia_bow*"),
    "qingluo_staff": (8, 1, "frost-herb-weapons/qingluo_dew_bough"),
    "fenjue_flame_changdao": (9, 1, "fenjue/fenjue_flame_changdao"),
    "tianxing_thunder_longsword": (10, 2, "tianxing/tianxing_thunder_longsword"),
    "yunsheng_bell": (11, 1, "war-spirit-weapons/yunsheng_spirit_bell"),
    "chixiao_blade": (12, 1, "war-spirit-weapons/chixiao_war_dao"),
    "lingyuan_jade_sword": (13, 2, "lingyuan-weapon/lingyuan_returning_jian"),
    "cendu_mantle": (14, 4, "cendu/cendu_mantle"),
    "hanze_ice_spike": (6, 4, None),
}


def bind_inventory(item):
    path = ASSET / f"items/{item}.json"
    definition = json.loads(path.read_text("utf8"))
    previous = definition["model"]
    gui = f"myriad:item/inventory/{item}"
    if previous.get("property") != "minecraft:display_context":
        definition["model"] = {"type":"minecraft:select", "property":"minecraft:display_context",
                               "cases":[{"when":"gui","model":{"type":"minecraft:model","model":gui}}],
                               "fallback":previous}
        path.write_text(json.dumps(definition,indent=2)+"\n","utf8")
    else:
        assert gui in json.dumps(previous), item
    model = ASSET / f"models/item/inventory/{item}.json"
    model.parent.mkdir(exist_ok=True)
    model.write_text(json.dumps({"parent":"minecraft:item/generated","textures":{"layer0":gui}},indent=2)+"\n","utf8")


def embed(name, pattern):
    if not pattern:
        return
    png = (ITEM / (name+".png")).read_bytes()
    with Image.open(ITEM / (name+".png")) as im:
        w, h = im.size
    files = list(SRC.glob(pattern+".bbmodel"))
    assert files, pattern
    for path in files:
        raw = path.read_text("utf8")
        bb = json.loads(raw)
        tex = bb["textures"][0]
        sx, sy = w/bb["resolution"]["width"], h/bb["resolution"]["height"]
        if sx != 1 or sy != 1:
            for part in bb["elements"]:
                for face in part["faces"].values():
                    face["uv"] = [a*b for a,b in zip(face["uv"],(sx,sy,sx,sy))]
            bb["resolution"] = dict(width=w,height=h)
            for key, value in (("width",w),("height",h),("uv_width",w),("uv_height",h)):
                if key in tex:
                    tex[key] = value
        tex["source"] = "data:image/png;base64,"+base64.b64encode(png).decode()
        fmt = {"indent":2} if "\n" in raw.strip() else {"separators":(",",":")}
        ending = "\r\n" if b"\r\n" in path.read_bytes() else "\n"
        path.write_text(json.dumps(bb, ensure_ascii=False, **fmt)+"\n","utf8", newline=ending)


def main():
    jobs = [f"{name} {slot}" for slot,name in enumerate(INVENTORY)]
    faces = {name:set() for name in FINISH}
    for file in (ASSET/"models/item").glob("*.json"):
        model = json.loads(file.read_text("utf8"))
        textures = model.get("textures",{})
        for part in model.get("elements",[]):
            for face in part["faces"].values():
                tex = textures.get(face["texture"].lstrip("#"),"").removeprefix("myriad:item/")
                if tex in faces:
                    faces[tex].add(tuple(face["uv"]))
    footprints = {}
    for name, (slot, scale, _) in FINISH.items():
        with Image.open(SRC / f"weapon-finishes/base/{name}.png") as im:
            w, h = im.width*scale, im.height*scale
        boxes = set()
        for u,v,s,t in faces[name]:
            box = (math.floor(min(u,s)*w/16), math.floor(min(v,t)*h/16),
                   math.ceil(max(u,s)*w/16), math.ceil(max(v,t)*h/16))
            assert 0 <= box[0] < box[2] <= w and 0 <= box[1] < box[3] <= h, (name,box)
            boxes.add(box)
        assert boxes, name
        footprints[name] = boxes
        ordered = sorted(boxes,key=lambda b: (-(b[2]-b[0])*(b[3]-b[1]), b))
        jobs.append(f"{name} {slot} {scale} "+";".join(",".join(map(str,b)) for b in ordered))
    with tempfile.TemporaryDirectory() as folder:
        job = Path(folder)/"uv.txt"
        job.write_text("\n".join(jobs),"utf8")
        subprocess.run(["java",str(Path(__file__).with_name("WeaponFinish.java").resolve()),str(job)],
                       cwd=ROOT,check=True)
    for name, (_, _, pattern) in FINISH.items():
        with Image.open(ITEM / (name+".png")) as texture:
            for box in footprints[name]:
                patch = texture.crop(box)
                if not patch.getbbox() or (patch.width*patch.height > 1 and patch.getcolors(1)):
                    raise ValueError(f"{name}: blank or flat UV {box}")
        embed(name,pattern)
    for name in INVENTORY:
        bind_inventory(name)


if __name__ == "__main__":
    main()
