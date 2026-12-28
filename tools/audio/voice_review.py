"""Build a portable offline listening sheet from the exact game files. No cloud access."""
import base64
import html
import json
from pathlib import Path

from prepare_interface import ASSETS, ROOT, SOURCE, voice_edits


def embed(path: Path, mime: str) -> str:
    return f"data:{mime};base64," + base64.b64encode(path.read_bytes()).decode("ascii")


def main() -> None:
    definitions = json.loads((ASSETS / "sounds.json").read_text(encoding="utf-8"))
    names = json.loads((ASSETS / "lang/zh_cn.json").read_text(encoding="utf-8"))
    english = json.loads((ASSETS / "lang/en_us.json").read_text(encoding="utf-8"))
    audio = {path: embed(path, "audio/ogg") for _, _, path in voice_edits(definitions)}
    sections = []
    for sheet in sorted((SOURCE / "voices").glob("*.json")):
        hero = sheet.stem
        doc = json.loads(sheet.read_text(encoding="utf-8"))
        title = html.escape(names["character.myriad." + hero])
        portrait = embed(ASSETS / f"textures/gui/sprites/portraits/{hero}.png", "image/png")
        rows = []
        for event in doc["clips"]["zh_cn"]:
            buttons = []
            for lang, prefix in (("中文", ""), ("EN", "dialogue_en/")):
                sound, = definitions[prefix + event]["sounds"]
                name = sound if isinstance(sound, str) else sound["name"]
                data = audio[ASSETS / "sounds" / (name.removeprefix("myriad:") + ".ogg")]
                if event.startswith("voice_"):
                    label = "voice.myriad." + event[6:]
                else:
                    label = definitions[event]["subtitle"]
                translations = names if not prefix else english
                line = html.escape(translations[label].split(" · ")[-1])
                buttons.append(f'<button data-src="{data}"><b>▶ {lang}</b>{line}</button>')
            action = {"select": "选中", "lock": "锁定", "mvp": "MVP"}.get(event.rsplit("_", 1)[1])
            caption = action if event.startswith("voice_") else event
            rows.append(f'<div><small>{caption}</small>{"".join(buttons)}</div>')
        sections.append(f'<section id="{hero}"><h2><img src="{portrait}" alt="">{title}</h2>{"".join(rows)}</section>')
    out = ROOT / "outputs/voice-review.html"
    out.parent.mkdir(exist_ok=True)
    out.write_text(PAGE.replace("<!--rows-->", "".join(sections)), encoding="utf-8")
    print(f"{len(audio)} tracks in {out}")


PAGE = """<!doctype html><html lang="zh-CN"><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<link rel="icon" href="data:,"><title>万象 · 双语角色试听</title>
<style>
*{box-sizing:border-box}body{background:#0e171e;color:#e3edf1;margin:auto;max-width:1080px;
padding:0 5% 10vh;font:16px/1.55 system-ui,sans-serif}header{position:sticky;top:0;background:#0e171ef7;
padding:20px 0 12px;border-bottom:1px solid #b79963;display:flex;gap:14px;flex-wrap:wrap;align-items:center}
h1{font:600 22px serif;margin:0 auto 0 0}select,button{border:1px solid #324550;border-radius:6px;
background:#172731;color:inherit;cursor:pointer;font:inherit;padding:8px 12px}
h2{display:flex;align-items:center;gap:16px;font:600 23px serif}img{width:64px;height:64px;object-fit:cover;
border-radius:50%;border:1px solid #b79963}div{display:grid;grid-template-columns:20% 1fr 1fr;gap:8px;
align-items:stretch;margin-bottom:8px}button{text-align:left}small{align-self:center;color:#96b4be;
overflow-wrap:anywhere}b{font-size:12px;color:#f1cb88;margin-right:12px}button:hover,button.on{background:#224150;
border-color:#f1cb88}section{scroll-margin-top:100px;margin:36px 0}p{color:#afc3cb;font-size:14px}
@media(max-width:700px){div{grid-template-columns:1fr}small{margin-top:10px}section{scroll-margin-top:145px}}
</style>
<header><h1>万象 · 角色试听</h1><select aria-label="跳转角色"><option value="" disabled selected>跳转角色</option></select><button id="stop">停止</button></header>
<p>20 席 · 21 个声线 · 86 组对白　点击台词播放游戏原文件。切换台词会停止上一句。</p>
<main><!--rows--></main>
<script>
const player=new Audio(), menu=document.querySelector('select');
for(const s of document.querySelectorAll('section')) menu.add(new Option(s.querySelector('h2').textContent,s.id));
menu.onchange=()=>{document.getElementById(menu.value).scrollIntoView();menu.selectedIndex=0};
function stop(){player.pause();document.querySelector('.on')?.classList.remove('on')}
document.querySelector('#stop').onclick=stop;
player.onended=stop;
document.querySelector('main').onclick=async event=>{
 const button=event.target.closest('button');if(!button)return;
 stop();button.classList.add('on');player.src=button.dataset.src;
 try{await player.play()}catch(e){if(e.name!=='AbortError'){stop();alert('请用支持 Ogg Vorbis 的浏览器打开。')}}
}
</script></html>"""

if __name__ == "__main__":
    main()
