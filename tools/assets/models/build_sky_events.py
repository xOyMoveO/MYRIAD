"""Q84. Docked split-shell cargo pod and pivoting mechanical survey lamp."""
from build_cloudforge import Sculpt, ROOT
from build_sky_warden import enamel

SOURCE = ROOT / "art_source/realms/skycity/events"


def supply():
    m = Sculpt("sky_pod", 10, 1.75, 16, 8)
    b = m.box
    base = b("keel", (0, 3, 0), (17, 5, 12), "slate")
    for i, (y, w, d, h, metal) in enumerate([
            (1, 20, 14, 2, "brass"), (3, 21, 15, 1, "teal"), (5, 20, 14, 2, "ivory"),
            (6, 18, 13, 1, "gold"), (7, 16, 11, 1, "light"), (8, 15, 9, 2, "patina")]):
        b("tier"+str(i), (0, y, 0), (w, h, d), metal, base)
    jewel = b("cargo", (0, 10, 0), (6, 7, 6), "light", base, (0, 10, 0), 45)
    b("spine", (0, 11, 0), (1, 9, 7), "pearl", jewel)
    m.beat(jewel, 1, .75, "position")
    m.strike(jewel, 1, 0, 4, "position")
    for s, key in [(-1, "port"), (1, "starboard")]:
        lid = b(key, (s*6, 11, 0), (8, 7, 13), "teal", base, (s*10, 7, 0))
        m.strike(lid, 2, s*5, -s*68)
        b(key+"roof", (s*6, 15, 0), (9, 2, 14), "ivory", lid)
        b(key+"fillet", (s*6, 16.5, 0), (7, 1, 11), "brass", lid)
        b(key+"cradle", (s*11, 11, 0), (2, 8, 10), "ivory", lid)
        for face in (-1, 1):
            tag = key+("aft" if face > 0 else "fore")
            b(tag+"hinge", (s*10, 7, face*6), (3, 3, 3), "brass", base)
            b(tag+"feet", (s*9, 2, face*6), (4, 4, 4), "teal", base)
            b(tag+"shoe", (s*9, 1, face*6), (4.5, 1, 4.5), "gold", base)
            b(tag+"seal", (s*6, 10.5, face*7), (5, 5, 1), "brass", lid, tilt=45)
            b(tag+"eye", (s*6, 10.5, face*8), (3, 3, 1), "light", lid, tilt=45)
            for j in range(3):
                b(tag+"vent"+str(j), (s*12, 9+j*1.8, face*2), (1, .85, 3), "patina", lid)
                b(tag+"quill"+str(j), (s*(10+j*1.6), 15-j, face*(3-j)), (1, 6-j, 1),
                  "gold" if j==0 else "ivory", lid, tilt=-s*22.5)
    return m


def lamp():
    m = Sculpt("sky_beacon", 12, 2, 12, 4)
    b = m.box
    body = b("gyro", (0, 12, 0), (10, 9, 10), "slate")
    for i, (y, width, metal) in enumerate([(7, 11, "brass"), (8, 13, "ivory"), (16, 13, "gold"),
                                            (17, 14, "ivory"), (18, 10, "patina"), (19, 7, "brass")]):
        b("collar"+str(i), (0, y, 0), (width, 1, width), metal, body)
    iris=b("iris", (0, 5, 0), (6, 4, 6), "patina", body)
    b("lens", (0, 3, 0), (4, 2, 4), "light", iris)
    b("ray", (0, 1.5, 0), (2, 2, 2), "pearl", iris, tilt=45)
    crown=b("crown", (0, 21, 0), (3, 4, 3), "light", body, tilt=45)
    b("axle", (0, 21, 0), (6, 1, 6), "gold", crown)
    m.beat(body, 1, .9, "position")
    m.beat(iris, 1, 22)
    m.strike(iris, 1, 20, 150)
    m.pose(body, "scale", 1, .96, 1.1, 1.04, 1)
    for s, key in [(-1, "port"), (1, "starboard")]:
        b(key+"hood", (0, 12, s*5.5), (8, 6, 1), "teal", body)
        b(key+"socket", (0, 12, s*6.3), (5, 5, 1), "brass", body, tilt=45)
        b(key+"eye", (0, 12, s*7), (3.5, 3.5, 1), "light", body, tilt=45)
        b(key+"pupil", (0, 12, s*7.6), (1, 3, .5), "pearl", body)
        wing=b(key, (s*8, 13, 0), (6, 3, 5), "brass", body, (s*5, 12, 0), s*22.5)
        m.beat(wing, 2, s*10)
        m.strike(wing, 2, s*26, -s*42)
        for i in range(4):
            x=s*(9+1.9*i)
            b(key+"blade"+str(i), (x, 12+i*.95, 0), (1.8, 11-i, 4-i*.5),
              "teal" if i==0 else "ivory", wing, tilt=-s*22.5)
            b(key+"tip"+str(i), (x+s*(2-.18*i), 17+i*.5, 0), (2, 2, 4-i*.5), "gold", wing, tilt=-s*22.5)
            b(key+"light"+str(i), (x, 12+i*.95, 0), (1, 2, 4.4-i*.5), "light", wing)
        for z in (-1, 1):
            b(key+"jaw"+str(z+1), (s*4, 5, z*4), (2, 6, 2), "ivory", iris, tilt=s*22.5)
    return m


if __name__=="__main__":
    preview=ROOT/"build/cloudforge"
    preview.mkdir(parents=True,exist_ok=True)
    for model in (supply(), lamp()):
        source=SOURCE/model.name
        source.mkdir(parents=True,exist_ok=True)
        model.write(source=source,painter=enamel,style="enamel")
        for view in ("isometric","front","side"):
            (source/(view+".png")).write_bytes((preview/(model.name+"-"+view+".png")).read_bytes())
