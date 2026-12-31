"""Serial second-round comparisons. Recheck the measured cohorts before projecting."""

import argparse
import csv
import json
import sys
from dataclasses import asdict, replace
from hashlib import sha256
from pathlib import Path

from calibrated import Calibrated, Profile
from engine import Game
from experiment import BASES, DRAFTS, PLAY, SELECTED, cases, fingerprint
from placement import relocate

ROOT = Path(__file__).parent
CANDIDATE = replace(SELECTED, bounty=0.90, siege_wave=1.45)
NORMAL = Profile()
TRIALS = (
    ("balanced", "balanced"),
    ("siege", "raid"),
    ("harvest", "protect"),
    ("cautious", "cautious"),
)
ROLES = {
    "guard": "yunsheng qingluo",
    "front": "chixiao cendu rivet keheng yinzhe lingyuan sulan fenjue",
    "hunter": "yingxiao jie shuo tianxing huzuo",
    "carry": "luoxia qinuo",
    "mage": "xuanchen hanze yike",
}
ARCHETYPES = {hero: k for k, v in ROLES.items() for hero in v.split()}


def history():
    with (ROOT / "reference.csv").open(encoding="utf8") as f:
        for row in csv.DictReader(f):
            if row["cohort"] != "sample":
                continue
            heroes, seed, a, b, *swap = row["lineup_seed_tiers"].split("-")
            roster = [ARCHETYPES[h] for h in heroes.split(",")]
            for offset in (0, 211, 977, 1429):
                yield (
                    ("balanced", "balanced"),
                    (roster[:3], roster[3:]),
                    int(row["case"]),
                    int(seed) + offset,
                    bool(swap),
                    (a, b),
                )


def panel(name):
    if name == "replay":
        variants = {
            f"{version}-{k}": (r, p)
            for k, r in BASES.items()
            for version, p in [
                ("v1", None),
                ("revised", NORMAL),
                ("old-paths", replace(NORMAL, lanes=False)),
                ("open", replace(NORMAL, contacts=False)),
                ("no-haste", replace(NORMAL, haste=False)),
            ]
        }
        return variants, list(history())
    variants = {
        "garden": (BASES["garden"], NORMAL),
        "first": (SELECTED, replace(NORMAL, assist=1.0)),
        "candidate": (CANDIDATE, NORMAL),
    }
    if name == "confirm":
        rows = cases(
            [(a, b) for a in PLAY for b in PLAY], range(4), (20411, 20983, 21317)
        )
    elif name == "adversary":
        variants.pop("garden")
        rows = cases(
            [
                p
                for a in PLAY
                for b in (
                    "lane_only",
                    "ordinary",
                    "lane_forge",
                    "north",
                    "south",
                    "lane_crab",
                )
                for p in ((a, b), (b, a))
            ],
            range(4),
            (21893, 22307),
        )
    elif name == "economic":
        variants.pop("garden")
        variants.update(
            {
                f"camp-{b}-assist-{a}": (
                    replace(CANDIDATE, bounty=b / 100),
                    replace(NORMAL, assist=a / 100),
                )
                for b in (80, 90, 100)
                for a in (35, 55, 75)
                if (b, a) != (90, 55)
            }
        )
        variants.update(
            {
                k: (r, NORMAL)
                for k, r in [
                    ("long", replace(CANDIDATE, wave=52)),
                    ("short", replace(CANDIDATE, wave=40)),
                    ("less-push", replace(CANDIDATE, siege_wave=1.25)),
                    ("more-push", replace(CANDIDATE, siege_wave=1.65)),
                    ("four-charges", replace(CANDIDATE, supply=4)),
                    ("uncapped", replace(CANDIDATE, pool=False, relief=False)),
                ]
            }
        )
        variants.update(
            {
                k: (CANDIDATE, p)
                for k, p in [
                    ("no-cover", replace(NORMAL, coverage=0)),
                    ("double-cover", replace(NORMAL, coverage=2)),
                    ("slow", replace(NORMAL, sprint=1.1, advance=5.2)),
                    ("less-burst", replace(NORMAL, surge=0.72)),
                    ("soft-siege", replace(NORMAL, siege=1.0, late=1.0)),
                    ("more-combat", replace(NORMAL, retreat=0.34)),
                ]
            }
        )
        rows = cases(TRIALS, range(4), (23159, 23567))
    else:
        raise ValueError(name)
    return variants, [(*row, ("hard", "hard")) for row in rows]


def run_game(settings, row):
    r, p = settings
    duel, roster, draft, seed, swap, tiers = row
    if swap:
        roster = roster[::-1]
        duel = duel[::-1]
        if r.layout not in BASES:
            tiers = tiers[::-1]
    g = (
        Game(r, duel, roster, seed, swap)
        if p is None
        else Calibrated(r, duel, roster, seed, swap, profile=p, tiers=tiers)
    )
    if r.layout == "fork":
        relocate(g, "jade")
    result = g.run()
    result.update(styles=duel, draft=draft, seed=seed, swap=swap, tiers=tiers)
    return result


def revision():
    return {
        **fingerprint(),
        **{
            file: sha256((ROOT / file).read_bytes()).hexdigest()
            for file in (
                "placement.py",
                "calibrated.py",
                "replication.py",
                "reference.csv",
            )
        },
    }


def run(panel_name, folder):
    variants, rows = panel(panel_name)
    path = folder / panel_name
    path.mkdir(parents=True, exist_ok=False)
    config = {
        "panel": panel_name,
        "code": revision(),
        "python": sys.version.split()[0],
        "per_variant": len(rows),
        "drafts": DRAFTS,
        "variants": {
            k: {"rules": asdict(r), "profile": asdict(p) if p else None}
            for k, (r, p) in variants.items()
        },
    }
    (path / "plan.json").write_text(json.dumps(config, indent=2))
    with (path / "games.jsonl").open("w") as f:
        for name, settings in variants.items():
            for i, row in enumerate(rows):
                result = run_game(settings, row)
                result.update(design=name, case=i)
                f.write(
                    json.dumps(result, allow_nan=False, separators=(",", ":")) + "\n"
                )
            f.flush()
            print(panel_name, name, len(rows), flush=True)
    if config["code"] != revision():
        raise RuntimeError("changed rules")
    (path / "complete.sha256").write_text(
        sha256((path / "games.jsonl").read_bytes()).hexdigest() + "\n"
    )


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("folder", type=Path)
    parser.add_argument(
        "panels", nargs="+", choices=("replay", "confirm", "economic", "adversary")
    )
    args = parser.parse_args()
    for name in args.panels:
        run(name, args.folder)
