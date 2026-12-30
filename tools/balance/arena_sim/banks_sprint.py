"""Flat forward movement sensitivity for existing Banks routes and six-seat budgets."""

import argparse
import json
from functools import cache
from hashlib import sha256
from importlib.util import module_from_spec, spec_from_file_location
from itertools import pairwise, product
from math import dist, isclose
from pathlib import Path

import banks_budget as budget
import banks_passes as passes
import banks_trips as trips
from audit import csvfile
from banks_movement import BASE, TPS, steady_speed, travel_time
from banks_trips import BOARD, DPS, FIELD, GATES, ROOT, TYPES

MODES = ("sprint", "jump")
# Auto differs from hold-jump only during a boosted exit at the base attribute.
STARTS = [*product(MODES, (0, 1)), ("auto", 1)]
seconds = cache(travel_time)
speed = cache(steady_speed)


def approach(blocks, mode, departure=0):
    return {
        "mode": mode,
        "departure": departure,
        "outSeconds": seconds(blocks, mode, departure=bool(departure)),
        "landingSeconds": seconds(
            blocks, mode, departure=bool(departure), require_landing=True
        ),
        "steadySeconds": blocks / speed(mode),
    }


def journey(side, name, targets, origin, mode, departure, dps):
    """One start per leg. No boost renewal between monsters or on the return."""
    label, start, t = origin
    if label != "fountain":
        targets = sorted(targets, key=lambda p: BOARD.cost[start][p[1]])
    node, now, wait, fight = start, t, 0, 0
    out = BOARD.cost[start][targets[0][1]]
    first = approach(out, mode, departure)
    for i, (kind, target) in enumerate(targets):
        now += (
            first["outSeconds"] if i == 0 else seconds(BOARD.cost[node][target], mode)
        )
        delay = max(0, TYPES[kind]["first"] - now)
        duration = TYPES[kind]["hp"] / dps
        now += delay + duration
        wait += delay
        fight += duration
        node = target
    back = seconds(BOARD.cost[node][start], mode)
    leave = trips.nearest(node)
    deadline = trips.next_wave(GATES["first"])
    return {
        "side": side,
        "target": name,
        "origin": label,
        "start": t,
        "dps": dps,
        "outBlocks": out,
        **first,
        "betweenBlocks": sum(BOARD.cost[i][j] for (_, i), (_, j) in pairwise(targets)),
        "wait": wait,
        "fight": fight,
        "killAt": now,
        "backSeconds": back,
        "backAt": now + back,
        "elapsedReturn": now + back - t,
        "exitAt": now + seconds(BOARD.cost[node][leave], mode),
        "flankAt": now + seconds(BOARD.cost[node][FIELD["flank"][side]], mode),
        "midAt": now + seconds(BOARD.cost[node][FIELD["middle"]], mode),
        "buffWave": trips.next_wave(now) if name == "south" else None,
        f"untilWave{deadline}": deadline - now if name == "south" else None,
        "gold": sum(TYPES[k]["gold"] for k, _ in targets),
        "xp": sum(TYPES[k]["xp"] for k, _ in targets),
    }


def routes(side):
    for name, targets in trips.trips(side):
        for origin in trips.origins(side, name, targets):
            settings = STARTS if origin[0] == "fountain" else product(MODES, (0,))
            for (mode, departure), dps in product(settings, DPS):
                yield journey(side, name, targets, origin, mode, departure, dps)


def aid(side):
    for r in trips.aid(side):
        for mode in MODES:
            yield {
                "side": side,
                "route": r["route"],
                "blocks": r["blocks"],
                **approach(r["blocks"], mode),
            }
    start = FIELD["bases"][side]
    for destination in ("middle", "flank"):
        target = FIELD["middle"] if destination == "middle" else FIELD["flank"][side]
        length = BOARD.cost[start][target]
        for mode, departure in STARTS:
            yield {
                "side": side,
                "route": "opening_" + destination,
                "blocks": length,
                **approach(length, mode, departure),
            }


def shortcuts():
    for r in passes.rows():
        for mode in MODES:
            closed = seconds(r["closedBlocks"], mode)
            move = approach(r["blocks"], mode)
            yield {
                **{
                    k: r[k]
                    for k in (
                        "state",
                        "side",
                        "origin",
                        "target",
                        "closedBlocks",
                        "blocks",
                    )
                },
                **move,
                "closedSeconds": closed,
                "savedSeconds": closed - move["outSeconds"],
            }


@cache
def legs(state, start, dest, mode, departure):
    """Keep momentum through graph vertices. Split time at the original region boundaries."""
    path = budget.ROADS(state).routes[start][dest][1]
    parts = []
    travelled = prior = 0
    for i, j in pairwise((start, *path)):
        length = dist(BOARD.nodes[i], BOARD.nodes[j])
        for _, end, zone, inner in budget.partition(i, j):
            stop = seconds(travelled + length * end, mode, departure=departure)
            parts.append((prior, stop, zone, inner))
            prior = stop
        travelled += length
    return parts


class MovingTrip(budget.Trip):
    def __init__(self, book, side, role, start, name, home=False):
        super().__init__(book, side, role, start, name, home)
        self.mode = book.mode
        self.departure = home and book.departure
        self.speed = speed(self.mode)

    def go(self, dest):
        remaining = max(0, budget.END - self.t)
        duration = 0
        for begin, duration, zone, inner in legs(
            self.state, self.here, dest, self.mode, self.departure
        ):
            span = max(0, min(remaining, duration) - begin)
            self.time[zone] += span
            if inner:
                self.time["crab18"] += span
            self.time["walk"] += span
        self.t += duration
        self.here = dest
        self.departure = False
        return self


# Ledger constructs Trip directly. Bind it privately so the baseline in this
# process remains runnable with its original speeds, without copying its policy.
def movement_ledger():
    spec = spec_from_file_location("_sprint_budget", budget.__file__)
    module = module_from_spec(spec)
    spec.loader.exec_module(module)
    module.Trip = MovingTrip
    return module.Ledger


Ledger = movement_ledger()


def scenario(clock, style, first, dps, flexible, mode, departure):
    game = Ledger(first, style, dps)
    game.mode, game.departure = mode, bool(departure)
    summary, seats = game.run(clock, flexible)
    # The base ledger's post-hoc 'saved' metric divides by a constant speed.
    # Reprice each hypothetical return and each direct leg with the same clock.
    savings = 0
    for choice in game.options:
        anchor = FIELD["flank"][choice["side"]]
        costs = budget.ROADS(passes.phase(choice["start"], first)).cost
        for i, j in pairwise(choice["nodes"]):
            savings += (
                seconds(costs[i][anchor], mode)
                + seconds(costs[anchor][j], mode)
                - seconds(costs[i][j], mode)
            )
    summary["saved"] = savings
    for seat in seats:
        if not isclose(
            sum(seat[k] for k in ("idle", "base", "lane", "crab", "other")), budget.END
        ):
            raise ValueError("seat time mismatch")
    return summary, seats


def export(out):
    budgets, roles = [], []
    for clock, style, first, dps, (mode, departure) in product(
        ("current", "legacy"), budget.STYLES, ("north", "south"), DPS, STARTS
    ):
        settings = {
            "clock": clock,
            "style": style,
            "first": first,
            "dps": dps,
            "mode": mode,
            "departure": departure,
        }
        baseline = None
        for flexible in (0, 1):
            report, seats = scenario(flexible=flexible, **settings)
            if baseline is None:
                baseline = report
            label = settings | {"flexible": flexible}
            budgets.append(
                label
                | report
                | {
                    "addedOther": report["otherSeconds"] - baseline["otherSeconds"],
                    "addedGold": report["ordinaryGold"] - baseline["ordinaryGold"],
                    "addedXp": report["ordinaryXp"] - baseline["ordinaryXp"],
                }
            )
            roles.extend(label | s for s in seats)
    out.mkdir(parents=True, exist_ok=True)
    files = {
        "trips": trips.mirrored(routes),
        "aid": trips.mirrored(aid),
        "passes": list(shortcuts()),
        "budget": budgets,
        "roles": roles,
    }
    outputs = {}
    for name, rows in files.items():
        path = out / f"sprint-{name}.csv"
        csvfile(path, rows)
        outputs[path.name] = {
            "rows": len(rows),
            "sha256": sha256(path.read_bytes()).hexdigest(),
        }
    sources = (
        "banks_movement.py",
        "banks_sprint.py",
        "banks_budget.py",
        "banks_passes.py",
        "banks_trips.py",
        "banks_rules.json",
        "terrain.py",
        "access.py",
        "audit.py",
        "choose.py",
    )
    plan = {
        "sources": {k: sha256((ROOT / k).read_bytes()).hexdigest() for k in sources},
        "outputs": outputs,
        "attribute": BASE,
        "tps": TPS,
        "settled": {m: speed(m) for m in MODES},
        "trip": "Start each leg from rest with forward and sprint active. Step through graph turns without speed loss. Crossing a camp centre starts stationary work immediately. Return after combat is a fresh start.",
        "clocks": "Movement crosses at whole ticks. Wait, combat and payout timers keep the original continuous ledger clock. landingSeconds means log the first crossing on ground, allowing overshoot. steadySeconds uses full initial momentum without boost.",
        "departure": "Only the first leg from a fountain can receive the exit boost. jump holds jump, sprint stays grounded, auto uses the movement threshold. All seats use the same mode. No stacking, combat interruption or later recalls.",
        "passes": "Fixed state on a travel leg. Compute closed and open travel independently before subtracting.",
        "budget": "Same 900s, reservations, spawn rules, schedule and region boundaries as banks_budget. Regional crossing time rounded to first tick past the boundary. Lane includes idle. Flexible=1 permits rebooking free windows.",
        "limits": "Flat unobstructed road lengths only. No slowing for bends, slopes, attacks or footing. No outcome estimates for players or AI.",
    }
    (out / "sprint-plan.json").write_text(json.dumps(plan, indent=2) + "\n")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("output", type=Path)
    export(parser.parse_args().output)
