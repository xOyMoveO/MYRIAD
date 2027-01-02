"""Create the Warden rig, clean enamel atlas and runtime animation parts for the sky trial."""
from io import BytesIO
from math import cos, sin, pi
from PIL import Image, ImageDraw
from build_cloudforge import Sculpt, ROOT, COLORS

SOURCE = ROOT / "art_source/realms/skycity/boss/sky-boss-001"


def enamel(spec, width, height):
    atlas = Image.new("RGBA", (width, height))
    draw = ImageDraw.Draw(atlas)
    painted = set()
    for part in spec["parts"]:
        base = bytes.fromhex(COLORS[part["material"]])

        def tint(scale):
            return tuple(min(255, round(c * scale)) for c in base) + (255,)

        for face in part["faces"].values():
            uv_key = tuple(face["uv"])
            if uv_key in painted:
                continue
            painted.add(uv_key)
            x, y, r, b = face["uv"]
            w, h = r - x, b - y
            draw.rectangle((x-1, y-1, r, b), fill=tint(.75))
            draw.rectangle((x, y, r-1, b-1), fill=tint(1))
            if min(w, h) >= 4:
                draw.line([(x, b-1), (x, y), (r-1, y)], fill=tint(1.12))
                draw.line([(x+1, b-1), (r-1, b-1), (r-1, y+1)], fill=tint(.72))
            if min(w, h) >= 10 and part["material"] in ("ivory", "slate", "brass"):
                draw.rectangle((x+2, y+2, r-3, b-3), outline=tint(.84))
                draw.line([(x+3, y+3), (r-4, y+3)], fill=tint(1.08))
    out = BytesIO()
    atlas.save(out, "PNG")
    return out.getvalue()


def warden():
    m = Sculpt("sky_warden", 31, 3, duration=80, hit=60)
    box = m.box
    root = box("spine", (0, 32, 0), (11, 21, 8), "slate")
    box("breastplate", (0, 38, -1), (20, 10, 9), "ivory", root)
    box("collar", (0, 44, 0), (16, 2, 11), "brass", root)
    box("cowl", (0, 46, 0), (10, 3, 8), "ink", root)
    box("belt", (0, 24, 0), (14, 4, 11), "brass", root)
    box("buckle", (0, 24, -6), (4, 4, 2), "light", root, tilt=45)
    head = box("helm", (0, 52, -1), (13, 11, 10), "ivory", root, (0, 47, 0))
    box("visor", (0, 52, -6), (11, 6, 3), "ink", head)
    box("lens", (0, 52, -8), (5, 5, 1), "brass", head, tilt=45)
    box("eye", (0, 52, -9), (4, 4, 1), "gold", head, tilt=45)
    box("iris", (0, 52, -10), (1, 4, 1), "hot", head)
    box("crest", (0, 60, -1), (3, 8, 4), "brass", head)
    box("crest_lens", (0, 64, -1), (3, 3, 3), "light", head, tilt=45)
    core = box("heart", (0, 36, -7), (10, 10, 3), "brass", root, tilt=45)
    box("frame", (0, 36, -9), (8, 8, 2), "ink", core, tilt=45)
    box("opal", (0, 36, -11), (6, 6, 2), "patina", core, tilt=45)
    box("spark", (0, 36, -12), (4, 4, 1), "light", core, tilt=45)
    m.beat(root, 1, 1.4, "position")
    m.beat(head, 1, 7)
    m.strike(head, 0, -18, 12)
    m.pose(core, "scale", 1, .83, 1.26, 1.08, 1)
    for i, radius in enumerate((15, 21, 28)):
        n = 16
        y, z = 40, 10+3*i
        hub = box(f"halo_{i}", (0, y+radius, z), (3, 3, 2), "light", root, (0, y, z), 45)
        for j in range(n):
            angle = j * 2*pi/n
            x, dy = radius*sin(angle), radius*cos(angle)
            tilt = (-(j*22.5)+45) % 90 - 45
            size = [radius*.39, 1.1, 1.5]
            if (j % 8) in (3, 4, 5, 6):
                size[0], size[1] = size[1], size[0]
            box(f"arc_{i}_{j}", (x, y+dy, z), size, "gold" if i != 1 else "patina", hub, tilt=tilt)
            if j and j%4 == 0:
                box(f"node_{i}_{j}", (x, y+dy, z), (3, 3, 2), "brass", hub, tilt=45)
        m.beat(hub, 2, (i+1)*4*(-1)**i)
        m.strike(hub, 2, -12, 90)
    for side, s in (("left", -1), ("right", 1)):
        def part(tag, x, y, z, size, color, parent=root, tilt=0, pivot=None):
            return box(side+"_"+tag, (s*x, y, z), size, color, parent, pivot, s*tilt)
        part("crown", 7, 57, 0, (3, 14, 6), "brass", head, -22.5)
        part("temple", 7, 51, 0, (3, 9, 9), "slate", head)
        part("cheek", 5, 48, -6, (3, 7, 3), "ivory", head, -22.5)
        part("collar_tip", 12, 44, 0, (13, 3, 9), "gold", root, 22.5)
        part("shoulder", 14, 39, 0, (8, 10, 10), "slate", root, 45)
        part("shield", 15, 40, -4, (8, 8, 4), "ivory", root, 45)
        part("badge", 15, 40, -7, (4, 4, 3), "gold", root, 45)
        part("rib", 7, 31, -1, (4, 11, 7), "ivory", root, -22.5)
        for j in range(3):
            part(f"stole_{j}", 2.5+j*4, 14+j*2, 0, (4, 20-j*3, 7), "pearl" if j!=1 else "slate",
                 root, 0 if j==0 else 22.5)
            part(f"hem_{j}", 2.5+j*4, 4+j*3.5, -1, (4, 2, 8), "brass", root, 0 if j==0 else 22.5)
        hand = part("palm", 20, 26, -7, (8, 8, 7), "ivory", root, 0, (s*20, 30, -7))
        part("cuff", 20, 31, -7, (10, 3, 9), "brass", hand)
        part("sigil", 20, 26, -11, (4, 4, 2), "teal", hand, 45)
        part("thumb", 15, 24, -8, (3, 5, 4), "pearl", hand, -22.5)
        for j in range(4):
            part(f"digit_{j}", 17+j*2, 20, -7, (1.6, 5 if 0<j<3 else 4, 4), "pearl", hand)
            part(f"knuckle_{j}", 17+j*2, 22, -7, (1.8, 1, 4.5), "brass", hand)
        m.beat(hand,1,1.8*s,"position")
        m.strike(hand,1,9,-4,"position")
        m.strike(hand,2,25*s,-18*s)
        for j, angle in enumerate((45, 0, -45)):
            a = angle*pi/180
            def feather(tag, distance, offset, z, size, color, parent, pivot=None):
                x=11+distance*cos(a)-offset*sin(a)
                y=37+distance*sin(a)+offset*cos(a)
                return part(f"wing{j}_{tag}",x,y,z,size,color,parent,angle,pivot)
            wing=feather("spar",15,0,5,(32,4,4),"slate",root)
            m.pivots[wing]=[s*11,37,5]
            feather("fillet",16,0,2.5,(30,1.5,1),"gold",wing)
            for k in range(4):
                length=24-k*3
                distance=21+length/2-k*3
                feather(f"blade{k}",distance,2-k*3,4-k*.5,(length,2.8,3),"ivory",wing)
                feather(f"tip{k}",distance+length/2,2-k*3,4-k*.5,(3,2.9,3.1),"brass",wing)
                feather(f"groove{k}",distance,2-k*3,2-k*.5,(length-2,.75,1),"patina",wing)
            m.beat(wing,2,s*(4+j*2))
            m.strike(wing,2,s*(12-j*9),s*(j-1)*20)
    SOURCE.mkdir(parents=True,exist_ok=True)
    (ROOT/"build/cloudforge").mkdir(parents=True,exist_ok=True)
    m.write(source=SOURCE, painter=enamel, style="enamel")


if __name__ == "__main__":
    warden()
