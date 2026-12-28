"""Compile editable Orbit Arsenal models and the +Y combat meshes."""
from pathlib import Path
import json
import sys
from render_bbmodel import render

ROOT = Path(__file__).resolve().parents[3]
ART = ROOT / "art_source/qinuo-orbit"
ASSET = ROOT / "src/main/resources/assets/myriad"
sys.path.insert(0, str(ROOT / ".agents/skills/minecraft-ai-generate-bbmodel/scripts"))
sys.path.insert(0, str(ROOT / "tools/vfx/models"))
from generate_bbmodel import generate
from compile_roster_projectiles import compile_models

COLORS = ["ede8d8", "303c4d", "111b2b", "ff7319", "2bcafa", "8c9eaa", "adfaff", "ccbea9"]
REGIONS = [dict(id=f"m{i}",rect=[32*(i%4),32*(i//4),32,32],fill="#"+c,
                palette=["#"+c,"#"+COLORS[{0:7,1:2,2:1,3:7,4:6,5:1,6:4,7:0}[i]]],noise=.045)
           for i,c in enumerate(COLORS)]
PARTS = []


def box(name, center, size, material):
    x,y = 32*(material%4),32*(material//4)
    faces = {side:dict(uv=[x+1,y+1,x+31,y+31]) for side in ("north","south","up","down","east","west")}
    PARTS.append(dict(id=name, pos=[a-b/2 for a,b in zip(center,size)],size=list(size),uv_mode="per_face",faces=faces))


def write(path, value):
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(value,ensure_ascii=False,indent=2)+"\n", encoding="utf8")


def export(name):
    spec=dict(meta=dict(name=name,schema_version=1,description="Qinuo Orbit Arsenal, ivory ceramic and graphite"),
              target="item", atlas=dict(width=128,height=64,regions=REGIONS),parts=PARTS,face_details=[])
    write(ART/(name+".spec.json"),spec)
    model,png,findings=generate(spec,preserve_subgrid=True)
    assert not findings,findings
    path=ART/(name+".bbmodel")
    write(path,model)
    # Core and slug keep their original UV tile in the drone combat atlas.
    (ASSET/"textures/item/qinuo_metal.png").write_bytes(png)
    PARTS.clear()
    render(path, ROOT/f"build/qinuo/{name}.png",view="isometric",size=(400,340),background="#142330")


def devices():
    box("reactor",(0,0,0),(5,12,5),4)
    for i in [-1,1]:
        box("cap"+str(i+1),(0,i*7,0),(8,2,8),0)
        box("coil"+str(i+1),(0,i*4,0),(7,1,7),3)
        box("strut"+str(i+1),(i*5,0,0),(2,9,3),1)
    export("core")
    box("slug",(0,0,0),(2,10,2),6)
    box("jacket",(0,-2,0),(3,4,3),3)
    export("slug")


def garb():
    pieces={
        "hair":[((0,3.6,0),(9.2,2.6,9.3),0),((0,.5,-4.18),(9,4,1.1),7),((2,2,4.4),(1.4,3.2,1.1),3),
                ((-1.2,2.6,4.35),(2,2,1.32),0),((-.7,5.2,-.4),(4,.6,5),0)],
        "visor":[((0,0,0),(3.7,2,.55),1),((0,0,.4),(3.25,1.56,.25),4),((.6,.3,.6),(1.5,.3,.15),6)],
        "jacket":[((0,0,0),(8.84,12.28,4.86),1),((-2.7,1,2.68),(3.1,8,.66),0),((2.7,1,2.68),(3.1,8,.66),0),
                  ((0,-4.6,0),(9.1,1.55,5.16),2),((2.4,-4.65,2.9),(1.9,2.1,.8),3)],
        "terminal":[((0,0,0),(5.18,2.8,5.2),1),((0,0,2.62),(3.9,2.2,.64),4)],
        "spine":[((0,0,0),(3.4,10,2),2),((0,0,-1.26),(1.2,7,.52),4),((0,3,-1.6),(2.7,2,.6),3)],
        "wing":[((0,0,0),(3,11,2),0),((0,-2,-1.4),(2.3,6,.8),1),((0,-6,0),(1.7,2,1.3),4),((0,3,-1.2),(3.1,1,.4),3)],
        "boot":[((0,0,0),(4.88,4.28,4.98),1),((0,-1,2.8),(4.44,2,.92),0),((0,-2.4,-1.5),(3,.8,1.5),4)],
        "sleeve":[((0,0,0),(4.82,8.8,4.86),1),((0,3.4,0),(5.08,2.4,5.1),0),
                  ((0,2,0),(5,.45,5),3),((0,-3.85,0),(4.96,.86,4.98),2)],
        "trouser":[((0,0,0),(4.62,8.8,4.7),1),((0,-2.4,2.48),(3.52,2.75,.55),5),
                   ((0,2.6,0),(4.77,.68,4.82),2),((0,-2.15,2.8),(2.4,.42,.2),3)],
        "blade":[((0,0,0),(1,2,11),4),((0,0,6.65),(.6,1.3,2.3),6)]}
    from qinuo_arsenal import Kit, atlas, source, as_item
    from qinuo_armor import armor
    kits=armor()
    materials=["ceramic","slate","carbon","orange","glass","titanium","plasma","ivory"]
    for name,parts in pieces.items():
        kit=Kit()
        for center,size,material in parts:
            kit.box(name,materials[material],center,size,materials[material])
        kits[name]=kit.parts
    texture="qinuo_garb"
    png=atlas(kits.values(),8)
    (ASSET/f"textures/item/{texture}.png").write_bytes(png)
    for suffix,parts in kits.items():
        name="qinuo_garb_"+suffix
        model=source(name,parts,png,texture)
        as_item(name,model,texture)
        write(ASSET/f"items/{name}.json",dict(model=dict(type="minecraft:model",model="myriad:item/"+name)))
        render(model, ROOT/f"build/qinuo/{name}.png",view="isometric",size=(480,420),background="#142330")


if __name__ == "__main__":
    (ROOT/"build/qinuo").mkdir(parents=True,exist_ok=True)
    if "--garb-only" in sys.argv:
        garb()
    else:
        from qinuo_arsenal import build
        if "--arsenal-only" not in sys.argv:
            devices()
            garb()
        build()
