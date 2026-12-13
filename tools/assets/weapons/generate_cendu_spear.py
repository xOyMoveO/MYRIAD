"""Regenerate the editable Tide Gauge and its Minecraft item model from the asset spec."""

from base64 import b64decode
from io import BytesIO
from itertools import count
import json
import math
from pathlib import Path
import sys
from uuid import NAMESPACE_URL, uuid5

from PIL import Image
from paint_cendu_spear import paint_atlas


ROOT = Path(__file__).resolve().parents[3]
SOURCE = ROOT / "art_source/cendu"
ASSETS = ROOT / "src/main/resources/assets/myriad"
NAME = "liangchao_spear"
ITEM = ASSETS / f"models/item/{NAME}.json"
TEXTURE = ASSETS / f"textures/item/{NAME}.png"
MODEL = SOURCE / f"{NAME}.bbmodel"
SPEC = SOURCE / f"{NAME}.spec.json"
THIRD_PERSON_PIVOT_Y = 11.5
THIRD_PERSON_ROTATION = [22, 0, 0]
THIRD_PERSON_SCALE = 0.75
THIRD_PERSON_FIST = (0.0, -1.5, 0.0)


def _rotate_xyz(point, angles_deg):
    x, y, z = point
    # Minecraft ItemTransform.apply applies JOML rotationXYZ: Z acts first, then Y, then X.
    rz = math.radians(angles_deg[2])
    cz, sz = math.cos(rz), math.sin(rz)
    x, y = x * cz - y * sz, x * sz + y * cz
    ry = math.radians(angles_deg[1])
    cy, sy = math.cos(ry), math.sin(ry)
    x, z = x * cy + z * sy, -x * sy + z * cy
    rx = math.radians(angles_deg[0])
    cx, sx = math.cos(rx), math.sin(rx)
    y, z = y * cx - z * sx, y * sx + z * cx
    return [x, y, z]


def _third_person_transform():
    offset = _rotate_xyz([0.0, (THIRD_PERSON_PIVOT_Y - 8.0) * THIRD_PERSON_SCALE, 0.0], THIRD_PERSON_ROTATION)
    translation = [round(THIRD_PERSON_FIST[i] - offset[i], 3) for i in range(3)]
    return {
        "rotation": list(THIRD_PERSON_ROTATION),
        "translation": translation,
        "scale": [THIRD_PERSON_SCALE] * 3,
    }


DISPLAY = {
    "thirdperson_righthand": _third_person_transform(),
    "thirdperson_lefthand": _third_person_transform(),
    "firstperson_righthand": {"rotation": [-60, -6, 15], "translation": [1.0, 2.0, .6], "scale": [.52] * 3},
    "firstperson_lefthand": {"rotation": [-60, 6, -15], "translation": [-1.0, 2.0, .6], "scale": [.52] * 3},
    "gui": {"rotation": [12, -19, -45], "translation": [0, 1, 0], "scale": [.40] * 3},
    "ground": {"rotation": [0, 0, -32], "translation": [0, 2, 0], "scale": [.34] * 3},
    "fixed": {"rotation": [0, 0, -42], "translation": [0, 0, 0], "scale": [.34] * 3},
}

sys.path.insert(0, str(ROOT / ".agents/skills/minecraft-ai-generate-bbmodel/scripts"))
import generate_bbmodel as compiler


def joinable(a, b):
    overlaps = [min(x, y) - max(u, v) for x, y, u, v in zip(a["to"], b["to"], a["from"], b["from"])]
    return min(overlaps) >= 0 and sum(overlap > 0 for overlap in overlaps) >= 2


def validate_model(model, texture):
    internal = model["textures"][0]
    if not internal["internal"] or b64decode(internal["source"].split(",", 1)[1]) != texture:
        raise ValueError("The editable model must embed the exact game texture")
    cubes = {cube["name"]: cube for cube in model["elements"]}
    if len({cube["uuid"] for cube in cubes.values()}) != len(cubes):
        raise ValueError("Cube UUIDs must be unique")
    grip = cubes["grip"]
    if not grip["from"][1] <= 8 <= grip["to"][1]:
        raise ValueError("The handle must straddle the held item origin")

    connected = {"shaft"}
    pending = set(cubes) - connected
    while pending:
        attached = {name for name in pending if any(joinable(cubes[name], cubes[other]) for other in connected)}
        if not attached:
            raise ValueError(f"Detached spear details: {', '.join(sorted(pending))}")
        connected.update(attached)
        pending.difference_update(attached)

    with Image.open(BytesIO(texture)) as image:
        alpha = image.getchannel("A")
        for cube in cubes.values():
            if not all(-16 <= a < b <= 32 for a, b in zip(cube["from"], cube["to"])):
                raise ValueError(f"Invalid Java item bounds for {cube['name']}")
            for side, face in cube["faces"].items():
                opacity = 174 if cube["name"].startswith(("glass_", "drop_")) else 255
                if alpha.crop(face["uv"]).getextrema() != (opacity, opacity):
                    raise ValueError(f"Unpainted UV on {cube['name']}.{side}")


def export_item(model):
    width, height = model["resolution"]["width"], model["resolution"]["height"]
    texture = f"myriad:item/{NAME}"
    result = {
        "credit": "Original MYRIAD Tide Gauge / art_source/cendu/liangchao_spear.spec.json",
        "ambientocclusion": False,
        "gui_light": "front",
        "textures": {"0": texture, "particle": texture},
        "elements": [],
        "display": DISPLAY,
    }
    for cube in model["elements"]:
        element = {key: cube[key] for key in ("name", "from", "to")}
        element["faces"] = {}
        for side, face in cube["faces"].items():
            left, top, right, bottom = face["uv"]
            element["faces"][side] = {"uv": [left * 16 / width, top * 16 / height,
                                               right * 16 / width, bottom * 16 / height], "texture": "#0"}
        rotations = [(axis, angle) for axis, angle in zip("xyz", cube["rotation"]) if angle]
        if rotations:
            if len(rotations) != 1 or rotations[0][1] not in (-45, -22.5, 22.5, 45):
                raise ValueError(f"Unsupported Java item rotation: {cube['name']}")
            axis, angle = rotations[0]
            element["rotation"] = {"origin": cube["origin"], "axis": axis, "angle": angle, "rescale": False}
        result["elements"].append(element)
    return result


def main():
    spec = json.loads(SPEC.read_text(encoding="utf-8"))
    serial = count()
    # The bronze rails and ribbon folds use a deliberate eighth-pixel grid.
    compiler._snap = lambda value: round(value * 8) / 8
    compiler._uuid = lambda: str(uuid5(NAMESPACE_URL, f"myriad:{NAME}/{next(serial)}"))
    compiler.validate_schema(spec)
    findings = compiler.validate_geometry(spec)
    width, height = compiler.resolve_atlas_size(spec)
    texture = paint_atlas(spec, width, height)
    model = compiler.build_bbmodel(spec, width, height, texture, f"{NAME}.png")
    findings += compiler.validate_bbmodel(model, spec)
    if findings:
        raise ValueError(findings)
    model["meta"].update(model_format="java_block", format_version="4.10")
    model["display"] = DISPLAY
    model["textures"][0].update(name=f"{NAME}.png", folder="item", namespace="myriad")
    validate_model(model, texture)
    item = export_item(model)
    MODEL.write_text(json.dumps(model, indent=2) + "\n", encoding="utf-8", newline="\n")
    ITEM.write_text(json.dumps(item, indent=2) + "\n", encoding="utf-8", newline="\n")
    # In-hand meshes replace the static strands with animated ribbons.
    for level in ("held", "mid", "far"):
        def keep(name):
            if name.startswith(("silk_", "thread_")):
                return False
            if level == "held":
                return True
            if level == "mid":
                return not name.startswith(("drop_", "neck_ring", "bevel_", "tide_tab", "breaker_"))
            return name.startswith(("blade_panel", "tip_", "glass_spine", "knot_")) or name in {
                "shaft", "grip", "neck", "crown", "blade_root", "wave_left_crest", "wave_right_crest", "pommel_ridge"}
        variant = NAME + "_" + level
        mesh = dict(item, elements=[e for e in item["elements"] if keep(e["name"])])
        validate_model(dict(model, elements=[e for e in model["elements"] if keep(e["name"])]), texture)
        ITEM.with_stem(variant).write_text(json.dumps(mesh, indent=2) + "\n", encoding="utf-8", newline="\n")
        definition = {"model": {"type": "minecraft:model", "model": "myriad:item/" + variant}}
        (ASSETS / "items" / (variant + ".json")).write_text(json.dumps(definition) + "\n", encoding="utf-8", newline="\n")
    TEXTURE.write_bytes(texture)
    print(f"{NAME}: {len(item['elements'])} connected textured cuboids, grip covers the held origin")


if __name__ == "__main__":
    main()
