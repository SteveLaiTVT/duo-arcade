import { eyeLevel, huntAngle, huntDirection, huntSight, propTypes, tile, wallCollision, wallRay, warehouseProps } from './hunt-map.js'

export const hideSeconds = 24
export const seekSeconds = 80
export const huntCharges = 8

const bound = (value, min, max) => Math.max(min, Math.min(max, value))
const approach = (current, target, change) => current + bound(target - current, -change, change)
const privateCues = new Set(['morph', 'unmask', 'space'])

function player(x, y, angle) {
  return {
    x: x * tile, y: y * tile, angle, pitch: 0, vx: 0, vy: 0, dx: 0, dy: 0,
    moveAt: -1, gait: 0, guise: null
  }
}

export function createHunt(variation, previous) {
  const hider = variation % 2, series = previous ? (previous.series + 1) % 2 : 0
  const people = [player(7.6,10.45,Math.PI), player(1.7,7.55,0)]
  if (hider === 1) people.reverse()
  return {
    hider, series, score: series ? [...previous.score] : [0, 0],
    people, props: warehouseProps(), stage: 'hide', until: hideSeconds, charges: huntCharges,
    cooldown: 0, cue: '', cueAt: 0, effect: null, publicEvent: 0
  }
}

export function stopHunt(s) {
  for (const p of s.people) Object.assign(p, { vx: 0, vy: 0, dx: 0, dy: 0, moveAt: -1 })
}

function change(s, cue, message, effect) {
  s.cue = cue
  s.cueAt = s.t
  s.message = message
  s.effect = effect ?? null
  s.event++
  if (!privateCues.has(cue)) s.publicEvent++
}

function finish(s, winner, cue, message, effect) {
  s.score[winner]++
  s.result = winner
  change(s, cue, message, effect)
}

function circleHit(x, y, radius, props) {
  return props.some(prop => !prop.broken && Math.hypot(prop.x - x, prop.y - y) < propTypes[prop.type].radius + radius - 1)
}

function closestCopy(s, p) {
  let best = null, cost = Infinity
  for (const prop of s.props) {
    if (prop.broken) continue
    const x = prop.x - p.x, y = prop.y - p.y, distance = Math.hypot(x, y)
    const angle = Math.abs(huntAngle(Math.atan2(y, x) - p.angle))
    if (distance < 105 && angle < .66 && distance + angle * 80 < cost && huntSight(p, prop)) {
      best = prop
      cost = distance + angle * 80
    }
  }
  return best
}

function disguise(s, p) {
  if (p.guise) {
    if (wallCollision(p.x, p.y, propTypes.hider.radius) || circleHit(p.x, p.y, propTypes.hider.radius, s.props)) {
      change(s, 'space', '挪开一点就能解除伪装')
      return true
    }
    p.guise = null
    change(s, 'unmask', '解除伪装')
    return true
  }
  const prop = closestCopy(s, p)
  if (!prop) return false
  const kind = propTypes[prop.type]
  if (wallCollision(p.x, p.y, kind.radius) || circleHit(p.x, p.y, kind.radius, s.props)) {
    change(s, 'space', '稍微退一点再变身')
    return true
  }
  p.guise = prop.type
  change(s, 'morph', '已变成' + kind.name)
  return true
}

function shot(s, p) {
  if (s.stage !== 'seek' || s.cooldown > s.t) return false
  const dir = huntDirection(p.angle)
  const wall = wallRay(p.x, p.y, dir.x, dir.y)
  let distance = Math.min(580, wall.distance), struck = null
  const hider = s.people[s.hider]
  const target = { x: hider.x, y: hider.y, type: hider.guise ?? 'hider' }
  for (const item of [...s.props, target]) {
    if (item.broken) continue
    const x = item.x - p.x, y = item.y - p.y, kind = propTypes[item.type]
    const along = x * dir.x + y * dir.y
    const perpendicular = Math.abs(dir.x * y - dir.y * x)
    if (along < 0 || perpendicular > kind.radius) continue
    const impact = Math.max(0, along - Math.sqrt(kind.radius ** 2 - perpendicular ** 2))
    const z = eyeLevel + Math.tan(p.pitch) * impact
    if (impact < distance && z >= -2 && z <= kind.height + 2) {
      struck = item
      distance = impact
    }
  }
  s.cooldown = s.t + .43
  const effect = { x: p.x + dir.x * distance, y: p.y + dir.y * distance,
    z: bound(eyeLevel + Math.tan(p.pitch) * distance, 0, 100), type: struck?.type ?? null }
  if (struck === target) {
    finish(s, 1 - s.hider, 'found', '找到了躲藏的搭档', effect)
  } else if (struck) {
    struck.broken = true
    s.charges--
    if (!s.charges) finish(s, s.hider, 'empty', '搜寻者的能量用完了', effect)
    else change(s, 'break', '打碎了普通' + propTypes[struck.type].name, effect)
  } else {
    change(s, 'shot', '落空', effect)
  }
  return true
}

export function huntInput(s, seat, input) {
  const p = s.people[seat]
  if (seat !== s.hider && s.stage === 'hide') return false
  if (input.type === 'hunt-action') return seat === s.hider ? disguise(s, p) : shot(s, p)
  if (!Number.isFinite(input.x) || !Number.isFinite(input.y)) return false
  if (input.type === 'walk') {
    const length = Math.max(1, Math.hypot(input.x, input.y))
    p.dx = input.x / length
    p.dy = input.y / length
    p.moveAt = s.t
    return true
  }
  if (input.type === 'view') {
    p.angle = huntAngle(input.x)
    p.pitch = bound(input.y, -.62, .62)
    return true
  }
  return false
}

export function tickHunt(s, dt) {
  if (s.t >= s.until) {
    if (s.stage === 'seek') {
      finish(s, s.hider, 'time', '时间到了，躲藏成功')
      return
    }
    s.stage = 'seek'
    s.until = s.t + seekSeconds
    change(s, 'go', '搜寻开始')
  }
  for (const [i, p] of s.people.entries()) {
    if (s.stage === 'hide' && i !== s.hider) continue
    if (s.t - p.moveAt > .62) p.dx = p.dy = 0
    const dir = huntDirection(p.angle), speed = p.guise ? 105 : 165
    p.vx = approach(p.vx, (p.dx * -dir.y - p.dy * dir.x) * speed, dt * 1050)
    p.vy = approach(p.vy, (p.dx * dir.x - p.dy * dir.y) * speed, dt * 1050)
    const radius = propTypes[p.guise ?? 'hider'].radius
    const x = p.x + p.vx * dt, y = p.y + p.vy * dt
    const oldX = p.x, oldY = p.y
    if (!wallCollision(x, p.y, radius) && !circleHit(x, p.y, radius, s.props)) p.x = x
    else p.vx = 0
    if (!wallCollision(p.x, y, radius) && !circleHit(p.x, y, radius, s.props)) p.y = y
    else p.vy = 0
    p.gait += Math.hypot(p.x - oldX, p.y - oldY)
  }
}

export function huntView(s, seat) {
  const hiding = seat === s.hider, sealed = !hiding && s.stage === 'hide'
  const camera = s.people[seat], other = s.people[1 - seat]
  const bearing = Math.atan2(other.y - camera.y, other.x - camera.x)
  const seen = s.stage === 'seek' && Math.abs(huntAngle(bearing - camera.angle)) < 1 && huntSight(camera, other)
  const items = sealed ? [] : s.props.filter(p => !p.broken).map(({ x, y, type }) => ({ x, y, type }))
  if (seen) items.push({ x: other.x, y: other.y, type: hiding ? 'seeker' : other.guise ?? 'hider' })
  items.sort((a, b) => a.x - b.x || a.y - b.y)
  const privateCue = privateCues.has(s.cue)
  const knowsEffect = !hiding || (s.effect && Math.hypot(camera.x - s.effect.x, camera.y - s.effect.y) < 220)
  const copy = hiding && !camera.guise && s.result === null ? closestCopy(s, camera) : null
  return {
    id: s.id, t: s.t, hider: s.hider, stage: s.stage, series: s.series, until: s.until, charges: s.charges, score: s.score,
    result: s.result, cooldown: s.cooldown, cue: !hiding && privateCue ? '' : s.cue, cueAt: !hiding && privateCue ? 0 : s.cueAt,
    message: !hiding && privateCue ? '' : s.message, event: hiding ? s.event : s.publicEvent, items,
    effect: knowsEffect && !sealed ? s.effect : null,
    camera: sealed ? null : { x: camera.x, y: camera.y, angle: camera.angle, pitch: camera.pitch,
      vx: camera.vx, vy: camera.vy, gait: camera.gait, guise: camera.guise },
    copy: copy?.type ?? null
  }
}
