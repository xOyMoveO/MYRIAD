"""Read-only PR stack audit. Compare pinned GitHub refs with Git objects, never the working tree."""
from __future__ import annotations

import argparse
import json
from pathlib import Path
import re
import subprocess
import sys
import time

ROOT = Path(__file__).resolve().parents[2]
REPO = "xOyMoveO/MYRIAD"
FIELDS = "number,state,baseRefName,baseRefOid,headRefName,headRefOid,mergeCommit,mergedAt,statusCheckRollup"
REQUIRED = {"build", "Quick Checks"}


def run(*args):
    for attempt in range(3):
        result = subprocess.run(args, cwd=ROOT, capture_output=True, timeout=90)
        if not result.returncode:
            return result.stdout
        msg = result.stderr.decode(errors="replace").strip()
        if args[0] != "gh" or attempt == 2 or not re.search(r"EOF|timeout|connection reset|HTTP 50[234]", msg):
            raise RuntimeError(msg or f"{args[0]} exited {result.returncode}")
        time.sleep(1 + attempt)


def oid(value):
    if not value or not re.fullmatch("[0-9a-f]{40}", value):
        raise ValueError(f"Missing or invalid Git commit: {value!r}")
    return value


def main_tip():
    data = json.loads(run("gh", "api", f"repos/{REPO}/git/ref/heads/main"))
    return oid(data["object"]["sha"])


def pr_info(number):
    info = json.loads(run("gh", "pr", "view", str(number), "--repo", REPO, "--json", FIELDS))
    if info["number"] != number:
        raise ValueError(f"Unexpected PR returned for #{number}")
    return info


def main_checks(commit):
    pages = json.loads(run("gh", "api", "--paginate", "--slurp",
                           f"repos/{REPO}/commits/{commit}/check-runs?per_page=100"))
    return checks([c for page in pages for c in page["check_runs"] if c["head_sha"] == commit])


def checks(runs):
    results = []
    for run_info in runs or []:
        name = run_info.get("name") or run_info.get("context") or "unknown"
        status = (run_info.get("status") or "").upper()
        result = (run_info.get("conclusion") if status == "COMPLETED"
                  else status or run_info.get("state"))
        results.append([name, (result or "UNKNOWN").upper()])
    for missing in sorted(REQUIRED - {name for name, _ in results}):
        results.append([missing, "MISSING"])
    return sorted(results)


def git(*args):
    return run("git", *args)


def tree(commit):
    blobs = {}
    for record in git("ls-tree", "-rz", oid(commit)).split(b"\0")[:-1]:
        entry, path = record.split(b"\t", 1)
        mode, _, blob = entry.decode().split()
        blobs[path.decode()] = (mode, blob)
    return blobs


def changes(base, head):
    """Full three-dot diff. Splitting renames checks both the old and new locations."""
    bases = git("merge-base", "--all", oid(base), oid(head)).decode().splitlines()
    if not bases:
        raise ValueError("Missing PR merge base")
    delta = {}
    # Cross-merges can have several best ancestors. Their deltas all end at the
    # same head, so the union covers every candidate diff without choosing a base.
    for ancestor in bases:
        raw = git("diff", "--no-ext-diff", "--no-renames", "--ignore-submodules=none",
                  "--raw", "--no-abbrev", "-z", ancestor, head, "--")
        fields = raw.split(b"\0")[:-1]
        for entry, path in zip(fields[::2], fields[1::2]):
            _, mode, _, blob, status = entry.decode().split()
            delta[path.decode()] = None if status == "D" else (mode, blob)
    return bases, delta


def route(pr, stack, tip):
    """Follow a child merged into a parent only if the parent's actual PR head included it."""
    chain = []
    while pr["number"] not in chain:
        chain.append(pr["number"])
        if pr["state"] != "MERGED":
            return chain, pr["state"]
        merged = oid((pr.get("mergeCommit") or {}).get("oid"))
        if pr["baseRefName"] == "main":
            if git("merge-base", merged, tip).decode().strip() != merged:
                return chain, "merge commit outside main"
            return chain, "main"
        parents = [p for p in stack if p["headRefName"] == pr["baseRefName"]]
        if len(parents) != 1:
            return chain, "unverified parent branch"
        parent = parents[0]
        if parent["mergedAt"] and pr["mergedAt"] > parent["mergedAt"]:
            return chain, f"merged after parent #{parent['number']}"
        if git("merge-base", merged, oid(parent["headRefOid"])).decode().strip() != merged:
            return chain, f"not in parent #{parent['number']} head"
        pr = parent
    return chain, "cyclic parent branches"


def matches(delta, target, path, text):
    if path not in delta:
        return "outside PR diff"
    if text is None:
        return "match" if delta[path] == target.get(path) else "path differs"
    for label, item in (("head", delta[path]), ("main", target.get(path))):
        if not item or not item[0].startswith("100") or text.encode() not in git("cat-file", "blob", item[1]):
            return f"text missing in {label}"
    return "match"


def inspect(pr, stack, tip, target, assertions):
    row = {key: value for key, value in pr.items() if key != "statusCheckRollup"}
    row["checks"] = checks(pr["statusCheckRollup"])
    reasons = row["review"] = []
    if any(result != "SUCCESS" for _, result in row["checks"]):
        reasons.append("PR checks not green")
    if pr["baseRefName"] != "main" and pr["state"] != "MERGED":
        reasons.append("base is not main")
    if pr["state"] == "OPEN" and pr["baseRefName"] == "main" and pr["baseRefOid"] != tip:
        reasons.append("base moved")
    try:
        row["chain"], row["route"] = route(pr, stack, tip)
        if row["route"] != "main":
            reasons.append(row["route"])
    except (ValueError, RuntimeError) as error:
        reasons.append(f"cannot verify merge: {error}")
    try:
        bases, delta = changes(pr["baseRefOid"], pr["headRefOid"])
        row["mergeBases"] = bases
        row["diff"] = [f"git diff --no-ext-diff --no-textconv --binary {base} {pr['headRefOid']} --"
                       for base in bases]
        row["paths"] = sorted(delta)
        row["different"] = sorted(p for p, blob in delta.items() if target.get(p) != blob)
        if row.get("route") == "main":
            final = next(p for p in stack if p["number"] == row["chain"][-1])
            row["mainMerge"] = final["mergeCommit"]["oid"]
            landed = target if row["mainMerge"] == tip else tree(row["mainMerge"])
            row["atMergeDifferent"] = sorted(p for p, blob in delta.items() if landed.get(p) != blob)
            if row["atMergeDifferent"]:
                reasons.append(f"{len(row['atMergeDifferent'])} path(s) differed at integration")
        if not delta or row["different"]:
            reasons.append("empty diff" if not delta else f"{len(row['different'])} path(s) differ from main")
        row["assertions"] = [
            {"path": path, "contains": text, "result": matches(delta, target, path, text)}
            for path, text in assertions
        ]
        if any(item["result"] != "match" for item in row["assertions"]):
            reasons.append("key path or registration mismatch")
    except (ValueError, RuntimeError) as error:
        reasons.append(f"cannot compare objects, check local history and PR refs: {error}")
    return row


def audit(numbers, assertions):
    tip = main_tip()
    stack = [pr_info(number) for number in numbers]
    target = tree(tip)
    rows = [inspect(pr, stack, tip, target, assertions.get(pr["number"], [])) for pr in stack]
    for pr, row in zip(stack, rows):
        if pr_info(pr["number"]) != pr:
            row["review"].append("PR changed during inspection, repeat full review")
    ci = main_checks(tip)
    review = [] if all(status == "SUCCESS" for _, status in ci) else ["main checks not green"]
    if main_tip() != tip:
        review.append("main moved during inspection, repeat full review")
    return {"main": tip, "checks": ci, "review": review, "prs": rows,
            "verified": not review and not any(row["review"] for row in rows)}


def summary(report):
    def labels(results):
        return ", ".join(f"{name}={status}" for name, status in results)

    print(f"main {report['main']}  {labels(report['checks'])}")
    for row in report["prs"]:
        print(f"#{row['number']} {row['state']}  {row['headRefName']}@{row['headRefOid']} -> "
              f"{row['baseRefName']}@{row['baseRefOid']}  {labels(row['checks'])}")
        if "atMergeDifferent" in row:
            print(f"  main merge {row['mainMerge']}: {len(row['atMergeDifferent'])} differing path(s) at integration")
        if "diff" in row:
            print(f"  {len(row['paths'])} path(s)")
            for command in row["diff"]:
                print(f"  {command}")
            for path in row["different"][:5]:
                print(f"  differs: {path}")
            if len(row["different"]) > 5:
                print("  ... see --json for all paths")
        for item in row.get("assertions", []):
            print(f"  {item['result']}: {item['path']} {item['contains'] or ''}")
        for reason in row["review"]:
            print(f"  REVIEW: {reason}")
    for reason in report["review"]:
        print(f"REVIEW: {reason}")
    print("VERIFIED" if report["verified"] else "REVIEW")


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("prs", type=int, nargs="+", help="include every parent and child PR number")
    parser.add_argument("--path", action="append", default=[], metavar="PR:PATH", help="require exact change on main")
    parser.add_argument("--contains", action="append", default=[], metavar="PR:PATH=TEXT",
                        help="require literal registration text in PR head and main")
    parser.add_argument("--json", action="store_true", help="include the complete file lists")
    args = parser.parse_args(argv)
    assertions = {}
    if len(set(args.prs)) != len(args.prs) or min(args.prs) < 1:
        parser.error("supply each positive PR number once")
    for value, literal in [(v, False) for v in args.path] + [(v, True) for v in args.contains]:
        number, _, spec = value.partition(":")
        if not number.isdecimal() or int(number) not in args.prs or not spec:
            parser.error(f"expected a listed PR number and path: {value}")
        path, _, text = spec.partition("=")
        if literal and (not path or not text.strip()):
            parser.error(f"missing path or text: {value}")
        check = (path, text) if literal else (spec, None)
        assertions.setdefault(int(number), []).append(check)
    try:
        report = audit(args.prs, assertions)
    except (OSError, RuntimeError, ValueError, KeyError, subprocess.TimeoutExpired) as error:
        print(f"Cannot verify PR stack (check gh access and local Git objects): {error}", file=sys.stderr)
        return 2
    if args.json:
        print(json.dumps(report, ensure_ascii=False, indent=2))
    else:
        summary(report)
    return 0 if report["verified"] else 1


if __name__ == "__main__":
    raise SystemExit(main())
