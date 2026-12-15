"""Synthesize and decode-check Sulan's mono one-shot sound bank (porcelain, wind cut, cloth, skills)."""

import json
import subprocess
from pathlib import Path
import numpy as np

ASSETS = Path(__file__).resolve().parents[2] / "src/main/resources/assets/myriad"
OUT = ASSETS / "sounds/skill/sulan"
RATE = 44100

# (cue, seconds, base_freq, sweep, wind_amt, porcelain_amt, smooth_win, low_body)
BANK = [
    # #233 core: three-hit swings, hit contact, porcelain reassembly/peel, cloth, inspect
    ("swing1", 0.19, 390, 0.55, 0.85, 0.25, 6, 0.10),
    ("swing2", 0.20, 460, -0.35, 0.88, 0.28, 5, 0.08),
    ("swing3", 0.24, 340, 0.68, 0.96, 0.34, 7, 0.16),
    ("hit", 0.17, 780, -0.42, 0.40, 0.85, 3, 0.22),
    ("porcelain_snap", 0.22, 1680, 0.04, 0.12, 1.00, 3, 0.05),
    ("porcelain_peel", 0.21, 1420, 0.22, 0.30, 0.82, 4, 0.04),
    ("cloth", 0.22, 520, -0.55, 1.05, 0.04, 5, 0.06),
    ("inspect", 0.42, 1320, 0.16, 0.45, 0.92, 4, 0.06),
    # #234 Wind Eye & W Spirit Wind Blade
    ("eye_form", 0.32, 1040, 0.28, 0.55, 0.72, 6, 0.10),
    ("eye_fade", 0.34, 620, -0.48, 0.90, 0.12, 10, 0.04),
    ("eye_detonate", 0.36, 480, 0.72, 1.10, 0.78, 5, 0.35),
    ("throw", 0.24, 640, 0.48, 0.82, 0.58, 5, 0.10),
    # #235 Passives
    ("passive_return", 0.24, 1180, 0.36, 0.38, 0.88, 4, 0.06),
    # #236 Q three-stage dash (lighter/higher harmonic sheen across 1 -> 2 -> 3)
    ("dash1", 0.24, 320, 0.65, 1.05, 0.30, 7, 0.24),
    ("dash2", 0.23, 440, 0.72, 1.00, 0.48, 6, 0.18),
    ("dash3", 0.25, 580, 0.82, 0.95, 0.68, 5, 0.14),
    # #237 E-A Wind Wall
    ("wall_open", 0.38, 280, 0.44, 1.15, 0.52, 8, 0.30),
    ("wall_intercept_eye", 0.35, 1520, 0.12, 0.35, 1.05, 3, 0.16),
    ("wall_ripple", 0.20, 760, -0.35, 0.92, 0.38, 4, 0.10),
    # #238 E-B Returning Wind Blade
    ("return_throw", 0.27, 460, 0.56, 0.96, 0.48, 6, 0.14),
    ("return_boost", 0.32, 860, 0.68, 1.05, 0.85, 4, 0.16),
    ("return_catch", 0.22, 1560, -0.06, 0.25, 0.95, 3, 0.10),
    # #239 R-A Thousand Wind Dash
    ("ult_windup", 0.42, 340, 0.85, 0.95, 0.62, 7, 0.26),
    ("ult_turn", 0.26, 720, 0.74, 1.02, 0.78, 4, 0.20),
    ("ult_interrupt", 0.26, 480, -0.62, 0.75, 0.44, 5, 0.18),
    # #240 R-B Wind Domain
    ("domain_open", 0.54, 210, 0.52, 1.25, 0.54, 11, 0.45),
    ("domain_collapse", 0.62, 145, -0.36, 1.10, 0.70, 14, 0.78),
    # General HUD/input cue
    ("reject", 0.15, 310, -0.28, 0.35, 0.42, 4, 0.15),
]


def synth(params, seed: int) -> np.ndarray:
    cue, seconds, freq, sweep, wind_amt, porc_amt, smooth, low_body = params
    rng = np.random.default_rng(seed)
    n = round(seconds * RATE)
    t = np.arange(n) / RATE
    u = t / seconds

    pitch_jitter = rng.uniform(0.965, 1.035)
    f0 = freq * pitch_jitter
    phase = 2 * np.pi * f0 * t * (1 + sweep * u * 0.5)

    # Crisp wind body + ceramic/porcelain bell overtones (inharmonic ratios 1.0, 2.41, 3.92)
    porcelain = (
        np.sin(phase) * np.exp(-6.5 * u)
        + 0.44 * np.sin(phase * 2.41) * np.exp(-9.0 * u)
        + 0.22 * np.sin(phase * 3.92) * np.exp(-13.0 * u)
    )

    # Band-shaped air turbulence (subtract wide moving avg from narrow moving avg for breezy swoosh)
    raw_noise = rng.standard_normal(n)
    narrow = np.convolve(raw_noise, np.ones(smooth) / np.sqrt(smooth), "same")
    wide = np.convolve(raw_noise, np.ones(smooth * 5) / np.sqrt(smooth * 5), "same")
    breeze = (narrow - 0.65 * wide) * (0.45 + 0.55 * np.sin(np.pi * np.clip(u * 1.15, 0, 1))) * np.exp(-2.2 * u)

    # Low air-pressure thump for detonations / domain collapse / dashes
    sub_phase = 2 * np.pi * (f0 * 0.32) * t * (1 - 0.35 * u)
    low = np.sin(sub_phase) * np.exp(-4.8 * u)

    if cue == "domain_collapse":
        # Brief vacuum hush near u=0.18..0.28, then unified low-frequency convergence chord
        vacuum = 1.0 - 0.68 * np.exp(-((u - 0.22) / 0.07) ** 2)
        swell = np.clip((u - 0.24) / 0.14, 0, 1) * np.exp(-3.2 * np.maximum(0, u - 0.28))
        body = (0.35 * breeze * vacuum + low_body * np.sin(2 * np.pi * 112 * t) * swell
                + porc_amt * 0.65 * porcelain * (0.35 + swell))
    elif cue == "porcelain_snap":
        # Crisp double-click porcelain clink (two feathers locking in)
        t2 = np.maximum(0, t - 0.042)
        p2 = np.sin(2 * np.pi * f0 * 1.18 * t2) * np.exp(-26 * t2) * (t >= 0.042)
        body = porc_amt * (porcelain * np.exp(-10 * u) + 0.72 * p2) + wind_amt * breeze
    else:
        body = porc_amt * porcelain + wind_amt * breeze + low_body * low

    # Click-free fade-in and fade-out envelope
    env = np.minimum(t / 0.004, 1.0) * np.minimum(1.0, (1.0 - u) * 8.0)
    body *= env
    peak = float(np.max(np.abs(body)))
    if peak < 1e-6:
        raise ValueError(f"Silent cue: {cue}")
    return (0.64 * body / peak).astype("<f4")


def write_and_verify_ogg(dest: Path, samples: np.ndarray, name: str):
    try:
        import soundfile as sf  # type: ignore

        sf.write(str(dest), samples, RATE, format="OGG", subtype="VORBIS")
        assert dest.read_bytes()[:4] == b"OggS", f"not ogg {name}"
        decoded, sr = sf.read(str(dest), dtype="float32")
        assert sr == RATE and decoded.ndim == 1, f"expected mono {RATE}Hz for {name}"
    except ImportError:
        cmd = ["ffmpeg", "-loglevel", "error", "-y"]
        subprocess.run(
            cmd + ["-f", "f32le", "-ar", str(RATE), "-ac", "1", "-i", "-", "-c:a", "libvorbis", "-q:a", "5", str(dest)],
            input=samples.tobytes(),
            check=True,
        )
        assert dest.read_bytes()[:4] == b"OggS", f"not ogg {name}"
        raw = subprocess.check_output(cmd + ["-i", str(dest), "-f", "f32le", "-"])
        decoded = np.frombuffer(raw, dtype="<f4")
    assert abs(len(decoded) - len(samples)) <= 2048, f"len mismatch {name}: {len(decoded)} vs {len(samples)}"
    assert 0.08 < float(np.max(np.abs(decoded))) < 1.05, f"peak out of range {name}: {float(np.max(np.abs(decoded)))}"
    assert float(np.std(decoded)) > 0.01, f"rms too low {name}"
    assert float(np.std(decoded[-128:])) < 0.025, f"tail click {name}"


def main():
    OUT.mkdir(parents=True, exist_ok=True)
    sounds_path = ASSETS / "sounds.json"
    sounds = json.loads(sounds_path.read_text("utf-8"))
    for idx, row in enumerate(BANK):
        cue = row[0]
        variants = []
        for v in (1, 2):
            name = f"{cue}_{v}"
            dest = OUT / f"{name}.ogg"
            samples = synth(row, 23200 + idx * 10 + v)
            write_and_verify_ogg(dest, samples, name)
            variants.append(f"myriad:skill/sulan/{name}")
        sounds[f"sulan_{cue}"] = {"sounds": variants}
    sounds_path.write_text(json.dumps(sounds, ensure_ascii=False, indent=2) + "\n", encoding="utf-8", newline="\n")
    print(f"Synthesized and verified {len(BANK) * 2} mono OGG Vorbis cues for Sulan ({len(BANK)} sound events).")


if __name__ == "__main__":
    main()
