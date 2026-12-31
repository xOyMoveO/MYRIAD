"""Verify response distances and playable alternatives separately from bot use."""

import json
import sys
from hashlib import sha256
from itertools import product
from pathlib import Path
from statistics import mean, median

from access import NAMES, equip, geometry
from audit import csvfile, ratio
from experiment import PLAY, cases
from long_check import Full
from relay import build
from relay_study import signature
from replication import ROOT

DESIGNS = ("garden", "fork", "sides", "both")


def times():
    # Hypothetical decision bounds, not a distribution of human reactions.
    for name in NAMES:
        board, layout = geometry(name)
        for role in ("middle", "flank", "tower"):
            for team in (0, 1):
                start = layout[role] if role == "middle" else layout[role][team]
                for direction, site in enumerate(layout["sites"]):
                    other = layout["sites"][1 - direction]
                    for health, dps, delay, speed in product(
                        (550, 825), (45, 60, 90), (1.5, 3), (4.2, 5.4)
                    ):
                        approach = delay + board.cost[start][site] / speed
                        swap = (
                            delay
                            + (
                                board.cost[start][other]
                                + board.cost[other][layout["middle"]]
                            )
                            / speed
                            + health / dps
                        )
                        yield {
                            "name": name,
                            "role": role,
                            "team": team,
                            "direction": direction,
                            "life": health,
                            "dps": dps,
                            "notice": delay,
                            "speed": speed,
                            "arrival": approach,
                            "spare": health / dps - approach,
                            "exchange": swap,
                        }


def play(spec, name, life, pace):
    layout = "garden" if name == "garden" else "fork"
    g = equip(
        build(spec, layout, life=life, screen=True, factory=Full, pace=pace), name
    )
    match = g.run()
    if g.log["guard_last_hit"]:
        raise ValueError("support farm")
    counts = g.metrics
    c = g.log
    alive = sum(c[z] for z in ("lane", "crab", "north", "south"))
    guard = [h for h in g.all if h.heal]
    duration = match["seconds"]
    result = {
        "time": duration,
        "timeout": int(match["winner"] < 0),
        "westWin": int(match["winner"] == 0),
        "lane": ratio(c["lane"], alive),
        "crab": ratio(c["crab"], alive),
        "wing": ratio(counts["wing"], counts["valid"]),
        "hit": ratio(c["off_hit"], alive),
        "pvp": ratio(
            c["north_pvp"] + c["south_pvp"],
            sum(c[z + "_pvp"] for z in ("lane", "crab", "north", "south", "base")),
        ),
        "farmEmpty": 50 * sum(not s["jungle"] for s in g.sides),
        "loss": ratio(sum(s["lost"] for s in g.sides), sum(s["wave"] for s in g.sides)),
        "emptyWave": ratio(c["empty_packs"], c["resolved_packs"]),
        "lateWing": ratio(counts["late_out"], counts["late"]),
        "behindWing": ratio(counts["behind_field"], counts["behind"]),
        "guardGold": mean(h.gold - 500 for h in guard) * 60 / duration
        if guard
        else None,
        "late": ratio(sum(x < 0 for x in g.return_gap), len(g.return_gap)),
        "deaths10": c["deaths"] * 600 / duration,
        "goldGap420": abs(g.advantages[420]) if 420 in g.advantages else None,
    }
    for i in g.gates:
        gate = g.camps[i]
        zone = "north" if gate.pos[1] < 0 else "south"
        result[zone + "Spawn"] = gate.count
        result[zone + "Clears"] = gate.clears
        result[zone + "Duel"] = gate.fights
        result[zone + "Combat"] = sum(
            "combat" in v for (j, _), v in g.claims.items() if j == i
        )
    return result


def run(out):
    out.mkdir(exist_ok=False, parents=True)
    csvfile(out / "bounds.csv", times())
    styles = list(zip(PLAY, PLAY[3:] + PLAY[:3], strict=True))
    schedule = list(cases(styles, range(4), (61397, 63907)))
    rows = []
    arms = list(product(DESIGNS, (550, 825)))
    with (out / "raw.jsonl").open("x") as f:
        for i, r in enumerate(schedule):
            # Both speeds on each draft and matchup, independent of side.
            pace = 0.8 if ((r[3] == 61397) ^ (r[2] % 2 == 0)) else 1.2
            for name, hp in arms:
                row = {
                    "case": i,
                    "name": name,
                    "hp": hp,
                    "draft": r[2],
                    "seed": r[3],
                    "swap": int(r[4]),
                    "pace": pace,
                    "style": "-".join(r[0]),
                    **play(r, name, hp, pace),
                }
                rows.append(row)
                print(json.dumps(row), file=f, flush=True)
            if (i + 1) % 8 == 0:
                print(i + 1, len(schedule), flush=True)
    csvfile(out / "pairs.csv", rows)
    results = []
    for name, hp in arms:
        for pace in ("all", 0.8, 1.2):
            a = [
                v
                for v in rows
                if v["name"] == name
                and v["hp"] == hp
                and (pace == "all" or v["pace"] == pace)
            ]
            results.append(
                {
                    "name": name,
                    "hp": hp,
                    "pace": pace,
                    "n": len(a),
                    **{
                        k: (median(vals) if k == "time" else mean(vals))
                        if (vals := [x[k] for x in a if x[k] is not None])
                        else None
                        for k in list(rows[0])[8:]
                    },
                }
            )
    csvfile(out / "summary.csv", results)
    (out / "plan.json").write_text(
        json.dumps(
            {
                "blocks": len(schedule),
                "sources": signature()
                | {
                    k: sha256((ROOT / k).read_bytes()).hexdigest()
                    for k in ("long_check.py", "access.py", "route_check.py")
                },
            },
            indent=2,
        )
    )


if __name__ == "__main__":
    run(Path(sys.argv[1]))
