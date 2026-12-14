"""Encode opt-in Fabric screenshots and only the Shuo sounds resolved during that run."""
from pathlib import Path
import csv
import re
import subprocess
import os
import tempfile
import shutil

root = Path(__file__).resolve().parents[3]
report = root / 'build/reports'
shots = root / 'run-fabric-client-render-smoke/screenshots'
frames = sorted(shots.glob('*_eclipse-frame-*.png'))
if len(frames) != 300 or any(not f.name.endswith(f'frame-{i:03}.png') for i, f in enumerate(frames)):
    raise SystemExit('Expected all five 60-frame practice scenes')
manifest = report / 'shuo-frames.txt'
manifest.write_text(''.join(f"file '{p.as_posix()}'\nduration 0.05\n" for p in frames), encoding='utf8')
cmd = ['ffmpeg', '-hide_banner', '-loglevel', 'error', '-y', '-f', 'concat', '-safe', '0', '-i', manifest.name]
audio = []
heard = set()
for frame, sound, volume, pitch in csv.reader((report / 'shuo-cues.csv').read_text().splitlines()):
    if not re.fullmatch(r'skill/shuo/[a-z_0-9]+', sound):
        raise ValueError(sound)
    if (frame,sound) in heard:
        continue
    heard.add((frame,sound))
    cmd.extend(['-i', str(root / 'src/main/resources/assets/myriad/sounds' / (sound + '.ogg'))])
    n = len(audio) + 1
    audio.append(f'[{n}:a]aresample=48000,asetrate={round(48000*float(pitch))},aresample=48000,'
                 f'volume={float(volume):.4f},adelay={int(frame)*50}:all=1[a{n}]')
if not audio:
    raise SystemExit('No resolved skill sounds from this client')
mix = ''.join(f'[a{i+1}]' for i in range(len(audio)))
mix += f'amix=inputs={len(audio)}:normalize=0,alimiter=limit=0.9,apad=whole_dur=15[sound]'
titles = ['白昼   /   鞘返、拔刀与归鞘', '夜间   /   月蚀断生',
          '白昼   /   六人演出 · 第一侧', '夜间   /   六人演出 · 对侧 · 低粒子', '低粒子   /   残月三式']
video = ['[0:v]setpts=N/(20*TB)', 'fps=20', 'pad=iw:ih+74:0:0:color=0x101322',
         "drawtext=font='Microsoft YaHei':text='MYRIAD    /    朔':fontcolor=0xFFE7AB:fontsize=19:x=20:y=h-56",
         "drawtext=font='Microsoft YaHei':text='隔离训练场   ·   脚本演示   ·   按游戏事件重混音效':fontcolor=0x86CFFF:fontsize=14:x=20:y=h-28"]
for i,title in enumerate(titles):
    video.append(f"drawtext=font='Microsoft YaHei':text='{title}':fontsize=20:fontcolor=white:x=w-tw-20:y=h-50:enable='between(n,{60*i},{60*i+59})'")
cmd += ['-filter_complex',';'.join(audio+[mix,','.join(video)+'[picture]']),'-map','[picture]','-map','[sound]',
        '-t','15','-c:v','libx264','-crf','16','-pix_fmt','yuv420p','-movflags','+faststart','-c:a','aac','-b:a','192k','shuo-showcase.mp4']
font = Path(os.environ.get('MYRIAD_CAPTURE_FONT',Path(os.environ.get('WINDIR','')) / 'Fonts/msyh.ttc'))
with tempfile.TemporaryDirectory(dir=report) as temp:
    if font.is_file():
        local = Path(temp) / 'caption.ttc'
        shutil.copyfile(font,local)
        filters = cmd.index('-filter_complex') + 1
        cmd[filters] = cmd[filters].replace("font='Microsoft YaHei'", "fontfile="+local.relative_to(report).as_posix())
    subprocess.run(cmd, cwd=report, check=True)
