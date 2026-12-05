import test from 'node:test'
import assert from 'node:assert/strict'
import { once } from 'node:events'
import { makeArcade } from '../server/index.js'
import { patterns } from '../public/games.js'

async function host(t,opts={}){
  const arcade=makeArcade(opts)
  arcade.server.listen(0,'127.0.0.1')
  await once(arcade.server,'listening')
  const base='http://127.0.0.1:'+arcade.server.address().port
  t.after(()=>arcade.close())
  const post=async(path,data,token)=>{
    const res=await fetch(base+path,{method:'POST',headers:{'Content-Type':'application/json',...(token?{Authorization:'Bearer '+token}:{})},body:JSON.stringify(data)})
    return {status:res.status,value:await res.json()}
  }
  async function open(p){
    const controller=new AbortController(), timeout=setTimeout(()=>controller.abort(),7000)
    const res=await fetch(base+'/api/rooms/'+p.code+'/stream',{headers:{Authorization:'Bearer '+p.token},signal:controller.signal})
    const reader=res.body.getReader(),decoder=new TextDecoder();let buf=''
    const stop=()=>{clearTimeout(timeout);controller.abort()}
    t.after(stop)
    async function until(check){
      while(true){
        const index=buf.indexOf('\n')
        if(index>=0){const obj=JSON.parse(buf.slice(0,index));buf=buf.slice(index+1);if(check(obj))return obj;continue}
        const {done,value}=await reader.read();if(done)throw Error('连接提前结束')
        buf+=decoder.decode(value,{stream:true})
      }
    }
    return {until,stop}
  }
  return {base,post,open}
}

test('双人独立凭证、排他座位、共同完成、双人重开、断线暂停和恢复',async t=>{
  const {post,open}=await host(t)
  const first=(await post('/api/rooms',{game:'beads'})).value, path='/api/rooms/'+first.code+'/'
  const a=await open(first)
  assert.equal((await a.until(()=>true)).phase,'waiting')
  const second=(await post(path+'join',{})).value
  assert.equal(second.seat,1);assert.notEqual(first.token,second.token)
  let b=await open(second)
  const playing=await a.until(f=>f.phase==='playing')
  assert.equal(JSON.stringify(playing).includes(first.token),false)
  assert.equal((await post(path+'join',{})).status,409)
  assert.equal((await post(path+'input',{round:1,events:[]},'invalid')).status,403)
  const target=patterns[0].cells, packets=[[],[]],seq=[0,0]
  target.forEach((color,index)=>{if(color){const i=index%2;packets[i].push({seq:++seq[i],type:'bead',index,color})}})
  for(let i=0;i<2;i++){for(let j=0;j<packets[i].length;j+=16)assert.equal((await post(path+'input',{round:1,events:packets[i].slice(j,j+16)},[first,second][i].token)).status,200)}
  assert.equal((await a.until(f=>f.phase==='finished')).state.result,'team')
  assert.equal((await b.until(f=>f.phase==='finished')).state.correct,target.filter(Boolean).length)
  await post(path+'replay',{round:1},first.token)
  assert.equal((await a.until(f=>f.players[0].vote)).round,1)
  await post(path+'replay',{round:1},second.token)
  assert.equal((await a.until(f=>f.round===2)).state.pattern,1)
  b.stop()
  assert.equal((await a.until(f=>f.phase==='paused')).round,2)
  assert.equal((await post(path+'join',{})).status,409)
  b=await open(second)
  assert.equal((await b.until(f=>f.phase==='playing')).round,2)
  await post(path+'leave',{},second.token)
  assert.equal((await a.until(f=>f.type==='closed')).type,'closed')
  assert.equal((await post(path+'join',{})).status,404)
})

test('96 格拼豆工坊在两端同步参考图、放豆和各自的签名', async t => {
  const { post, open } = await host(t)
  const first = (await post('/api/rooms', { game: 'beads', beadWorkshop: true })).value
  assert.equal(first.beadWorkshop, true)
  const path = '/api/rooms/' + first.code + '/'
  const a = await open(first)
  const waiting = await a.until(frame => frame.phase === 'waiting')
  assert.equal(waiting.state.gridSize, 96)
  assert.equal(waiting.state.cells.length, 96 * 96)
  assert.ok(waiting.state.totalTarget > 100)
  const second = (await post(path + 'join', {})).value
  const b = await open(second)
  await Promise.all([a.until(frame => frame.phase === 'playing'), b.until(frame => frame.phase === 'playing')])
  assert.equal((await post(path + 'sign', { round: 1, value: '早了' }, first.token)).status, 409)

  const target = Array(96 * 96).fill(1)
  target[0] = 0
  target[1] = 2
  const reference = { type: 'customPattern', size: 96, palette: ['#283047', '#f99442', '#ffebbe'], target }
  const send = (player, ...events) => post(path + 'input', { round: 1, events }, player.token)
  const version = waiting.state.referenceVersion
  await send(first, { ...reference, referenceVersion: version, seq: 1 })
  const changed = frame => frame.state.referenceVersion === version + 1
  const updates = await Promise.all([a.until(changed), b.until(changed)])
  assert.deepEqual(updates[1].state.customTarget, target)

  await send(second, { type: 'bead', index: 1, color: 1, referenceVersion: version, seq: 1 },
    { type: 'bead', index: 1, color: 2, referenceVersion: version + 1, seq: 2 })
  const both = await b.until(frame => frame.state.placed[1] === 1)
  assert.equal(both.state.cells[1], 2)
  const indices = Array.from({ length: target.length - 2 }, (_, i) => i + 2)
  assert.equal((await send(first, { type: 'beadFill', indices, color: 1, referenceVersion: version + 1, seq: 2 })).status, 200)
  await Promise.all([a.until(frame => frame.phase === 'finished'), b.until(frame => frame.phase === 'finished')])
  assert.equal((await post(path + 'sign', { round: 1, value: '小橘' }, first.token)).status, 200)
  assert.equal((await post(path + 'sign', { round: 1, value: '奶油' }, second.token)).status, 200)
  const signed = frame => frame.state.signatures[0] === '小橘' && frame.state.signatures[1] === '奶油'
  await Promise.all([a.until(signed), b.until(signed)])

  await post(path + 'replay', { round: 1 }, first.token)
  await post(path + 'replay', { round: 1 }, second.token)
  const replay = await a.until(frame => frame.round === 2)
  assert.deepEqual(replay.state.customTarget, target)
  assert.deepEqual(replay.state.signatures, ['', ''])
  assert.equal((await post(path + 'sign', { round: 1, value: '旧签名' }, first.token)).status, 409)
})

test('服务口令保护双方，断开的房间过期，静态资源可从首页访问',async t=>{
  const {base,post,open}=await host(t,{password:'pair-test',reconnectMs:100})
  assert.deepEqual(await (await fetch(base+'/api/config')).json(),{locked:true})
  assert.equal((await post('/api/rooms',{game:'pool'})).status,403)
  const p=(await post('/api/rooms',{game:'pool',password:'pair-test'})).value
  const a=await open(p)
  assert.equal((await post('/api/rooms/'+p.code+'/join',{password:'other'})).status,403)
  a.stop()
  await new Promise(r=>setTimeout(r,165))
  assert.equal((await post('/api/rooms/'+p.code+'/join',{password:'pair-test'})).status,404)
  for(const path of ['/','/app.js','/style.css','/art/hockey.webp','/art/carry.webp'])assert.equal((await fetch(base+path)).status,200)
})

test('客户端不支持的游戏不会占用第二座位，网页端仍可加入', async t => {
  const { post, open } = await host(t)
  const first = (await post('/api/rooms', { game: 'hunt' })).value
  const path = '/api/rooms/' + first.code + '/'
  const stream = await open(first)
  await stream.until(f => f.phase === 'waiting')
  const unsupported = await post(path + 'join', { supportedGames: ['beads', 'pool', 'hockey', 'carry'] })
  assert.equal(unsupported.status, 409)
  assert.match(unsupported.value.error, /网页端/)
  assert.equal((await post(path + 'join', { supportedGames: 'hunt' })).status, 400)
  const compatible = await post(path + 'join', {})
  assert.equal(compatible.status, 201)
  assert.equal(compatible.value.seat, 1)
})

test('两端能看到气垫球、台球、陀螺和抬棺的对方操作',async t=>{
  const {post,open}=await host(t)
  for(const game of ['hockey','pool','tops','carry']){
    const p=(await post('/api/rooms',{game})).value,path='/api/rooms/'+p.code+'/'
    const a=await open(p),q=(await post(path+'join',{})).value,b=await open(q)
    await Promise.all([a.until(f=>f.phase==='playing'),b.until(f=>f.phase==='playing')])
    const send=(player,events)=>post(path+'input',{round:1,events:events.map((e,i)=>({...e,seq:i+1}))},player.token)
    if(game==='hockey'){
      await Promise.all([send(p,[{type:'target',x:280,y:270}]),send(q,[{type:'target',x:530,y:160}])])
      const test=f=>f.state.pads[0].x===280&&f.state.pads[1].y===160
      await Promise.all([a.until(test),b.until(test)])
    }
    if(game==='pool'){
      await send(q,[{type:'shoot',angle:0,power:1}])
      await send(p,[{type:'aim',angle:1.1},{type:'shoot',angle:1.1,power:.1}])
      const test=f=>f.state.moving&&f.state.shots===1&&f.state.aim===1.1
      await Promise.all([a.until(test),b.until(test)])
    }
    if(game==='tops'){
      await Promise.all([send(p,[{type:'keys',x:0,y:-1}]),send(q,[{type:'keys',x:0,y:1}])])
      const test=f=>f.state.tops[0].y<215&&f.state.tops[1].y>225
      await Promise.all([a.until(test),b.until(test)])
    }
    if(game==='carry'){
      await Promise.all([send(p,[{type:'drive',value:1}]),send(q,[{type:'drive',value:.65}])])
      const test=f=>f.state.distance>.5&&f.state.speed>1.5
      await Promise.all([a.until(test),b.until(test)])
    }
    await post(path+'leave',{},p.token);a.stop();b.stop()
  }
})

test('抬棺断线时收回推杆输入，重连后两人重新配合', async t => {
  const { post, open } = await host(t)
  const p = (await post('/api/rooms', { game: 'carry' })).value
  const path = '/api/rooms/' + p.code + '/'
  const a = await open(p), q = (await post(path + 'join', {})).value
  let b = await open(q)
  await a.until(frame => frame.phase === 'playing')
  const drive = (player, seq) => post(path + 'input', { round: 1, events: [{ seq, type: 'drive', value: 1 }] }, player.token)
  await drive(p, 1)
  await b.until(frame => frame.state.throttle[0] === 1)
  b.stop()
  const paused = await a.until(frame => frame.phase === 'paused')
  assert.deepEqual(paused.state.throttle, [0, 0])
  b = await open(q)
  await b.until(frame => frame.phase === 'playing')
  await drive(q, 1)
  const waiting = await a.until(frame => frame.state.throttle[1] === 1)
  assert.equal(waiting.state.speed, 0)
  await drive(p, 2)
  const moving = await Promise.all([a, b].map(player => player.until(frame => frame.state.distance > .3 && frame.state.speed > 1)))
  assert.ok(moving.every(frame => frame.state.throttle.every(value => value === 1)))
})

test('捉迷藏房间按两个座位发送状态，搜寻者看不到布置中的道具', async t => {
  const { post, open } = await host(t)
  const first = (await post('/api/rooms', { game: 'hunt' })).value
  const path = '/api/rooms/' + first.code + '/'
  const a = await open(first)
  const second = (await post(path + 'join', {})).value
  const b = await open(second)
  const [hider, seeker] = await Promise.all([a, b].map(player => player.until(frame => frame.phase === 'playing')))
  assert.equal(hider.state.copy, 'crate')
  assert.ok(hider.state.items.length > 20)
  assert.equal(seeker.state.camera, null)
  assert.deepEqual(seeker.state.items, [])
  await post(path + 'input', { round: 1, events: [{ seq: 1, type: 'hunt-action' }] }, first.token)
  await a.until(frame => frame.state.camera?.guise === 'crate')
  const covered = await b.until(frame => frame.state.t > seeker.state.t + .18)
  assert.equal(covered.state.event, seeker.state.event)
  assert.equal(covered.state.message, '')
})
