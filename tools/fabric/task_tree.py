"""Manage temporary Git worktrees for one task. Run from a retained checkout."""
from __future__ import annotations

import argparse
from collections import Counter
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import uuid

sys.dont_write_bytecode = True
import delivery

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "mcpfabric"))
from session_panel import lifecycle_lock
import session_capacity

TEST_ROOTS = ("run-fabric-gametest", "run-fabric-client-render-smoke", "run-fabric-gametest-client")
LOGS = {"logs/latest.log", "outputs/dev-session/lifecycle.lock", "outputs/dev-session/watch.log"}


def git(repo, *args):
    proc = subprocess.run(["git", "-C", str(repo), *args], capture_output=True)
    if proc.returncode or (proc.stderr and args[0] in {"ls-files", "status"}):
        raise ValueError(proc.stderr.decode(errors="replace").strip() or f"git {args[0]} failed")
    return os.fsdecode(proc.stdout).rstrip("\n")


def worktrees(repo):
    trees = {}
    for group in git(repo, "worktree", "list", "--porcelain", "-z").split("\0\0"):
        if not group:
            continue
        info = dict(line.split(" ", 1) if " " in line else (line, True) for line in group.split("\0"))
        trees[Path(info.pop("worktree")).resolve()] = info
    return trees


def active(root):
    """Best effort check for nonparticipants, in addition to explicit borrowers."""
    if Path.cwd().resolve().is_relative_to(root):
        return "current directory"
    if session_capacity.status().get("checkout") == str(root):
        return "active validation job"
    if (root / "outputs/dev-session/state.json").exists():
        return "dev-session state still present"
    if os.name == "nt":
        # Look for commands referring to the checkout. Git also checks open handles.
        ps = subprocess.run(["powershell.exe", "-NoProfile", "-Command",
                             "$ErrorActionPreference='Stop'; Get-CimInstance Win32_Process | "
                             "ForEach-Object { if ($_.ProcessId -ne $env:MYRIAD_SCANNER) { $_.CommandLine } }"],
                            env=dict(os.environ, MYRIAD_SCANNER=str(os.getpid())),
                            capture_output=True, text=True, errors="replace")
        if ps.returncode:
            return "process scan unavailable"
        if str(root).lower() in ps.stdout.lower():
            return "process references checkout"
    elif shutil.which("lsof"):
        # Target the checkout. Unrelated, protected same-UID processes can
        # make a machine-wide /proc walk unusable on Linux runners.
        scan = subprocess.run(["lsof", "-nP", "-Fp", "+D", str(root)], capture_output=True, timeout=60)
        if scan.stdout.strip():
            return "open files or working directory"
        if scan.returncode != 1 or scan.stderr.strip():
            return "process scan inconclusive"
    elif Path("/proc/self/fd").is_dir():
        for proc in Path("/proc").glob("[0-9]*"):
            try:
                if proc.stat().st_uid != os.getuid():
                    continue
                for file in [proc / "cwd", *(proc / "fd").iterdir()]:
                    try:
                        # The kernel already supplies the target path. Avoid
                        # traversing unrelated directories or anonymous pipes.
                        target = Path(os.readlink(file))
                    except (FileNotFoundError, ProcessLookupError):
                        continue
                    if target.is_absolute() and target.is_relative_to(root):
                        return f"open files in process {proc.name}"
            except (FileNotFoundError, ProcessLookupError):
                continue
            except PermissionError:
                return "process scan unavailable"
    else:
        return "install lsof for process checks"
    return None


def ignored(root):
    return [name for name in git(root, "ls-files", "--others", "--ignored", "--exclude-standard",
                                 "-z").split("\0") if name]


def inventory(root):
    totals = Counter()
    for name in ignored(root):
        path = Path(name)
        # Include the run identifier, not every PNG in the report.
        depth = 5 if path.parts[:3] == ("build", "reports", "fabric-ci") else 3 if path.parts[0] == "outputs" else 2
        totals[Path(*path.parts[:depth]).as_posix()] += (root / name).lstat().st_size
    return dict(totals.most_common())


def discardable(path):
    """Only task-generated build products and explicitly scoped test outputs."""
    return (path.parts[0] == "build" or
            (len(path.parts) >= 3 and path.parts[:2] in {
                ("outputs", "scenes"), ("outputs", "matches"), ("outputs", "captures")}) or
            path.parts[0] in TEST_ROOTS or path.as_posix() in LOGS
            or bool(re.fullmatch(r"logs/\d{4}-\d{2}-\d{2}-\d+\.log\.gz", path.as_posix())))


def cache_file(item):
    if "__pycache__" in item.parts and item.suffix == ".pyc":
        return True
    if item.parts[0] != ".gradle" or len(item.parts) < 2:
        return False
    folder = item.parts[1]
    return (folder in {"loom-cache", "buildOutputCleanup", "vcs-1", "file-system.probe"}
            or bool(re.fullmatch(r"\d+(?:\.\d+)+", folder))) and not delivery.protected(
                Path(*item.parts[1:]).as_posix())


def identity(folder):
    stat = folder.stat()
    return [stat.st_dev, stat.st_ino]


def synthetic_setting(root, record, item):
    """Only opt-in, originally empty synthetic test roots may discard game settings."""
    folder = item.parts[0]
    expected = record.get("test_roots", {}).get(folder)
    if not expected or identity(root / folder) != expected:
        return False
    if item.parts[1:] in {("options.txt",), ("server.properties",), ("usercache.json",)}:
        return True
    if (folder == "run-fabric-client-render-smoke" and len(item.parts) > 3
            and item.parts[1] == "saves" and re.fullmatch(r"New World(?: \(\d+\))?", item.parts[2])):
        return not delivery.protected(Path(*item.parts[3:]).as_posix())
    return False


def check_deliveries(record):
    files = {}
    for entry in record["deliveries"]:
        files.update(delivery.verify(Path(entry["directory"]), entry["manifest_sha256"]))
    return files


def leftovers(root, record, discard, names):
    files = check_deliveries(record)
    paths = [delivery.plain_path(root, raw).relative_to(root) for raw in discard]
    if any(not discardable(p) for p in paths):
        raise ValueError("discard only named test runs or build outputs")
    remaining = []
    for name in names:
        item = Path(name)
        path = delivery.plain_path(root, name)
        if not path.is_file():
            remaining.append(name)
        elif name in files:
            if delivery.digest(path) != files[name]["sha256"]:
                remaining.append(name)
        elif cache_file(item):
            continue
        elif not any(item.is_relative_to(d) for d in paths) or (
                delivery.protected(name) and not synthetic_setting(root, record, item)):
            remaining.append(name)
    return remaining


class Registry:
    def __init__(self, repo):
        self.repo = Path(git(repo, "rev-parse", "--show-toplevel")).resolve()
        common = git(repo, "rev-parse", "--path-format=absolute", "--git-common-dir")
        self.directory = Path(common) / "myriad-tasks"
        self.file = self.directory / "worktrees.json"
        self.records = {}

    def load(self):
        self.records = json.loads(self.file.read_text(encoding="utf-8")) if self.file.exists() else {}

    def save(self):
        temp = self.file.with_suffix(".tmp")
        temp.write_text(json.dumps(self.records, indent=2, ensure_ascii=False), encoding="utf-8")
        temp.replace(self.file)

    def add(self, owner, path, base, branch, purpose, test_runs):
        trees = worktrees(self.repo)
        if path.exists() or str(path) in self.records or any(
                path.is_relative_to(other) or other.is_relative_to(path) for other in trees):
            raise ValueError("choose a new separate worktree path")
        commit = git(self.repo, "rev-parse", "--verify", "--end-of-options", base + "^{commit}")
        options = ["-b", branch] if branch else ["--detach"]
        git(self.repo, "worktree", "add", *options, "--", str(path), commit)
        # Never adopt existing or user-created trees. A recreated path gets a new Git admin dir.
        record = {"owner": owner, "base": commit, "branch": "refs/heads/" + branch if branch else None,
                  "purpose": purpose, "borrowers": [], "deliveries": [], "token": uuid.uuid4().hex}
        if test_runs:
            record["test_roots"] = {}
            for name in TEST_ROOTS:
                folder = path / name
                if not folder.exists() and not folder.is_symlink():
                    folder.mkdir()
                    record["test_roots"][name] = identity(folder)
        marker(path).write_text(record["token"], encoding="ascii")
        self.records[str(path)] = record
        self.save()
        return {"added": str(path), "base": commit, "owner": owner}

    def identify(self, path):
        record = self.records.get(str(path))
        trees = worktrees(self.repo)
        if not record or path not in trees or path == next(iter(trees)):
            raise ValueError("unmanaged or missing worktree")
        if "prunable" in trees[path] or not path.is_dir() or path.resolve() != path:
            raise ValueError("worktree registration changed")
        if marker(path).read_text(encoding="ascii") != record["token"]:
            raise ValueError("worktree identity changed")
        return record, trees[path]

    def update(self, args, owner, path):
        record, info = self.identify(path)
        action = args.action
        if action in {"borrow", "release"}:
            if record["owner"] == owner:
                raise ValueError("owner is already registered")
            borrowers = set(record["borrowers"])
            if action == "borrow":
                if owner in borrowers:
                    raise ValueError("already borrowed, use a separate task ID for each borrower")
                borrowers.add(owner)
            else:
                if owner not in borrowers:
                    raise ValueError("no such borrower")
                borrowers.remove(owner)
            record["borrowers"] = sorted(borrowers)
        else:
            if record["owner"] != owner:
                raise ValueError("another task owns this worktree")
            target = Path(args.out).resolve()
            if any(target.is_relative_to(tree) for tree in worktrees(self.repo)):
                raise ValueError("delivery must be outside every checkout")
            provenance = {"owner": owner, "commit": info["HEAD"], "purpose": record["purpose"],
                          "dirty": bool(git(path, "status", "--porcelain"))}
            entry = delivery.export(path, target, args.include, provenance)
            record["deliveries"].append(entry)
        self.save()
        return {"tree": str(path), "action": action, "deliveries": record["deliveries"],
                "borrowers": record["borrowers"]}

    def finish(self, owner, path, discard, dry):
        record, info = self.identify(path)
        if record["owner"] != owner:
            return "another task owns this worktree"
        if record["borrowers"]:
            return "borrowed by " + ", ".join(record["borrowers"])
        if "locked" in info or record["branch"] != info.get("branch"):
            return "locked or branch changed"
        if info.get("detached") and not git(path, "for-each-ref", "--contains", info["HEAD"],
                                             "--format=%(refname)", "refs/heads", "refs/remotes", "refs/tags"):
            return "unreferenced detached commit"
        admin = marker(path).parent
        if any((admin / f).exists() for f in ("index.lock", "MERGE_HEAD", "rebase-merge", "rebase-apply",
                                               "CHERRY_PICK_HEAD", "REVERT_HEAD", "sequencer", "BISECT_START")):
            return "Git operation in progress"
        if any(entry and entry[0] != "H" for entry in git(path, "ls-files", "-v", "-z").split("\0")):
            return "hidden, sparse or unmerged index entries"
        if git(path, "status", "--porcelain", "--untracked-files=all", "--ignore-submodules=none"):
            return "staged, modified or untracked files"
        busy = active(path)
        if busy:
            return busy
        names = ignored(path)
        unprotected = leftovers(path, record, discard, names)
        if unprotected:
            return f"preserve {len(unprotected)} ignored files, including {unprotected[0]}"
        if dry:
            return "eligible"
        if active(path) or ignored(path) != names or self.identify(path)[1] != info:
            return "worktree changed during check"
        git(self.repo, "worktree", "remove", "--", str(path))
        if path.exists() or path in worktrees(self.repo):
            return "removal incomplete"
        del self.records[str(path)]
        self.save()
        check_deliveries(record)
        return "removed"

    def execute(self, args):
        owner = args.owner
        with lifecycle_lock(self.directory):
            self.load()
            if args.action == "list":
                return {str(p): {k: v for k, v in self.records.get(str(p), {"owner": "unmanaged"}).items()
                                 if k != "token"} for p in set(worktrees(self.repo)) | set(map(Path, self.records))}
            if not owner:
                raise ValueError("set MYRIAD_TASK_OWNER or supply --owner for this session")
            if args.action == "finish":
                paths = [Path(p).resolve() for p in args.paths]
                if args.discard and (len(args.paths) != 1 or len(paths) != 1):
                    raise ValueError("--discard requires exactly one explicit worktree")
                outcomes = {}
                for p in paths:
                    try:
                        outcomes[str(p)] = self.finish(owner, p, args.discard, args.dry_run)
                    except (OSError, ValueError, subprocess.SubprocessError) as exc:
                        outcomes[str(p)] = str(exc)
                return outcomes
            path = Path(args.path).resolve()
            if args.action == "add":
                return self.add(owner, path, args.base, args.branch, args.purpose, args.test_runs)
            return self.update(args, owner, path)


def marker(path):
    return Path(git(path, "rev-parse", "--absolute-git-dir")) / "myriad-task-id"


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--owner", default=os.getenv("MYRIAD_TASK_OWNER"))
    commands = parser.add_subparsers(dest="action", required=True)
    commands.add_parser("list", help="list managed and unknown trees without reclaiming them")
    commands.add_parser("inventory", help="ignored file sizes in the current checkout")
    commands.add_parser("verify", help="verify exported files and links").add_argument("directory")
    for action in ("add", "run"):
        p = commands.add_parser(action, help="create a temporary tree" if action == "add"
                                else "run a single command in a fresh temporary tree, then finish")
        p.add_argument("--test-runs", action="store_true", help="reserve empty synthetic test roots")
        p.add_argument("--branch", help="new branch, otherwise detached")
        p.add_argument("--base", default="HEAD")
        p.add_argument("--purpose", required=True)
        p.add_argument("path")
        if action == "run":
            p.add_argument("--discard", action="append", default=[])
            p.add_argument("command", nargs=argparse.REMAINDER)
    for action in ("borrow", "release", "deliver"):
        p = commands.add_parser(action)
        p.add_argument("path")
        if action == "deliver":
            p.add_argument("--out", required=True)
            p.add_argument("--include", required=True, action="append")
    p = commands.add_parser("finish", help="reclaim eligible trees of this task and report retained trees")
    p.add_argument("paths", nargs="+")
    p.add_argument("--dry-run", action="store_true")
    p.add_argument("--discard", action="append", default=[], help="reviewed disposable paths under one task tree")
    args = parser.parse_args()
    if thread := os.getenv("CODEX_THREAD_ID"):
        args.owner = thread + (":" + args.owner if args.owner else "")
    if args.action == "verify":
        print(json.dumps(delivery.verify(Path(args.directory).resolve()), ensure_ascii=False))
        return 0
    reg = Registry(Path.cwd())
    if args.action == "inventory":
        print(json.dumps(inventory(reg.repo), indent=2, ensure_ascii=False))
        return 0
    code = 0
    if args.action == "run":
        if not args.command:
            parser.error("run requires a command after the worktree path")
        args.action = "add"
        reg.execute(args)
        try:
            code = subprocess.run(args.command, cwd=args.path).returncode
        finally:
            args.action, args.paths, args.dry_run = "finish", [args.path], False
            result = reg.execute(args)
            print(json.dumps(result, ensure_ascii=False), file=sys.stderr)
    else:
        result = reg.execute(args)
        print(json.dumps(result, ensure_ascii=False, indent=2))
    if args.action == "finish" and not args.dry_run and any(x != "removed" for x in result.values()):
        return code or 1
    return code


if __name__ == "__main__":
    try:
        sys.exit(main())
    except (OSError, ValueError, subprocess.SubprocessError) as exc:
        sys.exit(f"task_tree: {exc}")
