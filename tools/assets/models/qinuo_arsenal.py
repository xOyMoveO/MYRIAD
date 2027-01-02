"""Editable ceramic/graphite arsenal. Run via build_qinuo.py --arsenal-only.

Rifles point down -Z from the shared trigger. Drone source and combat mesh use
+Y forward, +Z up. A rigid basis change produces the inspection item.
"""
from collections import defaultdict
from io import BytesIO
from itertools import count
import json
from math import cos, sin, pi
from pathlib import Path
from random import Random
from uuid import uuid5, NAMESPACE_URL

from PIL import Image, ImageDraw
from atlas_pack import pack_smallest_pot
import generate_bbmodel as compiler
from render_bbmodel import render, VIEWS
from compile_roster_projectiles import compile_models

ROOT=Path(__file__).resolve().parents[3]
ART=ROOT/"art_source/qinuo-orbit"
ASSET=ROOT/"src/main/resources/assets/myriad"
PREVIEW=ROOT/"build/qinuo"
FORMS=("orbit_rifle","orbit_pierce","orbit_suppress","orbit_rail")
SIDES={"north":(0,1),"south":(0,1),"west":(2,1),"east":(2,1),"up":(0,2),"down":(0,2)}
PALETTE={
    "ceramic":((138,152,164),(255,249,229)), "ivory":((150,144,130),(255,248,218)),
    "titanium":((43,56,73),(166,193,213)), "slate":((16,24,39),(78,99,122)),
    "rubber":((5,11,19),(44,53,68)), "orange":((140,46,12),(255,139,37)),
    "copper":((69,31,30),(234,123,55)), "glass":((4,37,61),(49,206,254)),
    "plasma":((31,176,232),(191,255,255)), "hot":((237,81,8),(255,232,114)),
    "carbon":((11,20,29),(58,72,95)), "seam":((4,8,13),(19,30,39)),
}


def paint(material,w,h):
    """Procedural surface per physically sized island. Edge bevels use the same grain scale."""
    lo,hi=PALETTE[material]
    rng=Random(f"orbit:{material}:{w}:{h}")
    tile=Image.new("RGB",(w,h))
    def mix(v):
        return tuple(round(a+(b-a)*min(1,max(0,v))) for a,b in zip(lo,hi))
    for y in range(h):
        for x in range(w):
            u,v=(x+.5)/w,(y+.5)/h
            grain=rng.uniform(-.033,.033)
            edge=min(x,w-1-x,y,h-1-y)
            if material in ("plasma","hot","glass"):
                f=.31+.48*(1-abs(v-.5)*2)+.16*cos(4*u+v)+.2*(abs(u+.22*v-.41)<.07)
            elif material in ("rubber","carbon"):
                f=.22+.32*((x+y)%5<2)+.1*((x-y)%4==1)
            elif material in ("copper","titanium"):
                f=.42+.25*sin(8*v+3*u)+.18*sin(23*v+u)+.09*cos(2*y)
            else:
                f=(.76 if material in ("ceramic","ivory","orange") else .45)+.08*cos(4*u+3*v)+.06*(1-v)
            if edge==0: f+=.16 if y==0 or x==0 else -.29
            if edge==1 and material in ("slate","titanium","ceramic"): f+=.08
            tile.putpixel((x,y),mix(f+grain))
    draw=ImageDraw.Draw(tile)
    if w>=21 and h>=10 and material in ("ceramic","slate","ivory"):
        for x in (3,w-4):
            draw.rectangle((x-1,3,x+1,4),fill=mix(.1))
            draw.point((x,3),fill=mix(.85))
        draw.line((2,h-4,w-8,h-4,w-5,h-7),fill=mix(.31),width=1)
        if w>=35 and h>=13:
            for i in range(3):
                draw.line((6+i*3,7,8+i*3,4),fill=mix(.12))
            draw.line((18,6,w-10,6),fill=mix(.52))
    return tile


def atlas(groups,density,reserve=False):
    keys={}
    for parts in groups:
        for p in parts:
            for side,(i,j) in SIDES.items():
                keys[id(p),side]=(p["material"],*[max(3,round(p["size"][k]*density)) for k in (i,j)])
    unique=sorted(set(keys.values()),key=lambda k:(-k[2],-k[1],k[0]))
    reserved=((0,0,128,68),) if reserve else ()
    width,height,placed=pack_smallest_pot([(k,k[1]+4,k[2]+4) for k in unique],reserved=reserved)
    image=Image.new("RGB",(width,height),"#121826")
    # The unchanged fortress core and bullets still occupy the original 128 x 64 tile.
    if reserve:
        with Image.open(ART/"qinuo_metal.png") as old:
            assert old.size==(128,64)
            image.paste(old,(0,0))
    rects={}
    for key in unique:
        m,w,h=key
        x,y,_,_=placed[key]
        tile=paint(m,w,h)
        image.paste(tile,(x+2,y+2))
        for k in (0,1):
            image.paste(tile.crop((0,0,1,h)),(x+k,y+2))
            image.paste(tile.crop((w-1,0,w,h)),(x+w+2+k,y+2))
        for k in (0,1):
            image.paste(image.crop((x,y+2,x+w+4,y+3)),(x,y+k))
            image.paste(image.crop((x,y+h+1,x+w+4,y+h+2)),(x,y+h+2+k))
        rects[key]=[x+2,y+2,x+2+w,y+2+h]
    for parts in groups:
        for p in parts:
            p["faces"]={s:dict(uv=rects[keys[id(p),s]]) for s in SIDES}
    buf=BytesIO()
    image.save(buf,format="PNG")
    return buf.getvalue(),width,height


class Kit:
    def __init__(self):
        self.parts=[]

    def box(self,group,label,center,size,material,rot=(0,0,0),*,far=False):
        name=f"{group}_{label}_{len(self.parts):03}"
        self.parts.append(dict(id=name,group=group,material=material,far=far,
                               pos=[round(c-w/2,5) for c,w in zip(center,size)],size=list(size),
                               pivot=[round(v,5) for v in center],rot=list(rot),uv_mode="per_face"))

    def ring(self,group,axis,center,radius,width,depth,m,n=10):
        # Segmented hollow housings. The bore and optic recess stay open.
        x,y,z=center
        for i in range(n):
            t=2*pi*i/n
            chord=2*radius*sin(pi/n)*1.05
            if axis=="z":
                self.box(group,"bezel",(x+radius*sin(t),y+radius*cos(t),z),
                         (chord,width,depth),m,(0,0,-360*i/n))
            elif axis=="y":
                self.box(group,"bezel",(x+radius*sin(t),y,z+radius*cos(t)),
                         (chord,depth,width),m,(0,360*i/n,0))
            else:
                self.box(group,"bezel",(x,y+radius*cos(t),z+radius*sin(t)),
                         (depth,width,chord),m,(360*i/n,0,0))


def rifle(mode):
    kit=Kit()
    b=kit.box
    accent="orange" if mode in (0,2) else "glass"
    lamp="hot" if mode in (0,2) else "plasma"
    b("receiver","spine",(0,.42,-.25),(2.65,2.43,8.6),"slate")
    b("receiver","upper",(0,1.85,-.12),(2.31,.56,8.05),"ceramic")
    b("receiver","lock",(0,.82,4.33),(2.38,1.92,.74),"titanium")
    b("receiver","trigger",(0,-1.48,.43),(.34,1.36,.38),"orange",(-24,0,0))
    b("receiver","guard",(0,-2.09,.23),(.56,.26,2.68),"slate")
    b("receiver","grip",(0,-2.42,2.47),(1.48,3.92,1.62),"carbon",(-13,0,0))
    b("receiver","grip_shoe",(0,-4.36,2.91),(1.61,.47,1.92),"titanium",(-13,0,0))
    b("receiver","magwell",(0,-.91,-1.88),(2.41,.77,2.84),"rubber",(-7,0,0))
    b("receiver","mag_latch",(0,-1.29,-1.85),(2.53,.32,2.93),"titanium",(-7,0,0))
    for j in range(3):
        b("receiver","readout",(0,1.54-j*.37,4.74),(1.13,.16,.11),lamp if j==mode%3 else "slate")
    b("stock","rail",(0,.86,6.09),(1.48,1.17,3.47),"carbon")
    b("stock","comb",(0,1.43,6.44),(1.98,.63,3.47),"ceramic",(-6,0,0))
    b("stock","heel",(0,.06,8.52),(2.21,3.55,.84),"slate",(-9,0,0))
    for j in range(6):
        b("stock","pad",(0,-1.36+j*.55,9.2-.087*j),(1.94,.43,.33),"rubber",(-9,0,0))
    for i in range(12):
        b("mount","tooth",(0,2.29,-3.62+i*.62),(1.51,.22,.42),"slate")
    for sign in (-1,1):
        b("stock","cheek",(sign*1.04,.99,6.45),(.24,.87,3.08),"ivory",(-6,0,0))
        b("stock","web",(sign*.76,-.43,6.74),(.37,.54,3.63),"titanium",(23,0,0))
        b("stock","stripe",(sign*1.19,.94,7.42),(.09,.9,.41),accent,(-6,0,0))
        for i in range(5):
            b("receiver","grip_wrap",(sign*.755,-1.5-i*.55,2.21+i*.13),(.1,.19,1.43),"rubber",(-13,0,0))
        b("receiver","backplate",(sign*1.47,.61,2.13),(.52,1.84,3.68),"ceramic")
        b("receiver","chevron",(sign*1.76,.54,1.07),(.12,1.46,.32),accent,(-28,0,0))
        b("receiver","chevron_tip",(sign*1.77,.68,1.64),(.105,1.17,.19),"slate",(-28,0,0))
        b("receiver","breech",(sign*1.4,.6,-1.81),(.29,1.67,3.77),"titanium")
        b("receiver","bolt_slot",(sign*1.59,.93,-1.9),(.15,.68,2.91),"seam")
        b("receiver","bolt",(sign*1.72,.96,-1.1),(.25,.44,1.03),"copper")
        b("receiver","shell",(sign*1.43,1.68,-1.1),(.38,.46,4.87),"ivory")
        b("receiver","rail",(sign*1.49,-.39,-1.08),(.34,.28,5.49),"rubber")
        for j in range(4):
            b("receiver","status",(sign*1.63,.16,-2.94+j*.49),(.14,.26,.29),"plasma" if j<=mode else "slate")
        for z in (3.46,2.24,-3.93):
            b("receiver","stud",(sign*1.761,1.07,z),(.14,.32,.32),"slate",(45,0,0))
            b("receiver","pin",(sign*1.85,1.07,z),(.06,.15,.15),"titanium",(45,0,0))
    # Low open reflex sights on the automatic forms, enclosed optic on the precision forms.
    b("optic","saddle",(0,2.51,.92),(1.77,.28,3.09),"titanium")
    if mode in (1,3):
        b("optic","tube",(0,3.47,.37),(1.29,1.25,4.58),"slate")
        for j in (-1.93,2.64):
            kit.ring("optic","z",(0,3.47,j),.86,.32,1.05,"ceramic",12)
            kit.ring("optic","z",(0,3.47,j+.53),.78,.14,.17,"titanium",12)
        b("optic","eyepiece",(0,3.47,2.91),(1.22,1.21,.46),"glass")
        b("optic","reticle",(0,3.47,3.175),(.37,.09,.04),"plasma")
        b("optic","dial",(.86,3.54,.86),(.59,.92,.93),"rubber")
    else:
        for sign in (-1,1):
            b("optic","post",(sign*.79,3.14,1.3),(.23,1.24,1.04),"slate")
            b("optic","tritium",(sign*.8,3.48,1.86),(.16,.18,.14),"plasma")
            b("optic","cap",(sign*.62,3.84,1.3),(.61,.26,1.06),"ivory",(0,0,sign*-29))
        b("optic","bridge",(0,3.98,1.29),(.87,.22,1.01),"ivory")
        b("optic","dot",(0,2.85,1.76),(.18,.21,.22),"glass")
    end=[-12.87,-16.85,-12.3,-18.82][mode]
    span=-end-4
    b("barrel","bore",(0,.57,(end-4)*.5),(1.36,1.37,span),"rubber")
    for sign in (-1,1):
        b("barrel","insulator",(sign*.91,.54,-6.9),(.51,1.79,5.51),"slate")
        b("barrel","coil",(sign*1.244,.68,-6.95),(.23,.36,5.33),lamp)
        b("barrel","handguard",(sign*1.44,1.51,-6.04),(.46,.88,4.44),"ceramic",(-5,0,0))
        b("barrel","fin",(sign*1.39,-.35,-6.11),(.47,.62,4.21),"ivory",(7,0,0))
        for j in range(5):
            b("barrel","louvre",(sign*1.71,1.53-j*.053,-4.74-j*.68),(.14,.64,.27),"rubber",(24,0,0))
        if mode==3:
            # Independent forked rails with exposed copper coils.
            b("rail","magnet",(sign*1.76,.63,-12.4),(.94,2.04,10.8),"slate")
            b("rail","bus",(sign*1.24,.77,-13.67),(.17,.72,10.27),"plasma")
            b("rail","edge",(sign*1.85,1.83,-13.45),(.87,.39,10.24),"ceramic")
            b("rail","tip",(sign*1.88,.64,-18.44),(1.05,2.07,1.06),"titanium")
            for j in range(7):
                b("rail","winding",(sign*2.28,.6,-8.6-j*1.2),(.29,1.82,.47),"copper",(-21,0,0))
                b("rail","glow",(sign*2.45,.72,-8.65-j*1.2),(.08,.67,.22),"plasma",(-21,0,0))
        elif mode==2:
            b("drum","axle",(sign*1.56,-1.4,-5.19),(2.49,2.49,2.54),"carbon")
            kit.ring("drum","x",(sign*2.44,-1.45,-5.19),1.64,.49,1.48,"slate",12)
            kit.ring("drum","x",(sign*3.25,-1.45,-5.19),1.21,.32,.29,"orange",12)
            b("drum","cap",(sign*3.32,-1.45,-5.19),(.42,1.41,1.41),"titanium",(45,0,0))
            b("drum","hub",(sign*3.56,-1.45,-5.19),(.15,.72,.72),"hot",(45,0,0))
        elif mode==1:
            b("piercer","sleeve",(sign*.92,.56,-12.39),(.56,1.72,5.78),"ceramic")
            for i in range(4):
                b("piercer","sink",(sign*1.28,.57,-10.26-i*.9),(.23,1.52,.32),"slate",(-22,0,0))
        else:
            b("rapid","brake",(sign*1.45,.66,-10.27),(.72,1.73,3.19),"titanium")
            for i in range(3):
                b("rapid","slot",(sign*1.86,.63,-9.41-i*.79),(.18,1.21,.39),"seam",(-23,0,0))
    if mode in (1,3):
        b("optic","objective",(0,3.47,-2.27),(1.32,1.29,.36),"glass")
        b("optic","flare",(.22,3.73,-2.48),(.36,.13,.09),"plasma",(0,0,26))
    if mode==2:
        for j in range(4):
            kit.ring("barrel","z", (0,.57,-8.6-j*.84),1.06,.32,.34,"slate",8)
    size=[1,.86,1.36,.74][mode]
    kit.ring("muzzle","z",(0,.57,end),size,.34,1.48,"slate",12)
    kit.ring("muzzle","z",(0,.57,end-.58),size+.014,.36,.24,accent,12)
    kit.ring("muzzle","z",(0,.57,end-.69),size-.25,.16,.26,"titanium",12)
    b("muzzle","recess",(0,.57,end+.27),(1.32,1.31,.47),"seam")
    b("muzzle","cell",(0,.57,end-.05),(.51,.51,.23),lamp,(0,0,45))
    return kit.parts


def magazine():
    kit=Kit()
    b=kit.box
    b("feed","case",(0,0,0),(1.91,3.92,2.25),"slate")
    b("feed","lip",(0,1.73,0),(2.01,.31,2.41),"titanium")
    b("feed","shoe",(0,-2.14,0),(2.24,.43,2.67),"rubber")
    for s in (-1,1):
        b("feed","plate",(s*.97,-.1,0),(.19,2.84,1.81),"ivory")
        for j in range(4):
            b("feed","window",(s*1.09,.95-.62*j,0),(.12,.26,.87),"glass" if j<3 else "orange")
    return kit.parts


def drone(heavy):
    kit=Kit()
    b=kit.box
    lamp="hot" if heavy else "plasma"
    accent="orange" if heavy else "glass"
    # Head, optical gimbal and rear power spine.
    b("hull","keel",(0,-.53,0),(6.84,8.42,3.86),"slate",far=True)
    b("hull","dome",(0,-1.19,2.13),(5.37,6.96,1.18),"ceramic",far=True)
    b("hull","chin",(0,.11,-2.02),(4.67,6.97,.92),"rubber",far=True)
    b("hull","rudder",(0,-2.57,2.8),(1.61,4.13,.56),"slate")
    for j in range(4):
        b("hull","intake",(0,-3.99+.91*j,3.13),(1.24,.38,.19),"seam" if j<3 else lamp)
    b("sensor","socket",(0,3.89,.46),(3.54,1.66,3.48),"rubber",far=True)
    kit.ring("sensor","y",(0,4.63,.46),1.82,.53,1.16,"titanium",12)
    kit.ring("sensor","y",(0,5.18,.46),1.48,.24,.39,accent,12)
    b("sensor","iris",(0,4.92,.46),(2.39,.69,2.42),accent,(0,45,0),far=True)
    b("sensor","pupil",(0,5.32,.46),(1.38,.2,1.38),"seam",(0,45,0),far=True)
    b("sensor","reticle",(0,5.47,.46),(.86,.17,.86),lamp,(0,45,0),far=True)
    b("sensor","spot",(.42,5.58,.91),(.38,.21,.32),"plasma")
    for s in (-1,1):
        b("hull","brow",(s*2.04,2.69,2.31),(2.1,3.87,.84),"ivory",(-15,0,-s*15),far=True)
        b("hull","stripe",(s*2.78,-1.32,2.47),(.59,4.24,.63),"orange")
        b("hull","connector",(s*3.69,-.53,.08),(1.69,3.52,2.99),"titanium",far=True)
        b("hull","antenna",(s*2.97,-3.98,2.53),(.25,3.91,.32),"slate",(-24,0,s*12))
        b("thruster","engine",(s*1.93,-4.92,.09),(2.45,2.53,2.63),"titanium",far=True)
        kit.ring("thruster","y",(s*1.93,-6.12,.09),1.07,.38,1.23,"rubber",8)
        b("thruster","exhaust",(s*1.93,-6.51,.09),(1.55,.47,1.55),"glass",far=True)
        b("thruster","core",(s*1.93,-6.79,.09),(.79,.22,.79),"plasma",far=True)
        if heavy:
            b("battery","cell",(s*5.23,-.19,-.08),(3.85,9.4,4.71),"slate",far=True)
            b("battery","armor",(s*5.31,-.08,2.61),(3.62,7.71,1.1),"ceramic",far=True)
            b("battery","leading",(s*5.31,4.14,1.85),(3.6,2.01,.98),"ivory",(-32,0,0),far=True)
            b("battery","pad",(s*5.31,4.79,.07),(3.38,.89,2.15),"titanium",far=True)
            b("battery","bar",(s*5.28,5.31,.25),(2.31,.27,.59),"hot",far=True)
            b("battery","pauldron",(s*7.31,-1.45,.27),(1.54,6.56,4.18),"ivory",(0,0,-s*9),far=True)
            for j in range(5):
                b("battery","radiator",(s*7.44,-4.07+j*1.11,.18),(1.41,.44,4.67),"copper")
                b("battery","power",(s*8.19,-4.07+j*1.11,.24),(.17,.31,2.41),lamp)
                b("battery","vent",(s*5.25,-3.12+j*1.01,3.2),(2.31,.48,.27),"rubber",(0,0,s*8))
            b("rail","cannon",(s*3.21,7.32,-1.94),(2.16,10.34,2.16),"titanium",far=True)
            b("rail","power",(s*2.01,7.48,-1.88),(.31,9.72,.67),lamp,far=True)
            b("rail","sleeve",(s*3.31,7.64,-.71),(2.32,5.72,.49),"ceramic",far=True)
            b("rail","brake",(s*3.21,11.95,-1.94),(2.56,1.26,2.56),"rubber",far=True)
            b("rail","aperture",(s*3.21,12.64,-1.94),(1.48,.25,1.44),"seam",far=True)
            b("rail","pulse",(s*3.21,12.79,-1.94),(.31,.16,1.16),"hot",far=True)
            for i in range(4):
                b("rail","coil",(s*4.37,6.08+i*1.31,-1.92),(.42,.54,2.24),"orange",(-14,0,0))
            b("fin","tail",(s*5.91,-5.58,3.25),(.67,3.5,2.24),"slate",(-36,0,0),far=True)
        else:
            b("wing","pivot",(s*5.23,.03,.17),(3.33,6.45,3.62),"slate",far=True)
            b("wing","cover",(s*5.26,.51,2.16),(3.41,6.11,.97),"ceramic",(-9,0,0),far=True)
            b("wing","spar",(s*8.82,-1.43,1.32),(6.42,3.43,1),"ceramic",(0,-s*9,-s*27),far=True)
            b("wing","edge",(s*9.51,-.43,1.15),(6.21,.51,.62),"titanium",(0,-s*9,-s*27))
            b("wing","tip",(s*12.47,-3.29,2.05),(2.72,2.11,.82),"orange",(0,-s*22,-s*27),far=True)
            b("wing","lamp",(s*13.53,-3.84,2.68),(.94,1.36,.62),lamp,(0,-s*22,-s*27))
            for j in range(3):
                b("wing","feather",(s*(7.73+j*1.28),-3.19-j*.6,.98+.16*j),
                  (1.18,3.58-.3*j,.59),"slate",(-16,0,s*12),far=j==0)
                b("wing","signal",(s*(7.73+j*1.28),-3.88-j*.6,1.61+.16*j),
                  (.44,1.28,.12),"glass",(-16,0,s*12))
            for j in range(3):
                b("wing","louvre",(s*5.19,-1.42+j*1.21,2.94-.19*j),(2.09,.48,.24),"rubber",(-9,0,0))
            for k in (-1,1):
                z=-.51+k*1.04
                b("rotor","tube",(s*5.14,5.52,z),(1.43,6.14,1.34),"titanium",far=True)
                b("rotor","brace",(s*5.14,6.62,z),(1.72,.62,1.63),"orange")
                kit.ring("rotor","y",(s*5.14,8.72,z),.71,.27,.95,"slate",8)
                b("rotor","muzzle",(s*5.14,8.83,z),(1.03,.64,.98),"seam",far=True)
                b("rotor","pulse",(s*5.14,9.19,z),(.64,.17,.58),"plasma",far=True)
    return kit.parts


def write(path,data):
    path.parent.mkdir(parents=True,exist_ok=True)
    path.write_text(json.dumps(data,ensure_ascii=False,separators=(",",":"))+"\n")


def source(name,parts,png,texture,width=1024,height=1024):
    spec=dict(meta=dict(name=name,schema_version=1),target="item",
              atlas=dict(width=width,height=height,regions=[]),parts=parts,face_details=[])
    write(ART/f"{name}.spec.json",spec)
    compiler.validate_schema(spec)
    errors=compiler.validate_geometry(spec)
    n=count()
    new_id=lambda:str(uuid5(NAMESPACE_URL,f"myriad:qinuo:{name}:{next(n)}"))
    previous=compiler._uuid
    try:
        compiler._uuid=new_id
        bb=compiler.build_bbmodel(spec,width,height,png,texture+".png",preserve_subgrid=True)
    finally:
        compiler._uuid=previous
    groups=defaultdict(list)
    for p,e in zip(parts,bb["elements"]): groups[p["group"]].append(e["uuid"])
    bb["outliner"]=[dict(name=k,uuid=new_id(),origin=[0,0,0],export=True,isOpen=False,children=v) for k,v in groups.items()]
    errors+=compiler.validate_bbmodel(bb,spec)
    if errors: raise ValueError(errors)
    write(ART/f"{name}.bbmodel",bb)
    return bb


def as_item(name,bb,texture,aircraft=False):
    aw,ah=bb["resolution"]["width"],bb["resolution"]["height"]
    elements=[]
    for e in bb["elements"]:
        lo,hi,origin,rot=e["from"],e["to"],e["origin"],e["rotation"]
        faces=e["faces"]
        if aircraft:
            # +Y forward -> -Z. Swap the UV plane along with the local basis.
            lo,hi=[lo[0],lo[2],-hi[1]],[hi[0],hi[2],-lo[1]]
            origin=[origin[0],origin[2],-origin[1]]
            rot=[rot[0],rot[2],-rot[1]]
            faces={a:faces[b] for a,b in zip(SIDES,("up","down","south","north","east","west"))}
        item=dict(name=e["name"], **{"from":[round(x+8,5) for x in lo],"to":[round(x+8,5) for x in hi]})
        if any(rot):
            item["rotation"]=dict(origin=[round(v+8,5) for v in origin],x=rot[0],y=rot[1],z=rot[2],rescale=False)
        item["faces"]={f:dict(texture="#0",uv=[round(v*16/(aw if idx%2==0 else ah),8) for idx,v in enumerate(data["uv"])],
                              **({"rotation":90 if f=="east" else 270} if aircraft and f in ("east","west") else {}))
                       for f,data in faces.items()}
        elements.append(item)
    runtime=dict(textures={"0":"myriad:item/"+texture,"particle":"myriad:item/"+texture},
                 elements=elements,ambientocclusion=False,gui_light="front")
    if name in FORMS:
        runtime["display"]={"gui":dict(rotation=[20,-68,0],translation=[-1,0,0],scale=[.52]*3),
                            "thirdperson_righthand":dict(rotation=[15,0,0],translation=[0,2.3,1.75],scale=[.86]*3),
                            "thirdperson_lefthand":dict(rotation=[15,0,0],translation=[0,2.3,1.75],scale=[.86]*3)}
        base=dict(type="minecraft:model",model="myriad:item/"+name)
        insert=dict(type="minecraft:model",model="myriad:item/orbit_mag")
        assembled=dict(type="minecraft:composite",models=[base,insert])
        write(ASSET/f"items/{name}.json",dict(model={
            "type":"minecraft:select", "property":"minecraft:display_context",
            "cases":[dict(when=["thirdperson_righthand","thirdperson_lefthand"],model=assembled)],
            "fallback":base}))
    elif name=="orbit_mag":
        # Same offset as the animated magazine, expressed in the third-person trigger frame.
        seat=dict(rotation=[8,0,0],translation=[0,.43,-.79],scale=[.86]*3)
        runtime["display"]=dict(thirdperson_righthand=seat,thirdperson_lefthand=seat)
    write(ASSET/f"models/item/{name}.json",runtime)


def build():
    PREVIEW.mkdir(exist_ok=True,parents=True)
    # Rifle muzzle points to screen left. Drone camera faces the chin-mounted sensors.
    VIEWS["port"]=((.42,0,.907),(-.274,.953,.127),(.864,.302,-.4))
    VIEWS["flight"]=((.9,-.436,0),(-.179,-.37,.912),(.398,.821,.411))
    rifle_names=(*FORMS,"orbit_mag")
    rifle_groups=[rifle(i) if i<4 else magazine() for i in range(len(rifle_names))]
    png,rw,rh=atlas(rifle_groups,14)
    (ASSET/"textures/item/orbit_rifle.png").write_bytes(png)
    for stale in (*FORMS[1:],"orbit_mag"):
        stale_png=ASSET/f"textures/item/{stale}.png"
        if stale_png.exists(): stale_png.unlink()
    for name,parts in zip(rifle_names,rifle_groups):
        model=source(name,parts,png,"orbit_rifle",rw,rh)
        as_item(name,model,"orbit_rifle")
        render(model,PREVIEW/f"{name}.png",view="port",size=(900,390),ambient=1.09)
        print(name,len(parts),f"{rw}x{rh}")
    drones=[drone(False),drone(True)]
    png,dw,dh=atlas(drones,8,reserve=True)
    (ASSET/"textures/item/orbit_drones.png").write_bytes(png)
    meshes={}
    for name,parts in zip(("falcon","chongming"),drones):
        model=source(name,parts,png,"orbit_drones",dw,dh)
        as_item("orbit_"+name,model,"orbit_drones",True)
        render(model,PREVIEW/f"{name}.png",view="flight",size=(720,540),ambient=1.13)
        meshes[name]=ART/f"{name}.bbmodel"
        far=[e for e,p in zip(model["elements"],parts) if p["far"]]
        reduced=PREVIEW/f"{name}_far.bbmodel"
        write(reduced,dict(model,elements=far,outliner=[e["uuid"] for e in far]))
        meshes[name+"_far"]=reduced
        print(name,len(parts),"far",len(far),f"{dw}x{dh}")
    path=ASSET/"vfx/qinuo_mesh.json"
    result=compile_models(meshes,path,source_length=16)
    props=compile_models({k:ART/f"{k}.bbmodel" for k in ("core","slug")},PREVIEW/"props.json",source_length=16)
    for k,m in props["meshes"].items():
        for f in m["faces"]:
            f[12:16]=[f[12]*128/dw,f[13]*64/dh,f[14]*128/dw,f[15]*64/dh]
        result["meshes"][k]=m
    write(path,result)
