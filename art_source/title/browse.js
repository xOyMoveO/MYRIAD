const panel=document.querySelector('#browse')
const worlds=[
 ['樱落山居','生存模式','普通','今天  20:36',0],
 ['云端训练场','创造模式','和平','昨天  16:08',1],
 ['北境长夜','生存模式','困难','12 月 21 日  22:17',2]
]
const servers=[
 ['万象 · 双城争锋','5v5 团队对抗','38 / 60',24,3],
 ['浮空竞技场','3v3 单路对抗','12 / 24',46,1],
 ['樱谷小筑','好友生存','4 / 10',68,0],
 ['北境远征','生存探索','—',null,2]
]
let single,items,current,visible,noticeTimer
const picture=id=>'<span class="pic p'+id+'"></span>'
const action=(name,primary=false)=>'<button class="action '+(primary?'primary':'')+'">'+name+'</button>'
function route(){
 const key=location.hash.slice(1)
 panel.hidden=!['single','multi'].includes(key)
 if(panel.hidden){panel.replaceChildren();return}
 single=key==='single'
 selected=Number(single)
 items=single?worlds:servers
 current=0
 panel.innerHTML=`
 <header><button class="back"><b>‹</b> 返回主菜单</button><h1>${rows[selected]}</h1><span class="brand">万象　M Y R I A D</span></header>
 <div class="bar"><div><strong>${single?'选择世界':'服务器列表'}</strong><small></small></div>
 <input type="search" aria-label="搜索" placeholder="搜索${single?'世界':'服务器'}名称…"></div>
 <article></article>
 <footer><div class="tools">${(single?['编辑','重建','删除']:['刷新','编辑','删除']).map(s=>action(s)).join('')}</div>
 <div class="tools">${(single?['创建新的世界']:['直接连接','添加服务器']).map(s=>action(s)).join('')}${action(single?'进入世界':'加入服务器',true)}</div></footer>
 <div role="status" class="notice"></div>`
 panel.querySelector('input').oninput=renderList
 renderList()
}
function renderList(){
 const query=panel.querySelector('input').value.trim()
 visible=items.map((_,i)=>i).filter(i=>items[i][0].includes(query))
 if(!visible.includes(current))current=visible[0]??-1
 panel.querySelector('.bar small').textContent=single?visible.length+' 个存档':visible.filter(i=>items[i][3]).length+' / '+visible.length+' 在线'
 const html=visible.map(i=>{
  const [name,mode,extra,value,id]=items[i]
  if(single)return `<button class="card" data-id="${i}">${picture(id)}
   <span class="info"><span class="name">${name}</span>
   <span class="meta"><em>${mode} · ${extra}</em>26.3</span>
   <small>上次游玩　${value}</small></span></button>`
  return `<button class="row" data-id="${i}">${picture(id)}
   <span><span class="name">${name}</span><small>${mode}</small></span>
   <span class="count">${extra}</span>
   <span class="ping">${value?value+' ms<i class="signal"></i>':'<span class="off">无法连接</span>'}</span></button>`
 }).join('')
 const area=panel.querySelector('article')
 area.style.justifyContent='flex-start'
 area.innerHTML=!html?'<p>没有匹配的结果，请尝试其他名称。</p>':single?html:'<div class="list">'+html+'</div><div class="detail"></div>'
 choose(current)
}
function choose(i){
 current=i
 panel.querySelectorAll('[data-id]').forEach(b=>b.setAttribute('aria-pressed',Number(b.dataset.id)===i))
 for(const b of panel.querySelectorAll('.action')){
  b.disabled=(i<0&&['编辑','删除','重建','进入世界','加入服务器'].includes(b.textContent))||
   (!single&&i>=0&&!items[i][3]&&b.classList.contains('primary'))
 }
 if(!single&&i>=0){
  const [name,mode,count,ping,id]=items[i]
  panel.querySelector('.detail').innerHTML=`${picture(id)}<div class="info">
   <span class="name">${name}</span><span class="meta"><em>${mode}</em>26.3</span>
   <small>${ping?'在线玩家　'+count:'服务器离线'}</small></div>`
 }
}
function preview(message){
 const n=panel.querySelector('.notice')
 n.textContent=message
 clearTimeout(noticeTimer)
 noticeTimer=setTimeout(()=>n.textContent='',2200)
}
panel.onclick=e=>{
 const b=e.target.closest('button')
 if(!b)return
 if(b.matches('.back')){location.hash='menu';return}
 if(b.dataset.id!==undefined){choose(Number(b.dataset.id));return}
 if(b.textContent==='刷新'){renderList();preview('已刷新示例服务器列表');return}
 preview('设计预览　·　'+b.textContent+(['进入世界','加入服务器','编辑','删除','重建'].includes(b.textContent)?'　'+items[current][0]:''))
}
panel.ondblclick=e=>{if(e.target.closest('[data-id]'))panel.querySelector('.primary').click()}
addEventListener('keydown',e=>{
 if(panel.hidden)return
 if(e.key==='Escape'){
  if(e.target.matches('input')&&e.target.value)return
  location.hash='menu';return
 }
 if(e.target.matches('input'))return
 if(e.key==='Enter'&&(!e.target.matches('button')||e.target.matches('[data-id]'))){e.preventDefault();panel.querySelector('.primary').click()}
 if(!visible.length||!['ArrowDown','ArrowUp','ArrowLeft','ArrowRight'].includes(e.key))return
 e.preventDefault()
 const delta=['ArrowDown','ArrowRight'].includes(e.key)?1:-1
 choose(visible[(visible.indexOf(current)+delta+visible.length)%visible.length])
 panel.querySelector('[data-id="'+current+'"]').focus()
})
addEventListener('hashchange',route)
route()
