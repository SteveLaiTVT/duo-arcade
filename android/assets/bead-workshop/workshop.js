import { installIcons } from './icons.js'
import { mountBeadStudio } from './bead-studio.js'

const native = window.BeadWorkshop
const requests = new Map()
let nextId = 0

window.beadWorkshopReply = (id, result, error) => {
  const pending = requests.get(id)
  if (!pending) return
  requests.delete(id)
  pending.clearAbort()
  if (error) pending.reject(new Error(error))
  else pending.resolve(result)
}

function request(method, args = [], signal) {
  return new Promise((resolve, reject) => {
    if (signal?.aborted) { reject(signal.reason); return }
    const id = ++nextId
    const cancel = () => { requests.delete(id); native.cancel(id); reject(signal.reason) }
    const clearAbort = () => signal?.removeEventListener('abort', cancel)
    signal?.addEventListener('abort', cancel, { once: true })
    requests.set(id, { resolve, reject, clearAbort })
    try { native[method](id, ...args) }
    catch (error) { window.beadWorkshopReply(id, null, error.message) }
  })
}

function encode(blob) {
  return new Promise((resolve, reject) => {
    const reader = new FileReader()
    reader.onload = () => resolve(reader.result.split(',', 2)[1])
    reader.onerror = () => reject(reader.error)
    reader.readAsDataURL(blob)
  })
}

installIcons()
mountBeadStudio(document.querySelector('#bead-studio'), {
  work: JSON.parse(native.artwork()),
  onClose: () => native.close(),
  getConfig: () => request('config').catch(() => null),
  generateImage: async (data, signal) => {
    const { type, base64 } = await request('generate', [JSON.stringify(data)], signal)
    return new Blob([Uint8Array.from(atob(base64), char => char.charCodeAt(0))], { type })
  },
  saveImage: async (blob, filename) => request('save', [blob.type, filename, await encode(blob)])
})
