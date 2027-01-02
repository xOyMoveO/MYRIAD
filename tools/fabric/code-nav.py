#!/usr/bin/env -S uv run --script
# /// script
# requires-python = ">=3.10"
# dependencies = [
#   "tree-sitter>=0.23.0",
#   "tree-sitter-java>=0.23.0",
# ]
# ///
"""Lightweight Java AST code navigator & Minecraft Loom class lookup for MYRIAD.

Usage (via uv, zero repo venv setup):
    uv run tools/fabric/code-nav.py outline AbilityRuntime
    uv run tools/fabric/code-nav.py symbol LaneSystem tick
    uv run tools/fabric/code-nav.py find tick src/main/java/com/myriad/game
    uv run tools/fabric/code-nav.py mc MouseHandler
    uv run tools/fabric/code-nav.py mc net.minecraft.client.MouseHandler --member turnPlayer --code

Read-only navigation without uv or third-party modules:
    python -B tools/fabric/code-nav.py locate GameManager HeroArchiveScreen
    python -B tools/fabric/code-nav.py text GameManager rosterView
"""

from __future__ import annotations

import argparse
import importlib.util
import shutil
import os
import re
import subprocess
import sys
import zipfile
from functools import cache
from pathlib import Path
from typing import TYPE_CHECKING, Iterable, Iterator

import hero_index

if TYPE_CHECKING:
    from tree_sitter import Node, Parser


@cache
def java_parser() -> Parser:
    # Project paths, hero bindings and simple text searches do not need the AST.
    try:
        import tree_sitter_java as tsjava
        from tree_sitter import Language, Parser
    except ImportError as exc:
        raise SystemExit(
            f"[error] Java AST requires tree-sitter and tree-sitter-java ({exc}). "
            "Run with uv run tools/fabric/code-nav.py or a Python environment with both installed. "
            "For read-only search without uv use python -B tools/fabric/code-nav.py locate CLASS "
            "or python -B tools/fabric/code-nav.py text CLASS WORD."
        ) from None
    return Parser(Language(tsjava.language()))


TYPE_NODES = {
    "class_declaration",
    "interface_declaration",
    "enum_declaration",
    "record_declaration",
    "annotation_type_declaration",
}

MEMBER_NODES = {
    "method_declaration",
    "constructor_declaration",
    "compact_constructor_declaration",
}


def repo_root() -> Path:
    return Path(__file__).resolve().parents[2]


@cache
def java_paths(root: Path) -> dict[str, list[Path]]:
    # Built once per CLI invocation, including multi-class outlines and batches.
    paths: dict[str, list[Path]] = {}
    for path in sorted(file for base in ("src", "tools") for file in (root / base).rglob("*.java")):
        if path.is_file() and not path.is_symlink() and "build" not in path.relative_to(root).parts:
            paths.setdefault(path.stem, []).append(path)
    return paths


def resolve_java_file(raw: str) -> Path | None:
    explicit = Path(raw)
    if explicit.is_file():
        return explicit
    if re.fullmatch(r"(?:[\w.-]+:)?[\w.$]+", raw):
        scope, _, query = raw.rpartition(":")
        files = java_paths(repo_root())
        outer, _, nested = query.partition("$")
        stem = outer.rsplit(".", 1)[-1]
        matches = files.get(stem, [])
        if not matches and not nested:
            # Literal fallback for package-private and nested declarations. AST remains explicit.
            nested = stem
            matches = [file for group in files.values() for file in group]
        if scope:
            matches = [f for f in matches if scope in f.relative_to(repo_root()).parts]
        if "." in outer:
            package = re.escape(outer.rsplit(".", 1)[0])
            matches = [f for f in matches if re.search(r"(?m)^\s*package\s+" + package + r"\s*;",
                                                       f.read_text(encoding="utf-8"))]
        if nested:
            pattern = re.compile(r"\b(?:class|interface|enum|record)\s+" + re.escape(nested.split("$")[-1]) + r"\b")
            matches = [f for f in matches if pattern.search(f.read_text(encoding="utf-8"))]
        if len(matches) > 1:
            choices = ", ".join(str(p.relative_to(repo_root())) for p in matches)
            print(f"[ambiguous] {raw}: {choices}. Specify the file path.", file=sys.stderr)
            return None
        if matches:
            path = matches[0]
            return path.relative_to(Path.cwd()) if path.is_relative_to(Path.cwd()) else path
    print(f"[error] file not found: {raw}. Check the path or search declarations "
          "with git grep -n -F NAME -- '*.java'.", file=sys.stderr)
    return None


def cmd_locate(args: argparse.Namespace) -> int:
    failed = False
    for raw in args.files:
        path = resolve_java_file(raw)
        if path is None:
            failed = True
        else:
            print(path)
    return int(failed)


def cmd_text(args: argparse.Namespace) -> int:
    path = resolve_java_file(args.file)
    if path is None:
        return 1
    hits = 0
    for number, line in enumerate(path.read_text(encoding="utf-8").splitlines(), 1):
        if args.word in line:
            if args.limit and hits >= args.limit:
                print(f"... (truncated at --limit {args.limit})")
                break
            print(f"{path}:{number}: {line.strip()}")
            hits += 1
    if not hits:
        print(f"[not found] {args.word!r} in {path}", file=sys.stderr)
        return 1
    return 0


def read_bytes(path: Path) -> bytes:
    return path.read_bytes()


def node_text(src: bytes, node: Node | None) -> str:
    if node is None:
        return ""
    return src[node.start_byte : node.end_byte].decode("utf-8", errors="replace")


def normalize_ws(text: str) -> str:
    return re.sub(r"\s+", " ", text).strip()


def child_by_field(node: Node, field: str) -> Node | None:
    return node.child_by_field_name(field)


def extract_modifiers(src: bytes, node: Node) -> str:
    for child in node.children:
        if child.type == "modifiers":
            # Keep keywords like public/private/static/final, omit bulky annotations
            parts = []
            for m in child.children:
                if m.type not in ("marker_annotation", "annotation"):
                    parts.append(node_text(src, m))
            return " ".join(parts)
    return ""


def type_kind_label(node_type: str) -> str:
    return {
        "class_declaration": "class",
        "interface_declaration": "interface",
        "enum_declaration": "enum",
        "record_declaration": "record",
        "annotation_type_declaration": "@interface",
    }.get(node_type, node_type)


def format_type_header(src: bytes, node: Node) -> str:
    mods = extract_modifiers(src, node)
    kind = type_kind_label(node.type)
    name = node_text(src, child_by_field(node, "name"))
    type_params = node_text(src, child_by_field(node, "type_parameters"))
    params = node_text(src, child_by_field(node, "parameters")) if node.type == "record_declaration" else ""
    parts = [p for p in (mods, kind, f"{name}{type_params}{params}") if p]
    return normalize_ws(" ".join(parts))


def format_member_signature(src: bytes, node: Node) -> str:
    mods = extract_modifiers(src, node)
    name = node_text(src, child_by_field(node, "name"))
    if node.type == "method_declaration":
        ret = normalize_ws(node_text(src, child_by_field(node, "type")))
        params = normalize_ws(node_text(src, child_by_field(node, "parameters")))
        parts = [p for p in (mods, ret, f"{name}{params}") if p]
        return normalize_ws(" ".join(parts))
    if node.type == "constructor_declaration":
        params = normalize_ws(node_text(src, child_by_field(node, "parameters")))
        parts = [p for p in (mods, f"{name}{params}") if p]
        return normalize_ws(" ".join(parts))
    if node.type == "compact_constructor_declaration":
        parts = [p for p in (mods, f"{name}() [compact]") if p]
        return normalize_ws(" ".join(parts))
    return name


def format_field_signature(src: bytes, node: Node) -> str:
    mods = extract_modifiers(src, node)
    ftype = normalize_ws(node_text(src, child_by_field(node, "type")))
    names = []
    for child in node.children:
        if child.type == "variable_declarator":
            n = child_by_field(child, "name")
            if n is not None:
                names.append(node_text(src, n))
    parts = [p for p in (mods, ftype, ", ".join(names)) if p]
    return normalize_ws(" ".join(parts))


def line_range(node: Node) -> tuple[int, int]:
    return node.start_point[0] + 1, node.end_point[0] + 1


def iter_java_symbols(
    src: bytes,
    root: Node,
    include_fields: bool = False,
) -> Iterator[tuple[int, str, str, str, Node]]:
    """Yield (depth, kind, qualified_name, signature, node)."""

    def walk(node: Node, depth: int, prefix: list[str]) -> Iterator[tuple[int, str, str, str, Node]]:
        for child in node.children:
            ctype = child.type
            if ctype in TYPE_NODES:
                name = node_text(src, child_by_field(child, "name"))
                qname = ".".join(prefix + [name]) if prefix else name
                yield (depth, "type", qname, format_type_header(src, child), child)
                body = child_by_field(child, "body")
                if body is not None:
                    yield from walk(body, depth + 1, prefix + [name])
            elif ctype in MEMBER_NODES:
                name = node_text(src, child_by_field(child, "name"))
                qname = ".".join(prefix + [name]) if prefix else name
                yield (depth, "member", qname, format_member_signature(src, child), child)
            elif include_fields and ctype == "field_declaration":
                sig = format_field_signature(src, child)
                first_name = ""
                for sub in child.children:
                    if sub.type == "variable_declarator":
                        n = child_by_field(sub, "name")
                        if n is not None:
                            first_name = node_text(src, n)
                            break
                qname = ".".join(prefix + [first_name]) if (prefix and first_name) else first_name
                yield (depth, "field", qname, sig, child)
            elif ctype == "enum_body_declarations":
                yield from walk(child, depth, prefix)

    yield from walk(root, 0, [])


def cmd_outline(args: argparse.Namespace) -> int:
    exit_code = 0
    for raw_path in args.files:
        path = resolve_java_file(raw_path)
        if path is None:
            exit_code = 1
            continue
        src = read_bytes(path)
        tree = java_parser().parse(src)
        total_lines = src.count(b"\n") + (1 if src and not src.endswith(b"\n") else 0)
        print(f"=== {path} ({total_lines} lines) ===")
        for depth, kind, _qname, sig, node in iter_java_symbols(
            src, tree.root_node, include_fields=args.fields or args.all
        ):
            s_line, e_line = line_range(node)
            indent = "  " * depth
            span = f"L{s_line}-L{e_line}" if e_line > s_line else f"L{s_line}"
            print(f"{indent}{span:<14} {sig}")
    return exit_code


def print_numbered_lines(src: bytes, start_line: int, end_line: int) -> None:
    lines = src.decode("utf-8", errors="replace").splitlines()
    for lineno in range(start_line, min(end_line, len(lines)) + 1):
        print(f"{lineno:5d}: {lines[lineno - 1]}")


def cmd_symbol(args: argparse.Namespace) -> int:
    # One parse per file even when several overloaded methods are requested.
    queries = {}
    failed = False
    for raw, names in args.queries:
        path = resolve_java_file(raw)
        if path is None:
            failed = True
            continue
        queries.setdefault(path, []).extend(names)
    for path, targets in queries.items():
        src = read_bytes(path)
        tree = java_parser().parse(src)
        symbols = list(iter_java_symbols(src, tree.root_node, include_fields=True))
        for target in dict.fromkeys(targets):
            matches = [(qname, sig, node) for _, _, qname, sig, node in symbols
                       if (target.lower() in qname.lower() if args.substr
                           else qname == target or qname.endswith(f".{target}"))]
            if not matches:
                print(f"[not found] '{target}' in {path}", file=sys.stderr)
                failed = True
            for idx, (qname, sig, node) in enumerate(matches, 1):
                start, end = line_range(node)
                print(f"--- [{idx}/{len(matches)}] {path}:L{start}-L{end} ({qname}) | {sig} ---")
                if not args.sig_only:
                    print_numbered_lines(src, start, end)
    return int(failed)


def cmd_batch(args: argparse.Namespace) -> int:
    args.queries = []
    for item in args.targets:
        raw, delim, names = item.rpartition("#")
        if not delim or not raw or not all(names.split(",")):
            print(f"[error] expected Class#method,method or path.java#method: {item}", file=sys.stderr)
            return 1
        args.queries.append((raw, names.split(",")))
    return cmd_symbol(args)


def iter_java_files(target: Path) -> Iterable[Path]:
    if target.is_file():
        if target.suffix == ".java":
            yield target
        return
    for root, dirs, files in os.walk(target):
        dirs[:] = [d for d in dirs if d not in (".git", ".gradle", "build", "run", "node_modules")]
        for fn in sorted(files):
            if fn.endswith(".java"):
                yield Path(root) / fn


def cmd_find(args: argparse.Namespace) -> int:
    search_root = Path(args.path)
    if not search_root.exists():
        print(f"[error] path not found: {args.path}", file=sys.stderr)
        return 1

    want_kinds = {
        "all": {"type", "member", "field"},
        "class": {"type"},
        "method": {"member"},
        "field": {"field"},
    }[args.kind]
    include_fields = "field" in want_kinds
    target = args.name
    target_lower = target.lower()
    hits = 0

    for jfile in iter_java_files(search_root):
        src = read_bytes(jfile)
        # Fast pre-filter before parsing
        if target.encode("utf-8") not in src and (not args.substr or target_lower.encode("utf-8") not in src.lower()):
            continue
        tree = java_parser().parse(src)
        for _depth, kind, qname, sig, node in iter_java_symbols(src, tree.root_node, include_fields=include_fields):
            if kind not in want_kinds:
                continue
            short_name = qname.split(".")[-1]
            if args.substr:
                matched = target_lower in short_name.lower() or target_lower in qname.lower()
            else:
                matched = short_name == target or qname == target or qname.endswith(f".{target}")
            if matched:
                s_line, e_line = line_range(node)
                try:
                    rel = jfile.resolve().relative_to(Path.cwd().resolve())
                except ValueError:
                    rel = jfile
                print(f"{rel}:L{s_line}-L{e_line} | {sig}")
                hits += 1
                if args.limit and hits >= args.limit:
                    print(f"... (truncated at --limit {args.limit})")
                    return 0

    if hits == 0:
        print(f"[not found] no {args.kind} definition matching '{target}' under {args.path}", file=sys.stderr)
        return 1
    return 0


def detect_mc_version() -> str:
    gp = repo_root() / "gradle.properties"
    if gp.is_file():
        for line in gp.read_text(encoding="utf-8", errors="replace").splitlines():
            m = re.match(r"^\s*minecraft_version\s*=\s*(\S+)", line)
            if m:
                return m.group(1)
    return "26.3"


def find_loom_jars(mc_version: str) -> tuple[Path | None, Path | None]:
    """Return (sources_jar, classes_jar) for the given Minecraft version."""
    candidates = [
        repo_root() / ".gradle" / "loom-cache",
        Path.home() / ".gradle" / "caches" / "fabric-loom" / mc_version,
        Path.home() / ".gradle" / "caches" / "fabric-loom",
    ]
    sources_jar: Path | None = None
    classes_jar: Path | None = None

    for base in candidates:
        if not base.exists():
            continue
        for p in sorted(base.rglob("*.jar")):
            name = p.name.lower()
            if "minecraft" not in name:
                continue
            if mc_version not in str(p) and base.name != mc_version:
                continue
            if "sources" in name and sources_jar is None:
                sources_jar = p
            elif "merged" in name and classes_jar is None:
                classes_jar = p

    if classes_jar is None:
        fallback = Path.home() / ".gradle" / "caches" / "fabric-loom" / mc_version / "minecraft-merged.jar"
        if fallback.is_file():
            classes_jar = fallback

    return sources_jar, classes_jar


def list_jar_classes(jar_path: Path, query: str) -> list[str]:
    q = query.lower().replace(".", "/")
    matches = []
    with zipfile.ZipFile(jar_path, "r") as zf:
        for name in zf.namelist():
            if not name.endswith((".class", ".java")):
                continue
            bare = name.rsplit(".", 1)[0]
            if "$" in bare and "$" not in q and not bare.lower().endswith("$" + q):
                continue
            if q in bare.lower():
                matches.append(bare.replace("/", "."))
    matches.sort(key=lambda c: (not c.lower().endswith(f".{query.lower()}"), len(c), c))
    return matches


def filter_javap_member(javap_out: str, member: str, with_code: bool) -> str:
    lines = javap_out.splitlines()
    if not with_code:
        kept = [l for l in lines if l.startswith("Compiled from") or l.startswith("public ") or l.startswith("class ") or l.startswith("final ") or member in l]
        return "\n".join(kept)

    # Extract method/constructor blocks in javap -p -c output
    blocks: list[str] = []
    header: list[str] = []
    i = 0
    while i < len(lines) and "{" not in lines[i]:
        header.append(lines[i])
        i += 1
    if i < len(lines):
        header.append(lines[i])
        i += 1

    while i < len(lines):
        line = lines[i]
        if line.startswith("  ") and not line.startswith("    ") and member in line:
            block = [line]
            i += 1
            while i < len(lines):
                nxt = lines[i]
                if nxt.strip() == "}":
                    break
                if nxt.startswith("  ") and not nxt.startswith("    ") and nxt.strip() and not nxt.strip().startswith("Code:") and not nxt.strip().startswith("LineNumberTable:") and not nxt.strip().startswith("StackMapTable:") and not nxt.strip().startswith("Exception table:"):
                    break
                block.append(nxt)
                i += 1
            blocks.append("\n".join(block))
        else:
            i += 1

    if not blocks:
        return f"[not found] member '{member}' not found in javap output."
    return "\n".join(header) + "\n\n" + "\n\n".join(blocks) + "\n}"


def cmd_mc(args: argparse.Namespace) -> int:
    mc_ver = args.mc_version or detect_mc_version()
    sources_jar, classes_jar = find_loom_jars(mc_ver)
    if classes_jar is None and sources_jar is None:
        print(
            f"[error] No Minecraft {mc_ver} loom jar found under .gradle/loom-cache or ~/.gradle/caches/fabric-loom/{mc_ver}",
            file=sys.stderr,
        )
        return 1

    query = args.query
    search_jar = classes_jar or sources_jar
    assert search_jar is not None

    if args.find:
        classes = list_jar_classes(search_jar, query)
        if not classes:
            print(f"[not found] no Minecraft {mc_ver} class matching '{query}'", file=sys.stderr)
            return 1
        print(f"=== Minecraft {mc_ver} classes matching '{query}' ({len(classes)} hits, jar={search_jar.name}) ===")
        for cls in classes[: args.limit]:
            print(f"  {cls}")
        if len(classes) > args.limit:
            print(f"  ... ({len(classes) - args.limit} more; refine query or raise --limit)")
        return 0

    # Resolve short class name if needed
    fqcn = query
    if "." not in query:
        classes = list_jar_classes(search_jar, query)
        exact = [c for c in classes if c.rsplit(".", 1)[-1] == query or c.endswith("$" + query)]
        if len(exact) == 1:
            fqcn = exact[0]
        elif len(exact) > 1:
            print(f"[ambiguous] multiple exact matches for '{query}':")
            for c in exact[:20]:
                print(f"  {c}")
            return 1
        elif len(classes) == 1:
            fqcn = classes[0]
        else:
            print(f"[ambiguous/not found] '{query}' matched {len(classes)} classes:")
            for c in classes[:20]:
                print(f"  {c}")
            return 1

    # 1. Prefer decompiled sources jar if present
    if sources_jar is not None:
        entry = fqcn.replace(".", "/") + ".java"
        with zipfile.ZipFile(sources_jar, "r") as zf:
            if entry in zf.namelist():
                src = zf.read(entry)
                print(f"=== [source] {fqcn} ({sources_jar.name}) ===")
                if args.member:
                    tree = java_parser().parse(src)
                    found = False
                    for _d, _k, qname, sig, node in iter_java_symbols(src, tree.root_node, include_fields=True):
                        if qname.split(".")[-1] == args.member or qname.endswith(f".{args.member}"):
                            s_line, e_line = line_range(node)
                            print(f"--- L{s_line}-L{e_line} | {sig} ---")
                            print_numbered_lines(src, s_line, e_line)
                            found = True
                    return 0 if found else 1
                print_numbered_lines(src, 1, src.count(b"\n") + 1)
                return 0

    # 2. Fallback to javap on classes jar
    if classes_jar is None:
        print(f"[error] {fqcn} not found in {sources_jar}", file=sys.stderr)
        return 1

    javap_cmd = ["javap", "-p", "-cp", str(classes_jar)]
    if args.code:
        javap_cmd.append("-c")
    javap_cmd.append(fqcn)
    proc = subprocess.run(javap_cmd, capture_output=True, text=True)
    if proc.returncode != 0:
        print(proc.stderr.strip() or f"[error] javap failed for {fqcn}", file=sys.stderr)
        return proc.returncode

    print(f"=== [javap] {fqcn} ({classes_jar.name}; run `./gradlew genSources` for Java source) ===")
    out = proc.stdout
    if args.member:
        out = filter_javap_member(out, args.member, with_code=args.code)
    print(out)
    return 0


def build_parser() -> argparse.ArgumentParser:
    p = argparse.ArgumentParser(
        prog="code-nav.py",
        description="Lightweight Tree-sitter Java navigator & Minecraft Loom class lookup for MYRIAD.",
    )
    sub = p.add_subparsers(dest="command", required=True)

    sub.add_parser("doctor", help="Inspect interpreter dependencies without installing.").set_defaults(func=doctor)
    target_help = "Class, package.Class, Outer$Inner, source-set:Class or explicit file."
    locate = sub.add_parser("locate", help="Resolve class names to paths without AST dependencies.")
    locate.add_argument("files", nargs="+", help=target_help)
    locate.set_defaults(func=cmd_locate)

    text = sub.add_parser("text", help="Print literal line matches, including calls and comments, without AST dependencies.")
    text.add_argument("file", help=target_help)
    text.add_argument("word", help="Case-sensitive literal substring.")
    text.add_argument("--limit", type=int, default=50, help="Max hits to display (default: 50, 0=unlimited).")
    text.set_defaults(func=cmd_text)

    p_out = sub.add_parser("outline", help="Print class/method skeleton with exact line ranges.")
    p_out.add_argument("files", nargs="+", help=target_help)
    p_out.add_argument("--fields", action="store_true", help="Include field declarations.")
    p_out.add_argument("--all", action="store_true", help="Include all members (alias for --fields).")
    p_out.set_defaults(func=cmd_outline)

    p_sym = sub.add_parser("symbol", aliases=["method", "show"], help="Extract exact symbol/method body with line numbers.")
    p_sym.add_argument("file", help=target_help)
    p_sym.add_argument("names", nargs="+", help="Method/class/field name (or Outer.member).")
    p_sym.add_argument("--substr", action="store_true", help="Case-insensitive substring match.")
    p_sym.add_argument("--sig-only", action="store_true", help="Print only matching signatures & line ranges.")
    p_sym.set_defaults(func=lambda a: cmd_symbol(argparse.Namespace(
        queries=[(a.file, a.names)], substr=a.substr, sig_only=a.sig_only)))

    batch = sub.add_parser("batch", help="Query Class#method,method or path.java#method across files.")
    batch.add_argument("targets", nargs="+")
    batch.add_argument("--sig-only", action="store_true")
    batch.add_argument("--substr", action="store_true")
    batch.set_defaults(func=cmd_batch)

    hero = sub.add_parser("hero", help="Show skill definitions, bindings, payloads and test entries.")
    hero.add_argument("id", choices=sorted(hero_index.roster()))
    hero.set_defaults(func=lambda a: hero_index.describe(a.id))

    p_find = sub.add_parser("find", help="Find Java symbol definitions across a directory (AST-only, no comment/call noise).")
    p_find.add_argument("name", help="Symbol name to search for.")
    p_find.add_argument("path", nargs="?", default="src", help="Directory or file to search (default: src).")
    p_find.add_argument("--kind", choices=("all", "class", "method", "field"), default="all", help="Filter symbol kind.")
    p_find.add_argument("--substr", action="store_true", help="Case-insensitive substring match.")
    p_find.add_argument("--limit", type=int, default=50, help="Max hits to display (default: 50, 0=unlimited).")
    p_find.set_defaults(func=cmd_find)

    p_mc = sub.add_parser("mc", help="Inspect Minecraft Loom classes (prefers sources jar, falls back to javap).")
    p_mc.add_argument("query", help="Class name (FQCN or short name) or search fragment with --find.")
    p_mc.add_argument("--find", action="store_true", help="Search matching class names in the Minecraft jar.")
    p_mc.add_argument("--member", help="Filter output to a specific method/field name.")
    p_mc.add_argument("--code", action="store_true", help="Include javap bytecode (-c) when using javap fallback.")
    p_mc.add_argument("--mc-version", help="Override Minecraft version (default: from gradle.properties).")
    p_mc.add_argument("--limit", type=int, default=30, help="Max classes for --find (default: 30).")
    p_mc.set_defaults(func=cmd_mc)

    return p


def doctor(_):
    print("python", sys.executable, "uv", shutil.which("uv"), "NAV_PYTHON", os.getenv("NAV_PYTHON"))
    for module in ("tree_sitter", "tree_sitter_java", "nbtlib"):
        print(module, "available" if importlib.util.find_spec(module) else "missing in current interpreter")
    print("AST: configure NAV_PYTHON or uv run --offline tools/fabric/code-nav.py doctor")
    print("Map: uv run --offline --with nbtlib==2.0.4 python -B tools/fabric/code-nav.py doctor")
    print("No AST: python -B tools/fabric/code-nav.py locate CLASS or text CLASS WORD")
    return 0


def main() -> int:
    parser = build_parser()
    args = parser.parse_args()
    if (args.command in {"outline", "symbol", "find", "batch"} or
            args.command == "mc" and args.member) and not os.getenv("MYRIAD_NAV_REEXEC"):
        if not all(importlib.util.find_spec(m) for m in ("tree_sitter_java", "tree_sitter")):
            env = dict(os.environ, MYRIAD_NAV_REEXEC="1")
            executable = os.getenv("NAV_PYTHON")
            if executable and Path(executable).is_file():
                os.execve(executable, [executable, "-B", *sys.argv], env)
            if shutil.which("uv"):
                probe = subprocess.run(["uv", "run", "--offline", "--script", str(Path(__file__).resolve()),
                                        "doctor"], capture_output=True, env=env)
                if not probe.returncode:
                    os.execvpe("uv", ["uv", "run", "--offline", "--script", *sys.argv], env)
                print(probe.stderr.decode(errors="replace").strip(), file=sys.stderr)
    return args.func(args)


if __name__ == "__main__":
    raise SystemExit(main())
