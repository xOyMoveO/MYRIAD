// 1920 × 1080 layout, SVG layers in paint order. Keys 1–8 change artboards.
const W='#fff7e2',G='#f8d697',A='#85fff2',D='#b3c7de',R='#ff9390',B='#75caff',M='url(#metal)',J='url(#jade)',N='url(#night)',I='url(#ink)'
const base='../../src/main/resources/assets/myriad/textures/gui/'
const roster='tianxing qingluo rivet hanze luoxia shuo yike fenjue xuanchen yunsheng lingyuan jie sulan qinuo keheng yinzhe chixiao yingxiao cendu'.split(' ')
const skills='pa pb n1 n2 ma mb ua ub'.split(' ')
const names='雷灵三叠 雷刃共鸣 闪雷 雷电劫 天雷护体 斩雷 九天神雷 雷霆裁决'.split(' ')
const allies=['行舟','青山客','不归海'],foes=['霜白','南风','月下行']
let o=''
const add=v=>o+=v
function txt(x,y,s,size=24,c=W,align='start',font='',space=0){
 add('<text x="'+x+'" y="'+y+'" dy=".34em" text-anchor="'+align+'" fill="'+c+'" font-size="'+size+'" class="'+font+'" letter-spacing="'+space+'">'+s+'</text>')
}
const mid=(x,y,s,z,c,f,sp)=>txt(x,y,s,z,c,'middle',f,sp)
const end=(x,y,s,z,c,f,sp)=>txt(x,y,s,z,c,'end',f,sp)
function rect(x,y,w,h,c,stroke='none',r=0){add('<rect x="'+x+'" y="'+y+'" width="'+w+'" height="'+h+'" fill="'+c+'" stroke="'+stroke+'" rx="'+r+'"/>')}
function path(d,c='none',s='none',w=1){add('<path d="'+d+'" fill="'+c+'" stroke="'+s+'" stroke-width="'+w+'" stroke-linejoin="round"/>')}
function group(x,y,k=1,v=k,fx=''){add('<g transform="translate('+x+' '+y+') scale('+k+' '+v+')" '+fx+'>')}
const close=()=>add('</g>')
function img(x,y,w,h,file,pos='xMidYMid slice'){add('<svg x="'+x+'" y="'+y+'" width="'+w+'" height="'+h+'" overflow="hidden"><image href="'+file+'" width="'+w+'" height="'+h+'" preserveAspectRatio="'+pos+'"/></svg>')}
const scene=(name,blur=0)=>{group(0,0,1,1,blur?'filter="url(#soft)"':'');img(-blur,-blur,1920+blur*2,1080+blur*2,'art/'+name+'.png');close()}
const fade=(dir,len)=>rect(dir=='right'?1920-len:0,dir=='low'?1080-len:0,['left','right'].includes(dir)?len:1920,['low','top'].includes(dir)?len:1080,'url(#'+dir+')')
const line=(x,y,w,c='#dec08866')=>rect(x,y,w,1,c)
function gem(x,y,k=1,c=A){
 group(x,y,k);path('M0-13L10 0L0 13L-10 0Z','#062f44',M,1.8)
 path('M0-9L7 0L0 9L-7 0Z',c);path('M0-9L0 9L-7 0Z','#0b477c77');path('M0-9L7 0H0Z','#ffffffab');close()
}
function sigil(x,y,k=1){
 group(x,y,k)
 add('<circle r="42" stroke="url(#metal)" stroke-width="2" fill="none" stroke-dasharray="43 8 7 8"/><ellipse rx="54" ry="14" stroke="url(#metal)" stroke-width="2" fill="none" transform="rotate(-24)"/>')
 path('M0-52L20 0L0 52L-20 0Z',J,G,2);path('M0-52L6 4L-20 0Z','#95fffc');path('M0 52L6 4L20 0Z','#42d7dc')
 path('M0-52L6 4L0 52M-20 0L6 4L20 0','none',W,1.5)
 gem(-38,-19,.53,G);gem(38,19,.53,G);close()
}
function panel(x,y,w,h,active=false,ornate=true){
 group(x,y)
 let cut=(a,b,t)=>'M'+(a+t)+' '+b+'H'+(w-a-t)+'l'+t+' '+t+'V'+(h-b-t)+'l-'+t+' '+t+'H'+(a+t)+'l-'+t+' -'+t+'V'+(b+t)+'Z'
 path(cut(0,0,14),active?J:N,active?G:'#ad966d',active?2:1.2)
 path(cut(4,4,12),'url(#etch)',active?'#cafbee99':'#a0bada38')
 if(ornate)for(let dx of [1,-1])for(let dy of [1,-1]){
 group(dx==1?0:w,dy==1?0:h,dx,dy)
 path('M0 39V14L14 0H52L34 4H17L4 17V27Z',M)
 path('M8 26V19L19 8H35M13 23L23 13','none',G,1.2)
 close()}
 close()
}
function button(x,y,w,label,on=false,h=70,z=26){
 panel(x,y,w,h,on,true)
 for(let d of [-1,1]){
 group(x+w/2+d*(w/2-29),y+h/2,-d,1)
 path('M-21 0L0-12L23 0L0 12ZM9-6L36 0L9 6','none',on?G:'#ab8e60',1.2)
 gem(0,0,on?1:.65,on?A:G);close()}
 mid(x+w/2,y+h/2-1,label,z,W,'b',2)
}
function rule(x,y,w){line(x-w/2,y,w,'url(#shine)');gem(x,y,.65,G)}
function tab(x,y,w,s,on){
 if(on){rect(x,y-34,w,69,'#1b93982e');rect(x,y+32,w,2,G);gem(x+w/2,y+33,.53)}
 mid(x+w/2,y,s,25,on?G:D,on?'b':'')
}
function pic(x,y,i,w=72,active=false){
 rect(x-2,y-2,w+4,w+4,'#040b18',active?G:'#96aec5')
 img(x,y,w,w,base+'sprites/portraits/'+roster[i]+'.png')
 if(active){rect(x-3,y-3,w+6,w+6,'none',G);gem(x+w/2,y+w,.6)}
}
function skill(x,y,i,w=72){
 rect(x-2,y-2,w+4,w+4,'#0b1634',M,6)
 img(x,y,w,w,base+'sprites/skill_icons/generated/tianxing/g1_tianxing_'+skills[i]+'.png')
}
function key(x,y,s,w=42){
 rect(x,y,w,31,'#071325e8','#ddc58bc9',4);mid(x+w/2,y+15,s,17,W)
}
function header(s,sub=''){
 sigil(91,77,.67);txt(154,75,s,56,I,'start','s')
 txt(416,80,sub,21,G,'start','n',4)
 end(1793,76,'返回',22,D);key(1810,61,'Esc',58)
 line(55,134,1810,'url(#shine)')
}
function kv(x,y,w,s,v,c=W){txt(x,y,s,22,D);end(x+w,y,v,23,c)}
function bar(x,y,w,h,n,c){
 rect(x-2,y-2,w+4,h+4,'#030e1b','#7b7a71',2);rect(x,y,w*n,h,c)
 rect(x,y,w*n,3,'#ffffff7a')
}
function portrait(x,y,w,h,at=.5){
 add('<svg x="'+x+'" y="'+y+'" width="'+w+'" height="'+h+'" overflow="hidden">')
 img(w*.5-h*1.777*at,0,h*1.777,h,'art/thunder.png')
 rect(0,h*.56,w,h*.45,'url(#low)');closeSvg()
}
const closeSvg=()=>add('</svg>')
function title(){
 scene('title');fade('low',170)
 sigil(365,106,1.04)
 mid(368,252,'万象',196,I,'s',5)
 mid(371,371,'MYRIAD',36,G,'n',15)
 line(140,373,98,'url(#shine)');line(488,373,98,'url(#shine)')
 gem(226,373,.52,G);gem(499,373,.52,G)
 ;['多人游戏','单人游戏','万象图鉴','Minecraft Realms','游戏设置','退出游戏'].forEach((s,i)=>{
 let y=442+i*88
 button(133,y,460,s,!i,72,i===3?24:29)
 if(i<2){panel(606,y+5,62,62,false,false);path('M629 '+(y+26)+'l15 10-15 10Z',G)}
 })
 rect(1464,32,421,55,'#031127b0','#ecc47870',5)
 mid(1674,58,'简体中文　｜　辅助功能　｜　全屏',20,W)
 txt(55,1024,'Minecraft  26.3     /     Fabric',23,W,'start','n',1)
 end(1860,1024,'主题　万象初启　　  ◇　音乐　　  ◇　重播开场',22,W)
}
function pause(){
 scene('lane',12);rect(0,0,1920,1080,'#09162a52');fade('left',1000);fade('right',900);fade('low',200)
 sigil(148,166,.87);txt(227,161,'万象',99,I,'start','s')
 txt(108,282,'对局仍在进行',27,G);txt(326,283,'08:36',30,W,'start','n')
 ;['返回战斗','游戏设置','万象设置','操作说明','统计信息','断开连接'].forEach((s,i)=>button(108,351+95*i,399,s,i==0))
 panel(1232,98,573,888);portrait(1242,108,553,491)
 txt(1279,535,'天刑',67,I,'start','s');end(1755,545,'雷部　·　Lv. 8',24,G)
 kv(1284,648,467,'樱隙前线','3 v 3',G);kv(1284,705,467,'我方  /  敌方','12   /   09')
 line(1280,751,477);txt(1284,800,'当前技能',22,G)
 ;[0,2,3,5,6].forEach((n,i)=>skill(1284+i*98,848,n,75))
 key(108,990,'Esc',54);txt(181,1006,'返回战斗',20,D)
}
function settings(){
 scene('title',18);rect(0,0,1920,1080,'#040e22ca');header('游戏设置','SETTINGS')
 panel(70,180,378,750)
 ;['基础设置','视频设置','音乐与声音','控制与按键','界面与主题','万象设置','资源包','语言','辅助功能'].forEach((s,i)=>{
 let y=243+i*78
 if(i===4)panel(87,y-32,344,64,true,false)
 gem(132,y,.62,i===4?A:G);txt(171,y,s,25,i===4?W:D)
 })
 panel(482,180,1368,750)
 txt(535,245,'界面与主题',36,W,'start','b')
 rect(1407,215,390,57,'#000a1888','#c9b48d80',4);txt(1430,244,'搜索设置…',21,D);key(1739,227,'/')
 line(530,303,1265)
 const rows=['界面模式','界面画质','动态背景','界面粒子','背景模糊','界面动画','减少闪光']
 rows.forEach((s,i)=>{
 let y=362+78*i;txt(540,y,s,24,W)
 if(i<2){rect(937,y-26,278,51,'#041225','#c5b48975',3);mid(1076,y,i?'均衡':'完整万象',22,G);end(1193,y,'⌄',25,G)}
 else if(i==3||i==4){let a=i==3?.65:.35;bar(913,y,212,5,a,A);gem(913+212*a,y+2);end(1213,y,a*100+'%',22,G)}
 else{let on=i!==6;rect(1130,y-14,81,28,on?'#167777':'#112439','#cca96a',13);gem(on?1193:1148,y,1.24,on?A:D);end(1104,y,on?'开启':'关闭',21,on?A:D)}
 if(i<6)line(535,y+39,680,'#b4c7e433')
 })
 img(1295,347,494,278,'art/title.png')
 rect(1295,347,494,278,'none',G)
 txt(1295,679,'万象初启',36,I,'start','b');end(1786,680,'切换主题  ›',22,A)
 txt(1295,749,'当前使用均衡画质，保留三维角色、',22,D)
 txt(1295,791,'少量粒子和简化的背景虚化。',22,D)
 button(70,964,274,'恢复默认',false,67,22);button(1551,964,299,'完成',true,67)
}

function lobby(){
 scene('lobby');fade('top',166);fade('low',315);fade('right',698)
 sigil(81,59,.62);txt(144,58,'万象',55,I,'start','s')
 ;['大厅','角色图鉴','训练场','战绩'].forEach((s,i)=>tab(338+156*i,53,146,s,i===0))
 end(1846,56,'万象设置　　｜　　关闭面板  ×',21,W)
 group(384,98,.82)
 panel(1320,154,521,842)
 img(1330,164,501,277,'art/lane.png')
 rect(1330,225,501,216,'url(#low)')
 txt(1364,350,'樱隙前线',58,I,'start','s')
 txt(1368,409,'3 v 3　·　单路对抗',23,W)
 txt(1366,498,'我的队伍',28,G,'start','b');end(1796,498,'3 / 3',25,D,'n')
 ;['天刑','青萝','铆钉'].forEach((s,i)=>{
 let y=554+i*95
 line(1365,y-15,430,'#8eacc83f');pic(1367,y,i,64)
 txt(1450,y+15,allies[i],23,W);txt(1450,y+50,s,19,D)
 end(1792,y+32,i?'已准备':'队长',22,i?A:G)
 })
 button(1360,863,440,'开始匹配',true,85,32)
 close()
 txt(83,933,'雷部  ·  近战战士',23,G);txt(74,1007,'天刑',77,I,'start','s')
 txt(306,1010,'〈　切换展示角色　〉',22,W)
}
function draft(){
 scene('thunder');fade('left',584);fade('right',624);fade('low',490)
 panel(60,60,333,98)
 txt(96,109,'轮到你选择',27,G);end(355,108,'18',55,W,'n')
 for(let side of [0,1]){
 let x=side?1520:60,col=side?R:B
 txt(x,237,side?'敌方队伍':'我方队伍',27,col,'start','b',3);line(x,268,328)
 for(let i=0;i<3;i++){
 let y=292+i*119,me=!side&&!i
 panel(x,y,330,104,me,false)
 if(me||side&&i===0)pic(x+13,y+13,me?0:3,78)
 else {rect(x+15,y+15,74,74,'#091325','#af99745e');mid(x+52,y+49,'?',38,D,'n')}
 txt(x+114,y+33,(side?foes:allies)[i],24,W)
 txt(x+114,y+74,i?'等待选择':me?'天刑  ·  预选':'寒泽  ·  已锁定',19,me?A:i?D:G)
 }
 }
 txt(1510,85,'天刑',86,I,'start','s');txt(1701,104,'雷部  /  战士',22,G)
 txt(67,753,'全部角色',24,G);txt(227,753,'收藏　　 最近使用',21,D)
 end(1840,752,'名称或拼音搜索　…',22,D)
 line(65,785,1790)
 for(let i=0;i<18;i++){
 let x=74+i*98;pic(x,812,i,84,i===0)
 if(i===3){rect(x,812,84,84,'#0c1228ab');mid(x+42,853,'已锁',18,W)}
 }
 mid(1854,851,'›',46,G)
 ;[0,2,3,5,6].forEach((v,i)=>skill(72+i*83,953,v,65))
 button(744,938,432,'确认选择',true,86,30)
 button(1534,947,309,'向队友亮选',false,69,23)
}
function combat(){
 scene('lane')
 fade('top',164);fade('low',267)
 panel(36,35,298,298)
 img(47,46,276,276,base+'minimap/maps/cherry_rift_frontline_3v3_v2.png')
 ;[[107,213,1],[166,179,0],[211,150,2]].forEach(([x,y,i])=>pic(x,y,i,34,!i))
 panel(688,18,544,80)
 mid(775,56,'12',44,B,'n');mid(1145,56,'09',44,R,'n')
 mid(960,55,'08:36',32,W,'n',3)
 gem(845,57,.8,B);gem(1074,57,.8,R)
 rect(1584,192,336,270,'url(#right)');panel(1514,35,366,73,false,false);pic(1527,44,0,54);txt(1599,72,'行舟',22,W)
 mid(1690,71,'击败',19,G);end(1786,72,'南风',22,W);pic(1808,44,4,54)
 for(let i=0;i<2;i++){
 let y=240+i*99
 rect(1578,y-11,301,89,'url(#right)')
 pic(1802,y,i+1,65);end(1780,y+10,allies[i+1],21,W)
 bar(1651,y+37,128,10,.87-i*.24,'#45cebb');bar(1651,y+56,128,5,.38+i*.29,B)
 }
 ;[[455,501,115],[561,476,64],[639,473,61],[1006,488,86],[1191,480,122]].forEach(([x,y,w],i)=>bar(x-w/2,y,w,8,i===0?.22:.8,i>2?'#72bdff':i===0?'#ffc452':'#fd5456'))
 path('M944 540h11m10 0h11M960 524v11m0 10v11','none','#071125',5);path('M944 540h11m10 0h11M960 524v11m0 10v11','none',W,2)
 panel(569,857,782,196)
 pic(594,889,0,132,true)
 rect(628,1006,66,33,'#071425',G,5);mid(661,1022,'Lv.8',20,G,'n')
 bar(756,877,558,25,.84,'#139e8c');mid(1035,888,'1,850 / 2,200',18,W,'n')
 bar(756,910,558,20,.64,'#337cd2');mid(1035,919,'320 / 500',18,W,'n')
 bar(756,936,558,4,.52,G)
 ;[0,2,3,5,6].forEach((n,i)=>{
 let x=777+i*112;skill(x,957,n,71)
 if(i===2){rect(x,957,71,71,'#040b1ec4');mid(x+35,989,'4',37,W,'n')}
 key(x+52,1008,i||'被',30)
 })
 panel(763,794,395,52,false,false)
 mid(960,820,'雷灵   ◆ ◆ ◇　　 雷楔   ◆ ◇',19,A)
 ;['blood_pill','scout_totem','spirit_snare'].forEach((s,i)=>{
 let x=50+92*i
 rect(x,948,73,73,N,M,5);img(x+5,953,63,63,base+'sprites/supply_'+s+'.png');key(x+52,1002,'ZXG'[i],31)
 })
 panel(1586,954,288,78,false,false);key(1607,977,'E');txt(1664,994,'界枢',23,W);end(1850,992,'◆ 1,280',24,G)
}
function hub(){
 scene('lane',16);rect(0,0,1920,1080,'#031126bb');header('万象界枢','NEXUS')
 panel(66,184,473,819);portrait(76,194,453,466)
 txt(111,591,'天刑',68,I,'start','s');end(493,604,'雷部　·　Lv. 8',22,G)
 ;[['生命','1,850 / 2,200'],['法力','320 / 500'],['物理攻击','186'],['法术强度','65'],['金币','1,280']].forEach(([k,v],i)=>kv(112,704+59*i,377,k,v,i===4?G:W))
 panel(565,184,734,819)
 ;['技能','属性','补给'].forEach((s,i)=>tab(594+i*144,245,143,s,i===0))
 end(1258,244,'技能点   1',24,A)
 ;['被动  ·  二选一','常规','主要  ·  二选一','终极  ·  二选一'].forEach((s,i)=>{
 txt(601,327+164*i,s,19,G);line(801,327+i*164,450)
 })
 for(let i=0;i<8;i++){
 let x=598+i%2*347,y=359+Math.floor(i/2)*164
 panel(x,y,318,105,i===2,false);skill(x+16,y+15,i,74)
 txt(x+111,y+32,names[i],25,W)
 txt(x+111,y+76,['已选择','分支未选','2 / 5　可升级','2 / 5','分支未选','1 / 5','1 / 3','分支未选'][i],19,i===2?A:D)
 }
 panel(1324,184,530,819)
 skill(1374,234,2,100);txt(1502,264,'闪雷',45,I,'start','b');txt(1502,317,'常规技能   ·   位移',22,G)
 line(1374,379,430)
 kv(1376,429,428,'等级','2   →   3',A);kv(1376,482,428,'法力消耗','70',B);kv(1376,535,428,'冷却时间','10 秒')
 ;['闪烁至可见落点，对周围敌人造成','物理伤害，施加 1 层感电并埋下','1 枚雷楔。触发雷劫麻痹时返还','2.5 秒冷却。'].forEach((s,i)=>txt(1376,616+i*41,s,22,W))
 txt(1376,817,'水平距离 6.5 格　·　落点半径 3 格',21,G)
 button(1373,879,431,'确认升级',true,79,28)
}
function result(){
 scene('thunder');fade('left',600);fade('right',1600);fade('low',427)
 // Keep the hero entirely visible inside the victory illustration.
 portrait(0,0,809,1080,.459)
 rect(641,0,170,1080,'url(#right)')
 rect(0,0,809,247,'url(#top)');txt(64,81,'胜利',95,I,'start','s')
 txt(75,157,'V I C T O R Y',23,G,'start','n',4)
 sigil(128,814,1.1)
 txt(223,809,'MVP',79,I,'start','n',7)
 txt(78,925,'天刑',75,I,'start','s')
 txt(288,929,'行舟',33,W,'start','b')
 txt(85,1008,'12 击杀　　 2 死亡　　 16 助攻',24,G)
 rect(806,0,1114,1080,'#050f20eb')
 txt(872,90,'樱隙前线',45,I,'start','b')
 end(1844,91,'3 v 3　　 18:32',27,G,'n')
 ;['战绩总览','数据对比','个人表现','对局回顾'].forEach((s,i)=>tab(862+i*249,187,237,s,i===0))
 const data=[['12 / 2 / 16','8,920','MVP'],['5 / 3 / 21','7,250','妙手回春'],['15 / 4 / 9','8,100','破军'],['4 / 8 / 3','7,540','SVP'],['3 / 11 / 5','6,240',''],['2 / 13 / 4','5,980','']]
 ;[0,1].forEach(side=>{
 let y=281+333*side
 txt(884,y,side?'敌方   09':'我方   32',25,side?R:B,'start','b')
 mid(1340,y,'击杀 / 死亡 / 助攻',20,D);mid(1576,y,'经济',20,D);mid(1761,y,'荣誉',20,D)
 line(876,y+34,959)
 for(let j=0;j<3;j++){
 let i=j+side*3,t=y+80+87*j
 if(!i)rect(874,t-39,964,78,'#18546080','#d8b375')
 pic(887,t-31,i,62);txt(973,t-16,[...allies,...foes][i],22,W)
 txt(973,t+17,['天刑','青萝','铆钉','寒泽','落霞','朔'][i],18,D)
 mid(1340,t,data[i][0],24,W,'n');mid(1576,t,data[i][1],24,W,'n');mid(1761,t,data[i][2],22,G,'b')
 }
 })
 button(880,947,266,'保存战绩',false,72,23);button(1214,947,268,'返回大厅',false,72,23);button(1518,947,318,'再排一局',true,72,24)
}
function prepare(){
 scene('lane',12);rect(0,0,1920,1080,'#04142d8a')
 panel(362,120,1196,832)
 sigil(447,211,.78);txt(529,208,'泉水备战',60,I,'start','s')
 end(1312,200,'解除泉水限制',23,D);end(1486,195,'4.8',69,G,'n')
 bar(429,279,1058,6,.96,A)
 txt(430,349,'被动选择',27,G,'start','b');txt(430,501,'技能学习',27,G,'start','b');txt(430,552,'技能点　1',21,A)
 ;[0,1,2,3].forEach((i)=>{
 let x=649+(i%2)*430,y=324+150*Math.floor(i/2)
 panel(x,y,408,110,false,false);skill(x+18,y+17,i,76)
 txt(x+123,y+52,names[i],27,W)
 if(i%2===0)end(x+378,y+52,'推荐',19,A)
 })
 txt(430,670,'属性购买',27,G,'start','b');txt(430,719,'金币　500',21,G)
 ;['力量','智慧','攻速','防御','急速','移速'].forEach((s,i)=>{
 let x=649+i*142;panel(x,633,128,115,false,false)
 gem(x+64,662,1.1,[R,'#b1abff',G,B,A,'#b6ff9d'][i]);mid(x+64,714,'＋'+s,22,W)
 })
 line(428,791,1060)
 txt(429,867,'单击学习或购买',23,D)
 button(887,828,273,'详细界枢',false,76,23)
 button(1189,828,298,'完成备战',true,76,25)
}
function draw(){
 o=''
 const index=+location.hash.slice(1)||1
 ;[title,pause,settings,lobby,draft,combat,hub,result,prepare][index-1]()
 document.querySelector('#frame').innerHTML=o
}
onhashchange=draw
onkeydown=e=>{if(/^[1-9]$/.test(e.key))location.hash=e.key}
draw()
