"""Separate a shared intention, a local fight and actual strikes at the same generation."""

import sys
from collections import Counter
from dataclasses import replace
from itertools import product
from math import dist
from pathlib import Path

from approaches import evaluate
from audit import csvfile
from entrances import Response, save, shortcuts
from experiment import PILOT, cases
from model import Camp
from replication import NORMAL
from terrain import Rules
from timed_camps import Generation, configure


class Notice(Generation):
    # A proposed public timer, including observed resets. Health and
    # enemy positions still require local vision in the auction.
    observe = Camp.observe
    clear = Camp.clear


class Conflicts(Response):
    def move(self):
        super().move()
        for i, c in enumerate(self.camps):
            if c.site.kind == "crab" or not c.hp:
                continue
            aiming = {
                h.side
                for h in self.all
                if not h.dead and not h.returning and h.job == i
            }
            seen = self.claims.setdefault((i, c.count), set())
            if aiming:
                seen.add("selected")
            if len(aiming) == 2:
                seen.add("simultaneous")
            if (
                len(
                    {
                        h.side
                        for h in self.all
                        if not h.dead and dist(h.pos, c.pos) <= 16
                    }
                )
                == 2
            ):
                seen.add("close")

    def contact(self, h, victim):
        super().contact(h, victim)
        for i, c in enumerate(self.camps):
            if c.site.kind == "crab" or not c.hp:
                continue
            if max(dist(h.pos, c.pos), dist(victim.pos, c.pos)) <= 16:
                self.claims.setdefault((i, c.count), set()).add("combat")

    def touch(self, c, hitters):
        super().touch(c, hitters)
        if c.site.kind != "crab":
            claim = self.claims.setdefault((self.camps.index(c), c.count), set())
            claim.update(h.side for h in hitters)
            if {0, 1} <= claim:
                claim.add("both")


def setup(row, key, speed=1, factory=Conflicts):
    duel, teams, _, seed, swap = row
    gate, public, ai = (bit == "1" for bit in key)
    rules = Rules(supply=3, siege_wave=1.45)
    game = factory(
        rules,
        duel[::-1] if swap else duel,
        teams[::-1] if swap else teams,
        seed,
        swap,
        profile=NORMAL,
    )
    game.board = shortcuts(game.board)
    configure(game, True, True)
    game.trade = ai
    game.duration_scale = speed
    game.personal = game.pursue = game.steer = True
    game.prior = {}
    game.struck = set()
    game.claims = {}
    game.gates = []
    for i, c in enumerate(game.camps):
        if c.site.kind != "fox":
            continue
        # Identical two sites. Heavier objective pays less than a standard
        # medium and can reinforce one wave. Do not add a free wave.
        site = replace(c.site, side=-1, kind="forge" if gate else "fox")
        obj = (Notice if public else Generation)(site, game.board)
        if gate:
            obj.mob = replace(obj.mob, life=825, xp=295, gold=115, first=100, delay=110)
            obj.ready = obj.mob.first
            obj.known = [obj.ready] * 2
        game.camps[i] = obj
        game.gates.append(i)
    return game


def measure(game):
    result = evaluate(game)
    if result is None:
        return None
    for label, subset in (
        ("gate", game.gates),
        (
            "other",
            [
                i
                for i, c in enumerate(game.camps)
                if i not in game.gates and c.site.kind != "crab"
            ],
        ),
    ):
        stats = Counter()
        for (i, _), records in game.claims.items():
            if i in subset:
                stats.update(records)
        lives = sum(game.camps[i].count for i in subset)
        result[label + "_spawns"] = lives
        result[label + "_clears"] = sum(game.camps[i].clears for i in subset)
        for name in ("selected", "simultaneous", "close", "combat", "both"):
            result[label + "_" + name] = stats[name]
        result[label + "_duel"] = sum(game.camps[i].fights for i in subset)
    return result


def run(out):
    out.mkdir(parents=True, exist_ok=False)
    rows = []
    skipped = []
    keys = ["".join(v) for v in product("01", repeat=3)]
    plans = list(cases(PILOT, range(4), (30713, 31907)))
    for i, r in enumerate(plans):
        group = []
        for key in keys:
            m = measure(setup(r, key))
            if m is None:
                skipped.append((i, key))
            else:
                group.append(
                    {
                        "case": i,
                        "cell": key,
                        "style": "-".join(r[0]),
                        "draft": r[2],
                        "swap": r[4],
                        "seed": r[3],
                        **m,
                    }
                )
        if len(group) == 8:
            rows.extend(group)
    save(
        rows,
        out,
        keys,
        skipped,
        len(plans),
        names=("gate", "timer", "AI"),
        extra=("contest.py",),
    )
    counts = []
    for key in keys:
        a = [r for r in rows if r["cell"] == key]
        for label in ("gate", "other"):
            counts.append(
                {
                    "cell": key,
                    "region": label,
                    "n": len(a),
                    **{
                        k[len(label) + 1 :]: sum(x[k] for x in a)
                        for k in a[0]
                        if k.startswith(label + "_")
                    },
                }
            )
    csvfile(out / "contacts.csv", counts)


if __name__ == "__main__":
    run(Path(sys.argv[1]))
