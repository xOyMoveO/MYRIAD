#!/usr/bin/env python3
"""Verify Q-to-ticket traceability, not game behavior or human acceptance."""
import argparse
import collections
from pathlib import Path
import re
import sys

ROOT = Path(__file__).resolve().parents[2]
TABLE = ROOT / "docs/verification/interface-coverage.md"
# Each Q has a single lead issue, even when implementation spans other tickets.
OWNERS = {
    393: [*range(1, 7), 102, 103, 118, 121],
    394: [7, 8, 9, 10, 23, 36, 47, 104, 105, 106, 107, 108, 111, 119],
    395: [11, 12, *range(17, 23), *range(24, 33)],
    396: [33, 34, 35, *range(37, 47)],
    397: [*range(48, 56)],
    398: [*range(56, 66)],
    399: [*range(67, 85), 86],
    400: [66, "66.1", "66.2", 87, 88, 89, 110],
    401: [*range(90, 102)],
    402: [13, 85, 116, 117],
    403: [14, 15, 16, 109, 112, 113, 114, 115, 120],
}
EXPECTED = {f"Q{q}": f"#{owner}" for owner, items in OWNERS.items() for q in items}
KINDS = {"复用", "改造", "新增", "另期"}
STATES = {"已接入", "部分", "待做", "另期"}


def validate(text, design=None):
    issues = []
    counts = collections.Counter()
    totals = collections.Counter()
    names = {p.stem for p in (ROOT / "src").rglob("*.java")}
    for number, line in enumerate(text.splitlines(), 1):
        if not re.match(r"^\|\s*Q\d", line):
            continue
        fields = [field.strip() for field in line.strip("|").split("|")]
        q = fields[0]
        counts[q] += 1
        if len(fields) != 11 or any(not field or field in {"-", "—"} for field in fields):
            issues.append(f"line {number}: {q} needs 11 non-empty fields")
            continue
        _, owner, screen, kind, state, detail, dependency, scenario, auto, live, human = fields
        if EXPECTED.get(q) != owner:
            issues.append(f"{q}: expected {EXPECTED.get(q)}, got {owner}")
        if kind not in KINDS or state not in STATES:
            issues.append(f"{q}: invalid capability or implementation status")
        totals[state] += 1
        if not re.search(r"0[1-8]|全流程", screen):
            issues.append(f"{q}: missing screen reference")
        if len(detail) < 8 or len(dependency) < 2 or len(scenario) < 5:
            issues.append(f"{q}: provide implementation, dependency and reproducible scenario")
        for name in re.findall(r"`([A-Z][a-zA-Z0-9]+)`", detail):
            if name not in names:
                issues.append(f"{q}: missing Java source {name}.java")
        for column, value in (("auto", auto), ("live", live), ("human", human)):
            if value not in {"待验", "另期"} and not re.fullmatch(r"(部分|通过|失败|受阻)（[^（）]+）", value):
                issues.append(f"{q}: {column} requires a status and evidence reference")
    for q in sorted(EXPECTED.keys() | counts.keys()):
        if counts[q] != 1:
            issues.append(f"{q}: found {counts[q]} rows")
    if design is not None:
        files = list(design.glob("*.md"))
        if len(files) != 15:
            issues.append(f"expected 15 design documents, got {len(files)}")
        spec = collections.Counter(
            q for path in files for q in re.findall(
                r"^- (Q[0-9]+(?:\.[0-9]+)?)\s+", path.read_text(encoding="utf-8"), re.MULTILINE
            )
        )
        if counts != spec:
            issues.append(f"design mismatch: missing {dict(spec - counts)}, extra {dict(counts - spec)}")
    return issues, totals


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--design", type=Path, help="万象界面翻新目录，来自 b8f1a2ef 的只读检出")
    parser.add_argument("--table", type=Path, default=TABLE)
    args = parser.parse_args()
    issues, totals = validate(args.table.read_text(encoding="utf-8"), args.design)
    if issues:
        print("\n".join(issues), file=sys.stderr)
        return 1
    print(f"{len(EXPECTED)} Q entries, {len(OWNERS)} issues. Implementation status: {dict(totals)}")
    print("Traceability only. No client, server, performance or human verdict.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
