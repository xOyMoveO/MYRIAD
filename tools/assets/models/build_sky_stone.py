"""Floating starstone. Continuous enamel faces, articulated cradle and four-sided cut jewel."""
from math import cos, sin, pi
from build_cloudforge import Sculpt, ROOT
from build_sky_warden import enamel

SOURCE = ROOT / "art_source/realms/skycity/arch/sky-arch-004"


def stone():
    m = Sculpt("sky_stone", 24, 2, duration=40, hit=24)
    b = m.box
    root = b("keel", (0, 7, 0), (8, 9, 8), "slate")
    for i, (y, r, h, material) in enumerate(((1, 3, 3, "gold"), (4, 6, 2, "brass"),
            (8, 12, 4, "ivory"), (10, 15, 1.5, "brass"), (11.5, 14, 2, "teal"),
            (13, 11, 1, "gold"), (14, 7, 1.5, "light"))):
        b("socle"+str(i), (0, y, 0), (r, h, r), material, root)
    m.beat(root, 1, 1.1, "position")
    gem = b("heart", (0, 25, 0), (8, 12, 8), "patina", root, (0, 25, 0))
    m.beat(gem, 1, 21)
    m.strike(gem, 1, -18, 135)
    m.strike(gem, 1, -1, 4, "position")
    for j, (y, r, h) in enumerate(((17.5, 3, 3), (20, 6, 4), (30, 6, 4), (32.5, 3, 3))):
        b("bloom"+str(j), (0, y, 0), (r, h, r), "light", gem)
    for axis in range(2):
        for s in (-1, 1):
            key = ("x" if axis == 0 else "z")+("L" if s < 0 else "R")
            def part(tag, d, y, w, h, t, color, parent=root):
                pos = (s*d, y, 0) if axis == 0 else (0, y, s*d)
                size = (t, h, w) if axis == 0 else (w, h, t)
                return b(key+tag, pos, size, color, parent)
            part("socket", 7.3, 9, 4.4, 6, 1.7, "slate")
            part("clasp", 8.3, 9, 2, 4, 1, "gold")
            part("pin", 8.9, 9, 1, 2, .6, "light")
            part("facet", 4.2, 25, 4, 9, 1, "light", gem)
            part("spark", 4.8, 25, 1, 5, .6, "pearl", gem)
            part("fillet", 5.1, 25, 9, 1, .7, "gold", gem)
    for s in (-1, 1):
        key = "west" if s < 0 else "east"
        arm = b(key+"brace", (s*9, 14, 0), (4, 13, 5), "ivory", root, (s*6, 10, 0), -s*22.5)
        m.beat(arm, 2, 5*s)
        m.strike(arm, 2, 9*s, -22*s)
        for i in range(4):
            x=12+i*1.7
            y=22-i*1.45
            z=(i-1.5)*2
            b(key+"quill"+str(i), (s*x, y, z), (2.6, 13-i, 2.2),
              "ivory" if i%2==0 else "teal", arm, tilt=-s*22.5)
            b(key+"nib"+str(i), (s*(x+2.3-i*.18), y+5.6-i*.45, z), (2.8, 2.4, 2.4),
              "brass", arm, tilt=-s*22.5)
        for face in (-1,1):
            prefix=key+("A" if face<0 else "B")
            b(prefix+"knot", (s*10, 16, face*3), (5, 5, 2), "brass", arm, tilt=45)
            b(prefix+"jewel", (s*10, 16, face*4.2), (3, 3, 1), "blue", arm, tilt=45)
    crown=b("crown", (0, 41, 0), (5, 3, 3), "brass", root, (0, 28, 0))
    b("crown_cap",(0,42,0),(5,5,3.5),"gold",crown,tilt=45)
    for face in (-1,1):
        key="dawn" if face<0 else "dusk"
        b(key+"frame",(0,42,face*2.05),(3.8,3.8,1.1),"ink",crown,tilt=45)
        b(key+"pearl",(0,42,face*2.8),(2.7,2.7,.7),"light",crown,tilt=45)
        b(key+"prism",(0,25,face*5.9),(8.4,8.4,1.1),"teal",gem,tilt=45)
        b(key+"edge",(0,25,face*6.6),(7.3,7.3,.8),"gold",gem,tilt=45)
        b(key+"opal",(0,25,face*7.2),(6.4,6.4,.7),"blue",gem,tilt=45)
        b(key+"opal_lens",(0,25,face*7.8),(4.7,4.7,.8),"light",gem,tilt=45)
        b(key+"star",(0,25,face*8.4),(1.5,5.8,.65),"pearl",gem)
        for s in (-1,1):
            b(key+"ray"+str(s+1),(s*4,43,face*.8),(5.8,1.2,1.3),"gold",crown,tilt=s*22.5)
    m.beat(crown, 2, 7)
    m.strike(crown, 2, -22, 90)
    for i in range(16):
        a=i*pi/8
        x,y=13*sin(a),28+13*cos(a)
        if i in (7,8,9):
            continue
        dims=(1.35,5.3,1.4) if i%8 in (3,4,5,6) else (5.3,1.35,1.4)
        b("arch"+str(i), (x,y,0), dims, "brass", crown, tilt=(45-i*22.5)%90-45)
        if i in (4,12):
            for side in (-1,1):
                b("seal"+str(i)+("a" if side<0 else "b"), (x,y,side*1.9), (3,3,1.4),
                  "light", crown, tilt=45)
    b("spire",(0,46,0),(1.6,5,1.6),"brass",crown)
    b("zenith",(0,48,0),(2,2,2),"light",crown,tilt=45)
    b("nadir",(0,-1,0),(3,3,3),"light",root,tilt=45)
    return m


if __name__=="__main__":
    SOURCE.mkdir(parents=True, exist_ok=True)
    preview=ROOT/"build/cloudforge"
    preview.mkdir(parents=True, exist_ok=True)
    model=stone()
    model.write(source=SOURCE,painter=enamel,style="enamel")
    for view in ("isometric","front","side"):
        (SOURCE/(view+".png")).write_bytes((preview/(model.name+"-"+view+".png")).read_bytes())
