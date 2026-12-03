import { applyInput, clamp, pockets } from './engine.js'
import { patterns } from './games.js'
import { carryLevel } from './carry.js'

export function practicePartner(s, bot) {
  if (s.t < bot.next || s.result !== null) return
  bot.next = s.t + 0.10
  if (s.id === 'hockey') {
    const b = s.puck, p = s.pads[1]
    const attack = b.x > 415 && b.vx > -160
    const behind = p.x < b.x - 4
    const x = attack ? b.x + (behind ? 48 : -19) : 674
    const y = attack ? b.y + (behind ? (b.y < 220 ? 46 : -46) : 0) : 220 + (b.y - 220) * 0.66
    applyInput(s, 1, { type: 'target', x: p.x + clamp(x - p.x, -44, 44), y: p.y + clamp(y - p.y, -44, 44) })
  } else if (s.id === 'tops') {
    const p = s.tops[1], q = s.tops[0]
    const nearEdge = Math.hypot(p.x - 400, p.y - 220) > 125
    applyInput(s, 1, { type: 'target', x: nearEdge ? 400 : q.x, y: nearEdge ? 220 : q.y })
    if (!nearEdge && Math.hypot(p.x - q.x, p.y - q.y) < 105 && Math.sin(s.t * 2.1) > 0.2) applyInput(s, 1, { type: 'dash' })
  } else if (s.id === 'pool' && !s.moving && s.turn === 1) {
    if (!bot.aimAt) { bot.aimAt = s.t + 0.9; return }
    const cue = s.balls[0]
    let best = null
    for (const b of s.balls.slice(1).filter(b => !b.down)) {
      for (const [x,y] of pockets) {
        const d = Math.hypot(x - b.x, y - b.y) || 1
        const tx = b.x - 26 * (x - b.x) / d, ty = b.y - 26 * (y - b.y) / d
        const angle = Math.atan2(ty - cue.y, tx - cue.x)
        const alignment = Math.cos(angle - Math.atan2(y - b.y, x - b.x))
        const cost = d + Math.hypot(tx - cue.x, ty - cue.y) + (1 - alignment) * 900
        if (!best || cost < best.cost) best = { angle, cost }
      }
    }
    if (!best) return
    applyInput(s, 1, { type: 'aim', angle: best.angle })
    if (s.t >= bot.aimAt) { applyInput(s, 1, { type: 'shoot', angle: best.angle, power: 0.67 }); bot.aimAt = 0 }
  } else if (s.id === 'beads' && s.placed[0] > s.placed[1]) {
    const target = patterns[s.pattern].cells
    const i = target.findLastIndex((color, index) => color && s.cells[index] !== color)
    if (i >= 0) applyInput(s, 1, { type: 'bead', index: i, color: target[i] })
    bot.next = s.t + 0.8
  } else if (s.id === 'carry') {
    const level = carryLevel(s)
    const gate = level.gates[s.next]
    const lift = gate && gate.at - s.distance < 8 ? gate.lift[1] : s.distance > level.length - 2 && level.landing ? 0 : .44
    applyInput(s, 1, { type: 'height', value: lift })
    applyInput(s, 1, { type: 'drive', value: s.throttle[0] })
  }
}
