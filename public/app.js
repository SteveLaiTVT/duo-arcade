import { games, gameById, kindName, patterns, beadColors } from './games.js'
import { beadArtwork, beadPattern } from './bead-art.js'
import { mountBeadStudio } from './bead-studio.js'
import { createGame, applyInput, tick, clamp } from './engine.js'
import { icon, installIcons, pixelWord } from './icons.js'
import { draw, pointerPosition } from './render.js'
import { bindStagePads, padMarkup } from './stage-pads.js'
import { bindCarryHud, carryConsole, carryHeader, carryResult } from './carry-hud.js'
import { preloadCarryArt } from './carry-scene.js'
import { bindHuntHud, huntConsole, huntHeader, huntResult } from './hunt-hud.js'
import { preloadHuntArt } from './hunt-scene.js'
import { practicePartner } from './practice.js'
import { request, RoomConnection } from './connection.js'

installIcons()
const $=s=>document.querySelector(s)
const lobby=$('#lobby'), stage=$('#stage'), studio=$('#bead-studio'), dialog=$('#dialog'), content=$('#dialog-content')
const escapeHTML=value=>String(value).replace(/[&<>"']/g,c=>({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[c]))
function saved(store,key,fallback){try{return JSON.parse(window[store].getItem(key))??fallback}catch{return fallback}}
function save(store,key,value){try{if(value===null)window[store].removeItem(key);else window[store].setItem(key,JSON.stringify(value))}catch{}}
const oldFavs=saved('localStorage','duo.favorites',[])
const favorites=new Set(Array.isArray(oldFavs)?oldFavs.filter(id=>Object.hasOwn(gameById,id)):[])
let soundOn=saved('localStorage','duo.sound',true), audioCtx
let featured=0,view='lobby',filter='all',modal='',modalGame=null,room=null,run=null,toastTimer
let disposeStudio
let config=null, pendingConfig=null
function getConfig(){
  if(config)return Promise.resolve(config)
  if(!pendingConfig)pendingConfig=fetch('/api/config',{cache:'no-store'}).then(r=>{if(!r.ok)throw Error();return r.json()}).then(v=>config=v).catch(()=>null).finally(()=>pendingConfig=null)
  return pendingConfig
}
getConfig()
function beep(note=420, duration=.06, delay=0, volume=.035) {
  if(!soundOn)return
  try{
    audioCtx ||= new (window.AudioContext||window.webkitAudioContext)()
    if(audioCtx.state==='suspended')audioCtx.resume().catch(()=>{})
    const osc=audioCtx.createOscillator(),gain=audioCtx.createGain(),t=audioCtx.currentTime+delay
    osc.type='triangle';osc.frequency.setValueAtTime(note,t)
    gain.gain.setValueAtTime(volume,t);gain.gain.exponentialRampToValueAtTime(.0005,t+duration)
    osc.connect(gain);gain.connect(audioCtx.destination);osc.start(t);osc.stop(t+duration)
  }catch{}
}
function haptic(pattern) {
  if (soundOn && !matchMedia('(prefers-reduced-motion: reduce)').matches) navigator.vibrate?.(pattern)
}
function playFeedback(r) {
  const s = r.state
  if (r.effectEvent === s.event) return
  r.effectEvent = s.event
  if (s.id === 'carry') {
    if (s.cue === 'bump') { beep(120,.19); beep(83,.15,.07); haptic([55,35,32]) }
    if (s.cue === 'block') { beep(151,.08); haptic(18) }
    if (s.cue === 'clear') beep(523,.13)
    if (s.cue === 'checkpoint' || s.cue === 'finish') {
      const notes = s.cue === 'finish' ? [392,494,587,784] : [494,587,740]
      notes.forEach((note, i) => beep(note,.22,i*.12))
      haptic(s.cue === 'finish' ? [30,55,45] : 24)
    }
  }
  if (s.id === 'hunt') {
    const hider = s.hider === r.seat
    if (s.cue === 'morph') { beep(380,.12); beep(644,.12,.07); haptic(18) }
    if (s.cue === 'go') { beep(480,.1); beep(740,.2,.12) }
    if (s.cue === 'found') { beep(447,.16); beep(850,.22,.09); haptic([40,48,55]) }
    if (!hider || s.effect) {
      if (s.cue === 'shot') { beep(225,.09); haptic(17) }
      if (s.cue === 'break' || s.cue === 'empty') { beep(135,.16); beep(265,.09,.05); haptic([30,26,15]) }
    }
  }
}
function soundButton(){
  const el=$('#sound'),label=soundOn?'关闭音效与震动':'打开音效与震动'
  el.innerHTML=icon(soundOn?'sound':'mute');el.title=label;el.setAttribute('aria-label',label);el.setAttribute('aria-pressed',String(soundOn))
}
$('#sound').onclick=()=>{soundOn=!soundOn;save('localStorage','duo.sound',soundOn);soundButton();if(soundOn)beep(523);toast(soundOn?'音效与震动已开启':'音效与震动已关闭')}
soundButton()
function toast(message){
  const el=$('#toast');el.textContent=message;el.classList.add('show')
  clearTimeout(toastTimer);toastTimer=setTimeout(()=>el.classList.remove('show'),2400)
}
function feature(index){
  featured=index
  const g=games[index]
  $('#hero-art').style.backgroundImage='url("/art/'+g.cover+'.webp")'
  $('#hero-title').textContent=g.name
  $('#hero-desc').textContent=g.intro
  $('#hero-index').textContent=String(index+1).padStart(2,'0')+' / '+String(games.length).padStart(2,'0')
  pixelWord($('#hero-en'),g.en,'#c2fa73')
  $('#hero-en').setAttribute('aria-label',g.en.toUpperCase())
  $('#pager').innerHTML=games.map((v,i)=>'<button data-feature="'+i+'" class="'+(i===index?'current':'')+'" aria-label="切换到'+v.name+'" aria-pressed="'+(i===index)+'" title="'+v.name+'"></button>').join('')
}
$('#pager').onclick=e=>{const b=e.target.closest('[data-feature]');if(b)feature(Number(b.dataset.feature))}
function renderLibrary(){
  const favView=view==='favorites'
  lobby.classList.toggle('favorites',favView);$('.hero').hidden=favView
  $('#library-title').textContent=favView?'我的收藏':'游戏卡带'
  $('#library-en').textContent=favView?'FAVORITES':'GAME LIBRARY'
  for(const [id,on] of [['#nav-lobby',!favView],['#nav-favs',favView]]){const b=$(id);b.classList.toggle('active',on);b.setAttribute('aria-current',on?'page':'false')}
  $('#filters').querySelectorAll('button').forEach(b=>{b.classList.toggle('on',filter===b.dataset.filter);b.setAttribute('aria-pressed',String(filter===b.dataset.filter))})
  const list=games.filter(g=>(!favView||favorites.has(g.id))&&(filter==='all'||g.kind===filter))
  $('#cards').innerHTML=list.map(g=>{
    const fav=favorites.has(g.id)
    return '<article class="card" style="--game-color:'+g.color+'"><button class="card-main" data-open="'+g.id+'" aria-label="玩'+g.name+'"><span class="thumb"><img src="/art/'+g.cover+'.webp" alt="" draggable="false"></span><span class="card-info"><span class="card-title-line"><strong class="card-name">'+g.name+'</strong>'+icon('go')+'</span><span class="card-meta">'+icon(g.kind==='coop'?'cooperate':'swords')+kindName[g.kind]+'</span></span></button><button class="heart-btn '+(fav?'selected':'')+'" data-favorite="'+g.id+'" aria-label="'+(fav?'取消收藏':'收藏')+g.name+'" aria-pressed="'+fav+'" title="'+(fav?'取消收藏':'收藏')+'">'+icon(fav?'heartFill':'heart')+'</button></article>'
  }).join('')||'<div class="empty">'+icon('heart')+'<p>'+(favorites.size?'这个分类还没有收藏的卡带。':'点卡带上的爱心，把想玩的游戏收在这里。')+'</p><button data-all="1">回游戏大厅</button></div>'
}
function setView(next){
  clearStudio()
  document.body.classList.remove('playing')
  view=next;filter='all';lobby.hidden=false;stage.hidden=true;stage.innerHTML='';stage.classList.remove('expanded')
  $('#join').hidden=false;document.title='双人街机厅 · Duo Arcade';renderLibrary();window.scrollTo(0,0)
}
function clearStudio(){
  disposeStudio?.()
  disposeStudio=undefined
  studio.hidden=true
  const url=new URL(location.href)
  if(url.searchParams.get('studio')==='beads'){
    url.searchParams.delete('studio')
    history.replaceState(null,'',url)
  }
}
function openBeadStudio(work){
  closeModal()
  release()
  if(document.fullscreenElement===stage)document.exitFullscreen?.().catch(()=>{})
  lobby.hidden=true;stage.hidden=true;studio.hidden=false;$('#join').hidden=true
  document.title='拼豆工坊 · 双人街机厅'
  if(!run){
    const url=new URL(location.href)
    url.searchParams.set('studio','beads')
    history.replaceState(null,'',url)
  }
  disposeStudio=mountBeadStudio(studio,{work,getConfig,onClose:()=>{
    if(run){
      clearStudio();stage.hidden=false;document.title=gameById[run.id].name+' · 双人街机厅'
      stage.querySelector('[data-stage=studio]')?.focus({preventScroll:true})
      window.scrollTo(0,0)
    }else setView(view)
  }})
  window.scrollTo(0,0)
}
function goView(next){
  if(run||room){askLeave(next);return}
  closeModal();setView(next)
}
$('#nav-lobby').onclick=()=>goView('lobby')
$('#nav-favs').onclick=()=>goView('favorites')
$('.brand').onclick=e=>{e.preventDefault();goView('lobby')}
$('#filters').onclick=e=>{const b=e.target.closest('[data-filter]');if(b){filter=b.dataset.filter;renderLibrary()}}
$('#cards').onclick=e=>{
  const b=e.target.closest('button');if(!b)return
  if(b.dataset.favorite){const id=b.dataset.favorite;favorites.has(id)?favorites.delete(id):favorites.add(id);save('localStorage','duo.favorites',[...favorites]);renderLibrary();document.querySelector('[data-favorite="'+id+'"]')?.focus({preventScroll:true});beep(660);return}
  if(b.dataset.open)openGame(gameById[b.dataset.open])
  if(b.dataset.all)goView('lobby')
}
$('#hero-play').onclick=()=>openGame(games[featured])
$('#hero-rules').onclick=()=>rules(games[featured])
$('#join').onclick=()=>joinForm()
function closeModal(){modal='';modalGame=null;if(dialog.open)dialog.close()}
function showModal(kind,title,body,g=null,canClose=true){
  if(run)release()
  modal=kind;modalGame=g
  content.innerHTML='<div class="dialog-body"><div class="dialog-head"><h2 id="dialog-title">'+title+'</h2>'+(canClose?'<button class="icon-btn dialog-close" data-act="close" aria-label="关闭">'+icon('close')+'</button>':'')+'</div>'+body+'</div>'
  if(!dialog.open)dialog.showModal()
}
function cmd(act,label,name='',style='secondary'){return '<button class="btn '+style+'" data-act="'+act+'">'+(name?icon(name):'')+label+'</button>'}
function openGame(g){
  if(g.id==='carry')preloadCarryArt()
  if(g.id==='hunt')preloadHuntArt()
  beep(440)
  const locked=config?.locked
  const beads=g.id==='beads'
  const create=cmd('create','创建房间','people',beads?'secondary':'primary')
  showModal('game',g.name,'<div class="modal-cover"><img src="/art/'+g.cover+'.webp" alt=""><span>'+g.en+'</span></div><p>'+g.intro+'</p><div class="status-line">'+kindName[g.kind]+' · '+g.goal+'</div>'+(locked?passwordField():'')+'<div class="form-error" role="alert"></div><div class="modal-actions">'+(beads?cmd('studio','照片创作','gem','primary'):'')+create+(g.id==='hunt'?'':cmd('practice','单人练习','pad'))+'</div><button class="low-action" data-act="rules">查看玩法说明</button>',g)
}
function passwordField(){return '<label class="field">双人口令<input id="pass" type="password" maxlength="256" autocomplete="off" placeholder="输入服务器设置的口令"></label>'}
function rules(g){
  showModal('rules',g.name+'玩法','<ol class="rules">'+g.rules.map(rule=>'<li>'+rule+'</li>').join('')+'</ol><div class="modal-actions">'+cmd(run?'close':'select',run?'返回游戏':'选择游玩方式',run?'pad':'play','primary')+'</div>',g)
}
function joinForm(code=''){
  showModal('join','加入私密房间','<p>输入搭档给你的 6 位邀请码，坐到另一个玩家位。</p><form id="join-form"><label class="field">房间邀请码<input required id="join-code" class="code-input" maxlength="6" minlength="6" pattern="[A-HJ-NP-Za-hj-np-z2-9]{6}" title="输入 6 位邀请码" autocomplete="off" autocapitalize="characters" spellcheck="false" placeholder="例如 A3K7M2" value="'+escapeHTML(code)+'"></label>'+(config?.locked?passwordField():'')+'<div class="form-error" role="alert"></div><div class="modal-actions"><button type="submit" class="btn primary">'+icon('door')+'加入房间</button></div></form>')
  $('#join-code').focus()
  $('#join-code').oninput=e=>{e.target.value=e.target.value.toUpperCase().replace(/[^A-Z2-9]/g,'')}
  $('#join-form').onsubmit=e=>{e.preventDefault();enterRoom(null)}
}
function formError(message){const el=content.querySelector('.form-error');if(el)el.textContent=message;else toast(message)}
let entering=false
async function enterRoom(g){
  if(entering)return
  const activeModal=modal,whichGame=modalGame
  entering=true
  const formButtons=[...content.querySelectorAll('button')];formButtons.forEach(b=>b.disabled=true)
  try{
    await getConfig()
    if(modal!==activeModal||modalGame!==whichGame)return
    const code=$('#join-code')?.value.trim().toUpperCase()
    if(config?.locked&&!$('#pass')){if(g)openGame(g);else joinForm(code);formError('请输入双人口令');return}
    const password=$('#pass')?.value||''
    const ticket=await request(g?'/api/rooms':'/api/rooms/'+encodeURIComponent(code)+'/join',g?{game:g.id,password}:{password})
    if(modal!==activeModal||modalGame!==whichGame){request('/api/rooms/'+ticket.code+'/leave',{},ticket.token).catch(()=>{});return}
    startRoom(ticket)
  }catch(error){formError(error.status?error.message:'暂时连不上房间服务，请稍后重试')}
  finally{entering=false;formButtons.forEach(b=>b.disabled=false)}
}
function waiting(frame=room?.lastFrame){
  if(!room)return
  const t=room.ticket, players=frame?.players??[], seats=players.map(p=>p.online?'已入座':p.joined?'连接中':'等待加入')
  const key=seats.join('|')
  if(modal==='wait'&&room.waitKey===key)return
  room.waitKey=key
  const hosting=t.seat===0
  const text=hosting?'的房间已经准备好了，把邀请码发给搭档。':'的座位已保留，搭档连接后自动开局。'
  const seatsHtml=[0,1].map(i=>'<span class="seat '+(players[i]?.online?'':'vacant')+'">'+icon('pad')+'P'+(i+1)+' '+(seats[i]||'等待连接')+'</span>').join('')
  showModal('wait',hosting?'等待搭档加入':'等待搭档连接','<p>'+gameById[t.game].name+text+'</p><div class="room-key mono">'+t.code+'</div><div class="seats">'+seatsHtml+'</div>'+(hosting?'<div class="modal-actions">'+cmd('copylink','复制邀请链接','link','primary')+cmd('copycode','复制邀请码','copy')+'</div>':'')+'<button class="low-action" data-act="leave">关闭房间</button>',gameById[t.game],false)
}
async function copyText(text,button){
  let done=false
  try{await navigator.clipboard.writeText(text);done=true}catch{
    const box=document.createElement('textarea');box.value=text;box.setAttribute('readonly','');box.style.cssText='position:fixed;opacity:0;top:0;left:0';(dialog.open?content:document.body).append(box);box.select()
    try{done=document.execCommand('copy')}catch{}box.remove()
  }
  if(!done){
    const field=document.createElement('input');field.className='copy-fallback';field.value=text;field.readOnly=true
    ;(dialog.open?content:stage).append(field);field.select();toast('请复制选中的内容');return
  }
  if(button){const original=button.innerHTML;button.innerHTML=icon('check')+'已复制';setTimeout(()=>{if(button.isConnected)button.innerHTML=original},1500)}
  else toast('已复制')
}
function invitation(code){const u=new URL(location.href);u.search='';u.hash='';u.searchParams.set('room',code);return u.toString()}
function clearInvite(){const u=new URL(location.href);if(u.searchParams.has('room')){u.searchParams.delete('room');history.replaceState(null,'',u)}}
function startRoom(ticket){
  if(ticket.game==='carry')preloadCarryArt()
  if(ticket.game==='hunt')preloadHuntArt()
  room?.stop()
  save('sessionStorage','duo.seat',ticket)
  clearInvite()
  closeModal()
  const live=new RoomConnection(ticket,frame=>{if(room===live)receive(frame)},()=>{if(room!==live)return;if(run){run.phase='reconnecting';run.localView=null;release();updateHUD()}else if(modal!=='leave')showModal('connecting','正在重新连接','<p>恢复网络后会自动回到原来的座位。</p><button class="low-action" data-act="leave">离开房间</button>',null,false)},message=>{if(room===live){endSession();setView('lobby');notice(message)}})
  room=live
  showModal('connecting','正在连接房间','<p>正在连接 '+ticket.code+'…</p><button class="low-action" data-act="leave">离开房间</button>',null,false)
  live.listen()
}
function notice(message){showModal('notice','房间已关闭','<p>'+escapeHTML(message)+'</p><div class="modal-actions">'+cmd('close','回到大厅','pad','primary')+'</div>')}
function receive(frame){
  room.lastFrame=frame
  if(frame.phase==='waiting'){
    if(modal!=='leave')waiting()
    return
  }
  if(['wait','connecting'].includes(modal))closeModal()
  if(!run||run.round!==frame.round){
    makeRun(frame.game,room.ticket.seat,frame.round,frame.state,false)
    if(modal==='leave')return
  }
  const now=performance.now()
  run.previous=run.snapAt?visualState(run,now):null
  if(!['carry','hunt'].includes(run.id)&&frame.state.event!==run.lastEvent&&run.lastEvent>=0)beep(frame.state.result!==null?740:520)
  if(run.state?.turn!==frame.state.turn||run.state?.moving&&!frame.state.moving)run.aim=null
  const wasPlaying=run.phase==='playing'
  run.state=frame.state;run.lastEvent=frame.state.event;run.snapAt=now;run.phase=frame.phase;run.players=frame.players
  if(wasPlaying&&run.phase!=='playing'){run.localView=null;release()}
  updateHUD()
}
function endSession(){
  release();run=null;room?.stop();room=null;save('sessionStorage','duo.seat',null);clearInvite();closeModal()
  if(document.fullscreenElement)document.exitFullscreen?.().catch(()=>{})
  keys.clear()
}
function askLeave(next='lobby'){
  if(!run&&!room){closeModal();setView(next);return}
  const wasWaiting=!run
  showModal('leave',wasWaiting?'关闭这个房间？':'离开本局？','<p>'+(room?'离开后，双方都会退出这间私密房间。':'本次练习的比分会清零。')+'</p><div class="modal-actions">'+cmd('stay','继续'+(wasWaiting?'等待':'游戏'),'pad','primary')+cmd('leave-now','确认离开','door')+'</div>')
  dialog.dataset.next=next
}
function dismiss(){
  if(modal==='wait'||modal==='connecting'){askLeave();return}
  if(modal==='leave'){closeModal();if(room&&!run)waiting();return}
  closeModal()
}
dialog.addEventListener('cancel',e=>{e.preventDefault();if(!entering)dismiss()})
dialog.addEventListener('click',e=>{if(e.target===dialog&&!entering){const r=dialog.getBoundingClientRect();if(e.clientX<r.left||e.clientX>r.right||e.clientY<r.top||e.clientY>r.bottom)dismiss()}})
content.addEventListener('click',e=>{
  const b=e.target.closest('[data-act]');if(!b)return
  const act=b.dataset.act,g=modalGame
  if(act==='close'||act==='stay')dismiss()
  if(act==='select')openGame(g)
  if(act==='rules')rules(g)
  if(act==='studio')openBeadStudio()
  if(act==='practice')startPractice(g.id)
  if(act==='create')enterRoom(g)
  if(act==='copylink'&&room)copyText(invitation(room.ticket.code),b)
  if(act==='copycode'&&room)copyText(room.ticket.code,b)
  if(act==='leave')askLeave()
  if(act==='leave-now'){const live=room;const next=dialog.dataset.next||'lobby';endSession();setView(next);live?.leave()}
})
feature(0);renderLibrary()
function startPractice(id,round=1,previous=null){
  closeModal()
  makeRun(id,0,round,createGame(id,round-1,previous),true)
}
function makeRun(id,seat,round,state,practice){
  const g=gameById[id]
  if(document.fullscreenElement && document.fullscreenElement!==stage)document.exitFullscreen?.().catch(()=>{})
  run={id,seat,round,state,practice,phase:'playing',players:[],color:1,power:.72,aim:null,lastEvent:-1,previous:null,snapAt:0,bot:{next:0},acc:0,stamp:performance.now(),overlayKey:'',beadHover:-1}
  keys.clear();lobby.hidden=true;stage.hidden=Boolean(disposeStudio);stage.dataset.game=id;$('#join').hidden=true
  document.body.classList.add('playing')
  if(!disposeStudio)document.title=g.name+' · 双人街机厅'
  const hud = id === 'carry' ? carryHeader() : id === 'hunt' ? huntHeader() : `<div class="game-hud"><span class="player"><b>P1</b> ${seat === 0 ? '你' : '搭档'}</span><strong class="score" id="score"></strong><span class="player p2">${practice ? '电脑搭档' : seat === 1 ? '你' : '搭档'} <b>P2</b></span></div>`
  const bar = id === 'carry' ? carryConsole(seat, practice) : id === 'hunt' ? huntConsole() : `<div class="game-bar"><span class="game-note" id="game-note"></span><div class="game-controls" id="controls">${controls(id)}</div></div>`
  const [left, right] = padMarkup(id)
  stage.innerHTML = `<div class="stage-head"><div class="stage-title">
    <button class="icon-btn" data-stage="leave" aria-label="返回大厅" title="返回大厅">${icon('back')}</button>
    <div><h1>${g.name}</h1><small class="mono">${g.en}</small></div></div>
    <div class="stage-status"><span class="chip">${practice ? '单人练习' : '私密房间 ' + room.ticket.code}</span>
    <button class="icon-btn quick-rules" data-stage="rules" aria-label="玩法说明" title="玩法说明">${icon('book')}</button>
    <button class="icon-btn" data-stage="full" aria-label="横屏全屏" title="横屏全屏">${icon('expand')}</button></div></div>
    <div class="rotate-hint">${icon('pad')}横过手机，两侧摇杆更好操作。</div>
    <div class="stage-wrap ${left ? 'with-pads' : ''} ${right ? 'dual-pads' : ''}">
    <div class="play-hud">${hud}</div>
    ${left ? '<aside class="pad-rail pad-left">' + left + '</aside>' : ''}
    <div class="field-wrap">
    <canvas class="board-canvas" id="board" tabindex="0" width="800" height="440" aria-label="${g.name}游戏区域">${g.hint}</canvas>
    <div id="game-overlay" class="game-overlay" hidden></div></div>
    ${right ? '<aside class="pad-rail pad-right">' + right + '</aside>' : ''}
    <div class="play-console">${bar}</div></div>
    <div class="stage-guide">${icon('keyboard')}<span>${g.hint}</span><button data-stage="rules">玩法说明</button></div>`
  if (id === 'carry') {
    preloadCarryArt()
    run.updateSpecial = bindCarryHud(stage, seat)
  }
  if (id === 'hunt') {
    preloadHuntArt()
    run.updateSpecial = bindHuntHud(stage, seat)
  }
  run.effectEvent = state.event
  const current = run
  run.pads = bindStagePads(stage, current, move, game => {
    if (run !== current || current.phase !== 'playing' || dialog.open) return false
    if (game === 'pool') return current.state.turn === current.seat && !current.state.moving
    if (game === 'hunt') return Boolean(current.state.camera)
    return true
  })
  bindBoard();window.scrollTo(0,0)
  if(id==='pool')$('#strength').oninput=e=>{if(run)run.power=Number(e.target.value)/100}
  updateHUD()
}
const colorNames=['橡皮','莓红','浅粉','奶油白','薄荷绿','丁香紫','蜂蜜黄']
function beadSwatches(palette, target, active, custom){
  const colors=custom?[...new Set(target)].filter(Boolean).sort((a,b)=>a-b):[1,2,3,4,5,6]
  return [...colors,0].map(i=>{
    const name=i===0||!custom?colorNames[i]:'颜色 '+i
    return `<button data-color="${i}" class="swatch${i===0?' erase':''}${i===active?' active':''}" style="--swatch:${palette[i]}" title="${name}" aria-label="${name}" aria-pressed="${i===active}">${i===0?icon('eraser'):''}</button>`
  }).join('')
}
function controls(id){
  if(id==='pool')return '<label class="power">力度<input id="strength" type="range" min="0" max="100" value="72" aria-label="出杆力度"></label><button data-stage="shoot" class="control-btn hot">'+icon('target')+'出杆</button>'
  if(id==='tops')return '<button data-stage="dash" class="control-btn hot">'+icon('bolt')+'冲刺</button>'
  if(id==='beads')return '<div class="palette" aria-label="豆子颜色"></div>'
  return ''
}
function visualState(r,now){
  const s=r.state
  if(r.practice||r.phase!=='playing')return s
  const elapsed=(now-r.snapAt)/1000, mix=clamp(elapsed/.052,0,1),old=r.previous
  if(s.id==='hunt'&&s.camera){
    const camera=old?.camera
    return {...s,t:s.t+Math.min(.055,elapsed),camera:{
      ...s.camera,...r.localView,
      x:camera?camera.x+(s.camera.x-camera.x)*mix:s.camera.x,
      y:camera?camera.y+(s.camera.y-camera.y)*mix:s.camera.y
    }}
  }
  if(!old)return s
  const point=(p,last)=>{
    if(!last||Math.hypot(p.x-last.x,p.y-last.y)>110||p.down!==last.down)return p
    return {...p,x:last.x+(p.x-last.x)*mix,y:last.y+(p.y-last.y)*mix}
  }
  if(s.id==='carry'){
    return {...s,t:s.t+Math.min(.055,elapsed),
      distance:old.distance+(s.distance-old.distance)*mix,
      stride:old.stride+(s.stride-old.stride)*mix,
      lift:s.lift.map((height,i)=>old.lift[i]+(height-old.lift[i])*mix)}
  }
  if(s.id==='hockey')return {...s,pads:s.pads.map((p,i)=>point(p,old.pads[i])),puck:point(s.puck,old.puck)}
  if(s.id==='tops')return {...s,t: s.t+Math.min(.08,elapsed),tops:s.tops.map((p,i)=>point(p,old.tops[i]))}
  if(s.id==='pool'&&s.moving)return {...s,balls:s.balls.map((p,i)=>point(p,old.balls[i]))}
  return s
}
function displayText(el,value){if(el&&el.textContent!==value)el.textContent=value}
function updateHUD(){
  if(!run)return
  const r=run,s=r.state,score=$('#score'),note=$('#game-note'),ownTurn=s.turn===r.seat
  let headline=s.score[0]+' : '+s.score[1],message=''
  if(s.id==='hockey')message=s.serve>0?(s.message?s.message+' · 准备开球':'准备开球'):'抢七分 · '+(r.seat?'守住右侧球门':'守住左侧球门')
  if(s.id==='pool'){message=s.moving?'球在滚动…':ownTurn?'轮到你出杆':'搭档正在瞄准';$('[data-stage=shoot]').disabled=!ownTurn||s.moving||r.phase!=='playing'}
  if(s.id==='tops'){const p=s.tops[r.seat];message='旋力 '+Math.ceil(p.energy)+'% · '+(p.cooldown>0?'冲刺冷却 '+p.cooldown.toFixed(1)+' 秒':'冲刺就绪');$('[data-stage=dash]').disabled=p.cooldown>0||s.freeze>0||r.phase!=='playing'}
  if(s.id==='beads'){
    const pattern=beadPattern(s),palette=s.customPalette||beadColors
    const swatchesKey=s.customTarget?palette.join('|')+':'+Array.from(new Set(pattern.cells)).sort().join(','):'default'
    if(r.swatchesKey!==swatchesKey){
      r.swatchesKey=swatchesKey
      if(r.color&&s.customTarget&&!pattern.cells.includes(r.color))r.color=pattern.cells.find(Boolean)||0
      if(!s.customTarget&&r.color>=beadColors.length)r.color=1
      $('.palette').innerHTML=beadSwatches(palette,pattern.cells,r.color,Boolean(s.customTarget))
    }
    headline=s.correct+' / '+s.totalTarget
    const color=r.color===0||!s.customPalette?colorNames[r.color]:'颜色 '+r.color
    message=(s.customTarget?'':('图样 '+(s.pattern+1)+' / '+patterns.length+' · '))+pattern.name+' · '+color
  }
  stage.dataset.phase=r.phase
  if(r.updateSpecial){
    r.updateSpecial(s,r.phase)
    playFeedback(r)
  }else{
    displayText(score,headline)
    displayText(note,message)
  }
  const overlay=$('#game-overlay')
  const myVote=Boolean(r.players[r.seat]?.vote), otherVote=Boolean(r.players[1-r.seat]?.vote)
  const key=[r.phase,s.result,myVote,otherVote].join('|')
  if(r.overlayKey===key)return
  r.overlayKey=key
  if(r.phase==='playing'){overlay.hidden=true;return}
  let title='',sub='',btn=''
  if(r.phase==='finished'){
    if(r.updateSpecial){
      overlay.hidden=false
      overlay.innerHTML=s.id==='carry'?carryResult(s,myVote,otherVote,r.practice):huntResult(s,r.seat,myVote,otherVote)
      return
    }
    title=s.result==='team'?'作品完成！':s.result===r.seat?'你赢了！':'搭档赢了！'
    sub=s.id==='beads'?'你们一起完成了「'+beadPattern(s).name+'」。':'最终比分　'+headline
    if(!r.practice&&otherVote&&!myVote)sub+=' 搭档想再来一局。'
    btn='<button class="btn primary" data-stage="replay" '+(myVote?'disabled':'')+'>'+icon('replay')+(myVote?'等待搭档确认':s.id==='beads'?'下一张图样':'再来一局')+'</button>'
    if(s.id==='beads')btn='<div class="bead-finish-actions"><button class="btn secondary" data-stage="studio">'+icon('gem')+'装裱作品</button>'+btn+'</div>'
  }else{
    title=r.phase==='reconnecting'?'正在重新连接':'搭档正在重连'
    sub='对局已暂停，连接恢复后会从这里继续。'
  }
  overlay.hidden=false;overlay.innerHTML='<div class="overlay-box">'+icon(r.phase==='finished'?'star':'link')+'<h2>'+title+'</h2><p>'+sub+'</p>'+btn+'</div>'
}
function move(e){
  if(!run||run.phase!=='playing')return
  if(run.practice){
    const s=run.state
    if(applyInput(s,run.seat,e)){
      if(s.result!==null)run.phase='finished'
      if(['shoot','dash','bead'].includes(e.type))beep(e.type==='bead'?590:330,.055)
      updateHUD()
    }
  }else room?.send(e)
}
function doPlayAction(act){
  if(!run||run.phase!=='playing')return
  const s=run.state
  if(act==='shoot'&&s.id==='pool')move({type:'shoot',angle:run.aim??s.aim,power:run.power})
  if(act==='dash'&&s.id==='tops')move({type:'dash'})
  if(act==='hunt-action'&&s.id==='hunt'&&!$('[data-stage=hunt-action]').disabled){
    run.pads.flushView()
    move({type:'hunt-action'})
  }
}
stage.addEventListener('click',async e=>{
  const b=e.target.closest('button');if(!b||!run)return
  if(b.dataset.color!==undefined){
    run.color=Number(b.dataset.color);stage.querySelectorAll('[data-color]').forEach(el=>{const on=el===b;el.classList.toggle('active',on);el.setAttribute('aria-pressed',on)});updateHUD();return
  }
  const act=b.dataset.stage
  if(act==='leave')askLeave()
  else if(act==='rules')rules(gameById[run.id])
  else if(act==='full'){
    if(document.fullscreenElement){await document.exitFullscreen().catch(()=>{});return}
    if(stage.classList.contains('expanded')){stage.classList.remove('expanded');return}
    try{
      await stage.requestFullscreen()
      if(matchMedia('(pointer: coarse)').matches) await screen.orientation?.lock?.('landscape').catch(()=>{})
    }catch{stage.classList.add('expanded')}
  }else if(act==='studio'&&run.id==='beads'&&run.phase==='finished'){
    openBeadStudio(beadArtwork(run.state))
  }else if(act==='replay'){
    if(run.practice)startPractice(run.id,run.round+1,run.state)
    else{b.disabled=true;try{await room.replay()}catch{b.disabled=false;toast('未能确认，请再试一次')}}
  }else doPlayAction(act)
})
function bindBoard(){
  const canvas=$('#board');let held=null,from=null,total=0
  function aim(x,y,l){
    if(!run||run.phase!=='playing')return
    const s=run.state
    if(run.id==='hockey'||run.id==='tops')move({type:'target',x,y})
    if(run.id==='pool'&&s.turn===run.seat&&!s.moving){
      run.aim=Math.atan2(y-s.balls[0].y,x-s.balls[0].x);move({type:'aim',angle:run.aim})
    }
    if(run.id==='beads'){
      const b=l.board,size=s.gridSize||12,cell=b.cell*12/size
      const col=Math.floor((x-b.x)/cell),row=Math.floor((y-b.y)/cell)
      if(col<0||col>=size||row<0||row>=size)return
      const index=row*size+col
      if(run.beadHover===index)return
      run.beadHover=index;move({type:'bead',index,color:run.color,referenceVersion:s.referenceVersion})
    }
  }
  const point=e=>{const p=pointerPosition(canvas,run.id,e);aim(p.x,p.y,p.layout)}
  canvas.onpointerdown=e=>{
    if(!run||held!==null||e.button!==0)return
    held=e.pointerId
    canvas.setPointerCapture(held)
    canvas.focus({preventScroll:true})
    run.beadHover=-1
    if(run.id==='hunt'){from={x:e.clientX,y:e.clientY};total=0}
    else point(e)
  }
  canvas.onpointermove=e=>{
    if(!run||held!==e.pointerId)return
    if(run.id==='hunt'){
      const dx=e.clientX-from.x,dy=e.clientY-from.y
      total+=Math.abs(dx)+Math.abs(dy)
      run.pads.cameraAim(dx*.006,-dy*.005)
      from={x:e.clientX,y:e.clientY}
    }else point(e)
  }
  canvas.onpointerup=canvas.onpointercancel=canvas.onlostpointercapture=e=>{
    if(held!==e.pointerId)return
    held=null
    if(run?.id==='tops')move({type:'keys',x:0,y:0})
    if(run?.id==='hunt'&&e.type==='pointerup'&&e.pointerType==='mouse'&&total<5)doPlayAction('hunt-action')
  }
}
const keys=new Set()
const directions={arrowleft:[-1,0],a:[-1,0],arrowright:[1,0],d:[1,0],arrowup:[0,-1],w:[0,-1],arrowdown:[0,1],s:[0,1]}
const held = key => Number(keys.has(key))
function sendKeys(){
  if(!run)return
  const {id,pads}=run
  if(id==='carry'){
    const x=Math.sign(held('arrowright')+held('d')-held('arrowleft')-held('a'))
    pads.setDrive('carry-drive',x*(keys.has('shift')?.43:1))
    return
  }
  if(id==='hunt'){
    pads.setDrive('hunt-walk',held('d')-held('a'),held('s')-held('w'))
    pads.setLook({x:held('arrowright')-held('arrowleft'),y:held('arrowdown')-held('arrowup')})
    return
  }
  let x=0,y=0
  for(const k of keys){x+=directions[k][0];y+=directions[k][1]}
  if(['hockey','tops'].includes(id))pads.setDrive('arena-move',Math.sign(x),Math.sign(y))
}
window.addEventListener('keydown',e=>{
  if(!run||run.phase!=='playing'||dialog.open||e.altKey||e.metaKey||e.ctrlKey||e.target?.matches('input,textarea'))return
  const k=e.key.toLowerCase(),id=run.id
  if(id==='carry'&&['w','arrowup','s','arrowdown'].includes(k)){
    e.preventDefault()
    if(!e.repeat)run.pads.setLift(k==='w'||k==='arrowup'?1:0)
    return
  }
  if((Object.hasOwn(directions,k)&&['tops','hockey','hunt','carry'].includes(id))||(id==='carry'&&k==='shift')){
    e.preventDefault();if(!keys.has(k)){keys.add(k);sendKeys()}return
  }
  if(id==='pool'&&['arrowleft','arrowright'].includes(k)&&run.state.turn===run.seat&&!run.state.moving){
    e.preventDefault();let a=(run.aim??run.state.aim)+(k==='arrowleft'?-.035:.035);run.aim=Math.atan2(Math.sin(a),Math.cos(a));move({type:'aim',angle:run.aim});return
  }
  const action=(k===' '||k==='e')&&id==='hunt'?'hunt-action':k===' '&&id==='tops'?'dash':k==='enter'&&id==='pool'&&e.target?.tagName!=='BUTTON'?'shoot':null
  if(action){e.preventDefault();if(!e.repeat)doPlayAction(action)}
})
window.addEventListener('keyup',e=>{const k=e.key.toLowerCase();if(keys.delete(k))sendKeys()})
function release(){keys.clear();run?.pads?.stop()}
window.addEventListener('blur',release)
document.addEventListener('visibilitychange',()=>{if(document.hidden)release();if(run)run.stamp=performance.now()})
let lastHud=0
function frame(now){
  if(run&&!document.hidden){
    const r=run
    r.pads.update(now)
    if(r.practice&&r.phase==='playing'){
      r.acc+=Math.min(.12,Math.max(0,(now-r.stamp)/1000));r.stamp=now
      while(r.acc>=1/60){practicePartner(r.state,r.bot);tick(r.state,1/60);r.acc-=1/60}
      if(r.state.result!==null){r.phase='finished';if(r.id!=='carry')beep(790,.12)}
      if(now-lastHud>75||r.phase==='finished'){updateHUD();lastHud=now}
    }
    const canvas=$('#board'), visible=visualState(r,now)
    const stride=visible.id==='carry'?visible.stride:visible.id==='hunt'?visible.camera?.gait/55:undefined
    if(Number.isFinite(stride)){
      const step=Math.floor(stride)
      if(r.soundStep!==undefined&&r.soundStep!==step&&r.phase==='playing')beep(110+(step%3)*13,.044,0,.014)
      r.soundStep=step
    }
    if(canvas)draw(canvas,visible,r.seat,r)
  }
  requestAnimationFrame(frame)
}
requestAnimationFrame(frame)
const params=new URL(location.href).searchParams
const invite=params.get('room')?.trim().toUpperCase()
const previous=saved('sessionStorage','duo.seat',null)
if(!invite&&params.get('studio')==='beads')openBeadStudio()
else if(previous?.token&&Object.hasOwn(gameById,previous.game)&&(!invite||invite===previous.code))startRoom(previous)
else if(invite)getConfig().finally(()=>joinForm(invite.slice(0,6)))
