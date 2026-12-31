"""Matched effects with roster/style as the resampling unit; seeds and sides travel together."""

import json
import sys
from collections import defaultdict
from hashlib import sha256
from pathlib import Path
from random import Random
from statistics import mean

from audit import csvfile
from long_check import ARMS

METRICS = (
    "lane",
    "crab",
    "wing",
    "hit",
    "earlyHit",
    "north",
    "south",
    "pvp",
    "raid10",
    "privateEmpty",
    "deaths10",
    "loss",
    "whole",
    "support",
    "pair",
    "time",
    "goldGap420",
    "gateClear",
    "gateDuel",
    "slack",
)


def collect(out):
    plan = json.loads((out / "plan.json").read_bytes())
    raw = (out / "raw.jsonl").read_bytes()
    if sha256(raw).hexdigest() != plan["raw"]:
        raise ValueError("raw observations changed")
    groups = defaultdict(dict)
    scenarios = {}
    for b in raw.splitlines():
        r = json.loads(b)
        i = r["case"]
        identity = tuple(r[k] for k in ("left", "right", "draft", "seed", "swap"))
        if scenarios.setdefault(i, identity) != identity or r["arm"] in groups[i]:
            raise ValueError("duplicated or mismatched arm")
        if abs(sum(r[k] for k in ("lane", "crab", "wing")) - 100) > 1e-6:
            raise ValueError("incomplete time partition")
        groups[i][r["arm"]] = r
    if set(groups) != set(range(plan["groups"])) or any(
        set(p) != set(ARMS) for p in groups.values()
    ):
        raise ValueError("missing game")
    return list(groups.values())


def paired(groups, contrast, metric, weights):
    clusters = defaultdict(list)
    for group in groups:
        row = group["native"]
        key = row["left"], row["right"], row["draft"]
        if not all(group[k][metric] is not None for k in weights):
            continue
        x = sum(group[k][metric] * n for k, n in weights.items())
        if metric == "leftStyleScore":
            x = 0.5 + 0.5 * x
        clusters[key].append(x)
    if not clusters:
        return None
    values = [mean(a) for a in clusters.values()]
    rng = Random(819071)
    # Exploratory across this panel; not a population interval for human play.
    samples = sorted(
        sum(rng.choices(values, k=len(values))) / len(values) for _ in range(2000)
    )
    return {
        "effect": contrast,
        "metric": metric,
        "matched": sum(map(len, clusters.values())),
        "blocks": len(values),
        "estimate": mean(values),
        "p025": samples[49],
        "p975": samples[1949],
        "above": sum(v > (0.5 if metric == "leftStyleScore" else 0) for v in values),
    }


def report(out):
    rows = collect(out)
    result = []
    for label, weights in (
        ("AI", {"825-old": -0.5, "825-new": 0.5, "550-old": -0.5, "550-new": 0.5}),
        ("lighter", {"825-old": -0.5, "825-new": -0.5, "550-old": 0.5, "550-new": 0.5}),
        ("interaction", {"825-old": 1, "825-new": -1, "550-old": -1, "550-new": 1}),
        ("target vs native", {"native": -1, "550-new": 1}),
    ):
        for k in METRICS:
            s = paired(rows, label, k, weights)
            if s:
                result.append(s)
    result.append(
        paired(rows, "head to head", "leftStyleScore", {"new-left": 1, "new-right": -1})
    )
    csvfile(out / "paired.csv", result)


if __name__ == "__main__":
    report(Path(sys.argv[1]))
