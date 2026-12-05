import http from 'node:http'
import { createHash, randomBytes, randomInt, timingSafeEqual } from 'node:crypto'
import { createReadStream, readFileSync } from 'node:fs'
import { stat } from 'node:fs/promises'
import { extname, resolve, sep } from 'node:path'
import { fileURLToPath, pathToFileURL } from 'node:url'
import { createGame, applyInput, setBeadReference, tick } from '../public/engine.js'
import { gameById } from '../public/games.js'
import { stopCarry } from '../public/carry.js'
import { huntView, stopHunt } from '../public/hunt.js'
import { miniMaxBeadImage, readBeadImageRequest } from './bead-image.js'

const publicRoot = fileURLToPath(new URL('../public/', import.meta.url))
const alphabet = 'ABCDEFGHJKLMNPQRSTUVWXYZ23456789'
const mime = { '.html': 'text/html; charset=utf-8', '.css': 'text/css; charset=utf-8', '.js': 'text/javascript; charset=utf-8', '.webp': 'image/webp', '.png': 'image/png', '.ico': 'image/x-icon', '.woff2': 'font/woff2' }
const seat = () => ({ token: randomBytes(24).toString('base64url'), stream: null, offlineAt: Date.now(), ack: 0, vote: false })
const connected = room => room.players.every(player => player?.stream)
const hash = value => createHash('sha256').update(value).digest()
const problem = (code, message) => Object.assign(new Error(message), { code })
const { size, palette, rows } = JSON.parse(readFileSync(new URL('../public/bead-starter.json', import.meta.url)))
const starterReference = { size, palette, target: Array.from(rows.join(''), cell => parseInt(cell, 16)) }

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
    state: room.game === 'hunt' ? huntView(room.state, seat) : room.state
  }
}

function broadcast(room) {
  for (const [i, player] of room.players.entries()) {
    if (!player?.stream || player.stream.destroyed) continue
    if (player.stream.writableLength > 512 * 1024) player.stream.destroy()
    else if (player.stream.writableLength < 64 * 1024) player.stream.write(JSON.stringify(snapshot(room, i)) + '\n')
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

export function makeArcade({ password = '', reconnectMs = 90000, generateBeadImage } = {}) {
  const rooms = new Map()
  const attempts = new Map()
  const passwordHash = password ? hash(password) : null
  let imageWindowEnd = 0, imagesRequested = 0, imagesPending = 0
  let lastFrame = performance.now(), remainder = 0
  function closeRoom(room, message) {
    rooms.delete(room.code)
    for (const player of room.players) {
      if (player?.stream) player.stream.end(JSON.stringify({ type: 'closed', message }) + '\n')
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
    return { code: room.code, game: room.game, seat: i, token: room.players[i].token,
      ...(room.state.workshop ? { beadWorkshop: true } : {}) }
  }
  function createRoomState(game, variation, previous, workshop) {
    const state = createGame(game, variation, previous)
    if (workshop) {
      state.workshop = true
      const reference = previous
        ? { size: previous.gridSize, palette: previous.customPalette, target: previous.customTarget }
        : starterReference
      if (!setBeadReference(state, reference)) throw new Error('拼豆参考图无效')
    }
    return state
  }
  function stream(room, i, res) {
    const player = room.players[i]
    const old = player.stream
    player.stream = res
    old?.end(JSON.stringify({ type: 'closed', message: '这个座位已在另一个标签页打开' }) + '\n')
    res.writeHead(200, { 'Content-Type': 'application/x-ndjson; charset=utf-8', 'Cache-Control': 'no-store, no-transform', 'X-Accel-Buffering': 'no' })
    res.flushHeaders()
    res.socket?.setNoDelay(true)
    adjustPhase(room)
    if (room.phase === 'finished' && connected(room) && room.players.every(p => p.vote)) restart(room)
    broadcast(room)
    res.on('close', () => {
      if (player.stream !== res || !rooms.has(room.code)) return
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
  function restart(room) {
    room.round++
    room.state = createRoomState(room.game, room.round - 1, room.state, room.state.workshop)
    for (const p of room.players) { p.vote = false; p.ack = 0 }
    adjustPhase(room)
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
        locked: Boolean(passwordHash), ...(generateBeadImage ? { beadsAI: true } : {})
      })
      if (req.method === 'POST' && req.headers['sec-fetch-site'] === 'cross-site') throw problem(403, '请从游戏厅发起操作')
      if (req.method === 'POST' && path === '/api/beads/generate') {
        if (!generateBeadImage) throw problem(503, '服务器还未启用 MiniMax 生图')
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
        const timer = setTimeout(cancel, 55000)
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
        entrance(req, data)
        if (typeof data.game !== 'string' || !Object.hasOwn(gameById, data.game)) throw problem(400, '请选择游戏')
        if (rooms.size >= 256) throw problem(503, '房间已满，请稍后再试')
        let code = ''
        do { code = Array.from({ length: 6 }, () => alphabet[randomInt(alphabet.length)]).join('') } while (rooms.has(code))
        const state = createRoomState(data.game, 0, null, data.game === 'beads' && data.beadWorkshop === true)
        const room = { code, game: data.game, players: [seat(), null], started: false, phase: 'waiting', round: 1, state, dirty: true, lastSent: 0 }
        rooms.set(code, room)
        return json(res, 201, ticket(room, 0))
      }
      const match = /^\/api\/rooms\/([A-Z2-9]{6})\/(join|stream|input|replay|leave|sign)$/.exec(path)
      if (!match) throw problem(404, '房间不存在')
      const [, code, action] = match
      if (req.method !== (action === 'stream' ? 'GET' : 'POST')) throw problem(405, '请求方式无效')
      const data = action === 'stream' ? null : await readBody(req, action === 'input' ? 64 * 1024 : undefined)
      if (action === 'join') entrance(req, data)
      const room = rooms.get(code)
      if (!room) throw problem(404, '房间不存在或已关闭，请检查邀请码')
      if (action === 'join') {
        if (data.supportedGames !== undefined && (!Array.isArray(data.supportedGames) || !data.supportedGames.every(id => typeof id === 'string'))) throw problem(400, '客户端游戏列表无效')
        if (data.supportedGames && !data.supportedGames.includes(room.game)) throw problem(409, '此游戏需要网页端，请使用浏览器加入')
        if (room.players[1]) throw problem(409, '这个房间的两个座位都有人了')
        room.players[1] = seat()
        adjustPhase(room)
        broadcast(room)
        return json(res, 201, ticket(room, 1))
      }
      const token = req.headers.authorization?.replace(/^Bearer /, '')
      const i = room.players.findIndex(p => p && p.token === token)
      if (i < 0) throw problem(403, '房间凭证无效，请重新加入')
      if (action === 'stream') return stream(room, i, res)
      if (action === 'leave') {
        closeRoom(room, '搭档已离开，此房间已关闭')
        return json(res, 200, { ok: true })
      }
      const player = room.players[i]
      if (action === 'sign') {
        if (room.game !== 'beads' || room.phase !== 'finished' || data.round !== room.round) throw problem(409, '请在本局拼完后签名')
        if (typeof data.value !== 'string' || data.value.length > 16 || /[\u0000-\u001f\u007f]/.test(data.value)) throw problem(400, '签名最多 16 个字符')
        room.state.signatures[i] = data.value.trim()
        broadcast(room)
        return json(res, 200, { signatures: room.state.signatures })
      }
      if (data.round !== room.round) return json(res, 200, { ack: player.ack })
      if (action === 'replay') {
        if (room.phase !== 'finished') throw problem(409, '本局还在进行中')
        player.vote = true
        if (connected(room) && room.players.every(p => p.vote)) restart(room)
        broadcast(room)
        return json(res, 200, { ok: true })
      }
      if (!Array.isArray(data.events) || data.events.length > 32) throw problem(400, '操作格式无效')
      if (room.phase === 'playing') {
        for (const e of data.events) {
          if (!e || !Number.isSafeInteger(e.seq) || e.seq <= player.ack) continue
          player.ack = e.seq
          const changed = applyInput(room.state, i, e)
          if (changed || e.type === 'customPattern') room.dirty = true
        }
        if (room.state.result !== null) { adjustPhase(room); broadcast(room) }
      }
      return json(res, 200, { ack: player.ack })
    } catch (error) {
      if (res.destroyed) return
      if (res.headersSent) return res.destroy()
      const status = Number.isInteger(error.code) ? error.code : 500
      json(res, status, { error: status === 500 ? '游戏服务暂时不可用' : error.message })
    }
  })
  const timer = setInterval(() => {
    const now = performance.now(), time = Date.now()
    remainder += Math.min((now - lastFrame) / 1000, 0.12)
    lastFrame = now
    const steps = Math.floor(remainder * 60)
    remainder -= steps / 60
    for (const room of rooms.values()) {
      if (room.players.some(p => p && !p.stream && time - p.offlineAt > reconnectMs)) {
        closeRoom(room, '重连时间已到，房间已关闭')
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
    close() {
      clearInterval(timer)
      for (const room of rooms.values()) closeRoom(room, '游戏服务已关闭')
      server.closeAllConnections()
      return new Promise(resolve => server.close(resolve))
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
  const imageKey = process.env.MINIMAX_API_KEY?.trim()
  const generateBeadImage = imageKey ? miniMaxBeadImage(imageKey, process.env.MINIMAX_REGION) : undefined
  const arcade = makeArcade({ password, generateBeadImage })
  if (configuredPassword === undefined) console.log('本次双人口令 ' + password)
  arcade.server.listen(port, host, () => console.log('双人街机厅已启动，端口 ' + arcade.server.address().port))
  for (const signal of ['SIGINT', 'SIGTERM']) process.once(signal, () => arcade.close())
}
