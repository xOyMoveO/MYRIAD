"""Build CF-1 cuboids, texture atlases, editable bone clips and runtime item parts."""
import itertools
import json
from pathlib import Path
import sys
import uuid

ROOT = Path(__file__).resolve().parents[3]
sys.path[:0] = [str(ROOT / ".agents/skills/minecraft-ai-generate-bbmodel/scripts"), str(ROOT / "tools/arena-check")]
import generate_bbmodel as generator
import export_cherry_rift_animations as export
import render_bbmodel as preview
from atlas_pack import pack_smallest_pot

SRC = ROOT/"art_source/cloudforge"
ASSETS = export.ASSETS
COLORS = dict(ink="132939", slate="244651", teal="277678", patina="50b9ac", ivory="e4ede5",
              shadow="9fbfc2", brass="d79a50", gold="ffe59c", bronze="935839", coal="392c36",
              iron="60434a", red="b24b30", flame="ff882a", hot="fff0ac", light="a9fffc",
              pearl="fff8de", sand="e1b895", coral="c76b4b", blue="499eba")


def chased_metal(spec, width, height):
    """Paint a fresh atlas in each face's local coordinates. Keep light direction and edge wear consistent."""
    from PIL import Image, ImageDraw
    import io
    atlas=Image.new("RGBA",(width,height))
    draw=ImageDraw.Draw(atlas)
    painted=set()
    for i,part in enumerate(spec["parts"]):
        tint=part["material"]
        color=bytes.fromhex(COLORS[tint])
        for side,face in part["faces"].items():
            uv_key=tuple(face["uv"])
            if uv_key in painted:
                continue
            painted.add(uv_key)
            x,y,r,b=face["uv"]
            w,h=r-x,b-y
            def shade(k):
                return tuple(min(255,int(v*k)) for v in color)+(255,)
            def frame(n,light,shadow):
                p,q=x+n,y+n
                a,c=r-n-1,b-n-1
                draw.line([(p,c),(p,q),(a,q)],fill=shade(light))
                draw.line([(a,q+1),(a,c),(p+1,c)],fill=shade(shadow))
            draw.rectangle([x-1,y-1,r,b],fill=shade(.73))
            for u in range(w):
                for v in range(h):
                    k=1.03-.13*v/h
                    if tint in ("hot","light","flame"):
                        k+=.15-.3*abs(u-w/2)/w
                    draw.point((x+u,y+v),shade(k))
            short=min(w,h)
            if short>=4:
                frame(0,1.1,.64)
            if short>=8:
                frame(0,.66,.48)
                frame(1,1.24,.83)
            if short>=12:
                frame(3,.78,1.12)
                frame(4,.88,.71)
                for u in (x+2,r-3):
                    for v in (y+2,b-3):
                        draw.point((u,v+1),shade(.43))
                        draw.point((u,v),shade(1.36))
            name=part["id"].lower()
            if "plume" in name and h>=8 and w>=5:
                for v in range(2,h-1):
                    u=min(w-2,1+v*w//h)
                    draw.point((x+u,y+v),shade(.66))
                    draw.point((x+u+1,y+v),shade(1.23))
            if any(s in name for s in ("vent","stack","joint","piston","kiln","mantle","pipe","leg","hinge")) and short>=8:
                for v in range(y+3,b-3,4):
                    draw.line((x+3,v,r-4,v),fill=shade(.53))
                    draw.line((x+3,v+1,r-4,v+1),fill=shade(1.28))
            if min(w,h)>=16 and tint not in ("coal","flame","hot","light"):
                # Inset lozenge with a central enamel pin.
                cx,cy=x+w//2,y+h//2
                d=short//2-5
                for k in range(d,0,-1):
                    draw.polygon([(cx-k,cy),(cx,cy-k),(cx+k,cy),(cx,cy+k)],
                                 fill=shade(.58 if k==d else 1.25 if k==d-1 else .93))
                draw.rectangle((cx-1,cy-1,cx,cy),fill=shade(.52))
                draw.point((cx,cy),shade(1.45))
    buf=io.BytesIO()
    atlas.save(buf,format="PNG")
    return buf.getvalue()


def _face_pattern_key(part, style):
    tint = part["material"]
    if style == "enamel":
        return tint
    name = part["id"].lower()
    return (
        tint,
        "plume" in name,
        any(s in name for s in ("vent","stack","joint","piston","kiln","mantle","pipe","leg","hinge")),
    )


def unwrap(parts, style="chased_metal"):
    """Deduplicate bit-identical material faces and pack into the smallest POT atlas."""
    face_keys = {}
    unique = {}
    for idx, p in enumerate(parts):
        p["uv_mode"] = "per_face"
        w, h, d = [max(2, round(n * 2)) for n in p["size"]]
        pat = _face_pattern_key(p, style)
        for side in ("north","south","east","west","up","down"):
            a, b = (w, h) if side in ("north","south") else (d, h) if side in ("east","west") else (w, d)
            key = (pat, a, b)
            face_keys[idx, side] = key
            unique[key] = (a, b)
    width, height, placed = pack_smallest_pot([(k, a + 2, b + 2) for k, (a, b) in unique.items()])
    for idx, p in enumerate(parts):
        p["faces"] = {}
        for side in ("north","south","east","west","up","down"):
            key = face_keys[idx, side]
            a, b = unique[key]
            px, py, _, _ = placed[key]
            p["faces"][side] = {"uv": [px + 1, py + 1, px + 1 + a, py + 1 + b]}
    return width, height


class Sculpt:
    def __init__(self, name, center, scale, duration=19, hit=11):
        self.name = "cloudforge_"+name
        self.center, self.scale = center, scale
        self.duration, self.hit = duration, hit
        self.parts, self.tracks = [], {}
        self.pivots = {}

    def box(self, name, center, size, color, parent=None, pivot=None, tilt=0):
        pos = [c-s/2 for c,s in zip(center,size)]
        # Stand applied trim slightly proud of a coincident surface (one sixteenth of a pixel).
        # Only change faces sharing actual area, never widen every joint or change pivots.
        size=list(size)
        if not tilt:
            for other in self.parts:
                if "rot" in other:
                    continue
                lo=other["pos"]
                hi=[a+b for a,b in zip(lo,other["size"])]
                for axis in range(3):
                    if any(pos[k]>=hi[k] or pos[k]+size[k]<=lo[k] for k in range(3) if k!=axis):
                        continue
                    if pos[axis]==lo[axis]:
                        pos[axis]-=.0625
                        size[axis]+=.0625
                    if pos[axis]+size[axis]==hi[axis]:
                        size[axis]+=.0625
        part = dict(id=name, pos=pos, size=size, material=color, pivot=pivot or center)
        if parent:
            part["parent"] = parent
        if tilt:
            part["rot"] = [0,0,tilt]
        self.parts.append(part)
        self.pivots[name] = part["pivot"]
        return name

    def pose(self, bone, channel, *values, move=False):
        ticks = [0,6,12,18,24] if move else [0,self.hit-2,self.hit,self.hit+3,self.duration]
        if channel == "scale":
            values = [(k,k,k) for k in values]
        keys = [dict(channel=channel, time=t/20, interpolation="linear",
                     data_points=[dict(zip("xyz",map(str,v)))]) for t,v in zip(ticks,values,strict=True)]
        track=self.tracks.setdefault("move" if move else "attack",{}).setdefault(bone,[])
        for key in keys:
            previous=next((k for k in track if k["time"]==key["time"] and k["channel"]==channel),None)
            if previous:
                for axis in "xyz":
                    a=previous["data_points"][0]
                    a[axis]=str(float(a[axis])+float(key["data_points"][0][axis]))
            else:
                track.append(key)

    def beat(self, bone, axis, amount, channel="rotation"):
        def v(k):
            return [k if i==axis else 0 for i in range(3)]
        self.pose(bone,channel,v(0),v(amount),v(0),v(-amount),v(0),move=True)

    def strike(self, bone, axis, windup, hit, channel="rotation"):
        def v(k):
            return [k if i==axis else 0 for i in range(3)]
        self.pose(bone,channel,v(0),v(windup),v(hit),v(hit*.45),v(0))

    def write(self, *, source=SRC, painter=chased_metal, style="chased_metal"):
        import copy
        idle = copy.deepcopy(self.tracks["move"])
        for bone,keys in idle.items():
            for key in keys:
                key["time"] *= 2
                for axis in "xyz":
                    value=key["data_points"][0]
                    value[axis]=str(float(value[axis])*(0 if "leg" in bone.lower() or "back" in bone or "front" in bone else .48))
        self.tracks["idle"]=idle
        aw, ah = unwrap(self.parts, style)
        spec = dict(meta=dict(name=self.name),target="entity",parts=self.parts,
                    atlas=dict(width=aw,height=ah,regions=[],style=style),
                    face_details=[dict(id="detail_"+p["id"],kind="geometry",part=p["id"]) for p in self.parts],
                    animation=dict(tracks=self.tracks,hit=self.hit,duration=self.duration))
        src = source/(self.name+".spec.json")
        src.write_text(export.write_json(spec))
        spec = generator.load_json(src)
        counter = itertools.count()
        def uid():
            return str(uuid.uuid5(uuid.NAMESPACE_URL, self.name+str(next(counter))))
        generator._uuid = uid
        generator.render_atlas = painter
        model, png, notes = generator.generate(spec,preserve_subgrid=True)
        groups = {}
        def bones(nodes):
            for node in nodes:
                if isinstance(node,dict):
                    name=node["name"].removesuffix("_grp")
                    node["origin"]=self.pivots[name]
                    groups[name]=node["uuid"]
                    bones(node["children"])
        bones(model["outliner"])
        model["animations"]=[]
        for name, tracks in spec["animation"]["tracks"].items():
            animators={}
            for bone,keys in tracks.items():
                animators[groups[bone]]=dict(name=bone+"_grp",type="bone",keyframes=[dict(k,uuid=uid()) for k in keys])
            if name=="attack":
                animators["effects"]=dict(name="Effects",type="effect",keyframes=[
                    dict(uuid=uid(),channel="timeline",time=self.hit/20,data_points=[dict(script="hit")])])
            model["animations"].append(dict(uuid=uid(),name=name,loop="loop" if name!="attack" else "once",
                length=(48 if name=="idle" else 24 if name=="move" else self.duration)/20,snapping=20,animators=animators))
        bb = source/(self.name+".bbmodel")
        bb.write_text(export.write_json(model))
        (ASSETS/f"textures/item/cherry_rift/{self.name}.png").write_bytes(png)
        def convert(point):
            return [round(8+axis*(n-c)/self.scale,7) for n,c,axis in zip(point,(0,self.center,0),export.ITEM_AXES)]
        cubes=[]
        for e in model["elements"]:
            low,high=convert(e["from"]),convert(e["to"])
            faces={}
            for f,face in e["faces"].items():
                target=dict(north="south",south="north",east="west",west="east").get(f,f)
                faces[target]={"texture":"#skin","uv":[16*x/model["resolution"]["width" if i%2==0 else "height"]
                                                      for i,x in enumerate(face["uv"])]}
            cube={"from":list(map(min,low,high)), "to":list(map(max,low,high)),"faces":faces}
            if e["rotation"][2]:
                cube["rotation"]=dict(angle=-e["rotation"][2],axis="z",origin=convert(e["origin"]))
            cubes.append(cube)
        model_path=f"item/cherry_rift/{self.name}"
        export.separate_boxes(cubes)
        item=dict(textures=dict(skin="myriad:"+model_path,particle="#skin"),elements=cubes)
        (ASSETS/f"models/{model_path}.json").write_text(export.write_json(item))
        (ASSETS/f"items/cherry_rift/{self.name}.json").write_text(export.write_json(
            dict(model=dict(type="minecraft:model",model="myriad:"+model_path))))
        files, timing=export.compile_model(self.name, source)
        for path,data in files.items():
            path.parent.mkdir(exist_ok=True,parents=True)
            path.write_text(export.write_json(data))
        print(self.name, len(cubes), "cubes", timing,notes)
        for view in ("isometric","front","side"):
            preview.render(bb,ROOT/f"build/cloudforge/{self.name}-{view}.png",view=view,size=(480,480))


def crane():
    m=Sculpt("spring",16,3)
    b=m.box
    body=b("mantle",(0,15,1),(14,9,16),"teal",pivot=(0,13,0))
    b("chest",(0,16,-5),(12,10,7),"ivory",body)
    b("belly",(0,11,0),(10,4,11),"brass",body)
    b("keel",(0,16,-9),(5,7,2),"gold",body)
    b("heart",(0,16,-10.5),(3,4,1),"light",body)
    neck=b("neck",(0,23,-5),(5,10,6),"ivory",body,(0,18,-5))
    b("collar",(0,21,-5),(6,2,7),"brass",neck)
    b("head",(0,28,-8),(8,6,10),"pearl",neck)
    b("mask",(0,28,-12),(9,3,4),"slate",neck)
    b("crest",(0,31,-5),(4,2,10),"teal",neck)
    beak=b("bill",(0,27,-16),(5,3,5),"brass",neck,(0,27,-12))
    b("point",(0,27,-20),(3,2,4),"gold",beak)
    for s,side in [(-1,"L"),(1,"R")]:
        leg=b("leg"+side,(s*4,6,2),(3,10,3),"slate",None,(s*4,11,2))
        b("ankle"+side,(s*4,3,2),(4,2,4),"brass",leg)
        b("foot"+side,(s*4,1,0),(5,2,9),"teal",leg)
        b("eye"+side,(s*4.6,28,-12),(1,1.5,2),"light",neck)
        wing=b("wing"+side,(s*8,19,2),(4,10,15),"brass",body,(s*6,19,-3))
        b("shoulder"+side,(s*10,20,-2),(3,7,7),"teal",wing)
        b("pearl"+side,(s*12,20,-2),(2,4,4),"light",wing)
        for k in range(5):
            x,y,z=s*(10+k*2.5),16+k*1.8,3+k*2
            b(side+"plume"+str(k),(x,y,z),(3,5,14-k),"ivory" if k%2==0 else "shadow",wing,tilt=-s*22.5)
            b(side+"edge"+str(k),(x,y-.5,z+(15-k)/2),(3,4,1),"brass",wing,tilt=-s*22.5)
        # Articulated covert feathers and a tail fan trail the primary vanes.
        fan=b(side+"fan",(s*5,17,12),(5,4,9),"teal",body,(s*4,17,8))
        b(side+"fanTip",(s*5,17,17),(4,3,3),"gold",fan)
        for k in range(4):
            b(side+"covert"+str(k),(s*(11+k*2),18+k*1.7,1+k*2),(2.5,3,8),"pearl",wing,tilt=-s*22.5)
            b(side+"tip"+str(k),(s*(11+k*2),18+k*1.7,5.5+k*2),(2,2.5,1),"teal",wing,tilt=-s*22.5)
        b(side+"cheek",(s*4,27,-8),(1.5,2,5),"teal",neck,tilt=s*22.5)
        b(side+"crown",(s*3,30,-3),(2,2,10),"brass",neck,tilt=s*22.5)
        b(side+"iris",(s*3,28,-14),(1.5,1.5,1),"light",neck)
        b(side+"knee",(s*4,7,2),(4,3,4),"teal",leg)
        b(side+"joint",(s*6,7,2),(1.5,2,2),"gold",leg)
        for n in (-1,1):
            b(side+"toe"+str(n+1),(s*4+n*1.5,1,-5),(1.5,1.5,3),"brass",leg)
        b(side+"brow",(s*3,29,-12),(5,1,5),"brass",neck,tilt=-s*22.5)
        # Split primary flight feathers, enamel flight lines and suspended counterweights.
        for n in range(4):
            tag=side+"blade"+str(n)
            plume=b(tag,(s*(11.5+3*n),19+2*n,7+1.5*n),(2,3,14-2*n),
                    "pearl" if n!=2 else "shadow",wing,(s*(10+3*n),19+2*n,2+n),tilt=-s*22.5)
            b(tag+"rim",(s*(11.5+3*n),19+2*n,14+.5*n),(2,3,1),"gold",plume,tilt=-s*22.5)
            b(tag+"quill",(s*(11.5+3*n),20.45+2*n,9+.8*n),(1,1,6),"teal",plume)
            m.beat(plume,0,4+n)
            m.strike(plume,0,14+n*2,-18-n*3)
        b(side+"hinge",(s*12.9,20,-2),(1,6,6),"brass",wing,tilt=s*45)
        b(side+"hingeCore",(s*13.55,20,-2),(1,3,3),"light",wing)
        b(side+"chevron",(s*4,17,-9),(2,8,1),"teal",body,tilt=-s*22.5)
        b(side+"chime",(s*6,11,-6),(1,5,1),"gold",body)
        b(side+"drop",(s*6,8,-6),(2,2,2),"patina",body,tilt=45)
        b(side+"cowl",(s*5,29,-9),(1,3,6),"shadow",neck)
        b(side+"irisRim",(s*3,27.5,-14.3),(2.5,2,1),"ink",neck)
        b(side+"glint",(s*3,27.75,-15),(1.5,1,1),"light",neck)
        m.beat(fan,0,10*s)
        m.strike(fan,0,-15,28)
        m.beat(leg,0,22*s)
        m.beat(wing,2,6*s)
        m.strike(wing,1,40*s,-52*s)
        m.strike(wing,2,-17*s,28*s)
    m.beat(body,1,.55,"position")
    m.beat(neck,0,4)
    m.strike(neck,0,24,-54)
    m.strike(beak,0,-15,36)
    m.strike(body,2,2,-4,"position")
    m.write()


def furnace():
    m=Sculpt("forge",16,3)
    b=m.box
    body=b("kiln",(0,16,0),(20,16,16),"coal",pivot=(0,12,0))
    b("base",(0,9,0),(22,4,18),"bronze",body)
    b("cornice",(0,23,0),(22,3,18),"brass",body)
    b("crown",(0,25,0),(16,3,13),"iron",body)
    heart=b("core",(0,16,-9),(14,10,3),"flame",body)
    b("fire",(0,16,-11),(8,6,2),"hot",heart)
    for x in (-6,-3,0,3,6):
        b("grate"+str(x+6),(x,16,-12),(1,10,1),"bronze",body)
    for s,side in [(-1,"L"),(1,"R")]:
        b("stack"+side,(s*6,27,3),(5,8,6),"iron",body)
        b("lip"+side,(s*6,30,3),(6,2,7),"brass",body)
        b("vent"+side,(s*6,31.25,3),(3,.5,4),"flame",body)
        fin=b("fin"+side,(s*12,18,0),(5,12,10),"red",body,(s*10,17,0))
        for i in range(3):
            b(side+"plate"+str(i),(s*(15+2*i),17+4*i,i*2),(4,8,10-2*i),"bronze" if i!=1 else "brass",fin,tilt=-s*22.5)
        b("rivet"+side,(s*12,18,-6),(4,5,3),"gold",fin)
        for k in (-1,1):
            tag=side+("front" if k<0 else "back")
            leg=b(tag,(s*10,7,k*7),(6,10,6),"iron",None,(s*10,11,k*7))
            b(tag+"pad",(s*12,2,k*8),(9,4,10),"coal",leg)
            b(tag+"rim",(s*12,4,k*8),(10,1,11),"brass",leg)
            b(tag+"gear",(s*13,8,k*7),(3,5,5),"bronze",leg)
            b(tag+"pin",(s*15,8,k*7),(1,2,2),"gold",leg)
            b(tag+"piston",(s*8,8,k*10),(2,6,2),"brass",leg)
            b(tag+"sleeve",(s*8,9,k*10),(3,4,3),"bronze",leg)
            b(tag+"axle",(s*14,8,k*7),(2,4,4),"iron",leg,tilt=45)
            pad=b(tag+"toe",(s*12,2,k*13),(7,3,3),"bronze",leg,(s*12,3,k*10))
            b(tag+"clasp",(s*12,3.5,k*13),(3,1,3),"gold",pad)
            for n in (-1,1):
                b(tag+"tread"+str(n+1),(s*12+n*3,1,k*13),(2,2,4),"coal",pad)
            m.beat(pad,0,-s*k*18)
            m.strike(pad,0,-16,14)
            m.beat(leg,0,s*k*25)
            m.strike(leg,2,-s*12,s*14)
        b(side+"lid",(s*5,21,-10),(9,2,4),"iron",body,tilt=s*22.5)
        b(side+"lens",(s*5,20,-12),(4,1,2),"hot",body,tilt=s*22.5)
        b(side+"pipe",(s*8,18,8),(3,12,3),"brass",body)
        b(side+"socket",(s*8,15.5,8.25),(4,6,4),"iron",body)
        b(side+"flange",(s*6,25,3),(7,2,8),"bronze",body)
        b(side+"stackRing",(s*6,27,3),(5.5,1,6.5),"brass",body)
        for k in range(3):
            b(side+"glow"+str(k),(s*(15+2*k),17+4*k,k*3-5),(2,4,1),"flame",fin,tilt=-s*22.5)
        # Forge doors, bellows and a segmented copper return pipe.
        for n in range(3):
            b(side+"tile"+str(n),(s*(4+n*2.5),8.25,-10.5),(2,2,2),"brass",body)
            b(side+"flue"+str(n),(s*10,16+2*n,5),(3,1,4),"bronze",body)
        b(side+"wheel",(s*14.5,16,0),(2,9,9),"coal",fin,tilt=s*22.5)
        b(side+"wheelRim",(s*15.5,16,0),(1,7,7),"brass",fin)
        b(side+"wheelHub",(s*16.3,16,0),(1,4,4),"iron",fin)
        b(side+"redHot",(s*17,16,0),(1,2,2),"hot",fin)
        b(side+"pipeJoint",(s*7,22,10),(5,4,5),"brass",body)
        b(side+"return",(s*4,21,11),(5,2,2),"bronze",body)
        b(side+"upperJaw",(s*4,24,-8),(7,3,5),"bronze",body)
        b(side+"jawBolt",(s*6,24,-11),(2,2,1),"gold",body,tilt=45)
        m.beat(fin,2,s*6)
        m.strike(fin,1,s*28,-s*62)
        m.strike(fin,2,s*18,-s*37)
    b("backplate",(0,16,10),(10,11,3),"iron",body)
    b("backRim",(0,16,12),(7,7,2),"brass",body,tilt=45)
    b("backCoal",(0,16,13),(5,5,1),"coal",body,tilt=45)
    b("backWindow",(0,16,14),(3,3,1),"flame",body,tilt=45)
    m.beat(body,1,.65,"position")
    m.beat(heart,2,.3,"position")
    m.pose(heart,"scale",1,.74,1.3,1.1,1)
    m.strike(body,0,14,-22)
    m.strike(body,1,2,-2,"position")
    m.write()


def crab():
    m=Sculpt("young_crab",16,3)
    b=m.box
    body=b("shell",(0,14,1),(22,10,17),"sand",pivot=(0,12,0))
    b("top",(0,20,2),(16,4,13),"pearl",body)
    b("crest",(0,22,3),(9,2,8),"ivory",body)
    b("under",(0,10,1),(20,5,14),"coral",body)
    b("mouth",(0,13,-8),(8,3,3),"coal",body)
    for s,side in [(-1,"L"),(1,"R")]:
        eye=b(side+"stalk",(s*5,21,-6),(3,7,3),"bronze",body,(s*5,18,-6))
        b(side+"eye",(s*5,25,-7),(5,5,5),"ink",eye)
        b(side+"shine",(s*5,26,-10),(2,2,1),"light",eye)
        b(side+"fang",(s*3,14,-10),(2,4,1),"pearl",body)
        m.beat(eye,2,s*8)
        for k in range(3):
            tag=side+"leg"+str(k)
            z=k*6-3
            leg=b(tag,(s*13,10,z),(8,4,4),"coral",body,(s*10,10,z),22.5*s)
            b(tag+"toe",(s*17,6,z),(3,12,3),"sand",leg,tilt=s*22.5)
            b(tag+"knee",(s*15,11,z),(5,4,5),"ivory",leg)
            m.beat(leg,0,s*(-1)**k*19)
        arm=b(side+"arm",(s*12,13,-9),(6,6,10),"coral",body,(s*9,13,-4))
        b(side+"claw",(s*15,14,-14),(9,10,8),"sand",arm)
        b(side+"lower",(s*12,11,-19),(8,4,5),"ivory",arm)
        jaw=b(side+"jaw",(s*14,18,-18),(7,4,5),"pearl",arm,(s*14,17,-15))
        b(side+"tip",(s*11,17,-21),(4,4,4),"coral",jaw)
        b(side+"brow",(s*5,27,-7),(6,2,6),"sand",eye,tilt=-s*22.5)
        b(side+"iris",(s*5,25,-9.5),(3,3,1),"blue",eye)
        b(side+"cheek",(s*8,14,-8),(4,4,3),"coral",body)
        b(side+"joint",(s*18,14,-13),(4,6,6),"bronze",arm)
        b(side+"hub",(s*20,14,-13),(1,4,4),"gold",arm,tilt=s*45)
        b(side+"wrist",(s*13,13,-9),(7,7,3),"bronze",arm)
        b(side+"cap",(s*15,19,-14),(8,2,7),"pearl",arm)
        for k in range(3):
            b(side+"scute"+str(k),(s*(8+k),19-k,5*k-4),(5,4,5),"ivory",body,tilt=-s*22.5)
            b(side+"plate"+str(k),(s*14,13,k*6-3),(5,2,5),"bronze",side+"leg"+str(k))
            b(side+"pad"+str(k),(s*17,1.5,k*6-3),(4,3,4),"coral",side+"leg"+str(k))
            b(side+"tooth"+str(k),(s*(10+2*k),13.5,-19),(1.5,2,3),"pearl",arm)
        for k in range(3):
            tag=side+"leg"+str(k)
            b(tag+"ring",(s*17,10,6*k-3),(3,4,5),"bronze",tag,tilt=22.5*s)
            b(tag+"pivot",(s*19,10,6*k-3),(1,2,3),"pearl",tag)
            b(tag+"shin",(s*18,6,6*k-3),(2,6,4),"ivory",tag,tilt=22.5*s)
            b(tag+"hoof",(s*19,1,6*k-3),(3,2,3),"bronze",tag)
            m.strike(tag,2,s*9,-s*12)
        b(side+"hinge",(s*16,17,-10),(5,5,4),"coral",arm)
        b(side+"socket",(s*17,15,-10),(4,4,4),"sand",arm,tilt=45)
        b(side+"tipTooth",(s*10,17,-20),(2,4,3),"pearl",jaw,tilt=-s*22.5)
        b(side+"feel",(s*4,16,-10),(1,5,1),"bronze",body,tilt=-s*45)
        b(side+"spark",(s*5,26,-10.25),(1,1,.5),"pearl",eye)
        m.beat(arm,0,s*7)
        m.strike(arm,1,-s*36,s*40)
        m.strike(jaw,0,28,-36)
    m.beat(body,1,.45,"position")
    m.strike(body,2,2,-4,"position")
    m.write()


def supply():
    m=Sculpt("supply",6,1.25,16,8)
    b=m.box
    base=b("casket",(0,4,0),(14,7,10),"slate")
    b("skirt",(0,1,0),(16,2,12),"bronze",base)
    b("trim",(0,7,0),(16,1,12),"gold",base)
    b("stash",(0,7.5,0),(12,1,9),"light",base)
    lid=b("lid",(0,9,0),(16,3,12),"teal",base,(0,8,6))
    b("ridge",(0,11,0),(12,2,9),"patina",lid)
    latch=b("lock",(0,7,-6),(4,5,2),"brass",lid,(0,9,-6))
    b("gem",(0,7,-7.5),(2,2,1),"light",latch,tilt=45)
    for s,side in [(-1,"L"),(1,"R")]:
        b(side+"band",(s*5,9.5,0),(2,5,13),"brass",lid)
        for k in (-1,1):
            b(side+("front" if k<0 else "back"),(s*7,4,k*5),(2,5,2),"brass",base)
        b(side+"loop",(s*3,5,-6),(1,4,1),"gold",base,tilt=-s*22.5)
        b(side+"hook",(s*1.5,3.5,-6),(2,1,1),"gold",base)
        for k in (-1,1):
            b(side+"corner"+str(k+1),(s*7,2.5,k*5),(2.5,2,2.5),"gold",base)
            b(side+"pin"+str(k+1),(s*5,9,k*6.5),(1,1,1),"gold",lid)
        b(side+"hinge",(s*4,7,6),(3,2,2),"bronze",lid)
    m.beat(base,1,.5,"position")
    m.strike(latch,0,48,96)
    m.pose(lid,"rotation",(0,0,0),(0,0,0),(50,0,0),(72,0,0),(0,0,0))
    m.write()


def lantern():
    m=Sculpt("lamp",9,1.25,12,4)
    b=m.box
    lamp=b("lantern",(0,9,0),(7,7,7),"light")
    crown=b("crown",(0,13,0),(10,2,10),"teal",lamp)
    b("roof",(0,15,0),(6,2,6),"brass",crown)
    b("spark",(0,17,0),(3,2,3),"gold",crown)
    b("base",(0,5,0),(9,2,9),"brass",lamp)
    jewel=b("jewel",(0,2,0),(3,3,3),"patina",lamp,(0,5,0),45)
    b("drop",(0,3.5,0),(2,2,2),"gold",jewel)
    for s,side in [(-1,"L"),(1,"R")]:
        for k in (-1,1):
            b(side+("front" if k<0 else "back"),(s*4,9,k*4),(1,7,1),"bronze",lamp)
        b(side+"rim",(s*6.5,9,0),(1,1,11),"gold",lamp)
        b(side+"rail",(0,9,s*6),(12,1,1),"gold",lamp)
        for k in (-1,1):
            b(side+"eave"+str(k+1),(s*5,14,k*5),(2,2,2),"gold",crown,tilt=s*22.5)
            b(side+"fillet"+str(k+1),(s*4,6,k*4),(2,2,2),"teal",lamp)
        b(side+"lens",(s*3.5,10,0),(1,3,3),"pearl",lamp)
    m.beat(jewel,2,13)
    m.beat(lamp,1,.6,"position")
    m.pose(crown,"rotation",(0,0,0),(0,5,0),(0,45,0),(0,86,0),(0,0,0))
    m.pose(lamp,"scale",1,.86,1.2,1.07,1)
    m.write()


def seal():
    from math import cos, sin, radians
    m=Sculpt("seal",24,5.5,12,4)
    b=m.box
    axle=b("socket",(0,24,0),(14,14,2),"slate",tilt=45)
    b("rim",(0,24,-2),(11,11,2),"brass",axle,tilt=45)
    b("eye",(0,24,-3.5),(8,8,1),"teal",axle,tilt=45)
    b("flame",(0,24,-4.5),(5,5,1),"light",axle,tilt=45)
    for i in range(16):
        if i%4==0:
            continue
        angle=radians(i*22.5)
        x,y=round(16*cos(angle),2),round(24+16*sin(angle),2)
        tilt=(i%4)*22.5
        if tilt>45:
            tilt-=90
        size=(4,7,2) if abs(cos(angle))>abs(sin(angle)) else (7,4,2)
        if i%4==2:
            size=(4,7,2) if i%8==2 else (7,4,2)
        b("arch"+str(i),(x,y,0),size,"brass" if i%2 else "gold",axle,tilt=tilt)
        b("inlay"+str(i),(x,y,-1.5),(2,2,1),"patina",axle,tilt=45)
    for s,side in [(-1,"L"),(1,"R")]:
        bar=b(side+"bar",(s*26,24,0),(19,6,2),"bronze")
        b(side+"pin",(s*17,24,-1),(7,7,2),"teal",bar,tilt=45)
        b(side+"key",(s*17,24,-3),(4,4,2),"gold",bar,tilt=45)
        b(side+"notch",(s*30,24,-2),(8,2,1),"gold",bar)
        m.strike(bar,0,-s*3,s*4,"position")
    m.beat(axle,2,2)
    m.strike(axle,2,-15,45)
    m.write()


def sluice():
    m=Sculpt("gate",24,5.5,12,4)
    b=m.box
    # Shallow, articulated copperwork on the two shoulders. No obstruction across the aperture.
    for s,side in [(-1,"L"),(1,"R")]:
        runner=b(side+"slide",(s*39,24,0),(4,46,2),"bronze")
        for k in range(3):
            b(side+"plate"+str(k),(s*38,8+16*k,-1),(5,10,2),"brass",runner)
            b(side+"bolt"+str(k),(s*38,8+16*k,-2.5),(3,3,1),"light",runner,tilt=45)
        fin=b(side+"latch",(s*39,24,-2),(6,10,2),"teal",runner,(s*39,24,0))
        b(side+"light",(s*39,24,-4),(5,5,2),"gold",fin,tilt=45)
        m.pose(runner,"position",(0,0,0),(0,-3,0),(0,-17,0),(0,-45,0),(0,0,0))
        m.beat(fin,2,s*9)
    m.write()


if __name__ == "__main__":
    SRC.mkdir(exist_ok=True)
    (ROOT/"build/cloudforge").mkdir(parents=True,exist_ok=True)
    for build in (crane,furnace,crab,supply,lantern,sluice,seal):
        build()
