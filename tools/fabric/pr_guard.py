"""Pin an open PR before reviewing its diff. Recheck before and after one explicit write."""
import argparse
import hashlib
import json
from pathlib import Path
import subprocess
import sys

from pr_stack import REPO, ROOT, changes, git, main_tip, oid, run, tree


def digest(value):
    return hashlib.sha256(value.replace("\r\n", "\n").encode()).hexdigest()


def current(number):
    data = json.loads(run("gh", "api", f"repos/{REPO}/pulls/{number}"))
    if data["number"] != number or data["base"]["repo"]["full_name"] != REPO:
        raise ValueError("unexpected repository or PR")
    return dict(repo=REPO, number=number, state="merged" if data["merged"] else data["state"],
                draft=data["draft"], source=(data["head"]["repo"] or {}).get("full_name"),
                branch=data["head"]["ref"], head=oid(data["head"]["sha"]),
                target=data["base"]["ref"], base=oid(data["base"]["sha"]),
                title=data["title"], body=digest(data["body"] or ""))


def compare(expected, actual):
    mismatch = [k for k in actual if expected.get(k) != actual[k]]
    if actual["state"] != "open" or mismatch:
        raise ValueError(f"PR {actual['state']}, changed: {', '.join(mismatch)}. Recheck diff and evidence.")


def missing(snapshot, local):
    tip = main_tip()
    _, delta = changes(snapshot["base"], local)
    contents = tree(tip)
    return {"main": tip, "different_paths": sorted(p for p, blob in delta.items() if contents.get(p) != blob)}


def execute(args):
    actual = current(args.number)
    local = oid(git("rev-parse", "HEAD").decode().strip())
    if actual["state"] == "merged":
        print(json.dumps(missing(actual, local), ensure_ascii=False))
        raise ValueError("already merged, inspect remaining paths before a follow-up PR")
    if args.action == "pin":
        compare(actual, actual)
        _, delta = changes(actual["base"], local)
        with args.file.open("x", encoding="utf-8") as stream:
            json.dump(dict(remote=actual, local=local, paths=sorted(delta)), stream, indent=2)
        return dict(actual, reviewed_head=local, files=len(delta))
    saved = json.loads(args.file.read_text(encoding="utf-8"))
    compare(saved["remote"], actual)
    if saved["local"] != local:
        raise ValueError("local HEAD changed, pin a new review")
    if args.action == "check":
        return actual
    if args.action == "push":
        if actual["source"] != REPO:
            raise ValueError("cross-repository push not supported")
        git("merge-base", "--is-ancestor", actual["head"], local)
        ref = "refs/heads/" + actual["branch"]
        command = ["git", "push", "--force-with-lease=" + ref + ":" + actual["head"],
                   f"https://github.com/{REPO}.git", local + ":" + ref]
        expected = dict(actual, head=local)
        payload = None
    else:
        if actual["head"] != local or not args.body:
            raise ValueError("edit requires reviewed remote HEAD and --body")
        body = args.body.read_text(encoding="utf-8")
        title = args.title or actual["title"]
        command = ["gh", "api", "--method", "PATCH", f"repos/{REPO}/pulls/{args.number}", "--input", "-"]
        payload = json.dumps(dict(body=body, title=title)).encode()
        expected = dict(actual, body=digest(body), title=title)
    if git("rev-parse", "HEAD").decode().strip() != local:
        raise ValueError("local HEAD changed before write")
    compare(actual, current(args.number))
    # Never retry a write with an ambiguous response.
    result = subprocess.run(command, cwd=ROOT, input=payload, stdout=subprocess.DEVNULL)
    after = current(args.number)
    compare(expected, after)
    result.check_returncode()
    return after


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("action", choices=["pin", "check", "push", "edit"])
    parser.add_argument("number", type=int)
    parser.add_argument("file", type=Path)
    parser.add_argument("--body", type=Path)
    parser.add_argument("--title")
    try:
        print(json.dumps(execute(parser.parse_args()), indent=2, ensure_ascii=False))
    except (OSError, RuntimeError, ValueError, subprocess.SubprocessError) as exc:
        sys.exit(str(exc))


if __name__ == "__main__":
    main()
