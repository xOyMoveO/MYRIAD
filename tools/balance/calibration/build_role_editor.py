"""Refresh the self-contained role editor from the project's versioned balance export."""

import argparse
import hashlib
import json
import math
from pathlib import Path
import re

ROOT = Path(__file__).resolve().parents[3]
PAGE = Path(__file__).with_name("role-balance-editor.html")
SNAPSHOT = ROOT / "build/balance/balance-snapshot.json"
LANGUAGE = ROOT / "src/main/resources/assets/myriad/lang/zh_cn.json"
PAYLOAD = re.compile(r"^const DATA = (.+);$", re.MULTILINE)
SLOTS = ("被动 A", "被动 B", "Q", "W", "E-A", "E-B", "R-A", "R-B")
# Hover conditions read these fields via AbilitySkill.descriptionFields in-game.
HOVER_FIELDS = {
    "g2_hanze_ua": ("overlap_pct", "g2_hanze_ua.overlap_scale", 100),
    "g2_qingluo_ma": ("refresh_pct", "g2_qingluo_ma.refresh_ratio", 100),
    "g1_yingxiao_pa": ("icdSeconds", "g1_yingxiao_pa.internal_cooldown", 1 / 20),
    "g1_yingxiao_n1": ("cloneDamagePercent", "g1_yingxiao_n1.subsequent_ratio", 100),
    "g1_yingxiao_mb": ("linkRange", "g1_yingxiao_n1.clone_link_range", 1),
}
NAMES = {
    "damage": "基础伤害", "shield": "护盾", "heal": "治疗", "thrust": "突刺",
    "shockwave": "冲击波", "shaft": "杆身", "tip": "锋尖", "outer": "外圈", "tide_wave": "潮波",
    "bloom_heal": "灵苞治疗", "bloom_damage": "灵苞伤害", "resonance_damage": "共鸣伤害",
}


def compact(value):
    return json.dumps(value, ensure_ascii=False, sort_keys=True, separators=(",", ":"), allow_nan=False)


def identifier(name):
    if not re.fullmatch(r"[a-zA-Z0-9_.-]+", name):
        raise ValueError(f"Invalid snapshot identifier {name!r}")
    return name


def attribute(rule):
    values = rule["value"]
    if not isinstance(values, list):
        return dict(base=values, growth=0, fixed=True)
    if len(values) != 20:
        raise ValueError(f"Incomplete level curve for {rule['source']}")
    slope = round(values[1] - values[0], 10)
    if any(abs(v - values[0] - i * slope) > 1e-6 for i, v in enumerate(values)):
        raise ValueError(f"Editor requires a linear 1–20 curve for {rule['source']}")
    return dict(base=values[0], growth=slope, fixed=False)


def formula(key, effect, lang):
    rule = effect["rule"]
    raw = rule["value"]
    level = effect["type"] == "level_formula"
    kind = raw.get("kind", effect["type"])
    if level:
        kind = "heal" if key.endswith("_heal") else "magic"
    weight = raw.get("weight", 1)
    scaling = "total_spell" if level else raw["scaling"]
    if scaling not in {"fixed", "total_spell", "bonus_physical", "total_physical", "purchased_spell"}:
        raise ValueError(f"Unknown scaling for {effect['id']}")
    label = lang.get("skill.myriad.damage." + key, NAMES.get(key, key))
    return dict(id=key, label=label, kind=kind, scaling=scaling, weight=weight,
                base=raw["base"] * weight,
                rankGrowth=raw["levelGrowth" if level else "rankGrowth"] * weight,
                scale=raw["spellScale" if level else "scale"] * weight,
                scaleGrowth=raw.get("scaleGrowth", 0) * weight,
                maxHits=raw.get("maxHitsPerTarget", 1), byLevel=level, cond=rule["condition"])


def parameter(key, value, rule):
    unit = rule["unit"]
    if unit == "ticks":
        value = [v / 20 for v in value] if isinstance(value, list) else value / 20
        unit = "action_seconds" if rule["clock"] == "action_tick" else "seconds"
    if isinstance(value, bool):
        value = json.dumps(value)
    if isinstance(value, list):
        value = " / ".join(format(v, ".7g") for v in value)
    return dict(id=key, label=rule["condition"], value=value, unit=unit, origUnit=rule["unit"],
                type="text" if isinstance(value, str) else "number")


def parameters(key, value, rule):
    """Stance fields can each carry their own status, units and ranked cooldowns."""
    if isinstance(value, dict) and "status" in value:
        if value["status"] == "not_applicable":
            return
        if value["status"] not in {"defined", "zero"}:
            raise ValueError(f"Unsupported subrule for {key}")
        yield from parameters(key, value["value"], value)
    elif isinstance(value, dict):
        for field, amount in value.items():
            yield from parameters(key + "." + identifier(field), amount, rule)
    elif isinstance(value, list) and value and isinstance(value[0], dict):
        # Twin and orbit rule sets are ordered from rank one. Stance subrules carry
        # their own rank, including zero for free skills.
        for index, item in enumerate(value, 1):
            rank = item.get("rank", index) if rule.get("unit") == "rule_set" else item["rank"]
            yield from parameters(f"{key}.r{rank}", item, rule)
    else:
        yield parameter(key, value, rule)


def skill_data(skill, lang, rules):
    name = identifier(skill["id"])
    text = "skill.myriad." + name
    passive = skill["category"] == "passive"
    ranks = {r["rank"]: r for r in skill["ranks"]}
    last = skill["rank"]["value"]
    if sorted(ranks) != list(range(min(ranks), last + 1)):
        raise ValueError(f"Missing ranks for {name}")
    mana = [] if passive else [ranks[i]["mana"]["value"] for i in range(1, last + 1)]
    cd = [] if passive else [ranks[i]["cooldown"]["value"] / 20 for i in range(1, last + 1)]
    costs = " / ".join(format(v, ".7g") for v in (cd[:1] if len(set(cd)) == 1 else cd))
    base = None if 0 not in ranks else dict(mana=ranks[0]["mana"]["value"], cooldown=ranks[0]["cooldown"]["value"] / 20)
    formulas, params, missing = [], [], []
    for effect in skill["effects"]:
        key = identifier(effect["id"].removeprefix(name + "."))
        rule = effect["rule"]
        status, value = rule["status"], rule["value"]
        if status == "not_applicable":
            continue
        if status == "missing_input":
            missing.append(key)
        elif status not in {"defined", "zero"} or value is None:
            raise ValueError(f"Unknown rule status for {effect['id']}")
        elif effect["type"] in {"damage", "shield", "heal", "level_formula"} and isinstance(value, dict):
            formulas.append(formula(key, effect, lang))
        else:
            params.extend(parameters(key, value, rule))
    limit = lang.get(text + ".hover.limit", "")
    summary = lang[text + ".hover.summary"]
    if name in HOVER_FIELDS:
        field, source, scale = HOVER_FIELDS[name]
        amount = rules.get(source)
        if amount is not None:
            value = math.floor(amount * scale + .5) if scale == 100 else amount * scale
            limit = limit.replace("{" + field + "}", format(value, "g"))
    if limit and "{" not in limit and "%s" not in limit:
        summary += " " + limit
    return dict(id=name, index=skill["index"], slot=SLOTS[skill["index"]], name=lang[text],
                description=summary, isPassive=passive, maxRank=last, zeroRank=base,
                mana=mana[0] if mana else 0, manaMaxRank=mana[-1] if mana else 0, cooldown=costs,
                formulas=formulas, params=params, missing=missing)


def role_data(role, lang):
    name = identifier(role["id"])
    attrs = {k: attribute(v) for k, v in role["attributes"].items()}
    attack = role["basicAttack"]
    ratio = attack.get("spellScaling", {}).get("value")
    if attack["id"] == "opera_twins":
        physical = attack["forms"]["value"]["zuo"][0]
    elif attack["id"] == "orbit_rifle":
        physical = attack["forms"]["value"]["RAPID"]["physicalScale"]
    elif attack["id"] in {"vanilla_melee", "bow", "cannon", "magic_bullet", "scythe"}:
        physical = attack.get("physicalScaling", {}).get("value", 1)
    else:
        raise ValueError(f"Unsupported basic attack {name}")
    expected = attrs["physicalAttack"]["base"] * (ratio / .5 if ratio is not None else physical)
    if not math.isclose(expected, attack["rawDamage"]["value"], abs_tol=1e-5):
        raise ValueError(f"Check level-one basic attack formula for {name}")
    tag = "双成长" if attrs["physicalAttack"]["growth"] and attrs["spellPower"]["growth"] else (
        "法强成长" if attrs["spellPower"]["growth"] else "物攻成长")
    rules = {e["id"]: e["rule"]["value"] for skill in role["skills"] for e in skill["effects"]}
    return dict(id=name, name=lang["character.myriad." + name], tag=tag, attrs=attrs,
                basicAttack=dict(id=attack["id"], spellScaling=ratio, physicalScaling=physical),
                skills=[skill_data(sk, lang, rules) for sk in role["skills"]])


def editor_data(snapshot, lang):
    rules = snapshot["rules"]
    if snapshot["formatVersion"] != 3 or hashlib.sha256(compact(rules).encode()).hexdigest() != snapshot["rulesSha256"]:
        raise ValueError("Incompatible or mismatched balance snapshot")
    gains = rules["attributePurchases"]["permanentGain"]["value"]
    roles = [role_data(role, lang) for role in rules["roles"]]
    return dict(sourceSha=snapshot["sourceSha"], rulesSha256=snapshot["rulesSha256"],
                sourceDirty=snapshot["sourceDirty"], roles=roles, gains=gains)


def render(template, data):
    if len(PAYLOAD.findall(template)) != 1:
        raise ValueError("Expected one editor data declaration")
    # One safe script line even if a label contains a closing tag.
    encoded = compact(data).replace("<", "\\u003c").replace("\u2028", "\\u2028").replace("\u2029", "\\u2029")
    return PAYLOAD.sub(lambda _: "const DATA = " + encoded + ";", template)


def paired_editor(snapshot_path):
    snapshot = json.loads(snapshot_path.read_bytes())
    data = editor_data(snapshot, json.loads(LANGUAGE.read_bytes()))
    if snapshot_path.resolve() != SNAPSHOT.resolve():
        # A historical export can share its source commit with a newer dirty checkout.
        # The current translations include numbers that must not describe an old build.
        current = json.loads(SNAPSHOT.read_bytes()) if SNAPSHOT.is_file() else {}
        if data["rulesSha256"] != current.get("rulesSha256"):
            for role in data["roles"]:
                for skill in role["skills"]:
                    skill["description"] = "与本地构建的规则尚未配对。已隐藏当前技能卡说明，请核对所选快照的效果条件。"
    return data


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--snapshot", type=Path, default=SNAPSHOT)
    parser.add_argument("--out", type=Path, default=PAGE, help="Output HTML file, defaults to the bundled editor")
    parser.add_argument("--check", action="store_true", help="Compare the embedded rules and labels without writing")
    args = parser.parse_args()
    data = paired_editor(args.snapshot)
    if args.check:
        actual = json.loads(PAYLOAD.search(args.out.read_text(encoding="utf-8")).group(1))
        # An unrelated commit changes the checkout label, but not the reviewed rule payload.
        for item in (actual, data):
            item.pop("sourceSha")
            item.pop("sourceDirty")
        if actual != data:
            parser.error("Embedded rules or labels differ. Rebuild the role editor with the paired snapshot.")
    else:
        if args.out.suffix.lower() != ".html":
            parser.error("--out must be an HTML file")
        html = render(PAGE.read_text(encoding="utf-8"), data)
        args.out.parent.mkdir(parents=True, exist_ok=True)
        args.out.write_text(html, encoding="utf-8")
    print(f"{len(data['roles'])} roles · {sum(len(r['skills']) for r in data['roles'])} skills · {data['rulesSha256']}")


if __name__ == "__main__":
    main()
