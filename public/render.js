import { board, clamp, H, obstacles, pockets, W } from './engine.js'
import { beadColors, patterns } from './games.js'

const tau = Math.PI * 2
const blue = '#80e1ff', pink = '#ff8dbb'
const ballTones = ['#eee9cf','#efc34c','#4c85df','#f37378','#9677d1','#e98e57','#6bc398','#874a60']
const colors = [blue, pink]

function box(c, x, y, w, h, color, radius = 0) {
  c.fillStyle = color
  if (!radius) return c.fillRect(x,y,w,h)
  c.beginPath()
  c.roundRect(x,y,w,h,radius)
  c.fill()
}
function line(c, x1, y1, x2, y2, color, width = 1) {
  c.beginPath(); c.strokeStyle = color; c.lineWidth = width
  c.moveTo(x1,y1); c.lineTo(x2,y2); c.stroke()
}
function circle(c,x,y,r,color,stroke = '',width = 1) {
  c.beginPath(); c.arc(x,y,r,0,tau)
  if (color) { c.fillStyle = color; c.fill() }
  if (stroke) { c.strokeStyle = stroke; c.lineWidth = width; c.stroke() }
}
function poly(c, points, color, outline = '', width = 1) {
  c.beginPath(); c.moveTo(...points[0])
  points.slice(1).forEach(point => c.lineTo(...point))
  c.closePath(); c.fillStyle = color; c.fill()
  if (outline) { c.lineWidth = width; c.strokeStyle = outline; c.stroke() }
}
function label(c,text,x,y,size,color,align = 'center',weight = 650) {
  c.font = weight + ' ' + size + 'px "Noto Sans CJK SC","PingFang SC","Microsoft YaHei",sans-serif'
  c.fillStyle = color; c.textAlign = align; c.textBaseline = 'middle'; c.fillText(text,x,y)
}
function gradient(c,y1,y2,a,b) {
  const g = c.createLinearGradient(0,y1,0,y2); g.addColorStop(0,a); g.addColorStop(1,b); return g
}
function metal(c,x,y,size,base,light) {
  circle(c,x,y+3,size,'#101222b0')
  circle(c,x,y,size,base,'#111622',2.5)
  circle(c,x,y-2,size-3,null,light,2)
  circle(c,x-2,y-4,size*0.54,base,light,2)
  circle(c,x-4,y-6,size*0.36,light)
}
function hockey(c,s) {
  box(c,0,0,W,H,'#101424')
  box(c,22,17,756,406,'#28273a',24)
  box(c,31,25,738,390,gradient(c,25,415,'#3a3452','#222740'),19)
  box(c,39,32,722,376,gradient(c,32,408,'#30334d','#29263f'),14)
  for (let x=52;x<753;x+=13) for(let y=43;y<402;y+=13) box(c,x,y,1.5,1.5,'#c6c5f238')
  c.save()
  c.beginPath(); c.roundRect(39,32,722,376,14); c.clip()
  line(c,400,34,400,406,'#e6ceff99',3)
  circle(c,400,220,69,null,'#cabcef9a',3);circle(c,400,220,7,'#bcb5d7')
  circle(c,40,220,96,null,'#70dae586',4);circle(c,760,220,96,null,'#fd93cc86',4)
  circle(c,40,220,49,'#537d932e','#7bcfdf5c',2);circle(c,760,220,49,'#9b476f2e','#f0a4c65c',2)
  c.restore()
  for(const [x,color] of [[39,blue],[761,pink]]) {
    line(c,x,48,x,150,color,5);line(c,x,290,x,393,color,5)
    box(c,x-6,150,12,140,'#0e121e',5);line(c,x,156,x,284,color+'60',2)
  }
  line(c,54,34,746,34,'#a19bc7',3);line(c,54,406,746,406,'#817298',3)
  for(let i=0;i<2;i++){const p=s.pads[i];metal(c,p.x,p.y,24,i?'#a44278':'#247eab',i?pink:blue)}
  const b=s.puck
  for(let i=3;i>0;i--)circle(c,b.x-b.vx*i*.009,b.y-b.vy*i*.009,Math.max(3,10-i),'#eeeaff'+(i===1?'30':'15'))
  circle(c,b.x,b.y+2,12,'#060918aa');circle(c,b.x,b.y,11,'#282639','#efe2ff',2.7);circle(c,b.x-2,b.y-2,4,'#59506a')
  if(s.serve>0) label(c,'准备开球',400,114,17,'#eae8f8')
}
function pool(c,s,seat,ui) {
  box(c,0,0,W,H,'#151b21')
  box(c,22,23,756,394,'#33271f',25);box(c,28,27,744,386,'#775139',22)
  box(c,36,35,728,370,'#235d50',19);box(c,45,46,710,348,gradient(c,46,394,'#225e52','#184d45'),14)
  for(let x=60;x<745;x+=17)for(let y=60;y<381;y+=17)box(c,x,y,2,1,'#b5f2c910')
  c.setLineDash([4,7]);line(c,202,60,202,381,'#b9dfc944',1);c.setLineDash([])
  for(const [x,y] of pockets){circle(c,x,y,20,'#b59a63');circle(c,x,y,16.5,'#0b1820','#34463a',2)}
  for(let i=1;i<=7;i++){if(i===4)continue;for(const y of [33,407])poly(c,[[48+i*88,y-2],[51+i*88,y],[48+i*88,y+2],[45+i*88,y]],'#e2c9a1')}
  const white=s.balls[0]
  if(!s.moving&&!white.down&&s.result===null){
    const a = s.turn === seat && Number.isFinite(ui.aim) ? ui.aim : s.aim
    const dx=Math.cos(a),dy=Math.sin(a)
    c.setLineDash([6,8]);line(c,white.x+dx*17,white.y+dy*17,white.x+dx*134,white.y+dy*134,'#ecf5d5aa',2);c.setLineDash([])
    line(c,white.x-dx*106,white.y-dy*106,white.x-dx*19,white.y-dy*19,'#5c4435',6)
    line(c,white.x-dx*105,white.y-dy*105,white.x-dx*22,white.y-dy*22,'#e8c58e',3.5)
    line(c,white.x-dx*23,white.y-dy*23,white.x-dx*18,white.y-dy*18,'#a9dbea',3.5)
  }
  for(const b of s.balls){
    if(b.down)continue
    circle(c,b.x+1.6,b.y+3.5,13,'#0b191e77');circle(c,b.x,b.y,12.7,ballTones[b.id],'#14191e',1)
    if(b.id){circle(c,b.x,b.y,7,'#f5ecd2');label(c,b.id,b.x,b.y+.2,9,'#342f36')}
    circle(c,b.x-4,b.y-6,b.id?2.1:3,'#ffffffaa')
  }
}
function tops(c,s) {
  box(c,0,0,W,H,gradient(c,0,H,'#211c38','#171829'))
  for(let x=-H;x<W;x+=32)line(c,x,0,x+H,H,'#a49fed0c')
  circle(c,400,223,201,'#17172a','#47365b',3);circle(c,400,220,192,'#523858','#855b83',3)
  circle(c,400,220,179,gradient(c,41,399,'#464265','#282c4c'),'#d296bf',4)
  for(const r of [52,104,155])circle(c,400,220,r,null,'#a49ac143',2)
  for(let i=0;i<36;i++){const a=i*tau/36;line(c,400+Math.cos(a)*168,220+Math.sin(a)*168,400+Math.cos(a)*175,220+Math.sin(a)*175,'#e8b5d4a0',i%3===0?3:1)}
  line(c,232,220,568,220,'#c5b7e633',1);line(c,400,52,400,388,'#c5b7e633',1)
  for(const [i,p] of s.tops.entries()){
    const angle=s.t*(i?-13:14), color=colors[i], base=i?'#b44979':'#337db4'
    if(p.flash>.01)for(let k=1;k<5;k++)circle(c,p.x-p.vx*.014*k,p.y-p.vy*.014*k,23-k*3,null,color+'60',2)
    circle(c,p.x+2,p.y+5,24,'#11142480')
    const points=[]
    for(let j=0;j<18;j++){const a=angle+j*tau/18,r=j%3===0?28:j%3===1?19:23;points.push([p.x+Math.cos(a)*r,p.y+Math.sin(a)*r])}
    poly(c,points,base,color,2.5);circle(c,p.x,p.y,14,'#777394','#e8dbb9',2.4)
    const star=[];for(let j=0;j<10;j++){const a=angle+j*tau/10,r=j%2?5:10;star.push([p.x+Math.cos(a)*r,p.y+Math.sin(a)*r])}poly(c,star,'#ffdd88');circle(c,p.x,p.y,3,'#f7eee6')
  }
  for(const [i,p] of s.tops.entries()){
    const x=i?667:29;label(c,'P'+(i+1)+' 旋力',x,54,15,colors[i],'left');box(c,x,70,103,7,'#433f57',3);box(c,x,70,Math.max(0,p.energy),7,colors[i],3)
  }
  label(c,Math.ceil(Math.max(0,s.left))+' s',400,19,15,'#eee3fa')
  if(s.freeze>0)label(c,'准备对决',400,150,18,'#faffdc')
}
export function canvasLayout(canvas,id) {
  const mobile = id==='beads' && matchMedia('(max-width:550px)').matches
  return mobile ? { width:500, height:570, board:{x:52,y:150,cell:33}, ref:{x:30,y:15,cell:9}, mobile:true }
    : { width:W,height:H,board,ref:{x:66,y:98,cell:17},mobile:false }
}
export function pointerPosition(canvas, id, event) {
  const r=canvas.getBoundingClientRect(), l=canvasLayout(canvas,id)
  const scale=Math.min(r.width/l.width,r.height/l.height)
  return { x:(event.clientX-r.left-(r.width-l.width*scale)/2)/scale, y:(event.clientY-r.top-(r.height-l.height*scale)/2)/scale, layout:l }
}
function beads(c,s,l) {
  const pat=patterns[s.pattern], ref=l.ref, b=l.board
  box(c,0,0,l.width,l.height,gradient(c,0,l.height,'#29263c','#201e30'))
  for(let x=8;x<l.width;x+=15)for(let y=8;y<l.height;y+=15)box(c,x,y,1.4,1.4,'#cdc2e132')
  if(!l.mobile){
    box(c,36,41,264,350,'#302d43',16);label(c,pat.name,168,63,21,'#f9e1ef');label(c,'参考图样',168,343,16,'#b5aecb')
  }else{
    label(c,pat.name,169,52,26,'#f9e1ef','left');label(c,'参考左图，在下方豆板拼出图案',167,91,16,'#c8c0d6','left')
  }
  box(c,ref.x-5,ref.y-5,ref.cell*12+10,ref.cell*12+10,'#201d2c',6)
  for(let i=0;i<144;i++){
    const x=ref.x+(i%12)*ref.cell,y=ref.y+Math.floor(i/12)*ref.cell
    box(c,x+.5,y+.5,ref.cell-1,ref.cell-1,pat.cells[i]?beadColors[pat.cells[i]]:'#363448',1)
  }
  box(c,b.x-12,b.y-12,b.cell*12+24,b.cell*12+24,'#6c637c',12)
  box(c,b.x-7,b.y-7,b.cell*12+14,b.cell*12+14,'#d0c1d3',8)
  for(let i=0;i<144;i++){
    const x=b.x+(i%12+.5)*b.cell,y=b.y+(Math.floor(i/12)+.5)*b.cell,color=s.cells[i]
    if(pat.cells[i])box(c,x-b.cell/2+.6,y-b.cell/2+.6,b.cell-1.2,b.cell-1.2,'#e9dfe9',3)
    if(!color){circle(c,x,y,pat.cells[i]?3.3:2.4,pat.cells[i]?'#918499':'#afa0b4');continue}
    circle(c,x,y+1.6,b.cell*.42,'#735a73');circle(c,x,y,b.cell*.41,beadColors[color])
    circle(c,x,y+1,b.cell*.145,'#785e76');circle(c,x-1,y-1,b.cell*.11,'#aa8fa6')
    if(color!==pat.cells[i])circle(c,x,y,b.cell*.44,null,'#903e68',1.6)
  }
  for(const [i,k] of s.marks.entries())if(k>=0){const x=b.x+k%12*b.cell,y=b.y+Math.floor(k/12)*b.cell;c.strokeStyle=i?'#953d69':'#25768d';c.lineWidth=2;c.strokeRect(x+1,y+1,b.cell-2,b.cell-2)}
}
function carrier(c,x,y,high,seat,stride) {
  const f=seat?'#c57da2':'#7daac3',b=high?-5:0
  box(c,x-10,y+19,7,17,'#20202c');box(c,x+3,y+19,7,17,'#272537')
  box(c,x-12+(stride%2?3:0),y+34,11,5,'#121521');box(c,x+2+(stride%2?0:3),y+34,12,5,'#151625')
  box(c,x-11,y-9,22,33,'#252738');box(c,x-5,y-8,10,15,'#e4dcd4')
  poly(c,[[x-2,y-8],[x+3,y-8],[x+2,y+1],[x,y+6],[x-2,y+1]],f)
  box(c,x-8,y-24,17,17,'#ce9c86');box(c,x-6,y-23,16,12,'#e8ba98');box(c,x+4,y-19,3,3,'#342c35')
  box(c,x-10,y-36,20,14,'#222338');box(c,x-10,y-27,20,4,f);box(c,x-15,y-25,30,4,'#161b2a')
  box(c,x+7,y-3+b,12,6,'#333245');box(c,x+15,y-7+b,7,8,'#e5b393')
}
function carry(c,s) {
  const shift=s.distance*4
  box(c,0,0,W,H,gradient(c,0,330,'#171d3e','#4a3b61'))
  for(let i=0;i<54;i++){const x=(i*113.7+29)%800,y=(i*i*23+14)%177;box(c,x,y,i%7?2:3,i%7?2:3,i%3?'#b5b8d1':'#f9dda5')}
  circle(c,667,70,34,'#f6d9a6');circle(c,680,61,33,'#242442')
  for(let layer=0;layer<2;layer++){
    const color=layer?'#223446':'#343750',base=layer?233:190
    for(let i=-1;i<9;i++){const x=i*140-shift*(layer?.38:.12)%140;poly(c,[[x-120,base+65],[x+20,base-58-(i%3)*16],[x+140,base+65]],color)}
  }
  for(let i=0;i<15;i++){const x=(i*77-shift*.6%77)-40,y=264+(i%3)*5;box(c,x,y-30,17,32,'#182c38',7);box(c,x-3,y-3,23,5,'#162936');line(c,x+8,y-24,x+8,y-11,'#536175',2);line(c,x+4,y-19,x+12,y-19,'#536175',2)}
  box(c,0,285,W,155,gradient(c,285,440,'#384347','#202c36'))
  for(let y=318;y<437;y+=18)for(let i=-1;i<16;i++){const x=i*64+(y%3)*9-shift%64;box(c,x,y,49,3,'#64716d44');box(c,x+7,y+4,31,2,'#111f2a55')}
  const gate=obstacles[s.next]
  if(gate){
    const x=clamp(418+(gate.at-s.distance)*10,404,790)
    if(gate.high){
      poly(c,[[x-30,317],[x-24,294],[x-7,283],[x+12,286],[x+26,315]],'#707380','#a0a2a8',2)
      poly(c,[[x-10,315],[x-1,300],[x+16,296],[x+29,315]],'#505d6b')
    }else{
      box(c,x-22,188,11,131,'#39414e');box(c,x+42,188,12,131,'#39414e')
      box(c,x-29,184,88,18,'#7d7888');box(c,x-25,180,81,8,'#b4a8af')
      for(let k=0;k<5;k++)box(c,x-23,212+k*21,11,3,'#68707c')
    }
  }else{box(c,623,171,7,149,'#8f908c');poly(c,[[630,172],[685,175],[674,189],[685,199],[630,196]],'#c3e38a')}
  const walk=Math.sin(s.stride*Math.PI*.5)*3, rear=s.high[0]?-12:5,front=s.high[1]?-12:5
  c.save();c.translate(331,268+walk+(front+rear)/2);c.rotate(Math.atan2(front-rear,145))
  box(c,-123,0,246,8,'#8e644b');poly(c,[[-94,-13],[-78,-33],[55,-36],[91,-25],[86,-1],[-83,0]],'#81523c','#362b30',4)
  poly(c,[[-92,-13],[-77,-29],[53,-32],[87,-23],[60,-14]],'#ad7751');line(c,-84,-8,85,-16,'#d8ae72',3)
  for(const x of [-56,7,55])box(c,x,-8,10,5,'#ecc88e',1)
  c.restore()
  carrier(c,213,276+walk,s.high[0],0,s.stride);carrier(c,439,276-walk,s.high[1],1,s.stride+1)
  for(const [i,x] of [[0,213],[1,439]]){
    const pending=s.t-s.steps[i]<.75
    label(c,'P'+(i+1)+' · '+(s.high[i]?'高':'低')+(pending?' ✓':''),x,216,14,pending?'#cefa83':colors[i])
  }
  box(c,28,30,236,45,'#171d30c9',9)
  label(c,gate?(gate.high?'石堆 · 两人抬高':'低拱门 · 两人放低')+'  '+Math.max(0,gate.at-s.distance)+' m':'终点就在前方',145,53,16,'#f7e7cb')
  box(c,45,382,710,10,'#192330',5);box(c,45,382,Math.max(4,7.1*s.distance),10,'#c0e98b',5)
  label(c,s.distance+' / 100 m',400,412,16,'#dae0d3')
  if(s.flash>0)box(c,0,0,W,H,'rgba(231,103,120,'+(s.flash*.22)+')')
}

export function draw(canvas,s,seat,ui={}) {
  const l=canvasLayout(canvas,s.id),rect=canvas.getBoundingClientRect()
  if(!rect.width || !rect.height)return
  const dpr=Math.min(window.devicePixelRatio || 1,2),w=Math.round(rect.width*dpr),h=Math.round(rect.height*dpr)
  if(canvas.width!==w||canvas.height!==h){canvas.width=w;canvas.height=h}
  const c=canvas.getContext('2d'),scale=Math.min(w/l.width,h/l.height)
  c.setTransform(1,0,0,1,0,0);box(c,0,0,w,h,'#131623')
  c.setTransform(scale,0,0,scale,(w-l.width*scale)/2,(h-l.height*scale)/2)
  if(s.id==='hockey')hockey(c,s)
  else if(s.id==='pool')pool(c,s,seat,ui)
  else if(s.id==='tops')tops(c,s)
  else if(s.id==='beads')beads(c,s,l)
  else carry(c,s)
}
