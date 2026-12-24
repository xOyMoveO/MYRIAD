"""Run the #261 fixed-facing clone fixtures against a verified JAR/snapshot pair."""
import argparse
import json
from pathlib import Path
import sys

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "calibration"))
from calibration_evidence import paired_release, reference
from combo_calibration import SCENARIOS, load, named, run_role
from yingxiao_calibration import YingxiaoReplay, Q, W, EB, RA, RB


def check(condition, description):
    if not condition:
        raise ValueError(description)


def replay(snapshot):
    rules = snapshot["rules"]
    config = load(SCENARIOS / "yingxiao.json")
    defaults = load(SCENARIOS / "_defaults.json")
    role = named(rules["roles"])["yingxiao"]
    result = run_role(rules, defaults, config, role, YingxiaoReplay)
    check(len(result["cases"]) == 8 * len(defaults["delayProfiles"]) * len(defaults["opponents"]),
          "Missing terminal combination, delay or opponent")
    scripts = {item["scenario"]["scenarioId"]: item["results"] for item in result["scripted"]}
    for row in scripts["yingxiao.triple_dagger_return"].values():
        events = row["events"]
        launches = [event["source"] for event in events if event["event"] == "dagger_launch"]
        check(launches == ["body", "regular", "ultimate"], "Expected three ordered dagger origins")
        refunds = [e for e in events if e["event"] == "shadow_refund" and e["skill"] == Q]
        check(len(refunds) == 1, "Q must refund once per volley")
        start = next(e["tick"] for e in events if e["event"] == "released" and e["skill"] == RA)
        returned = next(e["tick"] for e in events if e["event"] == "recast" and e["skill"] == RA)
        end = next(e for e in events if e["event"] == "death_mark_end")
        check(start < returned < end["tick"] == start + 60 and end["storedRaw"] > 0,
              "Returning must not cancel the mark")
    combination = next(row for row in result["combinations"] if EB in row and RB in row)
    fixture = YingxiaoReplay(rules, defaults, config, combination, "solo", "human_default")
    fixture.spawn("regular", 90, 18)
    fixture.spawn("ultimate", 100, 18.01)
    check([v[1] for v in fixture.active()] == ["regular"], "18 block limit")
    fixture.hidden_until = 10
    fixture.tick = 10
    fixture.break_stealth(Q)
    check(fixture.shadows["regular"][1] == 18, "Natural expiry should not replace an existing clone")
    fixture.position = 1
    fixture.release(RB, {})
    check(fixture.position == 18 and fixture.shadows["regular"][1:] == (1, 90), "Swap preserves lifetime")
    fixture.tick = 90
    check([v[1] for v in fixture.active()] == ["ultimate"], "Independent slot expiry")
    return result


def compare_capture(report, result):
    """Compare source order and timing only. A real 3D fight has different HP, aim and contact times."""
    data = load(report)
    script = next(x for x in result["scripted"] if x["scenario"]["scenarioId"] == "yingxiao.triple_dagger_return")
    predicted = [e["source"] for e in script["results"]["human_default"]["events"] if e["event"] == "dagger_launch"]
    views = {}
    for viewer in ("pilot", "observer"):
        starts = {}
        events = data["events"][viewer]
        for e in events:
            if e.get("theme") != 0 or e["variant"] != 2 or e["kind"] != 9:
                continue
            source = {0: "body", 41: "regular", 42: "ultimate", 43: "remnant"}[e["angle"]]
            starts.setdefault(e["instance"], dict(source=source, tick=e["started"],
                                                   firstSegment=[e["from" + axis] for axis in "XYZ"]))
        check([v["source"] for v in starts.values()] == predicted, viewer + " launch source mismatch")
        check(len({tuple(v["firstSegment"]) for v in starts.values()}) == 3, "Overlapping launch origins")
        clocks = [e for e in events if e.get("theme") == 0 and e["kind"] == 2 and e["variant"] == 6
                  and 101 <= e["angle"] < 161]
        check([int(e["angle"]) - 100 for e in clocks] == list(range(60, 0, -5)), "Incomplete mark clock")
        check(len({e["started"] + int(e["angle"]) for e in clocks}) == 1, "Shifted mark expiry")
        views[viewer] = dict(launches=list(starts.values()), markTick=clocks[0]["started"],
                             expiryTick=clocks[-1]["started"] + 5)
    return {"capture": reference(report), "views": views}


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--release", required=True, type=Path)
    parser.add_argument("--output", required=True, type=Path)
    parser.add_argument("--capture", type=Path, help="Optional dual-client triple dagger report.json")
    args = parser.parse_args()
    snapshot, identity = paired_release(args.release)
    report = {"release": identity, "replay": replay(snapshot)}
    if args.capture:
        report["sourceComparison"] = compare_capture(args.capture, report["replay"])
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(json.dumps(report, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print("Yingxiao:", len(report["replay"]["cases"]), "model cases; paired client capture:", bool(args.capture))
