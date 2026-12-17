"""Generate Fenjue's toggleable third-person cosmetics (iron brow crown, back furnace core & harness, asymmetric pauldrons, scorched battle cloak)."""

from itertools import count
import json
from pathlib import Path
import sys
from uuid import NAMESPACE_URL, uuid5

ROOT = Path(__file__).resolve().parents[3]
SOURCE = ROOT / "art_source/fenjue"
ASSETS = ROOT / "src/main/resources/assets/myriad"
NAME = "fenjue_garb"

sys.path.insert(0, str(ROOT / ".agents/skills/minecraft-ai-generate-bbmodel/scripts"))
import generate_bbmodel as compiler

# Palette aligned with art_source/skill_choice/tooltip/scene/fenjue.png and fenjue_flame_changdao
PALETTE = {
    "iron_dark": "#27242A",
    "iron_mid": "#3E3B44",
    "iron_hi": "#5B5763",
    "bronze_dark": "#6B4526",
    "bronze_mid": "#9C6635",
    "bronze_hi": "#CA8C47",
    "patina": "#4B7B6B",
    "cloth_dark": "#2E1616",
    "cloth_crimson": "#7A221A",
    "cloth_ember": "#C4421B",
    "ember_core": "#FF9E33",
    "ember_hot": "#FFE388",
}

# Vanilla player bone attachment pivots (in Blockbench pixels, matching generate_sulan_garb.py)
PIVOTS = {
    "crown": (0.0, -6.25, 0.0),
    "furnace": (0.0, 4.0, 2.25),
    "shoulder_l": (6.0, 1.0, 0.0),
    "shoulder_r": (-6.0, 1.0, 0.0),
    "cloak": (0.0, 6.75, 2.625),
}


def build_spec() -> dict:
    regions = [{"id": k, "rect": [i * 4, 0, 4, 4], "fill": c} for i, (k, c) in enumerate(PALETTE.items())]
    parts = []
    keys = list(PALETTE.keys())

    def box(group: str, mat: str, x: float, y: float, z: float, w: float, h: float, d: float):
        u = keys.index(mat) * 4
        face = {"region": mat, "uv": [u + 1, 1, u + 3, 3]}
        parts.append({
            "id": f"{group}_{mat}_{len(parts)}",
            "pos": [8 + x - w / 2, 8 - y - h, 8 - z - d / 2],
            "size": [w, h, d],
            "uv_mode": "per_face",
            "faces": {s: face for s in ("north", "south", "east", "west", "up", "down")},
        })

    # 1. Forged-iron brow crown & hearth crest (head bone, hidden when wearing any helmet)
    # Front/side/back iron headband wrapping strictly outside [-4..4] head box
    box("crown", "iron_dark", 0.0, -6.75, -4.25, 8.25, 1.125, 0.5)
    box("crown", "iron_dark", 0.0, -6.75, 4.25, 8.25, 1.125, 0.5)
    box("crown", "iron_mid", 4.25, -6.75, 0.0, 0.5, 1.125, 8.0)
    box("crown", "iron_mid", -4.25, -6.75, 0.0, 0.5, 1.125, 8.0)
    # Center bronze diamond crest + glowing ember inlay + flank rivets
    box("crown", "bronze_mid", 0.0, -7.25, -4.6875, 2.25, 2.0, 0.375)
    box("crown", "bronze_hi", 0.0, -7.625, -4.6875, 1.0, 0.375, 0.375)
    box("crown", "ember_core", 0.0, -6.75, -4.9375, 0.875, 1.0, 0.125)
    box("crown", "bronze_hi", -2.375, -6.5, -4.625, 0.625, 0.625, 0.25)
    box("crown", "bronze_hi", 2.375, -6.5, -4.625, 0.625, 0.625, 0.25)
    # Short rear tie knot & crimson tail tabs
    box("crown", "bronze_dark", 0.0, -6.625, 4.6875, 1.25, 0.875, 0.375)
    box("crown", "cloth_crimson", -0.875, -5.75, 4.6875, 0.625, 1.75, 0.25)
    box("crown", "cloth_crimson", 0.875, -5.75, 4.6875, 0.625, 2.25, 0.25)

    # 2. Back-mounted basalt-iron Furnace Core pack + chest harness + waist belt (body bone)
    # Flush backplate (z = 2.0625 .. 2.6875)
    box("furnace", "iron_dark", 0.0, 1.0, 2.375, 6.25, 5.75, 0.625)
    # Upper & lower heavy bronze/iron collars (non-overlapping in Y)
    box("furnace", "bronze_dark", 0.0, 0.875, 3.5, 6.75, 1.125, 1.625)
    box("furnace", "bronze_dark", 0.0, 5.625, 3.5, 6.75, 1.125, 1.625)
    # Corner forged bronze rivets on collars (strictly proud of z=4.3125)
    for rx in (-2.75, 2.75):
        box("furnace", "bronze_hi", rx, 1.125, 4.4375, 0.75, 0.625, 0.25)
        box("furnace", "bronze_hi", rx, 5.875, 4.4375, 0.75, 0.625, 0.25)
    # Verdigris patina inlay plates on upper collar (nod to fenjue.png monumental blade)
    box("furnace", "patina", 0.0, 1.0625, 4.375, 3.25, 0.75, 0.125)
    box("furnace", "patina", 0.0, 5.8125, 4.375, 3.25, 0.75, 0.125)
    # Left & right furnace armored side cheeks
    box("furnace", "iron_mid", -2.625, 2.0, 3.4375, 1.5, 3.625, 1.5)
    box("furnace", "iron_mid", 2.625, 2.0, 3.4375, 1.5, 3.625, 1.5)
    box("furnace", "iron_hi", -3.4375, 2.375, 3.4375, 0.125, 2.875, 1.0)
    box("furnace", "iron_hi", 3.4375, 2.375, 3.4375, 0.125, 2.875, 1.0)
    # Recessed hearth chamber & dark iron grate ribs
    box("furnace", "cloth_dark", 0.0, 2.0, 3.0625, 3.75, 3.625, 0.75)
    box("furnace", "cloth_ember", 0.0, 2.375, 3.5625, 2.75, 2.875, 0.25)
    box("furnace", "iron_dark", -0.875, 2.0, 3.9375, 0.375, 3.625, 0.375)
    box("furnace", "iron_dark", 0.875, 2.0, 3.9375, 0.375, 3.625, 0.375)
    box("furnace", "iron_hi", 0.0, 3.625, 3.9375, 1.375, 0.375, 0.375)
    # Twin upper exhaust vents behind shoulders (flame tongues erupt here on Overheat)
    for vx in (-2.0, 2.0):
        box("furnace", "iron_mid", vx, -0.375, 3.5, 1.5, 1.25, 1.25)
        box("furnace", "bronze_mid", vx, -0.625, 3.5, 1.75, 0.25, 1.5)
    # Front shoulder harness straps, sculpted bronze chest gorget & forged waist belt + front hearth buckle
    for sx in (-2.375, 2.375):
        box("furnace", "iron_dark", sx, -0.25, 0.0, 1.125, 0.375, 4.125)
        box("furnace", "iron_dark", sx, 0.125, -2.1875, 1.125, 9.375, 0.375)
        box("furnace", "bronze_hi", sx, 3.0, -2.4375, 0.75, 0.75, 0.125)
    # Sculpted upper chest iron-bronze gorget bar with patina inlay (gives front silhouette rich detail)
    box("furnace", "iron_mid", 0.0, 0.625, -2.375, 6.25, 1.625, 0.375)
    box("furnace", "bronze_mid", 0.0, 0.875, -2.625, 3.5, 1.125, 0.25)
    box("furnace", "patina", 0.0, 1.0625, -2.8125, 1.75, 0.75, 0.125)
    # Waist belt wrapping body cleanly (y = 9.5 .. 11.0, z = -2.3125 .. +2.3125)
    box("furnace", "iron_dark", 0.0, 9.5, -2.1875, 8.25, 1.5, 0.375)
    box("furnace", "iron_dark", 0.0, 9.5, 2.1875, 8.25, 1.5, 0.375)
    box("furnace", "iron_mid", 4.1875, 9.5, 0.0, 0.375, 1.5, 4.0)
    box("furnace", "iron_mid", -4.1875, 9.5, 0.0, 0.375, 1.5, 4.0)
    # Front bronze hearth belt buckle
    box("furnace", "bronze_mid", 0.0, 9.25, -2.5625, 2.25, 2.0, 0.375)
    box("furnace", "ember_core", 0.0, 9.75, -2.8125, 1.0, 1.0, 0.125)

    # 3. Heavy asymmetric left pauldron + ember seam + forged vambrace (leftArm bone)
    lx = 6.0
    box("shoulder_l", "iron_dark", lx + 0.125, -0.625, 0.0, 5.0, 1.625, 4.75)
    box("shoulder_l", "iron_mid", lx + 0.5, -1.75, 0.0, 5.25, 1.125, 4.5)
    box("shoulder_l", "bronze_mid", lx + 1.0, -2.375, 0.0, 4.0, 0.625, 4.0)
    box("shoulder_l", "patina", lx + 1.25, -2.75, 0.0, 2.5, 0.375, 2.75)
    # Outer ember groove & front bronze plate
    box("shoulder_l", "cloth_ember", lx + 2.75, -1.25, 0.0, 0.25, 1.375, 2.5)
    box("shoulder_l", "bronze_hi", lx - 0.625, -0.5, -2.5625, 1.375, 1.25, 0.375)
    box("shoulder_l", "bronze_dark", lx + 0.25, 1.0, 0.0, 4.875, 0.5, 4.625)
    # Left forearm fitted heavy vambrace
    box("shoulder_l", "bronze_mid", lx, 6.5, 0.0, 4.5, 0.375, 4.5)
    box("shoulder_l", "iron_dark", lx, 6.875, 0.0, 4.375, 2.25, 4.375)
    box("shoulder_l", "bronze_hi", lx + 2.3125, 7.25, 0.0, 0.25, 1.375, 1.375)

    # 4. Sculpted right sword-arm shoulder guard + fitted blade-hand bracer (rightArm bone)
    rx = -6.0
    box("shoulder_r", "iron_mid", rx - 0.125, -0.625, 0.0, 4.75, 1.375, 4.625)
    box("shoulder_r", "iron_hi", rx - 0.5, -1.25, 0.0, 3.75, 0.625, 3.875)
    box("shoulder_r", "bronze_dark", rx - 0.25, 0.75, 0.0, 4.875, 0.5, 4.75)
    box("shoulder_r", "bronze_hi", rx - 2.625, -0.375, 0.0, 0.25, 1.125, 2.25)
    # Right forearm fitted leather-and-iron sword bracer
    box("shoulder_r", "bronze_mid", rx, 6.5, 0.0, 4.5, 0.375, 4.5)
    box("shoulder_r", "cloth_dark", rx, 6.875, 0.0, 4.375, 2.25, 4.375)
    box("shoulder_r", "iron_hi", rx - 2.3125, 7.25, 0.0, 0.25, 1.25, 1.25)

    # 5. Scorched crimson-charcoal half-cloak hanging below furnace pack (body bone, dynamic sway)
    box("cloak", "cloth_dark", 0.0, 6.75, 2.75, 8.75, 1.75, 0.5)
    box("cloak", "cloth_crimson", 0.0, 8.5, 2.875, 9.25, 3.75, 0.5)
    box("cloak", "cloth_ember", 0.0, 12.25, 3.0, 9.5, 0.875, 0.375)
    box("cloak", "bronze_dark", 0.0, 13.125, 3.0, 9.5, 0.375, 0.5)
    # Asymmetric scorched flame-cut hem tabs (longer on left heavy side)
    hem_specs = [
        (-3.5, 1.875, "cloth_dark"),
        (-1.75, 2.25, "cloth_crimson"),
        (0.0, 1.5, "cloth_ember"),
        (1.75, 1.25, "cloth_crimson"),
        (3.5, 0.875, "cloth_dark"),
    ]
    for dx, drop, mat in hem_specs:
        box("cloak", mat, dx, 13.5, 3.0625, 1.5, drop, 0.375)

    return {
        "meta": {
            "name": NAME,
            "description": "Fenjue third-person cosmetics (iron brow crown, back furnace core & harness, asymmetric pauldrons, scorched battle cloak)",
            "schema_version": 1,
        },
        "target": "item",
        "atlas": {"width": 64, "height": 16, "regions": regions},
        "parts": parts,
        "face_details": [],
    }


def export_group(model: dict, group: str, pivot: tuple[float, float, float]) -> dict:
    w, h = model["resolution"]["width"], model["resolution"]["height"]
    tex = f"myriad:item/{NAME}"
    px, py, pz = pivot
    elements = []
    for cube in model["elements"]:
        if not cube["name"].startswith(group + "_"):
            continue
        el = {
            "name": cube["name"],
            "from": [round(v - d, 4) for v, d in zip(cube["from"], (px, -py, -pz))],
            "to": [round(v - d, 4) for v, d in zip(cube["to"], (px, -py, -pz))],
            "faces": {},
        }
        for side, face in cube["faces"].items():
            l, t, r, b = face["uv"]
            el["faces"][side] = {
                "uv": [round(l * 16 / w, 4), round(t * 16 / h, 4), round(r * 16 / w, 4), round(b * 16 / h, 4)],
                "texture": "#0",
            }
        elements.append(el)
    return {
        "credit": f"MYRIAD Fenjue Garb / art_source/fenjue/{NAME}.spec.json",
        "ambientocclusion": False,
        "gui_light": "front",
        "textures": {"0": tex, "particle": tex},
        "elements": elements,
    }


def write_json(path: Path, data: dict):
    path.write_text(json.dumps(data, indent=2) + "\n", encoding="utf-8", newline="\n")


def main():
    SOURCE.mkdir(parents=True, exist_ok=True)
    spec = build_spec()
    compiler.validate_schema(spec)
    serial = count()
    compiler._uuid = lambda: str(uuid5(NAMESPACE_URL, f"myriad:{NAME}/{next(serial)}"))
    compiler._snap = lambda value: round(value * 8) / 8
    tex = compiler.render_atlas(spec, 64, 16)
    model = compiler.build_bbmodel(spec, 64, 16, tex, f"{NAME}.png")
    errors = compiler.validate_geometry(spec) + compiler.validate_bbmodel(model, spec)
    if errors:
        raise ValueError(errors)
    model["meta"].update(model_format="java_block", format_version="4.10")
    model["textures"][0].update(name=f"{NAME}.png", folder="item", namespace="myriad")

    write_json(SOURCE / f"{NAME}.spec.json", spec)
    write_json(SOURCE / f"{NAME}.bbmodel", model)
    (ASSETS / f"textures/item/{NAME}.png").write_bytes(tex)

    for group, pivot in PIVOTS.items():
        part_name = f"{NAME}_{group}"
        write_json(ASSETS / f"models/item/{part_name}.json", export_group(model, group, pivot))
        write_json(
            ASSETS / f"items/{part_name}.json",
            {"model": {"type": "minecraft:model", "model": f"myriad:item/{part_name}"}},
        )

    print(f"{NAME}: {len(model['elements'])} cuboids exported across {len(PIVOTS)} bone groups")


if __name__ == "__main__":
    main()
