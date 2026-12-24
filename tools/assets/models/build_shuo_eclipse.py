"""Regenerate the paired eclipse models with the existing camera and grip anchors."""
import hashlib
import json
import math
from pathlib import Path
import subprocess
import sys
import uuid

from render_bbmodel import render

ROOT = Path(__file__).resolve().parents[3]
sys.path.insert(0, str(ROOT / "tools/model-check"))
from weapon_relief import separate_faces

ART = ROOT / "art_source/shuo-eclipse"
ASSETS = ROOT / "src/main/resources/assets/myriad"
GENERATOR = ROOT / ".agents/skills/minecraft-ai-generate-bbmodel/scripts/generate_bbmodel.py"
PALETTE = ["101322", "222d47", "334675", "56678a", "86cfff", "cbe5fb", "f4faff", "805831", "c99754", "ffe7ab"]
parts = []


def box(name, x, y, z, width, height, depth, color):
    parts.append(dict(id=name, pos=[round(x-width/2, 6), round(y, 6), round(z-depth/2, 6)],
                      size=[round(v, 6) for v in (width, height, depth)], uv_mode="per_face",
                      faces={side: dict(uv=[color*16+1, row*40+1, color*16+15, row*40+39])
                             for row, side in enumerate(("north","south","east","west","up","down"))}))


def band(name, y, width, height, depth, color):
    box(name, 8, y, 8, width, height, depth, color)


band("sword_grip_core", 5.55, 1.05, 4.9, 1.2, 0)
for i in range(9):
    y = 5.61 + i*.53
    band(f"sword_wrap_{i}", y, 1.12, .09, 1.25, 1)
    for j, width in enumerate((.13,.29,.45,.29,.13)):
        band(f"sword_diamond_{i}_{j}", y+.105+j*.075, width,.075,1.23, 5 if j==2 else 3)
for i,(y,w,h,c) in enumerate([(5.24,1.18,.31,8),(5.27,1.21,.16,2),(10.45,1.18,.29,7),
                              (10.74,1.29,.15,9),(10.89,1.46,.26,1),(11.15,1.15,.35,8)]):
    band(f"sword_fitting_{i}",y,w,h,w,c)
# Open crescent, stepped outer rim and a second inner bevel.
for ix in range(-9,10):
    for iz in range(-9,10):
        r=math.hypot(ix,iz)
        if not (6.1<=r<=9 and (ix<3 or abs(iz)>4)) and not (ix in (-6,-5,-4) and abs(iz)<=1):
            continue
        key=f"{ix+9}_{iz+9}"
        x,z=8+ix*.18,8+iz*.18
        box("sword_guard_"+key,x,10.91,z,.18,.22,.18,7 if r<7 else 8)
        if r>=8:
            box("sword_rim_"+key,x,11.13,z,.18,.045,.18,9)
for i in range(52):
    t=i/52
    x=8+1.30*t*t
    y=11.5+i*.2875
    w=1.04-.19*t-.75*max(0,(t-.84)/.16)
    wave=.13+.045*math.sin(i*.85)
    for label,lo,hi,z,col in (("spine",0,.17,.31,1),("face",.17,.72-wave,.32,3),
                               ("wave",.72-wave,.72,.32,4),("bevel",.72,.89,.24,5),("edge",.89,1,.10,6)):
        box(f"sword_blade_{label}_{i:03}",x-w*.5+w*(lo+hi)/2,y,8,w*(hi-lo),.2875,z,col)
# Hollow lacquered sheath, with the cavity following the blade curve.
for i in range(22):
    x=8+1.30*(i/21)**2
    y=8+i*.69
    for j,sign in enumerate((-1,1)):
        box(f"sheath_lip_{i}_{j}",x+sign*.93,y,8,.18,.69,.74,1)
        box(f"sheath_shell_{i}_{j}",x,y,8+sign*.48,2.04,.69,.22,0)
        box(f"sheath_glint_{i}_{j}",x-.62,y,8+sign*.60,.055,.69,.02,2)
for i,(y,h,c) in enumerate(((8,.18,9),(8.18,.22,3),(8.4,.12,8),(9,.13,7),(21.9,.11,8),(22.2,.13,3),(23.18,.49,2),(23.67,.1425,9))):
    x=8+1.30*((y-8)/14.5)**2
    if y>=23:
        box(f"sheath_cap_{i}",x,y,8,2.26,h,1.36,c)
    else:
        for j,sign in enumerate((-1,1)):
            box(f"sheath_ring_{i}_{j}",x,y,8+sign*.65,2.26,h,.12,c)
            box(f"sheath_band_{i}_{j}",x+sign*1.08,y,8,.1,h,1.18,c)
for i in range(6):
    y=11.35+i*1.98 if i<5 else 22.35
    for j in range(11):
        span=math.sqrt(1-((j-5)/5.5)**2)
        width=.79*span
        center=8+1.30*((y-8)/14.5)**2
        if i!=2:
            center+=math.copysign(width*.29,i-2)
            width*=.42
        for k,sign in enumerate((-1,1)):
            box(f"sheath_phase_{i}_{j}_{k}",center,y+j*.077,8+sign*(.73 if i==5 else .62),width,.077,.06,9 if i==5 else 6 if j<7 else 5)
separate_faces([p for p in parts if p["id"].startswith("sheath_")])
for kind,prefix in (("sword","sword_"),("scabbard","sheath_")):
    name="shuo_"+kind
    spec=ART/(name+".spec.json")
    bb=ART/(name+".bbmodel")
    atlas=dict(width=256,height=256,regions=[dict(id=f"tone_{i}",rect=[16*i,0,16,240],fill="#"+c)
                                            for i,c in enumerate(PALETTE)])
    spec.write_text(json.dumps(dict(meta=dict(name=name),target="item",atlas=atlas,
                                    parts=[p for p in parts if p["id"].startswith(prefix)],face_details=[]),indent=2)+"\n")
    subprocess.run([sys.executable,GENERATOR,spec,"--preserve-subgrid","-o",bb,
                    "--png",ASSETS/"textures/item/shuo_crescent.png"],check=True)
    model=json.loads(bb.read_text())
    # Stable element references for reviewable re-exports.
    ids = {e["uuid"]: str(uuid.uuid5(uuid.NAMESPACE_URL, name+"/"+e["name"])) for e in model["elements"]}
    for element in model["elements"]:
        element["uuid"] = ids[element["uuid"]]
    model["outliner"] = [ids[key] for key in model["outliner"]]
    model["textures"][0]["uuid"] = str(uuid.uuid5(uuid.NAMESPACE_URL, name+"/texture"))
    bb.write_text(json.dumps(model,indent=2)+"\n")
    for view in ("front","isometric","side"):
        render(bb,ART/f"{name}-{view}.png",view=view,size=(400,1100),background="#46516a")
    path=ASSETS/"models/item"/(name+".json")
    runtime=json.loads(path.read_text())
    runtime.pop("myriad_fit",None)
    runtime["credit"]="MYRIAD / Shuo Eclipse"
    runtime["myriad_source_sha256"]=hashlib.sha256(spec.read_bytes()).hexdigest()
    runtime["elements"]=[dict(name=e["name"],**{"from":e["from"],"to":e["to"]},
                              faces={face:dict(texture="#weapon",uv=[v/16 for v in f["uv"]])
                                     for face,f in e["faces"].items()}) for e in model["elements"]]
    path.write_text(json.dumps(runtime,separators=(",",":"))+"\n")
