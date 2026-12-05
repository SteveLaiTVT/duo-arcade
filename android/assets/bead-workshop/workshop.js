import { readPhoto } from './bead-art.js'
import { workshopGridSize } from './games.js'

const native = window.BeadWorkshop
const screen = document.querySelector('#bead-workshop')
const requests = new Map()
let nextId = 0

window.beadWorkshopReply = (id, result, error) => {
  const pending = requests.get(id)
  if (!pending) return
  requests.delete(id)
  if (error) pending.reject(new Error(error))
  else pending.resolve(result)
}

function request(method, args = []) {
  return new Promise((resolve, reject) => {
    const id = ++nextId
    requests.set(id, { resolve, reject })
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

function openScreen(title, content) {
  screen.innerHTML = `<header><button class="back" type="button" aria-label="返回豆板">‹</button><h1>${title}</h1></header>${content}`
  screen.querySelector('.back').onclick = () => native.close()
}

function imageFrom(blob) {
  const url = URL.createObjectURL(blob)
  const image = new Image()
  image.src = url
  return image.decode().then(() => image, () => { throw new Error('无法读取这张图片，请换一张。') })
    .finally(() => URL.revokeObjectURL(url))
}

function chooseReference() {
  openScreen('换参考图', `
    <div class="reference">
      <p>${workshopGridSize} × ${workshopGridSize} 格</p>
      <button class="secondary" type="button" data-pick>从相册选图</button>
      <input type="file" accept="image/*" hidden data-photo>
      <form>
        <label>描述想拼的图案
          <textarea maxlength="320" rows="2" required placeholder="例如 一对戴草帽的小猫"></textarea>
        </label>
        <button class="primary" type="submit">生成参考图</button>
      </form>
      <p class="status" role="status"></p>
    </div>`)
  const picker = screen.querySelector('[data-photo]')
  const upload = screen.querySelector('[data-pick]')
  const form = screen.querySelector('form')
  const submit = form.querySelector('button')
  const status = screen.querySelector('.status')
  upload.onclick = () => picker.click()

  async function replace(source, waiting) {
    upload.disabled = submit.disabled = true
    status.textContent = waiting
    try {
      const image = await imageFrom(await source())
      const { size, palette, cells } = readPhoto(image, workshopGridSize, 82, { view: 'contain', look: 'pixel' })
      const used = [0, ...Array.from(new Set(cells)).filter(Boolean).sort((a, b) => a - b)]
      if (used.length === 1) throw new Error('这张图没有可拼的像素，请换一张。')
      await request('useReference', [JSON.stringify({
        size, palette: used.map(index => palette[index]), target: Array.from(cells, index => used.indexOf(index))
      })])
    } catch (error) {
      status.textContent = error.message || '无法读取这张图，请换一张。'
    } finally {
      upload.disabled = submit.disabled = false
    }
  }

  picker.onchange = () => {
    const file = picker.files[0]
    picker.value = ''
    if (file) replace(() => file, '正在转换参考图…')
  }
  form.onsubmit = event => {
    event.preventDefault()
    const prompt = form.querySelector('textarea').value.trim()
    if (!prompt || submit.disabled) return
    replace(async () => {
      const { type, base64 } = await request('generate', [JSON.stringify({ prompt, layout: 'board' })])
      return new Blob([Uint8Array.from(atob(base64), char => char.charCodeAt(0))], { type })
    }, 'MiniMax 正在生成参考图…')
  }
}

function finishWork(work) {
  openScreen('拼豆完成', `
    <div class="finished">
      <canvas aria-label="拼豆作品预览"></canvas>
      <form>
        <label>签名 1 <input maxlength="16" placeholder="留下第一个签名"></label>
        <label>签名 2 <input maxlength="16" placeholder="留下第二个签名"></label>
        <button class="primary" type="submit">保存图片</button>
        <p class="status" role="status"></p>
      </form>
    </div>`)
  const inputs = [...screen.querySelectorAll('input')]
  const form = screen.querySelector('form')
  const submit = form.querySelector('button')
  const status = screen.querySelector('.status')
  const preview = screen.querySelector('canvas')
  const board = document.createElement('canvas')
  board.width = board.height = work.size
  const pixels = board.getContext('2d')
  for (const [i, color] of work.cells.entries()) {
    if (!color) continue
    pixels.fillStyle = work.palette[color]
    pixels.fillRect(i % work.size, Math.floor(i / work.size), 1, 1)
  }
  const mine = inputs[work.seat]
  const peer = mine ? inputs[1 - work.seat] : null
  const names = JSON.parse(native.signatures())
  for (const [i, input] of inputs.entries()) input.value = names[i] || ''
  if (peer) {
    peer.readOnly = true
    peer.placeholder = '等待搭档签名'
  }
  let signed = mine?.value, pending
  async function sign() {
    if (!mine) return
    if (pending) await pending
    const value = mine.value.trim()
    if (value === signed) return
    pending = request('sign', [value]).then(() => { signed = value }).finally(() => { pending = null })
    await pending
  }
  if (mine) {
    mine.onchange = () => sign().catch(error => { status.textContent = error.message })
    window.beadWorkshopSignatures = values => { peer.value = values[1 - work.seat]; draw() }
  }

  function draw() {
    const names = inputs.map(input => input.value.trim())
    const edge = 1536, footer = names.some(Boolean) ? 132 : 0
    preview.width = edge
    preview.height = edge + footer
    const ink = preview.getContext('2d')
    ink.fillStyle = '#fff8ef'
    ink.fillRect(0, 0, edge, preview.height)
    ink.imageSmoothingEnabled = false
    ink.drawImage(board, 0, 0, edge, edge)
    if (footer) {
      ink.fillStyle = '#422c39'
      ink.font = '600 56px sans-serif'
      ink.textBaseline = 'middle'
      ink.fillText(names[0], 76, edge + footer / 2, 640)
      ink.textAlign = 'right'
      ink.fillText(names[1], edge - 76, edge + footer / 2, 640)
    }
  }
  form.oninput = draw
  draw()
  form.onsubmit = async event => {
    event.preventDefault()
    if (submit.disabled) return
    submit.disabled = true
    try {
      // Preserve the signature that is already visible even if the room has since closed.
      await sign().catch(() => {})
      draw()
      const png = await new Promise(resolve => preview.toBlob(resolve, 'image/png'))
      const saved = await request('save', [await encode(png)])
      if (saved) status.textContent = saved === 'gallery' ? '已保存到手机相册。' : '图片已保存。'
    } catch (error) {
      status.textContent = error.message || '图片保存失败，请重试。'
    } finally { submit.disabled = false }
  }
}

const work = JSON.parse(native.artwork())
if (work) finishWork(work)
else chooseReference()
