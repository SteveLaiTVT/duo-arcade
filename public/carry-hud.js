import { carryRoad, carryRoles, carrySceneIndex, carryScenes, routeLength, strideFraction, syncWindow } from './carry.js'
import { icon } from './icons.js'

export function carryHeader() {
  return `<div class="carry-hud">
    <div class="carry-chapter"><i class="carry-lamp lit" aria-hidden="true"></i><strong id="carry-chapter"></strong></div>
    <div class="carry-journey"><div class="carry-track" id="carry-track" role="progressbar" aria-label="护送路程" aria-valuemin="0" aria-valuemax="${routeLength}">
      <span id="carry-track-fill"></span>
      ${carryScenes.slice(1).map(scene => '<i class="carry-stop" style="left:' + scene.at / routeLength * 100 + '%" title="' + scene.name + '路灯"></i>').join('')}
    </div><span class="mono" id="carry-distance"></span></div>
    <div class="carry-lights" id="carry-lights" role="img" aria-label="三盏护送灯"><span>护送灯</span>
      <span class="lamp-row" aria-hidden="true">${'<i class="carry-lamp lit"></i>'.repeat(3)}</span>
    </div>
  </div>`
}

export function carryConsole(seat, practice) {
  const postures = carryRoles.map((role, i) => {
    const who = seat === i ? '你' : practice ? '电脑' : '搭档'
    return `<span class="carry-posture seat-${i}" id="carry-pose-${i}"><b>P${i + 1}</b><span>${role}·${who}</span><strong></strong><i aria-hidden="true"></i></span>`
  }).join('')
  return `<div class="carry-console">
    <div class="carry-orders"><div class="carry-next"><small>前方路况</small><strong id="carry-next"></strong><span class="mono" id="carry-ahead"></span></div>
      <div class="carry-postures" aria-label="过关姿势">${postures}</div>
    </div>
    <div class="carry-playbar"><div class="carry-rhythm">
      <div class="carry-call"><strong id="game-note" role="status"></strong><small id="carry-chain"></small></div>
      <div class="carry-beat" aria-hidden="true"><b>P1</b><span><i></i></span><b>P2</b></div>
    </div><div class="carry-actions" id="controls">
      <button class="control-btn" data-stage="lift"><span class="lift-symbol" aria-hidden="true">↕</span><span class="action-label">抬高</span><kbd>E</kbd></button>
      <button class="control-btn hot" data-stage="step">${icon('people')}<span class="action-label">迈步</span><kbd>空格</kbd></button>
    </div></div>
  </div>`
}

function write(node, text) {
  if (node.textContent !== text) node.textContent = text
}

export function bindCarryHud(root, seat) {
  const el = selector => root.querySelector(selector)
  const chapter = el('#carry-chapter'), track = el('#carry-track'), fill = el('#carry-track-fill'), distance = el('#carry-distance')
  const stops = [...root.querySelectorAll('.carry-stop')], lights = el('#carry-lights'), lamps = [...lights.querySelectorAll('i')]
  const next = el('#carry-next'), ahead = el('#carry-ahead'), note = el('#game-note'), chain = el('#carry-chain')
  const poses = carryRoles.map((_, i) => {
    const chip = el('#carry-pose-' + i)
    return { chip, value: chip.querySelector('strong'), mark: chip.querySelector('i') }
  })
  const beat = el('.carry-beat'), dots = [...beat.querySelectorAll('b')], meter = beat.querySelector('i')
  const lift = el('[data-stage=lift]'), step = el('[data-stage=step]'), liftLabel = lift.querySelector('.action-label'), stepLabel = step.querySelector('.action-label')
  return (s, phase) => {
    const meters = Math.floor(s.distance), gate = carryRoad(s)[s.next], myHigh = s.high[seat]
    write(chapter, carryScenes[carrySceneIndex(s.distance)].name)
    write(distance, meters + ' / ' + routeLength + ' m')
    fill.style.transform = 'scaleX(' + s.distance / routeLength + ')'
    track.setAttribute('aria-valuenow', meters)
    stops.forEach((stop, i) => stop.classList.toggle('lit', s.checkpoint >= carryScenes[i + 1].at))
    lights.setAttribute('aria-label', '剩余 ' + s.hearts + ' 盏护送灯')
    lamps.forEach((lamp, i) => lamp.classList.toggle('lit', i < s.hearts))
    write(next, gate?.name ?? '晨钟终点')
    write(ahead, Math.max(0, Math.ceil((gate?.at ?? routeLength) - s.distance)) + ' m')
    poses.forEach(({ chip, value, mark }, i) => {
      const matches = !gate || gate.high[i] === s.high[i]
      const action = gate?.high[i] ? '抬高' : '放低'
      const goal = gate ? (gate.high[i] ? '↑ ' : '↓ ') + (matches ? '已' : '需') + action : '自由'
      write(value, goal)
      write(mark, matches ? '✓' : '○')
      chip.classList.toggle('matched', matches)
      chip.setAttribute('aria-label', carryRoles[i] + (gate ? '需' + action : '高度自由') + '，当前' + (s.high[i] ? '高' : '低'))
    })
    const mine = s.steps[seat] >= 0, theirs = s.steps[1 - seat] >= 0, pending = mine || theirs
    const hurt = s.t < s.recoverUntil, ready = phase === 'playing', walking = Boolean(s.motion)
    const remaining = pending ? Math.max(0, 1 - (s.t - Math.max(...s.steps)) / syncWindow) : 0
    let call = '一起按「迈步」起步'
    if (!ready) call = phase === 'finished' ? '本趟护送结束' : '等待搭档连接'
    else if (hurt) call = s.message
    else if (mine) call = '你已出步，等搭档接步'
    else if (theirs) call = '搭档已出步，快跟上！'
    else if (walking) call = s.cue === 'relit' ? s.message : (s.motion.perfect ? '合拍！' : '合步') + ' +' + (s.motion.to - s.motion.from) + ' m'
    else if (s.cue === 'retry' && s.t < 2) call = '从这盏路灯重新起步'
    else if (s.message && s.t - s.cueAt < 1.5) call = s.message
    else if (s.stride) call = '准备好，再一起迈步'
    write(note, call)
    write(chain, s.streak ? '连续合拍 ×' + s.streak : '接步窗口 0.85 秒')
    beat.dataset.state = hurt ? 'bump' : walking ? 'walking' : pending ? 'pending' : 'ready'
    meter.style.transform = 'scaleX(' + (walking ? strideFraction(s) : remaining) + ')'
    dots.forEach((dot, i) => dot.classList.toggle('active', walking || s.steps[i] >= 0))
    write(liftLabel, (myHigh ? '放低' : '抬高') + carryRoles[seat])
    lift.setAttribute('aria-pressed', String(myHigh))
    lift.disabled = !ready || Boolean(s.motion?.crossing)
    step.disabled = !ready || walking || hurt || mine
    write(stepLabel, hurt ? '站稳' : walking ? '迈步中' : mine ? '已出步' : theirs ? '接步' : '迈步')
  }
}

export function carryResult(s, myVote, otherVote, practice) {
  const won = s.result === 'team', scene = carryScenes[carrySceneIndex(s.checkpoint)]
  const title = won ? '晨钟响起，护送抵达！' : '护送灯熄灭了'
  const message = won ? '你们把棺木平稳送进了晨钟庭院。' : s.message + '。'
  const action = won ? '换条路线再走' : s.checkpoint ? '从 ' + s.checkpoint + ' 米路灯继续' : '从起点重试'
  const partner = !practice && otherVote && !myVote ? '搭档已准备好。' : ''
  return `<div class="overlay-box carry-result">
    <h2>${title}</h2><p>${message} ${partner}</p>
    <dl><div><dt>已走路程</dt><dd>${Math.floor(s.distance)} m</dd></div>
      <div><dt>通过路障</dt><dd>${s.next} / ${carryRoad(s).length}</dd></div>
      <div><dt>最佳连拍</dt><dd>×${s.bestStreak}</dd></div></dl>
    ${!won && s.checkpoint ? '<small>最近路灯 · ' + scene.name + '</small>' : ''}
    <button class="btn primary" data-stage="replay" ${myVote ? 'disabled' : ''}>${icon('replay')}${myVote ? '等待搭档确认' : action}</button>
  </div>`
}
