"""Build the assembled mantle and split it at the vanilla animation pivots."""
from itertools import count
import json
from uuid import NAMESPACE_URL, uuid5

from generate_cendu_spear import SOURCE, ASSETS, compiler, export_item

NAME = "cendu_mantle"
PALETTE = dict(indigo="#192C49", sea="#175358", leather="#513A2C", gilt="#F1B96C",
               bronze="#B47A43", dark="#693A26", foam="#88DAD0", knot="#E85B32", cloth="#D5C2A6")
PIVOTS = dict(belt=(0,0,0), cloak=(0,0,2.6), cord=(2,10,-3),
              arm=(6,2,0), other=(-6,2,0), skirt=(2,12,0), flap=(-2,12,0))


def spec():
    regions = [dict(id=k, rect=[i*4,0,4,4], fill=c) for i,(k,c) in enumerate(PALETTE.items())]
    parts = []

    def box(group, material, x, y, z, w, h, depth):
        u = list(PALETTE).index(material)*4
        face = dict(region=material, uv=[u+1,1,u+3,3])
        parts.append(dict(id=f"{group}_{material}_{len(parts)}",
                          pos=[8+x-w/2, 8-y-h, 8-z-depth/2], size=[w,h,depth], uv_mode="per_face",
                          faces={k:face for k in ("north","south","east","west","up","down")}))

    box("belt","leather",0,9,0,9,2,5.5)
    box("belt","bronze",0,8.75,-2.875,2.5,2.5,.5)
    box("belt","sea",0,9.25,-3.25,1.75,1.5,.25)
    box("belt","gilt",-.25,9.75,-3.5,1,.5,.25)
    box("belt","foam",.5,9.5,-3.5,.5,.5,.25)
    box("cord","knot",2,9.5,-3,1.25,1.25,1.25)
    box("cord","gilt",2,10.75,-3,.75,.5,.75)
    for side in (-1,1):
        box("cord","knot",2+side*.25,11.25,-3,.375,3.5+side*.5,.5)
        arm = "arm" if side==1 else "other"
        x = side*6
        box(arm,"dark",x,0,0,5,3,5)
        box(arm,"bronze",x,-.5,0,5.5,2.5,5.5)
        box(arm,"gilt",x,2,0,5.75,.5,5.75)
        for j in (-1,0,1):
            box(arm,"sea",x+j,1-abs(j)*.5,-2.875,1,.625,.25)
            box(arm,"foam",x+j,.75-abs(j)*.5,-3,1,.25,.25)
        box(arm,"sea",x,7,0,4.75,3.5,4.75)
        for j in range(3):
            box(arm,"cloth",x,7.25+j,0,4.875,.5,4.875)
        box(arm,"bronze",x,10.5,0,5,.5,5)
        leg = "skirt" if side==1 else "flap"
        box(leg,"indigo",side*2.25,11,-2.5,3.875,5,.75)
        box(leg,"sea",side*2.25,15,-3,3.875,1,.25)
        box(leg,"gilt",side*2.25,16,-2.5,3.875,.375,1)
        box(leg,"leather",side*4.5,11,0,.625,4.25,4.75)
    box("cloak","indigo",0,0,3,9.5,9,.75)
    box("cloak","sea",0,8,3.5,9.5,1,.25)
    box("cloak","gilt",0,9,3,9.5,.375,1)
    for j in range(-3,4):
        box("cloak","bronze",j,4+abs(j)*.5,3.5,1,.5,.25)
    return dict(meta=dict(name=NAME,schema_version=1),target="item",
                atlas=dict(width=64,height=16,regions=regions),parts=parts,face_details=[])


def write(path, data):
    path.write_text(json.dumps(data,indent=2)+"\n",encoding="utf-8",newline="\n")


if __name__ == "__main__":
    s = spec()
    compiler.validate_schema(s)
    serial = count()
    compiler._uuid = lambda: str(uuid5(NAMESPACE_URL, f"myriad:{NAME}/{next(serial)}"))
    compiler._snap = lambda value: round(value*8)/8
    tex = compiler.render_atlas(s,64,16)
    model = compiler.build_bbmodel(s,64,16,tex,NAME+".png")
    errors = compiler.validate_geometry(s)+compiler.validate_bbmodel(model,s)
    if errors:
        raise ValueError(errors)
    write(SOURCE/(NAME+".spec.json"),s)
    write(SOURCE/(NAME+".bbmodel"),model)
    (ASSETS/("textures/item/"+NAME+".png")).write_bytes(tex)
    for group,(x,y,z) in PIVOTS.items():
        if group in ("other","flap"):
            continue
        item = export_item(model)
        item["credit"] = "MYRIAD / River Watch"
        item["textures"] = dict.fromkeys(("0","particle"),"myriad:item/"+NAME)
        item.pop("display")
        item["elements"] = [e for e in item["elements"] if e["name"].startswith(group+"_")]
        for e in item["elements"]:
            for k in ("from","to"):
                e[k] = [v-d for v,d in zip(e[k],(x,-y,-z))]
        path = NAME+"_"+group
        write(ASSETS/("models/item/"+path+".json"),item)
        write(ASSETS/("items/"+path+".json"),dict(model=dict(type="minecraft:model",model="myriad:item/"+path)))
