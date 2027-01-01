"""Prepare a fresh isolated Realmfall GameTest from the packaged CF-1 addon.

Uses the same nbtlib environment as tools/arena-check/prepare_ai_map.py.
"""
from pathlib import Path
import json
import sys
import tempfile
import zipfile

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "tools/arena-check"))
import prepare_ai_map as importer


def prepare():
    with tempfile.TemporaryDirectory() as tmp:
        source = Path(tmp)
        with zipfile.ZipFile(ROOT / "maps/cloudforge/arena.zip") as archive:
            for info in archive.infolist():
                name = Path(info.filename)
                if name.parent == Path("dimensions/myriad/arena_3v3/region") and name.suffix == ".mca":
                    rel = importer.REGION / name.name
                elif name.parent == Path("myriad_arenas/cloudforge") and name.stem in importer.CONFIGS:
                    rel = importer.ARENA / (name.stem + ".json")
                else:
                    raise ValueError(info.filename)
                path = source / rel
                path.parent.mkdir(parents=True, exist_ok=True)
                with path.open("xb") as out:
                    out.write(archive.read(info))
        return importer.prepare(source, inspect=False)


if __name__ == "__main__":
    print(json.dumps(prepare()))
