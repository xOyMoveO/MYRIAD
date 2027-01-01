"""Export Yinzhe's living chitin weapon (Qianya) and jointed Xianxia/gu garments from editable cuboid specs.

Guarantees 0 coplanar Z-fighting overlaps across every generated model:
- qianya & qianya_open use the dedicated 512x512 per-face painted atlas myriad:item/qianya
- yinzhe_garb_* (13 models) use the shared myriad:item/yinzhe_garb atlas expected by HeroGarbChecks.
"""
import argparse
import hashlib
import json
import subprocess
import sys
import uuid
from pathlib import Path

ROOT = Path(__file__).resolve().parents[3]
sys.path.insert(0, str(ROOT / "tools/assets/weapons"))
sys.path.insert(0, str(ROOT / ".agents/skills/minecraft-ai-generate-bbmodel/scripts"))
import generate_bbmodel as bb_compiler
from paint_qianya import ATLAS_H, ATLAS_W, build_qianya_atlas, qianya_faces

ART = ROOT / "art_source/yinzhe-gu"
ASSETS = ROOT / "src/main/resources/assets/myriad"
GEN = ROOT / ".agents/skills/minecraft-ai-generate-bbmodel/scripts/generate_bbmodel.py"
COPLANAR = ROOT / "tools/model-check/check_coplanar.py"

# 16 padded 64x64 swatches for the 13 yinzhe_garb_* models:
# 0 obsidian hair/shadow, 1 dark purple chitin, 2 amethyst plate, 3 violet sheen/sash,
# 4 aged bronze, 5 burnished gold, 6 bright gold highlight, 7 deep teal lining,
# 8 luminous emerald venom, 9 bright emerald glint, 10 royal purple glow, 11 magenta core,
# 12 dark ink Daoist robe, 13 deep cyan-teal collar/hem, 14 pale bone charm, 15 crimson blood-gu.
COLORS = (
    "14101f 281f39 463661 704e91 "
    "6f4620 bd853c f6da7e 134d42 "
    "32cc8e affad2 ab42de f49aff "
    "16243a 145052 e6dfd4 8c1d40"
).split()
HIGHLIGHTS = ("241b36 372b52 60417e 875daf 926237 d9a656 ffe5a8 24796b "
              "4befad d9ffef c565ff ffd1ff 233857 207271 ffffef b63056").split()
GLOW_SWATCHES = {8, 9, 10, 11}
WEAPON_EMISSION = {
    "iris": 14,
    "glint": 15,
    "vein": 12,
    "maw_core": 13,
    "maw_spark": 15,
    "maw_crest": 12,
    "edge": 4,
    "tip": 3,
}
PARTS = []


def box(label, x, y, z, w, h, d, ink, glow=False):
    """Add a cuboid centered at (8+x, 8+y, 8+z) with size (w, h, d) for yinzhe_garb_* models."""
    pos = [round(8.0 + v - span * 0.5, 5) for v, span in zip((x, y, z), (w, h, d))]
    size = [round(float(s), 5) for s in (w, h, d)]
    faces = {}
    # All six sides use the same dye. The previous "shade" of the navy coat was pink.
    u, v = 64 * (ink % 4) + 32, 64 * (ink // 4) + 32
    for face, (width, height) in (("north",(w,h)), ("south",(w,h)), ("west",(d,h)),
                                  ("east",(d,h)), ("up",(w,d)), ("down",(w,d))):
        dx, dy = max(.5, width*2), max(.5, height*2)
        assert max(dx, dy) <= 30, label
        faces[face] = dict(uv=[u-dx, v-dy, u+dx, v+dy])
    part_id = f"{label}_{'glow_' if glow or ink in GLOW_SWATCHES else ''}{len(PARTS)}"
    PARTS.append(dict(id=part_id, pos=pos, size=size, uv_mode="per_face", faces=faces))


def qbox(role, x, y, z, w, h, d, boxes, *, sign=0, progress=0.0, step_span=1.0 / 18.0):
    """Add a Qianya weapon cuboid with tailored 512x512 per-face UVs."""
    pos = [round(8.0 + v - span * 0.5, 5) for v, span in zip((x, y, z), (w, h, d))]
    size = [round(float(s), 5) for s in (w, h, d)]
    faces = qianya_faces(role, boxes, pos=pos, size=size, sign=sign, progress=progress, step_span=step_span)
    part_id = f"{role}_{len(PARTS)}"
    PARTS.append(dict(id=part_id, pos=pos, size=size, uv_mode="per_face", faces=faces))


def write(path, data):
    path.write_text(json.dumps(data, ensure_ascii=False, indent=2) + "\n", encoding="utf8")


def export_weapon(name, png_bytes):
    """Export qianya or qianya_open with its dedicated 512x512 painted per-face atlas."""
    spec_data = dict(
        meta=dict(name=name),
        target="item",
        atlas=dict(width=ATLAS_W, height=ATLAS_H, regions=[]),
        parts=PARTS,
    )
    spec_path, bb_path = [ART / (name + ext) for ext in (".spec.json", ".bbmodel")]
    write(spec_path, spec_data)
    bb_compiler.validate_schema(spec_data)
    bb_compiler.validate_geometry(spec_data)
    model = bb_compiler.build_bbmodel(spec_data, ATLAS_W, ATLAS_H, png_bytes, "qianya.png", preserve_subgrid=True)
    issues = bb_compiler.validate_bbmodel(model, spec_data)
    if issues:
        raise ValueError(f"{name} bbmodel validation issues: {issues}")
    keys = {e["uuid"]: str(uuid.uuid5(uuid.NAMESPACE_URL, name + "/" + e["name"])) for e in model["elements"]}
    for e in model["elements"]:
        e["uuid"] = keys[e["uuid"]]
        role = e["name"].rsplit("_", 1)[0]
        if role in WEAPON_EMISSION:
            e["light_emission"] = WEAPON_EMISSION[role]
    model["meta"].update(model_format="java_block", format_version="4.10")
    model["outliner"] = [keys[x] for x in model["outliner"]]
    model["textures"][0]["uuid"] = str(uuid.uuid5(uuid.NAMESPACE_URL, name + "/qianya"))
    model["textures"][0].update(name="qianya.png", folder="item", namespace="myriad")
    display = {
        "gui": dict(rotation=[0, 15, -38], translation=[-1, -2, 0], scale=[0.62] * 3),
        "thirdperson_righthand": dict(rotation=[12, -82, 0], translation=[0, -1, 1], scale=[0.87] * 3),
        "thirdperson_lefthand": dict(rotation=[12, 82, 0], translation=[0, -1, 1], scale=[0.87] * 3),
    }
    model["display"] = display
    write(bb_path, model)

    elements = []
    for e in model["elements"]:
        role = e["name"].rsplit("_", 1)[0]
        emission = WEAPON_EMISSION.get(role, 0)
        faces = {}
        for face, f in e["faces"].items():
            face_obj = dict(
                texture="#0",
                uv=[round(v * 16.0 / (ATLAS_W if i % 2 == 0 else ATLAS_H), 5) for i, v in enumerate(f["uv"])],
            )
            if emission > 0:
                face_obj["light_emission"] = emission
            faces[face] = face_obj
        elements.append({"name": e["name"], "from": e["from"], "to": e["to"], "faces": faces})
    runtime = dict(
        credit=f"MYRIAD / art_source/yinzhe-gu/{name}.spec.json",
        myriad_source_sha256=hashlib.sha256(spec_path.read_bytes()).hexdigest(),
        ambientocclusion=False,
        gui_light="front",
        textures={"0": "myriad:item/qianya", "particle": "myriad:item/qianya"},
        elements=elements,
        display=display,
    )
    (ASSETS / "models/item" / (name + ".json")).write_text(
        json.dumps(runtime, separators=(",", ":")) + "\n", encoding="utf8"
    )
    write(ASSETS / "items" / (name + ".json"), dict(model=dict(type="minecraft:model", model="myriad:item/" + name)))
    PARTS.clear()


def export(name, weapon=False):
    atlas = dict(
        width=256,
        height=256,
        regions=[
            dict(
                id=f"tone_{i}",
                rect=[64 * (i % 4), 64 * (i // 4), 64, 64],
                fill="#" + color,
            )
            for i, color in enumerate(COLORS)
        ] + [
            dict(
                id=f"fold_{i}",
                rect=[64 * (i % 4) + 23, 64 * (i // 4), 4, 64],
                fill="#" + color,
            )
            for i, color in enumerate(HIGHLIGHTS)
        ],
    )
    spec, bb = [ART / (name + ext) for ext in (".spec.json", ".bbmodel")]
    write(spec, dict(meta=dict(name=name), target="item", atlas=atlas, parts=PARTS))
    subprocess.run(
        [
            sys.executable,
            str(GEN),
            str(spec),
            "-o",
            str(bb),
            "--preserve-subgrid",
            "--png",
            str(ASSETS / "textures/item/yinzhe_garb.png"),
        ],
        check=True,
    )
    model = json.loads(bb.read_text(encoding="utf8"))
    keys = {e["uuid"]: str(uuid.uuid5(uuid.NAMESPACE_URL, name + "/" + e["name"])) for e in model["elements"]}
    for e in model["elements"]:
        e["uuid"] = keys[e["uuid"]]
    model["outliner"] = [keys[x] for x in model["outliner"]]
    model["textures"][0]["uuid"] = str(uuid.uuid5(uuid.NAMESPACE_URL, name + "/skin"))
    model["textures"][0]["name"] = "yinzhe_garb.png"
    write(bb, model)
    elements = []
    for e in model["elements"]:
        emissive = "_glow_" in e["name"]
        faces = {}
        for face, f in e["faces"].items():
            face_obj = dict(
                texture="#0",
                uv=[round(v / 16, 6) for v in f["uv"]],
            )
            if emissive:
                face_obj["light_emission"] = 12
            faces[face] = face_obj
        elements.append({"name": e["name"], "from": e["from"], "to": e["to"], "faces": faces})
    runtime = dict(
        ambientocclusion=False,
        gui_light="front",
        textures={"0": "myriad:item/yinzhe_garb", "particle": "myriad:item/yinzhe_garb"},
        elements=elements,
    )
    (ASSETS / "models/item" / (name + ".json")).write_text(
        json.dumps(runtime, separators=(",", ":")) + "\n", encoding="utf8"
    )
    write(ASSETS / "items" / (name + ".json"), dict(model=dict(type="minecraft:model", model="myriad:item/" + name)))
    PARTS.clear()


# ---------------------------------------------------------------------------
# 1. Weapon: Qianya (qianya & qianya_open)
# Charred obsidian chitin vambrace, antique bronze chased filigree, ornate Gu-Eye brooch,
# twin curved serrated jaws with continuous obsidian -> amethyst -> emerald iridescence.
# ---------------------------------------------------------------------------
def blade(opened, png_bytes, boxes):
    qbox("tang", 0, -1.0, 0, 1.46, 6.8, 1.46, boxes)
    for i in range(5):
        w = 3.7 + i * 0.34
        y = -3.9 + i * 1.46
        d = 3.35 + i * 0.13
        qbox("plate", 0, y, 0, w, 1.32, d, boxes)
        qbox("rim", 0, y - 0.62, 0, w + 0.18, 0.18, d + 0.18, boxes)
        for sign in (-1, 1):
            qbox("spur", sign * (w * 0.5 + 0.14), y + 0.24, 0, 0.46, 1.18, 1.52, boxes, sign=sign)
            qbox("spike", sign * (w * 0.5 + 0.34), y + 0.94, 0, 0.24, 0.58, 0.72, boxes, sign=sign)
            qbox("vein", 0, y, sign * (d * 0.5 + 0.10), 0.40, 0.78, 0.18, boxes, sign=sign)
    for sign in (-1, 1):
        qbox("setting", 0, 2.55, sign * 2.08, 2.76, 2.44, 0.30, boxes, sign=sign)
        qbox("gem", 0, 2.60, sign * 2.34, 1.96, 1.84, 0.34, boxes, sign=sign)
        qbox("iris", 0, 2.64, sign * 2.58, 0.68, 1.56, 0.16, boxes, sign=sign)
        qbox("glint", 0.16, 2.98, sign * 2.72, 0.32, 0.42, 0.14, boxes, sign=sign)
    # Central energy maw core revealed when mandibles flare open (fully transformed / bite / inspect).
    if opened:
        qbox("maw_core", 0, 6.2, 0, 1.15, 2.8, 0.62, boxes)
        qbox("maw_spark", 0, 6.9, 0, 0.55, 1.8, 0.84, boxes)
        qbox("maw_crest", 0, 4.35, 0, 1.75, 0.72, 0.92, boxes)
    for sign in (-1, 1):
        steps = 18 if sign > 0 else 14
        span = 1.0 / steps
        for i in range(steps):
            progress = i / steps
            spread = (2.15 * progress + 0.35) if opened else 0.0
            x = sign * (1.72 + 3.45 * progress - 4.75 * progress**2 + spread)
            y = 3.55 + i * 0.88
            w = (2.22 if sign > 0 else 1.76) * (1.0 - progress) + 0.36
            d = 1.92 - 1.32 * progress
            # Step heights and depths slightly distinct per layer & per side so zero faces share planes.
            y_jit = y + (0.015 if sign > 0 else -0.015)
            qbox("jaw", x, y_jit, 0, w, 0.78, d, boxes, sign=sign, progress=progress, step_span=span)
            qbox("gold", x + sign * (w * 0.5 + 0.11), y_jit + 0.01, 0, 0.24, 0.68, d + 0.08, boxes, sign=sign, progress=progress, step_span=span)
            qbox("edge", x - sign * (w * 0.5 + 0.11), y_jit - 0.01, 0, 0.24, 0.62, d + 0.14, boxes, sign=sign, progress=progress, step_span=span)
            if i % 3 == 1 and i < steps - 3:
                qbox("fang", x - sign * (w * 0.5 + 0.46), y_jit - 0.18, 0, 0.66, 0.44, d * 0.58, boxes, sign=sign, progress=progress, step_span=span)
                qbox("tip", x - sign * (w * 0.5 + 0.82), y_jit - 0.40, 0, 0.28, 0.24, d * 0.36, boxes, sign=sign, progress=progress, step_span=span)
            if i % 4 == 0 and i < steps - 4:
                qbox("joint", x, y_jit + 0.11, 0, w * 0.62, 0.48, d + 0.28, boxes, sign=sign, progress=progress, step_span=span)
    export_weapon("qianya_open" if opened else "qianya", png_bytes)


# ---------------------------------------------------------------------------
# 2. Symmetrical Jointed Chitin Back-Legs (yinzhe_garb_leg & yinzhe_garb_tip)
# Centered on X=0 (curving in dorsal-ventral Z only) so left & right pairs mirror cleanly
# with positive scale via HeroGarbRenderer yaw/roll!
# ---------------------------------------------------------------------------
def build_back_legs():
    # Upper femur: thick bronze-purple chitin segment arching backward-upward with glowing violet joint runes.
    for i in range(12):
        u = i / 11.0
        w = 1.42 + 0.32 * (1.0 - abs(u - 0.35) * 1.4)
        d = w * 0.92
        z = -0.10 * i + 0.025 * i * i
        y = i * 0.98 + 0.48
        box("femur", 0, y, z, w, 0.90, d, 1 if i % 2 == 0 else 2)
        box("ridge", 0, y + 0.02, z + d * 0.5 + 0.12, w * 0.44, 0.82, 0.22, 5)
        if i % 3 == 0:
            box("collar", 0, y + 0.06, z, w + 0.28, 0.46, d + 0.26, 3)
            box("rune", 0, y + 0.08, z - d * 0.5 - 0.14, w * 0.52, 0.32, 0.22, 10, glow=True)
    # Knee joint bulb at top of femur
    box("knee", 0, 12.1, 2.0, 2.05, 1.35, 1.95, 4)
    box("knee_core", 0, 12.12, 2.0, 2.25, 0.58, 0.72, 10, glow=True)
    export("yinzhe_garb_leg")

    # Lower tarsus / hook claw: long tapering scythe-blade tip curving forward-downward.
    for i in range(13):
        u = i / 12.0
        w = (1.0 - u) * 1.56 + 0.24
        d = w * 0.88
        z = 0.03 * i * i - 0.05 * i
        y = i * 0.96 + 0.46
        box("tarsus", 0, y, z, w, 0.88, d, 1 if i % 2 == 0 else 2)
        box("trim", 0, y - 0.02, z + d * 0.5 + 0.10, max(0.18, w * 0.38), 0.78, 0.18, 6 if i > 8 else 5)
        if i % 4 == 1 and i < 10:
            box("barb", 0, y + 0.04, z - d * 0.5 - 0.16, w * 0.48, 0.42, 0.28, 10, glow=True)
    export("yinzhe_garb_tip")


# ---------------------------------------------------------------------------
# 3. Five Gu Insect Species (mother, needle, blood, child, king) — 0 coplanar!
# ---------------------------------------------------------------------------
def build_insects():
    specs = [
        ("mother", 10, 1.08, 1, 2),
        ("needle", 8, 0.54, 7, 8),
        ("blood", 11, 0.78, 15, 11),
        ("child", 8, 0.62, 2, 3),
        ("king", 6, 1.52, 4, 5),
    ]
    for name, tone, size, body_ink, plate_ink in specs:
        box("thorax", 0, 0, 0, 2.1 * size, 4.48 * size, 1.45 * size, 0)
        box("head", 0, 2.48 * size, 0, 1.65 * size, 1.15 * size, 1.62 * size, 4)
        for sign in (-1, 1):
            for i in range(5):
                width = [0.72, 1.18, 1.42, 1.34, 0.88][i] * size
                wy = (1.58 - i * 0.84) * size
                # Distinct thickness per row & offset trim so adjacent wing plates never share faces.
                wd = (1.82 + (i % 2) * 0.14) * size
                wx = sign * (width * 0.5 + 0.14 * size)
                box("wing", wx, wy, 0, width, 0.74 * size, wd, body_ink if i % 2 == 0 else plate_ink)
                box("edge", sign * (width + 0.26 * size), wy + 0.03 * size, 0, 0.20 * size, 0.66 * size, wd + 0.10 * size, 5)
                if i % 2 == 0:
                    fx = sign * (width + 1.05 * size)
                    fy = (1.56 - i * 0.94) * size
                    box("foot", fx, fy, 0, 1.35 * size, 0.24 * size, 0.30 * size, 4)
                    box("hook", sign * (width + 1.78 * size), fy - 0.34 * size, 0, 0.20 * size, 0.76 * size, 0.24 * size, 6)
            box("eye", sign * 0.56 * size, 2.58 * size, 0.12 * size, 0.42 * size, 0.40 * size, 1.78 * size, tone, glow=True)
            box("horn", sign * 0.88 * size, 3.45 * size, 0.10 * size, 0.26 * size, 1.32 * size, 0.42 * size, 6)
        box("gem", 0, 0.18 * size, 0, 0.44 * size, 2.75 * size, 2.08 * size, tone, glow=True)
        if name == "king":
            # Ornate crown halo spines above the Royal Gu King.
            for k in (-2, -1, 0, 1, 2):
                box("crest", k * 1.15, 5.2 + (2 - abs(k)) * 0.65, 0.25, 0.42, 1.65 + (2 - abs(k)) * 0.45, 0.44, 6 if k % 2 == 0 else 10, glow=(k == 0))
        export("yinzhe_garb_" + name)


# ---------------------------------------------------------------------------
# 4. Xianxia Garments (robe, sleeve, hair, crown, mask, skirt)
# Model space inside GarbKit: +Y = UP, +Z = FRONT, -Z = BACK, -X = PLAYER RIGHT, +X = PLAYER LEFT.
# ---------------------------------------------------------------------------
def build_garments():
    # Layered dark-indigo Daoist tunic, crossed teal-gold collar lapels, chest medallion, waist belt + hanging bronze censer & bone charms.
    box("coat", 0, 0, 0, 8.62, 12.16, 4.55, 12)
    # Inner teal collar backing & diagonal gold-trimmed lapels on front (+Z)
    box("inner_collar", 0, 4.65, 2.30, 3.6, 2.5, 0.24, 13)
    for i in range(8):
        # Diagonal crossed robe fold across front (+Z) with staggered Z depth -> 0 coplanar overlaps!
        cx = 2.65 - i * 0.66
        cy = 5.15 - i * 0.88
        z_off = 2.40 + (i % 2) * 0.04
        box("sash", cx, cy, z_off, 1.18, 0.82, 0.26, 13 if i % 2 == 0 else 7)
        box("trim", cx + 0.68, cy - 0.02, z_off + 0.06, 0.22, 0.74, 0.22, 5)
    # Shoulder mantle / draped violet scarf across upper back (-Z) & shoulders
    box("mantle_back", 0, 4.1, -2.42, 9.2, 3.2, 0.44, 1)
    box("mantle_trim", 0, 2.38, -2.52, 9.36, 0.32, 0.36, 5)
    for sign in (-1, 1):
        box("shawl_tail", sign * 3.1, -1.6, -2.62, 1.55, 7.6, 0.30, 3)
        box("shawl_gold", sign * 3.1, -5.56, -2.68, 1.68, 0.34, 0.26, 6)
    # Gold chest medallion & hanging bell on front
    box("medallion", 0, 2.55, 2.62, 1.65, 1.65, 0.26, 5)
    box("medallion_gem", 0, 2.55, 2.82, 0.76, 0.76, 0.20, 8, glow=True)
    # Cinched waist belt, central clasp, left hip bone charm & right hip bronze gu-censer
    box("belt", 0, -3.45, 0, 8.84, 1.52, 4.92, 1)
    box("belt_rim", 0, -2.60, 0, 8.96, 0.20, 5.04, 5)
    box("clasp", 0, -3.45, 2.62, 2.05, 1.68, 0.42, 5)
    box("clasp_gem", 0, -3.45, 2.88, 0.78, 0.78, 0.22, 10, glow=True)
    # Hanging waist censer (+X left hip) & bone bead charm (-X right hip)
    box("censer_cord", 4.65, -4.3, 0.4, 0.24, 1.4, 0.24, 5)
    box("censer_pot", 4.78, -5.5, 0.4, 1.28, 1.15, 1.28, 4)
    box("censer_lid", 4.78, -4.8, 0.4, 1.05, 0.34, 1.05, 6)
    box("censer_glow", 4.78, -5.45, 0.4, 1.38, 0.26, 0.64, 10, glow=True)
    box("bone_charm", -4.68, -4.9, 0.6, 0.56, 1.48, 0.56, 14)
    box("bell_charm", -4.68, -6.0, 0.6, 0.72, 0.66, 0.72, 6)
    export("yinzhe_garb_robe")

    # Sleeves / Right chitin vambrace pauldron: overlapping segmented purple-gold chitin plates.
    box("lining", 0, -1.06, 0, 4.68, 9.88, 4.72, 12)
    box("cuff", 0, -5.12, 0, 4.94, 1.68, 4.96, 13)
    box("cuff_rim", 0, -5.94, 0, 5.02, .29, 5.04, 5)
    box("cuff_jade", 0, -5.04, 2.57, .88, .84, .23, 8)
    box("pauldron_cap", 0, 3.25, 0, 5.62, 1.28, 5.42, 1)
    box("pauldron_spur", -2.96, 3.65, 0, 0.56, 1.42, 1.85, 5)
    for i in range(6):
        w = 5.46 - i * 0.12
        d = 5.38 - i * 0.11
        y = 2.05 - i * 1.04
        box("shell", 0, y, 0, w, 0.90, d, 1 + (i % 3))
        box("edge", 0, y - 0.50, 0, w + 0.18, 0.16, d + 0.18, 5)
        if i % 2 == 1:
            box("vein", 0, y, d * 0.5 + 0.10, 0.52, 0.54, 0.18, 10, glow=True)
    export("yinzhe_garb_sleeve")

    # Long flowing black back hair with teal-purple gradient tips (attaches to back of head, -Z).
    for i in range(8):
        x = (i - 3.5) * 1.02
        h = 10.6 + ((i * 3) % 4) * 1.15
        z = (i % 2) * 0.18 - 0.09
        box("locks", x, -h * 0.5 + 4.4, z, 0.94, h, 1.18, 0 if i % 3 else 1)
        box("tips", x, -h + 3.92, z + 0.04, 0.88, 0.86, 1.06, 7 if i % 2 else 3)
    export("yinzhe_garb_hair")

    # Full Xianxia head hair shell (solid brow band covering blonde forehead down to y=+1.05 strictly above eyes, + wrap past ±4.5).
    box("crown_top", 0, 4.05, 0, 9.52, 1.85, 9.52, 0)
    box("brow_band", 0, 2.55, 4.62, 9.32, 3.00, 0.54, 0)
    box("back_hair", 0, -0.35, -4.42, 9.35, 8.25, 1.38, 0)
    box("back_sheen", 0, -1.8, -5.22, 7.8, 3.4, 0.24, 1)
    for side in (-1, 1):
        # Wrap well outside vanilla ±4.5 hat layer so zero blonde skin/hair ever bleeds through.
        box("temple", side * 4.54, 0.25, -0.15, 1.18, 7.45, 8.95, 0)
        box("cheek_lock", side * 4.44, -1.65, 4.22, 1.20, 6.25, 1.32, 1 if side > 0 else 0)
        box("cheek_tip", side * 4.44, -5.15, 4.26, 0.96, 1.05, 1.02, 7 if side > 0 else 3)
        # Antique gold ear bell + purple-teal tassel hanging visibly beside jaw
        box("ear_bell", side * 5.25, -1.35, 1.35, 0.54, 1.95, 0.62, 6)
        box("tassel", side * 5.25, -3.65, 1.35, 0.42, 2.35, 0.46, 3)
    # Layered sweeping forehead bangs (+Z front outside brow band) — staggered Z -> 0 coplanar!
    for i, h in enumerate([4.8, 3.9, 3.15, 2.85, 2.65, 2.85, 3.25, 3.95, 4.85]):
        bx = (i - 4) * 1.02
        bz = 4.82 + (i % 2) * 0.08
        box("fringe", bx, 4.28 - h * 0.5, bz, 0.96, h, 0.32, 1 if i % 3 == 1 else 0)
    # High Daoist topknot + antique gold crown band + jade core + long gold hairpin
    box("knot_band", 0, 5.20, -1.05, 3.65, 0.66, 3.65, 5)
    box("knot", 0, 6.55, -1.05, 3.25, 2.15, 3.15, 0)
    box("pin", 0, 6.15, -1.05, 9.25, 0.38, 0.40, 6)
    box("pin_bell", -4.78, 5.45, -1.05, 0.62, 1.05, 0.62, 5)
    box("pin_tassel", -4.78, 4.05, -1.05, 0.38, 1.58, 0.38, 3)
    box("inlay", 0, 5.75, 0.78, 1.42, 1.42, 0.38, 5)
    box("jade", 0, 5.75, 1.06, 0.76, 0.76, 0.26, 8, glow=True)
    export("yinzhe_garb_crown")

    # Transformed Half-Mask & Prominent Curved Bronze-Gold / Violet Chitin Horns on PLAYER'S RIGHT (-X) & Crown!
    for i in range(5):
        mw = 4.15 - i * 0.46
        mx = -2.15 - i * 0.22
        my = 1.65 - i * 0.96
        mz = 5.02 + (i % 2) * 0.06
        box("face_plate", mx, my, mz, mw, 0.88, 0.44, 1 if i % 2 == 0 else 2)
        box("gold_seam", mx + mw * 0.5 + 0.12, my, mz + 0.16, 0.24, 0.82, 0.26, 6)
    # Glowing golden-violet compound eye on right side of face (-X, +Z)
    box("gaze_socket", -2.25, 0.45, 5.38, 2.25, 0.72, 0.28, 0)
    box("gaze", -2.25, 0.45, 5.58, 1.92, 0.44, 0.22, 10, glow=True)
    box("pupil", -2.25, 0.47, 5.76, 0.48, 0.76, 0.18, 6, glow=True)
    # Bold sweeping curved chitin horns rising high & wide above the crown (bright gold/violet accents so unmistakable!).
    for i in range(9):
        u = i / 8.0
        hx = -3.45 - i * 0.78 - u * u * 1.45
        hy = 3.95 + i * 1.15 + u * 1.45
        hz = 3.85 - i * 0.18
        s = 1.88 - i * 0.14
        box("horn_r", hx, hy, hz, s, 0.96, s * 0.96, 6 if i % 3 == 0 else 4 if i % 3 == 1 else 2)
        if i % 2 == 1 and i < 8:
            box("horn_glow_r", hx, hy + 0.04, hz + s * 0.5 + 0.10, s * 0.52, 0.42, 0.24, 10, glow=True)
    for i in range(7):
        u = i / 6.0
        hx = 3.35 + i * 0.68 + u * u * 1.15
        hy = 4.05 + i * 0.98 + u * 1.15
        hz = 3.55 - i * 0.16
        s = 1.52 - i * 0.13
        box("horn_l", hx, hy, hz, s, 0.86, s * 0.94, 6 if i % 3 == 0 else 4 if i % 3 == 1 else 2)
        if i % 2 == 1 and i < 6:
            box("horn_glow_l", hx, hy + 0.04, hz + s * 0.5 + 0.10, s * 0.46, 0.36, 0.22, 10, glow=True)
    export("yinzhe_garb_mask")

    # Flowing split Xianxia robe skirt panels (attached to legs) with teal inner hem, gold trim & trailing violet ribbon.
    box("silk", 0, .2, 0, 4.55, 8.18, 4.63, 12)
    box("gaiter", 0, -5.43, 0, 4.71, 4.66, 4.73, 1)
    box("shoe", 0, -6.85, .45, 4.86, 1.93, 5.82, 0)
    box("shoe_trim", 0, -6.13, .5, 4.92, .27, 5.89, 5)
    for i in range(8):
        w = 4.65 + i * 0.10
        d = 4.78 + i * 0.08
        y = 3.85 - i * 0.98
        box("hem", 0, y, 0, w, 1.02, d, 12 if i < 6 else 13)
        box("trim_front", 1.38, y - 0.02, d * 0.5 + 0.12, 0.28, 0.82, 0.22, 5)
        box("ribbon_side", -w * 0.5 - 0.14, y + 0.02, -0.35, 0.24, 0.84, 1.32, 3)
    box("border", 0, -3.72, 0, 5.56, 0.30, 5.52, 4)
    box("border_gold", 0, -3.48, 0, 5.66, 0.16, 5.62, 6)
    export("yinzhe_garb_skirt")


def render_previews(out_dir: Path) -> None:
    """Render front/rear/side/isometric studio sheets for qianya and qianya_open."""
    from PIL import Image, ImageDraw
    sys.path.insert(0, str(ROOT / "tools/assets/models"))
    from render_bbmodel import render

    out_dir.mkdir(parents=True, exist_ok=True)
    for name in ("qianya", "qianya_open"):
        bb_path = ART / f"{name}.bbmodel"
        views = [
            render(bb_path, view="front", size=(420, 760), background="#23222c"),
            render(bb_path, view="rear", size=(420, 760), background="#23222c"),
            render(bb_path, view="side", size=(340, 760), background="#23222c"),
            render(bb_path, view="isometric", size=(480, 760), background="#23222c"),
        ]
        total_w = sum(im.width for im in views)
        sheet = Image.new("RGBA", (total_w, 760), "#23222c")
        draw = ImageDraw.Draw(sheet)
        x = 0
        for im in views:
            sheet.paste(im, (x, 0))
            if x > 0:
                draw.line((x, 0, x, 759), fill="#4a465c", width=2)
            x += im.width
        sheet.save(out_dir / f"{name}-sheet.png")


def main():
    parser = argparse.ArgumentParser(description="Build YinZhe weapon (Qianya) and 3P garment models.")
    parser.add_argument("--weapon-only", action="store_true", help="Only rebuild qianya, qianya_open, and qianya.png")
    parser.add_argument("--preview", type=Path, help="Render multi-angle weapon preview sheets to this directory")
    args = parser.parse_args()

    png_bytes, boxes = build_qianya_atlas()
    (ASSETS / "textures/item/qianya.png").write_bytes(png_bytes)
    blade(False, png_bytes, boxes)
    blade(True, png_bytes, boxes)

    if not args.weapon_only:
        build_back_legs()
        build_insects()
        build_garments()

    names = ["qianya", "qianya_open"] if args.weapon_only else [
        "qianya", "qianya_open", "yinzhe_garb_leg", "yinzhe_garb_tip",
        "yinzhe_garb_mother", "yinzhe_garb_needle", "yinzhe_garb_blood",
        "yinzhe_garb_child", "yinzhe_garb_king", "yinzhe_garb_robe",
        "yinzhe_garb_sleeve", "yinzhe_garb_hair", "yinzhe_garb_crown",
        "yinzhe_garb_mask", "yinzhe_garb_skirt",
    ]
    targets = [ASSETS / "models/item" / f"{n}.json" for n in names]
    subprocess.run([sys.executable, str(COPLANAR), "--strict", *[str(t) for t in targets]], check=True)
    if args.preview:
        render_previews(args.preview)
    print(f"All {len(names)} YinZhe models exported with 0 coplanar overlaps.")


if __name__ == "__main__":
    main()
