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
MESHES = {}


def box(name, center, size, material):
    x,y = 32*(material%4),32*(material//4)
    faces = {side:dict(uv=[x+1,y+1,x+31,y+31]) for side in ("north","south","up","down","east","west")}
    PARTS.append(dict(id=name, pos=[a-b/2 for a,b in zip(center,size)],size=list(size),uv_mode="per_face",faces=faces))


def write(path, value):
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(value,ensure_ascii=False,indent=2)+"\n", encoding="utf8")


def export(name, mesh=False, rifle=False):
    spec=dict(meta=dict(name=name,schema_version=1,description="Qinuo Orbit Arsenal, ivory ceramic and graphite"),
              target="item", atlas=dict(width=128,height=64,regions=REGIONS),parts=PARTS,face_details=[])
    write(ART/(name+".spec.json"),spec)
    model,png,findings=generate(spec,preserve_subgrid=True)
    assert not findings,findings
    path=ART/(name+".bbmodel")
    write(path,model)
    PARTS.clear()
    render(path, ROOT/f"build/qinuo/{name}.png",view="isometric",size=(400,340),background="#142330")
    if mesh:
        MESHES[name]=path
        (ASSET/"textures/particle/vfx/qinuo_metal.png").write_bytes(png)
        if name not in ("falcon","chongming"):
            return
        # Mesh +Y forward, +Z up. Convert the same editable source to a hand-inspection item.
        name="orbit_"+name
        for e in model["elements"]:
            lo,hi=e["from"],e["to"]
            e["from"]=[lo[0],lo[2],-hi[1]]
            e["to"]=[hi[0],hi[2],-lo[1]]
    (ASSET/"textures/item/qinuo_metal.png").write_bytes(png)
    elements=[]
    for element in model["elements"]:
        part={k:[v+8 for v in element[k]] for k in ("from","to")}
        part["name"]=element["name"]
        part["faces"]={side:{"texture":"#0","uv":[v/(8 if i%2==0 else 4) for i,v in enumerate(f["uv"])]}
                       for side,f in element["faces"].items()}
        elements.append(part)
    runtime=dict(textures={"0":"myriad:item/qinuo_metal","particle":"myriad:item/qinuo_metal"},
                 elements=elements,ambientocclusion=False,gui_light="front")
    if rifle:
        runtime["display"]={
            "gui":dict(rotation=[18,-85,0],scale=[.53]*3),
            "thirdperson_righthand":dict(rotation=[-80,180,0],translation=[0,3,2],scale=[.86]*3),
            "thirdperson_lefthand":dict(rotation=[-80,180,0],translation=[0,3,2],scale=[.86]*3)}
    write(ASSET/f"models/item/{name}.json",runtime)
    write(ASSET/f"items/{name}.json",dict(model=dict(type="minecraft:model",model="myriad:item/"+name)))


def rifles():
    for index,name in enumerate(["orbit_rifle","orbit_pierce","orbit_suppress","orbit_rail"]):
        box("receiver",(0,.9,0),(3,3,8),1)
        box("stock",(0,1.2,6),(2,2,4),0)
        box("butt",(0,.2,8.6),(2.45,4.1,1.2),2)
        box("grip",(0,-2.5,2.2),(1.8,3.8,1.9),2)
        box("slide",(0,2.9,-1),(2.6,1,9.6),0)
        box("sight",(0,3.9,1),(1.6,1,3.8),2)
        box("sight_glass",(0,3.96,2.99),(1.05,.56,.18),4)
        box("emitter",(0,.85,-7.8),(1.8,1.9,7.6),2)
        for sign,side in [(-1,"l"),(1,"r")]:
            box("guard_"+side,(sign*1.77,1,.6),(.54,2.6,5.4),0)
            box("switch_"+side,(sign*2.14,1.1,.8),(.20,1.2,1.1),3)
            box("feed_"+side,(sign*1.1,.7,-7.8),(.4,.5,7),4)
            reach=[6,9,5,12][index]
            box("shroud_"+side,(sign*(1.72+index*.23),1,-4-reach/2),(.8,2.1,reach),0)
            for i in range(3):
                box("vent_"+side+str(i),(sign*(2.26+index*.23),1,-5-i*1.15),(.28,1.6,.51),3 if i==0 else 1)
            if index:
                box("fin_"+side,(sign*(1.84+.26*index),2.65,-5.6),(1,1.2,3.8),5)
        if index==3:
            box("accelerator",(0,.92,-14.2),(1.08,1.08,5.2),6)
        if index==2:
            box("drum",(0,-1.25,-7.1),(5.6,2.15,4.25),1)
            box("drum_band",(0,-1.18,-7.1),(5.85,1.62,.82),3)
        export(name,rifle=True)
    box("mag",(0,0,0),(2.2,4.4,2.35),1)
    box("base",(0,-2.6,0),(2.56,.8,2.66),2)
    box("band",(0,-1.51,0),(2.38,.44,2.49),3)
    export("orbit_mag")


def devices():
    for heavy,name in enumerate(["falcon","chongming"]):
        box("hull",(0,0,0),(8,9,5),1)
        box("shell",(0,-1,3),(8.6,7,1),0)
        box("socket",(0,5,1),(4,1,3.5),2)
        box("iris",(0,5.9,1),(2.5,.8,2.35),3 if heavy else 4)
        box("iris_glint",(0,6.4,1),(1,.2,1),6)
        for sign,side in [(-1,"l"),(1,"r")]:
            box("thruster_"+side,(sign*2.24,-5.3,0),(2.6,1.6,3),5)
            box("jet_"+side,(sign*2.24,-6.35,0),(1.6,.5,2),4)
            box("casing_"+side,(sign*5.46,0,0),(2.92,8,4.6),0)
            box("trim_"+side,(sign*5.56,1,2.65),(2.28,1.14,.7),3)
            if heavy:
                box("rail_"+side,(sign*2.8,7.9,-1.3),(2.3,9,1.95),5)
                box("rail_glow_"+side,(sign*1.47,8.2,-1.3),(.36,8.15,.63),3)
                for i in range(2):
                    box("coil_"+side+str(i),(sign*7.35,-2+i*3,0),(.86,1,5.38),3)
            else:
                box("wing_"+side,(sign*8.87,-1,1.43),(3.9,4.6,1.3),0)
                box("tip_"+side,(sign*12.13,-2.4,1.42),(2.62,2.2,.85),3)
                for i in [-1,1]:
                    box("bore_"+side+str(i+1),(sign*5.2,6.8,-.55+i*.91),(1.33,5.6,1.18),2)
                    box("muzzle_"+side+str(i+1),(sign*5.2,9.8,-.55+i*.91),(1.1,.4,.96),4)
        export(name,True)
    box("reactor",(0,0,0),(5,12,5),4)
    for i in [-1,1]:
        box("cap"+str(i+1),(0,i*7,0),(8,2,8),0)
        box("coil"+str(i+1),(0,i*4,0),(7,1,7),3)
        box("strut"+str(i+1),(i*5,0,0),(2,9,3),1)
    export("core",True)
    box("slug",(0,0,0),(2,10,2),6)
    box("jacket",(0,-2,0),(3,4,3),3)
    export("slug",True)


def garb():
    pieces={
        "hair":[((0,3.6,0),(9.2,2.6,9.3),0),((0,.5,-4.18),(9,4,1.1),7),((2,2,4.4),(1.4,3.2,1.1),3),
                ((-1.2,2.6,4.35),(2,2,1.32),0),((-.7,5.2,-.4),(4,.6,5),0)],
        "visor":[((0,0,0),(3.7,2,.55),1),((0,0,.4),(3.25,1.56,.25),4),((.6,.3,.6),(1.5,.3,.15),6)],
        "jacket":[((0,0,0),(8.5,10,4.44),1),((-2.7,1,2.55),(3.1,8,.66),0),((2.7,1,2.55),(3.1,8,.66),0),
                  ((0,-4.6,0),(8.9,1.55,5),2),((2.4,-4.65,2.9),(1.9,2.1,.8),3)],
        "terminal":[((0,0,0),(4.6,2.8,4.6),1),((0,0,2.62),(3.9,2.2,.64),4)],
        "spine":[((0,0,0),(3.4,10,2),2),((0,0,-1.26),(1.2,7,.52),4),((0,3,-1.6),(2.7,2,.6),3)],
        "wing":[((0,0,0),(3,11,2),0),((0,-2,-1.4),(2.3,6,.8),1),((0,-6,0),(1.7,2,1.3),4),((0,3,-1.2),(3.1,1,.4),3)],
        "boot":[((0,0,0),(4.6,4,4.68),1),((0,-1,2.8),(4.44,2,.92),0),((0,-2.4,-1.5),(3,.8,1.5),4)],
        "mask":[((0,0,0),(9.3,8.8,9.4),0),((0,0,4.98),(8,2.6,.56),1),((0,.2,5.45),(7.4,1.1,.38),4)],
        "arm":[((0,0,0),(5.5,7.4,5.45),0),((0,-2.2,0),(5.8,1.7,5.75),1),((0,.35,3),(2.3,4,.55),3)],
        "pod":[((0,0,0),(6.2,5.3,7),1),((0,2.7,0),(6.75,1.4,7.6),0),((0,0,4),(4,2.2,1),4)],
        "blade":[((0,0,0),(1,2,11),4),((0,0,6.65),(.6,1.3,2.3),6)]}
    for name,parts in pieces.items():
        for i,(center,size,material) in enumerate(parts):
            box(name+str(i),center,size,material)
        export("qinuo_garb_"+name)


if __name__ == "__main__":
    (ROOT/"build/qinuo").mkdir(parents=True,exist_ok=True)
    rifles()
    devices()
    garb()
    compile_models(MESHES,ASSET/"vfx/qinuo_mesh.json",source_length=16)
