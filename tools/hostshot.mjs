// 主机浏览器里跑歌词流程并截图（版式审查用）。用法：
//   node hostshot.mjs <exprFile> <out.png>
import { spawn } from 'child_process';
import fs from 'fs';
const EDGE = 'C:/Program Files (x86)/Microsoft/Edge/Application/msedge.exe';
const exprFile = process.argv[2], out = process.argv[3];
/* 端口随机：固定 9224 时上一次没退干净的 headless 会占着端口，
   下一次 fetch 直接 ECONNREFUSED / 连到僵尸进程（踩过） */
const PORT = 9200 + Math.floor(Math.random() * 300);
const url = 'file:///C:/Users/siche/Desktop/Possi_V1.3_%E5%A4%87%E4%BB%BD_20261028_1856/web/index.html?nosplash=1&instant=1';
/* --disable-web-security：本地预览是 file:// 打开，片源接口都没给 CORS 头，
   不关掉同源策略的话搜索永远「没有找到相关影片」——那测的就不是 UI 了。 */
const proc = spawn(EDGE, ['--headless=new', '--disable-gpu', '--disable-web-security',
  '--disable-features=IsolateOrigins,site-per-process', '--hide-scrollbars',
  '--window-size=1280,720', '--autoplay-policy=no-user-gesture-required', '--remote-debugging-port=' + PORT,
  '--user-data-dir=C:/Users/siche/Desktop/Possi_V1.3_备份_20261028_1856/tools/_prof' + Date.now(),
  'about:blank'], { stdio: 'ignore' });
/* 等调试端口就绪：机器上同时开着几十个 Edge 时 2.5 秒经常不够，会 ECONNREFUSED */
let list = null;
for (let i = 0; i < 40; i++) {
  await new Promise(r => setTimeout(r, 500));
  try { list = await (await fetch('http://127.0.0.1:' + PORT + '/json')).json(); break; } catch (e) { list = null; }
}
if (!list) { console.log('EDGE_NOT_READY'); proc.kill(); process.exit(1); }
const target = list.find(t => t.type === 'page');
const ws = new WebSocket(target.webSocketDebuggerUrl);
let id = 0; const pend = new Map();
const send = (m, p) => new Promise(res => { const i = ++id; pend.set(i, res); ws.send(JSON.stringify({ id: i, method: m, params: p || {} })); });
ws.addEventListener('message', ev => { const m = JSON.parse(ev.data); if (m.id && pend.has(m.id)) { pend.get(m.id)(m.result || {}); pend.delete(m.id); } });
await new Promise(r => ws.addEventListener('open', r));
await send('Page.enable');
await send('Emulation.setDeviceMetricsOverride', { width: 1280, height: 720, deviceScaleFactor: 1, mobile: false });
await send('Page.navigate', { url });
await new Promise(r => setTimeout(r, 7000));
await send('Runtime.evaluate', { expression: "(function(){var b=document.querySelector('[data-action=guide-done]'); if(b){b.click(); return 'closed';} return 'none';})()", returnByValue: true });
await new Promise(r => setTimeout(r, 900));
const src = fs.readFileSync(exprFile, 'utf8');
const r = await send('Runtime.evaluate', { expression: src, returnByValue: true, awaitPromise: true });
if (r.exceptionDetails) console.log('EXC ' + JSON.stringify(r.exceptionDetails).slice(0, 300));
else console.log(String(r.result && r.result.value));
await new Promise(r => setTimeout(r, 700));
const shot = await send('Page.captureScreenshot', { format: 'png' });
if (shot.data) { fs.writeFileSync(out, Buffer.from(shot.data, 'base64')); console.log('SAVED'); }
try { ws.close(); } catch (e) {}
proc.kill();
process.exit(0);
