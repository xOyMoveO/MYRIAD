"""Check named placeholders at their actual skill binding, without launching the client.

Quick checks cover literal Java fields and support lists. SkillChoiceUiChecks also
exercises the production resolvers for every rank, including dynamic values.
"""
import re

from check_retired_roster import ROSTER_CHECKS, audit_graphs, check_registration
from hero_index import roster, skill_bindings


FIELD = re.compile(r"\{(\w+)\}")
ARTILLERY = ("yike_fixed_artillery", "yike_mobile_array")


def method_body(source, name):
    match = re.search(r"\b" + name + r"\s*\([^)]*\)\s*\{([^}]*)", source)
    return match[1] if match else ""


def skill_fields(path, owner):
    source = path.read_text(encoding="utf-8")
    source = re.sub(r"//[^\n]*|/\*.*?\*/", "", source, flags=re.S)
    if path.stem != owner:  # Several binders declare the candidates in one source file.
        source = re.split(r"\bclass\s+" + re.escape(owner) + r"\b", source, maxsplit=1)[-1]
        source = re.split(r"\bclass\s+\w+", source, maxsplit=1)[0]
    body = method_body(source, "descriptionFields")
    if ".artilleryDescriptionFields(" in body:
        stance = path.with_name("YikeStance.java").read_text(encoding="utf-8")
        body += method_body(stance, "artilleryDescriptionFields")
    fields = set(re.findall(r'"(\w+)"\s*,', body))
    support = method_body(source, "supportAmounts")
    amounts = re.search(r"List\.of\(([^)]*)\)", support)
    names = [item for item in amounts[1].split(",") if item.strip()] if amounts else []
    return fields, {f"support{i}" for i in range(len(names))}


def validate_template(template, available, location, errors):
    names = set(FIELD.findall(template))
    unknown = names - available
    if unknown:
        errors.append(f"{location}: unresolved skill fields {sorted(unknown)}")
    remainder = FIELD.sub("", template)
    if "{" in remainder or "}" in remainder:
        errors.append(f"{location}: malformed skill placeholder")
    return names


def audit_skill_text(root, languages, read, errors):
    roles = set(roster(root))
    errors.extend(check_registration(roles, (root / ROSTER_CHECKS).read_text(encoding="utf-8")))
    graphs = [read(p) for p in sorted((root / "src/main/resources/data/myriad/role_rework").glob("*.json"))]
    errors.extend(audit_graphs("source", graphs, roles))
    bindings = {hero: skill_bindings(root / "src/main/java/com/myriad/character/skills" / hero, hero)[1]
                for hero in sorted(roles)}
    fields = {}
    for graph in graphs:
        for skill in graph["skills"]:
            name = skill["id"]
            target = bindings.get(skill["role"], {}).get(skill["index"])
            if not target or not target[0].is_file():
                errors.append(f"{name}: cannot resolve bound skill class")
                continue
            values, support = fields[name] = skill_fields(*target)
            validate_template(skill["description"], values | support, f"role_rework:{name}", errors)

    # Only full descriptions resolve support amounts. Hover title/summary keys
    # are displayed directly and cannot use the fields of their sibling keys.
    signatures = {}
    for lang, table in sorted(languages.items()):
        for key, template in table.items():
            if not key.startswith("skill.myriad.") or not ("{" in template or "}" in template):
                continue
            name, _, suffix = key.removeprefix("skill.myriad.").partition(".")
            values, support = fields.get(name, (set(), set()))
            if suffix in ("desc", "description"):
                available = values | support
            elif suffix in ("hover.fields", "hover.limit", "guide_cooldown"):
                available = values
            elif key == "skill.myriad.yike_rainbow_shell.hover.artillery":
                # The same line is rendered using either stance, not the shell itself.
                available = set.intersection(*(fields.get(s, (set(), set()))[0] for s in ARTILLERY))
            else:
                available = set()
            signatures.setdefault(key, {})[lang] = validate_template(template, available, f"{lang}:{key}", errors)

    # Localized copy may express an amount as a literal or omit it for readability.
    differences = {}
    for key, by_language in sorted(signatures.items()):
        names = {lang: by_language.get(lang, set())
                 for lang, table in sorted(languages.items()) if key in table}
        shared = set.intersection(*names.values())
        extras = {lang: sorted(keys - shared) for lang, keys in names.items() if keys - shared}
        if extras:
            differences[key] = extras
    return {"candidates": len(fields), "named_keys": len(signatures), "review_differences": differences}
