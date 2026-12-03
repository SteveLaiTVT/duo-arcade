export const carryRoles = ['后杠', '前杠']
export const carryTopSpeed = 5.2
export const carrySupplyRadius = 1.3
const supplyTime = .55
const supplyMaxDrive = .44 // Includes the keyboard's Shift slow pace (.43).

const obstacles = {
  stones: { art: 'stones', name: '苔石坎', lift: [1, 1] },
  arch: { art: 'arch', name: '低拱门', lift: [0, 0] },
  rise: { art: 'rise', name: '上桥坡', lift: [1, 0] },
  fall: { art: 'rise', name: '下桥坡', lift: [0, 1] },
  steps: { art: 'stones', name: '碎石台阶', lift: [1, 1], speed: 2.55 }
}

export const carryLevels = [
  { name: '松灯小径', art: 'grove', length: 33, checkpoint: 17, supply: 14.5,
    gates: [[10, 'stones'], [24, 'arch']], terrain: [[0, 0], [33, 0]] },
  { name: '月牙石桥', art: 'bridge', length: 44, checkpoint: 21, supply: 18.3,
    gates: [[11, 'rise'], [24, 'arch'], [33, 'fall']], terrain: [[0, 0], [6, 0], [17, 1.45], [26, 1.45], [37, 0], [44, 0]] },
  { name: '晨钟庭院', art: 'court', length: 46, checkpoint: 23, supply: 26,
    gates: [[11, 'steps'], [20, 'arch'], [30, 'steps']], landing: true,
    terrain: [[0,0], [8,0], [11,.38], [13,.38], [16,0], [27,0], [30,.53], [32,.53], [35,0], [46,0]] }
].map(level => ({
  ...level, gates: level.gates.map(([at, type]) => ({ ...obstacles[type], at, type }))
}))

const idleHeight = .44
const bound = (value, min, max) => Math.max(min, Math.min(max, value))
const approach = (value, target, amount) => value + bound(target - value, -amount, amount)

export function carryLevel(s) {
  return carryLevels[s.level]
}

export function carryGround(s, meter) {
  const points = carryLevel(s).terrain
  const right = points.findIndex(([at]) => at > meter)
  if (right === 0) return points[0][1]
  if (right < 0) return points.at(-1)[1]
  const [start, bottom] = points[right - 1], [end, top] = points[right]
  const t = (meter - start) / (end - start)
  return bottom + (top - bottom) * t * t * (3 - 2 * t)
}

export function createCarry(previous) {
  const retry = previous?.result === 'failed'
  const level = retry ? previous.level : previous ? (previous.level + 1) % carryLevels.length : 0
  const checkpoint = retry ? previous.checkpoint : 0, supplied = Boolean(retry && previous.supplied)
  return {
    level, checkpoint, distance: checkpoint, next: carryLevels[level].gates.filter(gate => gate.at < checkpoint).length,
    hearts: 3, throttle: [0, 0], driveAt: [-1, -1], lift: [idleHeight, idleHeight], height: [idleHeight, idleHeight],
    speed: 0, stride: 0, sway: 0, settled: 0, strain: 0, blocked: false, contact: -1,
    recoverUntil: 0, cue: checkpoint ? 'retry' : 'start', cueAt: 0, stableTime: 0, movingTime: 0,
    supplied, supplyHold: supplied ? 1 : 0
  }
}

function report(s, cue, message) {
  s.cue = cue
  s.cueAt = s.t
  s.message = message
  s.event++
}

export function stopCarry(s) {
  s.throttle.fill(0)
  s.driveAt.fill(-1)
  s.speed = 0
  s.sway = 0
}

export function carryInput(s, seat, input) {
  if (!Number.isFinite(input.value)) return false
  if (input.type === 'drive') {
    s.throttle[seat] = bound(input.value, -1, 1)
    s.driveAt[seat] = s.t
    return true
  }
  if (input.type === 'height') {
    s.height[seat] = bound(input.value, 0, 1)
    return true
  }
  return false
}

export function carryPoseReady(s, gate, seat) {
  return !gate || (gate.lift[seat] ? s.lift[seat] >= .67 : s.lift[seat] <= .34)
}

export function carrySupply(s) {
  const at = carryLevel(s).supply, offset = at - s.distance
  const near = Math.abs(offset) <= carrySupplyRadius
  const ready = near && !s.supplied && Math.abs(s.speed) <= carryTopSpeed * supplyMaxDrive &&
    s.throttle.every(v => v >= -.08 && v <= supplyMaxDrive) &&
    Math.abs(s.throttle[0] - s.throttle[1]) <= .16 && s.t >= s.recoverUntil
  return { at, offset, near, ready, claimed: Boolean(s.supplied), progress: s.supplyHold ?? 0 }
}

function tickSupply(s, dt) {
  if (s.supplied) return
  const supply = carrySupply(s)
  if (!supply.ready) { s.supplyHold = 0; return }
  s.supplyHold = Math.min(1, supply.progress + dt / supplyTime)
  if (s.supplyHold < 1) return
  s.supplied = true
  const restored = s.hearts < 3
  s.hearts = Math.min(3, s.hearts + 1)
  report(s, 'supply', restored ? '拾到灯芯，补回一盏护送灯' : '拾到灯芯，护送灯已满')
}

function touchObstacle(s, gate, drive) {
  s.blocked = true
  if (s.contact !== s.next) {
    s.contact = s.next
    if (s.speed > 1.65) {
      s.hearts--
      s.recoverUntil = s.t + .52
      s.sway = .9
      if (!s.hearts) s.result = 'failed'
      report(s, 'bump', '撞到' + gate.name + '，熄灭一盏灯')
    } else {
      report(s, 'block', drive > (gate.speed ?? carryTopSpeed) ? '推杆轻一点，慢慢过' : '调整两端高度再过')
    }
  }
  s.speed = 0
}

function finishCarry(s) {
  s.speed = 0
  s.result = 'team'
  report(s, 'finish', carryLevel(s).landing ? '棺木已安放，晨钟响起' : '平稳抵达，路灯已点亮')
}

export function tickCarry(s, dt) {
  for (let i = 0; i < 2; i++) {
    s.lift[i] = approach(s.lift[i], s.height[i], dt * 3.7)
    if (s.t - s.driveAt[i] > .62) s.throttle[i] = 0
  }
  const level = carryLevel(s)
  const [rear, front] = s.throttle
  const pace = Math.sign(rear) === Math.sign(front) ? Math.sign(rear) * Math.min(Math.abs(rear), Math.abs(front)) : 0
  const desired = pace * (pace < 0 ? 2.8 : carryTopSpeed)
  s.strain = approach(s.strain, Math.min(1, Math.abs(rear - front)), dt * 3.8)
  const swaying = (rear - front) * .22 + Math.sign(s.speed) * Math.abs(s.speed) * .012
  s.sway = approach(s.sway, swaying, (s.t < s.recoverUntil ? 1.6 : 3.1) * dt)
  if (s.t < s.recoverUntil) { if (!s.supplied) s.supplyHold = 0; return }

  const accelerating = Math.sign(desired) === Math.sign(s.speed) && Math.abs(desired) > Math.abs(s.speed) || s.speed === 0
  s.speed = approach(s.speed, desired, dt * (accelerating ? 10 : 18))
  let next = bound(s.distance + s.speed * dt, 0, level.length)
  s.blocked = false
  const gate = level.gates[s.next]
  if (gate) {
    const entrance = gate.at - .65
    if (next < entrance - .48) s.contact = -1
    if (s.speed > 0 && next >= entrance) {
      const safeSpeed = !gate.speed || Math.abs(s.speed) <= gate.speed
      if (!safeSpeed || !carryPoseReady(s, gate, 0) || !carryPoseReady(s, gate, 1)) {
        touchObstacle(s, gate, desired)
        next = Math.max(s.distance, entrance - .02)
      } else {
        if (next >= gate.at + 1.35) {
          s.next++
          s.contact = -1
          report(s, 'clear', '稳稳通过' + gate.name)
        }
      }
    }
  }
  const moved = next - s.distance
  s.distance = next
  tickSupply(s, dt)
  s.stride += moved
  if (Math.abs(moved) > .002) {
    s.movingTime += dt
    if (s.strain < .24) s.stableTime += dt
  }
  if (s.checkpoint < level.checkpoint && s.distance >= level.checkpoint) {
    s.checkpoint = level.checkpoint
    report(s, 'checkpoint', '中途路灯已点亮')
  }
  if (s.distance < level.length) {
    s.settled = 0
    return
  }
  if (!level.landing) { finishCarry(s); return }
  if (s.speed > 0) s.speed = 0
  const stable = Math.abs(rear) < .1 && Math.abs(front) < .1 && s.lift.every(height => height < .34)
  s.settled = stable ? Math.min(1, s.settled + dt / .85) : 0
  if (s.settled >= 1) finishCarry(s)
}
