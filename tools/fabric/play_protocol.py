"""Compare registered Play codecs without treating handlers as wire definitions."""
import io
import re
import subprocess
import tarfile
from pathlib import Path

JAVA = "src/main/java/com/myriad"
REGISTRATION = re.compile(
    r'PayloadTypeRegistry\.(clientbound|serverbound)Play\(\)\.register\('
    r'([\w.]+)\.TYPE,([\w.]+)\);')
PAYLOAD = re.compile(r'\brecord (\w+)\([^{};]*?\)implements CustomPacketPayload\{')
RECORD = re.compile(r'\brecord (\w+)\([^{};]*?\)\{')
REFERENCE = re.compile(r'\b(\w+)(?=::(?:read|write)|\.(?:read|write)\w*\()')
# Keep quoted strings intact when stripping comments and comparing tokens.
TOKEN = re.compile(r'''"(?:\\.|[^"\\])*"|'(?:\\.|[^'\\])*'|//[^\n]*|/\*.*?\*/|\w+|\S''', re.S)


def sources(root, ref=None):
    if ref:
        archive = subprocess.check_output(["git", "archive", "--format=tar", ref, JAVA], cwd=root)
        with tarfile.open(fileobj=io.BytesIO(archive)) as tar:
            for item in tar:
                if item.name.endswith(".java"):
                    yield item.name, tar.extractfile(item).read().decode()
    else:
        for path in (root / JAVA).rglob("*.java"):
            yield path.relative_to(root).as_posix(), path.read_text(encoding="utf-8")


def normalize(text):
    parts = []
    for token in TOKEN.findall(text):
        if token.startswith(("//", "/*")):
            continue
        if parts and parts[-1].isidentifier() and token.isidentifier():
            parts.append(" ")
        parts.append(token)
    return "".join(parts)


def members(body):
    """Top-level declarations through the matching brace, including multiline lambda codecs."""
    start = depth = parentheses = 0
    for token in TOKEN.finditer(body):
        value = token.group()
        if value == "(":
            parentheses += 1
        elif value == ")":
            parentheses -= 1
        elif value == "{":
            depth += 1
        elif value == "}":
            if depth == 0:
                return
            depth -= 1
        if depth == 0 and parentheses == 0 and value in ("}", ";"):
            yield body[start:token.end()]
            start = token.end()


def inventory(files):
    registrations = []
    definitions = {}
    helpers = {}
    for path, raw in files:
        if not ("PayloadTypeRegistry" in raw or "CustomPacketPayload" in raw
                or "/network/" in path and "FriendlyByteBuf" in raw):
            continue
        text = normalize(raw)
        regs = REGISTRATION.findall(text)
        if len(regs) != len(re.findall(r'PayloadTypeRegistry\.\w+Play\(\)\.register\(', text)):
            raise ValueError(f"Unrecognized Play registration in {path}")
        registrations.extend(regs)
        if "CustomPacketPayload" not in raw and "FriendlyByteBuf" in raw:
            helpers[Path(path).stem] = (path, text)
        for match in RECORD.finditer(text):
            parts = tuple(m for m in members(text[match.end():]) if "ByteBuf" in m)
            if parts:
                helpers[path, match[1]] = (path, (match[0], sorted(parts)))
        for match in PAYLOAD.finditer(text):
            name = match[1]
            if name in definitions:
                raise ValueError(f"Ambiguous Play payload {name} in {path}")
            fields = [match[0]]
            for member in members(text[match.end():]):
                if PAYLOAD.search(member):  # Nested messages have their own registration.
                    continue
                if re.search(r'\b(?:TYPE|CODEC|STREAM_CODEC)=|\b\w*ByteBuf\b|\.(?:read|write)\w*\(', member):
                    fields.append(member)
            definitions[name] = (path, tuple(sorted(fields)))

    result = {}
    for direction, owner, codec in registrations:
        name = owner.split(".")[-1]
        if name not in definitions:
            raise ValueError(f"Missing Play payload definition for {owner}")
        path, fields = definitions[name]
        key = (direction, name)
        if key in result:
            raise ValueError(f"Duplicate Play registration {key}")
        codec_owner, field = codec.rsplit(".", 1)
        if codec_owner.split(".")[-1] != name or not any(field + "=" in m for m in fields):
            raise ValueError(f"Cannot resolve codec {codec} for {owner}")
        # A delegated element codec may be a sibling record, e.g. MinimapMarker::write.
        parts = {name: (path, (field, fields))}
        for ref in set(REFERENCE.findall(" ".join(fields))) - {name}:
            helper = helpers.get((path, ref), helpers.get(ref))
            if helper:
                parts[ref] = helper
        result[key] = parts
    if not result:
        raise ValueError("No Play registrations discovered")
    return result


def changes(base, current):
    before, after = inventory(base), inventory(current)
    changed = {}
    for direction, name in sorted(before.keys() | after.keys()):
        old = before.get((direction, name), {})
        new = after.get((direction, name), {})
        paths = {(new.get(part) or old[part])[0] for part in old.keys() | new.keys()
                 if part not in old or part not in new or old[part][1] != new[part][1]}
        if paths:
            changed[f"{direction}:{name}"] = sorted(paths)
    return changed
