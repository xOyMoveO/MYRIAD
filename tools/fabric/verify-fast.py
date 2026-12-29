"""Fast deterministic local checks: resources, namespace, docs layout, glossary terms, balance coverage, protocol bump, and hardcoded paths."""
from __future__ import annotations

import argparse
import json
import re
import subprocess
import sys
from pathlib import Path

import play_protocol

ROOT = Path(__file__).resolve().parents[2]

# Unambiguous mechanical _Avoid_ phrases from GLOSSARY.md that should never appear in
# player-facing Chinese localization or public README copy.
BANNED_ZH_LANG_PATTERNS: list[tuple[str, str]] = [
    (r"玄霄宗|幽冥宗", "使用阵营术语「守护」「毁灭」，避免旧宗门名（GLOSSARY.md）"),
    (r"打开大厅(?!面板)", "指二维界面时使用「大厅面板」，避免简称「打开大厅」（GLOSSARY.md）"),
    (r"打开万象大厅", "指二维界面时使用「大厅面板」，避免称作「万象大厅」（GLOSSARY.md）"),
    (r"第一人称无手臂版|无手模式|带手版", "使用「纯无手第一人称」（GLOSSARY.md）"),
    (r"全局卡肉", "使用「局部顿挫」（GLOSSARY.md）"),
    (r"训练专服|全服训练模式", "使用「训练场」（GLOSSARY.md）"),
    (r"管理员组局", "使用「排队对局」（GLOSSARY.md）"),
    (r"全员同意票", "使用「少人开局提议」（GLOSSARY.md）"),
    (r"百分比冷却缩减", "使用「技能急速」（GLOSSARY.md）"),
    (r"史诗级?野?怪", "使用「大型首领」（GLOSSARY.md）"),
]

BANNED_README_PATTERNS: list[tuple[str, str]] = [
    (r"玄霄宗|幽冥宗", "README 避免旧宗门名，使用「守护」「毁灭」（GLOSSARY.md）"),
    (r"按\s*`?[A-Za-z0-9+]+`?\s*键?打开(?:万象)?大厅(?!面板)", "README 中快捷键打开的二维界面应称「大厅面板」（GLOSSARY.md）"),
    (r"第一人称无手臂版|无手模式|带手版", "README 使用「纯无手第一人称」（GLOSSARY.md）"),
    (r"训练专服|全服训练模式", "README 使用「训练场」（GLOSSARY.md）"),
]

HARDCODED_PERSONAL_PATH_RE = re.compile(
    r"""(?i)(?:[A-Z]:[/\\]Users[/\\][^/\s'"]+[/\\]|/Users/[^/\s'"]+/)"""
)
CHAR_ENUM_RE = re.compile(r'^\s+[A-Z][A-Z0-9_]*\("([a-z0-9_]+)"\s*,', re.MULTILINE)
PROTOCOL_VERSION_RE = re.compile(r"\bstatic\s+final\s+int\s+VERSION\s*=\s*(\d+)\s*;")
ROLE_COVERAGE_ENTRY_RE = re.compile(
    r'new\s+RoleCoverageEntry\(\s*"([a-z0-9_]+)"\s*,\s*RoleCoverage\.(DEDICATED|STANDARD|PENDING)\s*\)'
)


def run_step(name: str, cmd: list[str]) -> dict:
    proc = subprocess.run(cmd, cwd=ROOT, text=True, capture_output=True)
    return {
        "name": name,
        "command": " ".join(cmd),
        "passed": proc.returncode == 0,
        "returncode": proc.returncode,
        "stdout": proc.stdout.strip(),
        "stderr": proc.stderr.strip(),
    }


def check_glossary_terms() -> dict:
    errors: list[str] = []
    zh_path = ROOT / "src/main/resources/assets/myriad/lang/zh_cn.json"
    zh_data = json.loads(zh_path.read_text(encoding="utf-8-sig"))
    for key, value in zh_data.items():
        if not isinstance(value, str):
            continue
        for pattern, advice in BANNED_ZH_LANG_PATTERNS:
            if re.search(pattern, value):
                errors.append(f"zh_cn.json[{key}]: matched /{pattern}/ in {value!r} -> {advice}")

    readme_path = ROOT / "README.md"
    if readme_path.is_file():
        for lineno, line in enumerate(readme_path.read_text(encoding="utf-8").splitlines(), 1):
            for pattern, advice in BANNED_README_PATTERNS:
                if re.search(pattern, line):
                    errors.append(f"README.md:{lineno}: matched /{pattern}/ -> {advice}")

    return {
        "name": "glossary_terms",
        "passed": not errors,
        "checked_lang_keys": len(zh_data),
        "errors": errors,
    }


def check_script_paths() -> dict:
    errors: list[str] = []
    for folder in (ROOT / "scripts", ROOT / "tools"):
        if not folder.is_dir():
            continue
        for path in sorted(folder.rglob("*.py")):
            rel = path.relative_to(ROOT).as_posix()
            if rel == "tools/fabric/verify-fast.py":
                continue
            for lineno, line in enumerate(path.read_text(encoding="utf-8-sig").splitlines(), 1):
                if HARDCODED_PERSONAL_PATH_RE.search(line):
                    errors.append(f"{rel}:{lineno}: hardcoded machine/user path: {line.strip()}")
    return {
        "name": "script_paths",
        "passed": not errors,
        "errors": errors,
    }


def check_balance_role_coverage() -> dict:
    errors: list[str] = []
    char_type_path = ROOT / "src/main/java/com/myriad/character/CharacterType.java"
    skill_effects_path = ROOT / "tools/balance/java/com/myriad/game/SkillEffects.java"

    roles = CHAR_ENUM_RE.findall(char_type_path.read_text(encoding="utf-8"))
    role_set = set(roles)
    skill_effects_text = skill_effects_path.read_text(encoding="utf-8")
    entries = ROLE_COVERAGE_ENTRY_RE.findall(skill_effects_text)

    if not entries:
        errors.append(
            "No explicit RoleCoverageEntry registrations found in tools/balance/java/com/myriad/game/SkillEffects.java"
        )

    registered: dict[str, str] = {}
    counts_by_status = {"DEDICATED": 0, "STANDARD": 0, "PENDING": 0}
    for role, status in entries:
        if role in registered:
            errors.append(
                f"Duplicate balance export coverage registration for role '{role}' in SkillEffects.ROLE_COVERAGE_ENTRIES"
            )
            continue
        registered[role] = status
        counts_by_status[status] += 1

    for role in roles:
        if role not in registered:
            errors.append(
                f"Playable character '{role}' is missing explicit coverage registration in SkillEffects.ROLE_COVERAGE_ENTRIES"
            )

    for role in sorted(set(registered) - role_set):
        errors.append(
            f"SkillEffects.ROLE_COVERAGE_ENTRIES contains unknown/stale role '{role}' not declared in CharacterType.java"
        )

    pending_roles = sorted(role for role, status in registered.items() if status == "PENDING")
    covered_roles = sum(1 for status in registered.values() if status in ("DEDICATED", "STANDARD"))

    return {
        "name": "balance_role_coverage",
        "passed": not errors,
        "checked_roles": len(roles),
        "covered_roles": covered_roles,
        "pending_roles": pending_roles,
        "coverage_by_status": {k.lower(): v for k, v in counts_by_status.items()},
        "errors": errors,
    }


def _git_stdout(args: list[str]) -> str | None:
    proc = subprocess.run(["git", *args], cwd=ROOT, text=True, capture_output=True)
    if proc.returncode != 0:
        return None
    return proc.stdout.strip()


def _resolve_protocol_base(explicit_base: str | None) -> str:
    if explicit_base:
        return _git_stdout(["merge-base", explicit_base, "HEAD"]) or explicit_base
    branch = _git_stdout(["rev-parse", "--abbrev-ref", "HEAD"])
    if branch and branch != "main":
        for candidate in ("origin/main", "main"):
            mb = _git_stdout(["merge-base", candidate, "HEAD"])
            if mb:
                return mb
    return "HEAD"


def _extract_protocol_version(text: str | None) -> int | None:
    if not text:
        return None
    m = PROTOCOL_VERSION_RE.search(text)
    return int(m.group(1)) if m else None


def check_protocol_bump(explicit_base: str | None, candidate: str | None = None) -> dict:
    errors: list[str] = []
    if candidate is None:
        base_ref = _resolve_protocol_base(explicit_base)
    else:
        # The PR merge candidate and its actual base are available in a depth-2
        # checkout. Never silently compare against HEAD or a stale tracking ref.
        def resolve(ref):
            return ref and _git_stdout(["rev-parse", "--verify", "--end-of-options", f"{ref}^{{commit}}"])

        base_ref, tip = resolve(explicit_base), resolve(candidate)
        if not base_ref or not tip:
            return {"name": "protocol_bump", "passed": False,
                    "errors": [f"Cannot resolve protocol comparison {explicit_base} -> {candidate}. Fetch both commits."]}
        candidate = tip

    try:
        changed_codecs = play_protocol.changes(
            play_protocol.sources(ROOT, base_ref), play_protocol.sources(ROOT, candidate))
    except (ValueError, subprocess.CalledProcessError) as error:
        changed_codecs = {}
        errors.append(f"Cannot verify registered Play codecs: {error}")

    wire_changed_payloads = sorted({path for paths in changed_codecs.values() for path in paths})
    if wire_changed_payloads:
        proto_rel = "src/main/java/com/myriad/network/NetworkProtocol.java"
        base_proto = _git_stdout(["show", f"{base_ref}:{proto_rel}"])
        current_proto = (_git_stdout(["show", f"{candidate}:{proto_rel}"]) if candidate else
                         (ROOT / proto_rel).read_text(encoding="utf-8"))
        base_ver = _extract_protocol_version(base_proto)
        current_ver = _extract_protocol_version(current_proto)
        if base_ver is None or current_ver is None or current_ver <= base_ver:
            errors.append(
                f"Wire-format change detected in {', '.join(changed_codecs)} (vs {base_ref[:8]}), "
                f"but NetworkProtocol.VERSION is still {current_ver} (base={base_ver}). "
                f"Increment NetworkProtocol.VERSION and update README.md protocol version."
            )

    return {
        "name": "protocol_bump",
        "passed": not errors,
        "base": base_ref[:12],
        "candidate": candidate[:12] if candidate else "worktree",
        "wire_changed_payloads": wire_changed_payloads,
        "changed_codecs": changed_codecs,
        "errors": errors,
    }


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--jar", type=Path, help="Optional built JAR to pass to check_namespace.py")
    parser.add_argument("--base", type=str, help="Optional Git ref for protocol_bump comparison")
    parser.add_argument("--protocol-only", action="store_true",
                        help="Check only Play wire changes between the exact --base commit and HEAD")
    parser.add_argument("--output", type=Path)
    args = parser.parse_args()
    if args.protocol_only and (not args.base or args.jar):
        parser.error("--protocol-only requires --base and cannot be combined with --jar")
    if not args.output:
        args.output = ROOT / "build/reports" / ("protocol-bump.json" if args.protocol_only else "verify-fast.json")

    resource_report = ROOT / "build/reports/resource-audit.json"
    namespace_cmd = [sys.executable, "tools/fabric/check_namespace.py"]
    if args.jar:
        namespace_cmd.extend(["--jar", str(args.jar)])

    steps = [check_protocol_bump(args.base, "HEAD")] if args.protocol_only else [
        run_step(
            "audit_resources",
            [sys.executable, "tools/fabric/audit-resources.py", "--output", str(resource_report)],
        ),
        run_step("check_skill_icons", [sys.executable, "tools/ui/check_skill_icons.py"]),
        run_step("check_namespace", namespace_cmd),
        run_step(
            "validate_docs",
            [sys.executable, ".agents/skills/myriad-docs/scripts/validate_docs.py"],
        ),
        run_step(
            "check_model_coplanar",
            [sys.executable, "tools/model-check/check_coplanar.py"],
        ),
        check_glossary_terms(),
        check_script_paths(),
        check_balance_role_coverage(),
        check_protocol_bump(args.base),
    ]

    passed = all(step["passed"] for step in steps)
    report = {"passed": passed, "steps": steps}
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(json.dumps(report, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")

    for step in steps:
        status = "PASS" if step["passed"] else "FAIL"
        print(f"[{status}] {step['name']}")
        if not step["passed"]:
            for err in step.get("errors", []):
                print(f"  - {err}")
            if step.get("stdout"):
                print(step["stdout"])
            if step.get("stderr"):
                print(step["stderr"])

    print(f"Report: {args.output}")
    return 0 if passed else 1


if __name__ == "__main__":
    raise SystemExit(main())
