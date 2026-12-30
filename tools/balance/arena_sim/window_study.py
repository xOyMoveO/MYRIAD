"""Compare sampled actions at identical horizons. Never train against terminal outcomes."""

import csv
import json
import sys
from collections import Counter, defaultdict
from hashlib import sha256
from pathlib import Path
from statistics import mean

from audit import csvfile, ratio
from crossover import definitions, identity
from field_windows import HORIZONS, OBS, cases
from geometry_check import read_controls
from model import STEP
from timed_camps import create
from transfer import OFFSETS, ROOT, VARIANTS, panel, setup


class StopAtHorizon(Exception):
    pass


def snapshot(game, totals):
    for name in ("units", "unpaid"):
        totals[name] = sum(t["wave" if name == "units" else "lost"] for t in game.sides)
    ordinary = [c for c in game.camps if c.site.kind != "crab"]
    for field, attr in (("spawns", "count"), ("clears", "clears"), ("duels", "fights")):
        totals[field] = sum(getattr(c, attr) for c in ordinary)
    totals["jade"] = sum(
        c.clears > 0 for c in ordinary if c.site.kind == "jade" and c.site.side >= 0
    )
    return {k: totals[k] for k in OBS}


def project(game):
    """Observe without moving a unit, drawing a random number or altering a choice."""
    windows = {}
    totals = Counter()
    sources = set()
    touch, contact, measure = game.touch, game.contact, game.measure

    def strike(c, hitters):
        sources.update(hitters)
        touch(c, hitters)

    def fight(actor, victim):
        sources.add(actor)
        contact(actor, victim)

    def sample():
        measure()
        if game.t + STEP == 60:
            for side in (0, 1):
                twins = [
                    c
                    for c in game.camps
                    if c.site.side == side and c.site.kind == "scout"
                ]
                totals["pair"] += len(twins) == 2 and all(c.clears for c in twins)
        for h in game.all:
            if h.dead or game.t < 20 or h.zone == "base":
                continue
            totals["valid"] += 1
            totals[h.zone] += 1
            if h.zone in ("north", "south"):
                totals["hit"] += h in sources
                totals["cover"] += not h.returning and h.job < 0
                totals["camp"] += (
                    not h.returning
                    and h.job >= 0
                    and game.camps[h.job].site.kind != "crab"
                )
        sources.clear()
        end = game.t + STEP
        if end in HORIZONS:
            windows[end] = snapshot(game, totals)
            if end == max(HORIZONS):
                raise StopAtHorizon

    game.touch, game.contact, game.measure = strike, fight, sample
    try:
        game.run()
    except StopAtHorizon:
        pass
    finally:
        game.touch, game.contact, game.measure = touch, contact, measure
    return windows


def rates(row):
    n = {k: int(row[k]) for k in OBS}
    if n["valid"] != sum(n[k] for k in ("lane", "crab", "north", "south")):
        raise ValueError("count mismatch")
    return {
        "wing": ratio(n["north"] + n["south"], n["valid"]),
        **{
            k: ratio(n[k], n["valid"])
            for k in ("lane", "crab", "camp", "cover", "hit", "north", "south")
        },
        "miss": ratio(n["unpaid"], n["units"]),
        "clear": ratio(n["clears"], n["spawns"]),
        "dispute": ratio(n["duels"], n["spawns"]),
        "pair": 50 * n["pair"],
        "jade": 50 * n["jade"],
    }


def controls():
    _, groups = panel()
    first = read_controls()
    rosters = {("control", k): v for k, v in groups.items()} | {
        ("geometry", k): v["000"]["case"] for k, v in first.items()
    }
    with (ROOT / "field_windows.csv").open(encoding="utf-8-sig") as f:
        rows = list(csv.DictReader(f))
    observations = {
        (r["panel"], r["group"], r["cell"], int(r["end"])): rates(r) for r in rows
    }
    expected = {
        (r["panel"], r["group"], r["cell"], t) for r in cases() for t in HORIZONS
    }
    if len(observations) != len(rows) or set(observations) != expected:
        raise ValueError("incomplete windows")
    return rosters, observations


def compare(rows, observations):
    estimates = defaultdict(list)
    for row in rows:
        key = row["panel"], row["group"], row["cell"], row["end"]
        estimates[row["variant"], key].append(rates(row))
    fitted = []
    for (variant, key), values in estimates.items():
        ref = observations[key]
        cohort, group, cell, end = key
        fitted.append(
            {
                "panel": cohort,
                "model": variant,
                "group": group,
                "cell": cell,
                "end": end,
                "n": len(values),
                **{k: mean(v[k] for v in values) for k in ref},
            }
        )
    return fitted


def contrasts(rows, observations, variants):
    result = []
    for h in HORIZONS:
        for cohort in ("control", "geometry"):
            for v in ("observed", *variants):
                sub = {
                    k: q
                    for k, q in observations.items()
                    if k[3] == h and k[0] == cohort
                }
                block = {k: [] for k in sub}
                if v == "observed":
                    block = {k: [q] for k, q in sub.items()}
                else:
                    for row in rows:
                        key = row["panel"], row["group"], row["cell"], row["end"]
                        if row["variant"] == v and key in block:
                            block[key].append(rates(row))
                # Missing projections are censored. Compute each contrast on
                # complete matched blocks and disclose which offsets completed.
                if not all(block.values()):
                    raise ValueError("no complete estimates for some treatment")
                for level in (0, 1, 2) if cohort == "control" else (0,):
                    for metric in next(iter(sub.values())):
                        predicted = {
                            k: mean(row[metric] for row in value)
                            for k, value in block.items()
                        }
                        change = mean(
                            x for k, x in predicted.items() if k[2][level] == "1"
                        ) - mean(x for k, x in predicted.items() if k[2][level] == "0")
                        result.append(
                            {
                                "panel": cohort,
                                "end": h,
                                "model": v,
                                "factor": ("map", "economy", "ai")[level],
                                "metric": metric,
                                "change": change,
                                "mae": mean(
                                    abs(x - sub[k][metric])
                                    for k, x in predicted.items()
                                ),
                            }
                        )
    return result


def run(out):
    out.mkdir(parents=True, exist_ok=False)
    rosters, observed = controls()
    variants = (*VARIANTS, "timed", "pair", "personal")
    sources = identity() | {
        k: sha256((ROOT / k).read_bytes()).hexdigest()
        for k in (
            "window_study.py",
            "timed_camps.py",
            "field_windows.py",
            "geometry_check.py",
            "transfer.py",
            "field_reference.csv",
            "field_windows.csv",
            "field_worlds.csv",
            "geometry_reference.csv",
            "audit.py",
        )
    }
    rows = []
    missing = []
    for (cohort, group), case in rosters.items():
        for config in definitions():
            if cohort == "geometry" and config[0] not in ("000", "100"):
                continue
            for variant in variants:
                for offset in OFFSETS:
                    factory = setup if variant in VARIANTS else create
                    table = project(factory(config, variant, case, offset))
                    for horizon in HORIZONS:
                        meta = {
                            "panel": cohort,
                            "group": group,
                            "cell": config[0],
                            "variant": variant,
                            "offset": offset,
                            "end": horizon,
                        }
                        if horizon not in table:
                            missing.append(meta)
                        else:
                            rows.append(meta | table[horizon])
        print(cohort, group, flush=True)
    csvfile(out / "counts.csv", rows)
    (out / "plan.json").write_text(
        json.dumps(
            {
                "sources": sources,
                "early_end": missing,
                "offsets": OFFSETS,
                "variants": variants,
            },
            indent=2,
        )
    )
    # Drop the same replicate for every treatment when any one stopped early.
    # A surviving winner cannot donate partial time to only one cell.
    incomplete = {(x["panel"], x["group"], x["offset"], x["end"]) for x in missing}
    rows = [
        r
        for r in rows
        if (r["panel"], r["group"], r["offset"], r["end"]) not in incomplete
    ]
    csvfile(out / "projected.csv", compare(rows, observed))
    csvfile(out / "contrasts.csv", contrasts(rows, observed, variants))


if __name__ == "__main__":
    run(Path(sys.argv[1]))
