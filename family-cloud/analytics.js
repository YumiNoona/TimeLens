const duration=value=>value<60?value+' min':Math.floor(value/60)+'h '+value%60+'m'
const count=(n,word)=>n+' '+word+(n===1?'':'s')
function bar(value,total){
  const length=total>0?Math.min(10,Math.round(10*value/total)):0
  return '▰'.repeat(length)+'▱'.repeat(10-length)
}

// Render only what the paired phone returned. Fractions are based on rounded minutes.
export function activity(text,byVisits=false){
  const [first,...lines]=text.split('\n')
  const m=first.match(/^(\d{4}-\d\d-\d\d) · (\d+) min · (\d+) visits$/)
  if(!m)return text
  const minutes=+m[2],visits=+m[3]
  const summary=['📊  '+m[1],duration(minutes)+'   •   '+count(visits,'visit')]
  if(visits&&minutes)summary.push('About '+Math.round(minutes*60/visits)+' seconds per visit')
  const apps=lines.flatMap(line=>{
    const a=line.match(/^(.+) · (\d+) min · (\d+) visits$/)
    return a?[{name:a[1],minutes:+a[2],visits:+a[3]}]:[]
  })
  if(!apps.length)return summary.join('\n')
  const metric=byVisits?'visits':'minutes'
  const total=byVisits?visits:minutes
  apps.sort((a,b)=>b[metric]-a[metric])
  summary.push('',byVisits?'🔁  Visits by app':'⏱  Time by app')
  for(const [index,a] of apps.entries()){
    const share=total?Math.round(100*a[metric]/total):0
    summary.push((index+1)+'. '+a.name+'   ·   '+duration(a.minutes)+'   ·   '+count(a.visits,'visit'))
    if(index<6 && total)summary.push(bar(a[metric],total)+'  '+share+'%')
  }
  summary.push('','Based on reported apps and whole minutes. Short visits can show 0 min.')
  return summary.join('\n')
}
export function allowance(line){
  const match=line.match(/^(.*) · (\d+) min used \/ (\d+) min$/)
  if(!match)return line
  const used=+match[2],cap=+match[3]
  return match[1]+'\n'+bar(used,cap)+'  '+duration(Math.max(0,cap-used))+' left\n'+duration(used)+' of '+duration(cap)+' used'
}
