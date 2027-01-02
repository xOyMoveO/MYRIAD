# /// script
# dependencies = ["numpy", "soundfile>=0.13"]
# ///
"""Export the interface suite from lossless masters; --check verifies the installed files."""
from __future__ import annotations

import argparse
import array
import json
import math
import re
import sys
import subprocess
import tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
SOURCE = ROOT / "art_source/interface-audio"
ASSETS = ROOT / "src/main/resources/assets/myriad"
DEST = ASSETS / "sounds/interface"
RATE = 48_000
MUSIC_COMPRESSION = 0.7
VOICE_COMPRESSION = 0.8
SFX_COMPRESSION = 0.65
CHUNK_FRAMES = 65_536


def decode(path: Path, channels: int, filters: str = "anull") -> array.array:
    result = subprocess.run(["ffmpeg", "-v", "error", "-nostdin", "-i", path, "-af", filters, "-ar", str(RATE),
                             "-ac", str(channels), "-f", "f32le", "-"], check=True, stdout=subprocess.PIPE)
    values = array.array("f")
    values.frombytes(result.stdout)
    return values


def match_dialogue(samples: array.array, takes: list[dict]) -> None:
    """Keep a quiet reply within 2 dB of the louder partner before the common peak cap."""
    import numpy as np
    pcm = np.frombuffer(samples, dtype="f4")
    offset = takes[0]["start_sample"]
    turns = [pcm[t["start_sample"] - offset:t["end_sample"] - offset] for t in takes]
    levels = [np.sqrt(np.mean(turn ** 2)) for turn in turns]
    floor = max(levels) * 10 ** (-2 / 20)
    for turn, level in zip(turns, levels):
        turn *= max(1, floor / level)


def export(
    source: str,
    cuts: list[float],
    path: Path,
    channels: int,
    takes: list[dict] | None = None,
    compression_level: float = SFX_COMPRESSION,
) -> None:
    start, end, attack, release = cuts
    filters = (f"atrim={start}:{end},asetpts=PTS-STARTPTS,afade=t=in:d={attack},"
               f"afade=t=out:st={end - start - release:.6f}:d={release}")
    samples = decode(SOURCE / (source + ".flac"), channels, filters)
    if takes and len(takes) > 1:
        match_dialogue(samples, takes)
    peak = max(map(abs, samples))
    rms = math.sqrt(sum(v * v for v in samples) / len(samples))
    target = -21 if channels == 2 else -18
    gain = min(0.72 / peak, 10 ** (target / 20) / rms)
    import numpy as np
    import soundfile as sf
    audio = np.ascontiguousarray(np.frombuffer(samples, dtype="f4").reshape(-1, channels) * gain, dtype="f4")
    with sf.SoundFile(str(path), mode="w", samplerate=RATE, channels=channels,
                      format="OGG", subtype="VORBIS", compression_level=compression_level) as stream:
        for offset in range(0, len(audio), CHUNK_FRAMES):
            stream.write(audio[offset:offset + CHUNK_FRAMES])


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
    print(f"{path.relative_to(ASSETS / 'sounds').as_posix():<54} {length:>6.3f}s  peak={peak:.3f}  RMS={20 * math.log10(rms):.1f} dBFS")


# Extra registered dialogue outside the Astral interface. Device chirps, tones and alarms are effects.
EXTRA = {
    "jie": "select pass miss harvest alone",
    "qinuo": "angle zero expensive full air three",
    "huzuo": "debut to_wei to_zuo double danger fallen_zuo fallen_wei reunion finale qinuo yinzhe",
    "rivet": "callout_anchor_ready callout_crush_ready callout_fortified callout_protocol",
}
WINDOW = {"select": 2.6, "lock": 3.1, "mvp": 3.8}  # AudioPolicy.Cue
ENGLISH = "dialogue_en/"


def voice_edits(definitions: dict):
    sys.path.insert(0, str(ROOT / "tools/fabric"))
    from hero_index import roster

    sheets = {p.stem: p for p in (SOURCE / "voices").glob("*.json")}
    assert sheets.keys() == roster().keys(), "voice reels and roster differ"
    translations = {lang: json.loads((ASSETS / "lang" / f"{lang}.json").read_text(encoding="utf-8"))
                    for lang in ("zh_cn", "en_us")}
    ids = set()
    expected = set()
    for role, sheet in sorted(sheets.items()):
        doc = json.loads(sheet.read_text(encoding="utf-8"))
        cast = doc["speakers"]
        assert set(cast) == ({role, "huwei"} if role == "huzuo" else {role}), role
        for speaker in cast.values():
            voice = speaker["voice_id"]
            assert voice and voice not in ids, role
            ids.add(voice)
        group = "opera" if role == "huzuo" else role
        events = {f"voice_{role}_{action}": f"interface/voice_{role}_{action}" for action in WINDOW}
        events.update({f"{group}_{cue}": f"{group}/{cue}" for cue in EXTRA.get(role, "").split()})
        for lang, prefix in (("zh_cn", ""), ("en_us", ENGLISH)):
            assert set(doc["clips"][lang]) == set(events), (role, lang)
            for event, base in events.items():
                key = prefix + event
                expected.add(key)
                entry = definitions[key]
                if prefix:
                    assert entry.get("subtitle") == definitions[event].get("subtitle"), key
                sound, = entry["sounds"]
                ref = sound if isinstance(sound, str) else sound["name"]
                if isinstance(sound, dict):
                    assert not sound.get("stream", False), key
                assert ref == "myriad:" + prefix + base, key
                clip = doc["clips"][lang][event]
                cuts = clip["cuts"]
                if event.startswith("voice_"):
                    subtitle = translations[lang]["voice.myriad." + event[6:]].split(" · ")[1]
                    assert cuts[1] - cuts[0] <= WINDOW[event.rsplit("_", 1)[1]], key
                else:
                    subtitle = translations[lang][entry["subtitle"]]
                    if role == "rivet":
                        subtitle = subtitle.split("：" if lang == "zh_cn" else ": ")[1].rstrip(".")
                lines = []
                cursor = round(cuts[0] * RATE)
                for take in clip["takes"]:
                    assert cursor <= take["start_sample"] < take["end_sample"], key
                    cursor = take["end_sample"]
                    assert take["speaker"] in cast and take["instruction"], key
                    lines.append(re.sub(r"\[[a-z ]+\]", "", take["text"]))
                assert cursor == round(cuts[1] * RATE), key
                spoken = " ".join(lines).replace("’", "'")
                if role == "rivet" and event.startswith("rivet_"):
                    spoken = spoken.rstrip(".")
                assert spoken == subtitle.replace("’", "'"), (key, spoken, subtitle)
                yield f"voices/{role}", clip, ASSETS / "sounds" / (prefix + base + ".ogg")
    assert {key for key in definitions if key.startswith(ENGLISH) and not key in announcer_keys()} == {
        key for key in expected if key.startswith(ENGLISH)}, "unexpected localized voice"


def announcer_keys():
    return {ENGLISH + "voice_" + name for name in (
        "opening three two one start first kill loss double triple quadra penta shutdown wipe wiped "
        "tower fall push crystal vein vein_lost crab azure vermilion gale guard victory defeat draw "
        "second rematch pause resume").split()}


def announcer_edits(definitions: dict):
    manifest = json.loads((SOURCE / "announcer.json").read_text(encoding="utf-8"))
    duel = json.loads((SOURCE / "duel_voice.json").read_text(encoding="utf-8"))
    for field in ("model", "region", "sample_rate", "speakers"):
        assert manifest[field] == duel[field], field
    cursor = 0
    for lang, prefix in (("zh_cn", ""), ("en_us", ENGLISH)):
        labels = json.loads((ASSETS / "lang" / (lang + ".json")).read_text(encoding="utf-8"))
        clips = manifest["clips"][lang]
        assert {ENGLISH + event for event in clips} == announcer_keys()
        for event, clip in clips.items():
            name = event.removeprefix("voice_")
            key = "voice.myriad." + name
            path = prefix + "announcement/" + name
            assert definitions[prefix + event] == {"subtitle": key, "sounds": ["myriad:" + path]}, event
            take, = clip["takes"]
            assert take["speaker"] == "duel_announcer" and take["text"] == labels[key], event
            assert take["language_hints"] == [lang[:2]] and take["instruction"]
            start, end, _, _ = clip["cuts"]
            assert 0 < end - start <= (.85 if name in ("three", "two", "one") else 3.1), event
            assert round(start * RATE) == cursor == take["start_sample"] and round(end * RATE) == take["end_sample"]
            cursor = take["end_sample"]
            yield "announcer", clip, ASSETS / "sounds" / (path + ".ogg")


def duel_voice_edits(definitions: dict):
    """Check a single dedicated arena voice for both languages, distinct from the playable cast."""
    manifest = json.loads((SOURCE / "duel_voice.json").read_text(encoding="utf-8"))
    assert manifest["model"] == "qwen-audio-3.1-tts-plus" and manifest["sample_rate"] == RATE
    assert set(manifest["speakers"]) == {"duel_announcer"}
    voice = manifest["speakers"]["duel_announcer"]
    assert voice["prefix"] == "myrxingyi" and voice["voice_id"].startswith(manifest["model"] + "-vd-myrxingyi-")
    for sheet in (SOURCE / "voices").glob("*.json"):
        cast = json.loads(sheet.read_text(encoding="utf-8"))["speakers"]
        assert all(c["voice_id"] != voice["voice_id"] for c in cast.values()), "Arena voice must be distinct"
    expected = set()
    cursor = 0
    for lang, prefix in (("zh_cn", "zh"), ("en_us", "en")):
        labels = json.loads((ASSETS / "lang" / (lang + ".json")).read_text(encoding="utf-8"))
        clips = manifest["clips"][lang]
        assert len(clips) == 13
        for event, clip in clips.items():
            assert event.startswith("duel_" + prefix + "_"), event
            name = event.removeprefix("duel_")
            cue = name.removeprefix(prefix + "_")
            key = "myriad.duel.voice." + cue
            assert definitions[event]["sounds"] == ["myriad:duel/" + name]
            assert definitions[event]["subtitle"] == key, event
            take, = clip["takes"]
            assert take["speaker"] == "duel_announcer" and take["text"] == labels[key], event
            start, end, _, _ = clip["cuts"]
            assert 0 < end - start <= 53 / 20, event
            assert round(start * RATE) == cursor == take["start_sample"] and round(end * RATE) == take["end_sample"]
            cursor = take["end_sample"]
            expected.add(cue)
            yield "duel_voice", clip, ASSETS / "sounds" / "duel" / (name + ".ogg")
    assert len(expected) == 13, "Duel annunciations differ between languages"


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--check", action="store_true", help="read-only, verify manifest, event map and audio")
    parser.add_argument("--voices-only", action="store_true", help="leave music and interface effects untouched")
    args = parser.parse_args()
    definitions = json.loads((ASSETS / "sounds.json").read_text(encoding="utf-8"))
    if not args.check:
        DEST.mkdir(parents=True, exist_ok=True)
    files = set()
    reels = [
        ("music", "bgm_astral_", 2, MUSIC_COMPRESSION),
        ("sfx", "ui_astral_", 1, SFX_COMPRESSION),
        ("heart", "ui_astral_", 1, SFX_COMPRESSION),
    ]
    voices = [*voice_edits(definitions), *duel_voice_edits(definitions), *announcer_edits(definitions)]
    for source, clip, path in voices:
        cuts = clip["cuts"]
        if not args.check:
            path.parent.mkdir(parents=True, exist_ok=True)
            export(source, cuts, path, 1, clip["takes"], VOICE_COMPRESSION)
        verify(path, 1, cuts[1] - cuts[0])
        files.add(path)
    for source, prefix, channels, compression_level in reels:
        edits = json.loads((SOURCE / (source + ".json")).read_text(encoding="utf-8"))["clips"]
        for name, cuts in edits.items():
            event = prefix + name
            path = DEST / (event + ".ogg")
            files.add(path)
            if not args.check and not args.voices_only:
                export(source, cuts, path, channels, compression_level=compression_level)
            verify(path, channels, cuts[1] - cuts[0])
            sound = definitions[event]["sounds"][0]
            assert sound["name"] == "myriad:interface/" + event and sound.get("stream", False) == (channels == 2)
    assert {p for p in files if p.parent == DEST} == set(DEST.glob("*.ogg")), "unlisted interface audio"
    localized = ASSETS / "sounds" / ENGLISH
    assert {p for p in files if localized in p.parents} == set(localized.rglob("*.ogg"))
    print(f"{len(voices)} localized voice files")
    print(f"{len(files)} Ogg files checked")
    if args.check:
        classes = ROOT / "src/main/java/com/myriad/client/audio"
        with tempfile.TemporaryDirectory() as tmp:
            subprocess.run(["javac", "-d", tmp, classes / "AudioPolicy.java", classes / "MusicSequence.java",
                            Path(__file__).with_name("InterfaceAudioChecks.java")], check=True)
            subprocess.run(["java", "-cp", tmp, "com.myriad.client.audio.InterfaceAudioChecks"], check=True)


if __name__ == "__main__":
    main()
