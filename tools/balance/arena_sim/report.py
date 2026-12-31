"""Build a self-contained Chinese report and a matched, swap-aware scorecard."""

import csv
import json
import sys
from collections import defaultdict
from hashlib import sha256
from pathlib import Path
from statistics import mean, median

from audit import (
    WINGS,
    ZONES,
    audit,
    compare,
    csvfile,
    cut,
    load,
    matchups,
    sites,
    summary,
)
from engine import Game
from experiment import DRAFTS, PLAY, SELECTED, fingerprint
from placement import relocate
from terrain import terrain

PANELS = (
    "backcheck",
    "screen",
    "economy",
    "pressure",
    "sensitivity",
    "placement",
    "holdout",
    "challenge",
    "confirmation",
)


def outcomes(games):
    opponents = defaultdict(list)
    for g in games:
        for s, k in enumerate(g["styles"]):
            if k not in PLAY:
                opponents[k].append(0.5 if g["winner"] < 0 else int(s == g["winner"]))
    return {k: [len(a), 100 * mean(a)] for k, a in opponents.items()}


def details(games):
    return {
        "summary": summary(games),
        "sites": {name: dict(values) for (name, _), values in sites(games).items()},
        "matrix": {
            r["policy"] + "-" + r["opponent"]: r["score"] for r in matchups(games)
        },
    }


def pairs(groups):
    for other in groups:
        if other == "garden":
            continue
        rows = compare({"garden": groups["garden"], other: groups[other]}, "garden")
        # Report mirrored sides jointly. They are deliberately correlated.
        by_id = cut(rows, lambda r: r["case"] // 2)
        for k, group in by_id.items():
            if [r["swapped"] for r in group] != [False, True]:
                raise ValueError("missing mirror")
            yield {
                "design": other,
                "pair": k,
                "policy": "-".join(groups[other][2 * k]["styles"]),
                "seed": group[0]["seed"],
                "draft": group[0]["draft"],
                **{
                    field: mean(r[field] for r in group)
                    for field in ("lane", "other", "action", "seconds")
                },
            }


def graph(rules, variant):
    b = terrain(rules["layout"], rules["forge"], rules["crossing"], rules["inner_exit"])
    points = b.sites
    if variant == "jade":
        game = Game(SELECTED, PLAY[:2], DRAFTS[0], 1)
        relocate(game, "jade")
        points = [c.site for c in game.camps]
    return {
        "points": b.nodes,
        "edges": b.edges,
        "lane": b.lane,
        "bases": b.home,
        "towers": [[b.point(z) for z in side] for side in b.towers],
        "camps": [(s.key, s.kind, s.node) for s in points],
    }


def reference():
    with Path(__file__).with_name("reference.csv").open(encoding="utf8") as f:
        cohorts = cut(csv.DictReader(f), lambda row: row["cohort"])
    measured = {}
    for k, rows in cohorts.items():
        if len(rows) != 9 or any(int(r["unknown"]) for r in rows):
            raise ValueError("incomplete engine reference")
        counts = {
            field: sum(int(r[field]) for r in rows)
            for field in ("lane", "crab", "other")
        }
        n = sum(counts.values())
        measured[k] = {key: 100 * v / n for key, v in counts.items()}
        measured[k].update(
            valid=n,
            time=median(float(r["seconds"]) for r in rows),
            first=median(float(r["firstTowerSec"]) for r in rows),
        )
    return measured


def horizon(groups):
    # Retain a case only if all matched maps reached minute ten. The
    # unrestricted figures still include early wins and censored endings.
    matched = list(zip(*groups.values(), strict=True))
    eligible = [row for row in matched if min(g["seconds"] for g in row) >= 600]
    rows = []
    for i, k in enumerate(groups):
        for cohort, conditions in (("all", matched), ("complete", eligible)):
            if not conditions:
                continue

            def total(z, i=i, conditions=conditions):
                return sum(
                    row[i].get(phase + "_" + z, 0)
                    for phase in ("early", "mid")
                    for row in conditions
                )

            valid = sum(total(z) for z in ZONES)
            rows.append(
                {
                    "layout": k,
                    "cohort": cohort,
                    "cases": len(conditions),
                    "seconds": valid,
                    "lane": 100 * total("lane") / valid,
                    "crab": 100 * total("crab") / valid,
                    "other": 100 * sum(total(z) for z in WINGS) / valid,
                    "action": 100 * sum(total(z + "_active") for z in WINGS) / valid,
                }
            )
    return rows


def data(root):
    panels = {"observed": reference()}
    count = 0
    for panel in PANELS:
        folder = root / panel
        plan = json.loads((folder / "plan.json").read_bytes())
        expected = fingerprint()
        if panel in ("placement", "confirmation", "challenge"):
            expected["placement.py"] = sha256(
                Path(__file__).with_name("placement.py").read_bytes()
            ).hexdigest()
        if plan["code"] != expected:
            raise ValueError(f"model revision mismatch for {panel}")
        audit(folder)
        groups = load(folder)
        count += sum(map(len, groups.values()))
        panels[panel] = {k: summary(g) for k, g in groups.items()}
        if panel == "placement":
            panels["placementScores"] = {k: outcomes(g) for k, g in groups.items()}
        if panel == "pressure":
            panels["opponents"] = {k: outcomes(g) for k, g in groups.items()}
        if panel == "challenge":
            panels["recheck"] = {k: outcomes(g) for k, g in groups.items()}
        if panel in ("holdout", "confirmation"):
            study = {"opening": horizon(groups)}
            csvfile(folder / "opening.csv", study["opening"])
            panels[panel + "_study"] = study
            study["plans"] = {k: graph(v, k) for k, v in plan["variants"].items()}
            paired = list(pairs(groups))
            csvfile(folder / "mirrors.csv", paired)
            study["mirrors"] = {
                k: {
                    "n": len(a),
                    "improved": sum(r["action"] > 0 for r in a),
                    "lane": mean(r["lane"] for r in a),
                    "action": mean(r["action"] for r in a),
                    "median": median(r["action"] for r in a),
                }
                for k, a in cut(paired, lambda r: r["design"]).items()
            }
            study["results"] = {}
            for k, g in groups.items():
                filters = {"all": details(g)}
                for label, f in (
                    ("draft", lambda r: r["draft"]),
                    ("seed", lambda r: r["seed"]),
                    ("pair", lambda r: "-".join(sorted(r["styles"]))),
                ):
                    for v, rows in cut(g, f).items():
                        filters[label + "-" + str(v)] = details(rows)
                study["results"][k] = filters
    panels["count"] = count
    return panels


def build(root):
    report = data(root)
    html = Path(__file__).with_name("report.html").read_text()
    payload = json.dumps(report, allow_nan=False, separators=(",", ":")).replace(
        "<", "\\u003c"
    )
    (root / "index.html").write_text(html.replace("/*DATA*/", payload))
    print(
        "matches",
        report["count"],
        report["confirmation_study"]["mirrors"],
        report["recheck"]["jade"],
    )


if __name__ == "__main__":
    build(Path(sys.argv[1]))
