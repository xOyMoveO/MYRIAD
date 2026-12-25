"""Verify the persistent resource store before launching without the download task."""

import hashlib
import json
import os
from pathlib import Path


def known_index(index, installation):
    """The same Minecraft release can have multiple published asset index revisions."""
    digest = hashlib.sha1(index.read_bytes()).hexdigest()
    return digest == installation["asset_index_sha1"] or digest in installation.get("additional_asset_index_sha1", ())


def resource_store(link, installation, windows):
    """Prefer a configured or already populated store. Never replace an unrelated Loom directory."""
    configured = os.environ.get("MYRIAD_ASSETS_DIR")
    if configured:
        return Path(configured).expanduser()
    shared = Path.home() / ".local/share/minecraft/assets"
    if not windows:
        return shared
    candidates = [link, shared]
    if os.environ.get("APPDATA"):
        candidates.append(Path(os.environ["APPDATA"]) / ".minecraft/assets")
    for store in candidates:
        for key in ("asset_index", "loom_asset_index"):
            index = store / "indexes" / (installation[key] + ".json")
            if index.is_file() and known_index(index, installation):
                return store
    raise RuntimeError("No matching Minecraft asset index. Set MYRIAD_ASSETS_DIR to an existing assets directory.")


def attach_store(link, store):
    link.parent.mkdir(parents=True, exist_ok=True)
    if link.exists() or link.is_symlink():
        if link.resolve() != store.resolve():
            raise RuntimeError(f"Loom assets points to a different store: {link}. Reconcile it before launching.")
        return
    try:
        link.symlink_to(store.resolve(), target_is_directory=True)
    except OSError as exc:
        if os.name != "nt" or getattr(exc, "winerror", None) != 1314:
            raise
        # Local directory junctions work without Windows' symbolic-link privilege.
        import _winapi
        _winapi.CreateJunction(str(store.resolve()), str(link.absolute()))


def prepare():
    root = Path(__file__).resolve().parents[2]
    installation = json.loads((root / "tools/mcpfabric/installation.json").read_text(encoding="utf-8"))
    gradle_home = Path(os.environ.get("GRADLE_USER_HOME", Path.home() / ".gradle"))
    link = gradle_home / "caches/fabric-loom/assets"
    store = resource_store(link, installation, os.name == "nt")
    index_id = installation["asset_index"]
    index_file = store / "indexes" / f"{index_id}.json"
    if not index_file.is_file() and os.name == "nt":
        index_file = store / "indexes" / (installation["loom_asset_index"] + ".json")
    if not index_file.is_file():
        raise RuntimeError(f"Shared resources not found: {index_file}. Locate existing resources before downloading.")
    if not known_index(index_file, installation):
        raise RuntimeError(f"Resource index does not match this client: {index_file}. Download was not started.")

    objects = json.loads(index_file.read_text(encoding="utf-8"))["objects"]
    invalid = []
    for name, entry in objects.items():
        resource = store / "objects" / entry["hash"][:2] / entry["hash"]
        if not resource.is_file() or resource.stat().st_size != entry["size"]:
            invalid.append(name)
            continue
        with resource.open("rb") as stream:
            if hashlib.file_digest(stream, "sha1").hexdigest() != entry["hash"]:
                invalid.append(name)
    if invalid:
        raise RuntimeError(f"{len(invalid)} resources missing or corrupt: {invalid[:8]}. Restore only these files.")

    attach_store(link, store)

    # Loom uses a version-prefixed ID; both names refer to the same verified index.
    alias = store / "indexes" / f"{installation['loom_asset_index']}.json"
    if alias.exists():
        if alias.read_bytes() != index_file.read_bytes():
            raise RuntimeError(f"Loom resource index alias differs: {alias}")
    else:
        alias.write_bytes(index_file.read_bytes())
    print(f"Verified {len(objects)} shared Minecraft resources; resource download is skipped: {store}")


if __name__ == "__main__":
    try:
        prepare()
    except (OSError, ValueError, KeyError, RuntimeError) as error:
        raise SystemExit(str(error))
