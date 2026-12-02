const iconNames = ['brand','pad','heart','heartFill','people','sound','mute','play','book','bolt','swords','cooperate','library','lock','go','close','copy','link','check','back','expand','eraser','keyboard','door','replay','target','down','star','gem']
const letters = {
  A:'01110 11011 11011 11111 11011 11011 11011', B:'11110 11011 11011 11110 11011 11011 11110', C:'01111 11000 11000 11000 11000 11000 01111',
  D:'11110 11011 11011 11011 11011 11011 11110', E:'11111 11000 11000 11110 11000 11000 11111', F:'11111 11000 11000 11110 11000 11000 11000',
  G:'01111 11000 11000 11011 11011 11011 01111', H:'11011 11011 11011 11111 11011 11011 11011', I:'1111 0110 0110 0110 0110 0110 1111',
  J:'00111 00011 00011 00011 00011 11011 01110', K:'11011 11011 11110 11100 11110 11011 11011', L:'11000 11000 11000 11000 11000 11000 11111',
  M:'1100011 1110111 1111111 1101011 1100011 1100011 1100011', N:'110011 111011 111011 110111 110111 110011 110011', O:'01110 11011 11011 11011 11011 11011 01110',
  P:'11110 11011 11011 11110 11000 11000 11000', Q:'01110 11011 11011 11011 11111 01110 00011', R:'11110 11011 11011 11110 11100 11010 11011',
  S:'01111 11000 11000 01110 00011 00011 11110', T:'111111 001100 001100 001100 001100 001100 001100', U:'11011 11011 11011 11011 11011 11011 01110',
  V:'110011 110011 110011 110011 011110 011110 001100', W:'1100011 1100011 1100011 1101011 1111111 1110111 1100011', X:'11011 11011 01010 00100 01010 11011 11011',
  Y:'110011 110011 011110 001100 001100 001100 001100', Z:'11111 00011 00110 01100 11000 11000 11111'
}
const sprite = ['00100000100','00010001000','00111111100','01101110110','11111111111','10111111101','10100000101','00011011000']
function drawIcon(c, name) {
  c.strokeStyle = c.fillStyle = '#fff'
  c.lineWidth = 1.7
  c.lineJoin = 'round'
  c.lineCap = 'round'
  const path = (d, fill = false) => fill ? c.fill(new Path2D(d)) : c.stroke(new Path2D(d))
  const circle = (x,y,r,fill = false) => { c.beginPath(); c.arc(x,y,r,0,Math.PI*2); fill ? c.fill() : c.stroke() }
  if (name === 'brand') sprite.forEach((line,y) => [...line].forEach((v,x) => { if (v === '1') c.fillRect(1+x*2,4+y*2,2,2) }))
  if (name === 'pad') { path('M7 6H17Q20 6 21 10L22 16Q22 20 18.8 18.3L15.5 15.7H8.5L5.2 18.3Q2 20 2 16L3 10Q4 6 7 6Z'); path('M7.7 9V13.5M5.5 11.2H9.9'); circle(16,10.3,.95,true); circle(18.4,12.4,.95,true) }
  if (name === 'heart' || name === 'heartFill') path('M12 20 3.8 12.3Q-.2 6.7 5.1 4.6Q8.7 3 12 7Q15.3 3 18.9 4.6Q24.2 6.7 20.2 12.3Z',name === 'heartFill')
  if (name === 'people' || name === 'cooperate') { circle(9,7.6,3); path('M2.7 19V17Q3 12.9 9 12.9Q15 12.9 15.3 17V19M16 4.8Q21 5 19.6 9Q18.8 10.8 16.8 10.9M17.6 13.3Q22 14.5 21.7 19') }
  if (name === 'sound' || name === 'mute') { path('M3 9H7L12 5V19L7 15H3Z'); path(name === 'sound' ? 'M15.5 8.5Q19 12 15.5 15.5M18.5 5.5Q25 12 18.5 18.5' : 'M16 9L22 15M22 9L16 15') }
  if (name === 'play') path('M6.5 3.8L20 12L6.5 20.2Z',true)
  if (name === 'book') { path('M12 6.4Q8 3.9 2.4 5.5V18.5Q8 17.1 12 19.6Q16 17.1 21.6 18.5V5.5Q16 3.9 12 6.4ZM12 6.4V19.4') }
  if (name === 'bolt') path('M13.5 1.5 4 13H10L8.6 22.5 20 9.6H13Z',true)
  if (name === 'swords') path('M3.5 3.4L7.7 4.4L19.6 16.3L17.3 18.6L5.4 6.8ZM13.9 17.2L18.2 12.9M17.9 17.9L20.7 20.7M20.1 3.7L16.5 4.5L13.6 7.5M8.4 13.3L4.7 17M5.9 13.2L10.8 18M6.4 17.5L3.5 20.6')
  if (name === 'library') { for (const x of [3,13]) for (const y of [3,13]) c.fillRect(x,y,8,8) }
  if (name === 'lock') { path('M5.5 10.5H18.5V21H5.5ZM8.5 10.5V7.4Q8.5 3.4 12 3.4Q15.5 3.4 15.5 7.4V10.5');circle(12,15,1,true) }
  if (name === 'go') path('M8.5 4.5L16.5 12L8.5 19.5')
  if (name === 'back') path('M15.5 4.5L7.5 12L15.5 19.5')
  if (name === 'close') path('M5.5 5.5L18.5 18.5M18.5 5.5L5.5 18.5')
  if (name === 'copy') path('M8 8H20V21H8ZM4 16H3V3H15V4')
  if (name === 'link') path('M8 14L6.8 15.2Q4 17.8 6.4 19.8Q8.3 21.7 11 19L14.4 15.6Q16.7 13.1 14.1 10.8M16 10L17.2 8.8Q20 6.3 17.8 4.2Q15.7 2.2 13 5L9.6 8.4Q7.2 10.8 9.9 13.2')
  if (name === 'check') path('M3.5 12.5L9 18L20.5 6.5')
  if (name === 'expand') path('M4 9V4H9M15 4H20V9M20 15V20H15M9 20H4V15')
  if (name === 'eraser') path('M4 13L14 3L21 10L11 20H9ZM8.5 8.5L15.5 15.5M11 20H22')
  if (name === 'keyboard') { path('M2 5H22V19H2Z'); for(const y of [8.2,11.6])for(const x of [5,8.4,11.8,15.2,18.6])c.fillRect(x,y,1.4,1.4);path('M8 15.8H16') }
  if (name === 'door') path('M11 4H20V20H11M2 12H15M10 7L15 12L10 17')
  if (name === 'replay') path('M4 9Q7 2.5 14 4Q22 6 20 14Q18.6 20.8 11 20Q7.7 20 5.5 17M3.6 3.8V9.5H9.4')
  if (name === 'target') { circle(12,12,8);circle(12,12,3);path('M12 1V4M1 12H4M20 12H23M12 20V23') }
  if (name === 'down') path('M5 9L12 16L19 9')
  if (name === 'star') path('M12 2L15 8.3L22 9.5L17 14.4L18.2 21.5L12 18.1L5.8 21.5L7 14.4L2 9.5L9 8.3Z',true)
  if (name === 'gem') path('M9 2H15V8H21V14H15V21H9V14H3V8H9Z',true)
}
export function installIcons() {
  const style = document.createElement('style')
  style.textContent = iconNames.map(name => {
    const canvas = document.createElement('canvas')
    canvas.width = canvas.height = 48
    const c = canvas.getContext('2d')
    c.scale(2,2)
    drawIcon(c,name)
    const url = canvas.toDataURL()
    if (name === 'brand') {
      c.globalCompositeOperation = 'source-in'
      c.fillStyle = '#c0f876'
      c.fillRect(0,0,24,24)
      const fav = document.querySelector('link[rel=icon]')
      if (fav) fav.href = canvas.toDataURL()
    }
    return '.i-' + name + '{--glyph:url("' + url + '")}'
  }).join('')
  document.head.append(style)
}
export const icon = (name, extra = '') => '<i aria-hidden="true" class="ico i-' + name + ' ' + extra + '"></i>'
export function pixelWord(canvas, text, color) {
  const glyphs = [...text.toUpperCase()].map(c => letters[c]?.split(' ') || ['000'])
  canvas.width = glyphs.reduce((w, g) => w + g[0].length + 1, -1)
  canvas.height = 7
  const c = canvas.getContext('2d')
  c.fillStyle = color
  let x = 0
  for (const rows of glyphs) {
    rows.forEach((row, y) => [...row].forEach((v, dx) => { if (v === '1') c.fillRect(x + dx, y, 1, 1) }))
    x += rows[0].length + 1
  }
}
