"""Preview-first GitHub Issue/PR progress sync integrated with evidence.py (Issue #310 #9).

Key guarantees:
- Read-only preview by default; writes require explicit ``--publish`` and explicit ``--target`` IDs.
- Reads parent issue, native sub-issues, native blocked_by dependencies, related PRs, and
  ``myriad.evidence.v1`` manifests.
- Preserves all manual edits in issue bodies (line-targeted checkbox updates only).
- Never marks ``skipped``, ``manual`` / ``pending_manual``, ``stale``, ``failed``, or
  ``dirty_evidence`` items as passed.
- Optimistic concurrency check before every body edit (aborts on remote modification) and
  read-back verification after every write.
- Idempotent comment fingerprints prevent duplicate comments across retries.
- Resumable checkpoint state handles partial failures cleanly.
- Issue closure always posts a standalone comment before calling ``gh issue close`` (never
  ``--comment``); PR bodies are never overwritten by this tool.
"""
from __future__ import annotations

import argparse
import hashlib
import json
import re
import subprocess
import sys
import tempfile
from pathlib import Path
from typing import Any

import phase_checks
from evidence import KINDS, KIND_LABELS, ROOT, compare_evidence, load_records

DEFAULT_REPO = "xOyMoveO/MYRIAD"
SYNC_MARKER_PREFIX = "<!-- myriad-progress-sync:v1"
CHECKBOX_RE = re.compile(r"^(\s*-\s*)\[([ xX])\](\s+)(.*)$")
MANUAL_GUARD_WORDS = ("人工", "观感", "听感", "手感", "真人对局")


def _sha12(text: str) -> str:
    return hashlib.sha256(text.encode("utf-8")).hexdigest()[:12]


def snapshot_digest(issue: dict[str, Any]) -> str:
    payload = json.dumps(
        {
            "number": issue.get("number"),
            "state": str(issue.get("state", "")).upper(),
            "updated_at": issue.get("updated_at", ""),
            "body": issue.get("body", ""),
        },
        sort_keys=True,
        ensure_ascii=False,
    )
    return hashlib.sha256(payload.encode("utf-8")).hexdigest()


def comment_fingerprint(scope: str, body_without_marker: str) -> str:
    norm = "\n".join(line.rstrip() for line in body_without_marker.strip().splitlines())
    return _sha12(f"{scope}\n{norm}")


def attach_sync_marker(scope: str, body: str, evidence_fp: str = "") -> tuple[str, str]:
    fp = comment_fingerprint(scope, body)
    ev_part = f" ev={evidence_fp}" if evidence_fp else ""
    marker = f"{SYNC_MARKER_PREFIX} scope={scope} hash={fp}{ev_part} -->"
    return f"{body.rstrip()}\n\n{marker}\n", fp


def has_comment_marker(comments: list[dict[str, Any]], scope: str, fp: str, evidence_fp: str = "",
                       allow_evidence_match: bool = False) -> bool:
    exact = f"{SYNC_MARKER_PREFIX} scope={scope} hash={fp}"
    ev_match = f" ev={evidence_fp} -->" if (allow_evidence_match and evidence_fp) else ""
    scope_prefix = f"{SYNC_MARKER_PREFIX} scope={scope} "
    for c in comments:
        text = c.get("body") or ""
        if exact in text:
            return True
        if ev_match and scope_prefix in text and ev_match in text:
            return True
    return False


def evidence_digest(diff_report: dict[str, Any] | None) -> str:
    if not diff_report:
        return "none"
    summary = {
        "target_commit": diff_report.get("target_commit", ""),
        "sections": {
            kind: [
                {
                    "test_id": item.get("test_id"),
                    "status": item.get("status"),
                    "result": item.get("result"),
                    "evidence_commit": item.get("evidence_commit"),
                }
                for item in diff_report.get("sections", {}).get(kind, [])
            ]
            for kind in KINDS
        },
    }
    return _sha12(json.dumps(summary, sort_keys=True, ensure_ascii=False))


class GitHubBackend:
    """Abstract GitHub backend for production gh CLI and offline mock tests."""

    def get_issue(self, repo: str, number: int) -> dict[str, Any]:
        raise NotImplementedError

    def get_sub_issues(self, repo: str, number: int) -> list[dict[str, Any]]:
        raise NotImplementedError

    def get_blocked_by(self, repo: str, number: int) -> list[dict[str, Any]]:
        raise NotImplementedError

    def list_related_prs(self, repo: str, issue_numbers: list[int]) -> list[dict[str, Any]]:
        raise NotImplementedError

    def edit_issue_body(self, repo: str, number: int, body: str) -> None:
        raise NotImplementedError

    def comment_issue(self, repo: str, number: int, body: str) -> dict[str, Any]:
        raise NotImplementedError

    def close_issue(self, repo: str, number: int) -> None:
        raise NotImplementedError


class GhCliBackend(GitHubBackend):
    """Production backend using gh CLI with --repo and UTF-8 --body-file."""

    def _run(self, args: list[str], *, check: bool = True) -> subprocess.CompletedProcess[str]:
        proc = subprocess.run(args, cwd=ROOT, capture_output=True, text=True)
        if check and proc.returncode != 0:
            raise RuntimeError(f"Command failed ({proc.returncode}): {' '.join(args)}\n{proc.stderr.strip()}")
        return proc

    def get_issue(self, repo: str, number: int) -> dict[str, Any]:
        proc = self._run([
            "gh", "issue", "view", str(number), "--repo", repo,
            "--json", "number,title,state,body,updatedAt,labels,comments,url",
        ])
        raw = json.loads(proc.stdout)
        return {
            "number": int(raw["number"]),
            "title": raw.get("title", ""),
            "state": str(raw.get("state", "OPEN")).upper(),
            "body": raw.get("body", "") or "",
            "updated_at": raw.get("updatedAt", ""),
            "url": raw.get("url", ""),
            "labels": [lb.get("name", "") for lb in raw.get("labels", [])],
            "comments": [
                {
                    "id": c.get("id", ""),
                    "body": c.get("body", "") or "",
                    "updated_at": c.get("updatedAt", ""),
                }
                for c in raw.get("comments", [])
            ],
            "is_pr": False,
        }

    def get_sub_issues(self, repo: str, number: int) -> list[dict[str, Any]]:
        proc = self._run(
            ["gh", "api", "--paginate", f"repos/{repo}/issues/{number}/sub_issues"],
            check=False,
        )
        if proc.returncode != 0 or not proc.stdout.strip():
            return []
        try:
            items = json.loads(proc.stdout)
        except json.JSONDecodeError:
            return []
        out = []
        for item in items if isinstance(items, list) else []:
            dep = item.get("issue_dependencies_summary") or {}
            out.append({
                "number": int(item["number"]),
                "title": item.get("title", ""),
                "state": str(item.get("state", "open")).upper(),
                "blocked_by_open": int(dep.get("blocked_by", 0) or 0),
                "url": item.get("html_url", ""),
            })
        return out

    def get_blocked_by(self, repo: str, number: int) -> list[dict[str, Any]]:
        proc = self._run(
            ["gh", "api", f"repos/{repo}/issues/{number}/dependencies/blocked_by"],
            check=False,
        )
        if proc.returncode == 0 and proc.stdout.strip():
            try:
                items = json.loads(proc.stdout)
                if isinstance(items, list):
                    return [
                        {
                            "number": int(item["number"]),
                            "title": item.get("title", ""),
                            "state": str(item.get("state", "open")).upper(),
                        }
                        for item in items
                    ]
            except json.JSONDecodeError:
                pass
        # Fallback to gh issue view --json blockedBy (filter OPEN state explicitly per issue-tracker.md)
        proc = self._run(
            ["gh", "issue", "view", str(number), "--repo", repo, "--json", "blockedBy"],
            check=False,
        )
        if proc.returncode != 0 or not proc.stdout.strip():
            return []
        try:
            data = json.loads(proc.stdout)
            nodes = (data.get("blockedBy") or {}).get("nodes") or []
            return [
                {
                    "number": int(n["number"]),
                    "title": n.get("title", ""),
                    "state": str(n.get("state", "OPEN")).upper(),
                }
                for n in nodes
            ]
        except json.JSONDecodeError:
            return []

    def list_related_prs(self, repo: str, issue_numbers: list[int]) -> list[dict[str, Any]]:
        proc = self._run(
            [
                "gh", "pr", "list", "--repo", repo, "--state", "all", "--limit", "50",
                "--json", "number,title,state,headRefName,baseRefName,url,body",
            ],
            check=False,
        )
        if proc.returncode != 0 or not proc.stdout.strip():
            return []
        try:
            prs = json.loads(proc.stdout)
        except json.JSONDecodeError:
            return []
        patterns = [re.compile(rf"(?<!\d)#{n}(?!\d)") for n in issue_numbers]
        related = []
        for pr in prs:
            hay = f"{pr.get('title', '')}\n{pr.get('body', '')}\n{pr.get('headRefName', '')}"
            if any(pat.search(hay) for pat in patterns):
                related.append({
                    "number": int(pr["number"]),
                    "title": pr.get("title", ""),
                    "state": str(pr.get("state", "OPEN")).upper(),
                    "head": pr.get("headRefName", ""),
                    "base": pr.get("baseRefName", ""),
                    "url": pr.get("url", ""),
                    "is_pr": True,
                })
        return related

    def _write_temp(self, content: str) -> Path:
        fh = tempfile.NamedTemporaryFile("w", encoding="utf-8", suffix=".md", delete=False)
        try:
            fh.write(content)
            return Path(fh.name)
        finally:
            fh.close()

    def edit_issue_body(self, repo: str, number: int, body: str) -> None:
        tmp = self._write_temp(body)
        try:
            self._run(["gh", "issue", "edit", str(number), "--repo", repo, "--body-file", str(tmp)])
        finally:
            tmp.unlink(missing_ok=True)

    def comment_issue(self, repo: str, number: int, body: str) -> dict[str, Any]:
        tmp = self._write_temp(body)
        try:
            proc = self._run(["gh", "issue", "comment", str(number), "--repo", repo, "--body-file", str(tmp)])
            return {"url": proc.stdout.strip(), "body": body}
        finally:
            tmp.unlink(missing_ok=True)

    def close_issue(self, repo: str, number: int) -> None:
        # Never use --comment on gh issue close (issue-tracker.md).
        self._run(["gh", "issue", "close", str(number), "--repo", repo])


def _evidence_index(diff_report: dict[str, Any]) -> dict[str, dict[str, Any]]:
    idx: dict[str, dict[str, Any]] = {}
    for kind in KINDS:
        for item in diff_report.get("sections", {}).get(kind, []):
            tid = item.get("test_id")
            if tid:
                enriched = dict(item)
                enriched["kind"] = kind
                idx[tid] = enriched
    return idx


def _is_manual_line(text: str) -> bool:
    return any(word in text for word in MANUAL_GUARD_WORDS)


def _evaluate_checkbox_updates(
    issue: dict[str, Any],
    diff_report: dict[str, Any] | None,
    rules: list[dict[str, Any]],
) -> dict[str, Any]:
    """Compute minimal line-level checkbox updates while preserving all manual edits."""
    lines = (issue.get("body") or "").splitlines()
    ev_idx = _evidence_index(diff_report) if diff_report else {}
    issue_num = int(issue["number"])

    observations = {r["id"]: r for r in phase_checks.matrix(issue_num, ev_idx)}
    applicable = [r for r in rules if int(r.get("issue", issue_num)) == issue_num]
    changes: list[dict[str, Any]] = []
    held_back: list[dict[str, Any]] = []
    updated_lines = list(lines)

    for idx, line in enumerate(lines):
        m = CHECKBOX_RE.match(line)
        if not m:
            continue
        prefix, mark, space, text = m.groups()
        if mark.lower() == "x":
            continue
        for rule in applicable:
            match_sub = rule.get("match", "")
            if not match_sub or match_sub not in text:
                continue
            req_ids = list(rule.get("evidence_ids") or [])
            allow_manual = bool(rule.get("manual_confirmed", False))

            if _is_manual_line(text) and not allow_manual:
                held_back.append({
                    "line": idx + 1,
                    "text": text,
                    "reason": "manual_item_requires_explicit_human_confirmation",
                })
                break

            if not req_ids:
                held_back.append({
                    "line": idx + 1,
                    "text": text,
                    "reason": "no_evidence_ids_bound",
                })
                break

            blockers: list[str] = []
            if observations and not set(req_ids).issubset(observations):
                blockers.append("unbound_phase_observation")
            for eid in req_ids:
                if eid in observations and observations[eid]["status"] != "current":
                    blockers.append(f"{eid}:{observations[eid]['status']}")
                    continue
                ev = ev_idx.get(eid)
                if ev is None:
                    blockers.append(f"{eid}:missing")
                    continue
                kind = ev.get("kind")
                status = ev.get("status")
                result = ev.get("result")
                if kind == "skipped" or result == "skipped":
                    blockers.append(f"{eid}:skipped")
                elif kind == "manual" or result == "pending_manual":
                    if not allow_manual:
                        blockers.append(f"{eid}:pending_manual")
                elif status != "current" or result != "passed":
                    blockers.append(f"{eid}:{status}/{result}")

            if blockers:
                held_back.append({
                    "line": idx + 1,
                    "text": text,
                    "reason": ", ".join(blockers),
                })
                break

            new_line = f"{prefix}[x]{space}{text}"
            updated_lines[idx] = new_line
            changes.append({
                "line": idx + 1,
                "before": line,
                "after": new_line,
                "evidence_ids": req_ids,
            })
            break

    trailing_newline = (issue.get("body") or "").endswith("\n")
    new_body = "\n".join(updated_lines) + ("\n" if trailing_newline else "")
    return {
        "changed": bool(changes),
        "changes": changes,
        "held_back": held_back,
        "new_body": new_body,
    }


def _collect_unaccepted(diff_report: dict[str, Any] | None) -> dict[str, list[dict[str, Any]]]:
    stale: list[dict[str, Any]] = []
    failed: list[dict[str, Any]] = []
    skipped: list[dict[str, Any]] = []
    pending_manual: list[dict[str, Any]] = []
    missing: list[dict[str, Any]] = []
    if not diff_report:
        return {
            "stale": stale,
            "failed": failed,
            "skipped": skipped,
            "pending_manual": pending_manual,
            "missing": missing,
        }
    for kind in KINDS:
        for item in diff_report.get("sections", {}).get(kind, []):
            st = item.get("status")
            entry = {
                "kind": kind,
                "test_id": item.get("test_id"),
                "hero": item.get("hero"),
                "evidence_commit": item.get("evidence_commit"),
                "status": st,
                "result": item.get("result"),
                "advice": item.get("advice", ""),
            }
            if st == "skipped":
                skipped.append(entry)
            elif st == "pending_manual":
                pending_manual.append(entry)
            elif st == "failed":
                failed.append(entry)
            elif st in ("stale", "dirty_evidence"):
                stale.append(entry)
            elif st in ("missing", "unmapped"):
                missing.append(entry)
    return {
        "stale": stale,
        "failed": failed,
        "skipped": skipped,
        "pending_manual": pending_manual,
        "missing": missing,
    }


def _build_sync_comment(
    issue_num: int,
    checkbox_eval: dict[str, Any],
    diff_report: dict[str, Any] | None,
    unaccepted: dict[str, list[dict[str, Any]]],
    *,
    close_reason: str = "",
) -> tuple[str, str]:
    lines = [f"### 进度同步摘要（#{issue_num}）", ""]
    if close_reason:
        lines.append(f"- **关闭说明**：{close_reason}")
    if diff_report:
        lines.append(f"- **目标源码提交**：`{diff_report.get('target_commit', '')}`")
    if checkbox_eval["changes"]:
        lines.append(f"- **本次勾选（{len(checkbox_eval['changes'])} 项）**：")
        for ch in checkbox_eval["changes"]:
            ev = ", ".join(f"`{e}`" for e in ch["evidence_ids"])
            lines.append(f"  - L{ch['line']}: {ch['after'].strip()}（证据：{ev}）")
    else:
        lines.append("- **本次勾选**：无新增可勾选条目")

    if unaccepted["stale"]:
        lines.append(f"- **版本差异 / 需复测（{len(unaccepted['stale'])} 项）**：")
        for item in unaccepted["stale"]:
            lines.append(f"  - `{item['test_id']}`（证据 `{item['evidence_commit']}` -> `{item['status']}`）：{item['advice']}")
    if unaccepted["failed"]:
        lines.append(f"- **失败项（{len(unaccepted['failed'])} 项）**：")
        for item in unaccepted["failed"]:
            lines.append(f"  - `{item['test_id']}`：{item['advice']}")
    if unaccepted["skipped"]:
        lines.append(f"- **已跳过（不计通过，{len(unaccepted['skipped'])} 项）**：")
        for item in unaccepted["skipped"]:
            lines.append(f"  - `{item['test_id']}`：{item['advice']}")
    if unaccepted["pending_manual"]:
        lines.append(f"- **待人工确认（保持未勾选，{len(unaccepted['pending_manual'])} 项）**：")
        for item in unaccepted["pending_manual"]:
            lines.append(f"  - `{item['test_id']}`：{item['advice']}")
    if checkbox_eval["held_back"]:
        lines.append(f"- **暂不勾选（{len(checkbox_eval['held_back'])} 项）**：")
        for hb in checkbox_eval["held_back"]:
            lines.append(f"  - L{hb['line']}: `{hb['reason']}`")

    scope = f"issue-{issue_num}-close" if close_reason else f"issue-{issue_num}-sync"
    ev_fp = evidence_digest(diff_report)
    return attach_sync_marker(scope, "\n".join(lines), evidence_fp=ev_fp)


def build_plan(
    backend: GitHubBackend,
    *,
    repo: str,
    parent_issue: int,
    diff_report: dict[str, Any] | None = None,
    rules: list[dict[str, Any]] | None = None,
    include_sub_issues: bool = True,
    close_issues: list[int] | None = None,
    close_reason: str = "",
) -> dict[str, Any]:
    rules = list(rules or [])
    close_set = set(close_issues or [])

    parent = backend.get_issue(repo, parent_issue)
    parent_blocked_by = backend.get_blocked_by(repo, parent_issue)
    sub_summaries = backend.get_sub_issues(repo, parent_issue) if include_sub_issues else []

    issue_map: dict[int, dict[str, Any]] = {parent_issue: parent}
    blocked_map: dict[int, list[dict[str, Any]]] = {parent_issue: parent_blocked_by}
    for sub in sub_summaries:
        sub_num = int(sub["number"])
        if sub_num not in issue_map:
            issue_map[sub_num] = backend.get_issue(repo, sub_num)
            blocked_map[sub_num] = backend.get_blocked_by(repo, sub_num)

    all_issue_nums = list(issue_map.keys())
    related_prs = backend.list_related_prs(repo, all_issue_nums)
    unaccepted = _collect_unaccepted(diff_report)

    issue_plans: dict[str, dict[str, Any]] = {}
    for num, issue in issue_map.items():
        open_blockers = [b for b in blocked_map.get(num, []) if str(b.get("state", "")).upper() == "OPEN"]
        checkbox_eval = _evaluate_checkbox_updates(issue, diff_report, rules)
        want_close = num in close_set
        comment_text, comment_fp = _build_sync_comment(
            num,
            checkbox_eval,
            diff_report,
            unaccepted,
            close_reason=close_reason if want_close else "",
        )
        scope = f"issue-{num}-close" if want_close else f"issue-{num}-sync"
        ev_fp = evidence_digest(diff_report)
        dup_comment = has_comment_marker(
            issue.get("comments", []),
            scope,
            comment_fp,
            evidence_fp=ev_fp,
            allow_evidence_match=(not checkbox_eval["changed"] and not want_close),
        )
        issue_plans[str(num)] = {
            "number": num,
            "title": issue.get("title", ""),
            "state": issue.get("state", "OPEN"),
            "is_parent": num == parent_issue,
            "snapshot_digest": snapshot_digest(issue),
            "original_body": issue.get("body", ""),
            "updated_at": issue.get("updated_at", ""),
            "open_blockers": open_blockers,
            "observations": phase_checks.matrix(num, _evidence_index(diff_report or {})),
            "body_changed": checkbox_eval["changed"],
            "checkbox_changes": checkbox_eval["changes"],
            "held_back": checkbox_eval["held_back"],
            "proposed_body": checkbox_eval["new_body"],
            "comment_scope": scope,
            "comment_fingerprint": comment_fp,
            "evidence_fingerprint": ev_fp,
            "comment_body": comment_text,
            "comment_already_posted": dup_comment,
            "want_close": want_close,
        }

    return {
        "schema": "myriad.progress-sync.v1",
        "repo": repo,
        "parent_issue": parent_issue,
        "target_commit": diff_report.get("target_commit", "") if diff_report else "",
        "issues": issue_plans,
        "sub_issues": sub_summaries,
        "related_prs": related_prs,
        "pr_policy": "PR 正文按完整差异和仓库 PR 规范单独处理，本工具绝不自动覆盖 PR 正文。",
        "unaccepted": unaccepted,
        "diff_report": diff_report,
    }


def render_preview(plan: dict[str, Any]) -> str:
    lines = [
        f"## 进度同步预览（`{plan['repo']}` · 父票 `#{plan['parent_issue']}`）",
        "",
        f"- **模式**：仅预览（需显式 `--publish --target <编号>` 才会写入远端）",
        f"- **目标提交**：`{plan.get('target_commit') or '-'}`",
        f"- **PR 策略**：{plan['pr_policy']}",
        "",
    ]

    if plan["related_prs"]:
        lines.append("### 关联 PR（仅展示，不覆盖正文）")
        for pr in plan["related_prs"]:
            lines.append(f"- PR `#{pr['number']}` [{pr['state']}] `{pr['head']} -> {pr['base']}`：{pr['title']}")
        lines.append("")

    lines.append("### 议题状态与待更新项")
    for key, ip in plan["issues"].items():
        for row in ip.get("observations", []):
            lines.append(f"- #{key} {row['id']} {row['decision']} [{row['category']}] "
                         f"{row['trigger']} → {row['expected']} · {row['status']} "
                         f"{row['commit']} {' '.join(row['artifacts'])}")
        role = "父票" if ip["is_parent"] else "子票"
        blockers = ", ".join(f"#{b['number']}" for b in ip["open_blockers"]) or "无"
        lines.append(
            f"- **{role} `#{ip['number']}`** [{ip['state']}] {ip['title']}（未关闭阻塞：{blockers}）"
        )
        if ip["body_changed"]:
            for ch in ip["checkbox_changes"]:
                lines.append(f"  - 待勾选 L{ch['line']}: `{ch['before'].strip()}` -> `{ch['after'].strip()}`")
        else:
            lines.append("  - 正文勾选：无变更")
        if ip["held_back"]:
            for hb in ip["held_back"]:
                lines.append(f"  - 保持未勾 L{hb['line']}: `{hb['reason']}`")
        if ip["comment_already_posted"]:
            lines.append(f"  - 评论：远端已有同指纹评论（`{ip['comment_fingerprint']}`），发布时将跳过重复发评")
        else:
            lines.append(f"  - 待发评论指纹：`{ip['comment_fingerprint']}`")
        if ip["want_close"]:
            lines.append("  - 关闭动作：先独立发表关闭说明评论并回读，再调用 `gh issue close`")
    lines.append("")

    unacc = plan["unaccepted"]
    lines.append("### 版本差异与未验收项汇总")
    for label, key in (
        ("版本过旧 / 脏工作区证据", "stale"),
        ("失败项", "failed"),
        ("缺失证据", "missing"),
        ("已跳过（不计通过）", "skipped"),
        ("待人工确认（不自动勾选）", "pending_manual"),
    ):
        items = unacc.get(key, [])
        lines.append(f"- **{label}**：{len(items)} 项")
        for item in items:
            lines.append(f"  - `{item['test_id']}`（`{item['status']}`）：{item['advice']}")
    return "\n".join(lines) + "\n"


def _verify_body_preserved(original_body: str, actual_body: str, changes: list[dict[str, Any]]) -> bool:
    orig_lines = original_body.splitlines()
    act_lines = actual_body.splitlines()
    if len(orig_lines) != len(act_lines):
        return False
    expected_by_line = {ch["line"] - 1: ch["after"] for ch in changes}
    for idx, (old, new) in enumerate(zip(orig_lines, act_lines)):
        if idx in expected_by_line:
            if new != expected_by_line[idx]:
                return False
        elif old != new:
            return False
    return True


def _load_state(state_file: Path | None) -> dict[str, Any]:
    if state_file and state_file.is_file():
        return json.loads(state_file.read_text(encoding="utf-8"))
    return {"schema": "myriad.progress-sync-state.v1", "completed": {}}


def _save_state(state_file: Path | None, state: dict[str, Any]) -> None:
    if state_file:
        state_file.parent.mkdir(parents=True, exist_ok=True)
        state_file.write_text(json.dumps(state, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")


def publish_plan(
    backend: GitHubBackend,
    plan: dict[str, Any],
    *,
    targets: list[int],
    post_comment: bool = True,
    state_file: Path | None = None,
) -> dict[str, Any]:
    """Execute explicit publish on specified targets only with conflict detection, read-back, and resume state."""
    repo = plan["repo"]
    pr_nums = {int(pr["number"]) for pr in plan.get("related_prs", [])}
    state = _load_state(state_file)
    results: list[dict[str, Any]] = []
    any_error = False

    for num in targets:
        key = str(num)
        if num in pr_nums:
            results.append({
                "number": num,
                "status": "rejected_pr_body_policy",
                "message": plan["pr_policy"],
            })
            any_error = True
            continue
        if key not in plan["issues"]:
            results.append({
                "number": num,
                "status": "unknown_target",
                "message": f"Issue #{num} is not part of the loaded sync plan.",
            })
            any_error = True
            continue

        ip = plan["issues"][key]
        done_steps = state["completed"].setdefault(key, {})
        entry: dict[str, Any] = {
            "number": num,
            "body": "noop",
            "comment": "noop",
            "close": "noop",
            "status": "ok",
        }

        try:
            # 1) Body update with pre-write remote change detection + post-write read-back
            if ip["body_changed"]:
                if done_steps.get("body_digest") == _sha12(ip["proposed_body"]):
                    entry["body"] = "resumed_already_done"
                else:
                    live = backend.get_issue(repo, num)
                    if snapshot_digest(live) != ip["snapshot_digest"]:
                        entry["body"] = "conflict"
                        entry["status"] = "conflict"
                        entry["message"] = (
                            f"Remote issue #{num} changed after preview "
                            f"(expected {ip['snapshot_digest'][:12]}, live {snapshot_digest(live)[:12]}). "
                            "Aborted without overwriting remote edits."
                        )
                        any_error = True
                        results.append(entry)
                        continue
                    backend.edit_issue_body(repo, num, ip["proposed_body"])
                    readback = backend.get_issue(repo, num)
                    if not _verify_body_preserved(ip["original_body"], readback.get("body", ""), ip["checkbox_changes"]):
                        raise RuntimeError(f"Read-back verification failed for issue #{num} body update")
                    entry["body"] = "updated_and_verified"
                    done_steps["body_digest"] = _sha12(ip["proposed_body"])
                    _save_state(state_file, state)

            # 2) Idempotent comment posting (also required before close)
            need_comment = post_comment or ip["want_close"]
            if need_comment:
                scope = ip["comment_scope"]
                fp = ip["comment_fingerprint"]
                ev_fp = ip.get("evidence_fingerprint", "")
                allow_ev = (not ip["body_changed"]) and (not ip["want_close"])
                live = backend.get_issue(repo, num)
                if (
                    has_comment_marker(live.get("comments", []), scope, fp, evidence_fp=ev_fp, allow_evidence_match=allow_ev)
                    or done_steps.get("comment_fp") == fp
                ):
                    entry["comment"] = "skipped_duplicate"
                    done_steps["comment_fp"] = fp
                    _save_state(state_file, state)
                else:
                    backend.comment_issue(repo, num, ip["comment_body"])
                    readback = backend.get_issue(repo, num)
                    if not has_comment_marker(readback.get("comments", []), scope, fp):
                        raise RuntimeError(f"Read-back verification failed for comment on issue #{num}")
                    entry["comment"] = "posted_and_verified"
                    done_steps["comment_fp"] = fp
                    _save_state(state_file, state)

            # 3) Explicit close AFTER standalone comment verified
            if ip["want_close"]:
                if done_steps.get("closed"):
                    entry["close"] = "resumed_already_done"
                else:
                    if entry["comment"] not in ("posted_and_verified", "skipped_duplicate"):
                        raise RuntimeError(f"Refusing to close issue #{num} without verified standalone comment")
                    live = backend.get_issue(repo, num)
                    if str(live.get("state", "")).upper() == "CLOSED":
                        entry["close"] = "already_closed"
                    else:
                        backend.close_issue(repo, num)
                        readback = backend.get_issue(repo, num)
                        if str(readback.get("state", "")).upper() != "CLOSED":
                            raise RuntimeError(f"Read-back verification failed: issue #{num} did not close")
                        entry["close"] = "closed_and_verified"
                    done_steps["closed"] = True
                    _save_state(state_file, state)
        except Exception as exc:
            entry["status"] = "failed"
            entry["message"] = str(exc)
            any_error = True

        results.append(entry)

    return {
        "schema": "myriad.progress-sync-result.v1",
        "repo": repo,
        "ok": not any_error,
        "results": results,
    }


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(
        description="Preview-first GitHub Issue/PR progress sync with evidence.py diffing and safe publish."
    )
    parser.add_argument("--repo", default=DEFAULT_REPO, help=f"Target GitHub repo (default: {DEFAULT_REPO})")
    parser.add_argument("--issue", type=int, required=True, help="Parent or primary issue number")
    parser.add_argument("--manifest", action="append", default=[], help="Evidence JSON / report.json path(s)")
    parser.add_argument("--expected", help="Optional JSON list of expected evidence specs")
    parser.add_argument("--rules", help="Optional JSON list of checkbox mapping rules")
    parser.add_argument("--target-rev", default="HEAD", help="Git revision for evidence diffing (default: HEAD)")
    parser.add_argument("--no-sub-issues", action="store_true", help="Do not fetch native sub-issues")
    parser.add_argument("--close", type=int, action="append", default=[], help="Issue number(s) to close after standalone comment")
    parser.add_argument("--close-reason", default="", help="Reason written to standalone close comment")
    parser.add_argument("--format", choices=("markdown", "json"), default="markdown")
    parser.add_argument("--save-plan", help="Save preview plan JSON (including remote snapshot digests)")
    parser.add_argument("--from-plan", help="Reuse a previously saved preview plan JSON for publish")
    parser.add_argument("--publish", action="store_true", help="Actually write to GitHub (default: preview only)")
    parser.add_argument("--target", type=int, action="append", default=[], help="Explicit issue number(s) allowed to be written during --publish")
    parser.add_argument("--no-comment", action="store_true", help="Skip posting summary comment on non-closing targets")
    parser.add_argument("--state-file", help="Optional checkpoint JSON file for resumable partial-failure recovery")

    args = parser.parse_args(argv)
    backend = GhCliBackend()

    if args.from_plan:
        plan = json.loads(Path(args.from_plan).read_text(encoding="utf-8"))
    else:
        diff_report = None
        if args.manifest:
            records = load_records(args.manifest)
            expected = json.loads(Path(args.expected).read_text(encoding="utf-8")) if args.expected else None
            diff_report = compare_evidence(records, target_rev=args.target_rev, expected=expected)
        rules = json.loads(Path(args.rules).read_text(encoding="utf-8")) if args.rules else []
        plan = build_plan(
            backend,
            repo=args.repo,
            parent_issue=args.issue,
            diff_report=diff_report,
            rules=rules,
            include_sub_issues=not args.no_sub_issues,
            close_issues=args.close,
            close_reason=args.close_reason,
        )
        if args.save_plan:
            p = Path(args.save_plan)
            p.parent.mkdir(parents=True, exist_ok=True)
            p.write_text(json.dumps(plan, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")

    if not args.publish:
        if args.format == "json":
            print(json.dumps(plan, indent=2, ensure_ascii=False))
        else:
            print(render_preview(plan))
        return 0

    if not args.target:
        parser.error("--publish requires at least one explicit --target <issue_number>")

    result = publish_plan(
        backend,
        plan,
        targets=args.target,
        post_comment=not args.no_comment,
        state_file=Path(args.state_file) if args.state_file else None,
    )
    print(json.dumps(result, indent=2, ensure_ascii=False))
    return 0 if result["ok"] else 1


if __name__ == "__main__":
    raise SystemExit(main())
