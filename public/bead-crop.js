import { icon } from './icons.js'
import { constrainCrop, cropBounds, minimumCropSpan } from './bead-art.js'

export const cropDialogMarkup = `<dialog class="bead-crop-dialog" aria-labelledby="bead-crop-title">
  <div class="dialog-body">
    <div class="dialog-head"><h2 id="bead-crop-title">裁切原图</h2><button class="icon-btn" type="button" data-crop-cancel aria-label="关闭裁切">${icon('close')}</button></div>
    <p id="bead-crop-help" class="bead-help">拖动选框取景。用键盘时可按方向键移动。</p>
    <div class="bead-crop-stage" tabindex="0" role="group" aria-label="原图裁切选框" aria-describedby="bead-crop-help">
      <canvas data-crop-image aria-hidden="true"></canvas><div class="bead-crop-window" aria-hidden="true"></div>
    </div>
    <label class="bead-range"><span>裁切范围 <output data-crop-range-value></output></span><input data-crop-range type="range" min="${minimumCropSpan * 100}" max="100" step="1"></label>
    <div class="bead-crop-footer"><button type="button" class="btn secondary" data-crop-auto>恢复自动取景</button><button type="button" class="btn primary" data-crop-apply>应用裁切</button></div>
  </div>
</dialog>`

export function bindCropDialog(dialog) {
  const stage = dialog.querySelector('.bead-crop-stage'), overlay = dialog.querySelector('.bead-crop-window')
  const canvas = dialog.querySelector('[data-crop-image]'), range = dialog.querySelector('[data-crop-range]')
  const output = dialog.querySelector('[data-crop-range-value]')
  let edit, drag

  function update(selection) {
    const { width, height } = edit
    edit.selection = constrainCrop(width, height, selection)
    const [x, y, side] = cropBounds(width, height, edit.selection)
    Object.assign(overlay.style, {
      left: `${x / width * 100}%`, top: `${y / height * 100}%`,
      width: `${side / width * 100}%`, height: `${side / height * 100}%`
    })
    range.value = Math.round(edit.selection.span * 100)
    output.textContent = `${range.value}%`
  }

  function point(event) {
    const box = stage.getBoundingClientRect()
    return { x: (event.clientX - box.left) / box.width, y: (event.clientY - box.top) / box.height }
  }

  stage.addEventListener('pointerdown', event => {
    if (!edit || drag || event.button !== 0) return
    const { width, height, selection } = edit
    const p = point(event)
    const [x, y, side] = cropBounds(width, height, selection)
    const inside = p.x * width >= x && p.x * width <= x + side && p.y * height >= y && p.y * height <= y + side
    drag = { id: event.pointerId, x: inside ? selection.x - p.x : 0, y: inside ? selection.y - p.y : 0 }
    stage.setPointerCapture(event.pointerId)
    stage.focus({ preventScroll: true })
    if (!inside) update({ ...selection, ...p })
  })
  stage.addEventListener('pointermove', event => {
    if (!drag || drag.id !== event.pointerId) return
    const p = point(event)
    update({ ...edit.selection, x: p.x + drag.x, y: p.y + drag.y })
  })
  for (const event of ['pointerup', 'pointercancel', 'lostpointercapture']) stage.addEventListener(event, () => { drag = undefined })

  const directions = { ArrowLeft: [-1, 0], ArrowRight: [1, 0], ArrowUp: [0, -1], ArrowDown: [0, 1] }
  stage.addEventListener('keydown', event => {
    const direction = directions[event.key]
    if (!edit || !direction) return
    event.preventDefault()
    const { selection, width, height } = edit
    const shift = Math.min(width, height) * (event.shiftKey ? .08 : .015)
    update({ ...selection, x: selection.x + direction[0] * shift / width, y: selection.y + direction[1] * shift / height })
  })
  range.addEventListener('input', () => update({ ...edit.selection, span: Number(range.value) / 100 }))

  function finish(selection) {
    const { onApply } = edit
    dialog.close()
    onApply(selection)
  }
  dialog.querySelector('[data-crop-cancel]').onclick = () => dialog.close()
  dialog.querySelector('[data-crop-auto]').onclick = () => finish(null)
  dialog.querySelector('[data-crop-apply]').onclick = () => finish(edit.selection)
  dialog.addEventListener('close', () => { edit = drag = undefined })

  return (image, title, selection, onApply) => {
    const width = image.naturalWidth, height = image.naturalHeight
    const scale = Math.min(720 / width, 480 / height, 1)
    canvas.width = Math.max(1, Math.round(width * scale))
    canvas.height = Math.max(1, Math.round(height * scale))
    stage.style.setProperty('--crop-ratio', width / height)
    stage.style.setProperty('--crop-width', `${canvas.width}px`)
    canvas.getContext('2d').drawImage(image, 0, 0, canvas.width, canvas.height)
    dialog.querySelector('#bead-crop-title').textContent = title
    edit = { width, height, onApply }
    update(selection)
    dialog.showModal()
    stage.focus({ preventScroll: true })
  }
}
