export const routeLength = 100
export const syncWindow = 0.85
export const perfectWindow = 0.26
export const strideTime = 0.58
export const carryRoles = ['后杠', '前杠']
export const carryScenes = [
  { at: 0, name: '松灯小径', art: 'grove' },
  { at: 32, name: '月牙石桥', art: 'bridge' },
  { at: 68, name: '晨钟庭院', art: 'court' }
]

const obstacles = {
  stones: { name: '苔石坎', high: [true, true] },
  arch: { name: '低拱门', high: [false, false] },
  rise: { name: '上桥坡', high: [false, true] },
  fall: { name: '下桥坡', high: [true, false] }
}

const routes = [
  [[12, 'stones'], [24, 'arch'], [41, 'rise'], [57, 'fall'], [74, 'arch'], [85, 'stones'], [94, 'rise']],
  [[13, 'arch'], [25, 'stones'], [40, 'rise'], [51, 'arch'], [61, 'fall'], [79, 'stones'], [92, 'fall']]
].map(route => route.map(([at, type]) => ({ at, type, ...obstacles[type] })))

export function carryRoad(s) {
  return routes[s.route]
}

export function carrySceneIndex(distance) {
  return carryScenes.findLastIndex(scene => distance >= scene.at)
}

export function createCarry(variation, previous) {
  const retry = previous?.result === 'failed'
  const checkpoint = retry ? previous.checkpoint : 0
  const route = previous ? (previous.route + (retry ? 0 : 1)) % routes.length : variation % routes.length
  return {
    route, checkpoint, distance: checkpoint, next: routes[route].filter(gate => gate.at <= checkpoint).length,
    hearts: 3, high: [false, false], lift: [0, 0], steps: [-1, -1], motion: null, recoverUntil: 0,
    stride: 0, streak: 0, bestStreak: 0, lastLanding: -2,
    cue: checkpoint ? 'retry' : 'start', cueAt: 0
  }
}

function report(s, cue, message) {
  s.cue = cue
  s.cueAt = s.t
  s.message = message
  s.event++
}

export function clearCarrySteps(s) {
  s.steps[0] = -1
  s.steps[1] = -1
}

export function strideFraction(s, time = s.t) {
  return s.motion ? Math.min(1, Math.max(0, (time - s.motion.start) / strideTime)) : 0
}

export function carryDistance(s, time = s.t) {
  if (!s.motion) return s.distance
  const u = strideFraction(s, time)
  return s.motion.from + (s.motion.to - s.motion.from) * u * u * (3 - 2 * u)
}

export function carryInput(s, seat, input) {
  if (input.type === 'lift') {
    if (s.motion?.crossing || typeof input.high !== 'boolean' || input.high === s.high[seat]) return false
    s.high[seat] = input.high
    return true
  }
  if (input.type !== 'step' || s.motion || s.t < s.recoverUntil || s.steps[seat] >= 0) return false
  const other = s.steps[1 - seat]
  s.steps[seat] = s.t
  if (other < 0) return true
  const perfect = s.t - other <= perfectWindow
  clearCarrySteps(s)
  const target = Math.min(routeLength, s.distance + (perfect ? 4 : 3))
  const gate = carryRoad(s)[s.next]
  const crossing = Boolean(gate && target >= gate.at)
  if (crossing && gate.high.some((height, i) => height !== s.high[i])) {
    const correction = carryRoles.flatMap((role, i) => gate.high[i] === s.high[i] ? [] : [role + (gate.high[i] ? '抬高' : '放低')])
    s.hearts--
    s.streak = 0
    s.recoverUntil = s.t + 1
    if (!s.hearts) s.result = 'failed'
    report(s, 'bump', '碰到' + gate.name + '了，' + correction.join('、'))
    return true
  }
  s.stride++
  s.streak = perfect ? s.streak + 1 : 0
  s.bestStreak = Math.max(s.streak, s.bestStreak)
  s.motion = { from: s.distance, to: target, start: s.t, crossing, perfect }
  if (s.hearts < 3 && s.streak && s.streak % 4 === 0) {
    s.hearts++
    report(s, 'relit', '连续四次合拍，补亮一盏灯')
  } else {
    report(s, perfect ? 'perfect' : 'pair', perfect ? '默契合拍' : '合步前进')
  }
  return true
}

export function tickCarry(s, dt) {
  for (let i = 0; i < 2; i++) {
    const change = Number(s.high[i]) - s.lift[i]
    s.lift[i] += Math.sign(change) * Math.min(Math.abs(change), dt * 4.8)
  }
  if (s.steps.some(step => step >= 0 && s.t - step > syncWindow)) {
    clearCarrySteps(s)
    s.streak = 0
    report(s, 'late', '错过这一步，再一起迈步')
  }
  if (!s.motion) return
  s.distance = carryDistance(s)
  if (strideFraction(s) < 1) return
  const motion = s.motion
  s.distance = motion.to
  s.lastLanding = s.t
  s.motion = null
  const cleared = motion.crossing ? carryRoad(s)[s.next++] : null
  const scene = carryScenes[carrySceneIndex(s.distance)]
  if (s.distance >= routeLength) {
    s.result = 'team'
    report(s, 'finish', '晨钟响了，护送抵达')
  } else if (scene.at > s.checkpoint) {
    s.checkpoint = scene.at
    report(s, 'checkpoint', scene.name + '的路灯已点亮')
  } else if (cleared) {
    report(s, 'clear', '平稳通过' + cleared.name)
  }
}
