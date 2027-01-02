"""Run the six-seat Fabric GameTest serially. See AI_MATCHES.md for the panel definitions."""
import argparse
from dataclasses import asdict, dataclass
import hashlib
import itertools
import json
import os
from pathlib import Path
import re
import shutil
import signal
import subprocess
import sys
import time
import xml.etree.ElementTree as ET

if __package__:
    from . import ai_matches as stats
else:
    import ai_matches as stats

ROOT = Path(__file__).resolve().parents[3]
sys.path.insert(0, str(ROOT / "tools/mcpfabric"))
import session_capacity

TELEMETRY = ROOT / "outputs" / "ai-telemetry"
SNAPSHOT = ROOT / "build" / "balance" / "balance-snapshot.json"
HEROES = tuple(stats.HERO_BUILDS)
FIXTURES = ("mirrored-mid-v1", "close-mid-v1", "fixture-v1")
PANELS = (("012345", 371), ("024315", 517), ("015324", 953))
BUDGET_PROFILES = ("control", "sustained", "recovery")
# Match frontline + ranged + support against the same roles, then use assassins in the third slot.
ROSTER = (
    "rivet,yike,yunsheng,cendu,xuanchen,qingluo",
    "lingyuan,hanze,yingxiao,sulan,yike,shuo",
    "yinzhe,qinuo,jie,keheng,luoxia,huzuo",
    "chixiao,qinuo,tianxing,fenjue,luoxia,shuo",
)


def parse_lineup(lineup):
    """Validate before using the lineup in a path, including on manifest replay."""
    stats.require(isinstance(lineup, str), "invalid_plan")
    if sorted(lineup) == list("012345"):
        return tuple(HEROES[int(digit)] for digit in lineup)
    ids = tuple(lineup.split(","))
    stats.require(len(ids) == len(set(ids)) == 6 and all(h in stats.HERO_NAMES for h in ids), "invalid_plan")
    return ids


@dataclass(frozen=True)
class Case:
    lineup: str
    seed: int
    blue: str
    red: str
    swap: bool = False
    builds: str | None = None
    profile: str | None = None

    @property
    def name(self):
        suffix = f"-{self.builds}" if self.builds else ""
        if self.profile:
            suffix += "-budget-" + self.profile
        return f'{self.lineup}-{self.seed}-{self.blue}-{self.red}{"-swap" if self.swap else ""}{suffix}'

    def record(self):
        # Older panels had no per-match build flag in the manifest.
        return {key: value for key, value in asdict(self).items() if value is not None}


def plan(args):
    if args.panel == "single":
        return [Case(args.lineup, args.seed, args.blue, args.red, args.swap)]
    if args.panel == "budget":
        profiles = [args.budget_profile] if args.budget_profile else BUDGET_PROFILES
        return [Case(args.lineup, args.seed, args.blue, args.red, args.swap, profile=p) for p in profiles]
    if args.panel == "roster":
        profiles = [args.builds] if args.builds else ("AAAAAA", "BBBBBB")
        tier = args.tier or "normal"
        return [Case(ids, args.seed, tier, tier, swap, builds)
                for builds in profiles for ids in ROSTER for swap in (False, True)]
    if args.panel == "smoke":
        return [Case("012345", 371, "normal", "normal", swap) for swap in (False, True)]
    if args.panel == "swaps":
        return [Case(lineup, args.seed, "normal", "normal", swap)
                for lineup in ("312045", "042315", "015342") for swap in (False, True)]
    if args.panel == "ladder":
        return [Case(lineup, args.seed, blue, red) for lineup, _ in PANELS[1:]
                for lower, upper in zip(stats.TIERS, stats.TIERS[1:])
                for blue, red in ((lower, upper), (upper, lower))]
    if args.panel == "baseline":
        return ([Case("012345", 371, tier, tier) for tier in stats.TIERS]
                + [Case("012345", 371, tier, target, True)
                   for tier, target in (("normal", "normal"), ("hard", "easy"))]
                + [Case(lineup, seed, blue, red) for lineup, seed in PANELS
                   for blue, red in (("easy", "hard"), ("hard", "easy"))])
    return [Case(lineup, seed, blue, red, swap) for lineup, default in PANELS
            for seed in dict.fromkeys(args.seeds or (default,)) for swap in (False, True)
            for blue, red in itertools.product(stats.TIERS, repeat=2)]


def fingerprint():
    """Fingerprint relevant current files, including uncommitted and newly added sources."""
    digest = hashlib.sha256()
    for root in ("build.gradle", "gradle.properties", "src/main/java", "src/gametest/java",
                 "src/main/resources/data", "src/gametest/resources", "tools/balance/java"):
        path = ROOT / root
        for file in sorted(path.rglob("*")) if path.is_dir() else (path,):
            # Finder writes view preferences inside otherwise identical source trees.
            if file.name != ".DS_Store" and file.is_file():
                digest.update(file.relative_to(ROOT).as_posix().encode() + b"\0")
                digest.update(hashlib.sha256(file.read_bytes()).digest())
    return digest.hexdigest()


def prepare_map(world, *, inspect=False):
    """The importer owns all world reads. Only a generated run ID goes to Gradle."""
    # Preserve a symlink leaf for the importer to reject it.
    supplied = str(world.absolute())
    cmd = ["uv", "run", "--offline", str(ROOT / "tools/arena-check/prepare_ai_map.py"),
           "--world", supplied]
    if inspect:
        cmd.append("--inspect")
    try:
        result = subprocess.run(cmd, cwd=ROOT, capture_output=True, text=True, timeout=180)
    except subprocess.TimeoutExpired:
        raise ValueError("map preparation timed out") from None
    if result.returncode:
        diagnostic = result.stderr.strip().replace(supplied, "<world>").replace(str(world.resolve()), "<world>")
        raise ValueError("map preparation failed: " + diagnostic[-400:])
    info = json.loads(result.stdout)
    stats.require(isinstance(info, dict) and isinstance(info.get("mapSha256"), str)
                  and re.fullmatch("[0-9a-f]{64}", info["mapSha256"])
                  and info.get("scenarioId") == "imported-3v3-" + info["mapSha256"][:16]
                  and type(info.get("chunkCount")) is int and info["chunkCount"] > 0
                  and info.get("tempo") in ("CHERRY_V3", "CHERRY_V4", "CLOUDFORGE_V1"), "invalid_map_context")
    if not inspect:
        run_id = info.get("runId")
        stats.require(isinstance(run_id, str) and re.fullmatch("[0-9a-f]{12}", run_id)
                      and info.get("runDir") == f"run-fabric-gametest/map-{run_id}",
                      "invalid_map_run")
    fields = ["scenarioId", "mapSha256", "tempo", "chunkCount"]
    if not inspect:
        fields += ["runId", "runDir"]
    return {k: info[k] for k in fields}


def command(case, scenario, source_id, xml, run_id=None, *, builds=None):
    builds = case.builds or builds
    wrapper = [str(ROOT / "gradlew.bat")] if os.name == "nt" else ["bash", "./gradlew"]
    return [*wrapper, "--offline", "--no-watch-fs", "runGameTestServer", "-PmyriadGameTests",
            "-PpairBalanceSnapshot=true", "-PgameTestFilter=myriad:ai_full_match", f"-PgameTestReport={xml}",
            f"-PaiSourceId={source_id}", f"-PaiScenario={scenario}", f"-PaiSeed={case.seed}",
            f"-PaiLineup={case.lineup}", f"-PaiBlue={case.blue}", f"-PaiRed={case.red}",
            f"-PaiSwap={str(case.swap).lower()}", *([f"-PaiMapRun={run_id}"] if run_id else []),
            *([f"-PaiBudgetProfile={case.profile}"] if case.profile else []),
            *([f"-PaiBuilds={builds}"] if builds else [])]


def launch(cmd, log, timeout):
    if sid := os.environ.get("MYRIAD_CAPACITY_ID"):
        cmd = [*cmd, f"-PmyriadRun={sid}"]
    with log.open("x", encoding="utf-8") as stream, subprocess.Popen(
            cmd, cwd=ROOT, stdout=stream, stderr=subprocess.STDOUT, start_new_session=os.name != "nt") as proc:
        try:
            return proc.wait(timeout=timeout)
        except (subprocess.TimeoutExpired, KeyboardInterrupt):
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
            raise


def paired_snapshot(data):
    """Check the actual exported rules, not only the two declared hashes."""
    raw = SNAPSHOT.read_bytes()
    snapshot = json.loads(raw)
    stats.require(isinstance(snapshot, dict) and isinstance(snapshot.get("rules"), dict), "invalid_snapshot")
    rules = json.dumps(snapshot["rules"], ensure_ascii=False, sort_keys=True, separators=(",", ":"), allow_nan=False)
    digest = hashlib.sha256(rules.encode()).hexdigest()
    stats.require(snapshot.get("rulesSha256") == digest == data.get("rulesSha256"), "rules_mismatch")
    binding = {k: snapshot.get(k) for k in ("sourceSha", "sourceDirty", "formatVersion", "rulesSha256")}
    return raw, {**binding, "file": SNAPSHOT.name, "sha256": hashlib.sha256(raw).hexdigest()}


def read_case(case, scenario, source_id, directory, start_ns, *, arena=None, builds=None):
    """Offline replay (start_ns=None) reads only archived files, never paths from a log."""
    builds = case.builds or builds
    report = directory / "report.xml"
    stats.require(report.is_file() and report.stat().st_mtime_ns >= (start_ns or 0), "missing_or_stale_xml")
    root = ET.parse(report).getroot()
    stats.require([c.get("name") for c in root.iter("testcase")] == ["myriad:ai_full_match"]
                  and not any(node.tag in ("skipped", "failure", "error") for node in root.iter())
                  and not any(int(node.get(k, 0)) for node in root.iter() for k in ("errors", "failures", "skipped")),
                  "invalid_or_failed_test")
    log = (directory / "game.log").read_text(encoding="utf-8", errors="replace")
    telemetry, tempo = TELEMETRY, "CHERRY_V4"
    if arena:
        telemetry = ROOT / arena["runDir"] / "outputs" / "ai-telemetry"
        tempo = arena["tempo"]
        marker = (f'[ai-map] scenario={scenario} tempo={tempo} mapSha256={arena["mapSha256"]} '
                  f'chunks={arena["chunkCount"]} probes=')
        stats.require(log.count("[ai-map] scenario=") == 1 and re.search(re.escape(marker) + r"[1-9]\d*\b", log),
                      "missing_or_mismatched_map_evidence")
    for marker in ("Will run tests matching myriad:ai_full_match (1 tests)", "1 GAME TESTS COMPLETE",
                   "All 1 required tests passed", "BUILD SUCCESSFUL"):
        stats.require(marker in log, "missing_execution_evidence " + marker)
    results = stats.RESULT.findall(log)
    stats.require(len(results) == 1, "missing_or_ambiguous_result")
    winner, tick, path = results[0]
    if start_ns is None:
        summary = Path(path.strip().replace("\\", "/"))
        if arena:
            stats.require(summary.parent.parts[-4:] == telemetry.parts[-4:], "mismatched_map_run")
        raw = (directory / "runtime-summary.json").read_bytes()
    else:
        summary = Path(path.strip()).resolve()
        stats.require(summary.parent == telemetry.resolve() and summary.name.endswith("-summary.json")
                      and summary.stat().st_mtime_ns >= start_ns, "invalid_or_stale_summary")
        raw = summary.read_bytes()
    data = json.loads(raw)
    markers = re.findall(r"\[ai-full-builds\] builds=(\S+)", log)
    stats.require(markers == ([builds] if builds else []) and isinstance(data, dict)
                  and "forcedBuilds" not in data and "buildOptions" not in data,
                  "mismatched_build_request")
    ids = parse_lineup(case.lineup)
    if "," in case.lineup:
        options = re.findall(r"\[ai-full-roster\] options=([^\r\n]+)", log)
        stats.require(len(options) == 1, "missing_roster_options")
        data["buildOptions"] = json.loads(options[0])
    if builds:
        data["forcedBuilds"] = builds
    stats.validate(data, budget_profile=case.profile)
    if case.profile:
        stats.require(isinstance(data.get("aiBudget"), dict), "missing_budget_telemetry")
        samples = data["aiBudget"].get("serverSamples")
        stats.require(type(samples) is int and abs(samples - data["elapsedTicks"]) <= 1, "incomplete_budget_samples")
        heavy = {"control": 0, "sustained": samples, "recovery": 2400}[case.profile]
        marker = f"[ai-full-budget] profile={case.profile} samples={samples} heavySamples={heavy} workMs=20/60 targetMs=50"
        stats.require(log.count("[ai-full-budget]") == 1 and marker in log, "mismatched_budget_schedule")
    else:
        stats.require("[ai-full-budget]" not in log, "unexpected_budget_schedule")
    if "buildOptions" in data:
        stats.require(tuple(row[0] for row in data["buildOptions"]) == ids, "mismatched_build_order")
    stats.require(summary.name.endswith(f'-{data["matchId"][:8]}-summary.json')
                  and data["winner"] == winner and data["crystalTick"] == int(tick)
                  and data.get("seed") == case.seed and data.get("sourceId") == source_id
                  and data.get("arenaId") == "3v3" and data.get("scenarioId") == scenario
                  and data["tempo"] == tempo, "mismatched_scenario")
    for seat in data["seats"]:
        i = seat["seatIndex"]
        expected = ids[(i + (3 if case.swap else 0)) % 6]
        stats.require(seat["hero"] == expected and seat["faction"] == stats.SIDES[i // 3]
                      and seat["difficulty"] == (case.blue if i < 3 else case.red), "mismatched_seat")
    return raw, data, summary


def verify(case, scenario, source_id, directory, start_ns, *, arena=None, builds=None):
    raw, data, summary = read_case(case, scenario, source_id, directory, start_ns, arena=arena, builds=builds)
    timeline = summary.with_name(summary.name.removesuffix("-summary.json") + "-timeline.jsonl")
    if timeline.is_file() and not timeline.is_symlink() and timeline.stat().st_mtime_ns >= start_ns:
        shutil.copyfile(timeline, directory / "timeline.jsonl")
    snapshot, binding = paired_snapshot(data)
    if case.profile or "forcedBuilds" in data or "buildOptions" in data:
        # The runtime records budgetProfile itself. Only analyzer copies carry build annotations.
        (directory / "runtime-summary.json").write_bytes(raw)
        raw = (json.dumps(data, ensure_ascii=False, indent=2, allow_nan=False) + "\n").encode()
    return raw, data["matchId"], snapshot, binding


def run(args, cases):
    out = args.output.resolve()
    if args.world and out.is_relative_to(args.world.resolve()):
        raise SystemExit("Place evidence outside the supplied world directory.")
    if out.exists() and (not out.is_dir() or any(out.iterdir())):
        raise SystemExit("Use an empty output directory to keep runs isolated.")
    summaries = out / ("budget-summaries" if args.panel == "budget" else "summaries")
    summaries.mkdir(parents=True)
    source_hash = fingerprint()
    source_id = args.source_id or source_hash
    manifest = {"formatVersion": 1, "scenarioId": args.scenario, "sourceId": source_id,
                "tempo": None if args.world else "CHERRY_V4",
                "sourceFingerprint": source_hash, "panel": args.panel,
                "cases": [dict(case.record(), name=case.name, status="pending") for case in cases]}
    selection = {}
    if getattr(args, "builds", None):
        selection["builds"] = manifest["forcedBuilds"] = args.builds

    def save():
        tmp = out / "manifest.tmp"
        tmp.write_text(json.dumps(manifest, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
        tmp.replace(out / "manifest.json")

    accepted, observed = [], set()
    save()
    for idx, (case, record) in enumerate(zip(cases, manifest["cases"]), 1):
        directory = out / "runs" / case.name
        directory.mkdir(parents=True)
        print(f"[{idx}/{len(cases)}] {case.name}", flush=True)
        record["status"] = "running"
        save()
        start = time.time_ns()
        try:
            info = None
            if args.world:
                info = prepare_map(args.world)
                fields = ("mapSha256", "scenarioId", "tempo", "chunkCount")
                if "mapSha256" not in manifest:
                    manifest.update({k: info[k] for k in fields})
                stats.require(all(info[k] == manifest[k] for k in fields), "map_changed_during_batch")
                stats.require(all(c.get("runId") != info["runId"] for c in manifest["cases"]), "reused_map_run")
                record["runId"] = info["runId"]
                save()
            cmd = command(case, manifest["scenarioId"], source_id, directory / "report.xml", record.get("runId"),
                          **selection)
            if getattr(args, "economy", False):
                manifest["raider"] = args.raider or ""
                cmd.append("-PaiEconomy=true")
                if args.raider:
                    cmd.append(f"-PaiRaider={args.raider}")
            record["exitCode"] = launch(cmd, directory / "game.log", args.timeout)
            stats.require(record["exitCode"] == 0, "gradle_failure")
            raw, match_id, snapshot, binding = verify(
                case, manifest["scenarioId"], source_id, directory, start, arena=info, **selection)
            if "raider" in manifest:
                audit = json.loads(raw).get("jungle", {})
                stats.require(audit.get("opponent") == manifest["raider"] and audit.get("lives")
                              and audit.get("samples"), "missing_economic_audit")
            if case.profile or selection or "," in case.lineup:
                record["runtimeSha256"] = hashlib.sha256((directory / "runtime-summary.json").read_bytes()).hexdigest()
            if case.profile:
                record["timelineSha256"] = hashlib.sha256((directory / "timeline.jsonl").read_bytes()).hexdigest()
            stats.require(match_id not in observed, "repeated_match_id")
            stats.require(fingerprint() == source_hash, "source_changed_during_batch")
            if "snapshot" not in manifest:
                (out / SNAPSHOT.name).write_bytes(snapshot)
                manifest["snapshot"] = binding
            stats.require(binding["rulesSha256"] == manifest["snapshot"]["rulesSha256"], "rules_changed_during_batch")
            target = summaries / (case.name + ".json")
            target.write_bytes(raw)
            accepted.append(target)
            observed.add(match_id)
            record.update(status="passed", matchId=match_id, sha256=hashlib.sha256(raw).hexdigest(),
                          rulesSha256=binding["rulesSha256"], snapshotSha256=binding["sha256"])
        except KeyboardInterrupt:
            record.update(status="interrupted")
            raise
        except (OSError, ValueError, TypeError, OverflowError, ET.ParseError, subprocess.TimeoutExpired) as error:
            record.update(status="failed", reason=str(error))
            print(f"  Failed: {error}", flush=True)
        finally:
            record["wallSeconds"] = round((time.time_ns() - start) / 1e9, 3)
            save()
        if (args.world and "runId" not in record
                or record.get("reason") in ("source_changed_during_batch", "rules_changed_during_batch")):
            break
    if args.panel == "budget":
        if __package__:
            from . import ai_budget
        else:
            import ai_budget
        return ai_budget.report(out, save=True)
    report = stats.build(accepted)
    counts = {status: sum(record["status"] == status for record in manifest["cases"])
              for status in ("pending", "failed", "passed")}
    report["batch"] = {"planned": len(cases), **counts}
    report["limitations"].insert(0, f'批次计划 {len(cases)} 局，通过 {counts["passed"]} 局，'
                                   f'失败 {counts["failed"]} 局，未执行 {counts["pending"]} 局。'
                                   '统计只含通过局，故障与未完局见 manifest.json。')
    if "mapSha256" in manifest:
        report["batch"].update({k: manifest[k] for k in ("mapSha256", "scenarioId", "tempo", "chunkCount")})
    stats.write(report, out)
    print(f"{len(accepted)}/{len(cases)} valid matches saved in {out}", flush=True)
    return 0 if len(accepted) == len(cases) else 1


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--economy", action="store_true", help="Save camp lives, receipts and information available to responders")
    parser.add_argument("--raider", help="One named seat follows the independent farm-and-invade script (implies --economy)")
    parser.add_argument("--output", type=Path, required=True, help="New or empty directory")
    parser.add_argument("--panel", choices=("single", "smoke", "roster", "baseline", "swaps", "ladder", "full", "budget"),
                        default="smoke")
    parser.add_argument("--budget-profile", choices=BUDGET_PROFILES, help="Budget only, run just one synthetic input")
    arena = parser.add_mutually_exclusive_group()
    arena.add_argument("--scenario", choices=FIXTURES, help="Synthetic layout, default mirrored-mid-v1")
    arena.add_argument("--world", type=Path, help="Explicitly supplied 3v3 world, one isolated copy per trial")
    parser.add_argument("--source-id", help="Optional label, default is a fingerprint of the tested source")
    parser.add_argument("--seeds", type=int, nargs="+", help="Full panel only, run every lineup at each seed")
    parser.add_argument("--seed", type=int, help="Single, budget, roster or swaps (default 371), ladder (default 847)")
    lineup = parser.add_mutually_exclusive_group()
    lineup.add_argument("--lineup", help="Single or budget, permutation of 012345")
    lineup.add_argument("--heroes", help="Single or budget, six comma-separated unique hero IDs, guardian first")
    parser.add_argument("--builds", help="Six A/B letters in 012345 or pre-swap ID order (single, budget or roster)")
    parser.add_argument("--tier", choices=stats.TIERS, help="Roster only, both teams at this tier (default normal)")
    parser.add_argument("--blue", choices=stats.TIERS)
    parser.add_argument("--red", choices=stats.TIERS)
    parser.add_argument("--swap", action="store_true")
    parser.add_argument("--timeout", type=int, default=600, help="Wall seconds per JVM")
    parser.add_argument("--dry-run", action="store_true", help="Print the plan without writing files or starting Gradle")
    args = parser.parse_args(argv)
    if args.budget_profile and args.panel != "budget":
        parser.error("--budget-profile requires --panel budget")
    if args.builds is not None and (args.panel not in ("single", "budget", "roster") or not re.fullmatch("[AB]{6}", args.builds)):
        parser.error("--builds requires --panel single, budget or roster and six A/B letters")
    if args.tier and args.panel != "roster":
        parser.error("--tier requires --panel roster")
    if args.panel not in ("single", "budget") and (args.swap or args.lineup is not None or args.heroes is not None or args.blue or args.red):
        parser.error("--lineup, --heroes, --blue, --red and --swap require --panel single or budget")
    if args.seed is not None and args.panel not in ("single", "budget", "roster", "swaps", "ladder"):
        parser.error("--seed requires --panel single, budget, roster, swaps or ladder")
    if args.panel != "full" and args.seeds:
        parser.error("--seeds requires --panel full")
    args.lineup = "012345" if args.lineup is None else args.lineup
    if args.seed is None:
        args.seed = 847 if args.panel == "ladder" else 371
    args.blue, args.red = args.blue or "normal", args.red or "normal"
    if sorted(args.lineup) != list("012345"):
        parser.error("--lineup must be a permutation of 012345")
    if args.heroes is not None:
        try:
            if "," not in args.heroes:
                parser.error("--heroes takes six comma-separated IDs")
            parse_lineup(args.heroes)
        except ValueError:
            parser.error("--heroes takes six unique, known hero IDs")
        args.lineup = args.heroes
    if args.raider is not None:
        if args.raider not in parse_lineup(args.lineup):
            parser.error("--raider must be a hero in the selected lineup")
        args.economy = True
    if args.economy and (args.panel != "single" or not args.world):
        parser.error("--economy requires --panel single --world")
    if args.timeout < 1 or any(not -(2**63) <= seed < 2**63 for seed in (args.seeds or [args.seed])):
        parser.error("Expected positive timeout and signed 64-bit seeds")
    if args.source_id is not None and not re.fullmatch("[A-Za-z0-9._-]{1,128}", args.source_id):
        parser.error("Source label must have 1–128 letters, digits, dots, underscores or hyphens")
    if not args.world and not args.scenario:
        args.scenario = FIXTURES[0]
    cases = plan(args)
    if args.dry_run:
        metadata = {"scenarioId": args.scenario, "tempo": "CHERRY_V4"}
        if args.world:
            try:
                metadata = prepare_map(args.world, inspect=True)
            except (OSError, ValueError) as error:
                parser.error(str(error))
        if args.economy:
            metadata["raider"] = args.raider or ""
        if args.builds:
            metadata["forcedBuilds"] = args.builds
        print(json.dumps({**metadata, "cases": [case.record() for case in cases]}, indent=2))
        return 0
    if args.world and args.output.resolve().is_relative_to(args.world.resolve()):
        parser.error("Place evidence outside the supplied world directory.")

    def queued_plan():
        terrain = prepare_map(args.world, inspect=True) if args.world else args.scenario
        return [[case.record() for case in cases], terrain]

    with session_capacity.batch(ROOT, f"ai-{args.panel}", plan=queued_plan):
        return run(args, cases)


if __name__ == "__main__":
    raise SystemExit(main())
