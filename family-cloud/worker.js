import {DurableObject} from 'cloudflare:workers'
import {Directory} from './directory.js'

const response=(data,status=200)=>Response.json(data,{status,headers:{'Cache-Control':'no-store'}})
async function digest(value){
  const bytes=await crypto.subtle.digest('SHA-256',new TextEncoder().encode(value))
  return Array.from(new Uint8Array(bytes),v=>v.toString(16).padStart(2,'0')).join('')
}
async function telegram(env,method,body){
  const res=await fetch('https://api.telegram.org/bot'+env.TOKEN+'/'+method,{
    method:'POST',headers:{'Content-Type':'application/json'},redirect:'manual',body:JSON.stringify(body)
  })
  if(!res.ok)return false
  const data=await res.json()
  return data.ok && (data.result?.message_id || true)
}
async function send(env,id,answer,messageId){
  if(messageId){
    const edited=await telegram(env,'editMessageText',{chat_id:id,message_id:messageId,text:answer.text,
      reply_markup:answer.keyboard,link_preview_options:{is_disabled:true}})
    if(edited)return edited
  }
  return telegram(env,'sendMessage',{chat_id:id,text:answer.text,reply_markup:answer.keyboard,
    protect_content:true,link_preview_options:{is_disabled:true}})
}
export class FamilyDirectory extends DurableObject {
  constructor(ctx,env){
    super(ctx,env)
    this.storage=ctx.storage
    this.dir=new Directory(ctx.storage.sql)
    this.inflight=new Set()
    this.announcing=new Set()
  }
  async schedule(){
    const due=this.dir.one('SELECT MIN(deadline) AS due FROM requests')?.due
    if(due!=null)await this.storage.setAlarm(Math.max(Date.now()+500,due))
  }
  async alarm(){
    const now=Date.now()
    const rows=[...this.dir.sql.exec('SELECT r.*,d.owner,d.label,d.slot FROM requests r LEFT JOIN devices d ON r.token=d.token WHERE r.deadline<=? LIMIT 20',now)]
    for(const row of rows){
      if(this.inflight.has(row.id))continue
      if(!row.owner || row.attempts>=3){
        this.dir.sql.exec('DELETE FROM requests WHERE id=?',row.id)
        continue
      }
      const current=this.dir.one('SELECT 1 FROM requests r JOIN devices d ON d.token=r.token WHERE r.id=? AND d.owner=?',row.id,row.owner)
      if(!current)continue
      const sent=await send(this.env,row.owner,{
        text:'⌛ Timed out · '+row.label+' · No confirmation within 90 seconds.\nCheck internet and the Family sharing notification on the phone. Check its status before retrying a change.',
        keyboard:{inline_keyboard:[[{text:'Check status',callback_data:'/status '+row.slot},{text:'Device menu',callback_data:'/device '+row.slot}]]}
      },row.message).catch(()=>false)
      if(sent)this.dir.sql.exec('DELETE FROM requests WHERE id=?',row.id)
      else this.dir.sql.exec('UPDATE requests SET attempts=attempts+1,deadline=? WHERE id=?',Date.now()+15000,row.id)
    }
    await this.schedule()
  }
  async fetch(req){
    const {path,body,token,ip}=await req.json()
    const now=Date.now()
    if(path==='cleanup'){this.dir.clean(now);await this.schedule();return response({ok:true})}
    if(path==='hook'){
      const callback=body.callback_query
      const msg=callback?.message || body.message
      const who=callback?.from || msg?.from
      if(!Number.isSafeInteger(body.update_id)||!msg||msg.chat?.type!=='private'||!who||who.is_bot||
          who.id!==msg.chat.id||!Number.isSafeInteger(who.id)||who.id<=0||msg.forward_origin||msg.via_bot)return response({})
      if(!callback && (!msg.date || Math.abs(now-msg.date*1000)>90000))return response({})
      const text=callback?.data || msg.text
      if(typeof text!=='string'||text.length>160)return response({})
      if(callback){
        const supported=/^\/(?:(?:start|privacy|kids|commands|remove)|alerts \d+(?: on| off)?|(?:presence|kids|disconnects|device|unpair|newphone|dates|breaks|apps|visits|today|limits|where|status|map) \d+|(?:detach|keep|cancel) \d+ [0-9a-f-]{36}|phone \d+ (?:60|120|180)|rule \d+ \d+|(?:pause|resume) \d+ \d+|bonus \d+ \d+ (?:15|30)|history \d+ \d{4}-\d{2}-\d{2}|lock \d+ (?:15|30|60)|unlock \d+)$/.test(text)
        const maxAge=/^\/(phone|rule|bonus|pause|resume|lock|unlock) /.test(text)?300000:Infinity
        if(!supported || !msg.date || now-msg.date*1000>maxAge){
          await telegram(this.env,'answerCallbackQuery',{callback_query_id:callback.id,text:'This control expired. Open /kids for fresh controls.',show_alert:true})
          return response({})
        }
      }
      const answer=this.dir.chat(String(who.id),body.update_id,text,now,Boolean(callback))
      if(answer?.requestId)this.announcing.add(answer.requestId)
      try{
        if(answer?.requestId)await this.schedule()
        if(callback)await telegram(this.env,'answerCallbackQuery',{callback_query_id:callback.id}).catch(()=>{})
        if(answer){
          const message=await send(this.env,who.id,answer,answer.edit || (callback && /^\/(detach|keep) /.test(text)?msg.message_id:null))
          if(answer.closed)await send(this.env,who.id,{
            text:'Disconnected · No further replies from this phone. An action already received may still take effect.'
          },answer.closed).catch(()=>false)
          if(answer.requestId && Number.isSafeInteger(message)){
            const active=this.dir.one('UPDATE requests SET message=? WHERE id=? RETURNING id',message,answer.requestId)
            if(!active)await send(this.env,who.id,{text:'Request closed. Open /kids for the current status.'},message)
          }
        }
      }finally{if(answer?.requestId)this.announcing.delete(answer.requestId)}
      return response({})
    }
    const result=this.dir.device(token,path,body,now,ip)
    if(result.command && this.announcing.has(result.command.id))result.command=null
    if(result.command && !result.command.dispatched){
      const p=result.command
      const row=this.dir.one('SELECT owner,label,slot,message FROM requests JOIN devices USING(token) WHERE requests.id=?',p.id)
      if(row){
        this.dir.sql.exec('UPDATE devices SET pending=? WHERE token=?',JSON.stringify({...p,dispatched:true}),token)
        if(row.message)await telegram(this.env,'editMessageText',{
          chat_id:row.owner,message_id:row.message,
          text:'⚙️ Processing · '+row.label+'\nThe phone is checking your request. This message will update automatically.',
          reply_markup:{inline_keyboard:[[{text:'Device menu',callback_data:'/device '+row.slot}]]}
        }).catch(()=>false)
        const current=this.dir.one('SELECT pending FROM devices WHERE token=?',token)
        if(!current?.pending || JSON.parse(current.pending).id!==p.id || p.until<=Date.now())result.command=null
      }else result.command=null
    }
    if(result.command)delete result.command.dispatched
    const {notify,answer,receipt,messageId,online,...publicData}=result
    if(notify){
      if(receipt && this.inflight.has(receipt))return response({retry:true},503)
      if(receipt)this.inflight.add(receipt)
      try{
        const sent=await send(this.env,notify,answer,messageId).catch(()=>false)
        if(online && sent)this.dir.sql.exec('UPDATE presence SET notice=NULL WHERE token=? AND notice=?',token,online)
        if(receipt){
          if(!sent)return response({retry:true},503)
          this.dir.delivered(token,receipt,now,body.listed===true)
        }
      }finally{if(receipt)this.inflight.delete(receipt)}
    }
    return response(publicData)
  }
}
function directory(env){return env.FAMILY.get(env.FAMILY.idFromName('timelens-v1'))}
export default {
  async scheduled(_,env){await directory(env).fetch('https://internal/',{method:'POST',body:'{"path":"cleanup"}'})},
  async fetch(req,env){
    try{
      const path=new URL(req.url).pathname.slice(1)
      if(path==='health')return response({ready:!!env.TOKEN && !!env.HOOK,version:2})
      if(!env.TOKEN || !env.HOOK)return response({},503)
      if(req.method!=='POST' || !req.headers.get('content-type')?.startsWith('application/json'))return response({},400)
      const hook=path==='hook'
      const auth=req.headers.get('Authorization')||''
      if(hook){
        if(req.headers.get('X-Telegram-Bot-Api-Secret-Token')!==env.HOOK)return response({},403)
      }else if(!['invite','confirm','poll','answer','unlink'].includes(path)||!/^Bearer [a-f0-9]{64}$/.test(auth))return response({},401)
      if(Number(req.headers.get('content-length')||0)>32000)return response({},413)
      const input=await req.text()
      if(input.length>32000)return response({},413)
      const body=JSON.parse(input)
      if(!body || typeof body!=='object')return response({},400)
      return await directory(env).fetch('https://internal/',{method:'POST',body:JSON.stringify({
        body,path,token:hook?null:await digest(auth),ip:path==='invite'?await digest(req.headers.get('CF-Connecting-IP')||''):null
      })})
    }catch{return response({error:'Connection interrupted'},503)}
  }
}
