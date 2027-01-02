"""Unified version provenance, evidence archival, staleness diffing, and targeted rerun."""
import argparse
import hashlib
import json
from pathlib import Path
import re
import subprocess
import sys
import time
from uuid import uuid4

from hero_index import ROOT, check_sources, roster, runtime_prefixes, test_heroes

SCHEMA = "myriad.evidence.v1"
KINDS = ("automated", "offline", "live", "skipped", "manual")
KIND_LABELS = {
    "automated": "自动化验证",
    "offline": "离线材料",
    "live": "实机证据",
    "skipped": "已跳过",
    "manual": "人工确认",
}
AUDIO_SOURCES = ("recorded", "reconstructed", "events_only", "silent", "n/a")
RESULTS = ("passed", "failed", "skipped", "pending_manual")

SHARED_RUNTIME_PREFIXES = (
    "src/main/java/com/myriad/character/ability/",
    "src/main/java/com/myriad/combat/",
    "src/main/java/com/myriad/network/",
    "src/main/java/com/myriad/player/",
    "src/main/java/com/myriad/game/lane/VisionSystem.java",
    "src/main/java/com/myriad/game/lane/OverheadSamples.java",
    "src/main/java/com/myriad/client/particle/",
    "src/gametest/java/com/myriad/game/GameTestArena.java",
    "src/gametest/java/com/myriad/game/combat/BehaviorAssertions.java",
)

HERO_FIRSTPERSON_HINTS = {
    "lingyuan": ("lingyuan", "LingyuanHand"),
    "chixiao": ("chixiao", "WarBlade", "WarSpirit"),
    "hanze": ("hanze", "StaffHand"),
    "tianxing": ("tianxing", "ThunderSword", "ThunderSkill"),
    "rivet": ("rivet", "Rivet"),
    "sulan": ("sulan", "Sulan", "WindBlade"),
    "shuo": ("shuo", "Shuo"),
    "fenjue": ("fenjue", "Flame"),
    "cendu": ("cendu", "Cendu"),
}


def _git(args, root=ROOT):
    proc = subprocess.run(["git", *args], cwd=root, capture_output=True, text=True)
    if proc.returncode != 0:
        raise RuntimeError(f"git {' '.join(args)} failed: {proc.stderr.strip()}")
    return proc.stdout.rstrip("\r\n")


def _mod_version(root=ROOT):
    props = root / "gradle.properties"
    if not props.is_file():
        return "unknown"
    text = props.read_text(encoding="utf-8")
    m = re.search(r"^\s*mod_version\s*=\s*(.+?)\s*$", text, re.M)
    return m[1] if m else "unknown"


def _jar_fingerprint(root=ROOT):
    libs = root / "build/libs"
    if not libs.is_dir():
        return None
    jars = sorted(
        (p for p in libs.glob("*.jar") if not p.name.endswith(("-sources.jar", "-dev.jar"))),
        key=lambda p: p.stat().st_mtime,
        reverse=True,
    )
    if not jars:
        return None
    h = hashlib.sha256()
    with jars[0].open("rb") as fh:
        for chunk in iter(lambda: fh.read(65536), b""):
            h.update(chunk)
    return f"{jars[0].name}:{h.hexdigest()[:8]}"


def _parse_porcelain(porcelain):
    files = []
    for line in porcelain.splitlines():
        if len(line) < 4:
            continue
        entry = line[3:].strip()
        if " -> " in entry:
            entry = entry.split(" -> ", 1)[1]
        if entry.startswith('"') and entry.endswith('"'):
            entry = entry[1:-1]
        files.append(entry)
    return files


def collect_provenance(root=ROOT):
    commit = _git(["rev-parse", "HEAD"], root)
    short = commit[:8]
    dirty_files = _parse_porcelain(_git(["status", "--porcelain"], root))
    dirty = bool(dirty_files)
    version = _mod_version(root)
    if dirty:
        sig = hashlib.sha256("\n".join(sorted(dirty_files)).encode("utf-8")).hexdigest()[:6]
        build_id = f"{version}+{short}.dirty-{sig}"
    else:
        build_id = f"{version}+{short}"
    jar = _jar_fingerprint(root)
    if jar:
        build_id = f"{build_id}@{jar.split(':', 1)[1]}"
    return {
        "commit": commit,
        "short_commit": short,
        "dirty": dirty,
        "dirty_files": dirty_files,
        "build_id": build_id,
        "recorded_at": time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime()),
    }


def new_run_id():
    return time.strftime("%Y%m%d-%H%M%S") + "-" + uuid4().hex[:8]


def infer_heroes_for_test(test_name):
    return test_heroes(test_name)


def completed_rounds(records, repeat):
    return ({r.get("extra", {}).get("iteration", 1) for r in records} == set(range(1, repeat + 1))
            and all(r.get("result") == "passed" for r in records))


def latest_batches(records):
    """Manifest order selects the newest independent run. A run can span input files."""
    batches = {}
    latest = {}
    for rec in records:
        key = (rec.get("kind"), rec.get("test_id") or rec.get("scene"))
        if key[0] != "automated":
            latest[key] = [rec]
            continue
        run = rec.get("run_id")
        group = batches.setdefault((key, run), [])
        group.append(rec)
        latest[key] = group
    for group in latest.values():
        rec = group[-1]
        if rec["kind"] != "automated":
            yield rec
            continue
        repeat = max(max(r.get("extra", {}).get("repeat", 1), r.get("extra", {}).get("iteration", 1))
                     for r in group)
        rounds = [r for r in group if r.get("result") != "missing"]
        result = next((status for status in ("failed", "pending_manual", "skipped")
                       if any(r["result"] == status for r in rounds)), None)
        if not result:
            complete = (completed_rounds(rounds, repeat) and rec.get("run_id")
                        and all(r.get("provenance") == rec.get("provenance") for r in rounds))
            result = "passed" if complete else "missing"
        yield dict(rec, result=result, rounds=rounds, repeat=repeat)


def make_record(*, kind, run_id, provenance, hero, build, scene, views, test_id,
                audio_source, result, artifacts=(), reason="", extra=None):
    if kind not in KINDS:
        raise ValueError(f"Unknown evidence kind: {kind}")
    if audio_source not in AUDIO_SOURCES:
        raise ValueError(f"Unknown audio source: {audio_source}")
    if result not in RESULTS:
        raise ValueError(f"Unknown result: {result}")
    rec = {
        "schema": SCHEMA,
        "kind": kind,
        "run_id": run_id,
        "provenance": provenance,
        "hero": hero,
        "build": build,
        "scene": scene,
        "views": list(views),
        "test_id": test_id,
        "audio_source": audio_source,
        "result": result,
        "reason": reason,
        "artifacts": list(artifacts),
    }
    if extra:
        rec["extra"] = extra
    return rec


def load_records(paths):
    records = []
    for raw in paths:
        path = Path(raw)
        data = json.loads(path.read_text(encoding="utf-8"))
        if isinstance(data, dict) and data.get("schema") == SCHEMA and "records" in data:
            for rec in data["records"]:
                if rec.get("kind") == "automated" and "repeat" in data:
                    rec.setdefault("extra", {}).setdefault("repeat", data["repeat"])
                records.append(rec)
            seen = {r.get("test_id") for r in data["records"] if r.get("kind") == "automated"}
            for tid in data.get("planned_tests", []):
                if tid not in seen:
                    records.append(dict(kind="automated", run_id=data["run_id"], test_id=tid,
                                        provenance=data["provenance"], result="missing",
                                        extra={"repeat": data["repeat"]}))
        elif isinstance(data, dict) and data.get("schema") == SCHEMA:
            records.append(data)
        elif isinstance(data, dict) and isinstance(data.get("evidence"), dict):
            records.append(data["evidence"])
        elif isinstance(data, list):
            for item in data:
                if isinstance(item, dict) and item.get("schema") == SCHEMA:
                    records.append(item)
        else:
            raise ValueError(f"Unrecognized evidence format in {path}")
    return records


def changed_files_between(base_commit, target_rev="HEAD", include_worktree=True, root=ROOT):
    files = set()
    target_commit = _git(["rev-parse", target_rev], root)
    if base_commit and base_commit != target_commit:
        out = _git(["diff", "--name-only", "--no-renames", f"{base_commit}..{target_commit}"], root)
        files.update(line.strip() for line in out.splitlines() if line.strip())
    if include_worktree and target_rev == "HEAD":
        files.update(_parse_porcelain(_git(["status", "--porcelain"], root)))
    return sorted(files), target_commit


def _matches_record(record, changed_files):
    test_id = (record.get("test_id") or "").removeprefix("myriad:")
    kind = record.get("kind")
    known = roster()
    heroes = {h.strip() for h in (record.get("hero") or "").split(",") if h.strip() in known}
    if test_id.startswith("P") and test_id.count(".") == 3:
        return [path for path in changed_files if path.startswith((
            "src/", "maps/", "tools/realmfall/", "docs/design/realmfall/production/acceptance.tsv",
            "docs/design/realmfall/realms/", "docs/design/realmfall/decisions/"))]
    sources = ()
    prefixes = SHARED_RUNTIME_PREFIXES
    if kind == "automated":
        prefixes += runtime_prefixes(test_id)
        heroes.update(test_heroes(test_id))
        sources = set(check_sources(test_id))
        sources.update(record.get("extra", {}).get("check_sources", ()))
    groups = {f"src/main/resources/data/myriad/role_rework/{known[h][0]}.json" for h in heroes}

    hits = []
    for path in changed_files:
        norm = path.replace("\\", "/")
        if norm.startswith(prefixes):
            hits.append(norm)
            continue
        if norm in sources or norm in groups or any(
                f"character/skills/{h}/" in norm
                or ("assets/myriad/" in norm and h in norm.lower())
                or ("client/firstperson/" in norm and any(t in norm for t in HERO_FIRSTPERSON_HINTS.get(h, (h,))))
                for h in heroes):
            hits.append(norm)
            continue
        if test_id and norm == f"src/gametest/resources/data/myriad/test_instance/{test_id}.json":
            hits.append(norm)
            continue
        if kind == "live" and (norm.startswith("tools/mcpfabric/") or norm.startswith("src/main/java/com/myriad/client/")):
            hits.append(norm)
            continue
        if kind == "offline" and (norm.startswith("tools/firstperson/") or norm.startswith("tools/vfx/") or norm.startswith("tools/balance/")):
            hits.append(norm)
            continue
    return sorted(dict.fromkeys(hits))


MATCH_RUNS = {
    "scene:match-clock": ["capture-match"],
    "scene:match-clock-party": ["capture-match", "--party"],
    "scene:match-clock-ending": ["capture-match", "--ending-only"],
    "scene:match-clock-ending-party": ["capture-match", "--ending-only", "--party"],
}


def rerun_command(record):
    kind = record.get("kind")
    test_id = record.get("test_id") or ""
    if kind == "automated" and test_id.startswith("myriad:"):
        return f"python tools/fabric/run-ci-gametests.py --offline {test_id.removeprefix('myriad:')}"
    if kind == "live" and test_id in MATCH_RUNS:
        return "python tools/mcpfabric/dev-session.py " + " ".join(MATCH_RUNS[test_id])
    if kind == "live" and test_id.startswith("scene:"):
        parts = test_id.split(":")
        if len(parts) == 3:
            return f"python tools/mcpfabric/dev-session.py capture-scene {parts[1]} --case {parts[2]}"
        if len(parts) == 2:
            return f"python tools/mcpfabric/dev-session.py capture-scene {parts[1]}"
    return ""


def compare_evidence(records, *, target_rev="HEAD", expected=None, include_worktree=True,
                     changed_override=None, root=ROOT):
    target_commit = _git(["rev-parse", target_rev], root)
    by_key = {(r["kind"], r.get("test_id") or r.get("scene")): r for r in latest_batches(records)}

    sections = {k: [] for k in KINDS}
    rerun_tests = []
    rerun_scenes = []

    diff_cache = {}
    for key, rec in by_key.items():
        kind = rec.get("kind", "automated")
        prov = rec.get("provenance", {})
        ev_commit = prov.get("commit", "")
        ev_dirty = bool(prov.get("dirty"))
        result = rec.get("result", "failed")

        if changed_override is not None:
            changed = list(changed_override)
        else:
            if ev_commit not in diff_cache:
                diff_cache[ev_commit] = changed_files_between(
                    ev_commit, target_rev=target_rev, include_worktree=include_worktree, root=root
                )[0]
            changed = diff_cache[ev_commit]

        affected = _matches_record(rec, changed)
        if kind == "skipped" or result == "skipped":
            status = "skipped"
            advice = rec.get("reason") or "按要求跳过，不计通过"
        elif kind == "manual" or result == "pending_manual":
            status = "pending_manual"
            if affected or ev_dirty:
                advice = "源码或采样已更新，请先刷新实机材料再人工确认"
            else:
                advice = rec.get("reason") or "待人工确认"
        elif result == "missing":
            status = "missing"
            advice = rerun_command(rec) or "缺少轮次或批次标识，请补测"
        elif result != "passed":
            status = "failed"
            advice = rerun_command(rec) or "检查失败原因并复测"
        elif affected:
            status = "stale"
            advice = rerun_command(rec) or "受源码变更影响，建议复测"
        elif kind == "automated" and key[1].startswith("myriad:") and not check_sources(key[1].removeprefix("myriad:")):
            status = "unmapped"
            advice = "待核对测试注册和检查来源"
        elif ev_dirty:
            status = "dirty_evidence"
            advice = rerun_command(rec) or "原证据采自未提交工作区，建议在干净提交复核"
        else:
            status = "current"
            advice = ""

        item = {
            "test_id": rec.get("test_id"),
            "hero": rec.get("hero"),
            "build": rec.get("build"),
            "scene": rec.get("scene"),
            "views": rec.get("views", []),
            "audio_source": rec.get("audio_source"),
            "result": result,
            "evidence_commit": ev_commit[:8] if ev_commit else "",
            "artifacts": rec.get("artifacts", []),
            "observation": rec.get("extra", {}).get("observation", {}),
            "evidence_dirty": ev_dirty,
            "build_id": prov.get("build_id", ""),
            "status": status,
            "affected_files": affected,
            "advice": advice,
            "run_id": rec.get("run_id", ""),
        }
        if kind == "automated":
            item["rounds"] = rec["rounds"]
            item["repeat"] = rec["repeat"]
            item["repeat_known"] = all("repeat" in r.get("extra", {}) for r in rec["rounds"])
        sections[kind].append(item)
        if status in ("stale", "failed", "dirty_evidence", "missing"):
            if kind == "automated" and (rec.get("test_id") or "").startswith("myriad:"):
                rerun_tests.append(rec["test_id"].removeprefix("myriad:"))
            elif kind == "live" and (rec.get("test_id") or "").startswith("scene:"):
                rerun_scenes.append(rec["test_id"])

    if expected:
        for spec in expected:
            kind = spec.get("kind", "automated")
            tid = spec.get("test_id") or spec.get("scene")
            if (kind, tid) in by_key:
                continue
            cmd = rerun_command({"kind": kind, "test_id": tid})
            sections[kind].append({
                "test_id": tid,
                "hero": spec.get("hero", ""),
                "build": spec.get("build", ""),
                "scene": spec.get("scene", tid),
                "views": spec.get("views", []),
                "audio_source": spec.get("audio_source", "n/a"),
                "result": "missing",
                "evidence_commit": "",
                "evidence_dirty": False,
                "build_id": "",
                "status": "missing",
                "affected_files": [],
                "advice": cmd or "缺少证据，请补充采集或运行",
                "run_id": "",
            })
            if kind == "automated" and tid.startswith("myriad:"):
                rerun_tests.append(tid.removeprefix("myriad:"))
            elif kind == "live" and tid.startswith("scene:"):
                rerun_scenes.append(tid)

    return {
        "schema": SCHEMA,
        "target_commit": target_commit[:8],
        "target_full_commit": target_commit,
        "sections": sections,
        "rerun": {
            "gametests": list(dict.fromkeys(rerun_tests)),
            "scenes": list(dict.fromkeys(rerun_scenes)),
        },
    }


def render_markdown(diff_report):
    lines = [f"### 版本与验收证据比对（目标提交 `{diff_report['target_commit']}`）", ""]
    for kind in KINDS:
        items = diff_report["sections"].get(kind, [])
        lines.append(f"#### {KIND_LABELS[kind]}（{len(items)}）")
        if not items:
            lines.append("- 无记录")
            lines.append("")
            continue
        lines.append("| 测试/场景 ID | 角色 / 构筑 | 视角 | 音轨来源 | 证据版本 | 结果 | 状态 | 受影响文件 / 建议 |")
        lines.append("| --- | --- | --- | --- | --- | --- | --- | --- |")
        for item in items:
            ver = item["evidence_commit"] or "-"
            if item["evidence_dirty"]:
                ver += " (dirty)"
            role_build = f"{item['hero'] or '-'} / {item['build'] or '-'}"
            views = ",".join(item["views"]) or "-"
            detail = []
            if "rounds" in item:
                outcome = ", ".join(f"{r.get('extra', {}).get('iteration', i)}={r['result']}"
                                    for i, r in enumerate(item["rounds"], 1))
                planned = item["repeat"] if item["repeat_known"] else "旧清单未记录计划轮数"
                detail.append(f"批次 {item['run_id']}（计划 {planned}）{outcome}")
            if item["affected_files"]:
                sample = ", ".join(item["affected_files"][:3])
                if len(item["affected_files"]) > 3:
                    sample += f" 等 {len(item['affected_files'])} 项"
                detail.append(f"变动: `{sample}`")
            if item["advice"]:
                detail.append(item["advice"])
            lines.append(
                f"| `{item['test_id']}` | {role_build} | {views} | `{item['audio_source']}` | `{ver}` "
                f"| `{item['result']}` | `{item['status']}` | {'；'.join(detail) or '-'} |"
            )
        lines.append("")
    gt = diff_report["rerun"]["gametests"]
    sc = diff_report["rerun"]["scenes"]
    if gt or sc:
        lines.append("#### 局部复测建议")
        if gt:
            lines.append(f"- GameTest: `python tools/fabric/run-ci-gametests.py --offline {' '.join(gt)}`")
        for s in sc:
            parts = s.split(":")
            cmd = f"python tools/mcpfabric/dev-session.py capture-scene {parts[1]}"
            if len(parts) == 3:
                cmd += f" --case {parts[2]}"
            lines.append(f"- 实机场景: `{cmd}`")
    return "\n".join(lines) + "\n"


def execute_rerun(diff_report, *, dry_run=False, offline=True, root=ROOT):
    commands = []
    gt = diff_report["rerun"]["gametests"]
    if gt:
        cmd = [sys.executable, str(root / "tools/fabric/run-ci-gametests.py")]
        if offline:
            cmd.append("--offline")
        cmd.extend(gt)
        commands.append(cmd)
    for s in diff_report["rerun"]["scenes"]:
        if s in MATCH_RUNS:
            commands.append([sys.executable, str(root / "tools/mcpfabric/dev-session.py"), *MATCH_RUNS[s]])
            continue
        parts = s.split(":")
        cmd = [sys.executable, str(root / "tools/mcpfabric/dev-session.py"), "capture-scene", parts[1]]
        if len(parts) == 3:
            cmd.extend(["--case", parts[2]])
        commands.append(cmd)
    if dry_run:
        return 0, commands
    rc = 0
    for cmd in commands:
        proc = subprocess.run(cmd, cwd=root)
        if proc.returncode != 0:
            rc = proc.returncode
    return rc, commands


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    sub = parser.add_subparsers(dest="cmd", required=True)

    for name in ("diff", "rerun"):
        p = sub.add_parser(name)
        p.add_argument("--manifest", action="append", required=True, help="Evidence JSON or report.json file(s)")
        p.add_argument("--expected", help="Optional JSON list of expected evidence specs")
        p.add_argument("--target", default="HEAD", help="Target git revision (default: HEAD)")
        p.add_argument("--no-worktree", action="store_true", help="Ignore uncommitted working tree edits")
        if name == "diff":
            p.add_argument("--format", choices=("markdown", "json"), default="markdown")
        else:
            p.add_argument("--dry-run", action="store_true")
            p.add_argument("--offline", action="store_true", default=True)

    args = parser.parse_args(argv)
    records = load_records(args.manifest)
    expected = json.loads(Path(args.expected).read_text(encoding="utf-8")) if args.expected else None
    report = compare_evidence(
        records,
        target_rev=args.target,
        expected=expected,
        include_worktree=not args.no_worktree,
    )
    if args.cmd == "diff":
        if args.format == "json":
            print(json.dumps(report, indent=2, ensure_ascii=False))
        else:
            print(render_markdown(report))
        return 0
    rc, commands = execute_rerun(report, dry_run=args.dry_run, offline=args.offline)
    for cmd in commands:
        print("RERUN:", " ".join(cmd))
    return rc


if __name__ == "__main__":
    raise SystemExit(main())
