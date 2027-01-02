"""Run core Fabric GameTests serially and retain each JVM's actual evidence."""
import argparse
import json
import os
import re
import shutil
import signal
import subprocess
import sys
import time
import xml.etree.ElementTree as ET

import evidence
from hero_index import ROOT, check_sources, test_reasons, instances, roster

sys.path.insert(0, str(ROOT / "tools/mcpfabric"))
import session_capacity


CORE_TESTS = (
    "melee_arc", "first_group", "shuo_pilot", "shuo_iaido_rework", "roster_a", "roster_b",
    "keheng", "yike", "rivet", "roster_delivery", "world_time", "hero_action_time",
    "arena_fixture", "arena_tower_5v5", "arena_tower_3v3",
)


def run(command, log_path, timeout):
    with log_path.open("w", encoding="utf-8") as log:
        with subprocess.Popen(command, cwd=ROOT, stdout=log, stderr=subprocess.STDOUT,
                              start_new_session=os.name != "nt") as proc:
            try:
                return proc.wait(timeout=timeout)
            except (subprocess.TimeoutExpired, KeyboardInterrupt) as error:
                if os.name == "nt":
                    subprocess.run(["taskkill", "/PID", str(proc.pid), "/T", "/F"], check=False)
                else:
                    try:
                        os.killpg(proc.pid, signal.SIGTERM)
                    except ProcessLookupError:
                        pass
                try:
                    proc.wait(timeout=10)
                except subprocess.TimeoutExpired:
                    proc.kill()
                if isinstance(error, KeyboardInterrupt):
                    raise
                return None


def check_xml(report, name):
    if not report.is_file():
        return 0, ["GameTest XML report is missing"]
    try:
        xml = ET.parse(report).getroot()
    except ET.ParseError as error:
        return 0, [f"Invalid XML: {error}"]
    names = [case.get("name") for case in xml.iter("testcase")]
    problems = []
    if names != [f"myriad:{name}"]:
        problems.append(f"Expected only myriad:{name}, found {names!r}")
    for tag in ("failure", "error", "skipped"):
        for node in xml.iter(tag):
            problems.append(f"{tag}: {node.get('message', '')[:300]}")
    return len(names), problems


def execute(name, target, args):
    target.mkdir(parents=True, exist_ok=True)
    log = target / "stdout.txt"
    report = ROOT / "build/reports/fabric-gametest.xml"
    report.unlink(missing_ok=True)
    saved = target / "report.xml"
    saved.unlink(missing_ok=True)
    wrapper = [str(ROOT / "gradlew.bat")] if os.name == "nt" else ["bash", "./gradlew"]
    cmd = [*wrapper, "--no-watch-fs", "runGameTestServer", "-PmyriadGameTests", f"-PgameTestFilter=myriad:{name}"]
    if args.offline:
        cmd.append("--offline")
    if sid := os.environ.get("MYRIAD_CAPACITY_ID"):
        cmd.append(f"-PmyriadRun={sid}")
    started = time.monotonic()
    code = run(cmd, log, args.timeout)
    text = log.read_text(encoding="utf-8", errors="replace")
    if report.exists():
        shutil.copyfile(report, saved)
    cases, problems = check_xml(saved, name)
    if code != 0:
        problems.insert(0, f"Timeout after {args.timeout}s" if code is None else f"Gradle exit {code}")
    for marker in (f"Will run tests matching myriad:{name} (1 tests)", "1 GAME TESTS COMPLETE", "All 1 required tests passed"):
        if marker not in text:
            problems.append("Missing execution evidence: " + marker)
    if problems:
        errors = [line.strip()[:250] for line in text.splitlines()
                  if re.search(r"AssertionError|Exception:|error:|/ERROR\]|FAILED|Caused by:", line)]
        problems.extend(list(dict.fromkeys(errors))[:4])
    return {"filter": "myriad:" + name, "exit_code": code, "passed": not problems,
            "seconds": round(time.monotonic() - started, 2), "xml_testcases": cases,
            "problems": problems, "log": str(log.relative_to(ROOT))}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--list", action="store_true", help="Show selected tests without running Gradle")
    parser.add_argument("--offline", action="store_true")
    parser.add_argument("--hero", action="append", choices=sorted(roster()), default=[])
    parser.add_argument("--group", action="append", default=[], help="Exact test name prefix, e.g. balance or arena")
    parser.add_argument("--stale-from", action="append", default=[], help="Rerun only stale, failed or missing GameTests from evidence JSON(s)")
    parser.add_argument("--expected", help="Optional expected evidence JSON list used with --stale-from")
    parser.add_argument("--repeat", type=int, default=1)
    parser.add_argument("--timeout", type=int, default=300, help="Seconds per JVM")
    parser.add_argument("filters", nargs="*", help="Exact IDs, with or without myriad: (default: core)")
    args = parser.parse_args()
    if min(args.repeat, args.timeout) <= 0:
        parser.error("repeat and timeout must be positive")
    available = instances()
    selected = [f.removeprefix("myriad:") for f in args.filters]
    reasons = {}
    for hero in args.hero:
        matches = test_reasons(hero, available)
        if not matches:
            parser.error(f"No tests for {hero}")
        selected.extend(matches)
        for name, reason in matches.items():
            reasons.setdefault(name, {})[hero] = reason
    for group in args.group:
        matches = [f for f in available if f == group or f.startswith(group + "_")]
        if not matches:
            parser.error(f"No matching group: {group}")
        selected.extend(matches)
    if args.stale_from:
        recs = evidence.load_records(args.stale_from)
        expected = json.loads(evidence.Path(args.expected).read_text(encoding="utf-8")) if args.expected else None
        diff = evidence.compare_evidence(recs, expected=expected)
        stale_tests = diff["rerun"]["gametests"]
        unresolved = [item["test_id"] for item in diff["sections"]["automated"] if item["status"] == "unmapped"]
        if unresolved:
            print("Check unmapped GameTest registrations: " + ", ".join(unresolved))
        if not stale_tests and not selected:
            print("No stale, failed or missing GameTests selected.")
            return 0
        selected.extend(stale_tests)
    if not selected and args.list:
        print("Core:", ", ".join(CORE_TESTS))
        print(f"Available ({len(available)}):", ", ".join(available))
        return 0
    selected = list(dict.fromkeys(selected or CORE_TESTS))
    unknown = set(selected) - set(available)
    if unknown:
        parser.error("Unknown filters: " + ", ".join(sorted(unknown)) + " (see --list)")
    if args.list:
        for name in selected:
            why = ", ".join(f"{h} {r}" for h, r in reasons.get(name, {}).items())
            print(name + ("  # " + why if why else ""))
        return 0
    with session_capacity.batch(ROOT, "gametests", plan=[selected, args.repeat]):
        return run_selected(args, selected)


def run_selected(args, selected):
    output = ROOT / "build/reports/fabric-ci"
    output.mkdir(parents=True, exist_ok=True)
    run_id = evidence.new_run_id()
    run_dir = output / "runs" / run_id
    run_dir.mkdir(parents=True, exist_ok=True)
    prov = evidence.collect_provenance()
    results = []
    records = []
    summary = output / "results.json"
    summary.write_text("[]\n", encoding="utf-8")
    manifest = {"schema": evidence.SCHEMA, "run_id": run_id, "provenance": prov, "records": records,
                "planned_tests": ["myriad:" + test for test in selected], "repeat": args.repeat}

    def save_manifest():
        failed = next((row for row in results if not row["passed"]), None)
        manifest["progress"] = {"completed": len(results), "total": len(selected) * args.repeat,
                                "first_failure": None if not failed else {
                                    "test": failed["filter"], "log": failed["archive_log"],
                                    "reason": failed["problems"][:1]}}
        text = json.dumps(manifest, indent=2, ensure_ascii=False) + "\n"
        (run_dir / "evidence.json").write_text(text, encoding="utf-8")
        (output / "evidence-latest.json").write_text(text, encoding="utf-8")

    save_manifest()
    for i in range(1, args.repeat + 1):
        for name in selected:
            target = output / name
            archive = run_dir / name
            if args.repeat > 1:
                target /= f"run-{i}"
                archive /= f"run-{i}"
            print(f"[{i}/{args.repeat}] myriad:{name}", flush=True)
            result = execute(name, target, args)
            archive.mkdir(parents=True, exist_ok=True)
            for fname in ("stdout.txt", "report.xml"):
                src = target / fname
                if src.is_file():
                    shutil.copyfile(src, archive / fname)
            entry = dict(result, iteration=i, run_id=run_id,
                         archive_log=str((archive / "stdout.txt").relative_to(ROOT)))
            results.append(entry)
            heroes = evidence.infer_heroes_for_test(name)
            artifacts = [str((archive / f).relative_to(ROOT)) for f in ("stdout.txt", "report.xml")
                         if (archive / f).is_file()]
            records.append(evidence.make_record(
                kind="automated",
                run_id=run_id,
                provenance=prov,
                hero=",".join(heroes) if heroes else "shared",
                build="gametest",
                scene=f"myriad:{name}",
                views=["server"],
                test_id=f"myriad:{name}",
                audio_source="n/a",
                result="passed" if result["passed"] else "failed",
                artifacts=artifacts,
                reason="; ".join(result["problems"][:3]) if result["problems"] else "",
                extra={"seconds": result["seconds"], "xml_testcases": result["xml_testcases"], "iteration": i,
                       "repeat": args.repeat, "check_sources": check_sources(name)},
            ))
            summary.write_text(json.dumps(results, indent=2) + "\n", encoding="utf-8")
            save_manifest()
            status = "PASS" if result["passed"] else "FAIL"
            print(f"  {status} {result['seconds']}s  {result['log']}", flush=True)
            for problem in result["problems"]:
                print("  " + problem, flush=True)
            if result["exit_code"] is None:
                break  # Never start another JVM while a cancelled Gradle build may still own the world.
        else:
            continue
        break
    passed = sum(r["passed"] for r in results)
    total = len(selected) * args.repeat
    message = f"Fabric isolated GameTests: {passed}/{total} passed"
    print(f"{message}. Reports: {output} (run archive: {run_dir.relative_to(ROOT)})")
    if os.environ.get("GITHUB_STEP_SUMMARY"):
        with open(os.environ["GITHUB_STEP_SUMMARY"], "a", encoding="utf-8") as out:
            print(message, "\n\n| Filter | Run | Result | XML cases |\n| --- | --- | --- | --- |", file=out)
            for r in results:
                print(f"| {r['filter']} | {r['iteration']} | {'PASS' if r['passed'] else 'FAIL'} | {r['xml_testcases']} |", file=out)
    return 0 if all(evidence.completed_rounds([r for r in records if r["test_id"] == f"myriad:{name}"],
                                              args.repeat) for name in selected) else 1


if __name__ == "__main__":
    raise SystemExit(main())
