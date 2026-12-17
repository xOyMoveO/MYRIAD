"""Assemble #249 eight-build dual-perspective clips with resolved client audio into 4 E/R showcase MP4s."""
import csv
import json
import os
import shutil
import subprocess
import tempfile
from pathlib import Path

root = Path(__file__).resolve().parents[2]
report = root / "build/reports/fenjue-249"
shots = root / "run-fabric-gametest-client/screenshots"
assets = Path(os.getenv("GRADLE_USER_HOME", Path.home() / ".gradle")) / "caches/fabric-loom/assets"
index = json.loads(max((assets / "indexes").glob("26.3-*.json"), key=lambda f: f.stat().st_mtime).read_text())["objects"]
sounds_root = root / "src/main/resources/assets/myriad/sounds"

FRAMES = 26
ROWS = [
    (0, "cage-sea", "牢笼 / 火海", "跨环留人后跃砸引燃 W", "绕开环边并撤出落点"),
    (1, "cage-armor", "牢笼 / 战甲", "过热开甲，锁温接红刃牢笼", "提前破盾并拉出灼烧区"),
    (2, "burst-sea", "爆发 / 火海", "红刃 E 泄压，积温过热跃砸", "打断蓄势并避开落点"),
    (3, "burst-armor", "爆发 / 战甲", "锁温后连招 Q/W/E 核对温度", "拉开等锁温结束再近身"),
]

cues_rows = list(csv.reader((report / "builds-cues.csv").read_text().splitlines()))

for row_idx, slug, title, ok_desc, ctr_desc in ROWS:
    start_frame = row_idx * 8 * FRAMES
    total = 8 * FRAMES
    duration = total / 20.0
    with tempfile.TemporaryDirectory(dir=report) as folder:
        temp = Path(folder)
        cmd = ["ffmpeg", "-hide_banner", "-loglevel", "error", "-y", "-framerate", "20",
               "-i", str(temp / "%03d.png")]
        for i in range(total):
            src = max(shots.glob(f"*_fenjue-build-{start_frame + i:03d}.png"), key=lambda f: f.stat().st_mtime)
            shutil.copyfile(src, temp / f"{i:03d}.png")
        tracks = []
        for tick_s, resource, volume, pitch, event in cues_rows:
            tick = int(tick_s)
            if tick < start_frame or tick >= start_frame + total:
                continue
            namespace, path = resource.split(":", 1)
            if namespace not in ("myriad", "minecraft") or ".." in path:
                continue
            if not path.startswith(("skill/", "random/", "mob/", "entity/", "block/", "combat/", "combat_impact/", "item/", "damage/", "fire/")):
                continue
            if namespace == "myriad":
                sample = sounds_root / f"{path}.ogg"
            else:
                entry = index.get(f"minecraft/sounds/{path}.ogg")
                if not entry:
                    continue
                sample = assets / "objects" / entry["hash"][:2] / entry["hash"]
            if not sample.exists():
                continue
            n = len(tracks) + 1
            cmd.extend(["-i", str(sample)])
            delay = (tick - start_frame) * 50
            tracks.append(f"[{n}:a]aresample=48000,asetrate={round(48000*float(pitch))},aresample=48000,"
                          f"volume={float(volume):.4f},adelay={delay}:all=1[a{n}]")
        if tracks:
            mix = "".join(f"[a{n+1}]" for n in range(len(tracks)))
            mix += f"amix=inputs={len(tracks)}:normalize=0,alimiter=limit=0.88:level=0,apad=whole_dur={duration}[sound]"
        else:
            cmd.extend(["-f", "lavfi", "-i", f"anullsrc=r=48000:cl=stereo:d={duration}"])
            mix = "[1:a]anull[sound]"
        shutil.copyfile(Path(os.environ["WINDIR"]) / "Fonts/msyh.ttc", temp / "caption.ttc")
        video = [
            "[0:v]pad=iw:ih+74:0:0:color=0x16191e",
            f"drawtext=fontfile=caption.ttc:text='万象  /  火部 · 焚诀  /  {title}':fontsize=19:fontcolor=0xffbf73:x=18:y=h-56",
        ]
        for sub in range(8):
            pb = (sub // 4) % 2 == 1
            ctr = (sub // 2) % 2 == 1
            dfn = sub % 2 == 1
            s0, s1 = sub * FRAMES, (sub + 1) * FRAMES - 1
            passive_lbl = "焚天战意" if pb else "焚心余烬"
            side_lbl = "防守视角" if dfn else "进攻视角"
            desc_lbl = f"反制：{ctr_desc}" if ctr else f"成功：{ok_desc}"
            video.append(f"drawtext=fontfile=caption.ttc:text='{passive_lbl}  ·  {desc_lbl}':fontsize=14:fontcolor=0xb6c5d5:x=18:y=h-27:enable='between(n,{s0},{s1})'")
            video.append(f"drawtext=fontfile=caption.ttc:text='{side_lbl}':fontsize=20:fontcolor=white:x=w-tw-18:y=h-51:enable='between(n,{s0},{s1})'")
        filter_parts = tracks + [mix, ",".join(video) + "[picture]"]
        out_mp4 = report / f"fenjue-249-{slug}.mp4"
        cmd.extend(["-filter_complex", ";".join(filter_parts),
                    "-map", "[picture]", "-map", "[sound]", "-t", str(duration), "-c:v", "libx264", "-crf", "18",
                    "-pix_fmt", "yuv420p", "-movflags", "+faststart", "-c:a", "aac", "-b:a", "192k", str(out_mp4)])
        subprocess.run(cmd, cwd=temp, check=True)
        print(f"Assembled {out_mp4.name} ({len(tracks)} audio cues)")
