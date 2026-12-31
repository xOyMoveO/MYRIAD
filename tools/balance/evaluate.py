"""Build a portable index from exported rules, optional pressure logs and AI match summaries.

This is a file-only analysis. It does not launch Gradle, the game, or a server.
"""

import argparse
from hashlib import sha256
from html import escape
from importlib import import_module
import json
from pathlib import Path
import sys


HERE = Path(__file__).resolve().parent
for directory in ("calibration", "replay"):
    sys.path.insert(0, str(HERE / directory))

import ai_matches
import economy_audit
import evaluate_roster
import roster_pressure


FORMAT = 1
LABELS = {
    "roster": "连招与成长",
    "economy": "购点与对局收入",
    "combat": "战斗规则核对",
    "pressure": "引擎压力测试",
    "matches": "AI 完整对局",
    "human": "真人对局",
}
STATES = {"available": "有数据", "partial": "部分覆盖", "not_provided": "未提供", "empty": "无有效样本",
          "invalid": "输入异常", "pending": "待人工确认"}


def fingerprint(path):
    return {"file": path.name, "sha256": sha256(path.read_bytes()).hexdigest(), "bytes": path.stat().st_size}


def revision():
    # Recompute from the actual files, including edits made after the recorded Git commit.
    paths = [Path(__file__), HERE / "calibration" / "roster_view.py", HERE / "replay" / "ai_matches.py",
             HERE / "replay" / "roster_pressure.py"]
    paths.extend(HERE / "replay" / file for file in
                 ("economy_audit.py", "replay-cherry-114.py", "replay-economy.py", "replay-mode-economy.py",
                  "replay-combat.py"))
    if (HERE / "replay" / "human_reference.py").is_file():
        paths.append(HERE / "replay" / "human_reference.py")
    return {**{path.name: fingerprint(path)["sha256"] for path in paths},
            "scenariosAndModels": evaluate_roster.scenario_digest()}


def links(root, folder, titles):
    results = []
    for name, label in titles.items():
        path = root / folder / name
        results.append({"path": path.relative_to(root).as_posix(), "label": label, **fingerprint(path)})
    return results


def economy_section(args):
    report = economy_audit.report(args.snapshot, args.out / "economy", args.baseline, arena_3v3=args.arena_3v3)
    modes = report["candidate"]["profiles"]
    profiles = {mode: len(group["cases"]) for mode, group in modes.items()}
    tempo = {mode: group["profile"] for mode, group in modes.items()}
    arena = modes["3v3"].get("arena")
    notes = ["按预设兵线、营地与队伍事件推演，未测量真人清野和回城路径。"]
    if arena is not None:
        origin = "未指定节奏，采用默认值" if arena["defaultTempo"] else "地图声明"
        notes = [
            f'3v3 按{origin} {tempo["3v3"]}，兵线经验 {arena["xpPercent"]["lane"]}%，'
            f'野区经验 {arena["xpPercent"]["camp"]}%。原快照地图为 {arena["snapshotMapProfile"]}。',
            "仅 3v3 收入轨迹采用这份配置。营地路程按坐标估算，清兵、破塔和补给时点沿用脚本。"
            "5v5 收入、标准连招、压力试验和整局记录保持各自条件。",
        ]
    return {"state": "available", "coverage": profiles, "scenarioSha256": report["scenarioSha256"],
            "tempo": tempo, "arena3v3": arena,
            "summary": f'3v3 与 5v5 共 {sum(profiles.values())} 条收入轨迹，比较逐档报价、专精及购买时点。',
            "notes": notes,
            "links": links(args.out, "economy", {"economics.md": "经济报告", "economics.json": "逐席账本"})}


def combat_section(args):
    if not args.combat_logs:
        return {"state": "not_provided", "summary": "未提供技能急速、伤害与支援、控制与补给三组专项日志和 XML。",
                "links": []}
    module = import_module("replay-combat")
    report = module.report(args.baseline or args.snapshot, args.snapshot, args.combat_logs, args.out / "combat")
    runs = report["engineRuns"]
    count = len(report["cases"])
    passed = sum(run["passed"] for run in runs)
    notes = [] if args.baseline else ["未提供基线，报告两列均为同一快照。"]
    ok = passed == len(runs) and report["matched"] == count and not report["extraEngineCases"]
    evidence = []
    for run in runs:
        evidence.append({"filter": run["filter"], "passed": run["passed"],
                         "inputs": [fingerprint(Path(run[k])) for k in ("log", "xml")]})
    return {"state": "available" if ok else "partial", "runs": evidence, "matched": report["matched"],
            "expected": count, "summary": f'专项通过 {passed} / {len(runs)} 项，离线与引擎一致 '
            f'{report["matched"]} / {count} 组。', "notes": notes,
            "links": links(args.out, "combat", {"combat-report.md": "规则报告", "combat-report.json": "逐项核对"})}


def human_section(args, digest):
    if not args.human:
        return {"state": "pending", "summary": "未提供匿名的六人纯真人水晶结算。"
                "AI 局战果包含阵容和策略影响，不能单独归因于英雄强度。", "links": []}
    from human_reference import report
    data = report(args.human, args.ai or [], args.out / "human", rules_sha256=digest)
    return {**{key: data[key] for key in ("summary", "acceptedHuman", "acceptedAi", "matchedPairs")},
            "state": data["state"] if data["acceptedHuman"] else "empty",
            "input": fingerprint(args.human), "notes": ["同条件汇总只供参考，真人体验须单独验收。"],
            "links": links(args.out, "human", {"human-reference.md": "真人参考", "human-reference.json": "逐组统计"})}


def pressure_section(args):
    if not args.pressure:
        return {"state": "not_provided", "summary": "未提供逐刻压力记录，无法判断引擎中的受击、吸盾和控制。",
                "datasets": None, "links": []}
    report = roster_pressure.report(
        args.pressure, args.out / "pressure", snapshot=args.snapshot, baseline=args.pressure_baseline,
        baseline_snapshot=args.baseline if args.pressure_baseline else None,
        distant=args.pressure_range, baseline_distant=args.pressure_baseline_range,
        strafe=args.pressure_strafe, late=args.pressure_late, basic=args.pressure_basic, burst=args.pressure_burst)
    inputs = {}
    notes = []
    for key, entry in report["datasets"].items():
        protocol = entry["protocol"]
        inputs[key] = {k: entry[k] for k in ("file", "sha256", "acceptedRows", "complete", "snapshot", "rulesVerified")}
        inputs[key].update(expectedRows=protocol["count"], sourceId=protocol.get("sourceId"), profile=protocol["profile"],
                           invalidCount=len(entry["invalid"]), missingCount=len(entry["missing"]))
        if not entry["snapshot"]:
            notes.append(f"{key} 未配规则快照。")
        if not protocol.get("sourceId"):
            notes.append(f"{key} 缺少运行版本标识。")
    current = inputs["candidate"]
    if current["profile"] == "smoke":
        notes.append("烟测只覆盖选定样本。")
    if not args.pressure_range:
        notes.append("未提供远距样本。")
    if not args.pressure_baseline:
        notes.append("未提供基线压力记录。")
    if not report["complete"]:
        notes.append("存在缺测、校验未通过或缺少结束标记的记录，详见原始汇总。")
    pairs = report["pairs"]
    summary = (f'{current["profile"]} 收录 {current["acceptedRows"]} / {current["expectedRows"]} 组。'
               f'远近距离配对 {pairs.get("range", 0)} 组，近距版本配对 {pairs.get("revision", 0)} 组，'
               f'远距版本配对 {pairs.get("revision_range", 0)} 组。')
    for key, label in (("strafe", "横移"), ("late", "延迟"), ("basic", "仅普攻"), ("burst", "集中受击")):
        if key in inputs:
            summary += f' {label}配对 {pairs.get(key, 0)} 组。'
    state = "empty" if not current["acceptedRows"] else "partial" if notes else "available"
    if any(not dataset["rulesVerified"] for dataset in inputs.values()):
        notes.append("部分样本未核对运行规则摘要。开场面板、分支和报价只能验证相容性，不能确认完整版本。")
    else:
        notes.append("各组运行规则摘要均与对应快照一致。")
    return {"state": state, "summary": summary, "notes": notes,
            "datasets": inputs, "pairs": pairs,
            "links": links(args.out, "pressure",
                           {"report.md": "引擎报告", "summary.json": "校验明细", "groups.csv": "分组",
                            "trials.csv": "每次试验", "actions.csv": "技能覆盖", "pairs.csv": "配对差值",
                            "conditions.csv": "对照原始值"})}


def match_section(args, digest, prior_digest):
    if not args.ai:
        return {"state": "not_provided", "summary": "未提供完整对局摘要，无法评估难度、阵容和局内行为。",
                "datasets": None, "links": []}
    # A frozen AI can be tested with the same hero values as the candidate, even
    # when the rest of the report compares two different rule revisions.
    override = None
    if args.ai_baseline_snapshot:
        _, override = evaluate_roster.snapshot(args.ai_baseline_snapshot)
        prior_digest = override["rulesSha256"]
    report = ai_matches.build(args.ai, args.ai_baseline, assume_default_assist=args.assume_default_assist,
                              legacy_fixture=args.legacy_fixture, rules_sha256=digest,
                              baseline_rules_sha256=prior_digest)
    ai_matches.write(report, args.out / "ai")
    inputs = {}
    notes = []
    for label, title in (("candidate", "本次"), ("baseline", "基线")):
        group = report[label]
        if group is None:
            continue
        coverage = group["coverage"]
        inputs[label] = {**coverage, "matches": [
            {key: row.get(key) for key in ("file", "matchId", "sha256", *ai_matches.CONDITIONS, *ai_matches.SOURCES)}
            for row in group["matches"]]}
        if coverage["excluded"]:
            notes.append(f'{title}排除 {len(coverage["excluded"])} 份输入，详见摘要中的原因。')
        if coverage["missingConditions"] or coverage["missingVersion"]:
            notes.append(f'{title}有 {coverage["missingConditions"]} 局缺少配对条件，'
                         f'{coverage["missingVersion"]} 局缺少运行版本。')
        if coverage["assumedAssist"] or coverage["declaredFixtures"]:
            notes.append(f'{title}旧样本中 {coverage["assumedAssist"]} 局采用显式默认辅助假设，'
                         f'{coverage["declaredFixtures"]} 局由运行日志与指定场地补全。')
    current = inputs["candidate"]
    paired = (report["comparison"] or {}).get("conditions", 0)
    if not paired:
        notes.append("缺少可比较的同条件版本对照。")
    summary = (f'本次采纳 {current["accepted"]} / {current["inputs"]} 局，覆盖 '
               f'{len(current["heroes"])} 名角色、{len(current["difficulties"])} 个难度。'
               f'同条件版本对照 {paired} 组。')
    state = "empty" if not current["accepted"] else "partial" if notes else "available"
    for key, group in inputs.items():
        expected = digest if key == "candidate" else prior_digest
        group["rulesVerified"] = bool(group["accepted"] and expected
                                       and all(v.get("rulesSha256") == expected for v in group["versions"]))
    if any(not group["rulesVerified"] for group in inputs.values()):
        notes.append("部分对局缺少可核对的规则摘要，仅按已有材料检查相容性。")
    else:
        notes.append("已核对收录对局与对应快照的规则摘要。")
    if override:
        relation = "与本次相同" if prior_digest == digest else "与本次不同"
        notes.append(f'AI 基线单独按 {override["file"]} 校验，规则摘要{relation}。其他项目沿用数值基线。')
    return {"state": state, "summary": summary, "notes": notes,
            "datasets": inputs, "pairedConditions": paired, "baselineSnapshotOverride": override,
            "links": links(args.out, "ai", {"ai-matches.md": "对局报告", "ai-matches.json": "统计与排除项"})}


def optional_section(build, *args):
    try:
        return build(*args)
    except (ValueError, TypeError, IndexError, KeyError, AttributeError, OSError) as exc:
        # An invalid optional input must not make the other sources disappear. Distinguish
        # malformed files from absent data and from statistical balance recommendations.
        reason = type(exc).__name__ if isinstance(exc, OSError) else str(exc)
        return {"state": "invalid", "summary": f"该组输入未通过核对。{reason}", "links": []}


def evaluate(args):
    roster = evaluate_roster.evaluate(args.snapshot, args.baseline, args.distance)
    evaluate_roster.write_reports(roster, args.out / "roster")
    roles = roster["roles"]
    rules_digest = roster["snapshot"]["rulesSha256"]
    prior_digest = (roster["baseline"] or {}).get("rulesSha256")
    n = sum(len(role["cases"]) for role in roles.values())
    branches = sum(len({case["branch"] for case in r["cases"]}) for r in roles.values())
    unmodeled = roster["snapshot"].get("unmodeledRoles", [])
    count = {"roles": len(roles), "unmodeledRoles": unmodeled, "branches": branches, "cases": n,
             "rolesWithGaps": sum(bool(r["gaps"]) for r in roles.values()),
             "conditionCases": len(roster["conditionProbes"]["scripts"]),
             "multiTargetGroups": len(roster["conditionProbes"]["multiTarget"])}
    sections = {
        "roster": {
            "state": "partial" if unmodeled else "available", "coverage": count,
            "summary": f"{len(roles)} 名角色，{branches} 套终局分支，{n} 条离线轨迹，含六类子原型跨定位六维对照。"
                       f"其中 {count['rolesWithGaps']} 名角色仍有未覆盖的效果或条件。"
                       + (roster["warnings"][0] if unmodeled else ""),
            "notes": [f'另列 {count["conditionCases"]} 条特定条件轨迹和 {count["multiTargetGroups"]} 组多目标对照。'
                      "预算用于比较相同资源下的选择，实战购买时点另核。"
                      "连招表使用固定优先级，受目标生命、站位与模型覆盖限制。"],
            "links": links(args.out, "roster", {"roster.html": "打开交互对照", "roster.md": "阅读摘要",
                                                "roster.csv": "逐案表格", "roster.json": "完整轨迹"})},
        "economy": optional_section(economy_section, args),
        "combat": optional_section(combat_section, args),
        "pressure": optional_section(pressure_section, args),
        "matches": optional_section(match_section, args, rules_digest, prior_digest),
        "human": optional_section(human_section, args, rules_digest),
    }
    return {"formatVersion": FORMAT, "tools": revision(), "snapshot": roster["snapshot"],
            "baseline": roster["baseline"], "settings": {"distance": args.distance,
                "externalArena3v3": args.arena_3v3 is not None,
                "assumeDefaultAssist": args.assume_default_assist, "legacyFixture": args.legacy_fixture},
            "sections": sections}


def render(manifest):
    cards = []
    for key, data in manifest["sections"].items():
        state = data["state"]
        notes = "".join(f"<p>{escape(text)}</p>" for text in data.get("notes", ()))
        anchors = "".join(f'<a href="{escape(link["path"])}">{escape(link["label"])}</a>'
                          for link in data["links"])
        cards.append(f'<section><header><h2>{LABELS[key]}</h2><span class="{state}">{STATES[state]}</span></header>'
                     f'<p class="lead">{escape(data["summary"])}</p>{notes}<nav>{anchors}</nav></section>')
    ids = []
    identities = [("本次", manifest["snapshot"]), ("数值基线", manifest["baseline"])]
    if override := manifest["sections"].get("matches", {}).get("baselineSnapshotOverride"):
        identities.append(("AI 对局基线", override))
    for label, info in identities:
        if not info:
            ids.append(f"<p>{label}快照未提供，本页不作前后数值比较。</p>")
            continue
        dirty = " · 含未提交更改" if info["sourceDirty"] else ""
        ids.append(f'<p>{label} · {escape(info["file"])}{dirty}<br>源码 <code>{escape(info["sourceSha"])}</code>'
                   f'<br>规则 <code>{escape(info["rulesSha256"])}</code></p>')
    return """<!doctype html>
<html lang="zh-CN"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>樱隙前线 · 平衡评估</title><link rel="icon" href="data:,">
<style>
*{box-sizing:border-box}body{margin:0;color:#173034;background:#f1f5f2;font:16px/1.65 system-ui,sans-serif}
main{max-width:1060px;margin:auto;padding:clamp(18px,4vw,46px)}
h1,h2,p{margin:0}h1{font-size:clamp(28px,5vw,48px);letter-spacing:-.04em}h2{font-size:21px}
small{font-weight:700;letter-spacing:.14em;color:#13675b}p{color:#536867;font-size:14px;margin-top:.5em}
article{margin:32px 0;display:grid;grid-template-columns:repeat(auto-fit,minmax(min(350px,100%),1fr));gap:16px}
section{display:flex;flex-direction:column;padding:24px;background:white;border:1px solid #d6e1dc;border-radius:10px}
header,nav{display:flex;align-items:center;gap:12px;flex-wrap:wrap}header{justify-content:space-between}
span{font-size:13px;padding:2px 9px;border-radius:5px;color:#556965;background:#edf0ee}
.available{color:#0d5f51;background:#dff1e8}.partial,.invalid,.empty{color:#81480e;background:#fbedd9}
.lead{color:#173034;font-size:16px;margin:16px 0 4px}nav{margin-top:auto;padding-top:20px}
a{font-weight:600;color:#09695c;text-decoration:underline;text-underline-offset:4px;font-size:14px}
a:hover,a:focus-visible{color:#884b18}footer{border-top:1px solid #cfded9;padding:20px 0}
code{overflow-wrap:anywhere}footer p{margin-bottom:14px}footer h2{font-size:17px}
</style></head><body><main><small>MYRIAD · 3V3</small><h1>樱隙前线平衡评估</h1>
<p>分开查看规则推演、引擎样本和完整对局。所有平衡提醒只供复核。</p><article>""" + "".join(cards) + """
</article><footer><h2>输入版本</h2>""" + "".join(ids) + """
<a href="manifest.json">版本、输入与报告校验清单</a></footer></main></body></html>
"""


def parse_args(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--snapshot", type=Path, required=True, help="Current balance-snapshot.json")
    parser.add_argument("--baseline", type=Path, help="Optional reference balance-snapshot.json")
    parser.add_argument("--out", type=Path, default=Path("build/balance/evaluation"))
    parser.add_argument("--distance", type=float, help="Uniform L3 start distance (blocks)")
    parser.add_argument("--arena-3v3", type=Path, metavar="DIR",
                        help="Cherry myriad_arenas/3v3 config directory for both L2 income runs only")
    parser.add_argument("--combat-logs", type=Path, help="Directory with three combat GameTest logs and XML reports")
    parser.add_argument("--human", type=Path, help="Optional anonymized six-human 3v3 results")
    parser.add_argument("--pressure", type=Path, help="Current near-distance JSONL")
    parser.add_argument("--pressure-range", type=Path, help="Current long-distance JSONL")
    parser.add_argument("--pressure-baseline", type=Path, help="Reference near-distance JSONL")
    parser.add_argument("--pressure-baseline-range", type=Path, help="Reference long-distance JSONL")
    parser.add_argument("--pressure-strafe", type=Path, help="Lateral movement sample, requires --pressure-range")
    parser.add_argument("--pressure-late", type=Path, help="Delayed response sample, requires --pressure-strafe")
    parser.add_argument("--pressure-basic", type=Path, help="Basic-attacks-only sample")
    parser.add_argument("--pressure-burst", type=Path, help="Concentrated incoming pressure sample")
    parser.add_argument("--ai", nargs="+", help="Current AI summaries or file patterns")
    parser.add_argument("--ai-baseline", nargs="+", help="Reference AI summaries or file patterns")
    parser.add_argument("--ai-baseline-snapshot", type=Path,
                        help="Verify reference AI summaries against this snapshot instead of --baseline")
    parser.add_argument("--assume-default-assist", action="store_true",
                        help="Explicitly assume default assists only where all six legacy values are absent")
    parser.add_argument("--legacy-fixture", nargs=2, metavar=("ARENA", "SCENARIO"),
                        help="Use neighboring GameTest logs to identify legacy AI matches")
    args = parser.parse_args(argv)
    if args.distance is not None and not 0 <= args.distance < float("inf"):
        parser.error("--distance must be finite and nonnegative")
    if any(value for k, value in vars(args).items() if k.startswith("pressure_")) and not args.pressure:
        parser.error("pressure comparisons need --pressure")
    if args.pressure_late and not args.pressure_strafe:
        parser.error("--pressure-late needs --pressure-strafe")
    if args.pressure_strafe and not args.pressure_range:
        parser.error("--pressure-strafe needs --pressure-range")
    if args.pressure_baseline_range and not (args.pressure_baseline and args.pressure_range):
        parser.error("--pressure-baseline-range needs both --pressure-baseline and --pressure-range")
    if (args.ai_baseline or args.assume_default_assist or args.legacy_fixture) and not args.ai:
        parser.error("AI comparisons and legacy settings need --ai")
    if args.ai_baseline_snapshot and not args.ai_baseline:
        parser.error("--ai-baseline-snapshot needs --ai-baseline")
    try:
        economy_audit.check_output(args.arena_3v3, args.out)
    except ValueError as error:
        parser.error(str(error))
    return args


def main(argv=None):
    args = parse_args(argv)
    manifest = evaluate(args)
    (args.out / "index.html").write_text(render(manifest), encoding="utf-8")
    (args.out / "manifest.json").write_text(json.dumps(manifest, ensure_ascii=False, indent=2, allow_nan=False)
                                             + "\n", encoding="utf-8")
    for key, section in manifest["sections"].items():
        print(f'{LABELS[key]} · {STATES[section["state"]]} · {section["summary"]}')
    print(args.out / "index.html")
    return int(any(section["state"] == "invalid" for section in manifest["sections"].values()))


if __name__ == "__main__":
    sys.exit(main())
