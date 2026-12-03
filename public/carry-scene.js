import { carryGround, carryLevel, carryLevels, carrySupply, carrySupplyRadius } from './carry.js'

const images = new Map()
const cast = ['rear-a', 'rear-b', 'front-a', 'front-b', 'coffin', 'stones', 'arch', 'rise', 'lamp', 'bell', 'shrubs', 'supply', 'bier']
const seatInk = ['#a9e8fe', '#ffc1d4']
let reducedMotion

export function preloadCarryArt() {
  if (images.size) return
  for (const name of ['grove', ...cast, ...carryLevels.slice(1).map(level => level.art)]) {
    const image = new Image()
    image.src = '/art/carry/' + name + '.webp'
    images.set(name, image)
  }
  reducedMotion = matchMedia('(prefers-reduced-motion: reduce)')
}

function art(name) {
  const image = images.get(name)
  return image?.complete && image.naturalWidth ? image : null
}

function sprite(c, name, x, y, height, flipped = false) {
  const image = art(name)
  if (!image) return
  const width = height * image.width / image.height
  c.save()
  c.translate(x, y)
  if (flipped) c.scale(-1, 1)
  c.drawImage(image, -width / 2, -height, width, height)
  c.restore()
}

function scenery(c, image, distance, w, h, floorAt) {
  if (!image) return
  const scale = Math.max(w / image.width, h / image.height) * 1.095
  const width = image.width * scale, height = image.height * scale
  c.drawImage(image, (w - width) * (.28 + .012 * distance), (h - height) * .75, width, height)
  c.save()
  c.beginPath()
  c.moveTo(0, h)
  for (let x = 0; x <= w + 16; x += 16) c.lineTo(x, floorAt(x) - 14)
  c.lineTo(w, h)
  c.closePath()
  c.clip()
  const offset = distance * 26 % width
  const source = Math.round(image.height * .82), band = image.height - source
  for (let x = -offset; x < w; x += width) c.drawImage(image, 0, source, image.width, band, x, h * .69, width, h * .32)
  c.fillStyle = '#15122531'
  c.fillRect(0, h * .69, w, h * .32)
  c.restore()
}

function shadow(c, x, y, rx, ry) {
  c.fillStyle = '#17132666'
  c.beginPath()
  c.ellipse(x, y, rx, ry, 0, 0, Math.PI * 2)
  c.fill()
}

function playerTag(c, pose, i, local) {
  const name = local ? (i ? '你 · 前杠' : '你 · 后杠') : (i ? 'P2' : 'P1')
  c.font = 'bold 13px "Noto Sans CJK SC","PingFang SC",sans-serif'
  const width = Math.ceil(c.measureText(name).width) + 16
  c.fillStyle = '#141b28ec'
  c.strokeStyle = seatInk[i]
  c.lineWidth = local ? 1.6 : 1
  c.beginPath()
  c.roundRect(pose.x - width / 2, pose.ground + 10, width, 22, 5)
  c.fill()
  c.stroke()
  c.fillStyle = seatInk[i]
  c.textAlign = 'center'
  c.textBaseline = 'middle'
  c.fillText(name, pose.x, pose.ground + 21)
}

function drawBearer(c, pose, index, secondFrame) {
  const name = index ? 'front-' : 'rear-'
  const image = art(name + (secondFrame ? 'b' : 'a')) ?? art(name + 'a')
  if (!image) return
  const { x, foot, head, height, crouch, lean, swing } = pose
  const width = height * image.width / image.height
  const cut = Math.round(image.height * .57)
  const upper = height * cut / image.height, waist = head + upper
  c.save()
  c.translate(x, waist)
  c.transform(1, 0, lean, 1, 0, 0)
  c.drawImage(image, 0, 0, image.width, cut, -width / 2, -upper, width, upper + .5)
  c.restore()
  c.save()
  c.translate(x, waist)
  c.transform(1, 0, swing + crouch * .12, 1, 0, 0)
  c.drawImage(image, 0, cut, image.width, image.height - cut, -width / 2, 0, width, foot - waist)
  c.restore()
}

function drawLoad(c, a, b, sway, dock, lowering) {
  const span = Math.hypot(b.handX - a.handX, b.handY - a.handY)
  c.save()
  const x = (a.handX + b.handX) / 2, y = (a.handY + b.handY) / 2
  c.translate(x + (dock.x - x) * lowering, y + (dock.y - y) * lowering)
  c.rotate(Math.atan2(b.handY - a.handY, b.handX - a.handX) * (1 - lowering))
  c.fillStyle = '#352124'
  c.fillRect(-span / 2 - 13, -2, span + 26, 7)
  c.fillStyle = '#c79356'
  c.fillRect(-span / 2 - 13, -2, span + 26, 2.5)
  for (const side of [-1, 1]) {
    c.fillStyle = '#f2c578'
    c.fillRect(side * (span / 2 + 9) - 2, -3, 4, 8)
  }
  const image = art('coffin')
  if (image) {
    const width = span * .85, height = width * image.height / image.width
    c.rotate(sway * .045 * (1 - lowering))
    c.drawImage(image, -width / 2, -height, width, height)
  }
  c.restore()
}

function platform(c, x, floor) {
  if (art('bier')) {
    sprite(c, 'bier', x, floor + 3, 64)
    return
  }
  c.fillStyle = '#3e3040'
  c.fillRect(x - 68, floor - 47, 136, 49)
  c.fillStyle = '#997462'
  c.fillRect(x - 77, floor - 50, 154, 10)
  c.fillStyle = '#b89170'
  c.fillRect(x - 77, floor - 51, 154, 3)
  c.fillStyle = '#564153'
  c.fillRect(x - 68, floor - 13, 136, 10)
  for (let i = -2; i <= 2; i++) {
    c.fillStyle = '#674d55'
    c.fillRect(x + i * 25 - 9, floor - 30, 18, 10)
  }
}

function drawSupply(c, s, x, y, scale, calm) {
  const supply = carrySupply(s), active = !supply.claimed && supply.near
  c.save()
  c.globalAlpha = supply.claimed ? .52 : 1
  c.strokeStyle = active ? '#c8ffed' : '#8be5cd91'
  c.lineWidth = active ? 2 : 1
  c.beginPath()
  c.ellipse(x, y - 2, carrySupplyRadius * scale, 8, 0, 0, Math.PI * 2)
  c.stroke()
  if (art('supply')) sprite(c, 'supply', x, y - 5, 69)
  else {
    c.fillStyle = '#a2f4d0'
    c.fillRect(x - 7, y - 44, 14, 19)
    c.fillStyle = '#778e91'
    c.fillRect(x - 3, y - 25, 6, 20)
  }
  const badgeY = y - 88 - (!calm && active ? Math.sin(s.t * 5) * 2 : 0)
  c.fillStyle = '#182633f4'
  c.beginPath()
  c.arc(x, badgeY, 10, 0, 2 * Math.PI)
  c.fill()
  c.stroke()
  if (supply.progress > 0 && !supply.claimed) {
    c.lineWidth = 3
    c.strokeStyle = '#afffe1'
    c.beginPath()
    c.arc(x, badgeY, 10, -Math.PI / 2, -Math.PI / 2 + supply.progress * 2 * Math.PI)
    c.stroke()
  }
  c.font = 'bold 12px "Noto Sans CJK SC","PingFang SC",sans-serif'
  c.fillStyle = '#b4ffe5'
  c.textAlign = 'center'
  c.textBaseline = 'middle'
  c.fillText(supply.claimed ? '✓' : '+', x, badgeY + .5)
  c.restore()
}

export function drawCarry(c, s, layout, seat) {
  preloadCarryArt()
  const { width: w, height: h, mobile } = layout, distance = s.distance, level = carryLevel(s)
  const calm = reducedMotion.matches, floor = h * .83
  const scale = mobile ? 28 : 34, center = w * (mobile ? .43 : .44), span = 2.7
  const worldX = meter => center + (meter - distance) * scale
  const floorAt = x => floor - carryGround(s, (x - center) / scale + distance) * 17
  const age = s.t - s.cueAt, bump = s.cue === 'bump' && age < .44
  c.save()
  c.beginPath()
  c.rect(0, 0, w, h)
  c.clip()
  c.fillStyle = '#242d49'
  c.fillRect(0, 0, w, h)
  if (bump && !calm) c.translate(Math.sin(age * 52) * (1 - age / .44) * 5, 0)
  c.imageSmoothingEnabled = false
  scenery(c, art(level.art), distance, w, h, floorAt)
  if (!calm) {
    for (let i = 0; i < 11; i++) {
      const x = ((i * 137 + 83 - distance * 2) % w + w) % w
      const y = h * (.34 + (i * 19 % 34) / 100) + Math.sin(s.t * .7 + i) * 3
      c.fillStyle = 'rgba(255,224,150,' + (.48 + .25 * Math.sin(s.t * 1.4 + i * 17)) + ')'
      c.fillRect(x, y, 2, 2)
    }
  }
  for (const meter of [0, level.checkpoint, level.length]) {
    const x = worldX(meter) + (meter === level.length && level.landing ? 118 : -30)
    if (x > -120 && x < w + 120) sprite(c, meter === level.length && level.landing ? 'bell' : 'lamp', x, floorAt(x) - 11, 115)
  }
  for (const gate of level.gates) {
    const x = worldX(gate.at)
    if (x < -148 || x > w + 148) continue
    if (gate.type === 'rise' || gate.type === 'fall') {
      sprite(c, gate.art, x + (gate.type === 'rise' ? 10 : -10), floorAt(x) + 14, 41, gate.type === 'fall')
    } else {
      sprite(c, gate.art, x, floorAt(x) + 2, gate.type === 'arch' ? 164 : 38)
    }
  }
  const end = worldX(level.length)
  const dock = { x: end + 21, y: floorAt(end) - 45 }
  if (level.landing && end < w + 85) platform(c, dock.x, floorAt(end))
  const aid = worldX(level.supply)
  if (aid > -80 && aid < w + 80) drawSupply(c, s, aid, floorAt(aid), scale, calm)
  const wave = s.stride * 2.54, swing = Math.sin(wave) * Math.min(1, Math.abs(s.speed) * .44)
  const height = mobile ? 115 : 136
  const poses = [-span, span].map((delta, i) => {
    const x = worldX(distance + delta) + s.throttle[i] * s.strain * (i ? 5 : -5)
    const crouch = 1 - s.lift[i], ground = floorAt(x)
    const gait = calm ? 0 : swing * (i ? -1 : 1)
    const foot = ground - Math.abs(gait) * 4
    const head = foot - height + crouch * 36 + (bump && !calm ? Math.sin(age * 27) * 4 : 0)
    return {
      x, foot, head, ground, height, crouch, lean: -.055 * crouch - s.sway * .04,
      swing: gait * .27, handX: x + height * .17, handY: head + height * .44
    }
  })
  for (const pose of poses) shadow(c, pose.x, pose.ground + 2, 30, 5)
  drawLoad(c, poses[0], poses[1], calm ? 0 : s.sway, dock, level.landing ? s.settled : 0)
  poses.forEach((pose, i) => drawBearer(c, pose, i, Math.sin(wave) * (i ? -1 : 1) > 0))
  if (!calm && (bump || Math.abs(swing) > .62)) {
    c.fillStyle = bump ? '#ffce91c9' : '#e8c8a467'
    for (const pose of poses) {
      for (let i = 0; i < 5; i++) c.fillRect(pose.x - 23 - i * 4 + (bump ? -age * 45 : 0), pose.ground - 4 - ((i * 13) % 8), 3, 2)
    }
  }
  for (const meter of [8, 19, 34, 43]) {
    const x = worldX(meter) + 24
    if (x > -72 && x < w + 72) sprite(c, 'shrubs', x, h + 13, 45)
  }
  poses.forEach((pose, i) => playerTag(c, pose, i, i === seat))
  c.restore()
}
