import test from 'node:test'
import assert from 'node:assert/strict'
import { applyInput, createGame, tick } from '../public/engine.js'
import { carryGround, carryLevel, carryPoseReady, carrySupply, carrySupplyRadius } from '../public/carry.js'
import { practicePartner } from '../public/practice.js'

const drive = (s, seat, value) => applyInput(s, seat, { type: 'drive', value })
const height = (s, seat, value) => applyInput(s, seat, { type: 'height', value })
const dt = 1 / 60

function advance(s, frames, rear, front) {
  for (let i = 0; i < frames && s.result === null; i++) {
    if (rear !== undefined) drive(s, 0, rear)
    if (front !== undefined) drive(s, 1, front)
    tick(s, dt)
  }
}

function nextLevel(s) {
  assert.equal(s.result, 'team')
  return createGame('carry', 0, s)
}

function complete(s) {
  const level = carryLevel(s)
  for (let i = 0; i < 2600 && s.result === null; i++) {
    const gate = level.gates[s.next]
    const close = gate && gate.at - s.distance < 7
    if (close) gate.lift.forEach((lift, seat) => height(s, seat, lift))
    const settle = level.landing && s.distance >= level.length
    if (settle) [0, 1].forEach(seat => height(s, seat, 0))
    const pace = settle ? 0 : close && gate.speed ? .43 : .83
    advance(s, 1, pace, pace)
  }
  assert.equal(s.result, 'team')
  assert.equal(s.hearts, 3)
  assert.equal(s.next, level.gates.length)
}

test('抬棺两端一起推才会走，最慢的一端控制步速，松开或超时后刹停', () => {
  const s = createGame('carry')
  advance(s, 30, 1, 0)
  assert.equal(s.distance, 0)
  assert.ok(s.strain > .8)
  advance(s, 48, 1, .4)
  assert.ok(s.speed > 1.8 && s.speed < 2.2)
  assert.ok(s.distance > 1.2 && s.distance < 1.7)
  const before = s.distance
  advance(s, 30, 1, 0)
  assert.equal(s.speed, 0)
  assert.ok(s.distance - before < .2)
  advance(s, 45, -.5, -.5)
  assert.ok(s.distance < before)
  advance(s, 100)
  assert.equal(s.speed, 0)
  assert.deepEqual(s.throttle, [0, 0])
})

test('两端实际高度平滑变化，重撞一次只熄一盏，慢推时可贴停', () => {
  const s = createGame('carry')
  const gate = carryLevel(s).gates[0]
  height(s, 0, 1)
  assert.equal(carryPoseReady(s, gate, 0), false)
  advance(s, 16)
  assert.equal(carryPoseReady(s, gate, 0), true)
  advance(s, 130, 1, 1)
  assert.equal(s.cue, 'bump')
  assert.equal(s.hearts, 2)
  assert.ok(s.distance < gate.at)
  advance(s, 120, 1, 1)
  assert.equal(s.hearts, 2)
  height(s, 1, 1)
  advance(s, 85, .4, .4)
  assert.equal(s.next, 1)
  const careful = createGame('carry')
  advance(careful, 630, .27, .27)
  assert.equal(careful.cue, 'block')
  assert.equal(careful.hearts, 3)
})

test('三关依次推进，桥坡脚下有高低差，钟台要停下放低', () => {
  const grove = createGame('carry')
  complete(grove)
  const bridge = nextLevel(grove)
  assert.equal(bridge.level, 1)
  assert.ok(carryGround(bridge, 14) > carryGround(bridge, 8))
  assert.deepEqual(carryLevel(bridge).gates.map(gate => gate.lift), [[1,0],[0,0],[0,1]])
  complete(bridge)
  const court = nextLevel(bridge)
  assert.equal(court.level, 2)
  assert.ok(carryLevel(court).gates.some(gate => gate.speed))
  court.distance = carryLevel(court).length - .2
  court.checkpoint = carryLevel(court).checkpoint
  court.next = carryLevel(court).gates.length
  advance(court, 100, .4, .4)
  assert.equal(court.result, null)
  assert.equal(court.settled, 0)
  advance(court, 100, 0, 0)
  assert.equal(court.result, null)
  height(court, 0, 0)
  height(court, 1, 0)
  advance(court, 80, 0, 0)
  assert.equal(court.result, 'team')
  assert.equal(nextLevel(court).level, 0)
})

test('失败保留本关路灯，练习搭档能跟着慢走并独立调整前杠', () => {
  const s = createGame('carry')
  const bot = { next: 0 }
  for (let i = 0; i < 2200 && s.result === null; i++) {
    const gate = carryLevel(s).gates[s.next]
    if (gate && gate.at - s.distance < 6) height(s, 0, gate.lift[0])
    drive(s, 0, .5)
    practicePartner(s, bot)
    tick(s, dt)
  }
  assert.equal(s.result, 'team')
  const bridge = nextLevel(s)
  const level = carryLevel(bridge)
  height(bridge, 0, 1)
  height(bridge, 1, 0)
  for (let i = 0; i < 400 && bridge.distance < 21.1; i++) advance(bridge, 1, 1, 1)
  assert.equal(bridge.checkpoint, level.checkpoint)
  advance(bridge, 125, 1, 1)
  for (let i = 0; i < 2; i++) {
    advance(bridge, 60, 0, 0)
    advance(bridge, 36, -1, -1)
    advance(bridge, 84, 1, 1)
  }
  assert.equal(bridge.result, 'failed')
  const retry = createGame('carry', 3, bridge)
  assert.equal(retry.level, 1)
  assert.equal(retry.distance, level.checkpoint)
  assert.equal(retry.hearts, 3)
  assert.equal(retry.next, 1)
})

test('灯芯感应需要进范围并保持两人同步，快冲或一人过猛不能触发', () => {
  const s = createGame('carry')
  const supply = carryLevel(s).supply
  s.next = 1
  s.hearts = 2
  s.distance = supply - carrySupplyRadius - .01
  advance(s, 60, 0, 0)
  assert.equal(s.supplied, false)
  s.distance = supply - carrySupplyRadius - .03
  s.speed = 5
  advance(s, 34, 1, 1)
  assert.equal(s.hearts, 2)
  assert.equal(s.supplied, false)
  s.distance = supply
  s.speed = 0
  advance(s, 12, 0, 0)
  assert.ok(carrySupply(s).progress > 0)
  advance(s, 10, .7, 0)
  assert.equal(carrySupply(s).progress, 0)
  advance(s, 40, .32, .33)
  assert.equal(s.hearts, 3)
  assert.equal(s.cue, 'supply')
  assert.equal(s.supplied, true)
  const event = s.event
  s.hearts = 2
  s.distance = supply
  advance(s, 55, 0, 0)
  assert.equal(s.event, event)
  assert.equal(s.hearts, 2)
})

test('满灯拾取不溢出；重试同关不会重生已拾取灯芯，新关卡各自有补给', () => {
  const s = createGame('carry')
  s.distance = carryLevel(s).supply
  s.next = 1
  advance(s, 40, 0, 0)
  assert.equal(s.supplied, true)
  assert.equal(s.hearts, 3)
  s.result = 'failed'
  const retry = createGame('carry', 1, s)
  assert.equal(retry.supplied, true)
  assert.equal(retry.supplyHold, 1)
  s.result = 'team'
  const bridge = createGame('carry', 2, s)
  assert.equal(bridge.supplied, false)
  assert.notEqual(carryLevel(bridge).supply, carryLevel(s).supply)
})
