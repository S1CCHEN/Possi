// 用 CDP 的 Page.captureScreenshot 直接截 WebView 页面，绕开模拟器 screencap 抓错 display 的问题
// 用法: node tools/cdp-shot.mjs <port> <outfile.png>
import fs from 'fs';

const port = process.argv[2];
const out = process.argv[3] || 'shots/cdp_shot.png';

const list = await (await fetch(`http://127.0.0.1:${port}/json`)).json();
const page = list.filter(x => x.type === 'page' && /android_asset/.test(x.url))[0] || list.filter(x => x.type === 'page')[0];
if (!page) { console.log('NO_TARGET'); process.exit(1); }

const ws = new WebSocket(`ws://127.0.0.1:${port}/devtools/page/${page.id}`);
let id = 0;
const pending = new Map();
ws.addEventListener('message', ev => {
  const m = JSON.parse(ev.data);
  if (m.id && pending.has(m.id)) { pending.get(m.id)(m.result || {}); pending.delete(m.id); }
});
const send = (method, params) => new Promise(res => { const i = ++id; pending.set(i, res); ws.send(JSON.stringify({ id: i, method, params: params || {} })); });

await new Promise(res => ws.addEventListener('open', res));
await send('Page.enable');
const r = await send('Page.captureScreenshot', { format: 'png', captureBeyondViewport: false });
if (!r.data) { console.log('NO_DATA ' + JSON.stringify(r).slice(0, 200)); process.exit(1); }
fs.writeFileSync(out, Buffer.from(r.data, 'base64'));
console.log('SAVED ' + out + ' ' + fs.statSync(out).size);
process.exit(0);
