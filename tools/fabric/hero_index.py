"""Shared roster and Fabric test discovery for navigation and execution."""
import json
import re
from dataclasses import dataclass
from functools import cache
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


@cache
def roster(root=ROOT):
    text = (root / "src/main/java/com/myriad/character/CharacterType.java").read_text(encoding="utf-8")
    return {m[1]: (m[2], text.count("\n", 0, m.start()) + 1) for m in re.finditer(
        r'^[ \t]+[A-Z][A-Z0-9_]*\("([a-z0-9_]+)",\s*Faction\.\w+,\s*"([a-z0-9_]+)"', text, re.M)}


def instances():
    return sorted(p.relative_to(INSTANCES).with_suffix("").as_posix()
                  for p in INSTANCES.rglob("*.json") if p.is_file())


# Shared filters whose names and skill definition groups don't identify their actors.
RELATED = {
    "damage_growth": ("qingluo",),  # DamageGrowthChecks -> SupportGrowthChecks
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
        elif hero in RELATED.get(name, ()) or hero in checks().get(name, EMPTY).actors:
            reasons[name] = "跨角色回归"
    return reasons


def hero_tests(hero, available):
    return list(test_reasons(hero, available))


def test_heroes(name):
    name = name.removeprefix("myriad:")
    return sorted(hero for hero in roster() if test_reasons(hero, [name]))


@dataclass(frozen=True)
class Check:
    sources: tuple[str, ...] = ()
    actors: tuple[str, ...] = ()


EMPTY = Check()


@cache
def checks():
    """Resolve both the combat registry and standalone Fabric test registrations."""
    files = {p.stem: p for p in (ROOT / "src/gametest/java/com/myriad").rglob("*.java")}
    sources = {}
    for registry in ("CombatRegressionTests", "MyriadGameTests", "ArenaFixtureChecks"):
        text = files[registry].read_text(encoding="utf-8")
        for name, owner, method in re.findall(
                r'(?:register\("|Identifier.parse\("myriad:)(\w+)"\)?,\s*(?:(?:[\w.]+\.)?(\w+)::(\w+)|helper ->)', text):
            sources[name] = (owner or registry, method)
        for prefix in re.findall(r'registerBattlefieldRoster\("(\w+)"', text):
            for suffix, owner in re.findall(r'register\(name \+ "(_\w+)", helper -> (\w+)\.', text):
                sources[prefix + suffix] = (owner, "")
    for mode in ("3v3", "5v5"):
        sources["arena_tower_" + mode] = ("ArenaFixtureChecks", "towerProbe")

    result = {}
    for name, (owner, method) in sources.items():
        if owner not in files:
            continue
        path = files[owner]
        dependencies = [path]
        actors = ()
        if owner not in ("CombatRegressionTests", "ArenaFixtureChecks"):
            body = path.read_text(encoding="utf-8").split("class " + owner, 1)[-1]
            if owner == "AiPolicyFixture":
                body = body.split("void " + method + "(", 1)[-1].split("}", 1)[0]
                actors = tuple(h for h in re.findall(r'"(\w+)"', body) if h in roster())
            for delegated in sorted(set(re.findall(r'\b(\w+Checks)\s*(?:\.|::)', body))):
                if delegated in files and delegated != owner:
                    dependencies.append(files[delegated])
        result[name] = Check(tuple(p.relative_to(ROOT).as_posix() for p in dependencies), actors)
    return result


def check_sources(name):
    return checks().get(name, EMPTY).sources


def runtime_prefixes(name):
    """Include indirect AI behaviour even when only the production code changed."""
    name = name.removeprefix("myriad:")
    prefixes = ()
    if name.startswith("ai_"):
        # Controllers select engines and policies at runtime. A new policy is relevant
        # even when neither the test nor its directly imported classes changed.
        prefixes = ("src/main/java/com/myriad/game/ai/", "src/main/java/com/myriad/game/lobby/AiLobby")
    elif name == "roster_pressure":
        prefixes = ("src/main/java/com/myriad/game/ai/AiHeroPlayer.java",
                    "src/main/java/com/myriad/game/ai/AiMotionController.java")
    if name in {"ai_full_match", "ai_frontline", "ai_ally_benefits", "cherry_minion_route", "cherry_small_teams"}:
        prefixes += ("src/gametest/java/com/myriad/game/match/AiMapFixture.java",
                     "tools/arena-check/prepare_ai_map.py")
    return prefixes


def skill_bindings(directory, hero):
    """Resolve the candidate index used by both navigation and the text audit."""
    binding = directory / f"{hero.capitalize()}Rework.java"
    source = binding.read_text(encoding="utf-8")
    targets = dict(re.findall(r"case\s+(\d+)\s*->\s*new\s+(\w+)\s*\(", source))
    local_classes = set(re.findall(r"\bclass\s+(\w+)", source))
    return binding, {int(i): (binding if name in local_classes else directory / f"{name}.java", name)
                     for i, name in targets.items()}


def relations(hero):
    """Distinguish explicit identifiers from naming hints. Never imply complete dynamic coverage."""
    direct = re.compile(r'\b' + hero.upper() + r'\b|"' + hero + r'"|\b' + hero.capitalize() + r'Rework\b')
    locale = json.loads((ROOT / "src/main/resources/assets/myriad/lang/zh_cn.json").read_text(encoding="utf-8"))
    names = re.split("[·、]", locale.get("character.myriad." + hero, ""))
    names = [name for name in names if len(name) >= 2]
    groups = {"AI": [], "构筑": [], "表现": [], "文案": [], "证据": []}
    for folder, group in ((JAVA / "game/ai", "AI"), (JAVA / "character", "构筑"),
                          (JAVA / "client", "表现"), (ROOT / "docs/verification", "证据"),
                          (ROOT / "src/main/resources/assets/myriad/lang", "文案")):
        for path in sorted(folder.rglob("*")):
            if path.suffix not in {".md", ".java", ".json"} or not path.is_file():
                continue
            if group == "构筑" and path.parent != folder:
                continue
            text = path.read_text(encoding="utf-8")
            hit = direct.search(text) if group != "文案" else re.search(r'\b' + hero + r'[._"]', text)
            relative = path.relative_to(ROOT).as_posix()
            if group == "证据" and not hit and names:
                hit = re.search("|".join(map(re.escape, names)), text)
            if hit:
                priority = 0 if any(k in relative for k in ("tactics/", "firstperson/", "HeroProgression")) else 1
                groups[group].append((priority, f"直接引用 {relative}:{text.count(chr(10), 0, hit.start()) + 1}"))
            elif hero in path.stem.lower():
                groups[group].append((2, "命名推断 " + relative))
    return groups


def describe(hero):
    group, line = roster()[hero]
    directory = JAVA / "character/skills" / hero
    binding, targets = skill_bindings(directory, hero)
    data = ROOT / f"src/main/resources/data/myriad/role_rework/{group}.json"
    skills = [s for s in json.loads(data.read_text(encoding="utf-8"))["skills"] if s["role"] == hero]
    print(f"{hero} | {JAVA.relative_to(ROOT)}/character/CharacterType.java:{line}")
    print(f"定义 {data.relative_to(ROOT)}\n绑定 {binding.relative_to(ROOT)}")
    for skill in sorted(skills, key=lambda item: item["index"]):
        index = skill["index"]
        path, target = targets.get(index, (None, None))
        location = path.name if path and path.is_file() else "查 bind()"
        if path == binding:
            location = f"{binding.name}#{target}"
        print(f"  {index} {skill['name']} {skill['id']} -> {location}")

    references = set()
    for path in directory.rglob("*.java"):
        references.update(re.findall(r"\b(\w+Payload)\b", path.read_text(encoding="utf-8")))
    payloads = [p.name for p in sorted((JAVA / "network/payload").glob("*.java"))
                if p.stem in references or p.stem.lower().startswith(hero)]
    print("网络 network/payload/（直接引用或同名前缀）", ", ".join(payloads) or "检查共享同步入口")
    for group, rows in relations(hero).items():
        print(group, f"({len(rows)})", "；".join(r for _, r in sorted(rows)[:6]) or "未知")
    print("动态注册需沿 bind 与共享运行时核对。证据目录 build/reports/fabric-ci/runs、outputs/scenes")
    if hero == "huzuo":
        print("双生共用 huzuo，另核对 TwinState、PartnerRoute 与 OperaPoseTracker。")
    print("专项与关联检查")
    for name, reason in test_reasons(hero, instances()).items():
        locations = check_sources(name) or ("待核对注册入口",)
        print(f"  {name} [{reason}] -> {', '.join(locations)}")
    print(f"python tools/fabric/run-ci-gametests.py --hero {hero}")
    return 0
