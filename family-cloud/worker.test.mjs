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
    return Response.json({ok:true,result:{message_id:sent.length}})
  })
  const env={TOKEN:'fixture',HOOK:'test-hook',FAMILY:{idFromName:n=>n,get:()=>({
    fetch:(url,init)=>directory.fetch(new Request(url,init))
  })}}
  const sql={exec(q,...args){if(!args.length && !q.startsWith('SELECT'))return db.exec(q);return db.prepare(q).all(...args)}}
  const directory=new FamilyDirectory({storage:{sql,setAlarm:async when=>{assert.ok(when>0)}}},env)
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
  // Use the exact callback_data Telegram receives from each menu.
  let seq=100
  const callbacks=new Set()
  async function click(card,label,stale=false){
    const b=card.reply_markup.inline_keyboard.flat().find(b=>b.text.includes(label))
    assert.ok(b?.callback_data,'Missing '+label)
    const before=sent.length
    const data=b.callback_data
    callbacks.add(data.split(' ')[0])
    await call('hook',{update_id:++seq,callback_query:{
      id:String(seq),data,from:msg.from,message:{...msg,date:msg.date-(stale?601:0)}
    }})
    assert.equal(sent[before].callback_query_id,String(seq))
    if(stale){assert.equal(sent[before].show_alert,true);return}
    assert.equal(sent.length,before+(data.startsWith('/detach ') && sent[before+1].text.includes('Disconnected')?3:2),data)
    return sent[before+1]
  }
  async function request(card,label,verb,text,listed=false){
    const waiting=await click(card,label)
    assert.match(waiting.text,/automatically/)
    const {command}=await call('poll')
    assert.equal(command.verb,verb)
    await call('answer',{id:command.id,text,listed})
    return sent.at(-1)
  }
  await call('hook',{update_id:++seq,message:{...msg,text:'/start'}})
  const home=sent.at(-1)
  await click(home,'Pair a phone')
  await click(home,'Privacy')
  await click(home,'Commands')
  const devices=await click(home,'My devices')
  const panel=await click(devices,'Test')
  await click(panel,'Switch device')
  const totals='2026-12-29 · 60 min · 10 visits'
  const sample=totals+'\nMusic · 45 min · 2 visits\nMaps · 15 min · 8 visits'
  const today=await request(panel,'Today','today',totals)
  await click(today,'Device menu')
  await click(today,'All devices')
  const apps=await request(panel,'Top apps','apps',sample)
  assert.match(apps.text,/▰.*75%/)
  const visits=await request(apps,'Visits by app','apps',sample)
  assert.match(visits.text,/1\. Maps/)
  assert.match(visits.text,/80%/)
  await request(visits,'Time by app','apps',sample)
  const history=await click(panel,'History')
  await request(history,'Today','today',totals)
  await request(panel,'Status','status','Online')
  const map=await request(panel,'Map','map','±5 m · https://maps.google.com/?q=37.42,-122.08')
  assert.equal(map.reply_markup.inline_keyboard[0][0].url,'https://maps.google.com/?q=37.42,-122.08')
  const breaks=await click(panel,'App breaks')
  await click(breaks,'Pause 15',true)
  assert.equal((await call('poll')).command,null)
  for(const [label,verb] of [['Pause 15','lock'],['Pause 30','lock'],['End break','unlock']])
    await request(breaks,label,verb,'fixture')
  const limits=await request(panel,'Time limits','limits','Rules\n1 · Music · 40 min used / 120 min',true)
  assert.match(limits.text,/1h 20m left/)
  const rule=await click(limits,'Adjust Music')
  for(const [label,verb] of [['+15','bonus'],['+30','bonus'],['Pause limit','pause'],['Resume limit','resume']])
    await request(rule,label,verb,'fixture')
  db.exec('UPDATE rates SET expiry=0') // next minute of use
  const empty=await request(panel,'Time limits','limits','No rules saved. Add a phone or app group limit in TimeLens.')
  const picker=await click(empty,'Set daily phone limit')
  await request(picker,'2 hours','phone','Whole phone · 120 min daily')
  assert.equal(callbacks.size,21)
  await click(panel,'Status')
  const id=sent.length
  db.exec('UPDATE requests SET deadline=0')
  await directory.alarm()
  assert.equal(sent.at(-1).message_id,id)
  assert.match(sent.at(-1).text,/No confirmation/)
  const size=sent.length
  await directory.alarm()
  assert.equal(sent.length,size)
  db.exec('UPDATE devices SET pending=NULL, deadline=NULL')
  const queued=await click(panel,'Status')
  assert.match(queued.text,/Queued/)
  assert.match((await click(queued,'Cancel request')).text,/Cancelled/)
  assert.equal((await call('poll')).command,null)
  const next=await click(panel,'Coordinates')
  assert.match((await click(queued,'Cancel request')).text,/ended/)
  const check=await call('poll')
  assert.equal(check.command.verb,'where')
  assert.equal(check.command.dispatched,undefined)
  assert.match(sent.at(-1).text,/Processing/)
  assert.match((await click(next,'Cancel request')).text,/already received/)
  await call('answer',{id:check.command.id,text:'Live location is off.'})
  assert.match(sent.at(-1).text,/Needs attention/)
  const retry=await request(sent.at(-1),'Try again','where','Recent · ±5 m · 1,2')
  assert.match(retry.text,/Completed/)
  await request(history,history.reply_markup.inline_keyboard[1][0].text,'history',sample)
  await request(breaks,'1 hour','lock','fixture')
  const select=await click(devices,'Disconnect')
  const first=await click(select,'Test')
  assert.match((await click(first,'Cancel')).text,/still connected/)
  assert.match((await click(first,'Disconnect now')).text,/expired/)
  const confirm=await click(panel,'Disconnect')
  await click(panel,'Status')
  assert.match((await click(confirm,'Disconnect now')).text,/Disconnected/)
  assert.equal(db.prepare('SELECT count(*) n FROM requests').get().n,0)
  assert.equal((await call('poll')).removed,true)
  db.exec('UPDATE rates SET expiry=0')
  const second=await call('invite',{label:'Again'})
  await call('hook',{message:{...msg,text:'/pair '+second.code},update_id:++seq})
  await call('confirm',{proof:sent.at(-1).text.match(/\d{6}/)[0]})
  const active=await call('poll')
  assert.deepEqual(active,{connected:true,command:null})
  const list=await click(home,'My devices')
  assert.match(list.reply_markup.inline_keyboard[0][0].text,/^#1 · Again/)
  assert.equal(list.reply_markup.inline_keyboard[0][0].callback_data,'/device 2')
  assert.match((await click(panel,'Status')).text,/unavailable/)
  const current=await click(list,'Again')
  assert.match(current.text,/#1/)
  assert.match(current.text,/Online/)
  assert.doesNotMatch((await click(current,'Refresh connection')).text,/Offline/)
  const alert=await click(current,'Alerts')
  await click(alert,'Mute alerts')
  const idle=()=>db.exec('UPDATE presence SET lastSeen=lastSeen-91000')
  idle()
  assert.match((await click(current,'Refresh connection')).text,/Offline/)
  const muted=sent.length
  await call('poll')
  assert.equal(sent.length,muted)
  const settings=await click(current,'Alerts')
  await click(settings,'Turn alerts on')
  idle()
  assert.match((await click(current,'Status')).text,/Offline/)
  const beforeReturn=sent.length
  assert.deepEqual(await call('poll'),{connected:true,command:null})
  assert.match(sent.at(-1).text,/Again.*back online/)
  await call('poll')
  assert.equal(sent.length,beforeReturn+1)
  await call('hook',{message:{...msg,text:'/status 1'},update_id:++seq})
  const outstanding=sent.length
  assert.deepEqual(await call('unlink'),{removed:true})
  assert.equal(sent.at(-1).message_id,outstanding)
  assert.match(sent.at(-1).text,/ended Telegram sharing/)
  assert.equal((await call('poll')).removed,true)
  db.close()
})
