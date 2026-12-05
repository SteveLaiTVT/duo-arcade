import { randomUUID } from 'node:crypto'
import { existsSync } from 'node:fs'
import { mkdir, open, readFile, rename, unlink } from 'node:fs/promises'
import { join } from 'node:path'

export function beadCheckpoints(directory) {
  const memory = new Map()
  const writes = new Map()
  const path = name => join(directory, name + '.json')

  async function read(name) {
    await writes.get(name)
    if (!directory) return structuredClone(memory.get(name))
    try {
      const checkpoint = JSON.parse(await readFile(path(name), 'utf8'))
      if (checkpoint.state?.id !== 'beads' || !Number.isSafeInteger(checkpoint.round)
          || !Array.isArray(checkpoint.state.cells)) throw new Error('Invalid bead checkpoint')
      return checkpoint
    } catch (error) {
      if (error.code !== 'ENOENT') throw error
    }
  }

  async function save(name, checkpoint) {
    if (!directory) {
      memory.set(name, structuredClone(checkpoint))
      return
    }
    const file = path(name)
    const temporary = file + '.' + randomUUID() + '.tmp'
    const payload = JSON.stringify(checkpoint)
    const commit = (writes.get(name) ?? Promise.resolve()).catch(() => {}).then(async () => {
      await mkdir(directory, { recursive: true, mode: 0o700 })
      try {
        const handle = await open(temporary, 'wx', 0o600)
        try {
          await handle.writeFile(payload)
          await handle.sync()
        } finally { await handle.close() }
        await rename(temporary, file)
      } finally {
        await unlink(temporary).catch(error => { if (error.code !== 'ENOENT') throw error })
      }
    })
    writes.set(name, commit)
    try {
      await commit
    } finally {
      if (writes.get(name) === commit) writes.delete(name)
    }
  }

  return {
    has(code) { return writes.has(code) || (directory ? existsSync(path(code)) : memory.has(code)) },
    read, save,
    readSession: (code, id) => read(code + '-' + id),
    saveSession: (code, id, session) => save(code + '-' + id, session),
    close() { return Promise.allSettled(writes.values()) }
  }
}
