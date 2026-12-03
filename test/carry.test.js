import test from 'node:test'
import assert from 'node:assert/strict'
import { applyInput, createGame, tick } from '../public/engine.js'
import { carryDistance, carryRoad, strideTime, syncWindow } from '../public/carry.js'
import { practicePartner } from '../public/practice.js'

const step = (s, seat) => applyInput(s, seat, { type: 'step' })
const lift = (s, seat, high) => applyInput(s, seat, { type: 'lift', high })
const land = s => tick(s, strideTime + .001)

function pair(s, delay = 0) {
  assert.equal(step(s, 0), true)
  if (delay) tick(s, delay)
  assert.equal(step(s, 1), true)
}

function prepare(s) {
  const gate = carryRoad(s)[s.next]
  if (gate) gate.high.forEach((height, i) => lift(s, i, height))
}

function travel(s, to) {
  for (let n = 0; n < 40 && s.distance < to; n++) {
    prepare(s)
    pair(s)
    land(s)
  }
  assert.equal(s.distance, to)
}

test('各自出步，重复按键不会延长接步窗口，错拍能重来', () => {
  const s = createGame('carry')
  assert.equal(step(s, 1), true)
  tick(s, .6)
  assert.equal(step(s, 1), false)
  tick(s, syncWindow - .6 + .01)
  assert.equal(s.cue, 'late')
  assert.deepEqual(s.steps, [-1, -1])
  assert.equal(s.hearts, 3)
  assert.equal(s.distance, 0)
  pair(s, .5)
  assert.equal(s.motion.to, 3)
  assert.equal(s.streak, 0)
  land(s)
  assert.equal(s.distance, 3)
})

test('合拍向前走四米，途中平滑移动，不能重复起步', () => {
  const s = createGame('carry')
  pair(s, .2)
  assert.equal(s.motion.perfect, true)
  assert.equal(s.distance, 0)
  assert.ok(Math.abs(carryDistance(s, s.t + strideTime / 2) - 2) < .001)
  tick(s, strideTime / 2)
  assert.ok(Math.abs(s.distance - 2) < .001)
  assert.equal(step(s, 0), false)
  land(s)
  assert.equal(s.distance, 4)
  assert.equal(s.motion, null)
})

test('上桥时前高后低，下桥时前低后高，护送灯可补回', () => {
  const s = createGame('carry')
  travel(s, 40)
  const gate = carryRoad(s)[s.next]
  assert.deepEqual(gate.high, [false, true])
  lift(s, 0, true)
  lift(s, 1, false)
  pair(s)
  assert.equal(s.distance, 40)
  assert.equal(s.hearts, 2)
  assert.match(s.message, /后杠放低、前杠抬高/)
  assert.equal(step(s, 1), false)
  tick(s, 1.01)
  prepare(s)
  pair(s)
  assert.equal(lift(s, 0, true), false)
  land(s)
  assert.match(s.message, /通过上桥坡/)
  travel(s, 56)
  assert.equal(s.hearts, 3)
  assert.equal(s.cue, 'relit')
  assert.deepEqual(carryRoad(s)[s.next].high, [true, false])
  prepare(s)
  assert.deepEqual(s.high, [true, false])
  pair(s)
  land(s)
  assert.match(s.message, /通过下桥坡/)
})

test('安全落脚后点亮路灯，失败续走同条路线，成功再走换路线', () => {
  const s = createGame('carry')
  travel(s, 28)
  pair(s)
  tick(s, strideTime / 2)
  assert.equal(s.checkpoint, 0)
  land(s)
  assert.equal(s.checkpoint, 32)
  travel(s, 72)
  lift(s, 0, true)
  for (let i = 0; i < 3; i++) {
    pair(s)
    tick(s, 1.01)
  }
  assert.equal(s.result, 'failed')
  assert.equal(s.checkpoint, 68)
  assert.equal(step(s, 0), false)
  const resumed = createGame('carry', 1, s)
  assert.equal(resumed.route, s.route)
  assert.equal(resumed.checkpoint, 68)
  assert.equal(resumed.distance, 68)
  assert.equal(resumed.hearts, 3)
  assert.equal(carryRoad(resumed)[resumed.next].at, 74)
  assert.deepEqual(resumed.steps, [-1, -1])
  travel(resumed, 100)
  assert.equal(resumed.result, 'team')
  assert.equal(resumed.next, 7)
  const another = createGame('carry', 2, resumed)
  assert.notEqual(another.route, resumed.route)
  assert.equal(another.distance, 0)
  travel(another, 100)
  assert.equal(another.result, 'team')
})

test('练习搭档按自己的方向抬杠，能陪玩家走完两条路线', () => {
  for (const route of [0, 1]) {
    const s = createGame('carry', route), bot = { next: 0 }
    for (let i = 0; i < 3600 && s.result === null; i++) {
      const gate = carryRoad(s)[s.next]
      if (gate && gate.at - s.distance <= 9) lift(s, 0, gate.high[0])
      if (!s.motion && s.steps[0] < 0) step(s, 0)
      practicePartner(s, bot)
      tick(s, 1 / 60)
    }
    assert.equal(s.result, 'team')
    assert.equal(s.hearts, 3)
    assert.equal(s.bestStreak, 25)
  }
})
