"""Expand Realmfall decisions into independent observations for the progress preview."""
import csv
import json
import re
from pathlib import Path

SKY_FIRST_TICK = 6000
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
        if type(tick) is not int or tick < SKY_FIRST_TICK:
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
    armed = {}
    # The 'strong' flag on the first batch refers to installed moving islands,
    # which do not exist until TEMPLE. Use the choice armed for that match.
    for line in text.splitlines():
        if "[realmfall-live]" in line:
            setup = re.search(r"armed Sky City match=(\S+) cherry=(true|false) strong=(true|false)\b", line)
            if setup:
                match, cherry, strong = setup.groups()
                armed[match, cherry] = strong
                continue
            opening = re.search(r"activated (NORTH|SOUTH|GARDENS|Sky City) match=(\S+) "
                                r"cherry=(true|false) strong=(true|false) at=(\d+)\b", line)
            if not opening:
                continue
            batch, match, cherry, strong, tick = opening.groups()
            if batch != "Sky City":
                strong = armed.get((match, cherry))
                if strong is None:
                    continue
        else:
            trial = re.search(r"\[realm-match\] scene=sky strong=(true|false) cherry=(true|false) activation=(\d+)\b", line)
            if not trial:
                continue
            strong, cherry, tick = trial.groups()
        variant = "强化" if strong == "true" else "常规"
        arena = "cherry" if cherry == "true" else "cloudforge"
        key = f"P1.open.{variant}.{arena}"
        events[key] = min(int(tick), events.get(key, int(tick)))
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
        failed |= not ticks or min(ticks.values()) < SKY_FIRST_TICK
    return int(failed)


if __name__ == "__main__":
    raise SystemExit(main())
