"""Regenerate the pocket watch source, previews and independent client-side item layers."""
import importlib.util
import itertools
import json
import math
import uuid
import sys
from pathlib import Path

from render_bbmodel import render

ROOT = Path(__file__).resolve().parents[3]
SOURCE = ROOT / "art_source/keheng/watch"
RUNTIME = ROOT / "src/main/resources/assets/myriad"
sys.path.insert(0,str(ROOT/"tools/model-check"))
from separate_surfaces import separate_boxes, cull_hidden

PALETTE = ["#102D38", "#81522D", "#EAC577", "#FFF5DB", "#38E5CB", "#126860", "#A497BE", "#462D22"]


def write(path, data):
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(data, ensure_ascii=False, indent=2) + "\n")


def specification():
    parts = []
    regions = []
    for i, color in enumerate(PALETTE):
        regions.append(dict(id=f"metal_{i}", rect=[8*i, 0, 8, 64], fill=color))
        for j, tint in enumerate((PALETTE[3], PALETTE[7])):
            regions.append(dict(id=f"edge_{i}_{j}", rect=[8*i+j*7, 0, 1, 64], fill=tint))

    def cube(layer, x, y, z, w, h, d, color):
        faces = {face: dict(uv=[8*color+0.5, 1, 8*color+7.5, 61])
                 for face in ("north", "south", "east", "west", "up", "down")}
        parts.append(dict(id=f"{layer}_{len(parts)}", pos=[8+x-w/2, 8+y-h/2, 8+z-d/2],
                          size=[w,h,d], uv_mode="per_face", faces=faces))

    def disc(layer, radius, depth, thickness, color):
        for row in range(-radius, radius):
            half = round(math.sqrt(radius*radius-(row+.5)**2)*2)/2
            cube(layer, 0, row+.5, depth, 2*half, .995, thickness, color)

    def ring(layer, r, n, depth, size, color):
        for i in range(n):
            angle = i*math.tau/n
            width = size if i%3 else size*1.35
            cube(layer, r*math.sin(angle), r*math.cos(angle), depth, width, width, .3, color)

    disc("case", 7, -.45, 1.2, 1)
    disc("case", 6, .17, .43, 2)
    disc("case", 5, .49, .19, 0)
    ring("case", 6.42, 32, .27, .83, 2)
    ring("case", 4.42, 12, .8, .65, 3)
    ring("case", 3.52, 24, .7, .18, 5)
    for x in (-1.66, 1.66):
        cube("case", x, 7.24, -.31, .55, 2, .7, 2)
        cube("case", x, -5.47, 1, 1.53, 1.48, .58, 7)
    cube("case", 0, 8.19, -.31, 3.8, .52, .65, 1)
    cube("case", 0, 7.05, 0, 1.8, .93, 1.1, 2)
    cube("case", 0, 7.49, .6, .74, .48, .27, 4)
    ring("gear", 2.57, 16, .86, .56, 1)
    ring("gear", 1.78, 10, .99, .47, 2)
    ring("gear", 1.18, 8, .93, .34, 4)
    cube("case", 0, 0, 2.21, 1, 1, .82, 2)
    cube("case", 0, 0, 2.72, .67, .67, .27, 4)
    for layer, length, w, z, color in (("hour",2.7,.55,1.25,2),("minute",3.6,.35,1.51,3),("second",4.5,.19,1.76,4)):
        cube(layer, 0, length/2-.42, z, w, length+.8, .16, color)
    cube("gem", 0, -5.47, 1.45, 1.1, 1.1, .51, 4)
    cube("gem", -.2, -5.24, 1.75, .4, .37, .12, 3)
    disc("lid", 6, 3.07, .32, 1)
    ring("lid", 5.37, 24, 3.44, .66, 2)
    ring("lid", 3.54, 12, 3.5, .46, 4)
    disc("lid", 5, 2.81, .14, 0)
    ring("lid", 5.34, 24, 2.69, .64, 2)
    ring("lid", 4.2, 12, 2.62, .49, 3)
    ring("lid", 2.5, 10, 2.59, .5, 2)
    cube("lid",0,0,2.52,1.5,1.5,.4,4)
    cube("lid",0,1.7,2.28,.3,3.6,.19,3)
    return dict(meta=dict(name="keheng_watch", schema_version=1), target="item",
                atlas=dict(width=64,height=64,regions=regions),parts=parts)


def build():
    helper=ROOT/".agents/skills/minecraft-ai-generate-bbmodel/scripts/generate_bbmodel.py"
    module=importlib.util.spec_from_file_location("watch_generator",helper)
    gen=importlib.util.module_from_spec(module)
    module.loader.exec_module(gen)
    gen._snap=lambda value, grid=None: round(value,5)
    serial=itertools.count()
    gen._uuid=lambda: str(uuid.uuid5(uuid.NAMESPACE_URL,f"myriad:watch/{next(serial)}"))
    # Inspect uses the authored, finished Hengke geometry in 24 rigid groups.
    sword=json.loads((RUNTIME/"models/item/hengke.json").read_text())
    for i in range(24):
        name=f"keheng_piece_{i}"
        write(RUNTIME/f"models/item/{name}.json",dict(textures=sword["textures"],elements=sword["elements"][i::24]))
        write(RUNTIME/f"items/{name}.json",dict(model=dict(type="minecraft:model",model="myriad:item/"+name)))
    spec=specification()
    write(SOURCE/"watch.spec.json",spec)
    model, texture, findings=gen.generate(spec)
    if findings:
        raise ValueError(findings)
    model["textures"][0].update(name="keheng_watch.png",folder="item",namespace="myriad")
    (RUNTIME/"textures/item/keheng_watch.png").write_bytes(texture)
    write(SOURCE/"watch.bbmodel",model)
    for layer in ("case","hour","minute","second","gear","gem","lid"):
        elements=[]
        for part,elem in zip(spec["parts"],model["elements"]):
            if not part["id"].startswith(layer+"_"):
                continue
            elements.append({"name":part["id"],"from":elem["from"],"to":elem["to"],
                "faces":{face:{"uv":[v/4 for v in data["uv"]],"texture":"#0"} for face,data in elem["faces"].items()}})
        separate_boxes(elements)
        cull_hidden({"elements":elements, "textures":{"0":"myriad:item/keheng_watch"}})
        name="keheng_watch_"+layer
        write(RUNTIME/f"models/item/{name}.json",dict(textures={"0":"myriad:item/keheng_watch","particle":"#0"},elements=elements))
        write(RUNTIME/f"items/{name}.json",dict(model=dict(type="minecraft:model",model="myriad:item/"+name)))
    # Show the uncovered mechanism; the lid is a separate hinged item at runtime.
    preview=json.loads(json.dumps(model))
    for part,elem in zip(spec["parts"],preview["elements"]):
        if part["id"].startswith("lid_"):
            for k in ("from","to","origin"):
                elem[k][0]-=14
        if part["id"].startswith("gem_"):
            for k in ("from","to","origin"):
                elem[k][0]+=1.66
    render(preview,SOURCE/"watch_open.png","rear",size=(860,550))


if __name__=="__main__":
    build()
