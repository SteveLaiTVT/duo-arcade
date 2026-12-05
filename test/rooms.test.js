import test from 'node:test'
import assert from 'node:assert/strict'
import { on, once } from 'node:events'
import { mkdtemp, readFile, rm, writeFile } from 'node:fs/promises'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { WebSocket } from 'ws'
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
  return {base,post,open,close:arcade.close}
}

async function openSocket(t, base, player) {
  const ws = new WebSocket(base.replace(/^http/, 'ws') + '/api/rooms/' + player.code + '/socket',
    { headers: { Authorization: 'Bearer ' + player.token } })
  const frames = on(ws, 'message', { signal: AbortSignal.timeout(7000) })
  t.after(() => ws.terminate())
  await once(ws, 'open')
  return {
    send: frame => ws.send(JSON.stringify(frame)),
    stop: () => ws.terminate(),
    async until(check) {
      while (true) {
        const { value } = await frames.next()
        const frame = JSON.parse(value[0].toString())
        if (check(frame)) return frame
      }
    }
  }
}

test('WebSocket 鉴权、保存当前拼豆进度、断开重连和跨服务重启恢复', async t => {
  const snapshotDir = await mkdtemp(join(tmpdir(), 'duo-snapshot-test-'))
  t.after(() => rm(snapshotDir, { recursive: true, force: true }))
  const firstServer = makeArcade({ password: 'pair-test', snapshotDir })
  firstServer.server.listen(0, '127.0.0.1')
  await once(firstServer.server, 'listening')
  t.after(() => firstServer.close())
  const base = 'http://127.0.0.1:' + firstServer.server.address().port
  const post = async (host, path, data, token) => {
    const headers = { 'Content-Type': 'application/json', ...(token ? { Authorization: 'Bearer ' + token } : {}) }
    const response = await fetch(host + path, { method: 'POST', headers, body: JSON.stringify(data) })
    assert.ok(response.ok, 'HTTP ' + response.status)
    return response.json()
  }
  const room = await post(base, '/api/rooms', { game: 'beads', beadWorkshop: true, password: 'pair-test' })
  assert.equal(room.webSocket, true)
  const path = '/api/rooms/' + room.code
  const unauthorized = new WebSocket(base.replace(/^http/, 'ws') + path + '/socket')
  const [error] = await once(unauthorized, 'error')
  assert.match(error.message, /403/)
  const guest = await post(base, path + '/join', { password: 'pair-test' })
  let a = await openSocket(t, base, room)
  const b = await openSocket(t, base, guest)
  const playing = await a.until(frame => frame.phase === 'playing')
  const target = playing.state.customTarget
  const one = target.findIndex(Boolean)
  const two = target.findIndex((color, index) => index > one && color)
  const referenceVersion = playing.state.referenceVersion
  const input = (index, seq) => ({
    type: 'input', round: playing.round,
    events: [{ type: 'bead', index, color: target[index], seq, referenceVersion }]
  })
  a.send(input(one, 1))
  await b.until(frame => frame.state?.cells[one] === target[one])
  a.send({ type: 'save', requestId: 41, round: playing.round, referenceVersion })
  a.send(input(two, 2))
  const saved = await a.until(frame => frame.type === 'saved')
  assert.equal(saved.requestId, 41)
  assert.equal(saved.artwork.cells[one], target[one])
  assert.equal(saved.artwork.cells[two], 0)
  await b.until(frame => frame.state?.cells[two] === target[two] && frame.savedAt === saved.savedAt)
  a.stop()
  await b.until(frame => frame.phase === 'paused')
  a = await openSocket(t, base, room)
  const resumed = await a.until(frame => frame.phase === 'playing')
  assert.equal(resumed.players[0].ack, 2)
  const duplicate = input(two, 2)
  duplicate.events[0].color = 0
  a.send(duplicate)
  a.send(input(two, 3))
  await a.until(frame => frame.type === 'ack' && frame.ack === 3)
  const current = await a.until(frame => frame.phase === 'playing' && frame.players[0].ack === 3)
  assert.equal(current.state.placed[0], 2)
  assert.equal(current.state.cells[two], target[two])
  await post(base, path + '/leave', {}, room.token)
  await b.until(frame => frame.type === 'closed')
  await firstServer.close()

  const restart = await host(t, { password: 'pair-test', snapshotDir })
  const expired = new WebSocket(restart.base.replace(/^http/, 'ws') + path + '/socket',
    { headers: { Authorization: 'Bearer ' + room.token } })
  const [expiredError] = await once(expired, 'error')
  assert.match(expiredError.message, /410/)
  const firstRestored = await post(restart.base, path + '/join', { password: 'pair-test' })
  const secondRestored = await post(restart.base, path + '/join', { password: 'pair-test' })
  const restoredA = await openSocket(t, restart.base, firstRestored)
  await openSocket(t, restart.base, secondRestored)
  const restored = await restoredA.until(frame => frame.phase === 'playing')
  assert.equal(restored.savedAt, saved.savedAt)
  assert.equal(restored.state.cells[one], target[one])
  assert.equal(restored.state.cells[two], target[two])
  assert.equal(restored.players[0].ack, 0)
})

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
  const rejoined = await post(path+'join',{})
  assert.equal(rejoined.status, 201)
  assert.equal(rejoined.value.code, first.code)
})

test('拼豆房间自动保存每张图的独立进度、签名与烫豆效果', async t => {
  const snapshotDir = await mkdtemp(join(tmpdir(), 'duo-room-sessions-'))
  t.after(() => rm(snapshotDir, { recursive: true, force: true }))
  const server = await host(t, { snapshotDir })
  const first = (await server.post('/api/rooms', { game: 'beads', beadWorkshop: true })).value
  assert.equal(first.beadSessions, true)
  const path = '/api/rooms/' + first.code + '/'
  const second = (await server.post(path + 'join', {})).value
  const a = await openSocket(t, server.base, first)
  const b = await openSocket(t, server.base, second)
  const initial = await a.until(frame => frame.phase === 'playing')
  const original = (await server.post(path + 'sessions', {}, first.token)).value.current
  const index = initial.state.customTarget.findIndex(Boolean)
  const originalColor = initial.state.customTarget[index]
  const version = initial.state.referenceVersion
  const input = (seq, index, color, referenceVersion) => ({
    type: 'input', round: 1, events: [{ type: 'bead', index, color, referenceVersion, seq }]
  })
  a.send(input(1, index, originalColor, version))
  await a.until(frame => frame.type === 'ack' && frame.ack === 1)
  const target = Array(96 * 96).fill(0)
  target[12] = 1
  target[13] = 2
  a.send({ type: 'session', requestId: 1, round: 1, referenceVersion: version,
    reference: { title: '草帽搭档', size: 96, palette: ['#000000', '#ffa155', '#fff2cf'], target } })
  const changed = await b.until(frame => frame.state?.referenceVersion === version + 1)
  assert.equal(changed.state.cells.every(value => value === 0), true)
  const secondWork = (await a.until(frame => frame.type === 'beadReply' && frame.requestId === 1)).id
  b.send(input(1, 12, 1, version + 1))
  a.send(input(2, 13, 2, version + 1))
  await b.until(frame => frame.phase === 'finished')
  a.send({ type: 'finish', requestId: 2, round: 1, referenceVersion: version + 1, value: 'glitter' })
  await a.until(frame => frame.type === 'beadReply' && frame.requestId === 2)
  await server.post(path + 'sign', { round: 1, referenceVersion: version + 1, value: '小橘' }, first.token)
  await server.post(path + 'sign', { round: 1, referenceVersion: version + 1, value: '奶油' }, second.token)
  const works = (await server.post(path + 'sessions', {}, second.token)).value
  assert.equal(works.current.id, secondWork)
  assert.equal(works.current.correct, 2)
  assert.equal(works.current.title, '草帽搭档')
  assert.equal(works.works[0].id, original.id)
  assert.equal(works.works[0].correct, 1)
  assert.equal(works.works[0].preview.length, 256)
  await server.post(path + 'replay', { round: 1, referenceVersion: version + 1 }, first.token)

  const switched = await server.post(path + 'session', { round: 1, referenceVersion: version + 1, id: original.id }, second.token)
  assert.equal(switched.status, 200)
  b.send(input(2, index, 0, version))
  await b.until(frame => frame.type === 'ack' && frame.ack === 2)
  const resumed = await a.until(frame => frame.state?.referenceVersion === version + 2 && frame.players[1].ack === 2)
  assert.equal(resumed.state.cells[index], originalColor)
  assert.equal(resumed.state.result, null)
  assert.equal(resumed.state.finish, 'raw')
  assert.ok(resumed.players.every(player => !player.vote))

  await server.post(path + 'leave', {}, second.token)
  await server.close()
  const restart = await host(t, { snapshotDir })
  const restored = (await restart.post(path + 'join', {})).value
  const socket = await openSocket(t, restart.base, restored)
  const frame = await socket.until(event => event.type === 'state')
  assert.equal(frame.state.cells[index], originalColor)
  assert.equal(frame.state.referenceVersion, version + 2)
  socket.send({ type: 'session', requestId: 3, round: 1, referenceVersion: version + 2, id: secondWork })
  const finished = await socket.until(event => event.state?.referenceVersion === version + 3)
  assert.equal(finished.state.result, 'team')
  assert.equal(finished.state.finish, 'glitter')
  assert.deepEqual(finished.state.signatures, ['小橘', '奶油'])
  assert.equal((await restart.post(path + 'sign', { round: 1, referenceVersion: version + 1, value: '过期签名' }, restored.token)).status, 409)
})

test('气垫球通过 WebSocket 同步球拍并在重连后继续对局', async t => {
  const { base, post } = await host(t)
  const first = (await post('/api/rooms', { game: 'hockey' })).value
  const second = (await post('/api/rooms/' + first.code + '/join', {})).value
  assert.ok(first.webSocket && second.webSocket)
  let a = await openSocket(t, base, first)
  const b = await openSocket(t, base, second)
  const start = await b.until(frame => frame.phase === 'playing')
  const move = (socket, seq, x, y) => socket.send({ type: 'input', round: start.round,
    events: [{ type: 'target', x, y, seq }] })
  move(a, 1, 255, 130)
  await b.until(frame => frame.state?.pads[0].x > start.state.pads[0].x + 10)
  a.stop()
  const paused = await b.until(frame => frame.phase === 'paused')
  assert.equal(paused.state.pads[0].keys, true)
  a = await openSocket(t, base, first)
  const resumed = await a.until(frame => frame.phase === 'playing')
  move(b, 1, 840, 340)
  await a.until(frame => frame.state?.pads[1].y > resumed.state.pads[1].y + 8)
  move(a, 2, 170, 360)
  await b.until(frame => frame.state?.pads[0].y > resumed.state.pads[0].y + 8)
})

test('只在内置豆板补齐漏豆，换回内置作品后仍能共同保存成品', async t => {
  const { base, post } = await host(t)
  const first = (await post('/api/rooms', { game: 'beads', beadWorkshop: true })).value
  const path = '/api/rooms/' + first.code + '/'
  const second = (await post(path + 'join', {})).value
  const a = await openSocket(t, base, first)
  const b = await openSocket(t, base, second)
  const initial = await a.until(frame => frame.phase === 'playing')
  const { customTarget: target, customPalette: palette, referenceVersion: version } = initial.state
  assert.equal(initial.state.starterReference, true)
  const index = target.findIndex(Boolean)
  await post(path + 'input', { round: 1, events: [{ type: 'bead', index, color: target[index], seq: 1, referenceVersion: version }] }, second.token)
  await a.until(frame => frame.state?.correct === 1)
  await post(path + 'session', { round: 1, referenceVersion: version,
    reference: { size: 96, palette, target, starterReference: true } }, first.token)
  const upload = await b.until(frame => frame.state?.referenceVersion === version + 1)
  assert.equal(upload.state.starterReference, false)
  const denied = await post(path + 'starter-fill', { round: 1, referenceVersion: version + 1 }, second.token)
  assert.equal(denied.status, 409)
  const { works } = (await post(path + 'sessions', {}, first.token)).value
  await post(path + 'session', { round: 1, referenceVersion: version + 1, id: works[0].id }, first.token)
  const restored = await a.until(frame => frame.state?.referenceVersion === version + 2)
  assert.equal(restored.state.starterReference, true)
  assert.equal(restored.state.correct, 1)

  a.send({ type: 'starter-fill', requestId: 1, round: 1, referenceVersion: version + 1 })
  await a.until(frame => frame.type === 'error' && frame.requestId === 1)
  a.send({ type: 'starter-fill', requestId: 2, round: 1, referenceVersion: version + 2 })
  const finished = await b.until(frame => frame.phase === 'finished')
  assert.deepEqual(finished.state.cells, target)
  assert.deepEqual(finished.state.placed, [finished.state.totalTarget - 1, 1])
  assert.equal(finished.state.correct, finished.state.totalTarget)
  a.send({ type: 'save', requestId: 3, round: 1, referenceVersion: version + 2 })
  const saved = await a.until(frame => frame.type === 'saved' && frame.requestId === 3)
  assert.deepEqual(saved.artwork.cells, target)
})

test('旧存档重新按豆板实际内容计算进度与完成状态', async t => {
  const snapshotDir = await mkdtemp(join(tmpdir(), 'duo-legacy-progress-'))
  t.after(() => rm(snapshotDir, { recursive: true, force: true }))
  const { size, palette, rows } = JSON.parse(await readFile(new URL('../public/bead-starter.json', import.meta.url), 'utf8'))
  const target = Array.from(rows.join(''), color => parseInt(color, 16))
  const cells = target.slice()
  const missing = target.findIndex(Boolean)
  cells[missing] = 0
  await writeFile(join(snapshotDir, 'ABC234.json'), JSON.stringify({ round: 1, savedAt: 1, state: {
    id: 'beads', t: 0, workshop: true, gridSize: size, customPalette: palette, customTarget: target,
    referenceVersion: 1, cells, correct: 999, totalTarget: 999, result: 'team', placed: [0, 0], marks: [-1, -1]
  } }))
  const { post, open } = await host(t, { snapshotDir })
  const path = '/api/rooms/ABC234/'
  const a = (await post(path + 'join', {})).value
  await open(a)
  const b = (await post(path + 'join', {})).value
  const second = await open(b)
  const playing = await second.until(frame => frame.phase === 'playing')
  assert.equal(playing.state.correct, target.filter(Boolean).length - 1)
  assert.equal(playing.state.starterReference, true)
  await post(path + 'input', { round: 1, events: [{ type: 'bead', index: missing, color: target[missing], seq: 1, referenceVersion: 1 }] }, b.token)
  const finished = await second.until(frame => frame.phase === 'finished')
  assert.equal(finished.state.correct, finished.state.totalTarget)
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
