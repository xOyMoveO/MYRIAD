"""Matched opportunity-cost, continuation and stagger tests."""

import sys
from itertools import product
from pathlib import Path
from statistics import mean

from approaches import END
from commitments import Commitments
from contest import measure, setup
from entrances import save
from experiment import PILOT, cases


def create(row, key, speed=1):
    enter, persist, stagger = (k == "1" for k in key)
    g = setup(row, "111", speed, Commitments)
    g.enter = enter
    g.persist = persist
    if stagger:
        # Reverse the first site between seeds, not between team swaps.
        first = row[3] % 2
        c = g.camps[g.gates[first]]
        c.ready += c.mob.delay // 2
        c.known = [c.ready] * 2
    return g


def inspect(g):
    result = measure(g)
    if result is None:
        return None
    attempts = list(g.decisions.report(END))
    result.update(
        claimed=sum(r["order"] is not None for r in attempts),
        struck=sum(r["strike"] is not None for r in attempts),
        unpaid_trips=sum(r["reason"] == "hit without payout" for r in attempts),
        late=sum(d < 0 for d in g.return_gap),
        returned=len(g.return_gap),
        reassigned=sum(g.failed),
        slack=mean(g.return_gap) if g.return_gap else None,
        tower_cost=sum(
            (6000, 16000, 30000)[min(g.tier[s], 2)] - g.health[s] for s in (0, 1)
        ),
        lead=abs(sum(h.gold for h in g.teams[0]) - sum(h.gold for h in g.teams[1])),
    )
    return result


def run(out):
    out.mkdir(exist_ok=False, parents=True)
    keys = ["".join(v) for v in product("01", repeat=3)]
    panel = list(cases(PILOT, range(4), (37190, 38603)))
    rows = []
    early = []
    for i, r in enumerate(panel):
        group = []
        for k in keys:
            q = inspect(create(r, k))
            if q is None:
                early.append([i, k])
            else:
                group.append(
                    {
                        "case": i,
                        "cell": k,
                        "style": "-".join(r[0]),
                        "draft": r[2],
                        "swap": r[4],
                        "seed": r[3],
                        **q,
                    }
                )
        if len(group) == 8:
            rows.extend(group)
    save(
        rows,
        out,
        keys,
        early,
        len(panel),
        ("entry", "continue", "stagger"),
        ("commitments.py", "choice_study.py", "field_choice.py", "contest.py"),
    )


if __name__ == "__main__":
    run(Path(sys.argv[1]))
