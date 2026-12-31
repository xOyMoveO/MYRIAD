"""Enumerate public clocks and draw orders. No player, combat or movement model."""

import csv
import json
import sys
from collections import Counter
from functools import cache
from hashlib import sha256
from itertools import permutations, product
from math import ceil
from pathlib import Path
from statistics import mean

from audit import csvfile

ROOT = Path(__file__).parent
RULES, EVENTS, STARFALL = (
    json.loads((ROOT / name).read_bytes())
    for name in ("banks_rules.json", "banks_events.json", "banks_starfall.json")
)
# The comparison isolates deck changes, keeping both clocks and payouts fixed.
if any(EVENTS[key] != STARFALL[key] for key in ("clock", "supply", "patrol")):
    raise ValueError("regular and starfall clock, supply or patrol differ")
CLOCK, BOX, LIGHT, ROCK = (STARFALL[k] for k in ("clock", "supply", "patrol", "meteor"))
TPS = CLOCK["ticksPerSecond"]
LEGACY = tuple(EVENTS["draw"]["cards"])
ASSIGN = STARFALL["draw"]["assignment"]
MODES = ("legacy", "free", "extra", "by3")
EXTRA = 465
HORIZONS = (600, 900, 1200, 1500)
GATE_LAGS = tuple(ceil(TPS * RULES["gates"]["hp"] / dps) for dps in (90, 60, 45)) + (
    ceil(TPS * RULES["gates"]["hp"] / 60) + RULES["lane"]["interval"] * TPS,
)
CRAB_LAGS = tuple(round(s * TPS) for s in (25, 60, 93.15))


@cache
def orders(mode):
    # Exact weights only. A live game would draw the card at reveal, then
    # choose a bank the first time patrol or meteor appears in this block.
    old = mode in ("legacy", "extra")
    rows = []
    for order in permutations(LEGACY if old else STARFALL["draw"]["cards"]):
        if mode == "by3" and order[-1] == "meteor":
            order = (*order[:2], order[3], order[2])
        if old:
            rows.append(order)
            continue
        for bank in ASSIGN["banks"]:
            exposed = []
            for card in order:
                if card in ASSIGN["paired"]:
                    exposed.append(bank + "_" + card)
                    bank = "south" if bank == "north" else "north"
                else:
                    exposed.append(card)
            rows.append(tuple(exposed))
    return rows


def slots(end, extra=False):
    times = range(CLOCK["firstReveal"] * TPS, end, CLOCK["interval"] * TPS)
    rows = [(t + CLOCK["notice"] * TPS, i % 4) for i, t in enumerate(times)]
    if extra and (EXTRA - CLOCK["notice"]) * TPS < end:
        rows.append((EXTRA * TPS, None))
    return sorted(rows)


def summary(mode, end):
    # Disjoint draws allow linearity of expectation even across deck resets.
    # There is one meteor per new block. For "any", only block one matters.
    rows = slots(end, mode == "extra")
    result = Counter()
    boxes = []
    for start, i in rows:

        def elapsed(length, at=start):
            return max(0, min(length * TPS, end - at)) / TPS

        result["noticeS"] += elapsed(CLOCK["notice"], start - CLOCK["notice"] * TPS)
        hands = orders(mode)
        cards = (
            Counter(o[i].split("_")[1] for o in hands)
            if i is not None
            else {"meteor": len(hands)}
        )
        light = cards.get("patrol", 0) / len(hands)
        supply = cards.get("supply", 0) / len(hands)
        rock = cards.get("meteor", 0) / len(hands)
        result["supplyS"] += supply * elapsed(BOX["duration"])
        result["patrolS"] += light * elapsed(LIGHT["duration"])
        result["markerS"] += light * sum(
            elapsed(LIGHT["display"], start + p * TPS) for p in LIGHT["pulses"]
        )
        result["outlineS"] += rock * elapsed(
            ROCK["approach"], start - ROCK["approach"] * TPS
        )
        result["meteorS"] += rock * elapsed(ROCK["duration"])
        result["meteorCount"] += rock * (start < end)
        result["complete"] += rock * (start + ROCK["duration"] * TPS <= end)
        if i is not None and elapsed(BOX["duration"]) > BOX["channel"]:
            boxes.append(i)
            result["boxes"] += 2 * supply
    cap = 0
    for j in range(0, len(boxes), 4):
        cap += 2 * max(
            sum(order[i].endswith("supply") for i in boxes[j : j + 4])
            for order in orders(mode)
        )
    return {
        "mode": mode,
        "end": end / TPS,
        "announcements": len(rows),
        "waveCount": len(
            range(RULES["lane"]["first"] * TPS, end, RULES["lane"]["interval"] * TPS)
        ),
        "anyMeteor": min(1, result["meteorCount"]),
        "anyComplete": min(1, result["complete"]),
        **{
            k: result[k]
            for k in (
                "meteorCount",
                "noticeS",
                "supplyS",
                "patrolS",
                "markerS",
                "outlineS",
                "meteorS",
                "boxes",
            )
        },
        **{
            k + suffix: BOX[k] * count
            for k in ("gold", "xp")
            for suffix, count in (("Mean", result["boxes"]), ("Cap", cap))
        },
    }


def union(spans, end, n=1):
    edges = Counter()
    for a, b in spans:
        if a < end and b > 0:
            edges[max(0, a)] += 1
            edges[min(b, end)] -= 1
    active = last = ticks = 0
    for t in sorted(edges):
        if active >= n:
            ticks += t - last
        last = t
        active += edges[t]
    return ticks / TPS


def clocks(end, north, south, adult):
    gates, crab, young, passes = (
        RULES[k] for k in ("gates", "crab", "juvenile", "passes")
    )

    # A site lives from spawn to the assumed clear, including time before any hit.
    def spans(site, lag):
        t = site["first"] * TPS
        while t - site["publicCountdown"] * TPS < end:
            yield t, t + lag if lag else end
            if not lag:
                break
            t += lag + site["respawn"] * TPS

    a, b, c = [
        list(spans(k, t)) for k, t in ((gates, north), (gates, south), (crab, adult))
    ]
    notices = [
        (passes[k] * TPS, passes[j] * TPS)
        for k, j in (("reveal", "open"), ("secondReveal", "secondOpen"))
    ]
    # Coalesce exactly simultaneous north/south gate timers only.
    notices += [(t - gates["publicCountdown"] * TPS, t) for t in {x[0] for x in a + b}]
    notices += [(t - crab["publicCountdown"] * TPS, t) for t, _ in c]
    notices.append(
        ((young["first"] - young["publicCountdown"]) * TPS, young["first"] * TPS)
    )
    if not adult:
        notices.append((young["warning"] * TPS, young["withdraw"] * TPS))
    buffs = [(t, t + crab["duration"] * TPS) for _, t in c if t < end]
    return notices, a, b, c, buffs


def clock_row(end, delays):
    notices, n, s, c, buffs = clocks(end, *delays)

    def timers(extra):
        return notices + [(t - CLOCK["notice"] * TPS, t) for t, _ in slots(end, extra)]

    joined = timers(False)
    return {
        **{
            k: t / TPS if t else None
            for k, t in zip(("northLag", "southLag", "crabLag"), delays, strict=True)
        },
        "gates": sum(t < end for t, _ in n + s),
        "adults": sum(t < end for t, _ in c),
        "buffS": union(buffs, end),
        "starts": len({t for t, _ in joined if t < end}),
        "noticeS": union(joined, end),
        "multipleS": union(joined, end, 2),
        "tripleS": union(joined, end, 3),
        "withExtraS": union(timers(True), end),
    }


def overlaps(end, grid):
    cases = [clocks(end, *delays) for delays in grid]
    for start, i in slots(end, True):
        lead = start - CLOCK["notice"] * TPS
        stop = start + ROCK["duration"] * TPS
        hits = Counter()

        def intersects(periods, lo=start, hi=stop):
            return any(a < hi and b > lo for a, b in periods)

        for notices, n, s, c, buffs in cases:
            hits["warningVsWarning"] += intersects(notices, lead, start)
            hits["effectVsWarning"] += intersects(notices)
            hits["effectVsAnyLive"] += intersects(n + s + c)
            hits["effectVsBuff"] += intersects(buffs)
            hits["northLive"] += intersects(n + c)
            hits["southLive"] += intersects(s)
        yield {
            "start": start / TPS,
            "slot": "extra" if i is None else i + 1,
            "cases": len(cases),
            **hits,
            "sameBankLive": (hits["northLive"] + hits["southLive"]) / (2 * len(cases)),
            **{
                m: float(m == "extra")
                if i is None
                else mean(o[i].endswith("meteor") for o in orders(m))
                for m in MODES
            },
        }


def run(out):
    out.mkdir(exist_ok=True, parents=True)
    with (ROOT / "reference.csv").open(encoding="utf-8-sig") as f:
        history = [r for r in csv.DictReader(f) if r["cohort"] == "sample"]
    if len({r["summarySha256"] for r in history}) != 9 or len(history) != 9:
        raise ValueError("expected nine historical lengths")
    reference = []
    metrics = []
    for mode in MODES:
        rows = [summary(mode, round(TPS * float(r["seconds"]))) for r in history]
        reference.extend(
            {"case": r["case"], **v} for r, v in zip(history, rows, strict=True)
        )
        metrics.extend({"panel": "fixed", **summary(mode, t * TPS)} for t in HORIZONS)
        metrics.append(
            {
                "panel": "sample_mean",
                "mode": mode,
                **{k: mean(r[k] for r in rows) for k in rows[0] if k != "mode"},
            }
        )
    end = 1200 * TPS
    grid = list(product(GATE_LAGS, GATE_LAGS, CRAB_LAGS))
    tables = {
        "summary": metrics,
        "history": reference,
        "slots": list(overlaps(end, grid)),
        "clocks": [clock_row(end, q) for q in [*grid, (None, None, None)]],
    }
    outputs = {}
    for key, rows in tables.items():
        file = out / f"cadence-{key}.csv"
        csvfile(file, rows)
        outputs[file.name] = sha256(file.read_bytes()).hexdigest()
    plan = {
        "sources": {
            k: sha256((ROOT / k).read_bytes()).hexdigest()
            for k in (
                "banks_cadence.py",
                "banks_rules.json",
                "banks_events.json",
                "banks_starfall.json",
                "reference.csv",
                "audit.py",
            )
        },
        "outputs": outputs,
        "legacy": LEGACY,
        "seconds": HORIZONS,
        "ticksPerSecond": TPS,
        "cases": "legacy = regular banks_events.json. free = banks_starfall.json trial. extra = regular deck plus a meteor at 465s. by3 = trial forcing the third card only if neither of the first two was meteor.",
        "draws": "Exact marginal slot weights. For the replacement, the first patrol or meteor picks a bank uniformly, the other gets the opposite bank. No future draw or hidden spawn time available to players.",
        "summary": "Left-closed right-open. Fractions, seconds and expected totals; payout assumes both sites claimed whenever time allows, no level cap. sample_mean averages nine old garden lengths only; no human observations.",
        "clocks": "1200s. Gates: 825 HP at 90/60/45 net DPS or 60 plus one 40s wave delay; round each up to a tick. Adult clear lags 25/60/93.15s. Young cleared in 25s. Final null row: no clears, young withdrawal warning.",
        "notice": "Global countdown union for mountain passes, guards, crab and cards. Simultaneous guard starts merged. Wave spawns and ordinary fog-limited timers excluded. Local outline lies within card notice.",
        "windows": "Supply availability until expiry; patrol travel and possible 2s markers separately. Meteor effect has no direct damage. Overlaps measure concurrent clocks, not co-location, visibility, combat, danger or attention.",
        "slots": "Counts of 48 sensitivity cases. Same-bank = average over both shores, with crab on north. Scenario columns are per-slot meteor chances. These clock cases are not probabilities.",
    }
    (out / "cadence-plan.json").write_text(json.dumps(plan, indent=2) + "\n")


if __name__ == "__main__":
    run(Path(sys.argv[1]))
