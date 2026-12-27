"""Shared roster and Fabric test discovery for navigation and execution."""
import json
import re
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
JAVA = ROOT / "src/main/java/com/myriad"
INSTANCES = ROOT / "src/gametest/resources/data/myriad/test_instance"
# Historical test names that don't contain the current hero ID.
ALIASES = {
    "sulan": ("wind_cast_animation",),
    "xuanchen": ("ink_cast_animation",),
    "hanze": ("staff_first_person",),
    "qingluo": ("staff_first_person",),
    "chixiao": ("war_spirit_first_person",),
    "yunsheng": ("war_spirit_first_person",),
}


def roster():
    text = (JAVA / "character/CharacterType.java").read_text(encoding="utf-8")
    return {m[1]: (m[2], text.count("\n", 0, m.start()) + 1) for m in re.finditer(
        r'^[ \t]+[A-Z][A-Z0-9_]*\("([a-z0-9_]+)",\s*Faction\.\w+,\s*"([a-z0-9_]+)"', text, re.M)}


def instances():
    return sorted(p.relative_to(INSTANCES).with_suffix("").as_posix()
                  for p in INSTANCES.rglob("*.json") if p.is_file())


# Shared filters whose names and skill definition groups don't identify their actors.
RELATED = {
    "first_group": ("lingyuan",),  # FirstGroupRegressionChecks -> HeavenSwordChecks
    "balance_roster_sword_frost": ("lingyuan", "hanze"),
    "roster_a": ("keheng", "shuo", "tianxing", "fenjue", "xuanchen", "qingluo", "chixiao"),
    "roster_b": ("yike", "rivet", "yingxiao", "sulan", "lingyuan", "hanze", "yunsheng"),
    "vfx_lifecycle_visibility": ("lingyuan", "rivet", "hanze", "chixiao", "qingluo"),
    "long_arena_stability": ("tianxing", "hanze"),
}


def test_reasons(hero, available):
    group, _ = roster()[hero]
    reasons = {}
    for name in available:
        if hero in name.split("_"):
            reasons[name] = "同名专项"
        elif name in ALIASES.get(hero, ()):
            reasons[name] = "历史别名"
        elif name == group:
            reasons[name] = "技能定义组"
        elif hero in RELATED.get(name, ()):
            reasons[name] = "跨角色回归"
    return reasons


def hero_tests(hero, available):
    return list(test_reasons(hero, available))


def describe(hero):
    group, line = roster()[hero]
    directory = JAVA / "character/skills" / hero
    binding = directory / f"{hero.capitalize()}Rework.java"
    data = ROOT / f"src/main/resources/data/myriad/role_rework/{group}.json"
    skills = [s for s in json.loads(data.read_text(encoding="utf-8"))["skills"] if s["role"] == hero]
    source = binding.read_text(encoding="utf-8")
    targets = dict(re.findall(r"case\s+(\d+)\s*->\s*new\s+(\w+)\s*\(", source))
    local_classes = set(re.findall(r"\bclass\s+(\w+)", source))
    print(f"{hero} | {JAVA.relative_to(ROOT)}/character/CharacterType.java:{line}")
    print(f"定义 {data.relative_to(ROOT)}\n绑定 {binding.relative_to(ROOT)}")
    for skill in sorted(skills, key=lambda item: item["index"]):
        index = skill["index"]
        target = targets.get(str(index))
        path = directory / f"{target}.java"
        location = path.name if path.is_file() else "查 bind()"
        if target in local_classes:
            location = f"{binding.name}#{target}"
        print(f"  {index} {skill['name']} {skill['id']} -> {location}")

    references = set()
    for path in directory.rglob("*.java"):
        references.update(re.findall(r"\b(\w+Payload)\b", path.read_text(encoding="utf-8")))
    payloads = [p.name for p in sorted((JAVA / "network/payload").glob("*.java"))
                if p.stem in references or p.stem.lower().startswith(hero)]
    print("网络 network/payload/（直接引用或同名前缀）", ", ".join(payloads) or "检查共享同步入口")
    print("专项与关联检查")
    tests = ROOT / "src/gametest/java/com/myriad"
    registry = tests / "game/combat/CombatRegressionTests.java"
    registrations = registry.read_text(encoding="utf-8").splitlines()
    files = {p.stem: p.relative_to(tests) for p in tests.rglob("*.java")}
    for name, reason in test_reasons(hero, instances()).items():
        for n, entry in enumerate(registrations, 1):
            match = re.search(r'register\("' + re.escape(name) + r'",\s*(?:[\w.]+\.)?(\w+)::', entry)
            if match:
                print(f"  {name} [{reason}] -> {files.get(match[1], match[1])} (CombatRegressionTests:{n})")
                break
        else:
            print(f"  {name} [{reason}] -> {INSTANCES.relative_to(ROOT)}/{name}.json")
    print(f"python tools/fabric/run-ci-gametests.py --hero {hero}")
    return 0
