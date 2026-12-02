import test from 'node:test'
import assert from 'node:assert/strict'
import { applyInput, createGame, obstacles, tick } from '../public/engine.js'
import { patterns } from '../public/games.js'
import { practicePartner } from '../public/practice.js'

const advance=(s,seconds)=>{for(let i=0;i<Math.ceil(seconds*60);i++)tick(s,1/60)}

test('气垫球限制半场、球槌撞球、进球后抢七结束',()=>{
  const s=createGame('hockey')
  assert.equal(applyInput(s,0,{type:'target',x:Infinity,y:12}),false)
  applyInput(s,0,{type:'target',x:735,y:210})
  advance(s,0.5)
  assert.equal(s.pads[0].x,376)
  s.serve=0
  Object.assign(s.puck,{x:348,y:220,vx:0,vy:0})
  Object.assign(s.pads[0],{x:307,y:220,tx:375,ty:220})
  advance(s,.05)
  assert.ok(s.puck.vx>0)
  for(let i=0;i<7;i++){
    s.serve=0;Object.assign(s.puck,{x:774,y:220,vx:250,vy:0})
    tick(s,1/60)
  }
  assert.equal(s.result,0)
  assert.deepEqual(s.score,[7,0])
})

test('台球限制球权，落袋续杆，白球洗袋移交球权，先得四分结束',()=>{
  const s=createGame('pool')
  assert.equal(applyInput(s,1,{type:'shoot',angle:0,power:1}),false)
  assert.equal(applyInput(s,0,{type:'shoot',angle:0,power:.8}),true)
  assert.equal(applyInput(s,0,{type:'shoot',angle:0,power:.8}),false)
  advance(s,12)
  assert.equal(s.moving,false)
  assert.ok(s.balls.some(b=>b.id&&Math.hypot(b.x-521,b.y-220)>100))
  const game=createGame('pool')
  function pocket(ids){
    applyInput(game,game.turn,{type:'shoot',angle:0,power:.1})
    game.balls[0].vx=game.balls[0].vy=0
    for(const id of ids)Object.assign(game.balls[id],{x:50,y:52,vx:0,vy:0})
    advance(game,.1)
  }
  pocket([1]);assert.deepEqual(game.score,[1,0]);assert.equal(game.turn,0)
  pocket([0,2]);assert.deepEqual(game.score,[1,1]);assert.equal(game.turn,1);assert.equal(game.balls[0].down,false)
  pocket([3,4,5]);assert.equal(game.result,1)
})

test('陀螺出界计分，冲刺冷却与抢三',()=>{
  const s=createGame('tops')
  advance(s,1)
  applyInput(s,0,{type:'keys',x:1,y:0})
  assert.equal(applyInput(s,0,{type:'dash'}),true)
  assert.equal(applyInput(s,0,{type:'dash'}),false)
  for(let i=0;i<3;i++){s.freeze=0;s.tops[1].x=601;tick(s,1/60)}
  assert.equal(s.result,0)
})

test('拼豆支持双方共同拼、覆盖和取下，不计空白格',()=>{
  const s=createGame('beads'),target=patterns[0].cells
  assert.equal(applyInput(s,0,{type:'bead',index:0,color:2}),false)
  const k=target.findIndex(Boolean),color=target[k]
  applyInput(s,0,{type:'bead',index:k,color})
  applyInput(s,1,{type:'bead',index:k,color:6})
  assert.equal(s.correct,0)
  applyInput(s,1,{type:'bead',index:k,color:0})
  target.forEach((color,i)=>{if(color)applyInput(s,i%2,{type:'bead',index:i,color})})
  assert.equal(s.result,'team')
  assert.equal(s.correct,target.filter(Boolean).length)
  assert.notEqual(createGame('beads',1).pattern,s.pattern)
})

test('抬棺需同步迈步并按障碍调整两端高度，包含成功与失败',()=>{
  const s=createGame('carry')
  applyInput(s,0,{type:'step'});advance(s,.9);applyInput(s,1,{type:'step'})
  assert.equal(s.distance,0)
  advance(s,1)
  while(s.result===null){
    const high=obstacles[s.next]?.high??false
    for(let p=0;p<2;p++){applyInput(s,p,{type:'lift',high});applyInput(s,p,{type:'step'})}
    advance(s,.3)
  }
  assert.equal(s.result,'team');assert.equal(s.distance,100);assert.equal(s.hearts,3)
  const f=createGame('carry');f.distance=16
  for(let i=0;i<3;i++){applyInput(f,0,{type:'step'});applyInput(f,1,{type:'step'});advance(f,.3)}
  assert.equal(f.result,'failed');assert.equal(f.hearts,0)
})

test('练习搭档能配合迈步和拼豆',()=>{
  const s=createGame('carry'),bot={next:0}
  applyInput(s,0,{type:'step'})
  for(let i=0;i<32;i++){tick(s,1/60);practicePartner(s,bot)}
  assert.equal(s.distance,4)
  const b=createGame('beads'),target=patterns[b.pattern].cells,k=target.findIndex(Boolean)
  applyInput(b,0,{type:'bead',index:k,color:target[k]});practicePartner(b,{next:0})
  assert.equal(b.correct,2)
})
