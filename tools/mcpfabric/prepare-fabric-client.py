"""Install the two test mods into an isolated Fabric run directory and enforce automation-safe client options."""
import argparse
import hashlib
import json
import shutil
import struct
import tempfile
import uuid
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
DEFAULT_SERVER_PORT = 25643
BRIDGE_PORTS = {"pilot": 25599, "observer": 25600}
ENFORCED_OPTIONS = {
    "pauseOnLostFocus": "false",
    "onboardAccessibility": "false",
    "tutorialStep": "none",
    "guiScale": "3",
}
INITIAL_OPTIONS = {
    "lang": "zh_cn",
    "fullscreen": "false",
    **ENFORCED_OPTIONS,
}


def ensure_client_options(run_dir: Path) -> None:
    """Enforce non-pausing, onboarding-free options.txt while keeping existing user preferences."""
    options_path = run_dir / "options.txt"
    if not options_path.exists():
        lines = [f"{k}:{v}" for k, v in INITIAL_OPTIONS.items()]
        options_path.write_text("\n".join(lines) + "\n", encoding="utf-8")
        return

    updated: list[str] = []
    seen: set[str] = set()
    for raw in options_path.read_text(encoding="utf-8").splitlines():
        if ":" in raw:
            key, _ = raw.split(":", 1)
            if key in ENFORCED_OPTIONS:
                if key not in seen:
                    updated.append(f"{key}:{ENFORCED_OPTIONS[key]}")
                    seen.add(key)
                continue
        updated.append(raw)
    for key, value in ENFORCED_OPTIONS.items():
        if key not in seen:
            updated.append(f"{key}:{value}")
    options_path.write_text("\n".join(updated) + "\n", encoding="utf-8")


# Minimal uncompressed NBT encoder/decoder for Minecraft servers.dat (TAG_Compound -> TAG_List("servers")).
def _read_str(buf: bytes, pos: int) -> tuple[str, int]:
    (length,) = struct.unpack_from(">H", buf, pos)
    pos += 2
    return buf[pos : pos + length].decode("utf-8"), pos + length


def _read_payload(tag_type: int, buf: bytes, pos: int) -> tuple[object, int]:
    if tag_type == 1:  # Byte
        return struct.unpack_from(">b", buf, pos)[0], pos + 1
    if tag_type == 2:  # Short
        return struct.unpack_from(">h", buf, pos)[0], pos + 2
    if tag_type == 3:  # Int
        return struct.unpack_from(">i", buf, pos)[0], pos + 4
    if tag_type == 4:  # Long
        return struct.unpack_from(">q", buf, pos)[0], pos + 8
    if tag_type == 5:  # Float
        return struct.unpack_from(">f", buf, pos)[0], pos + 4
    if tag_type == 6:  # Double
        return struct.unpack_from(">d", buf, pos)[0], pos + 8
    if tag_type == 7:  # ByteArray
        (n,) = struct.unpack_from(">i", buf, pos)
        return buf[pos + 4 : pos + 4 + n], pos + 4 + n
    if tag_type == 8:  # String
        return _read_str(buf, pos)
    if tag_type == 9:  # List
        elem_type = buf[pos]
        (n,) = struct.unpack_from(">i", buf, pos + 1)
        pos += 5
        items = []
        for _ in range(n):
            val, pos = _read_payload(elem_type, buf, pos)
            items.append(val)
        return (elem_type, items), pos
    if tag_type == 10:  # Compound
        result: dict[str, tuple[int, object]] = {}
        while pos < len(buf):
            child_type = buf[pos]
            pos += 1
            if child_type == 0:
                break
            name, pos = _read_str(buf, pos)
            val, pos = _read_payload(child_type, buf, pos)
            result[name] = (child_type, val)
        return result, pos
    if tag_type == 11:  # IntArray
        (n,) = struct.unpack_from(">i", buf, pos)
        pos += 4
        return list(struct.unpack_from(f">{n}i", buf, pos)), pos + 4 * n
    if tag_type == 12:  # LongArray
        (n,) = struct.unpack_from(">i", buf, pos)
        pos += 4
        return list(struct.unpack_from(f">{n}q", buf, pos)), pos + 8 * n
    raise ValueError(f"Unsupported NBT tag type: {tag_type}")


def _write_str(out: bytearray, text: str) -> None:
    encoded = text.encode("utf-8")
    out.extend(struct.pack(">H", len(encoded)))
    out.extend(encoded)


def _write_payload(out: bytearray, tag_type: int, value: object) -> None:
    if tag_type == 1:
        out.extend(struct.pack(">b", int(value)))
    elif tag_type == 2:
        out.extend(struct.pack(">h", int(value)))
    elif tag_type == 3:
        out.extend(struct.pack(">i", int(value)))
    elif tag_type == 4:
        out.extend(struct.pack(">q", int(value)))
    elif tag_type == 5:
        out.extend(struct.pack(">f", float(value)))
    elif tag_type == 6:
        out.extend(struct.pack(">d", float(value)))
    elif tag_type == 7:
        data = bytes(value)
        out.extend(struct.pack(">i", len(data)))
        out.extend(data)
    elif tag_type == 8:
        _write_str(out, str(value))
    elif tag_type == 9:
        elem_type, items = value
        out.append(elem_type)
        out.extend(struct.pack(">i", len(items)))
        for item in items:
            _write_payload(out, elem_type, item)
    elif tag_type == 10:
        for name, (child_type, child_val) in value.items():
            out.append(child_type)
            _write_str(out, name)
            _write_payload(out, child_type, child_val)
        out.append(0)
    elif tag_type == 11:
        out.extend(struct.pack(f">i{len(value)}i", len(value), *value))
    elif tag_type == 12:
        out.extend(struct.pack(f">i{len(value)}q", len(value), *value))
    else:
        raise ValueError(f"Unsupported NBT tag type: {tag_type}")


def ensure_local_server_entry(run_dir: Path, port: int, name: str = "MYRIAD Local Test") -> None:
    """Ensure servers.dat contains an unhidden loopback entry for 127.0.0.1:<port>."""
    target_ip = f"127.0.0.1:{port}"
    servers_path = run_dir / "servers.dat"
    root_compound: dict[str, tuple[int, object]] = {}
    entries: list[dict[str, tuple[int, object]]] = []

    if servers_path.exists():
        raw = servers_path.read_bytes()
        if not raw or raw[0] != 10:
            raise SystemExit(f"Unrecognized server list, leaving {servers_path} untouched")
        try:
            _, pos = _read_str(raw, 1)
            parsed, _ = _read_payload(10, raw, pos)
            if isinstance(parsed, dict):
                root_compound = parsed
                existing = parsed.get("servers")
                if existing and existing[0] == 9:
                    elem_type, items = existing[1]
                    if elem_type == 10 and isinstance(items, list):
                        entries = [item for item in items if isinstance(item, dict)]
        except Exception as exc:
            raise SystemExit(f"Cannot read {servers_path}: {exc}") from exc

    matched = False
    for index, entry in enumerate(entries):
        ip_field = entry.get("ip")
        if ip_field and ip_field[0] == 8 and ip_field[1] == target_ip:
            entry["hidden"] = (1, 0)
            if "name" not in entry:
                entry["name"] = (8, name)
            # session.worlds exposes opaque IDs in visible server order.
            entries.insert(0, entries.pop(index))
            matched = True
            break

    if not matched:
        entries.insert(
            0,
            {
                "hidden": (1, 0),
                "ip": (8, target_ip),
                "name": (8, name),
            },
        )

    root_compound["servers"] = (9, (10, entries))
    out = bytearray([10, 0, 0])
    _write_payload(out, 10, root_compound)
    servers_path.write_bytes(bytes(out))


def mod_metadata(path: Path) -> dict:
    with zipfile.ZipFile(path) as archive:
        return json.loads(archive.read("fabric.mod.json"))


def mixin_names(metadata: dict) -> set[str]:
    return {item if isinstance(item, str) else item["config"] for item in metadata.get("mixins", [])}


def stage_mods(run: Path, bridge: Path, installation: dict) -> None:
    """Leave the user's mods untouched. Fabric only scans the two staged JARs."""
    build = ROOT / "build/mcpfabric-adapter"
    adapter = build / "myriad-acceptance-fabric26.3.jar"
    expected = json.loads((ROOT / "tools/mcpfabric/client-adapter/resources/fabric.mod.json").read_text(encoding="utf-8"))
    if not adapter.is_file() or mod_metadata(adapter) != expected:
        raise SystemExit(f"Missing or stale adapter {adapter}. Rebuild without --skip-prepare.")
    project = json.loads((ROOT / "src/main/resources/fabric.mod.json").read_text(encoding="utf-8"))
    known_ids = {"myriad", project["id"], "mcpfabric", expected["id"]}
    known_mixins = mixin_names(project) | mixin_names(expected) | mixin_names(mod_metadata(bridge))
    for path in sorted((run / "mods").glob("*.jar")):
        if path.resolve() == bridge:
            continue
        try:
            metadata = mod_metadata(path)
            mod_id = metadata["id"]
            overlap = sorted(known_mixins & mixin_names(metadata))
            if mod_id in known_ids or overlap:
                print(f"Isolated {path}: id={mod_id} version={metadata.get('version')} mixins={overlap}", flush=True)
        except (OSError, KeyError, ValueError, TypeError, zipfile.BadZipFile) as exc:
            print(f"Isolated unreadable mod {path}: {exc}", flush=True)

    mods = build / "mods"
    mods.mkdir(parents=True, exist_ok=True)
    files = {f"mcpfabric-{installation['mod_version']}.jar": bridge, adapter.name: adapter}
    extras = [str(p) for p in mods.iterdir() if p.name not in files or p.is_symlink()]
    if mods.is_symlink() or extras:
        raise SystemExit(f"Unexpected entries in isolated directory {mods}: {extras}")
    for name, src in files.items():
        target = mods / name
        if not target.is_file() or target.read_bytes() != src.read_bytes():
            tmp = build / (uuid.uuid4().hex + ".tmp")
            shutil.copy2(src, tmp)
            tmp.replace(target)


def set_bridge_port(run: Path, port: int, *, expected: int | None = None):
    """Change only the port of a private bridge config, preserving authentication."""
    config = run / "config/mcpfabric.config.json"
    if not config.exists():
        return
    data = json.loads(config.read_text(encoding="utf-8"))
    if data.get("port") == port or (expected is not None and data.get("port") != expected):
        return
    if data.get("host") != "127.0.0.1" or data.get("requireAuth") is not True or config.is_symlink():
        raise RuntimeError(f"Refusing to update external or unprotected config: {config}")
    data["port"] = port
    with tempfile.NamedTemporaryFile(dir=config.parent, delete=False, mode="w", encoding="utf-8") as tmp:
        json.dump(data, tmp, indent=2)
    path = Path(tmp.name)
    try:
        path.replace(config)
    finally:
        path.unlink(missing_ok=True)


def prepare_client(role: str, source: str | Path, server_port: int | None = DEFAULT_SERVER_PORT,
                   *, bridge_port: int | None = None) -> Path:
    if role not in ("pilot", "observer"):
        raise SystemExit("Role must be pilot or observer")
    bridge = Path(source).resolve()
    installation = json.loads((ROOT / "tools/mcpfabric/installation.json").read_text(encoding="utf-8"))
    if (
        bridge.stat().st_size != installation["mod_size"]
        or hashlib.sha512(bridge.read_bytes()).hexdigest() != installation["mod_sha512"]
    ):
        raise SystemExit("MCPFabric artifact does not match the verified Fabric 26.3 release")
    with zipfile.ZipFile(bridge) as archive:
        if archive.testzip() is not None:
            raise SystemExit("MCPFabric ZIP is corrupt")

    run = ROOT / ("run-fabric-client" if role == "pilot" else "run-fabric-observer")
    stage_mods(run, bridge, installation)
    (run / "config").mkdir(parents=True, exist_ok=True)

    config = run / "config/mcpfabric.config.json"
    if not config.exists():
        config.write_text(
            json.dumps(
                {
                    "host": "127.0.0.1",
                    "port": BRIDGE_PORTS[role],
                    "requireAuth": True,
                    "token": uuid.uuid4().hex,
                    "readToken": uuid.uuid4().hex,
                    "worldIdKey": uuid.uuid4().hex,
                    "writeDiscoveryFile": False,
                    "auditLog": True,
                    "enableWorldWrite": False,
                    "enableCommands": True,
                    "enablePlayerControl": True,
                    "enableVision": True,
                    "enableUiControl": True,
                    "enableSupervisedControl": False,
                    "requireApproval": [],
                },
                indent=2,
            ),
            encoding="utf-8",
        )
        config.chmod(0o600)

    if bridge_port is not None:
        set_bridge_port(run, bridge_port)
    ensure_client_options(run)
    if server_port is not None:
        ensure_local_server_entry(run, server_port)

    return run


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("role", choices=("pilot", "observer"))
    parser.add_argument("source", help="Path to verified mcpfabric-0.10.0+26.3.jar")
    parser.add_argument(
        "--server-port",
        type=int,
        default=DEFAULT_SERVER_PORT,
        help=f"Loopback test server port to register unhidden in servers.dat (default: {DEFAULT_SERVER_PORT})",
    )
    parser.add_argument(
        "--no-server-entry",
        action="store_true",
        help="Do not modify servers.dat",
    )
    args = parser.parse_args()
    run = prepare_client(args.role, args.source, None if args.no_server_entry else args.server_port)
    print(f"Prepared isolated {args.role}: {run}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
