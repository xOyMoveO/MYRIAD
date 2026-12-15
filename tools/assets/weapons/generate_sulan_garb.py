"""Generate Sulan's toggleable third-person cosmetics (ponytail, celadon bow, feather shoulder guard, short capelet)."""

from itertools import count
import json
from pathlib import Path
import sys
from uuid import NAMESPACE_URL, uuid5

ROOT = Path(__file__).resolve().parents[3]
SOURCE = ROOT / "art_source/sulan-cloud"
ASSETS = ROOT / "src/main/resources/assets/myriad"
NAME = "sulan_garb"

sys.path.insert(0, str(ROOT / ".agents/skills/minecraft-ai-generate-bbmodel/scripts"))
import generate_bbmodel as compiler

PALETTE = {
    "hair_dark": "#2C1F1A",
    "hair_mid": "#3D2D26",
    "hair_hi": "#543F34",
    "porcelain": "#F1F5EA",
    "jade": "#8BDAC5",
    "celadon": "#287C77",
    "celadon_deep": "#1B4E4C",
    "gold_light": "#E5CB8A",
    "gold_mid": "#C4A05A",
    "silk_light": "#A8E5D4",
}

# Vanilla player bone attachment pivots (in blockbench pixels, same convention as generate_cendu_mantle.py)
PIVOTS = {
    "ponytail": (0, -6.5, 4.25),
    "bow": (0, -6.5, 4.25),
    "shoulder_l": (6.0, 1.0, 0.0),
    "shoulder_r": (-6.0, 1.0, 0.0),
    "cape": (0.0, 0.5, 2.5),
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

    # 1. High dark-brown ponytail (non-overlapping stepped tiers, 0 coplanar Z-fighting)
    box("ponytail", "hair_dark", 0.0, -7.25, 4.75, 2.25, 1.75, 2.0)
    box("ponytail", "hair_mid", 0.0, -5.5, 5.75, 2.5, 3.25, 2.0)
    box("ponytail", "hair_hi", 0.0, -4.75, 6.875, 1.5, 2.25, 0.25)
    box("ponytail", "hair_mid", 0.0, -2.25, 6.625, 2.0, 2.75, 1.75)
    box("ponytail", "hair_dark", 0.0, 0.5, 7.125, 1.375, 2.25, 1.25)
    box("ponytail", "hair_hi", -1.375, -3.75, 6.0, 0.5, 2.5, 1.25)
    box("ponytail", "hair_hi", 1.375, -3.75, 6.0, 0.5, 2.5, 1.25)

    # 2. Pale celadon silk hair-tie bow (clean non-overlapping boxes)
    box("bow", "celadon", 0.0, -6.75, 4.375, 1.125, 1.0, 0.625)
    box("bow", "gold_light", 0.0, -6.625, 4.875, 0.625, 0.625, 0.375)
    box("bow", "jade", -1.4375, -7.125, 4.5, 1.75, 1.125, 0.5)
    box("bow", "jade", 1.4375, -7.125, 4.5, 1.75, 1.125, 0.5)
    box("bow", "silk_light", -1.4375, -6.875, 4.875, 1.25, 0.625, 0.25)
    box("bow", "silk_light", 1.4375, -6.875, 4.875, 1.25, 0.625, 0.25)

    # 3. Left feather-shaped porcelain & gold shoulder ornament (0 coplanar overlaps)
    lx = 6.0
    box("shoulder_l", "celadon", lx, -0.5, 0.0, 5.0, 1.5, 4.75)
    box("shoulder_l", "porcelain", lx + 0.375, -1.625, 0.0, 5.25, 1.125, 4.25)
    box("shoulder_l", "jade", lx + 1.0, -2.375, -0.25, 3.5, 0.75, 3.25)
    box("shoulder_l", "porcelain", lx + 1.625, -3.0, 0.125, 2.5, 0.625, 2.5)
    box("shoulder_l", "gold_light", lx - 0.875, -0.5, -2.625, 1.5, 1.5, 0.5)
    box("shoulder_l", "jade", lx - 0.875, -0.25, -3.0, 0.875, 0.875, 0.25)
    box("shoulder_l", "gold_mid", lx + 0.25, 1.0, 0.0, 5.125, 0.5, 4.875)
    # Slim forearm wrap accent (non-overlapping with gold trim above)
    box("shoulder_l", "gold_light", lx, 6.375, 0.0, 4.625, 0.375, 4.625)
    box("shoulder_l", "celadon_deep", lx, 6.75, 0.0, 4.5, 2.5, 4.5)

    # 4. Right shoulder light celadon trim & forearm bracer
    rx = -6.0
    box("shoulder_r", "porcelain", rx, -0.25, 0.0, 4.75, 1.0, 4.625)
    box("shoulder_r", "jade", rx - 0.25, 0.75, 0.0, 4.875, 0.5, 4.75)
    box("shoulder_r", "gold_mid", rx - 0.25, 1.25, 0.0, 4.875, 0.375, 4.75)
    box("shoulder_r", "gold_light", rx, 6.375, 0.0, 4.625, 0.375, 4.625)
    box("shoulder_r", "celadon_deep", rx, 6.75, 0.0, 4.5, 2.5, 4.5)

    # 5. Short celadon-ivory capelet (stacked cleanly along Y, 0 coplanar overlaps)
    box("cape", "celadon", 0.0, 0.25, 2.75, 9.5, 2.0, 0.75)
    box("cape", "porcelain", 0.0, 2.25, 3.0, 10.0, 4.5, 0.625)
    box("cape", "jade", 0.0, 6.75, 3.125, 10.25, 1.125, 0.5)
    box("cape", "gold_light", 0.0, 7.875, 3.125, 10.25, 0.375, 0.625)
    # Layered feather-cut hem tabs along bottom of short capelet
    for idx, dx in enumerate((-3.5, -1.75, 0.0, 1.75, 3.5)):
        drop = 0.75 if idx in (1, 2, 3) else 0.375
        box("cape", "porcelain" if idx % 2 == 0 else "silk_light", dx, 8.25, 3.25, 1.5, drop + 0.75, 0.375)

    return {
        "meta": {"name": NAME, "description": "Sulan third-person cosmetics (ponytail, bow, feather shoulder, short capelet)", "schema_version": 1},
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
        "credit": f"MYRIAD Sulan Garb / art_source/sulan-cloud/{NAME}.spec.json",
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
