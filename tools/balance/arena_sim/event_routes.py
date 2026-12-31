"""One changing road, independent of match policy and resource frequency."""

import json
import sys
from dataclasses import dataclass
from hashlib import sha256
from itertools import product
from math import ceil, dist, inf
from pathlib import Path
from random import Random
from statistics import mean

from audit import csvfile
from model import STEP
from relay_study import signature
from replication import ROOT
from wing_options import EPS, PANEL, layout, road_points

SEEDS = (70853, 71411, 72613, 73849)
RANDOM = ("alert", "blind", "memory")
MODES = ("open", "closed", "fixed", *RANDOM)
PERIOD = 60
DECK = 31


@dataclass(frozen=True)
class Approach:
    to_bridge: float
    side: float


def geography():
    board, spec = layout("sides")
    mid = spec["middle"]
    bank = board.nodes.index((0, DECK))
    north, south = spec["sites"]
    cost, zones = road_points(board, spec)
    near = min(zones[1], key=lambda i: cost[i][mid])
    starts = {"middle": mid, "north": near, "pit": north, "flank": spec["flank"][0]}
    paths = {
        name: Approach(cost[i][mid], min(cost[i][j] for j in zones[2]))
        for name, i in starts.items()
    }
    # An intact home tower is a separate destination from the front.
    bridge, other = layout("both")
    assert bridge.nodes == board.nodes and other["sites"] == spec["sites"]
    assert set(bridge.edges) == set(board.edges) | {(mid, bank)}
    assert dist(board.nodes[mid], board.nodes[bank]) == DECK
    assert cost[near][mid] == 20 and dist(board.nodes[bank], board.nodes[south]) == 7
    for left, right in (spec["tower"], spec["flank"]):
        assert (
            abs(
                min(cost[left][j] for j in zones[2])
                - min(cost[right][j] for j in zones[2])
            )
            < EPS
        )
        assert cost[left][mid] == cost[right][mid]
    for tower in spec["tower"]:
        assert abs(cost[south][tower] - bridge.cost[south][tower]) < EPS
    return paths, {
        "directHome": cost[south][spec["tower"][0]],
        "openToMiddle": bridge.cost[south][mid],
        "closedToMiddle": cost[south][mid],
    }


def egress(position, speed):
    """An entrant may reverse or continue, even if new entries close."""
    if not 0 <= position <= DECK:
        raise ValueError("outside bridge")
    return position / speed, (DECK - position) / speed


def schedule(mode, seed):
    # Include adjacent cycles for early cues and late crossings. No coincident
    # close/open timestamps. Random arms use the same unobserved intervals.
    if mode == "closed":
        return ()
    if mode == "open":
        return ((-inf, inf),)
    rng = Random(seed)
    starts = [t + (15 if mode == "fixed" else rng.randint(1, 29)) for t in (-60, 0, 60)]
    return tuple((a, a + 30) for a in starts)


def forecast(times, mode, now):
    """Public entry intervals relative to now. Unknown state holds steady."""
    if mode == "memory":
        # A witnessed opening has a public 30s duration. No future starts.
        return tuple((0, a + 30 - now) for a, _ in times if a <= now < a + 30)
    horizon = {"alert": 10, "blind": 0}.get(mode, inf)
    return tuple(
        (max(0, a - now), b - now if b - now <= horizon else inf)
        for a, b in times
        if a - now <= horizon and b > now
    )


def route(path, signal, speed, offset=0):
    """Use only current public information. Side route wins exact ties."""
    mouth = offset + path.to_bridge / speed
    enter = next((max(mouth, a) for a, b in signal if mouth < b), inf)
    crossing = enter - offset + egress(0, speed)[1]
    if crossing + EPS >= path.side / speed:
        return "side", 0, path.side / speed
    return ("wait" if enter > mouth + EPS else "bridge"), enter - mouth, crossing


def resolve(times, mode, now, origin, paths, speed):
    path = paths[origin]
    choice, wait, arrival = route(path, forecast(times, mode, now), speed)
    # From the near northern firing position even the fallback passes through
    # middle. The pit instead has a shorter direct lateral exit.
    if path.to_bridge and (choice != "side" or origin == "north"):
        leg = path.to_bridge / speed
        update = forecast(times, mode, now + leg)
        picked, wait, rest = route(paths["middle"], update, speed)
        if picked != "side" and not any(a <= now + leg + wait < b for a, b in times):
            raise ValueError("entry without an open bridge")
        choice = "divert" if picked == "side" and choice != "side" else picked
        arrival = leg + rest
    return choice, wait, arrival


def counter_wait(path, signal, clear, notice, speed):
    # The staged attacker may delay the first hit by up to six seconds,
    # subject to the same 24s deadline to finish. No future signals here.
    for delay in range(7):
        if delay + clear > 24:
            break
        _, _, approach = route(path, signal, speed, delay + notice)
        if notice + approach + STEP > clear + EPS:
            return delay
    return 0


def public_wait(signal, clear):
    """Wait for closure by the fastest response, with no enemy information."""
    if not signal or signal[0][0] > 0 or signal[0][1] == inf:
        return 0
    wait = max(0, ceil(signal[0][1] - 1.5))
    return wait if wait <= 6 and wait + clear <= 24 else 0


def probe(times, mode, phase, origin, paths, dps, notice, speed):
    clear = 825 / dps
    cue = forecast(times, mode, phase)
    live = bool(cue and not cue[0][0])
    change = cue[0][int(live)] if cue else inf
    choice, wait, arrival = resolve(times, mode, phase, origin, paths, speed)
    spare = clear - notice - arrival - STEP
    wait_gain = (
        wait > EPS
        and spare >= -EPS
        and (notice + paths[origin].side / speed + STEP > clear + EPS)
    )
    # Landing gives a stable firing position. Also bound firing on the
    # last three blocks of the deck before reaching the south bank.
    early = spare + (3 / speed if choice in ("bridge", "wait") else 0)
    first = forecast(times, mode, phase - notice)
    wait_public = public_wait(first, clear)
    delayed = resolve(times, mode, phase + wait_public, origin, paths, speed)[2]
    reply = notice + delayed + STEP <= clear + EPS
    delay = counter_wait(paths[origin], first, clear, notice, speed)
    after = resolve(times, mode, phase + delay, origin, paths, speed)[2]
    contest = notice + after + STEP <= clear + EPS
    return {
        "mode": mode,
        "phase": phase,
        "origin": origin,
        "dps": dps,
        "notice": notice,
        "speed": speed,
        "open": int(live),
        "signalS": change if change < inf else None,
        "nextOpen": int(not live) if change < inf else None,
        "choice": choice,
        "waitS": wait,
        "arrivalS": arrival,
        "spareS": spare,
        "action": int(spare >= -EPS),
        "deckAction": int(early >= -EPS),
        "waitGain": int(wait_gain),
        "publicWaitS": wait_public,
        "publicAction": int(reply),
        "publicAvoided": int(spare >= -EPS and not reply),
        "publicBackfire": int(spare < -EPS and reply),
        "counterWaitS": delay,
        "counterAction": int(contest),
        "counterFinishS": delay + clear,
        "avoided": int(spare >= -EPS and not contest),
        "backfire": int(spare < -EPS and contest),
    }


def summary(mode, origin, rows):
    waits = [r for r in rows if r["waitS"]]
    gains = [r for r in rows if r["avoided"]]
    public = [r["publicWaitS"] for r in rows if r["publicWaitS"]]
    return {
        "mode": mode,
        "origin": origin,
        "n": len(rows),
        **{
            k: mean(r[k] for r in rows)
            for k in (
                "arrivalS",
                "action",
                "deckAction",
                "waitGain",
                "publicAction",
                "publicAvoided",
                "publicBackfire",
                "counterAction",
                "avoided",
                "backfire",
            )
        },
        "maxArrivalS": max(r["arrivalS"] for r in rows),
        "divert": mean(r["choice"] == "divert" for r in rows),
        "wait": len(waits) / len(rows),
        "waitS": mean(r["waitS"] for r in waits) if waits else None,
        "publicWait": len(public) / len(rows),
        "publicCostS": mean(public) if public else None,
        "counterCostS": mean(r["counterWaitS"] for r in gains) if gains else None,
    }


def run(out):
    out.mkdir(exist_ok=False, parents=True)
    paths, retreat = geography()
    summaries, examples = [], []
    for mode, origin in product(MODES, paths):
        seeds = SEEDS if mode in RANDOM else SEEDS[:1]
        rows = []
        for seed in seeds:
            times = schedule(mode, seed)
            for phase, settings in product(range(PERIOD), PANEL):
                row = probe(times, mode, phase, origin, paths, *settings)
                rows.append(row)
                if seed == SEEDS[0] and settings == (60, 1.5, 4.2):
                    examples.append(row)
        summaries.append(summary(mode, origin, rows))
    csvfile(out / "examples.csv", examples)
    csvfile(out / "summary.csv", summaries)
    plan = {
        "sources": signature()
        | {
            k: sha256((ROOT / k).read_bytes()).hexdigest()
            for k in ("access.py", "wing_options.py", "event_routes.py")
        },
        "period": PERIOD,
        "panel": PANEL,
        "seeds": SEEDS,
        "randomIntervals": {s: schedule("alert", s) for s in SEEDS},
        "fixedIntervals": schedule("fixed", 0),
        "origins": {k: vars(v) for k, v in paths.items()},
        "retreatBlocks": retreat,
        "escape": [
            {
                "speed": speed,
                "nearestBankMaxS": min(egress(DECK / 2, speed)),
                "farBankMaxS": egress(0, speed)[1],
                "closedReturnExtraS": (
                    retreat["closedToMiddle"] - retreat["openToMiddle"]
                )
                / speed,
            }
            for speed in sorted({s for _, _, s in PANEL})
        ],
        "rule": "Entry only during [open, close). Entered players retain immediate passage or reversal to a bank, without waiting on deck. Both side exits stay open.",
        "knowledge": "Fixed timetable public. Random announces each change at 10s (alert) or on change (blind). Memory can infer closure after witnessing the opening. Same random schedule. Actors hold the last known state beyond posted changes.",
        "timing": "phase is route decision time, notice after the southern attack begins. signalS to next posted change. Arrival measured from decision to a stationary 10-block firing position off the deck. spareS includes one 2s action. deckAction is optimistic range-only sensitivity.",
        "waiting": "waitGain means the chosen wait allows an action which immediate departure via the permanent side route would miss. No cost-free queueing.",
        "counter": "Public uses only the signal and assumes a 1.5s response. Counter is a favorable benchmark with a scout reporting origin and known speed and delay. Both may wait 0-6s to initiate, finishing by 24s. Action measures scope for a reply, not victory.",
        "samples": "All 60 phase offsets. Fractions of conditions only. Examples use seed 1 of the panel, 60 DPS, 1.5s reaction, 4.2 blocks/s.",
    }
    (out / "plan.json").write_text(json.dumps(plan, indent=2))


if __name__ == "__main__":
    run(Path(sys.argv[1]))
