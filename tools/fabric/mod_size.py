# /// script
# requires-python = ">=3.11"
# dependencies = [
#   "imagequant>=1.0.5",
#   "numpy>=2.0",
#   "pillow>=11.0",
#   "pyoxipng>=9.0",
#   "soundfile>=0.13",
# ]
# ///
"""Audit and optimize MYRIAD release JAR and packaged PNG/OGG assets.

Designed to remain reusable whenever new heroes, UI art, VFX, maps, or audio are added:
  uv run tools/fabric/mod_size.py audit --jar build/libs/6_myriad.jar
  uv run tools/fabric/mod_size.py check --jar build/libs/6_myriad.jar
  uv run tools/fabric/mod_size.py optimize-png [paths...] [--dry-run] [--visual-diff <dir>]
  uv run tools/fabric/mod_size.py optimize-ogg [paths...] [--dry-run]
"""
from __future__ import annotations

import argparse
from collections import defaultdict
from concurrent.futures import ProcessPoolExecutor
from fnmatch import fnmatch
import hashlib
import io
import json
import math
import os
from pathlib import Path
import struct
import subprocess
import sys
import tempfile
import warnings
import zipfile

ROOT = Path(__file__).resolve().parents[2]
POLICY_PATH = Path(__file__).with_name("mod_size_policy.json")
ASSETS_DIR = ROOT / "src/main/resources/assets/myriad"
TEXTURES_DIR = ASSETS_DIR / "textures"
SOUNDS_DIR = ASSETS_DIR / "sounds"
INTERFACE_AUDIO_DIR = ROOT / "art_source/interface-audio"
CRITICAL_PNG_CHUNKS = {b"IHDR", b"PLTE", b"IDAT", b"IEND", b"tRNS"}
CHUNK_FRAMES = 65_536


def load_policy(path: Path = POLICY_PATH) -> dict:
    return json.loads(path.read_text(encoding="utf-8"))


def match_glob(rel_posix: str, pattern: str) -> bool:
    if pattern == "**":
        return True
    if "**/" in pattern:
        prefix, suffix = pattern.split("**/", 1)
        if not rel_posix.startswith(prefix):
            return False
        rest = rel_posix[len(prefix):]
        return fnmatch(rest, suffix) or any(
            fnmatch("/".join(rest.split("/")[i:]), suffix)
            for i in range(len(rest.split("/")))
        )
    return fnmatch(rel_posix, pattern)


def select_png_rule(rel_posix: str, policy: dict) -> dict:
    for rule in policy["png"]["rules"]:
        if any(match_glob(rel_posix, pat) for pat in rule["patterns"]):
            return rule
    return {"name": "fallback_lossless", "mode": "lossless"}


def png_ancillary_stats(raw: bytes) -> tuple[int, dict[str, int]]:
    total = 0
    by_type: dict[str, int] = defaultdict(int)
    pos = 8
    length = len(raw)
    while pos + 8 <= length:
        clen, ctype = struct.unpack(">I4s", raw[pos:pos + 8])
        if ctype not in CRITICAL_PNG_CHUNKS:
            size = clen + 12
            total += size
            by_type[ctype.decode("ascii", errors="replace")] += size
        pos += 12 + clen
    return total, dict(by_type)


def png_ihdr_color_type(raw: bytes) -> int:
    # IHDR starts at byte 8 (4 len + 4 'IHDR' + 4 W + 4 H + 1 bit_depth + 1 color_type)
    if len(raw) < 26 or raw[:8] != b"\x89PNG\r\n\x1a\n" or raw[12:16] != b"IHDR":
        raise ValueError("Invalid PNG header")
    return raw[25]


def png_has_alpha_chunk(raw: bytes) -> bool:
    """Exact PNG-spec alpha check matching Java ImageIO ColorModel.hasAlpha()."""
    ct = png_ihdr_color_type(raw)
    if ct in (4, 6):
        return True
    pos = 8
    length = len(raw)
    while pos + 8 <= length:
        clen, ctype = struct.unpack(">I4s", raw[pos:pos + 8])
        if ctype == b"tRNS":
            return True
        if ctype == b"IDAT":
            return False
        pos += 12 + clen
    return False


def interface_managed_oggs() -> set[str]:
    """Return relative paths under sounds/ exported from lossless FLAC masters by prepare_interface.py."""
    managed: set[str] = set()
    if not INTERFACE_AUDIO_DIR.is_dir():
        return managed
    for reel, prefix in (("music", "bgm_astral_"), ("sfx", "ui_astral_"), ("heart", "ui_astral_")):
        manifest = INTERFACE_AUDIO_DIR / f"{reel}.json"
        if manifest.is_file():
            for name in json.loads(manifest.read_text(encoding="utf-8"))["clips"]:
                managed.add(f"interface/{prefix}{name}.ogg")
    announcer = INTERFACE_AUDIO_DIR / "announcer.json"
    if announcer.is_file():
        doc = json.loads(announcer.read_text(encoding="utf-8"))["clips"]
        for lang, prefix in (("zh_cn", ""), ("en_us", "dialogue_en/")):
            for ev in doc.get(lang, {}):
                managed.add(f"{prefix}announcement/{ev.removeprefix('voice_')}.ogg")
    duel = INTERFACE_AUDIO_DIR / "duel_voice.json"
    if duel.is_file():
        doc = json.loads(duel.read_text(encoding="utf-8"))["clips"]
        for lang in ("zh_cn", "en_us"):
            for ev in doc.get(lang, {}):
                managed.add(f"duel/{ev.removeprefix('duel_')}.ogg")
    voices_dir = INTERFACE_AUDIO_DIR / "voices"
    if voices_dir.is_dir():
        for sheet in voices_dir.glob("*.json"):
            role = sheet.stem
            group = "opera" if role == "huzuo" else role
            doc = json.loads(sheet.read_text(encoding="utf-8"))["clips"]
            for lang, prefix in (("zh_cn", ""), ("en_us", "dialogue_en/")):
                for ev in doc.get(lang, {}):
                    if ev.startswith("voice_"):
                        managed.add(f"{prefix}interface/{ev}.ogg")
                    else:
                        cue = ev.removeprefix(group + "_")
                        managed.add(f"{prefix}{group}/{cue}.ogg")
    return managed


def probe_ogg(path: Path) -> dict:
    out = subprocess.check_output(
        [
            "ffprobe", "-v", "error", "-select_streams", "a:0",
            "-show_entries", "stream=codec_name,sample_rate,channels,bit_rate:format=duration,bit_rate",
            "-of", "json", str(path),
        ],
        text=True,
    )
    info = json.loads(out)
    stream = info["streams"][0]
    fmt = info["format"]
    size = path.stat().st_size
    duration = float(fmt.get("duration") or 0.0)
    kbps = (size * 8.0 / duration / 1000.0) if duration > 0 else 0.0
    return {
        "codec": stream.get("codec_name", ""),
        "sample_rate": int(stream.get("sample_rate") or 0),
        "channels": int(stream.get("channels") or 0),
        "duration": duration,
        "bytes": size,
        "kbps": kbps,
    }


def decode_audio_ffmpeg(path: Path, sample_rate: int, channels: int):
    import numpy as np

    raw = subprocess.check_output(
        [
            "ffmpeg", "-v", "error", "-nostdin", "-i", str(path),
            "-ar", str(sample_rate), "-ac", str(channels), "-f", "f32le", "-",
        ]
    )
    return np.frombuffer(raw, dtype="f4").reshape(-1, channels).copy()


def write_vorbis_chunked(dest: Path, samples, sample_rate: int, channels: int, compression_level: float) -> None:
    import soundfile as sf

    # Chunked writes avoid libsndfile internal Vorbis buffer overflows on long BGM tracks.
    with sf.SoundFile(
        str(dest),
        mode="w",
        samplerate=sample_rate,
        channels=channels,
        format="OGG",
        subtype="VORBIS",
        compression_level=compression_level,
    ) as stream:
        for offset in range(0, len(samples), CHUNK_FRAMES):
            stream.write(samples[offset:offset + CHUNK_FRAMES])


def _ssim_channel(x, y) -> float:
    c1, c2 = (0.01 * 255.0) ** 2, (0.03 * 255.0) ** 2
    h, w = x.shape
    bh, bw = h // 8, w // 8
    if bh == 0 or bw == 0:
        return 1.0
    xb = x[:bh * 8, :bw * 8].reshape(bh, 8, bw, 8).transpose(0, 2, 1, 3).reshape(-1, 64)
    yb = y[:bh * 8, :bw * 8].reshape(bh, 8, bw, 8).transpose(0, 2, 1, 3).reshape(-1, 64)
    mx, my = xb.mean(axis=1), yb.mean(axis=1)
    vx, vy = xb.var(axis=1), yb.var(axis=1)
    cov = ((xb - mx[:, None]) * (yb - my[:, None])).mean(axis=1)
    score = ((2 * mx * my + c1) * (2 * cov + c2)) / ((mx ** 2 + my ** 2 + c1) * (vx + vy + c2))
    return float(score.mean())


def visible_rgba_metrics(orig_img, cand_img) -> tuple[float, float, float]:
    """Return (psnr_db, ssim_avg, ssim_alpha) using black+white compositing for accurate RGBA comparison."""
    import numpy as np

    a = np.asarray(orig_img.convert("RGBA"), dtype=np.float64)
    b = np.asarray(cand_img.convert("RGBA"), dtype=np.float64)
    aa = a[:, :, 3:4] / 255.0
    ba = b[:, :, 3:4] / 255.0
    c1_blk, c2_blk = a[:, :, :3] * aa, b[:, :, :3] * ba
    c1_wht = c1_blk + 255.0 * (1.0 - aa)
    c2_wht = c2_blk + 255.0 * (1.0 - ba)
    mse = 0.5 * (float(np.mean((c1_blk - c2_blk) ** 2)) + float(np.mean((c1_wht - c2_wht) ** 2)))
    psnr = 99.99 if mse == 0.0 else 10.0 * math.log10((255.0 ** 2) / mse)
    ssims = [_ssim_channel(c1_blk[:, :, c], c2_blk[:, :, c]) for c in range(3)]
    ssims += [_ssim_channel(c1_wht[:, :, c], c2_wht[:, :, c]) for c in range(3)]
    ssim_alpha = _ssim_channel(a[:, :, 3], b[:, :, 3])
    ssims.append(ssim_alpha)
    return psnr, float(np.mean(ssims)), ssim_alpha


def edge_alpha_zero_rgb_p95(rgba_img) -> float:
    """Measure p95 non-zero RGB intensity on alpha==0 pixels directly bordering alpha>0 pixels."""
    import numpy as np

    arr = np.asarray(rgba_img.convert("RGBA"))
    a = arr[:, :, 3]
    a0 = a == 0
    if not a0.any():
        return 0.0
    a_pos = a > 0
    dilated = np.zeros_like(a_pos)
    dilated[1:, :] |= a_pos[:-1, :]
    dilated[:-1, :] |= a_pos[1:, :]
    dilated[:, 1:] |= a_pos[:, :-1]
    dilated[:, :-1] |= a_pos[:, 1:]
    edge_rgb = arr[:, :, :3][a0 & dilated]
    if edge_rgb.size == 0:
        return 0.0
    nz = edge_rgb[edge_rgb.any(axis=1)]
    if nz.size == 0:
        return 0.0
    return float(np.percentile(nz, 95))


def _oxipng_safe(png_bytes: bytes, level: int, *, keep_alpha_channel: bool = False) -> bytes:
    import oxipng

    # Keep grayscale_reduction=False so Java ImageIO.getColorModel().getNumColorComponents() stays 3,
    # and optimize_alpha=False so transparent pixel RGB values are never mutated unexpectedly.
    out = oxipng.optimize_from_memory(
        png_bytes,
        level=level,
        strip=oxipng.StripChunks.safe(),
        color_type_reduction=not keep_alpha_channel,
        grayscale_reduction=False,
        optimize_alpha=False,
    )
    if png_ihdr_color_type(out) in (0, 4) or (keep_alpha_channel and not png_has_alpha_chunk(out)):
        out = oxipng.optimize_from_memory(
            png_bytes,
            level=level,
            strip=oxipng.StripChunks.safe(),
            color_type_reduction=False,
            grayscale_reduction=False,
            optimize_alpha=False,
        )
    return out


def _normalize_to_srgb_if_needed(img):
    from PIL import ImageCms

    icc = img.info.get("icc_profile")
    if not icc:
        return img
    try:
        src_profile = ImageCms.ImageCmsProfile(io.BytesIO(icc))
        desc = ImageCms.getProfileDescription(src_profile) or ""
        if "srgb" in desc.lower():
            return img
        srgb = ImageCms.ImageCmsProfile(ImageCms.createProfile("sRGB"))
        if img.mode == "RGBA":
            rgb = ImageCms.profileToProfile(img.convert("RGB"), src_profile, srgb, outputMode="RGB")
            rgb.putalpha(img.getchannel("A"))
            return rgb
        return ImageCms.profileToProfile(img.convert("RGB"), src_profile, srgb, outputMode="RGB")
    except Exception:
        return img


def optimize_png_bytes(
    raw: bytes,
    rule: dict,
    policy: dict,
    *,
    oxipng_level: int | None = None,
) -> tuple[bytes, dict]:
    """Optimize PNG bytes according to policy rule; returns (best_bytes, telemetry_dict)."""
    import imagequant
    from PIL import Image

    level = oxipng_level if oxipng_level is not None else int(policy["png"]["oxipng_level"])
    if rule.get("mode") == "skip":
        orig = Image.open(io.BytesIO(raw))
        return raw, {
            "rule": rule["name"],
            "orig_bytes": len(raw),
            "orig_size": list(orig.size),
            "new_size": list(orig.size),
            "orig_mode": orig.mode,
            "resized": False,
            "action": "unchanged",
            "lossless_bytes": len(raw),
            "final_bytes": len(raw),
            "psnr": 99.99,
            "ssim": 1.0,
            "alpha_ssim": 1.0,
            "skip_reason": "policy_skip",
        }
    orig = Image.open(io.BytesIO(raw))
    orig.load()
    orig_mode = orig.mode
    orig_size = orig.size
    orig_has_alpha_channel = png_has_alpha_chunk(raw)
    has_real_alpha = orig_has_alpha_channel and orig.convert("RGBA").getchannel("A").getextrema()[0] < 255
    keep_alpha_channel = bool(rule.get("preserve_alpha_channel", False)) and orig_has_alpha_channel

    # Step 1: Optional explicit downscale (only for rules with max_edge, e.g. oversized lobby cards).
    working = _normalize_to_srgb_if_needed(orig)
    resized = False
    max_edge = rule.get("max_edge")
    if max_edge and max(working.size) > int(max_edge):
        scale = int(max_edge) / float(max(working.size))
        new_dims = (max(1, round(working.width * scale)), max(1, round(working.height * scale)))
        working = working.resize(new_dims, Image.Resampling.LANCZOS)
        resized = True
        has_real_alpha = "A" in working.getbands() and working.getchannel("A").getextrema()[0] < 255

    # Step 2: Lossless candidate (strip opaque alpha unless preserve_alpha_channel + safe metadata strip + OxiPNG).
    if resized or (working.mode == "RGBA" and not has_real_alpha and not keep_alpha_channel):
        clean = working.convert("RGBA") if (has_real_alpha or keep_alpha_channel) else working.convert("RGB")
        buf = io.BytesIO()
        clean.save(buf, format="PNG")
        lossless_bytes = _oxipng_safe(buf.getvalue(), level, keep_alpha_channel=keep_alpha_channel)
    else:
        lossless_bytes = _oxipng_safe(raw, level, keep_alpha_channel=keep_alpha_channel)
        if working.mode == "RGBA" and not has_real_alpha and not keep_alpha_channel:
            buf = io.BytesIO()
            working.convert("RGB").save(buf, format="PNG")
            cand = _oxipng_safe(buf.getvalue(), level)
            if len(cand) < len(lossless_bytes):
                lossless_bytes = cand

    if not resized and len(lossless_bytes) >= len(raw) - int(policy["png"]["min_lossless_saving_bytes"]):
        # Only keep lossless rewrite if it actually saves meaningful bytes or strips opaque alpha/metadata.
        anc_bytes, _ = png_ancillary_stats(raw)
        if anc_bytes <= int(policy["budgets"]["max_png_metadata_bytes"]) and not (
            orig_mode == "RGBA" and not has_real_alpha and not keep_alpha_channel
        ):
            lossless_bytes = raw

    meta = {
        "rule": rule["name"],
        "orig_bytes": len(raw),
        "orig_size": list(orig_size),
        "new_size": list(working.size),
        "orig_mode": orig_mode,
        "resized": resized,
        "action": "lossless" if lossless_bytes != raw else "unchanged",
        "lossless_bytes": len(lossless_bytes),
        "final_bytes": len(lossless_bytes),
        "psnr": 99.99,
        "ssim": 1.0,
        "alpha_ssim": 1.0,
        "skip_reason": None,
    }

    # Step 3: Policy-selected, quality-gated PNG8 quantization (never re-quantize already indexed PNG8).
    if rule.get("mode") != "png8":
        return lossless_bytes, meta

    if orig_mode == "P" and not resized:
        meta["skip_reason"] = "already_indexed"
        return lossless_bytes, meta

    min_size_bytes = int(rule.get("min_size_bytes", 0))
    if not resized and len(lossless_bytes) < min_size_bytes:
        meta["skip_reason"] = "below_min_size"
        return lossless_bytes, meta

    if has_real_alpha and rule.get("protect_alpha_bleed", False):
        bleed_p95 = edge_alpha_zero_rgb_p95(working)
        threshold = float(policy["png"]["alpha_bleed_edge_p95_threshold"])
        if bleed_p95 > threshold:
            meta["skip_reason"] = f"alpha_bleed_protected(p95={bleed_p95:.1f})"
            return lossless_bytes, meta

    src_for_q = working.convert("RGBA") if has_real_alpha else working.convert("RGB")
    dither = float(rule.get("dither", 0.5))
    with warnings.catch_warnings():
        warnings.simplefilter("ignore", DeprecationWarning)
        q_img = imagequant.quantize_pil_image(
            src_for_q,
            dithering_level=dither,
            max_colors=256,
            min_quality=0,
            max_quality=95,
        )
    q_buf = io.BytesIO()
    q_img.save(q_buf, format="PNG")
    q_bytes = _oxipng_safe(q_buf.getvalue(), level)

    # Verify alpha contract parity via exact PNG header/tRNS chunks (matches Java ImageIO hasAlpha()).
    q_has_alpha = png_has_alpha_chunk(q_bytes)
    q_dec = Image.open(io.BytesIO(q_bytes))
    q_dec.load()
    expected_alpha = has_real_alpha or keep_alpha_channel
    if expected_alpha != q_has_alpha:
        meta["skip_reason"] = "alpha_contract_mismatch"
        return lossless_bytes, meta

    psnr, ssim_avg, ssim_alpha = visible_rgba_metrics(src_for_q, q_dec)
    min_psnr = float(rule.get("min_psnr", 36.0))
    min_ssim = float(rule.get("min_ssim", 0.98))
    min_alpha_ssim = float(rule.get("min_alpha_ssim", 0.98))
    min_saving_pct = float(policy["png"]["min_lossy_saving_pct"])

    meta["psnr"] = round(psnr, 2)
    meta["ssim"] = round(ssim_avg, 5)
    meta["alpha_ssim"] = round(ssim_alpha, 5)

    if len(q_bytes) > len(lossless_bytes) * (1.0 - min_saving_pct):
        meta["skip_reason"] = "insufficient_saving"
        return lossless_bytes, meta
    if psnr < min_psnr or ssim_avg < min_ssim or (has_real_alpha and ssim_alpha < min_alpha_ssim):
        meta["skip_reason"] = f"quality_gate_failed(psnr={psnr:.1f},ssim={ssim_avg:.4f},a={ssim_alpha:.4f})"
        return lossless_bytes, meta

    meta["action"] = "resize+png8" if resized else "png8"
    meta["final_bytes"] = len(q_bytes)
    return q_bytes, meta


def save_visual_diff(orig_bytes: bytes, new_bytes: bytes, label: str, out_path: Path) -> None:
    import numpy as np
    from PIL import Image, ImageDraw

    orig = Image.open(io.BytesIO(orig_bytes))
    orig.load()
    opt = Image.open(io.BytesIO(new_bytes))
    opt.load()
    if opt.size != orig.size:
        orig_cmp = orig.resize(opt.size, Image.Resampling.LANCZOS)
    else:
        orig_cmp = orig

    def comp(im):
        bg = Image.new("RGBA", im.size, (16, 22, 34, 255))
        return Image.alpha_composite(bg, im.convert("RGBA")).convert("RGB")

    c1, c2 = comp(orig_cmp), comp(opt)
    # Center crop up to 512px for large images so 1:1 pixel detail stays sharp.
    w, h = c1.size
    cw, ch = min(w, 512), min(h, 512)
    x0, y0 = (w - cw) // 2, (h - ch) // 2
    box = (x0, y0, x0 + cw, y0 + ch)
    c1, c2 = c1.crop(box), c2.crop(box)
    diff = np.clip(np.abs(np.asarray(c1, dtype=np.int16) - np.asarray(c2, dtype=np.int16)) * 8, 0, 255).astype(np.uint8)
    c3 = Image.fromarray(diff, "RGB")
    pad = 10
    sheet = Image.new("RGB", (pad * 4 + cw * 3, pad * 2 + ch + 22), (12, 16, 24))
    draw = ImageDraw.Draw(sheet)
    draw.text((pad, pad), f"{label}  (left=orig, mid=opt, right=8x diff)", fill=(240, 232, 200))
    y1 = pad + 20
    sheet.paste(c1, (pad, y1))
    sheet.paste(c2, (pad * 2 + cw, y1))
    sheet.paste(c3, (pad * 3 + cw * 2, y1))
    out_path.parent.mkdir(parents=True, exist_ok=True)
    sheet.save(out_path, format="PNG")


def audit_jar(jar_path: Path) -> dict:
    by_ext = defaultdict(lambda: [0, 0, 0])
    by_prefix = defaultdict(lambda: [0, 0, 0])
    hashes: dict[str, list[tuple[str, int]]] = defaultdict(list)
    entries = []
    stray = []

    with zipfile.ZipFile(jar_path) as zf:
        for info in zf.infolist():
            if info.is_dir():
                continue
            name = info.filename
            ext = Path(name).suffix.lower() or "(none)"
            by_ext[ext][0] += 1
            by_ext[ext][1] += info.file_size
            by_ext[ext][2] += info.compress_size

            parts = name.split("/")
            if name.startswith(("assets/myriad/", "data/myriad/")) and len(parts) >= 3:
                prefix = "/".join(parts[:3])
            elif name.startswith("com/myriad/"):
                prefix = "com/myriad/ (classes)"
            else:
                prefix = parts[0] if len(parts) > 1 else "(root)"
            by_prefix[prefix][0] += 1
            by_prefix[prefix][1] += info.file_size
            by_prefix[prefix][2] += info.compress_size

            if "blockbench/" in name or name.endswith((".bbmodel", ".spec.json")):
                stray.append(name)

            data = zf.read(info)
            hashes[hashlib.sha256(data).hexdigest()].append((name, info.compress_size))
            entries.append({"name": name, "raw_bytes": info.file_size, "jar_bytes": info.compress_size})

    dup_groups = [
        {"count": len(items), "wasted_bytes": sum(sz for _, sz in items[1:]), "files": [n for n, _ in items]}
        for items in hashes.values()
        if len(items) > 1
    ]
    dup_groups.sort(key=lambda g: -g["wasted_bytes"])
    entries.sort(key=lambda e: -e["jar_bytes"])

    return {
        "jar_path": str(jar_path),
        "jar_bytes": jar_path.stat().st_size,
        "jar_mib": round(jar_path.stat().st_size / (1024 * 1024), 3),
        "entry_count": len(entries),
        "stray_source_entries": stray,
        "by_extension": {
            ext: {"count": c, "raw_bytes": r, "jar_bytes": cmp}
            for ext, (c, r, cmp) in sorted(by_ext.items(), key=lambda x: -x[1][2])
        },
        "by_prefix": {
            p: {"count": c, "raw_bytes": r, "jar_bytes": cmp}
            for p, (c, r, cmp) in sorted(by_prefix.items(), key=lambda x: -x[1][2])
        },
        "duplicate_wasted_bytes": sum(g["wasted_bytes"] for g in dup_groups),
        "top_duplicates": dup_groups[:15],
        "top_files": entries[:30],
    }


def audit_source_assets(policy: dict) -> dict:
    from PIL import Image

    budgets = policy["budgets"]
    opaque_rgba = []
    heavy_meta = []
    oversized_icons = []
    oversized_portraits = []
    oversized_modes = []

    for path in sorted(TEXTURES_DIR.rglob("*.png")):
        raw = path.read_bytes()
        rel = path.relative_to(TEXTURES_DIR).as_posix()
        anc_bytes, _ = png_ancillary_stats(raw)
        if anc_bytes > int(budgets["max_png_metadata_bytes"]):
            heavy_meta.append({"path": rel, "metadata_bytes": anc_bytes})
        with Image.open(io.BytesIO(raw)) as im:
            im.load()
            rule = select_png_rule(rel, policy)
            if (
                im.mode == "RGBA"
                and not rule.get("preserve_alpha_channel", False)
                and len(raw) >= int(budgets["max_opaque_rgba_bytes"])
            ):
                if im.getchannel("A").getextrema()[0] == 255:
                    opaque_rgba.append({"path": rel, "bytes": len(raw), "size": list(im.size)})
            if rel.startswith("gui/sprites/skill_icons/") and len(raw) > int(budgets["max_skill_icon_bytes"]):
                oversized_icons.append({"path": rel, "bytes": len(raw)})
            if rel.startswith("gui/sprites/portraits/") and len(raw) > int(budgets["max_portrait_bytes"]):
                oversized_portraits.append({"path": rel, "bytes": len(raw)})
            if fnmatch(rel, "gui/lobby/mode_*.png") and max(im.size) > int(budgets["max_mode_card_edge"]):
                oversized_modes.append({"path": rel, "size": list(im.size), "bytes": len(raw)})

    sounds_json = json.loads((ASSETS_DIR / "sounds.json").read_text(encoding="utf-8"))
    ref_oggs = set()
    for defn in sounds_json.values():
        for entry in defn["sounds"]:
            name = entry if isinstance(entry, str) else entry["name"]
            if isinstance(entry, dict) and entry.get("type") == "event":
                continue
            if name.startswith("myriad:"):
                ref_oggs.add(name.split(":", 1)[1])

    unreferenced_oggs = []
    high_bitrate_bgm = []
    for path in sorted(SOUNDS_DIR.rglob("*.ogg")):
        rel_no_ext = path.relative_to(SOUNDS_DIR).with_suffix("").as_posix()
        rel = path.relative_to(SOUNDS_DIR).as_posix()
        if rel_no_ext not in ref_oggs:
            unreferenced_oggs.append({"path": rel, "bytes": path.stat().st_size})
        if rel.startswith("bgm/") or "bgm_astral_" in rel:
            info = probe_ogg(path)
            if info["duration"] >= 10.0:
                payload_kbps = max(0, info["bytes"] - 3600) * 8.0 / info["duration"] / 1000.0
                if payload_kbps > float(budgets["max_bgm_kbps"]):
                    high_bitrate_bgm.append({"path": rel, "kbps": round(payload_kbps, 1), "bytes": info["bytes"]})

    return {
        "opaque_rgba_pngs": opaque_rgba,
        "heavy_metadata_pngs": heavy_meta,
        "oversized_skill_icons": oversized_icons,
        "oversized_portraits": oversized_portraits,
        "oversized_mode_cards": oversized_modes,
        "unreferenced_oggs": unreferenced_oggs,
        "high_bitrate_bgm": high_bitrate_bgm,
    }


def cmd_audit(args: argparse.Namespace, policy: dict) -> int:
    report: dict = {}
    if args.jar:
        if not args.jar.is_file():
            raise SystemExit(f"JAR not found: {args.jar}")
        report["jar"] = audit_jar(args.jar)
    if args.source or not args.jar:
        report["source"] = audit_source_assets(policy)

    if args.compare:
        baseline = json.loads(args.compare.read_text(encoding="utf-8"))
        if "jar" in report and "jar" in baseline:
            b_bytes = baseline["jar"]["jar_bytes"]
            c_bytes = report["jar"]["jar_bytes"]
            delta = c_bytes - b_bytes
            report["comparison"] = {
                "baseline_bytes": b_bytes,
                "current_bytes": c_bytes,
                "delta_bytes": delta,
                "delta_mib": round(delta / (1024 * 1024), 3),
                "delta_pct": round((delta / b_bytes * 100.0) if b_bytes else 0.0, 2),
            }

    if args.json:
        args.json.parent.mkdir(parents=True, exist_ok=True)
        args.json.write_text(json.dumps(report, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")

    if "jar" in report:
        j = report["jar"]
        print(f"JAR: {j['jar_path']} — {j['jar_bytes']:,} bytes ({j['jar_mib']:.2f} MiB, {j['entry_count']} files)")
        print("By extension:")
        for ext, stats in list(j["by_extension"].items())[:10]:
            print(f"  {ext:10s} count={stats['count']:4d}  raw={stats['raw_bytes']/1024/1024:6.2f} MiB  jar={stats['jar_bytes']/1024/1024:6.2f} MiB")
        if j["stray_source_entries"]:
            print(f"Stray source entries ({len(j['stray_source_entries'])}): {j['stray_source_entries'][:10]}")
    if "comparison" in report:
        cmp = report["comparison"]
        print(f"Delta vs baseline: {cmp['delta_bytes']:+,} bytes ({cmp['delta_mib']:+.2f} MiB, {cmp['delta_pct']:+.2f}%)")
    if "source" in report:
        s = report["source"]
        print(
            f"Source hygiene: opaque_rgba={len(s['opaque_rgba_pngs'])}, heavy_meta={len(s['heavy_metadata_pngs'])}, "
            f"oversized_icons={len(s['oversized_skill_icons'])}, oversized_portraits={len(s['oversized_portraits'])}, "
            f"oversized_modes={len(s['oversized_mode_cards'])}, unref_oggs={len(s['unreferenced_oggs'])}, "
            f"high_bitrate_bgm={len(s['high_bitrate_bgm'])}"
        )
    return 0


def cmd_check(args: argparse.Namespace, policy: dict) -> int:
    errors: list[str] = []
    budgets = policy["budgets"]
    max_jar_mib = args.max_jar_mib if args.max_jar_mib is not None else float(budgets["max_jar_mib"])

    if args.jar:
        j = audit_jar(args.jar)
        if j["jar_mib"] > max_jar_mib:
            errors.append(f"JAR size {j['jar_mib']:.2f} MiB exceeds budget {max_jar_mib:.2f} MiB")
        for stray in j["stray_source_entries"]:
            errors.append(f"Stray art/model source packaged in JAR: {stray}")

    s = audit_source_assets(policy)
    for item in s["opaque_rgba_pngs"]:
        errors.append(f"Opaque RGBA PNG (>= {budgets['max_opaque_rgba_bytes']}B): {item['path']} ({item['bytes']}B)")
    for item in s["heavy_metadata_pngs"]:
        errors.append(f"Heavy PNG ancillary metadata: {item['path']} ({item['metadata_bytes']}B)")
    for item in s["oversized_skill_icons"]:
        errors.append(f"Oversized skill icon (> {budgets['max_skill_icon_bytes']}B): {item['path']} ({item['bytes']}B)")
    for item in s["oversized_portraits"]:
        errors.append(f"Oversized portrait (> {budgets['max_portrait_bytes']}B): {item['path']} ({item['bytes']}B)")
    for item in s["oversized_mode_cards"]:
        errors.append(f"Oversized mode card (> {budgets['max_mode_card_edge']}px): {item['path']} ({item['size']})")
    for item in s["unreferenced_oggs"]:
        errors.append(f"Unreferenced OGG not in sounds.json: {item['path']} ({item['bytes']}B)")
    for item in s["high_bitrate_bgm"]:
        errors.append(f"High-bitrate BGM (> {budgets['max_bgm_kbps']} kbps): {item['path']} ({item['kbps']} kbps)")

    if errors:
        print(f"FAIL: {len(errors)} mod-size hygiene issue(s):")
        for err in errors[:40]:
            print("  -", err)
        if len(errors) > 40:
            print(f"  ... and {len(errors) - 40} more")
        return 1
    print("PASS: mod-size budgets and asset hygiene verified")
    return 0


def _collect_targets(paths: list[Path], default_root: Path, suffix: str) -> list[Path]:
    if not paths:
        return sorted(default_root.rglob(f"*{suffix}"))
    out: list[Path] = []
    for p in paths:
        resolved = p if p.is_absolute() else (ROOT / p)
        if resolved.is_dir():
            out.extend(sorted(resolved.rglob(f"*{suffix}")))
        elif resolved.is_file() and resolved.suffix.lower() == suffix:
            out.append(resolved)
        else:
            raise SystemExit(f"Target not found or wrong suffix ({suffix}): {p}")
    return sorted(set(out))


def _optimize_png_worker(task: tuple[Path, str, dict, dict, int | None, bool, Path | None]) -> tuple[str, dict, int, int, bool]:
    path, rel, rule, policy, level, dry_run, visual_diff_dir = task
    raw = path.read_bytes()
    opt_bytes, meta = optimize_png_bytes(raw, rule, policy, oxipng_level=level)
    meta["path"] = rel
    changed = opt_bytes != raw
    if changed:
        if visual_diff_dir is not None and meta["action"] in ("png8", "resize+png8"):
            safe_name = rel.replace("/", "__")
            save_visual_diff(raw, opt_bytes, f"{rel} ({len(raw)//1024}K->{len(opt_bytes)//1024}K)", visual_diff_dir / safe_name)
        if not dry_run:
            path.write_bytes(opt_bytes)
    return rel, meta, len(raw), len(opt_bytes), changed


def cmd_optimize_png(args: argparse.Namespace, policy: dict) -> int:
    targets = _collect_targets(args.paths, TEXTURES_DIR, ".png")
    total_orig = 0
    total_final = 0
    changed = 0
    counts: dict[str, int] = defaultdict(int)
    records = []

    tasks = []
    for path in targets:
        rel = (
            path.resolve().relative_to(TEXTURES_DIR.resolve()).as_posix()
            if path.resolve().is_relative_to(TEXTURES_DIR.resolve())
            else path.name
        )
        rule = select_png_rule(rel, policy)
        if args.lossless_only:
            rule = {"name": rule["name"] + ":lossless", "mode": "lossless"}
        tasks.append((path, rel, rule, policy, args.level, args.dry_run, args.visual_diff))

    jobs = max(1, args.jobs if args.jobs is not None else min(os.cpu_count() or 1, 8))
    if jobs == 1 or len(tasks) <= 2:
        results = [_optimize_png_worker(t) for t in tasks]
    else:
        with ProcessPoolExecutor(max_workers=jobs) as pool:
            results = list(pool.map(_optimize_png_worker, tasks))

    for rel, meta, raw_len, opt_len, is_changed in results:
        total_orig += raw_len
        total_final += opt_len
        counts[meta["action"]] += 1
        records.append(meta)
        if is_changed:
            changed += 1
            if args.verbose or (raw_len - opt_len) >= 100 * 1024:
                print(
                    f"  [{meta['action']:11s}] {rel:58s} "
                    f"{raw_len/1024:7.1f}K -> {opt_len/1024:7.1f}K "
                    f"(PSNR={meta['psnr']:5.1f} SSIM={meta['ssim']:.4f})"
                )

    saved = total_orig - total_final
    pct = (saved / total_orig * 100.0) if total_orig else 0.0
    mode_label = "DRY-RUN" if args.dry_run else "WRITTEN"
    print(
        f"[{mode_label}] PNGs={len(targets)} changed={changed} "
        f"{total_orig/1024/1024:.2f} MiB -> {total_final/1024/1024:.2f} MiB "
        f"(saved {saved/1024/1024:.2f} MiB / {pct:.1f}%) | actions={dict(counts)}"
    )
    if args.report:
        args.report.parent.mkdir(parents=True, exist_ok=True)
        args.report.write_text(
            json.dumps(
                {
                    "dry_run": args.dry_run,
                    "count": len(targets),
                    "changed": changed,
                    "orig_bytes": total_orig,
                    "final_bytes": total_final,
                    "saved_bytes": saved,
                    "actions": dict(counts),
                    "files": records,
                },
                ensure_ascii=False,
                indent=2,
            ) + "\n",
            encoding="utf-8",
        )
    return 0


def cmd_optimize_ogg(args: argparse.Namespace, policy: dict) -> int:
    import numpy as np

    targets = _collect_targets(args.paths, SOUNDS_DIR, ".ogg")
    managed = interface_managed_oggs()
    ogg_cfg = policy["ogg"]
    bgm_cfg = ogg_cfg["standalone_bgm"]
    sfx_cfg = ogg_cfg["standalone_sfx"]

    total_orig = 0
    total_final = 0
    changed = 0
    skipped_managed = 0
    records = []

    for path in targets:
        rel = (
            path.resolve().relative_to(SOUNDS_DIR.resolve()).as_posix()
            if path.resolve().is_relative_to(SOUNDS_DIR.resolve())
            else path.name
        )
        orig_bytes = path.stat().st_size
        total_orig += orig_bytes

        if rel in managed and not args.include_interface:
            skipped_managed += 1
            total_final += orig_bytes
            continue

        info = probe_ogg(path)
        if info["codec"] != "vorbis" or info["duration"] <= 0:
            total_final += orig_bytes
            continue

        is_bgm = any(match_glob(rel, pat) for pat in bgm_cfg["patterns"])
        if is_bgm:
            if info["kbps"] <= float(bgm_cfg["skip_if_kbps_le"]):
                total_final += orig_bytes
                continue
            cl = float(bgm_cfg["compression_level"])
            min_saving_pct = float(bgm_cfg["min_saving_pct"])
            min_saving_bytes = int(bgm_cfg["min_saving_bytes"])
            bucket = "standalone_bgm"
        else:
            if info["duration"] < float(sfx_cfg["min_duration_s"]) or orig_bytes < int(sfx_cfg["min_size_bytes"]):
                total_final += orig_bytes
                continue
            payload_bytes = max(0, orig_bytes - int(sfx_cfg["header_overhead_bytes"]))
            payload_kbps = payload_bytes * 8.0 / info["duration"] / 1000.0
            if payload_kbps <= float(sfx_cfg["skip_if_payload_kbps_le"]):
                total_final += orig_bytes
                continue
            cl = float(sfx_cfg["compression_level"])
            min_saving_pct = float(sfx_cfg["min_saving_pct"])
            min_saving_bytes = int(sfx_cfg["min_saving_bytes"])
            bucket = "standalone_sfx"

        samples = decode_audio_ffmpeg(path, info["sample_rate"], info["channels"])
        orig_rms = float(np.sqrt(np.mean(samples ** 2)))

        with tempfile.NamedTemporaryFile(suffix=".ogg", delete=False) as tmp:
            tmp_path = Path(tmp.name)
        try:
            write_vorbis_chunked(tmp_path, samples, info["sample_rate"], info["channels"], cl)
            new_info = probe_ogg(tmp_path)
            new_bytes = new_info["bytes"]
            saving = orig_bytes - new_bytes

            if (
                new_info["codec"] != "vorbis"
                or new_info["sample_rate"] != info["sample_rate"]
                or new_info["channels"] != info["channels"]
                or abs(new_info["duration"] - info["duration"]) > 0.02
                or saving < min_saving_bytes
                or (saving / orig_bytes) < min_saving_pct
            ):
                total_final += orig_bytes
                continue

            dec = decode_audio_ffmpeg(tmp_path, info["sample_rate"], info["channels"])
            new_peak = float(np.max(np.abs(dec)))
            new_rms = float(np.sqrt(np.mean(dec ** 2)))
            rms_db_diff = 20.0 * math.log10(max(new_rms, 1e-12) / max(orig_rms, 1e-12))
            if new_peak >= 0.98 or abs(rms_db_diff) > 0.5:
                total_final += orig_bytes
                continue

            changed += 1
            total_final += new_bytes
            records.append(
                {
                    "path": rel,
                    "bucket": bucket,
                    "orig_bytes": orig_bytes,
                    "final_bytes": new_bytes,
                    "orig_kbps": round(info["kbps"], 1),
                    "final_kbps": round(new_info["kbps"], 1),
                    "sample_rate": info["sample_rate"],
                    "channels": info["channels"],
                    "rms_db_diff": round(rms_db_diff, 3),
                    "peak": round(new_peak, 3),
                }
            )
            print(
                f"  [{bucket:14s}] {rel:42s} "
                f"{orig_bytes/1024:7.1f}K ({info['kbps']:5.1f}k) -> {new_bytes/1024:7.1f}K ({new_info['kbps']:5.1f}k) "
                f"dRMS={rms_db_diff:+.2f}dB"
            )
            if not args.dry_run:
                path.write_bytes(tmp_path.read_bytes())
        finally:
            tmp_path.unlink(missing_ok=True)

    saved = total_orig - total_final
    pct = (saved / total_orig * 100.0) if total_orig else 0.0
    mode_label = "DRY-RUN" if args.dry_run else "WRITTEN"
    print(
        f"[{mode_label}] OGGs scanned={len(targets)} (FLAC-managed skipped={skipped_managed}) changed={changed} "
        f"{total_orig/1024/1024:.2f} MiB -> {total_final/1024/1024:.2f} MiB "
        f"(saved {saved/1024/1024:.2f} MiB / {pct:.1f}%)"
    )
    if skipped_managed:
        print("  Tip: run `uv run tools/audio/prepare_interface.py` to re-export FLAC-managed interface/voice audio.")
    if args.report:
        args.report.parent.mkdir(parents=True, exist_ok=True)
        args.report.write_text(
            json.dumps(
                {
                    "dry_run": args.dry_run,
                    "scanned": len(targets),
                    "skipped_managed": skipped_managed,
                    "changed": changed,
                    "orig_bytes": total_orig,
                    "final_bytes": total_final,
                    "saved_bytes": saved,
                    "files": records,
                },
                ensure_ascii=False,
                indent=2,
            ) + "\n",
            encoding="utf-8",
        )
    return 0


def build_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--policy", type=Path, default=POLICY_PATH, help="Path to mod_size_policy.json")
    sub = parser.add_subparsers(dest="command", required=True)

    p_audit = sub.add_parser("audit", help="Inspect JAR and/or source asset size breakdown")
    p_audit.add_argument("--jar", type=Path, help="Built release JAR path")
    p_audit.add_argument("--source", action="store_true", help="Also run source asset hygiene scan")
    p_audit.add_argument("--json", type=Path, help="Write full audit JSON report")
    p_audit.add_argument("--compare", type=Path, help="Compare JAR size against a saved baseline audit JSON")

    p_check = sub.add_parser("check", help="Fail if JAR or source assets violate size/hygiene budgets")
    p_check.add_argument("--jar", type=Path, help="Optional built release JAR path")
    p_check.add_argument("--max-jar-mib", type=float, help="Override JAR MiB budget from policy")

    p_png = sub.add_parser("optimize-png", help="Optimize PNG textures with lossless/quality-gated PNG8 rules")
    p_png.add_argument("paths", nargs="*", type=Path, help="Optional PNG files or folders (default: all textures)")
    p_png.add_argument("--dry-run", action="store_true", help="Report projected changes without modifying files")
    p_png.add_argument("--lossless-only", action="store_true", help="Force strictly lossless optimization on all targets")
    p_png.add_argument("--level", type=int, help="Override OxiPNG level (0-6)")
    p_png.add_argument("--jobs", type=int, help="Parallel worker processes (default: up to 8)")
    p_png.add_argument("--visual-diff", type=Path, help="Save 1:1 + 8x diff PNGs for quantized files in this folder")
    p_png.add_argument("--report", type=Path, help="Write detailed per-file telemetry JSON")
    p_png.add_argument("--verbose", action="store_true")

    p_ogg = sub.add_parser("optimize-ogg", help="Optimize standalone OGG BGM and oversized SFX idempotently")
    p_ogg.add_argument("paths", nargs="*", type=Path, help="Optional OGG files or folders (default: all sounds)")
    p_ogg.add_argument("--dry-run", action="store_true", help="Report projected changes without modifying files")
    p_ogg.add_argument("--include-interface", action="store_true", help="Do not skip FLAC-managed interface/voice files")
    p_ogg.add_argument("--report", type=Path, help="Write detailed per-file telemetry JSON")
    return parser


def main(argv: list[str] | None = None) -> int:
    parser = build_parser()
    args = parser.parse_args(argv)
    policy = load_policy(args.policy)
    if args.command == "audit":
        return cmd_audit(args, policy)
    if args.command == "check":
        return cmd_check(args, policy)
    if args.command == "optimize-png":
        return cmd_optimize_png(args, policy)
    if args.command == "optimize-ogg":
        return cmd_optimize_ogg(args, policy)
    parser.error(f"Unknown command: {args.command}")
    return 2


if __name__ == "__main__":
    raise SystemExit(main())
