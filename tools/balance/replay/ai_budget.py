"""Replay an isolated ai_full_match synthetic budget panel. Never starts a server."""
import argparse
import hashlib
import json
from pathlib import Path
import re
import sys
from xml.etree.ElementTree import ParseError

if __package__:
    from . import ai_coordination as coordination, run_ai_matches as runner
else:
    import ai_coordination as coordination
    import run_ai_matches as runner


require = runner.stats.require
TICKS = ("normalTicks", "busyTicks", "criticalTicks")
COUNTERS = (*TICKS, "transitions", "serverSamples", "planningDeferrals", "fairGrants")


def measure(data, frames):
    coordination.check_timeline(frames, data)
    profile, budget, perf = data["budgetProfile"], data["aiBudget"], data["matchAiPerf"]
    require(frames[-1]["aiBudget"] == budget and abs(perf["samples"] - data["elapsedTicks"]) <= 1
            and budget["planningDeferrals"] == perf["degradedCalls"], "budget_summary_mismatch")
    previous = dict.fromkeys(COUNTERS, 0)
    recovered = None
    for frame in frames:
        state = frame["aiBudget"]
        tick = frame["tick"] - frames[0]["tick"]
        heavy = profile == "sustained" or profile == "recovery" and state["serverSamples"] <= 2400
        require(frame["budgetProfile"] == profile and state["pressureLevel"] in (0, 1, 2)
                and all(type(state[k]) is int and state[k] >= previous[k] for k in COUNTERS)
                and state["serverSamples"] == sum(state[k] for k in TICKS)
                and abs(state["serverSamples"] - tick) <= 1, "inconsistent_budget_trace")
        require(state["targetNanos"] == 50_000_000 and state["lastWorkNanos"] == (60_000_000 if heavy else 20_000_000),
                "mismatched_budget_input")
        if tick >= 200 and heavy:
            require(state["pressureLevel"] == 2, "missing_sustained_pressure")
        if profile == "recovery" and tick > 2400 and state["pressureLevel"] == 0 and recovered is None:
            recovered = tick
        previous = state
    require(profile != "recovery" or recovered is not None, "missing_recovery")
    require(profile == "control" or budget["criticalTicks"] > 0, "missing_critical_ticks")
    return {"profile": profile, "matchId": data["matchId"], "crystalTick": data["crystalTick"],
            "matchAiPerf": perf, "aiBudget": budget, "firstNormalObservationAfterRelease": recovered,
            "normalPct": 100 * budget["normalTicks"] / budget["serverSamples"],
            "criticalPct": 100 * budget["criticalTicks"] / budget["serverSamples"]}


def audit(folder):
    manifest = json.loads((folder / "manifest.json").read_bytes())
    coordination.check_batch(folder, manifest)
    cases = manifest["cases"]
    profiles = tuple(c.get("profile") for c in cases)
    require(manifest["panel"] == "budget" and (profiles == runner.BUDGET_PROFILES
            or len(profiles) == 1 and profiles[0] in runner.BUDGET_PROFILES), "invalid_budget_panel")
    require(all(c["status"] == "passed" and c["exitCode"] == 0 for c in cases)
            and len({c["matchId"] for c in cases}) == len(cases), "incomplete_or_repeated_match")
    selection = {k: cases[0][k] for k in ("lineup", "seed", "blue", "red", "swap")}
    runner.parse_lineup(selection["lineup"])
    require(type(selection["seed"]) is int and type(selection["swap"]) is bool
            and all(selection[k] in runner.stats.TIERS for k in ("blue", "red")), "invalid_plan")
    arena, builds, rows = None, None, []
    for case in cases:
        plan = runner.Case(**selection, profile=case["profile"])
        require(plan.name == case["name"] and all(case[k] == v for k, v in plan.record().items()),
                "mismatched_condition")
        if manifest.get("mapSha256"):
            run = case["runId"]
            require(re.fullmatch("[0-9a-f]{12}", run) and sum(c["runId"] == run for c in cases) == 1,
                    "invalid_or_reused_map_run")
            arena = dict(manifest, runDir="run-fabric-gametest/map-" + run)
        directory = folder / "runs" / plan.name
        raw, data, _ = runner.read_case(plan, manifest["scenarioId"], manifest["sourceId"], directory, None,
                                        arena=arena, builds=manifest.get("forcedBuilds"))
        summary = (folder / "budget-summaries" / (plan.name + ".json")).read_bytes()
        trace = (directory / "timeline.jsonl").read_bytes()
        require(hashlib.sha256(raw).hexdigest() == case["runtimeSha256"]
                and hashlib.sha256(summary).hexdigest() == case["sha256"] and json.loads(summary) == data
                and hashlib.sha256(trace).hexdigest() == case["timelineSha256"]
                and case["matchId"] == data["matchId"] and data["tempo"] == manifest["tempo"]
                and case["snapshotSha256"] == manifest["snapshot"]["sha256"]
                and data["rulesSha256"] == case["rulesSha256"] == manifest["snapshot"]["rulesSha256"],
                "budget_evidence_mismatch")
        actual = {s["hero"]: s["buildName"] for s in data["seats"]}
        require(all(actual.values()) and (builds is None or builds == actual), "mismatched_actual_builds")
        builds = actual
        rows.append(measure(data, [json.loads(line) for line in trace.splitlines()]))
    return {"formatVersion": 1, "panel": "budget", "syntheticServerWork": True,
            "sourceFingerprint": manifest["sourceFingerprint"], "rulesSha256": manifest["snapshot"]["rulesSha256"],
            "scenarioId": manifest["scenarioId"], "tempo": manifest["tempo"], "mapSha256": manifest.get("mapSha256"),
            "condition": selection, "builds": builds, "matches": rows}


def report(folder, *, save=False):
    try:
        result = json.dumps(audit(folder), ensure_ascii=False, indent=2, allow_nan=False)
        if save:
            (folder / "ai-budget.json").write_text(result + "\n", encoding="utf-8")
        print(result)
        return 0
    except (OSError, ValueError, TypeError, KeyError, IndexError, AttributeError, OverflowError, ParseError) as exc:
        print(f"Invalid budget panel: {exc}", file=sys.stderr)
        return 1


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("folder", type=Path, help="Budget batch directory containing manifest.json")
    raise SystemExit(report(parser.parse_args().folder))
