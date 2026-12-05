import assert from 'node:assert/strict'
import test from 'node:test'
import { cropBounds, defaultCrop, photoColors, photoCrop, prepareBeadPhoto, quantizePhoto, sampleBeadPhoto } from '../public/bead-art.js'
import { frames, resolveFrame } from '../public/bead-frame.js'

test('照片转豆色时保留透明格，并按还原度限制用色数', () => {
  const size = 6
  const rgba = new Uint8ClampedArray(size * size * 4)
  for (let i = 1; i < photoColors.length; i++) {
    const rgb = [1, 3, 5].map(p => parseInt(photoColors[i].slice(p, p + 2), 16))
    rgba.set([...rgb, 255], i * 4)
  }
  const simplified = quantizePhoto(rgba, size, 0)
  const detailed = quantizePhoto(rgba, size, 100)
  assert.equal(new Set(simplified.cells).size, 5)
  assert.equal(new Set(detailed.cells).size, photoColors.length)
  assert.equal(simplified.cells[0], 0)
  assert.equal(detailed.cells.at(-1), 0)
  const pixel = sampleBeadPhoto(prepareBeadPhoto(rgba, size, size), size, 100, 'full', 50, true, 'pixel')
  assert.ok(new Set(pixel.cells).size <= 13)
  assert.equal(pixel.cells[0], 0)
  assert.deepEqual(photoCrop(1200, 600, 'left', 45), [0, 0, 540, 600])
  assert.deepEqual(photoCrop(1200, 600, 'right', 45), [540, 0, 660, 600])
})

test('CP 分图保留帽顶和底部，并把靠近中线的主体放回画面中央', () => {
  const width = 128, height = 128, size = 24
  const rgba = new Uint8ClampedArray(width * height * 4).fill(255)
  function paint(left, top, right, bottom, index) {
    const color = photoColors[index]
    const rgb = [1, 3, 5].map(p => parseInt(color.slice(p, p + 2), 16))
    for (let y = top; y < bottom; y++) {
      for (let x = left; x < right; x++) rgba.set([...rgb, 255], (y * width + x) * 4)
    }
  }
  paint(32, 6, 60, 17, 7); paint(37, 17, 57, 120, 14)
  paint(69, 7, 104, 19, 6); paint(72, 19, 94, 122, 10)
  const photo = prepareBeadPhoto(rgba, width, height)
  const left = sampleBeadPhoto(photo, size, 100, 'left')
  const right = sampleBeadPhoto(photo, size, 100, 'right')
  for (const [art, hat, body] of [[left, 7, 14], [right, 6, 10]]) {
    assert.equal(art.removedBackground, true)
    assert.ok(art.cells.slice(size, size * 4).includes(hat))
    assert.ok(art.cells.slice(size * (size - 4)).includes(body))
    assert.equal([...art.cells].every((cell, i) => !cell || i % size >= 7 && i % size <= 16), true)
  }
  assert.equal(left.cells.includes(6), false)
  assert.equal(right.cells.includes(7), false)
})

test('手动裁切保持正方形，拖到原图边缘时仍留在原图内', () => {
  const initial = defaultCrop(1200, 600, photoCrop(1200, 600, 'right', 45))
  assert.deepEqual(cropBounds(1200, 600, initial), [570, 0, 600, 600])
  assert.deepEqual(cropBounds(1200, 600, { x: 0, y: 1, span: .5 }), [0, 300, 300, 300])
  assert.deepEqual(cropBounds(600, 1200, { x: 1, y: 0, span: .5 }), [300, 0, 300, 300])
})

test('独立选区会覆盖对应头像的自动分界，并在 96 格时保留选区颜色', () => {
  const width = 96, height = 48
  const rgba = new Uint8ClampedArray(width * height * 4)
  const coral = [235, 68, 76, 255], green = [46, 148, 106, 255]
  for (let i = 0; i < width * height; i++) rgba.set(i % width < width / 2 ? coral : green, i * 4)
  const photo = prepareBeadPhoto(rgba, width, height)
  const left = sampleBeadPhoto(photo, 96, 100, 'left', 50, true, 'pixel', { x: .8, y: .5, span: .8 })
  const right = sampleBeadPhoto(photo, 96, 100, 'right', 50, true, 'pixel', { x: .2, y: .5, span: .8 })
  assert.equal(left.cells.length, 96 * 96)
  assert.equal(left.cells.every(color => color === 10), true)
  assert.equal(right.cells.every(color => color === 5), true)
})

test('草帽田园给左右头像不同底色，也能从画框描述选中', () => {
  const frame = resolveFrame('straw', '')
  assert.notEqual(frame.art, frame.partner.art)
  assert.equal(resolveFrame('custom', '草帽田园').motif, frame.motif)
  assert.equal(resolveFrame('custom', '淡粉色爱心').motif, frames.journal.motif)
})

test('只留空与外缘相连的纯色背景，保住白色主体和细轮廓', () => {
  const width = 64
  const rgba = new Uint8ClampedArray(width * width * 4).fill(255)
  const drawInk = (x, y) => rgba.set([19, 21, 26, 255], (y * width + x) * 4)
  for (let i = 16; i <= 47; i++) {
    drawInk(i, 16); drawInk(i, 47); drawInk(16, i); drawInk(47, i)
  }
  for (let i = 24; i <= 39; i++) drawInk(i, 28)
  const photo = prepareBeadPhoto(rgba, width, width)
  const art = sampleBeadPhoto(photo, 8, 0)
  assert.equal(art.removedBackground, true)
  assert.equal(art.cells[0], 0)
  assert.equal(art.cells[4 * 8 + 4], 2)
  assert.equal(art.cells[3 * 8 + 4], 1)
  const withBackground = sampleBeadPhoto(photo, 8, 0, 'full', 50, true)
  assert.equal(withBackground.removedBackground, false)
  assert.equal(withBackground.cells[0], 2)
  assert.equal(withBackground.cells[3 * 8 + 4], 1)
})

test('相近的奶油色主体不会随浅色背景一起被删除', () => {
  const width = 40
  const rgba = new Uint8ClampedArray(width * width * 4)
  for (let y = 0; y < width; y++) {
    for (let x = 0; x < width; x++) {
      const color = x >= 10 && x < 30 && y >= 10 && y < 35 ? [253, 231, 194] : [254, 243, 220]
      rgba.set([...color, 255], (y * width + x) * 4)
    }
  }
  const art = sampleBeadPhoto(prepareBeadPhoto(rgba, width, width), 8, 72, 'full', 50, false, 'pixel')
  assert.equal(art.removedBackground, true)
  assert.equal(art.cells[0], 0)
  assert.notEqual(art.cells[4 * 8 + 4], 0)
})

test('像素转图剔除分离的噪点，保留心形、轮廓与眼睛', () => {
  const width = 120
  const rgba = new Uint8ClampedArray(width * width * 4).fill(255)
  const draw = (x, y, rgb) => rgba.set([...rgb, 255], (y * width + x) * 4)
  const outline = [27, 25, 34], orange = [249, 148, 66], red = [235, 68, 76]
  for (let y = 45; y < 94; y++) for (let x = 33; x < 88; x++) {
    draw(x, y, x === 33 || x === 87 || y === 45 || y === 93 || y === 60 && (x === 48 || x === 74) ? outline : orange)
  }
  for (let dy = 0; dy < 5; dy++) for (let dx = 0; dx < 7; dx++) {
    if (dy === 0 && (dx === 0 || dx === 3 || dx === 6) || dy > 2 && Math.abs(dx - 3) > 5 - dy) continue
    draw(55 + dx, 28 + dy, red)
  }
  const convert = () => sampleBeadPhoto(prepareBeadPhoto(rgba, width, width), 96, 82, 'portrait', 50, false, 'pixel').cells
  const clean = convert()
  draw(9, 9, outline); draw(10, 9, outline); draw(112, 109, red)
  assert.deepEqual(convert(), clean)
  assert.ok(clean.includes(1) && clean.includes(5) && clean.includes(6))
})

test('同色整张图片和自带透明边的图都能保住主体', () => {
  const width = 32
  const rgba = new Uint8ClampedArray(width * width * 4).fill(255)
  const solid = sampleBeadPhoto(prepareBeadPhoto(rgba, width, width), 8, 72)
  assert.equal(solid.removedBackground, false)
  assert.equal(solid.cells.every(color => color === 2), true)
  for (let i = 0; i < width; i++) rgba[i * 4 + 3] = 0
  for (let i = 0; i < width * width; i++) {
    if (i % width < 4) rgba[i * 4 + 3] = 0
  }
  const transparent = sampleBeadPhoto(prepareBeadPhoto(rgba, width, width), 8, 72)
  assert.equal(transparent.removedBackground, false)
  assert.equal(transparent.cells[0], 0)
  assert.equal(transparent.cells[8 + 1], 2)
  const narrow = sampleBeadPhoto(prepareBeadPhoto(new Uint8ClampedArray(64 * 4).fill(255), 1, 64), 8, 72, 'contain')
  assert.ok(narrow.cells.some(Boolean))
})
