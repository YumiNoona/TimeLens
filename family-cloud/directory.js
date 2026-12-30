import {activity,allowance} from './analytics.js'
// All state transitions are synchronous in one SQLite Durable Object.
// No child activity, coordinates, names of apps or bot credentials are stored here.
const alphabet='ABCDEFGHJKLMNPQRSTUVWXYZ23456789'
const random=n=>Array.from(crypto.getRandomValues(new Uint8Array(n)),b=>alphabet[b%32]).join('')
const ticket=()=>{let code;do{code=random(5)}while(!/[A-Z]/.test(code)||!/[2-9]/.test(code));return code}
const digits=()=>String(crypto.getRandomValues(new Uint32Array(1))[0]%1000000).padStart(6,'0')
export const help=`🌿 TimeLens Family

Choose a device below to see its activity, check its location or change a limit.

First time here?
1. In TimeLens, open Settings → Family → Link Telegram.
2. Send /pair followed by the five characters on the phone.
3. Enter the six digits from this chat on that phone. Choose permissions and start sharing.

Use /kids whenever you want to switch phones.`
const privacy='Private chats only. Cloudflare processes requests and stores device links, labels and temporary commands. Telegram receives replies, including enabled app and location data, as cloud messages. Opening a map link gives Google those coordinates. Disconnect on the phone or use /unpair. Delete Telegram messages separately.'
const button=(text,callback_data)=>({text,callback_data})
const keyboard=(...rows)=>({inline_keyboard:rows})
const home=keyboard([button('📱 My devices','/kids'),button('🔗 Pair a phone','/start')],[button('🔒 Privacy','/privacy'),button('📖 Commands','/commands')])
const back=n=>[button('‹ Device menu','/device '+n),button('All devices','/kids')]
const menu=n=>keyboard(
  [button('📊 Today','/today '+n),button('📱 Top apps','/apps '+n)],
  [button('🔁 Visits by app','/visits '+n),button('📅 History','/dates '+n)],
  [button('📍 Map','/map '+n),button('🟢 Status','/status '+n)],
  [button('⏱ Time limits','/limits '+n),button('⏸ App breaks','/breaks '+n)],
  [button('Switch device','/kids')])
const reply=(text,keyboard)=>({text,keyboard})
const actions={
  today:'Checking today’s screen time',apps:'Getting app usage',history:'Looking up the saved day',
  where:'Checking location',map:'Getting a map link',status:'Checking the connection',
  phone:'Creating a daily phone limit',limits:'Reading time limits',lock:'Starting an app break',unlock:'Ending the app break',
  bonus:'Setting extra time for today',limit:'Changing the daily limit',pause:'Pausing today’s limit',
  resume:'Restoring the regular schedule'
}
function deviceAnswer(row,p,text){
  const n=row.slot
  const lines=text.split('\n')
  const rows=[]
  if(p.verb==='limits' && lines[0]==='Rules'){
    for(const line of lines.slice(1,25)){
      const m=line.match(/^(\d+) · (.+?) · /)
      if(m)rows.push([button('Adjust '+m[2].slice(0,34),'/rule '+n+' '+m[1])])
    }
    text='⏱ Time limits\n\n'+lines.slice(1).map(allowance).join('\n\n')
  }
  if(p.verb==='limits' && (text.startsWith('No rules saved') || text.startsWith('No phone limit') || lines[0]==='Rules')){
    rows.push([button('Set daily phone limit','/newphone '+n)])
    if(text.startsWith('No rules saved'))text='No limits yet. Choose a daily allowance for the whole phone below.'
  }
  if(p.verb==='phone' && text==='Unknown request')text='Update TimeLens on this device to create a phone limit from Telegram.'
  if(p.verb==='phone')rows.push([button('Check limits','/limits '+n)])
  if(p.verb==='map'){
    const url=text.match(/https:\/\/maps\.google\.com\/\?q=-?[\d.]+,-?[\d.]+$/)?.[0]
    if(url)rows.push([{text:'📍 Open Google Maps',url}])
  }
  if(['today','apps','history'].includes(p.verb)){
    text=activity(text,p.view==='visits')
    if(p.verb!=='history')rows.push([button('⏱ Time by app','/apps '+n),button('🔁 Visits by app','/visits '+n)])
    rows.push([button('📅 History','/dates '+n)])
  }
  if(p.verb==='resume' && text.endsWith(' · regular schedule restored'))
    text='▶️ '+text.split(' · regular schedule restored')[0]+' is back on its regular schedule. Today’s pause or bonus has ended.'
  if(p.verb==='pause' && text.endsWith(' · paused today'))
    text='⏸ '+text.split(' · paused today')[0]+' is paused until midnight.'
  return reply('📱 '+row.label+'  ·  #'+n+'\n\n'+text,keyboard(...rows,back(n)))
}
export class Directory {
  constructor(sql){
    this.sql=sql
    sql.exec(`
      CREATE TABLE IF NOT EXISTS devices(
        token TEXT PRIMARY KEY, label TEXT NOT NULL, code TEXT UNIQUE, expires INTEGER,
        candidate TEXT, proof TEXT, failed INTEGER DEFAULT 0,
        owner TEXT, slot INTEGER, pending TEXT, deadline INTEGER, lastRules INTEGER,
        UNIQUE(owner,slot));
      CREATE TABLE IF NOT EXISTS owners(owner TEXT PRIMARY KEY, next INTEGER);
      CREATE TABLE IF NOT EXISTS seen(id INTEGER PRIMARY KEY, expiry INTEGER);
      CREATE TABLE IF NOT EXISTS requests(id TEXT PRIMARY KEY,token TEXT NOT NULL,deadline INTEGER NOT NULL,message INTEGER,attempts INTEGER DEFAULT 0);
      CREATE INDEX IF NOT EXISTS due_requests ON requests(deadline);
      CREATE TABLE IF NOT EXISTS rates(k TEXT PRIMARY KEY, hits INTEGER, expiry INTEGER);
    `)
  }
  one(q,...args){return [...this.sql.exec(q,...args)][0]}
  clean(now){
    this.sql.exec('DELETE FROM requests WHERE NOT EXISTS (SELECT 1 FROM devices WHERE devices.token=requests.token)')
    this.sql.exec('DELETE FROM devices WHERE owner IS NULL AND expires<=?',now)
    this.sql.exec('DELETE FROM rates WHERE expiry<=?',now)
    this.sql.exec('DELETE FROM seen WHERE expiry<=?',now)
    this.sql.exec('UPDATE devices SET pending=NULL,deadline=NULL WHERE deadline<=?',now)
  }
  rate(key,max,now){
    const row=this.one('INSERT INTO rates VALUES(?,1,?) ON CONFLICT(k) DO UPDATE SET hits=CASE WHEN expiry<=? THEN 1 ELSE hits+1 END,expiry=CASE WHEN expiry<=? THEN excluded.expiry ELSE expiry END RETURNING hits',key,now+60000,now,now)
    return row.hits<=max
  }
  device(token,path,b,now,ip){
    const sql=this.sql
    const row=this.one('SELECT * FROM devices WHERE token=?',token)
    if(path==='invite'){
      if(!this.rate('ip:'+ip,12,now))return {error:'Try again in one minute'}
      if(row?.owner)return {error:'Already connected'}
      this.clean(now)
      const label=String(b.label||'').replace(/[\p{C}]/gu,'').trim().slice(0,24)
      if(!label)return {error:'Add a device name'}
      let code
      do{code=ticket()}while(this.one('SELECT 1 FROM devices WHERE code=?',code))
      sql.exec('INSERT OR REPLACE INTO devices(token,label,code,expires) VALUES(?,?,?,?)',token,label,code,now+180000)
      return {code,expires:now+180000}
    }
    if(!row)return {removed:true}
    if(path==='unlink'){
      sql.exec('DELETE FROM devices WHERE token=?',token)
      return {removed:true}
    }
    if(path==='confirm'){
      if(row.owner)return {connected:true,slot:row.slot}
      if(row.expires<=now || row.failed>=5)return {error:'Code expired'}
      if(!row.candidate)return {error:'Send the pairing code to the bot first'}
      if(row.proof!==b.proof){
        sql.exec('UPDATE devices SET failed=failed+1 WHERE token=?',token)
        return {error:'Check the six digits in Telegram'}
      }
      const slot=this.one('INSERT INTO owners VALUES(?,1) ON CONFLICT(owner) DO UPDATE SET next=next+1 RETURNING next',row.candidate).next
      sql.exec('UPDATE devices SET owner=candidate,slot=?,candidate=NULL,code=NULL,proof=NULL,expires=NULL WHERE token=?',slot,token)
      return {connected:true,slot,notify:row.candidate,answer:reply('Paired '+row.label+' · device '+slot+'. Start sharing in TimeLens. Use /kids for your devices.',menu(slot))}
    }
    if(!row.owner)return {removed:true}
    const pending=row.pending && row.deadline>now?JSON.parse(row.pending):null
    if(path==='poll')return {connected:true,command:pending}
    if(path==='answer'){
      if(!pending || pending.id!==b.id || typeof b.text!=='string')return {expired:true}
      return {messageId:this.one('SELECT message FROM requests WHERE id=?',pending.id)?.message,notify:row.owner,answer:deviceAnswer(row,pending,b.text.slice(0,3500)),receipt:pending.id}
    }
    return {error:'Invalid request'}
  }
  delivered(token,id,now,listed){
    this.sql.exec('DELETE FROM requests WHERE id=? AND token=?',id,token)
    const row=this.one('SELECT pending FROM devices WHERE token=?',token)
    if(!row?.pending)return
    const p=JSON.parse(row.pending)
    if(p.id!==id)return
    this.sql.exec('UPDATE devices SET pending=NULL,deadline=NULL,lastRules=CASE WHEN ? THEN ? ELSE lastRules END WHERE token=?',p.verb==='limits'&&listed?1:0,now,token)
  }
  chat(owner,update,text,now){
    this.clean(now)
    if(!this.one('INSERT OR IGNORE INTO seen VALUES(?,?) RETURNING id',update,now+600000))return
    if(!this.rate('chat:'+owner,30,now))return reply('Too many requests. Try again in a minute.')
    const [requested,...args]=text.trim().split(/\s+/)
    const verb=requested==='/visits'?'/apps':requested
    if(verb==='/privacy')return reply(privacy,home)
    if(verb==='/start'||verb==='/help')return reply(help,home)
    if(verb==='/commands')return reply(`📖 Commands for device 1

/today 1  •  /apps 1  •  /visits 1  •  /status 1
/history 1 YYYY-MM-DD
/map 1  •  /where 1

Create a daily phone limit with /phone 1 120.\nFor existing rules use /limits 1 first. For rule 2:
/bonus 1 2 15 sets 15 extra minutes today
/limit 1 2 120 sets 120 minutes daily
/pause 1 2 pauses the limit until midnight
/resume 1 2 restores the regular schedule

/lock 1 30 pauses eligible apps for 30 minutes
/unlock 1 ends the break
/unpair 1 disconnects this phone

Use the numbers from /kids and /limits.`,home)
    if(verb==='/pair'){
      if(!this.rate('pair:'+owner,6,now))return reply('Too many tries. Wait one minute.')
      const proof=digits()
      const match=args.length===1 && this.one('UPDATE devices SET candidate=?,proof=? WHERE code=? AND expires>? AND owner IS NULL AND candidate IS NULL RETURNING label',owner,proof,args[0].toUpperCase(),now)
      return reply(match?'Enter '+proof+' on the phone showing this code before it expires. Do not send this number to anyone.':'Open TimeLens → Family → Link Telegram. Send /pair followed by a fresh five-character code.')
    }
    if(verb==='/kids'){
      const devices=[...this.sql.exec('SELECT slot,label FROM devices WHERE owner=? ORDER BY slot',owner)]
      if(!devices.length)return reply('No paired phones yet. Tap Pair a phone to get started.',home)
      return reply('📱 Your devices\n\nChoose a phone to see its controls.',{inline_keyboard:devices.slice(0,30).map(d=>[{text:d.slot+' · '+d.label,callback_data:'/device '+d.slot}])})
    }
    if(!/^\d{1,8}$/.test(args[0]||''))return reply(help)
    const n=Number(args[0])
    const row=this.one('SELECT * FROM devices WHERE owner=? AND slot=?',owner,n)
    if(!row)return reply('Device unavailable. Choose a connected phone.',home)
    if(verb==='/device')return reply('📱 '+row.label+'  ·  #'+n+'\n\nWhat would you like to check?',menu(n))
    if(verb==='/newphone')return reply(row.label+' · Daily phone limit\n\nChoose a daily allowance. A new rule counts today’s usage immediately. Existing phone rules are kept. For custom minutes send /phone '+n+' 90.',keyboard(
      [button('1 hour','/phone '+n+' 60'),button('2 hours','/phone '+n+' 120'),button('3 hours','/phone '+n+' 180')],back(n)))
    if(verb==='/dates')return reply('📅 '+row.label+' · Daily activity\n\nSend /history '+n+' YYYY-MM-DD with the date on the phone. For example, /history '+n+' '+new Date(now-86400000).toISOString().slice(0,10),keyboard([button('Today','/today '+n)],back(n)))
    if(verb==='/breaks')return reply('⏸ '+row.label+' · App breaks\n\nTap a duration to pause eligible apps immediately. Calls and safety controls stay available.',keyboard(
      [button('Pause 15 min','/lock '+n+' 15'),button('Pause 30 min','/lock '+n+' 30')],
      [button('▶ End break','/unlock '+n)],back(n)))
    if(verb==='/rule'){
      if(!row.lastRules || now-row.lastRules>300000 || !/^(?:[1-9]|1[0-9]|2[0-4])$/.test(args[1]))return reply('Refresh the rule list first.',menu(n))
      const target=n+' '+args[1]
      return reply('⏱ '+row.label+' · Rule '+args[1]+'\n\nChoose today’s total bonus. It replaces any earlier bonus. Resume clears today’s changes.\n\nFor a permanent change, send /limit '+target+' followed by the daily minutes.',keyboard(
        [button('Set +15 min','/bonus '+target+' 15'),button('Set +30 min','/bonus '+target+' 30')],
        [button('Pause limit today','/pause '+target),button('Resume limit','/resume '+target)],back(n)))
    }
    if(verb==='/unpair'){
      if(args[1]!=='confirm')return reply('Remove '+row.label+'? Send /unpair '+n+' confirm. Existing time limits stay in place.')
      this.sql.exec('DELETE FROM devices WHERE owner=? AND slot=?',owner,n)
      return reply('Disconnected. Use /kids to review devices.')
    }
    const command={id:crypto.randomUUID(),verb:verb.slice(1),until:now+90000}
    if(requested==='/visits')command.view='visits'
    const num=(s,lo,hi)=>/^\d{1,4}$/.test(s||'') && Number(s)>=lo && Number(s)<=hi
    if(!verb.startsWith('/'))return reply(help)
    if(verb==='/phone'){
      if(args.length!==2||!num(args[1],1,1440))return reply('Send /phone '+n+' followed by 1 to 1440 minutes.')
      command.value=Number(args[1])
    }else if(['/limit','/bonus','/pause','/resume'].includes(verb)){
      if(!row.lastRules || now-row.lastRules>300000)return reply('Refresh /limits '+n+' first. Rule numbers are valid for five minutes.',menu(n))
      if(!num(args[1],1,24))return reply(help)
      command.rule=Number(args[1])
      if(verb==='/limit'||verb==='/bonus'){
        if(args.length!==3 || !num(args[2],1,verb==='/limit'?1440:240))return reply(help)
        command.value=Number(args[2])
      }else if(args.length!==2)return reply(help)
    }else if(verb==='/history'){
      const when=Date.parse(args[1])
      if(args.length!==2 || !/^\d{4}-\d\d-\d\d$/.test(args[1]) || !Number.isFinite(when) || new Date(when).toISOString().slice(0,10)!==args[1] || now-when>502*86400000 || when>now+86400000)return reply('Use /history '+n+' YYYY-MM-DD for a saved day.')
      command.day=args[1]
    }else if(verb==='/lock'){
      if(args.length!==2 || !num(args[1],1,120))return reply('Use /lock '+n+' 30 for 30 minutes. Maximum 120.')
      command.value=Number(args[1])
    }else if(!['/today','/apps','/where','/map','/limits','/status','/unlock'].includes(verb)||args.length!==1)return reply(help)
    if(row.pending && row.deadline>now)return reply('⏳ '+row.label+' has a pending request. Try again after its reply or in '+Math.ceil((row.deadline-now)/1000)+' seconds.')
    this.sql.exec('UPDATE devices SET pending=?,deadline=? WHERE token=?',JSON.stringify(command),command.until,row.token)
    this.sql.exec('INSERT INTO requests(id,token,deadline) VALUES(?,?,?)',command.id,row.token,command.until)
    return {...reply(row.label+' · '+actions[command.verb]+'…\nThis message updates automatically within 90 seconds.'),requestId:command.id,deadline:command.until}
  }
}
