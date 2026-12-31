"""Keep every camp and lane coordinate fixed. Vary the entrances, wave benefit and assignment pricing."""

import json
import sys
from collections import defaultdict
from copy import deepcopy
from dataclasses import replace
from functools import lru_cache
from hashlib import sha256
from itertools import product
from math import dist
from pathlib import Path
from statistics import mean

from approaches import END, Approach, evaluate
from audit import csvfile
from crossover import identity
from experiment import PILOT, cases
from replication import NORMAL, ROOT
from terrain import Rules
from timed_camps import configure


@lru_cache(maxsize=2)
def shortcuts(board):
    # Two mirror-image entrances. Share the old lane polyline, camps and
    # zoning even when walking the new cross-connections.
    b = deepcopy(board)
    for s in (-1, 1):
        b.path([(16 * s, -14 * s), (19 * s, 2 * s), (25 * s, 16 * s)])
        b.path([(-16 * s, 14 * s), (3 * s, 21 * s), (25 * s, 16 * s)])
        b.path([(19 * s, 2 * s), (32 * s, -6 * s)])
    b.routes = [b.shortest(i) for i in range(len(b.nodes))]
    b.cost = [[cell[0] for cell in row] for row in b.routes]
    return b


class Response(Approach):
    """Estimate the open lane duty from nearby substitutes, even before they bid."""

    def cover_value(self, h, assigned, pressure, pushing, attackers):
        value = super().cover_value(h, assigned, pressure, pushing, attackers)
        if not self.trade or h.heal or pressure or pushing or attackers or self.t < 35:
            return value
        point = self.board.nodes[self.front[h.side]]
        substitutes = sum(
            m != h
            and not m.dead
            and not m.returning
            and m.hp > 0.62 * m.maxhp
            and m.job < 0
            and dist(m.pos, point) < 24
            for m in self.teams[h.side]
        )
        if not assigned and substitutes:
            # Value the teammate's actual share. The first bidder is not
            # necessarily the only one facing the wave.
            cycle = (115 + 380 * 0.44) * (1 + min(1, self.t / 1200)) / self.rules.wave
            value -= (1 - 0.57) * cycle + 3
        return value

    def opportunity(self, h, c, assigned, work, back, allies):
        value = super().opportunity(h, c, assigned, work, back, allies)
        if not self.trade or self.t < 35 or h.heal or allies or self.danger[h.side]:
            return value
        # Compare with the return to income range, not the centre of the wave.
        # Value only the saved part of the path, and no extra team income.
        if self.arrivals[h.side] <= work + back and not assigned:
            return value
        saved = min(back, 18 / h.speed)
        return value * (work + back + 5) / (work + back + 5 - saved)


def game_for(row, key, speed):
    duel, teams, _, seed, swap = row
    access, bonus, ai = (v == "1" for v in key)
    rules = Rules() if not bonus else replace(Rules(), supply=3, siege_wave=1.45)
    game = Response(
        rules,
        duel[::-1] if swap else duel,
        teams[::-1] if swap else teams,
        seed,
        swap,
        profile=NORMAL,
    )
    if access:
        game.board = shortcuts(game.board)
    configure(game, True, bonus)
    game.trade = ai
    game.personal = True
    game.pursue = True
    game.steer = True
    game.duration_scale = speed
    game.struck = set()
    game.prior = {}
    return game


def run(out):
    out.mkdir(exist_ok=False, parents=True)
    keys = ["".join(bits) for bits in product("01", repeat=3)]
    schedule = list(cases(PILOT, range(4), (28411, 28729)))
    rows = []
    failed = []
    for i, row in enumerate(schedule):
        local = []
        for key in keys:
            g = game_for(row, key, 1)
            result = evaluate(g)
            if result is None:
                failed.append((i, key))
            else:
                local.append(
                    {
                        "case": i,
                        "cell": key,
                        "style": "-".join(row[0]),
                        "draft": row[2],
                        "swap": row[4],
                        "seed": row[3],
                        **result,
                    }
                )
        if len(local) == len(keys):
            rows.extend(local)
    save(rows, out, keys, failed, len(schedule))


def save(rows, out, keys, failed, n, names=("access", "wave", "AI"), extra=()):
    groups = defaultdict(list)
    for row in rows:
        groups[row["cell"]].append(row)
    if any(
        not groups[k]
        or [r["case"] for r in groups[k]] != [r["case"] for r in groups[keys[0]]]
        for k in keys
    ):
        raise ValueError("unpaired inputs")
    metrics = list(rows[0])[6:]
    estimates = []
    effects = []
    for key in keys:
        cohort = groups[key]
        estimates.append(
            {
                "cell": key,
                "n": len(cohort),
                **{k: mean(r[k] for r in cohort if r[k] is not None) for k in metrics},
            }
        )
    for mask in range(1, 8):
        indices = [j for j, v in enumerate(f"{mask:03b}") if v == "1"]
        name = " × ".join(names[i] for i in indices)
        signs = {
            c: (-1) ** sum(c[i] == "0" for i in indices) / 2 ** (3 - len(indices))
            for c in keys
        }
        for metric in metrics:
            vals = [
                sum(signs[c] * groups[c][i][metric] for c in keys)
                for i in range(len(groups[keys[0]]))
                if all(groups[c][i][metric] is not None for c in keys)
            ]
            effects.append(
                {
                    "factor": name,
                    "metric": metric,
                    "n": len(vals),
                    "mean": mean(vals),
                    "positive": sum(v > 0 for v in vals),
                    "negative": sum(v < 0 for v in vals),
                }
            )
    csvfile(out / "pairs.csv", rows)
    csvfile(out / "summary.csv", estimates)
    csvfile(out / "effects.csv", effects)
    (out / "plan.json").write_text(
        json.dumps(
            {
                "end": END,
                "blocks": n,
                "early": failed,
                "sources": identity()
                | {
                    k: sha256((ROOT / k).read_bytes()).hexdigest()
                    for k in (
                        "entrances.py",
                        *extra,
                        "approaches.py",
                        "timed_camps.py",
                        "transfer.py",
                        "audit.py",
                    )
                },
            },
            indent=2,
        )
    )


if __name__ == "__main__":
    run(Path(sys.argv[1]))
