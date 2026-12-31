"""Run one serial, matched experiment. Re-run with a different output directory."""

import argparse
import json
import sys
from dataclasses import asdict, replace
from hashlib import sha256
from itertools import product
from pathlib import Path

from engine import Game
from terrain import Rules

ROOT = Path(__file__).parent
# Teams expressed as capabilities, no hero-specific coefficients.
DRAFTS = [
    (("front", "carry", "guard"), ("mage", "hunter", "front")),
    (("carry", "front", "hunter"), ("mage", "hunter", "guard")),
    (("guard", "mage", "front"), ("carry", "front", "guard")),
    (("hunter", "carry", "mage"), ("front", "hunter", "hunter")),
]
PLAY = ("balanced", "siege", "raid", "harvest", "protect")
PILOT = (
    ("balanced", "balanced"),
    ("siege", "raid"),
    ("harvest", "protect"),
    ("cautious", "cautious"),
)
BASES = {"garden": Rules(), "rings": Rules("rings")}


# Picked from screen and economy panels. Evaluation uses disjoint seeds.
FIRST = Rules("fork", pool=True, forge=True, crossing=True, relief=True, wave=46)
SELECTED = replace(FIRST, supply=3, siege_wave=2)
PUSH_ONLY = replace(FIRST, siege_wave=2.2)


def designs():
    yield from BASES.items()
    for layout, pool, escort, forge, cross in product(
        ("delta", "braid", "fork"), (0, 1), (0, 1), (0, 1), (0, 1)
    ):
        key = f"{layout}-{pool}{escort}{forge}{cross}"
        yield (
            key,
            Rules(
                layout=layout,
                pool=bool(pool),
                escort=0.55 * escort,
                forge=bool(forge),
                crossing=bool(cross),
            ),
        )


def cases(pairs, drafts, seeds):
    for (a, b), draft, seed in product(pairs, drafts, seeds):
        # The same three players and policy travel together on the side swap.
        for swap in (False, True):
            roster = DRAFTS[draft]
            yield (a, b), roster, draft, seed, swap


def panel(name):
    if name == "screen":
        return dict(designs()), cases(PILOT, range(3), (101,))
    if name == "economy":
        variants = {"garden": Rules()}
        for interval, bounty in product((40, 46, 52), (1.0, 1.15)):
            for mode in ("full", "pool", "relief"):
                label = f"{mode}-{interval}-{int(100 * bounty + 0.5)}"
                variants[label] = Rules(
                    "fork",
                    pool=mode != "full",
                    forge=True,
                    crossing=True,
                    wave=interval,
                    bounty=bounty,
                    relief=mode == "relief",
                )
        return variants, cases(PILOT, range(3), (173,))
    if name in ("holdout", "pressure", "sensitivity"):
        if name == "holdout":
            pairs = [(a, b) for a in PLAY for b in PLAY]
            return {
                **BASES,
                "parallel": replace(SELECTED, layout="braid"),
                "fork": SELECTED,
            }, cases(pairs, range(4), (4129, 4721, 4957))
        if name == "pressure":
            pairs = [
                p
                for a in PLAY
                for b in (
                    "lane_only",
                    "lane_crab",
                    "lane_forge",
                    "lane_neutral",
                    "ordinary",
                    "north",
                    "south",
                    "farm_only",
                )
                for p in ((a, b), (b, a))
            ]
            return {"weak": FIRST, "single": PUSH_ONLY, "fork": SELECTED}, cases(
                pairs, range(4), (5077, 5987)
            )
        variants = {
            "fork": SELECTED,
            "weak-push": replace(SELECTED, siege_wave=1.6),
            "strong-push": replace(SELECTED, siege_wave=2.4),
            "no-turn": replace(SELECTED, aggro=False),
            "no-focus": replace(SELECTED, clear_first=False),
            "no-charge": replace(SELECTED, supply=0, siege_wave=1),
            "detour": replace(SELECTED, layout="braid"),
            "no-inner-exit": replace(SELECTED, inner_exit=False),
            "ordinary-shares": replace(SELECTED, pool=False, relief=False),
            "no-relief": replace(SELECTED, relief=False),
            "old-wave": replace(SELECTED, wave=40),
            "watch": replace(SELECTED, forge=False),
            "two-foxes": replace(SELECTED, crossing=False),
            "no-private-income": replace(SELECTED, bounty=0),
            "fast": replace(SELECTED, mobility=1.2),
            "slow": replace(SELECTED, mobility=0.8),
            "high-damage": replace(SELECTED, combat=1.2),
            "low-damage": replace(SELECTED, combat=0.8),
            "high-threat": replace(SELECTED, tower=1.2),
            "low-threat": replace(SELECTED, tower=0.8),
            "fog": replace(SELECTED, vision=16),
            "long-return": replace(SELECTED, caution=1.35),
        }
        return variants, cases(PILOT, range(4), (5333,))
    if name == "backcheck":
        return {**BASES, "fork": SELECTED}, cases(
            (("balanced", "balanced"), ("cautious", "cautious")),
            range(4),
            (371, 847, 1091),
        )
    if name == "smoke":
        return BASES, cases(PILOT[:1], range(1), (271,))
    raise ValueError(name)


def fingerprint():
    return {
        name: sha256((ROOT / name).read_bytes()).hexdigest()
        for name in (
            "model.py",
            "terrain.py",
            "choose.py",
            "engine.py",
            "experiment.py",
        )
    }


def execute(name, out):
    variants, conditions = panel(name)
    caseset = list(conditions)
    out.mkdir(parents=True, exist_ok=False)
    config = {
        "panel": name,
        "variants": {k: asdict(v) for k, v in variants.items()},
        "drafts": DRAFTS,
        "python": sys.version.split()[0],
        "code": fingerprint(),
        "per_variant": len(caseset),
    }
    (out / "plan.json").write_text(json.dumps(config, indent=2) + "\n")
    with (out / "games.jsonl").open("w") as f:
        for label, rule in variants.items():
            for i, (duel, roster, draft, seed, swap) in enumerate(caseset):
                styles = duel[::-1] if swap else duel
                teams = roster[::-1] if swap else roster
                m = Game(rule, styles, teams, seed, swap).run()
                m.update(
                    case=i,
                    design=label,
                    styles=styles,
                    draft=draft,
                    seed=seed,
                    swap=swap,
                )
                f.write(json.dumps(m, separators=(",", ":"), allow_nan=False) + "\n")
            f.flush()
            print(label, len(caseset), flush=True)
    if config["code"] != fingerprint():
        raise RuntimeError("model changed during experiment")
    (out / "complete.sha256").write_text(
        sha256((out / "games.jsonl").read_bytes()).hexdigest() + "\n"
    )


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("panel")
    parser.add_argument("output", type=Path)
    args = parser.parse_args()
    execute(args.panel, args.output)
