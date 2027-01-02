"""Keep evidence frames. Reclaim only the just-copied bridge spool of a successful run."""
from __future__ import annotations

import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
import time
import uuid


def sha(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def verify_video(path, frames=None):
    proc = subprocess.run(["ffmpeg", "-nostdin", "-v", "error", "-xerror", "-i", str(path),
                           "-map", "0:v:0", "-progress", "pipe:1", "-f", "null", "-"],
                          capture_output=True, text=True, check=True, timeout=180)
    counts = re.findall(r"^frame=\s*(\d+)", proc.stdout, re.M)
    if not counts or int(counts[-1]) < 1 or frames is not None and int(counts[-1]) != frames:
        raise ValueError(f"invalid frame count: {path}")


def finish(folder, producer, status, copies=(), *, references=()):
    """No persisted path can grant deletion. Only the original in-process copy list is trusted."""
    folder = Path(folder).absolute()
    if folder.resolve() != folder or (folder / "retention.json").is_symlink():
        raise ValueError("linked retention directory")
    # A completed receipt never authorizes a second deletion.
    if (folder / "retention.json").exists():
        return json.loads((folder / "retention.json").read_text(encoding="utf-8"))
    keep = status not in {"passed", "complete"} or os.getenv("MYRIAD_KEEP_RAW") == "1"
    sizes = {p.relative_to(folder).as_posix(): p.stat().st_size for p in folder.rglob("*")
             if p.is_file() and p.absolute() == p.resolve() and p.name != "retention.json"}
    receipt = dict(producer=producer, status=status, timestamp=time.time(), references=list(references),
                   purpose="failed" if status not in {"passed", "complete"} else "baseline" if keep else "evidence",
                   bytes=sum(sizes.values()), files=sizes, reclaimed=0)
    checked = []
    for ref in references:
        pointer = folder / ref
        if not pointer.is_file() or pointer.is_symlink():
            keep = True
            receipt["warning"] = "missing reference"

    for source, target, base, capture_id in copies:
        expected = base / "screenshots/myriad" / capture_id
        if (source.parent != expected or not re.fullmatch(r"[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}", capture_id)
                or not re.fullmatch(r"frame-\d{3}\.png", source.name)
                or source.absolute() != source.resolve() or not target.is_relative_to(folder)
                or target.absolute() != target.resolve() or source.is_relative_to(folder)
                or not source.is_file() or not target.is_file() or source.samefile(target)
                or sha(source) != sha(target)):
            keep = True
            receipt["warning"] = "spool identity or duplicate mismatch"
            break
        checked.append((source, target, source.stat()))
        receipt.setdefault("spool_copies", {})[capture_id + "/" + source.name] = target.relative_to(folder).as_posix()
    receipt["temporary_bytes"] = sum(st.st_size for _, _, st in checked)
    if not keep:
        for source, target, info in checked:
            if (source.absolute() == source.resolve() and target.absolute() == target.resolve()
                    and source.stat() == info and sha(source) == sha(target)):
                source.unlink()
                receipt["reclaimed"] += info.st_size
    tmp = folder / (".retention-" + uuid.uuid4().hex)
    tmp.write_text(json.dumps(receipt, ensure_ascii=False, indent=2), encoding="utf-8")
    tmp.replace(folder / "retention.json")
    return receipt
