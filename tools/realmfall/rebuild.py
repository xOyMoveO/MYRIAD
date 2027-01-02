"""Rebuild offline Realmfall production indexes. Run at any cwd, no network."""
from pathlib import Path
import csv
import json
import re
import sys

ROOT = Path(__file__).resolve().parents[2]
D = ROOT / 'docs/design/realmfall'


def read(path):
    with path.open(encoding='utf-8', newline='') as f:
        return list(csv.reader(f, delimiter='\t'))


def table(path, rows):
    path.parent.mkdir(exist_ok=True, parents=True)
    with path.open('w', encoding='utf-8', newline='') as f:
        csv.writer(f, delimiter='\t', lineterminator='\n').writerows(rows)


def save(path, data):
    path.parent.mkdir(exist_ok=True, parents=True)
    path.write_text(data, encoding='utf-8', newline='\n')


def require(condition, why):
    if not condition:
        raise ValueError(why)


worlds = read(D/'content/worlds.tsv')[1:]
folders = sorted((D/'realms').glob('[0-9][0-9]-*'))
work = read(D/'roadmap/work.tsv')[1:]
require(len(work) == len({item[0] for item in work}) == 32, 'RF, 13 phases, 18 prototypes')
require(len(worlds) == len(folders) == 11, 'Expected eleven realms')
starts = [1, 19, 29, 43, 55, 70, 88, 106, 128, 151, 176, 201, 226, 251, 280, 301, 329, 357, 381, 409]
# Q1-8 form round one, Q9-18 round two.
starts.insert(1, 9)
ledger = []
links = []
bounds = [55, 88, 106, 128, 151, 176, 201, 226, 251, 280, 301, 329]
for i, folder in enumerate(folders):
    require(folder.name.startswith(f'{i+1:02d}-'), folder)
    if not (folder/'README.md').exists() or len(re.findall('^## ', (folder/'README.md').read_text(encoding='utf8'), re.M)) != 25:
        raise ValueError(f'{folder}: expected 25 sections')
    ids = [int(row[0]) for row in read(folder/'decisions.tsv')]
    require(ids == list(range(bounds[i], bounds[i+1])), folder)
    links.append((folder/'README.md').relative_to(D).as_posix())

for p in [D/'decisions/foundation.tsv', *(f/'decisions.tsv' for f in folders), D/'decisions/delivery.tsv']:
    for raw, name, choice in read(p):
        q = int(raw)
        stage = '跨阶段'
        page = 'rules.md'
        if 55 <= q <= 328:
            idx = bounds.index(max(x for x in bounds if x <= q))
            stage, page = 'P'+str(idx+1), links[idx]
        elif 357 <= q <= 380:
            stage, page = 'P12', 'exploration/README.md'
        elif 409 <= q:
            page = 'production/README.md'
        elif q >= 381 or 337 <= q <= 353:
            stage = 'P0'
            page = 'verification/README.md' if 404 <= q <= 406 else 'systems/README.md'
        elif q>=354:
            page='production/README.md'
        require(name and choice and q == len(ledger)+1, raw)
        ledger.append([f'Q{q:03d}',sum(x <= q for x in starts),name,choice,stage,page])
require(len(ledger) == 427, 'Decision count')
require(all((D/r[-1]).is_file() for r in ledger), 'Missing decision destination')
table(D/'decisions/index.tsv', [['Q','访谈轮','主题','确认决定（数值为试验起点）','阶段','详规']]+ledger)
roster = re.findall(r'\| ([^|\n]+?) \x60?\| \x60([a-z]+)\x60 (?=\|)',(ROOT/'docs/协作开发与内部命名.md').read_text(encoding='utf8'))
roster = [(n,k) for n,k in roster if k not in ('myriad','six_myriad')]
require(len(set(roster)) == len(roster) == 20, str(roster))
probes = ['落地与塔射线','水下姿态与上浮','穿门及出口合法性','接管与弹射','幻影、阴阳显形','行动时钟和残影','牵藤与树冠','引力和坠石','翻界、瞄准与承接','相对脚点与跨区','带状态转移与冻结']
special = dict(zip('yingxiao tianxing fenjue xuanchen sulan lingyuan hanze qingluo chixiao yunsheng shuo qinuo keheng yike rivet luoxia cendu jie yinzhe huzuo'.split(),['突进目标','武器特效锚点','火焰交互','布阵坐标','风场方向','剑体追踪','冰墙与通路','治疗范围','刀背叠层','区域支援','归鞘与刀痕','炮台、机甲与本体','缓时来源优先级','弹道与落点','路障与击退','箭轨与蓄力','长兵器命中','个人空间返回','持续效果归属','双身与纸人']))
require(set(special) == {k for n,k in roster}, str(roster))
axes = '水下 空中 重力 平台 门户 时间 幻影 转移 载具 地形 AI 表现'.split()
samples = json.loads((D/'verification/role-samples.json').read_text(encoding='utf8'))
require(set(samples['skills'])==set(special), 'Incomplete role evidence')
require(set(samples['suites'])=={'cloudforge','cherry'}, 'Both arena suites are required')
actions = {
    'SKY':('sky','风场起飞与滑翔','空中'), 'WHL':('whalesea','六次拆骨与坍塌预警',None),
    'GAT':('gatestation','换线前锁门与出口','门户'), 'MCH':('machinecity','取得驾驶席','载具'),
    'GST':('ghostmarket','重燃灯火与冷却',None), 'TIM':('timeruins','修复与后续目标',None),
    'LIF':('mothertree','种植与生长方向',None), 'STR':('starfall','首次轨道偏转',None),
    'INV':('inversion','倒置吸附与重力回收','重力'), 'WBR':('colossus','锁链登乘与攀背提示',None),
    'END':('convergence','首界上桥与公共返程提示',None)}
require({v[0] for v in actions.values()}==set(samples['panel']['scenes']), 'Missing panel scene')
source = ' / '.join(samples['suites'][m]['run'] for m in ('cloudforge','cherry'))
hero = [['角色','内部ID','世界','专项交叉复测']+axes+['代表技能（双图左右手）','独立操作（双图左右手）',
        'AI 出场/到庭（云铸峡）','AI 出场/到庭（樱隙）','证据（技能与操作 / AI 版本）']]
assets = [['编号','世界','内容','类型','品质','设计动作与用途','参考与制作','建议源目录','目标入口','设计尺寸与LOD','挂点与碰撞','状态源']]
modules = [['任务','阶段','目标','前置输入','交付与边界','验收证据']]
for i, row in enumerate(worlds):
    code, name, law, civ, voice, boss, strategy, wonder, memory, item, pet, plus, mix, arch, vehicle, creatures, actors, beats = row
    require(len(mix)==10 and set(mix)<=set('—○★'), name)
    stage = f'P{i+1}'
    for char,k in roster:
        key, action, axis = actions[code]
        observations = samples['panel']['scenes'][key]
        require(set(observations)<=set(special), 'Unknown role in trial')
        counts = observations.get(k, '0/0 0/0').split()
        require(len(counts)==2 and all(re.fullmatch(r'\d+/\d+',n) for n in counts), 'Invalid appearance pair')
        status = dict.fromkeys(axes,'未测')
        status['平台'] = '静态技能'
        if axis: status[axis]='单项操作'
        if k in observations: status['AI']='自然出场'
        if samples.get('client',{}).get(k)==key: status['表现']='樱隙左右主手已采集'
        hero.append([char,k,name,special[k]+' × '+probes[i]]+[status[a] for a in axes]+
                    [samples['skills'][k],action,*counts,source+' / '+samples['panel']['commit'][:8]])
    tasks = [
        ('双图灰盒', 'P0-02/03/15 + 地图指纹', arch+'，分两图登记保护区及退路', '俯视图、净空、换边与逐格复原'),
        ('移动与交互', '灰盒可走 + P0-04/12',vehicle+'，只开放双端同步通过的通路','输入轨迹、掉线恢复及反向通行'),
        ('生态及AI','导航与时钟',creatures+'，共享原供应预算','行为覆盖、守线与放弃目标的录像'),
        ('目标与反制','公共权益和复活系统',boss+' / '+strategy+'，仅一次归属','抢断、死亡转交、重放及敌方反制'),
        ('演出与声音','P0-13/14',beats+'，中英文、低动效、静音','分镜实录及预警可读性'),
        ('英雄与发现','P0-18',actors+' / '+wonder+'，隐藏内容不改结算','左右手、图鉴回读及个人数据隔离'),
        ('整局交付','对应模块和 P0-16/17',name+'，两图少人及满员、强烈或专项变体','L1–L6与Q425，不越级勾选')]
    for j, t in enumerate(tasks):
        modules.append([f'{stage}.{j+1:02d}',stage,*t])
    groups = [
        ('ARCH',arch,'B','结构前后态、裂纹、通行与复原'),
        ('MOV',vehicle,'A','停靠、启程、抵达、打断、回收'),
        ('CR',creatures,'B','待机、行走、起手、命中、退场'),
        ('BOSS',boss,'S','多阶段、弱点、受击、退场'),
        ('STR',strategy,'S','范围、反制锚点、释放与消散'),
        ('VFX',beats.replace('→','、'),'A','亮度与范围对应正式时刻'),
        ('SKY',name+'天幕','S','界兆、初临、深侵、完全与复原'),
        ('UI',name+'图标、'+strategy+'图标','C','选中、禁用、剩余时间'),
        ('PET',pet,'B','跟随、驻足、互动'),('COL',item,'B',wonder),
        ('VO',voice,'A','双语台词，竞技提示优先'),
        ('SFX','界兆、地形、交通、攻击、战略、奇观','B','近远衰减、遮挡、字幕'),
        ('MUS','主题、环境、战斗、首领、奇观','A','原创分轨，过门、循环与收束')]
    for tag, names, grade, purpose in groups:
        for j, unit in enumerate(names.split('、'),1):
            if unit in ['负界者·苍夔','天工武神','撼地号','衔界龙','巡海长鲸','渡界列车','驮林巨兽','森海长蛇']: grade0='S'
            else: grade0=grade
            key=f'{code}-{tag}-{j:03d}'
            physical=tag in ['ARCH','MOV','CR','BOSS']
            assets.append([key,name,unit,tag,grade0,purpose,links[i]+' · '+law,'art_source/realms/'+folders[i].name[3:]+'/'+tag.lower()+'/'+key.lower(), 'myriad:realm/'+key.lower(), ('详规 §18 / '+grade0) if physical else '纯表现', '脚面、交互点与受击盒分列' if physical else '无独立碰撞', 'production/status.tsv'])
require(len({a[0] for a in assets})==len(assets), 'Asset identifier collision')
table(D/'balance/heroes.tsv',hero)
table(D/'production/assets.tsv', assets)
table(D/'roadmap/modules.tsv', modules)
status = {r[0]:r[1:] for r in read(D/'production/status.tsv')[1:]}
issues = {r[0]:r[1] for r in read(D/'roadmap/issues.tsv')[1:]}
require(set(issues)=={t[0] for t in work} and len(set(issues.values()))==32, 'Issue mapping')
data = dict(worlds=worlds,decisions=ledger,work=work,status=status,issues=issues,paths=links,assets=len(assets)-1)
template = Path(__file__).with_name('overview.in.html').read_text(encoding='utf8')
save(D/'overview.html',template.replace('/*RECORDS*/',json.dumps(data, ensure_ascii=False).replace('</','<\\/')))
print(f'{len(ledger)} decisions, {len(hero)-1} matchups, {len(assets)-1} planned assets, {len(modules)-1} modules, {len(issues)} published issues')

# Check hand-authored observations against the regenerated decision index.
sys.path.insert(0, str(ROOT / "tools/fabric"))
from phase_checks import requirements
print("Acceptance observations:", len(list(requirements())))
