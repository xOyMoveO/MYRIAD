"""Build the offline review board from the same 20 portraits, stage colors and weapons as the game."""
from html import escape
import json
from pathlib import Path
import re

HERE=Path(__file__).resolve().parent
ROOT=HERE.parents[2]
SRC=ROOT/'src/main/java/com/myriad'
ASSETS=ROOT/'src/main/resources/assets/myriad'
SPRITES=ASSETS/'textures/gui/sprites'
def java(file):
    return (SRC/(file+'.java')).read_text(encoding='utf-8')

def board():
    zh=json.loads((ASSETS/'lang/zh_cn.json').read_text())
    roles=dict(re.findall(r'ROLE_MAP.put\(CharacterType\.(\w+), Role\.(\w+)\)',java('game/ai/AiHeroPool')))
    weapons=dict(re.findall(r'case "(\w+)" -> (\w+).get\(\)',java('registry/ModItems').split('Item initialWeaponItem(')[1].split('default ->')[0]))
    stages=java('client/gui/lobby/HeroStageArt').split('private static final EnumMap')[0]
    cards=[]
    for marker,entry in enumerate(stages.split('(CharacterType.')[1:]):
        hero,color,accent=entry.split(', ')[:3]
        key=hero.lower()
        assert hero in roles and key in weapons
        for folder in ['portraits','skill_choice/tooltip/scene']:
            assert (SPRITES/folder/(key+'.png')).is_file()
        paths=[]
        for pen,x,y,u,v in re.findall(r'(ink|fine)\((-?\d+),(-?\d+),(-?\d+),(-?\d+)\)',entry):
            stroke='var(--light)' if pen=='fine' else 'var(--main)'
            paths.append(f'<path stroke="{stroke}" stroke-width="{1 if pen=="fine" else 2}" d="M{x} {y} L{u} {v}"/>')
        assert paths
        cards.append(f'''<article style="--main:#{color[2:]};--light:#{accent[2:]}">
        <img class="scene" alt="" src="skill_choice/tooltip/scene/{key}.png">
        <img class="face" alt="{key}" src="portraits/{key}.png">
        <svg viewBox="-18 -18 36 36">{''.join(paths)}</svg>
        <h2>{escape(zh["character.myriad."+key])}</h2>
        <p>{escape(zh["archive.myriad."+roles[hero]])}　{weapons[key]}</p></article>''')
    assert len(cards)==20
    return '''<!doctype html><html lang="zh"><meta charset="UTF-8">
<base href="../../../src/main/resources/assets/myriad/textures/gui/sprites/">
<title>万象 · 角色档案与分享画板</title>
<style>
body{background:#071526;color:#f1d69e;font:16px system-ui;margin:4%}
main{display:grid;gap:18px;grid-template-columns:repeat(auto-fit,minmax(250px,1fr))}
article{isolation:isolate;position:relative;overflow:hidden;aspect-ratio:4/5;background:#091527;border:1px solid var(--main);text-align:center}
article:after,.scene{position:absolute;inset:0;width:100%;height:100%;object-fit:cover;z-index:-1}
article:after{content:"";background:linear-gradient(#06122533,#061225 80%)}
.face{margin:12% auto 0;width:54%;outline:1px solid var(--light);border-radius:50%}
svg{height:14%;display:block;margin:2% auto}h2{color:var(--light);margin:0;font-size:18px}p{font-size:13px}
</style><h1>万象 · 角色档案</h1><p>头像、场景、职业、纹章与初始武器。全身展示在图鉴模型页使用实时装备渲染。</p><main>'''+''.join(cards)+'</main></html>\n'

if __name__=='__main__':
    (HERE/'index.html').write_text(board(),encoding='utf-8')
