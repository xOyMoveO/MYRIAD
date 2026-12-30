"""Unseen seed offsets on the same archived rosters, then counterfactual opponent styles."""

import csv
import json
import sys
from collections import defaultdict
from hashlib import sha256
from pathlib import Path
from statistics import mean

from approaches import Approach, evaluate
from audit import csvfile
from contest import measure, setup
from crossover import definitions, identity
from experiment import PLAY, cases
from replication import ARCHETYPES, NORMAL, ROOT
from timed_camps import configure
from window_study import controls


def accuracy(out):
    roster, observed = controls()
    configs = {c[0]: c for c in definitions()}
    with (ROOT / "field_screen.csv").open(encoding="utf-8-sig") as f:
        screen = {
            (r["panel"], r["group"], r["cell"]): 100 * int(r["near"]) / int(r["valid"])
            for r in csv.DictReader(f)
        }
    results = []
    for (panel, group), case in roster.items():
        ids, seed, a, b, *swap = case.split("-")
        actors = [ARCHETYPES[x] for x in ids.split(",")]
        teams = (actors[:3], actors[3:])
        for key, (_, rules, adaptive, eco) in configs.items():
            if (panel, group, key) not in screen:
                continue
            original = observed[panel, group, key, 420]
            for offset in (3701, 5197, 6907, 8059):
                for steer in (0, 1):
                    game = Approach(
                        rules,
                        ("balanced", "balanced"),
                        teams[::-1] if swap else teams,
                        int(seed) + offset,
                        bool(swap),
                        profile=NORMAL,
                        tiers=(a, b),
                    )
                    configure(game, adaptive, eco)
                    game.pursue = game.personal = True
                    game.steer = steer
                    game.prior = {}
                    game.struck = set()
                    result = evaluate(game)
                    row = {
                        "panel": panel,
                        "group": group,
                        "cell": key,
                        "offset": offset,
                        "steer": steer,
                        "finishedEarly": int(result is None),
                    }
                    for metric in ("wing", "hit", "near", "loss", "both", "clear"):
                        row[metric] = None if result is None else result[metric]
                        if metric == "near":
                            row[metric + "Ref"] = screen[panel, group, key]
                        else:
                            row[metric + "Ref"] = original[
                                {"loss": "miss", "both": "pair"}.get(metric, metric)
                            ]
                    results.append(row)
    csvfile(out / "checks.csv", results)
    skipped = {
        (r["panel"], r["group"], r["offset"]) for r in results if r["finishedEarly"]
    }
    by = defaultdict(list)
    for r in results:
        if (r["panel"], r["group"], r["offset"]) not in skipped:
            by[r["panel"], r["steer"], r["cell"], r["group"]].append(r)
    if len(by) != 2 * len(screen):
        raise ValueError("missing transfer control")
    checks = []
    for panel in ("control", "geometry"):
        for steer in (0, 1):
            for metric in ("wing", "hit", "near", "loss", "both", "clear"):
                pred = [
                    (k[2][0], mean(r[metric] for r in group), group[0][metric + "Ref"])
                    for k, group in by.items()
                    if k[:2] == (panel, steer)
                ]

                def delta(idx, pred=pred):
                    return mean(x[idx] for x in pred if x[0] == "1") - mean(
                        x[idx] for x in pred if x[0] == "0"
                    )

                checks.append(
                    {
                        "panel": panel,
                        "steer": steer,
                        "metric": metric,
                        "reference": delta(2),
                        "prediction": delta(1),
                        "mae": mean(abs(x - y) for _, x, y in pred),
                    }
                )
    csvfile(out / "accuracy.csv", checks)
    return len(results), len(skipped)


def challenge(out):
    styles = list(zip(PLAY, PLAY[1:] + PLAY[:1], strict=True))
    panel = list(cases(styles, range(4), (35753, 36217)))
    keys = ("001", "101", "111")
    rows = []
    missing = []
    totals = []
    for i, row in enumerate(panel):
        block = []
        for speed in (0.8, 1, 1.2):
            for key in keys:
                metrics = measure(setup(row, key, speed))
                if metrics is None:
                    missing.append([i, key, speed])
                else:
                    block.append(
                        {
                            "case": i,
                            "style": "-".join(row[0]),
                            "draft": row[2],
                            "seed": row[3],
                            "swap": row[4],
                            "speed": speed,
                            "cell": key,
                            **metrics,
                        }
                    )
        if len(block) == 9:
            rows.extend(block)
    csvfile(out / "sensitivity.csv", rows)
    for speed in (0.8, 1, 1.2):
        for key in keys:
            q = [r for r in rows if r["cell"] == key and r["speed"] == speed]
            counts = {k: sum(r[k] for r in q) for k in q[0] if k.startswith("gate_")}
            totals.append(
                {
                    "speed": speed,
                    "cell": key,
                    "n": len(q),
                    **{
                        k: mean(r[k] for r in q if r[k] is not None)
                        for k in (
                            "wing",
                            "hit",
                            "near",
                            "pvp",
                            "loss",
                            "whole",
                            "zero",
                            "both",
                            "support",
                        )
                    },
                    **counts,
                }
            )
    csvfile(out / "summary.csv", totals)
    return len(panel) * 9, missing


def run(out):
    out.mkdir(parents=True, exist_ok=False)
    a, skipped = accuracy(out)
    print("calibration", a, skipped, flush=True)
    trials, m = challenge(out)
    meta = {
        "calibration": a,
        "omittedBlockOffsets": skipped,
        "challenge": trials,
        "early": m,
        "sources": identity()
        | {
            k: sha256((ROOT / k).read_bytes()).hexdigest()
            for k in (
                "holdout.py",
                "contest.py",
                "entrances.py",
                "approaches.py",
                "timed_camps.py",
                "transfer.py",
                "window_study.py",
                "field_screen.csv",
                "field_reference.csv",
                "field_worlds.csv",
                "geometry_reference.csv",
                "field_windows.csv",
                "field_windows.py",
                "geometry_check.py",
                "audit.py",
            )
        },
    }
    (out / "plan.json").write_text(json.dumps(meta, indent=2))


if __name__ == "__main__":
    run(Path(sys.argv[1]))
