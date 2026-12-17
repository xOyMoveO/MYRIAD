"""Assemble two isolated Fenjue runs with the exact sound samples resolved by the client."""
import argparse
import csv
import json
import os
import shutil
import subprocess
import tempfile
from pathlib import Path

root = Path(__file__).resolve().parents[2]
parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument("--routes", action="store_true", help="Assemble the four W-Q runs instead of the basic attack duel")
routes = parser.parse_args().routes
report = root / "build/reports" / ("fenjue-248" if routes else "fenjue-247")
name = "route" if routes else "duel"
scene_frames = 68 if routes else 88
titles = ([(0, 67, "流焰导火  /  进攻视角"), (68, 135, "流焰导火  /  防守视角"),
           (136, 203, "焦径横移  /  进攻视角"), (204, 271, "焦径横移  /  防守视角")] if routes else
          [(0, 42, "进攻  /  过热重劈"), (43, 87, "进攻  /  关闭刀光后挥空"),
           (88, 130, "防守  /  近身受击"), (131, 175, "防守  /  拉开距离")])
total = titles[-1][1] + 1
duration = total / 20
subtitle = "25 温起手  ·  脚本对练  ·  游戏音效事件重混" if routes else "脚本对练  ·  两次独立复测  ·  游戏音效事件重混"
shots = root / "run-fabric-gametest-client/screenshots"
assets = Path(os.getenv("GRADLE_USER_HOME", Path.home() / ".gradle")) / "caches/fabric-loom/assets"
index = json.loads(max((assets / "indexes").glob("26.3-*.json"), key=lambda f: f.stat().st_mtime).read_text())["objects"]
# The Fabric harness prefixes each frame with its own index. Use a private sequence for ffmpeg.
with tempfile.TemporaryDirectory(dir=report) as folder:
    temp = Path(folder)
    cmd = ["ffmpeg", "-hide_banner", "-loglevel", "error", "-y", "-framerate", "20",
           "-i", str(temp / "%03d.png")]
    for i in range(total):
        source = max(shots.glob(f"*_fenjue-{name}-{i:03d}.png"), key=lambda f: f.stat().st_mtime)
        shutil.copyfile(source, temp / f"{i:03d}.png")
    tracks = []
    perspectives = set()
    for tick, resource, volume, pitch, event in csv.reader((report / f"{name}-cues.csv").read_text().splitlines()):
        namespace, path = resource.split(":", 1)
        if namespace not in ("myriad", "minecraft") or ".." in path or not path.startswith(("skill/", "random/", "mob/", "entity/", "block/", "combat/", "combat_impact/", "item/", "damage/", "fire/")):
            continue
        key = f"{namespace}/sounds/{path}.ogg"
        if namespace == "minecraft":
            digest = index[key]["hash"]
            sample = assets / "objects" / digest[:2] / digest
        else:
            sample = root / "src/main/resources/assets" / key
        cmd.extend(["-i", str(sample)])
        n = len(tracks) + 1
        delay = int(tick) * 50
        tracks.append(f"[{n}:a]aresample=48000,asetrate={round(48000*float(pitch))},aresample=48000,"
                      f"volume={float(volume):.4f},adelay={delay}:all=1[a{n}]")
        perspectives.add(int(tick) // scene_frames)
    if perspectives != set(range(total // scene_frames)):
        raise ValueError("Both perspectives must have resolved audio")
    mix = "".join(f"[a{n+1}]" for n in range(len(tracks)))
    mix += f"amix=inputs={len(tracks)}:normalize=0,alimiter=limit=0.88:level=0,apad=whole_dur={duration}[sound]"
    shutil.copyfile(Path(os.environ["WINDIR"]) / "Fonts/msyh.ttc", temp / "caption.ttc")
    video = ["[0:v]pad=iw:ih+74:0:0:color=0x16191e",
             "drawtext=fontfile=caption.ttc:text='万象  /  火部 · 焚诀':fontsize=19:fontcolor=0xffbf73:x=18:y=h-56",
             f"drawtext=fontfile=caption.ttc:text='{subtitle}':fontsize=14:fontcolor=0xb6c5d5:x=18:y=h-27:enable='lt(n,136)'" if routes else
             f"drawtext=fontfile=caption.ttc:text='{subtitle}':fontsize=14:fontcolor=0xb6c5d5:x=18:y=h-27"]
    if routes:
        video.append("drawtext=fontfile=caption.ttc:text='50 温起手  ·  低粒子  ·  脚本对练  ·  游戏音效事件重混':fontsize=14:fontcolor=0xb6c5d5:x=18:y=h-27:enable='gte(n,136)'")
    for start, end, text in titles:
        video.append(f"drawtext=fontfile=caption.ttc:text='{text}':fontsize=21:fontcolor=white:x=w-tw-18:y=h-51:enable='between(n,{start},{end})'")
    cmd.extend(["-filter_complex", ";".join(tracks + [mix, ",".join(video) + "[picture]"]),
                "-map", "[picture]", "-map", "[sound]", "-t", str(duration), "-c:v", "libx264", "-crf", "16",
                "-pix_fmt", "yuv420p", "-movflags", "+faststart", "-c:a", "aac", "-b:a", "192k", str(report / f"fenjue-{name}.mp4")])
    subprocess.run(cmd, cwd=temp, check=True)
