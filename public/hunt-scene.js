import { eyeLevel, huntDirection, huntMap, propTypes, tile, wallHeight, wallRay } from './hunt-map.js'

const assets = new Map()
const textures = new Map()
let floorCanvas, floorPixels, floorContext, reducedMotion

export function preloadHuntArt() {
  if (assets.size) return
  for (const type of Object.keys(propTypes)) {
    const image = new Image()
    image.src = '/art/hunt/' + type + '.webp'
    assets.set(type, image)
  }
  reducedMotion = matchMedia('(prefers-reduced-motion: reduce)')
}

function surface(kind) {
  if (textures.has(kind)) return textures.get(kind)
  const canvas = document.createElement('canvas')
  canvas.width = canvas.height = 64
  const c = canvas.getContext('2d')
  const colors = kind === '1' ? ['#63504d','#685653','#745952'] :
    kind === '2' ? ['#466164','#526e69','#55756e'] : ['#57445d','#634c64','#705269']
  c.fillStyle = colors[0]
  c.fillRect(0, 0, 64, 64)
  if (kind === '1') {
    for (let x = 0; x < 64; x += 16) {
      c.fillStyle = colors[(x / 16 + 1) % 3]
      c.fillRect(x + 1, 0, 14, 64)
      c.fillStyle = '#362e3b'
      c.fillRect(x, 0, 1, 64)
      c.fillStyle = '#ad817240'
      c.fillRect(x + 2, 0, 1, 64)
    }
  } else {
    for (let y = 0; y < 64; y += 12) {
      for (let x = -16; x < 64; x += 24) {
        const gap = y % 24 ? 8 : 0
        c.fillStyle = colors[Math.abs((y / 12 + (x + 16) / 24) % 3)]
        c.fillRect(x + gap, y + 1, 23, 11)
        c.fillStyle = '#9ca5a640'
        c.fillRect(x + gap, y + 1, 22, 1)
      }
    }
  }
  for (let i = 0; i < 170; i++) {
    c.fillStyle = i % 2 ? '#f9d8b21d' : '#10142628'
    c.fillRect((i * 39 + i * i * 7) % 64, (41 * i + i * i) % 64, 1 + i % 3, 1)
  }
  c.fillStyle = '#241e2f'
  c.fillRect(0, 53, 64, 11)
  c.fillStyle = '#b6866880'
  c.fillRect(0, 53, 64, 2)
  c.fillStyle = '#25242a'
  c.fillRect(0, 0, 64, 3)
  textures.set(kind, canvas)
  return canvas
}

function floor(c, w, h, camera, forward, focal, horizon) {
  const fw = Math.ceil(w / 2), fh = Math.ceil(h / 2)
  if (!floorCanvas) {
    floorCanvas = document.createElement('canvas')
    floorContext = floorCanvas.getContext('2d')
  }
  if (!floorPixels || floorCanvas.width !== fw || floorCanvas.height !== fh) {
    floorCanvas.width = fw
    floorCanvas.height = fh
    floorPixels = floorContext.createImageData(fw, fh)
  }
  const data = floorPixels.data
  let offset = 0
  for (let row = 0; row < fh; row++) {
    const delta = row * 2 - horizon
    const ceiling = delta < 0
    const depth = Math.min(1480, (ceiling ? wallHeight - eyeLevel : eyeLevel) * focal / Math.max(1, Math.abs(delta)))
    const step = 2 * depth / focal
    let x = camera.x + forward.x * depth + forward.y * step * fw / 2
    let y = camera.y + forward.y * depth - forward.x * step * fw / 2
    const shade = Math.max(.16, .91 - depth * .00107)
    const stepX = -forward.y * step, stepY = forward.x * step
    for (let col = 0; col < fw; col++) {
      const tx = x | 0, ty = y | 0
      const seam = (tx & 31) < 2 || (ty & 31) < 2
      const tileTone = ((tx >> 5) * 13 ^ (ty >> 5) * 5) & 7
      const fleck = ((tx * 23 ^ ty * 13) & 7) - 2
      const light = (seam ? 37 : 56 + tileTone * 2 + fleck) * shade
      data[offset++] = ceiling ? light * .65 + 5 : light * 1.17 + 8
      data[offset++] = ceiling ? light * .73 + 6 : light * .96 + 6
      data[offset++] = ceiling ? light * .96 + 13 : light * 1.05 + 10
      data[offset++] = 255
      x += stepX
      y += stepY
    }
  }
  floorContext.putImageData(floorPixels, 0, 0)
  c.drawImage(floorCanvas, 0, 0, w, h)
}

function project(camera, forward, focal, horizon, w, x, y, z) {
  const dx = x - camera.x, dy = y - camera.y
  const depth = forward.x * dx + forward.y * dy
  if (depth < 5) return null
  const size = focal / depth
  return { x: w / 2 + (forward.x * dy - forward.y * dx) * size, y: horizon + (eyeLevel - z) * size, depth, size }
}

function props(c, s, camera, forward, focal, horizon, w, depthBuffer) {
  const subjects = []
  for (const item of s.items) {
    const p = project(camera, forward, focal, horizon, w, item.x, item.y, 0), type = propTypes[item.type]
    if (!p) continue
    const span = type.radius * p.size, tall = type.height * p.size
    if (p.x + span > 0 && p.x - span < w) subjects.push({ ...p, span, tall, item, type })
  }
  subjects.sort((a, b) => b.depth - a.depth)
  for (const p of subjects) {
    const image = assets.get(p.item.type)
    const left = p.x - p.span, top = p.y - p.tall, wide = p.span * 2
    const backdrop = Math.min(.63, p.depth / 860)
    c.filter = 'brightness(' + (1 - backdrop) + ')'
    let start = Math.max(0, Math.floor(left))
    const stop = Math.min(w, Math.ceil(left + wide))
    while (start < stop) {
      while (start < stop && p.depth > depthBuffer[start] + 2) start++
      if (start >= stop) break
      let end = start
      while (end < stop && p.depth <= depthBuffer[end] + 2) end++
      c.save()
      c.beginPath()
      c.rect(start, top, end - start, p.tall + 1)
      c.clip()
      if (image?.complete && image.naturalWidth) c.drawImage(image, left, top, wide, p.tall)
      else {
        c.fillStyle = p.type.color
        c.fillRect(left, top, wide, p.tall)
      }
      c.restore()
      start = end
    }
    c.filter = 'none'
  }
}

function minimap(c, p, w, h) {
  const size = w < 350 ? 3 : 4, x = 11, y = h - huntMap.length * size - 11
  c.fillStyle = '#111522c7'
  c.fillRect(x - 4, y - 4, huntMap[0].length * size + 8, huntMap.length * size + 8)
  for (const [row, tiles] of huntMap.entries()) {
    for (let col = 0; col < tiles.length; col++) {
      c.fillStyle = tiles[col] === '.' ? '#5da2a465' : '#202d3c'
      c.fillRect(x + col * size, y + row * size, size - .35, size - .35)
    }
  }
  const dx = x + p.x * size / tile, dy = y + p.y * size / tile
  c.strokeStyle = '#ffca8f'
  c.lineWidth = 2
  c.beginPath()
  c.moveTo(dx, dy)
  c.lineTo(dx + Math.cos(p.angle) * 6, dy + Math.sin(p.angle) * 6)
  c.stroke()
  c.fillStyle = '#fff2c6'
  c.fillRect(dx - 1.5, dy - 1.5, 3, 3)
}

function toyScanner(c, w, h, jolt, bob, shot) {
  c.save()
  c.translate(w * .71, h + 7 * jolt + bob)
  c.rotate(.16 + jolt * .045)
  c.fillStyle = '#171b2e'
  c.beginPath()
  c.roundRect(-5, -37, 60, 62, 11)
  c.fill()
  c.fillStyle = '#955848'
  c.fillRect(20, -31, 26, 58)
  c.fillStyle = '#342d43'
  c.fillRect(24, -50, 27, 61)
  c.fillStyle = '#e39057'
  c.beginPath()
  c.roundRect(-12, -57, 71, 40, 9)
  c.fill()
  c.fillStyle = '#ffca70'
  c.fillRect(-9, -49, 60, 8)
  c.fillStyle = '#514659'
  c.beginPath()
  c.roundRect(-24, -57, 23, 35, 6)
  c.fill()
  c.fillStyle = shot ? '#ffeda7' : '#97e4c8'
  c.fillRect(-22, -53, 5, 26)
  c.fillRect(18, -51, 5, 11)
  c.fillRect(28, -51, 5, 11)
  c.restore()
}

function shotParticles(c, s, camera, forward, focal, horizon, w, depths) {
  const age = s.t - s.cueAt
  if (!s.effect || age < 0 || age > .49) return
  const p = project(camera, forward, focal, horizon, w, s.effect.x, s.effect.y, s.effect.z)
  if (!p || p.x < 0 || p.x >= w || p.depth > depths[Math.floor(p.x)] + 6) return
  c.save()
  c.globalAlpha = 1 - age * 1.9
  for (let i = 0; i < 13; i++) {
    const spread = (3 + 5 * age) * Math.min(7, p.size)
    const x = p.x + Math.cos(i * 2.24) * spread * age * (2 + i % 4)
    const y = p.y + Math.sin(i * 2.24) * spread * age * (2 + i % 4) + age * age * 90
    c.fillStyle = i % 3 === 0 || !s.effect.type ? '#ffe695' : propTypes[s.effect.type].color
    c.fillRect(x, y, 2 + i % 2, 2 + i % 2)
  }
  c.restore()
}

function closedGate(c, w, h, left) {
  c.fillStyle = '#171725'
  c.fillRect(0, 0, w, h)
  const glow = c.createRadialGradient(w / 2, h * .4, 0, w / 2, h * .4, w * .58)
  glow.addColorStop(0, '#534044')
  glow.addColorStop(1, '#111421')
  c.fillStyle = glow
  c.fillRect(0, 0, w, h)
  c.fillStyle = '#2c2533'
  for (let x = w * .28; x < w * .72; x += 7) c.fillRect(x, h * .19, 2, h * .65)
  c.fillStyle = '#45373e'
  c.fillRect(w * .24, h * .17, w * .52, 6)
  c.fillRect(w * .24, h * .82, w * .52, 6)
  c.textAlign = 'center'
  c.fillStyle = '#ffcd8f'
  c.font = '750 39px monospace'
  c.fillText(String(left).padStart(2, '0'), w / 2, h * .48)
  c.font = '600 14px sans-serif'
  c.fillText('搭档正在躲藏', w / 2, h * .62)
}

export function drawHunt(c, s, { width: w, height: h }, seat) {
  preloadHuntArt()
  if (!s.camera) {
    closedGate(c, w, h, Math.max(0, Math.ceil(s.until - s.t)))
    return
  }
  const camera = s.camera, forward = huntDirection(camera.angle), focal = w * .61
  const moving = Math.min(1, Math.hypot(camera.vx, camera.vy) / 95)
  const bob = reducedMotion.matches ? 0 : Math.sin(camera.gait * .084) * moving * 2
  const horizon = h / 2 + Math.tan(camera.pitch) * focal + bob
  c.save()
  c.beginPath()
  c.rect(0, 0, w, h)
  c.clip()
  c.imageSmoothingEnabled = false
  floor(c, w, h, camera, forward, focal, horizon)
  const depths = new Float32Array(w)
  for (let x = 0; x < w; x++) {
    const offset = (x - w / 2) / focal
    const ray = wallRay(camera.x, camera.y, forward.x - forward.y * offset, forward.y + forward.x * offset)
    const depth = Math.max(2, ray.distance), scale = focal / depth
    const bottom = horizon + eyeLevel * scale, top = bottom - wallHeight * scale
    c.globalAlpha = 1
    c.drawImage(surface(ray.kind), Math.min(63, Math.floor(ray.u * 64)), 0, 1, 64, x, top, 1.1, bottom - top)
    c.fillStyle = '#141a27'
    c.globalAlpha = Math.min(.79, .095 + depth / 1050 + ray.side * .10)
    c.fillRect(x, top, 1.1, bottom - top)
    depths[x] = depth
  }
  c.globalAlpha = 1
  props(c, s, camera, forward, focal, horizon, w, depths)
  shotParticles(c, s, camera, forward, focal, horizon, w, depths)
  const vignette = c.createRadialGradient(w * .5, h * .52, w * .11, w / 2, h / 2, Math.hypot(w, h) * .58)
  vignette.addColorStop(0, '#00000000')
  vignette.addColorStop(1, camera.guise ? '#22103be8' : '#070e1cde')
  c.fillStyle = vignette
  c.fillRect(0, 0, w, h)
  const seeking = s.hider !== seat
  if (seeking) {
    const shot = Math.max(0, (s.cooldown - s.t) / .43)
    toyScanner(c, w, h, reducedMotion.matches ? 0 : shot, bob, shot > .73)
  }
  minimap(c, camera, w, h)
  c.strokeStyle = s.copy ? '#c7f3a5' : '#ffe9b4'
  c.lineWidth = 1
  c.beginPath()
  c.moveTo(w / 2 - 7, h / 2)
  c.lineTo(w / 2 - 2, h / 2)
  c.moveTo(w / 2 + 2, h / 2)
  c.lineTo(w / 2 + 7, h / 2)
  c.moveTo(w / 2, h / 2 - 7)
  c.lineTo(w / 2, h / 2 - 2)
  c.moveTo(w / 2, h / 2 + 2)
  c.lineTo(w / 2, h / 2 + 7)
  c.stroke()
  c.restore()
}
