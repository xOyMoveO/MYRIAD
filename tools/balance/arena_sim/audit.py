"""Recompute paired metrics from a finished panel, independent of the decision model."""

import csv
import json
import sys
from collections import Counter, defaultdict
from hashlib import sha256
from pathlib import Path
from statistics import median

ZONES = ("lane", "crab", "north", "south")
WINGS = ("north", "south")


def ratio(a, b):
    return 100 * a / b if b else None


def load(out):
    raw = (out / "games.jsonl").read_bytes()
    if sha256(raw).hexdigest() != (out / "complete.sha256").read_text().strip():
        raise ValueError("incomplete or changed games")
    plan = json.loads((out / "plan.json").read_bytes())
    groups = defaultdict(list)
    controls = {}
    for line in raw.splitlines():
        g = json.loads(line)
        k = g["case"]
        key = (g["draft"], g["seed"], g["styles"], g["swap"])
        if controls.setdefault(k, key) != key:
            raise ValueError("unpaired scenario")
        if sum(g.get(z, 0) for z in (*ZONES, "dead", "base")) != 6 * (
            g["seconds"] - 20
        ):
            raise ValueError("seat-time accounting")
        if g.get("guard_last_hit", 0):
            raise ValueError("guard farmed")
        groups[g["design"]].append(g)
    if set(groups) != set(plan["variants"]):
        raise ValueError("missing design")
    for games in groups.values():
        if [g["case"] for g in games] != list(range(plan["per_variant"])):
            raise ValueError("duplicate or missing case")
    return groups


def sites(games):
    rows = defaultdict(Counter)
    for m in games:
        for point, (zone, life, clear, dispute, raid, quick) in m["sites"].items():
            if not (
                0 <= quick <= clear <= life
                and 0 <= raid <= clear
                and 0 <= dispute <= life
            ):
                raise ValueError(point)
            rows[point, zone].update(
                spawns=life, clears=clear, disputes=dispute, raids=raid, quick=quick
            )
    return rows


def summary(games):
    c = Counter()
    team = Counter()
    for g in games:
        c.update({k: v for k, v in g.items() if isinstance(v, (int, float))})
        for row in g["teams"]:
            team.update(row)
    n = len(games)
    valid = sum(c[z] for z in ZONES)
    minutes = c["seconds"] / 60
    camps = sites(games)
    raids = Counter()
    for (_, z), evt in camps.items():
        if z in WINGS:
            raids.update(evt)
    acted = sum(c[z + "_active"] for z in WINGS)
    wing = sum(c[z] for z in WINGS)
    fight = sum(c[z + "_pvp"] for z in WINGS)
    pvp = sum(c[z + "_pvp"] for z in (*ZONES, "base"))
    closed = [g for g in games if g["winner"] != -1]
    first = [g for g in games if g["first"] is not None]
    first_closed = [g for g in closed if g["first_loser"] is not None]
    sample = [
        ratio(c[f"sample{i}_lane"], c[f"sample{i}_total"]) for i in range(0, 10, 2)
    ]
    return {
        "n": n,
        "valid": valid,
        "empty_wing": ratio(
            sum(not s.get("field") for g in games for s in g["teams"]), 2 * n
        ),
        "guard_gpm": 60 * c["guard_gold"] / c["guard_seconds"]
        if c["guard_seconds"]
        else None,
        "guard_xpm": 60 * c["guard_xp"] / c["guard_seconds"]
        if c["guard_seconds"]
        else None,
        "escort": c["escort_pay"] / n,
        "boost": c["forge_push"] / n,
        "heal": c["spring_heal"] / n,
        "first_pair": ratio(
            sum(s.get("early_scouts", 0) == 2 for g in games for s in g["teams"]), 2 * n
        ),
        "team_xp_gap": c["team_xp_gap"] / minutes,
        "north_hit": ratio(c["north_pvp"], pvp),
        "south_hit": ratio(c["south_pvp"], pvp),
        "hurt_only": ratio(c["north_hurt_only"] + c["south_hurt_only"], valid),
        "contacts10": c["site_contact"] * 10 / minutes,
        "lane": ratio(c["lane"], valid),
        "crab": ratio(c["crab"], valid),
        "other": ratio(wing, valid),
        "action": ratio(acted, valid),
        "productive": ratio(acted, wing),
        "north": ratio(c["north_active"], valid),
        "south": ratio(c["south_active"], valid),
        "local": ratio(sum(c[z + "_local"] for z in WINGS), pvp),
        "wing_hit": ratio(fight, pvp),
        "both": ratio(
            sum(all(g.get(z + "_active", 0) for z in WINGS) for g in games), n
        ),
        "duels": ratio(raids["disputes"], raids["spawns"]),
        "clear": ratio(raids["clears"], raids["spawns"]),
        "raid10": 10 * raids["raids"] / minutes,
        "contest10": 10 * raids["disputes"] / minutes,
        "income": team["gold"] / minutes,
        "xp": team["xp"] / minutes,
        "first": median(g["first"] for g in first) if first else None,
        "time": median(g["seconds"] for g in games),
        "timeout": ratio(n - len(closed), n),
        "lost": ratio(team["lost"], team["wave"]),
        "missed10": 10 * c["missed_wave"] / minutes,
        "off_task_wave": ratio(c["double_income"], c["wave_contacts"]),
        "comeback": ratio(
            sum(g["winner"] == g["first_loser"] for g in first_closed),
            len(first_closed),
        ),
        "regain10": 600 * c["trailing_clear"] / c["trailing"]
        if c["trailing"]
        else None,
        "no_jungle": ratio(
            sum(not s.get("jungle") for g in games for s in g["teams"]), n * 2
        ),
        "charged_pct": ratio(c["powered"], c["waves"]),
        "relief_xpm": c["relief_xp"] / minutes,
        "guard_relief_pct": ratio(c["relief_guard"], c["relief_xp"]),
        "guard_actions": c["guard_active"] / minutes,
        "guard_farm": c["guard_last_hit"],
        "deaths": c["deaths"] / n,
        "kills": team["kills"] / n,
        "recalls": c["recalls"] / n,
        "west": ratio(sum(g["winner"] == 0 for g in closed), len(closed)),
        "sampling_spread": max(sample) - min(sample),
        **{
            phase + "_other": ratio(
                sum(c[phase + "_" + z] for z in WINGS),
                sum(c[phase + "_" + z] for z in ZONES),
            )
            for phase in ("early", "mid", "late")
        },
        **{
            phase + "_action": ratio(
                sum(c[phase + "_" + z + "_active"] for z in WINGS),
                sum(c[phase + "_" + z] for z in ZONES),
            )
            for phase in ("early", "mid", "late")
        },
    }


def csvfile(path, rows):
    rows = list(rows)
    with path.open("w", encoding="utf-8-sig", newline="") as f:
        writer = csv.DictWriter(f, fieldnames=list(rows[0]))
        writer.writeheader()
        for r in rows:
            writer.writerow(
                {k: round(v, 5) if isinstance(v, float) else v for k, v in r.items()}
            )


def cut(games, field):
    res = defaultdict(list)
    for g in games:
        res[field(g)].append(g)
    return res


def matchups(games):
    results = defaultdict(Counter)
    for g in games:
        for i, style in enumerate(g["styles"]):
            results[style, g["styles"][1 - i]].update(
                games=1, wins=int(g["winner"] == i), draws=int(g["winner"] == -1)
            )
    for (a, b), r in sorted(results.items()):
        yield {
            "policy": a,
            "opponent": b,
            **r,
            "score": ratio(r["wins"] + 0.5 * r["draws"], r["games"]),
        }


def compare(groups, ref):
    def pp(g):
        d = sum(g.get(z, 0) for z in ZONES)
        return [
            ratio(g.get("lane", 0), d),
            ratio(sum(g.get(z, 0) for z in WINGS), d),
            ratio(sum(g.get(z + "_active", 0) for z in WINGS), d),
        ]

    for label, games in groups.items():
        if label == ref:
            continue
        for a, b in zip(groups[ref], games, strict=True):
            d = [y - x for x, y in zip(pp(a), pp(b), strict=True)]
            yield {
                "design": label,
                "control": ref,
                "case": b["case"],
                "seed": b["seed"],
                "draft": b["draft"],
                "swapped": b["swap"],
                "lane": d[0],
                "other": d[1],
                "action": d[2],
                "seconds": b["seconds"] - a["seconds"],
            }


def audit(out):
    groups = load(out)
    csvfile(
        out / "summary.csv", ({"design": k, **summary(g)} for k, g in groups.items())
    )
    csvfile(
        out / "camps.csv",
        (
            {"design": k, "site": name, "zone": z, **r}
            for k, g in groups.items()
            for (name, z), r in sites(g).items()
        ),
    )
    csvfile(
        out / "splits.csv",
        (
            {"design": k, "by": field, "value": val, **summary(h)}
            for k, g in groups.items()
            for field, f in (
                ("draft", lambda m: m["draft"]),
                ("seed", lambda m: m["seed"]),
                ("pair", lambda m: "-".join(sorted(m["styles"]))),
            )
            for val, h in cut(g, f).items()
        ),
    )
    csvfile(
        out / "matchups.csv",
        ({"design": k, **r} for k, g in groups.items() for r in matchups(g)),
    )
    if len(groups) > 1:
        csvfile(out / "paired.csv", compare(groups, next(iter(groups))))


if __name__ == "__main__":
    audit(Path(sys.argv[1]))
