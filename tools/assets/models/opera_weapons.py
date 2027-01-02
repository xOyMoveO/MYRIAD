"""Author the three Opera weapons. Coordinates are model pixels relative to the grip.

Like the Night Shadow dagger, each blade shares a continuous unwrap across the
edge, raised bevel and spine. The remaining faces are packed by physical size.
"""
from collections import defaultdict
from io import BytesIO
from itertools import count
from math import atan2, ceil, cos, degrees, floor, hypot, pi, sin
from random import Random
import sys
from uuid import uuid5, NAMESPACE_URL

from PIL import Image, ImageDraw
from atlas_pack import maxrects_pack
from build_qinuo import ROOT, ASSET, write, render
import generate_bbmodel as compiler

sys.path.insert(0, str(ROOT / "tools/assets/weapons"))
from generate_yingxiao_dagger import FACES, mix, tile_image, PALETTE

ART = ROOT/"art_source/huzuo-huwei"
NAMES = ("red_thread", "opera_long", "opera_short")
LENGTH = (9.2, 14.6, 11.4)
BASE = 2.73
PALETTE.update({
    "brass": ("#60351d", "#ffd27a"), "gilt": ("#a36631", "#fff4b4"),
    "bronze": ("#321d20", "#bc6639"), "vermillion": ("#540d1a", "#ee4236"),
    "wrap_silk": ("#62101c", "#ee4931"), "wrap_ink": ("#060c16", "#465976"),
    "wrap_jade": ("#062434", "#1f7776"), "ivory": ("#aa8a66", "#fff2c6"),
    "moon": ("#455270", "#e2f2ff"), "ice": ("#86b4bf", "#f5ffff"),
    "iron": ("#081320", "#44566b"), "jade": ("#0c454f", "#6acbbd"),
    "amethyst_lacquer": ("#650918", "#ff7656"), "amethyst_teal": ("#013638", "#80fff1")
})


def cuboid(parts, group, name, center, size, material, angle=0):
    values = lambda v: [round(f, 5) for f in v]
    parts.append(dict(id=name, group=group, material=material, size=values(size),
                      pos=values(a-b/2 for a,b in zip(center,size)), pivot=values(center),
                      rot=[0,0,round(angle,5)], uv_mode="per_face", faces={}))


def stem(parts, group, name, a, b, z, w, d, material):
    dx,dy=b[0]-a[0],b[1]-a[1]
    cuboid(parts, group, name, ((a[0]+b[0])/2,(a[1]+b[1])/2,z),
           (w,hypot(dx,dy)+.04,d), material, -degrees(atan2(dx,dy)))


def profile(style,t):
    """Left spine, cutting edge, curvature and tip taper in grip space."""
    if style==0:
        x=10.6*t*t-8.02*t
        w=(1.87+1.45*sin(pi*t))*(1-t**1.74)
    elif style==1:
        x=-1.52*t**2.4+.23*sin(t*pi)
        w=2.42*(1-t**2.83)+.47*sin(3*pi*t)*max(0,1-2*t)
    else:
        x=1.32*t**1.55-.21*sin(pi*t)
        w=2.88*(1-t**1.69)+.22*sin(4*pi*t)*max(0,1-t)
    return x-w/2, max(w,.04)


def forge(parts,style):
    steps=(70,78,68)[style]
    alloys=[("ice","moon","iron"),("ice","moon","iron"),("jade","iron","wrap_ink")][style]
    for i in range(steps):
        t=(i+.5)/steps
        lo,w=profile(style,t)
        step=LENGTH[style]/steps
        y=BASE+step*(i+.5)
        # Concentric exposed facets catch light separately from either side.
        for layer,(begin,end,d) in enumerate(((0,1,.13),(.049,.817,.35),(.115,.633,.55))):
            if layer>0 and t>.995-.06*layer: continue
            x=lo+w*(begin+end)/2
            thick=d*(1-.74*t**1.7)
            cuboid(parts,"blade",("edge","bevel","fuller")[layer]+f"_{i:02}",
                   (x,y+.0015*layer,0),(w*(end-begin),step,thick),alloys[layer])


def guard(parts,style):
    trim,core,gem,filigree=[("brass","bronze","amethyst_lacquer","gilt"),
                             ("moon","iron","amethyst_teal","ice"),
                             ("jade","iron","amethyst_teal","moon")][style]
    def detail(name,c,size,m,angle=0):
        cuboid(parts,"guard",name,c,size,m,angle)
    detail("ferrule",(0,2.64,0),(2.51,.45,1.15),core)
    detail("lip",(0,2.43,0),(2.61,.115,1.24),trim)
    # Open scrolls, one swept down on the short blade. Both sides have relief.
    for sign,tag in [(-1,"l"),(1,"r")]:
        reach=[.88,1.09,1][style]
        coords=[(.51,2.67),(1.42,2.87),(2.06,3.35),(2.52,3.44),(2.93,3.15),
                (2.87,2.81),(2.55,2.64),(2.35,2.82)]
        if style==0:
            coords=[(.5,2.58),(1.31,2.76),(1.93,3.56),(2.03,4.11),(1.79,4.42),
                    (1.45,4.31),(1.38,4.07),(1.58,3.96)]
        if style==2:
            coords=[(.52,2.69),(1.4,2.94),(1.92,3.46),(2.76,3.96),(2.53,3.38),
                    (2.13,3.09),(2.04,2.82),(2.36,2.59)]
            if sign==1: coords=[(x,5.6-y) for x,y in coords]
        arc=[(sign*x*reach,y) for x,y in coords]
        for j,(a,b) in enumerate(zip(arc,arc[1:])):
            width=.42-.039*j
            stem(parts,"guard",tag+"scroll"+str(j),a,b,0,width,.76-.062*j,trim)
            for face,code in ((1,"f"),(-1,"b")):
                stem(parts,"guard",tag+code+"etch"+str(j),a,b,face*(.39-.031*j),width*.33,.05,filigree)
        x,y=arc[-1]
        detail(tag+"stud",(x,y,0),(.26,.26,.58),gem,45)
        detail(tag+"socket",(sign*1.26,2.85,0),(.7,.66,1.12),trim,45)
        detail(tag+"seed",(sign*1.26,2.85,0),(.47,.42,1.29),gem,45)
        for k in range(3):
            h=1.91-.4*k
            detail(tag+"plume"+str(k),(sign*(.73+.31*k),3.37-k*.224,0),
                   (.3,h,.91-.105*k),trim,sign*(18+17*k))
            detail(tag+"rib"+str(k),(sign*(.73+.31*k),3.37-k*.224,0),
                   (.09,h*.96,.97-.105*k),filigree,sign*(18+17*k))
    # The relief is a small opera mask, not a flat emblem on the guard.
    detail("halo",(0,3.04,0),(1.83,1.83,1.24),trim,45)
    detail("lacquer",(0,3.04,0),(1.56,1.56,1.35),core,45)
    detail("temple",(0,3.28,0),(1.52,.81,1.42),trim)
    mask="ivory" if style!=2 else "iron"
    for i,(w,y,h) in enumerate([(1.08,3.63,.2),(1.33,3.32,.42),(1.24,2.98,.26),(.96,2.71,.28),(.65,2.47,.2)]):
        detail("face"+str(i),(0,y,0),(w,h,1.5+.032*i),mask)
    for sign,tag in ((-1,"l"),(1,"r")):
        detail(tag+"brow",(sign*.336,3.49,0),(.44,.066,1.63),core,sign*-18)
        detail(tag+"eye",(sign*.327,3.26,0),(.39,.106,1.67),"iron" if style!=2 else gem,sign*(-16 if style!=2 else 16))
        detail(tag+"cheek",(sign*.471,2.999,0),(.14,.31 if style==2 else .16,1.68),
               "vermillion" if style!=2 else "moon",sign*(-8 if style==2 else 25))
        detail(tag+"mouth",(sign*.142,2.77,0),(.328,.074,1.68),core if style!=2 else "ice",sign*(24 if style!=2 else -24))
    detail("nose",(0,3.04,0),(.105,.24,1.74),trim)
    detail("crown",(0,3.86,0),(.39,.39,1.45),trim,45)
    detail("jewel",(0,3.86,0),(.25,.25,1.59),gem,45)


def handle(parts,style):
    trim=["brass","moon","jade"][style]
    silk=["wrap_silk","wrap_ink","wrap_jade"][style]
    def grip(name,c,size,m,angle=0):
        cuboid(parts,"grip",name,c,size,m,angle)
    grip("tang",(0,-.1,0),(1.03,5.08,.94),"iron")
    for j in range(9):
        y=j*.52-2.19
        grip("thread"+str(j),(0,y,0),(1.14,.505,1.03),silk)
        for sign,tag in [(-1,"l"),(1,"r")]:
            for z,face in ((1,"a"),(-1,"b")):
                grip(tag+face+"fold"+str(j),(sign*.302,y,z*.544),(.73,.236,.118),silk,sign*31)
            grip(tag+"bind"+str(j),(sign*.57,y+.15,0),(.094,.248,1.14),silk)
        grip("bead"+str(j),(0,y+.02,0),(.177,.177,1.187),trim if j%2==0 else "bronze",45)
    for i,y in enumerate((-2.67,2.2)):
        grip("band"+str(i),(0,y,0),(1.4,.36,1.32),trim)
        grip("bandline"+str(i),(0,y-.034,0),(1.49,.093,1.39),"bronze" if style==0 else "iron")
    grip("pommel",(0,-3.11,0),(.984,.984,1.086),trim,45)
    grip("agate",(0,-3.11,0),(.6,.6,1.192),"amethyst_lacquer" if not style else "amethyst_teal",45)
    if style:
        for i in range(3):
            grip("cord"+str(i),((i-1)*.245,-4.12,.168*i),(.157,1.64-.16*i,.174),"wrap_silk",(i-1)*16)
        return
    # A continuous figure-eight cord winds over and under the central knot.
    for s,tag in ((-1,"l"),(1,"r")):
        pts=[(s*x,y) for x,y in ((0,-3.55),(1.02,-4.17),(1.52,-4.05),(1.73,-4.31),(1.52,-4.74),
                                    (.38,-5.16),(.22,-5.62),(.58,-5.79),(1.1,-5.39),(.18,-4.29),(0,-3.55))]
        for i,(a,b) in enumerate(zip(pts,pts[1:])):
            stem(parts,"knot",tag+"rope"+str(i),a,b,.115*s*cos(i*1.1),.236,.214,"wrap_silk")
        stem(parts,"knot",tag+"tie",(.25*s,-5.33),(1.41*s,-6.47-.36*s),0,.128,.16,"vermillion")
        y=-6.36-.36*s
        for i,(w,h) in enumerate(((.46,.18),(.82,.19),(1.04,.3),(1.13,.12),(.94,.25),(.61,.14))):
            grip(tag+"bell"+str(i),(s*1.44,y-h/2,0),(w,h,w*.91),"gilt" if i==3 else "brass")
            y-=h
        grip(tag+"slit",(s*1.44,y+.23,0),(.075,.41,.943),"bronze")
        grip(tag+"chime",(s*1.44,y-.08,0),(.22,.22,.22),"bronze",45)
    grip("seal",(0,-4.67,0),(.73,.73,.62),"brass",45)
    grip("sealstone",(0,-4.67,0),(.47,.47,.73),"amethyst_lacquer",45)
    grip("tassel_cap",(0,-5.87,0),(1.18,.69,.89),"brass")
    for i in range(11):
        x=(i-5)*.097
        n=3.7+.72*cos(i*2.6)
        last=(x,-6.11)
        for j in range(3):
            y=(j+1)/3
            point=(x*(1+.54*y)+.8*y*y,-6.11-n*y)
            stem(parts,"fringe",f"silk{i}_{j}",last,point,.3*sin(i),.106,.12,"wrap_silk" if i%3 else "vermillion")
            last=point


def blade_uv(x,y):
    return 196+x*56, 856-(y-BASE)*56


def steel(style,atlas):
    """Hammered flats, polish lines, a lobed cloud inlay and a fine sharp edge."""
    rng=Random(384+style)
    dark,light=[((52,29,34),(171,103,55)),((14,28,49),(121,161,188)),((3,17,31),(29,117,128))][style]
    metal=[(229,195,141),(197,219,236),(85,201,208)][style]
    glint=[(255,242,193),(249,255,255),(177,255,250)][style]
    h=LENGTH[style]
    for j in range(round(h*56)+10):
        t=max(0,min(.998,(j-4)/(h*56)))
        lo,width=profile(style,t)
        row=859-j
        for col in range(384):
            u=((col-196)/56-lo)/width
            v=min(1,max(0,u))
            halo=.5+.5*cos(19*t+4*v+style)
            fold=.5+.5*sin(41*v+4*sin(32*t+3*v)+8*t)
            grain=rng.uniform(-.047,.047)
            if .113<v<.634 and t<.875:
                c=mix(dark,light,.16+.32*halo+.15*(v<.26)+.27*fold**5+grain)
            elif .048<v<.816 and t<.935:
                c=mix(dark,metal,.32+.4*halo+.13*fold+grain)
            else:
                c=mix(metal,glint,.37+.51*halo+grain)
            if abs(v-.62)<.009 or abs(v-.82)<.011: c=mix(c,glint,.76)
            atlas.putpixel((col,row),c)
    draw=ImageDraw.Draw(atlas)
    def loc(u,t):
        lo,w=profile(style,t)
        return blade_uv(lo+w*u,BASE+h*t)
    def inlay(pts,w):
        xy=[loc(*p) for p in pts]
        draw.line(xy,fill=dark,width=w+3,joint="curve")
        draw.line(xy,fill=metal,width=w,joint="curve")
        draw.line(xy,fill=glint,width=1,joint="curve")
    inlay([(.24+.04*sin(j*.11),.07+j*.0074) for j in range(100)],3)
    for j in range(4):
        t=.105+j*.163
        pts=[]
        for k in range(58):
            a=k*.136
            rad=.16*(1-k/65)
            pts.append((.426+rad*cos(a),t+.067+rad*.28*sin(a)))
        inlay([(.28,t),(.47,t+.016),(.57,t+.034)]+pts,4-j//2)
        inlay([(.55,t+.09),(.54,t+.118),(.33,t+.15)],2)
    for j in range(54):
        t=rng.uniform(.066,.89)
        u=rng.uniform(.85,.98)
        draw.line([loc(u,t),loc(u-.035,t+.009)],fill=glint,width=1)


def unwrap(style,parts):
    # Fixed texel density across fittings and all six faces, packed into a tight 512x1024 POT atlas.
    full_blade=Image.new("RGB",(384,900),"#1b1922")
    steel(style,full_blade)
    wanted={}
    blade_faces=[]
    bxs,bys=[],[]
    for p in parts:
        for side,(i,j,view) in FACES.items():
            if p["group"]=="blade" and view=="flat":
                x,y,_=p["pos"]
                w,h,_=p["size"]
                uv=[*blade_uv(x,y+h),*blade_uv(x+w,y)]
                bxs.extend((uv[0],uv[2])); bys.extend((uv[1],uv[3]))
                blade_faces.append((p,side,uv))
            else:
                density=29 if p["group"]=="blade" else 46
                wanted[p["id"],side]=(p["material"],view,*[max(2,round(p["size"][k]*density)) for k in (i,j)])
    ox=max(0,floor(min(bxs))-4)
    oy=max(0,floor(min(bys))-4)
    bw=min(384,ceil(max(bxs))+4)-ox
    bh=min(900,ceil(max(bys))+4)-oy
    uniq=sorted(set(wanted.values()),key=lambda k:(-k[3],-k[2],k[:2]))
    if style==0:
        # Pack red_thread (reused directly by OPERA_STEEL VFX via VfxSheetLayers) as 1024x512 by splitting its
        # 524px-tall blade UV into two <=270px bands side-by-side so no 1024px-tall sprite sits in particles atlas.
        v_mid=(min(bys)+max(bys))/2
        top_bf=[(p,s,uv) for p,s,uv in blade_faces if (uv[1]+uv[3])/2<v_mid]
        bot_bf=[(p,s,uv) for p,s,uv in blade_faces if (uv[1]+uv[3])/2>=v_mid]
        bands=[]
        cur_x=0
        for group in (top_bf,bot_bf):
            gxs=[v for _,_,uv in group for v in (uv[0],uv[2])]
            gys=[v for _,_,uv in group for v in (uv[1],uv[3])]
            gox=max(0,floor(min(gxs))-4); goy=max(0,floor(min(gys))-4)
            gbw=min(384,ceil(max(gxs))+4)-gox; gbh=min(900,ceil(max(gys))+4)-goy
            bands.append((group,gox,goy,gbw,gbh,cur_x,0))
            for p,side,uv in group:
                p["faces"][side]=dict(uv=[round(cur_x+uv[0]-gox,6),round(uv[1]-goy,6),round(cur_x+uv[2]-gox,6),round(uv[3]-goy,6)])
            cur_x+=gbw+4
        reserved=tuple((dx,dy,gbw+2,gbh+2) for _,_,_,gbw,gbh,dx,dy in bands)
        width,height,pad=1024,512,2
        placed=maxrects_pack([(k,k[2]+2*pad,k[3]+2*pad) for k in uniq],width,height,reserved=reserved)
        if placed is None:
            pad=1
            placed=maxrects_pack([(k,k[2]+2*pad,k[3]+2*pad) for k in uniq],width,height,reserved=reserved)
        if placed is None:
            raise RuntimeError("red_thread failed to pack into 1024x512")
        atlas=Image.new("RGB",(width,height),"#1b1922")
        for _,gox,goy,gbw,gbh,dx,dy in bands:
            atlas.paste(full_blade.crop((gox,goy,gox+gbw,goy+gbh)),(dx,dy))
    else:
        for p,side,uv in blade_faces:
            p["faces"][side]=dict(uv=[round(uv[0]-ox,6),round(uv[1]-oy,6),round(uv[2]-ox,6),round(uv[3]-oy,6)])
        width,height=512,1024
        pad=2
        placed=maxrects_pack([(k,k[2]+2*pad,k[3]+2*pad) for k in uniq],width,height,reserved=((0,0,bw+2,bh+2),))
        if placed is None:
            pad=1
            placed=maxrects_pack([(k,k[2]+2*pad,k[3]+2*pad) for k in uniq],width,height,reserved=((0,0,bw+2,bh+2),))
        if placed is None:
            width,height,pad=1024,1024,2
            placed=maxrects_pack([(k,k[2]+2*pad,k[3]+2*pad) for k in uniq],width,height,reserved=((0,0,bw+2,bh+2),))
        atlas=Image.new("RGB",(width,height),"#1b1922")
        atlas.paste(full_blade.crop((ox,oy,ox+bw,oy+bh)),(0,0))
    boxes={}
    for key in uniq:
        material,view,w,h=key
        x,y,_,_=placed[key]
        tile=tile_image(material,view,w,h)
        # Extruded border avoids sampling an unrelated fitting.
        for dx,dy in ((-pad,-pad),(-pad,pad),(pad,-pad),(pad,pad),(0,0)):
            atlas.paste(tile,(x+pad+dx,y+pad+dy))
        boxes[key]=[x+pad,y+pad,x+pad+w,y+pad+h]
    for p in parts:
        for side in FACES:
            if side not in p["faces"]:
                p["faces"][side]=dict(uv=boxes[wanted[p["id"],side]])
    out=BytesIO()
    atlas.save(out,format="PNG")
    return out.getvalue(),width,height


def build():
    for style,name in enumerate(NAMES):
        parts=[]
        forge(parts,style)
        guard(parts,style)
        handle(parts,style)
        png,aw,ah=unwrap(style,parts)
        spec=dict(meta=dict(name=name,schema_version=1,description="Opera weapons / +Y blade / pivot at grip"),
                  target="item",atlas=dict(width=aw,height=ah,regions=[]),parts=parts,face_details=[])
        write(ART/(name+".spec.json"),spec)
        compiler.validate_schema(spec)
        issues=compiler.validate_geometry(spec)
        serial=count()
        original=compiler._uuid
        try:
            compiler._uuid=lambda:str(uuid5(NAMESPACE_URL,f"myriad:{name}/{next(serial)}"))
            model=compiler.build_bbmodel(spec,aw,ah,png,name+".png",preserve_subgrid=True)
            groups=defaultdict(list)
            for p,e in zip(parts,model["elements"]):
                groups[p["group"]].append(e["uuid"])
            model["outliner"]=[dict(name=k,uuid=compiler._uuid(),origin=[0,0,0],export=True,
                                    isOpen=False,children=ids) for k,ids in groups.items()]
        finally:
            compiler._uuid=original
        issues+=compiler.validate_bbmodel(model,spec)
        if issues: raise ValueError(issues)
        path=ART/(name+".bbmodel")
        write(path,model)
        print(name, len(parts), "cuboids", len(set(tuple(f["uv"]) for p in parts for f in p["faces"].values())), "UV islands", f"{aw}x{ah}")
        render(path,ROOT/f"build/twins/{name}.png",view="rear",size=(440,780),background="#1b2632",ambient=1.14)
        render(path,ROOT/f"build/twins/{name}-iso.png",view="isometric",size=(440,780),background="#1b2632")
        elements=[]
        for e in model["elements"]:
            part={key:[round(v+8,5) for v in e[key]] for key in ("from","to")}
            part["name"]=e["name"]
            if e["rotation"][2]:
                part["rotation"]=dict(origin=[v+8 for v in e["origin"]],x=0,y=0,z=e["rotation"][2],rescale=False)
            part["faces"]={side:dict(texture="#0",uv=[round(v*16/(aw if idx%2==0 else ah),8) for idx,v in enumerate(f["uv"])]) for side,f in e["faces"].items()}
            elements.append(part)
        runtime=dict(textures={"0":"myriad:item/"+name,"particle":"myriad:item/"+name},
                     elements=elements,ambientocclusion=False,gui_light="front",
                     display={"gui":dict(rotation=[5,20,-36],translation=[0,-1,0],scale=[.68]*3)})
        write(ASSET/f"models/item/{name}.json",runtime)
        write(ASSET/f"items/{name}.json",dict(model=dict(type="minecraft:model",model="myriad:item/"+name)))
        (ASSET/f"textures/item/{name}.png").write_bytes(png)
