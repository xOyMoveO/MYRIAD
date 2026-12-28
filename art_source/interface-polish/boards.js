// Source artboards. Values and players here illustrate layout only.
const A='../../src/main/resources/assets/myriad/textures/gui/'
const roster='tianxing qingluo rivet hanze luoxia shuo yike fenjue xuanchen yunsheng lingyuan jie sulan qinuo keheng yinzhe chixiao yingxiao cendu huzuo'.split(' ')
const names='天刑 青萝 铆钉 寒泽 落霞 朔 伊珂 焚诀 墨尘 云笙 凌渊 界 素岚 奇诺 刻衡 殷蛰 赤霄 夜影 岑渡 双生'.split(' ')
const types='刺客 辅助 坦克 法师 射手 刺客 法师 战士 法师 辅助 战士 刺客 战士 射手 战士 战士 坦克 刺客 坦克 刺客'.split(' ')
const level=[2,1,2,1,1,3,3,1,2,3,2,3,2,3,3,3,1,3,2,3]
const skills='雷灵三叠 雷刃共鸣 闪雷 雷电劫 天雷护体 斩雷 九天神雷 雷霆裁决'.split(' ')
const people=['行舟','青山客','不归海','夜阑','松间月','银灯']
const art=(id)=>A+id+'.png',icon=(i)=>`<img class="icon" src="${art('astral/'+(i.startsWith('stats/')?'':'icons/')+i)}">`
const avatar=(i,z=62)=>`<img class="avatar" width="${z}" height="${z}" src="${art('sprites/portraits/'+roster[i])}">`
const spell=(i,z=62)=>`<img class="avatar" width="${z}" height="${z}" src="${art('sprites/skill_icons/generated/tianxing/g1_tianxing_'+['pa','pb','n1','n2','ma','mb','ua','ub'][i])}">`
const tag=t=>`<span class="tag">${t}</span>`, btn=(t,yes=false,w='auto')=>`<div class="btn ${yes?'primary':''}" style="width:${w==='auto'?w:w+'px'}">${t}</div>`
const stats=(n)=>`<div class="stat"><i style="width:${n}%"></i></div>`
const row=(s,c='',style='')=>`<div class="row ${c}" style="${style}">${s}</div>`
const text=(s,c='')=>`<div class="${c}">${s}</div>`,m=s=>text(s,'sm'),g=s=>text(s,'gold'),j=s=>text(s,'jade')
const heading=(t,e)=>`<div class="eyebrow">${e}</div><h2>${t}</h2>`
const push='<div class="push"></div>',tabs=(arr,n=0)=>arr.map((t,i)=>text(t,'tab '+(i===n?'on':''))).join('')
const repeat=(n,f)=>Array.from({length:n},(_,i)=>f(i)).join('')
const out=document.getElementById('board')
let s=''
function box(x,y,w,h,html,c='',style=''){s+=`<section class="pos ${c}" style="left:${x}px;top:${y}px;width:${w}px;height:${h}px;${style}">${html}</section>`}
const panel=(...a)=>box(...a,'panel')
function scene(bg='starfield',dark=true){s+=`<div class="scene" style="background-image:url('${art('astral/'+bg)}')"></div><div class="shade ${dark?'dark':''}"></div>`}
function head(title,links=[],n=0,end=''){s+=`<header><img class="logo" src="${art('astral/mark')}"><strong>${title}</strong>${tabs(links,n)}${push}${end}${icon('close')}</header>`}
function foot(items){s+=`<footer>${items}</footer>`}
function menu(list,on,h=70){return list.map((t,i)=>row((i===on?'◆ ':'◇ ')+t+push+(i===on?'›':''),'item '+(i===on?'selected':''),'height:'+h+'px')).join('')}
function person(i,note,hero=i){return row(avatar(hero,52)+text(people[i]+m(names[hero]+'　·　'+types[hero]))+push+tag(note),'line','height:80px')}
function home(team){
 scene(team?'lobby':'thunder',false);if(team)s+='<style>.scene{background-position:108px center;background-repeat:no-repeat}</style>'
 head('万象',['大厅','角色档案','战绩','指南'],0,icon('friends')+icon('settings'))
 box(52,140,285,99,row(avatar(0,66)+text('行舟'+m('个人资料　›'))),'plate')
 box(52,286,243,290,['人机对战','自由训练','观战','最近队友'].map((t,i)=>row(icon(['play','gem','replay','friends'][i])+t+push+'›','plate','margin-bottom:12px')).join(''))
 panel(1150,142,397,697,`<div style="height:137px;background:linear-gradient(transparent,#06172aab),url('${art('lobby/map_3v3')}') center/cover"></div>`+
 row('<h2>樱隙前线</h2>'+push+tag('3 V 3'),'','margin:12px 0 2px')+m('当前开放　 ·　 更换玩法  ›')+'<hr>'+row('我的队伍'+push+g(team?'3 / 3':'1 / 3'))+
 person(0,team?'队长':'自己')+(team?person(1,'已准备')+person(2,'已准备'):repeat(2,()=>row('＋　邀请队友','line muted','height:80px')))+
 row(btn('开始匹配',true,345),'','margin-top:18px') )
 box(380,695,705,172,`<div class="eyebrow">${team?'PARTY　/　03':'ASSASSIN　/　天刑'}</div><h1>${team?'天刑　青萝　铆钉':'雷部 · 天刑'}</h1>`+row(btn('‹　更换角色　›')+btn('展示动作')+btn('查看档案'),'','justify-content:center;margin-top:8px'),'center','text-shadow:0 2px 12px black')
 box(53,792,290,52,tag(team?'白昼　·　云海　▾':'深夜　·　星轨　▾'))
}
function modes(){
 scene();head('选择战斗模式',[],0,m('当前战场由服主指定'))
 const cards=[['战场  01','樱隙前线','3 V 3','lane','经典单线，攻破敌方水晶。','当前开放'],['战场  02','峡谷战场','5 V 5','starfield','三路推进与团队协作。','本服暂未开放'],['训练  03','人机对战','AI','thunder','邀请在线玩家，由 AI 补足席位。','可配置']]
 cards.forEach(([n,title,num,pic,tip,status],i)=>{
 let x=55+i*505
 box(x,147,478,520,`<div style="height:305px;background:linear-gradient(transparent 50%,#08172c),url('${art('astral/'+pic)}') center/cover;padding:25px">${tag(status)}</div><div style="padding:0 27px">${row('<h2>'+title+'</h2>'+push+g(num))}<p>${tip}</p><hr>${row(m(n)+push+g('查看详情　›'))}</div>`,'','background:#08172c;border:1px solid '+(i===0?'#ffe6ae':'#567183')+';opacity:'+(i===1?.74:1))
 })
 box(55,690,1488,95,row(icon('gem')+'自由训练'+m('无限练习 · 构筑对比')+push+'进入　›　　│　　'+icon('replay')+'观战'+m('查看允许观战的对局')+push+'浏览　›'),'plate','padding:28px')
 foot(m('选择卡片查看战场与开局规则')+push+btn('返回大厅')+btn('选择樱隙前线',true))
}
function ai(){
 scene();head('人机对战',['快速开局','自定义配置'],1,tag('樱隙前线　3 V 3'))
 box(56,146,960,66,row('<h2>双方阵容</h2>'+push+btn('随机阵容')+btn('恢复默认')))
 for(let k=0;k<2;k++){
 panel(55+k*497,240,468,480,row(text(k?'毁灭阵营':'守护阵营',k?'red':'jade')+push+m('3 人'))+'<hr>'+repeat(3,i=>{
 let h=k*3+i;return row(avatar(h,74)+text(h===0?'行舟 · 自己':names[h]+m('AI　·　普通'))+push+(h?m('辅助 100%　›'):tag('队长')),'line','height:112px')}))}
 panel(1065,145,480,258,heading('我的配置','PRESET  /  02')+'<hr>'+row('训练 · 标准对线'+push+'▾')+row(btn('另存为')+btn('管理方案'),'','margin-top:22px'))
 panel(1065,424,480,349,row(icon('friends')+j('收到人机邀约')+push+g('12 秒'))+'<hr>'+row(avatar(7,65)+text('远山 发起了邀约'+m('樱隙前线　·　普通难度')))+row('真人 2 / 5'+push+m('剩余 3 个真人席位'))+'<br>'+stats(70)+row(g('忽略')+push+btn('详情',false,96)+btn('快捷加入',true,176),'','margin-top:26px'))
 foot(m('选择席位可编辑 AI 角色、难度与数值辅助')+push+btn('返回')+btn('发起人机邀约',true))
}
function ready(){
 scene('starfield',false);box(0,0,1600,900,'','','background:linear-gradient(90deg,#062e5fbc,#020e22a8 50%,#531a35ab)')
 box(400,64,800,150,'<div class="eyebrow">M A T C H　 F O U N D</div><h1>匹配成功</h1>'+m('樱隙前线　 /　 3 V 3'),'center')
 box(570,242,460,460,`<div class="center">${j('等待确认')}<div class="number" style="font-size:108px;line-height:1.25">12</div>${m('秒')+'<br>'+btn('接受对局',true,240)}</div>`,'ring','background:#061b2ce0')
 for(let i=0;i<6;i++){const k=i%3,ok=[0,2,3,4].includes(i);let x=i<3?360:1136;box(x+(k===1?(i<3?-66:66):0),265+k*155,105,105,ok?'✓':'···','ring','background:'+(ok?'#0d555d':'#131b2e')+';font-size:40px;color:'+(ok?'#8ffde6':'#aeaec4'))}
 box(410,742,780,138,row(j('4 / 6 已确认')+btn('拒绝并退出排队'),'','justify-content:center;margin-bottom:22px')+m('其他玩家未确认时，已确认者保留原顺位。'),'center')
}
function archive(){
 scene();head('万象图鉴',['全部角色','我的收藏','最近使用'],0,m('收录 20 名角色'))
 box(52,121,1495,64,row(['定位','难度','伤害类型','默认排序'].map(t=>btn(t+'　▾')).join('')+push+row(icon('search')+'名称或拼音　　　　　　　　　','plate muted','padding:11px 16px')))
 roster.slice(0,10).forEach((id,i)=>{
 box(53+i%5*301,202+Math.floor(i/5)*292,286,276,`<div style="height:100%;padding:14px 18px;background:linear-gradient(transparent 36%,#06182b 89%),url('${art('sprites/portraits/'+id)}') center top/cover">${row(tag(types[i])+push+(i===0||i===2?g('★'):'☆'))}<div style="height:144px"></div>${row('<h2>'+names[i]+'</h2>'+push+g('◆'.repeat(level[i])+'◇'.repeat(3-level[i])))}</div>`,'','border:1px solid '+(i===0?'#f1d18b':'#667b89'))
 });foot(m('◆ 上手难度　 ·　 选中卡片查看技能与构筑')+push+btn('‹　上一页')+g('01　/　02')+btn('下一页　›'))
}
function detail(){
 scene('thunder',false);head('角色档案',['概览','技能','构筑','连招','故事','模型','个人战绩'],1,tag('★ 已收藏'))
 box(64,165,620,154,'<div class="eyebrow">ASSASSIN　/　雷部</div><h1>天刑</h1>'+tag('近战　·　感电　·　突进'))
 panel(916,135,624,638,heading('技能档案','TIAN XING　/　08')+row(repeat(8,i=>spell(i,57)),'','gap:14px;margin:24px 0')+row('<h2>闪雷</h2>'+tag('常规一')+push+g('等级 1　▾'))+'<hr>'+row('水平距离'+push+g('6.5 格')+push+'落点半径'+push+g('3 格'))+'<hr><p>闪烁至可见且可站立的非液体位置。落地时对附近敌人造成物理伤害，施加一层感电并埋下雷楔。</p><br>'+row(tag('联动')+j('触发雷劫麻痹，返还 2.5 秒冷却'))+'<hr>'+m('禁锢期间不可释放　 ·　 最多同时保留 2 枚雷楔'))
 foot(btn('‹　上一位')+btn('下一位　›')+push+btn('查看连招')+btn('进入训练场试用',true))
}
function train(){
 scene();head('训练场控制中心',[],0,tag('仅本次训练有效'))
 panel(54,133,290,620,heading('训练工具','PRACTICE')+'<hr>'+menu(['角色管理','资源管理','技能设置','训练假人','AI 陪练','数据统计','场景设置'],3,65))
 panel(365,133,706,620,row('<h2>训练假人</h2>'+push+btn('坦克模板　▾'))+'<hr>'+['最大生命','物理防御','法术防御','生成数量','间隔距离'].map((t,i)=>row(text(t,'grow')+stats([72,53,43,28,27][i])+text([3600,160,125,'3 个','4 格'][i],'value center'),'item','height:63px;display:grid;grid-template-columns:162px 1fr 108px')).join('')+row(tag('敌方')+m('友方')+push+tag('自动回血')+tag('静止'),'','margin:18px 0 23px')+row(btn('清除我的假人')+push+btn('生成 3 个假人',true)))
 panel(1092,133,452,620,heading('本轮数据','TRAINING  /  00:20')+'<hr>'+m('有效伤害')+text('12,860','number')+row(m('每秒伤害')+push+g('643'))+'<hr>'+['普攻','常规技能','主要技能','终极技能'].map((t,i)=>row(text(t)+stats([42,28,18,12][i])+m([42,28,18,12][i]+'%'),'','display:grid;grid-template-columns:98px 1fr 50px;height:57px')).join('')+'<hr>'+row(j('构筑对比　›')+push+m('重置统计')))
 foot(btn('无限练习')+btn('满级测试')+btn('连招练习')+push+btn('重置训练')+btn('退出训练'))
}
function hub(){
 scene();head('万象界枢',['技能学习','属性成长','战术补给'],0,g('金币　1,280')+tag('技能点　1'))
 panel(54,133,335,623,`<div style="background:linear-gradient(transparent 30%,#0b1b30),url('${art('sprites/portraits/tianxing')}') center/cover;height:237px"></div><h2 style="margin-top:-46px">雷部 · 天刑</h2>`+row(tag('Lv. 08')+j('生命 1,240 / 1,540'),'','margin:15px 0')+stats(81)+'<hr>'+['攻击','法强','攻速','物防','法防'].map((t,i)=>row(icon('stats/'+['strength','wisdom','attack_speed','defense','defense'][i])+t+push+g([142,64,'1.26',87,64][i]),'','height:45px')).join(''))
 panel(411,133,644,623,['被动　·　二选一','常规　·　均可学','主要　·　二选一','终极　·　二选一'].map((t,k)=>m(t)+row(repeat(2,jj=>{const i=2*k+jj;return row(spell(i,64)+text(skills[i]+m(['3 阶','互斥','2 级','2 级','互斥','2 级','1 级','互斥'][i])),'plate grow '+(i===2?'selected':''),'height:92px;padding:12px')}),'','margin:8px 0 18px')).join(''))
 panel(1077,133,469,623,heading('闪雷','ABILITY  /  01')+row(tag('位移')+tag('物理伤害')+tag('感电'),'','margin:15px 0')+'<hr><p>闪烁至可站立的位置，对落点周围的敌人施加感电，并埋下雷楔。</p><hr>'+row('技能等级'+push+j('2　→　3'))+'<br>'+row('升级消耗'+push+g('1 技能点'))+'<hr>'+row(m('展开伤害与成长公式')+push+'⌄')+'<br>'+btn('确认升级',true))
 foot(m('单击预览　·　双击或确认提交')+push+btn('操作记录')+btn('查看构筑')+btn('返回对局'))
}
function settings(){
 scene();head('万象设置',[],0,row(icon('search')+'搜索设置　　　　　　　　　','plate sm'))
 panel(54,133,296,626,menu(['常用设置','操作与按键','战斗界面','画面与特效','声音设置','角色专属','地图与信号','社交与通知','辅助功能'],4,63))
 panel(370,133,708,626,row('<h2>声音设置</h2>'+push+tag('均衡体验　▾'))+'<hr>'+['界面交互','大厅音乐','战斗音乐','角色语音','战斗播报','战术信号','匹配与邀请'].map((t,i)=>{let n=[70,35,55,85,80,60,100][i];return row(t+stats(n)+g(n+'%')+icon('music'),'item '+(i===3?'selected':''),'display:grid;grid-template-columns:145px 1fr 75px 33px;height:70px')}).join(''))
 panel(1098,133,446,626,heading('角色语音','PREVIEW')+'<hr>'+row(avatar(0,78)+text('雷部 · 天刑'+m('中文　/　出场语音')))+row(repeat(59,i=>`<i style="height:${10+Math.abs(Math.sin(i*.9)*Math.cos(i*.18))*85}px;background:${i<26?'#78eed7':'#395d79'};width:3px"></i>`),'','height:134px;gap:3px')+btn('试听',true)+'<hr><p>调整角色台词的播放音量。战术信号和系统播报单独调节。</p><br>'+m('仍受游戏主音量限制'))
 foot(btn('恢复本页默认')+btn('恢复全部默认')+push+btn('取消')+btn('应用设置',true))
}
function mvp(){
 scene('thunder',false)
 box(54,54,780,190,'<div class="eyebrow">VICTORY　/　樱隙前线　 18:26</div><h1 style="font-size:86px;color:#ffdfa4">守护胜利</h1>')
 box(993,64,546,720,`<div class="eyebrow">MOST VALUABLE PLAYER</div><div style="font:italic 126px Georgia;color:var(--g);text-shadow:0 0 34px #e9b64d69">MVP</div><h1>行舟</h1>${g('雷部 · 天刑　　刺客')}<hr><div class="number">12 / 2 / 9</div>${m('击杀　　　　死亡　　　　助攻')}<hr>${['对英雄伤害','参团率','控制时间'].map((t,i)=>row(icon(['gem','friends','play'][i])+t+push+g(['32,048','84%','16.2 秒'][i]),'line','height:66px')).join('')}`,'panel','background:linear-gradient(135deg,#15233ad9,#030d20ed);padding:38px')
 foot(btn('保存荣耀时刻')+btn('查看对方 SVP')+push+btn('进入战绩总览',true))
}
function results(){
 scene();head('战绩结算',['战绩总览','数据对比','个人表现','对局回顾','分享战绩'],0,m('樱隙前线　·　18:26'))
 box(55,118,1490,90,row('<h2>守护胜利</h2>'+push+text('25　:　19','number')+push+tag('真人对局')+m('3 V 3')))
 const data=[[12,2,9,'12,360','32,048','MVP'],[4,8,15,'9,320','9,204','妙手回春'],[9,9,8,'11,204','21,534','攻城先锋'],[10,7,6,'11,840','27,710','SVP'],[7,8,4,'10,032','22,019','—'],[2,10,11,'7,380','13,267','—']]
 const grid='display:grid;grid-template-columns:315px 160px 185px 170px 210px 180px 70px;gap:16px;'
 panel(55,219,1490,559,row(['玩家 / 角色','阵营','击杀 / 死亡 / 助攻','经济','对英雄伤害','荣誉','互动'].map(m).join(''),'item',grid+'height:48px')+data.map(([k,d,a,gold,damage,h],i)=>row(row(avatar(i,53)+text(people[i]+(i===0?'　· 我':'')+m(names[i])))+text(i<3?'守护':'毁灭',i<3?'jade':'red')+text([k,d,a].join(' / '))+g(gold)+text(damage)+g(h)+m(i?'赞　›':'详情'),'item '+(i===0?'selected':''),grid+'height:75px')).join(''))
 foot(btn('保存战绩卡')+push+btn('返回大厅')+btn('邀请队友')+btn('再来一局',true))
}
const pages=[()=>home(false),()=>home(true),modes,ai,ready,archive,detail,train,hub,settings,mvp,results]
function draw(){s='';pages[Math.max(0,Math.min(11,(Number(location.hash.slice(1))||1)-1))]();out.innerHTML=s}
onhashchange=draw;draw()
