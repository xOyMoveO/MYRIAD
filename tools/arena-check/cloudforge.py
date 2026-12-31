# /// script
# requires-python = ">=3.10"
# dependencies = ["nbtlib==2.0.4", "pillow", "numpy"]
# ///
"""CF-1 survey and deterministic arena export. Layout shared with the 3D design specification."""
from bisect import bisect_right
from collections import defaultdict, deque
import gzip
import hashlib
from heapq import heappush, heappop
from io import BytesIO
import json
from math import atan2, cos, hypot, pi, sin
from pathlib import Path
from tempfile import TemporaryDirectory
from zipfile import ZipFile, ZipInfo, ZIP_DEFLATED

import nbtlib as nbt
import numpy as np
from PIL import Image, ImageDraw

import prepare_ai_map as importer
from package_cherry_flat import ROOT, OVERWORLD
from cherry_terrain import pack

SPEC = json.loads((ROOT / "docs/design/cloudforge-layout.json").read_bytes())
NODES = SPEC["nodes"]
MAP = "cloudforge_3v3_v1"
TEMPO = "cloudforge_v1"
DEST = ROOT / "maps/cloudforge"
ASSETS = ROOT / "src/main/resources/assets/myriad/textures"
GATES = [row[3:] for row in SPEC["whenOpen"]]
STEPS = SPEC["profileSteps"]
CARDINAL = ((0, 1), (1, 0), (0, -1), (-1, 0))
NEAR = CARDINAL + ((1, 1), (1, -1), (-1, 1), (-1, -1))


def height(x, z):
    """Feet height in half-blocks."""
    b = bisect_right(STEPS["baseAbsX"], abs(x))
    n = min(bisect_right(STEPS["terraceAbsX"], abs(x)), bisect_right(STEPS["terraceMinusZ"], -z))
    s = 4 - bisect_right(STEPS["southZ"], z)
    c = bisect_right(STEPS["basinMinusZ"], -z)
    return 162 + min(max(b, n), s) - c


def box(x, y, z, w, d):
    return {(i, j) for i in range(x-w//2, x+w//2+1) for j in range(z-d//2, z+d//2+1)}


def road(a, b, radius, *_):
    _, _, x, _, z = NODES[a]
    _, _, u, _, v = NODES[b]
    dx, dz = u-x, v-z
    length = dx*dx + dz*dz
    for i in range(min(x, u)-radius, max(x, u)+radius+1):
        for j in range(min(z, v)-radius, max(z, v)+radius+1):
            t = min(length, max(0, (i-x)*dx + (j-z)*dz)) / max(length, 1)
            if (i-x-dx*t)**2 + (j-z-dz*t)**2 <= radius**2 + 1e-9:
                yield i, j


def floor():
    cells = {(x, z) for z in range(31, 39) for x in range(-28, 29) if abs(x) <= 4*(38-z)}
    for link in SPEC["always"] + SPEC["whenOpen"]:
        cells.update(road(*link))
    for node, radius in SPEC["plateausByNodeAndRadius"]:
        cells.update(road(node, node, radius))
    for x, y, z, w, d in SPEC["brush"]:
        cells.update(box(x, y, z, w, d))
        cells.update(box(x + (3 if x > 0 else -3) if w == 3 else x, y,
                         z if w == 3 else z + (3 if z < 0 else -3), w, d))
    for p in GATES:
        cells -= box(*p, 9, 3)
        cells |= box(*p, 5, 3)
    return cells


def verify(cells):
    assert (len(NODES), len(SPEC["always"]), len(GATES), len(cells)) == (37, 60, 4, 10662)
    assert all((-x, z) in cells for x, z in cells)
    assert all(height(x, z) == 2*y for _, _, x, y, z in NODES)
    for x, z in cells:
        for i, j in NEAR:
            if (x+i, z+j) in cells:
                assert abs(height(x, z) - height(x+i, z+j)) <= 1
    for state, want in SPEC["survey"]["states"].items():
        walk = cells.copy()
        for x, y, z in GATES:
            if ("N" if z < 0 else "S") not in state:
                walk -= box(x, y, z, 5, 3)
        for _, key, x, y, z in NODES:
            if key.endswith(("_high", "_outer", "_crystal")):
                size = 5 if key.endswith("_crystal") else 3
                walk -= box(x, y, z, size, size)
        digest = hashlib.sha256("".join(f"{x},{z},{height(x,z)}\n" for x,z in sorted(walk)).encode()).hexdigest()
        assert len(walk) == want["centres"] and digest == want["sha256"], (state, len(walk), digest)
        pending = [(0, 34, 0)]
        dist = {}
        while pending:
            length, x, z = heappop(pending)
            if (x, z) in dist:
                continue
            dist[x, z] = length
            for i, j in NEAR:
                if (x+i, z+j) in walk and (x+i, z) in walk and (x, z+j) in walk and (x+i, z+j) not in dist:
                    heappush(pending, (length+hypot(i, j), x+i, z+j))
        assert len(dist) == len(walk)
        actual = [round(dist[p], 3) for p in [(30, -30), (28, 31), (0, -58), (0, 38)]]
        assert actual == want["from34"], actual
        print(state, len(walk), actual, digest)


def configs():
    lane = dict(enabledLanes=["mid"], towerTiers=[1, 3], manualPaths=["mid"], laneCorners={},
                towers=[], crystals=[], fountains=[], paths={"mid": [
                    dict(slot=i, x=x, y=y, z=z) for i, (x,y,z) in enumerate(SPEC["laneSlotsXYZ"], 1)]})
    points, brushes = [], []
    for _, key, x, y, z in NODES:
        pos = dict(x=x, y=y, z=z)
        team = dict(faction="guardian" if x < 0 else "destruction", **pos)
        if key.endswith(("_high", "_outer")):
            lane["towers"].append(dict(lane="mid", tier=3 if key.endswith("_high") else 1, **team))
        elif key.endswith("_crystal"):
            lane["crystals"].append(team)
        elif key.endswith("_home") and "scout" not in key:
            lane["fountains"].append(team)
        else:
            for tag, kind in {"walker":"cherry_heavy_walker", "jade":"cherry_jade_beast",
                              "scout":"cherry_scout_bot", "hare":"cherry_frost_hare",
                              "spring":"cloudforge_spring", "forge":"cloudforge_forge",
                              "rift":"cherry_rift_crab"}.items():
                if tag in key:
                    points.append(dict(id=key, type=kind, **pos))
    assert len(points) == 15
    for x, y, z, w, d in SPEC["brush"]:
        key = ("w" if x < 0 else "e") + ("_n" if z < 0 else "_s") + ("_inner" if w == 3 else "_outer")
        brushes.append(dict(id=key, x1=x-w//2, y1=y, z1=z-d//2, x2=x+w//2, y2=y+2, z2=z+d//2))
    corners = [(-140,-70), (140,-70), (140,54), (-140,54)]
    # Compact footprint lookup shared by all server-side landing checks.
    walk = floor()
    rows = ["".join(str(height(x,z)-158) if (x,z) in walk else "." for x in range(-140,141))
            for z in range(-70,55)]
    banks = dict(feet=rows,schema=1, rules=TEMPO, nodes=NODES, gates=GATES, supply=SPEC["supplyXYZ"],
                 bounds=SPEC["boundsInclusiveXZ"], walk=SPEC["survey"]["states"]["NS"]["sha256"],
                 routes=[[15,16,18],[27,28,18],[21,22,24,23],[31,32,24,23]])
    return {"myriad_lane_layout":lane, "myriad_brush_zones":{"brushes":brushes},
            "myriad_monster_spawns":{"points":points}, "myriad_vein_spawns":dict(enabled=False,attribute={},large={}),
            "myriad_match_tempo":dict(profile=TEMPO, mapId=MAP, banks=banks),
            "myriad_minimap":dict(backdrop="myriad:minimap/maps/"+MAP, corners=[
                dict(slot=i, x=x, y=81, z=z) for i,(x,z) in enumerate(corners, 1)])}


def relief(cells):
    """Classify enclosed rock islands before cutting drainage channels."""
    dry = {(x,z) for x in range(-140,141) for z in range(-70,55)} - cells
    bank, peaks = {}, {}
    while dry:
        first = dry.pop()
        island, stack = {first}, [first]
        while stack:
            x,z = stack.pop()
            for i,j in CARDINAL:
                p = x+i, z+j
                if p in dry:
                    dry.remove(p)
                    stack.append(p)
                    island.add(p)
        ridge = len(island)>400 and (-140,-70) not in island
        shoulder = any((x+i,z) in island for x,y,z in GATES for i in (-3,3))
        frontier = deque()
        for x,z in island:
            adjacent = [height(x+i,z+j) for i,j in NEAR if (x+i,z+j) in cells]
            if adjacent:
                top = (max(adjacent)+1)//2
                if ridge or shoulder:
                    peaks[x,z] = top+4
                    frontier.append((x,z,top,1))
                else:
                    bank[x,z] = top+4
        while frontier:
            x,z,h,k = frontier.popleft()
            for i,j in CARDINAL:
                p = x+i,z+j
                if p in island and p not in peaks:
                    peaks[p] = h+4+(min(2,k//2) if ridge else 0)
                    frontier.append((*p,h,k+1))
    for p in SPEC["sightBreaks"]:
        for q in box(*p):
            peaks[q] = max(p[1]+4, peaks.get(q,0), bank.get(q,0))
    return bank, peaks


def terrain(cells):
    bank, peaks = relief(cells)
    # Solid lower bed, dry cuts and two distant, distinct silhouettes.
    blocks = {}
    def fill(x,z,lo,hi,material):
        for y in range(lo,hi+1):
            blocks[x,y,z] = material
    for x in range(-159,160):
        a = abs(x)
        for z in range(-80,80):
            p = x,z
            h = height(x,z)
            noise = (a*373+z*901+a*z*61) % 101
            if p in cells:
                fill(x,z,64,h//2-2,"tuff")
                edge = any((x+i,z+j) not in cells for i,j in CARDINAL)
                mat = ("dark_prismarine" if edge else
                       "stone_bricks" if noise<18 else "polished_andesite" if noise<62 else "smooth_stone")
                if edge and noise<14:
                    mat = "waxed_exposed_cut_copper"
                blocks[x,h//2-1,z] = mat
                if h%2:
                    blocks[x,h//2,z] = mat+"_slab" if mat!="stone_bricks" else "stone_brick_slab"
                continue
            if p in bank or p in peaks:
                top = peaks.get(p,bank.get(p))
                fill(x,z,64,top-4,"tuff")
                fill(x,z,top-3,top-2,"polished_tuff" if p in bank else "deepslate_bricks")
                blocks[x,top-1,z] = ("waxed_weathered_cut_copper" if p in bank and noise<20 else
                        "tuff_bricks" if p in bank else "calcite" if z<0 else "terracotta")
                continue
            bottom = 72 + noise%3
            fill(x,z,64,bottom,"deepslate")
            if z < -70 or a > 144 and z < 0:
                rise = min(max(-z-70, a-144),11)
                top = min(112,75+int(rise*(2.3+cos(a*.27+z*.16)))+noise%3)
                if a<110 and z>=-79:
                    top = min(top,83)
                fill(x,z,bottom+1,top-3,"diorite")
                fill(x,z,top-2,top,"calcite")
            if z>55 or a>144 and z>=0:
                rise = min(max(z-55, a-144),16)
                top = min(102,74+int(rise*(1.2+.56*cos(a*.22-z*.18)))+noise%3)
                if a<15 and z<71:
                    top = min(top,82)
                for y in range(bottom+1,top+1):
                    blocks[x,y,z] = ("terracotta","red_sandstone","brown_terracotta","orange_terracotta")[(y//3)%4]
    # White fluted buttresses on the north, layered ore and casting ribs on the south.
    fixed = set().union(*(box(*p) for p in SPEC["sightBreaks"]))
    for (x,z),top in peaks.items():
        north = z<0
        rib = (abs(x)*5+abs(z)*3)%13
        for y in range(top-4,top):
            if north:
                mat = "calcite" if rib<6 else "polished_diorite" if rib<10 else "smooth_quartz"
                if y==top-3:
                    mat="oxidized_copper" if rib<5 else "waxed_weathered_cut_copper"
            else:
                mat = ("red_sandstone","terracotta","brown_terracotta","smooth_red_sandstone")[(y+abs(x)//9)%4]
                if rib<3:
                    mat="waxed_exposed_cut_copper" if y==top-2 else "polished_blackstone_bricks"
            blocks[x,y,z] = mat
        if (x,z) in fixed:
            blocks[x,top-1,z] = "waxed_oxidized_cut_copper" if north else "waxed_cut_copper"
    for (x,z),top in bank.items():
        # Four full cubes from the highest adjacent surface stop a jumping eye on either side.
        stripe=(abs(x)*3+abs(z)*5)%17
        north=z<0
        blocks[x,top-4,z]="polished_deepslate"
        blocks[x,top-3,z]="polished_tuff" if north else "polished_blackstone_bricks"
        blocks[x,top-2,z]="quartz_bricks" if north else "red_sandstone"
        blocks[x,top-1,z]="waxed_oxidized_cut_copper" if north else "waxed_exposed_cut_copper"
        if stripe in (0,1):
            blocks[x,top-3,z]="sea_lantern" if north else "ochre_froglight"
            blocks[x,top-2,z]="chiseled_tuff_bricks"
            blocks[x,top-1,z]="waxed_cut_copper"
        elif stripe in (5,6,7):
            blocks[x,top-2,z]="calcite" if north else "cut_red_sandstone"
            blocks[x,top-3,z]="tuff_bricks" if north else "brown_terracotta"
    # Small cypress groves outside the channel. Keep canopies off roads and sight breaks.
    for sx in (-1,1):
        for cx,cz in ((20,-54),(41,-45),(50,-47),(73,-42),(86,-42),(104,-28),(114,-20),(129,-17),(143,-13)):
            for k in range(3):
                x,z=sx*(cx+k*3),cz-(k%2)*3
                high=91+(cx+k*5)%7
                fill(x,z,72,high-2,"stripped_dark_oak_log")
                for y in range(82,high+1):
                    radius=min(2,(high-y+1)//3)
                    for dx in range(-radius,radius+1):
                        for dz in range(-radius,radius+1):
                            if abs(dx)+abs(dz)>radius+1 or (x+dx,z+dz) in cells:
                                continue
                            blocks[x+dx,y,z+dz]="green_terracotta" if (dx+dz+y)%5==0 else "dark_prismarine"
    # Bronze-framed crucibles in the lower cut, lit from within.
    for sign in (-1,1):
        for a,z in ((18,48),(44,45),(69,48),(92,45),(106,29),(124,20)):
            for x in range(-4,5):
                for dz in range(-4,5):
                    r=hypot(x,dz)
                    if r>4 or (sign*a+x,z+dz) in cells:
                        continue
                    top=85+(a%7)
                    fill(sign*a+x,z+dz,72,top,"red_nether_bricks")
                    for y in (80,top-2,top):
                        blocks[sign*a+x,y,z+dz]="waxed_exposed_cut_copper" if r>=3 else "shroomlight"
                    if r>3 and (x==0 or dz==0):
                        fill(sign*a+x,z+dz,top+1,top+3,"waxed_cut_copper")
    for cx,_,cz in GATES:
        for x,z in box(cx,81,cz,5,3):
            fill(x,z,81,83,"chiseled_tuff_bricks")
    # Double arcade with bronze cornices, glass spillways and central collector.
    for x in range(-108,109):
        dx = abs(x%12-6)
        for z in range(-79,-72):
            for y in range(75,104):
                k = (97 if y<=97 else 103)-y
                if k==0 or dx>=5 or (k<=5 and hypot(dx,6-k)>5.2):
                    blocks[x,y,z] = ("waxed_oxidized_cut_copper" if k==0 else
                                     "smooth_quartz" if z in (-79,-73) else "quartz_bricks")
            if abs(z+76)<=1:
                blocks[x,103,z] = "cyan_stained_glass"
        if abs(x)%24<=1:
            fill(x,-72,76,102,"light_blue_stained_glass")
            blocks[x,97,-72] = "sea_lantern"
    for x in range(-13,14):
        for y in range(-13,14):
            r = hypot(x,y)
            spoke = abs(sin(6*atan2(y,x)))*r < 3.2
            if r<=13 and (r>=10.9 or r<=3 or spoke):
                for z in range(67,70):
                    blocks[x,91+y,z] = ("ochre_froglight" if r<=1.5 or r>11 and spoke else
                            "waxed_exposed_cut_copper" if r<12 else "waxed_cut_copper")
    for sign in (-1,1):
        for cx,top in ((62,97),(74,102)):
            for x in range(-5,6):
                for z in range(62,74):
                    if hypot(x,z-68)<=5:
                        fill(sign*cx+x,z,76,top,"red_nether_bricks")
                        for y in (top-8,top-3,top):
                            blocks[sign*cx+x,y,z] = "waxed_cut_copper"
                if abs(x)<=2:
                    fill(sign*cx+x,63,top-7,top-5,"shroomlight")
    return blocks, bank, peaks


def regions(blocks):
    groups = defaultdict(list)
    for cx in range(-10,10):
        for cz in range(-6,5):
            sections = nbt.List[nbt.Compound]()
            for cy in range(-4,20):
                palette = {("air", ()):0}
                cells = np.zeros(4096,dtype=np.uint16)
                if 4<=cy<=7:
                    for i in range(4096):
                        name = blocks.get((cx*16+i%16,cy*16+i//256,cz*16+i//16%16))
                        if name:
                            props = (("type","bottom"),("waterlogged","false")) if name.endswith("_slab") else ()
                            cells[i] = palette.setdefault((name,props),len(palette))
                sections.append(nbt.Compound({"Y":nbt.Byte(cy), "block_states":pack(list(palette),cells),
                    "biomes":nbt.Compound({"palette":nbt.List[nbt.String](["minecraft:the_void"])})}))
            chunk = nbt.File({"DataVersion":nbt.Int(5023),"Status":nbt.String("minecraft:full"),
                "xPos":nbt.Int(cx),"yPos":nbt.Int(-4),"zPos":nbt.Int(cz),"sections":sections})
            groups[cx//32,cz//32].append((cz%32*32+cx%32,importer.encoded(chunk)))
    return {f"region/r.{x}.{z}.mca":bytes(importer.region_file(rows)) for (x,z),rows in groups.items()}


def minimap(cells, bank, peaks):
    grass = set().union(*(box(*p) for p in SPEC["brush"]))
    result = Image.new("RGB",(1960,868))
    draw = ImageDraw.Draw(result)
    for x in range(-140,141):
        for z in range(-70,55):
            p = x,z
            h = height(*p)-158
            color = (32,48,57) if z<0 else (58,45,46)
            if p in cells:
                color = (188+4*h,166+5*h,128+6*h)
            if p in bank:
                color = (98,129,130) if z<0 else (148,95,58)
            if p in peaks:
                k = (peaks[p]-80)*5
                color = (68+k,97+k,103+k) if z<0 else (98+k,61+k,48+k)
            if p in grass:
                color = (38,155,99)
            i,j = (x+140)*7-3,(z+70)*7-3
            draw.rectangle((i,j,i+6,j+6),color)
    path = ASSETS / f"gui/minimap/maps/{MAP}.png"
    result.save(path)
    return path


def info(data):
    return hashlib.sha256(data).hexdigest()


def bundle(files, path, root=""):
    with ZipFile(path,"w") as output:
        for name,data in sorted(files.items()):
            output.writestr(ZipInfo(root+name),data,compress_type=ZIP_DEFLATED,compresslevel=9)
    return info(path.read_bytes())


def package():
    import package_duel as duel
    cells = floor()
    verify(cells)
    blocks, bank, peaks = terrain(cells)
    for x,z in cells:
        h = height(x,z)
        if any((x,y,z) in blocks for y in range((h+1)//2,113)):
            assert any((x,z) in box(*p,5,3) for p in GATES), (x,z)
    # Check all edge and corner contacts, including sloped approaches. Every layer is full.
    edges=0
    for x,z in cells:
        for i,j in NEAR:
            if (x+i,z+j) in cells:
                continue
            base=(height(x,z)+1)//2
            for y in range(base,base+4):
                mat=blocks[x+i,y,z+j]
                assert not mat.endswith(("_slab","glass")), (x,z,y,mat)
            edges+=1
    print("Guarded edge contacts",edges)
    area = regions(blocks)
    png = minimap(cells,bank,peaks)
    cfg = configs()
    data = {key+".json":json.dumps(value,separators=(",",":")).encode() for key,value in cfg.items()}
    DEST.mkdir(exist_ok=True)
    (DEST/"contract.json").write_text(json.dumps(cfg,indent=2)+"\n")
    addon = {**{"dimensions/myriad/arena_3v3/"+key:v for key,v in area.items()},
             **{"myriad_arenas/cloudforge/"+key:v for key,v in data.items()}}
    release = {"mapId":MAP, "profile":TEMPO, "backdrop":info(png.read_bytes()),
               "addon":bundle(addon,DEST/"arena.zip")}
    base = duel.base_world()
    world = {key:v for key,v in base.items() if key not in duel.OLD_REGIONS and not key.startswith("myriad_arenas/")}
    world.update({f"{OVERWORLD}/{key}":v for key,v in area.items()})
    world.update({"myriad_arenas/3v3/"+key:v for key,v in data.items()})
    world["myriad_arena_selection.json"] = b'{"mode":"3v3","dimension":"minecraft:overworld","mapId":"cloudforge_3v3_v1"}'
    for name in ("level.dat","data/minecraft/game_rules.dat",duel.cherry.SPAWN_TICKETS):
        root = nbt.File.parse(BytesIO(gzip.decompress(world[name])))
        if name=="level.dat":
            d = root["Data"]
            d["LevelName"] = nbt.String("万象 · 双岸 · 云铸峡")
            d["difficulty_settings"]["difficulty"] = nbt.String("normal")
            d["spawn"]["pos"] = nbt.IntArray([0,81,0])
            d["spawn"]["yaw"] = nbt.Float(-90)
            d["DayTime"] = nbt.Long(6000)
        elif name.endswith("rules.dat"):
            for rule in ("spawn_mobs spawn_monsters spawn_wandering_traders spawn_patrols spawn_phantoms raids "
                         "mob_griefing block_drops mob_drops advance_weather advance_time projectiles_can_break_blocks").split():
                root["data"]["minecraft:"+rule] = nbt.Byte(0)
            for key in ("random_tick_speed","respawn_radius","fire_spread_radius_around_player"):
                root["data"]["minecraft:"+key] = nbt.Int(0)
        else:
            root["data"]["tickets"][0]["chunk_pos"] = nbt.IntArray([0,0])
        world[name] = gzip.compress(importer.encoded(root),mtime=0)
    release["resources"] = info(world["resourcepacks/resources.zip"])
    out = ROOT/"build/cloudforge"
    out.mkdir(parents=True,exist_ok=True)
    release["single"] = bundle(world,out/"cloudforge.zip","Cloudforge/")
    with TemporaryDirectory() as temp:
        with ZipFile(out/"cloudforge.zip") as z:
            z.extractall(temp)
        release.update(importer.prepare(Path(temp)/"Cloudforge",inspect=True))
    assert release["chunkCount"] == 220
    dome = duel.read_archive(duel.RELEASE/duel.BUNDLE,duel.WORLD,duel.BASE|duel.NEW_REGIONS|{duel.CONFIG})
    world.update({name:dome[name] for name in duel.NEW_REGIONS|{duel.CONFIG}})
    release["dual"] = bundle(world,out/"cloudforge-dome.zip","Cloudforge_Dome/")
    managed = {k.replace(str(OVERWORLD),"dimensions/myriad/arena_3v3"):v for k,v in world.items()
               if k.startswith(("myriad_arenas/",str(OVERWORLD)+"/region/"))}
    managed["myriad_arena_selection.json"] = world["myriad_arena_selection.json"].replace(b"minecraft:overworld",b"myriad:arena_3v3")
    release["realm"] = bundle(managed,out/"cloudforge-realm.zip")
    (DEST/"cloudforge.json").write_text(json.dumps(release,indent=2)+"\n")
    print(release)


if __name__ == "__main__":
    package()
