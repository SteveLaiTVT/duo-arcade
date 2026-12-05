import http from 'node:http'
import { createHash, randomBytes, randomInt, randomUUID, timingSafeEqual } from 'node:crypto'
import { createReadStream, readFileSync } from 'node:fs'
import { stat } from 'node:fs/promises'
import { extname, resolve, sep } from 'node:path'
import { fileURLToPath, pathToFileURL } from 'node:url'
import { WebSocket, WebSocketServer } from 'ws'
import { createGame, applyInput, setBeadReference, tick } from '../public/engine.js'
import { beadColors, gameById, patterns } from '../public/games.js'
import { stopCarry } from '../public/carry.js'
import { huntView, stopHunt } from '../public/hunt.js'
import { configureBeadImage, readBeadImageRequest } from './bead-image.js'
import { beadCheckpoints } from './bead-checkpoints.js'

const publicRoot = fileURLToPath(new URL('../public/', import.meta.url))
const alphabet = 'ABCDEFGHJKLMNPQRSTUVWXYZ23456789'
const mime = { '.html': 'text/html; charset=utf-8', '.css': 'text/css; charset=utf-8', '.js': 'text/javascript; charset=utf-8', '.webp': 'image/webp', '.png': 'image/png', '.ico': 'image/x-icon', '.woff2': 'font/woff2' }
const seat = () => ({ token: randomBytes(24).toString('base64url'), stream: null, offlineAt: Date.now(), ack: 0, vote: false })
const connected = room => room.players.every(player => player?.stream)
const hash = value => createHash('sha256').update(value).digest()
const problem = (code, message) => Object.assign(new Error(message), { code })
const { size, palette, rows } = JSON.parse(readFileSync(new URL('../public/bead-starter.json', import.meta.url)))
const starterReference = { size, palette, target: Array.from(rows.join(''), cell => parseInt(cell, 16)) }
const beadFinishes = new Set(['raw', 'flat', 'glitter', 'terry'])

function storedBeadState({ state, round }) {
  const target = state.customTarget || patterns[state.pattern].cells
  let totalTarget = 0, correct = 0
  for (let i = 0; i < target.length; i++) {
    if (!target[i]) continue
    totalTarget++
    if (state.cells[i] === target[i]) correct++
  }
  const repaired = { ...state, totalTarget, correct, result: totalTarget && correct === totalTarget ? 'team' : null }
  if (!state.workshop || typeof state.starterReference === 'boolean') return repaired
  // For older saves only the original board in the first round has version 1.
  const matches = (cells, starter) => cells?.length === starter.length && starter.every((value, i) => value === cells[i])
  const starter = round === 1 && state.referenceVersion === 1 && state.gridSize === size
    && matches(state.customPalette, palette) && matches(state.customTarget, starterReference.target)
  return { ...repaired, starterReference: starter }
}

function newBeadSession(title) {
  return { id: randomUUID(), title: typeof title === 'string' ? title.trim().slice(0, 48) || '拼豆作品' : '拼豆作品', createdAt: Date.now() }
}

function describeBeadSession({ state, session, updatedAt }) {
  const target = state.customTarget || patterns[state.pattern].cells
  const size = state.gridSize
  const preview = Array.from({ length: 256 }, (_, i) => {
    const y = Math.floor((Math.floor(i / 16) + .5) * size / 16)
    const x = Math.floor((i % 16 + .5) * size / 16)
    return target[y * size + x].toString(24)
  }).join('')
  return { ...session, updatedAt, correct: state.correct, total: state.totalTarget,
    colors: state.customPalette || beadColors, preview }
}

function json(res, status, data) {
  res.writeHead(status, { 'Content-Type': 'application/json; charset=utf-8', 'Cache-Control': 'no-store' })
  res.end(JSON.stringify(data))
}

async function readBody(req, limit = 32768) {
  if (!req.headers['content-type']?.startsWith('application/json')) throw problem(415, '请使用游戏页面发起请求')
  const chunks = []
  let size = 0
  for await (const chunk of req) {
    size += chunk.length
    if (size > limit) throw problem(413, '操作太多，请稍后重试')
    chunks.push(chunk)
  }
  try {
    const data = JSON.parse(Buffer.concat(chunks).toString())
    if (!data || typeof data !== 'object' || Array.isArray(data)) throw Error()
    return data
  } catch { throw problem(400, '请求内容无效') }
}

function snapshot(room, seat) {
  return {
    type: 'state', code: room.code, game: room.game, phase: room.phase, round: room.round,
    players: room.players.map(p => ({ joined: Boolean(p), online: Boolean(p?.stream), vote: Boolean(p?.vote), ack: p?.ack || 0 })),
    state: room.game === 'hunt' ? huntView(room.state, seat) : room.state,
    ...(room.savedAt ? { savedAt: room.savedAt } : {})
  }
}

function broadcast(room) {
  for (const [i, player] of room.players.entries()) {
    const channel = player?.stream
    if (!channel) continue
    const buffered = channel.buffered()
    if (buffered > 512 * 1024) channel.drop()
    else if (buffered < 64 * 1024) channel.send(snapshot(room, i))
  }
  room.dirty = false
  room.lastSent = Date.now()
}

function adjustPhase(room) {
  if (connected(room)) room.started = true
  if (!room.started) room.phase = 'waiting'
  else if (room.state.result !== null) room.phase = 'finished'
  else room.phase = connected(room) ? 'playing' : 'paused'
  room.dirty = true
}

async function serveFile(pathname, req, res) {
  let path
  try { path = decodeURIComponent(pathname) } catch { throw problem(400, '路径无效') }
  const file = resolve(publicRoot, '.' + (path === '/' ? '/index.html' : path))
  if (!file.startsWith(resolve(publicRoot) + sep) || path.split('/').some(p => p.startsWith('.')) || path.includes('\0')) throw problem(404, '文件不存在')
  const info = await stat(file).catch(() => null)
  if (!info?.isFile()) throw problem(404, '文件不存在')
  const headers = { 'Content-Type': mime[extname(file)] || 'application/octet-stream', 'Content-Length': info.size, 'Cache-Control': pathname.startsWith('/art/') ? 'public, max-age=86400' : 'no-cache' }
  res.writeHead(200, headers)
  if (req.method === 'HEAD') res.end()
  else createReadStream(file).on('error', () => res.destroy()).pipe(res)
}

export function makeArcade({ password = '', reconnectMs = 90000, generateBeadImage, beadImageProvider, snapshotDir } = {}) {
  const rooms = new Map()
  const attempts = new Map()
  const checkpoints = beadCheckpoints(snapshotDir)
  const sockets = new WebSocketServer({ noServer: true, maxPayload: 64 * 1024 })
  const passwordHash = password ? hash(password) : null
  let stopping = false
  let imageWindowEnd = 0, imagesRequested = 0, imagesPending = 0
  let lastFrame = performance.now(), remainder = 0
  function closeRoom(room, message) {
    rooms.delete(room.code)
    for (const player of room.players) {
      player?.stream?.finish(message)
    }
  }
  function entrance(req, data) {
    const addr = req.socket.remoteAddress || 'local'
    const now = Date.now()
    let record = attempts.get(addr)
    if (!record || record.until < now) {
      record = { count: 0, until: now + 60000 }
      attempts.set(addr, record)
    }
    if (++record.count > 70) throw problem(429, '尝试太频繁，请稍等一分钟')
    if (passwordHash && (typeof data.password !== 'string' || !timingSafeEqual(hash(data.password), passwordHash))) throw problem(403, '双人口令不正确')
  }
  function ticket(room, i) {
    return { code: room.code, game: room.game, seat: i, token: room.players[i].token, webSocket: true,
      ...(room.state.workshop ? { beadWorkshop: true, beadSessions: true } : {}) }
  }
  function createRoomState(game, variation, previous, workshop) {
    const state = createGame(game, variation, previous)
    if (workshop) {
      state.workshop = true
      const reference = previous
        ? { size: previous.gridSize, palette: previous.customPalette, target: previous.customTarget }
        : starterReference
      if (!setBeadReference(state, reference)) throw new Error('拼豆参考图无效')
      state.starterReference = previous ? previous.starterReference === true : true
    }
    return state
  }
  function attach(room, i, channel, onClose) {
    const player = room.players[i]
    const old = player.stream
    player.stream = channel
    old?.finish('这个座位已在另一处打开')
    adjustPhase(room)
    if (room.phase === 'finished' && connected(room) && room.players.every(p => p.vote)) {
      runRoomOperation(room, i, async () => {
        if (room.phase === 'finished' && connected(room) && room.players.every(p => p.vote)) {
          await restart(room)
          broadcast(room)
        }
      }).catch(() => {})
    }
    broadcast(room)
    onClose(() => {
      if (player.stream !== channel || rooms.get(room.code) !== room) return
      player.stream = null
      player.offlineAt = Date.now()
      const piece = (room.state.pads || room.state.tops)?.[i]
      if (piece) Object.assign(piece, { keys: true, dx: 0, dy: 0, tx: piece.x, ty: piece.y })
      if (room.game === 'carry') stopCarry(room.state)
      if (room.game === 'hunt') stopHunt(room.state)
      adjustPhase(room)
      broadcast(room)
    })
  }
  function stream(room, i, res) {
    res.writeHead(200, { 'Content-Type': 'application/x-ndjson; charset=utf-8', 'Cache-Control': 'no-store, no-transform', 'X-Accel-Buffering': 'no' })
    res.flushHeaders()
    res.socket?.setNoDelay(true)
    attach(room, i, {
      buffered: () => res.writableLength,
      drop: () => res.destroy(),
      send: frame => res.write(JSON.stringify(frame) + '\n'),
      finish: message => res.end(JSON.stringify({ type: 'closed', message }) + '\n')
    }, closed => res.once('close', closed))
  }
  async function restart(room) {
    const round = room.round + 1
    const state = createRoomState(room.game, round - 1, room.state, room.state.workshop)
    if (room.game === 'beads') {
      await activateBeadSession(room, { state, session: newBeadSession(room.session.title), round, savedAt: 0 })
    } else Object.assign(room, { state, round })
    for (const p of room.players) { p.vote = false; p.ack = 0 }
    adjustPhase(room)
  }
  function roomSeat(room, req) {
    const token = req.headers.authorization?.replace(/^Bearer /, '')
    return room.players.findIndex(p => p && p.token === token)
  }
  async function runRoomOperation(room, i, work) {
    if (stopping) throw problem(503, '服务器正在重新启动')
    if (room.game !== 'beads') return work()
    const player = room.players[i]
    const result = (room.operations ?? Promise.resolve()).then(() => {
      if (rooms.get(room.code) !== room || room.players[i] !== player) throw problem(410, '请用原房间码恢复作品')
      return work()
    })
    const queue = result.catch(() => {})
    room.operations = queue
    try { return await result }
    finally { if (room.operations === queue) room.operations = null }
  }

  async function commitBeads(room, changes = {}) {
    const record = { state: room.state, round: room.round, session: room.session, history: room.history,
      savedAt: room.savedAt, ...changes, updatedAt: Date.now() }
    await checkpoints.save(room.code, { ...record, state: { ...record.state, react: null } })
    // Game time advances while persistence is in flight. Keep reaction timestamps monotonic.
    record.state.t = Math.max(room.state.t, record.state.t)
    Object.assign(room, record)
    return record
  }

  async function archiveBeadSession(code, { state, round, session, savedAt, updatedAt }) {
    await checkpoints.saveSession(code, session.id, { state: { ...state, react: null }, round, session, savedAt, updatedAt })
    return describeBeadSession({ state, session, updatedAt })
  }

  async function activateBeadSession(room, changes) {
    const old = await archiveBeadSession(room.code, room)
    const history = [old, ...room.history.filter(item => item.id !== changes.session.id)]
    await commitBeads(room, { ...changes, history })
    for (const player of room.players) if (player) player.vote = false
    adjustPhase(room)
  }

  function checkBeadBoard(room, data, requireVersion = false) {
    if (room.game !== 'beads' || data.round !== room.round
        || ((requireVersion || data.referenceVersion !== undefined) && data.referenceVersion !== room.state.referenceVersion)) {
      throw problem(409, '豆板已更换，请打开当前作品重试')
    }
  }

  function listBeadSessions(room, data) {
    if (!room.state.workshop) throw problem(409, '此房间未使用拼豆工坊')
    const offset = data.offset ?? 0
    if (!Number.isSafeInteger(offset) || offset < 0) throw problem(400, '无法读取作品列表')
    const pageSize = 16
    return { code: room.code, current: describeBeadSession(room), works: room.history.slice(offset, offset + pageSize),
      next: offset + pageSize < room.history.length ? offset + pageSize : null }
  }

  async function changeBeadSession(room, data) {
    if (!room.state.workshop) throw problem(409, '此房间未使用拼豆工坊')
    checkBeadBoard(room, data, true)
    let state, session, savedAt = 0
    if (data.reference && typeof data.reference === 'object') {
      state = { ...createGame('beads'), workshop: true, referenceVersion: room.state.referenceVersion }
      if (!setBeadReference(state, data.reference)) throw problem(400, '参考图格式无效')
      session = newBeadSession(data.reference.title)
    } else {
      if (data.id === room.session.id) return { id: data.id }
      const item = room.history.find(entry => entry.id === data.id)
      if (!item) throw problem(404, '找不到这张拼豆作品')
      const stored = await checkpoints.readSession(room.code, item.id)
      if (!stored) throw problem(404, '找不到这张拼豆作品')
      state = { ...storedBeadState(stored), react: null, referenceVersion: room.state.referenceVersion + 1 }
      session = stored.session
      savedAt = stored.savedAt
    }
    await activateBeadSession(room, { state, session, savedAt })
    broadcast(room)
    return { id: session.id }
  }

  async function saveRoom(room, data) {
    checkBeadBoard(room, data)
    const savedAt = Date.now()
    const { state } = await commitBeads(room, { savedAt })
    broadcast(room)
    return { code: room.code, savedAt, artwork: {
      size: state.gridSize, palette: state.customPalette || beadColors,
      target: state.customTarget || patterns[state.pattern].cells, cells: state.cells
    } }
  }

  async function fillStarter(room, i, data) {
    checkBeadBoard(room, data, true)
    if (room.state.starterReference !== true) throw problem(409, '一键铺豆仅适用于内置参考图')
    if (room.state.result === 'team') return { ok: true }
    if (room.phase !== 'playing') throw problem(409, '请等搭档加入后再铺豆')

    const { customTarget, cells, totalTarget } = room.state
    const state = { ...room.state, cells: customTarget.slice(), correct: totalTarget, result: 'team',
      placed: room.state.placed.slice(), marks: room.state.marks.slice() }
    for (let index = 0; index < customTarget.length; index++) {
      if (customTarget[index] && customTarget[index] !== cells[index]) {
        state.placed[i]++
        state.marks[i] = index
      }
    }
    await commitBeads(room, { state })
    adjustPhase(room)
    broadcast(room)
    return { ok: true }
  }

  function roomInput(room, i, data, acceptedWhilePlaying = room.phase === 'playing') {
    const player = room.players[i]
    if (data.round !== room.round) return { ack: player.ack }
    if (!Array.isArray(data.events) || data.events.length > 32) throw problem(400, '操作格式无效')
    if (room.game === 'beads') return acceptedWhilePlaying ? beadsInput(room, i, data.events) : { ack: player.ack }
    if (room.phase === 'playing') {
      for (const e of data.events) {
        if (!e || !Number.isSafeInteger(e.seq) || e.seq <= player.ack) continue
        player.ack = e.seq
        if (applyInput(room.state, i, e)) room.dirty = true
      }
      if (room.state.result !== null) { adjustPhase(room); broadcast(room) }
    }
    return { ack: player.ack }
  }
  async function beadsInput(room, i, events) {
    const player = room.players[i]
    let state, ack = player.ack, changed = false, persistent = false
    let { session, history, savedAt } = room
    for (const e of events) {
      if (!e || !Number.isSafeInteger(e.seq) || e.seq <= ack) continue
      ack = e.seq
      state ??= structuredClone(room.state)
      const outgoing = e.type === 'customPattern' ? structuredClone(state) : null
      if (!applyInput(state, i, e)) continue
      changed = true
      persistent ||= e.type !== 'beadReact'
      if (outgoing) {
        const archived = await archiveBeadSession(room.code, { ...room, state: outgoing, session, savedAt })
        history = [archived, ...history]
        session = newBeadSession(e.title)
        savedAt = 0
      }
    }
    if (persistent) await commitBeads(room, { state, session, history, savedAt })
    else if (changed) room.state = state
    player.ack = ack
    if (room.state.result !== null) { adjustPhase(room); broadcast(room) }
    else room.dirty = true
    return { ack }
  }

  async function replay(room, i, data) {
    if (data.round !== room.round) return { ack: room.players[i].ack }
    if (room.game === 'beads') checkBeadBoard(room, data)
    if (room.phase !== 'finished') throw problem(409, '本局还在进行中')
    room.players[i].vote = true
    if (connected(room) && room.players.every(p => p.vote)) await restart(room)
    broadcast(room)
    return { ok: true }
  }

  async function finishBeads(room, i, action, data) {
    checkBeadBoard(room, data, action === 'finish' && room.state.workshop)
    if (room.state.result !== 'team') throw problem(409, '拼完后即可烫豆和签名')
    const state = { ...room.state }
    if (action === 'sign') {
      if (typeof data.value !== 'string' || data.value.length > 16 || /[\u0000-\u001f\u007f]/.test(data.value)) throw problem(400, '签名最多 16 个字符')
      state.signatures = state.signatures.slice()
      state.signatures[i] = data.value.trim()
    } else {
      if (!beadFinishes.has(data.value)) throw problem(400, '请选择烫豆效果')
      state.finish = data.value
    }
    await commitBeads(room, { state })
    broadcast(room)
    return { signatures: state.signatures, finish: state.finish || 'raw' }
  }
  function acceptSocket(ws, room, i) {
    const send = frame => { if (ws.readyState === WebSocket.OPEN) ws.send(JSON.stringify(frame)) }
    const channel = {
      buffered: () => ws.bufferedAmount,
      drop: () => ws.terminate(),
      send,
      finish: message => { send({ type: 'closed', message }); ws.close(1000) }
    }
    ws.on('error', () => ws.terminate())
    ws.isAlive = true
    ws.on('pong', () => { ws.isAlive = true })
    ws.on('message', async (bytes, isBinary) => {
      if (rooms.get(room.code) !== room || room.players[i].stream !== channel) return
      let data
      try {
        if (!isBinary) data = JSON.parse(bytes.toString())
        const acceptedWhilePlaying = room.phase === 'playing'
        const reply = await runRoomOperation(room, i, async () => {
          if (data?.type === 'input') return { type: 'ack', round: room.round, ...await roomInput(room, i, data, acceptedWhilePlaying) }
          if (data?.type === 'replay') { await replay(room, i, data); return }
          const requestId = data?.requestId
          if (!Number.isSafeInteger(requestId)) throw problem(400, '操作格式无效')
          if (data.type === 'save') return { type: 'saved', requestId, ...await saveRoom(room, data) }
          if (data.type === 'session') return { type: 'beadReply', requestId, ...await changeBeadSession(room, data) }
          if (data.type === 'starter-fill') return { type: 'beadReply', requestId, ...await fillStarter(room, i, data) }
          if (data.type === 'finish' || data.type === 'sign') {
            return { type: 'beadReply', requestId, ...await finishBeads(room, i, data.type, data) }
          }
          throw problem(400, '操作格式无效')
        })
        if (reply) send(reply)
      } catch (error) {
        if (data?.type === 'input' && !Number.isInteger(error.code)) return ws.close(1011)
        send({ type: 'error', requestId: data?.requestId, message: Number.isInteger(error.code)
          ? error.message : '操作失败，请稍后重试' })
      }
    })
    attach(room, i, channel, closed => ws.once('close', closed))
  }
  const server = http.createServer(async (req, res) => {
    res.setHeader('X-Content-Type-Options', 'nosniff')
    res.setHeader('Referrer-Policy', 'same-origin')
    try {
      const path = new URL(req.url, 'http://arcade.local').pathname
      if (!path.startsWith('/api/')) {
        if (req.method !== 'GET' && req.method !== 'HEAD') throw problem(405, '请求方式无效')
        return await serveFile(path, req, res)
      }
      if (req.method === 'GET' && path === '/api/config') return json(res, 200, {
        locked: Boolean(passwordHash), ...(generateBeadImage ? { beadsAI: true } : {}),
        ...(generateBeadImage && beadImageProvider ? { beadsImageProvider: beadImageProvider } : {})
      })
      if (req.method === 'POST' && req.headers['sec-fetch-site'] === 'cross-site') throw problem(403, '请从游戏厅发起操作')
      if (req.method === 'POST' && path === '/api/beads/generate') {
        if (!generateBeadImage) throw problem(503, '服务器还未启用生图')
        const data = await readBody(req, 1100000)
        entrance(req, data)
        const input = readBeadImageRequest(data)
        const now = Date.now()
        if (now >= imageWindowEnd) { imageWindowEnd = now + 60000; imagesRequested = 0 }
        if (imagesPending >= 2 || imagesRequested >= 6) throw problem(429, '正在生成的作品较多，请稍后再试')
        imagesRequested++
        imagesPending++
        const controller = new AbortController()
        const cancel = () => controller.abort()
        const timer = setTimeout(cancel, 115000)
        res.once('close', cancel)
        try {
          const { bytes, type } = await generateBeadImage(input, controller.signal)
          if (res.destroyed) return
          res.writeHead(200, { 'Content-Type': type, 'Content-Length': bytes.length, 'Cache-Control': 'no-store' })
          return res.end(bytes)
        } finally {
          imagesPending--
          clearTimeout(timer)
          res.off('close', cancel)
        }
      }
      if (req.method === 'POST' && path === '/api/rooms') {
        const data = await readBody(req)
        if (stopping) throw problem(503, '服务器正在重新启动')
        entrance(req, data)
        if (typeof data.game !== 'string' || !Object.hasOwn(gameById, data.game)) throw problem(400, '请选择游戏')
        if (rooms.size >= 256) throw problem(503, '房间已满，请稍后再试')
        let code = ''
        do { code = Array.from({ length: 6 }, () => alphabet[randomInt(alphabet.length)]).join('') }
        while (rooms.has(code) || checkpoints.has(code))
        const state = createRoomState(data.game, 0, null, data.game === 'beads' && data.beadWorkshop === true)
        const room = { code, game: data.game, players: [seat(), null], started: false, phase: 'waiting', round: 1, state, dirty: true, lastSent: 0 }
        rooms.set(code, room)
        if (room.game === 'beads') {
          room.session = newBeadSession('初始参考图')
          room.history = []
          try { await runRoomOperation(room, 0, () => commitBeads(room)) }
          catch (error) { closeRoom(room, '房间保存失败'); throw error }
        }
        return json(res, 201, ticket(room, 0))
      }
      const match = /^\/api\/rooms\/([A-Z2-9]{6})\/(join|stream|input|replay|leave|sign|save|finish|session|sessions|starter-fill)$/.exec(path)
      if (!match) throw problem(404, '房间不存在')
      const [, code, action] = match
      if (req.method !== (action === 'stream' ? 'GET' : 'POST')) throw problem(405, '请求方式无效')
      const data = action === 'stream' ? null : await readBody(req, action === 'input' ? 64 * 1024 : undefined)
      let room = rooms.get(code)
      if (action === 'join') {
        entrance(req, data)
        if (data.supportedGames !== undefined && (!Array.isArray(data.supportedGames) || !data.supportedGames.every(id => typeof id === 'string'))) throw problem(400, '客户端游戏列表无效')
        if (!room && checkpoints.has(code)) {
          const saved = await checkpoints.read(code)
          room = rooms.get(code)
          if (!room && saved) {
            if (data.supportedGames && !data.supportedGames.includes('beads')) throw problem(409, '此游戏需要网页端，请使用浏览器加入')
            if (rooms.size >= 256) throw problem(503, '房间已满，请稍后再试')
            const updatedAt = saved.updatedAt ?? saved.savedAt ?? Date.now()
            room = { code, game: 'beads', players: [null, null], started: false, phase: 'waiting',
              round: saved.round, state: storedBeadState(saved), dirty: true, lastSent: 0, savedAt: saved.savedAt, updatedAt,
              session: saved.session ?? { id: 'legacy', title: '已保存的参考图', createdAt: updatedAt }, history: saved.history ?? [] }
            rooms.set(code, room)
          }
        }
        if (!room) throw problem(404, '房间不存在或已关闭，请检查邀请码')
        if (data.supportedGames && !data.supportedGames.includes(room.game)) throw problem(409, '此游戏需要网页端，请使用浏览器加入')
        const openSeat = room.players.findIndex(player => !player)
        if (openSeat < 0) throw problem(409, '这个房间的两个座位都有人了')
        room.players[openSeat] = seat()
        adjustPhase(room)
        broadcast(room)
        return json(res, 201, ticket(room, openSeat))
      }
      if (!room) throw problem(404, '房间不存在或已关闭，请检查邀请码')
      const i = roomSeat(room, req)
      if (i < 0) throw problem(403, '房间凭证无效，请重新加入')
      if (action === 'stream') return stream(room, i, res)
      const acceptedWhilePlaying = room.phase === 'playing'
      const result = await runRoomOperation(room, i, () => {
        if (action === 'leave') {
          closeRoom(room, room.session ? '搭档已离开，可用原房间码继续拼豆' : '搭档已离开，此房间已关闭')
          return { ok: true }
        }
        if (action === 'save') return saveRoom(room, data)
        if (action === 'sessions') return listBeadSessions(room, data)
        if (action === 'session') return changeBeadSession(room, data)
        if (action === 'starter-fill') return fillStarter(room, i, data)
        if (action === 'sign' || action === 'finish') return finishBeads(room, i, action, data)
        if (action === 'replay') return replay(room, i, data)
        return roomInput(room, i, data, acceptedWhilePlaying)
      })
      return json(res, 200, result)
    } catch (error) {
      if (res.destroyed) return
      if (res.headersSent) return res.destroy()
      const status = Number.isInteger(error.code) ? error.code : 500
      json(res, status, { error: status === 500 ? '游戏服务暂时不可用' : error.message })
    }
  })
  server.on('upgrade', (req, socket, head) => {
    const reject = status => socket.end('HTTP/1.1 ' + status + ' ' + http.STATUS_CODES[status]
      + '\r\nConnection: close\r\nContent-Length: 0\r\n\r\n')
    const match = /^\/api\/rooms\/([A-Z2-9]{6})\/socket$/.exec(req.url ?? '')
    if (!match) return reject(404)
    const room = rooms.get(match[1])
    if (!room) return reject(410)
    const i = roomSeat(room, req)
    if (i < 0) return reject(403)
    sockets.handleUpgrade(req, socket, head, ws => acceptSocket(ws, room, i))
  })
  const pingTimer = setInterval(() => {
    for (const ws of sockets.clients) {
      if (ws.readyState !== WebSocket.OPEN) continue
      if (!ws.isAlive) ws.terminate()
      else {
        ws.isAlive = false
        ws.ping()
      }
    }
  }, 12000)
  pingTimer.unref()
  const timer = setInterval(() => {
    const now = performance.now(), time = Date.now()
    remainder += Math.min((now - lastFrame) / 1000, 0.12)
    lastFrame = now
    const steps = Math.floor(remainder * 60)
    remainder -= steps / 60
    for (const room of rooms.values()) {
      if (!room.operations && room.players.some(p => p && !p.stream && time - p.offlineAt > reconnectMs)) {
        closeRoom(room, room.session ? '重连时间已到，可用原房间码继续拼豆' : '重连时间已到，房间已关闭')
        continue
      }
      if (room.phase === 'playing') {
        for (let i = 0; i < steps; i++) tick(room.state, 1 / 60)
        if (room.state.result !== null) adjustPhase(room)
      }
      const active = room.phase === 'playing'
      const continuous = active && ['hockey','tops','carry','hunt'].includes(room.game) || active && room.game === 'pool' && room.state.moving
      const interval = continuous || room.dirty ? 45 : 5000
      if (time - room.lastSent >= interval) broadcast(room)
    }
    for (const [addr, value] of attempts) if (time >= value.until) attempts.delete(addr)
  }, 1000 / 60)
  timer.unref()
  return {
    server,
    async close() {
      if (stopping) return
      stopping = true
      clearInterval(timer)
      clearInterval(pingTimer)
      await Promise.all(Array.from(rooms.values(), room => room.operations))
      for (const room of rooms.values()) closeRoom(room, '游戏服务已关闭')
      for (const ws of sockets.clients) ws.terminate()
      sockets.close()
      server.closeAllConnections()
      await Promise.all([checkpoints.close(), new Promise(resolve => server.close(resolve))])
    }
  }
}

if (process.argv[1] && import.meta.url === pathToFileURL(resolve(process.argv[1])).href) {
  const arg = name => {
    const index = process.argv.indexOf(name)
    return index >= 0 ? process.argv[index + 1] : undefined
  }
  const port = Number(arg('--port') || process.env.PORT || 3000)
  const host = arg('--host') || process.env.HOST || '0.0.0.0'
  const configuredPassword = process.env.ARCADE_PASSWORD
  const password = configuredPassword === undefined ? randomBytes(8).toString('base64url') : configuredPassword
  const snapshotDir = process.env.ARCADE_SNAPSHOT_DIR || resolve('.arcade-data', 'beads')
  const arcade = makeArcade({ password, snapshotDir, ...configureBeadImage(process.env) })
  if (configuredPassword === undefined) console.log('本次双人口令 ' + password)
  arcade.server.listen(port, host, () => console.log('双人街机厅已启动，端口 ' + arcade.server.address().port))
  for (const signal of ['SIGINT', 'SIGTERM']) process.once(signal, () => arcade.close())
}
