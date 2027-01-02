"""Manage temporary Git worktrees for one task. Run from a retained checkout."""
from __future__ import annotations

import argparse
import hashlib
import time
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
    if any(r["checkout"] == str(root) for r in session_capacity.queue_status()["waiting"]):
        return "queued validation job"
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
            path.parts[0] in (*TEST_ROOTS, "run-fabric-server") or path.as_posix() in LOGS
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
    run = record.get("runs", {}).get(item.parent.as_posix())
    if run and item.name in run["settings"] and identity(root / item.parent) == run["identity"]:
        return True
    if folder == "run-fabric-server":
        return False
    if item.parts[1:] in {("options.txt",), ("server.properties",), ("usercache.json",)}:
        return True
    if folder == TEST_ROOTS[1] and len(item.parts) > 3 and item.parts[1] == "saves":
        world = Path(*item.parts[:3])
        saved = record.get("runs", {}).get(world.as_posix())
        return bool(saved and identity(root / world) == saved["identity"]
                    and not delivery.protected(Path(*item.parts[3:]).as_posix()))
    return False


def snapshot(root, names):
    # A deferred discard never covers files added or replaced after the owner's review.
    digest = hashlib.sha256()
    for name in sorted(names):
        info = delivery.plain_path(root, name).lstat()
        digest.update(repr((name, info.st_dev, info.st_ino, info.st_size,
                            info.st_mtime_ns, info.st_ctime_ns)).encode("utf-8", "surrogateescape"))
    return digest.hexdigest()


def register_run(root, folder, run_id):
    """Called by the producer immediately after mkdir, before writing any settings."""
    if not (root / ".git").is_file():
        return
    registry = Registry(root)
    with lifecycle_lock(registry.directory):
        registry.load()
        if str(root) not in registry.records:
            return
        record, _ = registry.identify(root)
        parent = root / TEST_ROOTS[0]
        if record.get("test_roots", {}).get(parent.name) != identity(parent):
            return
        if (folder.parent != parent or folder.is_symlink() or any(folder.iterdir())
                or not re.fullmatch(r"[0-9a-f]{12}", run_id) or folder.name != "map-" + run_id):
            raise ValueError("expected fresh synthetic map directory")
        reserve_run(root, record, folder, run_id)
        registry.save()


def register_fixture(root, folder):
    """The fixture creator calls this only with an empty non-linked directory."""
    if folder != root / "run-fabric-server" or not (root / ".git").is_file():
        return
    reg = Registry(root)
    with lifecycle_lock(reg.directory):
        reg.load()
        if str(root) not in reg.records:
            return
        record, _ = reg.identify(root)
        if not record.get("test_roots") or folder.is_symlink() or any(folder.iterdir()):
            return
        record["test_roots"][folder.name] = identity(folder)
        reserve_run(root, record, folder, uuid.uuid4().hex)
        reg.save()


def smoke_worlds(root):
    saves = root / TEST_ROOTS[1] / "saves"
    if not saves.is_dir() or saves.is_symlink() or saves.resolve() != saves:
        return set()
    return {d for d in saves.iterdir() if d.is_dir() and not d.is_symlink()}


def register_smoke(root, before, sid):
    if not (root / ".git").is_file():
        return
    reg = Registry(root)
    with lifecycle_lock(reg.directory):
        reg.load()
        if str(root) not in reg.records:
            return
        record, _ = reg.identify(root)
        for folder in smoke_worlds(root) - before:
            if (re.fullmatch(r"(New World|AI encounter)(?: \(\d+\))?", folder.name)
                    and (folder / "level.dat").is_file() and identity(root / TEST_ROOTS[1])
                    == record.get("test_roots", {}).get(TEST_ROOTS[1])):
                reserve_run(root, record, folder, sid)
        reg.save()


def reserve_tests(path, record):
    record["test_roots"] = {}
    for name in TEST_ROOTS:
        folder = path / name
        if not folder.exists() and not folder.is_symlink():
            folder.mkdir()
            record["test_roots"][name] = identity(folder)
    if TEST_ROOTS[0] in record["test_roots"]:
        duel = path / TEST_ROOTS[0] / "duel-experiment"
        duel.mkdir()
        reserve_run(path, record, duel, uuid.uuid4().hex)


def reserve_run(root, record, folder, run_id):
    record.setdefault("runs", {})[folder.relative_to(root).as_posix()] = {
        "id": run_id, "identity": identity(folder), "settings": ["server.properties", "usercache.json"]}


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
            reserve_tests(path, record)
        record["identity"] = identity(path)
        record["state"] = "active"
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
        if "identity" in record and record["identity"] != identity(path):
            raise ValueError("worktree directory replaced")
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
            record.pop("cleanup", None)
            if action == "reserve-tests":
                if record.get("test_roots") or record.get("state") != "active":
                    raise ValueError("expected an active tree without reserved roots")
                reserve_tests(path, record)
                self.save()
                return record["test_roots"]
            if action == "checkpoint":
                if not args.reason.strip() or not args.next.strip():
                    raise ValueError("supply reason and next action")
                record["state"] = args.state
                previous = record.get("checkpoint", {})
                record["checkpoint"] = {k: getattr(args, k) if getattr(args, k) is not None else previous.get(k)
                                        for k in ("reason", "next", "pr", "target", "evidence", "failed", "verified")}
                record["checkpoint"].update(head=info["HEAD"], updated=time.time())
                if args.verified:
                    record["checkpoint"]["verified"] = git(path, "rev-parse", "--verify", "--end-of-options",
                                                          args.verified + "^{commit}")
                self.save()
                return record["checkpoint"]
            if action == "waive":
                intent = record.get("pending", {}).pop(str(Path(args.out).resolve()), None)
                if not intent or not args.reason.strip():
                    raise ValueError("specify a pending destination and explicit waiver reason")
                record.setdefault("waived", []).append(dict(intent, reason=args.reason, at=time.time()))
                self.save()
                return record["waived"][-1]
            target = Path(args.out).resolve()
            key = str(target)
            pending = record.setdefault("pending", {})
            existing = next((d for d in record["deliveries"] if d["directory"] == key), None)
            if existing:
                verified = delivery.verify(target, existing["manifest_sha256"])
                prior = json.loads((target / delivery.MANIFEST).read_text(encoding="utf-8"))
                selected = [delivery.plain_path(path, name) for name in args.include]
                current = {file.relative_to(path).as_posix() for source in selected
                           for file in (source.rglob("*") if source.is_dir() else [source]) if file.is_file()}
                if (prior.get("sources") == args.include and key not in pending and current == set(verified)
                        and all(delivery.digest(delivery.plain_path(path, n)) == verified[n]["sha256"] for n in current)):
                    if action == "close":
                        return existing
                    raise ValueError("already exported, choose a new delivery directory")
            intent = pending.setdefault(key, {"out": key, "include": [], "id": uuid.uuid4().hex})
            intent["include"] = list(dict.fromkeys(intent["include"] + args.include))
            self.save()
            if any(target.is_relative_to(tree) for tree in worktrees(self.repo)):
                raise ValueError("delivery must be outside every checkout")
            provenance = {"owner": owner, "commit": info["HEAD"], "purpose": record["purpose"],
                          "dirty": bool(git(path, "status", "--porcelain"))}
            provenance["intent"] = intent["id"]
            if target.is_dir() and (target / delivery.MANIFEST).is_file():
                # Crash after atomic publication but before registry save.
                delivery.verify(target)
                manifest = target / delivery.MANIFEST
                data = json.loads(manifest.read_text(encoding="utf-8"))
                if data["provenance"] != provenance or data.get("sources") != intent["include"]:
                    raise ValueError("destination does not match pending delivery")
                entry = {"directory": key, "manifest_sha256": delivery.digest(manifest)}
            else:
                entry = delivery.export(path, target, intent["include"], provenance)
            del pending[key]
            record["deliveries"].append(entry)
        self.save()
        return {"tree": str(path), "action": action, "deliveries": record["deliveries"],
                "borrowers": record["borrowers"]}

    def finish(self, owner, path, discard, dry, retry=False):
        record, info = self.identify(path)
        if record["owner"] != owner:
            return "another task owns this worktree"
        if record.get("state") in {"paused", "retained", "awaiting"}:
            return "protected: " + record["state"] + " (checkpoint active to resume)"
        if record.get("pending"):
            return "pending delivery, preserve ignored files: retry deliver or waive " + ", ".join(record["pending"])
        if not retry and not dry:
            record.pop("cleanup", None)
            self.save()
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
        names = ignored(path)
        approval = dict(head=info["HEAD"], discard=discard, files=snapshot(path, names))
        if retry and approval != record["cleanup"]:
            return "changed since finish, owner must review again"
        unprotected = leftovers(path, record, discard, names)
        if unprotected:
            return f"preserve {len(unprotected)} ignored files, including {unprotected[0]}"
        if not dry and not retry:
            record["cleanup"] = approval
            self.save()
        if record["borrowers"]:
            return "borrowed by " + ", ".join(record["borrowers"])
        busy = active(path)
        if busy:
            return busy
        if dry:
            return "eligible"
        if (active(path) or self.identify(path)[1] != info or snapshot(path, ignored(path)) != approval["files"]
                or leftovers(path, record, discard, names)):
            return "worktree changed during check"
        history = self.directory / "completed"
        history.mkdir(exist_ok=True)
        journal = history / (record["token"] + ".json")
        journal.write_text(json.dumps(dict(record, path=str(path)), ensure_ascii=False), encoding="utf-8")
        git(self.repo, "worktree", "remove", "--", str(path))
        if path.exists() or path in worktrees(self.repo):
            return "removal incomplete"
        del self.records[str(path)]
        self.save()
        check_deliveries(record)
        return "removed"

    def review_legacy(self, args, path):
        """One-time migration only after manual review of owner completion and exports."""
        record, info = self.identify(path)
        if ("state" in record or record.get("cleanup") or record["borrowers"] or not args.reason.strip()
                or record["owner"] != args.previous_owner or info["HEAD"] != args.head
                or not record["deliveries"] or record.get("pending") or active(path)):
            raise ValueError("requires an idle legacy registration, exact owner, HEAD and delivery")
        check_deliveries(record)
        if not any(json.loads((Path(d["directory"]) / delivery.MANIFEST).read_text(
                encoding="utf-8"))["provenance"]["commit"] == args.head for d in record["deliveries"]):
            raise ValueError("no verified export for reviewed HEAD")
        for name in args.map_run:
            if not re.fullmatch("[0-9a-f]{12}", name):
                raise ValueError("invalid run ID")
            folder = delivery.plain_path(path, TEST_ROOTS[0] + "/map-" + name)
            manifest = json.loads(delivery.plain_path(folder, "arena-map.json").read_text(encoding="utf-8"))
            if (manifest.get("kind") != "myriad-ai-terrain-v1" or manifest.get("runId") != name
                    or manifest.get("runDir") != folder.relative_to(path).as_posix()
                    or not delivery.plain_path(folder, ".started").is_file()
                    or identity(folder.parent) != record["test_roots"][TEST_ROOTS[0]]):
                raise ValueError(f"unverified synthetic run {name}")
            reserve_run(path, record, folder, name)
        record["review"] = dict(reason=args.reason, reviewer=args.owner, head=args.head)
        result = self.finish(record["owner"], path, args.discard, args.dry_run)
        return {str(path): result}

    def space(self, extra=()):
        """Read-only. Completed deliveries remain visible after checkout removal."""
        rows = {}
        for path in worktrees(self.repo):
            if not path.is_dir():
                rows[str(path)] = {"missing": True}
                continue
            groups = inventory(path)
            total = sum(groups.values())
            record = self.records.get(str(path), {})
            reason = "no reviewed cleanup"
            if "cleanup" in record:
                try:
                    reason = self.finish(record["owner"], path, record["cleanup"]["discard"], True, retry=True)
                except (ValueError, OSError, subprocess.SubprocessError) as exc:
                    reason = str(exc)
            reclaimable = total if reason == "eligible" else 0
            rows[str(path)] = dict(kind="ignored", bytes=total, protected=total - reclaimable,
                                   reclaimable=reclaimable, reason=reason, groups=groups)
        records = list(self.records.values())
        for file in (self.directory / "completed").glob("*.json"):
            records.append(json.loads(file.read_text(encoding="utf-8")))
        for directory in extra:
            root = Path(directory).resolve()
            files = [root / delivery.MANIFEST] if (root / delivery.MANIFEST).is_file() else root.glob("*/delivery.json")
            for file in files:
                if file.absolute() != file.resolve():
                    continue
                records.append({"deliveries": [{"directory": str(file.parent), "manifest_sha256": None}]})
        for record in records:
            for entry in record["deliveries"]:
                path = Path(entry["directory"])
                if str(path) in rows:
                    continue
                try:
                    files = delivery.verify(path, entry["manifest_sha256"])
                    total = sum(file["bytes"] for file in files.values())
                    rows[str(path)] = dict(kind="delivery", bytes=total, protected=total, reclaimable=0)
                except (ValueError, OSError) as exc:
                    rows[str(path)] = dict(kind="delivery", error=str(exc))
        return rows

    def sweep(self, dry=False, skip=()):
        results = {}
        for name, record in list(self.records.items()):
            path = Path(name)
            if path in skip:
                continue
            journal = self.directory / "completed" / (record["token"] + ".json")
            try:
                if "cleanup" in record and not path.exists() and path not in worktrees(self.repo) and journal.exists():
                    check_deliveries(record)
                    if not dry:
                        del self.records[name]
                        self.save()
                    results[name] = {"result": "removed" if not dry else "eligible", "owner": record["owner"]}
                    continue
                self.identify(path)
                if "cleanup" in record:
                    result = self.finish(record["owner"], path, record["cleanup"]["discard"], dry, retry=True)
                elif record.get("pending"):
                    result = "retry deliver or waive: " + ", ".join(record["pending"])
                else:
                    result = record.get("state", "legacy: review required") + " / owner checkpoint or finish"
            except (OSError, ValueError, subprocess.SubprocessError) as exc:
                result = str(exc)
            next_step = ("sweep after release" if "cleanup" in record else "owner review, checkpoint or finish")
            results[name] = {"owner": record["owner"], "result": result,
                             "next": None if result == "removed" else record.get("checkpoint", {}).get("next") or next_step}
        trees = worktrees(self.repo)
        for path in list(trees)[1:]:
            if path not in skip and str(path) not in self.records:
                results[str(path)] = {"result": "unmanaged, retained"}
        return {"trees": results, "removed": sum(r["result"] == "removed" for r in results.values()),
                "eligible": sum(r["result"] == "eligible" for r in results.values()),
                "registered": len(self.records), "git": len(trees)}

    def execute(self, args):
        owner = args.owner
        with lifecycle_lock(self.directory):
            self.load()
            if args.action == "space":
                return self.space(args.deliveries)
            if args.action == "list":
                return {str(p): {k: v for k, v in self.records.get(str(p), {"owner": "unmanaged"}).items()
                                 if k != "token"} for p in set(worktrees(self.repo)) | set(map(Path, self.records))}
            if args.action == "sweep":
                return self.sweep(args.dry_run)
            if args.action == "resume":
                path = Path(args.path).resolve()
                record, info = self.identify(path)
                checkpoint = record.get("checkpoint", {})
                base = checkpoint.get("verified") or checkpoint.get("head") or record["base"]
                return dict(owner=record["owner"], checkpoint=checkpoint, head=info["HEAD"],
                            changed=git(path, "diff", "--name-only", base, "--").splitlines(),
                            status=git(path, "status", "--porcelain").splitlines(),
                            pending=record.get("pending", {}), deliveries=record["deliveries"])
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
                if not args.dry_run:
                    print(json.dumps(self.sweep(skip=paths), ensure_ascii=False), file=sys.stderr)
                return outcomes
            path = Path(args.path).resolve()
            if args.action == "review-legacy":
                return self.review_legacy(args, path)
            if args.action == "add":
                print(json.dumps(self.sweep(), ensure_ascii=False), file=sys.stderr)
                return self.add(owner, path, args.base, args.branch, args.purpose, args.test_runs)
            result = self.update(args, owner, path)
            if args.action == "release":
                result["sweep"] = self.sweep()
            if args.action == "close":
                result = {str(path): self.finish(owner, path, args.discard, False)}
                print(json.dumps(self.sweep(skip=[path]), ensure_ascii=False), file=sys.stderr)
            return result


def marker(path):
    return Path(git(path, "rev-parse", "--absolute-git-dir")) / "myriad-task-id"


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--owner", default=os.getenv("MYRIAD_TASK_OWNER"))
    commands = parser.add_subparsers(dest="action", required=True)
    p = commands.add_parser("space", help="ignored bytes across checkouts and verified deliveries")
    p.add_argument("--deliveries", action="append", default=[], help="also inspect a historical bundle or its parent")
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
    commands.add_parser("sweep").add_argument("--dry-run", action="store_true")
    commands.add_parser("reserve-tests").add_argument("path")
    p = commands.add_parser("resume")
    p.add_argument("path")
    p.add_argument("--remote", action="store_true", help="also compare current PR branch and commits")
    p = commands.add_parser("checkpoint")
    p.add_argument("path")
    p.add_argument("--state", choices=["active", "paused", "retained", "awaiting"], required=True)
    for field in ("reason", "next", "pr", "target", "evidence", "failed", "verified"):
        p.add_argument("--" + field, required=field in {"reason", "next"})
    p = commands.add_parser("waive")
    p.add_argument("path")
    p.add_argument("--out", required=True)
    p.add_argument("--reason", required=True)
    for action in ("borrow", "release", "deliver", "close"):
        p = commands.add_parser(action)
        p.add_argument("path")
        if action == "close":
            p.add_argument("--discard", action="append", default=[])
        if action in ("deliver", "close"):
            p.add_argument("--out", required=True)
            p.add_argument("--include", required=True, action="append")
    p = commands.add_parser("review-legacy", help="review a completed pre-checkpoint tree with explicit user authority")
    p.add_argument("path")
    p.add_argument("--previous-owner", required=True)
    p.add_argument("--head", required=True)
    p.add_argument("--reason", required=True)
    p.add_argument("--map-run", action="append", default=[])
    p.add_argument("--discard", action="append", default=[])
    p.add_argument("--dry-run", action="store_true")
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
    if args.action == "resume" and args.remote:
        import pr_guard
        result = reg.execute(args)
        number = result["checkpoint"].get("pr")
        if not number:
            parser.error("no checkpoint PR")
        actual = pr_guard.current(int(number))
        result["remote"] = actual
        result["drift"] = (actual["head"] != result["head"] or actual["state"] != "open"
                           or actual["target"] != result["checkpoint"].get("target"))
        print(json.dumps(result, indent=2, ensure_ascii=False))
        return int(result["drift"])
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
    if args.action in {"finish", "close", "review-legacy"} and not getattr(args, "dry_run", False) and any(x != "removed" for x in result.values()):
        return code or 1
    return code


if __name__ == "__main__":
    try:
        sys.exit(main())
    except (OSError, ValueError, subprocess.SubprocessError) as exc:
        sys.exit(f"task_tree: {exc}")
