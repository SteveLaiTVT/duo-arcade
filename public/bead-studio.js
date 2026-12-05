import { defaultCrop, demoCat, photoCrop, readPhoto } from './bead-art.js'
import { bindCropDialog, cropDialogMarkup } from './bead-crop.js'
import { artworkSizes, drawAvatar, drawPair, drawPoster, frames, pngScale, resolveFrame } from './bead-frame.js'
import { assembleGif } from './bead-gif.js'
import { icon } from './icons.js'

const modes = { avatar: ['大头贴', 'gem'], poster: ['双人海报', 'people'], pair: ['CP 头像', 'heart'] }
const fileLimit = 20 * 1024 * 1024

function fileImage(url) {
  const image = new Image()
  image.src = url
  return image.decode().then(() => image)
}

function referenceImage(source) {
  const canvas = document.createElement('canvas')
  const scale = Math.min(1, 768 / Math.max(source.naturalWidth, source.naturalHeight))
  canvas.width = Math.max(1, Math.round(source.naturalWidth * scale))
  canvas.height = Math.max(1, Math.round(source.naturalHeight * scale))
  const ctx = canvas.getContext('2d')
  ctx.fillStyle = '#fff'
  ctx.fillRect(0, 0, canvas.width, canvas.height)
  ctx.drawImage(source, 0, 0, canvas.width, canvas.height)
  return canvas.toDataURL('image/jpeg', .84)
}

function toPNG(canvas) {
  return new Promise((resolve, reject) => canvas.toBlob(blob => blob ? resolve(blob) : reject(Error('导出失败')), 'image/png'))
}

function download(blob, filename) {
  const link = document.createElement('a')
  link.href = URL.createObjectURL(blob)
  link.download = filename
  document.body.append(link)
  link.click()
  link.remove()
  const url = link.href
  setTimeout(() => URL.revokeObjectURL(url), 30000)
}

async function requestImage(data, signal) {
  const response = await fetch('/api/beads/generate', {
    method: 'POST', headers: { 'Content-Type': 'application/json' }, signal,
    body: JSON.stringify(data)
  })
  if (!response.ok) throw Error((await response.json().catch(() => null))?.error || '生图失败，请稍后再试。')
  return response.blob()
}

function picker(slot, name) {
  return `<div class="bead-photo" data-photo="${slot}">
    <label class="bead-file"><input data-file="${slot}" type="file" accept="image/png,image/jpeg,image/webp,image/avif,image/gif,image/heic,image/heif">
      ${icon(slot ? 'people' : 'gem')}<span><strong>${name}</strong><small data-filename></small></span>${icon('go')}
    </label>
    <button type="button" class="icon-btn bead-remove" data-remove="${slot}" aria-label="移除${name}" hidden>${icon('close')}</button>
  </div>`
}

export function mountBeadStudio(root, { work, onClose, getConfig, generateImage = requestImage, saveImage = download }) {
  root.innerHTML = `<div class="bead-heading">
    <button class="icon-btn" type="button" data-back aria-label="${work ? '返回豆板' : '返回大厅'}">${icon('back')}</button>
    <div><h1 id="bead-title" tabindex="-1">拼豆工坊</h1><p>把照片变成拼豆，做成头像、海报或拼豆动画。</p></div>
    ${picker(0, '上传照片')}
  </div>
  <div class="bead-layout">
    <section class="bead-preview bead-panel" aria-labelledby="bead-preview-title">
      <div class="bead-preview-bar"><h2 id="bead-preview-title">作品预览</h2><span class="bead-source" data-source></span></div>
      <div class="bead-modes" role="group" aria-label="作品类型">
        ${Object.entries(modes).map(([key, [name, glyph]]) => `<button data-mode="${key}" type="button" aria-pressed="false">${icon(glyph)}${name}</button>`).join('')}
      </div>
      <div class="bead-crop-actions" data-crop-actions role="group" aria-label="手动裁切" hidden>
        <button type="button" data-edit-crop="0">${icon('target')}<span></span></button>
        <button type="button" data-edit-crop="1">${icon('target')}<span></span></button>
      </div>
      <div class="bead-preview-mat">
        <canvas data-art role="img" aria-label="拼豆作品预览"></canvas>
        <img data-animation alt="拼豆逐颗出现的循环动画" hidden>
      </div>
      <div class="bead-preview-info"><span data-stats></span><button type="button" data-play>${icon('play')}<span>播放动画</span></button></div>
      <div class="bead-exports" aria-label="导出作品">
        <button type="button" class="btn primary" data-download="png">${icon('down')}下载高清 PNG</button>
        <button type="button" class="btn primary" data-download="left" hidden>${icon('down')}下载左头像</button>
        <button type="button" class="btn secondary" data-download="right" hidden>${icon('down')}下载右头像</button>
        <button type="button" class="btn secondary" data-download="gif">${icon('replay')}下载 GIF</button>
      </div>
      <p class="bead-resolution" data-export-resolution></p>
      <p class="bead-status" data-status role="status"></p>
    </section>
    <aside class="bead-controls bead-panel" aria-label="拼豆设置">
      <div class="bead-section" data-pair-settings hidden>
        <h2>搭档照片</h2>
        ${picker(1, '加第二张照片')}
        <label class="bead-range" data-split-box hidden><span>自动分界 <output data-split-value>50%</output></span><input data-split type="range" min="25" max="75" value="50"></label>
        <p class="bead-help" data-pair-help hidden>同一张图分成左右两份，各自居中留边。也可以各上传一张。</p>
      </div>
      <div class="bead-section" data-board-settings>
        <h2>豆板设置</h2>
        <div class="bead-art-look" role="group" aria-label="拼豆风格"><button type="button" data-look="pixel" aria-pressed="true">${icon('star')}可爱像素</button><button type="button" data-look="photo" aria-pressed="false">照片还原</button></div>
        <label class="bead-range"><span>像素格数 <output data-grid-value></output></span><input data-grid type="range" min="8" max="96" step="1" value="24"></label>
        <div class="bead-grid-presets" role="group" aria-label="常用像素格数">${[32,48,64,96].map(size => `<button type="button" data-grid-preset="${size}" aria-pressed="false">${size} 格</button>`).join('')}</div>
        <label class="bead-range"><span>还原度 <output data-fidelity-value></output></span><input data-fidelity type="range" min="0" max="100" value="72"></label>
        <div class="bead-range-notes"><span>简化颜色</span><span>保留更多颜色</span></div>
        <label class="bead-reference" data-background-option hidden><input type="checkbox" data-background>保留原背景</label>
      </div>
      <div class="bead-section">
        <h2>画框</h2>
        <div class="bead-frames" role="group" aria-label="画框风格">
          ${Object.entries(frames).map(([key, frame]) => `<button type="button" data-frame="${key}" aria-pressed="false">
            <i class="bead-frame-swatch" aria-hidden="true" style="--sample-paper:${frame.paper};--sample-edge:${frame.color};--sample-main:${frame.art};--sample-partner:${frame.partner?.art || frame.art}"></i>
            ${frame.name}</button>`).join('')}
        </div>
        <label data-description-box hidden>画框描述<input type="text" data-description maxlength="70" placeholder="例如 草帽田园、桃粉爱心、深蓝星空"></label>
        <label data-caption-box>对话框文字<input type="text" data-caption maxlength="28" placeholder="例如 今天也一起发光"></label>
        <div class="bead-signatures" data-signatures><label>签名 A<input type="text" data-sign-a maxlength="16" placeholder="你的昵称"></label><label>签名 B<input type="text" data-sign-b maxlength="16" placeholder="搭档的昵称"></label></div>
      </div>
      <details class="bead-section bead-ai">
        <summary>${icon('star')}MiniMax 生图<span data-ai-state>检查中</span>${icon('down')}</summary>
        <p class="bead-help" data-ai-help>生成适合拼豆的可爱像素画。</p>
        <form data-ai-form hidden>
          <label>图片描述<textarea data-ai-prompt rows="2" required maxlength="320" placeholder="例如 一对戴草帽的小猫，分别戴红帽带和绿帽带"></textarea></label>
          <label class="bead-reference" data-reference-box hidden><input type="checkbox" data-reference>将第一张照片发送给 MiniMax 作参考</label>
          <label data-password-box hidden>双人口令<input data-password type="password" maxlength="256" autocomplete="off"></label>
          <button class="btn secondary" type="submit">${icon('star')}生成拼豆素材</button>
        </form>
      </details>
    </aside>
  </div>${cropDialogMarkup}`

  const $ = selector => root.querySelector(selector)
  const canvas = $('[data-art]'), animation = $('[data-animation]')
  const grid = $('[data-grid]'), fidelity = $('[data-fidelity]'), split = $('[data-split]')
  const status = $('[data-status]')
  const cropDialog = $('.bead-crop-dialog'), openCrop = bindCropDialog(cropDialog)
  const cropButtons = [...root.querySelectorAll('[data-edit-crop]')]
  const photos = [], names = [], version = [0, 0]
  const savedCrops = new WeakMap()
  let mode = 'poster', style = 'straw', look = 'pixel', arts, frame, signatures, caption
  let task, stopped = false, gifBlob, animationURL, choseGrid = false
  let pendingRender = 0
  const say = message => { status.textContent = message }
  const isDemo = () => !photos[0] && !work
  const sign = () => [$('[data-sign-a]').value.trim(), $('[data-sign-b]').value.trim()]

  function setPhoto(slot, image, name) {
    if (!choseGrid && !photos[0] && !photos[1]) grid.value = '64'
    photos[slot] = image
    names[slot] = name
    render()
  }

  function stopAnimation() {
    if (animationURL) URL.revokeObjectURL(animationURL)
    animationURL = undefined
    animation.hidden = true
    animation.removeAttribute('src')
    canvas.hidden = false
    $('[data-play] span').textContent = '播放动画'
  }

  function paint() {
    stopAnimation()
    gifBlob = undefined
    frame = resolveFrame(style, $('[data-description]').value)
    root.dataset.frame = style
    caption = $('[data-caption]').value.trim()
    signatures = sign()
    if (isDemo() && !photos[1] && !caption) caption = '一起发光'
    drawCurrent(canvas)
  }

  function drawCurrent(target, scale = 1, side) {
    if (side !== undefined) drawAvatar(target, arts[side], frame, signatures[side], side, scale)
    else if (mode === 'poster') drawPoster(target, arts, frame, signatures, caption, scale)
    else if (mode === 'pair') drawPair(target, arts, frame, signatures)
    else drawAvatar(target, arts[0], frame, '', 0, scale)
  }

  function photoTiles() {
    const separate = Boolean(photos[1])
    let sources
    if (mode === 'pair') sources = [[0, separate ? 'portrait' : 'left', '裁切左头像'],
      [separate ? 1 : 0, separate ? 'portrait' : 'right', '裁切右头像']]
    else if (mode === 'poster') sources = [[0, separate ? 'portrait' : 'contain', '裁切海报主图'], [1, 'portrait', '裁切搭档照片']]
    else sources = [[0, 'full', '裁切头像']]
    return sources.map(([slot, view, label], i) => {
      const image = photos[slot], key = `${mode}:${i}`
      return { slot, view, label, image, key, crop: image && savedCrops.get(image)?.get(key) }
    })
  }

  function render() {
    cancelAnimationFrame(pendingRender)
    pendingRender = 0
    const size = Number(grid.value), detail = Number(fidelity.value), boundary = Number(split.value)
    const source = photos[0]
    const keepBackground = $('[data-background]').checked
    const tiles = photoTiles()
    const [primary, second] = tiles.map(({ image, view, crop }) => image
      ? readPhoto(image, size, detail, { view, split: boundary, keepBackground, look, crop }) : null)
    if (mode === 'pair' && !primary && !second && work) arts = ['left', 'right'].map(side => splitArtwork(work, side, boundary))
    else {
      const main = primary || work || demoCat(size, false, detail)
      const partner = second || (mode !== 'avatar' && isDemo() ? demoCat(size, true, detail) : null)
      arts = partner ? [main, partner] : [main]
    }

    root.dataset.mode = mode
    $('[data-crop-actions]').hidden = !tiles.some(tile => tile.image)
    for (const [i, button] of cropButtons.entries()) {
      const tile = tiles[i]
      button.hidden = !tile?.image
      if (!tile?.image) continue
      button.querySelector('span').textContent = tile.label
      button.classList.toggle('has-crop', Boolean(tile.crop))
    }
    $('[data-board-settings]').hidden = Boolean(work && !source && !photos[1])
    $('[data-background-option]').hidden = !source && !second
    $('[data-grid-value]').textContent = `${size} × ${size}`
    $('[data-fidelity-value]').textContent = `${detail}%`
    $('[data-split-value]').textContent = `${boundary}%`
    $('[data-split-box]').hidden = mode !== 'pair' || Boolean(photos[1]) || isDemo() || tiles.every(tile => tile.crop)
    $('[data-pair-help]').hidden = mode !== 'pair' || Boolean(photos[1])
    $('[data-pair-settings]').hidden = mode === 'avatar' || !source && !work
    $('[data-reference-box]').hidden = !source
    $('[data-caption-box]').hidden = mode !== 'poster'
    $('[data-signatures]').hidden = mode === 'avatar'
    $('[data-download="png"]').hidden = mode === 'pair'
    for (const side of ['left', 'right']) $(`[data-download="${side}"]`).hidden = mode !== 'pair'
    const resolution = artworkSizes[mode === 'poster' ? 'poster' : 'avatar'].map(value => value * pngScale).join(' × ')
    $('[data-export-resolution]').textContent = `高清 PNG · ${resolution} 像素${mode === 'pair' ? ' / 张' : ''}`
    $('[data-source]').textContent = source ? names[0] : work ? (work.label || '已完成的豆板') : '示例图案'
    for (const [slot, fallback] of ['从设备选一张图片', '各放一位角色'].entries()) {
      const panel = $(`[data-photo="${slot}"]`)
      panel.querySelector('[data-filename]').textContent = names[slot] || fallback
      panel.querySelector('[data-remove]').hidden = !photos[slot]
    }
    const dimensions = [...new Set(arts.map(art => `${art.size} × ${art.size}`))].join(' / ')
    const colors = new Set(arts.flatMap(art => Array.from(new Set(art.cells)).filter(Boolean).map(i => art.palette[i]))).size
    $('[data-stats]').textContent = `${dimensions} 格 · ${colors} 种豆色${arts.some(art => art.removedBackground) ? ' · 纯色背景已留空' : ''}`
    for (const button of root.querySelectorAll('[data-mode]')) button.setAttribute('aria-pressed', String(button.dataset.mode === mode))
    for (const button of root.querySelectorAll('[data-frame]')) button.setAttribute('aria-pressed', String(button.dataset.frame === style))
    for (const button of root.querySelectorAll('[data-look]')) button.setAttribute('aria-pressed', String(button.dataset.look === look))
    for (const button of root.querySelectorAll('[data-grid-preset]')) button.setAttribute('aria-pressed', String(Number(button.dataset.gridPreset) === size))
    $('[data-description-box]').hidden = style !== 'custom'
    paint()
  }

  function queueRender() {
    if (!pendingRender) pendingRender = requestAnimationFrame(render)
  }

  function gif() {
    const pixel = document.createElement('canvas').getContext('2d', { willReadFrequently: true })
    pixel.fillStyle = frame.art
    pixel.fillRect(0, 0, 1, 1)
    return gifBlob ||= assembleGif(arts, Array.from(pixel.getImageData(0, 0, 1, 1).data.slice(0, 3)))
  }

  root.querySelectorAll('[data-file]').forEach(input => input.addEventListener('change', async () => {
    const [file] = input.files, slot = Number(input.dataset.file)
    input.value = ''
    if (!file) return
    const id = ++version[slot]
    if (file.size > fileLimit) return say('请选择 20 MB 以内的图片。')
    if (slot === 0) task?.abort()
    const url = URL.createObjectURL(file)
    try {
      const image = await fileImage(url)
      if (stopped || id !== version[slot]) return
      setPhoto(slot, image, file.name)
      say('照片已转换为拼豆。')
    } catch {
      if (!stopped && id === version[slot]) say('这张图无法读取，请换一张 PNG、JPG 或 WebP 图片。')
    } finally { URL.revokeObjectURL(url) }
  }))

  grid.addEventListener('input', () => { choseGrid = true; queueRender() })
  for (const field of [fidelity, split]) field.addEventListener('input', queueRender)
  $('[data-background]').addEventListener('change', render)
  for (const field of ['description', 'caption', 'sign-a', 'sign-b']) $(`[data-${field}]`).addEventListener('input', paint)
  root.querySelectorAll('[data-mode]').forEach(button => button.onclick = () => { mode = button.dataset.mode; render() })
  root.querySelectorAll('[data-frame]').forEach(button => button.onclick = () => { style = button.dataset.frame; render() })
  root.querySelectorAll('[data-look]').forEach(button => button.onclick = () => { look = button.dataset.look; render() })
  root.querySelectorAll('[data-grid-preset]').forEach(button => button.onclick = () => {
    grid.value = button.dataset.gridPreset
    choseGrid = true
    render()
  })
  cropButtons.forEach((button, index) => button.onclick = () => {
    const tile = photoTiles()[index]
    if (!tile?.image) return
    const { image, key, label, view, slot, crop } = tile
    const { naturalWidth: width, naturalHeight: height } = image
    const initial = crop || defaultCrop(width, height, photoCrop(width, height, view, Number(split.value)))
    openCrop(image, label, initial, selection => {
      if (photos[slot] !== image) return
      const crops = savedCrops.get(image) || new Map()
      if (selection) crops.set(key, selection)
      else crops.delete(key)
      savedCrops.set(image, crops)
      render()
      say(selection ? '已应用裁切。' : '已恢复自动取景。')
    })
  })
  root.querySelectorAll('[data-remove]').forEach(button => button.onclick = () => {
    const slot = Number(button.dataset.remove)
    version[slot]++
    if (slot === 0) { task?.abort(); version[1]++; photos[1] = names[1] = undefined }
    photos[slot] = names[slot] = undefined
    say('照片已移除。')
    render()
  })
  $('[data-back]').onclick = onClose
  $('[data-play]').onclick = () => {
    if (animationURL) { stopAnimation(); return }
    animationURL = URL.createObjectURL(gif())
    animation.src = animationURL
    animation.hidden = false
    canvas.hidden = true
    $('[data-play] span').textContent = '返回静态图'
  }
  root.querySelectorAll('[data-download]').forEach(button => button.onclick = async () => {
    const kind = button.dataset.download
    try {
      if (pendingRender) render()
      const filename = kind === 'gif' ? 'duo-beads.gif' : `duo-beads-${kind === 'png' ? mode : kind}.png`
      let blob
      if (kind === 'gif') blob = gif()
      else {
        const image = document.createElement('canvas')
        const side = kind === 'png' ? undefined : Number(kind === 'right')
        drawCurrent(image, pngScale, side)
        blob = await toPNG(image)
      }
      const exported = await saveImage(blob, filename)
      if (exported !== false) say('已导出 ' + filename)
    } catch (error) { say(error.message || '导出失败，请再试一次。') }
  })

  const aiForm = $('[data-ai-form]')
  const aiStatus = $('[data-ai-state]')
  getConfig().then(settings => {
    if (stopped) return
    aiForm.hidden = !settings?.beadsAI
    aiStatus.textContent = settings?.beadsAI ? '可用' : '待启用'
    if (!settings?.beadsAI) $('[data-ai-help]').textContent = '服务器启用 MiniMax 后，可以用描述或参考照片生成拼豆素材。'
    $('[data-password-box]').hidden = !settings?.locked
  })
  aiForm.onsubmit = async event => {
    event.preventDefault()
    if (task) return
    const prompt = $('[data-ai-prompt]').value.trim()
    if (!prompt) { say('请先输入图片描述。'); return }
    const request = new AbortController()
    task = request
    const submit = aiForm.querySelector('button')
    submit.disabled = true
    aiStatus.textContent = '正在生成'
    say('MiniMax 正在生成拼豆素材。')
    try {
      const reference = photos[0] && $('[data-reference]').checked ? referenceImage(photos[0]) : undefined
      const blob = await generateImage({ prompt, reference, pair: mode === 'pair', password: $('[data-password]').value }, request.signal)
      const url = URL.createObjectURL(blob)
      try {
        const image = await fileImage(url)
        if (stopped || request.signal.aborted) return
        version[0]++
        setPhoto(0, image, 'MiniMax 拼豆素材')
        say('生图完成，已转换为拼豆。')
      } finally { URL.revokeObjectURL(url) }
    } catch (error) {
      if (!request.signal.aborted) say(error.message || '生图失败，请稍后再试。')
    } finally {
      task = undefined
      submit.disabled = false
      aiStatus.textContent = '可用'
    }
  }

  render()
  $('#bead-title').focus({ preventScroll: true })
  return () => {
    stopped = true
    task?.abort()
    cancelAnimationFrame(pendingRender)
    if (cropDialog.open) cropDialog.close()
    stopAnimation()
    root.replaceChildren()
  }
}

function splitArtwork(art, side, split) {
  const cut = Math.max(1, Math.min(art.size - 1, Math.round(art.size * split / 100)))
  const size = art.size
  const width = side === 'left' ? cut : size - cut
  const left = side === 'left' ? 0 : cut
  const inset = Math.floor((size - width) / 2)
  const cells = new Uint8Array(size * size)
  for (let row = 0; row < size; row++) {
    for (let x = 0; x < width; x++) cells[row * size + inset + x] = art.cells[row * size + left + x]
  }
  return { size, palette: art.palette, cells }
}
