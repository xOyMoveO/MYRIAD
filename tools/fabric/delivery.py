"""Portable, immutable handoffs from a checkout. No Git or remote writes."""
from __future__ import annotations

import hashlib
from html.parser import HTMLParser
import json
import os
from pathlib import Path, PureWindowsPath
import re
import shutil
import tempfile
from urllib.parse import unquote, urlsplit


MANIFEST = "delivery.json"
SENSITIVE = {".git", ".gradle", ".gradle-user", ".gradle-user-home", ".ssh", ".codex",
             "saves", "mods", "server.properties", "servers.dat", "options.txt", "usercache.json",
             "mcpfabric.config.json", "launcher_accounts.json", "credentials.json"}


def digest(path):
    checksum = hashlib.sha256()
    with path.open("rb") as stream:
        for block in iter(lambda: stream.read(1024 * 1024), b""):
            checksum.update(block)
    return checksum.hexdigest()


def plain_path(root: Path, name: str) -> Path:
    """Do not dereference a link on either side of a copy."""
    rel = Path(name)
    if rel.anchor or not rel.parts or ".." in rel.parts:
        raise ValueError(f"expected a checkout-relative path: {name}")
    path = root
    for part in rel.parts:
        path /= part
        if path.is_symlink() or (hasattr(path, "is_junction") and path.is_junction()):
            raise ValueError(f"linked path: {name}")
    return path


def protected(name: str) -> bool:
    path = Path(name.lower())
    return (any(p in SENSITIVE or p.startswith(".env") for p in path.parts)
            or path.suffix in {".pem", ".key", ".p12"} or path.parts[:2] == ("outputs", "dev-session")
            and path.name == "state.json")


class Links(HTMLParser):
    def __init__(self):
        super().__init__()
        self.urls = []
        self.styles = []
        self.in_style = False

    def handle_data(self, data):
        if self.in_style:
            self.styles.append(data)

    def handle_endtag(self, tag):
        if tag == "style":
            self.in_style = False

    def handle_starttag(self, tag, attrs):
        if tag == "style":
            self.in_style = True
        for key, value in attrs:
            if key == "style" and value:
                self.styles.append(value)
            if not value:
                continue
            if tag == "base" and key == "href":
                raise ValueError("use relative links without <base> in portable HTML")
            if key in {"src", "href", "poster"} or (tag == "object" and key == "data"):
                self.urls.append(value)
            if key == "srcset":
                self.urls.extend(re.findall(r"(?:^|,\s*)(data:[^\s]+|[^,\s]+)", value))


def references(path: Path):
    """Yield (link, relative to bundle root). Evidence paths are repo-relative."""
    suffix = path.suffix.lower()
    if path.name == "evidence.json":
        manifest = json.loads(path.read_text(encoding="utf-8"))
        for record in manifest.get("records", []):
            for name in record.get("artifacts", []):
                yield name, True
    if suffix not in {".html", ".htm", ".md", ".css"}:
        return
    text = path.read_text(encoding="utf-8")
    if suffix == ".md":
        text = re.sub(r"(?ms)^(?:```|~~~).*?^(?:```|~~~).*?$|`[^`\n]*`", "", text)
        for match in re.finditer(r'(?m)(?:\]\(\s*|^\s*\[[^\]]+\]:\s*)(?:<([^>]+)>|((?:[^()\s]|\([^()]*\))+))', text):
            yield match[1] or match[2], False
    if suffix != ".css":
        parser = Links()
        parser.feed(text)
        parser.close()
        for url in parser.urls:
            yield url, False
    for text in [text] if suffix == ".css" else parser.styles:
        text = re.sub(r"/\*.*?\*/", "", text, flags=re.S)
        for url in re.findall(r"""@import\s+['"]([^'"]+)['"]""", text, re.I):
            yield url, False
        for url in re.findall(r"""\burl\(\s*['"]?([^)'"]+)""", text, re.I):
            yield url.strip(), False


def validate_links(folder, files):
    for name in files:
        for ref, absolute_in_bundle in references(folder / name):
            if absolute_in_bundle:
                target = PureWindowsPath(ref)
                if target.anchor or ".." in target.parts or target.as_posix() not in files:
                    raise ValueError(f"{name} missing local dependency: {ref}")
                continue
            u = urlsplit(ref)
            if u.scheme in {"http", "https", "mailto", "data", "tel"} or ref.startswith("//"):
                continue
            local = unquote(u.path)
            if u.scheme or u.netloc or Path(local).anchor or "\\" in local:
                raise ValueError(f"{name} links outside the bundle: {ref}")
            if not local:
                continue
            base = Path(name).parent
            target = Path(os.path.normpath(base / local)).as_posix()
            if target not in files:
                raise ValueError(f"{name} missing local dependency: {ref}")


def verify(folder, checksum=None):
    if folder.resolve() != folder.absolute():
        raise ValueError(f"linked delivery: {folder}")
    manifest = plain_path(folder, MANIFEST)
    if checksum is not None and digest(manifest) != checksum:
        raise ValueError(f"delivery manifest changed: {folder}")
    data = json.loads(manifest.read_text(encoding="utf-8"))
    files = data["files"]
    if data["schema"] != 1 or not files:
        raise ValueError(f"invalid delivery: {folder}")
    for name, expected in files.items():
        item = plain_path(folder, name)
        if item.stat().st_size != expected["bytes"] or digest(item) != expected["sha256"]:
            raise ValueError(f"delivery changed: {item}")
    validate_links(folder, files)
    return files


def export(root, destination, sources, provenance):
    """Stage only explicitly selected paths. Publish after all reference checks."""
    if destination.exists() or destination.is_symlink() or destination.is_relative_to(root):
        raise ValueError("choose a new delivery directory outside the worktree")
    destination.parent.mkdir(parents=True, exist_ok=True)
    stage = Path(tempfile.mkdtemp(dir=destination.parent, prefix=".handoff-"))
    files = {}
    try:
        for source in sources:
            item = plain_path(root, source)
            for path in item.rglob("*") if item.is_dir() else [item]:
                name = path.relative_to(root).as_posix()
                plain_path(root, name)
                if path.is_dir():
                    continue
                if not path.is_file() or protected(name) or name == MANIFEST:
                    raise ValueError(f"not a deliverable: {name}")
                target = stage / name
                target.parent.mkdir(parents=True, exist_ok=True)
                shutil.copyfile(path, target)
                files[name] = {"bytes": path.stat().st_size, "sha256": digest(path)}
        data = dict(schema=1, provenance=provenance, files=files, sources=sources)
        (stage / MANIFEST).write_text(json.dumps(data, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
        verify(stage)
        stage.rename(destination)
    finally:
        if stage.exists():
            shutil.rmtree(stage)
    return {"directory": str(destination), "manifest_sha256": digest(destination / MANIFEST)}
