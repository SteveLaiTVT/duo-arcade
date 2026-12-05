import test from 'node:test'
import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'
import { readFileSync } from 'node:fs'

const source = await readFile(new URL('../android/src/games/duoarcade/NetworkClient.java', import.meta.url), 'utf8')

function between(start, end) {
  const a = source.indexOf(start)
  const b = source.indexOf(end, a + start.length)
  assert.notEqual(a, -1, `missing ${start}`)
  assert.notEqual(b, -1, `missing ${end}`)
  return source.slice(a, b)
}

test('online identity survives a transient stream outage', () => {
  const method = between('public boolean isOnline()', '    public boolean canSendInput()')
  assert.match(method, /currentTicket\s*!=\s*null/)
  assert.match(method, /terminalGeneration\s*!=\s*generation\.get\(\)/)
  assert.doesNotMatch(method, /streaming/)
})

test('queued input captures round and sequence before the serial worker runs', () => {
  const method = between('public int sendEventTracked(JSONObject event)', '    private void sendInputUntilAccepted')
  assert.match(source, /public void sendEvent\(JSONObject event\)\s*\{\s*sendEventTracked\(event\);/)
  assert.match(method, /return seq/)
  assert.match(method, /return -1/)
  assert.match(method, /round\s*=\s*currentRound/)
  assert.match(method, /seq\s*=\s*\+\+nextSeq/)
  assert.match(method, /copy\.put\("seq",\s*seq\)/)
  assert.match(method, /sendInputUntilAccepted\(copy, t, g, round, seq\)/)
})

test('input retries the same seq until the server ack reaches it', () => {
  const method = between('private void sendInputUntilAccepted', '    private void notifyPaused')
  assert.match(method, /body\.put\("round",\s*round\)/)
  assert.match(method, /ack\s*=\s*response\.optInt\("ack",\s*0\)/)
  assert.match(method, /if \(ack >= seq\) return/)
  assert.match(method, /currentRound != round.*return/s)
  assert.match(method, /same seq and payload on retry/)
})

test('waiting/paused snapshots prevent stale queued movement', () => {
  const state = between('private void deliverState', '    private void postState')
  const input = between('private void sendInputUntilAccepted', '    public void sendReplay')
  assert.match(state, /clearInputQueueLocked\(\)/)
  assert.match(state, /!"playing"\.equals\(currentPhase\)/)
  assert.match(input, /!"playing"\.equals\(currentPhase\)/)
  assert.match(input, /操作未确认；恢复后请重新操作/)
})

test('round changes clear pending work and main-thread callbacks recheck generation and round', () => {
  const state = between('private void deliverState', '    private void postState')
  const callback = between('private void postState', '    private void finishClosed')
  assert.match(state, /if \(r != currentRound\)/)
  assert.match(state, /nextSeq\s*=\s*0/)
  assert.match(state, /clearInputQueueLocked\(\)/)
  assert.match(callback, /isCurrentGeneration\(g\)/)
  assert.match(callback, /currentRound != round/)
})

test('expiry closes the session and disconnect is off the caller thread', () => {
  const expiry = between('private void finishExpired', '    public void sendEvent')
  const stop = between('private void stopStreamOnly', '    private static JSONObject postJson')
  assert.match(expiry, /onClosed\(reason\)/)
  assert.doesNotMatch(expiry, /onError\(reason\)/)
  assert.match(stop, /io\.execute\(\(\) -> .*conn\.disconnect\(\)/s)
})

test('join advertises only games implemented by the Android client', () => {
  const join = between('public void joinRoom', '    private long beginSessionAttempt')
  for (const game of ['hockey', 'pool', 'carry', 'beads']) assert.match(join, new RegExp(`supportedGames.*${game}`, 's'))
})

test('beads snapshot contract protects pending cells and restores prevOwner on undo', () => {
  const beads = readFileSync(new URL('../android/src/games/duoarcade/BeadsGameView.java', import.meta.url), 'utf8')
  assert.match(beads, /pendingCellSeq\[i\]/)
  assert.match(beads, /pendingSeq > myAck/)
  assert.match(beads, /if \(waitingForLocal\)/)
  assert.match(beads, /cellOwner\[ed\.index\] = ed\.prevOwner/)
  assert.match(beads, /new BeadEdit\(cur, cells\[cur\], cellOwner\[cur\], fillColor\)/)
  assert.doesNotMatch(beads, /DuoUndoDiag/)
})
