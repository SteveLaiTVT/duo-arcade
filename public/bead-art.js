import { beadColors, patterns } from './games.js'

export const photoColors = [
  '#283047', '#1b1922', '#f6f8fc', '#f4668a', '#ffb2cc', '#eb444c', '#f99442', '#fcd65c',
  '#ffeeba', '#5ccc98', '#2e946a', '#60c6f8', '#3a72d6', '#a888f4', '#ac724e', '#8e9cb2',
  '#ffceb0', '#d69c81', '#754959', '#3c2948', '#5b68a2', '#e6c6ff', '#f9977b', '#566478',
  '#a4b687', '#e3b678', '#a26c47', '#f9eacf'
]

const rgb = hex => [1, 3, 5].map(i => parseInt(hex.slice(i, i + 2), 16))
const photoRGB = photoColors.map(rgb)
const ink = 1
const sampleLimit = 768
const sourceCache = new WeakMap()
const clamp = (value, min, max) => Math.max(min, Math.min(max, value))
export const minimumCropSpan = .12

function distance(r, g, b, color) {
  const dr = color[0] - r, dg = color[1] - g, db = color[2] - b
  return 2 * dr * dr + 4 * dg * dg + 3 * db * db
}

function nearest(r, g, b, choices) {
  let best = 0, bestDistance = Infinity
  for (const i of choices) {
    const score = distance(r, g, b, photoRGB[i])
    if (score < bestDistance) { best = i; bestDistance = score }
  }
  return best
}

const colors = photoRGB.map((_, i) => i).slice(1)
const opaque = (rgba, i) => rgba[i * 4 + 3] >= 80

export function beadArtwork(state) {
  return { size: state.gridSize || 12, palette: state.customPalette || beadColors, cells: state.cells }
}

export function beadPattern(state) {
  return state.customTarget
    ? { name: '照片图样', cells: state.customTarget }
    : patterns[state.pattern]
}

export function photoCrop(width, height, view, split = 50) {
  if (view === 'contain' || view === 'portrait' || width === 1) return [0, 0, width, height]
  const cut = Math.max(1, Math.min(width - 1, Math.round(width * split / 100)))
  if (view === 'left') return [0, 0, cut, height]
  if (view === 'right') return [cut, 0, width - cut, height]
  const side = Math.min(width, height)
  return [(width - side) / 2, (height - side) / 2, side, side]
}

export function constrainCrop(width, height, selection) {
  const span = clamp(selection.span, minimumCropSpan, 1)
  const side = Math.max(1, Math.min(width, height) * span)
  const halfX = side / (width * 2), halfY = side / (height * 2)
  return { x: clamp(selection.x, halfX, 1 - halfX), y: clamp(selection.y, halfY, 1 - halfY), span }
}

export function cropBounds(width, height, selection) {
  const { x, y, span } = constrainCrop(width, height, selection)
  const side = Math.max(1, Math.min(width, height) * span)
  return [clamp(x * width - side / 2, 0, width - side), clamp(y * height - side / 2, 0, height - side), side, side]
}

export function defaultCrop(width, height, [x, y, w, h]) {
  return constrainCrop(width, height, {
    x: (x + w / 2) / width, y: (y + h / 2) / height, span: Math.min(w, h) / Math.min(width, height)
  })
}

function limitColors(cells, size, fidelity, keepInk, look = 'photo') {
  const maxColors = look === 'pixel' ? 12 : photoColors.length - 1
  const limit = 4 + Math.round(fidelity * (maxColors - 4) / 100)
  const uses = new Uint32Array(photoColors.length)
  for (const color of cells) uses[color]++
  const selected = colors.filter(c => uses[c]).sort((a, b) => uses[b] - uses[a]).slice(0, limit)
  if (keepInk && uses[ink] && !selected.includes(ink)) selected[selected.length - 1] = ink
  const replacements = photoRGB.map(([r, g, b], i) => i && (selected.includes(i) ? i : nearest(r, g, b, selected)))
  for (let i = 0; i < cells.length; i++) {
    cells[i] = replacements[cells[i]]
  }
  if (look === 'pixel') groupIsolatedColors(cells, size)
  return { size, palette: photoColors, cells }
}

function groupIsolatedColors(cells, size) {
  const original = cells.slice()
  for (let i = 0; i < original.length; i++) {
    if (!original[i] || original[i] === ink) continue
    const x = i % size
    const neighbors = [x > 0 ? original[i - 1] : 0, x < size - 1 ? original[i + 1] : 0,
      original[i - size], original[i + size]]
    if (neighbors.includes(original[i])) continue
    const matching = neighbors.find(color => color && color !== ink && neighbors.filter(other => other === color).length >= 3)
    // Merge weak color flecks while keeping deliberate high-contrast details.
    if (matching && distance(...photoRGB[original[i]], photoRGB[matching]) <= 10000) cells[i] = matching
  }
}

function detachedSpecks(cells, width, height, matte, limit) {
  if (limit < 1 || !matte && cells.every(Boolean)) return null
  const visited = new Uint8Array(cells.length)
  const queue = new Int32Array(cells.length)
  let largest = 0, specks = null
  for (let seed = 0; seed < cells.length; seed++) {
    if (visited[seed] || !cells[seed] || matte?.[seed]) continue
    let tail = 1
    queue[0] = seed
    visited[seed] = 1
    for (let head = 0; head < tail; head++) {
      const i = queue[head], x = i % width, y = Math.floor(i / width)
      for (let row = Math.max(0, y - 1); row <= Math.min(height - 1, y + 1); row++) {
        for (let col = Math.max(0, x - 1); col <= Math.min(width - 1, x + 1); col++) {
          const next = row * width + col
          if (visited[next] || !cells[next] || matte?.[next]) continue
          visited[next] = 1
          queue[tail++] = next
        }
      }
    }
    largest = Math.max(largest, tail)
    if (tail <= limit) {
      specks ??= new Uint8Array(cells.length)
      for (let i = 0; i < tail; i++) specks[queue[i]] = 1
    }
  }
  return largest >= limit * 8 ? specks : null
}

export function quantizePhoto(rgba, size, fidelity) {
  const cells = new Uint8Array(size * size)
  for (let i = 0; i < cells.length; i++) {
    if (!opaque(rgba, i)) continue
    const p = i * 4
    cells[i] = nearest(rgba[p], rgba[p + 1], rgba[p + 2], colors)
  }
  return limitColors(cells, size, fidelity, false)
}

function borderMatte(rgba, width, height) {
  const edges = []
  for (let x = 0; x < width; x++) edges.push(x, (height - 1) * width + x)
  for (let y = 1; y < height - 1; y++) edges.push(y * width, (y + 1) * width - 1)

  const buckets = new Map()
  let transparent = 0
  for (const i of edges) {
    if (!opaque(rgba, i)) { transparent++; continue }
    const p = i * 4, r = rgba[p], g = rgba[p + 1], b = rgba[p + 2]
    const key = (r >> 5) * 64 + (g >> 5) * 8 + (b >> 5)
    const bucket = buckets.get(key) || { r: 0, g: 0, b: 0, count: 0 }
    bucket.r += r; bucket.g += g; bucket.b += b; bucket.count++
    buckets.set(key, bucket)
  }
  if (transparent > edges.length * .16 || width < 3 || height < 3) return null
  const dominant = [...buckets.values()].sort((a, b) => b.count - a.count)[0]
  if (!dominant || dominant.count < edges.length * .38) return null
  const r = dominant.r / dominant.count, g = dominant.g / dominant.count, b = dominant.b / dominant.count
  function difference(i) {
    const p = i * 4
    return Math.max(Math.abs(rgba[p] - r), Math.abs(rgba[p + 1] - g), Math.abs(rgba[p + 2] - b))
  }
  const edgeColor = edges.filter(i => opaque(rgba, i)).map(difference).filter(delta => delta <= 30).sort((a, b) => a - b)
  if (edgeColor.length < edges.length * .53) return null
  // Base the tolerance on the texture of the border itself so nearby cream or white details stay intact.
  const tolerance = Math.max(7, Math.min(24, Math.ceil(edgeColor[Math.floor(edgeColor.length * .8)] * 1.7 + 4)))
  if (edgeColor.filter(delta => delta <= tolerance).length < edges.length * .53) return null

  const area = width * height
  const mask = new Uint8Array(area), queue = new Int32Array(area)
  let tail = 0
  function enqueue(i) {
    if (mask[i] || !opaque(rgba, i) || difference(i) > tolerance) return
    mask[i] = 1
    queue[tail++] = i
  }
  for (const i of [0, width - 1, area - width, area - 1]) enqueue(i)
  for (let head = 0; head < tail; head++) {
    const i = queue[head], x = i % width
    if (x > 0) enqueue(i - 1)
    if (x < width - 1) enqueue(i + 1)
    if (i >= width) enqueue(i - width)
    if (i < area - width) enqueue(i + width)
  }
  return tail >= area * .015 && tail <= area * .86 ? mask : null
}

export function prepareBeadPhoto(rgba, width, height) {
  const matte = borderMatte(rgba, width, height)
  const swatches = new Uint8Array(width * height), strokes = new Uint8Array(swatches.length)
  const paletteCache = new Map()
  let flat = 0, comparisons = 0
  for (let i = 0; i < swatches.length; i++) {
    if (!opaque(rgba, i)) continue
    const p = i * 4, r = rgba[p], g = rgba[p + 1], b = rgba[p + 2]
    const key = (r << 16) + (g << 8) + b
    if (!paletteCache.has(key)) paletteCache.set(key, nearest(r, g, b, colors))
    swatches[i] = paletteCache.get(key)
    strokes[i] = (2 * r + 4 * g + b) / 7 < 105 && Math.max(r, g, b) - Math.min(r, g, b) < 57
    // Compare across several source pixels so smooth photographic shading does not count as flat ink.
    if (i % width >= 3 && swatches[i - 3] && !matte?.[i] && !matte?.[i - 3]) {
      comparisons++
      if (Math.abs(r - rgba[p - 12]) + Math.abs(g - rgba[p - 11]) + Math.abs(b - rgba[p - 10]) <= 18) flat++
    }
  }
  return { rgba, width, height, matte, swatches, strokes, lineArt: flat > comparisons * (matte ? .63 : .76) }
}

function joinFaintStrokes(cells, hints, size) {
  const inkCells = cells.slice()
  for (let i = 0; i < cells.length; i++) {
    if (!hints[i] || inkCells[i] === ink) continue
    const col = i % size, row = Math.floor(i / size)
    const horizontal = col > 0 && col < size - 1
    const vertical = row > 0 && row < size - 1
    if ((horizontal && inkCells[i - 1] === ink && inkCells[i + 1] === ink)
      || (vertical && inkCells[i - size] === ink && inkCells[i + size] === ink)
      || (horizontal && vertical && ((inkCells[i - size - 1] === ink && inkCells[i + size + 1] === ink)
        || (inkCells[i - size + 1] === ink && inkCells[i + size - 1] === ink)))) cells[i] = ink
  }
}

function subjectBounds({ width, swatches }, crop, matte, specks) {
  const [left, top, w, h] = crop
  let x0 = w, x1 = -1, y0 = h, y1 = -1
  for (let y = 0; y < h; y++) {
    for (let x = 0; x < w; x++) {
      const i = (y + top) * width + left + x
      if (!swatches[i] || matte?.[i] || specks?.[i]) continue
      x0 = Math.min(x0, x); x1 = Math.max(x1, x)
      y0 = Math.min(y0, y); y1 = Math.max(y1, y)
    }
  }
  return x1 >= 0 ? [left + x0, top + y0, x1 - x0 + 1, y1 - y0 + 1] : crop
}

function sampleAxis(origin, length, offset, unit, size) {
  return Array.from({ length: size }, (_, i) => {
    const start = Math.max(origin, origin + i * unit - offset)
    const end = Math.min(origin + length, origin + (i + 1) * unit - offset)
    const first = Math.floor(start)
    const weights = end > start ? Array.from({ length: Math.ceil(end) - first }, (_, n) => {
      const pixel = first + n
      return Math.min(end, pixel + 1) - Math.max(start, pixel)
    }) : []
    return { first, weights, span: end - start }
  })
}

export function sampleBeadPhoto(photo, size, fidelity, view = 'full', split = 50, keepBackground = false, look = 'photo', selection = null) {
  const { rgba, width, height, swatches, strokes, lineArt } = photo
  const keepDetail = lineArt || look === 'pixel'
  const matte = keepBackground ? null : photo.matte
  const portrait = !selection && (view === 'left' || view === 'right' || view === 'portrait')
  const crop = selection ? cropBounds(width, height, selection) : photoCrop(width, height, view, split)
  const cleanPixelArt = look === 'pixel' && !keepBackground
  const sourceCellArea = (Math.max(crop[2], crop[3]) / size) ** 2
  const specks = cleanPixelArt ? detachedSpecks(swatches, width, height, matte, Math.floor(sourceCellArea * 1.4)) : null
  const [left, top, cropW, cropH] = portrait ? subjectBounds(photo, crop, matte, specks) : crop
  const margin = portrait ? Math.max(1, Math.round(size * .045)) : 0
  const extent = Math.max(cropW, cropH) * size / (size - margin * 2)
  const unit = extent / size
  const columns = sampleAxis(left, cropW, (extent - cropW) / 2, unit, size)
  const rows = sampleAxis(top, cropH, (extent - cropH) / 2, unit, size)
  const cells = new Uint8Array(size * size), votes = new Float32Array(photoColors.length)
  const faintStrokes = new Uint8Array(cells.length)
  let hasInk = false
  for (let row = 0; row < size; row++) {
    const { first: topPixel, weights: yWeights, span: ySpan } = rows[row]
    if (!yWeights.length) continue
    for (let col = 0; col < size; col++) {
      const { first: leftPixel, weights: xWeights, span: xSpan } = columns[col]
      if (!xWeights.length) continue
      const samples = xSpan * ySpan
      votes.fill(0)
      let count = 0, dark = 0, minX = xWeights.length, maxX = -1, minY = yWeights.length, maxY = -1
      let r = 0, g = 0, b = 0
      for (let y = 0; y < yWeights.length; y++) {
        const start = (topPixel + y) * width + leftPixel
        for (let x = 0; x < xWeights.length; x++) {
          const i = start + x
          if (!swatches[i] || matte?.[i] || specks?.[i]) continue
          const weight = xWeights[x] * yWeights[y]
          count += weight
          if (lineArt) votes[swatches[i]] += weight
          else {
            r += rgba[i * 4] * weight; g += rgba[i * 4 + 1] * weight; b += rgba[i * 4 + 2] * weight
          }
          if (keepDetail && strokes[i]) {
            dark += weight
            minX = Math.min(minX, x); maxX = Math.max(maxX, x)
            minY = Math.min(minY, y); maxY = Math.max(maxY, y)
          }
        }
      }
      const connectedStroke = maxX - minX + 1 >= xWeights.length * .7 || maxY - minY + 1 >= yWeights.length * .7
      const cell = row * size + col
      if (dark >= .035 * samples) faintStrokes[cell] = 1
      const inkCoverage = lineArt ? (connectedStroke ? .075 : .17) : (connectedStroke ? .14 : .26)
      if (dark >= inkCoverage * samples) {
        cells[cell] = ink
        hasInk = true
      } else if (count >= samples * .34) {
        if (lineArt) {
          let best = 0
          for (const color of colors) if (votes[color] > votes[best]) best = color
          cells[cell] = best
        } else cells[cell] = nearest(r / count, g / count, b / count, colors)
      }
    }
  }
  if (hasInk) joinFaintStrokes(cells, faintStrokes, size)
  if (cleanPixelArt) {
    const scattered = detachedSpecks(cells, size, size, null, 2)
    if (scattered) for (let i = 0; i < cells.length; i++) if (scattered[i]) cells[i] = 0
  }
  return { ...limitColors(cells, size, fidelity, hasInk, look), removedBackground: Boolean(matte) }
}

export function readPhoto(source, size, fidelity, { view = 'full', split = 50, keepBackground = false, look = 'photo', crop = null } = {}) {
  if (!sourceCache.has(source)) {
    const scale = Math.min(1, sampleLimit / Math.max(source.naturalWidth, source.naturalHeight))
    const canvas = document.createElement('canvas')
    const width = canvas.width = Math.max(1, Math.round(source.naturalWidth * scale))
    const height = canvas.height = Math.max(1, Math.round(source.naturalHeight * scale))
    const ctx = canvas.getContext('2d', { willReadFrequently: true })
    ctx.imageSmoothingQuality = 'high'
    ctx.drawImage(source, 0, 0, width, height)
    const photo = prepareBeadPhoto(ctx.getImageData(0, 0, width, height).data, width, height)
    sourceCache.set(source, { ...photo, artworks: new Map() })
  }
  const photo = sourceCache.get(source)
  const key = JSON.stringify([size, fidelity, split, keepBackground, look, crop])
  const cached = photo.artworks.get(view)
  if (cached?.key === key) return cached.artwork
  const artwork = sampleBeadPhoto(photo, size, fidelity, view, split, keepBackground, look, crop)
  photo.artworks.set(view, { key, artwork })
  return artwork
}

// The workshop mascots share a straw-hat shape and wear different bands and scarves.
const cat = [
  '..................',
  '......kkkkkk......',
  '.....khttthtk.....',
  '.....kttttttk.....',
  '.....krrrrrrk.....',
  '..kkkttttttttkkk..',
  '.khhhhhhhhhhhhhhk.',
  '..kkkxxxxxxxxkk..',
  '..xooooooooooox...',
  '.xooooooooooooox..',
  '.xoooxooooxoooox..',
  '.xoowxoooowxooox..',
  '.xppooooooooopx...',
  '.xppoooxxoooppx...',
  '..xooowwwwoooox...',
  '...xxxwwoooxxx....',
  '.....xsssssxx.....',
  '....xsssssssx.....',
  '.....xxsxssx......',
  '.......x.xx.......',
  '..................',
  '..................'
]

export function demoCat(size, partner, fidelity) {
  const colors = {
    x: 19, o: partner ? 16 : 17, p: partner ? 4 : 22, w: 2, s: partner ? 10 : 5,
    k: 14, h: 8, t: 7, r: partner ? 10 : 5
  }
  const rgba = new Uint8ClampedArray(size * size * 4)
  for (let y = 0; y < size; y++) {
    const row = cat[Math.floor(y * cat.length / size)]
    for (let x = 0; x < size; x++) {
      const col = Math.floor(x * row.length / size)
      const color = colors[row[partner ? row.length - 1 - col : col]]
      if (color) rgba.set([...photoRGB[color], 255], (y * size + x) * 4)
    }
  }
  return quantizePhoto(rgba, size, fidelity)
}
