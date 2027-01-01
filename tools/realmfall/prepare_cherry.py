"""Isolate the shipped Cherry frontline for a fresh Realmfall run. No player or level data."""
from pathlib import Path
import hashlib
import json
import shutil
import sys
import tempfile
import zipfile

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "tools/arena-check"))
import prepare_ai_map as importer


def prepare():
    package = ROOT / "maps/duel-arena"
    release = json.loads((package / "release.json").read_bytes())
    expected = release["frontline"]
    files = [importer.ARENA / (name + ".json") for name in importer.CONFIGS]
    for entry in expected["regions"]:
        path = Path(entry)
        if path.parent != importer.REGION or path.suffix != ".mca":
            raise ValueError(entry)
        files.append(path)
    with tempfile.TemporaryDirectory() as tmp, (package / "star-dome-3v3-1v1.zip").open("rb") as bundle:
        source = Path(tmp)
        if hashlib.file_digest(bundle,"sha256").hexdigest() != release["zipSha256"]:
            raise ValueError("Cherry release ZIP mismatch")
        with zipfile.ZipFile(bundle) as archive:
            for rel in files:
                path = source / rel
                path.parent.mkdir(parents=True, exist_ok=True)
                with archive.open(release["world"] + "/" + rel.as_posix()) as data, path.open("xb") as out:
                    shutil.copyfileobj(data, out)
        result = importer.prepare(source, inspect=False)
        for key in ("mapSha256", "scenarioId", "tempo", "chunkCount"):
            if expected[key] != result[key]:
                raise ValueError("Cherry frontline mismatch " + key)
        return result


if __name__ == "__main__":
    print(json.dumps(prepare()))
