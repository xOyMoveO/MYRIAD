# /// script
# dependencies = ["numpy", "soundfile>=0.13"]
# ///
"""Export the interface suite from lossless masters; --check verifies the installed files."""
from __future__ import annotations

import argparse
import array
import json
import math
import subprocess
import tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
SOURCE = ROOT / "art_source/interface-audio"
ASSETS = ROOT / "src/main/resources/assets/myriad"
DEST = ASSETS / "sounds/interface"
RATE = 48_000


def decode(path: Path, channels: int, filters: str = "anull") -> array.array:
    result = subprocess.run(["ffmpeg", "-v", "error", "-nostdin", "-i", path, "-af", filters, "-ar", str(RATE),
                             "-ac", str(channels), "-f", "f32le", "-"], check=True, stdout=subprocess.PIPE)
    values = array.array("f")
    values.frombytes(result.stdout)
    return values


def export(source: str, cuts: list[float], path: Path, channels: int) -> None:
    start, end, attack, release = cuts
    filters = (f"atrim={start}:{end},asetpts=PTS-STARTPTS,afade=t=in:d={attack},"
               f"afade=t=out:st={end - start - release:.6f}:d={release}")
    samples = decode(SOURCE / (source + ".flac"), channels, filters)
    peak = max(map(abs, samples))
    rms = math.sqrt(sum(v * v for v in samples) / len(samples))
    target = -21 if channels == 2 else -18
    gain = min(0.72 / peak, 10 ** (target / 20) / rms)
    import numpy as np
    import soundfile as sf
    audio = np.frombuffer(samples, dtype="f4").reshape(-1, channels) * gain
    sf.write(path, audio, RATE, format="OGG", subtype="VORBIS", compression_level=0.5)


def verify(path: Path, channels: int, duration: float) -> None:
    stream = json.loads(subprocess.check_output(["ffprobe", "-v", "error", "-show_streams", "-of", "json",
                                                path]))["streams"][0]
    assert stream["codec_name"] == "vorbis" and int(stream["sample_rate"]) == RATE, path
    assert int(stream["channels"]) == channels, path
    samples = decode(path, channels)
    peak = max(map(abs, samples))
    rms = math.sqrt(sum(v * v for v in samples) / len(samples))
    length = float(stream["duration"])
    # FFmpeg can return up to one additional Vorbis block when finishing a short click.
    assert abs(len(samples) / channels - length * RATE) < 2048
    assert abs(length - duration) < 0.01 and 0.01 < rms and peak < 0.96, (path, length, rms, peak)
    assert max(abs(samples[0]), abs(samples[-1])) < 0.01, path
    print(f"{path.stem:<28} {length:>6.3f}s  peak={peak:.3f}  RMS={20 * math.log10(rms):.1f} dBFS")


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--check", action="store_true", help="read-only, verify manifest, event map and audio")
    args = parser.parse_args()
    definitions = json.loads((ASSETS / "sounds.json").read_text(encoding="utf-8"))
    if not args.check:
        DEST.mkdir(parents=True, exist_ok=True)
    files = set()
    reels = [("music", "bgm_astral_", 2), ("sfx", "ui_astral_", 1), ("heart", "ui_astral_", 1)]
    reels.extend((f"voices/{p.stem}", f"voice_{p.stem}_", 1)
                 for p in sorted((SOURCE / "voices").glob("*.json")))
    for source, prefix, channels in reels:
        edits = json.loads((SOURCE / (source + ".json")).read_text(encoding="utf-8"))["clips"]
        for name, cuts in edits.items():
            event = prefix + name
            path = DEST / (event + ".ogg")
            files.add(path)
            if not args.check:
                export(source, cuts, path, channels)
            verify(path, channels, cuts[1] - cuts[0])
            sound = definitions[event]["sounds"][0]
            assert sound["name"] == "myriad:interface/" + event and sound.get("stream", False) == (channels == 2)
    assert files == set(DEST.glob("*.ogg")), "unlisted interface audio"
    print(f"{len(files)} Ogg files checked")
    if args.check:
        classes = ROOT / "src/main/java/com/myriad/client/audio"
        with tempfile.TemporaryDirectory() as tmp:
            subprocess.run(["javac", "-d", tmp, classes / "AudioPolicy.java", classes / "MusicSequence.java",
                            Path(__file__).with_name("InterfaceAudioChecks.java")], check=True)
            subprocess.run(["java", "-cp", tmp, "com.myriad.client.audio.InterfaceAudioChecks"], check=True)


if __name__ == "__main__":
    main()
