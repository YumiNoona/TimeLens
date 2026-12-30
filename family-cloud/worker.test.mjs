import {test} from 'node:test'
import assert from 'node:assert/strict'
import {DatabaseSync} from 'node:sqlite'
import {registerHooks} from 'node:module'

const mock='data:text/javascript,'+encodeURIComponent('export class DurableObject { constructor(ctx,env){this.env=env} }')
const hooks=registerHooks({resolve(id,ctx,next){
  return id==='cloudflare:workers'?{url:mock,shortCircuit:true}:next(id,ctx)
}})
const {default:worker,FamilyDirectory}=await import('./worker.js')
hooks.deregister()

test('signed private Telegram webhook to device and back, including retries',async t=>{
  const db=new DatabaseSync(':memory:')
  const sent=[]
  let fail=false
  t.mock.method(globalThis,'fetch',async (url,options)=>{
    assert.ok(url.startsWith('https://api.telegram.org/botfixture/'))
    if(fail)return Response.json({ok:false},{status:503})
    sent.push(JSON.parse(options.body))
    return Response.json({ok:true})
  })
  const env={TOKEN:'fixture',HOOK:'test-hook',FAMILY:{idFromName:n=>n,get:()=>({
    fetch:(url,init)=>directory.fetch(new Request(url,init))
  })}}
  const sql={exec(q,...args){if(!args.length)return db.exec(q);return db.prepare(q).all(...args)}}
  const directory=new FamilyDirectory({storage:{sql}},env)
  async function call(path,body={},status=200,secret=env.HOOK){
    const req=new Request('https://example.org/'+path,{method:'POST',headers:{
      'Content-Type':'application/json','Authorization':'Bearer '+'a'.repeat(64),
      'X-Telegram-Bot-Api-Secret-Token':secret},body:JSON.stringify(body)})
    const response=await worker.fetch(req,env)
    assert.equal(response.status,status)
    return response.json()
  }
  const {code}=await call('invite',{label:'Test'})
  const msg={date:Math.floor(Date.now()/1000),from:{id:42},chat:{id:42,type:'private'},text:'/pair '+code}
  const update={message:msg,update_id:1}
  await call('hook',update,403,'invalid')
  await call('hook',{...update,message:{...msg,chat:{id:42,type:'group'}}})
  await call('hook',{...update,message:{...msg,from:{id:43}}})
  assert.equal(sent.length,0)
  await call('hook',update)
  await call('hook',update)
  assert.equal(sent.length,1)
  const proof=sent[0].text.match(/\d{6}/)[0]
  assert.equal((await call('confirm',{proof})).slot,1)
  await call('hook',{message:{...msg,text:'/today 1'},update_id:2})
  const {command}=await call('poll')
  assert.equal(command.verb,'today')
  const reply={id:command.id,text:'fixture usage'}
  fail=true
  await call('answer',reply,503)
  fail=false
  assert.equal((await call('poll')).command.id,command.id)
  await call('answer',reply)
  assert.equal(sent.at(-1).chat_id,'42')
  assert.match(sent.at(-1).text,/fixture usage/)
  assert.equal((await call('poll')).command,null)
  assert.equal((await call('answer',reply)).expired,true)
  await call('unlink')
  assert.equal((await call('poll')).removed,true)
  db.close()
})
