// 在主机浏览器里加载 web/index.html，捕获所有未处理异常
import { spawn } from 'child_process';
const EDGE = 'C:/Program Files (x86)/Microsoft/Edge/Application/msedge.exe';
const url = process.argv[2];
const proc = spawn(EDGE, ['--headless=new', '--disable-gpu', '--remote-debugging-port=9223',
  '--user-data-dir=C:/Users/siche/Desktop/Possi_V1.3_备份_20261028_1856/tools/_edgeprof',
  'about:blank'], { stdio: 'ignore' });
await new Promise(r => setTimeout(r, 2500));
const list = await (await fetch('http://127.0.0.1:9223/json')).json();
const target = list.find(t => t.type === 'page');
const ws = new WebSocket(target.webSocketDebuggerUrl);
let id = 0; const pend = new Map();
const send = (m, p) => new Promise(res => { const i = ++id; pend.set(i, res); ws.send(JSON.stringify({ id: i, method: m, params: p || {} })); });
const errors = [];
ws.addEventListener('message', ev => {
  const m = JSON.parse(ev.data);
  if (m.id && pend.has(m.id)) { pend.get(m.id)(m.result || {}); pend.delete(m.id); return; }
  if (m.method === 'Runtime.exceptionThrown') {
    const d = m.params.exceptionDetails;
    errors.push((d.exception && d.exception.description ? d.exception.description : d.text) + ' @' + (d.url || '').split('/').pop() + ':' + d.lineNumber);
  }
  if (m.method === 'Log.entryAdded' && m.params.entry.level === 'error') errors.push('log: ' + m.params.entry.text);
});
await new Promise(r => ws.addEventListener('open', r));
await send('Runtime.enable'); await send('Log.enable'); await send('Page.enable');
await send('Page.navigate', { url });
await new Promise(r => setTimeout(r, 6000));
const r = await send('Runtime.evaluate', { expression: 'JSON.stringify({possi: typeof window.Possi, boot: (document.getElementById("boot-status")||{}).textContent})', returnByValue: true });
console.log('STATE ' + (r.result && r.result.value));
console.log('ERRORS ' + JSON.stringify(errors.slice(0, 8), null, 1));
try { ws.close(); } catch (e) {}
proc.kill();
process.exit(0);
