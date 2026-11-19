// 明暗双主题 · 多页面截图（一条 CDP 连接跑完，避免反复冷启动）
// 用法: node themeshots.mjs [fx档] [输出前缀]
import { spawn } from 'child_process';
import fs from 'fs';

const FX = process.argv[2] || '';
const PREFIX = process.argv[3] || 'shots/theme/t';
const EDGE = 'C:/Program Files (x86)/Microsoft/Edge/Application/msedge.exe';
const url = 'file:///C:/Users/siche/Desktop/Possi_V1.3_%E5%A4%87%E4%BB%BD_20261028_1856/web/index.html?nosplash=1&instant=1';

const proc = spawn(EDGE, ['--headless=new', '--disable-gpu', '--hide-scrollbars',
  '--window-size=1280,720', '--autoplay-policy=no-user-gesture-required', '--remote-debugging-port=9226',
  '--user-data-dir=' + process.cwd() + '/tools/_prof_t' + Date.now(),
  'about:blank'], { stdio: 'ignore' });
await new Promise(r => setTimeout(r, 2500));
const list = await (await fetch('http://127.0.0.1:9226/json')).json();
const target = list.find(t => t.type === 'page');
const ws = new WebSocket(target.webSocketDebuggerUrl);
let id = 0; const pend = new Map();
const send = (m, p) => new Promise(res => { const i = ++id; pend.set(i, res); ws.send(JSON.stringify({ id: i, method: m, params: p || {} })); });
ws.addEventListener('message', ev => { const m = JSON.parse(ev.data); if (m.id && pend.has(m.id)) { pend.get(m.id)(m.result || {}); pend.delete(m.id); } });
await new Promise(r => ws.addEventListener('open', r));
await send('Page.enable');
await send('Emulation.setDeviceMetricsOverride', { width: 1280, height: 720, deviceScaleFactor: 1, mobile: false });
await send('Page.navigate', { url });
await new Promise(r => setTimeout(r, 8000));

const ev = async (expr) => {
  const r = await send('Runtime.evaluate', { expression: expr, returnByValue: true, awaitPromise: true });
  if (r.exceptionDetails) return 'EXC ' + JSON.stringify(r.exceptionDetails).slice(0, 200);
  return r.result && r.result.value;
};

await ev("(function(){var b=document.querySelector('[data-action=guide-done]'); if(b)b.click(); return 1})()");
await new Promise(r => setTimeout(r, 800));
if (FX) await ev("document.body.setAttribute('data-fx','" + FX + "'); 1");

const pages = [
  ['home', "var n=[].slice.call(document.querySelectorAll('.nav-item')).filter(function(x){return /首页/.test(x.textContent)})[0]; if(n)n.click(); 1"],
  ['live', "var n=[].slice.call(document.querySelectorAll('.nav-item')).filter(function(x){return /直播/.test(x.textContent)})[0]; if(n)n.click(); 1"],
  ['hall', "var n=[].slice.call(document.querySelectorAll('.nav-item')).filter(function(x){return /放映厅/.test(x.textContent)})[0]; if(n)n.click(); 1"],
  ['cloud', "var n=[].slice.call(document.querySelectorAll('.nav-item')).filter(function(x){return /云盘/.test(x.textContent)})[0]; if(n)n.click(); 1"],
  ['music', "var n=[].slice.call(document.querySelectorAll('.nav-item')).filter(function(x){return /音乐/.test(x.textContent)})[0]; if(n)n.click(); 1"],
];

for (const theme of ['dark', 'light']) {
  await ev("document.body.setAttribute('data-theme','" + theme + "'); 1");
  for (const [name, js] of pages) {
    await ev(js);
    await new Promise(r => setTimeout(r, 1400));
    const shot = await send('Page.captureScreenshot', { format: 'png' });
    if (shot.data) { fs.writeFileSync(PREFIX + '_' + theme + '_' + name + '.png', Buffer.from(shot.data, 'base64')); }
  }
  // 设置页
  await ev("document.querySelector('[data-action=open-settings]').click(); 1");
  await new Promise(r => setTimeout(r, 1500));
  let shot = await send('Page.captureScreenshot', { format: 'png' });
  if (shot.data) fs.writeFileSync(PREFIX + '_' + theme + '_settings.png', Buffer.from(shot.data, 'base64'));
  await ev("var b=document.querySelector('.sheet-close, [data-action=close-sheet], .sh-close'); if(b)b.click(); 1");
  await new Promise(r => setTimeout(r, 800));
  console.log('done', theme);
}
try { ws.close(); } catch (e) {}
proc.kill();
process.exit(0);
