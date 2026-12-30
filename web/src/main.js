import './style.css';
import {
  BookOpen, CalendarDays, ChartPie, Clock3, Copy, createIcons,
  Database, Download, Globe2, Heart, HeartHandshake, Keyboard, LayoutDashboard,
  MonitorDot, Headphones, Puzzle, Shield, X
} from 'lucide';

createIcons({
  icons: {
    BookOpen, CalendarDays, ChartPie, Clock3, Copy, Database,
    Download, Globe2, Heart, HeartHandshake, Keyboard, LayoutDashboard,
    MonitorDot, Headphones, Puzzle, Shield, X
  }
});

const dialog = document.querySelector('#donate-dialog');
const copyButton = document.querySelector('.copy-upi');
const status = document.querySelector('.upi [role="status"]');
const upiId = 'rushikeshingale2001@okicici';

document.querySelectorAll('.donate-open').forEach((button) => {
  button.addEventListener('click', () => {
    if (!dialog.open) dialog.showModal();
  });
});

if (location.hash === '#donate' && !dialog.open) dialog.showModal();
window.addEventListener('hashchange', () => {
  if (location.hash === '#donate' && !dialog.open) dialog.showModal();
});

document.querySelector('.dialog-close').addEventListener('click', () => dialog.close());
dialog.addEventListener('click', (event) => {
  const box = dialog.getBoundingClientRect();
  const outside = event.clientX < box.left || event.clientX > box.right || event.clientY < box.top || event.clientY > box.bottom;
  if (outside) dialog.close();
});

copyButton.addEventListener('click', async () => {
  let copied = false;
  try {
    await navigator.clipboard.writeText(upiId);
    copied = true;
  } catch {
    const helper = document.createElement('textarea');
    helper.value = upiId;
    helper.style.cssText = 'position:fixed;opacity:0';
    document.body.appendChild(helper);
    helper.select();
    copied = document.execCommand('copy');
    helper.remove();
  }

  if (copied) {
    copyButton.querySelector('span').textContent = 'COPIED';
    status.textContent = 'UPI ID copied to your clipboard.';
    setTimeout(() => {
      copyButton.querySelector('span').textContent = 'COPY ID';
      status.textContent = 'Scan or copy into any UPI app.';
    }, 2200);
  } else {
    status.textContent = `Copy this ID: ${upiId}`;
  }
});

const revealObserver = new IntersectionObserver((entries) => {
  entries.forEach((entry) => {
    if (entry.isIntersecting) {
      entry.target.classList.add('visible');
      revealObserver.unobserve(entry.target);
    }
  });
}, { threshold: 0.13 });

document.querySelectorAll('.reveal').forEach((element) => revealObserver.observe(element));


const samples = [
  ['Today',46,94,68,42],
  ['Yesterday',35,61,84,29],
  ['Monday',53,109,48,73]
];
let day = 0;
function paintDay() {
  const [label,visits,...times]=samples[day];
  const sum=times.reduce((a,b)=>a+b);
  const colors=['#b4c7ff','#ffbda3','#96dfca'];
  const names=['Reading','Music','Social'];
  document.querySelector('#day').textContent=label;
  document.querySelector('#visits').textContent=visits+' visits';
  document.querySelector('#total').textContent=Math.floor(sum/60)+'h '+sum%60+'m';
  document.querySelector('#ticks').innerHTML=Array.from({length:120},(_,i)=>{
    const minute=i*sum/120;
    const group=minute<times[0]?0:minute<times[0]+times[1]?1:2;
    const length=23+13*Math.sin(i*.31)**2+14*Math.sin(i*.087)**2;
    return '<line x1="384" x2="'+(384+length)+'" y1="220" y2="220" stroke="'+colors[group]+'" stroke-width="5" stroke-linecap="round" transform="rotate('+i*3+')" style="--i:'+i+'"/>';
  }).join('');
  document.querySelector('#legend').innerHTML=times.map((t,i)=>'<span><i style="--c:'+colors[i]+'"></i>'+names[i]+' '+t+'m</span>').join('');
}
document.querySelectorAll('figcaption button').forEach((button,i)=>button.onclick=()=>{
  day=(day+(i?-1:1)+samples.length)%samples.length;
  paintDay();
});
paintDay();
