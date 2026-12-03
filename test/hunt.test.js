import test from 'node:test'
import assert from 'node:assert/strict'
import { applyInput, createGame, tick } from '../public/engine.js'
import { huntView, huntCharges, hideSeconds, seekSeconds } from '../public/hunt.js'
import { huntSight, propTypes, tile } from '../public/hunt-map.js'

const act = (s, seat) => applyInput(s, seat, { type: 'hunt-action' })

test('躲藏期只开放给躲藏者，能复制道具并解除，搜寻者视野不给出隔墙坐标', () => {
  const s = createGame('hunt')
  const [hider, seeker] = s.people
  assert.equal(applyInput(s, 1, { type: 'walk', x: 0, y: -1 }), false)
  assert.equal(huntView(s, 1).camera, null)
  assert.deepEqual(huntView(s, 1).items, [])
  assert.equal(huntView(s, 0).copy, 'crate')
  assert.equal(act(s, 0), true)
  assert.equal(hider.guise, 'crate')
  assert.equal(huntView(s, 1).cue, '')
  assert.equal(act(s, 0), true)
  assert.equal(hider.guise, null)
  tick(s, hideSeconds)
  assert.equal(s.stage, 'seek')
  seeker.x = 6.4 * tile
  seeker.y = 5.3 * tile
  seeker.angle = Math.PI / 2
  assert.equal(huntSight(seeker, hider), false)
  assert.ok(!huntView(s, 1).items.some(item => item.x === hider.x && item.y === hider.y))
  assert.equal(huntView(s, 1).people, undefined)
})

test('实体墙和道具会阻挡，击碎普通道具消耗能量，击中隐藏玩家获胜', () => {
  const s = createGame('hunt')
  tick(s, hideSeconds)
  const [hider, seeker] = s.people
  const prop = { id: 0, type: 'crate', x: 3 * tile, y: 7.5 * tile }
  s.props = [prop]
  Object.assign(seeker, { x: 1.5 * tile, y: prop.y, angle: 0, pitch: -.055 })
  Object.assign(hider, { x: 4 * tile, y: prop.y, guise: 'crate' })
  const seen = huntView(s, 1)
  assert.deepEqual(seen.items.map(item => item.type), ['crate','crate'])
  assert.deepEqual(Object.keys(seen.items[1]).sort(), ['type','x','y'])
  assert.equal(act(s, 1), true)
  assert.equal(s.charges, huntCharges - 1)
  assert.equal(prop.broken, true)
  assert.equal(s.result, null)
  assert.equal(act(s, 1), false)
  tick(s, .5)
  assert.equal(act(s, 1), true)
  assert.equal(s.result, 1)
  assert.equal(s.cue, 'found')
  const swapped = createGame('hunt', 1, s)
  assert.equal(swapped.hider, 1)
  assert.deepEqual(swapped.score, [0, 1])
  assert.equal(swapped.props.every(item => !item.broken), true)
})

test('移动会被墙体挡住并在控制失联后停止，躲藏者撑到计时结束获胜', () => {
  const s = createGame('hunt')
  const hider = s.people[0]
  Object.assign(hider, { x: 2.5 * tile, y: 1.52 * tile, angle: -Math.PI / 2 })
  s.props = []
  for (let i = 0; i < 60; i++) {
    applyInput(s, 0, { type: 'walk', x: 0, y: -1 })
    tick(s, 1 / 60)
  }
  assert.ok(hider.y >= tile + propTypes.hider.radius - .001)
  applyInput(s, 0, { type: 'walk', x: 1, y: 0 })
  for (let i = 0; i < 70; i++) tick(s, 1 / 60)
  assert.equal(hider.vx, 0)
  tick(s, hideSeconds)
  tick(s, seekSeconds)
  assert.equal(s.result, 0)
  assert.equal(s.cue, 'time')
})
