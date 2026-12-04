import test from 'node:test'
import assert from 'node:assert/strict'

function mergeSnapshot(state, cells, ack, phase = 'playing') {
  const next = [...state.cells]
  const owners = [...state.owners]
  for (let i = 0; i < cells.length; i++) {
    const seq = state.pendingSeq[i]
    const waiting = phase === 'playing' && seq > ack
    const confirmed = seq > 0 && seq <= ack
    if (waiting) continue
    if (confirmed) state.pendingSeq[i] = 0
    if (next[i] !== cells[i]) {
      owners[i] = confirmed && cells[i] === state.pendingValue[i] ? 0 : (cells[i] === 0 ? -1 : 1)
      next[i] = cells[i]
    }
  }
  if (phase !== 'playing') state.pendingSeq.fill(0)
  state.cells = next
  state.owners = owners
}

function localEdit(state, index, value, seq) {
  state.cells[index] = value
  state.owners[index] = 0
  state.pendingSeq[index] = seq
  state.pendingValue[index] = value
}

function newState(size = 3) {
  return { cells: Array(size).fill(0), owners: Array(size).fill(-1), pendingSeq: Array(size).fill(0), pendingValue: Array(size).fill(0) }
}

test('old snapshot cannot relabel a local bead as partner before its ack', () => {
  const s = newState()
  localEdit(s, 1, 1, 14)
  mergeSnapshot(s, [0, 0, 0], 13)
  assert.deepEqual(s.cells, [0, 1, 0])
  assert.equal(s.owners[1], 0)
  mergeSnapshot(s, [0, 1, 0], 14)
  assert.equal(s.owners[1], 0)
})

test('same cell edits keep only the latest pending value until latest ack', () => {
  const s = newState()
  localEdit(s, 1, 1, 14)
  localEdit(s, 1, 0, 15)
  mergeSnapshot(s, [0, 1, 0], 14)
  assert.equal(s.cells[1], 0)
  assert.equal(s.owners[1], 0)
  mergeSnapshot(s, [0, 0, 0], 15)
  assert.equal(s.cells[1], 0)
  assert.equal(s.owners[1], 0)
})

test('partner overwrite after local ack is authoritative and not undoable', () => {
  const s = newState()
  localEdit(s, 1, 1, 14)
  mergeSnapshot(s, [0, 1, 0], 14)
  mergeSnapshot(s, [0, 2, 0], 14)
  assert.equal(s.cells[1], 2)
  assert.equal(s.owners[1], 1)
})

test('paused snapshot clears pending protection and uses service state', () => {
  const s = newState()
  localEdit(s, 1, 1, 14)
  mergeSnapshot(s, [0, 0, 0], 0, 'paused')
  assert.equal(s.cells[1], 0)
  assert.equal(s.pendingSeq[1], 0)
})
