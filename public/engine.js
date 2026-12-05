import { gameById, patterns, workshopGridSize } from './games.js'
import { carryInput, createCarry, tickCarry } from './carry.js'
import { createHunt, huntInput, tickHunt } from './hunt.js'

export const W = 800
export const H = 440
export const pockets = [[50, 52], [400, 47], [750, 52], [50, 388], [400, 393], [750, 388]]
export const board = { x: 394, y: 43, cell: 29 }
export const clamp = (v, lo, hi) => Math.max(lo, Math.min(hi, v))
const finite = Number.isFinite
const unit = (x, y) => { const d = Math.hypot(x, y) || 1; return [x / d, y / d] }
const axis = (x, y) => { const d = Math.max(1, Math.hypot(x, y)); return [x / d, y / d] }
const body = (x, y) => ({ x, y, vx: 0, vy: 0 })
const steering = (x, y) => ({ ...body(x, y), tx: x, ty: y, dx: 0, dy: 0, keys: false })
const cueBall = () => ({ ...body(202, 220), id: 0, down: false })

function resetHockey(s, side) {
  s.pads = [steering(180, 220), steering(620, 220)]
  s.puck = body(400, 220)
  s.serve = 0.8
  s.serveSide = side
}

function resetTops(s) {
  s.tops = [steering(318, 220), steering(482, 220)].map((p, i) => ({
    ...p, energy: 100, cooldown: 0, flash: 0, fx: i ? -1 : 1, fy: 0
  }))
  s.left = 30
  s.freeze = 0.8
  s.bump = 0
}

export function createGame(id, variation = 0, previous = null) {
  if (!Object.hasOwn(gameById, id)) throw new Error('未知游戏')
  const s = { id, t: 0, score: [0, 0], result: null, event: 0, message: '' }
  if (id === 'hockey') resetHockey(s, variation % 2 ? 1 : -1)
  if (id === 'pool') {
    s.balls = [cueBall()]
    const rack = [[0,0],[1,-0.52],[1,0.52],[2,-1.04],[2,0],[2,1.04],[3,-0.52]]
    rack.forEach(([c, r], i) => s.balls.push({ ...body(521 + c * 23.6, 220 + r * 26), id: i + 1, down: false }))
    Object.assign(s, { turn: variation % 2, moving: false, aim: 0, pocketed: 0, shots: 0 })
  }
  if (id === 'tops') resetTops(s)
  if (id === 'beads') Object.assign(s, {
    pattern: variation % patterns.length,
    gridSize: 12,
    customPalette: null,
    customTarget: null,
    cells: Array(144).fill(0),
    correct: 0,
    totalTarget: patterns[variation % patterns.length].cells.filter(Boolean).length,
    marks: [-1, -1],
    placed: [0, 0],
    react: null,
    signatures: ['', '']
  })
  if (id === 'carry') Object.assign(s, createCarry(previous))
  if (id === 'hunt') Object.assign(s, createHunt(variation, previous))
  return s
}

function announce(s, message) {
  s.event++
  s.message = message
}

function award(s, seat, limit) {
  s.score[seat]++
  announce(s, 'P' + (seat + 1) + ' 得分')
  if (s.score[seat] >= limit) s.result = seat
}

function setSteer(p, e) {
  if (e.type === 'target' && finite(e.x) && finite(e.y)) {
    p.tx = clamp(e.x, 0, W)
    p.ty = clamp(e.y, 0, H)
    p.keys = false
    return true
  }
  if (e.type === 'keys' && finite(e.x) && finite(e.y)) {
    p.dx = clamp(e.x, -1, 1)
    p.dy = clamp(e.y, -1, 1)
    p.keys = true
    return true
  }
  return false
}

function steerDirection(p) {
  if (p.keys) return axis(p.dx, p.dy)
  const x = p.tx - p.x, y = p.ty - p.y
  const scale = Math.max(24, Math.hypot(x, y))
  return [x / scale, y / scale]
}

export function setBeadReference(s, { size, palette, target }) {
  const validSize = s.workshop ? size === workshopGridSize : Number.isInteger(size) && size >= 8 && size <= 24
  if (!validSize || !Array.isArray(palette) || palette.length < 2 || palette.length > 24
    || palette.some(c => typeof c !== 'string' || !/^#[0-9a-fA-F]{6}$/.test(c))
    || !Array.isArray(target) || target.length !== size * size
    || target.some(v => !Number.isInteger(v) || v < 0 || v >= palette.length)) return false
  const totalTarget = target.filter(Boolean).length
  if (!totalTarget) return false
  Object.assign(s, {
    gridSize: size, customPalette: palette.slice(), customTarget: target.slice(),
    cells: Array(target.length).fill(0), totalTarget, correct: 0, marks: [-1, -1], placed: [0, 0],
    result: null, react: null, signatures: ['', ''], finish: 'raw'
  })
  if (s.workshop) {
    s.referenceVersion = (s.referenceVersion ?? 0) + 1
    s.starterReference = false
  }
  return true
}

function beadInput(s, seat, e) {
  if (e.type === 'beadReact' && typeof e.emoji === 'string' && e.emoji.length <= 8) {
    s.react = { seat, emoji: e.emoji, at: s.t }
    announce(s, 'P' + (seat + 1) + ' ' + e.emoji)
    return true
  }
  if (s.workshop && e.referenceVersion !== s.referenceVersion) return false
  if (e.type === 'customPattern') {
    if (!setBeadReference(s, e)) return false
    announce(s, 'P' + (seat + 1) + ' 更换了参考图')
    return true
  }
  const target = s.customTarget || patterns[s.pattern].cells
  const maxColor = s.customPalette ? s.customPalette.length - 1 : 6
  const total = s.totalTarget || target.filter(Boolean).length
  if (e.type === 'beadFill' && Array.isArray(e.indices) && Number.isInteger(e.color) && e.color >= 0 && e.color <= maxColor) {
    let changed = false
    for (const i of e.indices) {
      if (!Number.isInteger(i) || i < 0 || i >= target.length) continue
      if (!target[i] || s.cells[i] === e.color) continue
      if (s.cells[i] === target[i]) s.correct--
      s.cells[i] = e.color
      s.marks[seat] = i
      s.placed[seat]++
      if (e.color === target[i]) s.correct++
      changed = true
    }
    if (changed && total > 0 && s.correct === total) s.result = 'team'
    return changed
  }
  if (e.type !== 'bead' || !Number.isInteger(e.index) || e.index < 0 || e.index >= target.length || !Number.isInteger(e.color) || e.color < 0 || e.color > maxColor) return false
  const i = e.index
  if (!target[i] || s.cells[i] === e.color) return false
  if (s.cells[i] === target[i]) s.correct--
  s.cells[i] = e.color
  s.marks[seat] = i
  s.placed[seat]++
  if (e.color === target[i]) s.correct++
  if (total > 0 && s.correct === total) s.result = 'team'
  return true
}

export function applyInput(s, seat, e) {
  if (s.result !== null || (seat !== 0 && seat !== 1) || !e || typeof e !== 'object') return false
  if (s.id === 'hockey') return setSteer(s.pads[seat], e)
  if (s.id === 'beads') return beadInput(s, seat, e)
  if (s.id === 'carry') return carryInput(s, seat, e)
  if (s.id === 'hunt') return huntInput(s, seat, e)
  if (s.id === 'pool') {
    if (seat !== s.turn || s.moving || !finite(e.angle)) return false
    if (e.type !== 'aim' && e.type !== 'shoot') return false
    s.aim = clamp(e.angle, -Math.PI, Math.PI)
    if (e.type === 'aim') return true
    if (!finite(e.power)) return false
    const speed = 190 + clamp(e.power, 0, 1) * 840
    s.balls[0].vx = Math.cos(s.aim) * speed
    s.balls[0].vy = Math.sin(s.aim) * speed
    s.moving = true
    s.pocketed = 0
    s.shots++
    announce(s, '出杆')
    return true
  }
  const p = s.tops[seat]
  if (setSteer(p, e)) return true
  if (e.type !== 'dash' || p.cooldown > 0 || s.freeze > 0) return false
  const [dx, dy] = steerDirection(p)
  if (Math.hypot(dx, dy) > 0.15) [p.fx, p.fy] = unit(dx, dy)
  p.vx += p.fx * 455
  p.vy += p.fy * 455
  p.cooldown = 2.5
  p.flash = 0.32
  announce(s, '冲刺')
  return true
}

function hockey(s, dt) {
  for (const [i, p] of s.pads.entries()) {
    const lo = i ? 424 : 66, hi = i ? 734 : 376
    const ox = p.x, oy = p.y
    if (p.keys) {
      const [dx, dy] = axis(p.dx, p.dy)
      p.x += dx * 550 * dt
      p.y += dy * 550 * dt
    } else {
      const dx = clamp(p.tx, lo, hi) - p.x, dy = clamp(p.ty, 56, 384) - p.y
      const scale = Math.min(1, 1050 * dt / (Math.hypot(dx, dy) || 1))
      p.x += dx * scale
      p.y += dy * scale
    }
    p.x = clamp(p.x, lo, hi)
    p.y = clamp(p.y, 56, 384)
    p.vx = (p.x - ox) / dt
    p.vy = (p.y - oy) / dt
  }
  const b = s.puck
  if (s.serve > 0) {
    s.serve -= dt
    if (s.serve <= 0) { b.vx = 270 * s.serveSide; b.vy = (s.score[0] + s.score[1]) % 2 ? 62 : -62 }
    return
  }
  b.x += b.vx * dt
  b.y += b.vy * dt
  const drag = Math.exp(-0.14 * dt)
  b.vx *= drag
  b.vy *= drag
  if (b.y < 43 || b.y > 397) { b.y = clamp(b.y, 43, 397); b.vy = b.y === 43 ? Math.abs(b.vy) : -Math.abs(b.vy) }
  if (b.y < 154 || b.y > 286) {
    if (b.x < 50 || b.x > 750) { b.x = clamp(b.x, 50, 750); b.vx = b.x === 50 ? Math.abs(b.vx) : -Math.abs(b.vx) }
  }
  for (const [i, p] of s.pads.entries()) {
    const dx = b.x - p.x, dy = b.y - p.y, d = Math.hypot(dx, dy)
    if (d >= 36) continue
    const nx = d ? dx / d : (i ? -1 : 1), ny = d ? dy / d : 0
    b.x = p.x + nx * 36
    b.y = p.y + ny * 36
    const inward = (p.vx - b.vx) * nx + (p.vy - b.vy) * ny
    if (inward > 0) {
      const impulse = Math.max(85, 1.72 * inward)
      b.vx += nx * impulse
      b.vy += ny * impulse
      const scale = Math.min(1, 950 / (Math.hypot(b.vx, b.vy) || 1))
      b.vx *= scale
      b.vy *= scale
    }
  }
  if (b.x < 25 || b.x > 775) {
    const seat = b.x < 25 ? 1 : 0
    award(s, seat, 7)
    if (s.result === null) resetHockey(s, seat ? -1 : 1)
  }
}

function collide(a, b, size, bounce) {
  const dx = b.x - a.x, dy = b.y - a.y, d = Math.hypot(dx, dy)
  if (d >= size) return 0
  const nx = d ? dx / d : 1, ny = d ? dy / d : 0, shift = (size - d) * 0.5
  a.x -= nx * shift
  a.y -= ny * shift
  b.x += nx * shift
  b.y += ny * shift
  const closing = (a.vx - b.vx) * nx + (a.vy - b.vy) * ny
  if (closing <= 0) return 0
  const impulse = closing * (1 + bounce) * 0.5
  a.vx -= nx * impulse
  a.vy -= ny * impulse
  b.vx += nx * impulse
  b.vy += ny * impulse
  return closing
}

function respot(s) {
  const ball = cueBall()
  for (let y = 220; y < 367; y += 30) {
    for (let x = 202; x < 704; x += 30) {
      if (s.balls.slice(1).every(b => b.down || Math.hypot(b.x - x, b.y - y) > 27)) return { ...ball, x, y }
    }
  }
  return ball
}

function settlePool(s) {
  s.moving = false
  const scratched = s.balls[0].down
  const earner = scratched ? 1 - s.turn : s.turn
  s.score[earner] += s.pocketed
  if (s.score[earner] >= 4) s.result = earner
  if (scratched) s.balls[0] = respot(s)
  if (!s.pocketed || scratched) s.turn = 1 - s.turn
  announce(s, scratched ? '白球落袋，交换球权' : s.pocketed ? '漂亮进袋，继续出杆' : '交换球权')
}

function pool(s, dt) {
  if (!s.moving) return
  for (const b of s.balls) {
    if (b.down) continue
    b.x += b.vx * dt
    b.y += b.vy * dt
    if (pockets.some(([x, y]) => Math.hypot(b.x - x, b.y - y) < 22)) {
      b.down = true
      b.vx = b.vy = 0
      if (b.id) s.pocketed++
      continue
    }
    if (b.x < 58 || b.x > 742) { b.x = clamp(b.x, 58, 742); b.vx = (b.x === 58 ? 1 : -1) * Math.abs(b.vx) * 0.84 }
    if (b.y < 59 || b.y > 381) { b.y = clamp(b.y, 59, 381); b.vy = (b.y === 59 ? 1 : -1) * Math.abs(b.vy) * 0.84 }
    const speed = Math.hypot(b.vx, b.vy), drag = speed ? Math.max(0, 1 - (95 + speed * 0.28) * dt / speed) : 0
    b.vx *= drag
    b.vy *= drag
  }
  for (let i = 0; i < s.balls.length; i++) {
    if (s.balls[i].down) continue
    for (let j = i + 1; j < s.balls.length; j++) if (!s.balls[j].down) collide(s.balls[i], s.balls[j], 26, 0.96)
  }
  if (s.balls.every(b => b.down || Math.hypot(b.vx, b.vy) < 1)) {
    for (const b of s.balls) { b.vx = 0; b.vy = 0 }
    settlePool(s)
  }
}

function tops(s, dt) {
  if (s.freeze > 0) { s.freeze -= dt; return }
  s.left -= dt
  s.bump = Math.max(0, s.bump - dt)
  for (const p of s.tops) {
    const [dx, dy] = steerDirection(p)
    if (Math.hypot(dx, dy) > 0.15) [p.fx, p.fy] = unit(dx, dy)
    const drag = Math.exp(-2.9 * dt)
    p.vx = p.vx * drag + dx * 555 * dt
    p.vy = p.vy * drag + dy * 555 * dt
    p.x += p.vx * dt
    p.y += p.vy * dt
    p.cooldown = Math.max(0, p.cooldown - dt)
    p.flash = Math.max(0, p.flash - dt)
    p.energy = Math.max(0, p.energy - dt * (1 + Math.hypot(p.vx, p.vy) * 0.001))
  }
  const [a,b] = s.tops, va = Math.hypot(a.vx, a.vy), vb = Math.hypot(b.vx, b.vy)
  const hit = collide(a, b, 45, 1.18)
  if (hit > 75 && !s.bump) {
    a.energy = Math.max(0, a.energy - (b.flash ? 16 : 3) - Math.max(0, vb - va) * 0.018)
    b.energy = Math.max(0, b.energy - (a.flash ? 16 : 3) - Math.max(0, va - vb) * 0.018)
    s.bump = 0.22
  }
  const out = s.tops.map(p => Math.hypot(p.x - 400, p.y - 220) > 183 || p.energy <= 0)
  if (!out[0] && !out[1] && s.left > 0) return
  let winner = null
  if (out[0] !== out[1]) winner = out[0] ? 1 : 0
  else if (!out[0] && Math.abs(a.energy - b.energy) > 0.1) winner = a.energy > b.energy ? 0 : 1
  if (winner === null) announce(s, '平局，重新开盘')
  else award(s, winner, 3)
  if (s.result === null) resetTops(s)
}

export function tick(s, dt) {
  if (s.result !== null || !(dt > 0)) return
  s.t += dt
  if (s.id === 'hockey') hockey(s, dt)
  else if (s.id === 'pool') pool(s, dt)
  else if (s.id === 'tops') tops(s, dt)
  else if (s.id === 'carry') tickCarry(s, dt)
  else if (s.id === 'hunt') tickHunt(s, dt)
}
