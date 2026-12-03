import { carryRoad, carrySceneIndex, carryScenes, routeLength, strideFraction } from './carry.js'

const images = new Map()
const props = ['stones', 'arch', 'rise', 'lamp', 'bell', 'shrubs']
const troupe = ['rear-a', 'rear-b', 'front-a', 'front-b', 'coffin']
const seatInk = ['#a9e8fe', '#ffc1d4']
let reducedMotion

export function preloadCarryArt() {
  if (images.size) return
  for (const name of [carryScenes[0].art, ...troupe, ...props, ...carryScenes.slice(1).map(scene => scene.art)]) {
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

function groundSprite(c, name, x, y, height, flipped = false) {
  const image = art(name)
  if (!image) return
  const width = height * image.width / image.height
  c.save()
  c.translate(x, y)
  if (flipped) c.scale(-1, 1)
  c.drawImage(image, -width / 2, -height, width, height)
  c.restore()
}

function backdrop(c, scene, distance, w, h) {
  const image = art(scene.art)
  if (!image) return
  const scale = Math.max(w / image.width, h / image.height) * 1.045
  const width = image.width * scale, height = image.height * scale
  const pan = .24 + .50 * Math.min(1, Math.max(0, (distance - scene.at) / 32))
  c.drawImage(image, (w - width) * pan, (h - height) * .75, width, height)
}

function shadow(c, x, y, rx, ry) {
  c.fillStyle = '#17132660'
  c.beginPath()
  c.ellipse(x, y, rx, ry, 0, 0, Math.PI * 2)
  c.fill()
}

function footTag(c, x, y, index, seat, ready) {
  const text = 'P' + (index + 1) + (index === seat ? ' · 你' : '')
  c.font = 'bold 13px "Noto Sans CJK SC","PingFang SC",sans-serif'
  const width = Math.ceil(c.measureText(text).width) + 16
  c.fillStyle = ready ? '#304b42' : '#171d2be8'
  c.strokeStyle = ready ? '#d5eeaa' : seatInk[index]
  c.lineWidth = 1.2
  c.beginPath()
  c.roundRect(x - width / 2, y, width, 21, 5)
  c.fill()
  c.stroke()
  c.fillStyle = ready ? '#edffcb' : seatInk[index]
  c.textAlign = 'center'
  c.textBaseline = 'middle'
  c.fillText(text, x, y + 10.5)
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
  c.transform(1, 0, swing + crouch * .07, 1, 0, 0)
  c.drawImage(image, 0, cut, image.width, image.height - cut, -width / 2, 0, width, foot - waist)
  c.restore()
}

function drawLoad(c, a, b, swing) {
  const dx = b.handX - a.handX, dy = b.handY - a.handY, span = Math.hypot(dx, dy)
  c.save()
  c.translate((a.handX + b.handX) / 2, (a.handY + b.handY) / 2)
  c.rotate(Math.atan2(dy, dx))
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
    const width = span * .83, height = width * image.height / image.width
    c.translate(0, -.5)
    c.rotate(swing)
    c.drawImage(image, -width / 2, -height, width, height)
  }
  c.restore()
}

function rampHeight(footX, rampX, descending) {
  const along = (footX - rampX) * (descending ? -1 : 1)
  if (along <= -65 || along >= 91) return 0
  if (along > 60) {
    const u = (along - 60) / 31
    return 50 * (1 - u * u * (3 - 2 * u))
  }
  return (along + 65) * .4
}

function dust(c, poses, age, bump) {
  if (age < 0 || age > .38) return
  const u = age / .38
  c.save()
  c.fillStyle = bump ? '#ffd99b' : '#ead1a4'
  c.globalAlpha = (1 - u) * .8
  for (const pose of poses) {
    for (let i = 0; i < 4; i++) {
      const x = pose.x - 12 - i * 3 - u * (8 + i * 5)
      const y = pose.foot - 2 - Math.sin(u * Math.PI) * (3 + i * 2)
      c.fillRect(x, y, 3 - i % 2, 2 + i % 2)
    }
  }
  c.restore()
}

export function drawCarry(c, s, layout, seat) {
  preloadCarryArt()
  const { width: w, height: h, mobile } = layout, d = s.distance
  const calm = reducedMotion.matches, floor = h * .84, time = s.t
  const groundScale = mobile ? 18 : 23, rear = w * (mobile ? .18 : .23), front = w * (mobile ? .56 : .51)
  const middle = (rear + front) / 2, worldX = at => middle + (at - d) * groundScale
  const chapter = carrySceneIndex(d), scene = carryScenes[chapter]
  const age = time - s.cueAt, bump = s.cue === 'bump' && age < .4
  c.save()
  c.beginPath()
  c.rect(0, 0, w, h)
  c.clip()
  c.fillStyle = '#242d49'
  c.fillRect(0, 0, w, h)
  if (bump && !calm) c.translate(Math.sin(age * 64) * (1 - age / .4) * 2.5, 0)
  c.imageSmoothingEnabled = false
  const blend = art(scene.art) ? Math.min(1, (d - scene.at) / 4) : 0
  if (chapter && blend < 1) backdrop(c, carryScenes[chapter - 1], d, w, h)
  c.globalAlpha = chapter ? .08 + .92 * blend : 1
  backdrop(c, scene, d, w, h)
  c.globalAlpha = 1
  if (!art(scene.art) && !art(carryScenes[Math.max(0, chapter - 1)].art)) {
    c.fillStyle = '#e5d7bb'
    c.textAlign = 'center'
    c.font = '16px sans-serif'
    c.fillText('正在载入' + scene.name + '…', w / 2, h * .42)
  }
  if (!calm) {
    for (let i = 0; i < 12; i++) {
      const x = ((i * 137 + 83 - d * 1.4) % w + w) % w
      const y = h * (.33 + (i * 19 % 35) / 100) + Math.sin(time * .7 + i) * 3
      c.fillStyle = 'rgba(255,224,150,' + (.42 + .27 * Math.sin(time * 1.4 + i * 17)) + ')'
      c.fillRect(x, y, 2, 2)
    }
  }
  for (const post of carryScenes) {
    const x = worldX(post.at) - (post.at ? 14 : 115)
    if (x > -80 && x < w + 80) groundSprite(c, 'lamp', x, floor - 12, 110)
  }
  const road = carryRoad(s)
  for (const gate of road) {
    const x = worldX(gate.at)
    if (x < -150 || x > w + 150) continue
    if (gate.type === 'arch') groundSprite(c, 'arch', x, floor + 1, 160)
    else if (gate.type === 'stones') groundSprite(c, 'stones', x, floor + 1, 41)
    else groundSprite(c, 'rise', x, floor + 2, 55, gate.type === 'fall')
  }
  const destination = worldX(routeLength)
  if (destination < w + 140) groundSprite(c, 'bell', destination + 32, floor - 6, 170)
  const fraction = strideFraction(s), gait = s.motion ? Math.sin(fraction * Math.PI) : 0
  const beat = (s.stride % 2 ? 1 : -1) * gait
  const height = mobile ? 120 : 131
  const poses = [rear, front].map((center, i) => {
    const crouch = 1 - s.lift[i], x = center + (calm ? 0 : beat * 2)
    let terrain = 0
    for (const gate of road) {
      if (gate.type === 'rise' || gate.type === 'fall') {
        terrain = Math.max(terrain, rampHeight(x, worldX(gate.at), gate.type === 'fall'))
      }
    }
    const ground = floor - terrain
    const foot = ground - gait * (calm ? 1 : 4)
    const head = foot - height + crouch * 24
    return { x, foot, ground, head, height, crouch, lean: -.03 * crouch - beat * .018,
      swing: calm ? 0 : beat * .18, handX: x + height * .18, handY: head + height * .44 }
  })
  for (const pose of poses) shadow(c, pose.x, pose.ground + 1, 29 - gait * 3, 5)
  shadow(c, middle + 15, floor - 1, (front - rear) * .39, 5)
  drawLoad(c, poses[0], poses[1], calm ? 0 : beat * .012)
  poses.forEach((pose, i) => drawBearer(c, pose, i, Boolean((s.stride + (fraction > .5 ? 1 : 0)) % 2)))
  if (!calm) dust(c, poses, bump ? age : time - s.lastLanding, bump)
  for (const at of [19, 48, 81]) {
    const x = (worldX(at) - middle) * 1.12 + middle + 32
    if (x > -90 && x < w + 90) groundSprite(c, 'shrubs', x, h + 15, 48)
  }
  poses.forEach((pose, i) => footTag(c, pose.x, floor + 9, i, seat, s.steps[i] >= 0))
  c.restore()
}
