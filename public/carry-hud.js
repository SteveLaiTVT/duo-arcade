import { carryLevel, carryLevels, carryPoseReady, carryRoles, carrySupply, carryTopSpeed } from './carry.js'
import { icon } from './icons.js'

export function carryHeader() {
  return `<div class="carry-hud">
    <div class="carry-chapter"><span id="carry-stage" class="mono"></span><strong id="carry-chapter"></strong></div>
    <div class="carry-journey"><div class="carry-track" id="carry-track" role="progressbar" aria-label="本关路程" aria-valuemin="0">
      <span id="carry-track-fill"></span><i class="carry-stop" title="中途路灯"></i><i class="carry-supply-stop" title="灯芯补给"></i>
    </div><span class="mono" id="carry-distance"></span></div>
    <div class="carry-lights" id="carry-lights" role="img" aria-label="三盏护送灯"><span>护送灯</span>
      <span class="lamp-row" aria-hidden="true">${'<i class="carry-lamp lit"></i>'.repeat(3)}</span>
    </div>
  </div>`
}

export function carryConsole(seat, practice) {
  const roles = carryRoles.map((role, i) => {
    const who = seat === i ? '你' : practice ? '电脑' : '搭档'
    return `<span class="carry-posture seat-${i}" id="carry-pose-${i}">
      <span>${role} · ${who}</span><strong></strong><i aria-hidden="true"></i>
      <span class="carry-pace" aria-hidden="true"><i></i></span>
    </span>`
  }).join('')
  return `<div class="carry-console">
    <div class="carry-orders"><div class="carry-next"><strong id="carry-next"></strong><span class="mono" id="carry-ahead"></span></div>
      <div class="carry-postures" aria-label="过关姿势">${roles}</div>
    </div>
    <div class="carry-playbar"><strong id="game-note" role="status"></strong><span class="carry-meter" aria-hidden="true"><i></i></span></div>
  </div>`
}

function write(node, text) {
  if (node.textContent !== text) node.textContent = text
}

export function bindCarryHud(root, seat) {
  const el = selector => root.querySelector(selector)
  const chapter = el('#carry-chapter'), track = el('#carry-track'), fill = el('#carry-track-fill'), distance = el('#carry-distance')
  const stop = el('.carry-stop'), lights = el('#carry-lights'), lamps = [...lights.querySelectorAll('i')]
  const supplyStop = el('.carry-supply-stop')
  const next = el('#carry-next'), ahead = el('#carry-ahead'), note = el('#game-note'), meter = el('.carry-meter i')
  const poses = carryRoles.map((_, i) => {
    const chip = el('#carry-pose-' + i)
    return { chip, value: chip.querySelector('strong'), mark: chip.querySelector(':scope > i'), pace: chip.querySelector('.carry-pace i') }
  })
  return (s, phase) => {
    const level = carryLevel(s), meters = Math.floor(s.distance), gate = level.gates[s.next]
    const landing = level.landing && s.distance >= level.length, supply = carrySupply(s)
    write(chapter, level.name)
    write(el('#carry-stage'), (s.level + 1) + ' / ' + carryLevels.length)
    write(distance, meters + ' / ' + level.length + ' m')
    fill.style.transform = 'scaleX(' + s.distance / level.length + ')'
    track.setAttribute('aria-valuenow', meters)
    track.setAttribute('aria-valuemax', level.length)
    stop.style.left = level.checkpoint / level.length * 100 + '%'
    stop.classList.toggle('lit', Boolean(s.checkpoint))
    supplyStop.style.left = supply.at / level.length * 100 + '%'
    supplyStop.classList.toggle('taken', supply.claimed)
    supplyStop.title = supply.claimed ? '灯芯已拾取' : '灯芯补给：两人同步慢走或停稳'
    lights.setAttribute('aria-label', '剩余 ' + s.hearts + ' 盏护送灯')
    lamps.forEach((lamp, i) => lamp.classList.toggle('lit', i < s.hearts))
    write(next, gate?.name ?? (level.landing ? '钟台' : '关卡终点'))
    write(ahead, Math.max(0, Math.ceil((gate?.at ?? level.length) - s.distance)) + ' m')
    for (const [i, { chip, value, mark, pace }] of poses.entries()) {
      const matches = landing ? s.lift[i] < .34 : carryPoseReady(s, gate, i)
      const goal = gate || landing ? (gate?.lift[i] ? '↑ 抬高' : '↓ 放低') : '自由'
      write(value, goal)
      write(mark, (gate || landing) && matches ? '✓' : '')
      chip.classList.toggle('matched', matches)
      pace.style.transform = 'scaleX(' + Math.abs(s.throttle[i]) + ')'
    }
    let call = '两人一起向右推杆'
    if (phase !== 'playing') call = phase === 'finished' ? '' : '等待搭档重连'
    else if (s.t < s.recoverUntil) call = s.message
    else if (landing) call = s.settled > 0 ? '正在平稳安放…' : '松开左杆，两端一起放低'
    else if (s.blocked) call = gate?.speed && (s.throttle[0] > .53 || s.throttle[1] > .53) ? '半推左杆，慢慢过台阶' : '照提示调好两端高度'
    else if (s.cue === 'supply' && s.t - s.cueAt < 1.65) call = s.message
    else if (supply.near && !supply.claimed) call = supply.ready ? '正在拾取灯芯…' : '灯芯就在这里，两人轻推或一起停稳'
    else if (s.strain > .45) call = Math.abs(s.throttle[seat]) > Math.abs(s.throttle[1 - seat]) ? '放慢一点，等搭档跟上' : '搭档在等你，跟上步速'
    else if (s.message && s.t - s.cueAt < 1.5) call = s.message
    else if (!supply.claimed && supply.offset > 0 && supply.offset < 5 && (!gate || supply.at < gate.at)) call = '前方有灯芯 · 两人同步慢走补灯'
    else if (gate?.speed && gate.at - s.distance < 6) call = '前方台阶，左杆轻推过'
    else if (Math.abs(s.speed) > .2) call = s.strain < .24 ? '步速一致' : '稳住步速'
    write(note, call)
    const collecting = supply.near && !supply.claimed && !landing && phase === 'playing' && s.t >= s.recoverUntil
    meter.style.transform = 'scaleX(' + (landing ? s.settled : collecting ? supply.progress : Math.abs(s.speed) / carryTopSpeed) + ')'
    root.dataset.carryCue = s.t < s.recoverUntil ? 'bump' : collecting ? 'supply' : landing ? 'landing' : ''
  }
}

export function carryResult(s, myVote, otherVote, practice) {
  const won = s.result === 'team', level = carryLevel(s), last = s.level === carryLevels.length - 1
  const title = won ? (last ? '晨钟响起，护送完成' : level.name + '通关') : '护送灯熄灭了'
  const action = won ? (last ? '从第一关再走' : '进入' + carryLevels[s.level + 1].name) : s.checkpoint ? '从路灯重试本关' : '重试本关'
  const matching = s.movingTime ? Math.round(s.stableTime / s.movingTime * 100) : 0
  return `<div class="overlay-box carry-result">
    <h2>${title}</h2>
    ${!won || otherVote && !myVote ? '<p>' + (!won ? s.message : '搭档已准备好') + '</p>' : ''}
    <dl><div><dt>路程</dt><dd>${Math.floor(s.distance)} m</dd></div>
      <div><dt>通过路障</dt><dd>${s.next} / ${level.gates.length}</dd></div>
      <div><dt>步速一致</dt><dd>${matching}%</dd></div>
      <div><dt>灯芯</dt><dd>${s.supplied ? '已拾取' : '未拾取'}</dd></div></dl>
    <button class="btn primary" data-stage="replay" ${myVote ? 'disabled' : ''}>${icon('replay')}${myVote && !practice ? '等待搭档确认' : action}</button>
  </div>`
}
