export const tile = 64
export const eyeLevel = 34
export const wallHeight = 70
export const huntMap = [
  '1111111111111111111',
  '1........2........1',
  '1........2........1',
  '1........2........1',
  '1.................1',
  '1........2........1',
  '111.22222222222.111',
  '1.................1',
  '1...33.......22...1',
  '1...33.......22...1',
  '1.................1',
  '1111.3333.22222.111',
  '1........2........1',
  '1........2........1',
  '1.................1',
  '1111111111111111111'
]

export const propTypes = {
  crate: { name: '木箱', radius: 16, height: 34, color: '#d29d67' },
  pot: { name: '花盆', radius: 12, height: 44, color: '#cb827f' },
  arcade: { name: '街机', radius: 15, height: 59, color: '#83d4be' },
  lamp: { name: '灯桶', radius: 13, height: 46, color: '#ffc470' },
  hider: { name: '躲藏者', radius: 13, height: 48, color: '#c39cf1' },
  seeker: { name: '搜寻者', radius: 13, height: 51, color: '#8bebd2' }
}

const placements = [
  [1.4,1.6,'crate'],[2.8,1.5,'crate'],[6.2,1.5,'lamp'],[8.48,1.5,'pot'],
  [1.35,3.2,'pot'],[4.6,2.75,'crate'],[7.5,3.1,'arcade'],[7.6,5.3,'crate'],
  [1.58,5.4,'crate'],[4.8,5.6,'pot'],[11.25,1.55,'arcade'],[13.0,1.48,'arcade'],
  [16.9,1.5,'lamp'],[17.46,3.6,'pot'],[14.2,3.8,'crate'],[10.5,4.95,'pot'],
  [13.0,5.5,'lamp'],[17.4,5.55,'crate'],[4.45,7.47,'lamp'],[6.6,7.36,'arcade'],
  [8.33,7.55,'pot'],[10.4,7.6,'crate'],[12.12,7.43,'lamp'],[17.45,7.47,'pot'],
  [1.44,9.2,'crate'],[2.7,9.8,'pot'],[6.7,10.47,'crate'],[8.45,9.7,'lamp'],
  [10.7,9.85,'pot'],[12.45,10.48,'arcade'],[16.8,9.4,'crate'],[17.4,10.45,'lamp'],
  [2.5,12.6,'arcade'],[1.5,14.45,'pot'],[5.83,13.5,'crate'],[8.52,14.47,'lamp'],
  [10.5,12.52,'arcade'],[13.2,12.5,'arcade'],[17.4,13.6,'pot'],[15.58,14.47,'crate']
]

export function warehouseProps(random = Math.random) {
  return placements.map(([x, y, type], id) => ({
    id, type, x: x * tile + Math.round((random() - .5) * 11), y: y * tile + Math.round((random() - .5) * 11)
  }))
}

function cell(x, y) {
  return huntMap[y]?.[x] ?? '1'
}

export function huntDirection(angle) {
  return { x: Math.cos(angle), y: Math.sin(angle) }
}

export function huntAngle(angle) {
  return Math.atan2(Math.sin(angle), Math.cos(angle))
}

export function wallRay(x, y, dx, dy) {
  let col = Math.floor(x / tile), row = Math.floor(y / tile)
  const strideX = dx < 0 ? -1 : 1, strideY = dy < 0 ? -1 : 1
  const deltaX = dx ? Math.abs(tile / dx) : Infinity, deltaY = dy ? Math.abs(tile / dy) : Infinity
  let edgeX = dx ? Math.abs(((col + (dx > 0 ? 1 : 0)) * tile - x) / dx) : Infinity
  let edgeY = dy ? Math.abs(((row + (dy > 0 ? 1 : 0)) * tile - y) / dy) : Infinity
  let kind = cell(col, row), side = 0, distance = 0
  while (kind === '.') {
    side = edgeX < edgeY ? 0 : 1
    if (side === 0) { distance = edgeX; edgeX += deltaX; col += strideX }
    else { distance = edgeY; edgeY += deltaY; row += strideY }
    kind = cell(col, row)
  }
  const offset = side === 0 ? (y + dy * distance) / tile : (x + dx * distance) / tile
  return { distance, kind, side, u: offset - Math.floor(offset) }
}

export function wallCollision(x, y, radius) {
  for (let cy = Math.floor((y - radius) / tile); cy <= Math.floor((y + radius) / tile); cy++) {
    for (let cx = Math.floor((x - radius) / tile); cx <= Math.floor((x + radius) / tile); cx++) {
      if (cell(cx, cy) === '.') continue
      const px = Math.max(cx * tile, Math.min(x, (cx + 1) * tile))
      const py = Math.max(cy * tile, Math.min(y, (cy + 1) * tile))
      if (Math.hypot(x - px, y - py) < radius) return true
    }
  }
  return false
}

export function huntSight(from, to) {
  const x = to.x - from.x, y = to.y - from.y, distance = Math.hypot(x, y)
  return distance < 1 || wallRay(from.x, from.y, x / distance, y / distance).distance > distance
}
