"""Check live candidates, recasts and drawn states against packaged GUI sprites."""
import json
from pathlib import Path
import re
import struct

ROOT = Path(__file__).resolve().parents[2] / "src/main"
ICONS = ROOT / "resources/assets/myriad/textures/gui/sprites/skill_icons/generated"


def main():
    hud = (ROOT / "java/com/myriad/client/hud/SkillIcon.java").read_text("utf8")
    paths = dict(re.findall(r'Map.entry\("([^"]+)", "([^"]+)"\)', hud))
    candidates = {}
    for file in (ROOT / "resources/data/myriad/role_rework").glob("*.json"):
        for skill in json.loads(file.read_text("utf8"))["skills"]:
            key, role = skill["id"], skill["role"]
            if skill["iconAlias"] != key or not paths.get(key, "").startswith(role + "/"):
                raise ValueError(f"{key}: missing direct role icon")
            candidates[key] = paths[key]
    if len(set(candidates.values())) != len(candidates):
        raise ValueError("Candidates share artwork")
    for name in set(paths.values()):
        path = ICONS / (name + ".png")
        with path.open("rb") as src:
            header = src.read(24)
        if header[:8] != b"\x89PNG\r\n\x1a\n" or struct.unpack(">II", header[16:]) != (256, 256):
            raise ValueError(f"{name}: expected 256x256 PNG")
    print(f"{len(candidates)} candidates, {len(set(paths.values()))} sprites")


if __name__ == "__main__":
    main()
