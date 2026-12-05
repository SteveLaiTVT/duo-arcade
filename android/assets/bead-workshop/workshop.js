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
      <button class="secondary" type="button" data-pick>从相册选图</button>
      <input type="file" accept="image/*" hidden data-photo>
      <form>
        <label>描述想拼的图案
          <textarea maxlength="320" rows="2" required placeholder="例如 一对戴草帽的小猫"></textarea>
        </label>
        <button class="primary" type="submit">生成参考图</button>
      </form>
      <p class="status" role="status"></p>
      ${native.hasRoomWorks() ? `<section class="room-works">
        <div class="works-heading"><h2>房间作品</h2><span data-code></span></div>
        <div class="works-list" data-works></div>
        <button class="secondary" type="button" data-more hidden>加载更多</button>
      </section>` : ''}
    </div>`)
  const picker = screen.querySelector('[data-photo]')
  const upload = screen.querySelector('[data-pick]')
  const form = screen.querySelector('form')
  const submit = form.querySelector('button')
  const status = screen.querySelector('.status')
  upload.onclick = () => picker.click()

  let busy = false
  function setBusy(value) {
    busy = upload.disabled = submit.disabled = value
    for (const button of screen.querySelectorAll('.work-card')) button.disabled = value
  }

  async function replace(source, title, waiting) {
    if (busy) return
    setBusy(true)
    status.textContent = waiting
    try {
      const image = await imageFrom(await source())
      const { size, palette, cells } = readPhoto(image, workshopGridSize, 82, { view: 'portrait', look: 'pixel' })
      const used = [0, ...Array.from(new Set(cells)).filter(Boolean).sort((a, b) => a - b)]
      if (used.length === 1) throw new Error('这张图没有可拼的像素，请换一张。')
      await request('useReference', [JSON.stringify({
        size, title, palette: used.map(index => palette[index]), target: Array.from(cells, index => used.indexOf(index))
      })])
    } catch (error) {
      status.textContent = error.message || '无法读取这张图，请换一张。'
    } finally {
      setBusy(false)
    }
  }

  picker.onchange = () => {
    const file = picker.files[0]
    picker.value = ''
    if (file) replace(() => file, file.name.replace(/\.[^.]+$/, ''), '正在转换参考图…')
  }
  form.onsubmit = event => {
    event.preventDefault()
    const prompt = form.querySelector('textarea').value.trim()
    if (!prompt || submit.disabled) return
    replace(async () => {
      const { type, base64 } = await request('generate', [JSON.stringify({ prompt, layout: 'board' })])
      return new Blob([Uint8Array.from(atob(base64), char => char.charCodeAt(0))], { type })
    }, prompt, '正在生成适合豆板的参考图…')
  }

  if (!native.hasRoomWorks()) return
  const works = screen.querySelector('[data-works]')
  const more = screen.querySelector('[data-more]')
  let offset = 0
  async function openWork(id) {
    if (busy) return
    setBusy(true)
    status.textContent = '正在恢复这张作品…'
    try { await request('openWork', [id]) }
    catch (error) { status.textContent = error.message }
    finally { setBusy(false) }
  }
  async function loadWorks() {
    more.disabled = true
    try {
      const page = await request('listWorks', [offset])
      if (!offset) {
        screen.querySelector('[data-code]').textContent = page.code
        works.replaceChildren(workCard(page.current, true, openWork))
      }
      for (const work of page.works) works.append(workCard(work, false, openWork))
      offset = page.next
      more.hidden = offset === null
      setBusy(busy)
    } catch (error) {
      status.textContent = error.message
      more.textContent = '重试读取作品'
      more.hidden = false
    } finally { more.disabled = false }
  }
  more.onclick = loadWorks
  loadWorks()
}

function workCard(work, current, open) {
  const card = document.createElement(current ? 'div' : 'button')
  card.className = current ? 'work-current' : 'work-card'
  if (!current) {
    card.type = 'button'
    card.onclick = () => open(work.id)
  }
  const thumb = document.createElement('canvas')
  thumb.width = thumb.height = 16
  const ink = thumb.getContext('2d')
  for (const [i, code] of [...work.preview].entries()) {
    const color = parseInt(code, 24)
    if (!color) continue
    ink.fillStyle = work.colors[color]
    ink.fillRect(i % 16, Math.floor(i / 16), 1, 1)
  }
  const text = document.createElement('span')
  const name = document.createElement('strong')
  name.textContent = work.title
  const meta = document.createElement('small')
  meta.textContent = `${current ? '当前作品' : new Date(work.updatedAt).toLocaleDateString()} · ${work.correct} / ${work.total} 颗`
  text.append(name, meta)
  card.append(thumb, text)
  return card
}

const finishes = { raw: '原豆', flat: '平烫', glitter: '细闪烫', terry: '毛巾烫' }

function drawFinishedBeads(board, work, finish) {
  const edge = board.width
  const ink = board.getContext('2d')
  const scale = Math.floor(edge * .94 / work.size)
  const margin = (edge - work.size * scale) / 2
  ink.clearRect(0, 0, edge, edge)
  for (const [i, color] of work.cells.entries()) {
    if (!color) continue
    const x = margin + i % work.size * scale, y = margin + Math.floor(i / work.size) * scale
    ink.fillStyle = work.palette[color]
    if (finish === 'raw') {
      ink.beginPath()
      ink.arc(x + scale / 2, y + scale / 2, scale * .47, 0, Math.PI * 2)
      ink.moveTo(x + scale * .64, y + scale / 2)
      ink.arc(x + scale / 2, y + scale / 2, scale * .14, 0, Math.PI * 2)
      ink.fill('evenodd')
      continue
    }
    ink.fillRect(x, y, scale, scale)
    if (finish === 'glitter') {
      const fleck = Math.imul(i + 1, 0x9e3779b9) >>> 0
      const dx = .16 + (fleck & 15) * .042, dy = .16 + (fleck >>> 6 & 15) * .042
      ink.fillStyle = 'rgba(255, 253, 230, .63)'
      ink.fillRect(x + scale * dx, y + scale * dy, Math.max(1, scale * .12), Math.max(1, scale * .12))
      if (fleck % 7 === 0) {
        ink.fillStyle = 'rgba(255, 252, 219, .8)'
        ink.fillRect(x + scale * .64, y + scale * .28, scale * .26, scale * .07)
        ink.fillRect(x + scale * .735, y + scale * .185, scale * .07, scale * .26)
      }
    } else if (finish === 'terry') {
      ink.lineWidth = Math.max(1, scale * .065)
      ink.strokeStyle = 'rgba(77, 45, 40, .26)'
      ink.beginPath()
      for (const [dx, dy] of [[.29, .29], [.75, .44], [.42, .79]]) {
        ink.moveTo(x + scale * (dx + .11), y + scale * dy)
        ink.arc(x + scale * dx, y + scale * dy, scale * .11, 0, Math.PI * 2)
      }
      ink.stroke()
      ink.fillStyle = 'rgba(255, 251, 225, .38)'
      ink.fillRect(x + scale * .22, y + scale * .15, scale * .16, scale * .06)
      ink.fillRect(x + scale * .66, y + scale * .3, scale * .16, scale * .06)
    }
  }
}

function finishWork(work) {
  openScreen('烫豆成品', `
    <div class="finished">
      <canvas class="work-preview" aria-label="拼豆作品预览"></canvas>
      <form>
        <fieldset class="finish-options">
          <legend>烫豆效果</legend>
          <div class="finish-choices">${Object.entries(finishes).map(([value, label]) =>
            `<button type="button" data-finish="${value}" aria-pressed="false">${label}</button>`).join('')}</div>
        </fieldset>
        <label>签名 1 <input maxlength="16"></label>
        <label>签名 2 <input maxlength="16"></label>
        <button class="primary" type="submit">保存图片</button>
        <p class="status" role="status"></p>
      </form>
    </div>`)
  if (native.canChooseReference()) {
    const reference = document.createElement('button')
    reference.type = 'button'
    reference.className = 'secondary works-shortcut'
    reference.textContent = '房间作品'
    reference.onclick = () => native.chooseReference()
    screen.querySelector('header').append(reference)
  }
  const inputs = [...screen.querySelectorAll('input')]
  const form = screen.querySelector('form')
  const submit = form.querySelector('button')
  const status = screen.querySelector('.status')
  const preview = screen.querySelector('canvas')
  const board = document.createElement('canvas')
  board.width = board.height = 1536
  const styles = [...form.querySelectorAll('[data-finish]')]
  const receivedFinish = native.finishStyle()
  let finish = Object.hasOwn(finishes, receivedFinish) ? receivedFinish : 'raw'
  let update = 0, changingFinish = false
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

  function paintFinish(value) {
    for (const button of styles) button.setAttribute('aria-pressed', String(button.dataset.finish === value))
    drawFinishedBeads(board, work, value)
    draw()
  }

  window.beadWorkshopFinish = value => {
    if (!Object.hasOwn(finishes, value)) return
    update++
    finish = value
    paintFinish(finish)
  }
  for (const button of styles) button.onclick = async () => {
    const value = button.dataset.finish
    if (changingFinish || submit.disabled || value === finish) return
    const version = update
    changingFinish = submit.disabled = true
    styles.forEach(option => { option.disabled = true })
    paintFinish(value)
    try {
      if (native.sharesFinish()) await request('finish', [value])
      if (version === update) finish = value
      status.textContent = ''
    } catch (error) { status.textContent = error.message }
    finally {
      changingFinish = submit.disabled = false
      styles.forEach(option => { option.disabled = false })
      paintFinish(finish)
    }
  }
  form.oninput = draw
  paintFinish(finish)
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
