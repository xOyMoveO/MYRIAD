"""Matched one-wing challengers. Relocate sites on existing junctions only."""

import json
import sys
from dataclasses import asdict, replace
from hashlib import sha256
from pathlib import Path

from engine import Game
from experiment import BASES, DRAFTS, PLAY, SELECTED, cases, fingerprint
from model import Camp

VARIANTS = ("fork", "hare", "jade", "exchange")


def relocate(game, variant):
    if variant == "fork":
        return
    if (
        variant not in VARIANTS
        or game.rules.layout != "fork"
        or not game.rules.crossing
        or not game.rules.forge
    ):
        raise ValueError(variant)
    b = game.board
    # Camps only reference existing nodes. Do not mutate the cached layout or
    # touch a paired camp. Check that no new pair is created by the move.
    for i, c in enumerate(game.camps):
        x, _ = c.pos
        sign = -1 if x < 0 else 1
        target = None
        if variant == "hare" and c.site.key.endswith("hare_2"):
            target = (30 * sign, -30)
        if variant == "jade":
            if c.site.kind == "jade":
                target = (55 * sign, -30)
            if c.site.key.endswith("_hare"):
                target = (53 * sign, 30)
        if variant == "exchange":
            if c.site.kind == "spring":
                target = (0, 38)
            if c.site.kind == "forge":
                target = (0, -30)
        if target is None:
            continue
        node = b.nodes.index(target)
        if (
            i in game.partners
            or c.mob.first == 20
            and any(
                other != c
                and other.mob.first == 20
                and b.cost[node][other.site.node] <= 16
                for other in game.camps
            )
        ):
            raise ValueError("would invalidate paired camp estimate")
        game.camps[i] = Camp(replace(c.site, node=node), b)
    if len({c.site.node for c in game.camps}) != len(game.camps):
        raise ValueError("camp overlap")


def conditions(panel):
    if panel == "placement":
        pairs = [p for a in PLAY for b in ("north", "south") for p in ((a, b), (b, a))]
        return {label: SELECTED for label in VARIANTS}, cases(
            pairs, range(4), (6379, 6569)
        )
    if panel == "confirmation":
        pairs = [(a, b) for a in PLAY for b in PLAY]
        return {"garden": BASES["garden"], "fork": SELECTED, "jade": SELECTED}, cases(
            pairs, range(4), (7001, 7529, 7937)
        )
    if panel == "challenge":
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
        return {"fork": SELECTED, "jade": SELECTED}, cases(
            pairs, range(4), (8167, 8521)
        )
    raise ValueError(panel)


def run(folder, panel):
    designs, conditions_iter = conditions(panel)
    variants = {k: asdict(v) for k, v in designs.items()}
    rows = list(conditions_iter)
    out = folder / panel
    out.mkdir(exist_ok=False)
    codes = fingerprint()
    codes["placement.py"] = sha256(Path(__file__).read_bytes()).hexdigest()
    plan = {
        "panel": panel,
        "code": codes,
        "variants": variants,
        "per_variant": len(rows),
        "drafts": DRAFTS,
    }
    (out / "plan.json").write_text(json.dumps(plan, indent=2))
    with (out / "games.jsonl").open("w") as f:
        for label in variants:
            for i, (duel, roster, draft, seed, swap) in enumerate(rows):
                styles = duel[::-1] if swap else duel
                g = Game(
                    designs[label], styles, roster[::-1] if swap else roster, seed, swap
                )
                if label != "garden":
                    relocate(g, label)
                m = g.run()
                m.update(
                    case=i,
                    design=label,
                    styles=styles,
                    draft=draft,
                    seed=seed,
                    swap=swap,
                )
                f.write(json.dumps(m, separators=(",", ":"), allow_nan=False) + "\n")
            print(label, len(rows), flush=True)
    if codes["placement.py"] != sha256(
        Path(__file__).read_bytes()
    ).hexdigest() or codes != {**fingerprint(), "placement.py": codes["placement.py"]}:
        raise RuntimeError("model changed during experiment")
    (out / "complete.sha256").write_text(
        sha256((out / "games.jsonl").read_bytes()).hexdigest() + "\n"
    )


if __name__ == "__main__":
    run(Path(sys.argv[1]), sys.argv[2])
