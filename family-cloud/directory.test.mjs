import {test} from 'node:test'
import assert from 'node:assert/strict'
import {DatabaseSync} from 'node:sqlite'
import {Directory} from './directory.js'

function fixture(){
  const db=new DatabaseSync(':memory:')
  const directory=new Directory({exec(q,...args){if(!args.length)return db.exec(q);return db.prepare(q).all(...args)}})
  let time=Date.now(),seq=0
  const device=(key,path,b={})=>directory.device(key,path,b,time,'sample')
  const chat=(user,text,button=false)=>directory.chat(user,++seq,text,time,button)
  function pair(user,key,label='Phone'){
    const invite=device(key,'invite',{label})
    const message=chat(user,'/pair '+invite.code)
    const proof=message.text.match(/\d{6}/)[0]
    return device(key,'confirm',{proof})
  }
  return {directory,device,chat,pair,advance:ms=>time+=ms,now:()=>time}
}
test('shared device names and independent accounts',()=>{
  const {chat,device,pair}=fixture()
  assert.equal(pair('11','a').slot,1)
  assert.equal(pair('11','b').slot,2)
  assert.equal(pair('22','c').slot,1)
  chat('11','/today 2')
  assert.equal(device('a','poll').command,null)
  assert.equal(device('b','poll').command.verb,'today')
  assert.equal(device('c','poll').command,null)
  assert.match(chat('22','/map 2').text,/unavailable/)
  chat('11','/unpair 1')
  chat('11','/unpair 1 confirm')
  assert.equal(device('a','poll').removed,true)
  assert.equal(pair('11','d').slot,3)
})
test('proof, expiry, replay and device revocation',()=>{
  const {chat,device,advance}=fixture()
  const {code}=device('x','invite',{label:'Kid'})
  assert.match(code,/^(?=.*[A-Z])(?=.*[0-9]).{5}$/)
  const proof=chat('11','/pair '+code).text.match(/\d{6}/)[0]
  assert.doesNotMatch(chat('22','/pair '+code).text,/\d{6}/)
  assert.ok(device('x','confirm',{proof:'invalid'}).error)
  advance(180001)
  assert.ok(device('x','confirm',{proof}).error)
  assert.equal(device('x','poll').removed,true)
})
test('locks, concurrent changes, wrong acknowledgements, stale retries',()=>{
  const {chat,device,pair,advance,directory,now}=fixture()
  pair('11','a')
  assert.match(chat('11','/lock 1 121').text,/Maximum/)
  directory.chat('11',100,'/lock 1 30',now())
  const p=device('a','poll').command
  assert.equal(p.value,30)
  assert.equal(directory.chat('11',100,'/lock 1 30',now()),undefined)
  assert.match(chat('11','/today 1').text,/pending/)
  assert.ok(device('a','answer',{id:'other',text:'no'}).expired)
  assert.equal(device('a','answer',{id:p.id,text:'yes'}).notify,'11')
  directory.delivered('a',p.id,now(),false)
  assert.equal(device('a','poll').command,null)
  chat('11','/unlock 1')
  advance(90001)
  assert.equal(device('a','poll').command,null)
})
test('only change limits after recent rule list',()=>{
  const {chat,device,pair,directory,now}=fixture()
  pair('11','a')
  assert.match(chat('11','/bonus 1 2 10').text,/Refresh/)
  chat('11','/limits 1')
  directory.delivered('a',device('a','poll').command.id,now(),true)
  chat('11','/bonus 1 2 10')
  assert.equal(device('a','poll').command.value,10)
})

test('offline expiry frees the queue and forbids stale replies after reconnect',()=>{
  const {device,chat,pair,advance}=fixture()
  pair('11','phone')
  chat('11','/status 1')
  const old=device('phone','poll').command
  advance(90000)
  assert.equal(device('phone','poll').command,null)
  chat('11','/apps 1')
  assert.equal(device('phone','answer',{id:old.id,text:'old'}).expired,true)
  assert.equal(device('phone','poll').command.verb,'apps')
  chat('11','/unpair 1')
  chat('11','/unpair 1 confirm')
  assert.equal(device('phone','poll').removed,true)
})

test('rule access expires after five minutes and invalid dates are rejected',()=>{
  const {device,chat,pair,directory,now,advance}=fixture()
  pair('11','phone')
  chat('11','/limits 1')
  directory.delivered('phone',device('phone','poll').command.id,now(),true)
  for(const text of ['/limit 1 1 1441','/pause 1 0','/bonus 1 1 241','/resume 1 25','/history 1 2026-02-30']){
    chat('11',text)
    assert.equal(device('phone','poll').command,null)
  }
  advance(300001)
  assert.match(chat('11','/pause 1 1').text,/Refresh/)
})

test('visual menus select a device, preserve its slot and explain automatic replies',()=>{
  const {device,chat,pair,now,directory}=fixture()
  const buttons=r=>r.keyboard.inline_keyboard.flat()
  pair('11','a')
  pair('11','b','Tablet')
  const start=chat('11','/start')
  assert.ok(buttons(start).some(b=>b.callback_data==='/kids'))
  const menu=chat('11',buttons(chat('11','/kids'))[1].callback_data)
  assert.ok(buttons(menu).every(b=>b.callback_data==='/kids'||b.callback_data.endsWith(' 2')))
  const queued=chat('11','/limits 2')
  assert.match(queued.text,/automatically/)
  assert.doesNotMatch(queued.text,/confirm|Requested/)
  const id=device('b','poll').command.id
  const result=device('b','answer',{id,text:'Rules\n1 · Music · 20 min used / 180 min'})
  directory.delivered('b',id,now(),true)
  const edit=buttons(result.answer)[0]
  assert.equal(edit.callback_data,'/rule 2 1')
  const resume=buttons(chat('11',edit.callback_data)).find(b=>b.text==='Resume limit')
  assert.equal(resume.callback_data,'/resume 2 1')
  assert.match(chat('11',resume.callback_data).text,/regular schedule/)
  assert.equal(device('a','poll').command,null)
  assert.equal(device('b','poll').command.verb,'resume')
})

test('map shortcut only uses approved coordinates, and breaks are explicit',()=>{
  const {device,chat,pair}=fixture()
  pair('11','a')
  const breaks=chat('11','/breaks 1').keyboard.inline_keyboard
  assert.equal(breaks[0][0].callback_data,'/lock 1 15')
  assert.equal(device('a','poll').command,null)
  chat('11','/map 1')
  const id=device('a','poll').command.id
  const map=text=>device('a','answer',{id,text}).answer.keyboard.inline_keyboard.flat()
  assert.ok(!map('Location off').some(b=>b.url))
  assert.ok(map('±5 m · https://maps.google.com/?q=37.42,-122.08').some(b=>b.url))
})

test('disconnect is scoped, expires and works for an offline second phone',()=>{
  const {chat,pair,device,advance}=fixture()
  for(const owner of ['11','22'])for(const key of ['a','b'])pair(owner,owner+key)
  const prompt=chat('11','/REMOVE@TimeLensFamilyBot #2')
  const action=prompt.keyboard.inline_keyboard[0][0].callback_data
  assert.ok(action.length<=64)
  assert.match(chat('22',action).text,/expired/)
  advance(180001)
  assert.match(chat('11',action).text,/expired/)
  const fresh=chat('11','/unlink 2').keyboard.inline_keyboard[0][0].callback_data
  assert.match(chat('11',fresh).text,/Disconnected/)
  assert.equal(device('11b','poll').removed,true)
  for(const key of ['11a','22a','22b'])assert.equal(device(key,'poll').connected,true)
})

test('disconnect menu reaches devices beyond the first page',()=>{
  const {chat,pair,advance}=fixture()
  for(let i=1;i<=11;i++){
    advance(61000)
    pair('11','token'+i,'Phone '+i)
  }
  const buttons=card=>card.keyboard.inline_keyboard.flat()
  const first=chat('11','/remove')
  const next=buttons(first).find(b=>b.text.includes('Next'))
  const last=chat('11',next.callback_data)
  assert.match(buttons(last)[0].text,/^#11 · Phone 11/)
  assert.equal(buttons(last)[0].callback_data,'/unpair 11')
  assert.ok(buttons(last).some(b=>b.text.includes('Previous')))
})

test('positions compact while old buttons stay bound to their original pairing',()=>{
  const {chat,pair,device}=fixture()
  const click=data=>chat('11',data,true)
  const list=()=>chat('11','/kids').keyboard.inline_keyboard.flat().filter(b=>b.callback_data.startsWith('/device '))
  pair('11','a','Alpha')
  pair('11','b','Bravo')
  pair('11','c','Charlie')
  pair('22','x','Other')
  const [a,b,c]=list()
  const prompt=chat('11','/remove #2')
  assert.match(click(prompt.keyboard.inline_keyboard[0][0].callback_data).text,/Disconnected · Bravo/)
  assert.match(list()[1].text,/^#2 · Charlie/)
  assert.match(click(b.callback_data).text,/unavailable/)
  assert.match(click(c.callback_data).text,/Charlie.*#2/)
  assert.match(click('/newphone 3').text,/send \/phone 2 90/)
  assert.match(chat('22','/device 1').text,/Other.*#1/)
  chat('11','/remove 1')
  device('a','unlink')
  assert.match(chat('11','/remove 1 confirm').text,/Disconnect Charlie/)
  assert.match(click(a.callback_data).text,/unavailable/)
  assert.match(click(c.callback_data).text,/Charlie.*#1/)
  chat('11','/status #1')
  assert.equal(device('c','poll').command.verb,'status')
  device('c','unlink')
  assert.match(chat('11','/kids').text,/No paired/)
  const fresh=pair('11','d','Delta')
  assert.equal(fresh.slot,4)
  assert.match(fresh.answer.text,/device #1/)
  assert.match(list()[0].text,/^#1 · Delta/)
  assert.match(click('/lock 1 30').text,/unavailable/)
  assert.equal(device('d','poll').command,null)
  assert.match(click(list()[0].callback_data).text,/Delta.*#1/)
})
