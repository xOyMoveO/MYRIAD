"""Audit the MYRIAD source tree and optional built JAR without changing files."""
import argparse
import json
import pathlib
import re
import zipfile

parser = argparse.ArgumentParser()
parser.add_argument("--jar", type=pathlib.Path)
args = parser.parse_args()
root = pathlib.Path(__file__).resolve().parents[2]
old = "xian" + "fanjie"
errors = []
files = list((root / "src").rglob("*"))
for path in files:
    if not path.is_file():
        continue
    rel = path.relative_to(root).as_posix()
    if old in rel.lower():
        errors.append("Old namespace path: " + rel)
    if path.suffix in {".java", ".json", ".bbmodel", ".cfg", ".toml", ".mcmeta"}:
        text = path.read_text(encoding="utf-8-sig")
        if old in text.lower() or re.search(r"\b" + "x" + r"fj(?:\b|_)", text, re.I):
            errors.append("Old runtime identifier: " + rel)
        if path.suffix in {".json", ".bbmodel", ".mcmeta"}:
            json.loads(text)
        if path.suffix == ".java":
            package = re.search(r"^package\s+([\w.]+);", text, re.M)
            if not package or not package[1].startswith("com.myriad"):
                errors.append("Unexpected package: " + rel)
properties = (root / "gradle.properties").read_text()
for expected in ("mod_id=six_myriad", "mod_name=6_myriad", "mod_group_id=com.myriad"):
    if expected not in properties:
        errors.append("Missing property: " + expected)
if args.jar:
    with zipfile.ZipFile(args.jar) as jar:
        names = jar.namelist()
        for required in ("com/myriad/Myriad.class", "com/myriad/MyriadClient.class",
                         "com/myriad/integration/RealmConnector.class",
                         "com/myriad/integration/RealmParticipation.class",
                         "com/myriad/integration/RealmReconnect.class",
                         "com/myriad/client/integration/RealmClientParticipation.class",
                         "data/myriad/dimension/lobby.json",
                         "data/myriad/dimension/training_ground.json",
                         "data/myriad/dimension/arena_3v3.json",
                         "data/myriad/dimension_type/lobby.json",
                         "myriad.mixins.json", "assets/myriad/lang/zh_cn.json",
                         "data/myriad/role_rework/shuo.json", "data/myriad/role_rework/rivet.json"):
            if required not in names:
                errors.append("Missing JAR entry: " + required)
        for asset in ("star-dome-3v3-1v1.zip", "release.json"):
            entry = "myriad/worlds/" + asset
            if names.count(entry) != 1:
                errors.append("Missing or duplicate bundled world entry: " + entry)
            elif jar.read(entry) != (root / "maps/duel-arena" / asset).read_bytes():
                errors.append("Bundled world differs from the map release: " + entry)
        for retired in ("data/minecraft/dimension/myriad.json",
                        "data/minecraft/dimension/training_ground.json",
                        "data/minecraft/dimension/arena_3v3.json",
                        "data/six_myriad/dimension/training_ground.json",
                        "data/six_myriad/dimension/arena_3v3.json"):
            if retired in names:
                errors.append("Retired dimension JAR entry: " + retired)
        for name in names:
            if old in name.lower():
                errors.append("Old JAR path: " + name)
            if name.endswith((".class", ".json", ".toml", ".cfg", ".mcmeta")):
                if old.encode() in jar.read(name).lower():
                    errors.append("Old JAR identifier: " + name)
        metadata = json.loads(jar.read("fabric.mod.json"))
        expected_entrypoints = {
            "main": ["com.myriad.Myriad"],
            "client": ["com.myriad.MyriadClient"],
            "zero_realm:connect/myriad": ["com.myriad.integration.RealmConnector"],
            "zero_realm:server_game_active": ["com.myriad.integration.RealmParticipation"],
            "zero_realm:client_game_active": ["com.myriad.client.integration.RealmClientParticipation"],
            "zero_realm:server_game_reconnect": ["com.myriad.integration.RealmReconnect"],
        }
        if metadata.get("id") != "six_myriad" or metadata.get("name") != "6_myriad" or metadata.get("entrypoints") != expected_entrypoints:
            errors.append("Wrong Fabric identity or entrypoints")
        if metadata.get("depends", {}).get("minecraft") != "=26.3":
            errors.append("Wrong Fabric Minecraft target")
        if "META-INF/neoforge.mods.toml" in names or "META-INF/accesstransformer.cfg" in names:
            errors.append("Retired loader metadata in Fabric release JAR")
        if jar.testzip() is not None:
            errors.append("Invalid ZIP entry in release JAR")
        if any(name.startswith(("com/myriad/acceptance/", "com/myriad/gametest/"))
               or (name.startswith("com/myriad/game/") and ("Checks" in name or "Regression" in name or "MyriadGameTests" in name))
               or "/test_instance/" in name or name == "myriad-gametest.mixins.json"
               for name in names):
            errors.append("Test adapter, fixture or regression code in release JAR")
        if any("data/myriad/test_instance/" + n + ".json" in names
               for n in ("team_signal", "control_shield", "death_recap", "match_contribution", "match_experience", "first_group", "combat_regression", "keheng", "yike", "rivet",
                         "roster_delivery", "world_time", "hero_action_time")):
            errors.append("Development-only test instance in release JAR")
if errors:
    raise SystemExit("\n".join(errors))
print("PASS: MYRIAD namespace, packages, JSON resources" + (" and release JAR" if args.jar else ""))
