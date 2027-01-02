"""Expand Realmfall decisions into independent observations for the progress preview."""
import csv
import json
import re
from pathlib import Path

DATA = Path(__file__).resolve().parents[2] / "docs/design/realmfall"


def table(path):
    with (DATA / path).open(encoding="utf-8", newline="") as f:
        return list(csv.reader(f, delimiter="\t"))[1:]


def requirements():
    phases = {p: summary for p, summary, *_ in table("production/status.tsv")}
    issues = dict(table("roadmap/issues.tsv"))
    work = {p: row for p, *row in table("roadmap/work.tsv")}
    decisions = {row[0] for row in table("decisions/index.tsv")}
    seen = set()
    for phase, action, decision, variants, maps, category, trigger, expected in table("production/acceptance.tsv"):
        if phase not in work or decision not in decisions or not trigger or not expected:
            raise ValueError(f"invalid phase observation: {phase}/{decision}/{action}")
        for variant in variants.split(","):
            for arena in maps.split(","):
                key = ".".join((phase, action, variant, arena))
                if key in seen:
                    raise ValueError(f"duplicate observation: {key}")
                seen.add(key)
                yield dict(id=key, phase=phase, issue=int(issues[phase]), decision=decision,
                           variant=variant, arena=arena, category=category, trigger=trigger,
                           expected=expected, implementation=phases[phase])


def evaluate(row, item):
    if not item:
        return "missing"
    if item["status"] != "current":
        return item["status"]
    if item["result"] != "passed":
        return "not_passed"
    if not item.get("evidence_commit") or not item.get("artifacts") or not item.get("run_id"):
        return "missing_provenance"
    if row["category"] in {"手感", "平衡"}:
        return "pending_manual"
    if row["category"] == "联机" and item["kind"] != "live":
        return "needs_multiplayer"
    observed = item.get("observation", {})
    if not observed.get("actual"):
        return "missing_observation"
    if row["id"].split(".")[1] == "open":
        tick = observed.get("first_open_tick")
        if type(tick) is not int or tick < 4200:
            return "invalid_open_tick"
    return "current"


def matrix(issue, index):
    rows = []
    for row in requirements():
        if row["issue"] != issue:
            continue
        item = index.get(row["id"], {})
        rows.append(dict(row, status=evaluate(row, item), commit=item.get("evidence_commit", ""),
                         artifacts=item.get("artifacts", []), observation=item.get("observation", {})))
    return rows


def activation_ticks(text):
    """Keep the earliest observation per variant and arena, including early regressions."""
    events = {}
    pattern = (r"\[realmfall-live\] activated Sky City [^\n]*?cherry=(true|false) strong=(true|false) at=(\d+)\b"
               r"|\[realm-match\] scene=sky strong=(true|false) cherry=(true|false) activation=(\d+)\b")
    for a, b, tick, strong, cherry, activation in re.findall(pattern, text):
        variant = "强化" if (b or strong) == "true" else "常规"
        arena = "cherry" if (a or cherry) == "true" else "cloudforge"
        key = f"P1.open.{variant}.{arena}"
        value = int(tick or activation)
        events[key] = min(value, events.get(key, value))
    return events


def main():
    import argparse
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--log", type=Path, action="append")
    args = parser.parse_args()
    if not args.log:
        print(json.dumps(list(requirements()), ensure_ascii=False, indent=2))
        return 0
    failed = False
    for path in args.log:
        ticks = activation_ticks(path.read_text(encoding="utf-8", errors="replace"))
        print(path, json.dumps(ticks, ensure_ascii=False))
        failed |= not ticks or min(ticks.values()) < 4200
    return int(failed)


if __name__ == "__main__":
    raise SystemExit(main())
