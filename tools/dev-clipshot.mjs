// 授权：按矩形裁剪截 WebView（CDP Page.captureScreenshot + clip）。用法：
//   node dev-clipshot.mjs <port> <out.png> <x> <y> <w> <h> [scale]
import fs from 'fs';

const [port, out, x, y, w, h, scale] = process.argv.slice(2);

async function targetPage() {
  const list = await (await fetch(`http://127.0.0.1:${port}/json`)).json();
  return list.filter(p => p.type === 'page' && /android_asset/.test(p.url))[0]
    || list.filter(p => p.type === 'page')[0];
}
const page = await targetPage();
if (!page) { console.log('NO_TARGET'); process.exit(1); }

const ws = new WebSocket(`ws://127.0.0.1:${port}/devtools/page/${page.id}`);
let id = 0; const pending = new Map();
ws.addEventListener('message', ev => {
  const m = JSON.parse(ev.data);
  if (m.id && pending.has(m.id)) { pending.get(m.id)(m.result || {}); pending.delete(m.id); }
});
const send = (method, params) => new Promise(res => {
  const i = ++id; pending.set(i, res);
  ws.send(JSON.stringify({ id: i, method, params: params || {} }));
});
await new Promise(res => ws.addEventListener('open', res));
await send('Page.enable');
const shot = await send('Page.captureScreenshot', {
  format: 'png',
  clip: { x: +x, y: +y, width: +w, height: +h, scale: scale ? +scale : 1 }
});
if (!shot.data) { console.log('NO_DATA'); process.exit(1); }
fs.writeFileSync(out, Buffer.from(shot.data, 'base64'));
console.log('SAVED ' + out + ' ' + fs.statSync(out).size);
process.exit(0);
