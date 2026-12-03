import { huntCharges } from './hunt.js'
import { propTypes } from './hunt-map.js'
import { icon } from './icons.js'

export function huntHeader() {
  return `<div class="hunt-hud">
    <div class="hunt-role"><span id="hunt-role"></span><strong>旧街机仓库</strong></div>
    <div class="hunt-clock"><span class="mono" id="hunt-clock"></span><span id="hunt-phase"></span></div>
    <div class="hunt-status"><span id="hunt-count" class="mono"></span><span id="hunt-charges" aria-hidden="true">
      ${'<i></i>'.repeat(huntCharges)}</span></div>
  </div>`
}

export function huntConsole() {
  return '<div class="hunt-console"><span id="hunt-message" role="status"></span><span id="hunt-disguise"><img alt="" hidden><strong></strong></span></div>'
}

function write(node, value) {
  if (node.textContent !== value) node.textContent = value
}

export function bindHuntHud(root, seat) {
  const el = selector => root.querySelector(selector)
  const role = el('#hunt-role'), phase = el('#hunt-phase'), clock = el('#hunt-clock'), count = el('#hunt-count')
  const lamps = [...root.querySelectorAll('#hunt-charges i')]
  const message = el('#hunt-message'), button = el('[data-stage=hunt-action]'), label = button.querySelector('span')
  const disguise = el('#hunt-disguise'), image = disguise.querySelector('img'), name = disguise.querySelector('strong')
  return (s, phaseName) => {
    const hider = s.hider === seat, left = Math.max(0, Math.ceil(s.until - s.t)), hiding = s.stage === 'hide'
    const guise = s.camera?.guise
    root.dataset.huntRole = hider ? 'hider' : 'seeker'
    write(role, hider ? '躲藏者' : '搜寻者')
    write(phase, hiding ? '躲藏时间' : '搜寻时间')
    write(clock, String(Math.floor(left / 60)).padStart(2, '0') + ':' + String(left % 60).padStart(2, '0'))
    write(count, '第 ' + (s.series + 1) + ' / 2 轮')
    lamps.forEach((lamp, i) => lamp.classList.toggle('lit', i < s.charges))
    disguise.hidden = !guise
    if (guise) {
      const src = '/art/hunt/' + guise + '.webp'
      if (image.getAttribute('src') !== src) image.src = src
      image.hidden = false
      write(name, '已伪装 · ' + propTypes[guise].name)
    }
    const ready = hider ? Boolean(s.copy || guise) : !hiding && s.cooldown <= s.t
    write(label, hider ? (guise ? '解除' : '变身') : '发射')
    button.disabled = !ready || phaseName !== 'playing'
    let text = hider ? '靠近道具并对准，用「变身」复制' : '瞄准可疑道具，普通道具会消耗一格能量'
    if (guise) text = '找到合适的位置，停下就像真的道具'
    if (hider && s.copy) text = '可以变成' + propTypes[s.copy].name
    if (!hider && hiding) text = '入口将在躲藏倒计时结束后打开'
    if (s.message && s.t - s.cueAt < 1.4 && (s.cue !== 'shot' || !hider)) text = s.message
    if (phaseName !== 'playing') text = phaseName === 'finished' ? '' : '等待搭档重连'
    write(message, text)
  }
}

export function huntResult(s, seat, myVote, otherVote) {
  const won = s.result === seat, next = s.series === 0 ? '交换角色' : '再来两轮'
  const title = s.series ? (s.score[0] === s.score[1] ? '两轮打平' : won && s.score[seat] > s.score[1 - seat] ? '你赢下这场' : '搭档赢下这场') :
    won ? '你赢了这一轮' : '搭档赢了这一轮'
  return `<div class="overlay-box hunt-result">
    <h2>${title}</h2><p>${s.message}${otherVote && !myVote ? '。搭档已确认' : ''}</p>
    <strong class="mono hunt-score">P1 ${s.score[0]} − ${s.score[1]} P2</strong>
    <button class="btn primary" data-stage="replay" ${myVote ? 'disabled' : ''}>${icon('replay')}${myVote ? '等待搭档确认' : next}</button>
  </div>`
}
