import { icon } from './icons.js'
import { bindStick, stick } from './gamepad.js'
import { huntAngle } from './hunt-map.js'

const active = ({ x, y }) => x !== 0 || y !== 0
const zero = { x: 0, y: 0 }
const bound = (n, lo, hi) => Math.max(lo, Math.min(hi, n))

export function padMarkup(id) {
  const action = (label, glyph, name) => `<button class="pad-trigger" data-stage="${name}">${icon(glyph)}<span>${label}</span></button>`
  if (id === 'carry') return [
    stick('carry-drive', '前进 / 后退', '↔', 'x'),
    stick('carry-lift', '抬高 / 放低', '↕', 'y')
  ]
  if (id === 'hunt') return [
    stick('hunt-walk', '移动', '✥'),
    stick('hunt-look', '转动视角', '◎') + action('操作', 'target', 'hunt-action')
  ]
  if (id === 'hockey') return [stick('arena-move', '移动球槌', '✥'), '']
  if (id === 'tops') return [stick('arena-move', '移动陀螺', '✥'), action('冲刺', 'bolt', 'dash')]
  if (id === 'pool') return [stick('pool-aim', '出杆方向', '◎'), stick('pool-stroke', '下拉蓄力', '↧', 'y')]
  return ['', '']
}

export function bindStagePads(root, run, emit, allowed) {
  const pads = new Map(), holds = new Map()
  let look = zero, lastFrame = 0, lastView, viewAt = 0, lastKeep = 0
  const select = name => root.querySelector('[data-stick=' + name + ']')
  function bind(name, options) {
    const node = select(name)
    if (node) pads.set(name, bindStick(node, options))
  }
  function hold(name, vector) {
    const id = run.id
    let event
    if (name === 'carry-drive') event = { type: 'drive', value: vector.x }
    if (name === 'hunt-walk') event = { type: 'walk', x: vector.x, y: vector.y }
    if (name === 'arena-move') event = { type: 'keys', x: vector.x, y: vector.y }
    if (!event) return
    if (active(vector)) holds.set(name, event)
    else holds.delete(name)
    if (allowed()) emit(event)
    if (id === 'carry' || id === 'hunt') lastKeep = performance.now()
  }
  bind('carry-drive', { axis: 'x', move: vector => hold('carry-drive', vector) })
  bind('carry-lift', {
    axis: 'y', retained: true, initial: { x: 0, y: 1 - 2 * (run.state.height?.[run.seat] ?? .44) },
    move: vector => lift((1 - vector.y) / 2)
  })
  bind('hunt-walk', { move: vector => hold('hunt-walk', vector) })
  bind('hunt-look', { move: vector => { look = vector } })
  bind('arena-move', { move: vector => hold('arena-move', vector) })
  bind('pool-aim', {
    move: vector => {
      if (!active(vector) || !allowed('pool')) return
      run.aim = Math.atan2(vector.y, vector.x)
      emit({ type: 'aim', angle: run.aim })
    }
  })
  bind('pool-stroke', {
    axis: 'y',
    move: ({ y }) => {
      if (allowed('pool')) run.power = Math.max(0, y)
      root.style.setProperty('--stroke-power', Math.max(0, y) * 100 + '%')
    },
    release: ({ y }, commit) => {
      root.style.setProperty('--stroke-power', '0%')
      if (!commit || y < .1 || !allowed('pool')) return
      run.power = y
      emit({ type: 'shoot', angle: run.aim ?? run.state.aim, power: y })
    }
  })

  function lift(value) {
    if (allowed()) emit({ type: 'height', value })
  }
  function setLift(value) {
    pads.get('carry-lift')?.set({ x: 0, y: 1 - value * 2 })
    lift(value)
  }
  function setDrive(name, x, y = 0) {
    const vector = { x, y }
    pads.get(name)?.set(vector)
    hold(name, vector)
  }
  function cameraAim(dx, dy) {
    const base = run.localView ?? run.state.camera
    if (!base || !allowed('hunt')) return
    run.localView = { angle: huntAngle(base.angle + dx), pitch: bound(base.pitch + dy, -.62, .62) }
  }
  function flushView(now = performance.now()) {
    if (!run.localView || run.localView === lastView || !allowed('hunt')) return
    lastView = run.localView
    viewAt = now
    emit({ type: 'view', x: lastView.angle, y: lastView.pitch })
  }
  function update(now) {
    const dt = lastFrame ? Math.min(.055, Math.max(0, (now - lastFrame) / 1000)) : 0
    lastFrame = now
    if (!allowed()) return
    if (now - lastKeep > 145 && (run.id === 'carry' || run.id === 'hunt')) {
      for (const event of holds.values()) emit(event)
      lastKeep = now
    }
    if (run.id === 'hunt') {
      if (active(look)) cameraAim(look.x * 2.75 * dt, -look.y * 1.65 * dt)
      if (now - viewAt > 37) flushView(now)
    }
  }
  function stop() {
    for (const pad of pads.values()) pad.stop()
    holds.clear()
    look = zero
    lastFrame = 0
  }
  return {
    update, stop, setDrive, setLift, cameraAim, flushView,
    setLook: vector => { look = vector; pads.get('hunt-look')?.set(vector) }
  }
}
