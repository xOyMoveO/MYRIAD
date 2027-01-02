"""Capture exporters. All video here is silent; sound submissions remain separate events."""
import io
import shutil
import retention
import subprocess

from session_control import process_options


def encode_pngs(path, images):
    command = ["ffmpeg", "-hide_banner", "-loglevel", "error", "-y", "-f", "image2pipe", "-framerate", "20",
               "-vcodec", "png", "-i", "pipe:0", "-c:v", "libx264", "-preset", "veryfast",
               "-crf", "19", "-pix_fmt", "yuv420p", "-movflags", "+faststart", str(path)]
    with subprocess.Popen(command, stdin=subprocess.PIPE, **process_options()) as encoder:
        with encoder.stdin:
            for pixels in images:
                encoder.stdin.write(pixels)
        if encoder.wait():
            raise RuntimeError(f"ffmpeg failed: {path.name}")


def timeline(frames, anchor):
    # Align each local world clock to receipt of the same server event.
    tracks = {}
    for role, track in frames.items():
        base = anchor[role]["worldTick"]
        if not track or any(a["clientTick"] >= b["clientTick"] for a, b in zip(track, track[1:])):
            raise ValueError(f"{role}: missing or unordered frames")
        tracks[role] = [(f["worldTick"] - base, f["path"]) for f in track]
    start = max(values[0][0] for values in tracks.values())
    end = min(values[-1][0] for values in tracks.values())
    if not start <= 0 <= end or end - start > 600:
        raise ValueError("No shared capture around cast")
    return [(tick, [next(path for t, path in reversed(track) if t <= tick) for track in tracks.values()])
            for tick in range(start, end + 1)]


def export(folder, report, config):
    from PIL import Image, ImageDraw
    line = timeline(report["frames"], report["anchor"])
    report["timeline"] = line
    width, height = 960, 540

    def pair(tick, paths):
        result = Image.new("RGB", (2 * width, height + 32), "#141922")
        draw = ImageDraw.Draw(result)
        for i, path in enumerate(paths):
            with Image.open(folder / path) as frame:
                frame.thumbnail((width, height))
                x = i * width
                result.paste(frame, (x + (width - frame.width)//2, 32 + (height - frame.height)//2))
                draw.text((x + 10, 8), f"{path.split('/')[0]}   |   cast {tick:+d} ticks", fill="white")
        return result

    sheet = Image.new("RGB", (width * 2, (height + 32) * 4))
    for i, tick in enumerate([line[0][0], 0, line[-1][0] // 2, line[-1][0]]):
        sheet.paste(pair(*line[tick - line[0][0]]), (0, (height + 32) * i))
    sheet.save(folder / "contact.png")

    def frames():
        previous = pixels = None
        for tick, paths in line:
            if previous != paths:
                buffer = io.BytesIO()
                pair(tick, paths).save(buffer, format="PNG", compress_level=1)
                pixels, previous = buffer.getvalue(), paths
            yield pixels
    if "mp4" in config["formats"]:
        if not shutil.which("ffmpeg"):
            raise RuntimeError("Install ffmpeg to export MP4. PNGs retained.")
        encode_pngs(folder / "duo.mp4", frames())
        retention.verify_video(folder / "duo.mp4", len(line))
