"""One-file, offline comparison of a versioned MYRIAD roster report."""

import base64
import gzip
import json


def render(report: dict) -> str:
    """Embed the original data without allowing arbitrary content to terminate the JSON script."""
    if report.get("formatVersion") != 1:
        raise ValueError("Unsupported roster report format")
    for key in ("roles", "metrics", "snapshot"):
        if not isinstance(report.get(key), dict):
            raise ValueError(f"Expected an object at {key}")
    if not isinstance(report.get("stages"), list):
        raise ValueError("Expected an array at stages")
    data = json.dumps(report, ensure_ascii=False, separators=(",", ":"), allow_nan=False)
    data = data.replace("&", r"\u0026").replace("<", r"\u003c").replace(">", r"\u003e")
    if len(data) > 256_000:
        encoded = base64.b64encode(gzip.compress(data.encode(), compresslevel=6, mtime=0)).decode("ascii")
        return _HTML.replace('id="report"', 'id="report" data-encoding="gzip"').replace("<!--REPORT-->", encoded)
    return _HTML.replace("<!--REPORT-->", data)


_HTML = r'''<!doctype html>
<html lang="zh-CN">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<meta http-equiv="Content-Security-Policy" content="default-src 'none'; style-src 'unsafe-inline'; script-src 'unsafe-inline'; img-src data:">
<meta name="view" content="">
<link rel="icon" href="data:,">
<title>万象 · 角色分支对照</title>
<style>
:root{--ink:#192f46;--muted:#51677a;--teal:#056962;--paper:#f1f5f8;--line:#d7e1e8;--orange:#944615;--accent:#f8ae48;--blue:#1c5e94}
*{box-sizing:border-box}
body{margin:0;background:var(--paper);color:var(--ink);font:14px/1.55 system-ui,"PingFang SC","Microsoft YaHei",sans-serif;font-variant-numeric:tabular-nums}
h1,h2,h3,p,ul,dl{margin:0}h1{font-size:23px;letter-spacing:.03em}h2{font-size:20px}h3{font-size:14px}
button,select,input{font:inherit;color:inherit}
button,select,summary{cursor:pointer}
button,select{border:1px solid #b7c8d3;background:white;border-radius:6px;padding:7px 10px;min-height:38px}
button:hover,select:hover{border-color:var(--teal);color:var(--teal)}
:focus-visible{outline:3px solid #1661ac;outline-offset:3px}
button:disabled{cursor:default;opacity:.5}
summary{font-weight:650;color:var(--teal)}
small,.muted{color:var(--muted);font-size:12px}
code{font-size:12px;overflow-wrap:anywhere}
.wrap{width:min(100%,1584px);margin:auto;padding:0 clamp(14px,2.7vw,44px)}
.flex{display:flex;align-items:center;gap:10px;flex-wrap:wrap}
.between{justify-content:space-between}
header{background:#153651;color:#fff}
header .wrap{min-height:78px;padding-top:13px;padding-bottom:13px}
.logo{margin-right:5px;flex-shrink:0}
header button{border-color:#87a5b9;background:transparent;color:#fff}
header button:hover,header button:focus-visible{background:#fff;color:var(--ink)}
header :focus-visible{outline-color:var(--accent)}
header small{color:#cae1ee}
header #save{background:#def3ef;color:#144749;border-color:#def3ef;font-weight:650}
.versions{padding:11px 0 14px}
.versions summary{display:flex;align-items:center;gap:9px;flex-wrap:wrap;font-size:13px;font-weight:500}
.versions summary::-webkit-details-marker{display:none}
.versions summary:before{content:"＋";font-weight:800}
.versions[open] summary:before{content:"−"}
.versions summary span{color:var(--muted)}
.versions .dirty,.warn{color:var(--orange)}
.sourceBox{margin-top:12px;background:#fff;border-left:4px solid var(--teal);padding:15px 20px}
.sources{display:grid;grid-template-columns:repeat(2,minmax(0,1fr));gap:14px;margin-bottom:12px}
.sourceBox p,.sourceBox ul{margin-top:6px;overflow-wrap:anywhere}
.sourceBox h3{color:var(--teal)}
ul{padding-left:1.3em}
li+li{margin-top:5px}
.controls{background:#fff;border:1px solid var(--line);border-radius:12px 12px 0 0}
.filters{padding:15px 18px;display:flex;gap:16px 24px;align-items:flex-end;flex-wrap:wrap}
label{display:flex;flex-direction:column;gap:5px;font-size:12px;font-weight:600;color:var(--muted)}
label select{font-weight:500;font-size:14px;color:var(--ink)}
.filters label{flex:1;min-width:112px}
.filters label:first-child{flex:1.55;min-width:184px}
.filters label:nth-child(2){flex:1.65;min-width:174px}
.textBtn{background:none;color:var(--teal);border-color:transparent;padding:7px 4px}
.textBtn:hover{text-decoration:underline;border-color:transparent}
.lead{display:flex;align-items:center;gap:9px 15px;background:#e1efef;color:#134c50;padding:11px 18px;flex-wrap:wrap}
.lead b{font-size:15px}
.lead button{background:#fff;border:1px solid #8dbdba;color:#164e51;min-height:31px;padding:3px 9px}
.lead .scope{margin-left:auto;font-size:12px}
#changes{margin:0 auto 14px;padding:7px 12px;border:1px solid #becfdc;border-radius:7px;background:#fff}
#changes summary{font-size:13px}
#changes .flex{margin:10px 0;gap:8px}
#changes button{font-size:13px;text-align:left;padding:8px 12px}
#changes button small{display:block}
.workspace{background:#fff;display:grid;grid-template-columns:minmax(0,1fr) clamp(318px,27vw,410px);border:1px solid var(--line);border-top:0;border-radius:0 0 12px 12px;margin-bottom:18px}
.matrix{min-width:0;padding:17px 18px 14px}
.toolbar{gap:9px;margin-bottom:12px}
.toolbar select{padding:5px 8px;font-size:13px;min-height:35px}
.toolbar .flex{gap:8px}
.mode{display:inline-flex;background:#edf2f5;border-radius:7px;padding:3px}
.mode button{border:0;border-radius:5px;background:transparent;font-size:13px;min-height:30px;padding:4px 11px}
.mode button[aria-pressed=true]{color:#fff;background:var(--ink);font-weight:650}
.tabs{display:inline-flex;gap:6px;padding:12px 18px 0;border-bottom:1px solid var(--line);width:100%;background:#fff}
.tabs button{border:1px solid transparent;border-bottom:2px solid transparent;border-radius:6px 6px 0 0;background:transparent;min-height:36px;padding:6px 14px;font-weight:600;color:var(--muted)}
.tabs button[aria-selected=true]{color:var(--teal);border-bottom-color:var(--teal);background:#f2f8f8}
.crossPanel{min-width:0;padding:17px 18px 14px}
.crossPanel h3{margin:14px 0 8px;color:var(--teal);font-size:14px}
.crossTable{min-width:740px;border-collapse:collapse}
.crossTable th,.crossTable td{border-bottom:1px solid #e5ebef;padding:7px 8px;text-align:right;white-space:nowrap}
.crossTable th:first-child,.crossTable td:first-child,.crossTable th:nth-child(2),.crossTable td:nth-child(2){text-align:left}
.crossTable thead th button{border:0;background:none;padding:0;min-height:auto;font-weight:600;color:inherit}
.crossTable thead th button:hover{color:var(--teal);text-decoration:underline}
.crossTable tbody tr:hover{background:#eef6f5}
.crossTable tbody tr.selected{background:#e2f0ef}
.crossTable .roleLink{border:0;background:none;padding:0;min-height:auto;font-weight:650;color:var(--ink);text-align:left}
.crossTable .roleLink:hover{color:var(--teal);text-decoration:underline}
.barWrap{display:inline-flex;flex-direction:column;align-items:flex-end;gap:3px;min-width:72px}
.barTrack{width:72px;height:5px;background:#e6edf2;border-radius:3px;overflow:hidden}
.barFill{height:100%;background:var(--teal);border-radius:3px}
.tag{display:inline-block;padding:1px 6px;border-radius:4px;background:#e1efef;color:#134c50;font-size:11px;margin-right:4px}
.legend{display:flex;gap:6px;align-items:center;white-space:nowrap;font-size:12px;color:var(--muted)}
.scale{width:66px;display:inline-block;height:9px;border-radius:3px;background:linear-gradient(to right,#eef6f6,#9dd9cf,#056962)}
.scale.diverge{background:linear-gradient(to right,#bfdbf4,#f4f7f9,#fbc592)}
.meta{font-size:12px;color:var(--muted);margin-bottom:10px;gap:6px}
.scroll{overflow:auto;max-height:820px}
table{border-collapse:separate;border-spacing:0;width:100%;font-size:13px}
th,td{text-align:right;padding:6px}
th{text-align:left;font-weight:600}
tr th:first-child{text-align:left}
thead th{color:var(--muted);font-size:12px}
#grid{min-width:666px;table-layout:fixed}
#grid thead{position:sticky;top:0;background:#fff;z-index:3}
#grid thead th{text-align:center;padding:5px 0}
#grid thead tr:first-child th:not(:first-child){border-top:2px solid #a6cbd1;background:#f2f8f8}
#grid thead tr:first-child th:nth-child(3){border-top-color:#adc6e1;background:#f0f5fa}
#grid tbody th:first-child,#grid thead tr:first-child th:first-child{position:sticky;left:0;background:#fff;z-index:2;width:103px;padding-left:5px;text-align:left}
#grid thead th:last-child[rowspan]{width:73px}
#grid tbody tr:hover th,#grid tbody tr.selected th{background:#e8f3f2}
#grid tbody th{padding:4px 5px;font-size:14px}
#grid tbody th small{display:block;font-size:11px;font-weight:400;line-height:1.35}
#grid .mark{font-size:11px;font-weight:700;color:var(--orange);padding-left:4px}
#grid td{padding:2px;text-align:center}
#grid td:nth-child(6){padding-left:6px}
#grid .summaryVal{font-weight:600;color:var(--muted)}
.cell{width:100%;min-height:41px;border:0;border-radius:4px;padding:6px 2px;background:var(--tile,#edf2f4);color:var(--fg,var(--ink));font-size:clamp(12px,.93vw,14px);white-space:nowrap}
.cell:focus-visible,.cell:hover{outline:2px solid #153651;outline-offset:0;position:relative;z-index:1;color:var(--fg,var(--ink))}
.cell[aria-pressed=true]{box-shadow:inset 0 0 0 2px #153651,inset 0 0 0 4px #ffcc6f;font-weight:750}
.cell.unknown{background:repeating-linear-gradient(135deg,#fafbfc,#fafbfc 4px,#edf1f4 4px,#edf1f4 6px);color:#67798a}
.footnote{margin:12px 0 4px;color:var(--muted);font-size:12px}
#detail{border-left:1px solid var(--line);background:#f8fafc;padding:20px;min-width:0;overflow-wrap:anywhere}
#detail h2{font-size:23px}
#detail h2 i{display:inline-block;color:#08675e;background:#d9eee9;border-radius:5px;font-size:15px;padding:3px 9px;font-style:normal;vertical-align:middle;margin-left:7px;letter-spacing:.08em}
#detail h3{margin:16px 0 7px}
#detail summary{padding:12px 0}
#detail details{border-top:1px solid var(--line)}
#detail details>div{margin-bottom:14px}
#detail details ul{margin-bottom:14px}
#detail .focus{border-bottom:1px solid var(--line);padding:12px 0 16px}
.focus strong{font-size:30px;letter-spacing:-.025em}
.focus .unit{font-size:14px;margin-left:6px;font-weight:450}
.focus .sub{color:var(--muted);font-size:13px}
.deltaUp{color:var(--orange)}
.deltaDown{color:var(--blue)}
.metrics{margin:8px 0 16px}
.metrics th,.metrics td{padding:7px 3px;border-bottom:1px solid #e5ebef}
.metrics tr th:not(:first-child){text-align:right}
.metrics tbody th{font-weight:500}
.metrics tr.chosen{background:#e0efee;font-weight:700}
.metrics th small{display:block;font-size:11px}
.metrics th button{border:0;background:none;padding:0;min-height:auto;text-align:left;line-height:1.3}
.metrics th button:hover{text-decoration:underline}
.alts{display:grid;grid-template-columns:repeat(3,1fr);gap:7px;margin-bottom:8px}
.alts button{line-height:1.45;padding:7px 3px}
.alts small,.alts strong{display:block}
.alts strong{font-size:15px}
.extras{padding:8px 0 12px}
.purchases{font-size:13px;padding-bottom:10px}
.gaps{font-size:13px;color:#7e421d}
.timeline{max-height:243px;overflow:auto;margin:0;padding:0}
.timeline li{display:grid;grid-template-columns:54px 1fr;gap:7px;font-size:13px;list-style:none;border-bottom:1px solid var(--line);padding:5px 0}
.timeline time{color:var(--teal)}
.trend{display:block;width:100%;margin-top:9px}
.trend text{font:12px system-ui;fill:var(--muted)}
.empty{text-align:center;color:var(--muted);padding:40px 10px}
.empty button{display:block;margin:16px auto}
footer{font-size:12px;color:var(--muted);padding:0 0 30px}
#jump{display:none}
[hidden]{display:none!important}
@media(max-width:1140px){
.workspace{grid-template-columns:minmax(0,1fr) 316px}
#detail,.matrix{padding:12px}
.filters{gap:10px}
}
@media(max-width:980px){
.workspace{display:block}
#detail{border-left:0;border-top:1px solid var(--line)}
#jump{display:inline-block}
.scroll{max-height:520px}
#detail .metrics{max-width:620px}
}
@media(max-width:620px){
.wrap{padding:0 10px}
header .wrap{padding:12px;gap:9px}h1{font-size:20px}
header .logo{width:30px;height:34px;margin:0}
header .wrap>.flex:first-child{flex-wrap:nowrap;align-items:flex-start}
header .wrap>.flex:last-child{margin-left:39px}
#caption{display:block;line-height:1.4}
.versions summary span:last-child{display:none}
header button{font-size:13px;min-height:34px}
.versions{padding:8px 2px}.versions summary{gap:4px 7px}
.sources{grid-template-columns:1fr}
.filters{display:grid;grid-template-columns:1fr 1fr;padding:12px}
.filters label:first-child,.filters label:nth-child(2),.filters label{min-width:0}
.filters select{width:100%;font-size:13px;padding:8px 5px}
.lead{padding:9px 12px;font-size:13px}
.lead .scope{margin-left:0}
.matrix{padding:12px 8px}
.toolbar .flex{gap:5px}
#grid{min-width:641px}
#grid tbody th:first-child,#grid thead tr:first-child th:first-child{width:86px}
#grid td{padding:1.5px}
#grid tbody th small{font-size:10px}
#grid .cell{min-height:44px}
#detail{padding:14px}
}
@media print{header,.workspace,#detail,.filters{background:white;color:black}header small{color:black}header button,.toolbar button,.textBtn,#jump{display:none}.workspace{display:block}.scroll{max-height:none;overflow:visible}.cell{print-color-adjust:exact}.matrix{padding:0}.sourceBox{break-inside:avoid}#detail{border:0}}
</style>
</head>
<body>
<header><div class="wrap flex between">
<div class="flex">
<svg class="logo" width="42" height="46" viewBox="0 0 42 46" aria-hidden="true">
<path fill="none" stroke="#8dd4c7" stroke-width="2" d="M21 2 40 21 21 40 2 21Z M8 33 21 44 34 33"/>
<path fill="#ffcc78" d="M21 8 24 18 33 21 24 24 21 34 18 24 9 21 18 18Z"/>
</svg>
<div><h1>万象 · 角色分支对照</h1><small id="caption"></small></div></div>
<div class="flex"><button id="csv">导出筛选结果</button><button id="save">保存当前视图</button></div>
</div></header>
<main class="wrap">
<details class="versions" id="source"><summary id="version"></summary><div id="manifest" class="sourceBox"></div></details>
<details id="changes" hidden></details>
<section class="controls" aria-label="筛选场景">
<div class="filters">
<label>比较指标<select id="metric"></select></label>
<label>发育阶段<select id="stage"></select></label>
<label>购点<select id="loadout"><option value="budget">预算内购点</option><option value="zero">零购买</option></select></label>
<label>交战条件<select id="opponent"><option value="solo">独自出手</option><option value="ally_cc">队友先控</option></select></label>
<label>额外延迟<select id="delay"><option value="human_default">默认反应</option><option value="zero_extra_delay">无额外延迟</option></select></label>
<button class="textBtn" id="reset">重置</button>
</div>
<div class="lead" id="lead" role="status"></div>
<div class="tabs" role="tablist" aria-label="视图切换">
<button role="tab" data-view="matrix" aria-selected="true">角色分支矩阵</button>
<button role="tab" data-view="cross" aria-selected="false">跨定位六维总览</button>
</div>
</section>
<div class="workspace">
<section class="matrix" id="matrixPanel" aria-label="角色分支矩阵">
<div class="toolbar flex between">
<div class="mode" role="group" aria-label="对照口径">
<button data-mode="value" aria-pressed="true">当前值</button><button data-mode="delta" aria-pressed="false">较基线</button><button data-mode="peer" aria-pressed="false">同定位差</button><button data-mode="all" aria-pressed="false">全阵容差</button>
</div>
<div class="flex">
<select id="archetype" aria-label="按角色定位筛选"></select>
<select id="scope" aria-label="按复核线索筛选"><option value="all">全部线索</option><option value="changed">本项有变化</option><option value="missing">本项无数值</option><option value="notes">有提醒或缺口</option></select>
<select id="sort" aria-label="角色排序"><option value="spread">分支跨度优先</option><option value="change">基线变化优先</option><option value="peer">定位偏差优先</option><option value="all">全阵容偏差优先</option><option value="max">读数从高到低</option><option value="min">读数从低到高</option><option value="name">按角色名</option></select>
</div>
</div>
<div class="flex between meta"><span id="count"></span><div class="legend" id="legend"></div></div>
<div class="scroll" tabindex="0" role="region" aria-label="分支读数，可横向滚动">
<table id="grid" aria-label="同一场景下被动、主要和终极技能分支对照">
<thead><tr><th rowspan="2" scope="col">角色</th><th colspan="4" scope="colgroup">被动 A</th><th colspan="4" scope="colgroup">被动 B</th><th rowspan="2" scope="col" id="summary"></th></tr>
<tr id="branches"></tr></thead><tbody></tbody></table></div>
<div id="empty" hidden class="empty">没有匹配的角色。试试放宽定位或线索筛选。<button id="clear">显示全部角色</button></div>
<div class="flex between"><p class="footnote" id="note"></p><button id="jump" class="textBtn">看选中分支</button></div>
</section>
<section class="crossPanel" id="crossPanel" hidden aria-label="跨定位六维横向总览">
<div class="toolbar flex between">
<div class="mode" role="group" aria-label="横向读数口径">
<button data-cross-mode="raw" aria-pressed="true">原始中位数</button><button data-cross-mode="budget" aria-pressed="false">脆皮预算点 / 倍率</button><button data-cross-mode="pct" aria-pressed="false">全阵容百分位</button>
</div>
<div class="flex">
<select id="crossArchetype" aria-label="按定位筛选横向表"></select>
</div>
</div>
<p class="muted" id="crossNote"></p>
<h3>六类子原型对照（当前筛选条件下各角色八分支中位数的定位中位与区间）</h3>
<div class="scroll"><table class="crossTable" id="archTable"><thead><tr><th>定位</th><th>人数</th><th>1.5 秒爆发</th><th>6 秒均伤</th><th>净控制</th><th>有效支援</th><th>混合生存</th><th>技能位移</th></tr></thead><tbody></tbody></table></div>
<h3>全阵容跨定位六维对照（点击列头排序，点击角色在右侧查看详情与连招轨迹）</h3>
<div class="scroll"><table class="crossTable" id="crossTable"><thead id="crossHead"></thead><tbody></tbody></table></div>
</section>
<aside id="detail" aria-label="选中角色详情" tabindex="-1"></aside>
</div>
<footer>适用于同一组条件下的离线复核。数值提醒仅供人工判断，不限制保存、构建、试玩或发布。保存视图会保留全部场景，可离线分享。</footer>
<noscript>请在允许脚本的本地浏览器中打开此文件。报告不需要网络连接。</noscript>
</main>
<script type="application/json" id="report"><!--REPORT--></script>
<script>
'use strict';
const $ = id => document.getElementById(id);
const esc = value => String(value ?? '—').replace(/[&<>"']/g, c =>
    ({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[c]));
const valid = Number.isFinite;
const rounded = n => Math.round(n * 1e5) / 1e5;
function number(v, signed=false, precise=false) {
    if (!valid(v)) return '—';
    const digits = precise ? 5 : Math.abs(v) >= 100 ? 1 : Math.abs(v) >= 1 ? 2 : 3;
    const text = v.toFixed(digits);
    if (Number(text) === 0 && v !== 0) return (v < 0 ? '−' : signed ? '+' : '') + Math.abs(v).toPrecision(2);
    return (signed && v > 0 ? '+' : '') + String(Number(text)).replace('-', '−');
}
const show = (v, signed=false) => esc(number(v,signed));
// A complete trajectory can end with the target still alive. Preserve that distinct outcome.
function survived(c,key) {
    return key==='firstLethalTick' && c?.firstLethalTick===null &&
        valid(c.targetHp) && valid(c.damageHp) && c.damageHp<c.targetHp;
}
const reading = (c,key) => survived(c,key) ? '未致死' : show(c?.[key]);
const unit = key => report.metrics[key]?.unit ?? '';
const label = key => report.metrics[key]?.label ?? key;
const branches = ['AAA','AAB','ABA','ABB','BAA','BAB','BBA','BBB'];
const slots = ['被动','Q','W','E','R'];
const stageNames = {early:'前期',middle:'中期',terminal:'终局'};
const attrNames = {strength:'力量',wisdom:'智慧',speed:'攻速',defense:'防御',cooldown:'急速',movement_speed:'移速'};
const statNames = {health:'生命',mana:'法力',physicalAttack:'物攻',spellPower:'法强',
    physicalDefense:'物防',magicDefense:'魔抗',attackSpeed:'攻速',moveSpeed:'移速',ehpMixed:'混合有效生命'};
const eventNames = {position:'位移',shield:'护盾',point_confirmed:'确认落点',hit:'命中',released:'释放',
    isolation:'孤立',effective_support_mark:'有效支援',heal:'治疗',stance_exited:'结束姿态',shatter:'碎冰',
    instant_sweet_granted:'获得瞬弦',committed:'施放',instant_sweet_consumed:'消耗瞬弦',hurt_recovery:'受击恢复',
    control:'控制',stance:'切换姿态',recast:'续段',bow_press:'拉弓',shadow_refund:'影分身返还',
    sweet_spot_open:'甜区开启',stance_entered:'进入姿态',incoming:'承伤',dagger_launch:'匕首出手',
    passive_mark:'被动标记',basic_release:'普攻',death_mark_end:'死影结算',muzzle:'出膛',input_accepted:'接受输入',
    windup:'起手',shadow_contact:'影分身命中',point_requested:'选择落点',shadow_spawn:'生成影分身'};
const controls = ['metric','stage','loadout','opponent','delay','archetype','scope','sort'];
const crossAxes = [
    {key:'burstHp',label:'1.5 秒爆发',unit:'HP',bUnit:'%脆皮血'},
    {key:'sustainedHpPerSecond',label:'6 秒均伤',unit:'HP/s',bUnit:'%脆皮血/6s'},
    {key:'controlActionSeconds',label:'净控制',unit:'秒',bUnit:'秒'},
    {key:'effectiveSupportHp',label:'有效支援',unit:'HP',bUnit:'%脆皮血'},
    {key:'ehpMixed',label:'混合生存',unit:'HP',bUnit:'×脆皮EHP'},
    {key:'mobilityBlocks',label:'技能位移',unit:'格',bUnit:'格'},
];
const rowsById = new Map();
let report, roles, visible, mode = 'value', viewTab = 'matrix', crossMode = 'raw', crossSort = 'burstHp', crossDesc = true;
let selected = '', branch = 'AAA', stat = 'health';
function median(values) {
    if (!values.length) return null;
    values.sort((a,b) => a-b);
    const i = Math.floor(values.length/2);
    return values.length%2 ? values[i] : (values[i-1]+values[i])/2;
}
function options(node, entries) {
    node.replaceChildren(...entries.map(([value,text]) => new Option(text,value)));
}
function messages(items) {
    if (!items?.length) return '';
    return '<ul>'+items.map(s => '<li>'+esc(typeof s==='string' ? s : JSON.stringify(s))+'</li>').join('')+'</ul>';
}
function manifest() {
    const short = s => String(s?.sourceSha || '未知').slice(0,9)+' / 规则 '+String(s?.rulesSha256||'未知').slice(0,8);
    const dirty = s => s.sourceDirty === true ? '含未提交改动' : s.sourceDirty === false ? '工作区干净' : '工作区状态未知';
    const fact = (s, title) => s ? '<div><h3>'+title+' · '+esc(s.file || '快照')+'</h3>'+
        '<p>'+esc(dirty(s))+'，提交 <code>'+esc(s.sourceSha)+'</code></p>'+
        '<p>规则摘要 <code>'+esc(s.rulesSha256)+'</code></p>'+
        (s.sha256 ? '<p>文件摘要 <code>'+esc(s.sha256)+'</code></p>' : '')+'</div>'
        : '<div><h3>'+title+'</h3><p>未提供基线。仍可对照同一角色的八种分支。</p></div>';
    const a = report.assumptions || {}, d = a.delayProfiles?.human_default;
    const same = report.baseline && report.snapshot.rulesSha256 && report.snapshot.rulesSha256 === report.baseline.rulesSha256;
    const id = report.snapshot;
    $('caption').textContent = roles.length+' 名角色 / '+roles.reduce((sum,r)=>sum+r.cases.length,0).toLocaleString('zh-CN')+
        ' 个场景　'+(report.basis || '离线场景复算');
    $('version').innerHTML = '<b>来源与口径</b><span>当前 '+esc(short(id))+'</span><span class="'+
        (id.sourceDirty ? 'dirty' : '')+'">'+esc(dirty(id))+'</span><span>'+
        (same ? '两版规则摘要相同' : report.baseline ? '基线 '+esc(short(report.baseline)) : '未提供基线')+'</span>';
    const target = roles.find(r=>r.id===a.targetRole)?.name || a.targetRole;
    $('manifest').innerHTML = '<div class="sources">'+fact(id,'当前')+fact(report.baseline,'基线')+'</div>'+
        '<p>场景与模型摘要 <code>'+esc(report.scenarioSha256)+'</code></p>'+
        '<p>时效以快照及场景摘要为准。'+(report.generatedAt?'生成时间 '+esc(report.generatedAt)+'。':'报告未记录生成日期。')+
        '源码、数值或连招模型更新后需重新计算。此文件不读取本机工作区。</p>'+
        (target ? '<p>对照目标为'+esc(target)+'。'+(valid(a.distance)?'固定起始距离 '+show(a.distance)+' 格。':
        '各角色采用各自场景的起始距离，详见选中分支。')+'</p>' : '')+
        (d ? '<p>默认反应的落点确认延迟 '+show(d.point)+' 刻，判断延迟 '+show(d.judgment)+' 刻。队友先控 '+
        show(a.opponents?.ally_cc?.stunTicks)+' 刻。每秒 20 刻。</p>' : '')+
        '<p>同定位差取当前角色减去其他同定位角色的中位数，匹配相同分支字母和场景。角色技能与初始距离仍可能不同，不能据此认定强弱。</p>'+
        '<p>基线差按当前值减基线值计算。首次致死越小表示越早。混合有效生命按等量物理与法术伤害、无穿透及无临时增益估算。</p>'+
        '<p>斜线格表示缺值或不可比。实际测得的零值显示为 0。已复算且窗口结束时目标存活的案例显示“未致死”，不参与致死时刻的中位数和差值统计。</p>'+
        messages(report.warnings);
}
function globalChanges() {
    const panel=$('changes');
    panel.replaceChildren();
    panel.hidden=true;
    if (!report.baseline) return;
    const peaks = new Map(), edited = new Set();
    let count=0;
    const keys=Object.keys(report.metrics);
    for (const role of roles) for (const c of role.cases) {
        let changed=false;
        for (const key of keys) {
            const diff=delta(c,key);
            if (!valid(diff)||diff===0) continue;
            changed=true;
            if (!peaks.has(key) || Math.abs(diff)>Math.abs(peaks.get(key).diff)) peaks.set(key,{role,c,diff});
        }
        if(changed){edited.add(role.id);count++;}
    }
    if (!peaks.size) return;
    const title=document.createElement('summary');
    title.textContent='跨场景复核　'+edited.size+' 名角色的 '+count+' 个场景有变化，涉及 '+peaks.size+' 项指标';
    const list=document.createElement('div');
    list.className='flex';
    for (const [key,{role,c,diff}] of peaks) {
        const button=document.createElement('button');
        button.innerHTML=esc(label(key))+'　'+deltaText(diff)+' '+esc(unit(key))+
            '<small>'+esc(role.name)+' '+esc(c.branch)+' · '+esc(stageNames[c.stage]||c.stage)+'</small>';
        button.onclick=()=>{
            panel.open=false;
            reset({selected:role.id,branch:c.branch,mode:'delta',metric:key,sort:'change',
                stage:c.stage,loadout:c.loadout,opponent:c.opponent,delay:c.delay});
            select(role.id,c.branch,true);
        };
        list.append(button);
    }
    const note=document.createElement('p');
    note.className='muted';
    note.textContent='列出全部场景中各指标绝对变化最大的一案，保留增减方向。选择一项会切换到对应场景。';
    panel.append(title,list,note);
    panel.hidden=false;
}
function reset(preferences={}) {
    const defaults = {stage:'terminal',loadout:'budget',opponent:'solo',delay:'human_default',metric:'burstHp',
        archetype:'',scope:'all',sort:'spread'};
    for (const key of controls) {
        const el = $(key);
        const entry = [preferences[key],defaults[key]].find(v=>[...el.options].some(o=>o.value===v&&!o.disabled));
        if (entry===undefined) el.selectedIndex = 0; else el.value = entry;
    }
    mode = preferences.mode==='peer' ? 'peer' : preferences.mode==='all' ? 'all' : preferences.mode==='delta' && report.baseline ? 'delta' : 'value';
    viewTab = preferences.view==='cross' ? 'cross' : 'matrix';
    crossMode = ['raw','budget','pct'].includes(preferences.crossMode) ? preferences.crossMode : 'raw';
    if (crossAxes.some(a=>a.key===preferences.crossSort)) crossSort = preferences.crossSort;
    selected = preferences.selected || '';
    branch = branches.includes(preferences.branch) ? preferences.branch : 'AAA';
    stat = Object.hasOwn(statNames,preferences.stat) ? preferences.stat : 'health';
    draw();
}
function pack() {
    const params = new URLSearchParams({mode,view:viewTab,crossMode,crossSort,selected,branch,stat});
    for (const key of controls) params.set(key,$(key).value);
    document.querySelector('meta[name=view]').content = params.toString();
    try { history.replaceState(null,'','#'+params); } catch (_) { /* File URLs can be read-only. */ }
}
function delta(c,key) {
    return report.baseline && valid(c?.[key]) && valid(c.delta?.[key]) ? c.delta[key] : null;
}
function summarize() {
    const key = $('metric').value;
    const scene = ['stage','loadout','opponent','delay'].map(k=>$(k).value).join('/');
    const rows = roles.map(r=>{
        const cells = branches.map(b=>{
            const c = r.index.get(scene+'/'+b);
            return {branch:b,c,current:valid(c?.[key])?c[key]:null,delta:delta(c,key)};
        });
        return {...r,cells};
    });
    for (const row of rows) {
        row.cells.forEach((v,i)=>{
            const peers = rows.filter(other=>row.archetype && other.id!==row.id && other.archetype===row.archetype)
                .map(other=>other.cells[i].current).filter(valid);
            const everyone = rows.filter(other=>other.id!==row.id)
                .map(other=>other.cells[i].current).filter(valid);
            v.median = median(peers);
            v.peerCount = peers.length;
            v.peer = valid(v.current) && valid(v.median) ? rounded(v.current-v.median) : null;
            v.allMedian = median(everyone);
            v.allCount = everyone.length;
            v.all = valid(v.current) && valid(v.allMedian) ? rounded(v.current-v.allMedian) : null;
            v.value = mode==='delta'?v.delta:mode==='peer'?v.peer:mode==='all'?v.all:v.current;
        });
        const read = field => row.cells.map(v=>v[field]).filter(valid);
        const values = read('value'), changes = read('delta'), peers = read('peer'), alls = read('all');
        row.max = values.length ? Math.max(...values) : null;
        row.min = values.length ? Math.min(...values) : null;
        row.spread = values.length>1 ? rounded(row.max-row.min) : null;
        row.change = changes.length ? Math.max(...changes.map(Math.abs)) : null;
        row.peer = peers.length ? Math.max(...peers.map(Math.abs)) : null;
        row.all = alls.length ? Math.max(...alls.map(Math.abs)) : null;
        row.caseGap = row.cells.some(v=>v.c?.gaps?.length);
        row.notes = row.caseGap || !!row.warnings?.length || !!row.gaps?.length;
        row.missing = values.length !== branches.length;
    }
    const scope = $('scope').value, type = $('archetype').value;
    visible = rows.filter(r=>(!type||r.archetype===type) && (scope==='all' || scope==='changed' && r.change>0 ||
        scope==='missing' && r.missing || scope==='notes' && r.notes));
    const sort = $('sort').value;
    visible.sort((a,b)=>{
        const x=a[sort], y=b[sort];
        if (sort==='name' || x===y) return a.name.localeCompare(b.name, 'zh-CN');
        if (!valid(x)) return 1;
        if (!valid(y)) return -1;
        return sort==='min' ? x-y : y-x;
    });
    rowsById.clear();
    for (const row of visible) rowsById.set(row.id,row);
}
function spotlight() {
    const key=$('metric').value;
    const signed = mode!=='value';
    const surviving = visible.flatMap(r=>r.cells).filter(c=>survived(c.c,key)).length;
    const candidates = visible.flatMap(r=>r.cells.filter(c=>valid(c.value)).map(c=>({r,c})));
    const variant = mode==='peer'?'peer':mode==='all'?'all':mode==='delta'||$('sort').value==='change'?'delta':null;
    let result, text = '', amount = '';
    if (variant) {
        for (const {r,c} of candidates) {
            if (valid(c[variant]) && (!result || Math.abs(c[variant])>Math.abs(result.c[variant]))) result={r,c};
        }
        if (result && result.c[variant]!==0) {
            text = variant==='delta'?'基线变化最大':variant==='all'?'跨定位全阵容偏差最大':'同定位偏差最大';
            amount = number(result.c[variant],true);
        } else result = null;
    }
    if (!result && candidates.length) {
        const r = visible.reduce((a,b)=>(b.spread ?? -1)>(a.spread ?? -1)?b:a);
        if (r.spread>0) {
            const c = r.cells.find(v=>v.value===r.max);
            result={r,c};
            text = signed ? '差值跨度最大' : '分支跨度最大';
            amount = number(r.spread);
        }
    }
    $('lead').replaceChildren();
    if (result) {
        const {r,c}=result;
        const title=document.createElement('b');
        title.textContent = text+'　'+r.name+' '+amount+' '+unit(key);
        const link=document.createElement('button');
        const low=r.cells.find(v=>v.value===r.min);
        link.textContent=text.includes('跨度') ? low.branch+' 至 '+c.branch+' · 查看高值' : '查看 '+c.branch;
        link.addEventListener('click',()=>select(r.id,c.branch,true));
        $('lead').append(title,link);
    } else {
        $('lead').textContent = !visible.length ? '筛选范围为空' :
            mode==='value' && surviving===visible.length*8 ? '所选场景均未致死。可切换到有效伤害查看目标损血。' : !candidates.length ?
            '当前条件没有可用读数。请检查比较范围或模型缺口。' :
            variant==='delta' && candidates.some(({c})=>valid(c.delta)) ? '可比读数与基线相同' : '当前范围没有可排序的分支差异';
    }
    const scope = document.createElement('span');
    scope.className = 'scope';
    scope.textContent = label(key)+' · '+candidates.length+' / '+(visible.length*8)+' 格有数值'+
        (surviving?'，本次 '+surviving+' 格未致死':'');
    $('lead').append(scope);
    if (!rowsById.has(selected)) {
        selected = result?.r.id || visible[0]?.id || '';
        branch = result?.c.branch || 'AAA';
    }
    return candidates.map(({c})=>c.value);
}
function colors(values) {
    const signed = mode!=='value', hi = values.length ? Math.max(...values) : 0, lo = values.length ? Math.min(...values) : 0;
    const edge = Math.max(Math.abs(hi),Math.abs(lo));
    $('legend').innerHTML = !values.length ? '无可比值' :
        show(signed?-edge:lo,signed)+'<span class="scale '+(signed?'diverge':'')+'"></span>'+show(signed?edge:hi,signed)+' '+esc(unit($('metric').value));
    return v=>{
        if (!valid(v)) return '';
        const f=signed ? edge ? Math.abs(v)/edge : 0 : hi===lo ? 0 : (v-lo)/(hi-lo);
        const tone=signed ? v>0 ? [249,185,126] : [152,201,240] : [6,102,99];
        const rgb=[239,246,247].map((x,i)=>Math.round(x+(tone[i]-x)*f));
        const [red,green,blue]=rgb.map(v=>v<=10 ? v/3294.6 : ((v/255+.055)/1.055)**2.4);
        const luminance=.2126*red+.7152*green+.0722*blue;
        return '--tile:rgb('+rgb.join(',')+');--fg:'+(luminance<.183?'#fff':luminance<.29?'#020609':'#142c40');
    };
}
function draw() {
    if (!Object.keys(report.metrics).length || !report.stages.length) {
        $('lead').textContent='报告缺少指标或阶段定义。请核对输入快照与场景。';
        $('grid').hidden=true;
        $('csv').disabled=true;
        return;
    }
    summarize();
    const shade=colors(spotlight());
    for (const b of document.querySelectorAll('[data-mode]')) b.setAttribute('aria-pressed',String(b.dataset.mode===mode));
    for (const b of document.querySelectorAll('[data-view]')) b.setAttribute('aria-selected',String(b.dataset.view===viewTab));
    $('matrixPanel').hidden = viewTab !== 'matrix';
    $('crossPanel').hidden = viewTab !== 'cross';
    const sort=$('sort').value;
    const column = sort==='name'?'spread':sort;
    $('summary').textContent = {spread:'跨度',change:'最大 |Δ|',peer:'同定位差',all:'全阵容差',min:'最低',max:'最高'}[column];
    $('count').textContent = visible.length+' 名角色　字母依次为被动 / E / R　※ 提醒或覆盖缺口';
    $('grid').hidden=!visible.length;
    $('empty').hidden=!!visible.length;
    $('csv').disabled=!visible.length;
    $('jump').hidden=!visible.length;
    const key = $('metric').value;
    $('grid').querySelector('tbody').innerHTML = visible.map(r=>{
        const cells=r.cells.map(v=>{
            const alive = mode==='value' && survived(v.c,key);
            const title = r.name+' '+v.branch+' '+label(key)+' '+(valid(v.value)?
                number(v.value,mode!=='value',true)+' '+unit(key):alive?'本次未致死':'缺值或不可比');
            return '<td><button class="cell'+(!valid(v.value)&&!alive?' unknown':'')+'" data-role="'+esc(r.id)+'" data-branch="'+v.branch+
                '" style="'+shade(v.value)+'" title="'+esc(title)+'" aria-label="'+esc(title)+'">'+(alive?'未致死':show(v.value,mode!=='value'))+'</button></td>';
        }).join('');
        return '<tr><th scope="row">'+esc(r.name)+(r.notes?'<span class="mark">※</span>':'')+
            '<small>'+esc(r.archetype)+'</small></th>'+cells+'<td class="summaryVal">'+show(r[column])+'</td></tr>';
    }).join('');
    $('note').textContent = ({value:'颜色按当前筛选的最小值至最大值分布。',delta:'显示当前值减基线值。橙色为增加，蓝色为减少。',peer:'当前值减其他同定位角色同分支的中位数。橙色为增加，蓝色为减少。',all:'当前值减全部其他角色（跨定位）同分支的中位数。橙色为增加，蓝色为减少。'})[mode]+
        (key==='firstLethalTick'?'致死刻越小表示越早，两版中有一版未致死则不算时间差。':'')+
        '斜线格为缺值或不可比。键盘方向键可切换分支和角色。';
    drawCross();
    select(selected,branch);
}
function pctRank(val, pool) {
    if (!valid(val) || !pool.length) return null;
    if (pool.length === 1) return 100;
    let less = 0, eq = 0;
    for (const x of pool) { if (x < val) less++; else if (x === val) eq++; }
    return Math.round(1000 * (less + 0.5 * (eq - 1)) / (pool.length - 1)) / 10;
}
function crossData() {
    const scene = ['stage','loadout','opponent','delay'].map(k=>$(k).value).join('/');
    const targetId = report.assumptions?.targetRole || 'luoxia';
    const stageObj = report.stages.find(s=>s.id===$('stage').value) || report.stages.at(-1);
    const targetRole = roles.find(r=>r.id===targetId);
    const refLevel = targetRole?.levelStats?.find(x=>x.level===stageObj?.heroLevel);
    const refHp = refLevel?.health || report.crossArchetype?.reference?.health || 1715;
    const refEhp = refLevel?.ehpMixed || report.crossArchetype?.reference?.ehpMixed || 3960;
    const pools = Object.fromEntries(crossAxes.map(a=>[a.key,[]]));
    const items = roles.map(r=>{
        const cases = branches.map(b=>r.index.get(scene+'/'+b)).filter(Boolean);
        const raw = {};
        for (const a of crossAxes) {
            const vals = cases.map(c=>c[a.key]).filter(valid);
            raw[a.key] = median(vals);
            if (valid(raw[a.key])) pools[a.key].push(raw[a.key]);
        }
        const budget = {
            burstHp: valid(raw.burstHp) ? rounded(100 * raw.burstHp / refHp) : null,
            sustainedHpPerSecond: valid(raw.sustainedHpPerSecond) ? rounded(100 * raw.sustainedHpPerSecond * 6 / refHp) : null,
            controlActionSeconds: raw.controlActionSeconds,
            effectiveSupportHp: valid(raw.effectiveSupportHp) ? rounded(100 * raw.effectiveSupportHp / refHp) : null,
            ehpMixed: valid(raw.ehpMixed) ? rounded(raw.ehpMixed / refEhp) : null,
            mobilityBlocks: raw.mobilityBlocks,
        };
        return {r, raw, budget, pct:{}, strengths:[]};
    });
    for (const item of items) {
        for (const a of crossAxes) {
            item.pct[a.key] = pctRank(item.raw[a.key], pools[a.key]);
            if (valid(item.pct[a.key]) && item.pct[a.key] >= 75 && valid(item.raw[a.key]) && item.raw[a.key] > 0) {
                item.strengths.push(a.label);
            }
        }
    }
    const maxMap = Object.fromEntries(crossAxes.map(a=>[a.key, Math.max(0, ...pools[a.key])]));
    return {items, refHp, refEhp, targetName: targetRole?.name || targetId, level: stageObj?.heroLevel || 20, maxMap};
}
function drawCross() {
    if (!$('crossPanel')) return;
    for (const b of document.querySelectorAll('[data-cross-mode]')) b.setAttribute('aria-pressed', String(b.dataset.crossMode===crossMode));
    const data = crossData();
    const filterArch = $('crossArchetype')?.value || '';
    $('crossNote').textContent = '按当前筛选（Lv'+data.level+'）汇总全部 '+data.items.length+' 名角色的八分支中位数。参考脆皮为 '+
        data.targetName+'（零购 '+number(data.refHp)+' HP / '+number(data.refEhp)+' 混合 EHP）；六维并列呈现，不合并为单一战力总分。';
    const byArch = new Map();
    for (const item of data.items) {
        const key = item.r.archetype || '未分类';
        if (!byArch.has(key)) byArch.set(key, []);
        byArch.get(key).push(item);
    }
    const fmt = (item, axis) => {
        if (crossMode === 'pct') return valid(item.pct[axis.key]) ? 'P'+number(item.pct[axis.key]) : '—';
        if (crossMode === 'budget') {
            const v = item.budget[axis.key];
            if (!valid(v)) return '—';
            if (axis.key === 'ehpMixed') return number(v)+'×';
            if (axis.bUnit.startsWith('%')) return number(v)+'%';
            return number(v);
        }
        return number(item.raw[axis.key]);
    };
    $('archTable').querySelector('tbody').innerHTML = [...byArch.entries()].sort((a,b)=>a[0].localeCompare(b[0],'zh-CN')).map(([arch, list])=>{
        const tds = crossAxes.map(a=>{
            const src = crossMode==='pct' ? list.map(x=>x.pct[a.key]) : crossMode==='budget' ? list.map(x=>x.budget[a.key]) : list.map(x=>x.raw[a.key]);
            const vals = src.filter(valid);
            if (!vals.length) return '<td>—</td>';
            const med = median(vals), lo = Math.min(...vals), hi = Math.max(...vals);
            const suffix = crossMode==='pct' ? '' : crossMode==='budget' ? (a.key==='ehpMixed'?'×':a.bUnit.startsWith('%')?'%':'') : '';
            const prefix = crossMode==='pct' ? 'P' : '';
            return '<td title="区间 '+number(lo)+' – '+number(hi)+'"><b>'+prefix+number(med)+suffix+'</b><br><small>'+number(lo)+'–'+number(hi)+'</small></td>';
        }).join('');
        return '<tr class="'+(filterArch===arch?'selected':'')+'" data-arch-pick="'+esc(arch)+'"><th>'+esc(arch)+'</th><td>'+list.length+'</td>'+tds+'</tr>';
    }).join('');
    $('crossHead').innerHTML = '<tr><th>角色</th><th>定位</th>'+crossAxes.map(a=>{
        const arrow = crossSort===a.key ? (crossDesc?' ↓':' ↑') : '';
        const u = crossMode==='pct' ? '0–100%' : crossMode==='budget' ? a.bUnit : a.unit;
        return '<th><button data-cross-sort="'+a.key+'">'+esc(a.label)+arrow+'<br><small>'+esc(u)+'</small></button></th>';
    }).join('')+'<th>前 25% 强项</th></tr>';
    const shown = data.items.filter(item=>!filterArch || item.r.archetype===filterArch).sort((a,b)=>{
        const bag = crossMode==='pct' ? 'pct' : crossMode==='budget' ? 'budget' : 'raw';
        const x = a[bag][crossSort], y = b[bag][crossSort];
        if (x === y) return a.r.name.localeCompare(b.r.name, 'zh-CN');
        if (!valid(x)) return 1;
        if (!valid(y)) return -1;
        return crossDesc ? y - x : x - y;
    });
    $('crossTable').querySelector('tbody').innerHTML = shown.map(item=>{
        const cells = crossAxes.map(a=>{
            const pct = crossMode==='pct' ? (item.pct[a.key] ?? 0) : (data.maxMap[a.key] > 0 && valid(item.raw[a.key]) ? Math.min(100, 100 * item.raw[a.key] / data.maxMap[a.key]) : 0);
            return '<td><div class="barWrap"><span>'+esc(fmt(item,a))+'</span><div class="barTrack"><div class="barFill" style="width:'+pct.toFixed(1)+'%"></div></div></div></td>';
        }).join('');
        const tags = item.strengths.length ? item.strengths.map(t=>'<span class="tag">'+esc(t)+'</span>').join('') : '<small>均衡</small>';
        return '<tr class="'+(item.r.id===selected?'selected':'')+'"><th><button class="roleLink" data-pick-role="'+esc(item.r.id)+'">'+esc(item.r.name)+'</button></th><td><small>'+esc(item.r.archetype)+'</small></td>'+cells+'<td>'+tags+'</td></tr>';
    }).join('');
}
function select(id,b,reveal=false) {
    selected=id;
    branch=b;
    const row=rowsById.get(id);
    let focus;
    for (const button of $('grid').querySelectorAll('.cell')) {
        const current = button.dataset.role===id && button.dataset.branch===b;
        button.setAttribute('aria-pressed', String(current));
        button.tabIndex=current?0:-1;
        button.closest('tr').classList.toggle('selected',button.dataset.role===id);
        if(current) focus=button;
    }
    if (reveal && focus) {
        focus.focus({preventScroll:true});
        focus.scrollIntoView({block:'nearest',inline:'center'});
    }
    detail(row);
    pack();
}
function deltaText(v) {
    return '<span class="'+(valid(v)&&v>0?'deltaUp':valid(v)&&v<0?'deltaDown':'')+'">'+show(v,true)+'</span>';
}
function metricTable(c) {
    const paired = !!report.baseline;
    return '<div class="scroll"><table class="metrics" aria-label="当前分支各项读数"><thead><tr><th>指标</th><th>当前</th>'+
        (paired?'<th>基线</th><th>差值</th>':'')+'</tr></thead><tbody>'+
        Object.keys(report.metrics).map(k=>{
            const d=delta(c,k);
            const previous=valid(d)?rounded(c[k]-d):null;
            const help = survived(c,k) ? '本案窗口结束时目标仍存活' : number(c[k],false,true)+' '+unit(k);
            return '<tr class="'+(k===$('metric').value?'chosen':'')+'"><th scope="row"><button data-metric="'+esc(k)+
                '">'+esc(label(k))+'<small>'+esc(unit(k))+'</small></button></th><td title="'+esc(help)+'">'+reading(c,k)+'</td>'+
                (paired?'<td>'+show(previous)+'</td><td>'+deltaText(d)+'</td>':'')+'</tr>';
        }).join('')+'</tbody></table></div>';
}
function counterfactual(r,c,key) {
    return '<h3>只替换一个分支</h3><div class="alts">'+['被动','主要 E','终极 R'].map((name,i)=>{
        const next = c.branch.slice(0,i)+(c.branch[i]==='A'?'B':'A')+c.branch.slice(i+1);
        const other = r.cells.find(v=>v.branch===next);
        const d = valid(other?.current) && valid(c[key]) ? rounded(other.current-c[key]) : null;
        return '<button data-next="'+next+'" '+(other?.c?'':'disabled')+'><small>'+name+'</small>'+
            '<strong>'+next+'</strong>'+deltaText(d)+'</button>';
    }).join('')+'</div><p class="muted">数字为替换后的当前值减去所选构筑，单位为 '+esc(unit(key))+'。点击可切换。</p>';
}
function loadout(r,c) {
    const names=(c.combination||[]).map((id,i)=>slots[i]+' '+(r.skillNames?.[id]||id)+(valid(c.skillRanks?.[id])?' '+c.skillRanks[id]+' 阶':''));
    const plan=Object.entries(c.purchases||{}).map(([attr,num])=>(attrNames[attr]||attr)+' × '+num);
    const quote=c.nextPurchase;
    return '<div class="purchases"><h3>初态与购点</h3><p>'+show(c.level)+' 级　自身 '+show(c.actorHp)+' HP　目标 '+show(c.targetHp)+
        ' HP</p><p>距离 '+show(c.distance)+' 格　预算 '+show(c.budgetGold)+' 金　实花 '+show(c.spentGold)+' 金</p>'+
        '<p>'+esc(plan.join('、')||(c.loadout==='zero'?'零购买':'未购点'))+'</p>'+
        (quote ? '<p>下一点'+esc(attrNames[quote.attribute]||quote.attribute)+'需 '+show(quote.price)+' 金，还差 '+show(quote.shortfall)+' 金。</p>' : '')+
        '<h3>技能与阶数</h3><p>'+esc(names.join('　')||'没有记录技能组合')+'</p></div>';
}
function timeline(r,c) {
    const events=c.timeline||[];
    if(!events.length) return '<details><summary>动作与伤害记录</summary><div>此份报告没有事件明细。</div></details>';
    return '<details><summary>动作与伤害记录 · '+events.length+' 条</summary><div class="muted">按场景内的刻显示，每秒 20 刻。</div>'+
        '<ol tabindex="0" class="timeline">'+events.map(ev=>{
            const lines=[eventNames[ev.event] || ev.event, r.skillNames?.[ev.skill]||ev.skill,ev.label];
            for (const [k,name] of Object.entries({effectiveHp:'有效量',hpLeft:'剩余生命',absorbedHp:'吸盾',guardEffectiveHp:'减伤',
                manaLeft:'剩余法力',distanceBlocks:'距离',cooldownEndTick:'冷却结束刻',untilTick:'持续至'})) {
                if(valid(ev[k])) lines.push(name+' '+number(ev[k]));
            }
            if(ev.reason) lines.push(ev.reason);
            return '<li><time>'+show(ev.tick)+' 刻</time><span>'+esc(lines.filter(Boolean).join(' · '))+'</span></li>';
        }).join('')+'</ol></details>';
}
function trend(r,level) {
    const list=(r.levelStats||[]).filter(x=>valid(x[stat])&&valid(x.level));
    if(!list.length) return '<p>未记录该属性。</p>';
    const low=Math.min(...list.map(x=>x[stat])), high=Math.max(...list.map(x=>x[stat]));
    const first=list[0],last=list.at(-1),current=list.find(x=>x.level===level);
    const x=t=>14+(t.level-first.level)*268/Math.max(1,last.level-first.level);
    const y=t=>high===low?50:86-68*(t[stat]-low)/(high-low);
    const name = statNames[stat];
    return '<svg viewBox="0 0 296 117" class="trend" role="img" aria-label="'+name+'逐级变化"><path stroke="#b5ccd5" d="M14 90H282"/>'+
        '<polyline stroke="#0a716a" stroke-width="2.5" fill="none" points="'+list.map(t=>x(t)+','+y(t)).join(' ')+'"/>'+
        list.map(t=>'<circle cx="'+x(t)+'" cy="'+y(t)+'" fill="'+(t===current?'#944615':'#0a716a')+
            '" r="'+(t===current?4:2)+'"><title>'+t.level+' 级　'+show(t[stat])+'</title></circle>').join('')+
        '<text x="14" y="109">'+first.level+' 级　'+show(first[stat])+'</text><text text-anchor="end" x="282" y="109">'+
        last.level+' 级　'+show(last[stat])+'</text></svg><p>所选等级 '+show(level)+' 级，固有'+name+' '+show(current?.[stat])+'。</p>'+
        '<details><summary>逐级数值表</summary><table><tbody>'+list.map(t=>'<tr><th>'+show(t.level)+' 级</th><td>'+show(t[stat],false)+'</td></tr>').join('')+'</tbody></table></details>';
}
function detail(r) {
    const box=$('detail');
    const open=[...box.querySelectorAll('details[data-key][open]')].map(d=>d.dataset.key);
    const initial = !box.querySelector('details[data-key]');
    if(!r) { box.innerHTML='<p class="muted">调整筛选后，在左侧选择要查看的角色与分支。</p>';return; }
    const item=r.cells.find(v=>v.branch===branch);
    const key=$('metric').value, c=item?.c;
    const title='<h2>'+esc(r.name)+'<i>'+branch+'</i></h2><p class="muted">'+esc(r.archetype)+'　'+esc(r.id)+'</p>';
    if(!c) {box.innerHTML=title+'<p>该组合没有场景记录，请切换分支或条件。</p>';return;}
    const d=delta(c,key);
    const notes=[...(r.warnings||[]),...(c.gaps||[])];
    const extra=(r.gaps||[]).filter(gap=>!(c.gaps||[]).includes(gap));
    const peer=item.peerCount?'其他同定位角色中位数 '+show(item.median)+'，相差 '+deltaText(item.peer)+'（'+item.peerCount+' 人）':'无同定位可比样本';
    const allPeer=item.allCount?'全阵容跨定位中位数 '+show(item.allMedian)+'，相差 '+deltaText(item.all)+'（'+item.allCount+' 人）':'';
    box.innerHTML = title+'<div class="focus"><div>'+esc(label(key))+'</div><strong>'+reading(c,key)+
        '</strong><span class="unit">'+(valid(c[key])?esc(unit(key)):'')+'</span><div class="sub">'+
        (report.baseline ? '较基线 '+(valid(d)?deltaText(d):'不可比')+'<br>' : '')+peer+(allPeer?'<br>'+allPeer:'')+'</div>'+
        (valid(c.firstLethalTick)?'<p class="warn">第 '+show(c.firstLethalTick)+' 刻致死，后续伤害受目标生命上限影响。</p>':'')+'</div>'+
        counterfactual(r,c,key)+metricTable(c)+
        '<details data-key="warnings"><summary>角色提醒与本案缺口 · '+notes.length+'</summary>'+
        '<p class="muted">角色提醒参照终局、预算内购点、独自出手及默认反应。缺口随所选案例变化。</p>'+
        '<div class="gaps">'+(messages(notes)||'没有明确记录的提醒或缺口。')+'</div></details>'+
        (extra.length?'<details data-key="other"><summary>此角色其他场景缺口 · '+extra.length+'</summary>'+messages(extra)+'</details>':'')+
        '<details data-key="build" open><summary>技能与购点明细</summary>'+loadout(r,c)+
        '<div class="muted">模型 '+esc(r.model)+'<br>场景 '+esc(r.scenario)+'　版本 '+esc(r.scenarioVersion)+'</div></details>'+
        timeline(r,c).replace('<details>','<details data-key="events">')+
        '<details data-key="stats"><summary>零购买成长曲线</summary><div><select id="stat" aria-label="面板属性"></select><div id="trend"></div></div></details>';
    if(!initial) for(const el of box.querySelectorAll('details[data-key]')) el.open=open.includes(el.dataset.key);
    options($('stat'),Object.entries(statNames));
    $('stat').value=stat;
    $('trend').innerHTML=trend(r,c.level);
    $('stat').onchange=()=>{stat=$('stat').value;$('trend').innerHTML=trend(r,c.level);pack();};
}
function download(filename, text, mime) {
    const link=document.createElement('a');
    link.download=filename;
    link.href=URL.createObjectURL(new Blob([text],{type:mime+';charset=utf-8'}));
    link.click();
    setTimeout(()=>URL.revokeObjectURL(link.href),1000);
}
function exportCsv() {
    const keys=Object.keys(report.metrics);
    const table=[['角色','定位','阶段','等级','购点','先手','延迟','分支','预算','消费','起始距离','当前展示口径','展示数值','展示指标',
        ...keys.flatMap(k=>[label(k)+' ('+unit(k)+')','较基线变化']), '本案缺口','当前规则摘要','基线规则摘要']];
    for (const r of visible) for(const {c,value} of r.cells) if(c) table.push([r.name,r.archetype,c.stage,c.level,
        c.loadout,c.opponent,c.delay,c.branch,c.budgetGold,c.spentGold,c.distance,mode,value,label($('metric').value),...keys.flatMap(k=>[c[k],delta(c,k)]),
        (c.gaps||[]).join(' / '),report.snapshot.rulesSha256,report.baseline?.rulesSha256]);
    const quote = value=>{
        if(value==null) return '';
        let text=String(value);
        if(!valid(value)&&/^\s*[=+@-]/.test(text)) text="'"+text;
        return '"'+text.replaceAll('"','""')+'"';
    };
    download('myriad-roster.csv','\uFEFF'+table.map(row=>row.map(quote).join(',')).join('\r\n'),'text/csv');
}
function bind() {
    for(const key of controls) $(key).onchange=()=>{
        if(key==='metric'||key==='stage') selected='';
        draw();
    };
    $('reset').onclick=()=>reset();
    $('clear').onclick=()=>{$('scope').value='all';$('archetype').value='';draw();};
    $('jump').onclick=()=>{$('detail').focus();$('detail').scrollIntoView({block:'start'});};
    $('save').onclick=()=>{
        pack();
        download('myriad-roster.html','<!doctype html>\n'+document.documentElement.outerHTML,'text/html');
    };
    $('csv').onclick=exportCsv;
    $('grid').onclick=event=>{
        const b=event.target.closest('.cell');
        if(b) select(b.dataset.role,b.dataset.branch);
    };
    $('grid').onkeydown=event=>{
        if(!event.target.closest('.cell')) return;
        const step={ArrowRight:[1,0],ArrowLeft:[-1,0],ArrowUp:[0,-1],ArrowDown:[0,1]}[event.key];
        if(!step) return;
        event.preventDefault();
        const i=branches.indexOf(branch), j=visible.findIndex(r=>r.id===selected);
        select(visible[j+step[1]]?.id||selected,branches[i+step[0]]||branch,true);
    };
    $('detail').onclick=event=>{
        const b=event.target.closest('button');
        if(!b) return;
        if(b.dataset.next){
            const index=[...b.parentElement.children].indexOf(b);
            select(selected,b.dataset.next);
            $('detail').querySelectorAll('[data-next]')[index]?.focus({preventScroll:true});
        } else if(b.dataset.metric) {
            $('metric').value=b.dataset.metric;
            draw();
            $('detail').querySelector('tr.chosen button')?.focus({preventScroll:true});
        }
    };
    for(const button of document.querySelectorAll('[data-mode]')) button.onclick=()=>{
        mode=button.dataset.mode;
        $('sort').value=mode==='delta'?'change':mode==='peer'?'peer':mode==='all'?'all':'spread';
        selected='';
        draw();
    };
    for(const button of document.querySelectorAll('[data-view]')) button.onclick=()=>{
        viewTab=button.dataset.view;
        draw();
    };
    for(const button of document.querySelectorAll('[data-cross-mode]')) button.onclick=()=>{
        crossMode=button.dataset.crossMode;
        drawCross();
        pack();
    };
    if ($('crossArchetype')) $('crossArchetype').onchange=()=>drawCross();
    if ($('archTable')) $('archTable').onclick=event=>{
        const tr=event.target.closest('tr[data-arch-pick]');
        if (!tr) return;
        const pick=tr.dataset.archPick;
        $('crossArchetype').value = $('crossArchetype').value===pick ? '' : pick;
        drawCross();
    };
    if ($('crossHead')) $('crossHead').onclick=event=>{
        const btn=event.target.closest('button[data-cross-sort]');
        if (!btn) return;
        if (crossSort===btn.dataset.crossSort) crossDesc=!crossDesc;
        else { crossSort=btn.dataset.crossSort; crossDesc=true; }
        drawCross();
        pack();
    };
    if ($('crossTable')) $('crossTable').onclick=event=>{
        const btn=event.target.closest('button[data-pick-role]');
        if (!btn) return;
        if (!rowsById.has(btn.dataset.pickRole)) { $('archetype').value=''; $('scope').value='all'; summarize(); }
        select(btn.dataset.pickRole, branch);
        drawCross();
    };
}
async function initialize() {
    const data=$('report');
    let text=data.textContent;
    if(data.dataset.encoding==='gzip') {
        if(!window.DecompressionStream) throw Error('请使用支持本地解压的新版浏览器打开本文件。');
        const bytes=Uint8Array.from(atob(text),x=>x.charCodeAt(0));
        const decoded=new Blob([bytes]).stream().pipeThrough(new DecompressionStream('gzip'));
        text=await new Response(decoded).text();
    }
    report=JSON.parse(text);
    roles = Object.entries(report.roles).map(([id,r])=>{
        const index=new Map();
        for (const c of r.cases || []) index.set([c.stage,c.loadout,c.opponent,c.delay,c.branch].join('/'),c);
        return {...r,id,name:r.name||id,cases:r.cases||[],index};
    });
    manifest();
    globalChanges();
    options($('metric'),Object.keys(report.metrics).map(k=>[k,label(k)+' ('+unit(k)+')']));
    options($('stage'),report.stages.map(s=>[s.id,(stageNames[s.id]||s.id)+' · '+s.heroLevel+' 级']));
    const archOptions = [['','全部定位'],...[...new Set(roles.map(r=>r.archetype).filter(Boolean))].map(x=>[x,x])];
    options($('archetype'), archOptions);
    if ($('crossArchetype')) options($('crossArchetype'), archOptions);
    $('branches').innerHTML=branches.map(b=>'<th scope="col">'+b+'</th>').join('');
    if(!report.baseline) {
        document.querySelector('[data-mode=delta]').disabled=true;
        $('sort').querySelector('[value=change]').disabled=true;
        $('scope').querySelector('[value=changed]').disabled=true;
    }
    bind();
    const params=location.hash.slice(1)||document.querySelector('meta[name=view]').content;
    reset(Object.fromEntries(new URLSearchParams(params)));
}
initialize().catch(error=>{
    $('lead').textContent = '无法打开报告。'+error.message;
    console.error(error);
});

</script>
</body>
</html>'''
