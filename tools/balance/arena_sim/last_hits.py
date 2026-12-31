"""Held-out check of finisher selection and economic sensitivity."""

import json
import sys
from dataclasses import asdict, replace
from hashlib import sha256
from pathlib import Path
from random import Random

from calibrated import Calibrated
from experiment import PLAY, cases
from placement import relocate
from replication import BASES, CANDIDATE, NORMAL, TRIALS, history, revision


class Races(Calibrated):
    """Resolve last hits with a separate stream, restricted to actual attackers."""

    def __init__(self, r, styles, lineup, seed, swap, *, bias=0.0, **kwargs):
        super().__init__(r, styles, lineup, seed, swap, **kwargs)
        self.strike_rng = [Random(seed * 131 + (s ^ swap)) for s in (0, 1)]
        self.bias = bias

    def settle_wave(self, side, w, pos, hitters, payments):
        portions = []
        super().settle_wave(side, w, pos, hitters, portions)
        if len(hitters) < 2 or self.bias is None:
            payments.extend(portions)
            return
        weights = [(h.pve * h.power) ** self.bias for h in hitters]
        for s, v, p, _, done in portions:
            scorer = self.strike_rng[side].choices(hitters, weights, k=1)
            payments.append((s, v, p, scorer, done))
            self.log[scorer[0].role + "_finishes"] += 1


def schedule(key):
    if key == "income":
        configs = {
            f"{k}-{role}": (r, NORMAL, weight)
            for k, r in BASES.items()
            for role, weight in (("max", None), ("equal", 0), ("weighted", 1))
        }
        return configs, list(history())
    configs = {
        "garden": (BASES["garden"], NORMAL, 0),
        "candidate": (CANDIDATE, NORMAL, 0),
    }
    if key == "robust":
        configs.update(
            {
                "weighted": (CANDIDATE, NORMAL, 1),
                "reduced": (
                    replace(CANDIDATE, bounty=0.8),
                    replace(NORMAL, assist=0.35),
                    0,
                ),
                "generous": (
                    replace(CANDIDATE, bounty=1.0),
                    replace(NORMAL, assist=0.75),
                    0,
                ),
                "less-pressure": (replace(CANDIDATE, siege_wave=1.25), NORMAL, 0),
                "faster-wave": (replace(CANDIDATE, wave=42), NORMAL, 0),
                "slower-wave": (replace(CANDIDATE, wave=50), NORMAL, 0),
            }
        )
        pairs = TRIALS
    elif key == "blind":
        pairs = [(a, b) for a in PLAY for b in PLAY]
    else:
        raise ValueError(key)
    return configs, [
        (*t, ("hard", "hard")) for t in cases(pairs, range(4), (26891, 27431, 28087))
    ]


def signature():
    return {
        **revision(),
        "last_hits.py": sha256(Path(__file__).read_bytes()).hexdigest(),
    }


def run(path, key):
    designs, rows = schedule(key)
    out = path / key
    out.mkdir(parents=True, exist_ok=False)
    plan = {
        "panel": key,
        "code": signature(),
        "per_variant": len(rows),
        "variants": {k: [asdict(r), asdict(p), w] for k, (r, p, w) in designs.items()},
    }
    (out / "plan.json").write_text(json.dumps(plan, indent=2))
    with (out / "games.jsonl").open("w") as f:
        for name, (r, p, bias) in designs.items():
            for i, (duel, team, draft, seed, swap, tiers) in enumerate(rows):
                styles = duel[::-1] if swap else duel
                game = Races(
                    r,
                    styles,
                    team[::-1] if swap else team,
                    seed,
                    swap,
                    profile=p,
                    tiers=tiers,
                    bias=bias,
                )
                if r.layout == "fork":
                    relocate(game, "jade")
                row = game.run()
                row.update(
                    design=name,
                    case=i,
                    seed=seed,
                    swap=swap,
                    draft=draft,
                    styles=styles,
                    tiers=tiers,
                )
                f.write(json.dumps(row, allow_nan=False, separators=(",", ":")) + "\n")
            f.flush()
            print(key, name, len(rows), flush=True)
    if signature() != plan["code"]:
        raise RuntimeError("changed model")
    (out / "complete.sha256").write_text(
        sha256((out / "games.jsonl").read_bytes()).hexdigest() + "\n"
    )


if __name__ == "__main__":
    for name in sys.argv[2:]:
        run(Path(sys.argv[1]), name)
