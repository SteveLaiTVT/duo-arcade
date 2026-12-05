const rgb = hex => [1, 3, 5].map(i => parseInt(hex.slice(i, i + 2), 16))

function writeImage(bytes, pixels, width, height, colorBits, delay) {
  const word = n => bytes.push(n & 255, n >> 8)
  bytes.push(0x21, 0xf9, 4, 0x04)
  word(delay)
  bytes.push(0, 0, 0x2c)
  word(0); word(0); word(width); word(height)
  bytes.push(0, colorBits)

  // Periodic clear codes keep the literal-only stream at one code width.
  const clear = 1 << colorBits, codeBits = colorBits + 1
  const packed = []
  let buffer = 0, length = 0
  function code(n) {
    buffer |= n << length
    length += codeBits
    if (length >= 8) {
      packed.push(buffer & 255)
      buffer >>= 8
      length -= 8
    }
  }
  for (let i = 0; i < pixels.length;) {
    code(clear)
    const end = Math.min(pixels.length, i + clear - 2)
    for (; i < end; i++) code(pixels[i])
  }
  code(clear + 1)
  if (length) packed.push(buffer)
  for (let i = 0; i < packed.length; i += 255) {
    const block = packed.slice(i, i + 255)
    bytes.push(block.length, ...block)
  }
  bytes.push(0)
}

export function assembleGif(arts, background) {
  const table = [background]
  const colorIndices = new Map()
  const beads = []
  const side = Math.max(arts.length === 1 ? 192 : 144, ...arts.map(art => art.size * 3))
  const gap = 10, width = arts.length * side + (arts.length + 1) * gap, height = side + gap * 2
  const steps = 9
  for (const [tile, art] of arts.entries()) {
    const unit = side / art.size
    for (let i = 0; i < art.cells.length; i++) {
      if (!art.cells[i]) continue
      const color = art.palette[art.cells[i]]
      if (!colorIndices.has(color)) {
        colorIndices.set(color, table.length)
        table.push(rgb(color))
      }
      const x = i % art.size, y = Math.floor(i / art.size)
      const origin = gap + tile * (side + gap)
      beads.push({
        color: colorIndices.get(color),
        x: origin + (x + .5) * unit, y: gap + (y + .5) * unit, unit,
        step: Math.min(steps - 1, Math.floor((y * .79 + x * .25) * steps / art.size))
      })
    }
  }
  const colorBits = Math.max(5, Math.ceil(Math.log2(table.length)))
  const bytes = [71, 73, 70, 56, 57, 97] // GIF89a
  bytes.push(width & 255, width >> 8, height & 255, height >> 8, 0x80 | 0x70 | (colorBits - 1), 0, 0)
  for (let i = 0; i < 1 << colorBits; i++) bytes.push(...(table[i] || [0, 0, 0]))
  // Netscape loop extension with zero repeats encodes an infinite loop.
  bytes.push(0x21, 0xff, 11, ...Array.from('NETSCAPE2.0', c => c.charCodeAt(0)), 3, 1, 0, 0, 0)

  const pixels = new Uint8Array(width * height)
  writeImage(bytes, pixels, width, height, colorBits, 18)
  for (let step = 0; step < steps; step++) {
    for (const bead of beads) {
      if (bead.step !== step) continue
      const radius = bead.unit * .475, rounding = bead.unit * .16
      for (let y = Math.floor(bead.y - radius); y <= Math.floor(bead.y + radius); y++) {
        for (let x = Math.floor(bead.x - radius); x <= Math.floor(bead.x + radius); x++) {
          const dx = Math.max(0, Math.abs(x + .5 - bead.x) - radius + rounding)
          const dy = Math.max(0, Math.abs(y + .5 - bead.y) - radius + rounding)
          if (dx * dx + dy * dy <= rounding * rounding) pixels[y * width + x] = bead.color
        }
      }
    }
    writeImage(bytes, pixels, width, height, colorBits, step === steps - 1 ? 135 : 9)
  }
  bytes.push(0x3b)
  return new Blob([Uint8Array.from(bytes)], { type: 'image/gif' })
}
