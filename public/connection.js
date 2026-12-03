export async function request(path, data, token) {
  const headers = { 'Content-Type':'application/json' }
  if (token) headers.Authorization = 'Bearer ' + token
  const controller = new AbortController()
  const timeout = setTimeout(() => controller.abort(), 12000)
  try {
    const res = await fetch(path,{ method:'POST', headers, body:JSON.stringify(data), signal:controller.signal, cache:'no-store' })
    const value = await res.json()
    if (!res.ok) throw Object.assign(new Error(value.error || '请求失败'), { status:res.status })
    return value
  } finally { clearTimeout(timeout) }
}

export class RoomConnection {
  constructor(ticket, receive, lost, ended) {
    this.ticket=ticket
    this.base='/api/rooms/'+encodeURIComponent(ticket.code)+'/'
    this.receive=receive
    this.lost=lost
    this.ended=ended
    this.active=true
    this.round=0
    this.seq=0
    this.queue=[]
    this.connected=false
    this.sending=false
  }
  async listen() {
    let delay=450
    while(this.active) {
      const controller=new AbortController()
      this.controller=controller
      let watchdog
      const watch=()=>{clearTimeout(watchdog);watchdog=setTimeout(()=>controller.abort(),16000)}
      try {
        watch()
        const res=await fetch(this.base+'stream',{headers:{Authorization:'Bearer '+this.ticket.token},cache:'no-store',signal:controller.signal})
        if(!res.ok){
          const err=await res.json()
          if([403,404].includes(res.status)){this.finish(err.error);return}
          throw new Error('连接失败')
        }
        const reader=res.body.getReader(), decoder=new TextDecoder()
        let pending=''
        while(this.active){
          const chunk=await reader.read()
          if(chunk.done)break
          watch()
          pending+=decoder.decode(chunk.value,{stream:true})
          let pos
          while((pos=pending.indexOf('\n'))>=0){
            const row=pending.slice(0,pos);pending=pending.slice(pos+1)
            if(!row.trim())continue
            const frame=JSON.parse(row)
            if(frame.type==='closed'){this.finish(frame.message);return}
            if(frame.type!=='state')continue
            if(this.round!==frame.round){this.queue=[];this.seq=0}
            this.round=frame.round
            this.seq=Math.max(this.seq,frame.players[this.ticket.seat].ack)
            this.connected=true
            if(frame.phase!=='playing')this.queue=[]
            delay=450
            this.receive(frame)
          }
        }
      } catch {} finally { clearTimeout(watchdog) }
      if(!this.active)return
      this.connected=false
      this.queue=[]
      this.lost()
      await new Promise(resolve=>setTimeout(resolve,delay))
      delay=Math.min(3000,delay*1.6)
    }
  }
  send(event) {
    if(!this.active||!this.connected)return
    const last=this.queue.at(-1)
    if(last&&['target','keys','aim','drive','height','walk','view'].includes(event.type)&&last.type===event.type)this.queue.pop()
    if(this.queue.length>=128)return
    this.queue.push({...event,seq:++this.seq})
    this.schedule()
  }
  schedule() {
    if(this.timer||this.sending||!this.queue.length)return
    this.timer=setTimeout(()=>{this.timer=0;this.flush()},18)
  }
  async flush() {
    if(!this.active||!this.connected||this.sending||!this.queue.length)return
    this.sending=true
    const batch=this.queue.splice(0,32), round=this.round
    try { await request(this.base+'input',{round,events:batch},this.ticket.token) }
    catch(error) {
      if([403,404].includes(error.status)){this.finish(error.message);return}
      if(this.connected&&this.round===round&&this.active)this.queue.unshift(...batch)
    }finally{this.sending=false;this.schedule()}
  }
  replay() {return request(this.base+'replay',{round:this.round},this.ticket.token)}
  async leave() {
    this.stop()
    try {await request(this.base+'leave',{},this.ticket.token)} catch {}
  }
  stop(){
    this.active=false
    this.connected=false
    this.queue=[]
    clearTimeout(this.timer)
    this.controller?.abort()
  }
  finish(message){
    if(!this.active)return
    this.stop()
    this.ended(message)
  }
}
