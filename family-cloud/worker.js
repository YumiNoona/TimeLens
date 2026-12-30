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
  return res.ok && (await res.json()).ok
}
function send(env,id,answer){
  return telegram(env,'sendMessage',{chat_id:id,text:answer.text,reply_markup:answer.keyboard,
    protect_content:true,link_preview_options:{is_disabled:true}})
}
export class FamilyDirectory extends DurableObject {
  constructor(ctx,env){
    super(ctx,env)
    this.dir=new Directory(ctx.storage.sql)
    this.inflight=new Set()
  }
  async fetch(req){
    const {path,body,token,ip}=await req.json()
    const now=Date.now()
    if(path==='cleanup'){this.dir.clean(now);return response({ok:true})}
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
        if(!/^\/(?:(?:start|privacy|kids|commands)|(?:device|dates|breaks|apps|visits|today|limits|where|status|map) \d+|rule \d+ \d+|(?:pause|resume) \d+ \d+|bonus \d+ \d+ (?:15|30)|lock \d+ (?:15|30)|unlock \d+)$/.test(text))return response({})
        const maxAge=/^\/(rule|bonus|pause|resume|lock|unlock) /.test(text)?300000:Infinity
        if(!msg.date || now-msg.date*1000>maxAge){
          await telegram(this.env,'answerCallbackQuery',{callback_query_id:callback.id,text:'This control expired. Open /kids for fresh controls.',show_alert:true})
          return response({})
        }
      }
      const answer=this.dir.chat(String(who.id),body.update_id,text,now)
      if(callback)await telegram(this.env,'answerCallbackQuery',{callback_query_id:callback.id}).catch(()=>{})
      if(answer)await send(this.env,who.id,answer)
      return response({})
    }
    const result=this.dir.device(token,path,body,now,ip)
    const {notify,answer,receipt,...publicData}=result
    if(notify){
      if(receipt && this.inflight.has(receipt))return response({retry:true},503)
      if(receipt)this.inflight.add(receipt)
      try{
        const sent=await send(this.env,notify,answer)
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
      if(path==='health')return response({ready:!!env.TOKEN && !!env.HOOK,version:1})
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
