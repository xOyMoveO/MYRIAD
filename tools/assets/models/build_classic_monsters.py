"""Compile the classic camps' editable cuboids, face palettes and fixed item models."""
from pathlib import Path
import importlib.util
import itertools
import json
import sys
import uuid

from build_training_dummy import export_mc_model, ROOT, ASSETS, GENERATOR

sys.path.insert(0, str(ROOT / "tools/model-check"))
from weapon_relief import separate_faces

ART = ROOT / "art_source/classic"
module = importlib.util.spec_from_file_location("classic_bb", GENERATOR)
bb = importlib.util.module_from_spec(module)
module.loader.exec_module(bb)

# Body, mantle, crest, magical light. The gold pig uses the persisted arena ID.
PALETTES = {
    "frost_hare": "aed7ea efffff 5489bf 58faff",
    "ember_imp": "703040 342338 e25822 ffd459",
    "shadow_fox": "412e67 211e42 c78bff ff66b3",
    "thunder_badger": "363451 e6ddbb 7760ba ffe353",
    "miasma_toad": "447852 95b154 59356d e2ff62",
    "stone_shell_crab": "965e46 505564 c0a17a 45e3cc",
    "glod_pig": "eaa44b ffd46b b7523e fff399",
    "spring_reef_guardian": "20686d 163e5e d38059 50ffed",
    "frost_web_matriarch": "394566 547ab0 96c8e3 88faff",
    "azure_horn_guardian": "254258 316488 72bcab 49fff4",
    "vermilion_flame_tyrant": "6f2721 342235 e34e24 ffc444",
    "gale_roc_matriarch": "397681 233e60 8ce8c8 fff399",
    "obsidian_tortoise_warden": "343346 211e33 796897 d881ff",
}


def sculpt(name):
    parts = []

    def box(label, x, y, z, w, h, d, tone, tilt=0):
        # X/Z centered, Y measured from feet. South is the face seen at yaw zero.
        faces = {}
        for i, face in enumerate(("north", "south", "east", "west", "up", "down")):
            u, v = 32 * tone, 16 * i
            faces[face] = {"uv": [u+1, v+1, u+31, v+15]}
        parts.append(dict(id=f"{label}_{len(parts)}", pos=[x-w/2, y, z-d/2],
                          size=[w, h, d], pivot=[x, y, z], rot=[0, 0, tilt],
                          uv_mode="per_face", faces=faces, preserve_subgrid=True))

    pair = (-1, 1)
    humanoid = name in ("ember_imp", "spring_reef_guardian")
    bird = name == "gale_roc_matriarch"
    spider = name == "frost_web_matriarch"
    crab = name == "stone_shell_crab"
    frog = name == "miasma_toad"
    turtle = name == "obsidian_tortoise_warden"
    pig = name in ("glod_pig", "vermilion_flame_tyrant")
    boss = name in ("azure_horn_guardian", "vermilion_flame_tyrant")
    wide = spider or crab or frog or turtle
    length = 8 if humanoid or crab else 12 if wide else 15
    width = 14 if wide else 11 if boss else 8
    floor = 8 if humanoid else 3 if wide else 5
    box("body", 0, floor, 0, width, 9 if humanoid else 7, length, 0)
    box("bib", 0, floor+.6, length/2, width*.7, 4, 1, 1)
    hy = 16 if humanoid else 4 if wide else 9 if bird else 7
    hz = 1 if humanoid else length/2+1
    hw = 11 if frog else 7 if wide else 8
    box("head", 0, hy, hz, hw, 6, 6, 0)
    box("brow", 0, hy+4.6, hz+1, hw+.6, 1.7, 5, 1)
    box("crest", 0, hy+4.7, hz+3.6, 1.6, 1.6, .5, 3, 45)
    for s in pair:
        x = s*(hw/2-1.4)
        box("socket", x, hy+2, hz+3, 2.3, 2.4, .7, 4)
        box("eye", x, hy+2.6, hz+3.4, 1.4, 1.15, .3, 3)
        if spider:
            box("eye", x*.38, hy+3.6, hz+3, .8, .75, .45, 3)
        if not (crab or spider or bird):
            for z in ([0] if humanoid else [-length*.33, length*.33]):
                x = s*(width*.35)
                box("leg", x, 1, z, 2.6, floor+1, 3, 0)
                box("paw", x, 0, z+.4, 3, 1.7, 4.2, 1)
                box("cuff", x, 1.8, z, 2.9, .7, 3.3, 2)
        if humanoid:
            box("arm", s*5.4, 7, 1, 3, 9, 4, 0)
            box("pauldron", s*5.6, 13, 0, 5, 4, 7, 1)
            for k in range(3):
                box("coral" if name.startswith("spring") else "flame", s*(4+k*1.5), 16, 0,
                    1.1, 2+(k+1)%3, 2, 2, -s*14)
            box("gauntlet", s*5.5, 6, 2, 3.8, 4, 5, 2)
            box("horn", s*3, 21, 0, 1.7, 4, 2, 2, -s*25)
        if spider or crab:
            for k in range(4 if spider else 3):
                z = -5+k*3.3
                box("leg", s*8, 5, z, 8, 1.6, 1.5, 1, s*18)
                box("shin", s*13, .3, z, 1.4, 6.8, 1.4, 2, s*14)
                box("foot", s*13, 0, z, 1.7, 1, 2, 4)
            box("fang", s*1.7, 2, hz+3, 1.2, 2.8, 1.2, 5)
            if crab:
                box("pincer", s*9, 4, 7, 5, 4, 6, 0)
                box("claw", s*10, 6, 10, 2, 3, 4, 2)
                box("thumb", s*7.5, 4, 10, 1.5, 2, 3, 5)
        if bird:
            for k in range(6):
                box("wing", s*(5+k*2), 8+k*.7, 1-k, 2.6, 2.2, 13-k, [1,0,2][k%3])
                box("quill", s*(5+k*2), 8.25+k*.7, -6-k, 1.8, .9, 5, 2)
            box("talon", s*2, 0, 2, 2, 6, 2, 2)
            box("claw", s*2, 0, 3, 2.3, 1, 4, 5)
            box("plume", s*3, 14, hz-2, 1.4, 3, 5, 2, -s*35)
        if name in ("frost_hare","shadow_fox","thunder_badger") or pig:
            ear = {"frost_hare":10, "shadow_fox":5}.get(name, 2.6)
            box("ear", s*2.6, hy+5.6, hz-1, 2.6, ear, 2, 1, -s*13)
            box("inner", s*2.6, hy+5.8, hz, 1.25, ear*.83, .6, 2, -s*13)
        if boss:
            box("horn", s*4.2, 9, hz+2, 2, 6, 2, 2, -s*29)
            box("tip", s*6.8, 14, hz+2, 1.4, 3, 1.4, 3)
            box("tusk", s*3.4, 6, hz+4, 1.4, 4, 1.6, 5, -s*12)
            for k in range(3):
                box("plate", s*5.5, 7+k*.5, 4-k*4, 2.1, 5, 3.6, 1)
                box("stud", s*6.6, 9+k*.5, 4-k*4, .5, 1.4, 1.5, 3)
        if frog:
            box("haunch", s*7, 1, -3, 4, 6, 7, 1)
            box("gland", s*4, 9, 6, 3, 2, 3, 2)
            for k in range(3):
                box("spore", s*(k+2), 9.7, k*3-4, 2, k%2+1, 2, 3)
        if name=="thunder_badger":
            for k in range(3):
                box("bolt",s*4,8,3-k*4,1,5,1.7,3,s*20)
    if turtle or crab or spider:
        box("shell", 0, 8, -1, 15, 3, length+1, 1)
        for x in (-4,0,4):
            for z in (-4,0,4):
                level = (2 if x==0 else 0)+(1 if z==0 else 0)
                box("scute", x, 11, z-1, 3.9, 1+level, 3.9, 2 if spider else 1)
                box("rune", x, 11.95+level, z-1, .8, .2, 2.5, 3)
                if turtle:
                    box("spire",x,12+level,z-1,1.9,3+level,1.9,2)
    if pig:
        box("snout",0,hy+.5,hz+3.5,5,2.8,2.2,2)
        for s in pair:
            box("nostril",s*1.1,hy+1.2,hz+4.6,.8,1.2,.4,4)
    elif bird:
        box("beak",0,hy+.7,hz+4,3,2,4,5)
    elif not wide and not humanoid:
        box("muzzle",0,hy+.3,hz+3.3,4,2,2,1)
        box("nose",0,hy+1.5,hz+4.5,1.7,1,.7,4)
    if name=="shadow_fox":
        for k in range(5):
            box("tail",0,6+k*1.5,-8-k*2,4,4,3,2 if k==4 else 1)
    if name=="glod_pig":
        for k in range(3):
            box("ingot",0,12+k*1.4,0,7-k,1.4,6-k,5)
    if name=="frost_hare":
        box("tail",0,9,-8,4,4,4,1)
    if humanoid or boss:
        box("heart",0,floor+2,length/2+.65,2.5,2.5,.9,3,45)
    separate_faces(parts)
    return parts


def build(name, colors):
    palette = colors.split()+["19172a", "ffe4a0"]
    regions = []
    for tone, color in enumerate(palette):
        rgb = bytes.fromhex(color)
        for side, lighting in enumerate((.82,1,.91,.87,1.13,.65)):
            for row in range(16):
                gain = lighting * (1.19 if row==1 else .68 if row==14 else 1.05-row*.012)
                def tint(factor):
                    return "#" + bytes(min(255,round(c*gain*factor)) for c in rgb).hex()
                regions.append(dict(id=f"m{tone}_{side}_{row}",rect=[tone*32,side*16+row,32,1],
                                    fill=tint(1),palette=[tint(.88),tint(1.1)],noise=.25))
    spec = dict(meta=dict(name=name),target="item",parts=sculpt(name),
                atlas=dict(width=256,height=128,regions=regions),face_details=[])
    serial = itertools.count()
    bb._uuid = lambda: str(uuid.uuid5(uuid.NAMESPACE_URL, f"classic/{name}/{next(serial)}"))
    model, png, issues = bb.generate(spec, preserve_subgrid=True)
    if issues:
        raise ValueError(issues)
    key = f"classic/{name}"
    light = {p["id"]:12 for p in spec["parts"] if p["faces"]["south"]["uv"][0]==97}
    runtime = export_mc_model(model, light, "myriad:item/"+key, name)
    runtime["credit"] = f"MYRIAD / art_source/{key}.spec.json"
    height = max(p["to"][1] for p in runtime["elements"])
    # Normalize to one block high, leaving the origin at the feet after the half-block lift.
    scale = round(16/height,6)
    runtime["display"] = {"fixed":{"scale":[scale]*3,"translation":[0,8*scale-8,0]}}
    for path, value in [(ART/(name+".spec.json"), spec), (ART/(name+".bbmodel"), model),
                        (ASSETS/f"models/item/{key}.json",runtime),
                        (ASSETS/f"items/{key}.json",{"model":{"type":"minecraft:model","model":"myriad:item/"+key}})]:
        path.parent.mkdir(parents=True,exist_ok=True)
        path.write_text(json.dumps(value,separators=(",",":"))+"\n",encoding="utf8")
    texture = ASSETS/f"textures/item/{key}.png"
    texture.parent.mkdir(parents=True,exist_ok=True)
    texture.write_bytes(png)


if __name__ == "__main__":
    for name, colors in PALETTES.items():
        build(name, colors)
