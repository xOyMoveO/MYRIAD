"""Export editable UI masters with librsvg. No network, screenshot crops or system fonts."""
import argparse
import json
from hashlib import sha256
from pathlib import Path
import subprocess
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[2]
SRC = ROOT / "art_source/ui"
OUT = ROOT / "src/main/resources/assets/myriad/textures/gui/astral"
ET.register_namespace("", "http://www.w3.org/2000/svg")
ET.register_namespace("xlink", "http://www.w3.org/1999/xlink")
# Lossless design handoff masters (art_source/interface/art/) and optimized runtime PNG8 outputs.
MASTER_SCENES = {
    "title": "03184451bca74f4368602879ffc32bf6f259ceff7e98e0de51cc3ce40c32357c",
    "lobby": "e83e688137fc3fd8bafd6bd6874137ef4700881b002022bc0abe223a4ace1be9",
    "thunder": "cfe08384d7f096537eaef69ad682f6542a6c22c12fdbf13cf45ee3176dec2dae",
    "lane": "fe16871ca88e25ae60db61e78be50cfd7c3775501a6b0a25ddd060a8baea31a3",
    "starfield": "23f32903a6f5c20a1afd42511880572166089cab82b28f5768b3a697f10440a6",
}
SCENES = {
    "title": "cb1c176d00c795cbf24c8f3f73cee20eeb62862780fe710d6e2532968f245203",
    "lobby": "b16d82195eaff3c95479de8f6be6767a60c17faf2b5e181a64d3776cc1fd1211",
    "thunder": "9494df7f0c1ce1407c534cf477d180ec86fb8f97b21599df7c2d56c416b462a9",
    "lane": "8d77bcf84549a55beff930c3bcdc532738f0d411687c549019415baba14db375",
    "starfield": "c7dc6c6ebfebb8eea59f72b8398795d69f73a5a33a9f411fca35737141802eea",
}
RASTER_STATS = {
    "stats/strength": "15315a222b278431677c43dbb4c350a8ed7e1e7f1c523165647ed47140663df4",
    "stats/wisdom": "3cc28be3a23a8a4e49a42d47b03a9d91394f802d0c310a1cafd87e516d58dc0a",
    "stats/attack_speed": "7d131b9b3c03976202ada687aa774855cd1003837e03bd598cee7fc0cdd79f1e",
    "stats/defense": "4acf5142ad399b17aa53439108359a02caf576c06c4aacb5b2438813d99e5ff3",
    "stats/haste": "cc7bc773d2aee9aa886cc8535a026597f5cdb5388c05980622f11879cb1d511b",
    "stats/movement": "d46f089ac418f8a4f49429feed8b7303b25664d79af88e8bd6e5e55c563894d0",
}


def svg(source, name, width, height):
    root = ET.parse(SRC / f"{source}.svg").getroot()
    if not name:
        return ET.tostring(root)
    # Preserve definitions and export one named layer in local coordinates.
    layer = root.find(f".//*[@id='{name}']")
    if layer is None:
        raise ValueError(f"Unknown layer {name} in {source}.svg")
    for group in list(root):
        if not group.tag.endswith(("}defs", "}title")):
            root.remove(group)
    if name == "sigil":
        ET.SubElement(root, "{http://www.w3.org/2000/svg}use", {"{http://www.w3.org/1999/xlink}href": "#sigil"})
    else:
        layer.attrib.pop("transform", None)
        root.append(layer)
    root.attrib.update(width=str(width), height=str(height), viewBox=f"0 0 {width} {height}")
    return ET.tostring(root)


def write(path, data, check):
    if check:
        if not path.is_file() or path.read_bytes() != data:
            raise SystemExit(f"Stale texture: {path}")
    else:
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_bytes(data)


def export(destination, data, check):
    write(OUT / (destination + ".png"), data, check)


def inventory(check):
    for part in ("slot", "equipment", "hotbar", "craft", "portrait"):
        w, h = (28, 40) if part == "portrait" else (18, 18)
        render("inventory", "inventory/" + part, check, part, w, h, size=w * 4)
    # 4x pixels over a 48x48 logical nine-slice. Keep the title rule in the top cap.
    scaling = {"type": "nine_slice", "width": 48, "height": 48,
               "border": {"left": 12, "top": 23, "right": 12, "bottom": 11}, "stretch_inner": True}
    meta = (json.dumps({"gui": {"scaling": scaling}}, indent=2) + "\n").encode()
    palette = {"common": "#bbcadf", "uncommon": "#62eabe", "rare": "#71c6ff",
               "epic": "#c495ff", "myriad": "#ffd384"}
    for rarity, color in palette.items():
        for part in ("background", "frame"):
            root = ET.fromstring(svg("inventory", part, 48, 48))
            root.set("color", color)
            data = subprocess.check_output(["rsvg-convert", "-w", "192"], input=ET.tostring(root))
            path = OUT.parent / "sprites/tooltip/astral" / f"{rarity}_{part}.png"
            write(path, data, check)
            write(path.with_suffix(".png.mcmeta"), meta, check)


def render(source, destination, check, layer=None, width=128, height=128, size=None):
    command = ["rsvg-convert"]
    if size:
        command.extend(["-w", str(size)])
    data = subprocess.check_output(command, input=svg(source, layer, width, height))
    export(destination, data, check)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--check", action="store_true", help="verify all outputs without writing")
    parser.add_argument("--art", type=Path, help="optional design handoff art_source/interface/art directory")
    args = parser.parse_args()
    for scene, digest in (MASTER_SCENES if args.art else SCENES).items():
        source = (args.art or OUT) / (scene + ".png")
        data = source.read_bytes()
        if sha256(data).hexdigest() != digest:
            raise SystemExit(f"Unexpected handoff art: {source}")
        if args.art and not args.check:
            export(scene, data, False)
            subprocess.run(["uv", "run", str(ROOT / "tools/fabric/mod_size.py"), "optimize-png", str(OUT / (scene + ".png"))], check=True)
    for stat, digest in RASTER_STATS.items():
        source = OUT / (stat + ".png")
        data = source.read_bytes()
        if sha256(data).hexdigest() != digest:
            raise SystemExit(f"Unexpected stat icon art: {source}")
    inventory(args.check)
    render("brand", "logo", args.check)
    render("brand", "sigil", args.check, "sigil", size=512)
    render("mark", "mark", args.check)
    render("controls", "panel", args.check, "panel")
    for state in ("normal", "hover", "pressed", "disabled", "selected", "focus"):
        button = "button_" + state
        render("controls", button, args.check, button, 256, 96)
    for group in ET.parse(SRC / "icons.svg").getroot().findall("{*}g"):
        icon = group.attrib["id"]
        render("icons", "icons/" + icon, args.check, icon)


if __name__ == "__main__":
    main()
