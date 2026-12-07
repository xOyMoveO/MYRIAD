"""Fast deterministic local checks: resources, namespace, docs layout, glossary terms, and hardcoded paths."""
from __future__ import annotations

import argparse
import json
import re
import subprocess
import sys
from pathlib import Path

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


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--jar", type=Path, help="Optional built JAR to pass to check_namespace.py")
    parser.add_argument("--output", type=Path, default=ROOT / "build/reports/verify-fast.json")
    args = parser.parse_args()

    resource_report = ROOT / "build/reports/resource-audit.json"
    namespace_cmd = [sys.executable, "tools/check_namespace.py"]
    if args.jar:
        namespace_cmd.extend(["--jar", str(args.jar)])

    steps = [
        run_step(
            "audit_resources",
            [sys.executable, "tools/fabric/audit-resources.py", "--output", str(resource_report)],
        ),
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
