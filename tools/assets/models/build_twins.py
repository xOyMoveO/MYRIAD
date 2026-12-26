"""Build both opera costumes, masks, and weapons from editable cuboids. Front is +Z."""
import json
import math
from build_qinuo import compile_models, ROOT, ASSET, generate, render, write, box, PARTS

ART = ROOT / "art_source/huzuo-huwei"
COLORS = ["17141d","113039","23616c","75e6db","c33b27","79202a","da9f52","f8e6c8",
          "60758a","c2deeb","f6ffff","322338","54212a","ffe69a","98703b","121e31"]
REGIONS = [dict(id=f"m{i}", rect=[32*(i%4),32*(i//4),32,32], fill="#"+c,
                palette=["#"+c,"#"+COLORS[[11,15,1,2,5,12,13,13,9,10,9,0,5,6,6,1][i]]],noise=.032)
           for i,c in enumerate(COLORS)]


# Brocade swatches. Dedicated edge stitching and cloud curls survive mipmapping.
def ornament(material, base, thread, shade):
    x, y = 32*(material%4), 32*(material//4)
    def fill(u,v,w,h,color):
        REGIONS.append(dict(id=f"silk{len(REGIONS)}",rect=[x+u,y+v,w,h],fill="#"+color))
    fill(0,0,32,32,base)
    for k in (1,29):
        fill(k,0,2,32,shade)
        fill(0,k,32,2,shade)
    for k in (3,28):
        fill(3,k,26,1,thread)
    for i in range(5,27,4):
        fill(i,5,2,1,shade)
        fill(i,26,2,1,shade)
    for flip in (False, True):
        for i in range(46):
            angle=i*.18
            radius=1.1+i*.108
            u=round(11+radius*math.cos(angle))
            v=round(13+radius*math.sin(angle))
            fill(31-u if flip else u,31-v if flip else v,1,1,thread)
        for i in range(13):
            fill(19-i if flip else 12+i,21-i//3 if flip else 10+i//3,1,1,shade)


ornament(16,"99291e","ffd287","df6642")
ornament(17,"11404c","aab9ad","217880")
ornament(18,"eed3ae","ad794e","fff1cf")
ornament(19,"343b4a","d4dddc","727e8c")


def export(name):
    spec=dict(meta=dict(name=name,schema_version=1,description="Opera twins / local pivot / +Z forward"),
              target="item",atlas=dict(width=128,height=256,regions=REGIONS),parts=PARTS,face_details=[])
    write(ART/(name+".spec.json"),spec)
    model,png,errors=generate(spec,preserve_subgrid=True)
    assert not errors,errors
    path=ART/(name+".bbmodel")
    write(path,model)
    PARTS.clear()
    render(path,ROOT/f"build/twins/{name}.png",view="rear",size=(380,380),background="#26303e")
    (ASSET/"textures/item/opera_silk.png").write_bytes(png)
    elements=[]
    for e in model["elements"]:
        part={key:[v+8 for v in e[key]] for key in ("from","to")}
        part["name"]=e["name"]
        part["faces"]={side:dict(texture="#0",uv=[v/(8 if i%2==0 else 16) for i,v in enumerate(f["uv"])]) for side,f in e["faces"].items()}
        elements.append(part)
    runtime=dict(textures={"0":"myriad:item/opera_silk","particle":"myriad:item/opera_silk"},
                 elements=elements,ambientocclusion=False,gui_light="front")
    if name=="red_thread":
        runtime["display"]={"gui":dict(rotation=[5,30,-35],translation=[0,-1,0],scale=[.78]*3)}
    write(ASSET/f"models/item/{name}.json",runtime)
    write(ASSET/f"items/{name}.json",dict(model=dict(type="minecraft:model",model="myriad:item/"+name)))


def costume(wei):
    base,trim,light=(15,1,3) if wei else (7,4,6)
    prefix="opera_wei_" if wei else "opera_zuo_"
    box("hair",(0,.08,-.25),(8.78,8.65,8.44),0)
    box("topknot",(0,5.45,-1.85),(3.6,2.2,3.3),11)
    box("band",(0,4.61,-1.85),(4.1,.66,3.7),light)
    box("pin",(0,5.26,-1.78),(6.82,.39,.46),6)
    box("forehead",(0,3.77,4.03),(8.2,1.37,1.33),trim)
    for side,tag in [(-1,"left"),(1,"right")]:
        box(tag+"lock",(3.89*side,-.77,3.9),(1.02,7.2,1.22),11)
        box(tag+"bead",(4.62*side,-2.45,2.15),(.86,1.22,.78),3 if side==1 else 6)
    for i in range(5):
        box("fringe"+str(i),((i-2)*1.42,3.11-abs(i-2)*.21,4.75),(1.39,1.33+abs(i-2)*.44,.64),0 if i%2 else 11)
        box("tail"+str(i),((i-2)*.74,3.62-i*.58,-4.9-i*.14),(.8,5.6+1.8*(wei or i%2),1.32),11 if i%2 else 0)
    box("ring",(0,5.54,-.08),(1.24,1.06,.48),6 if not wei else 9)
    export(prefix+"hair")
    box("lacquer",(0,.38,0),(6.93,5.34,.89),base)
    box("browplate",(0,3.41,0),(5.81,.72,.87),base)
    box("jaw",(0,-2.71,0),(5.68,.84,.8),base)
    box("chin",(0,-3.43,0),(3.97,.6,.73),base)
    box("bridge",(0,.03,.55),(.42,1.47,.46),1 if wei else 7)
    box("nose",(0,-.61,.72),(.75,.4,.44),8 if wei else 13)
    for side,tag in [(-1,"l"),(1,"r")]:
        for i in range(5):
            x=side*(.64+.51*i)
            y=(.63 if wei else .58)+(.48 if not wei else .28)*math.sin(i*.8)
            box(tag+"eye"+str(i),(x,y,.56),(.51,.29+(.18 if i in [1,2,3] else 0),.27),2 if wei else 0)
            box(tag+"brow"+str(i),(x,y+1.18+side*.07,.54),(.51,.25,.25),9 if wei else 11)
            if wei:
                box(tag+"shine"+str(i),(x,y-.2,.74),(.5,.15,.13),3)
        if wei:
            for i in range(5):
                box(tag+"tear"+str(i),(side*(2.31-i*.082),.21-i*.54,.55),(.2,.54,.24),9 if i<4 else 3)
        else:
            box(tag+"rouge",(side*2.61,-.4,.54),(1.11,.93,.25),4)
            box(tag+"cheek",(side*2.61,-.38,.68),(.74,1.27,.19),4)
        for i in range(4):
            box(tag+"lip"+str(i),(side*(.21+i*.42),(-1.38-i*i*.092) if wei else (-2.21+i*i*.108),.56),
                (.42,.22 if wei else .62-i*.072,.26),9 if wei else 5)
        box(tag+"ear",(side*3.55,.18,0),(.63,.92,.91),6 if not wei else 8)
        box(tag+"thread",(side*3.75,-1.08,.04),(.29,1.6,.41),trim)
        for i in range(3):
            box(tag+"tassel"+str(i),(side*(3.75+.23*(i-1)),-2.95,.02),(.21,2.35-.38*abs(i-1),.39),trim if i!=1 else light)
    box("sigil",(0,2.51,.53),(.53,1.21,.23),6 if not wei else 9)
    box("crown",(0,2.87,.72),(1.42,.33,.18),13 if not wei else 9)
    export(prefix+"mask")
    box("coat",(0,0,0),(8.73,12.2,4.91),base)
    box("sash",(0,-3.37,0),(9,1.82,5.45),trim)
    box("buckle",(0,-3.38,2.96),(1.85,1.44,.52),6)
    for i in range(6):
        box("lapel"+str(i),(-3+i,5.32-i*1.32,2.63),(1.87,1.32,.35),trim if i%2==0 else light)
    box("neck",(0,5.86,0),(7.2,1.43,5.12),trim)
    box("skirt",(0,-6.32,2.84),(3.87,3.98,.53),trim)
    box("fringe",(0,-8.74,2.83),(3.86,.86,.49),light)
    for side,label in [(-1,"l"),(1,"r")]:
        box(label+"collar",(side*2.81,1.62,2.68),(2.19,7.3,.52),17 if wei else 16)
        box(label+"flap",(side*3.1,-6.49,1.3),(2.9,4.4,2.72),17 if wei else 16)
        box(label+"belt",(side*2.27,-3.46,3),(2.33,.47,.4),8 if wei else 6)
        box(label+"charm",(side*2.32,-5.61,3.34),(.97,2.58,.38),19 if wei else 18)
    for i in range(3):
        box("frog"+str(i),(0,4.15-i*2.27,3.09),(2.9,.26,.34),9 if wei else 6)
        box("toggle"+str(i),(.48,4.15-i*2.27,3.38),(.59,.59,.32),light)
    export(prefix+"coat")
    box("sleeve",(0,0,0),(4.48,11.74,4.6),trim)
    box("pad",(0,4.26,0),(5.23,3.44,5.2),8 if wei else 7)
    box("cuff",(0,-3.66,0),(4.86,3.84,4.91),base)
    box("wrist",(0,-4.14,0),(5.13,.67,5.12),4)
    box("edge",(0,2.25,0),(5.02,.64,4.95),light)
    if wei:
        for i in range(3):
            box("scale"+str(i),(0,5.83-i*1.44,0),(5.94-i*.23,1.36,5.76-i*.15),19)
        for i in range(3):
            box("wrap"+str(i),(0,-1.33-i*.83,0),(4.95,.45,4.98),8 if i!=2 else 1)
    else:
        box("drape",(0,-1.21,0),(5.56,5.72,5.36),18)
        box("embroidery",(0,-4.4,0),(5.64,.76,5.45),16)
        box("binding",(0,-4.91,0),(5.78,.26,5.57),6)
    export(prefix+"arm")
    box("trouser",(0,0,0),(4.09,11.99,4.29),0)
    box("boot",(0,-3.42,.22),(4.38,5.2,5.18),15)
    box("ankle",(0,-2.7,.22),(4.61,.83,5.35),trim)
    box("lace",(0,-.46,.22),(4.54,.64,5.24),light)
    for i in range(3):
        box("bootlace"+str(i),(0,-1.46-i*1.4,2.92),(3.4,.39,.33),19 if wei else 16)
    if not wei:
        for i in range(3):
            box("anklet"+str(i),((i-1)*1.31,-3.35,3.28),(.98,1.16,1.03),6)
    export(prefix+"leg")
    box("cloth",(0,-5.4,0),(3.52 if wei else 2.22,10.8,.46),17 if wei else 16)
    box("border",(0,-10.98,0),(2.22,.36,.47),light)
    box("stitch",(0,-5,.25),(.38,7,.11),light)
    box("bell",(0,-11.86,0),(1.25,1.34,1.15),6)
    export(prefix+"ribbon")


def preview():
    model={"elements":[],"textures":[],"resolution":{"width":1024,"height":1024}}
    def place(name,x,y,z,angles=(0,0,0)):
        mesh=json.loads((ART/(name+".bbmodel")).read_text())
        idx=len(model["textures"])
        model["textures"]+=mesh["textures"]
        for cube in mesh["elements"]:
            for face in cube["faces"].values():
                face["texture"]=idx
                face["uv"]=[v*1024/mesh["resolution"]["width" if i%2==0 else "height"] for i,v in enumerate(face["uv"])]
            cube["_transform"]=[dict(rotation=angles),dict(translation=[x,y,z])]
            model["elements"].append(cube)
    for wei,offset in [(False,14),(True,-14)]:
        prefix="opera_wei_" if wei else "opera_zuo_"
        place(prefix+"coat",offset,18,0)
        place(prefix+"hair",offset,28,0)
        place(prefix+"mask",offset,28,5,(0,0,0 if wei else 11))
        for side in (-1,1):
            place(prefix+"leg",offset+side*2.14,6,0)
            place(prefix+"arm",offset+side*6.66,18,0,(-12,0,side*8))
            place(prefix+"ribbon",offset+side*5.2,23,-3.8,(14,0,side*56))
            if wei or side==1:
                place(("opera_long" if side==1 else "opera_short") if wei else "red_thread",offset+side*8,13,3,(49,0,side*(-128 if wei else -45)))
    for view in ("rear","side"):
        render(model,ROOT/f"build/twins/cast-{view}.png",view=view,size=(1040,680),background="#3b3841",ambient=1.12)


if __name__=="__main__":
    from opera_weapons import build
    build()
    costume(False)
    costume(True)
    meshes={name:ART/(name+".bbmodel") for name in ("red_thread","opera_wei_mask","opera_zuo_mask")}
    # The dart crosses the entire reach in six ticks. Keep the silhouette and
    # metal face UVs, omit the recessed grip and overlapping bevels in flight.
    source=json.loads(meshes["red_thread"].read_text())
    source["elements"]=[e for e in source["elements"] if e["name"].startswith(
        ("edge_","tang","pommel","halo","ferrule","face","tassel_cap","seal","lbell","rbell","silk5_","lscroll","rscroll"))]
    flight=ROOT/"build/twins/flight.bbmodel"
    source["outliner"]=[e["uuid"] for e in source["elements"]]
    write(flight,source)
    meshes["red_thread"]=flight
    compile_models(meshes,ASSET/"vfx/opera_mesh.json",source_length=16)
    (ASSET/"textures/particle/vfx/opera_silk.png").write_bytes((ASSET/"textures/item/opera_silk.png").read_bytes())
    preview()
