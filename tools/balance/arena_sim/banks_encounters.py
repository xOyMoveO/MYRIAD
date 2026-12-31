"""Geometry-only opportunities for dust on the previously booked Banks itineraries."""

import argparse
import json
from collections import Counter, defaultdict
from functools import cache
from hashlib import sha256
from itertools import pairwise, product
from math import ceil, dist
from pathlib import Path

from audit import csvfile
from banks_budget import BOARD, DPS, END, ROADS, STYLES
from banks_event_study import PATROL, snapshot
from banks_movement import TPS, steps
from banks_sprint import MODES, MovingTrip, movement_ledger
from banks_trips import ROOT
from terrain import along, segment

EVENTS = json.loads((ROOT / "banks_starfall.json").read_bytes())
CLOCK, DUST = EVENTS["clock"], EVENTS["meteor"]
RADIUS = DUST["radius"]
EPS = 1.0e-8
DURATIONS = tuple(sorted({8, 12, DUST["duration"]}))
BOUNDARIES = {s * TPS for s in DURATIONS}
TIMES = range(CLOCK["firstReveal"] + CLOCK["notice"], END, CLOCK["interval"])
SHIFTS = range(-CLOCK["interval"] // 2, CLOCK["interval"] // 2, 10)
SPOTS = {"x18": EVENTS["supply"]["sites"]} | {
    f"x{x}": {"north": [[-x, -z], [x, -z]], "south": [[-x, z], [x, z]]}
    for x, z in ((11, 24), (10, 25), (9, 25))
}
SELECTED = next((k for k, v in SPOTS.items() if v == DUST["sites"]), "selected")
SPOTS[SELECTED] = DUST["sites"]
FIELDS = (
    "bankPresence",
    "arrive",
    "depart",
    "touch",
    "enter",
    "cross",
    "near",
    "masked",
    "masked15",
    "maskedTicks",
    "masked15Ticks",
    "maskedBothReturningTicks",
    "maskedInPlaceTicks",
    "maskedAtTask",
    "maskedAtTaskTicks",
    "patrol",
)


class Tracked(MovingTrip):
    """Log the underlying moves. Rejected plans never enter the booked seat list."""

    def __init__(self, *args, **kwargs):
        super().__init__(*args, **kwargs)
        self.parts = []

    def go(self, dest):
        start = self.t
        leg = self.state, self.here, dest, self.mode, self.departure
        super().go(dest)
        self.parts.append((start, self.t, leg, "move"))
        return self

    def stay(self, until, action):
        self.parts.append(
            (
                self.t,
                until,
                (self.state, self.here, self.here, self.mode, False),
                action,
            )
        )
        return super().stay(until, action)


# movement_ledger builds a private copy. Never replace the baseline's Trip.
Ledger = movement_ledger()
Ledger.run.__globals__["Trip"] = Tracked


@cache
def points(state, start, dest, mode, departure):
    """One point per movement tick. Preserve momentum through graph vertices."""
    coords = [BOARD.nodes[i] for i in (start, *ROADS(state).routes[start][dest][1])]
    if start == dest:
        return coords
    result = [coords[0]]
    motion = steps(mode, departure=departure)
    step = next(motion)
    prior = 0.0
    for a, b in pairwise(coords):
        length = dist(a, b)
        while step.blocks < prior + length:
            result.append(along(a, b, step.blocks - prior))
            step = next(motion)
        prior += length
    return result + [coords[-1]]


def frames(style, dps, mode, flexible, first, returning=None, acting=None):
    game = Ledger(first, style, dps)
    game.mode, game.departure = mode, True
    game.run("current", flexible)
    history = defaultdict(dict)
    for seat, booked in game.slots.items():
        for trip in booked:
            for start, end, leg, action in trip.parts:
                if start >= end:
                    continue
                path = points(*leg)
                if len(path) > 1 and abs((end - start) * TPS + 1 - len(path)) > 1e-5:
                    raise ValueError("movement samples disagree with the reserved time")
                # Fights use continuous time. Only completed movement steps count.
                for tick in range(
                    ceil(start * TPS - 1e-6), ceil(min(end, END) * TPS - 1e-6)
                ):
                    if seat in history[tick]:
                        raise ValueError("double booking")
                    index = int(tick - start * TPS + 1e-6) if len(path) > 1 else 0
                    history[tick][seat] = path[index]
                    if (
                        returning is not None
                        and leg[2] == trip.anchor
                        and leg[1] != leg[2]
                        and trip.name != "opening"
                    ):
                        returning.add((tick, seat))
                    if acting is not None and action in ("work", "contact"):
                        acting.add((tick, seat))
    return history


def intercept(a, b, centres):
    """A tangent, close-range pair, or two bodies in one circle remain exempt."""
    if dist(a, b) <= DUST["closeRange"] + EPS:
        return False
    return any(
        max(dist(a, c), dist(b, c)) > RADIUS + EPS and segment(c, a, b) < RADIUS - EPS
        for c in centres
    )


def observe(history, start, bank, centres, returning=(), acting=()):
    sign = -1 if bank == "north" else 1
    found = set()
    entry = {}
    ticks = Counter()
    # Both lamps, five original pulses and a single binary result per window.
    if any(
        snapshot(bank, p, pos)
        for p in PATROL["pulses"]
        for pos in history.get((start + p) * TPS, {}).values()
    ):
        found.add("patrol")
    for offset in range(max(DURATIONS) * TPS):
        t = start * TPS + offset
        current = history.get(t, {})
        inside = [(s, p) for s, p in current.items() if sign * p[1] > 15]
        for seat, p in current.items():
            last = history.get(t - 1, {}).get(seat)
            if last and sign * last[1] > 15 >= sign * p[1]:
                found.add("depart")
        seen = set()
        for seat, p in inside:
            found.add("bankPresence")
            before = history.get(t - 1, {}).get(seat)
            if before and sign * before[1] <= 15:
                found.add("arrive")
            for side, c in enumerate(centres):
                key = seat, side
                if dist(p, c) <= RADIUS + EPS:
                    found.add("touch")
                    if before and dist(before, c) > RADIUS + EPS:
                        found.add("enter")
                        entry[key] = before
                elif key in entry:
                    # Exclude a U-turn on the same side of the disc.
                    a = entry.pop(key)
                    if (a[0] - c[0]) * (p[0] - c[0]) + (a[1] - c[1]) * (
                        p[1] - c[1]
                    ) < 0:
                        found.add("cross")
            if seat[0] == 0:
                for other, q in inside:
                    if other[0] != 1 or dist(p, q) > 24:
                        continue
                    found.add("near")
                    if intercept(p, q, centres):
                        seen.add("maskedTicks")
                        if (t, seat) in returning and (t, other) in returning:
                            seen.add("maskedBothReturningTicks")
                        if (t, seat) in acting or (t, other) in acting:
                            found.add("maskedAtTask")
                            seen.add("maskedAtTaskTicks")
                        if (t, seat) in acting and (t, other) in acting:
                            seen.add("maskedInPlaceTicks")
                        found.add("masked")
                        if dist(p, q) <= 15:
                            found.add("masked15")
                            seen.add("masked15Ticks")
        if seen:
            ticks.update(seen)
        if offset + 1 in BOUNDARIES:
            yield (offset + 1) // TPS, Counter(found) + ticks


def collect():
    totals, phases, windows, breakdown = (
        defaultdict(Counter),
        defaultdict(Counter),
        [],
        defaultdict(Counter),
    )
    weights = defaultdict(Counter)
    for mode, flex, style, dps in product(MODES, (0, 1), STYLES, DPS):
        returning, acting = set(), set()
        history = frames(style, dps, mode, flex, "north", returning, acting)
        if history != frames(style, dps, mode, flex, "south"):
            raise ValueError("opening order matters, report these cases separately")
        for spot, sites in SPOTS.items():
            for shift, at, bank in product(SHIFTS, TIMES, sites):
                for duration, c in observe(
                    history, at + shift, bank, sites[bank], returning, acting
                ):
                    c["n"] = 1
                    key = mode, flex, spot, duration
                    totals[(*key, "sweep")].update(c)
                    phases[(*key, shift)].update(c)
                    if spot == SELECTED and duration == DUST["duration"]:
                        for label, speed in ((style, dps), ("mean", "all")):
                            weights[mode, flex, label, speed, "sweep"].update(c)
                            if shift == 0:
                                weights[mode, flex, label, speed, "scheduled"].update(c)
                    if duration == DUST["duration"] and mode == "jump":
                        for attr, label in (
                            ("style", style),
                            ("dps", dps),
                            ("bank", bank),
                        ):
                            breakdown[(*key, attr, label)].update(c)
                    if shift == 0:
                        totals[(*key, "scheduled")].update(c)
                        windows.append(((*key, style, dps, bank, at), c))
    return totals, phases, windows, breakdown, weights


def weighted(key, c):
    # Three pre-900s slots. The fourth card is outside the ledger horizon.
    # Old patrols occupied two of four cards. Now one patrol and one meteor
    # split the banks fairly. Their unconditional marginals are each 1/8.
    unit = 2 * len(TIMES) / c["n"] / 8
    return dict(
        zip(("mode", "flexible", "style", "dps", "scope"), key, strict=True)
    ) | {
        "windows": c["n"],
        "oldPatrol": 2 * c["patrol"] * unit,
        "newPatrol": c["patrol"] * unit,
        "lostPatrol": c["patrol"] * unit,
        "newTouch": c["touch"] * unit,
        "newMasked": c["masked"] * unit,
        "newMasked15": c["masked15"] * unit,
        "maskedSeconds": c["maskedTicks"] * unit / TPS,
    }


def export(out):
    totals, phases, windows, breakdown, weights = collect()
    out.mkdir(exist_ok=True, parents=True)
    paths = {}
    for name, labels, records in (
        ("summary", ("scope",), totals.items()),
        ("phases", ("shift",), phases.items()),
        ("windows", ("style", "dps", "bank", "start"), windows),
        ("split", ("by", "value"), breakdown.items()),
    ):
        path = out / f"encounter-{name}.csv"
        keys = ("mode", "flexible", "spot", "duration", *labels)
        csvfile(
            path,
            (
                dict(zip(keys, group, strict=True)) | {k: c[k] for k in ("n", *FIELDS)}
                for group, c in records
            ),
        )
        paths[path.name] = sha256(path.read_bytes()).hexdigest()
    path = out / "encounter-weighted.csv"
    csvfile(path, (weighted(key, count) for key, count in weights.items()))
    paths[path.name] = sha256(path.read_bytes()).hexdigest()
    files = [
        "banks_encounters.py",
        "banks_event_study.py",
        "banks_starfall.json",
        "banks_rules.json",
        "banks_passes.py",
        "banks_sprint.py",
        "banks_budget.py",
        "banks_trips.py",
        "banks_movement.py",
        "terrain.py",
        "choose.py",
        "access.py",
        "audit.py",
    ]
    plan = {
        "sources": {p: sha256((ROOT / p).read_bytes()).hexdigest() for p in files},
        "outputs": paths,
        "spots": SPOTS,
        "times": list(TIMES),
        "shifts": list(SHIFTS),
        "selected": SELECTED,
        "patrol": "Any booked seat at any of the original five pulses, not player sightings or actual notifications. Old marginal per slot and bank 1/4, new patrol and meteor each 1/8. Each mean weights all nine scripts equally.",
        "return": "BothReturning means both on the final leg to their lane anchor. AtTask means at least one side is scheduled for work or contact, InPlace means both. Waiting excluded. These flags do not establish an attack.",
        "radius": RADIUS,
        "close": DUST["closeRange"],
        "durations": DURATIONS,
        "timing": "Both banks are counterfactuals at each time. Each shift moves the entire schedule. They are not independent matches or occurrence probabilities.",
        "paths": "Use only booked itineraries on the current clock with departure haste. No idle players. Both pass orders checked equal. Sample completed movement steps at 20 Hz.",
        "geometry": "Selected shore means z beyond 15 blocks from the centre, including the crab approach. Count a window once per indicator. Cross requires an entry and an exit in opposite halves. Near is an opposing pair within 24 blocks. Masked requires a non-exempt line through the interior. Masked ticks count the union across pairs.",
        "limits": "No brush, walls, invisibility, abilities, adaptive movement or actual fight. A potential sight interruption does not imply a lock was lost.",
    }
    (out / "encounter-plan.json").write_text(json.dumps(plan, indent=2) + "\n")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("output", type=Path)
    export(parser.parse_args().output)
