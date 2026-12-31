"""Execute both orientations independently and report the first divergent state."""

import json
import sys
from hashlib import sha256
from pathlib import Path
from statistics import mean, median

from access import equip
from audit import csvfile, ratio
from experiment import PLAY, cases
from long_check import Full
from model import STEP
from relay import build
from relay_study import signature
from replication import ROOT
from same_tick import SameTick


def signature_at(g, swap):
    sign = -1 if swap else 1

    def point(p):
        return (round(sign * p[0], 5), round(p[1], 5))

    seats = []
    for team in (int(swap), 1 - int(swap)):
        for h in g.teams[team]:
            seats.append(
                (
                    point(h.pos),
                    round(h.hp, 5),
                    round(h.gold, 5),
                    round(h.xp, 5),
                    h.dead,
                    point(g.camps[h.job].pos) if h.job >= 0 else None,
                )
            )
    posts = tuple(
        (g.tier[i], round(g.health[i], 5), g.forge[i])
        for i in (int(swap), 1 - int(swap))
    )
    camps = sorted((point(c.pos), c.count, round(c.hp, 5), c.clears) for c in g.camps)
    waves = tuple(
        tuple(
            (round(abs(w.s - i * g.board.length), 5), round(w.hp, 5))
            for w in g.waves[i]
        )
        for i in (int(swap), 1 - int(swap))
    )
    return seats, posts, camps, waves


def one(spec, name, hp, pace, matched=True):
    factory = SameTick if matched else Full
    g = equip(
        build(spec, "fork", life=hp, screen=True, factory=factory, pace=pace), name
    )
    swap = spec[-1]
    if matched:
        g.prepare_routes(swap)
    frames = []
    sample = g.measure

    def track():
        sample()
        frames.append(signature_at(g, swap))

    g.measure = track
    stats = g.run()
    counts = g.metrics
    valid = counts["valid"] * STEP
    c = g.log
    outcome = {
        "seconds": stats["seconds"],
        "winner": stats["winner"],
        "timeOut": int(stats["winner"] < 0),
        "wing": ratio(c["north"] + c["south"], valid),
        "hit": ratio(c["off_hit"], valid),
        "pvp": ratio(
            c["north_pvp"] + c["south_pvp"],
            sum(c[k + "_pvp"] for k in ("north", "south", "base", "crab", "lane")),
        ),
        "loss": ratio(sum(s["lost"] for s in g.sides), sum(s["wave"] for s in g.sides)),
        "whole": ratio(c["empty_packs"], c["resolved_packs"]),
        "empty": 50 * sum(not t["jungle"] for t in g.sides),
        "slack": median(g.return_gap) if g.return_gap else None,
        "deaths10": c["deaths"] * 600 / stats["seconds"],
    }
    for i in g.gates:
        site = g.camps[i]
        prefix = "north" if site.pos[1] < 0 else "south"
        outcome[prefix + "Clear"] = site.clears
        outcome[prefix + "Combat"] = sum(
            "combat" in record for (loc, _), record in g.claims.items() if loc == i
        )
    return frames, outcome


def check(spec, name, hp, pace, matched=True):
    first, a = one(spec, name, hp, pace, matched)
    second, b = one((*spec[:-1], True), name, hp, pace, matched)
    mismatch = None
    for j, (x, y) in enumerate(zip(first, second)):
        if x != y:
            mismatch = j * STEP
            break
    if mismatch is None and (
        len(first) != len(second)
        or a["winner"] != (1 - b["winner"] if b["winner"] >= 0 else -1)
    ):
        mismatch = min(len(first), len(second)) * STEP
    return mismatch, a, b


def run(out):
    out.mkdir(exist_ok=False, parents=True)
    schedule = [
        r
        for r in cases(
            zip(PLAY, PLAY[3:] + PLAY[:3], strict=True), range(4), (61397, 63907)
        )
        if not r[-1]
    ]
    rows = []
    with (out / "raw.jsonl").open("x") as f:
        for i, r in enumerate(schedule):
            pace = 0.8 if ((r[3] == 61397) ^ (r[2] % 2 == 0)) else 1.2
            for name in ("fork", "sides", "both"):
                for hp in (550, 825):
                    mismatch, a, b = check(r, name, hp, pace)
                    for side, item in enumerate((a, b)):
                        row = {
                            "case": i,
                            "name": name,
                            "hp": hp,
                            "swap": side,
                            "firstDifference": mismatch,
                            **item,
                        }
                        rows.append(row)
                        print(json.dumps(row), file=f, flush=True)
            if (i + 1) % 4 == 0:
                print(i + 1, "/", len(schedule), flush=True)
    csvfile(out / "pairs.csv", rows)
    aggregates = []
    for name in ("fork", "sides", "both"):
        for hp in (550, 825):
            sub = [r for r in rows if r["name"] == name and r["hp"] == hp]
            aggregates.append(
                {
                    "name": name,
                    "hp": hp,
                    "pairs": len(sub) // 2,
                    "different": sum(q["firstDifference"] is not None for q in sub)
                    // 2,
                    **{
                        k: (median if k == "seconds" else mean)(
                            r[k] for r in sub if r[k] is not None
                        )
                        for k in list(sub[0])[5:]
                        if k != "winner"
                    },
                }
            )
    csvfile(out / "summary.csv", aggregates)
    (out / "plan.json").write_text(
        json.dumps(
            {
                "groups": len(schedule),
                "sources": signature()
                | {
                    k: sha256((ROOT / k).read_bytes()).hexdigest()
                    for k in (
                        "access.py",
                        "long_check.py",
                        "same_tick.py",
                        "mirror_study.py",
                    )
                },
            },
            indent=2,
        )
    )


if __name__ == "__main__":
    run(Path(sys.argv[1]))
