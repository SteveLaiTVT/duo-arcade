export const frames = {
  straw: {
    name: '草帽田园', motif: 'wheat', color: '#92643f', trim: '#bf9963', ink: '#523e27',
    paper: '#eddbb9', paperLight: '#fff7e1', art: '#f0dfb5', artLight: '#fff5da',
    partner: { color: '#5c6e43', trim: '#8e9d6d', ink: '#3e4d33',
      paper: '#d4debf', paperLight: '#f1f4df', art: '#dce7c4', artLight: '#f1f5dd' }
  },
  arcade: {
    name: '街机霓虹', motif: 'stars', color: '#c9f989', trim: '#8b72b3', ink: '#f5eaff',
    paper: '#2a2140', paperLight: '#483261', art: '#b6a2cf', artLight: '#e0ceee',
    partner: { color: '#a8eedc', trim: '#558b91', paper: '#233441', paperLight: '#30525d', art: '#a5cacf', artLight: '#dbefeb' }
  },
  journal: {
    name: '草莓手账', motif: 'hearts', color: '#a54d68', trim: '#c9839a', ink: '#69354d',
    paper: '#f3cfdb', paperLight: '#fff1f3', art: '#f3d7de', artLight: '#fff5f3',
    partner: { color: '#9a5f42', trim: '#d59274', paper: '#f1d2bd', paperLight: '#fff1e3', art: '#f7dacf', artLight: '#fff4e7' }
  },
  film: {
    name: '复古胶片', motif: 'film', color: '#efbd7d', trim: '#a78158', ink: '#fcf0dc',
    paper: '#3f2f2b', paperLight: '#654a3e', art: '#d9bb97', artLight: '#f9e8ca',
    partner: { color: '#d4d4a8', trim: '#9a956d', paper: '#393a2e', paperLight: '#565745', art: '#cbc9aa', artLight: '#f0eed6' }
  },
  custom: { name: '自定义', color: '#ad99f1', paper: '#392c49', art: '#baa5cd' }
}

export const artworkSizes = { avatar: [768, 768], poster: [900, 960] }
export const pngScale = 2

export function resolveFrame(style, description) {
  if (style !== 'custom' || !description.trim()) return style === 'custom' ? frames.straw : frames[style]
  const motif = /草帽|麦穗|田园|野餐/.test(description) ? 'wheat'
    : /胶片|复古/.test(description) ? 'film' : /心|情侣|爱/.test(description) ? 'hearts' : 'stars'
  const hues = [['黑|夜|星空', 260], ['粉|莓|桃', 334], ['红', 2], ['橙|夕阳', 25], ['黄|奶油|金', 43],
    ['绿|森林', 147], ['海|蓝', 217], ['紫', 269], ['白|雪', 210]]
  const explicit = hues.find(([words]) => new RegExp(words).test(description))
  if (motif === 'wheat' && !explicit) return frames.straw
  const hue = explicit ? explicit[1] : Array.from(description).reduce((n, s) => (n * 33 + s.codePointAt(0)) % 360, 0)
  const light = motif === 'wheat' || /白|奶油|浅|淡|明亮/.test(description)
  const colors = h => ({
    color: `hsl(${h} 53% ${light ? 36 : 80}%)`, trim: `hsl(${h} 40% ${light ? 60 : 62}%)`,
    paper: `hsl(${h} 42% ${light ? 86 : 19}%)`, paperLight: `hsl(${h} 36% ${light ? 96 : 31}%)`,
    ink: `hsl(${h} 38% ${light ? 21 : 95}%)`, art: `hsl(${h} 33% ${light ? 84 : 69}%)`,
    artLight: `hsl(${h} 36% ${light ? 96 : 89}%)`
  })
  return { ...colors(hue), motif, partner: colors((hue + 17) % 360) }
}

function framePath(ctx, x, y, w, h, radius, pixel = false) {
  ctx.beginPath()
  if (!pixel) { ctx.roundRect(x, y, w, h, radius); return }
  const step = Math.round(radius / 3), right = x + w, bottom = y + h
  const points = [
    [x + step * 3, y], [right - step * 3, y], [right - step * 3, y + step], [right - step, y + step],
    [right - step, y + step * 3], [right, y + step * 3], [right, bottom - step * 3], [right - step, bottom - step * 3],
    [right - step, bottom - step], [right - step * 3, bottom - step], [right - step * 3, bottom], [x + step * 3, bottom],
    [x + step * 3, bottom - step], [x + step, bottom - step], [x + step, bottom - step * 3], [x, bottom - step * 3],
    [x, y + step * 3], [x + step, y + step * 3], [x + step, y + step], [x + step * 3, y + step]
  ]
  ctx.moveTo(...points[0])
  for (const point of points.slice(1)) ctx.lineTo(...point)
  ctx.closePath()
}

function rect(ctx, x, y, w, h, radius, color, pixel = false) {
  framePath(ctx, x, y, w, h, radius, pixel)
  ctx.fillStyle = color
  ctx.fill()
}

function dot(ctx, x, y, r, color) {
  ctx.beginPath()
  ctx.arc(x, y, r, 0, Math.PI * 2)
  ctx.fillStyle = color
  ctx.fill()
}

function outline(ctx, x, y, w, h, radius, color, weight = 2, pixel = false) {
  framePath(ctx, x, y, w, h, radius, pixel)
  ctx.strokeStyle = color
  ctx.lineWidth = weight
  ctx.stroke()
}

function paper(ctx, width, height, frame) {
  const pixel = frame.motif === 'wheat'
  const wash = ctx.createLinearGradient(0, 0, width, height)
  wash.addColorStop(0, frame.paperLight)
  wash.addColorStop(1, frame.paper)
  rect(ctx, 0, 0, width, height, 32, wash, pixel)

  ctx.save()
  framePath(ctx, 1, 1, width - 2, height - 2, 31, pixel)
  ctx.clip()
  ctx.globalAlpha = .18
  ctx.strokeStyle = frame.trim
  ctx.lineWidth = 1
  ctx.beginPath()
  if (pixel) {
    ctx.setLineDash([2, 10])
    for (let y = 0; y < height; y += 12) {
      ctx.moveTo(y % 24 / 2, y + .5)
      ctx.lineTo(width, y + .5)
    }
  } else {
    for (let x = -height; x < width; x += 12) {
      ctx.moveTo(x, height)
      ctx.lineTo(x + height, 0)
    }
  }
  ctx.stroke()
  ctx.restore()

  outline(ctx, 14, 14, width - 28, height - 28, 24, frame.trim, 2.5, pixel)
  ctx.save()
  ctx.globalAlpha = .65
  if (frame.motif === 'hearts') ctx.setLineDash([5, 7])
  outline(ctx, 25, 25, width - 50, height - 50, 17, frame.color, 1.5, pixel)
  ctx.restore()
}

function label(ctx, text, x, y, width, size, color, font = '600', fontFamily = 'system-ui, sans-serif') {
  ctx.fillStyle = color
  ctx.textAlign = 'center'
  ctx.textBaseline = 'middle'
  ctx.font = `${font} ${size}px ${fontFamily}`
  ctx.fillText(text, x, y, width)
}

const ornaments = {
  hearts: ['.##.##.', '#######', '#######', '.#####.', '..###..', '...#...'],
  stars: ['...#...', '...#...', '..###..', '#######', '..###..', '...#...', '...#...'],
  wheat: ['.....##', '....###', '..#.##.', '..###..', '.#.###.', '.###...', '.###...', '..#....', '.#.....', '##.....']
}

function ornament(ctx, x, y, scale, kind, color, mirror = false) {
  const pixels = ornaments[kind]
  ctx.fillStyle = color
  pixels.forEach((row, r) => Array.from(row).forEach((pixel, c) => {
    const column = mirror ? row.length - 1 - c : c
    if (pixel === '#') ctx.fillRect(x + (column - Math.floor(row.length / 2)) * scale,
      y + (r - Math.floor(pixels.length / 2)) * scale, scale, scale)
  }))
}

function cornerOrnaments(ctx, width, height, frame, flipped) {
  const leading = flipped ? width - 57 : 57, trailing = width - leading
  if (frame.motif === 'film') {
    for (let x = 49; x < width - 42; x += 35) {
      rect(ctx, x, 36, 19, 8, 2, frame.trim)
      rect(ctx, width - x - 19, height - 44, 19, 8, 2, frame.trim)
    }
  } else {
    ornament(ctx, leading, 57, 4, frame.motif, frame.color, flipped)
    ornament(ctx, trailing, height - 57, 4, frame.motif, frame.color, !flipped)
  }
}

function drawArtwork(ctx, art, x, y, side, frame) {
  const { size, palette, cells } = art
  const radius = side * .059
  const pixel = frame.motif === 'wheat'
  const light = ctx.createRadialGradient(x + side * .34, y + side * .3, 0, x + side * .43, y + side * .43, side * .76)
  light.addColorStop(0, frame.artLight)
  light.addColorStop(1, frame.art)
  rect(ctx, x - 6, y - 5, side + 12, side + 12, radius + 5, '#241a2017', pixel)
  rect(ctx, x, y, side, side, radius, light, pixel)
  outline(ctx, x, y, side, side, radius, frame.trim, 1.5, pixel)

  ctx.save()
  framePath(ctx, x + 1, y + 1, side - 2, side - 2, radius - 1, pixel)
  ctx.clip()
  const cell = side / size
  for (let i = 0; i < cells.length; i++) {
    const cx = x + (i % size + .5) * cell, cy = y + (Math.floor(i / size) + .5) * cell
    const color = palette[cells[i]]
    if (!cells[i] || !color) continue
    const left = cx - cell * .473, top = cy - cell * .473
    rect(ctx, left, top + cell * .035, cell * .946, cell * .946, cell * .16, '#21142d44')
    rect(ctx, left, top, cell * .946, cell * .946, cell * .16, color)
    rect(ctx, left + cell * .13, top + cell * .075, cell * .47, cell * .065, cell * .035, '#ffffff33')
    dot(ctx, cx, cy, cell * .083, '#21142d32')
  }
  ctx.restore()
}

function frameForSide(frame, side) {
  return side === 1 && frame.partner ? { ...frame, ...frame.partner } : frame
}

function avatar(ctx, art, frame, signature, side) {
  const tint = frameForSide(frame, side)
  paper(ctx, 768, 768, tint)
  const card = signature ? 596 : 624
  drawArtwork(ctx, art, (768 - card) / 2, signature ? 61 : 72, card, tint)
  cornerOrnaments(ctx, 768, 768, tint, side === 1)
  if (signature) label(ctx, signature, 384, 710, 560, 34, tint.ink)
}

function startArtwork(canvas, width, height, scale) {
  canvas.width = width * scale
  canvas.height = height * scale
  const ctx = canvas.getContext('2d')
  ctx.setTransform(scale, 0, 0, scale, 0, 0)
  return ctx
}

export function drawAvatar(canvas, art, frame, signature = '', side = 0, scale = 1) {
  const [width, height] = artworkSizes.avatar
  avatar(startArtwork(canvas, width, height, scale), art, frame, signature, side)
}

export function drawPair(canvas, arts, frame, signatures) {
  canvas.width = 1560
  canvas.height = 768
  const ctx = canvas.getContext('2d')
  avatar(ctx, arts[0], frame, signatures[0], 0)
  ctx.save()
  ctx.translate(792, 0)
  avatar(ctx, arts[1], frame, signatures[1], 1)
  ctx.restore()
}

export function drawPoster(canvas, arts, frame, signatures, caption, scale = 1) {
  const [width, height] = artworkSizes.poster
  const ctx = startArtwork(canvas, width, height, scale)
  paper(ctx, width, height, frame)
  cornerOrnaments(ctx, width, height, frame, false)
  const font = frame.motif === 'film' ? 'Georgia, serif' : 'monospace'
  label(ctx, 'DUO BEADS', width / 2, 95, 420, 40, frame.ink, '700', font)

  const paired = arts.length > 1
  if (paired) {
    const side = 370
    drawArtwork(ctx, arts[0], 61, 221, side, frame)
    drawArtwork(ctx, arts[1], width - 61 - side, 221, side, frameForSide(frame, 1))
    ornament(ctx, width / 2 - 2, 653, 4.8, 'hearts', frame.color)
  } else {
    const side = caption ? 620 : 648
    drawArtwork(ctx, arts[0], (width - side) / 2, 153, side, frame)
  }
  if (caption) {
    const cy = paired ? 744 : 810
    ctx.font = '600 30px system-ui, sans-serif'
    const bubble = Math.min(715, Math.max(124, ctx.measureText(caption).width + 66))
    rect(ctx, (width - bubble) / 2, cy - 28, bubble, 56, 18, frame.color)
    ctx.fillStyle = frame.color
    ctx.beginPath()
    ctx.moveTo(width / 2 - 10, cy + 22)
    ctx.lineTo(width / 2 - 10, cy + 39)
    ctx.lineTo(width / 2 + 12, cy + 22)
    ctx.fill()
    label(ctx, caption, 450, cy, bubble - 36, 30, frame.paper)
  }
  const [a, b] = signatures
  if (a) label(ctx, a, b ? 255 : 450, 892, 330, 35, frame.ink)
  if (b) label(ctx, b, a ? 645 : 450, 892, 330, 35, frame.ink)
  if (a && b) label(ctx, '×', 450, 892, 70, 24, frame.color)
}
