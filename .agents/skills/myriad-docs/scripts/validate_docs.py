#!/usr/bin/env python3
"""Deterministic documentation layout, ADR, link, and code-sync validator for MYRIAD."""
from __future__ import annotations

import argparse
import json
import re
import sys
from pathlib import Path
from urllib.parse import unquote

ROOT = Path(__file__).resolve().parents[4]

IGNORED_NAMES = {".DS_Store", "Thumbs.db"}

ROOT_MD_WHITELIST = {
    "README.md",
    "AGENTS.md",
    "GLOSSARY.md",
    "CODING_STANDARDS.md",
}

DOCS_TOP_FILES = {
    "README.md",
    "协作开发与内部命名.md",
}

STRICT_SUBDIRS = {"agents", "adr", "fabric", "balance"}
FREE_SUBDIRS = {"design", "prompts", "research", "verification", "notes"}
DOCS_TOP_DIRS = STRICT_SUBDIRS | FREE_SUBDIRS

AGENTS_REQUIRED_FILES = {
    "domain.md",
    "issue-tracker.md",
    "triage-labels.md",
}

FABRIC_REQUIRED_FILES = {
    "README.md",
    "codebase-map.md",
    "mc26-3-gotchas.md",
    "arena-fixture.md",
    "character-touchpoints.md",
}

BALANCE_REQUIRED_FILES = {
    "snapshot.md",
    "roster-modes.md",
    "combat-rules.md",
    "economy-runtime.md",
    "role-stat-growth.md",
    "calibration-3v3.md",
    "implementation-handoff.md",
}

ADR_NAME_RE = re.compile(r"^(\d{4})-[a-z0-9]+(?:-[a-z0-9]+)*\.md$")
H1_RE = re.compile(r"^#\s+\S")
DISALLOWED_NON_FREE_HANDOFF_RE = re.compile(
    r"(?i)(?:^阶段交接|handoff.*202\d|migration.*202\d|202\d.*handoff)"
)
DATED_PROCESS_NAME_RE = re.compile(r"(?:^20\d{2}-\d{2}-\d{2}[-_]|[-_]20\d{6}(?:\.[^.]+)?$)")
LARGE_FILE_WARN_BYTES = 10 * 1024 * 1024

# Match real personal machine paths while allowing documentation placeholders like <user>.
PERSONAL_PATH_RE = re.compile(
    r"""(?i)(?:[A-Z]:[/\\]Users[/\\](?!<)[^/\s'"<>]+[/\\]|/Users/(?!<)[^/\s'"<>]+/)"""
)

MD_LINK_RE = re.compile(r"!?\[[^\]]*\]\(([^)]+)\)")
CHAR_ENUM_RE = re.compile(r'^\s+[A-Z][A-Z0-9_]*\("([a-z0-9_]+)"\s*,', re.MULTILINE)


def list_entries(directory: Path) -> list[Path]:
    if not directory.is_dir():
        return []
    return sorted(p for p in directory.iterdir() if p.name not in IGNORED_NAMES)


def strip_code_spans_and_blocks(text: str) -> list[tuple[int, str]]:
    """Yield (lineno, cleaned_line) outside fenced code blocks with inline code spans removed."""
    in_fence = False
    fence_char = ""
    fence_len = 0
    result: list[tuple[int, str]] = []
    for lineno, raw_line in enumerate(text.splitlines(), 1):
        stripped = raw_line.lstrip()
        fence_match = re.match(r"^(`{3,}|~{3,})", stripped)
        if fence_match:
            marker = fence_match.group(1)
            if not in_fence:
                in_fence = True
                fence_char = marker[0]
                fence_len = len(marker)
            elif marker[0] == fence_char and len(marker) >= fence_len:
                in_fence = False
            continue
        if in_fence:
            continue
        cleaned = re.sub(r"`[^`]*`", "", raw_line)
        result.append((lineno, cleaned))
    return result


def check_root_markdown(errors: list[str]) -> None:
    actual = {p.name for p in list_entries(ROOT) if p.is_file() and p.suffix == ".md"}
    for missing in sorted(ROOT_MD_WHITELIST - actual):
        errors.append(f"root: 缺少固定文档 `{missing}`")
    for extra in sorted(actual - ROOT_MD_WHITELIST):
        errors.append(
            f"root: 根目录不允许散放 `{extra}`（请放入 docs/ 对应子目录，或向用户提议更新 myriad-docs 白名单）"
        )


def check_docs_top(errors: list[str]) -> None:
    docs_dir = ROOT / "docs"
    if not docs_dir.is_dir():
        errors.append("docs: 缺少 `docs/` 目录")
        return

    actual_files = {p.name for p in list_entries(docs_dir) if p.is_file()}
    actual_dirs = {p.name for p in list_entries(docs_dir) if p.is_dir()}

    for missing in sorted(DOCS_TOP_FILES - actual_files):
        errors.append(f"docs: 顶层缺少固定文件 `docs/{missing}`")
    for extra in sorted(actual_files - DOCS_TOP_FILES):
        errors.append(
            f"docs: 顶层禁止散放文件 `docs/{extra}`（请归入命名自由区 design/prompts/research/verification/notes 或提议更新 myriad-docs）"
        )

    for missing_dir in sorted(STRICT_SUBDIRS - actual_dirs):
        errors.append(f"docs: 缺少严格子目录 `docs/{missing_dir}/`")
    for extra_dir in sorted(actual_dirs - DOCS_TOP_DIRS):
        errors.append(
            f"docs: 未登记的子目录 `docs/{extra_dir}/`（如确需新增文档类型，请主动提议更新 myriad-docs）"
        )


def check_strict_exact_dir(rel_dir: str, required_files: set[str], errors: list[str]) -> None:
    folder = ROOT / rel_dir
    if not folder.is_dir():
        return
    entries = list_entries(folder)
    actual_files = {p.name for p in entries if p.is_file()}
    actual_dirs = {p.name for p in entries if p.is_dir()}

    for missing in sorted(required_files - actual_files):
        errors.append(f"{rel_dir}: 缺少固定文件 `{rel_dir}/{missing}`")
    for extra in sorted(actual_files - required_files):
        errors.append(f"{rel_dir}: 严格区不允许额外文件 `{rel_dir}/{extra}`")
    for extra_dir in sorted(actual_dirs):
        errors.append(f"{rel_dir}: 严格区不允许子目录 `{rel_dir}/{extra_dir}/`")


def check_adr_dir(errors: list[str], warnings: list[str]) -> None:
    adr_dir = ROOT / "docs/adr"
    if not adr_dir.is_dir():
        return
    seen_numbers: dict[int, list[str]] = {}
    for entry in list_entries(adr_dir):
        rel = entry.relative_to(ROOT).as_posix()
        if entry.is_dir():
            errors.append(f"docs/adr: 不允许子目录 `{rel}/`")
            continue
        match = ADR_NAME_RE.match(entry.name)
        if not match:
            errors.append(
                f"docs/adr: 文件名 `{entry.name}` 不符合 `NNNN-<kebab-case>.md` 格式"
            )
            continue
        num = int(match.group(1))
        seen_numbers.setdefault(num, []).append(entry.name)

        lines = entry.read_text(encoding="utf-8-sig").splitlines()
        if not any(H1_RE.match(line) for line in lines):
            errors.append(f"{rel}: 缺少一级标题 `# ...`")

    for num, names in sorted(seen_numbers.items()):
        if len(names) > 1:
            errors.append(f"docs/adr: 序号 `{num:04d}` 重复：{', '.join(names)}")

    if seen_numbers:
        ordered = sorted(seen_numbers)
        expected = list(range(1, ordered[-1] + 1))
        gaps = [n for n in expected if n not in seen_numbers]
        if gaps:
            gap_str = ", ".join(f"{n:04d}" for n in gaps)
            warnings.append(f"docs/adr: 序号存在跳号：{gap_str}")


def check_balance_dir(errors: list[str], warnings: list[str]) -> None:
    bal_dir = ROOT / "docs/balance"
    if not bal_dir.is_dir():
        return
    entries = list_entries(bal_dir)
    actual_files = {p.name for p in entries if p.is_file()}
    for missing in sorted(BALANCE_REQUIRED_FILES - actual_files):
        errors.append(f"docs/balance: 缺少核心平衡契约文件 `docs/balance/{missing}`")

    for path in sorted(bal_dir.rglob("*")):
        if path.name in IGNORED_NAMES or path.is_dir():
            continue
        rel = path.relative_to(ROOT).as_posix()
        if path.suffix != ".md":
            errors.append(f"{rel}: `docs/balance/` 仅允许 Markdown 文档")
            continue
        if path.name not in BALANCE_REQUIRED_FILES and DISALLOWED_NON_FREE_HANDOFF_RE.search(path.name):
            errors.append(f"{rel}: 半严格区 `docs/balance/` 禁止放交接/迁移流水文件名")
        elif path.name not in BALANCE_REQUIRED_FILES and DATED_PROCESS_NAME_RE.search(path.name):
            warnings.append(f"{rel}: 疑似带日期的一次性过程文档，请确认阶段结束后是否清理")


def check_free_dirs_and_sizes(warnings: list[str]) -> None:
    docs_dir = ROOT / "docs"
    if not docs_dir.is_dir():
        return
    for path in sorted(docs_dir.rglob("*")):
        if path.name in IGNORED_NAMES or not path.is_file():
            continue
        rel = path.relative_to(ROOT).as_posix()
        size = path.stat().st_size
        if size > LARGE_FILE_WARN_BYTES:
            mb = size / (1024 * 1024)
            warnings.append(f"{rel}: 文件体积 {mb:.1f} MB 超过 10 MB，请确认是否应移出 docs/")

        parts = path.relative_to(docs_dir).parts
        if parts and parts[0] in FREE_SUBDIRS and DATED_PROCESS_NAME_RE.search(path.name):
            warnings.append(f"{rel}: 自由区存在带日期的过程文件名，请确认是否仍需留存")


def check_links_and_paths(errors: list[str]) -> int:
    md_files: list[Path] = []
    for name in sorted(ROOT_MD_WHITELIST):
        p = ROOT / name
        if p.is_file():
            md_files.append(p)
    docs_dir = ROOT / "docs"
    if docs_dir.is_dir():
        md_files.extend(sorted(docs_dir.rglob("*.md")))

    skills_dir = ROOT / ".agents/skills"
    skill_md_files = sorted(skills_dir.rglob("*.md")) if skills_dir.is_dir() else []

    # Check personal paths in root *.md and docs/**/*.md
    for md_path in md_files:
        rel = md_path.relative_to(ROOT).as_posix()
        text = md_path.read_text(encoding="utf-8-sig")
        for lineno, line in enumerate(text.splitlines(), 1):
            if PERSONAL_PATH_RE.search(line):
                errors.append(f"{rel}:{lineno}: 包含疑似个人本机绝对路径: {line.strip()}")

    # Check internal Markdown relative links in root *.md, docs/**/*.md, and .agents/skills/**/*.md
    all_link_files = md_files + skill_md_files
    checked_links = 0
    for md_path in all_link_files:
        rel = md_path.relative_to(ROOT).as_posix()
        text = md_path.read_text(encoding="utf-8-sig")
        for lineno, cleaned_line in strip_code_spans_and_blocks(text):
            for match in MD_LINK_RE.finditer(cleaned_line):
                raw_target = match.group(1).strip()
                if not raw_target:
                    continue
                if raw_target.startswith("<") and raw_target.endswith(">"):
                    raw_target = raw_target[1:-1].strip()
                else:
                    raw_target = raw_target.split()[0]
                if (
                    raw_target.startswith("#")
                    or raw_target.startswith(("http://", "https://", "mailto:", "data:", "file://"))
                ):
                    continue
                path_part = unquote(raw_target.split("#", 1)[0].split("?", 1)[0])
                if not path_part:
                    continue
                checked_links += 1
                resolved = (md_path.parent / path_part).resolve()
                try:
                    resolved.relative_to(ROOT.resolve())
                except ValueError:
                    errors.append(f"{rel}:{lineno}: 相对链接越出仓库根目录 `{raw_target}`")
                    continue
                if not resolved.exists():
                    errors.append(f"{rel}:{lineno}: 失效相对链接 `{raw_target}`")

    return checked_links


def check_runtime_identity(errors: list[str]) -> None:
    """Check the public compatibility line and the developer identity table against the build."""
    def read(path: str) -> str:
        return (ROOT / path).read_text(encoding="utf-8-sig")

    try:
        properties = dict(re.findall(r"^(mod_id|mod_name)\s*=\s*(\S+)", read("gradle.properties"), re.M))
        metadata = json.loads(read("src/main/resources/fabric.mod.json"))
        protocol = read("src/main/java/com/myriad/network/NetworkProtocol.java")
        entry = read("src/main/java/com/myriad/Myriad.java")
        public = read("README.md")
        internal = read("docs/协作开发与内部命名.md")
        mod_id, name = properties["mod_id"], properties["mod_name"]
        if (metadata["id"], metadata["name"]) != (mod_id, name):
            errors.append("fabric.mod.json: id/name 与 gradle.properties 中 mod_id/mod_name 不一致")
    except (OSError, KeyError, ValueError, TypeError) as exc:
        errors.append(f"runtime_identity: {exc}")
        return

    def expect(path: str, text: str, pattern: str, expected: str) -> None:
        actual = re.findall(pattern, text, re.M)
        if not actual or any(value != expected for value in actual):
            errors.append(f"{path}: {pattern} 应为 {expected}，实际为 {actual}")

    version = re.search(r"^\s*static\s+final\s+int\s+VERSION\s*=\s*(\d+)\s*;", protocol, re.M)
    namespace = re.search(r'^\s*public\s+static\s+final\s+String\s+MODID\s*=\s*"([^"]+)"', entry, re.M)
    if not version or not namespace:
        errors.append("runtime_identity: 无法解析 NetworkProtocol.VERSION 或 Myriad.MODID")
        return
    expect("README.md", public, r"网络协议为\s*(\d+)", version[1])
    expect("README.md", public, r"Fabric ID\s*`([^`]+)`", mod_id)
    expect("README.md", public, r"(?:纯无手第一人称 |发行包（|发行包输出为 )`(?:build/libs/)?([\w.-]+\.jar)`", name + ".jar")
    expect("Myriad.java", entry, r'\bREALM_MODID\s*=\s*"([^"]+)"', mod_id)
    doc = "docs/协作开发与内部命名.md"
    expect(doc, internal, r"^\| Fabric 模组 ID \| `([^`]+)`", mod_id)
    expect(doc, internal, r"^\| 资源命名空间 \| `([^`]+)`", namespace[1])
    for value in re.findall(r"(?:联机|网络)协议为\s*(\d+)", internal):
        if value != version[1]:
            errors.append(f"{doc}: 联机协议 {value} 与 NetworkProtocol.VERSION {version[1]} 不一致")


def check_roster_sync(errors: list[str]) -> dict[str, int]:
    char_java = ROOT / "src/main/java/com/myriad/character/CharacterType.java"
    rework_dir = ROOT / "src/main/resources/data/myriad/role_rework"
    dev_doc = ROOT / "docs/协作开发与内部命名.md"

    stats = {"characters": 0, "rework_jsons": 0}
    if not (char_java.is_file() and rework_dir.is_dir() and dev_doc.is_file()):
        errors.append("roster_sync: 缺少 CharacterType.java、role_rework 目录或 docs/协作开发与内部命名.md")
        return stats

    char_ids = CHAR_ENUM_RE.findall(char_java.read_text(encoding="utf-8-sig"))
    rework_jsons = sorted(p.name for p in rework_dir.glob("*.json"))
    stats["characters"] = len(char_ids)
    stats["rework_jsons"] = len(rework_jsons)

    doc_text = dev_doc.read_text(encoding="utf-8-sig")
    for cid in char_ids:
        if f"`{cid}`" not in doc_text:
            errors.append(
                f"docs/协作开发与内部命名.md: 缺少现役角色 ID `{cid}`（来源 CharacterType.java）"
            )
    for jname in rework_jsons:
        if f"`{jname}`" not in doc_text:
            errors.append(
                f"docs/协作开发与内部命名.md: 缺少技能定义文件 `{jname}`（来源 data/myriad/role_rework/）"
            )
    return stats


def check_codebase_map(errors: list[str]) -> int:
    """Verify every directory listed in docs/fabric/codebase-map.md exists on disk."""
    map_doc = ROOT / "docs/fabric/codebase-map.md"
    if not map_doc.is_file():
        return 0

    section_base_re = re.compile(r"^##\s+\d+\.\s+.*?`([^`]+/)`")
    backtick_re = re.compile(r"`([^`]+)`")
    current_base: Path | None = None
    checked = 0

    for lineno, line in enumerate(map_doc.read_text(encoding="utf-8-sig").splitlines(), 1):
        sec_m = section_base_re.match(line)
        if sec_m:
            current_base = ROOT / sec_m.group(1).rstrip("/")
            if not current_base.is_dir():
                errors.append(f"docs/fabric/codebase-map.md:{lineno}: 章节根目录不存在 `{sec_m.group(1)}`")
            continue
        if line.startswith("## "):
            current_base = None
            continue
        if current_base is None or not line.startswith("|"):
            continue
        cols = [c.strip() for c in line.strip("|").split("|")]
        if not cols or cols[0] in ("子目录", "---") or set(cols[0]) <= {"-", " "}:
            continue
        prefix = ""
        for raw in backtick_re.findall(cols[0]):
            if raw == ".":
                continue
            rel = raw.rstrip("/")
            if "<" in rel:
                # Check parent directory before placeholder segment (e.g. character/skills/<id> -> character/skills)
                rel = rel.split("<", 1)[0].rstrip("/")
                if not rel:
                    continue
            if "/" in rel:
                prefix = rel.rsplit("/", 1)[0] + "/"
                candidate = current_base / rel
            else:
                candidate = current_base / (prefix + rel) if prefix else current_base / rel
            checked += 1
            if not candidate.is_dir():
                errors.append(
                    f"docs/fabric/codebase-map.md:{lineno}: 索引目录不存在 `{candidate.relative_to(ROOT)}/`"
                )
    return checked


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--json", action="store_true", help="Print JSON report to stdout")
    parser.add_argument("--output", type=Path, help="Optional file path to write JSON report")
    args = parser.parse_args()

    errors: list[str] = []
    warnings: list[str] = []

    check_root_markdown(errors)
    check_docs_top(errors)
    check_strict_exact_dir("docs/agents", AGENTS_REQUIRED_FILES, errors)
    check_adr_dir(errors, warnings)
    check_strict_exact_dir("docs/fabric", FABRIC_REQUIRED_FILES, errors)
    check_balance_dir(errors, warnings)
    check_free_dirs_and_sizes(warnings)
    checked_links = check_links_and_paths(errors)
    checked_map_dirs = check_codebase_map(errors)
    check_runtime_identity(errors)
    roster_stats = check_roster_sync(errors)

    report = {
        "passed": not errors,
        "error_count": len(errors),
        "warning_count": len(warnings),
        "checked_links": checked_links,
        "checked_map_dirs": checked_map_dirs,
        "roster": roster_stats,
        "errors": errors,
        "warnings": warnings,
    }

    if args.output:
        args.output.parent.mkdir(parents=True, exist_ok=True)
        args.output.write_text(json.dumps(report, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")

    if args.json:
        print(json.dumps(report, ensure_ascii=False, indent=2))
    else:
        status = "PASS" if report["passed"] else "FAIL"
        print(
            f"[{status}] validate_docs: {len(errors)} error(s), {len(warnings)} warning(s) "
            f"(links={checked_links}, roles={roster_stats['characters']}, rework_jsons={roster_stats['rework_jsons']})"
        )
        for err in errors:
            print(f"  [ERROR] {err}")
        for warn in warnings:
            print(f"  [WARN]  {warn}")

    return 0 if report["passed"] else 1


if __name__ == "__main__":
    raise SystemExit(main())
