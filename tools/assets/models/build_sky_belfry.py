"""SKY-SKY-001. One instanced belfry, base at the origin. The crown turns as the city wakes."""
from build_cloudforge import Sculpt, ROOT
from build_sky_warden import enamel

SOURCE = ROOT / "art_source/realms/skycity/sky/sky-sky-001"


def belfry():
    m = Sculpt("sky_belfry", 16, 2, duration=40, hit=24)
    box = m.box
    root = box("vault", (0, 10, 0), (12, 20, 12), "slate")
    for i, (y, width, height, metal) in enumerate((
        (-3, 6, 5, "teal"), (-1, 13, 3, "brass"), (1, 19, 2, "ivory"),
        (3, 17, 2, "patina"), (16, 14, 1, "gold"), (19, 17, 2, "teal"),
        (20.5, 18, 1, "brass"), (22, 13, 2, "ivory"), (25, 8, 6, "patina"),
        (28, 11, 1, "gold"), (30, 6, 3, "ivory"), (32, 4, 2, "brass"),
        (36, 1, 8, "gold"))):
        box("tier"+str(i), (0, y, 0), (width, height, width), metal, root)
    for x in (-1, 1):
        for z in (-1, 1):
            key = ("w" if x < 0 else "e")+("n" if z < 0 else "s")
            box(key+"rib", (6*x, 11, 6*z), (2, 15, 2), "ivory", root)
            box(key+"cap", (7*x, 21, 7*z), (2, 5, 2), "brass", root)
            box(key+"pinnacle", (7*x, 25, 7*z), (1, 5, 1), "pearl", root)
            box(key+"arch", (4*x, 25, 4*z), (1, 6, 1), "ivory", root)
    crown = box("star", (0, 40, 0), (2, 2, 2), "light", root, tilt=45)
    box("halo", (0, 40, 0), (4, .5, 4), "brass", crown)
    m.beat(crown, 1, 12)
    m.strike(crown, 1, -15, 90)
    return m


if __name__ == "__main__":
    SOURCE.mkdir(parents=True, exist_ok=True)
    preview = ROOT / "build/cloudforge"
    preview.mkdir(parents=True, exist_ok=True)
    model = belfry()
    model.write(source=SOURCE, painter=enamel, style="enamel")
    for view in ("isometric", "front", "side"):
        (SOURCE/(view+".png")).write_bytes((preview/(model.name+"-"+view+".png")).read_bytes())
