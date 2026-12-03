const deadZone = .13

export function stick(name, label, icon, axis = '') {
  return `<div class="pad-control"><div class="thumb-stick ${axis ? 'axis-' + axis : ''}" data-stick="${name}" role="group" aria-label="${label}">
    <div class="stick-ring" aria-hidden="true"><span class="stick-thumb"><b>${icon}</b></span></div>
  </div><span class="stick-label" aria-hidden="true">${label}</span></div>`
}

export function bindStick(node, { axis = '', move, release, retained = false, initial = { x: 0, y: 0 } }) {
  let finger = null, value = initial, center = null
  const ring = node.querySelector('.stick-ring')
  function paint(x, y) {
    const distance = ring.offsetWidth * .29
    node.style.setProperty('--stick-x', x * distance + 'px')
    node.style.setProperty('--stick-y', y * distance + 'px')
  }
  function set(next) {
    value = next
    paint(next.x, next.y)
  }
  function update(event) {
    const dx = axis === 'y' ? 0 : (event.clientX - center.x) / center.radius
    const dy = axis === 'x' ? 0 : (event.clientY - center.y) / center.radius
    const length = Math.hypot(dx, dy)
    const scale = length ? Math.min(1, Math.max(0, (length - deadZone) / (1 - deadZone))) / length : 0
    const next = { x: dx * scale, y: dy * scale }
    if (next.x !== value.x || next.y !== value.y) {
      set(next)
      move(next)
    }
  }
  function stop(commit = false) {
    const pointer = finger
    finger = null
    node.classList.remove('pressed')
    if (pointer !== null && node.hasPointerCapture(pointer)) node.releasePointerCapture(pointer)
    if (!retained) {
      const last = value
      set({ x: 0, y: 0 })
      if (release) release(last, commit)
      else move(value)
    }
  }
  node.addEventListener('pointerdown', event => {
    if (finger !== null || event.button !== 0) return
    event.preventDefault()
    const bounds = ring.getBoundingClientRect()
    center = { x: bounds.left + bounds.width / 2, y: bounds.top + bounds.height / 2, radius: bounds.width * .43 }
    finger = event.pointerId
    node.setPointerCapture(finger)
    node.classList.add('pressed')
    update(event)
  })
  node.addEventListener('pointermove', event => { if (finger === event.pointerId) update(event) })
  node.addEventListener('pointerup', event => { if (finger === event.pointerId) stop(true) })
  for (const type of ['pointercancel', 'lostpointercapture']) {
    node.addEventListener(type, event => { if (finger === event.pointerId) stop() })
  }
  set(initial)
  return { stop, set, active: () => finger !== null }
}
