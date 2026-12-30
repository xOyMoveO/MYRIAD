"""Separate geometry-only checks on additional archived seeds and compositions."""

import csv
import json
import sys
from hashlib import sha256
from pathlib import Path
from statistics import mean

from audit import csvfile, load, ratio
from check_study import extra
from crossover import definitions, identity
from transfer import OFFSETS, ROOT, setup

MODES = ("proxy", "dispatch")


def read_controls():
    with (ROOT / "geometry_reference.csv").open(encoding="utf-8-sig") as f:
        rows = list(csv.DictReader(f))
    if len({r["source"] for r in rows}) != 1 or len({r["sha256"] for r in rows}) != 10:
        raise ValueError("mixed or repeated sessions")
    if len({r["mapSha256"] for r in rows}) != 2:
        raise ValueError("expected two maps")
    paired = {}
    for r in rows:
        pair = paired.setdefault(r["group"], {})
        if r["cell"] in pair or any(x["case"] != r["case"] for x in pair.values()):
            raise ValueError("unpaired case")
        pair[r["cell"]] = r
    if len(paired) != 5 or any(set(p) != {"000", "100"} for p in paired.values()):
        raise ValueError("missing controls")
    return paired


def run(out):
    paired = read_controls()
    configs = {c[0]: c for c in definitions()}
    out.mkdir(parents=True, exist_ok=False)
    plan = {
        "per_variant": len(paired) * len(OFFSETS),
        "variants": [v + "-" + k for v in MODES for k in ("000", "100")],
        "sources": identity()
        | {
            n: sha256((ROOT / n).read_bytes()).hexdigest()
            for n in (
                "transfer.py",
                "geometry_reference.csv",
                "geometry_check.py",
                "check_study.py",
                "audit.py",
            )
        },
        "offsets": OFFSETS,
    }
    (out / "plan.json").write_text(json.dumps(plan, indent=2))
    path = out / "games.jsonl"
    with path.open("w") as f:
        for j, (group, control) in enumerate(paired.items()):
            for i, offset in enumerate(OFFSETS):
                for key, r in control.items():
                    for v in MODES:
                        g = setup(configs[key], v, r["case"], offset).run()
                        g.update(
                            case=j * len(OFFSETS) + i,
                            design=v + "-" + key,
                            draft=group,
                            seed=int(r["case"].split("-")[1]) + offset,
                            styles=["balanced"] * 2,
                            swap=r["case"].endswith("-swap"),
                        )
                        print(json.dumps(g, separators=(",", ":")), file=f)
    (out / "complete.sha256").write_text(sha256(path.read_bytes()).hexdigest())
    rows = []
    games = load(out)
    for group, pair in paired.items():
        for v in ("observed", *MODES):
            metrics = {}
            for cell, r in pair.items():
                if v == "observed":
                    metrics[cell] = {
                        k: ratio(float(r[raw]), float(r["valid"]))
                        for k, raw in (
                            ("other", "other"),
                            ("line", "line"),
                            ("camp", "camp"),
                            ("crab", "crab"),
                        )
                    }
                    metrics[cell]["seconds"] = float(r["time"])
                else:
                    matched = [g for g in games[v + "-" + cell] if g["draft"] == group]
                    summaries = [extra([g]) for g in matched]
                    metrics[cell] = {
                        k: mean(g[raw] for g in summaries)
                        for k, raw in (
                            ("other", "other"),
                            ("line", "line_outside"),
                            ("camp", "camp_outside"),
                            ("crab", "crab"),
                            ("seconds", "time"),
                        )
                    }
            rows.append(
                {
                    "group": group,
                    "model": v,
                    "garden": metrics["000"]["other"],
                    "fork": metrics["100"]["other"],
                    **{k: metrics["100"][k] - x for k, x in metrics["000"].items()},
                }
            )
    csvfile(out / "change.csv", rows)


if __name__ == "__main__":
    run(Path(sys.argv[1]))
