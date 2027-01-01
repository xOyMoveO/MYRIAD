"""Sky City camp source rigs. Runtime skins retain the original camp budgets."""
from build_cloudforge import Sculpt, ROOT
from build_sky_warden import enamel

BASE = ROOT / "art_source/realms/skycity/cr"


def build(number, rig):
    directory = BASE / f"sky-cr-{number:03d}"
    directory.mkdir(parents=True, exist_ok=True)
    (ROOT / "build/cloudforge").mkdir(parents=True,exist_ok=True)
    rig.write(source=directory, painter=enamel, style="enamel")
    for angle in ("isometric","front","side"):
        (directory/(angle+".png")).write_bytes((ROOT / "build/cloudforge" / (rig.name+"-"+angle+".png")).read_bytes())


def jewel(m, parent, key, x, y, z, size, color="light"):
    for i, tint in enumerate(("brass","ink",color)):
        w = size*(1-i*.26)
        m.box(key+str(i),(x,y,z-i*.65),(w,w,.75),tint,parent,tilt=45)


def pinion(m, parent, s, x, y, z, length, tilt, count, prefix, tint):
    sign="l" if s<0 else "r"
    pivot=(s*x,y,z)
    beam = m.box(prefix+sign,(s*(x+length*.5),y,z),(length,2,3),"slate",parent,pivot)
    m.box(beam+"seam",(s*(x+length*.5),y,z-1.5),(length,.65,.6),"gold",beam)
    for i in range(count):
        reach=length*(1.1-i*.12)
        name=beam+"blade"+str(i)
        m.box(name,(s*(x+reach*.6),y-i*1.35,z+i*1.5),(reach,1.6,2.5),
              "ivory" if i%2==0 else tint,beam,tilt=s*tilt)
        m.box(name+"nib",(s*(x+reach*1.07),y-i*1.35+reach*.18,z+i*1.5),
              (2,1.65,2.6),"brass",beam,tilt=s*tilt)
    m.beat(beam,2,s*17)
    m.strike(beam,2,s*38,-s*42)


def sprite():
    m=Sculpt("sky_sprite",9,1.4)
    core=m.box("heart",(0,9,0),(6,6,5),"teal",tilt=45)
    jewel(m,core,"eye",0,9,-3,4)
    for s in (-1,1):
        tag="west" if s<0 else "east"
        pinion(m,core,s,3,11,0,6,22.5,3,"fin","patina")
        m.box(tag+"crown",(s*2,14,0),(1,5,2),"gold",core,tilt=-s*22.5)
        m.box(tag+"trail",(s*2,5,0),(1,4,1),"brass",core,tilt=-s*22.5)
    m.box("keel",(0,3,0),(2.5,2.5,2.5),"light",core,tilt=45)
    m.box("halo",(0,16,0),(3,1,3),"brass",core)
    m.beat(core,1,1.7,"position")
    m.strike(core,2,2,-6,"position")
    build(1,m)


def falcon():
    m=Sculpt("sky_falcon",11,2)
    body=m.box("hull",(0,10,0),(8,6,14),"slate")
    m.box("spine",(0,13,1),(5,2,12),"brass",body)
    head=m.box("cowl",(0,13,-7),(8,7,7),"ivory",body)
    m.box("visor",(0,13,-11),(7,2,1),"ink",head)
    m.box("beak",(0,11,-12),(3,3,4),"brass",head)
    m.box("hook",(0,9,-13),(2,3,1.5),"gold",head)
    for s in (-1,1):
        pre="port" if s<0 else "starboard"
        m.box(pre+"lens",(s*2,13,-12),(2,1,1),"light",head,tilt=s*22.5)
        m.box(pre+"ridge",(s*3,15,-11),(5,1.5,1),"slate",head,tilt=s*22.5)
        m.box(pre+"sabre",(s*4,14,-6),(2,5,4),"patina",head,tilt=-s*22.5)
        pinion(m,body,s,3,13,0,19,22.5,5,"wing","shadow")
        wing="wing"+("l" if s<0 else "r")
        for j in range(4):
            m.box(pre+"feather"+str(j),(s*(21-j*3),12-1.4*j,3+2*j),
                  (7,1.6,3),"patina" if j%2==0 else "brass",wing,tilt=s*22.5)
        m.box(pre+"tailblade",(s*4,11,12),(2,2,13),"patina",body,tilt=s*22.5)
        leg=m.box(pre+"leg",(s*2,5,1),(2,5,3),"brass",body,(s*2,8,1))
        for n in range(3):
            m.box(pre+"claw"+str(n),(s*(1+n),2,-1),(.8,1,5),"ink",leg)
        m.beat(leg,0,s*24)
        m.strike(leg,0,30,-58)
        m.box(pre+"vane",(s*3,10,10),(3,2,10),"ivory",body)
        m.box(pre+"edge",(s*3,10,15),(3,2,2),"brass",body)
    m.box("tail",(0,11,13),(3,2,13),"teal",body)
    m.beat(head,1,13)
    m.beat(body,1,1.2,"position")
    m.strike(body,0,16,-24)
    build(2,m)


def sentinel():
    m=Sculpt("sky_sentinel",19,2)
    core=m.box("cuirass",(0,23,0),(14,14,8),"slate")
    m.box("gorget",(0,31,0),(12,2,10),"brass",core)
    m.box("void",(0,32,0),(8,1,7),"ink",core)
    jewel(m,core,"chest",0,25,-5,7)
    for s in (-1,1):
        key="l" if s<0 else "r"
        m.box(key+"plate",(s*6,26,-3),(4,12,5),"ivory",core,tilt=-s*22.5)
        m.box(key+"crest",(s*10,32,0),(5,9,7),"brass",core,tilt=-s*22.5)
        m.box(key+"shoulder",(s*10,28,-2),(7,7,10),"pearl",core,tilt=45)
        leg=m.box(key+"leg",(s*4,9,0),(5,14,6),"teal",core,(s*4,16,0))
        m.box(key+"greave",(s*4,7,-2),(6,8,4),"ivory",leg)
        m.box(key+"anklet",(s*4,4,0),(7,2,7),"brass",leg)
        m.box(key+"foot",(s*4,1.5,-1),(6,3,9),"ink",leg)
        m.box(key+"skirt",(s*4,16,0),(7,8,10),"brass",core,tilt=s*22.5)
        m.beat(leg,0,16*s)
    shield=m.box("shield",(-9,18,-8),(14,20,3),"teal",core)
    for s in (-1,1):
        m.box("rim"+str(s+1),(-9+s*7,18,-8),(2,21,4),"gold",shield)
        m.box("bevel"+str(s+1),(-9+s*4,7,-8),(10,2,4),"brass",shield,tilt=s*22.5)
    jewel(m,shield,"shield_core",-9,19,-10,9)
    m.box("strap",(10,20,0),(5,12,6),"slate",core)
    spear=m.box("spear",(12,17,-6),(2,32,2),"brass",core,(12,18,-6))
    m.box("guard",(12,31,-6),(8,2,3),"ivory",spear)
    m.box("blade",(12,36,-6),(5,5,2),"light",spear,tilt=45)
    m.beat(shield,1,4)
    m.strike(shield,2,10,-5)
    m.strike(spear,0,25,-85)
    build(3,m)


def colossus():
    m=Sculpt("sky_colossus",22,2.5,duration=32,hit=24)
    heart=m.box("heart",(0,22,0),(12,12,12),"teal",tilt=45)
    jewel(m,heart,"core",0,22,-7,10)
    m.box("spire",(0,33,0),(11,10,11),"ivory",heart)
    m.box("crown",(0,39,0),(13,2,13),"brass",heart)
    m.box("slit",(0,34,-6),(9,2,2),"ink",heart)
    m.box("eye",(0,34,-7),(4,2,1),"gold",heart)
    m.box("keel",(0,11,0),(8,8,8),"brass",heart,tilt=45)
    m.box("tip",(0,5,0),(4,4,4),"light",heart,tilt=45)
    for s in (-1,1):
        key="l" if s<0 else "r"
        m.box(key+"mantle",(s*10,28,0),(8,15,14),"ivory",heart,tilt=-22.5*s)
        m.box(key+"seam",(s*10,27,-7),(3,12,2),"brass",heart,tilt=-22.5*s)
        shard=m.box(key+"shard",(s*10,15,0),(7,8,10),"slate",heart,tilt=s*22.5)
        m.box(key+"ember",(s*11,14,-5),(5,2,1),"light",shard,tilt=s*22.5)
        fist=m.box(key+"fist",(s*19,19,-2),(9,13,12),"slate",heart)
        m.box(key+"ring",(s*19,24,-2),(11,4,14),"brass",fist)
        m.box(key+"pad",(s*19,17,-5),(10,9,9),"ivory",fist)
        jewel(m,fist,key+"seal",19*s,18,-10,6)
        for n in range(3):
            m.box(key+"digit"+str(n),(s*(16+3*n),12,-5),(2.5,5,6),"brass",fist)
        m.beat(shard,1,s*2,"position")
        m.beat(fist,1,s*2,"position")
        m.strike(fist,1,13,-9,"position")
    m.beat(heart,1,1,"position")
    m.strike(heart,0,-9,12)
    build(4,m)


def dragon():
    m=Sculpt("sky_drake",19,3,duration=36,hit=26)
    root=m.box("body",(0,18,0),(13,11,24),"slate")
    m.box("ridge",(0,24,0),(5,3,21),"brass",root)
    neck=m.box("neck",(0,22,-15),(9,10,9),"teal",root)
    head=m.box("head",(0,26,-23),(13,10,12),"ivory",neck)
    m.box("nose",(0,24,-32),(9,5,8),"slate",head)
    m.box("mouth",(0,21,-30),(7,2,10),"gold",head)
    jewel(m,head,"crown",0,30,-29,5)
    for s in (-1,1):
        key="l" if s<0 else "r"
        m.box(key+"eye",(s*4,27,-29),(4,2,2),"light",head,tilt=22.5*s)
        m.box(key+"brow",(s*5,29,-30),(6,1,2),"bronze",head,tilt=22.5*s)
        m.box(key+"horn",(s*7,33,-21),(3,12,4),"brass",head,tilt=-22.5*s)
        m.box(key+"tip",(s*10,39,-21),(2,4,3),"gold",head,tilt=-22.5*s)
        m.box(key+"beard",(s*7,22,-34),(8,1,1),"gold",head,tilt=-22.5*s)
        m.box(key+"whisker",(s*11,20,-29),(1,1,11),"bronze",head)
        for j in range(4):
            m.box(key+"scale"+str(j),(s*6,19,j*5-8),(4,10,4),"teal" if j%2 else "patina",root,tilt=-s*22.5)
        wing = "sail"+key
        m.box(wing,(s*17,28,0),(25,3,5),"brass",root,(s*17,28,0),s*22.5)
        m.pivots[wing]=[s*6,23,0]
        m.box(key+"socket",(s*8,22,0),(8,7,10),"teal",root,tilt=s*22.5)
        m.box(key+"leading",(s*23,29,3),(19,3,8),"slate",wing,tilt=s*22.5)
        jewel(m,wing,key+"joint",s*19,29,-3,5)
        for n in range(5):
            span=23-2*n
            x=s*(31-n*3.2)
            y=35-n*1.8
            m.box(key+"quill"+str(n),(x,y,3+n*1.5),(span,3,3),"ivory",wing,tilt=s*45)
            m.box(key+"edge"+str(n),(x,y,1+n*1.5),(span,1,1),"patina",wing,tilt=s*45)
            m.box(key+"tip"+str(n),(x+s*span*.34,y+span*.34,3+n*1.5),(3,3.1,3.1),"gold",wing,tilt=s*45)
        m.beat(wing,2,s*12)
        m.strike(wing,2,s*22,-s*48)
        m.box(key+"jawplate",(s*6,24,-26),(3,7,9),"patina",head,tilt=s*22.5)
        m.box(key+"antler",(s*8,34,-21),(2,3,8),"brass",head)
        m.box(key+"antler_tip",(s*8,37,-17),(2,5,2),"gold",head)
        m.box(key+"tooth",(s*4,20,-33),(1.5,4,2),"pearl",head)
        for leg,z in (("fore",-8),("hind",8)):
            name=key+leg
            m.box(name,(s*6,11,z),(5,9,6),"ivory",root,(s*6,16,z))
            m.box(name+"band",(s*6,8,z),(6,2,7),"brass",name)
            m.box(name+"foot",(s*6,5,z-1),(5,4,7),"slate",name)
            for i in range(3):
                m.box(name+"claw"+str(i),(s*(4.5+i*1.5),4,z-5),(1,2,3),"pearl",name)
            m.beat(name,0,s*17*(1 if z<0 else -1))
            m.strike(name,0,25,-55)
    parent=root
    for j in range(5):
        name="tail"+str(j)
        m.box(name,(0,18-j,15+j*5),(10-j*1.5,9-j,6),"ivory" if j%2==0 else "brass",parent,(0,18-j,12+j*5))
        m.box(name+"spike",(0,24-j*1.5,15+j*5),(2,5,4),"patina",name)
        m.beat(name,1,6+2*j)
        parent=name
    m.box("tailfin",(0,14,39),(5,5,7),"light",parent,tilt=45)
    m.beat(root,1,1.25,"position")
    m.beat(head,1,8)
    m.strike(neck,0,-22,30)
    build(5,m)


if __name__ == "__main__":
    for create in (sprite,falcon,sentinel,colossus,dragon):
        create()
